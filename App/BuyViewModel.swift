import Foundation
import SwiftUI

@MainActor
final class BuyViewModel: ObservableObject {
    @Published var selectedDramaID: String = Drama.all[0].id
    @Published var fromSet: Int = 11
    @Published var toSet: Int = 999
    @Published var intervalMilliseconds: Double = 1800
    @Published var maxSpendDiamonds: Int = 120

    @Published var previewEpisodes: [Episode] = []
    @Published var previewBalance: Int?
    @Published var previewGrowthPerEpisode: Int?
    @Published var previewMessage: String?
    @Published var isPreviewing = false
    @Published var hasPreview = false

    @Published var isBuying = false
    @Published var processedCount = 0
    @Published var totalCount = 0
    @Published var logs: [String] = []
    @Published var showConfirmation = false

    private var stopRequested = false
    private var buyTask: Task<Void, Never>?

    var selectedDrama: Drama {
        Drama.all.first(where: { $0.id == selectedDramaID }) ?? Drama.all[0]
    }

    var intervalText: String {
        "\(Int(intervalMilliseconds)) 毫秒"
    }

    var estimatedCostDiamonds: Int {
        previewEpisodes.count
    }

    var estimatedGrowth: Int? {
        guard let perEpisode = previewGrowthPerEpisode else { return nil }
        return previewEpisodes.count * perEpisode
    }

    var balanceWarning: String? {
        guard hasPreview, let balance = previewBalance else { return nil }
        if estimatedCostDiamonds > balance {
            return "预计需要 \(estimatedCostDiamonds) 钻石，当前余额 \(balance) 钻石，不够买完所选范围；"
                + "可以缩小范围，或先充值。开始后也会在余额/上限处自动停下。"
        }
        if estimatedCostDiamonds > maxSpendDiamonds {
            return "所选集数预计花费超过本次上限 \(maxSpendDiamonds) 钻石，买到上限会自动停下。"
        }
        return nil
    }

    var confirmationText: String {
        let balanceText = previewBalance.map { "\($0)" } ?? "未知"
        return "剧目：《\(selectedDrama.title)》\n"
            + "范围：第 \(fromSet) 集到第 \(toSet) 集，共 \(previewEpisodes.count) 集待处理\n"
            + "预计花费：约 \(estimatedCostDiamonds) 钻石（按每集 1 钻石估算，已拥有的会跳过）\n"
            + "本次上限：\(maxSpendDiamonds) 钻石\n"
            + "当前余额：\(balanceText) 钻石\n"
            + "间隔：\(intervalText)\n\n"
            + "购买会真实扣除钻石。建议第一次先只买 3 集验证。"
    }

    func dramaChanged() {
        fromSet = selectedDrama.paidFromSet
        toSet = 999
        previewEpisodes = []
        previewBalance = nil
        previewGrowthPerEpisode = nil
        previewMessage = nil
        hasPreview = false
    }

    // MARK: - 预览

    func preview(app: AppViewModel) async {
        guard let session = app.session, !isPreviewing, !isBuying else { return }
        isPreviewing = true
        defer { isPreviewing = false }
        let drama = selectedDrama
        do {
            let all = try await app.api.episodes(drama: drama, sessionInfo: session, device: app.device)
            let paid = all.filter { $0.set >= drama.paidFromSet }
            if let maxSet = paid.map({ $0.set }).max(), toSet > maxSet {
                toSet = maxSet
            }
            if fromSet < drama.paidFromSet {
                fromSet = drama.paidFromSet
            }
            let lower = min(fromSet, toSet)
            let upper = max(fromSet, toSet)
            previewEpisodes = paid.filter { $0.set >= lower && $0.set <= upper }
            hasPreview = true
            if previewEpisodes.isEmpty {
                previewMessage = "所选范围内没有可购买的集数，请调整范围后重新预览"
            } else if let first = previewEpisodes.first, let last = previewEpisodes.last {
                previewMessage = "共 \(previewEpisodes.count) 集（第 \(first.set) 集到第 \(last.set) 集），"
                    + "预计约 \(estimatedCostDiamonds) 钻石"
                    + (estimatedGrowth.map { "，成长值约 +\($0)" } ?? "")
            }
        } catch {
            hasPreview = false
            previewEpisodes = []
            previewMessage = "预览失败：\(error.localizedDescription)"
            return
        }
        // 顺带刷新余额与每集成长值，估算才有依据。
        if let balance = try? await app.api.diamondBalance(sessionInfo: session, device: app.device) {
            previewBalance = balance.count
            app.balance = balance
        }
        if let growth = try? await app.api.growth(sessionInfo: session, device: app.device) {
            previewGrowthPerEpisode = growth.growthPerEpisode
            app.growth = growth
            if hasPreview, !previewEpisodes.isEmpty, let first = previewEpisodes.first, let last = previewEpisodes.last {
                previewMessage = "共 \(previewEpisodes.count) 集（第 \(first.set) 集到第 \(last.set) 集），"
                    + "预计约 \(estimatedCostDiamonds) 钻石"
                    + (estimatedGrowth.map { "，成长值约 +\($0)" } ?? "，每集成长值未知")
            }
        }
    }

    // MARK: - 购买

    func requestStart() {
        guard hasPreview, !previewEpisodes.isEmpty, !isBuying else { return }
        showConfirmation = true
    }

    func start(app: AppViewModel) {
        guard let session = app.session, !isBuying, hasPreview else { return }
        let episodes = previewEpisodes
        let drama = selectedDrama
        let interval = Int(intervalMilliseconds)
        let cap = maxSpendDiamonds
        stopRequested = false
        isBuying = true
        processedCount = 0
        totalCount = episodes.count
        logs = []
        appendLog("开始购买《\(drama.title)》，共 \(episodes.count) 集待处理，上限 \(cap) 钻石")
        buyTask = Task { [weak self] in
            guard let self = self else { return }
            await self.runBuy(
                app: app,
                session: session,
                drama: drama,
                episodes: episodes,
                intervalMilliseconds: interval,
                cap: cap
            )
        }
    }

    func stop() {
        guard isBuying else { return }
        stopRequested = true
        appendLog("已收到停止指令，当前这一集处理完就停")
    }

    private func appendLog(_ text: String) {
        let formatter = DateFormatter()
        formatter.dateFormat = "HH:mm:ss"
        logs.append("[\(formatter.string(from: Date()))] \(text)")
        if logs.count > 300 {
            logs.removeFirst(logs.count - 300)
        }
    }

    private func runBuy(
        app: AppViewModel,
        session: SessionInfo,
        drama: Drama,
        episodes: [Episode],
        intervalMilliseconds: Int,
        cap: Int
    ) async {
        var bought = 0
        var skipped = 0
        var failed = 0
        var consecutiveFailures = 0
        var stopReason = "全部处理完成"

        var initialBalance: Int?
        var lastBalance: Int?
        if let balance = try? await app.api.diamondBalance(sessionInfo: session, device: app.device) {
            initialBalance = balance.count
            lastBalance = balance.count
            app.balance = balance
            appendLog("开始前余额 \(balance.count) 钻石")
        } else {
            appendLog("开始前没能读到余额，将在每次支付后核对；核对不到会停下")
        }

        var growthBaseline: Int?
        var initialMonthGrowth: Int?
        if let growth = try? await app.api.growth(sessionInfo: session, device: app.device) {
            growthBaseline = growth.monthScore
            initialMonthGrowth = growth.monthScore
            app.growth = growth
            if let month = growth.monthScore {
                appendLog("开始前本月成长值 \(month)")
            }
        }

        var totalSpent = 0
        var aborted = false

        for (index, episode) in episodes.enumerated() {
            if stopRequested {
                stopReason = "手动停止"
                break
            }
            if totalSpent >= cap {
                stopReason = "已达到本次上限 \(cap) 钻石"
                appendLog(stopReason)
                break
            }
            processedCount = index
            let label = "第\(episode.set)集"
            do {
                let price = try await app.api.priceCheck(
                    drama: drama, episode: episode, sessionInfo: session, device: app.device
                )
                switch price {
                case .alreadyOwned:
                    skipped += 1
                    consecutiveFailures = 0
                    appendLog("\(label)：已拥有，跳过")
                case .failed(let message):
                    failed += 1
                    consecutiveFailures += 1
                    appendLog("\(label)：查价失败（\(message)）")
                case .available(let priceText):
                    let orderID = try await app.api.createOrder(
                        drama: drama, episode: episode, sessionInfo: session, device: app.device
                    )
                    try await app.api.payOrder(orderID: orderID, sessionInfo: session, device: app.device)
                    bought += 1
                    consecutiveFailures = 0
                    let priceNote = priceText.map { "，标价 \($0)" } ?? ""
                    appendLog("\(label)：购买成功\(priceNote)")

                    // 每买一集立刻核对余额：单集超过 1 钻石或累计超过上限，马上停。
                    do {
                        let balance = try await app.api.diamondBalance(sessionInfo: session, device: app.device)
                        app.balance = balance
                        if let previous = lastBalance {
                            let consumed = previous - balance.count
                            if consumed > 1 {
                                stopReason = "单集扣了 \(consumed) 钻石，超过预期 1 钻石，已停止"
                                appendLog(stopReason)
                                aborted = true
                            }
                        }
                        lastBalance = balance.count
                        if let initial = initialBalance {
                            totalSpent = max(0, initial - balance.count)
                        } else {
                            totalSpent += 1
                        }
                        if !aborted && totalSpent > cap {
                            stopReason = "累计已花 \(totalSpent) 钻石，超过上限 \(cap)，已停止"
                            appendLog(stopReason)
                            aborted = true
                        }
                    } catch {
                        totalSpent += 1
                        stopReason = "支付后没能核对余额（\(error.localizedDescription)），为安全已停止"
                        appendLog(stopReason)
                        aborted = true
                    }

                    // 每买满 10 集核对一次本月成长值有没有涨。
                    if !aborted && bought % 10 == 0 {
                        var checkedGrowth: GrowthInfo?
                        for _ in 0..<2 {
                            if let growth = try? await app.api.growth(sessionInfo: session, device: app.device) {
                                checkedGrowth = growth
                                break
                            }
                        }
                        if let growth = checkedGrowth {
                            app.growth = growth
                            if let month = growth.monthScore {
                                if let baseline = growthBaseline {
                                    if month <= baseline {
                                        stopReason = "已买 \(bought) 集但本月成长值没有增加（\(baseline) → \(month)），已停止"
                                        appendLog(stopReason)
                                        aborted = true
                                    } else {
                                        appendLog("已买 \(bought) 集，本月成长值 \(baseline) → \(month)")
                                        growthBaseline = month
                                    }
                                } else {
                                    growthBaseline = month
                                    appendLog("已买 \(bought) 集，本月成长值 \(month)（此前未读到基准）")
                                }
                            }
                        } else {
                            appendLog("提醒：这次没能核对成长值，继续购买；余额与上限保护仍然生效")
                        }
                    }
                }
            } catch {
                failed += 1
                consecutiveFailures += 1
                appendLog("\(label)：失败（\(error.localizedDescription)）")
            }

            processedCount = index + 1

            if aborted {
                break
            }
            if consecutiveFailures >= 3 {
                stopReason = "连续失败 3 次，已停止，请检查登录状态与余额"
                appendLog(stopReason)
                break
            }
            if stopRequested {
                stopReason = "手动停止"
                break
            }
            if index < episodes.count - 1 {
                try? await Task.sleep(for: .milliseconds(intervalMilliseconds))
            }
        }

        if stopRequested && stopReason == "全部处理完成" {
            stopReason = "手动停止"
        }

        // 收尾再读一次余额与成长值，汇总才准确。
        if let balance = try? await app.api.diamondBalance(sessionInfo: session, device: app.device) {
            app.balance = balance
            if let initial = initialBalance {
                totalSpent = max(0, initial - balance.count)
            }
        }
        var growthDelta: Int?
        if let growth = try? await app.api.growth(sessionInfo: session, device: app.device) {
            app.growth = growth
            if let initial = initialMonthGrowth, let month = growth.monthScore {
                growthDelta = month - initial
            }
        }

        appendLog("结束：买到 \(bought) 集，跳过已拥有 \(skipped) 集，失败 \(failed) 集，"
            + "共花 \(totalSpent) 钻石"
            + (growthDelta.map { "，本月成长值 +\($0)" } ?? "")
            + "。\(stopReason)")

        let summary = BuyRunSummary(
            finishedAt: Date().timeIntervalSince1970,
            dramaTitle: drama.title,
            boughtCount: bought,
            skippedCount: skipped,
            failedCount: failed,
            spentDiamonds: totalSpent,
            growthDelta: growthDelta,
            stopReason: stopReason
        )
        app.recordBuyRun(summary)
        isBuying = false
        buyTask = nil
    }
}

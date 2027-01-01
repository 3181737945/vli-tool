import Foundation
import Photos
import SwiftUI
import UIKit

@MainActor
final class AppViewModel: ObservableObject {
    @Published var session: SessionInfo?
    @Published var growth: GrowthInfo?
    @Published var balance: BalanceInfo?
    @Published var isWorking = false
    @Published var statusMessage: String?
    @Published var errorMessage: String?
    @Published var lastRun: BuyRunSummary?

    // 登录流程状态
    @Published var authURL: URL?
    @Published var authDeadline: Date?
    @Published var isPolling = false
    @Published var pollingText = ""
    @Published var debugStatusText = ""
    @Published var showSafari = false
    @Published var photoSaveMessage: String?

    let device: DeviceProfile
    let api = APIClient()

    private var pollingTask: Task<Void, Never>?
    private var didLaunchRefresh = false

    private static let deviceDefaultsKey = "device-profile-v1"
    private static let lastRunDefaultsKey = "last-buy-run-v1"

    init() {
        if let data = UserDefaults.standard.data(forKey: AppViewModel.deviceDefaultsKey),
           let saved = try? JSONDecoder().decode(DeviceProfile.self, from: data) {
            device = saved
        } else {
            let created = DeviceProfile.generate()
            device = created
            if let data = try? JSONEncoder().encode(created) {
                UserDefaults.standard.set(data, forKey: AppViewModel.deviceDefaultsKey)
            }
        }
        if let data = KeychainStore.load(),
           let savedSession = try? JSONDecoder().decode(SessionInfo.self, from: data) {
            session = savedSession
        }
        if let data = UserDefaults.standard.data(forKey: AppViewModel.lastRunDefaultsKey),
           let summary = try? JSONDecoder().decode(BuyRunSummary.self, from: data) {
            lastRun = summary
        }
    }

    // MARK: - 启动与首页数据

    func launch() async {
        guard !didLaunchRefresh else { return }
        didLaunchRefresh = true
        guard session != nil else { return }
        await refreshSession(showMessage: false)
        await loadHomeData()
    }

    func refreshSession(showMessage: Bool) async {
        guard let current = session else { return }
        do {
            let updated = try await api.refresh(sessionInfo: current, device: device)
            session = updated
            persistSession(updated)
            if showMessage {
                statusMessage = "登录状态已续期"
                errorMessage = nil
            }
        } catch {
            if showMessage {
                errorMessage = "续期没有成功：\(error.localizedDescription)。如果购买时也失败，请退出后重新登录。"
            } else {
                statusMessage = "自动续期没有成功，已沿用原登录状态"
            }
        }
    }

    func loadHomeData() async {
        guard let current = session else { return }
        isWorking = true
        defer { isWorking = false }
        var problems: [String] = []
        do {
            balance = try await api.diamondBalance(sessionInfo: current, device: device)
        } catch {
            problems.append("钻石余额：\(error.localizedDescription)")
        }
        do {
            growth = try await api.growth(sessionInfo: current, device: device)
        } catch {
            problems.append("V力值：\(error.localizedDescription)")
        }
        if problems.isEmpty {
            errorMessage = nil
        } else {
            errorMessage = problems.joined(separator: "\n")
        }
    }

    func refreshAll() async {
        await refreshSession(showMessage: true)
        await loadHomeData()
    }

    func logout() {
        cancelLogin()
        session = nil
        growth = nil
        balance = nil
        statusMessage = nil
        errorMessage = nil
        KeychainStore.delete()
    }

    func recordBuyRun(_ summary: BuyRunSummary) {
        lastRun = summary
        if let data = try? JSONEncoder().encode(summary) {
            UserDefaults.standard.set(data, forKey: AppViewModel.lastRunDefaultsKey)
        }
    }

    private func persistSession(_ info: SessionInfo) {
        if let data = try? JSONEncoder().encode(info) {
            KeychainStore.save(data)
        }
    }

    // MARK: - 登录流程

    func startLogin() {
        guard !isPolling else { return }
        errorMessage = nil
        photoSaveMessage = nil
        pollingText = "正在生成授权链接…"
        debugStatusText = ""
        isPolling = true
        pollingTask = Task { [weak self] in
            guard let self = self else { return }
            do {
                let ticket = try await self.api.generateQRCode(device: self.device)
                self.authURL = ticket.authURL
                self.authDeadline = ticket.deadline
                self.pollingText = "请在打开的页面里确认登录，确认后这里会自动完成"
                self.showSafari = true
                await self.pollUntilConfirmed(ticket: ticket)
            } catch {
                if !Task.isCancelled {
                    self.errorMessage = "生成授权链接失败：\(error.localizedDescription)"
                    self.pollingText = ""
                }
                self.isPolling = false
            }
        }
    }

    func cancelLogin() {
        pollingTask?.cancel()
        pollingTask = nil
        isPolling = false
        showSafari = false
        authURL = nil
        authDeadline = nil
        pollingText = ""
        debugStatusText = ""
    }

    private func pollUntilConfirmed(ticket: APIClient.QRCodeTicket) async {
        var initialStatus: String?
        var lastLoginAttemptAt: Date?
        while !Task.isCancelled {
            if Date() >= ticket.deadline {
                pollingText = "授权链接已过期，请重新生成"
                debugStatusText = "状态：已过期"
                showSafari = false
                isPolling = false
                return
            }
            do {
                let status = try await api.qrCodeStatus(qrCodeID: ticket.qrCodeID, device: device)
                debugStatusText = "状态码：\(status)"
                if initialStatus == nil {
                    initialStatus = status
                }
                let lowered = status.lowercased()
                let looksConfirmed = lowered.contains("confirm")
                    || lowered.contains("success")
                    || lowered.contains("logged")
                    || lowered == "ok"
                let changed = initialStatus != nil && status != initialStatus
                if looksConfirmed || changed {
                    // 状态一变化就尝试换取登录；若只是中间状态导致失败，
                    // 隔几秒再试，直到过期为止。
                    let now = Date()
                    let shouldAttempt = lastLoginAttemptAt == nil
                        || now.timeIntervalSince(lastLoginAttemptAt ?? now) >= 6
                    if shouldAttempt {
                        lastLoginAttemptAt = now
                        pollingText = "已检测到确认，正在完成登录…"
                        do {
                            let info = try await api.login(qrCodeID: ticket.qrCodeID, device: device)
                            session = info
                            persistSession(info)
                            showSafari = false
                            isPolling = false
                            authURL = nil
                            authDeadline = nil
                            pollingText = ""
                            statusMessage = "登录成功"
                            errorMessage = nil
                            await loadHomeData()
                            return
                        } catch {
                            pollingText = "等待确认中…（刚才尝试登录未成功，会自动重试）"
                            debugStatusText = "状态码：\(status)；登录尝试：\(error.localizedDescription)"
                        }
                    }
                } else {
                    pollingText = "等待确认中…"
                }
            } catch {
                if Task.isCancelled { return }
                debugStatusText = "查询状态失败：\(error.localizedDescription)"
                pollingText = "等待确认中…（网络不稳，正在重试）"
            }
            try? await Task.sleep(for: .seconds(2))
        }
        isPolling = false
    }

    // MARK: - 保存二维码图片

    func saveQRImageToPhotos(_ image: UIImage) {
        PHPhotoLibrary.requestAuthorization(for: .addOnly) { [weak self] status in
            Task { @MainActor [weak self] in
                guard let self = self else { return }
                guard status == .authorized || status == .limited else {
                    self.photoSaveMessage = "没有相册权限，请在系统设置里允许添加照片"
                    return
                }
                PHPhotoLibrary.shared().performChanges {
                    PHAssetChangeRequest.creationRequestForAsset(from: image)
                } completionHandler: { success, _ in
                    Task { @MainActor [weak self] in
                        self?.photoSaveMessage = success
                            ? "二维码已存入相册，可用另一台设备扫码确认"
                            : "存入相册失败，请重试"
                    }
                }
            }
        }
    }
}

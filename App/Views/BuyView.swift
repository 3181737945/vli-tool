import SwiftUI

struct BuyView: View {
    @EnvironmentObject private var app: AppViewModel
    @StateObject private var buy = BuyViewModel()

    var body: some View {
        NavigationStack {
            List {
                Section("选择短剧") {
                    Picker("剧目", selection: $buy.selectedDramaID) {
                        ForEach(Drama.all) { drama in
                            Text("《\(drama.title)》").tag(drama.id)
                        }
                    }
                    .pickerStyle(.segmented)
                    Text("付费集从第 \(buy.selectedDrama.paidFromSet) 集开始，已拥有的集会自动跳过。")
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                }

                Section("购买范围") {
                    Stepper("起始集：第 \(buy.fromSet) 集", value: $buy.fromSet, in: 1...999)
                    Stepper("结束集：第 \(buy.toSet) 集", value: $buy.toSet, in: 1...999)
                    VStack(alignment: .leading, spacing: 6) {
                        HStack {
                            Text("每集间隔")
                            Spacer()
                            Text(buy.intervalText)
                                .foregroundStyle(.secondary)
                        }
                        Slider(value: $buy.intervalMilliseconds, in: 1200...5000, step: 100)
                        Text("间隔太短容易触发风控，建议保持默认或更长。")
                            .font(.footnote)
                            .foregroundStyle(.secondary)
                    }
                    Stepper(
                        "本次最多花：\(buy.maxSpendDiamonds) 钻石",
                        value: $buy.maxSpendDiamonds,
                        in: 1...1000,
                        step: 1
                    )
                }
                .disabled(buy.isBuying)

                Section("预览") {
                    Button {
                        Task { await buy.preview(app: app) }
                    } label: {
                        if buy.isPreviewing {
                            HStack {
                                ProgressView()
                                Text("正在读取剧集…")
                            }
                        } else {
                            Label("预览集数与花费", systemImage: "list.bullet.rectangle")
                        }
                    }
                    .disabled(buy.isPreviewing || buy.isBuying)

                    if let message = buy.previewMessage {
                        Text(message)
                            .font(.subheadline)
                    }
                    if buy.hasPreview {
                        LabeledContent("待处理集数", value: "\(buy.previewEpisodes.count) 集")
                        LabeledContent("预计花费", value: "约 \(buy.estimatedCostDiamonds) 钻石")
                        if let growth = buy.estimatedGrowth {
                            LabeledContent("预计成长值", value: "约 +\(growth)")
                        } else {
                            LabeledContent("预计成长值", value: "未知（未识别到会员状态）")
                        }
                        LabeledContent(
                            "当前余额",
                            value: buy.previewBalance.map { "\($0) 钻石" } ?? "未读到"
                        )
                    }
                    if let warning = buy.balanceWarning {
                        Text(warning)
                            .font(.subheadline)
                            .foregroundStyle(.orange)
                    }
                }

                Section {
                    if buy.isBuying {
                        VStack(alignment: .leading, spacing: 10) {
                            ProgressView(
                                value: Double(buy.processedCount),
                                total: Double(max(buy.totalCount, 1))
                            )
                            Text("进度 \(buy.processedCount) / \(buy.totalCount)")
                                .font(.subheadline)
                                .foregroundStyle(.secondary)
                        }
                        Button(role: .destructive) {
                            buy.stop()
                        } label: {
                            Label("停止购买", systemImage: "stop.circle")
                                .frame(maxWidth: .infinity)
                        }
                        .buttonStyle(.borderedProminent)
                    } else {
                        Button {
                            buy.requestStart()
                        } label: {
                            Label("开始逐集购买", systemImage: "play.circle.fill")
                                .frame(maxWidth: .infinity)
                        }
                        .buttonStyle(.borderedProminent)
                        .controlSize(.large)
                        .disabled(!buy.hasPreview || buy.previewEpisodes.isEmpty)
                        if !buy.hasPreview {
                            Text("先点上面的预览，确认集数和花费后再开始。")
                                .font(.footnote)
                                .foregroundStyle(.secondary)
                        }
                    }
                }

                if !buy.logs.isEmpty {
                    Section("购买日志") {
                        ScrollViewReader { proxy in
                            ScrollView {
                                VStack(alignment: .leading, spacing: 4) {
                                    ForEach(Array(buy.logs.enumerated()), id: \.offset) { index, line in
                                        Text(line)
                                            .font(.caption.monospaced())
                                            .frame(maxWidth: .infinity, alignment: .leading)
                                            .id(index)
                                    }
                                }
                            }
                            .frame(height: 220)
                            .onChange(of: buy.logs.count) { _, _ in
                                if let last = buy.logs.indices.last {
                                    proxy.scrollTo(last, anchor: .bottom)
                                }
                            }
                        }
                    }
                }
            }
            .navigationTitle("买短剧")
            .onChange(of: buy.selectedDramaID) { _, _ in
                buy.dramaChanged()
                Task { await buy.preview(app: app) }
            }
            .task {
                if !buy.hasPreview {
                    await buy.preview(app: app)
                }
            }
            .alert("确认开始购买", isPresented: $buy.showConfirmation) {
                Button("取消", role: .cancel) {}
                Button("确认购买") {
                    buy.start(app: app)
                }
            } message: {
                Text(buy.confirmationText)
            }
        }
    }
}

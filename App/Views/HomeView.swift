import SwiftUI

struct HomeView: View {
    @EnvironmentObject private var app: AppViewModel
    @State private var showLogoutConfirmation = false

    private let monthTarget = 2000

    var body: some View {
        NavigationStack {
            List {
                Section {
                    HStack(spacing: 14) {
                        avatarView
                        VStack(alignment: .leading, spacing: 4) {
                            Text(app.session?.nickname ?? "腾讯视频用户")
                                .font(.headline)
                            Text("会员状态：\(app.growth?.membershipText ?? "读取中")")
                                .font(.subheadline)
                                .foregroundStyle(.secondary)
                        }
                        Spacer()
                        if app.isWorking {
                            ProgressView()
                        }
                    }
                    .padding(.vertical, 4)
                }

                Section("本月成长值") {
                    if let month = app.growth?.monthScore {
                        VStack(alignment: .leading, spacing: 8) {
                            HStack {
                                Text("\(month)")
                                    .font(.title3)
                                    .fontWeight(.semibold)
                                Text("/ \(monthTarget)")
                                    .foregroundStyle(.secondary)
                                Spacer()
                                if month >= monthTarget {
                                    Text("已达标")
                                        .foregroundStyle(.green)
                                        .fontWeight(.semibold)
                                } else {
                                    Text("还差 \(monthTarget - month)")
                                        .foregroundStyle(.secondary)
                                }
                            }
                            ProgressView(
                                value: Double(min(month, monthTarget)),
                                total: Double(monthTarget)
                            )
                            if let limit = app.growth?.monthLimit {
                                Text("本月上限 \(limit)")
                                    .font(.footnote)
                                    .foregroundStyle(.secondary)
                            }
                        }
                    } else {
                        Text("还没有读到本月成长值，点下面刷新试试")
                            .foregroundStyle(.secondary)
                    }
                }

                Section("账户") {
                    LabeledContent("总 V 力值", value: app.growth?.totalScore.map { "\($0)" } ?? "—")
                    LabeledContent("等级", value: app.growth?.level.map { "Lv.\($0)" } ?? "—")
                    if let balance = app.balance {
                        LabeledContent("钻石余额", value: "\(balance.count) 钻石（约 \(balance.yuanText) 元）")
                    } else {
                        LabeledContent("钻石余额", value: "—")
                    }
                    Text("1 钻石 = 0.01 元，买一集短剧通常扣 1 钻石。")
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                    if let perEpisode = app.growth?.growthPerEpisode {
                        LabeledContent("每集预计成长值", value: "+\(perEpisode)")
                    } else {
                        LabeledContent("每集预计成长值", value: "未知（未识别到会员状态）")
                    }
                }

                if let run = app.lastRun {
                    Section("上次购买") {
                        LabeledContent("剧目", value: "《\(run.dramaTitle)》")
                        LabeledContent("买到", value: "\(run.boughtCount) 集")
                        LabeledContent("跳过已拥有", value: "\(run.skippedCount) 集")
                        LabeledContent("失败", value: "\(run.failedCount) 集")
                        LabeledContent("共花", value: "\(run.spentDiamonds) 钻石")
                        if let delta = run.growthDelta {
                            LabeledContent("本月成长值变化", value: "+\(delta)")
                        }
                        LabeledContent("结束原因", value: run.stopReason)
                        LabeledContent(
                            "完成时间",
                            value: run.finishedDate.formatted(date: .abbreviated, time: .shortened)
                        )
                    }
                }

                Section {
                    Button {
                        Task { await app.refreshAll() }
                    } label: {
                        Label("续期并刷新数据", systemImage: "arrow.clockwise")
                    }
                    .disabled(app.isWorking)
                    Button(role: .destructive) {
                        showLogoutConfirmation = true
                    } label: {
                        Label("退出登录", systemImage: "rectangle.portrait.and.arrow.right")
                    }
                }

                if let status = app.statusMessage {
                    Section {
                        Text(status)
                            .font(.subheadline)
                            .foregroundStyle(.secondary)
                    }
                }
                if let error = app.errorMessage {
                    Section {
                        Text(error)
                            .font(.subheadline)
                            .foregroundStyle(.red)
                    }
                }

                Section {
                    Text("By 琳琅")
                        .font(.footnote)
                        .foregroundStyle(.tertiary)
                        .frame(maxWidth: .infinity, alignment: .center)
                        .listRowBackground(Color.clear)
                }
            }
            .navigationTitle("首页")
            .refreshable {
                await app.loadHomeData()
            }
            .alert("退出登录？", isPresented: $showLogoutConfirmation) {
                Button("取消", role: .cancel) {}
                Button("退出", role: .destructive) {
                    app.logout()
                }
            } message: {
                Text("会清掉这台手机上保存的登录状态，下次需要重新确认登录。")
            }
        }
    }

    @ViewBuilder
    private var avatarView: some View {
        if let text = app.session?.avatarURL, let url = URL(string: text), !text.isEmpty {
            AsyncImage(url: url) { image in
                image
                    .resizable()
                    .scaledToFill()
            } placeholder: {
                Image(systemName: "person.crop.circle.fill")
                    .resizable()
                    .foregroundStyle(.secondary)
            }
            .frame(width: 52, height: 52)
            .clipShape(Circle())
        } else {
            Image(systemName: "person.crop.circle.fill")
                .resizable()
                .frame(width: 52, height: 52)
                .foregroundStyle(.secondary)
        }
    }
}

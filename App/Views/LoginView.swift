import SwiftUI

struct LoginView: View {
    @EnvironmentObject private var app: AppViewModel

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 20) {
                    VStack(alignment: .leading, spacing: 8) {
                        Text("登录腾讯视频账号")
                            .font(.title2)
                            .fontWeight(.semibold)
                        Text("点下面的按钮生成授权链接，在打开的页面里用你自己的账号确认登录。"
                            + "确认后会自动回到这里，不需要扫码。登录状态只保存在这台手机的钥匙串里。")
                            .font(.subheadline)
                            .foregroundStyle(.secondary)
                    }

                    if !app.isPolling {
                        Button {
                            app.startLogin()
                        } label: {
                            Label("生成授权链接并登录", systemImage: "person.crop.circle.badge.checkmark")
                                .frame(maxWidth: .infinity)
                        }
                        .buttonStyle(.borderedProminent)
                        .controlSize(.large)
                    } else {
                        VStack(alignment: .leading, spacing: 12) {
                            HStack(spacing: 10) {
                                ProgressView()
                                Text(app.pollingText.isEmpty ? "等待确认中…" : app.pollingText)
                                    .font(.subheadline)
                            }
                            if let deadline = app.authDeadline {
                                TimelineView(.periodic(from: Date(), by: 1)) { context in
                                    let remaining = max(0, Int(deadline.timeIntervalSince(context.date)))
                                    Text("授权链接剩余有效时间：\(remaining / 60) 分 \(remaining % 60) 秒")
                                        .font(.footnote)
                                        .foregroundStyle(.secondary)
                                }
                            }
                            if app.authURL != nil {
                                Button {
                                    app.showSafari = true
                                } label: {
                                    Label("重新打开确认页面", systemImage: "safari")
                                        .frame(maxWidth: .infinity)
                                }
                                .buttonStyle(.bordered)
                                .controlSize(.large)
                            }
                            Button(role: .destructive) {
                                app.cancelLogin()
                            } label: {
                                Text("取消登录")
                                    .frame(maxWidth: .infinity)
                            }
                            .buttonStyle(.bordered)
                            .controlSize(.large)
                        }
                    }

                    if let authURL = app.authURL, let qrImage = QRCodeGenerator.image(for: authURL.absoluteString) {
                        VStack(alignment: .leading, spacing: 10) {
                            Text("备用方式：二维码")
                                .font(.headline)
                            Text("如果确认页面打不开，可以把二维码存到相册，用另一台设备扫码确认。")
                                .font(.footnote)
                                .foregroundStyle(.secondary)
                            Image(uiImage: qrImage)
                                .interpolation(.none)
                                .resizable()
                                .scaledToFit()
                                .frame(maxWidth: 220)
                                .frame(maxWidth: .infinity)
                            Button {
                                app.saveQRImageToPhotos(qrImage)
                            } label: {
                                Label("保存二维码到相册", systemImage: "square.and.arrow.down")
                                    .frame(maxWidth: .infinity)
                            }
                            .buttonStyle(.bordered)
                            if let message = app.photoSaveMessage {
                                Text(message)
                                    .font(.footnote)
                                    .foregroundStyle(.secondary)
                            }
                        }
                    }

                    if let error = app.errorMessage {
                        Text(error)
                            .font(.subheadline)
                            .foregroundStyle(.red)
                    }
                    if !app.debugStatusText.isEmpty {
                        Text(app.debugStatusText)
                            .font(.caption.monospaced())
                            .foregroundStyle(.secondary)
                    }

                    Text("By 琳琅")
                        .font(.footnote)
                        .foregroundStyle(.tertiary)
                        .frame(maxWidth: .infinity, alignment: .center)
                        .padding(.top, 12)
                }
                .padding(20)
            }
            .navigationTitle("V力小助手")
        }
        .sheet(isPresented: $app.showSafari) {
            if let url = app.authURL {
                SafariView(url: url)
                    .ignoresSafeArea()
            }
        }
    }
}

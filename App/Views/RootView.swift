import SwiftUI

struct RootView: View {
    @EnvironmentObject private var app: AppViewModel

    var body: some View {
        Group {
            if app.session == nil {
                LoginView()
            } else {
                TabView {
                    HomeView()
                        .tabItem {
                            Label("首页", systemImage: "house")
                        }
                    BuyView()
                        .tabItem {
                            Label("买短剧", systemImage: "play.rectangle")
                        }
                }
            }
        }
        .task {
            await app.launch()
        }
    }
}

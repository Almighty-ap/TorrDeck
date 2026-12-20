import SwiftUI

@main
struct TorrDeckApp: App {
    @State private var appState = AppState()
    @Environment(\.scenePhase) private var scenePhase

    var body: some Scene {
        WindowGroup {
            RootView()
                .environment(appState)
                .tint(appState.settings.accentColor)
                .preferredColorScheme(appState.settings.themeMode.colorScheme)
                .onOpenURL { url in
                    appState.handleIncomingURL(url)
                }
        }
        .onChange(of: scenePhase, initial: true) { _, phase in
            switch phase {
            case .active:
                appState.startPolling()
                appState.checkClipboardOnForeground()
            case .background:
                appState.stopPolling()
            case .inactive:
                // 下拉控制中心、通知或系统弹窗属于短暂 .inactive，不中断在途轮询与连接
                break
            @unknown default:
                break
            }
        }
    }
}

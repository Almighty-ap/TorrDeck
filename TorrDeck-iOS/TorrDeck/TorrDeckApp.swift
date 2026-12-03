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
        .onChange(of: scenePhase) { _, phase in
            switch phase {
            case .active:
                appState.startPolling()
                appState.checkClipboardOnForeground()
            case .background, .inactive:
                appState.stopPolling()
            @unknown default:
                break
            }
        }
    }
}

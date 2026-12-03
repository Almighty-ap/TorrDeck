import SwiftUI

struct RootView: View {
    @Environment(AppState.self) private var appState
    @Environment(\.horizontalSizeClass) private var sizeClass

    @State private var compactPath: [String] = []
    @State private var regularPath: [String] = []

    var body: some View {
        @Bindable var state = appState

        ZStack {
            if sizeClass == .regular {
                NavigationSplitView {
                    DrawerSidebarContent()
                        .navigationTitle("TorrDeck")
                        .navigationSplitViewColumnWidth(min: 260, ideal: 290, max: 330)
                } detail: {
                    NavigationStack(path: $regularPath) {
                        destinationView(appState.activeDestination)
                            .id(appState.activeDestination)
                            .background {
                                AppBackgroundLayer(settings: appState.settings)
                                    .backgroundExtensionEffect()
                            }
                            .navigationDestination(for: String.self) { torrentID in
                                TorrentDetailView(torrentID: torrentID)
                            }
                    }
                    .onChange(of: appState.activeDestination) { _, _ in
                        regularPath.removeAll()
                    }
                }
                .navigationSplitViewStyle(.balanced)
            } else {
                NavigationStack(path: $compactPath) {
                    destinationView(appState.activeDestination)
                        .id(appState.activeDestination)
                        .background {
                            AppBackgroundLayer(settings: appState.settings)
                        }
                        .navigationDestination(for: String.self) { torrentID in
                            TorrentDetailView(torrentID: torrentID)
                        }
                        .toolbar {
                            ToolbarItem(placement: .topBarLeading) {
                                Button {
                                    appState.toggleDrawer()
                                } label: {
                                    Image(systemName: "sidebar.left")
                                }
                                .accessibilityLabel(appState.showDrawer ? "关闭侧边栏" : "打开侧边栏")
                            }
                        }
                }
                .onChange(of: appState.activeDestination) { _, _ in
                    compactPath.removeAll()
                }

                DrawerOverlayView(
                    isAtNavigationRoot: compactPath.isEmpty
                )
                .zIndex(10)
            }

            ToastOverlayView(toast: appState.activeToast)
                .zIndex(20)
        }
        .overlay(alignment: .bottom) {
            if let prompt = appState.pendingClipboardPrompt, !appState.showDrawer {
                ClipboardSniffBannerView(
                    prompt: prompt,
                    onPasteStrings: { strings in
                        appState.handleClipboardPastedText(strings.joined(separator: "\n"))
                    },
                    onAcceptDetected: { result in
                        appState.acceptDetectedClipboard(result)
                    },
                    onDismiss: {
                        appState.dismissClipboardPrompt()
                    }
                )
                .padding(.horizontal, 14)
                .padding(.bottom, appState.isMultiSelectMode ? 84 : 16)
                .frame(maxWidth: 480)
                .transition(.move(edge: .bottom).combined(with: .opacity))
            }
        }
        .animation(.spring(duration: 0.3), value: appState.pendingClipboardPrompt != nil)
        .onGeometryChange(for: CGSize.self) { proxy in
            proxy.size
        } action: { newSize in
            guard newSize.width > 0, newSize.height > 0 else { return }
            appState.viewportSize = newSize
            appState.isRegularLayout = (sizeClass == .regular)
        }
        .onChange(of: appState.selectedServerID) { _, _ in
            regularPath.removeAll()
            compactPath.removeAll()
        }
        .onChange(of: appState.navigationResetToken) { _, _ in
            regularPath.removeAll()
            compactPath.removeAll()
        }
        .onChange(of: appState.pendingDetailTorrentID) { _, newID in
            guard let id = newID else { return }
            appState.pendingDetailTorrentID = nil
            if sizeClass == .regular {
                if regularPath.last != id {
                    regularPath.append(id)
                }
            } else {
                if compactPath.last != id {
                    compactPath.append(id)
                }
            }
        }
        .onChange(of: sizeClass) { _, _ in
            appState.closeDrawer()
        }
        .sheet(isPresented: $state.showAddTorrentSheet) {
            TorrentAddSheet()
        }
        .sheet(isPresented: $state.showPrivacySheet) {
            PrivacyPolicySheet()
                .interactiveDismissDisabled(!appState.settings.agreedPrivacyPolicy)
        }
        .task {
            appState.startPolling()
        }
    }

    @ViewBuilder
    private func destinationView(_ destination: RootDestination) -> some View {
        switch destination {
        case .overview:
            OverviewDashboardView()
        case .torrents:
            TorrentsDashboardView()
        case .trackerDiagnostics:
            TrackerDiagnosticsView()
        case .servers:
            ServersView()
        case .serverSettings:
            ServerSettingView()
        case .qbLogs:
            QbLogsView()
        case .appLogs:
            AppLogsView()
        case .theme:
            ThemeSettingsView()
        case .settings:
            SettingsView()
        case .about:
            AboutShareView()
        }
    }
}

private struct ClipboardSniffBannerView: View {
    let prompt: ClipboardPromptState
    let onPasteStrings: ([String]) -> Void
    let onAcceptDetected: (ClipboardDetectionResult) -> Void
    let onDismiss: () -> Void
    @Environment(\.accessibilityReduceTransparency) private var reduceTransparency

    var body: some View {
        let content = HStack(spacing: 10) {
            Image(systemName: "doc.on.clipboard.fill")
                .font(.subheadline.weight(.semibold))
                .foregroundStyle(Color.accentColor)

            VStack(alignment: .leading, spacing: 2) {
                switch prompt {
                case .silentChange:
                    Text("剪贴板内容已更新")
                        .font(.subheadline.weight(.semibold))
                        .lineLimit(1)
                    Text("轻点粘贴解析磁力链、InfoHash 或 .torrent")
                        .font(.caption2)
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                case .detected(let result):
                    Text(result.summaryText)
                        .font(.subheadline.weight(.semibold))
                        .lineLimit(1)
                    Text(result.normalizedLinks.first ?? "")
                        .font(.caption2.monospaced())
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                }
            }

            Spacer(minLength: 4)

            switch prompt {
            case .silentChange:
                PasteButton(payloadType: String.self) { strings in
                    onPasteStrings(strings)
                }
                .labelStyle(.titleOnly)
                .buttonBorderShape(.capsule)
            case .detected(let result):
                Button("添加") {
                    onAcceptDetected(result)
                }
                .font(.caption.weight(.semibold))
                .buttonStyle(.borderedProminent)
                .buttonBorderShape(.capsule)
            }

            Button(action: onDismiss) {
                Image(systemName: "xmark")
                    .font(.caption.weight(.bold))
                    .foregroundStyle(.secondary)
                    .frame(width: 26, height: 26)
            }
            .buttonStyle(.plain)
            .accessibilityLabel("忽略剪贴板提示")
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 10)

        if reduceTransparency {
            content
                .background(Material.regular, in: Capsule())
                .overlay(Capsule().strokeBorder(Color.primary.opacity(0.12), lineWidth: 0.75))
        } else {
            content
                .glassEffect(.regular, in: Capsule())
        }
    }
}

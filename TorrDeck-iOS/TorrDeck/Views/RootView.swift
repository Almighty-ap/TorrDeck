import SwiftUI

struct RootView: View {
    @Environment(AppState.self) private var appState

    private var tabSelectionBinding: Binding<AppTab> {
        Binding(
            get: { appState.navigation.selectedTab },
            set: { newTab in
                if newTab == appState.navigation.selectedTab {
                    appState.popTabToRoot(newTab)
                } else {
                    appState.selectTab(newTab)
                }
            }
        )
    }

    var body: some View {
        @Bindable var state = appState

        ZStack {
            TabView(selection: tabSelectionBinding) {
                Tab(AppTab.data.title, systemImage: AppTab.data.systemImage, value: AppTab.data) {
                    NavigationStack(path: $state.navigation.dataPath) {
                        OverviewDashboardView()
                            .background {
                                AppBackgroundLayer(settings: appState.settings)
                            }
                            .navigationDestination(for: DataRoute.self) { route in
                                dataDestinationView(route)
                            }
                    }
                    .overlay(alignment: .bottom) {
                        clipboardBannerOverlay(for: .data)
                    }
                }

                Tab(AppTab.tools.title, systemImage: AppTab.tools.systemImage, value: AppTab.tools) {
                    NavigationStack(path: $state.navigation.toolsPath) {
                        ToolsHubView()
                            .background {
                                AppBackgroundLayer(settings: appState.settings)
                            }
                            .navigationDestination(for: ToolsRoute.self) { route in
                                toolsDestinationView(route)
                            }
                    }
                    .overlay(alignment: .bottom) {
                        clipboardBannerOverlay(for: .tools)
                    }
                }
                .badge(appState.toolsTabBadgeCount)

                Tab(AppTab.settings.title, systemImage: AppTab.settings.systemImage, value: AppTab.settings) {
                    NavigationStack(path: $state.navigation.settingsPath) {
                        SettingsHubView()
                            .background {
                                AppBackgroundLayer(settings: appState.settings)
                            }
                            .navigationDestination(for: SettingsRoute.self) { route in
                                settingsDestinationView(route)
                            }
                    }
                    .overlay(alignment: .bottom) {
                        clipboardBannerOverlay(for: .settings)
                    }
                }

                Tab(AppTab.search.title, systemImage: AppTab.search.systemImage, value: AppTab.search, role: .search) {
                    NavigationStack(path: $state.navigation.searchPath) {
                        TorrentsDashboardView()
                            .background {
                                AppBackgroundLayer(settings: appState.settings)
                            }
                            .navigationDestination(for: DataRoute.self) { route in
                                dataDestinationView(route)
                            }
                    }
                    .searchable(text: $state.searchText, prompt: "搜索名称、Hash、Tracker、分类、路径")
                    .overlay(alignment: .bottom) {
                        clipboardBannerOverlay(for: .search)
                    }
                }
                .hidden(!appState.navigation.showsSearchTab)
            }
            .tabBarMinimizeBehavior(.onScrollDown)
            .tabViewSearchActivation(.searchTabSelection)

            ToastOverlayView(toast: appState.activeToast)
                .zIndex(20)
        }
        .animation(.spring(duration: 0.3), value: appState.pendingClipboardPrompt != nil)
        .onGeometryChange(for: CGSize.self) { proxy in
            proxy.size
        } action: { newSize in
            guard newSize.width > 0, newSize.height > 0 else { return }
            appState.viewportSize = newSize
        }
        .onChange(of: appState.selectedServerID) { _, _ in
            appState.clearTorrentDetailsIfNeeded()
        }
        .onChange(of: appState.navigation.isViewingTorrents) { _, isViewing in
            if !isViewing, appState.isMultiSelectMode {
                appState.exitMultiSelectMode()
            }
        }
        .sheet(isPresented: $state.showAddTorrentSheet) {
            TorrentAddSheet()
        }
        .sheet(isPresented: $state.showPrivacySheet) {
            PrivacyPolicySheet()
                .interactiveDismissDisabled(!appState.settings.agreedPrivacyPolicy)
        }
        .onChange(of: appState.navigation.shouldPollCurrentDestination, initial: true) { _, isActive in
            appState.setPollingDestinationActive(isActive)
        }
    }

    @ViewBuilder
    private func dataDestinationView(_ route: DataRoute) -> some View {
        switch route {
        case .torrents:
            TorrentsDashboardView()
                .background {
                    AppBackgroundLayer(settings: appState.settings)
                }
        case .torrentDetail(let torrentID):
            TorrentDetailView(torrentID: torrentID)
        case .servers:
            ServersView()
                .background {
                    AppBackgroundLayer(settings: appState.settings)
                }
        case .serverSettings:
            ServerSettingView()
                .background {
                    AppBackgroundLayer(settings: appState.settings)
                }
        }
    }

    @ViewBuilder
    private func toolsDestinationView(_ route: ToolsRoute) -> some View {
        switch route {
        case .trackerDiagnostics:
            TrackerDiagnosticsView()
                .background {
                    AppBackgroundLayer(settings: appState.settings)
                }
        case .hrGuard:
            HRGuardView(
                torrents: appState.allTorrents,
                torrentsRevision: appState.torrentsRevision,
                rules: appState.settings.siteHRRules,
                accentColor: appState.settings.accentColor,
                onUpdateRules: { updatedRules in
                    appState.updateSiteHRRules(updatedRules)
                },
                onSelectTorrent: { torrent in
                    appState.openTorrentDetail(torrent.id)
                },
                onSyncShareLimits: { torrent, rule in
                    await appState.syncShareLimitsForHR(torrent: torrent, rule: rule)
                }
            )
            .background {
                AppBackgroundLayer(settings: appState.settings)
            }
        case .qbLogs:
            QbLogsView()
                .background {
                    AppBackgroundLayer(settings: appState.settings)
                }
        case .appLogs:
            AppLogsView()
                .background {
                    AppBackgroundLayer(settings: appState.settings)
                }
        case .servers:
            ServersView()
                .background {
                    AppBackgroundLayer(settings: appState.settings)
                }
        case .serverSettings:
            ServerSettingView()
                .background {
                    AppBackgroundLayer(settings: appState.settings)
                }
        }
    }

    @ViewBuilder
    private func settingsDestinationView(_ route: SettingsRoute) -> some View {
        switch route {
        case .theme:
            ThemeSettingsView()
                .background {
                    AppBackgroundLayer(settings: appState.settings)
                }
        case .appSettings:
            SettingsView()
                .background {
                    AppBackgroundLayer(settings: appState.settings)
                }
        case .servers:
            ServersView()
                .background {
                    AppBackgroundLayer(settings: appState.settings)
                }
        case .serverSettings:
            ServerSettingView()
                .background {
                    AppBackgroundLayer(settings: appState.settings)
                }
        case .about:
            AboutShareView()
                .background {
                    AppBackgroundLayer(settings: appState.settings)
                }
        }
    }

    @ViewBuilder
    private func clipboardBannerOverlay(for tab: AppTab) -> some View {
        if appState.navigation.selectedTab == tab,
           let prompt = appState.pendingClipboardPrompt {
            let bottomPadding: CGFloat = (tab == .data || tab == .search) && appState.isMultiSelectMode ? 156 : 12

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
            .padding(.bottom, bottomPadding)
            .frame(maxWidth: 480)
            .transition(.move(edge: .bottom).combined(with: .opacity))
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

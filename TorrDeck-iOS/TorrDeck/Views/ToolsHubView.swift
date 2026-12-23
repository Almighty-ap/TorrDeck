import SwiftUI

struct ToolsHubView: View {
    @Environment(AppState.self) private var appState
    @State private var quickSpeedServer: ServerConfig? = nil

    private var qbServers: [ServerConfig] {
        appState.servers.filter { $0.type == .qbittorrent }
    }

    private var enabledHRRuleCount: Int {
        appState.settings.siteHRRules.reduce(into: 0) { count, rule in
            if rule.enabled { count += 1 }
        }
    }

    private var hrGuardSubtitle: String {
        if appState.settings.siteHRRules.isEmpty {
            return "配置站点规则，跟踪保种进度与删种预警"
        }
        return "已启用 \(enabledHRRuleCount) 条站点规则 · 保种防违约"
    }

    private var quickSpeedTargetServer: ServerConfig? {
        appState.defaultQuickActionServer
    }

    private var quickSpeedSubtitle: String {
        guard let target = quickSpeedTargetServer else {
            return "添加服务器后可一键切换限速档位与定时计划"
        }
        let stats = appState.transferStateByServer[target.id] ?? ServerTransferState()
        if stats.useAltSpeedLimits {
            return "备用限速（龟速）已开启 · 一键调速与定时计划"
        }
        if stats.dlRateLimit > 0 || stats.upRateLimit > 0 {
            let dl = stats.dlRateLimit > 0 ? Formatters.speed(stats.dlRateLimit) : "不限"
            let ul = stats.upRateLimit > 0 ? Formatters.speed(stats.upRateLimit) : "不限"
            return "当前限速 ↓\(dl) ↑\(ul)"
        }
        return "一键档位、备用龟速与定时限速计划"
    }

    private var diagnosticsSubtitle: String {
        if appState.isScanningTrackers {
            if appState.trackerScanProgressTotal > 0 {
                return "扫描中 \(appState.trackerScanProgressCompleted)/\(appState.trackerScanProgressTotal)"
            }
            return "正在扫描 Tracker 状态"
        }
        if let summary = appState.trackerDiagnosticSummary {
            if summary.allIssues.isEmpty {
                return "\(summary.scannedTorrentsCount) 个种子全部健康"
            }
            return "已扫 \(summary.scannedTorrentsCount) 个 · \(summary.allIssues.count) 异常"
        }
        return "扫描红种并批量处理"
    }

    private var diagnosticsStatusPill: (text: String, tint: Color)? {
        let count = appState.trackerDiagnosticBadgeCount
        if count > 0 {
            return ("\(count) 异常", .red)
        }
        if let summary = appState.trackerDiagnosticSummary, summary.allIssues.isEmpty {
            return ("健康", .green)
        }
        return nil
    }

    private var qbLogsSubtitle: String {
        qbServers.isEmpty ? "仅支持 qBittorrent" : "查看下载器实时日志"
    }

    var body: some View {
        ScrollView {
            LazyVStack(spacing: 14) {
                VStack(alignment: .leading, spacing: 8) {
                    HubSectionHeader(title: "诊断与排查")
                    GlassContentCard(cornerRadius: 22, padding: 0) {
                        VStack(spacing: 0) {
                            NavigationLink(value: ToolsRoute.trackerDiagnostics) {
                                HubRowLabel(
                                    title: "红种与 Tracker 诊断",
                                    subtitle: diagnosticsSubtitle,
                                    systemImage: "stethoscope",
                                    tint: .red,
                                    statusPillText: diagnosticsStatusPill?.text,
                                    statusPillTint: diagnosticsStatusPill?.tint ?? .secondary
                                )
                            }
                            .buttonStyle(.plain)

                            Divider()
                                .opacity(0.25)
                                .padding(.leading, 62)

                            NavigationLink(value: ToolsRoute.hrGuard) {
                                HubRowLabel(
                                    title: "H&R 保种护航",
                                    subtitle: hrGuardSubtitle,
                                    systemImage: "shield.lefthalf.filled",
                                    tint: .orange,
                                    trailingText: appState.settings.siteHRRules.isEmpty
                                        ? "未配置"
                                        : "\(enabledHRRuleCount) 条"
                                )
                            }
                            .buttonStyle(.plain)
                        }
                    }
                }

                VStack(alignment: .leading, spacing: 8) {
                    HubSectionHeader(title: "日志中心")
                    GlassContentCard(cornerRadius: 22, padding: 0) {
                        VStack(spacing: 0) {
                            NavigationLink(value: ToolsRoute.qbLogs) {
                                HubRowLabel(
                                    title: "QB 实时日志",
                                    subtitle: qbLogsSubtitle,
                                    systemImage: "terminal",
                                    tint: .indigo,
                                    trailingText: qbServers.isEmpty ? nil : "\(qbServers.count) 台"
                                )
                            }
                            .buttonStyle(.plain)

                            Divider()
                                .opacity(0.25)
                                .padding(.leading, 62)

                            NavigationLink(value: ToolsRoute.appLogs) {
                                HubRowLabel(
                                    title: "应用日志",
                                    subtitle: "运行日志与请求记录",
                                    systemImage: "doc.text.magnifyingglass",
                                    tint: .blue,
                                    trailingText: "\(AppLogger.shared.entries.count) 条"
                                )
                            }
                            .buttonStyle(.plain)
                        }
                    }
                }

                VStack(alignment: .leading, spacing: 8) {
                    HubSectionHeader(title: "服务器运维")
                    GlassContentCard(cornerRadius: 22, padding: 0) {
                        VStack(spacing: 0) {
                            NavigationLink(value: ToolsRoute.servers) {
                                HubRowLabel(
                                    title: "服务器管理",
                                    subtitle: "添加、排序和分组服务器",
                                    systemImage: "server.rack",
                                    tint: .teal,
                                    trailingText: appState.servers.isEmpty
                                        ? "未添加"
                                        : "\(appState.connectedServerCount)/\(appState.servers.count) 在线"
                                )
                            }
                            .buttonStyle(.plain)

                            Divider()
                                .opacity(0.25)
                                .padding(.leading, 62)

                            Button {
                                if let target = quickSpeedTargetServer {
                                    quickSpeedServer = target
                                } else {
                                    appState.showToast("请先添加下载服务器", isError: true)
                                }
                            } label: {
                                HubRowLabel(
                                    title: "快捷限速与定时计划",
                                    subtitle: quickSpeedSubtitle,
                                    systemImage: "speedometer",
                                    tint: .green,
                                    trailingText: quickSpeedTargetServer?.name
                                )
                            }
                            .buttonStyle(.plain)

                            Divider()
                                .opacity(0.25)
                                .padding(.leading, 62)

                            NavigationLink(value: ToolsRoute.serverSettings) {
                                HubRowLabel(
                                    title: "服务器设置",
                                    subtitle: "全局限速、默认路径与连接数",
                                    systemImage: "slider.horizontal.3",
                                    tint: .orange,
                                    trailingText: (appState.activeServer ?? appState.servers.first)?.name
                                )
                            }
                            .buttonStyle(.plain)
                        }
                    }
                }
            }
            .padding(.horizontal, 14)
            .padding(.top, 8)
            .padding(.bottom, 28)
        }
        .scrollEdgeEffectStyle(.soft, for: .vertical)
        .navigationTitle("工具")
        .navigationBarTitleDisplayMode(.inline)
        .sheet(item: $quickSpeedServer) { server in
            QuickSpeedSheet(
                server: server,
                transferState: appState.transferStateByServer[server.id] ?? ServerTransferState(),
                preferences: nil,
                isLoadingPreferences: false,
                presets: appState.settings.speedLimitPresets,
                accentColor: appState.settings.accentColor,
                onLoadPreferences: {
                    await appState.fetchServerPreferences(serverId: server.id.uuidString)
                },
                onApplyLimits: { dl, ul in
                    await appState.applyGlobalSpeedLimits(
                        serverId: server.id.uuidString,
                        downloadLimit: dl,
                        uploadLimit: ul
                    )
                },
                onToggleAltSpeed: {
                    await appState.toggleAltSpeedLimits(serverId: server.id.uuidString)
                },
                onSaveSchedule: { updatedPrefs in
                    await appState.saveSpeedSchedule(
                        serverId: server.id.uuidString,
                        preferences: updatedPrefs
                    )
                },
                onUpdatePresets: { updatedPresets in
                    appState.updateSpeedLimitPresets(updatedPresets)
                }
            )
        }
    }
}

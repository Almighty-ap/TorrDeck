import SwiftUI

struct ToolsHubView: View {
    @Environment(AppState.self) private var appState

    private var qbServers: [ServerConfig] {
        appState.servers.filter { $0.type == .qbittorrent }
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
    }
}

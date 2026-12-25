import SwiftUI

struct OverviewDashboardView: View {
    @Environment(AppState.self) private var appState
    @Environment(\.colorScheme) private var colorScheme

    @State private var editingServer: ServerConfig? = nil
    @State private var serverToDelete: ServerConfig? = nil
    @State private var healthSheetServer: ServerConfig? = nil
    @State private var quickSpeedServer: ServerConfig? = nil

    private let metricColumns: [GridItem] = Array(
        repeating: GridItem(.flexible(), spacing: 10),
        count: 3
    )

    private var overviewSubtitle: String {
        guard !appState.servers.isEmpty else { return "" }
        let total = appState.allServersTransferState
        return "\(appState.connectedServerCount)/\(appState.servers.count) 台在线 · ↑\(Formatters.speed(total.upInfoSpeed)) ↓\(Formatters.speed(total.dlInfoSpeed))"
    }

    var body: some View {
        ScrollView {
            LazyVStack(spacing: 14) {
                if appState.servers.isEmpty {
                    emptyServersCard
                } else {
                    overallSummaryCard
                    serverSectionHeader

                    ForEach(appState.servers) { srv in
                        serverOverviewCard(for: srv)
                    }
                }
            }
            .padding(.horizontal, 14)
            .padding(.top, 8)
            .padding(.bottom, 28)
        }
        .scrollEdgeEffectStyle(.soft, for: .vertical)
        .refreshable {
            await appState.refreshAllServers(reset: true, includeAllServers: true)
        }
        .navigationTitle("数据总览")
        .navigationSubtitle(overviewSubtitle)
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            if !appState.servers.isEmpty {
                ToolbarItem(placement: .topBarTrailing) {
                    Button {
                        appState.showAddTorrentSheet = true
                    } label: {
                        Image(systemName: "plus")
                    }
                    .accessibilityLabel("添加种子")
                }

                ToolbarSpacer(.fixed, placement: .topBarTrailing)
            }

            ToolbarItem(placement: .topBarTrailing) {
                Button {
                    Task { await appState.refreshAllServers(reset: true, includeAllServers: true) }
                } label: {
                    Image(systemName: "arrow.clockwise")
                }
                .disabled(appState.servers.isEmpty)
                .accessibilityLabel("刷新全部服务器")
            }
        }
        .sheet(item: $editingServer) { srv in
            ServerEditorSheet(initial: srv)
        }
        .sheet(item: $healthSheetServer) { server in
            ServerHealthSheet(
                server: server,
                connectionState: appState.connectionStates[server.id] ?? .idle,
                transferState: appState.transferStateByServer[server.id] ?? ServerTransferState(),
                preferences: nil,
                isLoadingPreferences: false,
                hideServerAddress: appState.settings.isHideAddress,
                accentColor: appState.settings.accentColor,
                onLoadPreferences: {
                    await appState.fetchServerPreferences(serverId: server.id.uuidString)
                },
                onTestPort: {
                    await appState.testPortConnectivity(serverId: server.id.uuidString)
                },
                onOpenQuickSpeed: {
                    let target = appState.servers.first(where: { $0.id == server.id }) ?? server
                    healthSheetServer = nil
                    Task { @MainActor in
                        try? await Task.sleep(for: .milliseconds(220))
                        quickSpeedServer = target
                    }
                }
            )
        }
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
        .alert("确认删除该服务器？", isPresented: Binding(
            get: { serverToDelete != nil },
            set: { if !$0 { serverToDelete = nil } }
        )) {
            Button("删除", role: .destructive) {
                if let srv = serverToDelete {
                    appState.deleteServer(srv)
                }
            }
            Button("取消", role: .cancel) {}
        } message: {
            Text(serverToDelete?.name ?? "")
        }
    }

    private var overallSummaryCard: some View {
        let total = appState.allServersTransferState
        let onlineCount = appState.connectedServerCount
        let totalTorrents = appState.totalTorrentCount
        let activeCount = appState.totalActiveTransferCount

        return GlassContentCard(cornerRadius: 24) {
            VStack(alignment: .leading, spacing: 12) {
                VStack(alignment: .leading, spacing: 10) {
                    VStack(alignment: .leading, spacing: 2) {
                        Text("全服数据总览")
                            .font(.headline)
                            .lineLimit(1)
                        Text("\(onlineCount)/\(appState.servers.count) 台在线 · 活跃 \(activeCount) / \(totalTorrents) 种子")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                            .lineLimit(1)
                            .minimumScaleFactor(0.85)
                    }

                    HStack(spacing: 10) {
                        let badgeCount = appState.trackerDiagnosticBadgeCount
                        let redTint: Color? = badgeCount > 0 ? Color.red : nil
                        Button {
                            appState.openTrackerDiagnostics(serverID: nil, autoScan: true)
                        } label: {
                            HStack(spacing: 5) {
                                Image(systemName: "stethoscope")
                                Text(badgeCount > 0 ? "红种 \(badgeCount)" : "红种诊断")
                                    .lineLimit(1)
                            }
                            .font(.caption.weight(.semibold).monospacedDigit())
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 2)
                        }
                        .buttonStyle(.glass)
                        .tint(redTint)

                        Button {
                            appState.openServerTorrents(nil)
                        } label: {
                            HStack(spacing: 5) {
                                Image(systemName: "list.bullet")
                                Text("全部种子")
                                    .lineLimit(1)
                            }
                            .font(.caption.weight(.semibold))
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 2)
                        }
                        .buttonStyle(.glass)
                    }
                }

                HStack {
                    VStack(alignment: .leading, spacing: 3) {
                        Label("总上传速度", systemImage: "arrow.up.circle.fill")
                            .font(.caption2)
                            .foregroundStyle(.secondary)
                        Text(Formatters.speed(total.upInfoSpeed))
                            .font(.title2.bold().monospacedDigit())
                            .foregroundStyle(.green)
                    }
                    Spacer()
                    VStack(alignment: .trailing, spacing: 3) {
                        Label("总下载速度", systemImage: "arrow.down.circle.fill")
                            .font(.caption2)
                            .foregroundStyle(.secondary)
                        Text(Formatters.speed(total.dlInfoSpeed))
                            .font(.title2.bold().monospacedDigit())
                            .foregroundStyle(.blue)
                    }
                }

                Divider().opacity(0.3)

                LazyVGrid(columns: metricColumns, alignment: .leading, spacing: 10) {
                    OverviewMetricCell(title: "本次上传", value: Formatters.bytes(total.upInfoData))
                    OverviewMetricCell(title: "本次下载", value: Formatters.bytes(total.dlInfoData))
                    OverviewMetricCell(title: "总剩余空间", value: Formatters.bytes(total.freeSpaceOnDisk))
                    OverviewMetricCell(title: "累计上传", value: Formatters.bytes(total.alltimeUl))
                    OverviewMetricCell(title: "累计下载", value: Formatters.bytes(total.alltimeDl))
                    OverviewMetricCell(title: "累计分享率", value: formatRatio(uploaded: total.alltimeUl, downloaded: total.alltimeDl))
                }
            }
        }
    }

    private var serverSectionHeader: some View {
        HStack {
            Text("各服务器独立数据")
                .font(.subheadline.weight(.semibold))
            Text("\(appState.servers.count) 台")
                .font(.caption.monospacedDigit())
                .foregroundStyle(.secondary)
            Spacer()
            Button {
                appState.openServersManagement()
            } label: {
                Label("管理", systemImage: "server.rack")
                    .font(.caption)
            }
            .buttonStyle(.glass)
        }
        .padding(.horizontal, 2)
    }

    private func serverOverviewCard(for server: ServerConfig) -> some View {
        let stats = appState.transferStateByServer[server.id] ?? ServerTransferState()
        let conn = appState.connectionStates[server.id] ?? .idle
        let counts = appState.serverCountsByServer[server.id] ?? ServerTorrentCounts()
        let torrentCount = counts.total
        let activeCount = counts.activeTransfer
        let errCount = counts.errored
        let health = effectiveHealthStatus(connectionState: conn, transferState: stats)
        let serverID = server.id

        return GlassContentCard(cornerRadius: 22) {
            VStack(alignment: .leading, spacing: 10) {
                Button {
                    appState.openServerTorrents(server)
                } label: {
                    VStack(alignment: .leading, spacing: 10) {
                        HStack(spacing: 10) {
                            Image(server.type.assetImageName)
                                .resizable()
                                .frame(width: 28, height: 28)
                                .clipShape(RoundedRectangle(cornerRadius: 7, style: .continuous))

                            VStack(alignment: .leading, spacing: 2) {
                                HStack(spacing: 6) {
                                    Text(server.name)
                                        .font(.headline)
                                        .lineLimit(1)
                                    if stats.useAltSpeedLimits {
                                        Image(systemName: "tortoise.fill")
                                            .font(.caption)
                                            .foregroundStyle(.orange)
                                    }
                                }
                                Text(server.displayAddress(
                                    for: appState.activeRouteByServer[server.id],
                                    hideAddress: appState.settings.isHideAddress
                                ))
                                    .font(.caption2)
                                    .foregroundStyle(.secondary)
                                    .lineLimit(1)
                            }

                            Spacer()

                            if conn.isConnected, server.hasLocalURL, let route = appState.activeRouteByServer[server.id] {
                                Text(route.badgeLabel)
                                    .font(.caption2.weight(.semibold))
                                    .foregroundStyle(route == .local ? Color.teal : Color.indigo)
                                    .padding(.horizontal, 6)
                                    .padding(.vertical, 2)
                                    .background((route == .local ? Color.teal : Color.indigo).opacity(0.16), in: Capsule())
                            }

                            connectionBadge(conn)

                            Image(systemName: "chevron.right")
                                .font(.caption.weight(.semibold))
                                .foregroundStyle(.tertiary)
                        }

                        HStack {
                            VStack(alignment: .leading, spacing: 2) {
                                Label("上传速度", systemImage: "arrow.up")
                                    .font(.caption2)
                                    .foregroundStyle(.secondary)
                                Text(Formatters.speed(stats.upInfoSpeed))
                                    .font(.title3.bold().monospacedDigit())
                                    .foregroundStyle(.green)
                            }
                            Spacer()
                            VStack(alignment: .trailing, spacing: 2) {
                                Label("下载速度", systemImage: "arrow.down")
                                    .font(.caption2)
                                    .foregroundStyle(.secondary)
                                Text(Formatters.speed(stats.dlInfoSpeed))
                                    .font(.title3.bold().monospacedDigit())
                                    .foregroundStyle(.blue)
                            }
                        }

                        Divider().opacity(0.25)

                        LazyVGrid(columns: metricColumns, alignment: .leading, spacing: 8) {
                            OverviewMetricCell(title: "本次上传", value: Formatters.bytes(stats.upInfoData))
                            OverviewMetricCell(title: "本次下载", value: Formatters.bytes(stats.dlInfoData))
                            OverviewMetricCell(
                                title: "种子 / 活跃",
                                value: "\(torrentCount) / \(activeCount)"
                            )
                            OverviewMetricCell(title: "累计上传", value: Formatters.bytes(stats.alltimeUl))
                            OverviewMetricCell(title: "累计下载", value: Formatters.bytes(stats.alltimeDl))
                            OverviewMetricCell(title: "剩余空间", value: Formatters.bytes(stats.freeSpaceOnDisk))
                        }

                        HStack(spacing: 12) {
                            Text("累计分享率: \(formatRatio(uploaded: stats.alltimeUl, downloaded: stats.alltimeDl))")
                                .font(.caption2.monospacedDigit())
                                .foregroundStyle(.secondary)
                            if errCount > 0 {
                                Text("异常种子: \(errCount)")
                                    .font(.caption2.weight(.semibold).monospacedDigit())
                                    .foregroundStyle(.red)
                            }
                            Spacer()
                        }
                    }
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)

                Divider().opacity(0.22)

                HStack(spacing: 8) {
                    Spacer(minLength: 4)

                    quickSpeedPillButton(for: server, stats: stats)

                    ServerHealthStatusPill(
                        connectionStatus: health.connectionStatus,
                        portOpen: health.portOpen,
                        onTap: {
                            healthSheetServer = appState.servers.first(where: { $0.id == serverID }) ?? server
                        }
                    )
                    .equatable()
                }

                if case .error(let msg) = conn {
                    Divider().opacity(0.25)
                    HStack(spacing: 8) {
                        Image(systemName: "exclamationmark.triangle.fill")
                            .font(.caption)
                            .foregroundStyle(.red)
                        Text(msg)
                            .font(.caption2)
                            .foregroundStyle(.red)
                            .lineLimit(2)
                        Spacer()
                        Button("重试") {
                            Task { await appState.refreshServer(server, reset: true) }
                        }
                        .font(.caption.weight(.semibold))
                        .buttonStyle(.glass)
                    }
                }
            }
        }
        .contentShape(.contextMenuPreview, RoundedRectangle(cornerRadius: 22, style: .continuous))
        .contextMenu {
            Button {
                editingServer = server
            } label: {
                Label("编辑服务器", systemImage: "pencil")
            }

            Button {
                quickSpeedServer = server
            } label: {
                Label("快捷限速与定时计划", systemImage: "speedometer")
            }

            Button {
                healthSheetServer = server
            } label: {
                Label("连接健康与网络", systemImage: "network.badge.shield.half.filled")
            }

            Button {
                appState.openServerSettings(for: server)
            } label: {
                Label("服务器设置", systemImage: "slider.horizontal.3")
            }

            Button {
                appState.openServerTorrents(server)
            } label: {
                Label("进入种子列表", systemImage: "list.bullet")
            }

            Button {
                Task { await appState.refreshServer(server, reset: true) }
            } label: {
                Label("刷新该服务器", systemImage: "arrow.clockwise")
            }

            let serverIndex = appState.servers.firstIndex(where: { $0.id == server.id }) ?? 0
            if serverIndex > 0 || serverIndex < appState.servers.count - 1 {
                Divider()
                if serverIndex > 0 {
                    Button {
                        withAnimation(.snappy(duration: 0.22)) {
                            appState.moveServer(id: server.id, step: -1)
                        }
                    } label: {
                        Label("上移一位", systemImage: "arrow.up")
                    }
                }
                if serverIndex < appState.servers.count - 1 {
                    Button {
                        withAnimation(.snappy(duration: 0.22)) {
                            appState.moveServer(id: server.id, step: 1)
                        }
                    } label: {
                        Label("下移一位", systemImage: "arrow.down")
                    }
                }
            }

            Divider()

            Button(role: .destructive) {
                serverToDelete = server
            } label: {
                Label("删除服务器", systemImage: "trash")
            }
        }
    }

    private func effectiveHealthStatus(
        connectionState: ServerConnectionState,
        transferState: ServerTransferState
    ) -> (connectionStatus: String, portOpen: Bool?) {
        switch connectionState {
        case .connected:
            return (transferState.connectionStatus, transferState.portOpen)
        case .error:
            return ("disconnected", nil)
        case .idle, .connecting:
            return ("unknown", nil)
        }
    }

    private func quickSpeedPillButton(for server: ServerConfig, stats: ServerTransferState) -> some View {
        let isAlt = stats.useAltSpeedLimits
        let isLimited = stats.dlRateLimit > 0 || stats.upRateLimit > 0
        let tint: Color = isAlt ? Color.orange : (isLimited ? appState.settings.accentColor : Color.secondary)
        let surfaceTint: Color = isAlt ? Color.orange : (isLimited ? appState.settings.accentColor : Color.gray)
        let borderColor: Color = surfaceTint.opacity(colorScheme == .dark ? 0.34 : 0.28)
        let icon: String = isAlt ? "tortoise.fill" : (isLimited ? "gauge.with.dots.needle.67percent" : "speedometer")
        let label: String = {
            if isAlt { return "龟速模式" }
            if isLimited {
                var parts: [String] = []
                if stats.dlRateLimit > 0 { parts.append("↓\(compactLimitRate(stats.dlRateLimit))") }
                if stats.upRateLimit > 0 { parts.append("↑\(compactLimitRate(stats.upRateLimit))") }
                return parts.joined(separator: " ")
            }
            return "快捷限速"
        }()

        return Button {
            quickSpeedServer = server
        } label: {
            HStack(spacing: 4) {
                Image(systemName: icon)
                    .font(.caption2.weight(.semibold))
                Text(label)
                    .font(.caption2.weight(.semibold).monospacedDigit())
                    .lineLimit(1)
            }
            .foregroundStyle(tint)
            .padding(.horizontal, 9)
            .padding(.vertical, 4)
            .frame(minHeight: 22)
            .background(surfaceTint.opacity(0.14), in: Capsule())
            .overlay(
                Capsule()
                    .strokeBorder(borderColor, lineWidth: 0.75)
            )
            .contentShape(Capsule())
        }
        .buttonStyle(.plain)
        .accessibilityLabel("快捷限速：\(label)")
    }

    private func compactLimitRate(_ bytesPerSec: Int64) -> String {
        let mb = Double(bytesPerSec) / 1_048_576.0
        if mb >= 1.0 {
            if abs(mb - mb.rounded()) < 0.05 {
                return "\(Int(mb.rounded()))M"
            }
            return String(format: "%.1fM", mb)
        }
        let kb = max(1, Int((Double(bytesPerSec) / 1024.0).rounded()))
        return "\(kb)K"
    }

    private func connectionBadge(_ state: ServerConnectionState) -> some View {
        let dotColor: Color = switch state {
        case .connected: .green
        case .connecting: .orange
        case .error: .red
        case .idle: .secondary
        }
        let text: String = switch state {
        case .connected(let ver):
            Formatters.serverVersion(ver).isEmpty ? "在线" : Formatters.serverVersion(ver)
        case .connecting: "连接中"
        case .error: "离线"
        case .idle: "待连接"
        }

        return HStack(spacing: 5) {
            Circle()
                .fill(dotColor)
                .frame(width: 7, height: 7)
            Text(text)
                .font(.caption2.weight(.medium))
                .foregroundStyle(.secondary)
                .lineLimit(1)
        }
        .padding(.horizontal, 8)
        .padding(.vertical, 4)
        .background(dotColor.opacity(0.14), in: Capsule())
    }

    private var emptyServersCard: some View {
        GlassContentCard(cornerRadius: 24) {
            VStack(spacing: 14) {
                Image("empty")
                    .resizable()
                    .scaledToFit()
                    .frame(height: 150)
                Text("尚未添加下载服务器")
                    .font(.headline)
                Text("添加 qBittorrent 或 Transmission 后，这里会显示全部服务器的实时速率和统计数据")
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
                    .multilineTextAlignment(.center)
                Button {
                    appState.openServersManagement()
                } label: {
                    Label("前往添加服务器", systemImage: "plus.circle.fill")
                }
                .buttonStyle(.glassProminent)
            }
            .frame(maxWidth: .infinity)
            .padding(.vertical, 16)
        }
    }

    private func formatRatio(uploaded: Int64, downloaded: Int64) -> String {
        guard downloaded > 0 else {
            return uploaded > 0 ? "∞" : "0.00"
        }
        return String(format: "%.2f", Double(uploaded) / Double(downloaded))
    }
}

private struct OverviewMetricCell: View {
    let title: String
    let value: String

    var body: some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(title)
                .font(.caption2)
                .foregroundStyle(.secondary)
                .lineLimit(1)
            Text(value)
                .font(.caption.weight(.semibold).monospacedDigit())
                .lineLimit(1)
                .minimumScaleFactor(0.8)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}

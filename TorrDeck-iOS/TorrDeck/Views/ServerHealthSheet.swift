import SwiftUI

enum ServerHealthLevel: Sendable, Equatable {
    case connected
    case firewalled
    case disconnected
    case unknown

    static func resolve(connectionStatus: String, portOpen: Bool?) -> ServerHealthLevel {
        let normalized = connectionStatus
            .trimmingCharacters(in: .whitespacesAndNewlines)
            .lowercased()

        if normalized == "disconnected" || normalized == "offline" || normalized == "error" {
            return .disconnected
        }
        if let portOpen {
            return portOpen ? .connected : .firewalled
        }
        switch normalized {
        case "connected":
            return .connected
        case "firewalled":
            return .firewalled
        default:
            return .unknown
        }
    }

    var shortLabel: String {
        switch self {
        case .connected: "可连接"
        case .firewalled: "防火墙受限"
        case .disconnected: "断开"
        case .unknown: "未知"
        }
    }

    var heroTitle: String {
        switch self {
        case .connected: "入站端口畅通（可连接）"
        case .firewalled: "防火墙受限（入站受阻）"
        case .disconnected: "连接已断开"
        case .unknown: "连接状态未知"
        }
    }

    var heroDescription: String {
        switch self {
        case .connected:
            "外部 Peer 可主动连入，有利于提高保种连接率与上传效率。"
        case .firewalled:
            "未能检测到有效入站连接，请检查路由器端口转发、UPnP 或防火墙放行规则。"
        case .disconnected:
            "当前下载器处于离线或断开状态，请检查服务端运行状态与网络路由。"
        case .unknown:
            "尚未获取明确的入站端口连通结果，可点击下方按钮立即探测。"
        }
    }

    var systemImage: String {
        switch self {
        case .connected: "checkmark.shield.fill"
        case .firewalled: "exclamationmark.shield.fill"
        case .disconnected: "xmark.shield.fill"
        case .unknown: "questionmark.circle.fill"
        }
    }

    var dotColor: Color {
        switch self {
        case .connected: .green
        case .firewalled: .yellow
        case .disconnected: .red
        case .unknown: .gray
        }
    }

    func foregroundTint(for colorScheme: ColorScheme) -> Color {
        switch self {
        case .connected:
            return .green
        case .firewalled:
            return colorScheme == .dark ? .yellow : .orange
        case .disconnected:
            return .red
        case .unknown:
            return .secondary
        }
    }

    var badgeBackgroundTint: Color {
        switch self {
        case .connected: .green
        case .firewalled: .orange
        case .disconnected: .red
        case .unknown: .gray
        }
    }
}

/// 紧凑型服务器连接健康状态胶囊，专用于 `ServerOverviewCard` 等滚动列表内（不含 `.glassEffect()`）。
struct ServerHealthStatusPill: View, Equatable {
    let connectionStatus: String
    let portOpen: Bool?
    private let hasTapAction: Bool
    private let onTap: (@MainActor () -> Void)?

    @Environment(\.colorScheme) private var colorScheme

    init(
        connectionStatus: String,
        portOpen: Bool? = nil,
        onTap: (@MainActor () -> Void)? = nil
    ) {
        self.connectionStatus = connectionStatus
        self.portOpen = portOpen
        self.hasTapAction = onTap != nil
        self.onTap = onTap
    }

    nonisolated static func == (lhs: ServerHealthStatusPill, rhs: ServerHealthStatusPill) -> Bool {
        lhs.connectionStatus == rhs.connectionStatus
            && lhs.portOpen == rhs.portOpen
            && lhs.hasTapAction == rhs.hasTapAction
    }

    private var level: ServerHealthLevel {
        ServerHealthLevel.resolve(connectionStatus: connectionStatus, portOpen: portOpen)
    }

    var body: some View {
        let borderColor = level.badgeBackgroundTint.opacity(colorScheme == .dark ? 0.34 : 0.28)
        let pill = HStack(spacing: 4) {
            Circle()
                .fill(level.dotColor)
                .frame(width: 7, height: 7)
            Text(level.shortLabel)
                .font(.caption2.weight(.semibold))
                .foregroundStyle(level.foregroundTint(for: colorScheme))
                .lineLimit(1)
        }
        .padding(.horizontal, 9)
        .padding(.vertical, 4)
        .frame(minHeight: 22)
        .background(level.badgeBackgroundTint.opacity(0.14), in: Capsule())
        .overlay(
            Capsule()
                .strokeBorder(borderColor, lineWidth: 0.75)
        )
        .contentShape(Capsule())
        .fixedSize(horizontal: true, vertical: false)
        .accessibilityElement(children: .combine)
        .accessibilityLabel("网络状态：\(level.shortLabel)")

        if let onTap {
            Button(action: onTap) {
                pill
            }
            .buttonStyle(.plain)
        } else {
            pill
        }
    }
}

struct ServerHealthSheet: View {
    let server: ServerConfig
    let connectionState: ServerConnectionState
    let transferState: ServerTransferState
    let preferences: ServerPreferences?
    let isLoadingPreferences: Bool
    let hideServerAddress: Bool
    let accentColor: Color
    let onLoadPreferences: (@MainActor () async -> ServerPreferences?)?
    let onTestPort: @MainActor () async -> Bool?
    let onOpenQuickSpeed: @MainActor () -> Void

    @Environment(\.dismiss) private var dismiss
    @Environment(\.accessibilityReduceTransparency) private var reduceTransparency
    @Environment(\.colorScheme) private var colorScheme

    @State private var isTestingPort: Bool = false
    @State private var hasTestedPort: Bool = false
    @State private var testedPortOpen: Bool? = nil
    @State private var lastTestedAt: Date? = nil

    @State private var fetchedPreferences: ServerPreferences? = nil
    @State private var isFetchingPreferencesLocally: Bool = false

    private let metricColumns: [GridItem] = [
        GridItem(.flexible(), spacing: 10),
        GridItem(.flexible(), spacing: 10)
    ]

    init(
        server: ServerConfig,
        connectionState: ServerConnectionState = .connected(version: ""),
        transferState: ServerTransferState,
        preferences: ServerPreferences? = nil,
        isLoadingPreferences: Bool = false,
        hideServerAddress: Bool = false,
        accentColor: Color = .accentColor,
        onLoadPreferences: (@MainActor () async -> ServerPreferences?)? = nil,
        onTestPort: @escaping @MainActor () async -> Bool?,
        onOpenQuickSpeed: @escaping @MainActor () -> Void
    ) {
        self.server = server
        self.connectionState = connectionState
        self.transferState = transferState
        self.preferences = preferences
        self.isLoadingPreferences = isLoadingPreferences
        self.hideServerAddress = hideServerAddress
        self.accentColor = accentColor
        self.onLoadPreferences = onLoadPreferences
        self.onTestPort = onTestPort
        self.onOpenQuickSpeed = onOpenQuickSpeed
    }

    private var effectivePreferences: ServerPreferences? {
        preferences ?? fetchedPreferences
    }

    private var effectiveIsLoadingPrefs: Bool {
        isLoadingPreferences || isFetchingPreferencesLocally
    }

    private var effectiveConnectionStatus: String {
        switch connectionState {
        case .connected:
            return transferState.connectionStatus
        case .error:
            return "disconnected"
        case .idle, .connecting:
            return "unknown"
        }
    }

    private var effectivePortOpen: Bool? {
        if hasTestedPort, let testedPortOpen {
            return testedPortOpen
        }
        return transferState.portOpen
    }

    private var healthLevel: ServerHealthLevel {
        ServerHealthLevel.resolve(
            connectionStatus: effectiveConnectionStatus,
            portOpen: effectivePortOpen
        )
    }

    private var serverVersionText: String {
        if case .connected(let ver) = connectionState {
            let normalized = Formatters.serverVersion(ver)
            if !normalized.isEmpty {
                return "\(server.type.displayName) \(normalized)"
            }
        }
        return server.type.displayName
    }

    var body: some View {
        NavigationStack {
            ZStack {
                sheetBackground

                ScrollView {
                    VStack(alignment: .leading, spacing: 16) {
                        connectionHeroCard
                        networkAndEngineMetricsSection
                        speedAndScheduleSummarySection
                    }
                    .padding(.horizontal, 14)
                    .padding(.top, 10)
                    .padding(.bottom, 28)
                }
                .scrollEdgeEffectStyle(.soft, for: .vertical)
            }
            .navigationTitle("连接健康与网络")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("完成") {
                        dismiss()
                    }
                }
            }
            .task(id: server.id) {
                guard preferences == nil, let onLoadPreferences else { return }
                isFetchingPreferencesLocally = true
                let loaded = await onLoadPreferences()
                isFetchingPreferencesLocally = false
                if let loaded {
                    fetchedPreferences = loaded
                }
            }
        }
    }

    private var sheetBackground: some View {
        ZStack {
            Color(.systemGroupedBackground)
                .ignoresSafeArea()
            if !reduceTransparency {
                LinearGradient(
                    colors: [
                        accentColor.opacity(0.12),
                        .clear,
                        accentColor.opacity(0.06)
                    ],
                    startPoint: .topLeading,
                    endPoint: .bottomTrailing
                )
                .ignoresSafeArea()
                .allowsHitTesting(false)
            }
        }
    }

    // MARK: - Section 1: Connection Status Hero Card

    private var connectionHeroCard: some View {
        let tint = healthLevel.foregroundTint(for: colorScheme)

        return GlassContentCard(cornerRadius: 22) {
            VStack(alignment: .leading, spacing: 14) {
                HStack(spacing: 10) {
                    Image(server.type.assetImageName)
                        .resizable()
                        .frame(width: 32, height: 32)
                        .clipShape(RoundedRectangle(cornerRadius: 8, style: .continuous))

                    VStack(alignment: .leading, spacing: 2) {
                        Text(server.name)
                            .font(.headline)
                            .lineLimit(1)
                        Text(serverVersionText)
                            .font(.caption)
                            .foregroundStyle(.secondary)
                            .lineLimit(1)
                    }

                    Spacer(minLength: 8)

                    ServerHealthStatusPill(
                        connectionStatus: effectiveConnectionStatus,
                        portOpen: effectivePortOpen
                    )
                }

                Divider().opacity(0.28)

                HStack(alignment: .top, spacing: 12) {
                    Image(systemName: healthLevel.systemImage)
                        .font(.system(size: 22, weight: .semibold))
                        .foregroundStyle(tint)
                        .frame(width: 44, height: 44)
                        .background(
                            healthLevel.badgeBackgroundTint.opacity(0.16),
                            in: RoundedRectangle(cornerRadius: 13, style: .continuous)
                        )

                    VStack(alignment: .leading, spacing: 4) {
                        Text(healthLevel.heroTitle)
                            .font(.subheadline.weight(.semibold))
                            .foregroundStyle(.primary)
                        Text(healthLevel.heroDescription)
                            .font(.caption)
                            .foregroundStyle(.secondary)
                            .fixedSize(horizontal: false, vertical: true)
                    }
                }

                Button {
                    Task { await runPortTest() }
                } label: {
                    HStack(spacing: 8) {
                        if isTestingPort {
                            ProgressView()
                                .tint(.white)
                                .controlSize(.small)
                            Text("正在测试入站端口…")
                                .font(.subheadline.weight(.semibold))
                        } else {
                            Image(systemName: "network.badge.shield.half.filled")
                            Text("测试入站端口")
                                .font(.subheadline.weight(.semibold))
                        }
                    }
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 4)
                }
                .buttonStyle(.glassProminent)
                .disabled(isTestingPort)

                if hasTestedPort {
                    portTestResultBanner
                }
            }
        }
    }

    private var portTestResultBanner: some View {
        let icon: String
        let text: String
        let tint: Color

        if let open = testedPortOpen {
            if open {
                icon = "checkmark.circle.fill"
                text = "探测通过：入站端口开放，外网可连接"
                tint = .green
            } else {
                icon = "exclamationmark.triangle.fill"
                text = "探测受限：入站端口未开放或被防火墙拦截"
                tint = colorScheme == .dark ? .yellow : .orange
            }
        } else {
            icon = "xmark.circle.fill"
            text = "探测失败：未能获取端口测试结果，请稍后重试"
            tint = .red
        }

        return HStack(spacing: 8) {
            Image(systemName: icon)
                .font(.caption.weight(.semibold))
                .foregroundStyle(tint)
            Text(text)
                .font(.caption)
                .foregroundStyle(.primary)
                .fixedSize(horizontal: false, vertical: true)
            Spacer(minLength: 4)
            if let lastTestedAt {
                Text(Self.formatClockTime(lastTestedAt))
                    .font(.caption2.monospacedDigit())
                    .foregroundStyle(.secondary)
            }
        }
        .padding(.horizontal, 10)
        .padding(.vertical, 8)
        .background(tint.opacity(0.12), in: RoundedRectangle(cornerRadius: 11, style: .continuous))
    }

    // MARK: - Section 2: Network & Engine Metrics Grid

    private var networkAndEngineMetricsSection: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack {
                HubSectionHeader(title: "网络与引擎指标")
                Text(server.type.displayName)
                    .font(.caption2.weight(.medium))
                    .foregroundStyle(.secondary)
                    .padding(.horizontal, 4)
            }

            GlassContentCard(cornerRadius: 20) {
                VStack(alignment: .leading, spacing: 12) {
                    LazyVGrid(columns: metricColumns, spacing: 10) {
                        HealthMetricTile(
                            title: "监听端口",
                            value: listenPortDisplay,
                            systemImage: "point.3.connected.trianglepath.dotted",
                            tint: accentColor
                        )

                        HealthMetricTile(
                            title: "UPnP",
                            value: upnpDisplay,
                            systemImage: "arrow.triangle.2.circlepath",
                            tint: upnpTint
                        )

                        HealthMetricTile(
                            title: "外网 IPv4",
                            value: externalIPv4Display,
                            systemImage: hideServerAddress ? "eye.slash.fill" : "globe",
                            tint: hideServerAddress ? .secondary : .cyan
                        )

                        HealthMetricTile(
                            title: "可用磁盘空间",
                            value: freeDiskDisplay,
                            systemImage: "internaldrive",
                            tint: freeDiskTint
                        )

                        if server.type == .qbittorrent {
                            HealthMetricTile(
                                title: "DHT 节点",
                                value: "\(max(0, transferState.dhtNodes))",
                                systemImage: "network",
                                tint: .indigo
                            )

                            HealthMetricTile(
                                title: "连接 Peers",
                                value: "\(max(0, transferState.totalPeerConnections))",
                                systemImage: "person.2.fill",
                                tint: .teal
                            )

                            HealthMetricTile(
                                title: "IO 排队",
                                value: "\(max(0, transferState.queuedIoJobs))",
                                systemImage: "tray.full.fill",
                                tint: transferState.queuedIoJobs > 0 ? .orange : .green
                            )

                            HealthMetricTile(
                                title: "读缓存命中率",
                                value: String(format: "%.1f%%", max(0.0, transferState.readCacheHits)),
                                systemImage: "memorychip",
                                tint: .purple
                            )
                        }
                    }

                    if server.type == .transmission {
                        Text("DHT 节点、连接 Peers、IO 排队与读缓存命中率指标仅 qBittorrent 服务端提供。")
                            .font(.caption2)
                            .foregroundStyle(.secondary)
                    }
                }
            }
        }
    }

    private var listenPortDisplay: String {
        if effectiveIsLoadingPrefs && effectivePreferences == nil {
            return "读取中…"
        }
        guard let port = effectivePreferences?.listenPort, port > 0 else {
            return "未获取"
        }
        return "\(port)"
    }

    private var upnpDisplay: String {
        if effectiveIsLoadingPrefs && effectivePreferences == nil {
            return "读取中…"
        }
        guard let prefs = effectivePreferences else {
            return "未获取"
        }
        return prefs.upnpEnabled ? "已开启" : "已关闭"
    }

    private var upnpTint: Color {
        guard let prefs = effectivePreferences else { return .secondary }
        return prefs.upnpEnabled ? .green : .secondary
    }

    private var externalIPv4Display: String {
        if hideServerAddress {
            return "已隐藏"
        }
        let ip = transferState.lastExternalAddressV4.trimmingCharacters(in: .whitespacesAndNewlines)
        if !ip.isEmpty {
            return ip
        }
        return server.type == .transmission ? "服务端未提供" : "未上报"
    }

    private var freeDiskDisplay: String {
        transferState.freeSpaceOnDisk > 0 ? Formatters.bytes(transferState.freeSpaceOnDisk) : "未获取"
    }

    private var freeDiskTint: Color {
        let tenGiB: Int64 = 10_737_418_240
        if transferState.freeSpaceOnDisk > 0 && transferState.freeSpaceOnDisk < tenGiB {
            return .orange
        }
        return .blue
    }

    // MARK: - Section 3: Active Speed Limit & Schedule Summary

    private var speedAndScheduleSummarySection: some View {
        VStack(alignment: .leading, spacing: 8) {
            HubSectionHeader(title: "限速与定时计划")

            GlassContentCard(cornerRadius: 20) {
                VStack(alignment: .leading, spacing: 12) {
                    summaryRow(
                        icon: "gauge.with.dots.needle.67percent",
                        tint: accentColor,
                        title: "全局限速",
                        value: "↓\(Self.limitLabel(transferState.dlRateLimit)) · ↑\(Self.limitLabel(transferState.upRateLimit))"
                    )

                    Divider().opacity(0.24)

                    summaryRow(
                        icon: "tortoise.fill",
                        tint: transferState.useAltSpeedLimits ? .orange : .secondary,
                        title: "备用限速（龟速）",
                        value: altSpeedSummaryText
                    )

                    Divider().opacity(0.24)

                    summaryRow(
                        icon: "calendar.badge.clock",
                        tint: effectivePreferences?.schedulerEnabled == true ? .green : .secondary,
                        title: "定时计划",
                        value: scheduleSummaryText
                    )

                    Button {
                        onOpenQuickSpeed()
                    } label: {
                        HStack(spacing: 6) {
                            Image(systemName: "speedometer")
                            Text("打开快捷限速")
                                .font(.subheadline.weight(.semibold))
                        }
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 3)
                    }
                    .buttonStyle(.glass)
                    .padding(.top, 2)
                }
            }
        }
    }

    private func summaryRow(icon: String, tint: Color, title: String, value: String) -> some View {
        HStack(spacing: 10) {
            Image(systemName: icon)
                .font(.caption.weight(.semibold))
                .foregroundStyle(tint)
                .frame(width: 26, height: 26)
                .background(tint.opacity(0.14), in: RoundedRectangle(cornerRadius: 8, style: .continuous))

            Text(title)
                .font(.subheadline)
                .foregroundStyle(.secondary)

            Spacer(minLength: 8)

            Text(value)
                .font(.caption.weight(.semibold).monospacedDigit())
                .foregroundStyle(.primary)
                .multilineTextAlignment(.trailing)
                .lineLimit(2)
        }
    }

    private var altSpeedSummaryText: String {
        let stateLabel = transferState.useAltSpeedLimits ? "已开启" : "未开启"
        if let prefs = effectivePreferences, (prefs.altDlLimit > 0 || prefs.altUpLimit > 0) {
            return "\(stateLabel)（↓\(Self.limitLabel(prefs.altDlLimit)) ↑\(Self.limitLabel(prefs.altUpLimit))）"
        }
        return stateLabel
    }

    private var scheduleSummaryText: String {
        if effectiveIsLoadingPrefs && effectivePreferences == nil {
            return "读取中…"
        }
        guard let prefs = effectivePreferences else {
            return "未获取"
        }
        guard prefs.schedulerEnabled else {
            return "未开启"
        }
        let from = Self.formatHourMinute(prefs.scheduleFromHour, prefs.scheduleFromMinute)
        let to = Self.formatHourMinute(prefs.scheduleToHour, prefs.scheduleToMinute)
        let days = Self.formatDaysMask(prefs.scheduleDaysMask)
        return "\(from)–\(to) · \(days)"
    }

    // MARK: - Actions & Formatters

    private func runPortTest() async {
        guard !isTestingPort else { return }
        isTestingPort = true
        defer { isTestingPort = false }
        let result = await onTestPort()
        testedPortOpen = result
        hasTestedPort = true
        lastTestedAt = Date()
    }

    private static func limitLabel(_ bytesPerSec: Int64) -> String {
        bytesPerSec <= 0 ? "不限速" : Formatters.speed(bytesPerSec)
    }

    private static func formatHourMinute(_ hour: Int, _ minute: Int) -> String {
        let h = max(0, min(23, hour))
        let m = max(0, min(59, minute))
        return String(format: "%02d:%02d", h, m)
    }

    private static func formatDaysMask(_ mask: Int) -> String {
        let bits = mask & 127
        switch bits {
        case 127: return "每天"
        case 62: return "工作日"
        case 65: return "周末"
        case 0: return "未设日期"
        default:
            let names: [(Int, String)] = [
                (2, "周一"),
                (4, "周二"),
                (8, "周三"),
                (16, "周四"),
                (32, "周五"),
                (64, "周六"),
                (1, "周日")
            ]
            let picked = names.compactMap { (bits & $0.0) != 0 ? $0.1 : nil }
            return picked.joined(separator: "、")
        }
    }

    private static func formatClockTime(_ date: Date) -> String {
        let comps = Calendar.current.dateComponents([.hour, .minute, .second], from: date)
        return String(
            format: "%02d:%02d:%02d",
            comps.hour ?? 0,
            comps.minute ?? 0,
            comps.second ?? 0
        )
    }
}

private struct HealthMetricTile: View {
    let title: String
    let value: String
    let systemImage: String
    let tint: Color

    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.accessibilityReduceTransparency) private var reduceTransparency

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            HStack(spacing: 5) {
                Image(systemName: systemImage)
                    .font(.caption2.weight(.semibold))
                    .foregroundStyle(tint)
                Text(title)
                    .font(.caption2)
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
            }

            Text(value)
                .font(.subheadline.weight(.semibold).monospacedDigit())
                .foregroundStyle(.primary)
                .lineLimit(1)
                .minimumScaleFactor(0.75)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(.horizontal, 11)
        .padding(.vertical, 10)
        .background(
            RoundedRectangle(cornerRadius: 13, style: .continuous)
                .fill(tileBackground)
        )
    }

    private var tileBackground: Color {
        if reduceTransparency {
            return Color(.tertiarySystemFill)
        }
        return colorScheme == .dark ? Color.white.opacity(0.07) : Color.black.opacity(0.04)
    }
}

import SwiftUI
#if canImport(UIKit)
import UIKit
#endif

struct TorrentDetailView: View {
    @Environment(AppState.self) private var appState
    let torrentID: String

    @State private var selectedTab: Int = 0
    @State private var trackers: [TorrentTracker] = []
    @State private var peers: [TorrentPeer] = []
    @State private var sortedPeers: [TorrentPeer] = []
    @State private var files: [TorrentFileEntry] = []
    @State private var fileTree: [TorrentFileTreeNode] = []
    @State private var peerGeoMap: [String: PeerGeoInfo] = [:]
    @State private var crossSeeds: [CrossSeedMatch] = []
    @State private var lastCrossSeedFingerprint: Int? = nil

    @State private var showRenameAlert: Bool = false
    @State private var renameText: String = ""
    @State private var showLocationAlert: Bool = false
    @State private var locationText: String = ""
    @State private var showAddTrackerAlert: Bool = false
    @State private var newTrackerURL: String = ""
    @State private var editingTracker: TorrentTracker? = nil
    @State private var editTrackerNewURL: String = ""
    @State private var banCandidate: TorrentPeer? = nil

    @State private var showExportSheet: Bool = false
    @State private var exportedTorrentData: Data = Data()

    // Single-torrent share limit editor state
    private enum ShareLimitMode: Int, CaseIterable, Identifiable {
        case global = 0
        case unlimited = 1
        case custom = 2

        var id: Int { rawValue }
        var label: String {
            switch self {
            case .global: "跟随全局"
            case .unlimited: "无限制"
            case .custom: "自定义"
            }
        }
    }

    @State private var ratioMode: ShareLimitMode = .global
    @State private var customRatioText: String = "2.0"
    @State private var seedingTimeMode: ShareLimitMode = .global
    @State private var customSeedingMinutesText: String = "1440"
    @State private var isSavingShareLimit: Bool = false
    @State private var isSyncingHRShareLimits: Bool = false
    @State private var syncedShareLimitKey: String = ""

    private var torrent: TorrentItem? {
        appState.findTorrentById(torrentID)
    }

    private struct CrossSeedTaskKey: Equatable {
        let torrentID: String
        let serverID: UUID
        let serverRevision: Int
    }

    var body: some View {
        Group {
            if let t = torrent {
                let pct = min(max(t.progress, 0), 1)
                TabView(selection: $selectedTab) {
                    generalTab(t).tag(0)
                    trackersTab(t).tag(1)
                    peersTab(t).tag(2)
                    filesTab(t).tag(3)
                }
                .tabViewStyle(.page(indexDisplayMode: .never))
                .safeAreaBar(edge: .top) {
                    Picker("详情选项卡", selection: $selectedTab) {
                        Text("常规").tag(0)
                        Text("Tracker").tag(1)
                        Text("Peers").tag(2)
                        Text("文件").tag(3)
                    }
                    .pickerStyle(.segmented)
                    .padding(.horizontal, 14)
                    .padding(.vertical, 6)
                }
                .navigationTitle(t.name)
                .navigationSubtitle("\(t.state.displayName) · \(String(format: "%.1f%%", pct * 100)) · \(Formatters.bytes(t.size))")
                .navigationBarTitleDisplayMode(.inline)
                .toolbar {
                    ToolbarItem(placement: .topBarTrailing) {
                        Button {
                            Task { await loadDetails(for: t) }
                        } label: {
                            Image(systemName: "arrow.clockwise")
                        }
                    }
                }
                .task(id: selectedTab) {
                    await loadDetails(for: t)
                }
                .alert("修改种子名称", isPresented: $showRenameAlert) {
                    TextField("新名称", text: $renameText)
                    Button("确定") {
                        Task {
                            await appState.performAction(on: [t], label: "修改名称") { c, _ in
                                try await c.renameTorrent(t, newName: renameText)
                            }
                        }
                    }
                    Button("取消", role: .cancel) {}
                } message: {
                    Text("此处仅修改种子名称，或随客户端逻辑同步文件名称")
                }
                .alert("更改保存路径", isPresented: $showLocationAlert) {
                    TextField("路径", text: $locationText)
                    Button("移动文件并更改") {
                        Task {
                            await appState.performAction(on: [t], label: "更改路径") { c, items in
                                try await c.setLocation(items, location: locationText, moveFiles: true)
                            }
                        }
                    }
                    Button("取消", role: .cancel) {}
                }
                .fileExporter(
                    isPresented: $showExportSheet,
                    document: ExportedTorrentDocument(data: exportedTorrentData),
                    contentType: .data,
                    defaultFilename: "\(t.name).torrent"
                ) { result in
                    if case .success = result {
                        appState.showToast("导出种子成功!")
                    }
                }
            } else {
                ContentUnavailableView("未找到种子", systemImage: "exclamationmark.triangle")
            }
        }
        .background {
            AppBackgroundLayer(settings: appState.settings)
        }
    }

    nonisolated private static func computeCrossSeedStructureFingerprint(
        for t: TorrentItem,
        pool: [TorrentItem]
    ) -> Int {
        var hasher = Hasher()
        hasher.combine(t.id)
        hasher.combine(t.contentPath)
        hasher.combine(t.name)
        hasher.combine(t.size)
        hasher.combine(t.totalSize)
        hasher.combine(t.savePath)
        hasher.combine(pool.count)
        for item in pool {
            hasher.combine(item.id)
            hasher.combine(item.contentPath)
            hasher.combine(item.name)
            hasher.combine(item.size)
            hasher.combine(item.totalSize)
            hasher.combine(item.savePath)
        }
        return hasher.finalize()
    }

    nonisolated private static func sortPeers(
        _ peers: [TorrentPeer],
        sortIndex: Int,
        reverse: Bool
    ) -> [TorrentPeer] {
        peers.sorted { lhs, rhs in
            switch sortIndex {
            case 1:
                if lhs.upSpeed != rhs.upSpeed { return reverse ? lhs.upSpeed < rhs.upSpeed : lhs.upSpeed > rhs.upSpeed }
            case 2:
                if lhs.progress != rhs.progress { return reverse ? lhs.progress < rhs.progress : lhs.progress > rhs.progress }
            default:
                if lhs.dlSpeed != rhs.dlSpeed { return reverse ? lhs.dlSpeed < rhs.dlSpeed : lhs.dlSpeed > rhs.dlSpeed }
            }
            if lhs.ip != rhs.ip { return lhs.ip < rhs.ip }
            return lhs.port < rhs.port
        }
    }

    // MARK: - Tab 1: General

    private func generalTab(_ t: TorrentItem) -> some View {
        let crossSeedKey = CrossSeedTaskKey(
            torrentID: t.id,
            serverID: t.serverID,
            serverRevision: appState.serverTorrentsRevision[t.serverID] ?? 0
        )
        let pct = min(max(t.progress, 0), 1)
        let shareKey = "\(t.id):\(t.ratioLimit):\(t.seedingTimeLimit)"

        return ScrollView {
            VStack(spacing: 14) {
                // 1. Hero Status & Speed Card
                GlassContentCard(cornerRadius: 22) {
                    VStack(alignment: .leading, spacing: 14) {
                        HStack(alignment: .center, spacing: 10) {
                            Image(systemName: t.state.systemImage)
                                .font(.title3.weight(.semibold))
                                .foregroundStyle(t.state.tintColor)
                                .frame(width: 38, height: 38)
                                .background(t.state.tintColor.opacity(0.16), in: RoundedRectangle(cornerRadius: 12, style: .continuous))

                            VStack(alignment: .leading, spacing: 3) {
                                HStack(spacing: 6) {
                                    Text(t.state.displayName)
                                        .font(.headline.weight(.bold))
                                        .foregroundStyle(t.state.tintColor)
                                    if t.ratioLimit >= 0 {
                                        Text(String(format: "限比 %.2f", t.ratioLimit))
                                            .font(.caption2.weight(.semibold).monospacedDigit())
                                            .foregroundStyle(.orange)
                                            .padding(.horizontal, 7)
                                            .padding(.vertical, 2)
                                            .background(Color.orange.opacity(0.16), in: Capsule())
                                    }
                                }
                                Text(t.serverType.displayName + (t.category.isEmpty ? "" : " · \(t.category)"))
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                                    .lineLimit(1)
                            }

                            Spacer(minLength: 4)

                            Text(String(format: "%.1f%%", pct * 100))
                                .font(.title2.weight(.bold).monospacedDigit())
                                .foregroundStyle(.primary)
                        }

                        GeometryReader { geo in
                            ZStack(alignment: .leading) {
                                Capsule()
                                    .fill(Color.primary.opacity(0.1))
                                Capsule()
                                    .fill(
                                        LinearGradient(
                                            colors: [t.state.tintColor.opacity(0.75), t.state.tintColor],
                                            startPoint: .leading,
                                            endPoint: .trailing
                                        )
                                    )
                                    .frame(width: max(pct > 0 ? 8 : 0, geo.size.width * pct))
                            }
                        }
                        .frame(height: 8)

                        HStack(spacing: 8) {
                            heroSpeedTile(
                                title: "上传速度",
                                value: Formatters.speed(t.upSpeed),
                                icon: "arrow.up",
                                tint: .green
                            )
                            heroSpeedTile(
                                title: "下载速度",
                                value: Formatters.speed(t.dlSpeed),
                                icon: "arrow.down",
                                tint: .blue
                            )
                            heroSpeedTile(
                                title: "剩余时间",
                                value: Formatters.duration(t.eta),
                                icon: "clock",
                                tint: .secondary
                            )
                        }
                    }
                }

                // 2. Quick Controls Card
                GlassContentCard(cornerRadius: 22) {
                    VStack(spacing: 10) {
                        GlassEffectContainer(spacing: 8) {
                            HStack(spacing: 8) {
                                Button {
                                    Task {
                                        if t.state.isPausedGroup {
                                            await appState.startTorrents([t])
                                        } else {
                                            await appState.pauseTorrents([t])
                                        }
                                    }
                                } label: {
                                    HStack(spacing: 5) {
                                        Image(systemName: t.state.isPausedGroup ? "play.fill" : "pause.fill")
                                            .font(.caption.weight(.bold))
                                        Text(t.state.isPausedGroup ? "继续" : "暂停")
                                            .font(.subheadline.weight(.semibold))
                                    }
                                    .foregroundStyle(.white)
                                    .frame(maxWidth: .infinity)
                                    .padding(.vertical, 6)
                                }
                                .buttonStyle(.glassProminent)

                                Button {
                                    Task {
                                        await appState.performAction(on: [t], label: "强制开始") { c, items in
                                            try await c.setForceStart(items, enabled: !t.forceStart)
                                        }
                                    }
                                } label: {
                                    HStack(spacing: 5) {
                                        Image(systemName: "bolt.fill")
                                            .font(.caption)
                                        Text(t.forceStart ? "取消强启" : "强制继续")
                                            .font(.subheadline.weight(.medium))
                                    }
                                    .foregroundStyle(t.forceStart ? Color.orange : Color.primary)
                                    .frame(maxWidth: .infinity)
                                    .padding(.vertical, 6)
                                }
                                .buttonStyle(.glass)

                                Button {
                                    Task {
                                        await appState.performAction(on: [t], label: "重新汇报") { c, items in
                                            try await c.reannounceTorrents(items)
                                        }
                                    }
                                } label: {
                                    HStack(spacing: 5) {
                                        Image(systemName: "antenna.radiowaves.left.and.right")
                                            .font(.caption)
                                        Text("汇报")
                                            .font(.subheadline.weight(.medium))
                                    }
                                    .frame(maxWidth: .infinity)
                                    .padding(.vertical, 6)
                                }
                                .buttonStyle(.glass)
                            }
                        }

                        GlassEffectContainer(spacing: 8) {
                            HStack(spacing: 8) {
                                secondaryActionTile(title: "校验", icon: "checkmark.shield") {
                                    Task {
                                        await appState.performAction(on: [t], label: "重新校验") { c, items in
                                            try await c.recheckTorrents(items)
                                        }
                                    }
                                }
                                secondaryActionTile(title: "改名", icon: "pencil") {
                                    renameText = t.name
                                    showRenameAlert = true
                                }
                                secondaryActionTile(title: "改路径", icon: "folder") {
                                    locationText = t.savePath
                                    showLocationAlert = true
                                }
                                secondaryActionTile(title: "导出", icon: "square.and.arrow.up") {
                                    Task { await exportTorrentFile(t) }
                                }
                            }
                        }
                    }
                }

                // 2.5 H&R Guard Progress Card
                if appState.hrRuleIndex.hasRules {
                    let hrEvaluation = appState.evaluateHR(for: t)
                    if hrEvaluation.state != .untracked {
                        HRDetailProgressCard(
                            evaluation: hrEvaluation,
                            isSyncing: isSyncingHRShareLimits,
                            onSyncShareLimits: hrEvaluation.matchedRule.map { rule in
                                {
                                    guard !isSyncingHRShareLimits else { return }
                                    isSyncingHRShareLimits = true
                                    Task {
                                        await appState.syncShareLimitsForHR(torrent: t, rule: rule)
                                        isSyncingHRShareLimits = false
                                    }
                                }
                            }
                        )
                    }
                }

                // 3. Single-Torrent Share Ratio & Seeding Limit Card
                shareLimitCard(t)

                // 4. Key Metrics 2x2 Grid
                LazyVGrid(columns: [GridItem(.flexible(), spacing: 10), GridItem(.flexible(), spacing: 10)], spacing: 10) {
                    metricGridCard(
                        title: "已上传 / 已下载",
                        value: Formatters.bytes(t.uploaded),
                        subtitle: "下载 \(Formatters.bytes(t.downloaded))",
                        icon: "arrow.up.arrow.down",
                        tint: .green
                    )
                    metricGridCard(
                        title: "分享比率",
                        value: String(format: "%.3f", t.ratio),
                        subtitle: shareLimitSummaryText(t),
                        icon: "chart.line.uptrend.xyaxis",
                        tint: (t.ratioLimit >= 0 && t.ratio >= t.ratioLimit) ? .orange : .purple
                    )
                    metricGridCard(
                        title: "种子大小",
                        value: Formatters.bytes(t.size),
                        subtitle: "总计 \(Formatters.bytes(t.totalSize))",
                        icon: "internaldrive",
                        tint: .blue
                    )
                    metricGridCard(
                        title: "做种 / 下载人数",
                        value: "\(t.numSeeds) / \(t.numLeechs)",
                        subtitle: "总计 \(t.numComplete) / \(t.numIncomplete)",
                        icon: "person.2.fill",
                        tint: .teal
                    )
                }

                // 5. Detailed Metadata Card
                GlassContentCard(cornerRadius: 22) {
                    VStack(alignment: .leading, spacing: 10) {
                        Label("详细信息", systemImage: "info.circle.fill")
                            .font(.subheadline.weight(.semibold))
                            .foregroundStyle(.secondary)

                        infoRow("添加时间", Formatters.timestamp(t.addedOn))
                        Divider().opacity(0.22)
                        infoRow("完成时间", Formatters.timestamp(t.completionOn))
                        Divider().opacity(0.22)
                        infoRow("活跃 / 做种时长", "\(Formatters.duration(t.timeActive)) / \(Formatters.duration(t.seedingTime))")
                        Divider().opacity(0.22)
                        copyableInfoRow("保存路径", t.savePath)
                        Divider().opacity(0.22)
                        copyableInfoRow("Hash", t.hash, monospaced: true)
                        if !t.comment.isEmpty {
                            Divider().opacity(0.22)
                            copyableInfoRow("种子注释", t.comment)
                        }
                        if !crossSeeds.isEmpty {
                            Divider().opacity(0.22)
                            infoRow("同站点辅种", "\(crossSeeds.count) 个 (\(crossSeeds.map(\.torrent.trackerDomain).joined(separator: ", ")))")
                        }
                    }
                }

                // 6. Advanced Options & Queue Card
                GlassContentCard(cornerRadius: 22) {
                    VStack(alignment: .leading, spacing: 10) {
                        Label("高级选项与队列", systemImage: "slider.horizontal.3")
                            .font(.subheadline.weight(.semibold))
                            .foregroundStyle(.secondary)

                        if t.serverType == .qbittorrent {
                            Toggle("自动种子管理 (AutoTMM)", isOn: Binding(
                                get: { t.autoTmm },
                                set: { newVal in
                                    Task {
                                        await appState.performAction(on: [t], label: "自动种子管理") { c, items in
                                            try await c.setAutoManagement(items, enabled: newVal)
                                        }
                                    }
                                }
                            ))
                            Divider().opacity(0.2)
                            Toggle("超级做种", isOn: Binding(
                                get: { t.superSeeding },
                                set: { newVal in
                                    Task {
                                        await appState.performAction(on: [t], label: "超级做种") { c, items in
                                            try await c.setSuperSeeding(items, enabled: newVal)
                                        }
                                    }
                                }
                            ))
                            Divider().opacity(0.2)
                            Toggle("按顺序下载", isOn: Binding(
                                get: { t.sequentialDownload },
                                set: { _ in
                                    Task {
                                        await appState.performAction(on: [t], label: "按顺序下载") { c, items in
                                            try await c.toggleSequentialDownload(items)
                                        }
                                    }
                                }
                            ))
                            Divider().opacity(0.2)
                            Toggle("先下载首尾文件块", isOn: Binding(
                                get: { t.firstLastPiecePrio },
                                set: { _ in
                                    Task {
                                        await appState.performAction(on: [t], label: "先下载首尾文件块") { c, items in
                                            try await c.toggleFirstLastPiecePrio(items)
                                        }
                                    }
                                }
                            ))
                            Divider().opacity(0.25)
                        }

                        VStack(alignment: .leading, spacing: 8) {
                            Text("调整队列位置")
                                .font(.caption.weight(.medium))
                                .foregroundStyle(.secondary)
                            GlassEffectContainer(spacing: 8) {
                                HStack(spacing: 8) {
                                    queueButton(t, title: "置顶", icon: "arrow.up.to.line", action: .top)
                                    queueButton(t, title: "上移", icon: "arrow.up", action: .up)
                                    queueButton(t, title: "下移", icon: "arrow.down", action: .down)
                                    queueButton(t, title: "置底", icon: "arrow.down.to.line", action: .bottom)
                                }
                            }
                        }
                    }
                }
            }
            .padding(14)
        }
        .scrollEdgeEffectStyle(.soft, for: .vertical)
        .task(id: crossSeedKey) {
            let target = t
            let serverPool = appState.torrentsByServer[target.serverID] ?? []
            let previousFingerprint = lastCrossSeedFingerprint
            let outcome = await Task.detached(priority: .utility) { () -> (Int, [CrossSeedMatch])? in
                let fingerprint = Self.computeCrossSeedStructureFingerprint(for: target, pool: serverPool)
                if let previousFingerprint, previousFingerprint == fingerprint {
                    return nil
                }
                let matches = TorrentEngine.findCrossSeeds(for: [target], within: serverPool)
                return (fingerprint, matches)
            }.value
            guard !Task.isCancelled, let (fingerprint, matches) = outcome else { return }
            lastCrossSeedFingerprint = fingerprint
            crossSeeds = matches
        }
        .onAppear {
            syncShareLimitDraftIfNeeded(for: t, key: shareKey)
        }
        .onChange(of: shareKey) { _, newKey in
            syncShareLimitDraftIfNeeded(for: t, key: newKey)
        }
    }

    private func shareLimitCard(_ t: TorrentItem) -> some View {
        let ratioPresets: [Double] = [0.5, 1.0, 1.5, 2.0, 3.0, 5.0]
        let timePresets: [(String, Int64)] = [("12h", 720), ("24h", 1440), ("72h", 4320), ("7d", 10080)]

        return GlassContentCard(cornerRadius: 22) {
            VStack(alignment: .leading, spacing: 12) {
                HStack {
                    Label("分享率与做种限制", systemImage: "shield.lefthalf.filled")
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(.primary)
                    Spacer()
                    Text(shareLimitSummaryText(t))
                        .font(.caption2.weight(.semibold).monospacedDigit())
                        .foregroundStyle(t.ratioLimit >= 0 ? Color.orange : Color.secondary)
                        .padding(.horizontal, 8)
                        .padding(.vertical, 3)
                        .background(
                            (t.ratioLimit >= 0 ? Color.orange : Color.primary).opacity(0.12),
                            in: Capsule()
                        )
                }

                VStack(alignment: .leading, spacing: 8) {
                    Text("最大分享比率")
                        .font(.caption.weight(.medium))
                        .foregroundStyle(.secondary)

                    Picker("分享率模式", selection: $ratioMode) {
                        ForEach(ShareLimitMode.allCases) { mode in
                            Text(mode.label).tag(mode)
                        }
                    }
                    .pickerStyle(.segmented)

                    if ratioMode == .custom {
                        ScrollView(.horizontal, showsIndicators: false) {
                            HStack(spacing: 6) {
                                ForEach(ratioPresets, id: \.self) { preset in
                                    let formatted = String(format: "%.1f", preset)
                                    let isSelected = abs((Double(customRatioText) ?? -99) - preset) < 0.001
                                    Button(formatted) {
                                        customRatioText = formatted
                                    }
                                    .font(.caption.weight(.semibold).monospacedDigit())
                                    .padding(.horizontal, 10)
                                    .padding(.vertical, 5)
                                    .foregroundStyle(isSelected ? Color.white : Color.primary)
                                    .background(
                                        isSelected ? Color.accentColor : Color.primary.opacity(0.08),
                                        in: Capsule()
                                    )
                                    .buttonStyle(.plain)
                                }
                            }
                        }

                        HStack {
                            Text("分享率上限")
                                .font(.caption)
                                .foregroundStyle(.secondary)
                            Spacer()
                            TextField("例如 2.0", text: $customRatioText)
                                .keyboardType(.decimalPad)
                                .multilineTextAlignment(.trailing)
                                .font(.subheadline.monospacedDigit())
                                .frame(width: 110)
                                .padding(.horizontal, 10)
                                .padding(.vertical, 6)
                                .background(Color.primary.opacity(0.07), in: RoundedRectangle(cornerRadius: 10, style: .continuous))
                        }
                    }
                }

                Divider().opacity(0.22)

                VStack(alignment: .leading, spacing: 8) {
                    Text(t.serverType == .transmission ? "最长空闲做种时间" : "最长做种时间")
                        .font(.caption.weight(.medium))
                        .foregroundStyle(.secondary)

                    Picker("做种时间模式", selection: $seedingTimeMode) {
                        ForEach(ShareLimitMode.allCases) { mode in
                            Text(mode.label).tag(mode)
                        }
                    }
                    .pickerStyle(.segmented)

                    if seedingTimeMode == .custom {
                        ScrollView(.horizontal, showsIndicators: false) {
                            HStack(spacing: 6) {
                                ForEach(timePresets, id: \.1) { title, minutes in
                                    let isSelected = Int64(customSeedingMinutesText) == minutes
                                    Button(title) {
                                        customSeedingMinutesText = "\(minutes)"
                                    }
                                    .font(.caption.weight(.semibold).monospacedDigit())
                                    .padding(.horizontal, 10)
                                    .padding(.vertical, 5)
                                    .foregroundStyle(isSelected ? Color.white : Color.primary)
                                    .background(
                                        isSelected ? Color.accentColor : Color.primary.opacity(0.08),
                                        in: Capsule()
                                    )
                                    .buttonStyle(.plain)
                                }
                            }
                        }

                        HStack {
                            Text("时长上限 (分钟)")
                                .font(.caption)
                                .foregroundStyle(.secondary)
                            Spacer()
                            TextField("例如 1440", text: $customSeedingMinutesText)
                                .keyboardType(.numberPad)
                                .multilineTextAlignment(.trailing)
                                .font(.subheadline.monospacedDigit())
                                .frame(width: 110)
                                .padding(.horizontal, 10)
                                .padding(.vertical, 6)
                                .background(Color.primary.opacity(0.07), in: RoundedRectangle(cornerRadius: 10, style: .continuous))
                        }
                    }
                }

                Button {
                    Task { await applyShareLimits(for: t) }
                } label: {
                    HStack(spacing: 6) {
                        if isSavingShareLimit {
                            ProgressView()
                                .tint(.white)
                                .controlSize(.small)
                        } else {
                            Image(systemName: "checkmark.circle.fill")
                                .font(.subheadline)
                        }
                        Text("应用分享率限制")
                            .font(.subheadline.weight(.semibold))
                    }
                    .foregroundStyle(.white)
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 6)
                }
                .buttonStyle(.glassProminent)
                .disabled(isSavingShareLimit)
            }
        }
    }

    private func syncShareLimitDraftIfNeeded(for t: TorrentItem, key: String) {
        guard syncedShareLimitKey != key else { return }
        syncedShareLimitKey = key
        if t.ratioLimit >= 0 {
            ratioMode = .custom
            customRatioText = String(format: "%.2f", t.ratioLimit)
        } else if t.ratioLimit == -1 {
            ratioMode = .unlimited
        } else {
            ratioMode = .global
        }

        if t.seedingTimeLimit >= 0 {
            seedingTimeMode = .custom
            customSeedingMinutesText = "\(t.seedingTimeLimit)"
        } else if t.seedingTimeLimit == -1 {
            seedingTimeMode = .unlimited
        } else {
            seedingTimeMode = .global
        }
    }

    private func applyShareLimits(for t: TorrentItem) async {
        let resolvedRatio: Double
        switch ratioMode {
        case .global:
            resolvedRatio = -2
        case .unlimited:
            resolvedRatio = -1
        case .custom:
            let trimmed = customRatioText.trimmingCharacters(in: .whitespacesAndNewlines)
            guard let parsed = Double(trimmed), parsed >= 0 else {
                appState.showToast("请输入有效的分享率上限（>= 0）", isError: true)
                return
            }
            resolvedRatio = parsed
        }

        let resolvedMinutes: Int64
        switch seedingTimeMode {
        case .global:
            resolvedMinutes = -2
        case .unlimited:
            resolvedMinutes = -1
        case .custom:
            let trimmed = customSeedingMinutesText.trimmingCharacters(in: .whitespacesAndNewlines)
            guard let parsed = Int64(trimmed), parsed >= 0 else {
                appState.showToast("请输入有效的做种时长（>= 0 分钟）", isError: true)
                return
            }
            resolvedMinutes = parsed
        }

        isSavingShareLimit = true
        defer { isSavingShareLimit = false }
        await appState.performAction(on: [t], label: "设置分享率限制") { c, items in
            try await c.setShareLimits(items, ratioLimit: resolvedRatio, seedingTimeMinutes: resolvedMinutes)
        }
    }

    private func shareLimitSummaryText(_ t: TorrentItem) -> String {
        let ratioPart: String
        if t.ratioLimit >= 0 {
            ratioPart = String(format: "限比 %.2f", t.ratioLimit)
        } else if t.ratioLimit == -1 {
            ratioPart = "比率不限"
        } else {
            ratioPart = "跟随全局"
        }

        if t.seedingTimeLimit >= 0 {
            let mins = t.seedingTimeLimit
            let timePart = mins % 60 == 0 && mins >= 60 ? "\(mins / 60)h" : "\(mins)m"
            return "\(ratioPart) · \(timePart)"
        }
        return ratioPart
    }

    private func heroSpeedTile(title: String, value: String, icon: String, tint: Color) -> some View {
        VStack(alignment: .leading, spacing: 4) {
            HStack(spacing: 4) {
                Image(systemName: icon)
                    .font(.caption2.weight(.bold))
                    .foregroundStyle(tint)
                Text(title)
                    .font(.caption2)
                    .foregroundStyle(.secondary)
            }
            Text(value)
                .font(.subheadline.weight(.bold).monospacedDigit())
                .foregroundStyle(tint == .secondary ? Color.primary : tint)
                .lineLimit(1)
                .minimumScaleFactor(0.8)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(.horizontal, 10)
        .padding(.vertical, 8)
        .background(Color.primary.opacity(0.06), in: RoundedRectangle(cornerRadius: 12, style: .continuous))
    }

    private func secondaryActionTile(title: String, icon: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            VStack(spacing: 4) {
                Image(systemName: icon)
                    .font(.subheadline.weight(.medium))
                Text(title)
                    .font(.caption2.weight(.medium))
            }
            .foregroundStyle(.primary)
            .frame(maxWidth: .infinity)
            .padding(.vertical, 5)
        }
        .buttonStyle(.glass)
        .buttonBorderShape(.roundedRectangle(radius: 13))
    }

    private func metricGridCard(title: String, value: String, subtitle: String, icon: String, tint: Color) -> some View {
        GlassContentCard(cornerRadius: 18) {
            VStack(alignment: .leading, spacing: 6) {
                HStack(spacing: 6) {
                    Image(systemName: icon)
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(tint)
                        .frame(width: 24, height: 24)
                        .background(tint.opacity(0.16), in: Circle())
                    Text(title)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                }
                Text(value)
                    .font(.headline.weight(.bold).monospacedDigit())
                    .lineLimit(1)
                    .minimumScaleFactor(0.8)
                Text(subtitle)
                    .font(.caption2.monospacedDigit())
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
    }

    private func queueButton(_ t: TorrentItem, title: String, icon: String, action: QueueAction) -> some View {
        Button {
            Task { await queueAction(t, action) }
        } label: {
            VStack(spacing: 4) {
                Image(systemName: icon)
                    .font(.caption.weight(.semibold))
                Text(title)
                    .font(.caption2.weight(.medium))
            }
            .foregroundStyle(.primary)
            .frame(maxWidth: .infinity)
            .padding(.vertical, 4)
        }
        .buttonStyle(.glass)
        .buttonBorderShape(.roundedRectangle(radius: 12))
    }

    private func infoRow(_ title: String, _ value: String) -> some View {
        HStack(alignment: .top, spacing: 10) {
            Text(title)
                .font(.caption)
                .foregroundStyle(.secondary)
                .frame(width: 92, alignment: .leading)
            Text(value)
                .font(.caption.monospacedDigit())
                .textSelection(.enabled)
            Spacer(minLength: 0)
        }
    }

    private func copyableInfoRow(_ title: String, _ value: String, monospaced: Bool = false) -> some View {
        HStack(alignment: .top, spacing: 8) {
            Text(title)
                .font(.caption)
                .foregroundStyle(.secondary)
                .frame(width: 92, alignment: .leading)
            Text(value)
                .font(monospaced ? .caption.monospaced() : .caption.monospacedDigit())
                .textSelection(.enabled)
            Spacer(minLength: 4)
            Button {
                #if canImport(UIKit)
                UIPasteboard.general.string = value
                #endif
                appState.showToast("已复制\(title)")
            } label: {
                Image(systemName: "doc.on.doc")
                    .font(.caption2)
                    .foregroundStyle(.secondary)
                    .padding(5)
                    .background(Color.primary.opacity(0.07), in: Circle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel("复制\(title)")
        }
    }

    // MARK: - Tab 2: Trackers

    private func trackersTab(_ t: TorrentItem) -> some View {
        ScrollView {
            LazyVStack(spacing: 10) {
                GlassEffectContainer(spacing: 10) {
                    HStack {
                        Button {
                            newTrackerURL = ""
                            showAddTrackerAlert = true
                        } label: {
                            Label("添加 Tracker", systemImage: "plus.circle.fill")
                        }
                        .buttonStyle(.glassProminent)

                        Spacer()

                        Button {
                            Task {
                                await appState.performAction(on: [t], label: "重新汇报") { c, items in
                                    try await c.reannounceTorrents(items)
                                }
                                await loadDetails(for: t)
                            }
                        } label: {
                            Label("重新汇报", systemImage: "antenna.radiowaves.left.and.right")
                        }
                        .buttonStyle(.glass)
                    }
                }

                if trackers.isEmpty {
                    GlassContentCard {
                        Text("暂无 Tracker 数据")
                            .foregroundStyle(.secondary)
                            .frame(maxWidth: .infinity)
                    }
                } else {
                    ForEach(trackers) { tr in
                        GlassContentCard(cornerRadius: 16) {
                            VStack(alignment: .leading, spacing: 6) {
                                HStack {
                                    Text(tr.statusText)
                                        .font(.caption2.bold())
                                        .padding(.horizontal, 7)
                                        .padding(.vertical, 3)
                                        .background(tr.status == 2 ? Color.green.opacity(0.18) : Color.orange.opacity(0.18), in: Capsule())
                                        .foregroundStyle(tr.status == 2 ? .green : .orange)
                                    Text("Tier \(tr.tier)")
                                        .font(.caption2)
                                        .foregroundStyle(.secondary)
                                    Spacer()
                                    Text("做种 \(tr.numSeeds) · 下载 \(tr.numLeeches) · 同伴 \(tr.numPeers)")
                                        .font(.caption2.monospacedDigit())
                                        .foregroundStyle(.secondary)
                                }

                                Text(tr.url)
                                    .font(.caption.monospaced())
                                    .textSelection(.enabled)

                                if !tr.msg.isEmpty {
                                    Text(tr.msg)
                                        .font(.caption2)
                                        .foregroundStyle(.secondary)
                                }

                                HStack {
                                    Button("复制") {
                                        UIPasteboard.general.string = tr.url
                                        appState.showToast("tracker已复制")
                                    }
                                    .font(.caption)
                                    .buttonStyle(.glass)

                                    Button("编辑") {
                                        editingTracker = tr
                                        editTrackerNewURL = tr.url
                                    }
                                    .font(.caption)
                                    .buttonStyle(.glass)

                                    Spacer()

                                    Button("删除", role: .destructive) {
                                        Task {
                                            guard let cli = appState.client(for: t.serverID) else { return }
                                            do {
                                                try await cli.removeTrackers(from: t, urls: [tr.url], trackerIds: tr.trId.map { [$0] } ?? [])
                                                AppLogger.shared.info("Tracker", "已删除 Tracker: \(TrackerDiagnosticsEngine.redactTrackerURL(tr.url))")
                                                await loadDetails(for: t)
                                                appState.showToast("删除 tracker 成功")
                                            } catch {
                                                AppLogger.shared.error("Tracker", "删除 Tracker 失败: \(error.localizedDescription)")
                                                appState.showToast("删除 tracker 失败: \(error.localizedDescription)", isError: true)
                                            }
                                        }
                                    }
                                    .font(.caption)
                                    .buttonStyle(.glass)
                                }
                            }
                        }
                    }
                }
            }
            .padding(14)
        }
        .scrollEdgeEffectStyle(.soft, for: .vertical)
        .alert("添加 Tracker", isPresented: $showAddTrackerAlert) {
            TextField("Tracker URL", text: $newTrackerURL)
            Button("添加") {
                Task {
                    guard let cli = appState.client(for: t.serverID) else { return }
                    let urls = newTrackerURL.split(whereSeparator: \.isNewline).map(String.init).filter { !$0.isEmpty }
                    do {
                        try await cli.addTrackers(to: t, urls: urls)
                        AppLogger.shared.info("Tracker", "已添加 \(urls.count) 条 Tracker 到 \(t.name)")
                        await loadDetails(for: t)
                        appState.showToast("添加 tracker 成功")
                    } catch {
                        AppLogger.shared.error("Tracker", "添加 Tracker 失败: \(error.localizedDescription)")
                        appState.showToast("添加 tracker 失败: \(error.localizedDescription)", isError: true)
                    }
                }
            }
            Button("取消", role: .cancel) {}
        }
        .alert("编辑 Tracker", isPresented: Binding(
            get: { editingTracker != nil },
            set: { if !$0 { editingTracker = nil } }
        )) {
            TextField("新 Tracker URL", text: $editTrackerNewURL)
            Button("保存") {
                if let orig = editingTracker {
                    Task {
                        guard let cli = appState.client(for: t.serverID) else { return }
                        do {
                            try await cli.editTracker(on: t, origUrl: orig.url, newUrl: editTrackerNewURL, trackerId: orig.trId)
                            AppLogger.shared.info(
                                "Tracker",
                                "已修改 Tracker: \(TrackerDiagnosticsEngine.redactTrackerURL(orig.url)) -> \(TrackerDiagnosticsEngine.redactTrackerURL(editTrackerNewURL))"
                            )
                            await loadDetails(for: t)
                            appState.showToast("修改 tracker 成功")
                        } catch {
                            AppLogger.shared.error("Tracker", "修改 Tracker 失败: \(error.localizedDescription)")
                            appState.showToast("修改 tracker 失败: \(error.localizedDescription)", isError: true)
                        }
                    }
                }
            }
            Button("取消", role: .cancel) {}
        }
    }

    // MARK: - Tab 3: Peers

    private func peersTab(_ t: TorrentItem) -> some View {
        ScrollView {
            LazyVStack(spacing: 10) {
                HStack {
                    Picker("Peer 排序", selection: Binding(
                        get: { appState.settings.peerSortIndex },
                        set: { appState.settings.peerSortIndex = $0; appState.saveSettings() }
                    )) {
                        Text("上传速度").tag(1)
                        Text("下载速度").tag(0)
                        Text("进度").tag(2)
                    }
                    .pickerStyle(.segmented)

                    Button {
                        appState.settings.peerReverseOrder.toggle()
                        appState.saveSettings()
                    } label: {
                        Image(systemName: "arrow.up.arrow.down")
                    }
                    .buttonStyle(.glass)
                }

                if sortedPeers.isEmpty {
                    GlassContentCard {
                        Text("当前无活跃 Peer 连接")
                            .foregroundStyle(.secondary)
                            .frame(maxWidth: .infinity)
                    }
                } else {
                    ForEach(sortedPeers) { peer in
                        let geo = peerGeoMap[peer.ip]
                        GlassContentCard(cornerRadius: 16) {
                            VStack(alignment: .leading, spacing: 6) {
                                HStack {
                                    Text(Formatters.peerEndpoint(ip: peer.ip, port: peer.port))
                                        .font(.subheadline.weight(.semibold).monospacedDigit())
                                    Spacer()
                                    Text("\(Int(peer.progress * 100))%")
                                        .font(.caption.monospacedDigit())
                                        .foregroundStyle(.secondary)
                                }

                                HStack {
                                    Text(peer.client.isEmpty ? "未知客户端" : peer.client)
                                        .font(.caption)
                                        .foregroundStyle(.secondary)
                                    if !peer.flags.isEmpty {
                                        Text("[\(peer.flags)]")
                                            .font(.caption2.monospaced())
                                            .foregroundStyle(.secondary)
                                    }
                                    Spacer()
                                    Text("↑ \(Formatters.speed(peer.upSpeed)) · ↓ \(Formatters.speed(peer.dlSpeed))")
                                        .font(.caption.monospacedDigit())
                                }

                                HStack {
                                    if !appState.settings.enablePeerGeoLookup {
                                        Text(peer.country.isEmpty ? "归属地查询已关闭" : peer.country)
                                            .font(.caption2)
                                            .foregroundStyle(.secondary)
                                    } else if let geo {
                                        Text(geo.summaryText.isEmpty ? "地址查询无结果" : geo.summaryText)
                                            .font(.caption2)
                                            .foregroundStyle(.blue)
                                    } else {
                                        Text(peer.country.isEmpty ? "详细地址查询中..." : peer.country)
                                            .font(.caption2)
                                            .foregroundStyle(.secondary)
                                            .task(id: peer.ip) {
                                                guard appState.settings.enablePeerGeoLookup else { return }
                                                if let fetched = await IPGeoService.shared.lookup(ip: peer.ip) {
                                                    peerGeoMap[peer.ip] = fetched
                                                }
                                            }
                                    }
                                    Spacer()
                                    if t.serverType == .qbittorrent {
                                        Button("禁止 IP", role: .destructive) {
                                            banCandidate = peer
                                        }
                                        .font(.caption2)
                                        .buttonStyle(.glass)
                                    }
                                }
                            }
                        }
                    }
                }
            }
            .padding(14)
        }
        .scrollEdgeEffectStyle(.soft, for: .vertical)
        .onChange(of: appState.settings.peerSortIndex) { _, newIndex in
            sortedPeers = Self.sortPeers(peers, sortIndex: newIndex, reverse: appState.settings.peerReverseOrder)
        }
        .onChange(of: appState.settings.peerReverseOrder) { _, newReverse in
            sortedPeers = Self.sortPeers(peers, sortIndex: appState.settings.peerSortIndex, reverse: newReverse)
        }
        .alert("确认禁止该IP地址?", isPresented: Binding(
            get: { banCandidate != nil },
            set: { if !$0 { banCandidate = nil } }
        )) {
            Button("确认禁止", role: .destructive) {
                if let p = banCandidate, let cli = appState.client(for: t.serverID) {
                    let endpoint = Formatters.peerEndpoint(ip: p.ip, port: p.port)
                    Task {
                        do {
                            try await cli.banPeer(ipPort: endpoint)
                            appState.showToast("禁用Peers成功, IP: \(p.ip)")
                            await loadDetails(for: t)
                        } catch {
                            appState.showToast("禁用Peers失败: \(error.localizedDescription)", isError: true)
                        }
                    }
                }
            }
            Button("取消", role: .cancel) {}
        } message: {
            Text(banCandidate.map { Formatters.peerEndpoint(ip: $0.ip, port: $0.port) } ?? "")
        }
    }

    // MARK: - Tab 4: Files Tree

    private func filesTab(_ t: TorrentItem) -> some View {
        ScrollView {
            LazyVStack(spacing: 8) {
                if fileTree.isEmpty {
                    GlassContentCard {
                        Text("暂无文件列表信息")
                            .foregroundStyle(.secondary)
                            .frame(maxWidth: .infinity)
                    }
                } else {
                    ForEach(fileTree) { node in
                        FileTreeNodeRow(node: node, depth: 0) { indices, priority in
                            Task {
                                guard let cli = appState.client(for: t.serverID) else { return }
                                do {
                                    try await cli.setFilesPriority(on: t, fileIndices: indices, priority: priority)
                                    appState.showToast("更改文件优先级成功")
                                    await loadDetails(for: t)
                                } catch {
                                    appState.showToast("更改文件优先级失败: \(error.localizedDescription)", isError: true)
                                }
                            }
                        }
                    }
                }
            }
            .padding(14)
        }
        .scrollEdgeEffectStyle(.soft, for: .vertical)
    }

    private func loadDetails(for t: TorrentItem) async {
        guard let cli = appState.client(for: t.serverID) else { return }
        switch selectedTab {
        case 1:
            if let list = try? await cli.fetchTrackers(for: t) { trackers = list }
        case 2:
            if let list = try? await cli.fetchPeers(for: t) {
                guard !Task.isCancelled else { return }
                peers = list
                let capturedSortIndex = appState.settings.peerSortIndex
                let capturedReverse = appState.settings.peerReverseOrder
                let sorted = await Task.detached(priority: .userInitiated) {
                    Self.sortPeers(list, sortIndex: capturedSortIndex, reverse: capturedReverse)
                }.value
                guard !Task.isCancelled,
                      peers == list,
                      appState.settings.peerSortIndex == capturedSortIndex,
                      appState.settings.peerReverseOrder == capturedReverse else { return }
                sortedPeers = sorted
            }
        case 3:
            if let list = try? await cli.fetchFiles(for: t) {
                guard !Task.isCancelled else { return }
                if list != files || (fileTree.isEmpty && !list.isEmpty) {
                    let builtTree = await Task.detached(priority: .userInitiated) {
                        FileTreeBuilder.buildTree(from: list)
                    }.value
                    guard !Task.isCancelled else { return }
                    files = list
                    fileTree = builtTree
                }
            }
        default:
            break
        }
    }

    private func queueAction(_ t: TorrentItem, _ action: QueueAction) async {
        await appState.performAction(on: [t], label: "调整队列") { cli, items in
            try await cli.adjustQueue(items, action: action)
        }
    }

    private func exportTorrentFile(_ t: TorrentItem) async {
        guard let cli = appState.client(for: t.serverID) else { return }
        do {
            exportedTorrentData = try await cli.exportTorrent(t)
            showExportSheet = true
        } catch {
            appState.showToast(error.localizedDescription, isError: true)
        }
    }
}

private struct FileTreeNodeRow: View {
    let node: TorrentFileTreeNode
    let depth: Int
    let onSetPriority: ([Int], Int) -> Void

    @State private var isExpanded: Bool = true

    var body: some View {
        VStack(spacing: 6) {
            GlassContentCard(cornerRadius: 14) {
                HStack(spacing: 8) {
                    if depth > 0 {
                        Spacer().frame(width: CGFloat(min(depth, 5)) * 12)
                    }

                    Button {
                        let nextPrio = node.isAllSelected ? 0 : 1
                        onSetPriority(node.fileIndicesRecursive, nextPrio)
                    } label: {
                        Image(systemName: checkboxIcon)
                            .foregroundStyle(node.isAllSelected || node.isPartiallySelected ? Color.accentColor : Color.secondary)
                    }
                    .buttonStyle(.plain)

                    if node.isFolder {
                        Button {
                            withAnimation(.snappy) { isExpanded.toggle() }
                        } label: {
                            HStack(spacing: 6) {
                                Image(systemName: isExpanded ? "folder.fill" : "folder")
                                    .foregroundStyle(Color.accentColor)
                                VStack(alignment: .leading, spacing: 2) {
                                    Text(node.name)
                                        .font(.subheadline.weight(.medium))
                                        .lineLimit(1)
                                    Text("\(Formatters.bytes(node.size)) · \(Int(node.progress * 100))%")
                                        .font(.caption2.monospacedDigit())
                                        .foregroundStyle(.secondary)
                                }
                                Spacer()
                                Image(systemName: isExpanded ? "chevron.down" : "chevron.right")
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                            }
                        }
                        .buttonStyle(.plain)
                    } else {
                        Image(systemName: "doc")
                            .foregroundStyle(.secondary)
                        VStack(alignment: .leading, spacing: 2) {
                            Text(node.name)
                                .font(.caption.weight(.medium))
                                .lineLimit(2)
                            Text("\(Formatters.bytes(node.size)) · \(Int(node.progress * 100))%")
                                .font(.caption2.monospacedDigit())
                                .foregroundStyle(.secondary)
                        }
                        Spacer()
                        Menu {
                            Button("不下载 (0)") { onSetPriority(node.fileIndicesRecursive, 0) }
                            Button("正常 (1)") { onSetPriority(node.fileIndicesRecursive, 1) }
                            Button("高优先级 (6)") { onSetPriority(node.fileIndicesRecursive, 6) }
                            Button("最高优先级 (7)") { onSetPriority(node.fileIndicesRecursive, 7) }
                        } label: {
                            Text(priorityText(node.priority))
                                .font(.caption2)
                                .padding(.horizontal, 8)
                                .padding(.vertical, 4)
                        }
                        .buttonStyle(.glass)
                    }
                }
            }

            if node.isFolder && isExpanded {
                ForEach(node.children) { child in
                    FileTreeNodeRow(node: child, depth: depth + 1, onSetPriority: onSetPriority)
                }
            }
        }
    }

    private var checkboxIcon: String {
        if node.isAllSelected { return "checkmark.square.fill" }
        if node.isPartiallySelected { return "minus.square.fill" }
        return "square"
    }

    private func priorityText(_ p: Int) -> String {
        switch p {
        case 0: "不下载"
        case 1: "正常"
        case 6: "高"
        case 7: "最高"
        default: "正常"
        }
    }
}

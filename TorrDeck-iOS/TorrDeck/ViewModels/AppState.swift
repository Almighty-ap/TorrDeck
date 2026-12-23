import Foundation
import Observation
import os
import SwiftUI
import WidgetKit
#if canImport(UIKit)
import UIKit
#endif

enum AppTab: String, CaseIterable, Hashable, Identifiable, Sendable {
    case data
    case tools
    case settings
    case search

    var id: String { rawValue }

    var title: String {
        switch self {
        case .data: "数据"
        case .tools: "工具"
        case .settings: "设置"
        case .search: "搜索"
        }
    }

    var systemImage: String {
        switch self {
        case .data: "square.grid.2x2"
        case .tools: "wrench.and.screwdriver"
        case .settings: "gearshape"
        case .search: "magnifyingglass"
        }
    }
}

enum DataRoute: Hashable, Sendable {
    case torrents
    case torrentDetail(String)
    case servers
    case serverSettings
}

enum ToolsRoute: Hashable, Sendable {
    case trackerDiagnostics
    case hrGuard
    case qbLogs
    case appLogs
    case servers
    case serverSettings
}

enum SettingsRoute: Hashable, Sendable {
    case theme
    case appSettings
    case servers
    case serverSettings
    case about
}

struct AppNavigationState: Equatable, Sendable {
    var selectedTab: AppTab = .data
    var dataPath: [DataRoute] = []
    var toolsPath: [ToolsRoute] = []
    var settingsPath: [SettingsRoute] = []
    var searchPath: [DataRoute] = []

    var isViewingOverview: Bool {
        selectedTab == .data && dataPath.isEmpty
    }

    var isViewingTorrents: Bool {
        (selectedTab == .data && dataPath.last == .torrents) ||
            (selectedTab == .search && searchPath.isEmpty)
    }

    var showsSearchTab: Bool {
        selectedTab == .search || (selectedTab == .data && dataPath.last == .torrents)
    }

    /// 仅在数据总览、种子列表及种子详情页保持自动轮询；切至工具、设置、日志、服务器管理等页面自动暂停。
    var shouldPollCurrentDestination: Bool {
        switch selectedTab {
        case .data:
            switch dataPath.last {
            case nil, .torrents, .torrentDetail:
                return true
            case .servers, .serverSettings:
                return false
            }
        case .search:
            switch searchPath.last {
            case nil, .torrents, .torrentDetail:
                return true
            case .servers, .serverSettings:
                return false
            }
        case .tools, .settings:
            return false
        }
    }

    mutating func selectTab(_ tab: AppTab) {
        if selectedTab == .search, tab != .search {
            searchPath.removeAll()
        }
        selectedTab = tab
    }

    mutating func popTabToRoot(_ tab: AppTab) {
        selectedTab = tab
        switch tab {
        case .data: dataPath.removeAll()
        case .tools: toolsPath.removeAll()
        case .settings: settingsPath.removeAll()
        case .search: searchPath.removeAll()
        }
    }

    mutating func openOverview() {
        selectedTab = .data
        dataPath.removeAll()
        searchPath.removeAll()
    }

    mutating func openTorrents() {
        selectedTab = .data
        searchPath.removeAll()
        if dataPath != [.torrents] {
            dataPath = [.torrents]
        }
    }

    mutating func openTorrentDetail(_ torrentID: String) {
        if selectedTab == .search {
            if searchPath.last != .torrentDetail(torrentID) {
                searchPath.append(.torrentDetail(torrentID))
            }
            return
        }
        selectedTab = .data
        if !dataPath.contains(.torrents) {
            dataPath = [.torrents]
        }
        if dataPath.last != .torrentDetail(torrentID) {
            dataPath.append(.torrentDetail(torrentID))
        }
    }

    mutating func openTrackerDiagnostics() {
        selectedTab = .tools
        searchPath.removeAll()
        if toolsPath != [.trackerDiagnostics] {
            toolsPath = [.trackerDiagnostics]
        }
    }

    mutating func openHRGuard() {
        selectedTab = .tools
        searchPath.removeAll()
        if toolsPath != [.hrGuard] {
            toolsPath = [.hrGuard]
        }
    }

    mutating func openServersManagement() {
        switch selectedTab {
        case .data:
            if dataPath.last != .servers { dataPath.append(.servers) }
        case .tools:
            if toolsPath.last != .servers { toolsPath.append(.servers) }
        case .settings:
            if settingsPath.last != .servers { settingsPath.append(.servers) }
        case .search:
            if searchPath.last != .servers { searchPath.append(.servers) }
        }
    }

    mutating func openServerSettings() {
        switch selectedTab {
        case .data:
            if dataPath.last != .serverSettings { dataPath.append(.serverSettings) }
        case .tools:
            if toolsPath.last != .serverSettings { toolsPath.append(.serverSettings) }
        case .settings:
            if settingsPath.last != .serverSettings { settingsPath.append(.serverSettings) }
        case .search:
            if searchPath.last != .serverSettings { searchPath.append(.serverSettings) }
        }
    }

    mutating func clearTorrentDetails() {
        dataPath.removeAll { route in
            if case .torrentDetail = route { return true }
            return false
        }
        searchPath.removeAll { route in
            if case .torrentDetail = route { return true }
            return false
        }
    }
}

struct ToastMessage: Identifiable, Equatable {
    let id = UUID()
    let text: String
    let isError: Bool
}

enum ClipboardPromptState: Equatable {
    case silentChange(changeCount: Int)
    case detected(ClipboardDetectionResult)
}

struct ServerTorrentCounts: Equatable, Sendable {
    var total: Int = 0
    var downloading: Int = 0
    var seeding: Int = 0
    var paused: Int = 0
    var activeTab: Int = 0
    var activeTransfer: Int = 0
    var checking: Int = 0
    var errored: Int = 0
}

struct ServerTorrentMeta: Sendable {
    let counts: ServerTorrentCounts
    let suspectedRedCount: Int
    let indexById: [String: TorrentItem]
}

@Observable
@MainActor
final class AppState {
    nonisolated static let snapshotSaveThrottleMs: Int64 = 60_000
    nonisolated static let maxAdaptivePollingDelaySeconds: Double = 30.0
    nonisolated static let widgetSnapshotThrottleSeconds: TimeInterval = 15.0
    nonisolated static let defaultSearchDebounceDuration: Duration = .milliseconds(100)

    var servers: [ServerConfig] = []
    private(set) var hrRuleIndex: HRGuardEngine.HRRuleIndex = .empty
    var settings: GlobalSettings = GlobalSettings() {
        didSet {
            let hrRulesChanged = oldValue.siteHRRules != settings.siteHRRules
            if hrRulesChanged {
                hrRuleIndex = HRGuardEngine.buildIndex(rules: settings.siteHRRules)
            }
            guard isInitialized else { return }

            if !isApplyingFilterPreset,
               let activeId = settings.savedFilter.activePresetId,
               activeId == oldValue.savedFilter.activePresetId {
                var prevCriteria = oldValue.savedFilter
                prevCriteria.activePresetId = nil
                var nextCriteria = settings.savedFilter
                nextCriteria.activePresetId = nil
                if prevCriteria != nextCriteria {
                    settings.savedFilter.activePresetId = nil
                    return
                }
            }

            if oldValue.savedFilter != settings.savedFilter ||
               oldValue.sortField != settings.sortField ||
               oldValue.sortDescending != settings.sortDescending ||
               (hrRulesChanged && settings.savedFilter.numeric.hrFilterMode != .all) {
                scheduleFilterSort(isSearchChange: false)
            }
        }
    }

    var selectedServerID: UUID? = nil { // nil means aggregate all servers when multiple exist, or first default server
        didSet {
            guard oldValue != selectedServerID, isInitialized else { return }
            scheduleFilterSort(isSearchChange: false)
        }
    }
    var navigation = AppNavigationState() {
        didSet {
            guard isInitialized else { return }
            setPollingDestinationActive(navigation.shouldPollCurrentDestination)
        }
    }
    var selectedStatusTab: StatusTabKey = .all {
        didSet {
            guard oldValue != selectedStatusTab, isInitialized else { return }
            if !isApplyingFilterPreset, settings.savedFilter.activePresetId != nil {
                settings.savedFilter.activePresetId = nil
                saveSettings()
            } else {
                scheduleFilterSort(isSearchChange: false)
            }
        }
    }
    var searchText: String = "" {
        didSet {
            guard oldValue != searchText, isInitialized else { return }
            scheduleFilterSort(isSearchChange: true)
        }
    }

    var torrentsByServer: [UUID: [TorrentItem]] = [:] {
        didSet {
            torrentsRevision &+= 1
            derivedCache.invalidateTorrents()
            guard !isInstallingServerTorrents else { return }
            syncDerivedServerMetadataAfterDirectSet(next: torrentsByServer)
            if isInitialized {
                scheduleFilterSort(isSearchChange: false)
            }
        }
    }
    private(set) var torrentsRevision: Int = 0
    private(set) var serverTorrentsRevision: [UUID: Int] = [:]
    private(set) var serverCountsByServer: [UUID: ServerTorrentCounts] = [:]
    private var torrentIndexByServer: [UUID: [String: TorrentItem]] = [:]
    private(set) var filteredTorrents: [TorrentItem] = []
    private(set) var filteredTorrentsGeneration: UInt64 = 0
    private(set) var isFilterSortPending: Bool = false
    private(set) var cachedSnapshotServerIDs: Set<UUID> = []

    var transferStateByServer: [UUID: ServerTransferState] = [:]
    var categoriesByServer: [UUID: [TorrentCategory]] = [:]
    var tagsByServer: [UUID: [String]] = [:]
    var connectionStates: [UUID: ServerConnectionState] = [:]
    var activeRouteByServer: [UUID: ServerEndpointRoute] = [:]
    var speedHistoryByServer: [UUID: [SpeedSample]] = [:]
    private static let maxSpeedSamples = 60

    var reannounceBeforeDeleteDelay: Duration = .seconds(3)

    private final class DerivedCache {
        var allTorrentsRev: Int = -1
        var allTorrents: [TorrentItem] = []

        var scopedRev: Int = -1
        var scopedServerID: UUID? = nil
        var scopedTorrents: [TorrentItem] = []

        var savePathsRev: Int = -1
        var savePathsServerID: UUID? = nil
        var savePaths: [String] = []

        func invalidateTorrents() {
            allTorrentsRev = -1
            scopedRev = -1
            savePathsRev = -1
        }
    }

    @ObservationIgnored private let derivedCache = DerivedCache()
    @ObservationIgnored private let defaults: UserDefaults
    @ObservationIgnored private let credentialStore: any ServerCredentialStoring
    @ObservationIgnored private let snapshotCache: TorrentSnapshotCache
    @ObservationIgnored private let clientFactory: @Sendable (ServerConfig) -> any TorrentClientProtocol
    @ObservationIgnored private let nowEpochMsProvider: @Sendable () -> Int64
    @ObservationIgnored private let pollingSleep: @Sendable (Duration) async throws -> Void
    @ObservationIgnored private let searchDebounceDuration: Duration
    @ObservationIgnored private let onWidgetSnapshotBuilt: (@Sendable (WidgetDashboardSnapshot, Bool) -> Void)?
    @ObservationIgnored private let appInitUptimeNs: UInt64 = DispatchTime.now().uptimeNanoseconds

    @ObservationIgnored private var isInitialized: Bool = false
    @ObservationIgnored private var isInstallingServerTorrents: Bool = false
    @ObservationIgnored var isApplyingFilterPreset: Bool = false
    @ObservationIgnored private var loggedColdStartCacheHit: Bool = false
    @ObservationIgnored private var loggedColdStartNetworkFirstSync: Bool = false

    @ObservationIgnored private var networkSyncedServerIDs: Set<UUID> = []
    @ObservationIgnored private var lastSnapshotSavedEpochMsByServer: [UUID: Int64] = [:]
    @ObservationIgnored private var dirtySnapshotServerIDs: Set<UUID> = []
    @ObservationIgnored private var snapshotSaveTasks: [UUID: Task<Void, Never>] = [:]
    @ObservationIgnored private var snapshotLoadTask: Task<Void, Never>? = nil

    @ObservationIgnored private var refreshEpoch: UInt64 = 0
    @ObservationIgnored private var refreshGenerationByServer: [UUID: UInt64] = [:]
    @ObservationIgnored private var mutationGenerationByServer: [UUID: UInt64] = [:]
    @ObservationIgnored private var optimisticDirtyServerIDs: Set<UUID> = []

    @ObservationIgnored private var filterSortTask: Task<Void, Never>? = nil
    @ObservationIgnored private var filterSortGeneration: UInt64 = 0
    @ObservationIgnored private(set) var filterSortCompletedCount: Int = 0

    @ObservationIgnored private var widgetSnapshotTask: Task<Void, Never>? = nil
    @ObservationIgnored private var widgetSnapshotGeneration: UInt64 = 0
    @ObservationIgnored private var pendingWidgetForceReload: Bool = false
    @ObservationIgnored private var hasSyncedWidgetSnapshotOnce: Bool = false

    @ObservationIgnored private var pollingLoopGeneration: UInt64 = 0
    @ObservationIgnored private var isPollingLoopRunning: Bool = false
    @ObservationIgnored private var activePollingIntervalSeconds: Double? = nil
    @ObservationIgnored private(set) var isPollingDestinationActive: Bool = true
    @ObservationIgnored private var pollingWakeContinuation: CheckedContinuation<Void, Never>? = nil
    @ObservationIgnored private var lastSyncDurationMsByServer: [UUID: Int] = [:]

    var isMultiSelectMode: Bool = false
    var selectedTorrentIDs: Set<String> = []
    var activeToast: ToastMessage?
    var pendingClipboardPrompt: ClipboardPromptState?

    // MARK: - Tracker Health & Red Torrent Diagnostics
    var trackerDiagnosticSummary: TrackerDiagnosticSummary? = nil
    var diagnosedIssueByTorrentID: [String: TorrentTrackerDiagnostic] = [:]
    var diagnosedIssueIDs: Set<String> = [] {
        didSet {
            guard oldValue != diagnosedIssueIDs, isInitialized else { return }
            if settings.savedFilter.onlyTrackerIssues {
                scheduleFilterSort(isSearchChange: false)
            }
        }
    }
    var isScanningTrackers: Bool = false
    var trackerScanMode: TrackerScanMode = .smartFast
    var trackerScanProgressCompleted: Int = 0
    var trackerScanProgressTotal: Int = 0
    var trackerScanError: String? = nil
    var trackerDiagnosticsServerFilterID: UUID? = nil
    private var acknowledgedDiagnosticIssueIDs: Set<String> = []
    private var hasAcknowledgedDiagnosticsInSession: Bool = false
    private var suspectedRedCountByServer: [UUID: Int] = [:]
    private var cachedScannedTrackersByTorrentID: [String: [TorrentTracker]] = [:]
    private var cachedScannedTorrentIDs: Set<String> = []
    private var knownAnomalousTorrentIDs: Set<String> = []
    private var trackerScanTask: Task<Void, Never>? = nil
    private var trackerSummaryGeneration: Int = 0

    private var lastSeenPasteboardChangeCount: Int = -1
    private var lastHandledClipboardDigest: String = ""

    var showAddTorrentSheet: Bool = false
    var pendingMagnetOrURLText: String = ""
    var pendingTorrentFiles: [(filename: String, data: Data)] = []
    var showPrivacySheet: Bool = false
    var viewportSize: CGSize = CGSize(width: 393, height: 852)

    var mainBackgroundAspectRatio: CGFloat {
        max(0.3, min(2.5, viewportSize.width / max(1, viewportSize.height)))
    }

    // MARK: - Tab & Stack Navigation

    func exitMultiSelectMode() {
        isMultiSelectMode = false
        selectedTorrentIDs.removeAll()
    }

    func selectTab(_ tab: AppTab) {
        if tab != .data && tab != .search, isMultiSelectMode {
            exitMultiSelectMode()
        }
        navigation.selectTab(tab)
    }

    func popTabToRoot(_ tab: AppTab) {
        if (tab == .data || tab == .search), isMultiSelectMode {
            exitMultiSelectMode()
        }
        navigation.popTabToRoot(tab)
    }

    func openOverview() {
        navigation.openOverview()
    }

    func openTorrents() {
        navigation.openTorrents()
    }

    func openTorrentDetail(_ torrentID: String) {
        navigation.openTorrentDetail(torrentID)
    }

    func openServersManagement() {
        navigation.openServersManagement()
    }

    func openServerSettings(for server: ServerConfig) {
        selectedServerID = server.id
        navigation.openServerSettings()
    }

    func clearTorrentDetailsIfNeeded() {
        navigation.clearTorrentDetails()
    }

    @ObservationIgnored private var clients: [UUID: any TorrentClientProtocol] = [:]
    @ObservationIgnored private var pollingTask: Task<Void, Never>?
    @ObservationIgnored private var toastTask: Task<Void, Never>?
    @ObservationIgnored private var lastSyncErrorByServer: [UUID: String] = [:]
    @ObservationIgnored private var lastWidgetReloadDate: Date = .distantPast
    @ObservationIgnored private var lastSpeedHistorySavedDate: Date = .distantPast

    init(
        defaults: UserDefaults = .standard,
        credentialStore: any ServerCredentialStoring = KeychainCredentialStore.shared,
        snapshotCache: TorrentSnapshotCache = TorrentSnapshotCache(),
        clientFactory: (@Sendable (ServerConfig) -> any TorrentClientProtocol)? = nil,
        nowEpochMsProvider: @escaping @Sendable () -> Int64 = { Int64(Date().timeIntervalSince1970 * 1000.0) },
        pollingSleep: @escaping @Sendable (Duration) async throws -> Void = { try await Task.sleep(for: $0) },
        searchDebounceDuration: Duration = AppState.defaultSearchDebounceDuration,
        onWidgetSnapshotBuilt: (@Sendable (WidgetDashboardSnapshot, Bool) -> Void)? = nil,
        autoLoadCachedSnapshots: Bool = true
    ) {
        self.defaults = defaults
        self.credentialStore = credentialStore
        self.snapshotCache = snapshotCache
        self.clientFactory = clientFactory ?? { Self.makeClient(for: $0) }
        self.nowEpochMsProvider = nowEpochMsProvider
        self.pollingSleep = pollingSleep
        self.searchDebounceDuration = searchDebounceDuration
        self.onWidgetSnapshotBuilt = onWidgetSnapshotBuilt

        self.servers = PersistenceService.loadServers(defaults: defaults, credentialStore: credentialStore)
        self.settings = PersistenceService.loadGlobalSettings(defaults: defaults)
        self.hrRuleIndex = HRGuardEngine.buildIndex(rules: self.settings.siteHRRules)
        self.speedHistoryByServer = {
            let loaded = PersistenceService.loadSpeedHistory(defaults: defaults)
            let now = Date(timeIntervalSince1970: Double(nowEpochMsProvider()) / 1000.0)
            let interval = settings.pollingIntervalSeconds
            var cleaned: [UUID: [SpeedSample]] = [:]
            for (id, samples) in loaded {
                let recent = TorrentEngine.pruneSpeedHistory(
                    samples,
                    now: now,
                    pollingInterval: interval,
                    maxSamples: Self.maxSpeedSamples
                )
                if !recent.isEmpty {
                    cleaned[id] = recent
                }
            }
            return cleaned
        }()
        if let def = servers.first(where: \.isDefault) ?? servers.first {
            self.selectedServerID = def.id
        }
        for srv in servers {
            clients[srv.id] = self.clientFactory(srv)
            connectionStates[srv.id] = .idle
        }
        if !settings.agreedPrivacyPolicy {
            showPrivacySheet = true
        }
        if servers.isEmpty {
            AppLogger.shared.info("App", "TorrDeck 启动完成，尚未配置下载服务器")
        } else {
            AppLogger.shared.info("App", "TorrDeck 启动完成，已加载 \(servers.count) 台服务器")
        }
        if defaults == .standard {
            let widgetChannelStatus = WidgetDataStore.sharedChannelStatus()
            if widgetChannelStatus.isAvailable {
                AppLogger.shared.info("Widget", widgetChannelStatus.diagnosticLogText)
            } else {
                AppLogger.shared.warn("Widget", widgetChannelStatus.diagnosticLogText)
            }
            let existingWidgetSnapshot = WidgetDataStore.loadSnapshot()
            if existingWidgetSnapshot == nil || existingWidgetSnapshot?.hasServers != !servers.isEmpty {
                syncWidgetSnapshot(forceReload: true)
            }
            Task { [weak self] in
                await WidgetRefreshCoordinator.shared.register { @Sendable [weak self] in
                    guard let self else { return }
                    await self.refreshAllServersForWidget()
                }
            }
        }
        self.isPollingDestinationActive = navigation.shouldPollCurrentDestination
        self.isInitialized = true
        if autoLoadCachedSnapshots && !servers.isEmpty {
            loadCachedSnapshotsAsync()
        }
    }

    private func currentNowDate() -> Date {
        Date(timeIntervalSince1970: Double(nowEpochMsProvider()) / 1000.0)
    }

    nonisolated static func makeClient(for server: ServerConfig) -> any TorrentClientProtocol {
        switch server.type {
        case .qbittorrent: QBittorrentClient(server: server)
        case .transmission: TransmissionClient(server: server)
        }
    }

    func client(for serverID: UUID) -> (any TorrentClientProtocol)? {
        if let existing = clients[serverID] { return existing }
        guard let srv = servers.first(where: { $0.id == serverID }) else { return nil }
        let created = clientFactory(srv)
        clients[serverID] = created
        return created
    }

    // MARK: - Single-Pass Metadata Index, O(1) Lookup & Background Filter/Sort

    nonisolated static func computeServerTorrentMeta(_ torrents: [TorrentItem]) -> ServerTorrentMeta {
        guard !torrents.isEmpty else {
            return ServerTorrentMeta(counts: ServerTorrentCounts(), suspectedRedCount: 0, indexById: [:])
        }
        var downloading = 0
        var seeding = 0
        var paused = 0
        var activeTab = 0
        var activeTransfer = 0
        var checking = 0
        var errored = 0
        var suspectedRed = 0
        var index: [String: TorrentItem] = [:]
        index.reserveCapacity(torrents.count)

        for t in torrents {
            index[t.id] = t
            let st = t.state
            if st.isDownloadingGroup { downloading += 1 }
            if st.isSeedingGroup { seeding += 1 }
            if st.isPausedGroup { paused += 1 }
            if st.isActiveTransfer {
                activeTransfer += 1
                activeTab += 1
            } else if t.dlSpeed > 0 || t.upSpeed > 0 {
                activeTab += 1
            }
            if st.isCheckingGroup { checking += 1 }
            if st.isErroredGroup { errored += 1 }
            if TrackerDiagnosticsEngine.isSuspectedAnomaly(t) { suspectedRed += 1 }
        }

        return ServerTorrentMeta(
            counts: ServerTorrentCounts(
                total: torrents.count,
                downloading: downloading,
                seeding: seeding,
                paused: paused,
                activeTab: activeTab,
                activeTransfer: activeTransfer,
                checking: checking,
                errored: errored
            ),
            suspectedRedCount: suspectedRed,
            indexById: index
        )
    }

    nonisolated static func computeNextPollingDelaySeconds(
        configSeconds: Double,
        lastMaxSyncMs: Int
    ) -> Double {
        let baseSeconds = max(1.0, configSeconds)
        guard lastMaxSyncMs > 0 else { return baseSeconds }
        let adaptiveSeconds = min(Double(lastMaxSyncMs) * 2.0 / 1000.0, maxAdaptivePollingDelaySeconds)
        return max(baseSeconds, adaptiveSeconds)
    }

    func isShowingCachedSnapshot(for serverID: UUID) -> Bool {
        cachedSnapshotServerIDs.contains(serverID)
    }

    func findTorrentById(_ id: String) -> TorrentItem? {
        if let sep = id.range(of: "::"),
           let sid = UUID(uuidString: String(id[..<sep.lowerBound])),
           let hit = torrentIndexByServer[sid]?[id] {
            return hit
        }
        for map in torrentIndexByServer.values {
            if let hit = map[id] {
                return hit
            }
        }
        return nil
    }

    private func syncDerivedServerMetadataAfterDirectSet(next: [UUID: [TorrentItem]]) {
        if next.isEmpty {
            if !serverCountsByServer.isEmpty { serverCountsByServer = [:] }
            if !torrentIndexByServer.isEmpty { torrentIndexByServer = [:] }
            if !suspectedRedCountByServer.isEmpty { suspectedRedCountByServer = [:] }
            if !serverTorrentsRevision.isEmpty { serverTorrentsRevision = [:] }
            return
        }
        var nextCounts: [UUID: ServerTorrentCounts] = [:]
        var nextIndex: [UUID: [String: TorrentItem]] = [:]
        var nextSuspected: [UUID: Int] = [:]
        var nextRevisions = serverTorrentsRevision.filter { next[$0.key] != nil }
        for (sid, list) in next {
            let meta = Self.computeServerTorrentMeta(list)
            nextCounts[sid] = meta.counts
            nextIndex[sid] = meta.indexById
            nextSuspected[sid] = meta.suspectedRedCount
            nextRevisions[sid, default: 0] &+= 1
        }
        serverCountsByServer = nextCounts
        torrentIndexByServer = nextIndex
        suspectedRedCountByServer = nextSuspected
        serverTorrentsRevision = nextRevisions
    }

    private func installServerTorrents(
        serverID: UUID,
        torrents: [TorrentItem],
        meta: ServerTorrentMeta,
        updateSuspectedCount: Bool = true,
        triggerFilterSort: Bool = true,
        precomputedFilteredTorrents: [TorrentItem]? = nil
    ) {
        isInstallingServerTorrents = true
        torrentsByServer[serverID] = torrents
        isInstallingServerTorrents = false

        serverTorrentsRevision[serverID, default: 0] &+= 1
        serverCountsByServer[serverID] = meta.counts
        torrentIndexByServer[serverID] = meta.indexById
        if updateSuspectedCount && suspectedRedCountByServer[serverID] != meta.suspectedRedCount {
            suspectedRedCountByServer[serverID] = meta.suspectedRedCount
        }

        if let precomputed = precomputedFilteredTorrents {
            filterSortGeneration &+= 1
            filterSortTask?.cancel()
            filterSortTask = nil
            filteredTorrents = precomputed
            filteredTorrentsGeneration &+= 1
            filterSortCompletedCount &+= 1
            isFilterSortPending = false
        } else if triggerFilterSort && isInitialized && (selectedServerID == nil || selectedServerID == serverID) {
            scheduleFilterSort(isSearchChange: false)
        }
    }

    private func scheduleFilterSort(isSearchChange: Bool) {
        filterSortGeneration &+= 1
        let generation = filterSortGeneration
        filterSortTask?.cancel()

        let selectedID = selectedServerID
        let torrentsSnapshot = torrentsByServer
        let query = searchText
        let statusTab = selectedStatusTab
        let filterState = settings.savedFilter
        let sortField = settings.sortField
        let sortDescending = settings.sortDescending
        let diagnosedIDs = diagnosedIssueIDs
        let hrIndexSnap = hrRuleIndex
        let nowEpochSec = nowEpochMsProvider() / 1000
        let isSelectedTransmission: Bool = if let selectedID {
            servers.first(where: { $0.id == selectedID })?.type == .transmission
        } else {
            false
        }
        let debounce = searchDebounceDuration
        let trimmedQuery = query.trimmingCharacters(in: .whitespacesAndNewlines)
        let shouldDebounce = isSearchChange && debounce > .zero && !trimmedQuery.isEmpty

        if !shouldDebounce {
            let scopedIsEmpty: Bool = if let selectedID {
                (torrentsSnapshot[selectedID] ?? []).isEmpty
            } else {
                torrentsSnapshot.values.allSatisfy(\.isEmpty)
            }
            if scopedIsEmpty {
                isFilterSortPending = false
                if !filteredTorrents.isEmpty {
                    filteredTorrents = []
                    filteredTorrentsGeneration &+= 1
                }
                filterSortTask = nil
                return
            }
        }

        isFilterSortPending = true
        filterSortTask = Task { [weak self] in
            if shouldDebounce {
                do {
                    try await Task.sleep(for: debounce)
                } catch {
                    return
                }
            }
            guard !Task.isCancelled else { return }

            let startNs = DispatchTime.now().uptimeNanoseconds
            let (inputCount, sorted): (Int, [TorrentItem]) = await Task.detached(priority: .userInitiated) {
                let input: [TorrentItem]
                if let selectedID {
                    input = torrentsSnapshot[selectedID] ?? []
                } else if torrentsSnapshot.count == 1, let only = torrentsSnapshot.values.first {
                    input = only
                } else {
                    let totalCount = torrentsSnapshot.values.reduce(0) { $0 + $1.count }
                    var combined: [TorrentItem] = []
                    combined.reserveCapacity(totalCount)
                    for list in torrentsSnapshot.values {
                        combined.append(contentsOf: list)
                    }
                    input = combined
                }
                guard !input.isEmpty else { return (0, []) }
                let filtered = TorrentEngine.filter(
                    input,
                    searchText: query,
                    statusTab: statusTab,
                    filterState: filterState,
                    diagnosedIssueIDs: diagnosedIDs,
                    hrIndex: hrIndexSnap,
                    nowEpochSeconds: nowEpochSec,
                    isTransmission: isSelectedTransmission
                )
                let sortedResult = TorrentEngine.sort(filtered, by: sortField, descending: sortDescending)
                return (input.count, sortedResult)
            }.value

            guard let self, !Task.isCancelled, generation == self.filterSortGeneration else { return }
            self.filteredTorrents = sorted
            self.filteredTorrentsGeneration &+= 1
            self.filterSortCompletedCount &+= 1
            self.isFilterSortPending = false
            self.filterSortTask = nil

            let elapsedMs = Int((DispatchTime.now().uptimeNanoseconds &- startNs) / 1_000_000)
            if inputCount >= 100 || elapsedMs >= 5 {
                TorrDeckPerfLog.info(
                    "filter_sort input=\(inputCount) output=\(sorted.count) hasQuery=\(!trimmedQuery.isEmpty) sort=\(sortField.rawValue) desc=\(sortDescending) ms=\(elapsedMs)"
                )
            }
        }
    }

    // MARK: - SWR Local Snapshot Cache Scheduling

    @discardableResult
    func loadCachedSnapshotsAsync() -> Task<Void, Never> {
        snapshotLoadTask?.cancel()
        let serverIDs = servers.map(\.id)
        let serverTypesByID = Dictionary(uniqueKeysWithValues: servers.map { ($0.id, $0.type) })
        let validIDSet = Set(serverIDs)
        let cache = snapshotCache
        let startNs = DispatchTime.now().uptimeNanoseconds

        let task = Task { [weak self] in
            guard !serverIDs.isEmpty else { return }
            let loaded: [(CachedServerSnapshot, ServerTorrentMeta)] = await Task.detached(priority: .userInitiated) {
                cache.pruneSnapshots(validServerIDs: validIDSet)
                return await withTaskGroup(of: (CachedServerSnapshot, ServerTorrentMeta)?.self) { group in
                    for sid in serverIDs {
                        let expectedType = serverTypesByID[sid]
                        group.addTask {
                            guard !Task.isCancelled,
                                  let snap = cache.loadSnapshot(serverID: sid) else {
                                return nil
                            }
                            if let expectedType,
                               snap.serverType != expectedType || !snap.torrents.allSatisfy({ $0.serverType == expectedType }) {
                                cache.deleteSnapshot(serverID: sid)
                                return nil
                            }
                            let meta = Self.computeServerTorrentMeta(snap.torrents)
                            return (snap, meta)
                        }
                    }
                    var results: [(CachedServerSnapshot, ServerTorrentMeta)] = []
                    for await item in group {
                        if let item {
                            results.append(item)
                        }
                    }
                    return results
                }
            }.value

            guard let self, !Task.isCancelled, !loaded.isEmpty else { return }
            var appliedServers = 0
            var appliedTorrents = 0
            var scopeAffected = false

            for (snap, meta) in loaded {
                guard !self.networkSyncedServerIDs.contains(snap.serverID) else { continue }
                guard let srv = self.servers.first(where: { $0.id == snap.serverID }) else { continue }
                guard snap.serverType == srv.type && snap.torrents.allSatisfy({ $0.serverType == srv.type }) else {
                    self.snapshotCache.enqueueDeleteSnapshot(serverID: snap.serverID)
                    continue
                }

                self.installServerTorrents(
                    serverID: snap.serverID,
                    torrents: snap.torrents,
                    meta: meta,
                    updateSuspectedCount: true,
                    triggerFilterSort: false
                )
                if self.transferStateByServer[snap.serverID] == nil {
                    self.transferStateByServer[snap.serverID] = snap.transferState
                }
                if self.categoriesByServer[snap.serverID] == nil && !snap.categories.isEmpty {
                    self.categoriesByServer[snap.serverID] = snap.categories
                }
                if self.tagsByServer[snap.serverID] == nil && !snap.tags.isEmpty {
                    self.tagsByServer[snap.serverID] = snap.tags
                }
                self.cachedSnapshotServerIDs.insert(snap.serverID)
                appliedServers += 1
                appliedTorrents += snap.torrents.count
                if self.selectedServerID == nil || self.selectedServerID == snap.serverID {
                    scopeAffected = true
                }
            }

            if scopeAffected && self.isInitialized {
                self.scheduleFilterSort(isSearchChange: false)
            }

            if appliedServers > 0 {
                let loadMs = Int((DispatchTime.now().uptimeNanoseconds &- startNs) / 1_000_000)
                TorrDeckPerfLog.info(
                    "snapshot_cache op=load servers=\(appliedServers) torrents=\(appliedTorrents) ms=\(loadMs)"
                )
                if appliedTorrents > 0 && !self.loggedColdStartCacheHit {
                    self.loggedColdStartCacheHit = true
                    let coldMs = Int((DispatchTime.now().uptimeNanoseconds &- self.appInitUptimeNs) / 1_000_000)
                    TorrDeckPerfLog.info(
                        "cold_start source=cache_hit ms=\(coldMs) servers=\(appliedServers) torrents=\(appliedTorrents)"
                    )
                }
            }
        }
        snapshotLoadTask = task
        return task
    }

    private func scheduleSnapshotSave(for serverID: UUID, force: Bool = false) {
        guard let srv = servers.first(where: { $0.id == serverID }) else {
            dirtySnapshotServerIDs.remove(serverID)
            return
        }
        let nowMs = nowEpochMsProvider()
        if !force,
           let lastSaved = lastSnapshotSavedEpochMsByServer[serverID],
           (nowMs - lastSaved) < Self.snapshotSaveThrottleMs {
            dirtySnapshotServerIDs.insert(serverID)
            return
        }
        dirtySnapshotServerIDs.remove(serverID)
        lastSnapshotSavedEpochMsByServer[serverID] = nowMs

        let snapshot = CachedServerSnapshot(
            serverID: serverID,
            serverType: srv.type,
            savedAtEpochMs: nowMs,
            torrents: torrentsByServer[serverID] ?? [],
            transferState: transferStateByServer[serverID] ?? ServerTransferState(),
            categories: categoriesByServer[serverID] ?? [],
            tags: tagsByServer[serverID] ?? []
        )
        let cache = snapshotCache
        let writeToken = cache.captureWriteToken(for: serverID)
        snapshotSaveTasks[serverID]?.cancel()
        snapshotSaveTasks[serverID] = Task.detached(priority: .utility) {
            guard !Task.isCancelled else { return }
            let startNs = DispatchTime.now().uptimeNanoseconds
            let saved = cache.saveSnapshot(snapshot, token: writeToken)
            let saveMs = Int((DispatchTime.now().uptimeNanoseconds &- startNs) / 1_000_000)
            if saved {
                TorrDeckPerfLog.info("snapshot_cache op=save torrents=\(snapshot.torrents.count) ms=\(saveMs)")
            }
        }
    }

    func flushDirtySnapshots() {
        guard !dirtySnapshotServerIDs.isEmpty else { return }
        let toFlush = Array(dirtySnapshotServerIDs)
        for sid in toFlush {
            guard servers.contains(where: { $0.id == sid }) else {
                dirtySnapshotServerIDs.remove(sid)
                continue
            }
            scheduleSnapshotSave(for: sid, force: true)
        }
    }

    func awaitPendingFilterSort() async {
        await filterSortTask?.value
    }

    func awaitPendingSnapshotLoad() async {
        await snapshotLoadTask?.value
    }

    func awaitPendingSnapshotSaves() async {
        let tasks = Array(snapshotSaveTasks.values)
        for task in tasks {
            await task.value
        }
        await snapshotCache.drainPendingIO()
    }

    func awaitPendingWidgetSnapshot() async {
        await widgetSnapshotTask?.value
    }

    // MARK: - Derived Collections

    var activeServer: ServerConfig? {
        if let selectedServerID, let srv = servers.first(where: { $0.id == selectedServerID }) {
            return srv
        }
        return nil
    }

    var allTorrents: [TorrentItem] {
        let rev = torrentsRevision
        if derivedCache.allTorrentsRev == rev {
            return derivedCache.allTorrents
        }
        let built = torrentsByServer.values.flatMap { $0 }
        derivedCache.allTorrentsRev = rev
        derivedCache.allTorrents = built
        return built
    }

    var scopedTorrents: [TorrentItem] {
        let rev = torrentsRevision
        let sid = selectedServerID
        if derivedCache.scopedRev == rev && derivedCache.scopedServerID == sid {
            return derivedCache.scopedTorrents
        }
        let built: [TorrentItem] = if let sid {
            torrentsByServer[sid] ?? []
        } else {
            allTorrents
        }
        derivedCache.scopedRev = rev
        derivedCache.scopedServerID = sid
        derivedCache.scopedTorrents = built
        return built
    }

    var totalTorrentCount: Int {
        serverCountsByServer.values.reduce(0) { $0 + $1.total }
    }

    var totalActiveTransferCount: Int {
        serverCountsByServer.values.reduce(0) { $0 + $1.activeTransfer }
    }

    var scopedTorrentCount: Int {
        if let sid = selectedServerID {
            return serverCountsByServer[sid]?.total ?? 0
        }
        return totalTorrentCount
    }

    /// O(1)/O(S) status tab counts backed by precomputed per-server ServerTorrentCounts.
    var statusTabCounts: [StatusTabKey: Int] {
        if let sid = selectedServerID {
            let c = serverCountsByServer[sid] ?? ServerTorrentCounts()
            return [
                .all: c.total,
                .downloading: c.downloading,
                .seeding: c.seeding,
                .paused: c.paused,
                .active: c.activeTab,
                .checking: c.checking,
                .errored: c.errored
            ]
        }
        var total = 0
        var downloading = 0
        var seeding = 0
        var paused = 0
        var active = 0
        var checking = 0
        var errored = 0
        for c in serverCountsByServer.values {
            total += c.total
            downloading += c.downloading
            seeding += c.seeding
            paused += c.paused
            active += c.activeTab
            checking += c.checking
            errored += c.errored
        }
        return [
            .all: total,
            .downloading: downloading,
            .seeding: seeding,
            .paused: paused,
            .active: active,
            .checking: checking,
            .errored: errored
        ]
    }

    var allServersTransferState: ServerTransferState {
        TorrentEngine.aggregateTransferStates(servers.compactMap { transferStateByServer[$0.id] })
    }

    var aggregatedTransferState: ServerTransferState {
        let targets: [UUID] = if let selectedServerID {
            [selectedServerID]
        } else {
            servers.map(\.id)
        }
        return TorrentEngine.aggregateTransferStates(targets.compactMap { transferStateByServer[$0] })
    }

    var connectedServerCount: Int {
        servers.filter { connectionStates[$0.id]?.isConnected == true }.count
    }

    @ObservationIgnored private var serverSwitchRefreshTask: Task<Void, Never>? = nil

    func openServerTorrents(_ server: ServerConfig?, reset: Bool = false) {
        selectedTorrentIDs.removeAll()
        isMultiSelectMode = false
        selectedServerID = server?.id
        navigation.openTorrents()
        refreshAfterServerSwitch(server: server, reset: reset)
    }

    func selectServerAndRefresh(_ server: ServerConfig?, reset: Bool = false) {
        selectedServerID = server?.id
        clearTorrentDetailsIfNeeded()
        refreshAfterServerSwitch(server: server, reset: reset)
    }

    private func refreshAfterServerSwitch(server: ServerConfig?, reset: Bool) {
        serverSwitchRefreshTask?.cancel()
        let startNs = DispatchTime.now().uptimeNanoseconds
        serverSwitchRefreshTask = Task { [weak self] in
            guard let self else { return }
            if let server {
                await self.refreshServer(server, reset: reset)
            } else {
                await self.refreshAllServers(reset: reset, includeAllServers: true)
            }
            guard !Task.isCancelled else { return }
            let elapsedMs = Int((DispatchTime.now().uptimeNanoseconds &- startNs) / 1_000_000)
            let count = server.map { self.serverCountsByServer[$0.id]?.total ?? 0 } ?? self.totalTorrentCount
            TorrDeckPerfLog.info(
                "switch_server target=\(server != nil ? "single" : "all") reset=\(reset) ms=\(elapsedMs) torrents=\(count)"
            )
        }
    }

    func awaitPendingServerSwitchRefresh() async {
        await serverSwitchRefreshTask?.value
    }

    var scopedCategories: [TorrentCategory] {
        if let sid = selectedServerID {
            return categoriesByServer[sid] ?? []
        }
        var seen = Set<String>()
        return categoriesByServer.values.flatMap { $0 }.filter { seen.insert($0.name).inserted }
    }

    var scopedTags: [String] {
        if let sid = selectedServerID {
            return tagsByServer[sid] ?? []
        }
        return Array(Set(tagsByServer.values.flatMap { $0 })).sorted()
    }

    var scopedSavePaths: [String] {
        let rev = torrentsRevision
        let sid = selectedServerID
        if derivedCache.savePathsRev == rev && derivedCache.savePathsServerID == sid {
            return derivedCache.savePaths
        }
        let built = Array(Set(scopedTorrents.map(\.savePath).filter { !$0.isEmpty })).sorted()
        derivedCache.savePathsRev = rev
        derivedCache.savePathsServerID = sid
        derivedCache.savePaths = built
        return built
    }

    var selectedTorrents: [TorrentItem] {
        guard !selectedTorrentIDs.isEmpty else { return [] }
        if let sid = selectedServerID {
            guard let index = torrentIndexByServer[sid] else { return [] }
            return selectedTorrentIDs.compactMap { index[$0] }
        }
        return selectedTorrentIDs.compactMap { findTorrentById($0) }
    }

    var selectedTorrentsTotalSize: Int64 {
        selectedTorrents.reduce(0) { $0 + max(0, $1.size) }
    }

    // MARK: - Polling & Lifecycle

    func setPollingDestinationActive(_ active: Bool) {
        guard isPollingDestinationActive != active else { return }
        isPollingDestinationActive = active
        if active {
            resumePollingWaiter()
        }
    }

    private func waitUntilPollingDestinationActive() async {
        while !Task.isCancelled && !isPollingDestinationActive {
            await withTaskCancellationHandler {
                await withCheckedContinuation { (continuation: CheckedContinuation<Void, Never>) in
                    if Task.isCancelled || isPollingDestinationActive {
                        continuation.resume()
                    } else {
                        pollingWakeContinuation?.resume()
                        pollingWakeContinuation = continuation
                    }
                }
            } onCancel: {
                Task { @MainActor [weak self] in
                    self?.resumePollingWaiter()
                }
            }
        }
    }

    private func resumePollingWaiter() {
        guard let continuation = pollingWakeContinuation else { return }
        pollingWakeContinuation = nil
        continuation.resume()
    }

    func startPolling(forceRestart: Bool = false) {
        let desiredInterval = max(1.0, settings.pollingIntervalSeconds)
        if !forceRestart,
           isPollingLoopRunning,
           let existing = pollingTask,
           !existing.isCancelled,
           activePollingIntervalSeconds == desiredInterval {
            return
        }
        let wasRunning = isPollingLoopRunning
        pollingTask?.cancel()
        resumePollingWaiter()
        pollingLoopGeneration &+= 1
        let loopGen = pollingLoopGeneration
        activePollingIntervalSeconds = desiredInterval
        isPollingLoopRunning = true
        if !wasRunning && !servers.isEmpty {
            AppLogger.shared.debug("Polling", "启动自动轮询 (间隔 \(Int(desiredInterval))s)")
        }
        pollingTask = Task { [weak self] in
            guard let self else { return }
            defer {
                if self.pollingLoopGeneration == loopGen {
                    self.isPollingLoopRunning = false
                    self.pollingTask = nil
                    self.activePollingIntervalSeconds = nil
                }
            }
            while !Task.isCancelled {
                if !self.isPollingDestinationActive {
                    await self.waitUntilPollingDestinationActive()
                    if Task.isCancelled { break }
                }
                let polledIDs = await self.refreshAllServersReturningTargets(reset: false)
                if Task.isCancelled { break }
                let maxSyncMs = polledIDs.reduce(0) { acc, id in
                    max(acc, self.lastSyncDurationMsByServer[id] ?? 0)
                }
                let delaySec = Self.computeNextPollingDelaySeconds(
                    configSeconds: self.settings.pollingIntervalSeconds,
                    lastMaxSyncMs: maxSyncMs
                )
                do {
                    try await self.pollingSleep(.seconds(delaySec))
                } catch {
                    break
                }
            }
        }
    }

    func stopPolling() {
        if pollingTask != nil || isPollingLoopRunning {
            AppLogger.shared.debug("Polling", "暂停自动轮询")
        }
        pollingLoopGeneration &+= 1
        isPollingLoopRunning = false
        pollingTask?.cancel()
        pollingTask = nil
        activePollingIntervalSeconds = nil
        resumePollingWaiter()

        #if canImport(UIKit) && TORRDECK_MAIN_APP
        let bgTaskLock = OSAllocatedUnfairLock(initialState: UIBackgroundTaskIdentifier.invalid.rawValue)
        let endBackgroundFlush: @MainActor @Sendable () -> Void = {
            let rawID = bgTaskLock.withLock { current -> Int in
                let taken = current
                current = UIBackgroundTaskIdentifier.invalid.rawValue
                return taken
            }
            let taskID = UIBackgroundTaskIdentifier(rawValue: rawID)
            if taskID != .invalid {
                UIApplication.shared.endBackgroundTask(taskID)
            }
        }
        let bgTaskID = UIApplication.shared.beginBackgroundTask(withName: "TorrDeck.BackgroundFlush") {
            MainActor.assumeIsolated {
                endBackgroundFlush()
            }
        }
        if bgTaskID != .invalid {
            bgTaskLock.withLock { $0 = bgTaskID.rawValue }
        }
        #endif

        PersistenceService.saveSpeedHistory(speedHistoryByServer, defaults: defaults, synchronously: true)
        lastSpeedHistorySavedDate = currentNowDate()
        flushDirtySnapshots()
        syncWidgetSnapshot(forceReload: true)

        #if canImport(UIKit) && TORRDECK_MAIN_APP
        if bgTaskID != .invalid {
            let pendingSnapshotTasks = Array(snapshotSaveTasks.values)
            let pendingWidgetTask = widgetSnapshotTask
            let cache = snapshotCache
            Task { @MainActor in
                defer { endBackgroundFlush() }
                for task in pendingSnapshotTasks {
                    await task.value
                }
                await cache.drainPendingIO()
                await pendingWidgetTask?.value
            }
        }
        #endif
    }

    func refreshAllServersForWidget() async {
        await refreshAllServers(reset: false, includeAllServers: true)
        syncWidgetSnapshot(forceReload: true)
    }

    func syncWidgetSnapshot(forceReload: Bool = false) {
        let now = currentNowDate()
        if forceReload {
            pendingWidgetForceReload = true
        }
        if !forceReload,
           hasSyncedWidgetSnapshotOnce,
           now.timeIntervalSince(lastWidgetReloadDate) < Self.widgetSnapshotThrottleSeconds {
            return
        }
        hasSyncedWidgetSnapshotOnce = true
        lastWidgetReloadDate = now

        let effectiveForceReload = forceReload || pendingWidgetForceReload
        widgetSnapshotGeneration &+= 1
        let generation = widgetSnapshotGeneration

        let serversSnap = servers
        let torrentsSnap = torrentsByServer
        let transferSnap = transferStateByServer
        let connSnap = connectionStates
        let accentHex = settings.themeAccentHex
        let isProductionDefaults = (defaults == .standard)
        let customHandler = onWidgetSnapshotBuilt

        widgetSnapshotTask?.cancel()
        widgetSnapshotTask = Task.detached(priority: .utility) { [weak self] in
            guard !Task.isCancelled else { return }
            if effectiveForceReload && isProductionDefaults && customHandler == nil {
                PersistenceService.mirrorWidgetMetadata(servers: serversSnap, accentHex: accentHex)
            }
            let snapshot = WidgetSnapshotBuilder.buildSnapshot(
                servers: serversSnap,
                torrentsByServer: torrentsSnap,
                transferStateByServer: transferSnap,
                connectionStates: connSnap,
                accentHex: accentHex,
                now: now
            )
            guard !Task.isCancelled else { return }
            if let customHandler {
                customHandler(snapshot, effectiveForceReload)
            } else if isProductionDefaults {
                WidgetDataStore.saveSnapshot(snapshot, mirrorToKeychainFallback: effectiveForceReload)
                WidgetCenter.shared.reloadAllTimelines()
            }
            if effectiveForceReload {
                guard let self else { return }
                await MainActor.run {
                    guard self.widgetSnapshotGeneration == generation else { return }
                    self.pendingWidgetForceReload = false
                }
            }
        }
    }

    func refreshAllServers(reset: Bool = false, includeAllServers: Bool = false) async {
        _ = await refreshAllServersReturningTargets(reset: reset, includeAllServers: includeAllServers)
    }

    private func refreshAllServersReturningTargets(
        reset: Bool = false,
        includeAllServers: Bool = false
    ) async -> [UUID] {
        guard !servers.isEmpty else { return [] }
        let targetServers: [ServerConfig] = if !includeAllServers,
                                               !navigation.isViewingOverview,
                                               let sid = selectedServerID,
                                               let srv = servers.first(where: { $0.id == sid }) {
            [srv]
        } else {
            servers
        }

        await withTaskGroup(of: Void.self) { group in
            for srv in targetServers {
                group.addTask { [weak self] in
                    await self?.refreshServer(srv, reset: reset)
                }
            }
        }
        return targetServers.map(\.id)
    }

    private func isCurrentRefresh(serverID: UUID, epoch: UInt64, generation: UInt64) -> Bool {
        epoch == refreshEpoch
            && refreshGenerationByServer[serverID] == generation
            && servers.contains(where: { $0.id == serverID })
    }

    func refreshServer(_ server: ServerConfig, reset: Bool = false) async {
        let sid = server.id
        guard servers.contains(where: { $0.id == sid }),
              let cli = client(for: sid) else { return }

        let capturedEpoch = refreshEpoch
        refreshGenerationByServer[sid, default: 0] &+= 1
        let myRefreshGen = refreshGenerationByServer[sid, default: 0]
        let capturedMutationGen = mutationGenerationByServer[sid, default: 0]

        let currentConn = connectionStates[sid]
        let wasConnected = currentConn?.isConnected ?? false
        let prevCount = serverCountsByServer[sid]?.total
        if reset || currentConn == nil || currentConn == .idle {
            if connectionStates[sid] != .connecting {
                connectionStates[sid] = .connecting
            }
        }
        let syncStartNs = DispatchTime.now().uptimeNanoseconds
        do {
            let result = try await cli.syncMaindata(reset: reset)
            guard isCurrentRefresh(serverID: sid, epoch: capturedEpoch, generation: myRefreshGen),
                  mutationGenerationByServer[sid, default: 0] == capturedMutationGen else {
                return
            }

            let wallSyncMs = Int((DispatchTime.now().uptimeNanoseconds &- syncStartNs) / 1_000_000)
            let reportedMs = result.perfMetrics?.totalMs ?? 0
            let effectiveSyncMs = reportedMs > 0 ? reportedMs : wallSyncMs
            lastSyncDurationMsByServer[sid] = effectiveSyncMs

            let hadNetworkSync = networkSyncedServerIDs.contains(sid)
            let wasOptimisticDirty = optimisticDirtyServerIDs.contains(sid)

            let shouldApplyTorrents = reset
                || result.fullUpdate
                || result.torrentsChanged
                || !hadNetworkSync
                || torrentsByServer[sid] == nil
                || wasOptimisticDirty

            var computedMetaAndFiltered: (meta: ServerTorrentMeta, precomputedFiltered: [TorrentItem]?, canPrecompute: Bool, preFilterGen: UInt64)? = nil
            if shouldApplyTorrents {
                let incomingTorrents = result.torrents
                let canPrecomputeFiltered = !isFilterSortPending
                    && selectedServerID == sid
                    && searchText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
                let preFilterGen = filterSortGeneration
                let statusTabSnap = selectedStatusTab
                let filterSnap = settings.savedFilter
                let sortFieldSnap = settings.sortField
                let sortDescSnap = settings.sortDescending
                let diagnosedSnap = diagnosedIssueIDs
                let hrIndexSnap = hrRuleIndex
                let nowEpochSec = nowEpochMsProvider() / 1000
                let isServerTransmission = server.type == .transmission

                let (meta, precomputedFiltered) = await Task.detached(priority: .userInitiated) { () -> (ServerTorrentMeta, [TorrentItem]?) in
                    let computedMeta = Self.computeServerTorrentMeta(incomingTorrents)
                    guard canPrecomputeFiltered else {
                        return (computedMeta, nil)
                    }
                    if incomingTorrents.isEmpty {
                        return (computedMeta, [])
                    }
                    let filtered = TorrentEngine.filter(
                        incomingTorrents,
                        searchText: "",
                        statusTab: statusTabSnap,
                        filterState: filterSnap,
                        diagnosedIssueIDs: diagnosedSnap,
                        hrIndex: hrIndexSnap,
                        nowEpochSeconds: nowEpochSec,
                        isTransmission: isServerTransmission
                    )
                    let sorted = TorrentEngine.sort(filtered, by: sortFieldSnap, descending: sortDescSnap)
                    return (computedMeta, sorted)
                }.value

                guard isCurrentRefresh(serverID: sid, epoch: capturedEpoch, generation: myRefreshGen),
                      mutationGenerationByServer[sid, default: 0] == capturedMutationGen else {
                    return
                }
                computedMetaAndFiltered = (meta, precomputedFiltered, canPrecomputeFiltered, preFilterGen)
            }

            networkSyncedServerIDs.insert(sid)
            let hadCache = cachedSnapshotServerIDs.remove(sid) != nil

            if let computed = computedMetaAndFiltered {
                if let precomputedFiltered = computed.precomputedFiltered,
                   computed.canPrecompute,
                   !isFilterSortPending,
                   computed.preFilterGen == filterSortGeneration,
                   selectedServerID == sid {
                    installServerTorrents(
                        serverID: sid,
                        torrents: result.torrents,
                        meta: computed.meta,
                        precomputedFilteredTorrents: precomputedFiltered
                    )
                } else {
                    installServerTorrents(
                        serverID: sid,
                        torrents: result.torrents,
                        meta: computed.meta
                    )
                }
                if wasOptimisticDirty {
                    optimisticDirtyServerIDs.remove(sid)
                }
            }

            if transferStateByServer[sid] != result.transferState {
                transferStateByServer[sid] = result.transferState
            }

            let now = currentNowDate()
            let sample = SpeedSample(
                timestamp: now,
                downloadSpeed: result.transferState.dlInfoSpeed,
                uploadSpeed: result.transferState.upInfoSpeed
            )
            let history = TorrentEngine.recordSpeedSample(
                sample,
                into: speedHistoryByServer[sid] ?? [],
                pollingInterval: settings.pollingIntervalSeconds,
                maxSamples: Self.maxSpeedSamples
            )
            speedHistoryByServer[sid] = history
            if now.timeIntervalSince(lastSpeedHistorySavedDate) >= 15 {
                lastSpeedHistorySavedDate = now
                PersistenceService.saveSpeedHistory(speedHistoryByServer, defaults: defaults)
            }

            if categoriesByServer[sid] != result.categories {
                categoriesByServer[sid] = result.categories
            }
            if tagsByServer[sid] != result.tags {
                tagsByServer[sid] = result.tags
            }
            let nextConn = ServerConnectionState.connected(version: result.version)
            if connectionStates[sid] != nextConn {
                connectionStates[sid] = nextConn
            }
            if activeRouteByServer[sid] != result.activeRoute {
                activeRouteByServer[sid] = result.activeRoute
            }
            lastSyncErrorByServer.removeValue(forKey: sid)

            if !loggedColdStartNetworkFirstSync {
                loggedColdStartNetworkFirstSync = true
                let coldMs = Int((DispatchTime.now().uptimeNanoseconds &- appInitUptimeNs) / 1_000_000)
                TorrDeckPerfLog.info(
                    "cold_start source=network_first_sync ms=\(coldMs) syncMs=\(effectiveSyncMs) torrents=\(result.torrents.count) changed=\(shouldApplyTorrents) hadCache=\(hadCache)"
                )
            }

            let hasSavedSnapshot = lastSnapshotSavedEpochMsByServer[sid] != nil
            let shouldScheduleSave: Bool = if !hasSavedSnapshot {
                shouldApplyTorrents
            } else {
                result.fullUpdate || result.torrentsChanged
            }
            if shouldScheduleSave {
                scheduleSnapshotSave(for: sid, force: false)
            }

            syncWidgetSnapshot(forceReload: reset || !wasConnected)

            let newCount = serverCountsByServer[sid]?.total ?? result.torrents.count
            if reset || !wasConnected {
                let verLabel = result.version.isEmpty ? server.type.displayName : result.version
                AppLogger.shared.info("Sync[\(server.name)]", "已连接 \(verLabel)，同步 \(newCount) 个种子")
            } else if let prevCount, prevCount != newCount {
                AppLogger.shared.debug("Sync[\(server.name)]", "种子列表变更: \(prevCount) -> \(newCount)")
            }
        } catch {
            guard isCurrentRefresh(serverID: sid, epoch: capturedEpoch, generation: myRefreshGen) else {
                return
            }
            // 退后台或任务切换导致的取消不应标记为断网错误，也不能污染上次正常连接状态
            if error.isTaskCancellation || Task.isCancelled {
                if !wasConnected, case .connecting = connectionStates[sid] {
                    connectionStates[sid] = .idle
                }
                return
            }
            let wallSyncMs = Int((DispatchTime.now().uptimeNanoseconds &- syncStartNs) / 1_000_000)
            lastSyncDurationMsByServer[sid] = wallSyncMs
            let msg = error.localizedDescription
            let errState = ServerConnectionState.error(msg)
            if connectionStates[sid] != errState {
                connectionStates[sid] = errState
            }
            syncWidgetSnapshot(forceReload: reset || wasConnected)
            if reset || lastSyncErrorByServer[sid] != msg {
                lastSyncErrorByServer[sid] = msg
                AppLogger.shared.error("Sync[\(server.name)]", msg)
            }
        }
    }

    // MARK: - Server CRUD

    func saveServer(_ server: ServerConfig) {
        let previousServer = servers.first { $0.id == server.id }
        let isUpdate = previousServer != nil
        var nextServers = servers
        if let idx = nextServers.firstIndex(where: { $0.id == server.id }) {
            nextServers[idx] = server
        } else {
            var mutable = server
            mutable.sortOrder = nextServers.count
            if nextServers.isEmpty {
                mutable.isDefault = true
            }
            nextServers.append(mutable)
        }
        if server.isDefault {
            for i in nextServers.indices {
                nextServers[i].isDefault = (nextServers[i].id == server.id)
            }
        }
        do {
            try PersistenceService.saveServersOrThrow(nextServers, defaults: defaults, credentialStore: credentialStore)
        } catch {
            AppLogger.shared.error("Security", error.localizedDescription)
            showToast(error.localizedDescription, isError: true)
            return
        }
        let wasEmpty = servers.isEmpty
        servers = nextServers
        if wasEmpty, let first = servers.first {
            selectedServerID = first.id
        }
        if isUpdate {
            snapshotSaveTasks.removeValue(forKey: server.id)?.cancel()
            snapshotCache.enqueueDeleteSnapshot(serverID: server.id)
            lastSnapshotSavedEpochMsByServer.removeValue(forKey: server.id)
            dirtySnapshotServerIDs.remove(server.id)
            cachedSnapshotServerIDs.remove(server.id)
            networkSyncedServerIDs.remove(server.id)
            optimisticDirtyServerIDs.remove(server.id)
            refreshGenerationByServer[server.id, default: 0] &+= 1

            let endpointOrTypeChanged = previousServer.map { prev in
                prev.type != server.type
                    || prev.normalizedBaseURL != server.normalizedBaseURL
                    || prev.normalizedLocalBaseURL != server.normalizedLocalBaseURL
            } ?? true

            if endpointOrTypeChanged {
                torrentsByServer.removeValue(forKey: server.id)
                suspectedRedCountByServer.removeValue(forKey: server.id)
                transferStateByServer.removeValue(forKey: server.id)
                categoriesByServer.removeValue(forKey: server.id)
                tagsByServer.removeValue(forKey: server.id)
                activeRouteByServer.removeValue(forKey: server.id)
                connectionStates[server.id] = .idle
                lastSyncErrorByServer.removeValue(forKey: server.id)
                lastSyncDurationMsByServer.removeValue(forKey: server.id)
            }
        }
        clients[server.id] = clientFactory(server)
        syncWidgetSnapshot(forceReload: true)
        AppLogger.shared.info("Server", "\(isUpdate ? "更新" : "添加")服务器: \(server.name) (\(server.type.displayName))")
        showToast("已保存服务器: \(server.name)")
        Task { await refreshServer(server, reset: true) }
    }

    func deleteServer(_ server: ServerConfig) {
        var nextServers = servers
        nextServers.removeAll { $0.id == server.id }
        for idx in nextServers.indices {
            nextServers[idx].sortOrder = idx
        }
        do {
            try PersistenceService.saveServersOrThrow(nextServers, defaults: defaults, credentialStore: credentialStore)
        } catch {
            AppLogger.shared.error("Security", error.localizedDescription)
            showToast(error.localizedDescription, isError: true)
            return
        }
        PersistenceService.deleteServerCredentials(for: server.id, credentialStore: credentialStore)
        servers = nextServers
        clients.removeValue(forKey: server.id)
        torrentsByServer.removeValue(forKey: server.id)
        suspectedRedCountByServer.removeValue(forKey: server.id)
        transferStateByServer.removeValue(forKey: server.id)
        categoriesByServer.removeValue(forKey: server.id)
        tagsByServer.removeValue(forKey: server.id)
        connectionStates.removeValue(forKey: server.id)
        activeRouteByServer.removeValue(forKey: server.id)
        speedHistoryByServer.removeValue(forKey: server.id)
        lastSyncErrorByServer.removeValue(forKey: server.id)
        networkSyncedServerIDs.remove(server.id)
        cachedSnapshotServerIDs.remove(server.id)
        lastSyncDurationMsByServer.removeValue(forKey: server.id)
        lastSnapshotSavedEpochMsByServer.removeValue(forKey: server.id)
        dirtySnapshotServerIDs.remove(server.id)
        optimisticDirtyServerIDs.remove(server.id)
        refreshGenerationByServer.removeValue(forKey: server.id)
        mutationGenerationByServer.removeValue(forKey: server.id)
        snapshotSaveTasks.removeValue(forKey: server.id)?.cancel()
        snapshotCache.enqueueDeleteSnapshot(serverID: server.id)
        if selectedServerID == server.id {
            selectedServerID = servers.first?.id
        }
        syncWidgetSnapshot(forceReload: true)
        AppLogger.shared.info("Server", "删除服务器: \(server.name)")
        showToast("已删除服务器: \(server.name)")
    }

    func moveServer(fromID: UUID, toID: UUID, persist: Bool = true) {
        let updated = TorrentEngine.reorderServers(servers, movingID: fromID, toTargetID: toID)
        guard updated != servers else { return }
        servers = updated
        if persist {
            commitServerOrder()
        }
    }

    func commitServerOrder() {
        do {
            try PersistenceService.saveServersOrThrow(servers, defaults: defaults, credentialStore: credentialStore)
        } catch {
            AppLogger.shared.error("Security", error.localizedDescription)
            showToast(error.localizedDescription, isError: true)
            return
        }
        syncWidgetSnapshot(forceReload: true)
        AppLogger.shared.debug("Server", "已调整服务器排序")
    }

    func moveServer(id: UUID, step: Int) {
        guard let idx = servers.firstIndex(where: { $0.id == id }) else { return }
        let targetIdx = max(0, min(servers.count - 1, idx + step))
        guard targetIdx != idx else { return }
        moveServer(fromID: id, toID: servers[targetIdx].id)
    }

    // MARK: - Persistence & Toast

    func saveSettings() {
        PersistenceService.saveGlobalSettings(settings, defaults: defaults)
        syncWidgetSnapshot(forceReload: true)
    }

    @discardableResult
    func importBackupData(_ data: Data, passphrase: String? = nil) throws -> Int {
        let archive = try PersistenceService.importBackupData(data, passphrase: passphrase)
        return try importBackup(archive)
    }

    @discardableResult
    func importBackup(_ archive: BackupArchive) throws -> Int {
        let previousIDs = Set(servers.map(\.id))
            .union(PersistenceService.loadServerMetadataOnly(defaults: defaults).map(\.id))
        let importedIDs = Set(archive.savedServers.map(\.id))
        let removedIDs = previousIDs.subtracting(importedIDs)

        try PersistenceService.saveServersOrThrow(archive.savedServers, defaults: defaults, credentialStore: credentialStore)
        for removedID in removedIDs {
            PersistenceService.deleteServerCredentials(for: removedID, credentialStore: credentialStore)
        }
        PersistenceService.saveGlobalSettings(archive.savedGlobalData, defaults: defaults)

        let reloadedServers = PersistenceService.loadServers(defaults: defaults, credentialStore: credentialStore)
        let reloadedSettings = PersistenceService.loadGlobalSettings(defaults: defaults)
        servers = reloadedServers
        settings = reloadedSettings

        clients.removeAll()
        var nextConn: [UUID: ServerConnectionState] = [:]
        for srv in reloadedServers {
            clients[srv.id] = clientFactory(srv)
            nextConn[srv.id] = .idle
        }
        connectionStates = nextConn
        torrentsByServer = [:]
        transferStateByServer = [:]
        categoriesByServer = [:]
        tagsByServer = [:]
        activeRouteByServer = [:]
        suspectedRedCountByServer = [:]
        refreshEpoch &+= 1
        refreshGenerationByServer.removeAll()
        mutationGenerationByServer.removeAll()
        optimisticDirtyServerIDs.removeAll()
        networkSyncedServerIDs.removeAll()
        cachedSnapshotServerIDs.removeAll()
        lastSyncDurationMsByServer.removeAll()
        lastSnapshotSavedEpochMsByServer.removeAll()
        dirtySnapshotServerIDs.removeAll()
        for task in snapshotSaveTasks.values {
            task.cancel()
        }
        snapshotSaveTasks.removeAll()
        snapshotCache.enqueueClearAllSnapshots()
        speedHistoryByServer = speedHistoryByServer.filter { importedIDs.contains($0.key) }
        PersistenceService.saveSpeedHistory(speedHistoryByServer, defaults: defaults, synchronously: true)
        lastSyncErrorByServer.removeAll()
        isMultiSelectMode = false
        selectedTorrentIDs.removeAll()
        trackerDiagnosticSummary = nil
        diagnosedIssueByTorrentID = [:]
        diagnosedIssueIDs = []

        selectedServerID = (reloadedServers.first(where: \.isDefault) ?? reloadedServers.first)?.id
        syncWidgetSnapshot(forceReload: true)
        AppLogger.shared.info("Backup", "恢复配置备份成功，已恢复 \(reloadedServers.count) 台服务器")
        showToast("恢复配置文件成功, 已恢复服务器: \(reloadedServers.count) 台")
        Task { await refreshAllServers(reset: true, includeAllServers: true) }
        return reloadedServers.count
    }

    func showToast(_ message: String, isError: Bool = false) {
        toastTask?.cancel()
        withAnimation(.spring(duration: 0.3)) {
            activeToast = ToastMessage(text: message, isError: isError)
        }
        toastTask = Task { [weak self] in
            try? await Task.sleep(for: .seconds(2.6))
            guard !Task.isCancelled else { return }
            await MainActor.run {
                withAnimation(.easeOut(duration: 0.25)) {
                    self?.activeToast = nil
                }
            }
        }
    }

    // MARK: - Clipboard Sniffing

    func checkClipboardOnForeground() {
        #if canImport(UIKit)
        guard settings.clipboardSniffMode != .disabled, !servers.isEmpty, !showAddTorrentSheet, !showPrivacySheet else {
            return
        }
        let pb = UIPasteboard.general
        let currentCount = pb.changeCount
        guard currentCount != lastSeenPasteboardChangeCount else { return }
        lastSeenPasteboardChangeCount = currentCount

        switch settings.clipboardSniffMode {
        case .disabled:
            return
        case .silentBanner:
            guard pb.hasStrings || pb.hasURLs || pb.contains(pasteboardTypes: ["org.bittorrent.torrent"]) else { return }
            withAnimation(.spring(duration: 0.3)) {
                pendingClipboardPrompt = .silentChange(changeCount: currentCount)
            }
        case .autoDetect:
            if let torrentData = pb.data(forPasteboardType: "org.bittorrent.torrent"), !torrentData.isEmpty {
                let digest = TorrentLinkDetector.sha256Hex(torrentData)
                guard digest != lastHandledClipboardDigest else { return }
                lastHandledClipboardDigest = digest
                pendingClipboardPrompt = nil
                pendingTorrentFiles.append(("clipboard.torrent", torrentData))
                showAddTorrentSheet = true
                AppLogger.shared.info("Clipboard", "剪贴板自动解析 .torrent 文件，已呼出添加种子页")
                return
            }

            let raw: String?
            if let strings = pb.strings, !strings.isEmpty {
                raw = strings.joined(separator: "\n")
            } else if let str = pb.string, !str.isEmpty {
                raw = str
            } else if let urlStr = pb.url?.absoluteString, !urlStr.isEmpty {
                raw = urlStr
            } else {
                raw = nil
            }
            guard let raw,
                  let detected = TorrentLinkDetector.detect(in: raw),
                  detected.digest != lastHandledClipboardDigest else {
                return
            }
            acceptDetectedClipboard(detected)
        }
        #endif
    }

    func handleClipboardPastedText(_ rawText: String) {
        withAnimation(.easeOut(duration: 0.2)) {
            pendingClipboardPrompt = nil
        }
        guard let detected = TorrentLinkDetector.detect(in: rawText) else {
            showToast("剪贴板中未检测到磁力链、InfoHash 或 .torrent 链接", isError: true)
            return
        }
        acceptDetectedClipboard(detected)
    }

    func acceptDetectedClipboard(_ result: ClipboardDetectionResult) {
        lastHandledClipboardDigest = result.digest
        withAnimation(.easeOut(duration: 0.2)) {
            pendingClipboardPrompt = nil
        }
        pendingMagnetOrURLText = result.joinedURLsText
        showAddTorrentSheet = true
        AppLogger.shared.info("Clipboard", "剪贴板导入：\(result.summaryText)")
    }

    func dismissClipboardPrompt() {
        if case .detected(let result) = pendingClipboardPrompt {
            lastHandledClipboardDigest = result.digest
        }
        withAnimation(.easeOut(duration: 0.2)) {
            pendingClipboardPrompt = nil
        }
    }

    // MARK: - Incoming Deep Link & Torrent File

    func handleIncomingURL(_ url: URL) {
        if let widgetTarget = TorrDeckWidgetConstants.parseDeepLink(url) {
            switch widgetTarget {
            case .overview:
                selectedTorrentIDs.removeAll()
                isMultiSelectMode = false
                navigation.openOverview()
                Task { await refreshAllServers(reset: false, includeAllServers: true) }
                AppLogger.shared.info("DeepLink", "通过小组件打开全服数据总览")
            case .torrents:
                openServerTorrents(nil)
                AppLogger.shared.info("DeepLink", "通过小组件打开全部种子列表")
            case .server(let serverID):
                if let srv = servers.first(where: { $0.id == serverID }) {
                    openServerTorrents(srv)
                    AppLogger.shared.info("DeepLink", "通过小组件打开服务器: \(srv.name)")
                } else {
                    navigation.openOverview()
                    Task { await refreshAllServers(reset: false, includeAllServers: true) }
                    AppLogger.shared.info("DeepLink", "小组件目标服务器不存在，已回退至数据总览")
                }
            }
            return
        }

        let scheme = url.scheme?.lowercased() ?? ""
        if scheme == "magnet" {
            pendingMagnetOrURLText = url.absoluteString
            navigation.openTorrents()
            showAddTorrentSheet = true
            AppLogger.shared.info("DeepLink", "接收到磁力链接导入请求")
            return
        }
        if url.isFileURL {
            let scoped = url.startAccessingSecurityScopedResource()
            defer { if scoped { url.stopAccessingSecurityScopedResource() } }
            if let data = try? Data(contentsOf: url) {
                pendingTorrentFiles.append((url.lastPathComponent, data))
                navigation.openTorrents()
                showAddTorrentSheet = true
                AppLogger.shared.info("DeepLink", "导入种子文件: \(url.lastPathComponent)")
            } else {
                AppLogger.shared.warn("DeepLink", "读取种子文件失败: \(url.lastPathComponent)")
            }
        }
    }

    // MARK: - Torrent Operations (Single & Batch Grouped by Server)

    func performAction(
        on torrents: [TorrentItem],
        label: String,
        operation: @escaping (any TorrentClientProtocol, [TorrentItem]) async throws -> Void
    ) async {
        await executeAction(on: torrents, label: label, optimisticPatch: nil, operation: operation)
    }

    private func executeAction(
        on torrents: [TorrentItem],
        label: String,
        optimisticPatch: (@Sendable ([TorrentItem], Set<String>) -> [TorrentItem])?,
        operation: @escaping (any TorrentClientProtocol, [TorrentItem]) async throws -> Void
    ) async {
        let grouped = Dictionary(grouping: torrents, by: \.serverID)
        var okCount = 0
        var failedCount = 0
        var lastError: String?
        for (sid, items) in grouped {
            guard let cli = client(for: sid) else {
                failedCount += items.count
                lastError = "未找到对应服务器客户端"
                continue
            }
            do {
                try await operation(cli, items)
                okCount += items.count
                mutationGenerationByServer[sid, default: 0] &+= 1
                await cli.invalidateInFlightNormalSync()
                if let optimisticPatch {
                    let targetIDs = Set(items.map(\.id))
                    let capturedEpoch = refreshEpoch
                    for _ in 0..<3 {
                        guard capturedEpoch == refreshEpoch,
                              servers.contains(where: { $0.id == sid }),
                              let baseList = torrentsByServer[sid] else { break }
                        let baseRev = serverTorrentsRevision[sid] ?? 0
                        let (patched, meta) = await Task.detached(priority: .userInitiated) {
                            let nextList = optimisticPatch(baseList, targetIDs)
                            return (nextList, Self.computeServerTorrentMeta(nextList))
                        }.value
                        guard capturedEpoch == refreshEpoch,
                              servers.contains(where: { $0.id == sid }) else { break }
                        if (serverTorrentsRevision[sid] ?? 0) == baseRev {
                            mutationGenerationByServer[sid, default: 0] &+= 1
                            optimisticDirtyServerIDs.insert(sid)
                            installServerTorrents(serverID: sid, torrents: patched, meta: meta)
                            break
                        }
                    }
                }
                if let srv = servers.first(where: { $0.id == sid }) {
                    await refreshServer(srv, reset: false)
                }
            } catch {
                if error.isTaskCancellation || Task.isCancelled { return }
                failedCount += items.count
                lastError = error.localizedDescription
                AppLogger.shared.error(label, error.localizedDescription)
            }
        }
        if failedCount > 0 && okCount == 0 {
            showToast("\(label)失败: \(lastError ?? "未知错误")", isError: true)
        } else if failedCount > 0 && okCount > 0 {
            let detail = lastError.map { " (\($0))" } ?? ""
            AppLogger.shared.warn(label, "部分失败: 成功 \(okCount), 失败 \(failedCount)\(detail)")
            showToast("\(label)部分失败 (成功 \(okCount)，失败 \(failedCount))", isError: true)
        } else {
            AppLogger.shared.info(label, "成功处理 \(okCount) 个种子")
            showToast("\(label)成功 (\(okCount))")
        }
    }

    func startTorrents(_ torrents: [TorrentItem]) async {
        await executeAction(
            on: torrents,
            label: "继续",
            optimisticPatch: { current, targetIDs in
                current.map { item in
                    guard targetIDs.contains(item.id), item.state.isPausedGroup else { return item }
                    var copy = item
                    let nextState: TorrentUnifiedState = item.progress >= 1.0 ? .stalledUP : .downloading
                    copy.state = nextState
                    copy.rawState = nextState.rawValue
                    return copy
                }
            }
        ) { cli, items in
            try await cli.startTorrents(items)
        }
    }

    func pauseTorrents(_ torrents: [TorrentItem]) async {
        await executeAction(
            on: torrents,
            label: "暂停",
            optimisticPatch: { current, targetIDs in
                current.map { item in
                    guard targetIDs.contains(item.id) else { return item }
                    var copy = item
                    let nextState: TorrentUnifiedState = (item.progress >= 1.0 || item.state.isSeedingGroup) ? .pausedUP : .pausedDL
                    copy.state = nextState
                    copy.rawState = nextState.rawValue
                    copy.dlSpeed = 0
                    copy.upSpeed = 0
                    return copy
                }
            }
        ) { cli, items in
            try await cli.pauseTorrents(items)
        }
    }

    func setCategory(_ torrents: [TorrentItem], category: String) async {
        let targetCategory = category
        await executeAction(
            on: torrents,
            label: "设置分类",
            optimisticPatch: { current, targetIDs in
                current.map { item in
                    guard targetIDs.contains(item.id) else { return item }
                    var copy = item
                    copy.category = targetCategory
                    return copy
                }
            }
        ) { cli, items in
            try await cli.setCategory(items, category: targetCategory)
        }
    }

    func addTags(_ torrents: [TorrentItem], tags: [String]) async {
        let cleanedTags = tags.map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }.filter { !$0.isEmpty }
        await executeAction(
            on: torrents,
            label: "添加标签",
            optimisticPatch: { current, targetIDs in
                guard !cleanedTags.isEmpty else { return current }
                return current.map { item in
                    guard targetIDs.contains(item.id) else { return item }
                    var copy = item
                    var seen = Set(item.tags)
                    var merged = item.tags
                    for tag in cleanedTags where seen.insert(tag).inserted {
                        merged.append(tag)
                    }
                    copy.tags = merged
                    return copy
                }
            }
        ) { cli, items in
            try await cli.addTags(items, tags: tags)
        }
    }

    func removeTags(_ torrents: [TorrentItem], tags: [String]) async {
        let removeSet = Set(tags.map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }.filter { !$0.isEmpty })
        await executeAction(
            on: torrents,
            label: "移除标签",
            optimisticPatch: { current, targetIDs in
                guard !removeSet.isEmpty else { return current }
                return current.map { item in
                    guard targetIDs.contains(item.id) else { return item }
                    var copy = item
                    copy.tags = item.tags.filter { !removeSet.contains($0) }
                    return copy
                }
            }
        ) { cli, items in
            try await cli.removeTags(items, tags: tags)
        }
    }

    func deleteTorrentsSafely(_ torrents: [TorrentItem], deleteFiles: Bool, deleteCrossSeed: Bool) async {
        let poolSnapshot = allTorrents
        let split = await Task.detached(priority: .userInitiated) {
            TorrentEngine.batchSafeDeleteSplit(
                selected: torrents,
                allTorrents: poolSnapshot,
                deleteCrossSeed: deleteCrossSeed,
                deleteDataIfNotCrossSeed: deleteFiles
            )
        }.value
        let allToDelete = split.withFiles + split.torrentOnly
        if settings.reannounceBeforeDelete && !allToDelete.isEmpty {
            let grouped = Dictionary(grouping: allToDelete, by: \.serverID)
            var anyReannounced = false
            for (sid, items) in grouped {
                guard let cli = client(for: sid) else { continue }
                do {
                    try await cli.reannounceTorrents(items)
                    anyReannounced = true
                } catch {
                    if error.isTaskCancellation || Task.isCancelled { return }
                    AppLogger.shared.warn("Reannounce", "删除前强制汇报失败，将继续执行删除: \(error.localizedDescription)")
                }
            }
            if anyReannounced && reannounceBeforeDeleteDelay > .zero {
                showToast("正在向 Tracker 汇报，稍候执行删除...")
                do {
                    try await Task.sleep(for: reannounceBeforeDeleteDelay)
                } catch {
                    return
                }
            }
        }
        if !split.withFiles.isEmpty {
            await executeAction(
                on: split.withFiles,
                label: "删除种子及文件",
                optimisticPatch: { current, targetIDs in
                    current.filter { !targetIDs.contains($0.id) }
                }
            ) { cli, items in
                try await cli.deleteTorrents(items, deleteFiles: true)
            }
        }
        if !split.torrentOnly.isEmpty {
            await executeAction(
                on: split.torrentOnly,
                label: "删除种子(保留辅种文件)",
                optimisticPatch: { current, targetIDs in
                    current.filter { !targetIDs.contains($0.id) }
                }
            ) { cli, items in
                try await cli.deleteTorrents(items, deleteFiles: false)
            }
        }
        isMultiSelectMode = false
        selectedTorrentIDs.removeAll()
    }

    func batchAddTracker(url: String, to torrents: [TorrentItem]) async {
        let cleaned = url.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !cleaned.isEmpty else {
            showToast("Tracker 地址为空", isError: true)
            return
        }
        var success = 0
        var fail = 0
        for t in torrents {
            guard let cli = client(for: t.serverID) else { fail += 1; continue }
            do {
                try await cli.addTrackers(to: t, urls: [cleaned])
                success += 1
            } catch {
                fail += 1
                AppLogger.shared.error("BatchAddTracker", "\(t.name): \(error.localizedDescription)")
            }
        }
        await refreshAllServers(reset: false)
        if success > 0 {
            AppLogger.shared.info("BatchAddTracker", "添加 Tracker 成功: \(success), 失败: \(fail)")
        }
        showToast("添加 Tracker 完成 (成功: \(success), 失败: \(fail))", isError: fail > 0)
    }

    func batchReplaceTracker(origUrl: String, newUrl: String, on torrents: [TorrentItem]) async {
        let orig = origUrl.trimmingCharacters(in: .whitespacesAndNewlines)
        let repl = newUrl.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !orig.isEmpty, !repl.isEmpty else {
            showToast("请输入原 Tracker 与新 Tracker", isError: true)
            return
        }
        var success = 0
        var skipped = 0
        var fail = 0
        for t in torrents {
            guard let cli = client(for: t.serverID) else { fail += 1; continue }
            do {
                let trackers = try await cli.fetchTrackers(for: t)
                if let match = trackers.first(where: { $0.url == orig }) {
                    try await cli.editTracker(on: t, origUrl: orig, newUrl: repl, trackerId: match.trId)
                    success += 1
                } else {
                    skipped += 1
                }
            } catch {
                fail += 1
                AppLogger.shared.error("BatchEditTracker", "\(t.name): \(error.localizedDescription)")
            }
        }
        await refreshAllServers(reset: false)
        if success > 0 {
            AppLogger.shared.info("BatchEditTracker", "修改 Tracker 成功: \(success), 跳过: \(skipped), 失败: \(fail)")
        }
        showToast("修改 Tracker 完成 (成功: \(success), 跳过: \(skipped), 失败: \(fail))", isError: fail > 0)
    }

    func batchRemoveTracker(url: String, from torrents: [TorrentItem]) async {
        let target = url.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !target.isEmpty else {
            showToast("请输入要删除的 Tracker", isError: true)
            return
        }
        var success = 0
        var skipped = 0
        var fail = 0
        for t in torrents {
            guard let cli = client(for: t.serverID) else { fail += 1; continue }
            do {
                let trackers = try await cli.fetchTrackers(for: t)
                let matches = trackers.filter { $0.url == target }
                if !matches.isEmpty {
                    try await cli.removeTrackers(from: t, urls: [target], trackerIds: matches.compactMap(\.trId))
                    success += 1
                } else {
                    skipped += 1
                }
            } catch {
                fail += 1
                AppLogger.shared.error("BatchRemoveTracker", "\(t.name): \(error.localizedDescription)")
            }
        }
        await refreshAllServers(reset: false)
        if success > 0 {
            AppLogger.shared.info("BatchRemoveTracker", "删除 Tracker 成功: \(success), 跳过: \(skipped), 失败: \(fail)")
        }
        showToast("删除 Tracker 完成 (成功: \(success), 跳过: \(skipped), 失败: \(fail))", isError: fail > 0)
    }

    // MARK: - Tracker Health & Red Torrent Diagnostics

    var suspectedRedTorrentCount: Int {
        servers.reduce(0) { count, srv in
            count + (suspectedRedCountByServer[srv.id] ?? 0)
        }
    }

    var scopedSuspectedRedTorrentCount: Int {
        if let sid = selectedServerID {
            return suspectedRedCountByServer[sid] ?? 0
        }
        return suspectedRedTorrentCount
    }

    var trackerDiagnosticBadgeCount: Int {
        if let summary = trackerDiagnosticSummary, trackerDiagnosticsServerFilterID == nil {
            return summary.totalIssueCount
        }
        return suspectedRedTorrentCount
    }

    var toolsTabBadgeCount: Int {
        TrackerBadgeCalculator.tabBadgeCount(
            mode: settings.redTorrentBadgeMode,
            totalIssueCount: trackerDiagnosticBadgeCount,
            diagnosedIssueIDs: diagnosedIssueIDs,
            acknowledgedIssueIDs: acknowledgedDiagnosticIssueIDs,
            hasAcknowledgedInSession: hasAcknowledgedDiagnosticsInSession,
            persistedAcknowledgedCount: settings.acknowledgedRedTorrentCount
        )
    }

    func acknowledgeTrackerDiagnostics() {
        hasAcknowledgedDiagnosticsInSession = true
        if !diagnosedIssueIDs.isEmpty {
            acknowledgedDiagnosticIssueIDs = diagnosedIssueIDs
        }
        let currentCount = trackerDiagnosticBadgeCount
        if settings.acknowledgedRedTorrentCount != currentCount {
            settings.acknowledgedRedTorrentCount = currentCount
            saveSettings()
        }
    }

    var trackerDiagnosticScopeCount: Int {
        if let sid = trackerDiagnosticsServerFilterID, servers.contains(where: { $0.id == sid }) {
            return serverCountsByServer[sid]?.total ?? 0
        }
        return servers.reduce(0) { $0 + (serverCountsByServer[$1.id]?.total ?? 0) }
    }

    var trackerDiagnosticScopedSuspectedCount: Int {
        if let sid = trackerDiagnosticsServerFilterID, servers.contains(where: { $0.id == sid }) {
            return suspectedRedCountByServer[sid] ?? 0
        }
        return suspectedRedTorrentCount
    }

    var trackerDiagnosticScopedTorrents: [TorrentItem] {
        if let sid = trackerDiagnosticsServerFilterID, servers.contains(where: { $0.id == sid }) {
            return torrentsByServer[sid] ?? []
        }
        return allTorrents
    }

    func openTrackerDiagnostics(serverID: UUID? = nil, autoScan: Bool = true) {
        trackerDiagnosticsServerFilterID = serverID
        navigation.openTrackerDiagnostics()
        if autoScan && !isScanningTrackers && !servers.isEmpty {
            startTrackerDiagnosticsScan()
        }
    }

    func setIgnoreMultiTrackerWarnings(_ enabled: Bool) {
        guard settings.ignoreMultiTrackerWarnings != enabled else { return }
        settings.ignoreMultiTrackerWarnings = enabled
        saveSettings()
        if trackerDiagnosticSummary != nil {
            Task { await rebuildTrackerDiagnosticSummary() }
        }
    }

    func applyQuickTrackerIssueFilter() {
        selectedStatusTab = .all
        settings.savedFilter.onlyTrackerIssues = true
        saveSettings()
        showToast("已筛选红种 / Tracker 异常任务")
    }

    private func recommendedTrackerScanConcurrency(for server: ServerConfig) -> Int {
        if activeRouteByServer[server.id] == .local { return 12 }
        if Self.isPrivateLANURL(server.normalizedBaseURL) { return 12 }
        return 8
    }

    private static func isPrivateLANURL(_ urlString: String) -> Bool {
        guard let host = URL(string: urlString)?.host?.lowercased(), !host.isEmpty else { return false }
        if host == "localhost" || host == "::1" || host.hasPrefix("127.") || host.hasPrefix("10.") || host.hasPrefix("192.168.") {
            return true
        }
        if host.hasSuffix(".local") || host.hasSuffix(".lan") {
            return true
        }
        if host.hasPrefix("172.") {
            let parts = host.split(separator: ".")
            if parts.count >= 2, let second = Int(parts[1]), (16...31).contains(second) {
                return true
            }
        }
        return false
    }

    func cancelTrackerDiagnosticsScan() {
        trackerScanTask?.cancel()
        trackerScanTask = nil
        isScanningTrackers = false
    }

    func startTrackerDiagnosticsScan(mode: TrackerScanMode? = nil) {
        if let mode {
            trackerScanMode = mode
        }
        let activeMode = trackerScanMode
        trackerScanTask?.cancel()
        trackerScanError = nil

        trackerScanTask = Task { [weak self] in
            guard let self else { return }
            self.isScanningTrackers = true
            self.trackerScanProgressCompleted = 0
            self.trackerScanProgressTotal = 0

            defer {
                self.isScanningTrackers = false
                self.trackerScanTask = nil
            }

            // 若当前范围内尚无缓存种子数据，先刷新对应服务器主数据
            if self.trackerDiagnosticScopedTorrents.isEmpty && !self.servers.isEmpty {
                if let sid = self.trackerDiagnosticsServerFilterID,
                   let srv = self.servers.first(where: { $0.id == sid }) {
                    await self.refreshServer(srv, reset: false)
                } else {
                    await self.refreshAllServers(reset: false, includeAllServers: true)
                }
            }

            if Task.isCancelled { return }

            let scopeTorrents = self.trackerDiagnosticScopedTorrents
            let scopedServerIDs: Set<UUID> = {
                if let sid = self.trackerDiagnosticsServerFilterID,
                   self.servers.contains(where: { $0.id == sid }) {
                    return [sid]
                }
                return Set(self.servers.map(\.id))
            }()
            var batchSupportedServerIDs = Set<UUID>()
            for srv in self.servers where scopedServerIDs.contains(srv.id) && srv.type == .qbittorrent {
                if let cli = self.client(for: srv.id), await cli.supportsBatchTrackers {
                    batchSupportedServerIDs.insert(srv.id)
                }
            }
            if Task.isCancelled { return }

            let candidates = TrackerDiagnosticsEngine.selectScanCandidates(
                from: scopeTorrents,
                mode: activeMode,
                previouslyAnomalousIDs: self.knownAnomalousTorrentIDs,
                batchSupportedServerIDs: batchSupportedServerIDs
            )
            self.trackerScanProgressTotal = candidates.count

            let grouped = Dictionary(grouping: candidates, by: \.serverID)
            var fetchedByTorrentID: [String: [TorrentTracker]] = [:]
            var scannedIDs = Set<String>()
            var baseCompleted = 0
            var errorMessages: [String] = []

            for srv in self.servers {
                guard let serverCandidates = grouped[srv.id], !serverCandidates.isEmpty else { continue }
                guard let cli = self.client(for: srv.id) else { continue }
                if Task.isCancelled { return }

                let currentBase = baseCompleted
                let concurrency = self.recommendedTrackerScanConcurrency(for: srv)
                do {
                    let batch = try await cli.fetchTrackersBatch(
                        for: serverCandidates,
                        maxConcurrency: concurrency
                    ) { [weak self] done, _ in
                        let updatedDone = currentBase + done
                        Task { @MainActor [weak self] in
                            guard let self, self.isScanningTrackers else { return }
                            if updatedDone > self.trackerScanProgressCompleted {
                                self.trackerScanProgressCompleted = updatedDone
                            }
                        }
                    }
                    for t in serverCandidates {
                        scannedIDs.insert(t.id)
                        if let list = batch[t.hash] {
                            fetchedByTorrentID[t.id] = list
                        }
                    }
                } catch is CancellationError {
                    return
                } catch {
                    let msg = "\(srv.name): \(error.localizedDescription)"
                    errorMessages.append(msg)
                    AppLogger.shared.error("TrackerDiag", "扫描失败 - \(msg)")
                }
                baseCompleted += serverCandidates.count
                self.trackerScanProgressCompleted = max(self.trackerScanProgressCompleted, baseCompleted)
            }

            if Task.isCancelled { return }

            // 仅刷新当前扫描范围内服务器的缓存，保留其他服务器的历史扫描结果
            let scopedPrefixes = scopedServerIDs.map { "\($0.uuidString)::" }
            self.cachedScannedTrackersByTorrentID = self.cachedScannedTrackersByTorrentID.filter { key, _ in
                !scopedPrefixes.contains(where: { key.hasPrefix($0) })
            }
            for (k, v) in fetchedByTorrentID {
                self.cachedScannedTrackersByTorrentID[k] = v
            }
            self.cachedScannedTorrentIDs = self.cachedScannedTorrentIDs.filter { key in
                !scopedPrefixes.contains(where: { key.hasPrefix($0) })
            }
            self.cachedScannedTorrentIDs.formUnion(scannedIDs)
            self.trackerScanError = errorMessages.isEmpty ? nil : errorMessages.joined(separator: "；")
            await self.rebuildTrackerDiagnosticSummary(mode: activeMode)

            if let summary = self.trackerDiagnosticSummary {
                AppLogger.shared.info(
                    "TrackerDiag",
                    "诊断完成 (\(activeMode.title))：范围 \(summary.totalTorrentsInScope)，已检 \(summary.scannedTorrentsCount)，跳过 \(summary.skippedUnscannedCount)，红种 \(summary.redCount)，警告 \(summary.warningCount)，忽略警告 \(summary.ignoredWarningCount)"
                )
            }
        }
    }

    private func rebuildTrackerDiagnosticSummary(mode: TrackerScanMode? = nil) async {
        let activeMode = mode ?? trackerDiagnosticSummary?.mode ?? trackerScanMode
        let serverNames = Dictionary(uniqueKeysWithValues: servers.map { ($0.id, $0.name) })
        let scopeTorrents = trackerDiagnosticScopedTorrents
        let scannedSnapshot = cachedScannedTorrentIDs
        let trackersSnapshot = cachedScannedTrackersByTorrentID
        let poolSnapshot = allTorrents
        let ignoreWarnings = settings.ignoreMultiTrackerWarnings
        let scopedServerIDs: Set<UUID> = {
            if let sid = trackerDiagnosticsServerFilterID,
               servers.contains(where: { $0.id == sid }) {
                return [sid]
            }
            return Set(servers.map(\.id))
        }()
        trackerSummaryGeneration &+= 1
        let generation = trackerSummaryGeneration

        let summary = await Task.detached(priority: .userInitiated) {
            TrackerDiagnosticsEngine.buildSummary(
                mode: activeMode,
                allTorrentsInScope: scopeTorrents,
                scannedTorrentIDs: scannedSnapshot,
                trackersByTorrentID: trackersSnapshot,
                serverNamesByID: serverNames,
                allTorrentsPool: poolSnapshot,
                ignoreMultiTrackerWarnings: ignoreWarnings
            )
        }.value

        guard generation == trackerSummaryGeneration else { return }
        trackerDiagnosticSummary = summary

        // 回写主列表 O(1) 红种索引，并同步更新增量复扫记忆集合
        let liveIDs = Set(allTorrents.map(\.id))
        var nextIssueMap = diagnosedIssueByTorrentID.filter { id, diag in
            liveIDs.contains(id) && !scopedServerIDs.contains(diag.torrent.serverID)
        }
        var currentScopeIssueIDs = Set<String>()
        for diag in summary.allIssues {
            nextIssueMap[diag.id] = diag
            currentScopeIssueIDs.insert(diag.id)
        }
        diagnosedIssueByTorrentID = nextIssueMap
        diagnosedIssueIDs = Set(nextIssueMap.keys)

        let scannedInScope = Set(scopeTorrents.map(\.id)).intersection(scannedSnapshot)
        knownAnomalousTorrentIDs.subtract(scannedInScope.subtracting(currentScopeIssueIDs))
        knownAnomalousTorrentIDs.formUnion(currentScopeIssueIDs)
        knownAnomalousTorrentIDs.formIntersection(liveIDs)
    }

    func rescanDiagnosticItems(_ items: [TorrentTrackerDiagnostic]) async {
        guard !items.isEmpty else { return }
        let grouped = Dictionary(grouping: items.map(\.torrent), by: \.serverID)
        for (sid, torrents) in grouped {
            guard let cli = client(for: sid) else { continue }
            if let batch = try? await cli.fetchTrackersBatch(for: torrents, maxConcurrency: 8, onProgress: nil) {
                for t in torrents {
                    cachedScannedTorrentIDs.insert(t.id)
                    if let list = batch[t.hash] {
                        cachedScannedTrackersByTorrentID[t.id] = list
                    }
                }
            }
        }
        await rebuildTrackerDiagnosticSummary()
    }

    func batchReannounceDiagnosticItems(_ items: [TorrentTrackerDiagnostic]) async {
        let torrents = items.map(\.torrent)
        guard !torrents.isEmpty else { return }
        await performAction(on: torrents, label: "批量强制汇报") { cli, list in
            try await cli.reannounceTorrents(list)
        }
        try? await Task.sleep(for: .milliseconds(1200))
        await rescanDiagnosticItems(items)
    }

    func batchRecheckDiagnosticItems(_ items: [TorrentTrackerDiagnostic]) async {
        let torrents = items.map(\.torrent)
        guard !torrents.isEmpty else { return }
        await performAction(on: torrents, label: "一键验证种子文件") { cli, list in
            try await cli.recheckTorrents(list)
        }
        try? await Task.sleep(for: .milliseconds(1200))
        await rescanDiagnosticItems(items)
    }

    @discardableResult
    func batchRewriteTrackers(
        items: [TorrentTrackerDiagnostic],
        rule: TrackerRewriteRule,
        reannounceAfter: Bool
    ) async -> (updated: Int, skipped: Int, failed: Int) {
        guard rule.isValid else {
            showToast("请填写完整的替换参数", isError: true)
            return (0, 0, 0)
        }

        struct RewriteTaskOutcome: Sendable {
            let torrent: TorrentItem
            let updatedTrackers: Int
            let errorMessage: String?
        }

        var updatedTrackers = 0
        var skippedTorrents = 0
        var failedCount = 0
        var updatedTorrents: [TorrentItem] = []
        var affectedServerIDs = Set<UUID>()

        let groupedByServer = Dictionary(grouping: items, by: { $0.torrent.serverID })
        for (serverID, serverItems) in groupedByServer {
            guard let cli = client(for: serverID) else {
                failedCount += serverItems.count
                continue
            }
            let concurrency = min(6, max(1, serverItems.count))
            await withTaskGroup(of: RewriteTaskOutcome.self) { group in
                var nextIdx = 0
                for _ in 0..<concurrency {
                    let item = serverItems[nextIdx]
                    nextIdx += 1
                    group.addTask {
                        do {
                            let trackers = item.trackers.isEmpty ? (try await cli.fetchTrackers(for: item.torrent)) : item.trackers
                            var count = 0
                            for tr in trackers where TrackerDiagnosticsEngine.isRealTracker(tr) {
                                guard let newURL = TrackerDiagnosticsEngine.rewriteTrackerURL(tr.url, rule: rule) else { continue }
                                try await cli.editTracker(on: item.torrent, origUrl: tr.url, newUrl: newURL, trackerId: tr.trId)
                                count += 1
                            }
                            return RewriteTaskOutcome(torrent: item.torrent, updatedTrackers: count, errorMessage: nil)
                        } catch {
                            return RewriteTaskOutcome(torrent: item.torrent, updatedTrackers: 0, errorMessage: error.localizedDescription)
                        }
                    }
                }

                while let outcome = await group.next() {
                    if let err = outcome.errorMessage {
                        failedCount += 1
                        AppLogger.shared.error("TrackerRescue", "\(outcome.torrent.name): 替换 Tracker 失败 - \(err)")
                    } else if outcome.updatedTrackers > 0 {
                        updatedTrackers += outcome.updatedTrackers
                        updatedTorrents.append(outcome.torrent)
                        affectedServerIDs.insert(outcome.torrent.serverID)
                    } else {
                        skippedTorrents += 1
                    }

                    if nextIdx < serverItems.count {
                        let item = serverItems[nextIdx]
                        nextIdx += 1
                        group.addTask {
                            do {
                                let trackers = item.trackers.isEmpty ? (try await cli.fetchTrackers(for: item.torrent)) : item.trackers
                                var count = 0
                                for tr in trackers where TrackerDiagnosticsEngine.isRealTracker(tr) {
                                    guard let newURL = TrackerDiagnosticsEngine.rewriteTrackerURL(tr.url, rule: rule) else { continue }
                                    try await cli.editTracker(on: item.torrent, origUrl: tr.url, newUrl: newURL, trackerId: tr.trId)
                                    count += 1
                                }
                                return RewriteTaskOutcome(torrent: item.torrent, updatedTrackers: count, errorMessage: nil)
                            } catch {
                                return RewriteTaskOutcome(torrent: item.torrent, updatedTrackers: 0, errorMessage: error.localizedDescription)
                            }
                        }
                    }
                }
            }
        }

        if reannounceAfter && !updatedTorrents.isEmpty {
            let grouped = Dictionary(grouping: updatedTorrents, by: \.serverID)
            for (sid, list) in grouped {
                guard let cli = client(for: sid) else { continue }
                try? await cli.reannounceTorrents(list)
            }
        }

        for sid in affectedServerIDs {
            if let srv = servers.first(where: { $0.id == sid }) {
                await refreshServer(srv, reset: false)
            }
        }

        if reannounceAfter && !updatedTorrents.isEmpty {
            try? await Task.sleep(for: .milliseconds(1000))
        }
        await rescanDiagnosticItems(items)

        AppLogger.shared.info(
            "TrackerRescue",
            "批量替换 Tracker 完成 (模式: \(rule.mode.title), 更新: \(updatedTrackers), 跳过: \(skippedTorrents), 失败: \(failedCount))"
        )
        showToast(
            "替换 Tracker 完成 (更新 \(updatedTrackers) 条，跳过 \(skippedTorrents)，失败 \(failedCount))",
            isError: updatedTrackers == 0 && failedCount > 0
        )
        return (updatedTrackers, skippedTorrents, failedCount)
    }

    func deleteDiagnosticTorrentsSafely(_ torrents: [TorrentItem], deleteFiles: Bool, deleteCrossSeed: Bool) async {
        guard !torrents.isEmpty else { return }
        await deleteTorrentsSafely(torrents, deleteFiles: deleteFiles, deleteCrossSeed: deleteCrossSeed)
        let deletedIDs = Set(torrents.map(\.id))
        for id in deletedIDs {
            cachedScannedTrackersByTorrentID.removeValue(forKey: id)
            cachedScannedTorrentIDs.remove(id)
            knownAnomalousTorrentIDs.remove(id)
            diagnosedIssueByTorrentID.removeValue(forKey: id)
        }
        diagnosedIssueIDs.subtract(deletedIDs)
        await rebuildTrackerDiagnosticSummary()
    }
}

import Foundation
import Observation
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

@Observable
@MainActor
final class AppState {
    var servers: [ServerConfig] = []
    var settings: GlobalSettings = GlobalSettings()

    var selectedServerID: UUID? = nil // nil means aggregate all servers when multiple exist, or first default server
    var navigation = AppNavigationState()
    var selectedStatusTab: StatusTabKey = .all
    var searchText: String = ""

    var torrentsByServer: [UUID: [TorrentItem]] = [:] {
        didSet {
            torrentsRevision &+= 1
            derivedCache.invalidateTorrents()
        }
    }
    var transferStateByServer: [UUID: ServerTransferState] = [:]
    var categoriesByServer: [UUID: [TorrentCategory]] = [:]
    var tagsByServer: [UUID: [String]] = [:]
    var connectionStates: [UUID: ServerConnectionState] = [:]
    var activeRouteByServer: [UUID: ServerEndpointRoute] = [:]
    var speedHistoryByServer: [UUID: [SpeedSample]] = [:]
    private static let maxSpeedSamples = 60

    var reannounceBeforeDeleteDelay: Duration = .seconds(3)
    private var torrentsRevision: Int = 0

    private struct FilteredCacheKey: Equatable {
        let rev: Int
        let selectedServerID: UUID?
        let searchText: String
        let statusTab: StatusTabKey
        let filter: TorrentFilterState
        let sortField: TorrentSortField
        let sortDescending: Bool
        let diagnosedIssueIDs: Set<String>
    }

    private final class DerivedCache {
        var allTorrentsRev: Int = -1
        var allTorrents: [TorrentItem] = []

        var scopedRev: Int = -1
        var scopedServerID: UUID? = nil
        var scopedTorrents: [TorrentItem] = []

        var statusCountsRev: Int = -1
        var statusCountsServerID: UUID? = nil
        var statusCounts: [StatusTabKey: Int] = [:]

        var filteredKey: FilteredCacheKey? = nil
        var filteredTorrents: [TorrentItem] = []

        var savePathsRev: Int = -1
        var savePathsServerID: UUID? = nil
        var savePaths: [String] = []

        func invalidateTorrents() {
            allTorrentsRev = -1
            scopedRev = -1
            statusCountsRev = -1
            filteredKey = nil
            savePathsRev = -1
        }
    }

    @ObservationIgnored private let derivedCache = DerivedCache()

    var isMultiSelectMode: Bool = false
    var selectedTorrentIDs: Set<String> = []
    var activeToast: ToastMessage?
    var pendingClipboardPrompt: ClipboardPromptState?

    // MARK: - Tracker Health & Red Torrent Diagnostics
    var trackerDiagnosticSummary: TrackerDiagnosticSummary? = nil
    var diagnosedIssueByTorrentID: [String: TorrentTrackerDiagnostic] = [:]
    var diagnosedIssueIDs: Set<String> = []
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

    private var clients: [UUID: any TorrentClientProtocol] = [:]
    private var pollingTask: Task<Void, Never>?
    private var toastTask: Task<Void, Never>?
    private var lastSyncErrorByServer: [UUID: String] = [:]
    private var lastWidgetReloadDate: Date = .distantPast
    private var lastSpeedHistorySavedDate: Date = .distantPast

    init() {
        self.servers = PersistenceService.loadServers()
        self.settings = PersistenceService.loadGlobalSettings()
        self.speedHistoryByServer = {
            let loaded = PersistenceService.loadSpeedHistory()
            let now = Date()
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
            clients[srv.id] = Self.makeClient(for: srv)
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

    static func makeClient(for server: ServerConfig) -> any TorrentClientProtocol {
        switch server.type {
        case .qbittorrent: QBittorrentClient(server: server)
        case .transmission: TransmissionClient(server: server)
        }
    }

    func client(for serverID: UUID) -> (any TorrentClientProtocol)? {
        if let existing = clients[serverID] { return existing }
        guard let srv = servers.first(where: { $0.id == serverID }) else { return nil }
        let created = Self.makeClient(for: srv)
        clients[serverID] = created
        return created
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

    /// Single-pass status tab counts across all StatusTabKeys to avoid 7x rescans per body render.
    var statusTabCounts: [StatusTabKey: Int] {
        let rev = torrentsRevision
        let sid = selectedServerID
        if derivedCache.statusCountsRev == rev && derivedCache.statusCountsServerID == sid {
            return derivedCache.statusCounts
        }
        let items = scopedTorrents
        var downloading = 0
        var seeding = 0
        var paused = 0
        var active = 0
        var checking = 0
        var errored = 0
        for t in items {
            if t.state.isDownloadingGroup { downloading += 1 }
            if t.state.isSeedingGroup { seeding += 1 }
            if t.state.isPausedGroup { paused += 1 }
            if t.state.isActiveTransfer || t.dlSpeed > 0 || t.upSpeed > 0 { active += 1 }
            if t.state.isCheckingGroup { checking += 1 }
            if t.state.isErroredGroup { errored += 1 }
        }
        let counts: [StatusTabKey: Int] = [
            .all: items.count,
            .downloading: downloading,
            .seeding: seeding,
            .paused: paused,
            .active: active,
            .checking: checking,
            .errored: errored
        ]
        derivedCache.statusCountsRev = rev
        derivedCache.statusCountsServerID = sid
        derivedCache.statusCounts = counts
        return counts
    }

    var filteredTorrents: [TorrentItem] {
        let key = FilteredCacheKey(
            rev: torrentsRevision,
            selectedServerID: selectedServerID,
            searchText: searchText,
            statusTab: selectedStatusTab,
            filter: settings.savedFilter,
            sortField: settings.sortField,
            sortDescending: settings.sortDescending,
            diagnosedIssueIDs: diagnosedIssueIDs
        )
        if derivedCache.filteredKey == key {
            return derivedCache.filteredTorrents
        }
        let filtered = TorrentEngine.filter(
            scopedTorrents,
            searchText: key.searchText,
            statusTab: key.statusTab,
            filterState: key.filter,
            diagnosedIssueIDs: key.diagnosedIssueIDs
        )
        let sorted = TorrentEngine.sort(filtered, by: key.sortField, descending: key.sortDescending)
        derivedCache.filteredKey = key
        derivedCache.filteredTorrents = sorted
        return sorted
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

    func openServerTorrents(_ server: ServerConfig?) {
        selectedTorrentIDs.removeAll()
        isMultiSelectMode = false
        selectedServerID = server?.id
        navigation.openTorrents()
        if let server {
            Task { await refreshServer(server, reset: true) }
        } else {
            Task { await refreshAllServers(reset: true, includeAllServers: true) }
        }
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
        scopedTorrents.filter { selectedTorrentIDs.contains($0.id) }
    }

    var selectedTorrentsTotalSize: Int64 {
        selectedTorrents.reduce(0) { $0 + max(0, $1.size) }
    }

    // MARK: - Polling

    func startPolling() {
        let wasRunning = pollingTask != nil
        pollingTask?.cancel()
        if !wasRunning && !servers.isEmpty {
            AppLogger.shared.debug("Polling", "启动自动轮询 (间隔 \(Int(max(1.0, settings.pollingIntervalSeconds)))s)")
        }
        pollingTask = Task { [weak self] in
            guard let self else { return }
            while !Task.isCancelled {
                await self.refreshAllServers(reset: false)
                let delaySec = max(1.0, self.settings.pollingIntervalSeconds)
                try? await Task.sleep(for: .seconds(delaySec))
            }
        }
    }

    func stopPolling() {
        if pollingTask != nil {
            AppLogger.shared.debug("Polling", "暂停自动轮询")
        }
        pollingTask?.cancel()
        pollingTask = nil
        PersistenceService.saveSpeedHistory(speedHistoryByServer)
        lastSpeedHistorySavedDate = Date()
        syncWidgetSnapshot(forceReload: true)
    }

    func refreshAllServersForWidget() async {
        await refreshAllServers(reset: false, includeAllServers: true)
        syncWidgetSnapshot(forceReload: true)
    }

    func syncWidgetSnapshot(forceReload: Bool = false) {
        let now = Date()
        if forceReload {
            PersistenceService.mirrorWidgetMetadata(servers: servers, accentHex: settings.themeAccentHex)
        }
        let snapshot = WidgetSnapshotBuilder.buildSnapshot(
            servers: servers,
            torrentsByServer: torrentsByServer,
            transferStateByServer: transferStateByServer,
            connectionStates: connectionStates,
            accentHex: settings.themeAccentHex,
            now: now
        )
        WidgetDataStore.saveSnapshot(snapshot, mirrorToKeychainFallback: forceReload)

        if forceReload || now.timeIntervalSince(lastWidgetReloadDate) >= 15 {
            lastWidgetReloadDate = now
            WidgetCenter.shared.reloadAllTimelines()
        }
    }

    func refreshAllServers(reset: Bool = true, includeAllServers: Bool = false) async {
        guard !servers.isEmpty else { return }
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
    }

    func refreshServer(_ server: ServerConfig, reset: Bool = false) async {
        guard let cli = client(for: server.id) else { return }
        let wasConnected = connectionStates[server.id]?.isConnected ?? false
        let prevCount = torrentsByServer[server.id]?.count
        if reset || connectionStates[server.id] == nil || connectionStates[server.id] == .idle {
            connectionStates[server.id] = .connecting
        }
        do {
            let result = try await cli.syncMaindata(reset: reset)
            let incomingTorrents = result.torrents
            let suspectedCount = await Task.detached(priority: .utility) {
                incomingTorrents.reduce(0) { $0 + (TrackerDiagnosticsEngine.isSuspectedAnomaly($1) ? 1 : 0) }
            }.value
            torrentsByServer[server.id] = incomingTorrents
            suspectedRedCountByServer[server.id] = suspectedCount
            transferStateByServer[server.id] = result.transferState

            let now = Date()
            let sample = SpeedSample(
                timestamp: now,
                downloadSpeed: result.transferState.dlInfoSpeed,
                uploadSpeed: result.transferState.upInfoSpeed
            )
            let history = TorrentEngine.recordSpeedSample(
                sample,
                into: speedHistoryByServer[server.id] ?? [],
                pollingInterval: settings.pollingIntervalSeconds,
                maxSamples: Self.maxSpeedSamples
            )
            speedHistoryByServer[server.id] = history
            if now.timeIntervalSince(lastSpeedHistorySavedDate) >= 15 {
                lastSpeedHistorySavedDate = now
                PersistenceService.saveSpeedHistory(speedHistoryByServer)
            }
            categoriesByServer[server.id] = result.categories
            tagsByServer[server.id] = result.tags
            connectionStates[server.id] = .connected(version: result.version)
            activeRouteByServer[server.id] = result.activeRoute
            lastSyncErrorByServer.removeValue(forKey: server.id)
            syncWidgetSnapshot(forceReload: reset || !wasConnected)

            if reset || !wasConnected {
                let verLabel = result.version.isEmpty ? server.type.displayName : result.version
                AppLogger.shared.info("Sync[\(server.name)]", "已连接 \(verLabel)，同步 \(result.torrents.count) 个种子")
            } else if let prevCount, prevCount != result.torrents.count {
                AppLogger.shared.debug("Sync[\(server.name)]", "种子列表变更: \(prevCount) -> \(result.torrents.count)")
            }
        } catch {
            // 退后台或任务切换导致的取消不应标记为断网错误，也不能污染上次正常连接状态
            if error.isTaskCancellation || Task.isCancelled {
                if !wasConnected, case .connecting = connectionStates[server.id] {
                    connectionStates[server.id] = .idle
                }
                return
            }
            let msg = error.localizedDescription
            connectionStates[server.id] = .error(msg)
            syncWidgetSnapshot(forceReload: reset || wasConnected)
            if reset || lastSyncErrorByServer[server.id] != msg {
                lastSyncErrorByServer[server.id] = msg
                AppLogger.shared.error("Sync[\(server.name)]", msg)
            }
        }
    }

    // MARK: - Server CRUD

    func saveServer(_ server: ServerConfig) {
        let isUpdate = servers.contains { $0.id == server.id }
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
            try PersistenceService.saveServersOrThrow(nextServers)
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
        clients[server.id] = Self.makeClient(for: server)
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
            try PersistenceService.saveServersOrThrow(nextServers)
        } catch {
            AppLogger.shared.error("Security", error.localizedDescription)
            showToast(error.localizedDescription, isError: true)
            return
        }
        PersistenceService.deleteServerCredentials(for: server.id)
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
            try PersistenceService.saveServersOrThrow(servers)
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
        PersistenceService.saveGlobalSettings(settings)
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
            .union(PersistenceService.loadServerMetadataOnly().map(\.id))
        let importedIDs = Set(archive.savedServers.map(\.id))
        let removedIDs = previousIDs.subtracting(importedIDs)

        try PersistenceService.saveServersOrThrow(archive.savedServers)
        for removedID in removedIDs {
            PersistenceService.deleteServerCredentials(for: removedID)
        }
        PersistenceService.saveGlobalSettings(archive.savedGlobalData)

        let reloadedServers = PersistenceService.loadServers()
        let reloadedSettings = PersistenceService.loadGlobalSettings()
        servers = reloadedServers
        settings = reloadedSettings

        clients.removeAll()
        var nextConn: [UUID: ServerConnectionState] = [:]
        for srv in reloadedServers {
            clients[srv.id] = Self.makeClient(for: srv)
            nextConn[srv.id] = .idle
        }
        connectionStates = nextConn
        torrentsByServer = [:]
        transferStateByServer = [:]
        categoriesByServer = [:]
        tagsByServer = [:]
        activeRouteByServer = [:]
        suspectedRedCountByServer = [:]
        speedHistoryByServer = speedHistoryByServer.filter { importedIDs.contains($0.key) }
        PersistenceService.saveSpeedHistory(speedHistoryByServer)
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

    func performAction(on torrents: [TorrentItem], label: String, operation: @escaping (any TorrentClientProtocol, [TorrentItem]) async throws -> Void) async {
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
            await performAction(on: split.withFiles, label: "删除种子及文件") { cli, items in
                try await cli.deleteTorrents(items, deleteFiles: true)
            }
        }
        if !split.torrentOnly.isEmpty {
            await performAction(on: split.torrentOnly, label: "删除种子(保留辅种文件)") { cli, items in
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
            return torrentsByServer[sid]?.count ?? 0
        }
        return servers.reduce(0) { $0 + (torrentsByServer[$1.id]?.count ?? 0) }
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

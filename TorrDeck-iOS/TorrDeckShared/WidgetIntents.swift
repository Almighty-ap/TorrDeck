import AppIntents
import Foundation
import WidgetKit

actor WidgetRefreshCoordinator {
    static let shared = WidgetRefreshCoordinator()
    private var refreshHandler: (@Sendable () async -> Void)?

    func register(_ handler: @escaping @Sendable () async -> Void) {
        self.refreshHandler = handler
    }

    func triggerRefresh() async -> Bool {
        guard let refreshHandler else { return false }
        await refreshHandler()
        return true
    }
}

struct WidgetServerEntity: AppEntity, Sendable {
    let id: UUID
    let name: String
    let clientName: String
    let statusSummary: String

    static let typeDisplayRepresentation: TypeDisplayRepresentation = "下载服务器"
    static let defaultQuery = WidgetServerEntityQuery()

    var displayRepresentation: DisplayRepresentation {
        DisplayRepresentation(
            title: "\(name)",
            subtitle: "\(clientName) · \(statusSummary)"
        )
    }

    init(id: UUID, name: String, clientName: String, statusSummary: String) {
        self.id = id
        self.name = name
        self.clientName = clientName
        self.statusSummary = statusSummary
    }

    init(from snapshot: WidgetServerSnapshot) {
        self.id = snapshot.id
        self.name = snapshot.name
        self.clientName = snapshot.clientKind.displayName
        if snapshot.isConnected {
            self.statusSummary = "在线 · ↑\(WidgetFormatters.compactSpeed(snapshot.upSpeed)) ↓\(WidgetFormatters.compactSpeed(snapshot.dlSpeed))"
        } else {
            self.statusSummary = snapshot.statusShortLabel
        }
    }
}

struct WidgetServerEntityQuery: EntityQuery, Sendable {
    func entities(for identifiers: [WidgetServerEntity.ID]) async throws -> [WidgetServerEntity] {
        let all = loadAvailableEntities()
        let idSet = Set(identifiers)
        return all.filter { idSet.contains($0.id) }
    }

    func suggestedEntities() async throws -> [WidgetServerEntity] {
        loadAvailableEntities()
    }

    func defaultResult() async -> WidgetServerEntity? {
        guard let snapshot = WidgetDataStore.loadSnapshot(),
              let preferred = snapshot.resolvedServer(matching: nil) else {
            return nil
        }
        return WidgetServerEntity(from: preferred)
    }

    private func loadAvailableEntities() -> [WidgetServerEntity] {
        guard let snapshot = WidgetDataStore.loadSnapshot() else { return [] }
        return snapshot.servers.map { WidgetServerEntity(from: $0) }
    }
}

struct SelectServerWidgetIntent: WidgetConfigurationIntent {
    static let title: LocalizedStringResource = "选择下载服务器"
    static let description = IntentDescription("选择要在主屏或锁屏小组件中监控的服务器。")

    @Parameter(title: "服务器")
    var server: WidgetServerEntity?

    init() {}

    init(server: WidgetServerEntity?) {
        self.server = server
    }
}

struct RefreshTorrDeckWidgetIntent: AppIntent {
    static let title: LocalizedStringResource = "刷新下载状态"
    static let description = IntentDescription("立即同步服务器速率、活跃种子数与在线状态。")

    func perform() async throws -> some IntentResult {
        let handled = await WidgetRefreshCoordinator.shared.triggerRefresh()
        #if TORRDECK_MAIN_APP
        if !handled {
            await WidgetMainAppSyncBridge.refreshSnapshotHeadless()
        }
        #else
        _ = handled
        #endif
        WidgetCenter.shared.reloadAllTimelines()
        return .result()
    }
}

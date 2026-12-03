import Foundation
import WidgetKit

struct OverviewTimelineEntry: TimelineEntry, Sendable {
    let date: Date
    let snapshot: WidgetDashboardSnapshot
    let isPreview: Bool
}

struct OverviewTimelineProvider: TimelineProvider {
    func placeholder(in context: Context) -> OverviewTimelineEntry {
        OverviewTimelineEntry(date: Date(), snapshot: .placeholder, isPreview: true)
    }

    func getSnapshot(in context: Context, completion: @escaping (OverviewTimelineEntry) -> Void) {
        let stored = WidgetDataStore.loadSnapshot()
        if context.isPreview, stored?.hasServers != true {
            completion(OverviewTimelineEntry(date: Date(), snapshot: .placeholder, isPreview: true))
            return
        }
        completion(OverviewTimelineEntry(
            date: Date(),
            snapshot: stored ?? .empty,
            isPreview: context.isPreview
        ))
    }

    func getTimeline(in context: Context, completion: @escaping (Timeline<OverviewTimelineEntry>) -> Void) {
        let now = Date()
        let snapshot = WidgetDataStore.loadSnapshot() ?? .empty
        let entry = OverviewTimelineEntry(date: now, snapshot: snapshot, isPreview: false)
        let nextRefresh = now.addingTimeInterval(15 * 60)
        completion(Timeline(entries: [entry], policy: .after(nextRefresh)))
    }
}

struct ServerTimelineEntry: TimelineEntry, Sendable {
    let date: Date
    let snapshot: WidgetDashboardSnapshot
    let selectedServerID: UUID?
    let isPreview: Bool

    var resolvedServer: WidgetServerSnapshot? {
        snapshot.resolvedServer(matching: selectedServerID)
    }
}

struct ServerTimelineProvider: AppIntentTimelineProvider {
    func placeholder(in context: Context) -> ServerTimelineEntry {
        ServerTimelineEntry(
            date: Date(),
            snapshot: .placeholder,
            selectedServerID: nil,
            isPreview: true
        )
    }

    func snapshot(for configuration: SelectServerWidgetIntent, in context: Context) async -> ServerTimelineEntry {
        let selectedID = configuration.server?.id
        let isPreview = context.isPreview
        let stored = WidgetDataStore.loadSnapshot()
        if isPreview, stored?.hasServers != true {
            return ServerTimelineEntry(
                date: Date(),
                snapshot: .placeholder,
                selectedServerID: selectedID,
                isPreview: true
            )
        }
        return ServerTimelineEntry(
            date: Date(),
            snapshot: stored ?? .empty,
            selectedServerID: selectedID,
            isPreview: isPreview
        )
    }

    func timeline(for configuration: SelectServerWidgetIntent, in context: Context) async -> Timeline<ServerTimelineEntry> {
        let selectedID = configuration.server?.id
        let now = Date()
        let snapshot = WidgetDataStore.loadSnapshot() ?? .empty
        let entry = ServerTimelineEntry(
            date: now,
            snapshot: snapshot,
            selectedServerID: selectedID,
            isPreview: false
        )
        let nextRefresh = now.addingTimeInterval(15 * 60)
        return Timeline(entries: [entry], policy: .after(nextRefresh))
    }
}

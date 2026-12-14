import AppIntents
import SwiftUI
import WidgetKit

struct TorrDeckOverviewWidget: Widget {
    let kind: String = TorrDeckWidgetConstants.overviewWidgetKind

    var body: some WidgetConfiguration {
        StaticConfiguration(kind: kind, provider: OverviewTimelineProvider()) { entry in
            OverviewWidgetEntryView(entry: entry)
        }
        .configurationDisplayName("全服速率总览")
        .description("查看所有服务器的总上传/下载速度和在线状态。")
        .supportedFamilies([
            .systemSmall,
            .systemMedium,
            .systemLarge,
            .accessoryCircular,
            .accessoryRectangular,
            .accessoryInline
        ])
    }
}

struct TorrDeckServerWidget: Widget {
    let kind: String = TorrDeckWidgetConstants.serverWidgetKind

    var body: some WidgetConfiguration {
        AppIntentConfiguration(
            kind: kind,
            intent: SelectServerWidgetIntent.self,
            provider: ServerTimelineProvider()
        ) { entry in
            ServerWidgetEntryView(entry: entry)
        }
        .configurationDisplayName("单服务器状态")
        .description("查看单台服务器的速率、活跃种子和剩余空间，长按可切换目标。")
        .supportedFamilies([
            .systemSmall,
            .systemMedium,
            .accessoryCircular,
            .accessoryRectangular,
            .accessoryInline
        ])
    }
}

@main
struct TorrDeckWidgetBundle: WidgetBundle {
    var body: some Widget {
        TorrDeckOverviewWidget()
        TorrDeckServerWidget()
    }
}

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
        .description("实时查看总上传/下载速度、活跃种子数与各服务器连接状态。")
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
        .description("监控指定 qBittorrent 或 Transmission 服务器的速率、活跃种子与剩余空间。长按小组件可切换服务器。")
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

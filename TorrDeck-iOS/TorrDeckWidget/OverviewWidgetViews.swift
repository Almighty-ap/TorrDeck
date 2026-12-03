import SwiftUI
import WidgetKit

struct OverviewWidgetEntryView: View {
    let entry: OverviewTimelineEntry
    @Environment(\.widgetFamily) private var family

    var body: some View {
        Group {
            switch family {
            case .systemSmall:
                OverviewSmallView(snapshot: entry.snapshot)
            case .systemMedium:
                OverviewMediumView(snapshot: entry.snapshot)
            case .systemLarge:
                OverviewLargeView(snapshot: entry.snapshot)
            case .accessoryCircular:
                OverviewCircularView(snapshot: entry.snapshot)
            case .accessoryRectangular:
                OverviewRectangularView(snapshot: entry.snapshot)
            case .accessoryInline:
                OverviewInlineView(snapshot: entry.snapshot)
            default:
                OverviewSmallView(snapshot: entry.snapshot)
            }
        }
        .widgetURL(TorrDeckWidgetConstants.overviewURL)
        .containerBackground(for: .widget) {
            WidgetContainerBackdrop(accentHex: entry.snapshot.accentHex)
        }
    }
}

// MARK: - Home Screen Small (2x2)

private struct OverviewSmallView: View {
    let snapshot: WidgetDashboardSnapshot
    @Environment(\.widgetRenderingMode) private var renderingMode

    var body: some View {
        if !snapshot.hasServers {
            WidgetEmptyStateView(compact: true)
        } else {
            VStack(alignment: .leading, spacing: 8) {
                HStack(spacing: 6) {
                    WidgetAppBrandBadge(size: 18)
                    VStack(alignment: .leading, spacing: 0) {
                        Text("全服总览")
                            .font(.caption.weight(.semibold))
                            .lineLimit(1)
                        Text("\(snapshot.onlineServerCount)/\(snapshot.totalServerCount) 在线")
                            .font(.system(size: 10, weight: .medium).monospacedDigit())
                            .foregroundStyle(.secondary)
                            .lineLimit(1)
                    }
                    Spacer(minLength: 2)
                    WidgetRefreshIconButton()
                }

                Spacer(minLength: 0)

                VStack(alignment: .leading, spacing: 5) {
                    WidgetSpeedLine(
                        isDownload: false,
                        bytesPerSec: snapshot.totalUploadSpeed,
                        valueFont: .callout.bold()
                    )
                    WidgetSpeedLine(
                        isDownload: true,
                        bytesPerSec: snapshot.totalDownloadSpeed,
                        valueFont: .callout.bold()
                    )
                }

                Spacer(minLength: 0)

                WidgetGlassSurface(cornerRadius: 10, horizontalPadding: 8, verticalPadding: 5) {
                    HStack(spacing: 4) {
                        Label("活跃 \(snapshot.activeTorrentCount)", systemImage: "bolt.fill")
                            .font(.system(size: 10, weight: .semibold).monospacedDigit())
                            .lineLimit(1)
                            .widgetAccentable()
                        Spacer(minLength: 2)
                        if snapshot.erroredCount > 0 {
                            Label("\(snapshot.erroredCount)", systemImage: "exclamationmark.triangle.fill")
                                .font(.system(size: 10, weight: .semibold).monospacedDigit())
                                .foregroundStyle(renderingMode == .fullColor ? .red : .primary)
                        } else {
                            Text("共 \(snapshot.totalTorrentCount)")
                                .font(.system(size: 10).monospacedDigit())
                                .foregroundStyle(.secondary)
                                .lineLimit(1)
                        }
                    }
                    .invalidatableContent()
                }
            }
        }
    }
}

// MARK: - Home Screen Medium (4x2)

private struct OverviewMediumView: View {
    let snapshot: WidgetDashboardSnapshot
    @Environment(\.widgetRenderingMode) private var renderingMode

    var body: some View {
        if !snapshot.hasServers {
            WidgetEmptyStateView()
        } else {
            HStack(spacing: 12) {
                // Left: Total speeds & active counts
                VStack(alignment: .leading, spacing: 6) {
                    HStack(spacing: 6) {
                        WidgetAppBrandBadge(size: 18)
                        Text("全服速率")
                            .font(.caption.weight(.semibold))
                            .lineLimit(1)
                        Spacer(minLength: 0)
                    }

                    Text("\(snapshot.onlineServerCount)/\(snapshot.totalServerCount) 台在线 · \(WidgetFormatters.timeShort(snapshot.updatedAt))")
                        .font(.system(size: 10).monospacedDigit())
                        .foregroundStyle(.secondary)
                        .lineLimit(1)

                    Spacer(minLength: 2)

                    WidgetSpeedLine(
                        isDownload: false,
                        bytesPerSec: snapshot.totalUploadSpeed,
                        valueFont: .subheadline.bold()
                    )
                    WidgetSpeedLine(
                        isDownload: true,
                        bytesPerSec: snapshot.totalDownloadSpeed,
                        valueFont: .subheadline.bold()
                    )

                    Spacer(minLength: 2)

                    HStack(spacing: 6) {
                        Text("活跃 \(snapshot.activeTorrentCount)")
                            .font(.system(size: 10, weight: .semibold).monospacedDigit())
                            .widgetAccentable()
                        Text("↑\(snapshot.seedingCount) ↓\(snapshot.downloadingCount)")
                            .font(.system(size: 10).monospacedDigit())
                            .foregroundStyle(.secondary)
                    }
                    .lineLimit(1)
                    .invalidatableContent()
                }
                .frame(maxWidth: .infinity, alignment: .leading)

                // Right: Per-server live status list
                VStack(alignment: .leading, spacing: 6) {
                    HStack {
                        Text("服务器状态")
                            .font(.system(size: 11, weight: .semibold))
                            .foregroundStyle(.secondary)
                        Spacer()
                        WidgetRefreshIconButton()
                    }

                    let visibleServers = Array(snapshot.servers.prefix(3))
                    VStack(spacing: 5) {
                        ForEach(visibleServers) { srv in
                            Link(destination: TorrDeckWidgetConstants.serverURL(id: srv.id)) {
                                OverviewServerCompactRow(server: srv)
                            }
                        }
                    }

                    if snapshot.servers.count > 3 {
                        Text("还有 \(snapshot.servers.count - 3) 台服务器")
                            .font(.system(size: 9))
                            .foregroundStyle(.secondary)
                    }
                    Spacer(minLength: 0)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
            }
        }
    }
}

private struct OverviewServerCompactRow: View {
    let server: WidgetServerSnapshot

    var body: some View {
        WidgetGlassSurface(cornerRadius: 10, horizontalPadding: 7, verticalPadding: 4) {
            HStack(spacing: 6) {
                WidgetClientIconView(kind: server.clientKind, size: 15)
                Text(server.name)
                    .font(.system(size: 11, weight: .medium))
                    .lineLimit(1)
                if server.useAltSpeedLimits {
                    Image(systemName: "tortoise.fill")
                        .font(.system(size: 9))
                        .foregroundStyle(.secondary)
                }
                Spacer(minLength: 2)
                if server.isConnected {
                    Text("↑\(WidgetFormatters.compactBytes(server.upSpeed)) ↓\(WidgetFormatters.compactBytes(server.dlSpeed))")
                        .font(.system(size: 9.5, weight: .semibold).monospacedDigit())
                        .lineLimit(1)
                        .minimumScaleFactor(0.7)
                        .invalidatableContent()
                } else {
                    WidgetConnectionBadge(
                        isConnected: server.isConnected,
                        isConnecting: server.isConnecting,
                        compact: false
                    )
                }
            }
        }
    }
}

// MARK: - Home Screen Large (4x4)

private struct OverviewLargeView: View {
    let snapshot: WidgetDashboardSnapshot
    @Environment(\.widgetRenderingMode) private var renderingMode

    var body: some View {
        if !snapshot.hasServers {
            WidgetEmptyStateView()
        } else {
            VStack(alignment: .leading, spacing: 10) {
                // Header
                HStack(spacing: 8) {
                    WidgetAppBrandBadge(size: 22)
                    VStack(alignment: .leading, spacing: 1) {
                        Text("TorrDeck 全服总览")
                            .font(.subheadline.weight(.bold))
                            .lineLimit(1)
                        Text("\(snapshot.onlineServerCount)/\(snapshot.totalServerCount) 台在线 · 活跃 \(snapshot.activeTorrentCount)/\(snapshot.totalTorrentCount) 种子 · \(WidgetFormatters.timeShort(snapshot.updatedAt))")
                            .font(.system(size: 10).monospacedDigit())
                            .foregroundStyle(.secondary)
                            .lineLimit(1)
                    }
                    Spacer()
                    WidgetRefreshIconButton()
                }

                // Dual speed hero cards
                HStack(spacing: 8) {
                    WidgetGlassSurface(cornerRadius: 14, horizontalPadding: 10, verticalPadding: 8) {
                        VStack(alignment: .leading, spacing: 4) {
                            Label("总上传速度", systemImage: "arrow.up.circle.fill")
                                .font(.system(size: 10, weight: .medium))
                                .foregroundStyle(.secondary)
                                .widgetAccentable()
                            Text(WidgetFormatters.speed(snapshot.totalUploadSpeed))
                                .font(.headline.bold().monospacedDigit())
                                .foregroundStyle(renderingMode == .fullColor ? .green : .primary)
                                .lineLimit(1)
                                .minimumScaleFactor(0.72)
                                .contentTransition(.numericText())
                                .invalidatableContent()
                            Text("做种中 \(snapshot.seedingCount) · 本次 \(WidgetFormatters.compactBytes(snapshot.totalSessionUploaded))")
                                .font(.system(size: 9).monospacedDigit())
                                .foregroundStyle(.secondary)
                                .lineLimit(1)
                        }
                        .frame(maxWidth: .infinity, alignment: .leading)
                    }

                    WidgetGlassSurface(cornerRadius: 14, horizontalPadding: 10, verticalPadding: 8) {
                        VStack(alignment: .leading, spacing: 4) {
                            Label("总下载速度", systemImage: "arrow.down.circle.fill")
                                .font(.system(size: 10, weight: .medium))
                                .foregroundStyle(.secondary)
                                .widgetAccentable()
                            Text(WidgetFormatters.speed(snapshot.totalDownloadSpeed))
                                .font(.headline.bold().monospacedDigit())
                                .foregroundStyle(renderingMode == .fullColor ? .blue : .primary)
                                .lineLimit(1)
                                .minimumScaleFactor(0.72)
                                .contentTransition(.numericText())
                                .invalidatableContent()
                            Text("下载中 \(snapshot.downloadingCount) · 剩余 \(WidgetFormatters.compactBytes(snapshot.totalFreeSpaceOnDisk))")
                                .font(.system(size: 9).monospacedDigit())
                                .foregroundStyle(.secondary)
                                .lineLimit(1)
                        }
                        .frame(maxWidth: .infinity, alignment: .leading)
                    }
                }

                // Server list section
                Text("各服务器实时状态")
                    .font(.system(size: 11, weight: .semibold))
                    .foregroundStyle(.secondary)

                let maxServerRows = snapshot.topActiveTorrents.isEmpty ? 4 : min(3, max(1, snapshot.servers.count))
                VStack(spacing: 6) {
                    ForEach(Array(snapshot.servers.prefix(maxServerRows))) { srv in
                        Link(destination: TorrDeckWidgetConstants.serverURL(id: srv.id)) {
                            OverviewServerExpandedRow(server: srv)
                        }
                    }
                }

                if !snapshot.topActiveTorrents.isEmpty && snapshot.servers.count <= 2 {
                    Text("活跃传输")
                        .font(.system(size: 11, weight: .semibold))
                        .foregroundStyle(.secondary)

                    VStack(spacing: 5) {
                        ForEach(Array(snapshot.topActiveTorrents.prefix(2))) { item in
                            OverviewActiveTorrentRow(item: item)
                        }
                    }
                }

                Spacer(minLength: 0)
            }
        }
    }
}

private struct OverviewServerExpandedRow: View {
    let server: WidgetServerSnapshot
    @Environment(\.widgetRenderingMode) private var renderingMode

    var body: some View {
        WidgetGlassSurface(cornerRadius: 12, horizontalPadding: 10, verticalPadding: 6) {
            HStack(spacing: 8) {
                WidgetClientIconView(kind: server.clientKind, size: 20)
                VStack(alignment: .leading, spacing: 1) {
                    HStack(spacing: 4) {
                        Text(server.name)
                            .font(.caption.weight(.semibold))
                            .lineLimit(1)
                        if server.useAltSpeedLimits {
                            Image(systemName: "tortoise.fill")
                                .font(.system(size: 9))
                                .foregroundStyle(renderingMode == .fullColor ? .orange : .secondary)
                        }
                    }
                    Text("活跃 \(server.activeTorrentCount)/\(server.totalTorrentCount) · 余 \(WidgetFormatters.compactBytes(server.freeSpaceOnDisk))")
                        .font(.system(size: 9).monospacedDigit())
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                }
                Spacer(minLength: 4)
                if server.isConnected {
                    VStack(alignment: .trailing, spacing: 1) {
                        Text("↑ \(WidgetFormatters.speed(server.upSpeed))")
                            .font(.system(size: 10, weight: .semibold).monospacedDigit())
                            .foregroundStyle(renderingMode == .fullColor ? .green : .primary)
                            .lineLimit(1)
                        Text("↓ \(WidgetFormatters.speed(server.dlSpeed))")
                            .font(.system(size: 10, weight: .semibold).monospacedDigit())
                            .foregroundStyle(renderingMode == .fullColor ? .blue : .primary)
                            .lineLimit(1)
                    }
                    .invalidatableContent()
                } else {
                    WidgetConnectionBadge(
                        isConnected: server.isConnected,
                        isConnecting: server.isConnecting
                    )
                }
            }
        }
    }
}

private struct OverviewActiveTorrentRow: View {
    let item: WidgetActiveTorrentSnapshot
    @Environment(\.widgetRenderingMode) private var renderingMode

    var body: some View {
        WidgetGlassSurface(cornerRadius: 10, horizontalPadding: 9, verticalPadding: 5) {
            VStack(alignment: .leading, spacing: 3) {
                HStack(spacing: 6) {
                    Text(item.name)
                        .font(.system(size: 10, weight: .medium))
                        .lineLimit(1)
                    Spacer(minLength: 4)
                    let primarySpeed = item.upSpeed > 0 && item.dlSpeed > 0
                        ? "↑\(WidgetFormatters.compactBytes(item.upSpeed)) ↓\(WidgetFormatters.compactBytes(item.dlSpeed))"
                        : (item.upSpeed > 0 ? "↑\(WidgetFormatters.compactSpeed(item.upSpeed))" : "↓\(WidgetFormatters.compactSpeed(item.dlSpeed))")
                    Text(primarySpeed)
                        .font(.system(size: 10, weight: .semibold).monospacedDigit())
                        .foregroundStyle(
                            renderingMode == .fullColor
                                ? (item.upSpeed >= item.dlSpeed && item.upSpeed > 0 ? .green : .blue)
                                : .primary
                        )
                        .lineLimit(1)
                }
                ProgressView(value: min(1.0, max(0.0, item.progress)))
                    .tint(renderingMode == .fullColor ? .blue : .primary)
                    .widgetAccentable()
            }
        }
    }
}

// MARK: - Lock Screen Accessory Views

private struct OverviewCircularView: View {
    let snapshot: WidgetDashboardSnapshot

    var body: some View {
        if !snapshot.hasServers {
            VStack(spacing: 2) {
                Image(systemName: "server.rack")
                    .font(.caption.weight(.semibold))
                Text("无服")
                    .font(.system(size: 9, weight: .medium))
            }
        } else {
            let ratio = snapshot.totalTorrentCount > 0
                ? min(1.0, max(0.05, Double(snapshot.activeTorrentCount) / Double(snapshot.totalTorrentCount)))
                : 0.0
            let dominantSpeed = snapshot.totalUploadSpeed >= snapshot.totalDownloadSpeed && snapshot.totalUploadSpeed > 0
                ? "↑\(WidgetFormatters.compactBytes(snapshot.totalUploadSpeed))"
                : (snapshot.totalDownloadSpeed > 0
                    ? "↓\(WidgetFormatters.compactBytes(snapshot.totalDownloadSpeed))"
                    : "↑\(WidgetFormatters.compactBytes(snapshot.totalUploadSpeed))")

            Gauge(value: ratio) {
                Image(systemName: "arrow.up.arrow.down")
                    .font(.system(size: 9, weight: .bold))
                    .widgetAccentable()
            } currentValueLabel: {
                VStack(spacing: 0) {
                    Text("\(snapshot.activeTorrentCount)")
                        .font(.system(size: 14, weight: .bold).monospacedDigit())
                        .lineLimit(1)
                    Text(dominantSpeed)
                        .font(.system(size: 8, weight: .medium).monospacedDigit())
                        .lineLimit(1)
                        .minimumScaleFactor(0.7)
                }
            }
            .gaugeStyle(.accessoryCircularCapacity)
        }
    }
}

private struct OverviewRectangularView: View {
    let snapshot: WidgetDashboardSnapshot

    var body: some View {
        if !snapshot.hasServers {
            VStack(alignment: .leading, spacing: 2) {
                Label("TorrDeck", systemImage: "server.rack")
                    .font(.caption.weight(.semibold))
                    .widgetAccentable()
                Text("暂未配置下载服务器")
                    .font(.caption2)
                    .foregroundStyle(.secondary)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        } else {
            VStack(alignment: .leading, spacing: 2) {
                HStack(spacing: 4) {
                    Image(systemName: "arrow.up.arrow.down.circle.fill")
                        .font(.caption2.weight(.semibold))
                    Text("全服 \(snapshot.onlineServerCount)/\(snapshot.totalServerCount) · 活跃 \(snapshot.activeTorrentCount)")
                        .font(.caption.weight(.semibold).monospacedDigit())
                        .lineLimit(1)
                }
                .widgetAccentable()

                Text("↑ \(WidgetFormatters.speed(snapshot.totalUploadSpeed))")
                    .font(.system(size: 12, weight: .bold).monospacedDigit())
                    .lineLimit(1)
                    .minimumScaleFactor(0.8)

                Text("↓ \(WidgetFormatters.speed(snapshot.totalDownloadSpeed)) · 共 \(snapshot.totalTorrentCount) 种")
                    .font(.system(size: 11).monospacedDigit())
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
                    .minimumScaleFactor(0.8)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
    }
}

private struct OverviewInlineView: View {
    let snapshot: WidgetDashboardSnapshot

    var body: some View {
        if !snapshot.hasServers {
            Label("TorrDeck 未配置", systemImage: "server.rack")
        } else {
            ViewThatFits {
                Label(
                    "↑\(WidgetFormatters.compactSpeed(snapshot.totalUploadSpeed)) ↓\(WidgetFormatters.compactSpeed(snapshot.totalDownloadSpeed)) · 活跃\(snapshot.activeTorrentCount)",
                    systemImage: "arrow.up.arrow.down.circle"
                )
                Label(
                    "↑\(WidgetFormatters.compactSpeed(snapshot.totalUploadSpeed)) ↓\(WidgetFormatters.compactSpeed(snapshot.totalDownloadSpeed))",
                    systemImage: "arrow.up.arrow.down.circle"
                )
            }
        }
    }
}

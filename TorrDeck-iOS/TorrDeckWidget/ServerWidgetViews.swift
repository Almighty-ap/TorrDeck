import SwiftUI
import WidgetKit

struct ServerWidgetEntryView: View {
    let entry: ServerTimelineEntry
    @Environment(\.widgetFamily) private var family

    private var targetURL: URL {
        if let srv = entry.resolvedServer {
            return TorrDeckWidgetConstants.serverURL(id: srv.id)
        }
        return TorrDeckWidgetConstants.overviewURL
    }

    var body: some View {
        Group {
            switch family {
            case .systemSmall:
                ServerSmallView(server: entry.resolvedServer, updatedAt: entry.snapshot.updatedAt)
            case .systemMedium:
                ServerMediumView(server: entry.resolvedServer, updatedAt: entry.snapshot.updatedAt)
            case .accessoryCircular:
                ServerCircularView(server: entry.resolvedServer)
            case .accessoryRectangular:
                ServerRectangularView(server: entry.resolvedServer)
            case .accessoryInline:
                ServerInlineView(server: entry.resolvedServer)
            default:
                ServerSmallView(server: entry.resolvedServer, updatedAt: entry.snapshot.updatedAt)
            }
        }
        .widgetURL(targetURL)
        .containerBackground(for: .widget) {
            WidgetContainerBackdrop(accentHex: entry.snapshot.accentHex)
        }
    }
}

// MARK: - Home Screen Small (2x2)

private struct ServerSmallView: View {
    let server: WidgetServerSnapshot?
    let updatedAt: Date
    @Environment(\.widgetRenderingMode) private var renderingMode

    var body: some View {
        if let server {
            VStack(alignment: .leading, spacing: 7) {
                HStack(spacing: 6) {
                    WidgetClientIconView(kind: server.clientKind, size: 18)
                    VStack(alignment: .leading, spacing: 0) {
                        HStack(spacing: 3) {
                            Text(server.name)
                                .font(.caption.weight(.bold))
                                .lineLimit(1)
                            if server.useAltSpeedLimits {
                                Image(systemName: "tortoise.fill")
                                    .font(.system(size: 9))
                                    .foregroundStyle(renderingMode == .fullColor ? .orange : .secondary)
                            }
                        }
                        WidgetConnectionBadge(
                            isConnected: server.isConnected,
                            isConnecting: server.isConnecting
                        )
                    }
                    Spacer(minLength: 2)
                    WidgetRefreshIconButton()
                }

                Spacer(minLength: 0)

                if server.isConnected {
                    VStack(alignment: .leading, spacing: 5) {
                        WidgetSpeedLine(
                            isDownload: false,
                            bytesPerSec: server.upSpeed,
                            valueFont: .callout.bold()
                        )
                        WidgetSpeedLine(
                            isDownload: true,
                            bytesPerSec: server.dlSpeed,
                            valueFont: .callout.bold()
                        )
                    }
                } else {
                    VStack(alignment: .leading, spacing: 3) {
                        Label("服务器未连接", systemImage: "exclamationmark.icloud")
                            .font(.caption.weight(.semibold))
                            .foregroundStyle(renderingMode == .fullColor ? .red : .primary)
                        Text(server.statusText.isEmpty ? "请打开应用检查网络" : server.statusText)
                            .font(.system(size: 10))
                            .foregroundStyle(.secondary)
                            .lineLimit(2)
                    }
                }

                Spacer(minLength: 0)

                WidgetGlassSurface(cornerRadius: 10, horizontalPadding: 8, verticalPadding: 5) {
                    HStack(spacing: 4) {
                        Text("活跃 \(server.activeTorrentCount)/\(server.totalTorrentCount)")
                            .font(.system(size: 10, weight: .semibold).monospacedDigit())
                            .lineLimit(1)
                            .widgetAccentable()
                        Spacer(minLength: 2)
                        Text("余 \(WidgetFormatters.compactBytes(server.freeSpaceOnDisk))")
                            .font(.system(size: 10).monospacedDigit())
                            .foregroundStyle(.secondary)
                            .lineLimit(1)
                    }
                    .invalidatableContent()
                }
            }
        } else {
            WidgetEmptyStateView(compact: true)
        }
    }
}

// MARK: - Home Screen Medium (4x2)

private struct ServerMediumView: View {
    let server: WidgetServerSnapshot?
    let updatedAt: Date
    @Environment(\.widgetRenderingMode) private var renderingMode

    var body: some View {
        if let server {
            VStack(alignment: .leading, spacing: 9) {
                // Header
                HStack(spacing: 8) {
                    WidgetClientIconView(kind: server.clientKind, size: 24)
                    VStack(alignment: .leading, spacing: 1) {
                        HStack(spacing: 5) {
                            Text(server.name)
                                .font(.subheadline.weight(.bold))
                                .lineLimit(1)
                            if server.useAltSpeedLimits {
                                Label("限速", systemImage: "tortoise.fill")
                                    .font(.system(size: 9, weight: .semibold))
                                    .foregroundStyle(renderingMode == .fullColor ? .orange : .secondary)
                            }
                        }
                        Text("\(server.clientKind.displayName)\(server.version.isEmpty ? "" : " \(server.version)") · \(WidgetFormatters.timeShort(updatedAt))")
                            .font(.system(size: 10).monospacedDigit())
                            .foregroundStyle(.secondary)
                            .lineLimit(1)
                    }
                    Spacer()
                    WidgetConnectionBadge(
                        isConnected: server.isConnected,
                        isConnecting: server.isConnecting
                    )
                    WidgetRefreshIconButton()
                }

                // Speed cards
                HStack(spacing: 8) {
                    WidgetGlassSurface(cornerRadius: 12, horizontalPadding: 10, verticalPadding: 7) {
                        VStack(alignment: .leading, spacing: 2) {
                            Text("上传速度")
                                .font(.system(size: 10))
                                .foregroundStyle(.secondary)
                            WidgetSpeedLine(
                                isDownload: false,
                                bytesPerSec: server.upSpeed,
                                valueFont: .subheadline.bold()
                            )
                        }
                        .frame(maxWidth: .infinity, alignment: .leading)
                    }

                    WidgetGlassSurface(cornerRadius: 12, horizontalPadding: 10, verticalPadding: 7) {
                        VStack(alignment: .leading, spacing: 2) {
                            Text("下载速度")
                                .font(.system(size: 10))
                                .foregroundStyle(.secondary)
                            WidgetSpeedLine(
                                isDownload: true,
                                bytesPerSec: server.dlSpeed,
                                valueFont: .subheadline.bold()
                            )
                        }
                        .frame(maxWidth: .infinity, alignment: .leading)
                    }
                }

                // Bottom metrics strip
                HStack(spacing: 10) {
                    ServerMetricPill(label: "活跃", value: "\(server.activeTorrentCount)", emphasized: true)
                    ServerMetricPill(label: "做种", value: "\(server.seedingCount)")
                    ServerMetricPill(label: "下载", value: "\(server.downloadingCount)")
                    if server.erroredCount > 0 {
                        ServerMetricPill(label: "错误", value: "\(server.erroredCount)", isAlert: true)
                    } else {
                        ServerMetricPill(label: "剩余", value: WidgetFormatters.compactBytes(server.freeSpaceOnDisk))
                    }
                }
                .invalidatableContent()
            }
        } else {
            WidgetEmptyStateView()
        }
    }
}

private struct ServerMetricPill: View {
    let label: String
    let value: String
    var emphasized: Bool = false
    var isAlert: Bool = false
    @Environment(\.widgetRenderingMode) private var renderingMode

    var body: some View {
        HStack(spacing: 3) {
            Text(label)
                .font(.system(size: 10))
                .foregroundStyle(.secondary)
            Text(value)
                .font(.system(size: 10, weight: .semibold).monospacedDigit())
                .foregroundStyle(
                    isAlert && renderingMode == .fullColor
                        ? .red
                        : .primary
                )
                .lineLimit(1)
        }
        .widgetAccentable(emphasized)
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}

// MARK: - Lock Screen Accessory Views

private struct ServerCircularView: View {
    let server: WidgetServerSnapshot?

    var body: some View {
        if let server {
            VStack(spacing: 1) {
                Image(systemName: server.isConnected ? "checkmark.icloud.fill" : "xmark.icloud.fill")
                    .font(.system(size: 12, weight: .semibold))
                    .widgetAccentable(server.isConnected)
                Text(String(server.name.prefix(4)))
                    .font(.system(size: 10, weight: .bold))
                    .lineLimit(1)
                    .minimumScaleFactor(0.75)
                if server.isConnected {
                    let topSpeed = server.upSpeed >= server.dlSpeed && server.upSpeed > 0
                        ? "↑\(WidgetFormatters.compactBytes(server.upSpeed))"
                        : (server.dlSpeed > 0
                            ? "↓\(WidgetFormatters.compactBytes(server.dlSpeed))"
                            : "活跃\(server.activeTorrentCount)")
                    Text(topSpeed)
                        .font(.system(size: 8, weight: .medium).monospacedDigit())
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                        .minimumScaleFactor(0.7)
                } else {
                    Text("离线")
                        .font(.system(size: 8, weight: .medium))
                        .foregroundStyle(.secondary)
                }
            }
        } else {
            VStack(spacing: 2) {
                Image(systemName: "server.rack")
                    .font(.caption.weight(.semibold))
                Text("未配")
                    .font(.system(size: 9))
            }
        }
    }
}

private struct ServerRectangularView: View {
    let server: WidgetServerSnapshot?

    var body: some View {
        if let server {
            VStack(alignment: .leading, spacing: 2) {
                HStack(spacing: 4) {
                    Image(systemName: server.isConnected ? "checkmark.circle.fill" : "wifi.slash")
                        .font(.caption2.weight(.semibold))
                    Text(server.name)
                        .font(.caption.weight(.bold))
                        .lineLimit(1)
                    Spacer(minLength: 2)
                    Text("活跃\(server.activeTorrentCount)")
                        .font(.system(size: 11, weight: .semibold).monospacedDigit())
                }
                .widgetAccentable()

                if server.isConnected {
                    Text("↑ \(WidgetFormatters.speed(server.upSpeed))")
                        .font(.system(size: 12, weight: .bold).monospacedDigit())
                        .lineLimit(1)
                        .minimumScaleFactor(0.8)

                    Text("↓ \(WidgetFormatters.speed(server.dlSpeed)) · 余 \(WidgetFormatters.compactBytes(server.freeSpaceOnDisk))")
                        .font(.system(size: 11).monospacedDigit())
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                        .minimumScaleFactor(0.8)
                } else {
                    Text("当前离线或无法连接")
                        .font(.caption2.weight(.medium))
                    Text("共 \(server.totalTorrentCount) 个已缓存种子")
                        .font(.system(size: 10).monospacedDigit())
                        .foregroundStyle(.secondary)
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        } else {
            VStack(alignment: .leading, spacing: 2) {
                Label("单服务器监控", systemImage: "server.rack")
                    .font(.caption.weight(.semibold))
                    .widgetAccentable()
                Text("请先在 TorrDeck 中添加服务器")
                    .font(.caption2)
                    .foregroundStyle(.secondary)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
    }
}

private struct ServerInlineView: View {
    let server: WidgetServerSnapshot?

    var body: some View {
        if let server {
            if server.isConnected {
                Label(
                    "\(server.name) ↑\(WidgetFormatters.compactSpeed(server.upSpeed)) ↓\(WidgetFormatters.compactSpeed(server.dlSpeed))",
                    systemImage: "externaldrive.connected.to.line.below"
                )
            } else {
                Label("\(server.name) · 离线", systemImage: "wifi.slash")
            }
        } else {
            Label("TorrDeck 未配置", systemImage: "server.rack")
        }
    }
}

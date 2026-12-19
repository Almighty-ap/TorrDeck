import AppIntents
import SwiftUI
import WidgetKit
#if canImport(UIKit)
import UIKit
#endif

struct WidgetContainerBackdrop: View {
    let accentHex: String
    @Environment(\.widgetFamily) private var family
    @Environment(\.widgetRenderingMode) private var renderingMode

    var body: some View {
        switch family {
        case .accessoryCircular:
            AccessoryWidgetBackground()
        case .accessoryRectangular, .accessoryInline:
            Color.clear
        default:
            if renderingMode == .fullColor {
                let accent = WidgetFormatters.accentColor(hex: accentHex)
                ZStack {
                    #if canImport(UIKit)
                    Color(uiColor: .systemBackground)
                    #endif
                    LinearGradient(
                        colors: [
                            accent.opacity(0.18),
                            accent.opacity(0.03),
                            accent.opacity(0.10)
                        ],
                        startPoint: .topLeading,
                        endPoint: .bottomTrailing
                    )
                }
            } else {
                // Clear / Tinted Liquid Glass mode: system provides refractive glass platter
                Color.clear
            }
        }
    }
}

struct WidgetGlassSurface<Content: View>: View {
    var cornerRadius: CGFloat = 14
    var horizontalPadding: CGFloat = 10
    var verticalPadding: CGFloat = 8
    @Environment(\.widgetRenderingMode) private var renderingMode
    @ViewBuilder var content: () -> Content

    var body: some View {
        let shape = RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)
        content()
            .padding(.horizontal, horizontalPadding)
            .padding(.vertical, verticalPadding)
            .background {
                if renderingMode == .fullColor {
                    shape
                        .fill(Color.primary.opacity(0.055))
                        .overlay(
                            shape.strokeBorder(Color.primary.opacity(0.08), lineWidth: 0.8)
                        )
                } else {
                    shape
                        .fill(Color.primary.opacity(0.08))
                        .overlay(
                            shape.strokeBorder(Color.primary.opacity(0.22), lineWidth: 0.8)
                        )
                }
            }
    }
}

struct WidgetClientIconView: View {
    let kind: WidgetClientKind
    var size: CGFloat = 20
    @Environment(\.widgetRenderingMode) private var renderingMode

    var body: some View {
        let corner = max(4, size * 0.26)
        if renderingMode == .fullColor {
            Image(kind.assetImageName)
                .resizable()
                .scaledToFit()
                .frame(width: size, height: size)
                .clipShape(RoundedRectangle(cornerRadius: corner, style: .continuous))
        } else {
            Image(kind.assetImageName)
                .resizable()
                .widgetAccentedRenderingMode(.desaturated)
                .scaledToFit()
                .frame(width: size, height: size)
                .clipShape(RoundedRectangle(cornerRadius: corner, style: .continuous))
        }
    }
}

struct WidgetAppBrandBadge: View {
    var size: CGFloat = 18
    @Environment(\.widgetRenderingMode) private var renderingMode

    var body: some View {
        let corner = max(4, size * 0.25)
        if renderingMode == .fullColor {
            Image("app_logo")
                .resizable()
                .scaledToFit()
                .frame(width: size, height: size)
                .clipShape(RoundedRectangle(cornerRadius: corner, style: .continuous))
        } else {
            Image("app_logo")
                .resizable()
                .widgetAccentedRenderingMode(.desaturated)
                .scaledToFit()
                .frame(width: size, height: size)
                .clipShape(RoundedRectangle(cornerRadius: corner, style: .continuous))
        }
    }
}

struct WidgetRefreshIconButton: View {
    var body: some View {
        Button(intent: RefreshTorrDeckWidgetIntent()) {
            Image(systemName: "arrow.clockwise")
                .font(.caption.weight(.semibold))
                .frame(width: 22, height: 22)
                .background(
                    Circle()
                        .fill(Color.primary.opacity(0.08))
                )
        }
        .buttonStyle(.plain)
        .widgetAccentable()
    }
}

struct WidgetConnectionBadge: View {
    let isConnected: Bool
    let isConnecting: Bool
    var compact: Bool = false
    @Environment(\.widgetRenderingMode) private var renderingMode

    var body: some View {
        let symbol = if isConnected {
            "checkmark.circle.fill"
        } else if isConnecting {
            "arrow.triangle.2.circlepath.circle.fill"
        } else {
            "wifi.slash"
        }
        let label = if isConnected {
            "在线"
        } else if isConnecting {
            "连接中"
        } else {
            "离线"
        }
        let fgColor: Color = if renderingMode == .fullColor {
            isConnected ? .green : (isConnecting ? .orange : .red)
        } else {
            .primary
        }

        HStack(spacing: 3) {
            Image(systemName: symbol)
                .font(.system(size: compact ? 9 : 10, weight: .semibold))
            if !compact {
                Text(label)
                    .font(.system(size: 10, weight: .semibold))
                    .lineLimit(1)
            }
        }
        .foregroundStyle(fgColor)
        .widgetAccentable(isConnected)
    }
}

struct WidgetSpeedLine: View {
    let isDownload: Bool
    let bytesPerSec: Int64
    var valueFont: Font = .subheadline.bold()
    @Environment(\.widgetRenderingMode) private var renderingMode

    var body: some View {
        let tint: Color = if renderingMode == .fullColor {
            isDownload ? .blue : .green
        } else {
            .primary
        }
        HStack(spacing: 5) {
            Image(systemName: isDownload ? "arrow.down.circle.fill" : "arrow.up.circle.fill")
                .font(.caption.weight(.semibold))
                .foregroundStyle(tint)
                .widgetAccentable()
            Text(WidgetFormatters.speed(bytesPerSec))
                .font(valueFont.monospacedDigit())
                .foregroundStyle(tint)
                .lineLimit(1)
                .minimumScaleFactor(0.72)
                .contentTransition(.numericText())
                .invalidatableContent()
        }
    }
}

struct WidgetEmptyStateView: View {
    var compact: Bool = false

    var body: some View {
        let hasChannel = WidgetDataStore.sharedChannelStatus().isAvailable
        VStack(spacing: compact ? 4 : 8) {
            Image(systemName: hasChannel ? "server.rack" : "exclamationmark.shield")
                .font(compact ? .callout.weight(.semibold) : .title3.weight(.semibold))
                .foregroundStyle(hasChannel ? Color.secondary : Color.orange)
                .widgetAccentable()
            Text(hasChannel ? "暂未配置服务器" : (compact ? "未启用共享组" : "无法读取主应用数据"))
                .font(compact ? .caption2.weight(.semibold) : .subheadline.weight(.semibold))
                .lineLimit(1)
            if !compact {
                Text(
                    hasChannel
                        ? "轻触打开 TorrDeck 添加下载服务器"
                        : "当前签名缺少 App Group，请检查自签配置"
                )
                    .font(.caption2)
                    .foregroundStyle(.secondary)
                    .multilineTextAlignment(.center)
                    .lineLimit(2)
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
    }
}

import SwiftUI
#if canImport(UIKit)
import UIKit
#endif

struct AppBackgroundLayer: View {
    let settings: GlobalSettings
    var forDrawer: Bool = false
    var ignoresSafeArea: Bool = true

    var body: some View {
        let base = GeometryReader { geo in
            ZStack {
                Color(.systemGroupedBackground)

                LinearGradient(
                    colors: [
                        settings.accentColor.opacity(0.18),
                        .clear,
                        settings.accentColor.opacity(0.08)
                    ],
                    startPoint: .topLeading,
                    endPoint: .bottomTrailing
                )

                if settings.backgroundMode == .customImage {
                    renderedBackgroundImage(containerSize: geo.size)
                        .opacity(forDrawer ? settings.drawerBackgroundAlpha : settings.backgroundAlpha)
                }
            }
            .frame(width: geo.size.width, height: geo.size.height)
            .clipped()
        }
        .allowsHitTesting(false)

        if ignoresSafeArea {
            base.ignoresSafeArea()
        } else {
            base
        }
    }

    @ViewBuilder
    private func renderedBackgroundImage(containerSize: CGSize) -> some View {
        #if canImport(UIKit)
        if let uiImage = PersistenceService.loadCustomUIImage(forDrawer: forDrawer) {
            let crop = forDrawer ? settings.drawerBackgroundCrop : settings.backgroundCrop
            let layout = BackgroundImageLayout(
                containerSize: containerSize,
                imageSize: uiImage.size,
                crop: crop
            )
            Image(uiImage: uiImage)
                .resizable()
                .frame(width: layout.scaledSize.width, height: layout.scaledSize.height)
                .offset(x: layout.appliedOffset.width, y: layout.appliedOffset.height)
                .frame(width: containerSize.width, height: containerSize.height)
                .clipped()
        }
        #endif
    }
}

struct HubSectionHeader: View {
    let title: String

    var body: some View {
        Text(title)
            .font(.subheadline.weight(.semibold))
            .foregroundStyle(.secondary)
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(.horizontal, 4)
            .padding(.top, 2)
    }
}

struct HubRowLabel: View {
    let title: String
    let subtitle: String
    let systemImage: String
    let tint: Color
    var trailingText: String? = nil
    var statusPillText: String? = nil
    var statusPillTint: Color = .secondary

    var body: some View {
        HStack(spacing: 12) {
            Image(systemName: systemImage)
                .font(.system(size: 16, weight: .semibold))
                .foregroundStyle(tint)
                .frame(width: 36, height: 36)
                .background(tint.opacity(0.15), in: RoundedRectangle(cornerRadius: 10, style: .continuous))

            VStack(alignment: .leading, spacing: 2) {
                Text(title)
                    .font(.body.weight(.medium))
                    .foregroundStyle(.primary)
                    .lineLimit(1)
                Text(subtitle)
                    .font(.caption)
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
            }
            .layoutPriority(1)

            Spacer(minLength: 6)

            if let statusPillText, !statusPillText.isEmpty {
                Text(statusPillText)
                    .font(.caption2.weight(.semibold).monospacedDigit())
                    .foregroundStyle(statusPillTint)
                    .padding(.horizontal, 8)
                    .padding(.vertical, 3)
                    .background(statusPillTint.opacity(0.14), in: Capsule())
                    .lineLimit(1)
                    .fixedSize(horizontal: true, vertical: false)
            } else if let trailingText, !trailingText.isEmpty {
                Text(trailingText)
                    .font(.caption.monospacedDigit())
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
            }

            Image(systemName: "chevron.right")
                .font(.caption.weight(.semibold))
                .foregroundStyle(.tertiary)
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 12)
        .contentShape(Rectangle())
    }
}

/// 浮动功能层卡片：用于独立的悬浮/强调型玻璃控件，遵循 Apple「克制使用 Liquid Glass，避免玻璃叠玻璃」原则。
struct LiquidGlassCard<Content: View>: View {
    var cornerRadius: CGFloat = 20
    var tint: Color? = nil
    var interactive: Bool = false
    @Environment(\.accessibilityReduceTransparency) private var reduceTransparency
    @ViewBuilder var content: () -> Content

    var body: some View {
        let shape = RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)
        let base = content()
            .padding(14)
        if reduceTransparency {
            base
                .background {
                    shape
                        .fill(Material.regular)
                        .overlay {
                            if let tint {
                                shape.fill(tint.opacity(0.22))
                            }
                        }
                        .overlay {
                            shape.strokeBorder(Color.primary.opacity(0.12), lineWidth: 0.75)
                        }
                }
        } else if interactive {
            if let tint {
                base.glassEffect(.regular.tint(tint).interactive(), in: shape)
            } else {
                base.glassEffect(.regular.interactive(), in: shape)
            }
        } else {
            if let tint {
                base.glassEffect(.regular.tint(tint), in: shape)
            } else {
                base.glassEffect(.regular, in: shape)
            }
        }
    }
}

/// 内容层半透明卡片：用于滚动列表项与信息卡片，与上方浮动的 Liquid Glass 导航/工具栏形成清晰层级，
/// 避免数百个列表项同时挂载 `.glassEffect` 及卡片内 `.buttonStyle(.glass)` 产生玻璃叠加。
struct GlassContentCard<Content: View>: View {
    var cornerRadius: CGFloat = 20
    var tint: Color? = nil
    var isSelected: Bool = false
    var padding: CGFloat = 14
    @Environment(\.accessibilityReduceTransparency) private var reduceTransparency
    @Environment(\.colorScheme) private var colorScheme
    @ViewBuilder var content: () -> Content

    var body: some View {
        let shape = RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)
        content()
            .padding(padding)
            .background {
                ZStack {
                    if reduceTransparency {
                        if colorScheme == .light {
                            shape
                                .fill(Color(.secondarySystemGroupedBackground))
                                .shadow(color: Color.black.opacity(0.05), radius: 10, x: 0, y: 3)
                        } else {
                            shape.fill(Color(.secondarySystemGroupedBackground))
                        }
                    } else {
                        shape.fill(Material.ultraThinMaterial)
                        if colorScheme == .light {
                            shape
                                .fill(Color.white.opacity(0.76))
                                .shadow(color: Color.black.opacity(0.06), radius: 10, x: 0, y: 3)
                        }
                    }
                    if let tint {
                        shape.fill(tint)
                    }
                    shape.strokeBorder(
                        isSelected
                            ? Color.accentColor.opacity(0.75)
                            : (colorScheme == .dark ? Color.primary.opacity(0.14) : Color.white.opacity(0.88)),
                        lineWidth: isSelected ? 1.25 : 0.75
                    )
                }
            }
    }
}

struct GlassChip: View {
    let title: String
    var systemImage: String? = nil
    var assetImage: String? = nil
    var isSelected: Bool = false
    var accent: Color = .accentColor
    @Environment(\.accessibilityReduceTransparency) private var reduceTransparency

    var body: some View {
        let label = HStack(alignment: .center, spacing: 6) {
            if let assetImage {
                Image(assetImage)
                    .resizable()
                    .scaledToFill()
                    .frame(width: 18, height: 18)
                    .clipShape(RoundedRectangle(cornerRadius: 5, style: .continuous))
            } else if let systemImage {
                Image(systemName: systemImage)
                    .font(.caption.weight(.semibold))
            }
            Text(title)
                .font(.caption.weight(.medium))
                .lineLimit(1)
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 7)
        .foregroundStyle(isSelected ? .white : .primary)
        .contentShape(Capsule())

        if reduceTransparency {
            label
                .background {
                    if isSelected {
                        Capsule().fill(accent)
                    } else {
                        Capsule()
                            .fill(Material.regular)
                            .overlay(Capsule().strokeBorder(Color.primary.opacity(0.12), lineWidth: 0.75))
                    }
                }
        } else {
            label
                .glassEffect(
                    isSelected ? .regular.tint(accent).interactive() : .regular.interactive(),
                    in: Capsule()
                )
        }
    }
}

extension TorrentUnifiedState {
    var tintColor: Color {
        switch self {
        case .downloading, .forcedDL, .metaDL: .blue
        case .uploading, .forcedUP: .green
        case .stalledDL, .queuedDL, .allocating: .cyan
        case .stalledUP, .queuedUP: .mint
        case .pausedDL, .pausedUP: .secondary
        case .checkingDL, .checkingUP, .checkingResumeData, .moving: .orange
        case .missingFiles, .error: .red
        case .unknown: .gray
        }
    }

    var systemImage: String {
        switch self {
        case .downloading, .forcedDL, .metaDL: "arrow.down.circle.fill"
        case .uploading, .forcedUP: "arrow.up.circle.fill"
        case .stalledDL, .queuedDL, .allocating: "clock.arrow.circlepath"
        case .stalledUP, .queuedUP: "leaf.circle.fill"
        case .pausedDL, .pausedUP: "pause.circle.fill"
        case .checkingDL, .checkingUP, .checkingResumeData, .moving: "checkmark.arrow.trianglehead.counterclockwise"
        case .missingFiles, .error: "exclamationmark.triangle.fill"
        case .unknown: "questionmark.circle"
        }
    }
}

extension TrackerIssueCategory {
    var tintColor: Color {
        switch self {
        case .unregistered: .red
        case .passkeyAuth: .purple
        case .timeout: .orange
        case .connectionRefused: .pink
        case .clientOrLimit: .yellow
        case .localError: .red
        case .otherError: .secondary
        }
    }
}

struct ToastOverlayView: View {
    let toast: ToastMessage?
    @Environment(\.accessibilityReduceTransparency) private var reduceTransparency

    var body: some View {
        VStack {
            if let toast {
                let content = HStack(spacing: 10) {
                    Image(systemName: toast.isError ? "xmark.circle.fill" : "checkmark.circle.fill")
                        .foregroundStyle(toast.isError ? .red : .green)
                    Text(toast.text)
                        .font(.subheadline.weight(.medium))
                        .foregroundStyle(.primary)
                        .multilineTextAlignment(.leading)
                }
                .padding(.horizontal, 16)
                .padding(.vertical, 10)
                .accessibilityElement(children: .combine)

                Group {
                    if reduceTransparency {
                        content
                            .background(Material.regular, in: Capsule())
                            .overlay(Capsule().strokeBorder(Color.primary.opacity(0.12), lineWidth: 0.75))
                    } else {
                        content
                            .glassEffect(
                                toast.isError ? .regular.tint(.red.opacity(0.22)) : .regular,
                                in: Capsule()
                            )
                    }
                }
                .padding(.top, 8)
                .padding(.horizontal, 20)
                .transition(.move(edge: .top).combined(with: .opacity))
            }
            Spacer()
        }
        .allowsHitTesting(false)
    }
}

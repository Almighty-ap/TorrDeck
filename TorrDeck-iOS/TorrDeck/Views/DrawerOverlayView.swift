import SwiftUI

/// 紧凑布局下的 iOS 26 风格浮层侧栏。
/// 由 progress 驱动 offset，支持左边缘拉出、向左拖拽收起、点击外部收起。
struct DrawerOverlayView: View {
    @Environment(AppState.self) private var appState
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.accessibilityReduceTransparency) private var reduceTransparency

    let isAtNavigationRoot: Bool

    @State private var progress: CGFloat = 0

    private let inset: CGFloat = 10

    private var drawerWidth: CGFloat {
        appState.compactDrawerWidth
    }

    private var travel: CGFloat {
        drawerWidth + inset
    }

    private var spring: Animation {
        reduceMotion ? .easeOut(duration: 0.18) : .spring(response: 0.42, dampingFraction: 0.86)
    }

    private var panelShape: ConcentricRectangle {
        ConcentricRectangle(
            topLeadingCorner: .concentric(minimum: 34),
            topTrailingCorner: .concentric(minimum: 34),
            bottomLeadingCorner: .concentric(minimum: 34),
            bottomTrailingCorner: .concentric(minimum: 34)
        )
    }

    var body: some View {
        ZStack(alignment: .leading) {
            Color.black
                .opacity(0.06 * Double(progress))
                .ignoresSafeArea()
                .contentShape(Rectangle())
                .onTapGesture { close() }
                .allowsHitTesting(progress > 0.01)

            panel

            if isAtNavigationRoot && !appState.showDrawer {
                VStack(spacing: 0) {
                    Color.clear
                        .frame(height: 56)
                        .allowsHitTesting(false)
                    Color.clear
                        .contentShape(Rectangle())
                        .gesture(openDragGesture)
                }
                .frame(width: 16)
                .frame(maxHeight: .infinity)
            }
        }
        .onChange(of: appState.showDrawer) { _, isOpen in
            let target: CGFloat = isOpen ? 1 : 0
            guard abs(progress - target) > 0.001 else { return }
            withAnimation(spring) {
                progress = target
            }
        }
        .onAppear {
            progress = appState.showDrawer ? 1 : 0
        }
    }

    private var panel: some View {
        DrawerSidebarContent()
            .frame(width: drawerWidth)
            .frame(maxHeight: .infinity)
            .background { panelBackground }
            .clipShape(panelShape)
            .overlay { panelBorder }
            .padding(.leading, inset)
            .padding(.vertical, inset)
            .offset(x: -travel * (1 - progress))
            .allowsHitTesting(progress > 0.5)
            .accessibilityHidden(progress < 0.9)
            .simultaneousGesture(closeDragGesture)
    }

    @ViewBuilder
    private var panelBackground: some View {
        ZStack {
            if appState.settings.backgroundMode == .customImage {
                AppBackgroundLayer(
                    settings: appState.settings,
                    forDrawer: true,
                    ignoresSafeArea: false
                )
                .opacity(0.38)
            }
            GlassSidebarBackground(shape: panelShape)
        }
    }

    @ViewBuilder
    private var panelBorder: some View {
        if reduceTransparency {
            panelShape.stroke(Color.primary.opacity(0.15), lineWidth: 1)
        }
    }

    private var openDragGesture: some Gesture {
        DragGesture(minimumDistance: 8, coordinateSpace: .global)
            .onChanged { value in
                guard !appState.showDrawer else { return }
                guard abs(value.translation.width) > abs(value.translation.height) else { return }
                progress = min(1, max(0, value.translation.width / travel))
            }
            .onEnded { value in
                guard !appState.showDrawer else { return }
                let projected = progress + (value.predictedEndTranslation.width / travel) * 0.35
                settle(open: projected > 0.45)
            }
    }

    private var closeDragGesture: some Gesture {
        DragGesture(minimumDistance: 10)
            .onChanged { value in
                guard appState.showDrawer, progress >= 0.99 else { return }
                guard abs(value.translation.width) > abs(value.translation.height) else { return }
                progress = min(1, max(0, 1 + value.translation.width / travel))
            }
            .onEnded { value in
                guard appState.showDrawer else { return }
                let projected = progress + (value.predictedEndTranslation.width / travel) * 0.35
                settle(open: projected > 0.5)
            }
    }

    private func settle(open: Bool) {
        withAnimation(spring) {
            progress = open ? 1 : 0
        }
        if open {
            appState.openDrawer()
        } else {
            appState.closeDrawer()
        }
    }

    private func close() {
        withAnimation(spring) {
            progress = 0
        }
        appState.closeDrawer()
    }
}

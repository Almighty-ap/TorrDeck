import PhotosUI
import SwiftUI
#if canImport(UIKit)
import UIKit
#endif

private enum BackgroundCropTarget: String, Identifiable {
    case main
    case drawer

    var id: String { rawValue }
    var forDrawer: Bool { self == .drawer }
    var title: String { forDrawer ? "选择侧边栏背景区域" : "选择主背景区域" }
}

struct ThemeSettingsView: View {
    @Environment(AppState.self) private var appState

    @State private var bgPickerItem: PhotosPickerItem? = nil
    @State private var drawerPickerItem: PhotosPickerItem? = nil
    @State private var pickedColor: Color = .blue
    @State private var cropTarget: BackgroundCropTarget? = nil

    private let presetColors: [(name: String, hex: String)] = [
        ("液态蓝", "#0A84FF"),
        ("翡翠绿", "#30D158"),
        ("靛青紫", "#5E5CE6"),
        ("琥珀橙", "#FF9F0A"),
        ("珊瑚红", "#FF375F"),
        ("青碧色", "#64D2FF")
    ]

    var body: some View {
        @Bindable var state = appState

        Form {
            Section("外观模式") {
                Picker("主题模式", selection: $state.settings.customThemeModeIndex) {
                    ForEach(AppThemeMode.allCases) { mode in
                        Text(mode.displayName).tag(mode.rawValue)
                    }
                }
                .pickerStyle(.segmented)
                .onChange(of: state.settings.customThemeModeIndex) { _, _ in
                    appState.saveSettings()
                }
            }

            Section("主题强调色") {
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 10) {
                        ForEach(presetColors, id: \.hex) { item in
                            Button {
                                appState.settings.themeAccentHex = item.hex
                                pickedColor = Color(hex: item.hex) ?? .blue
                                appState.saveSettings()
                            } label: {
                                VStack(spacing: 4) {
                                    Circle()
                                        .fill(Color(hex: item.hex) ?? .blue)
                                        .frame(width: 30, height: 30)
                                        .overlay {
                                            if appState.settings.themeAccentHex == item.hex {
                                                Image(systemName: "checkmark")
                                                    .font(.caption.bold())
                                                    .foregroundStyle(.white)
                                            }
                                        }
                                    Text(item.name)
                                        .font(.caption2)
                                        .foregroundStyle(.primary)
                                }
                            }
                            .buttonStyle(.plain)
                        }
                    }
                    .padding(.vertical, 4)
                }

                ColorPicker("自定义主题颜色", selection: $pickedColor, supportsOpacity: false)
                    .onChange(of: pickedColor) { _, newColor in
                        let hex = newColor.toHex()
                        guard hex != appState.settings.themeAccentHex else { return }
                        appState.settings.themeAccentHex = hex
                        appState.saveSettings()
                    }
            }

            Section("背景与透明效果 (Liquid Glass)") {
                Picker("背景模式", selection: $state.settings.backgroundMode) {
                    ForEach(BackgroundMode.allCases) { mode in
                        Text(mode.displayName).tag(mode)
                    }
                }
                .onChange(of: state.settings.backgroundMode) { _, _ in
                    appState.saveSettings()
                }

                if appState.settings.backgroundMode == .customImage {
                    VStack(alignment: .leading) {
                        HStack {
                            Text("面板1透明度 (主背景)")
                            Spacer()
                            Text("\(Int(appState.settings.backgroundAlpha * 100))%")
                                .monospacedDigit()
                                .foregroundStyle(.secondary)
                        }
                        Slider(value: $state.settings.backgroundAlpha, in: 0...1, step: 0.05)
                            .onChange(of: state.settings.backgroundAlpha) { _, _ in
                                appState.saveSettings()
                            }
                    }

                    VStack(alignment: .leading) {
                        HStack {
                            Text("面板2透明度 (侧边栏背景)")
                            Spacer()
                            Text("\(Int(appState.settings.drawerBackgroundAlpha * 100))%")
                                .monospacedDigit()
                                .foregroundStyle(.secondary)
                        }
                        Slider(value: $state.settings.drawerBackgroundAlpha, in: 0...1, step: 0.05)
                            .onChange(of: state.settings.drawerBackgroundAlpha) { _, _ in
                                appState.saveSettings()
                            }
                    }
                }
            }

            Section {
                let mainAspectRatio = appState.mainBackgroundAspectRatio
                let mainCrop = appState.settings.backgroundCrop
                let hasMainCustom = appState.settings.hasCustomBackgroundImage || PersistenceService.hasCustomImage(forDrawer: false)

                PhotosPicker(selection: $bgPickerItem, matching: .images) {
                    HStack {
                        Label("选取主背景图片", systemImage: "photo.on.rectangle")
                        Spacer()
                        if hasMainCustom {
                            BackgroundThumbnailView(
                                forDrawer: false,
                                aspectRatio: mainAspectRatio,
                                crop: mainCrop
                            )
                        }
                    }
                }
                .onChange(of: bgPickerItem) { _, item in
                    Task { await savePickedImage(item, forDrawer: false) }
                }

                if hasMainCustom {
                    Button {
                        cropTarget = .main
                    } label: {
                        Label("调整主背景显示区域", systemImage: "crop")
                    }
                }

                let drawerAspectRatio = appState.drawerBackgroundAspectRatio
                let drawerCrop = appState.settings.drawerBackgroundCrop
                let hasDrawerCustom = appState.settings.hasCustomDrawerBackgroundImage || PersistenceService.hasCustomImage(forDrawer: true)

                PhotosPicker(selection: $drawerPickerItem, matching: .images) {
                    HStack {
                        Label("选取侧边栏背景图片", systemImage: "sidebar.left")
                        Spacer()
                        if hasDrawerCustom {
                            BackgroundThumbnailView(
                                forDrawer: true,
                                aspectRatio: drawerAspectRatio,
                                crop: drawerCrop
                            )
                        }
                    }
                }
                .onChange(of: drawerPickerItem) { _, item in
                    Task { await savePickedImage(item, forDrawer: true) }
                }

                if hasDrawerCustom {
                    Button {
                        cropTarget = .drawer
                    } label: {
                        Label("调整侧边栏背景显示区域", systemImage: "crop")
                    }
                }

                Button("恢复默认主题与背景", role: .destructive) {
                    PersistenceService.removeCustomImage(forDrawer: false)
                    PersistenceService.removeCustomImage(forDrawer: true)
                    appState.settings.customThemeModeIndex = 0
                    appState.settings.themeAccentHex = "#0A84FF"
                    appState.settings.backgroundMode = .defaultGlass
                    appState.settings.backgroundAlpha = 0.25
                    appState.settings.drawerBackgroundAlpha = 0.85
                    appState.settings.hasCustomBackgroundImage = false
                    appState.settings.hasCustomDrawerBackgroundImage = false
                    appState.settings.backgroundCrop = BackgroundCropSettings()
                    appState.settings.drawerBackgroundCrop = BackgroundCropSettings()
                    pickedColor = .blue
                    appState.saveSettings()
                    AppLogger.shared.info("Theme", "已恢复默认主题与背景设置")
                    appState.showToast("已恢复默认主题设置")
                }
            } header: {
                Text("自定义壁纸图片")
            } footer: {
                Text("导入图片后可自由拖动和缩放，选取最合适的画面区域作为侧边栏或主界面背景。")
            }
        }
        .scrollContentBackground(.hidden)
        .scrollEdgeEffectStyle(.soft, for: .vertical)
        .navigationTitle("主题与背景")
        .onAppear {
            pickedColor = appState.settings.accentColor
        }
        .sheet(item: $cropTarget) { target in
            BackgroundCropperSheet(target: target)
        }
    }

    private func savePickedImage(_ item: PhotosPickerItem?, forDrawer: Bool) async {
        guard let item else { return }
        defer {
            if forDrawer {
                drawerPickerItem = nil
            } else {
                bgPickerItem = nil
            }
        }
        do {
            if let data = try await item.loadTransferable(type: Data.self) {
                try PersistenceService.saveCustomImageData(data, forDrawer: forDrawer)
                appState.settings.backgroundMode = .customImage
                if forDrawer {
                    appState.settings.hasCustomDrawerBackgroundImage = true
                    appState.settings.drawerBackgroundCrop = BackgroundCropSettings()
                } else {
                    appState.settings.hasCustomBackgroundImage = true
                    appState.settings.backgroundCrop = BackgroundCropSettings()
                }
                appState.saveSettings()
                AppLogger.shared.info("Theme", "已导入\(forDrawer ? "侧边栏" : "主界面")自定义背景图片")
                cropTarget = forDrawer ? .drawer : .main
            }
        } catch {
            AppLogger.shared.error("Theme", "保存\(forDrawer ? "侧边栏" : "主界面")背景失败: \(error.localizedDescription)")
            appState.showToast("保存背景错误: \(error.localizedDescription)", isError: true)
        }
    }
}

private struct BackgroundThumbnailView: View, Sendable {
    let forDrawer: Bool
    let aspectRatio: CGFloat
    let crop: BackgroundCropSettings

    nonisolated init(forDrawer: Bool, aspectRatio: CGFloat, crop: BackgroundCropSettings) {
        self.forDrawer = forDrawer
        self.aspectRatio = aspectRatio
        self.crop = crop
    }

    var body: some View {
        #if canImport(UIKit)
        if let uiImage = PersistenceService.loadCustomUIImage(forDrawer: forDrawer) {
            let thumbHeight: CGFloat = 44
            let thumbWidth: CGFloat = max(22, min(48, thumbHeight * aspectRatio))
            let layout = BackgroundImageLayout(
                containerSize: CGSize(width: thumbWidth, height: thumbHeight),
                imageSize: uiImage.size,
                crop: crop
            )
            Image(uiImage: uiImage)
                .resizable()
                .frame(width: layout.scaledSize.width, height: layout.scaledSize.height)
                .offset(x: layout.appliedOffset.width, y: layout.appliedOffset.height)
                .frame(width: thumbWidth, height: thumbHeight)
                .clipShape(RoundedRectangle(cornerRadius: 6, style: .continuous))
                .overlay {
                    RoundedRectangle(cornerRadius: 6, style: .continuous)
                        .strokeBorder(.secondary.opacity(0.35), lineWidth: 0.75)
                }
        }
        #endif
    }
}

private struct BackgroundCropperSheet: View {
    @Environment(AppState.self) private var appState
    @Environment(\.dismiss) private var dismiss
    @Environment(\.accessibilityReduceTransparency) private var reduceTransparency

    let target: BackgroundCropTarget

    @State private var draftCrop: BackgroundCropSettings = BackgroundCropSettings()
    @State private var dragStartCrop: BackgroundCropSettings? = nil
    @State private var pinchStartScale: Double? = nil
    @State private var isInteracting: Bool = false

    private var targetAspectRatio: CGFloat {
        target.forDrawer ? appState.drawerBackgroundAspectRatio : appState.mainBackgroundAspectRatio
    }

    var body: some View {
        NavigationStack {
            VStack(spacing: 0) {
                GeometryReader { geo in
                    cropCanvas(in: geo.size)
                }

                controlsPanel
            }
            .background(Color.black.opacity(0.92).ignoresSafeArea())
            .navigationTitle(target.title)
            .navigationBarTitleDisplayMode(.inline)
            .toolbarColorScheme(.dark, for: .navigationBar)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("取消") {
                        dismiss()
                    }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("应用") {
                        if target.forDrawer {
                            appState.settings.drawerBackgroundCrop = draftCrop
                        } else {
                            appState.settings.backgroundCrop = draftCrop
                        }
                        appState.settings.backgroundMode = .customImage
                        appState.saveSettings()
                        AppLogger.shared.info(
                            "Theme",
                            "更新\(target.forDrawer ? "侧边栏" : "主界面")背景裁切区域 (缩放 \(String(format: "%.1fx", draftCrop.scale)))"
                        )
                        appState.showToast("已应用背景显示区域")
                        dismiss()
                    }
                }
            }
            .onAppear {
                draftCrop = target.forDrawer
                    ? appState.settings.drawerBackgroundCrop
                    : appState.settings.backgroundCrop
            }
        }
    }

    @ViewBuilder
    private func cropCanvas(in availableSize: CGSize) -> some View {
        #if canImport(UIKit)
        if let uiImage = PersistenceService.loadCustomUIImage(forDrawer: target.forDrawer) {
            let maxW = max(120, availableSize.width - 48)
            let maxH = max(160, availableSize.height - 32)
            let frameSize = fittedFrameSize(maxWidth: maxW, maxHeight: maxH, aspectRatio: targetAspectRatio)
            let layout = BackgroundImageLayout(
                containerSize: frameSize,
                imageSize: uiImage.size,
                crop: draftCrop
            )
            let cornerRadius: CGFloat = target.forDrawer ? 24 : 16

            ZStack {
                // Dimmed full-image context outside the crop frame
                Image(uiImage: uiImage)
                    .resizable()
                    .frame(width: layout.scaledSize.width, height: layout.scaledSize.height)
                    .offset(x: layout.appliedOffset.width, y: layout.appliedOffset.height)
                    .opacity(0.32)
                    .allowsHitTesting(false)

                // Active cropped region inside the target frame
                Image(uiImage: uiImage)
                    .resizable()
                    .frame(width: layout.scaledSize.width, height: layout.scaledSize.height)
                    .offset(x: layout.appliedOffset.width, y: layout.appliedOffset.height)
                    .frame(width: frameSize.width, height: frameSize.height)
                    .clipShape(RoundedRectangle(cornerRadius: cornerRadius, style: .continuous))
                    .overlay {
                        if isInteracting {
                            cropGridOverlay(cornerRadius: cornerRadius)
                        }
                    }
                    .overlay {
                        RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)
                            .strokeBorder(.white.opacity(0.85), lineWidth: 1.5)
                    }
                    .shadow(color: .black.opacity(0.45), radius: 18)
            }
            .frame(width: availableSize.width, height: availableSize.height)
            .clipped()
            .contentShape(Rectangle())
            .gesture(
                DragGesture(minimumDistance: 1)
                    .onChanged { value in
                        isInteracting = true
                        if dragStartCrop == nil {
                            dragStartCrop = draftCrop
                        }
                        let base = dragStartCrop ?? draftCrop
                        var next = base
                        if layout.maxOffset.width > 0.5 {
                            let deltaNormX = Double(value.translation.width / layout.maxOffset.width)
                            next.offsetX = max(-1.0, min(1.0, base.offsetX + deltaNormX))
                        }
                        if layout.maxOffset.height > 0.5 {
                            let deltaNormY = Double(value.translation.height / layout.maxOffset.height)
                            next.offsetY = max(-1.0, min(1.0, base.offsetY + deltaNormY))
                        }
                        draftCrop = next
                    }
                    .onEnded { _ in
                        dragStartCrop = nil
                        isInteracting = false
                    }
            )
            .simultaneousGesture(
                MagnifyGesture()
                    .onChanged { value in
                        isInteracting = true
                        if pinchStartScale == nil {
                            pinchStartScale = draftCrop.scale
                        }
                        let baseScale = pinchStartScale ?? draftCrop.scale
                        draftCrop.scale = max(1.0, min(4.0, baseScale * Double(value.magnification)))
                    }
                    .onEnded { _ in
                        pinchStartScale = nil
                        isInteracting = false
                    }
            )
        } else {
            ContentUnavailableView("未找到自定义图片", systemImage: "photo")
                .foregroundStyle(.white)
        }
        #else
        EmptyView()
        #endif
    }

    private func cropGridOverlay(cornerRadius: CGFloat) -> some View {
        GeometryReader { g in
            Path { path in
                let w = g.size.width
                let h = g.size.height
                path.move(to: CGPoint(x: w / 3, y: 0))
                path.addLine(to: CGPoint(x: w / 3, y: h))
                path.move(to: CGPoint(x: 2 * w / 3, y: 0))
                path.addLine(to: CGPoint(x: 2 * w / 3, y: h))
                path.move(to: CGPoint(x: 0, y: h / 3))
                path.addLine(to: CGPoint(x: w, y: h / 3))
                path.move(to: CGPoint(x: 0, y: 2 * h / 3))
                path.addLine(to: CGPoint(x: w, y: 2 * h / 3))
            }
            .stroke(.white.opacity(0.35), lineWidth: 0.75)
        }
        .clipShape(RoundedRectangle(cornerRadius: cornerRadius, style: .continuous))
        .allowsHitTesting(false)
    }

    private var isImageWiderThanFrame: Bool {
        #if canImport(UIKit)
        guard let uiImage = PersistenceService.loadCustomUIImage(forDrawer: target.forDrawer),
              uiImage.size.height > 0 else {
            return true
        }
        return (uiImage.size.width / uiImage.size.height) >= targetAspectRatio
        #else
        return true
        #endif
    }

    private var controlsPanel: some View {
        VStack(spacing: 12) {
            Text("拖动图片选择显示区域 · 双指或滑块缩放")
                .font(.caption)
                .foregroundStyle(.white.opacity(0.75))

            HStack(spacing: 12) {
                Image(systemName: "minus.magnifyingglass")
                    .foregroundStyle(.white.opacity(0.7))
                Slider(value: $draftCrop.scale, in: 1.0...4.0, step: 0.05)
                    .tint(.white)
                Image(systemName: "plus.magnifyingglass")
                    .foregroundStyle(.white.opacity(0.7))
                Text(String(format: "%.1fx", draftCrop.scale))
                    .font(.caption.monospacedDigit())
                    .foregroundStyle(.white)
                    .frame(width: 36, alignment: .trailing)
            }

            HStack(spacing: 8) {
                if isImageWiderThanFrame {
                    Button("靠左") {
                        withAnimation(.snappy(duration: 0.2)) { draftCrop.offsetX = 1.0 }
                    }
                    Button("居中") {
                        withAnimation(.snappy(duration: 0.2)) {
                            draftCrop.offsetX = 0.0
                            draftCrop.offsetY = 0.0
                        }
                    }
                    Button("靠右") {
                        withAnimation(.snappy(duration: 0.2)) { draftCrop.offsetX = -1.0 }
                    }
                } else {
                    Button("靠上") {
                        withAnimation(.snappy(duration: 0.2)) { draftCrop.offsetY = 1.0 }
                    }
                    Button("居中") {
                        withAnimation(.snappy(duration: 0.2)) {
                            draftCrop.offsetX = 0.0
                            draftCrop.offsetY = 0.0
                        }
                    }
                    Button("靠下") {
                        withAnimation(.snappy(duration: 0.2)) { draftCrop.offsetY = -1.0 }
                    }
                }
                Spacer()
                Button("重置全部") {
                    withAnimation(.snappy(duration: 0.2)) {
                        draftCrop = BackgroundCropSettings()
                    }
                }
            }
            .font(.caption.weight(.medium))
            .buttonStyle(.bordered)
            .tint(.white)
        }
        .padding(.horizontal, 18)
        .padding(.vertical, 14)
        .background {
            let shape = RoundedRectangle(cornerRadius: 24, style: .continuous)
            if reduceTransparency {
                shape
                    .fill(Material.regular)
                    .overlay(shape.strokeBorder(Color.white.opacity(0.18), lineWidth: 0.75))
            } else {
                Color.clear
                    .glassEffect(.regular, in: shape)
            }
        }
        .padding(.horizontal, 14)
        .padding(.bottom, 10)
    }

    private func fittedFrameSize(maxWidth: CGFloat, maxHeight: CGFloat, aspectRatio: CGFloat) -> CGSize {
        let ratio = max(0.25, aspectRatio)
        let widthByHeight = maxHeight * ratio
        if widthByHeight <= maxWidth {
            return CGSize(width: widthByHeight, height: maxHeight)
        }
        return CGSize(width: maxWidth, height: maxWidth / ratio)
    }
}

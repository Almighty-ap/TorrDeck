import SwiftUI

struct QuickSpeedSheet: View {
    let server: ServerConfig
    let transferState: ServerTransferState
    let preferences: ServerPreferences?
    let isLoadingPreferences: Bool
    let presets: [SpeedLimitPreset]
    let accentColor: Color
    let onLoadPreferences: (@MainActor () async -> ServerPreferences?)?
    let onApplyLimits: @MainActor (Int64, Int64) async -> Void
    let onToggleAltSpeed: @MainActor () async -> Void
    let onSaveSchedule: @MainActor (ServerPreferences) async -> Void
    let onUpdatePresets: @MainActor ([SpeedLimitPreset]) -> Void

    @Environment(\.dismiss) private var dismiss
    @Environment(\.accessibilityReduceTransparency) private var reduceTransparency
    @Environment(\.colorScheme) private var colorScheme

    @FocusState private var focusedField: LimitInputField?

    @State private var dlMBText: String = "0"
    @State private var ulMBText: String = "0"
    @State private var hasInitializedLimitInputs: Bool = false

    @State private var optimisticDlLimit: Int64? = nil
    @State private var optimisticUlLimit: Int64? = nil
    @State private var optimisticAltSpeed: Bool? = nil

    @State private var isApplyingLimits: Bool = false
    @State private var isTogglingAltSpeed: Bool = false
    @State private var isSavingSchedule: Bool = false

    @State private var fetchedPreferences: ServerPreferences? = nil
    @State private var isFetchingPreferencesLocally: Bool = false
    @State private var hasSyncedScheduleFromPrefs: Bool = false
    @State private var scheduleEnabled: Bool = false
    @State private var scheduleFromHour: Int = 8
    @State private var scheduleFromMinute: Int = 0
    @State private var scheduleToHour: Int = 20
    @State private var scheduleToMinute: Int = 0
    @State private var scheduleDaysMask: Int = 127

    @State private var isManagingPresets: Bool = false
    @State private var showSavePresetAlert: Bool = false
    @State private var newPresetName: String = ""

    private enum LimitInputField: Hashable {
        case download
        case upload
    }

    private struct DayToggleItem: Identifiable, Sendable {
        let id: Int
        let mask: Int
        let shortLabel: String
        let accessibilityLabel: String
    }

    private static let bytesPerMegabyte: Double = 1_048_576.0
    private static let builtInPresetIDs: Set<String> = Set(SpeedLimitPreset.defaultPresets.map(\.id))
    private static let qbNativeMasks: Set<Int> = [127, 62, 65, 1, 2, 4, 8, 16, 32, 64]

    private static let dayItems: [DayToggleItem] = [
        DayToggleItem(id: 0, mask: 1, shortLabel: "日", accessibilityLabel: "周日"),
        DayToggleItem(id: 1, mask: 2, shortLabel: "一", accessibilityLabel: "周一"),
        DayToggleItem(id: 2, mask: 4, shortLabel: "二", accessibilityLabel: "周二"),
        DayToggleItem(id: 3, mask: 8, shortLabel: "三", accessibilityLabel: "周三"),
        DayToggleItem(id: 4, mask: 16, shortLabel: "四", accessibilityLabel: "周四"),
        DayToggleItem(id: 5, mask: 32, shortLabel: "五", accessibilityLabel: "周五"),
        DayToggleItem(id: 6, mask: 64, shortLabel: "六", accessibilityLabel: "周六")
    ]

    init(
        server: ServerConfig,
        transferState: ServerTransferState,
        preferences: ServerPreferences? = nil,
        isLoadingPreferences: Bool = false,
        presets: [SpeedLimitPreset],
        accentColor: Color = .accentColor,
        onLoadPreferences: (@MainActor () async -> ServerPreferences?)? = nil,
        onApplyLimits: @escaping @MainActor (Int64, Int64) async -> Void,
        onToggleAltSpeed: @escaping @MainActor () async -> Void,
        onSaveSchedule: @escaping @MainActor (ServerPreferences) async -> Void,
        onUpdatePresets: @escaping @MainActor ([SpeedLimitPreset]) -> Void
    ) {
        self.server = server
        self.transferState = transferState
        self.preferences = preferences
        self.isLoadingPreferences = isLoadingPreferences
        self.presets = presets
        self.accentColor = accentColor
        self.onLoadPreferences = onLoadPreferences
        self.onApplyLimits = onApplyLimits
        self.onToggleAltSpeed = onToggleAltSpeed
        self.onSaveSchedule = onSaveSchedule
        self.onUpdatePresets = onUpdatePresets
    }

    private var effectivePreferences: ServerPreferences? {
        preferences ?? fetchedPreferences
    }

    private var effectiveIsLoadingPrefs: Bool {
        isLoadingPreferences || isFetchingPreferencesLocally
    }

    private var currentDlLimit: Int64 {
        optimisticDlLimit ?? transferState.dlRateLimit
    }

    private var currentUlLimit: Int64 {
        optimisticUlLimit ?? transferState.upRateLimit
    }

    private var currentAltSpeedEnabled: Bool {
        optimisticAltSpeed ?? transferState.useAltSpeedLimits
    }

    private var hasCustomPresets: Bool {
        presets.contains { !Self.builtInPresetIDs.contains($0.id) }
    }

    private var parsedDlLimitBytes: Int64? {
        Self.parseMegabytesToBytes(dlMBText)
    }

    private var parsedUlLimitBytes: Int64? {
        Self.parseMegabytesToBytes(ulMBText)
    }

    private var isCustomLimitValid: Bool {
        parsedDlLimitBytes != nil && parsedUlLimitBytes != nil
    }

    private var startTimeBinding: Binding<Date> {
        Binding(
            get: { Self.dateFrom(hour: scheduleFromHour, minute: scheduleFromMinute) },
            set: { newDate in
                let comps = Calendar.current.dateComponents([.hour, .minute], from: newDate)
                scheduleFromHour = comps.hour ?? scheduleFromHour
                scheduleFromMinute = comps.minute ?? scheduleFromMinute
            }
        )
    }

    private var endTimeBinding: Binding<Date> {
        Binding(
            get: { Self.dateFrom(hour: scheduleToHour, minute: scheduleToMinute) },
            set: { newDate in
                let comps = Calendar.current.dateComponents([.hour, .minute], from: newDate)
                scheduleToHour = comps.hour ?? scheduleToHour
                scheduleToMinute = comps.minute ?? scheduleToMinute
            }
        )
    }

    var body: some View {
        NavigationStack {
            ZStack {
                sheetBackground

                ScrollView {
                    VStack(alignment: .leading, spacing: 16) {
                        headerCard
                        presetsSection
                        customLimitsSection
                        altSpeedAndScheduleSection
                    }
                    .padding(.horizontal, 14)
                    .padding(.top, 10)
                    .padding(.bottom, 28)
                }
                .scrollEdgeEffectStyle(.soft, for: .vertical)
                .scrollDismissesKeyboard(.interactively)
            }
            .navigationTitle("快捷限速")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("完成") {
                        dismiss()
                    }
                }
                ToolbarItemGroup(placement: .keyboard) {
                    Spacer()
                    Button("收起键盘") {
                        focusedField = nil
                    }
                }
            }
            .alert("存为限速档位", isPresented: $showSavePresetAlert) {
                TextField("档位名称（留空自动命名）", text: $newPresetName)
                Button("取消", role: .cancel) {
                    newPresetName = ""
                }
                Button("保存") {
                    saveCurrentAsPreset()
                }
            } message: {
                let targetDl = parsedDlLimitBytes ?? currentDlLimit
                let targetUl = parsedUlLimitBytes ?? currentUlLimit
                Text("将保存当前限速：下载 \(Self.limitLabel(targetDl)) · 上传 \(Self.limitLabel(targetUl))")
            }
            .onAppear {
                if !hasInitializedLimitInputs {
                    dlMBText = Self.formatBytesToMegabytesInput(transferState.dlRateLimit)
                    ulMBText = Self.formatBytesToMegabytesInput(transferState.upRateLimit)
                    hasInitializedLimitInputs = true
                }
                if let prefs = effectivePreferences, !hasSyncedScheduleFromPrefs {
                    syncSchedule(from: prefs)
                }
            }
            .onChange(of: transferState.dlRateLimit) { _, _ in
                optimisticDlLimit = nil
            }
            .onChange(of: transferState.upRateLimit) { _, _ in
                optimisticUlLimit = nil
            }
            .onChange(of: transferState.useAltSpeedLimits) { _, _ in
                optimisticAltSpeed = nil
            }
            .onChange(of: preferences) { _, newPrefs in
                if let newPrefs, !hasSyncedScheduleFromPrefs {
                    syncSchedule(from: newPrefs)
                }
            }
            .task(id: server.id) {
                guard preferences == nil else { return }
                await loadPreferences()
            }
        }
    }

    private var sheetBackground: some View {
        ZStack {
            Color(.systemGroupedBackground)
                .ignoresSafeArea()
            if !reduceTransparency {
                LinearGradient(
                    colors: [
                        accentColor.opacity(0.12),
                        .clear,
                        accentColor.opacity(0.06)
                    ],
                    startPoint: .topLeading,
                    endPoint: .bottomTrailing
                )
                .ignoresSafeArea()
                .allowsHitTesting(false)
            }
        }
    }

    // MARK: - Header Card

    private var headerCard: some View {
        GlassContentCard(cornerRadius: 22) {
            VStack(alignment: .leading, spacing: 12) {
                HStack(spacing: 10) {
                    Image(server.type.assetImageName)
                        .resizable()
                        .frame(width: 30, height: 30)
                        .clipShape(RoundedRectangle(cornerRadius: 8, style: .continuous))

                    VStack(alignment: .leading, spacing: 2) {
                        Text(server.name)
                            .font(.headline)
                            .lineLimit(1)
                        Text(server.type.displayName)
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }

                    Spacer(minLength: 8)

                    speedModeBadge
                }

                Divider().opacity(0.28)

                HStack(spacing: 12) {
                    VStack(alignment: .leading, spacing: 3) {
                        Label("实时下载", systemImage: "arrow.down.circle.fill")
                            .font(.caption2)
                            .foregroundStyle(.secondary)
                        Text(Formatters.speed(transferState.dlInfoSpeed))
                            .font(.title3.bold().monospacedDigit())
                            .foregroundStyle(.blue)
                            .lineLimit(1)
                            .minimumScaleFactor(0.8)
                        Text("限速: \(Self.limitLabel(currentDlLimit))")
                            .font(.caption2.monospacedDigit())
                            .foregroundStyle(.secondary)
                            .lineLimit(1)
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)

                    VStack(alignment: .trailing, spacing: 3) {
                        Label("实时上传", systemImage: "arrow.up.circle.fill")
                            .font(.caption2)
                            .foregroundStyle(.secondary)
                        Text(Formatters.speed(transferState.upInfoSpeed))
                            .font(.title3.bold().monospacedDigit())
                            .foregroundStyle(.green)
                            .lineLimit(1)
                            .minimumScaleFactor(0.8)
                        Text("限速: \(Self.limitLabel(currentUlLimit))")
                            .font(.caption2.monospacedDigit())
                            .foregroundStyle(.secondary)
                            .lineLimit(1)
                    }
                    .frame(maxWidth: .infinity, alignment: .trailing)
                }
            }
        }
    }

    private var speedModeBadge: some View {
        let isAlt = currentAltSpeedEnabled
        let isLimited = currentDlLimit > 0 || currentUlLimit > 0
        let tint: Color = isAlt ? .orange : (isLimited ? accentColor : .green)
        let icon: String = isAlt ? "tortoise.fill" : (isLimited ? "gauge.with.dots.needle.67percent" : "bolt.fill")
        let label: String = isAlt ? "龟速模式" : (isLimited ? "限速生效" : "全速运行")

        return HStack(spacing: 4) {
            Image(systemName: icon)
                .font(.caption2.weight(.semibold))
            Text(label)
                .font(.caption2.weight(.semibold))
                .lineLimit(1)
        }
        .foregroundStyle(tint)
        .padding(.horizontal, 9)
        .padding(.vertical, 4)
        .background(tint.opacity(0.15), in: Capsule())
    }

    // MARK: - Section 1: One-Tap Presets

    private var presetsSection: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack(spacing: 8) {
                HubSectionHeader(title: "一键限速档位")

                if hasCustomPresets {
                    Button(isManagingPresets ? "完成" : "管理") {
                        withAnimation(.snappy(duration: 0.2)) {
                            isManagingPresets.toggle()
                        }
                    }
                    .font(.caption.weight(.medium))
                    .foregroundStyle(.secondary)
                }

                Button {
                    newPresetName = ""
                    showSavePresetAlert = true
                } label: {
                    Label("存为档位", systemImage: "plus.circle.fill")
                        .font(.caption.weight(.semibold))
                }
                .foregroundStyle(accentColor)
            }

            if presets.isEmpty {
                GlassContentCard(cornerRadius: 18) {
                    HStack {
                        Text("暂无限速档位")
                            .font(.subheadline)
                            .foregroundStyle(.secondary)
                        Spacer()
                        Button("恢复默认") {
                            onUpdatePresets(SpeedLimitPreset.defaultPresets)
                        }
                        .font(.caption.weight(.semibold))
                        .buttonStyle(.glass)
                    }
                }
            } else {
                GlassEffectContainer(spacing: 8) {
                    SpeedChipFlowLayout(horizontalSpacing: 8, verticalSpacing: 8) {
                        ForEach(presets) { preset in
                            presetChipButton(for: preset)
                        }
                    }
                }
                .disabled(isApplyingLimits)

                if isManagingPresets {
                    Text("点按红色自定义档位即可删除；内置默认档位不可删除。")
                        .font(.caption2)
                        .foregroundStyle(.secondary)
                        .padding(.horizontal, 4)
                }
            }
        }
    }

    @ViewBuilder
    private func presetChipButton(for preset: SpeedLimitPreset) -> some View {
        let isBuiltIn = Self.builtInPresetIDs.contains(preset.id)
        let isActive = currentDlLimit == preset.downloadLimitBytes
            && currentUlLimit == preset.uploadLimitBytes
        let inDeleteMode = isManagingPresets && !isBuiltIn

        let chipTitle = Self.presetChipTitle(preset)
        let chipIcon = Self.presetChipIcon(preset, inDeleteMode: inDeleteMode, isActive: isActive)

        let button = Button {
            if inDeleteMode {
                deletePreset(preset)
            } else {
                focusedField = nil
                Task {
                    await applyLimits(dl: preset.downloadLimitBytes, ul: preset.uploadLimitBytes)
                }
            }
        } label: {
            GlassChip(
                title: chipTitle,
                systemImage: chipIcon,
                isSelected: inDeleteMode || isActive,
                accent: inDeleteMode ? .red : accentColor
            )
        }
        .buttonStyle(.plain)

        if !isBuiltIn {
            button.contextMenu {
                Button {
                    Task {
                        await applyLimits(dl: preset.downloadLimitBytes, ul: preset.uploadLimitBytes)
                    }
                } label: {
                    Label("应用该档位", systemImage: "checkmark.circle")
                }

                Button(role: .destructive) {
                    deletePreset(preset)
                } label: {
                    Label("删除自定义档位", systemImage: "trash")
                }
            }
        } else {
            button
        }
    }

    // MARK: - Section 2: Custom Global Limits

    private var customLimitsSection: some View {
        VStack(alignment: .leading, spacing: 8) {
            HubSectionHeader(title: "自定义全局限速")

            GlassContentCard(cornerRadius: 20) {
                VStack(alignment: .leading, spacing: 12) {
                    HStack {
                        Label("手动设置上下行限速", systemImage: "slider.horizontal.3")
                            .font(.subheadline.weight(.semibold))
                        Spacer()
                        Text("0 = 不限速")
                            .font(.caption2)
                            .foregroundStyle(.secondary)
                    }

                    HStack(spacing: 10) {
                        limitInputField(
                            title: "下载限速",
                            systemImage: "arrow.down",
                            tint: .blue,
                            text: $dlMBText,
                            field: .download
                        )

                        limitInputField(
                            title: "上传限速",
                            systemImage: "arrow.up",
                            tint: .green,
                            text: $ulMBText,
                            field: .upload
                        )
                    }

                    if let dl = parsedDlLimitBytes, let ul = parsedUlLimitBytes {
                        Text("预览：下载 \(Self.limitLabel(dl)) · 上传 \(Self.limitLabel(ul))")
                            .font(.caption2.monospacedDigit())
                            .foregroundStyle(.secondary)
                    } else {
                        Text("请输入有效的非负数字（支持小数，如 2.5）")
                            .font(.caption2)
                            .foregroundStyle(.red)
                    }

                    HStack(spacing: 10) {
                        Button {
                            guard let dl = parsedDlLimitBytes, let ul = parsedUlLimitBytes else { return }
                            focusedField = nil
                            Task {
                                await applyLimits(dl: dl, ul: ul)
                            }
                        } label: {
                            HStack(spacing: 6) {
                                if isApplyingLimits {
                                    ProgressView()
                                        .tint(.white)
                                        .controlSize(.small)
                                } else {
                                    Image(systemName: "checkmark.circle.fill")
                                }
                                Text("应用限速")
                                    .font(.subheadline.weight(.semibold))
                            }
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 3)
                        }
                        .buttonStyle(.glassProminent)
                        .disabled(isApplyingLimits || !isCustomLimitValid)

                        Button {
                            focusedField = nil
                            Task {
                                await applyLimits(dl: 0, ul: 0)
                            }
                        } label: {
                            Text("不限速")
                                .font(.subheadline.weight(.medium))
                                .padding(.horizontal, 6)
                                .padding(.vertical, 3)
                        }
                        .buttonStyle(.glass)
                        .disabled(isApplyingLimits)
                    }
                }
            }
        }
    }

    private func limitInputField(
        title: String,
        systemImage: String,
        tint: Color,
        text: Binding<String>,
        field: LimitInputField
    ) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            HStack(spacing: 4) {
                Image(systemName: systemImage)
                    .font(.caption2.weight(.bold))
                    .foregroundStyle(tint)
                Text(title)
                    .font(.caption.weight(.medium))
                    .foregroundStyle(.secondary)
            }

            HStack(spacing: 6) {
                TextField("0", text: text)
                    .keyboardType(.decimalPad)
                    .focused($focusedField, equals: field)
                    .font(.body.weight(.semibold).monospacedDigit())
                    .multilineTextAlignment(.leading)

                Text("MB/s")
                    .font(.caption.weight(.medium))
                    .foregroundStyle(.secondary)
            }
            .padding(.horizontal, 10)
            .padding(.vertical, 9)
            .background(
                RoundedRectangle(cornerRadius: 12, style: .continuous)
                    .fill(Color(.tertiarySystemFill))
            )
            .overlay(
                RoundedRectangle(cornerRadius: 12, style: .continuous)
                    .strokeBorder(
                        focusedField == field ? tint.opacity(0.75) : Color.clear,
                        lineWidth: 1.2
                    )
            )
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    // MARK: - Section 3: Alt Speed & Schedule

    private var altSpeedAndScheduleSection: some View {
        VStack(alignment: .leading, spacing: 8) {
            HubSectionHeader(title: "备用限速（龟速）与定时计划")

            GlassContentCard(cornerRadius: 20) {
                VStack(alignment: .leading, spacing: 14) {
                    Toggle(
                        isOn: Binding(
                            get: { currentAltSpeedEnabled },
                            set: { _ in
                                Task { await toggleAltSpeed() }
                            }
                        )
                    ) {
                        HStack(spacing: 10) {
                            Image(systemName: "tortoise.fill")
                                .font(.system(size: 16, weight: .semibold))
                                .foregroundStyle(.orange)
                                .frame(width: 32, height: 32)
                                .background(Color.orange.opacity(0.15), in: RoundedRectangle(cornerRadius: 9, style: .continuous))

                            VStack(alignment: .leading, spacing: 2) {
                                Text("启用备用限速（龟速）")
                                    .font(.subheadline.weight(.semibold))
                                if let prefs = effectivePreferences {
                                    Text("备用档：↓\(Self.limitLabel(prefs.altDlLimit)) · ↑\(Self.limitLabel(prefs.altUpLimit))")
                                        .font(.caption2.monospacedDigit())
                                        .foregroundStyle(.secondary)
                                } else {
                                    Text("快速切换服务端预设的低速模式")
                                        .font(.caption2)
                                        .foregroundStyle(.secondary)
                                }
                            }
                        }
                    }
                    .tint(.orange)
                    .disabled(isTogglingAltSpeed)

                    Divider().opacity(0.28)

                    if effectiveIsLoadingPrefs && effectivePreferences == nil {
                        HStack(spacing: 10) {
                            ProgressView()
                                .controlSize(.small)
                            Text("正在读取服务端定时计划…")
                                .font(.caption)
                                .foregroundStyle(.secondary)
                        }
                        .padding(.vertical, 4)
                    } else if effectivePreferences == nil {
                        VStack(alignment: .leading, spacing: 10) {
                            HStack(alignment: .top, spacing: 8) {
                                Image(systemName: "exclamationmark.triangle.fill")
                                    .font(.caption.weight(.semibold))
                                    .foregroundStyle(.orange)
                                    .padding(.top, 1)
                                VStack(alignment: .leading, spacing: 2) {
                                    Text("未能读取服务端配置")
                                        .font(.caption.weight(.semibold))
                                        .foregroundStyle(.primary)
                                    Text("为避免覆盖现有下载路径、限速或连接设置，需先读取服务端配置后才能保存定时计划。")
                                        .font(.caption2)
                                        .foregroundStyle(.secondary)
                                        .fixedSize(horizontal: false, vertical: true)
                                }
                            }

                            if onLoadPreferences != nil {
                                Button {
                                    Task { await loadPreferences() }
                                } label: {
                                    HStack(spacing: 6) {
                                        Image(systemName: "arrow.clockwise")
                                        Text("重新读取配置")
                                            .font(.caption.weight(.semibold))
                                    }
                                    .frame(maxWidth: .infinity)
                                    .padding(.vertical, 3)
                                }
                                .buttonStyle(.glass)
                            }
                        }
                        .padding(.vertical, 2)
                    } else {
                        Toggle(isOn: $scheduleEnabled.animation(.snappy(duration: 0.22))) {
                            VStack(alignment: .leading, spacing: 2) {
                                Text("定时备用限速计划")
                                    .font(.subheadline.weight(.semibold))
                                Text("在指定时间段自动切换至备用限速")
                                    .font(.caption2)
                                    .foregroundStyle(.secondary)
                            }
                        }
                        .tint(accentColor)

                        if scheduleEnabled {
                            VStack(alignment: .leading, spacing: 12) {
                                HStack(spacing: 12) {
                                    VStack(alignment: .leading, spacing: 4) {
                                        Text("开始时间")
                                            .font(.caption)
                                            .foregroundStyle(.secondary)
                                        DatePicker(
                                            "开始时间",
                                            selection: startTimeBinding,
                                            displayedComponents: .hourAndMinute
                                        )
                                        .labelsHidden()
                                        .datePickerStyle(.compact)
                                    }
                                    .frame(maxWidth: .infinity, alignment: .leading)

                                    Image(systemName: "arrow.right")
                                        .font(.caption.weight(.semibold))
                                        .foregroundStyle(.tertiary)
                                        .padding(.top, 16)

                                    VStack(alignment: .leading, spacing: 4) {
                                        Text("结束时间")
                                            .font(.caption)
                                            .foregroundStyle(.secondary)
                                        DatePicker(
                                            "结束时间",
                                            selection: endTimeBinding,
                                            displayedComponents: .hourAndMinute
                                        )
                                        .labelsHidden()
                                        .datePickerStyle(.compact)
                                    }
                                    .frame(maxWidth: .infinity, alignment: .leading)
                                }
                                .padding(10)
                                .background(
                                    RoundedRectangle(cornerRadius: 12, style: .continuous)
                                        .fill(Color(.tertiarySystemFill).opacity(0.65))
                                )

                                VStack(alignment: .leading, spacing: 8) {
                                    HStack(spacing: 8) {
                                        Text("重复周期")
                                            .font(.caption.weight(.medium))
                                            .foregroundStyle(.secondary)
                                        Spacer()
                                        quickDayPill(title: "每天", mask: 127)
                                        quickDayPill(title: "工作日", mask: 62)
                                        quickDayPill(title: "周末", mask: 65)
                                    }

                                    HStack(spacing: 6) {
                                        ForEach(Self.dayItems) { day in
                                            let isSelected = (scheduleDaysMask & day.mask) != 0
                                            Button {
                                                toggleDayMask(day.mask)
                                            } label: {
                                                Text(day.shortLabel)
                                                    .font(.caption.weight(.semibold))
                                                    .foregroundStyle(isSelected ? Color.white : Color.primary)
                                                    .frame(maxWidth: .infinity)
                                                    .frame(height: 34)
                                                    .background(
                                                        RoundedRectangle(cornerRadius: 10, style: .continuous)
                                                            .fill(isSelected ? accentColor : unselectedPillFill)
                                                    )
                                            }
                                            .buttonStyle(.plain)
                                            .accessibilityLabel(day.accessibilityLabel)
                                            .accessibilityAddTraits(isSelected ? .isSelected : [])
                                        }
                                    }

                                    if scheduleDaysMask == 0 {
                                        Text("请至少选择一个重复日期")
                                            .font(.caption2)
                                            .foregroundStyle(.red)
                                    } else if server.type == .qbittorrent && !Self.qbNativeMasks.contains(scheduleDaysMask) {
                                        Text("提示：qBittorrent 定时计划原生支持每天、工作日、周末或单个星期，保存时将按服务端规则映射。")
                                            .font(.caption2)
                                            .foregroundStyle(.secondary)
                                    }
                                }
                            }
                        }

                        Button {
                            focusedField = nil
                            Task { await saveSchedule() }
                        } label: {
                            HStack(spacing: 6) {
                                if isSavingSchedule {
                                    ProgressView()
                                        .tint(.white)
                                        .controlSize(.small)
                                } else {
                                    Image(systemName: "calendar.badge.clock")
                                }
                                Text("保存定时计划")
                                    .font(.subheadline.weight(.semibold))
                            }
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 3)
                        }
                        .buttonStyle(.glassProminent)
                        .disabled(isSavingSchedule || effectivePreferences == nil || (scheduleEnabled && scheduleDaysMask == 0))
                    }
                }
            }
        }
    }

    private var unselectedPillFill: Color {
        if reduceTransparency {
            return Color(.tertiarySystemFill)
        }
        return colorScheme == .dark ? Color.white.opacity(0.1) : Color.black.opacity(0.06)
    }

    private func quickDayPill(title: String, mask: Int) -> some View {
        let isSelected = scheduleDaysMask == mask
        return Button {
            scheduleDaysMask = mask
        } label: {
            Text(title)
                .font(.caption2.weight(.semibold))
                .foregroundStyle(isSelected ? Color.white : Color.primary)
                .padding(.horizontal, 10)
                .padding(.vertical, 5)
                .background(
                    Capsule()
                        .fill(isSelected ? accentColor : unselectedPillFill)
                )
        }
        .buttonStyle(.plain)
    }

    // MARK: - Actions

    private func applyLimits(dl: Int64, ul: Int64) async {
        guard !isApplyingLimits else { return }
        isApplyingLimits = true
        defer { isApplyingLimits = false }
        await onApplyLimits(dl, ul)
        optimisticDlLimit = dl
        optimisticUlLimit = ul
        dlMBText = Self.formatBytesToMegabytesInput(dl)
        ulMBText = Self.formatBytesToMegabytesInput(ul)
    }

    private func toggleAltSpeed() async {
        guard !isTogglingAltSpeed else { return }
        isTogglingAltSpeed = true
        defer { isTogglingAltSpeed = false }
        let nextValue = !currentAltSpeedEnabled
        await onToggleAltSpeed()
        optimisticAltSpeed = nextValue
    }

    private func loadPreferences() async {
        guard let onLoadPreferences, !isFetchingPreferencesLocally else { return }
        isFetchingPreferencesLocally = true
        defer { isFetchingPreferencesLocally = false }
        let loaded = await onLoadPreferences()
        if let loaded {
            fetchedPreferences = loaded
            if !hasSyncedScheduleFromPrefs {
                syncSchedule(from: loaded)
            }
        }
    }

    private func saveSchedule() async {
        guard !isSavingSchedule, var updated = effectivePreferences else { return }
        isSavingSchedule = true
        defer { isSavingSchedule = false }
        updated.schedulerEnabled = scheduleEnabled
        updated.scheduleFromHour = scheduleFromHour
        updated.scheduleFromMinute = scheduleFromMinute
        updated.scheduleToHour = scheduleToHour
        updated.scheduleToMinute = scheduleToMinute
        updated.scheduleDaysMask = scheduleDaysMask
        await onSaveSchedule(updated)
        fetchedPreferences = updated
    }

    private func syncSchedule(from prefs: ServerPreferences) {
        scheduleEnabled = prefs.schedulerEnabled
        scheduleFromHour = max(0, min(23, prefs.scheduleFromHour))
        scheduleFromMinute = max(0, min(59, prefs.scheduleFromMinute))
        scheduleToHour = max(0, min(23, prefs.scheduleToHour))
        scheduleToMinute = max(0, min(59, prefs.scheduleToMinute))
        scheduleDaysMask = prefs.scheduleDaysMask == 0 ? 127 : (prefs.scheduleDaysMask & 127)
        hasSyncedScheduleFromPrefs = true
    }

    private func toggleDayMask(_ bit: Int) {
        if (scheduleDaysMask & bit) != 0 {
            scheduleDaysMask &= ~bit
        } else {
            scheduleDaysMask |= bit
        }
    }

    private func saveCurrentAsPreset() {
        let dl = max(0, parsedDlLimitBytes ?? currentDlLimit)
        let ul = max(0, parsedUlLimitBytes ?? currentUlLimit)
        let trimmed = newPresetName.trimmingCharacters(in: .whitespacesAndNewlines)
        let resolvedName: String
        if !trimmed.isEmpty {
            resolvedName = trimmed
        } else if dl == 0 && ul == 0 {
            resolvedName = "不限速"
        } else {
            var parts: [String] = []
            if dl > 0 { parts.append("↓\(Self.compactRate(dl))") }
            if ul > 0 { parts.append("↑\(Self.compactRate(ul))") }
            let summary = parts.joined(separator: " ")
            resolvedName = summary.isEmpty ? "自定义限速" : summary
        }
        let preset = SpeedLimitPreset(
            id: "custom_\(UUID().uuidString.lowercased())",
            name: resolvedName,
            downloadLimitBytes: dl,
            uploadLimitBytes: ul
        )
        var next = presets
        next.append(preset)
        onUpdatePresets(next)
        newPresetName = ""
    }

    private func deletePreset(_ preset: SpeedLimitPreset) {
        let next = presets.filter { $0.id != preset.id }
        onUpdatePresets(next)
        if !next.contains(where: { !Self.builtInPresetIDs.contains($0.id) }) {
            isManagingPresets = false
        }
    }

    // MARK: - Formatting Helpers

    private static func limitLabel(_ bytesPerSec: Int64) -> String {
        bytesPerSec <= 0 ? "不限速" : Formatters.speed(bytesPerSec)
    }

    private static func compactRate(_ bytesPerSec: Int64) -> String {
        if bytesPerSec <= 0 { return "不限" }
        let mb = Double(bytesPerSec) / bytesPerMegabyte
        if mb >= 1.0 {
            if abs(mb - mb.rounded()) < 0.05 {
                return "\(Int(mb.rounded()))M"
            }
            return String(format: "%.1fM", mb)
        }
        let kb = Double(bytesPerSec) / 1024.0
        return "\(Int(kb.rounded()))K"
    }

    private static func presetChipIcon(_ preset: SpeedLimitPreset, inDeleteMode: Bool, isActive: Bool) -> String {
        if inDeleteMode { return "xmark.circle.fill" }
        if isActive { return "checkmark.circle.fill" }
        if preset.downloadLimitBytes == 0 && preset.uploadLimitBytes == 0 { return "bolt.fill" }
        return "speedometer"
    }

    private static func presetChipTitle(_ preset: SpeedLimitPreset) -> String {
        let dl = preset.downloadLimitBytes
        let ul = preset.uploadLimitBytes
        if dl <= 0 && ul <= 0 {
            return preset.name
        }
        var parts: [String] = []
        if dl > 0 { parts.append("↓\(compactRate(dl))") }
        if ul > 0 { parts.append("↑\(compactRate(ul))") }
        return "\(preset.name) · \(parts.joined(separator: " "))"
    }

    private static func formatBytesToMegabytesInput(_ bytesPerSec: Int64) -> String {
        guard bytesPerSec > 0 else { return "0" }
        let mb = Double(bytesPerSec) / bytesPerMegabyte
        if abs(mb - mb.rounded()) < 0.005 {
            return String(format: "%.0f", mb)
        }
        let formatted = String(format: "%.2f", mb)
        var trimmed = formatted
        while trimmed.contains(".") && (trimmed.hasSuffix("0") || trimmed.hasSuffix(".")) {
            trimmed.removeLast()
        }
        return trimmed.isEmpty ? "0" : trimmed
    }

    private static func parseMegabytesToBytes(_ raw: String) -> Int64? {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        if trimmed.isEmpty { return 0 }
        let normalized = trimmed.replacingOccurrences(of: ",", with: ".")
        guard let value = Double(normalized), value.isFinite, value >= 0 else {
            return nil
        }
        if value == 0 { return 0 }
        let bytes = value * bytesPerMegabyte
        guard bytes <= Double(Int64.max / 2) else { return nil }
        return Int64(bytes.rounded())
    }

    private static func dateFrom(hour: Int, minute: Int) -> Date {
        let clampedHour = max(0, min(23, hour))
        let clampedMinute = max(0, min(59, minute))
        return Calendar.current.date(
            bySettingHour: clampedHour,
            minute: clampedMinute,
            second: 0,
            of: Date()
        ) ?? Date()
    }
}

private struct SpeedChipFlowLayout: Layout, Sendable {
    let horizontalSpacing: CGFloat
    let verticalSpacing: CGFloat

    init(horizontalSpacing: CGFloat = 8, verticalSpacing: CGFloat = 8) {
        self.horizontalSpacing = horizontalSpacing
        self.verticalSpacing = verticalSpacing
    }

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        let maxWidth = proposal.width ?? .infinity
        let childProposal = ProposedViewSize(width: proposal.width, height: nil)
        var currentX: CGFloat = 0
        var currentY: CGFloat = 0
        var lineHeight: CGFloat = 0
        var maxLineWidth: CGFloat = 0

        for subview in subviews {
            let size = subview.sizeThatFits(childProposal)
            if currentX > 0 && currentX + size.width > maxWidth {
                maxLineWidth = max(maxLineWidth, currentX - horizontalSpacing)
                currentX = 0
                currentY += lineHeight + verticalSpacing
                lineHeight = 0
            }
            currentX += size.width + horizontalSpacing
            lineHeight = max(lineHeight, size.height)
        }

        if currentX > 0 {
            maxLineWidth = max(maxLineWidth, currentX - horizontalSpacing)
        }
        let totalHeight = subviews.isEmpty ? 0 : currentY + lineHeight
        let resolvedWidth = proposal.width ?? maxLineWidth
        return CGSize(width: resolvedWidth, height: totalHeight)
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        let childProposal = ProposedViewSize(width: bounds.width, height: nil)
        var currentX = bounds.minX
        var currentY = bounds.minY
        var lineHeight: CGFloat = 0

        for subview in subviews {
            let size = subview.sizeThatFits(childProposal)
            if currentX > bounds.minX && currentX + size.width > bounds.maxX {
                currentX = bounds.minX
                currentY += lineHeight + verticalSpacing
                lineHeight = 0
            }
            subview.place(
                at: CGPoint(x: currentX, y: currentY),
                anchor: .topLeading,
                proposal: ProposedViewSize(width: min(size.width, bounds.width), height: size.height)
            )
            currentX += size.width + horizontalSpacing
            lineHeight = max(lineHeight, size.height)
        }
    }
}

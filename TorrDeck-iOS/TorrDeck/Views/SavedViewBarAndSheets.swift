import SwiftUI

// MARK: - Saved View Summary Helper

enum SavedFilterPresetSummary {
    static func tags(for preset: SavedFilterPreset) -> [String] {
        var result: [String] = []

        if let statusKey = preset.statusKey, !statusKey.isEmpty {
            let label = StatusTabKey(rawValue: statusKey)?.displayName ?? statusKey
            if statusKey != StatusTabKey.all.rawValue {
                result.append("状态：\(label)")
            }
        }
        if let category = preset.category, !category.isEmpty {
            result.append("分类：\(category)")
        }
        if let tag = preset.tag, !tag.isEmpty {
            result.append("标签：\(tag)")
        }
        if let tracker = preset.trackerDomain, !tracker.isEmpty {
            result.append("站点：\(tracker)")
        }
        if let sortField = preset.sortField, !sortField.isEmpty {
            let fieldLabel = TorrentSortField(rawValue: sortField)?.displayName ?? sortField
            let dir = (preset.sortAscending ?? false) ? "↑" : "↓"
            result.append("排序：\(fieldLabel)\(dir)")
        }

        result.append(contentsOf: tags(for: preset.toNumericCriteria()))
        return result
    }

    static func tags(for criteria: NumericFilterCriteria) -> [String] {
        var result: [String] = []

        if let minR = criteria.minRatio, let maxR = criteria.maxRatio {
            result.append("分享率 \(formatRatio(minR))~\(formatRatio(maxR))")
        } else if let minR = criteria.minRatio {
            result.append("分享率 ≥ \(formatRatio(minR))")
        } else if let maxR = criteria.maxRatio {
            result.append("分享率 < \(formatRatio(maxR))")
        }

        if let minB = criteria.minSizeBytes, let maxB = criteria.maxSizeBytes {
            result.append("体积 \(Formatters.bytes(minB))~\(Formatters.bytes(maxB))")
        } else if let minB = criteria.minSizeBytes {
            result.append("体积 ≥ \(Formatters.bytes(minB))")
        } else if let maxB = criteria.maxSizeBytes {
            result.append("体积 ≤ \(Formatters.bytes(maxB))")
        }

        if let days = criteria.inactiveDaysMin, days > 0 {
            result.append("零活跃 ≥ \(days)天")
        }

        if let maxSeeders = criteria.maxSeeders, maxSeeders >= 0 {
            result.append("做种人数 ≤ \(maxSeeders)")
        }

        switch criteria.hrFilterMode {
        case .all:
            break
        case .atRisk:
            result.append("H&R 未达标")
        case .satisfied:
            result.append("H&R 已达标")
        }

        return result
    }

    private static func formatRatio(_ value: Double) -> String {
        if value.truncatingRemainder(dividingBy: 1) == 0 {
            return String(format: "%.0f", value)
        }
        return String(format: "%.2g", value)
    }
}

// MARK: - SavedViewChipBar

/// 种子列表顶部的快捷保存视图胶囊栏（内置 PT 视图 + 用户自定义视图 + 存视图 / 管理入口）
struct SavedViewChipBar: View {
    let savedPresets: [SavedFilterPreset]
    let activePresetId: String?
    var accentColor: Color = .accentColor
    let onSelectPreset: (SavedFilterPreset) -> Void
    let onClearPreset: () -> Void
    let onRequestSaveCurrent: () -> Void
    let onOpenManageSheet: () -> Void

    @Namespace private var chipNamespace

    var body: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            GlassEffectContainer(spacing: 8) {
                HStack(spacing: 8) {
                    ForEach(SavedViewEngine.builtInViews, id: \.id) { item in
                        let isActive = activePresetId == item.id || activePresetId == item.preset.id
                        Button {
                            if isActive {
                                onClearPreset()
                            } else {
                                onSelectPreset(item.preset)
                            }
                        } label: {
                            GlassChip(
                                title: item.name,
                                systemImage: builtInIcon(for: item.id),
                                isSelected: isActive,
                                accent: accentColor
                            )
                            .glassEffectID("saved_view_builtin_\(item.id)", in: chipNamespace)
                        }
                        .buttonStyle(.plain)
                        .accessibilityLabel(item.name)
                        .accessibilityHint(isActive ? "再次点击清除当前视图筛选" : item.subtitle)
                    }

                    ForEach(savedPresets, id: \.id) { preset in
                        let isActive = activePresetId == preset.id
                        Button {
                            if isActive {
                                onClearPreset()
                            } else {
                                onSelectPreset(preset)
                            }
                        } label: {
                            GlassChip(
                                title: preset.name,
                                systemImage: "bookmark.fill",
                                isSelected: isActive,
                                accent: accentColor
                            )
                            .glassEffectID("saved_view_custom_\(preset.id)", in: chipNamespace)
                        }
                        .buttonStyle(.plain)
                        .accessibilityHint(isActive ? "再次点击清除当前视图筛选" : "应用自定义视图")
                    }

                    Button {
                        onRequestSaveCurrent()
                    } label: {
                        GlassChip(
                            title: "存视图",
                            systemImage: "plus",
                            isSelected: false,
                            accent: accentColor
                        )
                        .glassEffectID("saved_view_add", in: chipNamespace)
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel("保存当前筛选为视图")

                    if !savedPresets.isEmpty {
                        Button {
                            onOpenManageSheet()
                        } label: {
                            GlassChip(
                                title: "管理",
                                systemImage: "slider.horizontal.3",
                                isSelected: false,
                                accent: accentColor
                            )
                            .glassEffectID("saved_view_manage", in: chipNamespace)
                        }
                        .buttonStyle(.plain)
                        .accessibilityLabel("管理已保存视图")
                    }
                }
            }
            .padding(.vertical, 2)
        }
    }

    private func builtInIcon(for id: String) -> String {
        switch id {
        case "builtin_hr_risk":
            return "shield.lefthalf.filled"
        case "builtin_stale_30d":
            return "clock.badge.exclamationmark"
        case "builtin_low_ratio":
            return "chart.line.downtrend.xyaxis"
        case "builtin_large_50g":
            return "externaldrive.fill"
        case "builtin_rare_seeds":
            return "leaf.fill"
        default:
            return "sparkles"
        }
    }
}

// MARK: - NumericFilterEditorSection

/// 可直接嵌入 `TorrentFilterSheet` 表单的 PT 数值与保种条件编辑区
struct NumericFilterEditorSection: View {
    @Binding var criteria: NumericFilterCriteria
    let hasHRRules: Bool
    var accentColor: Color = .accentColor

    @State private var minRatioText: String = ""
    @State private var maxRatioText: String = ""
    @State private var minSizeGBText: String = ""
    @State private var maxSizeGBText: String = ""
    @State private var inactiveDaysText: String = ""
    @State private var maxSeedersText: String = ""

    private static let bytesPerGiB: Int64 = 1_073_741_824

    var body: some View {
        Section {
            ratioEditorBlock
            sizeEditorBlock
            inactiveDaysEditorBlock
            maxSeedersEditorBlock
            hrFilterBlock
        } header: {
            HStack {
                Text("PT 数值与保种筛选")
                Spacer()
                if !criteria.isEmpty {
                    Button("清空数值") {
                        criteria = NumericFilterCriteria()
                        syncTextFields(from: criteria, force: true)
                    }
                    .font(.caption.weight(.medium))
                    .textCase(nil)
                }
            }
        }
        .onAppear {
            syncTextFields(from: criteria, force: true)
        }
        .onChange(of: criteria) { _, newValue in
            syncTextFields(from: newValue, force: false)
        }
    }

    // MARK: 1. 分享率范围

    private var ratioEditorBlock: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text("分享率范围")
                .font(.subheadline.weight(.medium))

            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 6) {
                    quickPill(
                        title: "< 0.5",
                        isSelected: criteria.minRatio == nil && isApproxEqual(criteria.maxRatio, 0.5)
                    ) {
                        toggleRatioPreset(min: nil, max: 0.5)
                    }

                    quickPill(
                        title: "< 1.0",
                        isSelected: criteria.minRatio == nil && isApproxEqual(criteria.maxRatio, 1.0)
                    ) {
                        toggleRatioPreset(min: nil, max: 1.0)
                    }

                    quickPill(
                        title: "≥ 1.0",
                        isSelected: isApproxEqual(criteria.minRatio, 1.0) && criteria.maxRatio == nil
                    ) {
                        toggleRatioPreset(min: 1.0, max: nil)
                    }

                    quickPill(
                        title: "不限",
                        isSelected: criteria.minRatio == nil && criteria.maxRatio == nil
                    ) {
                        criteria.minRatio = nil
                        criteria.maxRatio = nil
                        minRatioText = ""
                        maxRatioText = ""
                    }
                }
                .padding(.vertical, 1)
            }

            HStack(spacing: 8) {
                TextField("最小分享率", text: $minRatioText)
                    .keyboardType(.decimalPad)
                    .textFieldStyle(.roundedBorder)
                    .onChange(of: minRatioText) { _, newText in
                        criteria.minRatio = parseNonNegativeDouble(newText)
                    }

                Text("~")
                    .foregroundStyle(.secondary)

                TextField("最大分享率", text: $maxRatioText)
                    .keyboardType(.decimalPad)
                    .textFieldStyle(.roundedBorder)
                    .onChange(of: maxRatioText) { _, newText in
                        criteria.maxRatio = parseNonNegativeDouble(newText)
                    }
            }
            .font(.subheadline.monospacedDigit())
        }
        .padding(.vertical, 2)
    }

    // MARK: 2. 体积筛选

    private var sizeEditorBlock: some View {
        let g10 = 10 * Self.bytesPerGiB
        let g50 = 50 * Self.bytesPerGiB
        let g100 = 100 * Self.bytesPerGiB

        return VStack(alignment: .leading, spacing: 8) {
            Text("体积筛选 (GB)")
                .font(.subheadline.weight(.medium))

            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 6) {
                    quickPill(
                        title: "≥ 10G",
                        isSelected: criteria.minSizeBytes == g10 && criteria.maxSizeBytes == nil
                    ) {
                        toggleMinSizePreset(g10)
                    }

                    quickPill(
                        title: "≥ 50G",
                        isSelected: criteria.minSizeBytes == g50 && criteria.maxSizeBytes == nil
                    ) {
                        toggleMinSizePreset(g50)
                    }

                    quickPill(
                        title: "≥ 100G",
                        isSelected: criteria.minSizeBytes == g100 && criteria.maxSizeBytes == nil
                    ) {
                        toggleMinSizePreset(g100)
                    }

                    quickPill(
                        title: "不限",
                        isSelected: criteria.minSizeBytes == nil && criteria.maxSizeBytes == nil
                    ) {
                        criteria.minSizeBytes = nil
                        criteria.maxSizeBytes = nil
                        minSizeGBText = ""
                        maxSizeGBText = ""
                    }
                }
                .padding(.vertical, 1)
            }

            HStack(spacing: 8) {
                TextField("最小 GB", text: $minSizeGBText)
                    .keyboardType(.decimalPad)
                    .textFieldStyle(.roundedBorder)
                    .onChange(of: minSizeGBText) { _, newText in
                        if let gb = parsePositiveDouble(newText) {
                            criteria.minSizeBytes = Int64((gb * Double(Self.bytesPerGiB)).rounded())
                        } else if newText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || parseNonNegativeDouble(newText) == 0 {
                            criteria.minSizeBytes = nil
                        }
                    }

                Text("~")
                    .foregroundStyle(.secondary)

                TextField("最大 GB", text: $maxSizeGBText)
                    .keyboardType(.decimalPad)
                    .textFieldStyle(.roundedBorder)
                    .onChange(of: maxSizeGBText) { _, newText in
                        if let gb = parsePositiveDouble(newText) {
                            criteria.maxSizeBytes = Int64((gb * Double(Self.bytesPerGiB)).rounded())
                        } else if newText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || parseNonNegativeDouble(newText) == 0 {
                            criteria.maxSizeBytes = nil
                        }
                    }
            }
            .font(.subheadline.monospacedDigit())
        }
        .padding(.vertical, 2)
    }

    // MARK: 3. 零活跃天数

    private var inactiveDaysEditorBlock: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text("零活跃天数")
                .font(.subheadline.weight(.medium))

            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 6) {
                    ForEach([7, 30, 90], id: \.self) { days in
                        quickPill(
                            title: "≥ \(days)天",
                            isSelected: criteria.inactiveDaysMin == days
                        ) {
                            if criteria.inactiveDaysMin == days {
                                criteria.inactiveDaysMin = nil
                                inactiveDaysText = ""
                            } else {
                                criteria.inactiveDaysMin = days
                                inactiveDaysText = "\(days)"
                            }
                        }
                    }

                    quickPill(
                        title: "不限",
                        isSelected: criteria.inactiveDaysMin == nil
                    ) {
                        criteria.inactiveDaysMin = nil
                        inactiveDaysText = ""
                    }
                }
                .padding(.vertical, 1)
            }

            HStack(spacing: 8) {
                Text("至少零活跃")
                    .font(.caption)
                    .foregroundStyle(.secondary)
                TextField("天数", text: $inactiveDaysText)
                    .keyboardType(.numberPad)
                    .textFieldStyle(.roundedBorder)
                    .frame(maxWidth: 110)
                    .font(.subheadline.monospacedDigit())
                    .onChange(of: inactiveDaysText) { _, newText in
                        let trimmed = newText.trimmingCharacters(in: .whitespacesAndNewlines)
                        if trimmed.isEmpty {
                            criteria.inactiveDaysMin = nil
                        } else if let value = Int(trimmed) {
                            criteria.inactiveDaysMin = value > 0 ? value : nil
                        }
                    }
                Text("天")
                    .font(.caption)
                    .foregroundStyle(.secondary)
                Spacer(minLength: 0)
            }
        }
        .padding(.vertical, 2)
    }

    // MARK: 4. 做种人数上限

    private var maxSeedersEditorBlock: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text("做种人数上限")
                .font(.subheadline.weight(.medium))

            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 6) {
                    ForEach([3, 5], id: \.self) { count in
                        quickPill(
                            title: "≤ \(count)",
                            isSelected: criteria.maxSeeders == count
                        ) {
                            if criteria.maxSeeders == count {
                                criteria.maxSeeders = nil
                                maxSeedersText = ""
                            } else {
                                criteria.maxSeeders = count
                                maxSeedersText = "\(count)"
                            }
                        }
                    }

                    quickPill(
                        title: "不限",
                        isSelected: criteria.maxSeeders == nil
                    ) {
                        criteria.maxSeeders = nil
                        maxSeedersText = ""
                    }
                }
                .padding(.vertical, 1)
            }

            HStack(spacing: 8) {
                Text("最多做种")
                    .font(.caption)
                    .foregroundStyle(.secondary)
                TextField("人数", text: $maxSeedersText)
                    .keyboardType(.numberPad)
                    .textFieldStyle(.roundedBorder)
                    .frame(maxWidth: 110)
                    .font(.subheadline.monospacedDigit())
                    .onChange(of: maxSeedersText) { _, newText in
                        let trimmed = newText.trimmingCharacters(in: .whitespacesAndNewlines)
                        if trimmed.isEmpty {
                            criteria.maxSeeders = nil
                        } else if let value = Int(trimmed), value >= 0 {
                            criteria.maxSeeders = value
                        }
                    }
                Text("人")
                    .font(.caption)
                    .foregroundStyle(.secondary)
                Spacer(minLength: 0)
            }

            Text("Transmission 无全网做种人数统计，启用此项时将不匹配 TR 种子")
                .font(.caption2)
                .foregroundStyle(.secondary)
        }
        .padding(.vertical, 2)
    }

    // MARK: 5. H&R 状态

    private var hrFilterBlock: some View {
        VStack(alignment: .leading, spacing: 8) {
            Text("H&R 状态")
                .font(.subheadline.weight(.medium))

            Picker("H&R 状态", selection: $criteria.hrFilterMode) {
                Text("全部").tag(HRFilterMode.all)
                Text("未达标").tag(HRFilterMode.atRisk)
                Text("已达标").tag(HRFilterMode.satisfied)
            }
            .pickerStyle(.segmented)

            if !hasHRRules {
                Text("当前尚未配置 H&R 站点规则，可在「工具 → H&R 保种卫士」中添加")
                    .font(.caption2)
                    .foregroundStyle(.orange)
            }
        }
        .padding(.vertical, 2)
    }

    // MARK: Private Helpers

    private func quickPill(title: String, isSelected: Bool, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Text(title)
                .font(.caption.weight(.medium).monospacedDigit())
                .lineLimit(1)
                .padding(.horizontal, 11)
                .padding(.vertical, 6)
                .foregroundStyle(isSelected ? Color.white : Color.primary)
                .background(
                    isSelected ? accentColor : Color(.tertiarySystemFill),
                    in: Capsule()
                )
        }
        .buttonStyle(.plain)
    }

    private func toggleRatioPreset(min: Double?, max: Double?) {
        let matches = isApproxEqual(criteria.minRatio, min) && isApproxEqual(criteria.maxRatio, max)
        if matches {
            criteria.minRatio = nil
            criteria.maxRatio = nil
        } else {
            criteria.minRatio = min
            criteria.maxRatio = max
        }
        minRatioText = formatEditableDouble(criteria.minRatio)
        maxRatioText = formatEditableDouble(criteria.maxRatio)
    }

    private func toggleMinSizePreset(_ bytes: Int64) {
        if criteria.minSizeBytes == bytes && criteria.maxSizeBytes == nil {
            criteria.minSizeBytes = nil
        } else {
            criteria.minSizeBytes = bytes
            criteria.maxSizeBytes = nil
        }
        minSizeGBText = formatEditableGB(criteria.minSizeBytes)
        maxSizeGBText = formatEditableGB(criteria.maxSizeBytes)
    }

    private func syncTextFields(from value: NumericFilterCriteria, force: Bool) {
        if force || !isApproxEqual(parseNonNegativeDouble(minRatioText), value.minRatio) {
            minRatioText = formatEditableDouble(value.minRatio)
        }
        if force || !isApproxEqual(parseNonNegativeDouble(maxRatioText), value.maxRatio) {
            maxRatioText = formatEditableDouble(value.maxRatio)
        }
        let parsedMinBytes = parsePositiveDouble(minSizeGBText).map { Int64(($0 * Double(Self.bytesPerGiB)).rounded()) }
        if force || parsedMinBytes != value.minSizeBytes {
            minSizeGBText = formatEditableGB(value.minSizeBytes)
        }
        let parsedMaxBytes = parsePositiveDouble(maxSizeGBText).map { Int64(($0 * Double(Self.bytesPerGiB)).rounded()) }
        if force || parsedMaxBytes != value.maxSizeBytes {
            maxSizeGBText = formatEditableGB(value.maxSizeBytes)
        }
        let parsedDays: Int? = {
            guard let v = Int(inactiveDaysText.trimmingCharacters(in: .whitespacesAndNewlines)), v > 0 else { return nil }
            return v
        }()
        if force || parsedDays != value.inactiveDaysMin {
            inactiveDaysText = value.inactiveDaysMin.map(String.init) ?? ""
        }
        let parsedSeeders = Int(maxSeedersText.trimmingCharacters(in: .whitespacesAndNewlines))
        if force || parsedSeeders != value.maxSeeders {
            maxSeedersText = value.maxSeeders.map(String.init) ?? ""
        }
    }

    private func parseNonNegativeDouble(_ text: String) -> Double? {
        let normalized = text
            .trimmingCharacters(in: .whitespacesAndNewlines)
            .replacingOccurrences(of: ",", with: ".")
        guard !normalized.isEmpty, let value = Double(normalized), value >= 0 else { return nil }
        return value
    }

    private func parsePositiveDouble(_ text: String) -> Double? {
        guard let value = parseNonNegativeDouble(text), value > 0 else { return nil }
        return value
    }

    private func isApproxEqual(_ lhs: Double?, _ rhs: Double?) -> Bool {
        switch (lhs, rhs) {
        case (nil, nil):
            return true
        case let (a?, b?):
            return abs(a - b) < 0.0001
        default:
            return false
        }
    }

    private func formatEditableDouble(_ value: Double?) -> String {
        guard let value else { return "" }
        if value.truncatingRemainder(dividingBy: 1) == 0 {
            return String(format: "%.0f", value)
        }
        return String(format: "%.2g", value)
    }

    private func formatEditableGB(_ bytes: Int64?) -> String {
        guard let bytes, bytes > 0 else { return "" }
        let gb = Double(bytes) / Double(Self.bytesPerGiB)
        if abs(gb - gb.rounded()) < 0.001 {
            return String(Int64(gb.rounded()))
        }
        return String(format: "%.1f", gb)
    }
}

// MARK: - SaveFilterPresetSheet

/// 命名并保存当前筛选条件为自定义视图的弹窗 Sheet
struct SaveFilterPresetSheet: View {
    var defaultName: String = ""
    var summaryTags: [String] = []
    let onSave: (String) -> Void
    var onCancel: (() -> Void)? = nil

    @Environment(\.dismiss) private var dismiss
    @State private var name: String = ""
    @FocusState private var isNameFocused: Bool

    private var trimmedName: String {
        name.trimmingCharacters(in: .whitespacesAndNewlines)
    }

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    TextField("例如：待清理冷门大种", text: $name)
                        .focused($isNameFocused)
                        .submitLabel(.done)
                        .onSubmit {
                            if !trimmedName.isEmpty {
                                onSave(trimmedName)
                                dismiss()
                            }
                        }
                } header: {
                    Text("视图名称")
                } footer: {
                    Text("保存后将出现在种子列表顶部的快捷视图栏，点击即可一键切换")
                }

                if !summaryTags.isEmpty {
                    Section("当前包含的筛选条件") {
                        SavedPresetTagWrapView(tags: summaryTags, tint: .accentColor)
                            .padding(.vertical, 4)
                    }
                }
            }
            .navigationTitle("保存为视图")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("取消") {
                        onCancel?()
                        dismiss()
                    }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("保存") {
                        guard !trimmedName.isEmpty else { return }
                        onSave(trimmedName)
                        dismiss()
                    }
                    .disabled(trimmedName.isEmpty)
                }
            }
            .onAppear {
                if name.isEmpty && !defaultName.isEmpty {
                    name = defaultName
                }
                isNameFocused = true
            }
        }
    }
}

// MARK: - ManageSavedPresetsSheet

/// 管理自定义保存视图列表（摘要标签、应用、删除）
struct ManageSavedPresetsSheet: View {
    let presets: [SavedFilterPreset]
    var activePresetId: String? = nil
    var accentColor: Color = .accentColor
    let onApply: (SavedFilterPreset) -> Void
    let onDelete: (SavedFilterPreset) -> Void
    var onDismiss: (() -> Void)? = nil

    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            Group {
                if presets.isEmpty {
                    ContentUnavailableView(
                        "暂无自定义视图",
                        systemImage: "bookmark.slash",
                        description: Text("在种子列表设置好筛选条件后，点击“+ 存视图”即可保存常用保种视图")
                    )
                } else {
                    ScrollView {
                        LazyVStack(spacing: 12) {
                            ForEach(presets, id: \.id) { preset in
                                presetCard(preset)
                            }
                        }
                        .padding(.horizontal, 16)
                        .padding(.vertical, 12)
                    }
                }
            }
            .background(Color(.systemGroupedBackground))
            .navigationTitle("管理自定义视图")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("完成") {
                        onDismiss?()
                        dismiss()
                    }
                }
            }
        }
    }

    private func presetCard(_ preset: SavedFilterPreset) -> some View {
        let isActive = activePresetId == preset.id
        let tags = SavedFilterPresetSummary.tags(for: preset)

        return GlassContentCard(cornerRadius: 18, isSelected: isActive, padding: 14) {
            VStack(alignment: .leading, spacing: 10) {
                HStack(alignment: .center, spacing: 8) {
                    Image(systemName: "bookmark.fill")
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(isActive ? accentColor : Color.secondary)

                    Text(preset.name)
                        .font(.headline)
                        .lineLimit(1)

                    if isActive {
                        Text("使用中")
                            .font(.caption2.weight(.semibold))
                            .foregroundStyle(accentColor)
                            .padding(.horizontal, 7)
                            .padding(.vertical, 2)
                            .background(accentColor.opacity(0.14), in: Capsule())
                    }

                    Spacer(minLength: 4)
                }

                if tags.isEmpty {
                    Text("默认全部视图（无额外限制）")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                } else {
                    SavedPresetTagWrapView(tags: tags, tint: accentColor)
                }

                HStack(spacing: 10) {
                    Button {
                        onApply(preset)
                        dismiss()
                    } label: {
                        Label(isActive ? "重新应用" : "应用视图", systemImage: "checkmark.circle")
                            .font(.caption.weight(.semibold))
                            .frame(maxWidth: .infinity)
                    }
                    .buttonStyle(.borderedProminent)
                    .buttonBorderShape(.capsule)
                    .tint(accentColor)
                    .controlSize(.small)

                    Button(role: .destructive) {
                        onDelete(preset)
                    } label: {
                        Label("删除", systemImage: "trash")
                            .font(.caption.weight(.semibold))
                    }
                    .buttonStyle(.bordered)
                    .buttonBorderShape(.capsule)
                    .tint(.red)
                    .controlSize(.small)
                }
            }
        }
    }
}

// MARK: - Internal Wrapping Tag Layout

private struct SavedPresetTagWrapView: View {
    let tags: [String]
    let tint: Color

    var body: some View {
        SavedPresetFlowLayout(horizontalSpacing: 6, verticalSpacing: 6) {
            ForEach(Array(tags.enumerated()), id: \.offset) { _, tag in
                Text(tag)
                    .font(.caption2.weight(.medium).monospacedDigit())
                    .foregroundStyle(.primary)
                    .padding(.horizontal, 8)
                    .padding(.vertical, 4)
                    .background(tint.opacity(0.12), in: Capsule())
                    .lineLimit(1)
            }
        }
    }
}

private struct SavedPresetFlowLayout: Layout {
    var horizontalSpacing: CGFloat = 6
    var verticalSpacing: CGFloat = 6

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        let maxWidth = proposal.width ?? .infinity
        var currentX: CGFloat = 0
        var currentY: CGFloat = 0
        var rowHeight: CGFloat = 0
        var usedWidth: CGFloat = 0

        for subview in subviews {
            let size = subview.sizeThatFits(.unspecified)
            if currentX > 0 && currentX + size.width > maxWidth {
                currentX = 0
                currentY += rowHeight + verticalSpacing
                rowHeight = 0
            }
            usedWidth = max(usedWidth, min(currentX + size.width, maxWidth))
            currentX += size.width + horizontalSpacing
            rowHeight = max(rowHeight, size.height)
        }

        return CGSize(
            width: proposal.width ?? usedWidth,
            height: subviews.isEmpty ? 0 : currentY + rowHeight
        )
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        var currentX = bounds.minX
        var currentY = bounds.minY
        var rowHeight: CGFloat = 0

        for subview in subviews {
            let size = subview.sizeThatFits(.unspecified)
            if currentX > bounds.minX && currentX + size.width > bounds.maxX {
                currentX = bounds.minX
                currentY += rowHeight + verticalSpacing
                rowHeight = 0
            }
            subview.place(
                at: CGPoint(x: currentX, y: currentY),
                proposal: ProposedViewSize(width: min(size.width, bounds.width), height: size.height)
            )
            currentX += size.width + horizontalSpacing
            rowHeight = max(rowHeight, size.height)
        }
    }
}

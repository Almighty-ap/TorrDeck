import SwiftUI

// MARK: - Add Preset Summary Helper

enum AddTorrentPresetSummary {
    static func tags(for preset: AddTorrentPreset) -> [String] {
        var result: [String] = []

        if !preset.savePath.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            result.append("路径：\(SmartPathDisplayHelper.shortLabel(for: preset.savePath))")
        }
        if !preset.category.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            result.append("分类：\(preset.category)")
        }
        if !preset.tags.isEmpty {
            let preview = preset.tags.prefix(2).joined(separator: ", ")
            let suffix = preset.tags.count > 2 ? " +\(preset.tags.count - 2)" : ""
            result.append("标签：\(preview)\(suffix)")
        }
        if let autoTmm = preset.autoTmm {
            result.append(autoTmm ? "AutoTMM 开" : "AutoTMM 关")
        }
        if preset.paused {
            result.append("添加后暂停")
        }
        if preset.skipHashCheck {
            result.append("跳过校验")
        }
        if preset.sequentialDownload {
            result.append("顺序下载")
        }
        if preset.firstLastPiecePrio {
            result.append("优先首尾块")
        }
        if preset.downloadLimitBytes > 0 {
            result.append("限下 \(Formatters.speed(preset.downloadLimitBytes))")
        }
        if preset.uploadLimitBytes > 0 {
            result.append("限上 \(Formatters.speed(preset.uploadLimitBytes))")
        }
        return result
    }
}

private enum SmartPathDisplayHelper {
    static func normalizeForCompare(_ raw: String) -> String {
        PathSuggestionEngine.normalizePath(raw)
    }

    static func shortLabel(for raw: String) -> String {
        let normalized = PathSuggestionEngine.normalizePath(raw)
        if normalized.isEmpty || normalized == "/" {
            return normalized
        }
        let separator: Character = normalized.contains("\\") && !normalized.contains("/") ? "\\" : "/"
        let parts = normalized.split(separator: separator, omittingEmptySubsequences: true)
        if parts.count <= 2 {
            return normalized
        }
        let tail = parts.suffix(2).joined(separator: String(separator))
        return "…\(separator)\(tail)"
    }
}

// MARK: - AddPresetSelectorRow

/// 添加种子页顶部的预设快捷选择条（一键套用预设 + 存为预设 + 管理预设）
struct AddPresetSelectorRow: View {
    let presets: [AddTorrentPreset]
    let selectedPresetId: String?
    var currentServerId: String? = nil
    var accentColor: Color = .accentColor
    let onSelectPreset: (AddTorrentPreset) -> Void
    let onRequestSaveCurrent: () -> Void
    let onManagePresets: () -> Void

    @Namespace private var chipNamespace

    private var visiblePresets: [AddTorrentPreset] {
        guard let currentServerId = currentServerId?.trimmingCharacters(in: .whitespacesAndNewlines),
              !currentServerId.isEmpty else {
            return presets
        }
        let serverBound = presets.filter { preset in
            guard let sid = preset.serverId?.trimmingCharacters(in: .whitespacesAndNewlines), !sid.isEmpty else {
                return false
            }
            return sid.caseInsensitiveCompare(currentServerId) == .orderedSame
        }
        let global = presets.filter { preset in
            let sid = preset.serverId?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
            return sid.isEmpty
        }
        return serverBound + global
    }

    var body: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            GlassEffectContainer(spacing: 8) {
                HStack(spacing: 8) {
                    ForEach(visiblePresets, id: \.id) { preset in
                        let isSelected = selectedPresetId == preset.id
                        let isServerBound = !(preset.serverId?.isEmpty ?? true)
                        Button {
                            onSelectPreset(preset)
                        } label: {
                            GlassChip(
                                title: preset.name,
                                systemImage: isServerBound ? "server.rack" : "tray.and.arrow.down.fill",
                                isSelected: isSelected,
                                accent: accentColor
                            )
                            .glassEffectID("add_preset_\(preset.id)", in: chipNamespace)
                        }
                        .buttonStyle(.plain)
                        .accessibilityHint("点击自动填充预设的保存路径、分类与下载选项")
                    }

                    Button {
                        onRequestSaveCurrent()
                    } label: {
                        GlassChip(
                            title: "存为预设",
                            systemImage: "plus",
                            isSelected: false,
                            accent: accentColor
                        )
                        .glassEffectID("add_preset_save", in: chipNamespace)
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel("将当前表单保存为添加预设")

                    if !presets.isEmpty {
                        Button {
                            onManagePresets()
                        } label: {
                            GlassChip(
                                title: "管理",
                                systemImage: "slider.horizontal.3",
                                isSelected: false,
                                accent: accentColor
                            )
                            .glassEffectID("add_preset_manage", in: chipNamespace)
                        }
                        .buttonStyle(.plain)
                        .accessibilityLabel("管理添加种子预设")
                    }
                }
            }
            .padding(.vertical, 2)
        }
    }
}

// MARK: - SaveAddPresetSheet

/// 保存当前添加种子表单为模板预设的弹窗 Sheet
struct SaveAddPresetSheet: View {
    var defaultName: String = ""
    var currentServerName: String? = nil
    var summaryTags: [String] = []
    let onSave: (_ name: String, _ bindCurrentServer: Bool) -> Void
    var onCancel: (() -> Void)? = nil

    @Environment(\.dismiss) private var dismiss
    @State private var name: String = ""
    @State private var bindCurrentServer: Bool = false
    @FocusState private var isNameFocused: Bool

    private var trimmedName: String {
        name.trimmingCharacters(in: .whitespacesAndNewlines)
    }

    var body: some View {
        NavigationStack {
            Form {
                Section("预设名称") {
                    TextField("例如：4K 电影保种模板", text: $name)
                        .focused($isNameFocused)
                        .submitLabel(.done)
                        .onSubmit {
                            if !trimmedName.isEmpty {
                                onSave(trimmedName, bindCurrentServer)
                                dismiss()
                            }
                        }
                }

                Section {
                    Toggle("仅当前服务器生效", isOn: $bindCurrentServer)
                } header: {
                    Text("生效范围")
                } footer: {
                    if bindCurrentServer {
                        if let serverName = currentServerName, !serverName.isEmpty {
                            Text("此预设仅在选择服务器「\(serverName)」时显示")
                        } else {
                            Text("此预设仅在当前目标服务器下显示")
                        }
                    } else {
                        Text("关闭后，此预设将在所有服务器添加种子时通用")
                    }
                }

                if !summaryTags.isEmpty {
                    Section("当前预设参数预览") {
                        AddPresetTagWrapView(tags: summaryTags, tint: .accentColor)
                            .padding(.vertical, 4)
                    }
                }
            }
            .navigationTitle("存为添加预设")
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
                        onSave(trimmedName, bindCurrentServer)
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

// MARK: - ManageAddPresetsSheet

/// 管理添加种子预设列表（支持查看摘要、可选套用、删除）
struct ManageAddPresetsSheet: View {
    let presets: [AddTorrentPreset]
    var serverNameById: [String: String] = [:]
    var accentColor: Color = .accentColor
    let onDelete: (AddTorrentPreset) -> Void
    var onSelect: ((AddTorrentPreset) -> Void)? = nil
    var onDismiss: (() -> Void)? = nil

    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            Group {
                if presets.isEmpty {
                    ContentUnavailableView(
                        "暂无添加预设",
                        systemImage: "tray",
                        description: Text("在添加种子页面填好常用路径、分类与限速后，点击“+ 存为预设”即可一键复用")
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
            .navigationTitle("管理添加预设")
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

    private func presetCard(_ preset: AddTorrentPreset) -> some View {
        let tags = AddTorrentPresetSummary.tags(for: preset)
        let scopeLabel = scopeText(for: preset)

        return GlassContentCard(cornerRadius: 18, padding: 14) {
            VStack(alignment: .leading, spacing: 10) {
                HStack(alignment: .center, spacing: 8) {
                    Image(systemName: (preset.serverId?.isEmpty ?? true) ? "tray.and.arrow.down.fill" : "server.rack")
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(accentColor)

                    Text(preset.name)
                        .font(.headline)
                        .lineLimit(1)

                    Spacer(minLength: 4)

                    Text(scopeLabel)
                        .font(.caption2.weight(.semibold))
                        .foregroundStyle(.secondary)
                        .padding(.horizontal, 8)
                        .padding(.vertical, 3)
                        .background(Color(.tertiarySystemFill), in: Capsule())
                        .lineLimit(1)
                }

                if tags.isEmpty {
                    Text("使用默认添加选项")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                } else {
                    AddPresetTagWrapView(tags: tags, tint: accentColor)
                }

                HStack(spacing: 10) {
                    if let onSelect {
                        Button {
                            onSelect(preset)
                            dismiss()
                        } label: {
                            Label("套用此预设", systemImage: "checkmark.circle")
                                .font(.caption.weight(.semibold))
                                .frame(maxWidth: .infinity)
                        }
                        .buttonStyle(.borderedProminent)
                        .buttonBorderShape(.capsule)
                        .tint(accentColor)
                        .controlSize(.small)
                    } else {
                        Spacer(minLength: 0)
                    }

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

    private func scopeText(for preset: AddTorrentPreset) -> String {
        guard let serverId = preset.serverId?.trimmingCharacters(in: .whitespacesAndNewlines), !serverId.isEmpty else {
            return "全局通用"
        }
        if let serverName = serverNameById[serverId], !serverName.isEmpty {
            return "仅 \(serverName)"
        }
        if let matched = serverNameById.first(where: { $0.key.caseInsensitiveCompare(serverId) == .orderedSame }),
           !matched.value.isEmpty {
            return "仅 \(matched.value)"
        }
        return "仅指定服务器"
    }
}

// MARK: - SmartPathPickerChips

/// 智能路径推荐胶囊条（可复用于 `TorrentAddSheet` 与批量更改保存路径弹窗）
struct SmartPathPickerChips: View {
    let suggestions: [PathSuggestionEngine.PathSuggestion]
    let currentPath: String
    var accentColor: Color = .accentColor
    let onSelectPath: (String) -> Void

    @Environment(\.colorScheme) private var colorScheme

    var body: some View {
        if !suggestions.isEmpty {
            let normalizedCurrent = SmartPathDisplayHelper.normalizeForCompare(currentPath)
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 8) {
                    ForEach(suggestions, id: \.path) { item in
                        let isSelected = !normalizedCurrent.isEmpty &&
                            normalizedCurrent == SmartPathDisplayHelper.normalizeForCompare(item.path)
                        let shortPath = SmartPathDisplayHelper.shortLabel(for: item.path)

                        Button {
                            onSelectPath(item.path)
                        } label: {
                            HStack(spacing: 6) {
                                Image(systemName: isSelected ? "folder.fill" : "folder")
                                    .font(.caption2.weight(.semibold))
                                    .foregroundStyle(isSelected ? .white : accentColor)

                                Text(shortPath)
                                    .font(.caption.weight(.medium))
                                    .foregroundStyle(isSelected ? Color.white : Color.primary)
                                    .lineLimit(1)

                                if item.torrentCount > 0 {
                                    Text("\(item.torrentCount)")
                                        .font(.caption2.weight(.semibold).monospacedDigit())
                                        .foregroundStyle(isSelected ? Color.white.opacity(0.95) : Color.secondary)
                                        .padding(.horizontal, 5)
                                        .padding(.vertical, 1)
                                        .background(
                                            isSelected
                                                ? Color.white.opacity(0.22)
                                                : Color(.quaternarySystemFill),
                                            in: Capsule()
                                        )
                                }

                                if !item.sourceLabel.isEmpty {
                                    Text(item.sourceLabel)
                                        .font(.caption2.weight(.medium))
                                        .foregroundStyle(isSelected ? .white.opacity(0.9) : accentColor)
                                        .padding(.horizontal, 5)
                                        .padding(.vertical, 1)
                                        .background(
                                            isSelected
                                                ? Color.white.opacity(0.18)
                                                : accentColor.opacity(0.12),
                                            in: Capsule()
                                        )
                                }
                            }
                            .padding(.horizontal, 10)
                            .padding(.vertical, 7)
                            .background {
                                Capsule()
                                    .fill(
                                        isSelected
                                            ? accentColor
                                            : (colorScheme == .dark
                                                ? Color(.tertiarySystemFill)
                                                : Color(.secondarySystemGroupedBackground))
                                    )
                                    .overlay {
                                        Capsule()
                                            .strokeBorder(
                                                isSelected
                                                    ? Color.clear
                                                    : Color.primary.opacity(0.10),
                                                lineWidth: 0.75
                                            )
                                    }
                            }
                        }
                        .buttonStyle(.plain)
                        .help(item.path)
                        .accessibilityLabel("\(item.path)，\(item.sourceLabel)")
                        .accessibilityValue(item.torrentCount > 0 ? "\(item.torrentCount) 个种子" : "")
                    }
                }
                .padding(.vertical, 2)
            }
        }
    }
}

// MARK: - Internal Wrapping Tag Layout

private struct AddPresetTagWrapView: View {
    let tags: [String]
    let tint: Color

    var body: some View {
        AddPresetFlowLayout(horizontalSpacing: 6, verticalSpacing: 6) {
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

private struct AddPresetFlowLayout: Layout {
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

import SwiftUI

struct TorrentMultiSelectBar: View {
    @Environment(AppState.self) private var appState
    @Environment(\.accessibilityReduceTransparency) private var reduceTransparency

    @State private var showDeleteConfirm: Bool = false
    @State private var showTrackerSheet: Bool = false
    @State private var showCategorySheet: Bool = false
    @State private var showTagsSheet: Bool = false
    @State private var showLocationSheet: Bool = false
    @State private var showSpeedLimitSheet: Bool = false

    @State private var deleteFiles: Bool = false
    @State private var deleteCrossSeed: Bool = false

    @State private var trackerMode: BatchTrackerMode = .add
    @State private var trackerPrimaryInput: String = ""
    @State private var trackerNewInput: String = ""

    @State private var batchCategoryInput: String = ""
    @State private var batchTagsInput: String = ""
    @State private var batchLocationInput: String = ""
    @State private var batchMoveFiles: Bool = true
    @State private var batchLocationSuggestions: [PathSuggestionEngine.PathSuggestion] = []
    @State private var dlLimitKBText: String = "0"
    @State private var ulLimitKBText: String = "0"

    enum BatchTrackerMode: String, CaseIterable, Identifiable {
        case add = "添加 Tracker"
        case replace = "替换 Tracker"
        case remove = "删除 Tracker"
        var id: String { rawValue }
    }

    var body: some View {
        let selected = appState.selectedTorrents
        let filteredIDs = Set(appState.filteredTorrents.map(\.id))
        let allFilteredSelected = !filteredIDs.isEmpty && filteredIDs.isSubset(of: appState.selectedTorrentIDs)

        VStack(spacing: 12) {
            HStack(spacing: 10) {
                Button {
                    if allFilteredSelected {
                        appState.selectedTorrentIDs.subtract(filteredIDs)
                    } else {
                        appState.selectedTorrentIDs.formUnion(filteredIDs)
                    }
                } label: {
                    HStack(spacing: 6) {
                        Image(systemName: allFilteredSelected ? "checkmark.circle.fill" : "checkmark.circle")
                        Text(allFilteredSelected ? "取消全选" : "全选")
                            .lineLimit(1)
                    }
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(appState.settings.accentColor)
                    .padding(.horizontal, 8)
                    .padding(.vertical, 4)
                    .fixedSize(horizontal: true, vertical: false)
                }
                .buttonStyle(.bordered)
                .buttonBorderShape(.capsule)
                .tint(appState.settings.accentColor)
                .fixedSize(horizontal: true, vertical: false)
                .disabled(filteredIDs.isEmpty)

                Spacer(minLength: 4)

                VStack(spacing: 1) {
                    Text("已选 \(selected.count) 个")
                        .font(.caption.weight(.semibold).monospacedDigit())
                        .lineLimit(1)
                    Text(Formatters.bytes(appState.selectedTorrentsTotalSize))
                        .font(.caption2.monospacedDigit())
                        .foregroundStyle(.secondary)
                        .lineLimit(1)
                }
                .multilineTextAlignment(.center)
                .minimumScaleFactor(0.85)

                Spacer(minLength: 4)

                Button {
                    withAnimation(.snappy(duration: 0.22)) {
                        appState.isMultiSelectMode = false
                        appState.selectedTorrentIDs.removeAll()
                    }
                } label: {
                    HStack(spacing: 6) {
                        Image(systemName: "xmark")
                        Text("退出")
                            .lineLimit(1)
                    }
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(.red)
                    .padding(.horizontal, 8)
                    .padding(.vertical, 4)
                    .fixedSize(horizontal: true, vertical: false)
                }
                .buttonStyle(.bordered)
                .buttonBorderShape(.capsule)
                .tint(.red)
                .fixedSize(horizontal: true, vertical: false)
            }

            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 6) {
                    actionButton("开始", icon: "play.fill", disabled: selected.isEmpty) {
                        Task { await appState.performAction(on: selected, label: "批量开始") { c, t in try await c.startTorrents(t) } }
                    }
                    actionButton("暂停", icon: "pause.fill", disabled: selected.isEmpty) {
                        Task { await appState.performAction(on: selected, label: "批量暂停") { c, t in try await c.pauseTorrents(t) } }
                    }
                    actionButton("汇报", icon: "antenna.radiowaves.left.and.right", disabled: selected.isEmpty) {
                        Task { await appState.performAction(on: selected, label: "批量汇报") { c, t in try await c.reannounceTorrents(t) } }
                    }
                    actionButton("校验", icon: "checkmark.circle", disabled: selected.isEmpty) {
                        Task { await appState.performAction(on: selected, label: "批量校验") { c, t in try await c.recheckTorrents(t) } }
                    }
                    actionButton("删除", icon: "trash", isDestructive: true, disabled: selected.isEmpty) {
                        deleteFiles = appState.settings.deleteDefaultFiles
                        deleteCrossSeed = appState.settings.deleteDefaultCrossSeed
                        showDeleteConfirm = true
                    }
                    actionButton("Tracker", icon: "link.badge.plus", disabled: selected.isEmpty) {
                        showTrackerSheet = true
                    }
                    actionButton("分类", icon: "folder", disabled: selected.isEmpty) {
                        showCategorySheet = true
                    }
                    actionButton("标签", icon: "tag", disabled: selected.isEmpty) {
                        showTagsSheet = true
                    }
                    actionButton("路径", icon: "externaldrive", disabled: selected.isEmpty) {
                        batchLocationInput = selected.first?.savePath ?? ""
                        let selectedServerIDs = Set(selected.map(\.serverID))
                        let targetServerId: String? = selectedServerIDs.count == 1
                            ? selectedServerIDs.first?.uuidString
                            : appState.selectedServerID?.uuidString
                        batchLocationSuggestions = appState.pathSuggestions(for: targetServerId)
                        showLocationSheet = true
                    }
                    actionButton("限速", icon: "speedometer", disabled: selected.isEmpty) {
                        showSpeedLimitSheet = true
                    }
                }
            }
        }
        .padding(12)
        .background {
            let shape = RoundedRectangle(cornerRadius: 26, style: .continuous)
            if reduceTransparency {
                shape
                    .fill(Material.regular)
                    .overlay(shape.strokeBorder(Color.primary.opacity(0.12), lineWidth: 0.75))
            } else {
                Color.clear
                    .glassEffect(.regular, in: shape)
            }
        }
        .sheet(isPresented: $showDeleteConfirm) {
            batchDeleteSheet(selected: selected)
        }
        .sheet(isPresented: $showTrackerSheet) {
            batchTrackerSheet(selected: selected)
        }
        .sheet(isPresented: $showCategorySheet) {
            NavigationStack {
                Form {
                    Section("目标分类 (留空则清除分类)") {
                        TextField("输入分类名称", text: $batchCategoryInput)
                        ForEach(appState.scopedCategories) { cat in
                            Button(cat.name) { batchCategoryInput = cat.name }
                        }
                    }
                }
                .navigationTitle("批量更改分类")
                .toolbar {
                    ToolbarItem(placement: .cancellationAction) { Button("取消") { showCategorySheet = false } }
                    ToolbarItem(placement: .confirmationAction) {
                        Button("更改") {
                            let val = batchCategoryInput.trimmingCharacters(in: .whitespacesAndNewlines)
                            Task {
                                await appState.performAction(on: selected, label: "批量更改分类") { c, t in
                                    try await c.setCategory(t, category: val)
                                }
                            }
                            showCategorySheet = false
                        }
                    }
                }
            }
        }
        .sheet(isPresented: $showTagsSheet) {
            NavigationStack {
                Form {
                    Section("标签名称 (多个标签用英文逗号 , 分隔)") {
                        TextField("例如 PT, 4K", text: $batchTagsInput)
                        ForEach(appState.scopedTags, id: \.self) { tag in
                            Button(tag) {
                                batchTagsInput = batchTagsInput.isEmpty ? tag : "\(batchTagsInput), \(tag)"
                            }
                        }
                    }
                    Section {
                        Button("添加到已选种子") {
                            let tags = batchTagsInput.split(separator: ",").map { $0.trimmingCharacters(in: .whitespaces) }.filter { !$0.isEmpty }
                            Task { await appState.performAction(on: selected, label: "添加标签") { c, t in try await c.addTags(t, tags: tags) } }
                            showTagsSheet = false
                        }
                        Button("从已选种子移除", role: .destructive) {
                            let tags = batchTagsInput.split(separator: ",").map { $0.trimmingCharacters(in: .whitespaces) }.filter { !$0.isEmpty }
                            Task { await appState.performAction(on: selected, label: "移除标签") { c, t in try await c.removeTags(t, tags: tags) } }
                            showTagsSheet = false
                        }
                    }
                }
                .navigationTitle("批量管理标签")
                .toolbar {
                    ToolbarItem(placement: .cancellationAction) { Button("关闭") { showTagsSheet = false } }
                }
            }
        }
        .sheet(isPresented: $showLocationSheet) {
            NavigationStack {
                Form {
                    Section("新保存路径") {
                        TextField("/downloads/...", text: $batchLocationInput)
                            .textInputAutocapitalization(.never)
                        if !batchLocationSuggestions.isEmpty {
                            SmartPathPickerChips(
                                suggestions: batchLocationSuggestions,
                                currentPath: batchLocationInput,
                                accentColor: appState.settings.accentColor
                            ) { path in
                                batchLocationInput = path
                            }
                            .listRowInsets(EdgeInsets(top: 6, leading: 16, bottom: 6, trailing: 16))
                        }
                        Toggle("移动现有文件", isOn: $batchMoveFiles)
                    }
                    if !appState.scopedSavePaths.isEmpty {
                        Section("已有路径快捷填入") {
                            ForEach(appState.scopedSavePaths, id: \.self) { path in
                                Button(path) { batchLocationInput = path }
                            }
                        }
                    }
                }
                .navigationTitle("批量更改路径")
                .toolbar {
                    ToolbarItem(placement: .cancellationAction) { Button("取消") { showLocationSheet = false } }
                    ToolbarItem(placement: .confirmationAction) {
                        Button("确定") {
                            let dest = batchLocationInput.trimmingCharacters(in: .whitespacesAndNewlines)
                            Task {
                                await appState.performAction(on: selected, label: "更改路径") { c, t in
                                    try await c.setLocation(t, location: dest, moveFiles: batchMoveFiles)
                                }
                            }
                            showLocationSheet = false
                        }
                    }
                }
            }
        }
        .sheet(isPresented: $showSpeedLimitSheet) {
            NavigationStack {
                Form {
                    Section("单种限速 (KB/s，0 表示不限制)") {
                        LabeledContent("下载限速") {
                            TextField("0", text: $dlLimitKBText)
                                .keyboardType(.numberPad)
                                .multilineTextAlignment(.trailing)
                        }
                        LabeledContent("上传限速") {
                            TextField("0", text: $ulLimitKBText)
                                .keyboardType(.numberPad)
                                .multilineTextAlignment(.trailing)
                        }
                    }
                }
                .navigationTitle("批量种子限速")
                .toolbar {
                    ToolbarItem(placement: .cancellationAction) { Button("取消") { showSpeedLimitSheet = false } }
                    ToolbarItem(placement: .confirmationAction) {
                        Button("保存") {
                            let dl = (Int64(dlLimitKBText) ?? 0) * 1024
                            let ul = (Int64(ulLimitKBText) ?? 0) * 1024
                            Task {
                                await appState.performAction(on: selected, label: "批量限速") { c, t in
                                    try await c.setDownloadLimit(t, bytesPerSec: dl)
                                    try await c.setUploadLimit(t, bytesPerSec: ul)
                                }
                            }
                            showSpeedLimitSheet = false
                        }
                    }
                }
            }
        }
    }

    private func actionButton(_ title: String, icon: String, isDestructive: Bool = false, disabled: Bool = false, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            HStack(spacing: 4) {
                Image(systemName: icon)
                Text(title)
                    .lineLimit(1)
            }
            .font(.caption.weight(.medium))
            .padding(.horizontal, 2)
            .padding(.vertical, 3)
            .fixedSize(horizontal: true, vertical: false)
            .foregroundStyle(isDestructive ? .red : .primary)
        }
        .controlSize(.small)
        .buttonStyle(.bordered)
        .buttonBorderShape(.capsule)
        .tint(isDestructive ? Color.red : nil)
        .fixedSize(horizontal: true, vertical: false)
        .disabled(disabled)
        .opacity(disabled ? 0.45 : 1.0)
    }

    private func batchDeleteSheet(selected: [TorrentItem]) -> some View {
        BatchDeleteConfirmSheetView(
            selected: selected,
            deleteFiles: $deleteFiles,
            deleteCrossSeed: $deleteCrossSeed,
            onCancel: { showDeleteConfirm = false },
            onConfirm: {
                showDeleteConfirm = false
                Task {
                    await appState.deleteTorrentsSafely(selected, deleteFiles: deleteFiles, deleteCrossSeed: deleteCrossSeed)
                }
            }
        )
    }

    private func batchTrackerSheet(selected: [TorrentItem]) -> some View {
        NavigationStack {
            Form {
                Section {
                    Picker("操作", selection: $trackerMode) {
                        ForEach(BatchTrackerMode.allCases) { m in
                            Text(m.rawValue).tag(m)
                        }
                    }
                    .pickerStyle(.segmented)
                }

                Section(trackerMode == .add ? "新 Tracker URL" : "原 Tracker URL") {
                    TextField("https://tracker.example.com/announce", text: $trackerPrimaryInput)
                        .textInputAutocapitalization(.never)
                        .keyboardType(.URL)
                }

                if trackerMode == .replace {
                    Section("新 Tracker URL") {
                        TextField("https://new-tracker.example.com/announce", text: $trackerNewInput)
                            .textInputAutocapitalization(.never)
                            .keyboardType(.URL)
                    }
                }
            }
            .navigationTitle("批量管理 Tracker (\(selected.count))")
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("取消") { showTrackerSheet = false } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("确认执行") {
                        showTrackerSheet = false
                        Task {
                            switch trackerMode {
                            case .add:
                                await appState.batchAddTracker(url: trackerPrimaryInput, to: selected)
                            case .replace:
                                await appState.batchReplaceTracker(origUrl: trackerPrimaryInput, newUrl: trackerNewInput, on: selected)
                            case .remove:
                                await appState.batchRemoveTracker(url: trackerPrimaryInput, from: selected)
                            }
                        }
                    }
                }
            }
        }
    }
}

private struct BatchDeleteConfirmSheetView: View {
    @Environment(AppState.self) private var appState

    let selected: [TorrentItem]
    @Binding var deleteFiles: Bool
    @Binding var deleteCrossSeed: Bool
    let onCancel: () -> Void
    let onConfirm: () -> Void

    @State private var crossSeedCount: Int = 0
    @State private var hrWarningSummary: HRGuardEngine.HRDeleteWarningSummary = .empty

    var body: some View {
        let totalSize = selected.reduce(Int64(0)) { $0 + $1.size }
        NavigationStack {
            Form {
                if hrWarningSummary.hasRisk {
                    Section {
                        HRDeleteWarningBanner(summary: hrWarningSummary)
                            .listRowInsets(EdgeInsets(top: 0, leading: 0, bottom: 0, trailing: 0))
                            .listRowBackground(Color.clear)
                    }
                }

                Section("确认删除 \(selected.count) 个种子（共 \(Formatters.bytes(totalSize))）") {
                    Toggle("同时删除本地文件", isOn: $deleteFiles)
                    if deleteFiles {
                        Text("勾选后会永久删除硬盘上的文件，无法恢复。")
                            .font(.caption)
                            .foregroundStyle(.red)
                    }
                    if crossSeedCount > 0 {
                        Toggle("同时删除辅种 (\(crossSeedCount) 个关联种子)", isOn: $deleteCrossSeed)
                        Text("另有 \(crossSeedCount) 个辅种；如果只勾了删文件且开了辅种保护，有辅种时不会删掉共享文件。")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }
                }
            }
            .navigationTitle("删除种子")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("取消", action: onCancel) }
                ToolbarItem(placement: .confirmationAction) {
                    Button("确认删除", role: .destructive, action: onConfirm)
                }
            }
            .onAppear {
                hrWarningSummary = appState.summarizeDeleteRisk(for: selected)
            }
            .task {
                hrWarningSummary = appState.summarizeDeleteRisk(for: selected)
                let poolSnapshot = appState.allTorrents
                let targets = selected
                let count = await Task.detached(priority: .userInitiated) {
                    TorrentEngine.findCrossSeeds(for: targets, within: poolSnapshot).count
                }.value
                guard !Task.isCancelled else { return }
                crossSeedCount = count
            }
        }
        .presentationDetents([.medium, .large])
    }
}

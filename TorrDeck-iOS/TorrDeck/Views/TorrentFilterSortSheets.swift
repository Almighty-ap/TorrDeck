import SwiftUI

struct TorrentFilterSheet: View {
    @Environment(AppState.self) private var appState
    @Environment(\.dismiss) private var dismiss

    @State private var draft: TorrentFilterState = TorrentFilterState()
    @State private var minMBText: String = ""
    @State private var maxMBText: String = ""
    @State private var expandedSections: Set<String> = []

    private let defaultVisibleFacetCount = 5

    var body: some View {
        @Bindable var state = appState

        NavigationStack {
            Form {
                Section {
                    Toggle("筛选项交叉计算数量", isOn: $state.settings.crossCalculation)
                    Toggle("筛选项显示大小", isOn: $state.settings.displayFilterSize)
                }

                Section("Tracker 异常快捷筛选") {
                    let issueMatchCount = appState.scopedTorrents.reduce(0) { acc, t in
                        acc + ((appState.diagnosedIssueIDs.contains(t.id) || TrackerDiagnosticsEngine.isSuspectedAnomaly(t)) ? 1 : 0)
                    }
                    Toggle(isOn: $draft.onlyTrackerIssues) {
                        VStack(alignment: .leading, spacing: 2) {
                            Text("仅显示红种 / Tracker 异常")
                            Text("当前范围匹配 \(issueMatchCount) 个（结合已扫描结果与疑似红种预检）")
                                .font(.caption2)
                                .foregroundStyle(.secondary)
                        }
                    }
                    .tint(.red)
                }

                Section("种子大小范围 (MB，0 为不限制)") {
                    HStack {
                        TextField("最小 MB", text: $minMBText)
                            .keyboardType(.decimalPad)
                        Text("~")
                            .foregroundStyle(.secondary)
                        TextField("最大 MB", text: $maxMBText)
                            .keyboardType(.decimalPad)
                    }
                }

                facetSection(
                    title: "状态",
                    items: buildStateFacets(),
                    selected: Binding(
                        get: { Set(draft.selectedStates.map(\.rawValue)) },
                        set: { newSet in
                            draft.selectedStates = Set(newSet.compactMap(TorrentUnifiedState.init(rawValue:)))
                        }
                    )
                )

                facetSection(
                    title: "Tracker 站点",
                    items: buildTrackerFacets(),
                    selected: $draft.selectedTrackers
                )

                facetSection(
                    title: "分类",
                    items: buildCategoryFacets(),
                    selected: $draft.selectedCategories
                )

                facetSection(
                    title: "标签",
                    items: buildTagFacets(),
                    selected: $draft.selectedTags
                )

                facetSection(
                    title: "保存路径",
                    items: buildSavePathFacets(),
                    selected: $draft.selectedSavePaths
                )
            }
            .navigationTitle("筛选种子")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("重置") {
                        draft.clear()
                        minMBText = ""
                        maxMBText = ""
                    }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("应用") {
                        draft.minSizeMB = Double(minMBText) ?? 0
                        draft.maxSizeMB = Double(maxMBText) ?? 0
                        appState.settings.savedFilter = draft
                        appState.saveSettings()
                        appState.showToast(draft.isEmpty ? "已清除筛选条件" : "已应用筛选条件")
                        dismiss()
                    }
                }
            }
            .onAppear {
                draft = appState.settings.savedFilter
                minMBText = draft.minSizeMB > 0 ? String(Int(draft.minSizeMB)) : ""
                maxMBText = draft.maxSizeMB > 0 ? String(Int(draft.maxSizeMB)) : ""
            }
        }
    }

    @ViewBuilder
    private func facetSection(title: String, items: [FacetCountItem], selected: Binding<Set<String>>) -> some View {
        if !items.isEmpty {
            let isExpanded = expandedSections.contains(title)
            let hasOverflow = items.count > defaultVisibleFacetCount
            let visibleItems = (!hasOverflow || isExpanded) ? items : Array(items.prefix(defaultVisibleFacetCount))
            let hiddenSelectedCount = hasOverflow && !isExpanded
                ? items.dropFirst(defaultVisibleFacetCount).filter { selected.wrappedValue.contains($0.key) }.count
                : 0

            Section(title) {
                ForEach(visibleItems) { item in
                    let isPicked = selected.wrappedValue.contains(item.key)
                    Button {
                        if isPicked {
                            selected.wrappedValue.remove(item.key)
                        } else {
                            selected.wrappedValue.insert(item.key)
                        }
                    } label: {
                        HStack {
                            Image(systemName: isPicked ? "checkmark.circle.fill" : "circle")
                                .foregroundStyle(isPicked ? Color.accentColor : Color.secondary)
                            Text(item.label)
                                .foregroundStyle(.primary)
                                .lineLimit(1)
                            Spacer()
                            if appState.settings.displayFilterSize {
                                Text("\(item.count) · \(Formatters.bytes(item.totalSize))")
                                    .font(.caption.monospacedDigit())
                                    .foregroundStyle(.secondary)
                            } else {
                                Text("\(item.count)")
                                    .font(.caption.monospacedDigit())
                                    .foregroundStyle(.secondary)
                            }
                        }
                    }
                }

                if hasOverflow {
                    Button {
                        withAnimation(.snappy(duration: 0.25)) {
                            if isExpanded {
                                expandedSections.remove(title)
                            } else {
                                expandedSections.insert(title)
                            }
                        }
                    } label: {
                        HStack(spacing: 6) {
                            Spacer()
                            if isExpanded {
                                Text("收起（仅显示前 \(defaultVisibleFacetCount) 项）")
                            } else if hiddenSelectedCount > 0 {
                                Text("展开其余 \(items.count - defaultVisibleFacetCount) 项（含已选 \(hiddenSelectedCount) 项）")
                            } else {
                                Text("展开其余 \(items.count - defaultVisibleFacetCount) 项（共 \(items.count) 项）")
                            }
                            Image(systemName: isExpanded ? "chevron.up" : "chevron.down")
                                .font(.caption.weight(.semibold))
                            Spacer()
                        }
                        .font(.subheadline.weight(.medium))
                        .foregroundStyle(Color.accentColor)
                    }
                }
            }
        }
    }

    private func buildStateFacets() -> [FacetCountItem] {
        let pool = TorrentEngine.facetPool(allTorrents: appState.scopedTorrents, excluding: .status, filterState: draft, crossCalculation: appState.settings.crossCalculation, diagnosedIssueIDs: appState.diagnosedIssueIDs)
        let grouped = Dictionary(grouping: pool, by: \.state)
        return grouped.map { st, list in
            FacetCountItem(key: st.rawValue, label: st.displayName, count: list.count, totalSize: list.reduce(0) { $0 + $1.size })
        }.sorted { $0.count > $1.count }
    }

    private func buildTrackerFacets() -> [FacetCountItem] {
        let pool = TorrentEngine.facetPool(allTorrents: appState.scopedTorrents, excluding: .tracker, filterState: draft, crossCalculation: appState.settings.crossCalculation, diagnosedIssueIDs: appState.diagnosedIssueIDs)
        let grouped = Dictionary(grouping: pool, by: \.trackerDomain)
        return grouped.map { key, list in
            FacetCountItem(key: key, label: key, count: list.count, totalSize: list.reduce(0) { $0 + $1.size })
        }.sorted { $0.count > $1.count }
    }

    private func buildCategoryFacets() -> [FacetCountItem] {
        let pool = TorrentEngine.facetPool(allTorrents: appState.scopedTorrents, excluding: .category, filterState: draft, crossCalculation: appState.settings.crossCalculation, diagnosedIssueIDs: appState.diagnosedIssueIDs)
        let grouped = Dictionary(grouping: pool) { $0.category.isEmpty ? "未分类" : $0.category }
        return grouped.map { key, list in
            FacetCountItem(key: key, label: key, count: list.count, totalSize: list.reduce(0) { $0 + $1.size })
        }.sorted { $0.count > $1.count }
    }

    private func buildTagFacets() -> [FacetCountItem] {
        let pool = TorrentEngine.facetPool(allTorrents: appState.scopedTorrents, excluding: .tag, filterState: draft, crossCalculation: appState.settings.crossCalculation, diagnosedIssueIDs: appState.diagnosedIssueIDs)
        var counts: [String: (Int, Int64)] = [:]
        for t in pool {
            if t.tags.isEmpty {
                let cur = counts["无标签"] ?? (0, 0)
                counts["无标签"] = (cur.0 + 1, cur.1 + t.size)
            } else {
                for tag in t.tags {
                    let cur = counts[tag] ?? (0, 0)
                    counts[tag] = (cur.0 + 1, cur.1 + t.size)
                }
            }
        }
        return counts.map { key, v in
            FacetCountItem(key: key, label: key, count: v.0, totalSize: v.1)
        }.sorted { $0.count > $1.count }
    }

    private func buildSavePathFacets() -> [FacetCountItem] {
        let pool = TorrentEngine.facetPool(allTorrents: appState.scopedTorrents, excluding: .savePath, filterState: draft, crossCalculation: appState.settings.crossCalculation, diagnosedIssueIDs: appState.diagnosedIssueIDs)
        let grouped = Dictionary(grouping: pool.filter { !$0.savePath.isEmpty }, by: \.savePath)
        return grouped.map { key, list in
            FacetCountItem(key: key, label: key, count: list.count, totalSize: list.reduce(0) { $0 + $1.size })
        }.sorted { $0.count > $1.count }
    }
}

struct TorrentSortSheet: View {
    @Environment(AppState.self) private var appState
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        @Bindable var state = appState

        NavigationStack {
            List {
                Section("排序方向") {
                    Picker("方向", selection: $state.settings.sortDescending) {
                        Text("降序").tag(true)
                        Text("升序").tag(false)
                    }
                    .pickerStyle(.segmented)
                }

                Section("排序方式") {
                    Menu {
                        ForEach(TorrentSortField.allCases) { field in
                            Button {
                                appState.settings.sortField = field
                                appState.saveSettings()
                            } label: {
                                if appState.settings.sortField == field {
                                    Label(field.displayName, systemImage: "checkmark")
                                } else {
                                    Text(field.displayName)
                                }
                            }
                        }
                    } label: {
                        HStack {
                            Text("排序依据")
                                .foregroundStyle(.primary)
                            Spacer()
                            HStack(spacing: 6) {
                                Text(appState.settings.sortField.displayName)
                                    .font(.subheadline.weight(.medium))
                                Image(systemName: "chevron.up.chevron.down")
                                    .font(.caption2.weight(.semibold))
                            }
                            .foregroundStyle(Color.accentColor)
                            .padding(.horizontal, 12)
                            .padding(.vertical, 6)
                            .background(Color.accentColor.opacity(0.12), in: Capsule())
                        }
                        .contentShape(Rectangle())
                    }
                }

                Section {
                    ForEach($state.settings.customStatusOrder) { $item in
                        HStack {
                            Button {
                                item.isVisible.toggle()
                                appState.saveSettings()
                            } label: {
                                Image(systemName: item.isVisible ? "eye.fill" : "eye.slash")
                                    .foregroundStyle(item.isVisible ? Color.accentColor : Color.secondary)
                            }
                            .buttonStyle(.plain)

                            Text(item.key.displayName)
                            Spacer()
                        }
                    }
                    .onMove { indices, newOffset in
                        appState.settings.customStatusOrder.move(fromOffsets: indices, toOffset: newOffset)
                        appState.saveSettings()
                    }
                } header: {
                    Text("状态标签排序与显隐")
                } footer: {
                    Text("点击眼睛图标可切换是否显示，长按右侧手柄可拖拽排序")
                }
            }
            .environment(\.editMode, .constant(.active))
            .navigationTitle("排序与标签布局")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("完成") {
                        appState.saveSettings()
                        dismiss()
                    }
                }
            }
        }
    }
}

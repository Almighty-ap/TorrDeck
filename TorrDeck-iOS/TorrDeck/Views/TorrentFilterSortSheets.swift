import SwiftUI

struct TorrentFilterSheet: View {
    @Environment(AppState.self) private var appState
    @Environment(\.dismiss) private var dismiss

    @State private var draft: TorrentFilterState = TorrentFilterState()
    @State private var minMBText: String = ""
    @State private var maxMBText: String = ""
    @State private var expandedSections: Set<String> = []
    @State private var computedFacets: ComputedFilterFacets = ComputedFilterFacets()

    private let defaultVisibleFacetCount = 5

    private struct FacetsTaskKey: Equatable {
        let torrentsRevision: Int
        let selectedServerID: UUID?
        let draft: TorrentFilterState
        let crossCalculation: Bool
        let diagnosedIssueIDs: Set<String>
        let hrRuleIndex: HRGuardEngine.HRRuleIndex
    }

    private var facetsTaskKey: FacetsTaskKey {
        FacetsTaskKey(
            torrentsRevision: appState.torrentsRevision,
            selectedServerID: appState.selectedServerID,
            draft: draft,
            crossCalculation: appState.settings.crossCalculation,
            diagnosedIssueIDs: appState.diagnosedIssueIDs,
            hrRuleIndex: appState.hrRuleIndex
        )
    }

    private var isSelectedServerTransmission: Bool {
        appState.selectedServerID.flatMap { sid in
            appState.servers.first(where: { $0.id == sid })?.type == .transmission
        } ?? false
    }

    private var activeFilterCount: Int {
        var count = 0
        if draft.onlyTrackerIssues { count += 1 }
        if (Double(minMBText) ?? 0) > 0 || (Double(maxMBText) ?? 0) > 0 { count += 1 }
        count += draft.selectedStates.count
        count += draft.selectedTrackers.count
        count += draft.selectedCategories.count
        count += draft.selectedTags.count
        count += draft.selectedSavePaths.count
        count += draft.numeric.activeCount
        return count
    }

    var body: some View {
        @Bindable var state = appState

        NavigationStack {
            Form {
                Section {
                    Toggle("筛选项交叉计算数量", isOn: $state.settings.crossCalculation)
                    Toggle("筛选项显示大小", isOn: $state.settings.displayFilterSize)
                }

                Section("Tracker 异常快捷筛选") {
                    Toggle(isOn: $draft.onlyTrackerIssues) {
                        VStack(alignment: .leading, spacing: 2) {
                            Text("仅显示红种 / Tracker 异常")
                            Text("当前范围匹配 \(computedFacets.issueMatchCount) 个（结合已扫描结果与疑似红种预检）")
                                .font(.caption2)
                                .foregroundStyle(.secondary)
                        }
                    }
                    .tint(.red)
                }

                NumericFilterEditorSection(
                    criteria: $draft.numeric,
                    hasHRRules: appState.hrRuleIndex.hasRules,
                    accentColor: appState.settings.accentColor
                )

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
                    items: computedFacets.statusFacets,
                    selected: Binding(
                        get: { Set(draft.selectedStates.map(\.rawValue)) },
                        set: { newSet in
                            draft.selectedStates = Set(newSet.compactMap(TorrentUnifiedState.init(rawValue:)))
                        }
                    )
                )

                facetSection(
                    title: "Tracker 站点",
                    items: computedFacets.trackerFacets,
                    selected: $draft.selectedTrackers
                )

                facetSection(
                    title: "分类",
                    items: computedFacets.categoryFacets,
                    selected: $draft.selectedCategories
                )

                facetSection(
                    title: "标签",
                    items: computedFacets.tagFacets,
                    selected: $draft.selectedTags
                )

                facetSection(
                    title: "保存路径",
                    items: computedFacets.savePathFacets,
                    selected: $draft.selectedSavePaths
                )
            }
            .navigationTitle(activeFilterCount > 0 ? "筛选种子 (\(activeFilterCount))" : "筛选种子")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button(activeFilterCount > 0 ? "重置 (\(activeFilterCount))" : "重置") {
                        draft.clear()
                        minMBText = ""
                        maxMBText = ""
                    }
                    .disabled(activeFilterCount == 0 && draft.isEmpty)
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("应用") {
                        draft.minSizeMB = Double(minMBText) ?? 0
                        draft.maxSizeMB = Double(maxMBText) ?? 0
                        let previous = appState.settings.savedFilter
                        if draft != previous {
                            draft.activePresetId = nil
                        }
                        appState.settings.savedFilter = draft
                        if draft.numeric != previous.numeric {
                            appState.updateNumericFilter(draft.numeric)
                        } else {
                            appState.saveSettings()
                        }
                        appState.showToast(draft.isEmpty ? "已清除筛选条件" : "已应用筛选条件")
                        dismiss()
                    }
                }
            }
            .onAppear {
                let initialDraft = appState.settings.savedFilter
                draft = initialDraft
                minMBText = initialDraft.minSizeMB > 0 ? String(Int(initialDraft.minSizeMB)) : ""
                maxMBText = initialDraft.maxSizeMB > 0 ? String(Int(initialDraft.maxSizeMB)) : ""
                if appState.scopedTorrentCount <= 100 {
                    computedFacets = TorrentEngine.computeFilterFacets(
                        allTorrents: appState.scopedTorrents,
                        filterState: initialDraft,
                        crossCalculation: appState.settings.crossCalculation,
                        diagnosedIssueIDs: appState.diagnosedIssueIDs,
                        hrIndex: appState.hrRuleIndex,
                        nowEpochSeconds: Int64(Date().timeIntervalSince1970),
                        isTransmission: isSelectedServerTransmission
                    )
                }
            }
            .task(id: facetsTaskKey) {
                let pool = appState.scopedTorrents
                let currentDraft = draft
                let crossCalc = appState.settings.crossCalculation
                let diagnosed = appState.diagnosedIssueIDs
                let hrIndex = appState.hrRuleIndex
                let nowEpochSeconds = Int64(Date().timeIntervalSince1970)
                let isTransmission = isSelectedServerTransmission
                if pool.count <= 100 {
                    computedFacets = TorrentEngine.computeFilterFacets(
                        allTorrents: pool,
                        filterState: currentDraft,
                        crossCalculation: crossCalc,
                        diagnosedIssueIDs: diagnosed,
                        hrIndex: hrIndex,
                        nowEpochSeconds: nowEpochSeconds,
                        isTransmission: isTransmission
                    )
                    return
                }
                let result = await Task.detached(priority: .userInitiated) {
                    TorrentEngine.computeFilterFacets(
                        allTorrents: pool,
                        filterState: currentDraft,
                        crossCalculation: crossCalc,
                        diagnosedIssueIDs: diagnosed,
                        hrIndex: hrIndex,
                        nowEpochSeconds: nowEpochSeconds,
                        isTransmission: isTransmission
                    )
                }.value
                guard !Task.isCancelled else { return }
                computedFacets = result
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

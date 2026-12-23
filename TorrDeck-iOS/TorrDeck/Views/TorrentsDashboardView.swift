import Charts
import SwiftUI
#if canImport(UIKit)
import UIKit
import UIKit.UIGestureRecognizerSubclass
#endif

struct TorrentsDashboardView: View {
    @Environment(AppState.self) private var appState
    @Namespace private var chipNamespace

    @State private var showFilterSheet: Bool = false
    @State private var showSortSheet: Bool = false
    @State private var showChartPanel: Bool = false
    @State private var showSavePresetSheet: Bool = false
    @State private var showManagePresetsSheet: Bool = false
    @State private var torrentPendingSingleDelete: TorrentItem? = nil
    @State private var singleDeleteCrossSeedCount: Int = 0
    @State private var singleDeleteHRWarning: HRGuardEngine.HRDeleteWarningSummary = .empty
    @State private var singleDeletePrepTask: Task<Void, Never>? = nil
    @State private var cachedChartBuckets: [ChartBarBucket] = []
    @State private var openedSwipeTorrentID: String? = nil
    @State private var scrollTracker = ScrollInteractionTracker()

    private struct ChartCacheKey: Equatable {
        let showChartPanel: Bool
        let filteredGeneration: UInt64
        let byTrackers: Bool
        let sortFieldIndex: Int
        let reverseOrder: Bool
    }

    private var chartCacheKey: ChartCacheKey {
        ChartCacheKey(
            showChartPanel: showChartPanel,
            filteredGeneration: appState.filteredTorrentsGeneration,
            byTrackers: appState.settings.displayBarChartTrackers,
            sortFieldIndex: appState.settings.barChartSortFieldsIndex,
            reverseOrder: appState.settings.barChartReverseOrder
        )
    }

    private var dashboardSubtitle: String {
        guard !appState.servers.isEmpty else { return "" }
        let stats = appState.aggregatedTransferState
        return "\(appState.filteredTorrents.count)/\(appState.scopedTorrentCount) 种子 · ↑\(Formatters.speed(stats.upInfoSpeed)) ↓\(Formatters.speed(stats.dlInfoSpeed))"
    }

    var body: some View {
        ScrollView {
            LazyVStack(spacing: 12) {
                if appState.servers.isEmpty {
                    noServerEmptyCard
                } else {
                    dashboardHeaderSections
                    dashboardTorrentListSection
                }
            }
            .padding(.horizontal, 14)
            .padding(.top, 8)
            .padding(.bottom, appState.isMultiSelectMode ? 152 : 24)
        }
        .scrollDismissesKeyboard(.interactively)
        .scrollEdgeEffectStyle(.soft, for: .vertical)
        .refreshable {
            await appState.refreshAllServers(reset: true)
        }
        .onScrollPhaseChange { _, newPhase in
            let scrolling = (newPhase == .interacting || newPhase == .decelerating || newPhase == .animating)
            scrollTracker.isScrolling = scrolling
            if newPhase == .interacting, openedSwipeTorrentID != nil {
                withAnimation(.spring(response: 0.25, dampingFraction: 0.86)) {
                    openedSwipeTorrentID = nil
                }
            }
        }
        .onScrollGeometryChange(for: CGFloat.self) { geo in
            geo.contentOffset.y
        } action: { oldOffset, newOffset in
            if abs(newOffset - oldOffset) > 8, openedSwipeTorrentID != nil {
                withAnimation(.spring(response: 0.25, dampingFraction: 0.86)) {
                    openedSwipeTorrentID = nil
                }
            }
        }
        .overlay(alignment: .bottom) {
            if appState.isMultiSelectMode {
                TorrentMultiSelectBar()
                    .padding(.horizontal, 12)
                    .padding(.bottom, 8)
                    .transition(.move(edge: .bottom).combined(with: .opacity))
            }
        }
        .navigationTitle(appState.activeServer?.name ?? "全部服务器")
        .navigationSubtitle(dashboardSubtitle)
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItemGroup(placement: .topBarTrailing) {
                Button {
                    withAnimation(.spring(duration: 0.25)) {
                        showChartPanel.toggle()
                    }
                } label: {
                    Image(systemName: showChartPanel ? "chart.bar.fill" : "chart.bar")
                }
                .accessibilityLabel("统计图表")

                Button {
                    showFilterSheet = true
                } label: {
                    Image(systemName: appState.settings.savedFilter.isEmpty ? "line.3.horizontal.decrease.circle" : "line.3.horizontal.decrease.circle.fill")
                }
                .accessibilityLabel("筛选种子")

                Button {
                    showSortSheet = true
                } label: {
                    Image(systemName: "arrow.up.arrow.down.circle")
                }
                .accessibilityLabel("排序与标签布局")
            }

            ToolbarSpacer(.fixed, placement: .topBarTrailing)

            ToolbarItem(placement: .topBarTrailing) {
                if appState.isMultiSelectMode {
                    Button("完成") {
                        withAnimation(.snappy(duration: 0.22)) {
                            appState.isMultiSelectMode = false
                            appState.selectedTorrentIDs.removeAll()
                        }
                    }
                } else {
                    Button {
                        appState.showAddTorrentSheet = true
                    } label: {
                        Image(systemName: "plus")
                    }
                    .accessibilityLabel("添加种子")
                }
            }

            ToolbarItem(placement: .topBarTrailing) {
                Menu {
                    Button {
                        appState.showAddTorrentSheet = true
                    } label: {
                        Label("添加种子", systemImage: "plus.circle")
                    }

                    Button {
                        withAnimation {
                            appState.isMultiSelectMode.toggle()
                            if !appState.isMultiSelectMode {
                                appState.selectedTorrentIDs.removeAll()
                            }
                        }
                    } label: {
                        Label(appState.isMultiSelectMode ? "退出多选" : "批量多选", systemImage: "checklist")
                    }

                    if appState.isMultiSelectMode {
                        Button {
                            appState.selectedTorrentIDs = Set(appState.filteredTorrents.map(\.id))
                        } label: {
                            Label("全选当前列表", systemImage: "checkmark.circle")
                        }
                    }

                    Button {
                        appState.openTrackerDiagnostics(serverID: appState.selectedServerID, autoScan: true)
                    } label: {
                        Label("红种与 Tracker 诊断", systemImage: "stethoscope")
                    }

                    Button {
                        Task { await appState.refreshAllServers(reset: true) }
                    } label: {
                        Label("全量强制刷新", systemImage: "arrow.clockwise")
                    }
                } label: {
                    Image(systemName: "ellipsis.circle")
                }
            }
        }
        .sheet(isPresented: $showFilterSheet) {
            TorrentFilterSheet()
        }
        .sheet(isPresented: $showSortSheet) {
            TorrentSortSheet()
        }
        .sheet(isPresented: $showSavePresetSheet) {
            let previewPreset = SavedViewEngine.createPresetFromFilter(
                name: "",
                filter: appState.settings.savedFilter,
                statusTab: appState.selectedStatusTab,
                sortField: appState.settings.sortField,
                sortAscending: !appState.settings.sortDescending
            )
            SaveFilterPresetSheet(
                summaryTags: SavedFilterPresetSummary.tags(for: previewPreset),
                onSave: { name in
                    appState.saveCurrentFilterAsPreset(name: name)
                }
            )
        }
        .sheet(isPresented: $showManagePresetsSheet) {
            ManageSavedPresetsSheet(
                presets: appState.settings.savedFilterPresets,
                activePresetId: appState.settings.savedFilter.activePresetId,
                accentColor: appState.settings.accentColor,
                onApply: { preset in
                    appState.applySavedFilterPreset(preset)
                },
                onDelete: { preset in
                    appState.deleteSavedFilterPreset(id: preset.id)
                }
            )
        }
        .sheet(item: $torrentPendingSingleDelete) { target in
            SingleDeleteConfirmSheetView(
                target: target,
                crossSeedCount: singleDeleteCrossSeedCount,
                hrSummary: singleDeleteHRWarning,
                onCancel: {
                    torrentPendingSingleDelete = nil
                },
                onDeleteTorrentOnly: {
                    torrentPendingSingleDelete = nil
                    Task { await appState.deleteTorrentsSafely([target], deleteFiles: false, deleteCrossSeed: false) }
                },
                onDeleteWithFiles: {
                    torrentPendingSingleDelete = nil
                    Task { await appState.deleteTorrentsSafely([target], deleteFiles: true, deleteCrossSeed: false) }
                },
                onDeleteWithCrossSeeds: {
                    torrentPendingSingleDelete = nil
                    Task { await appState.deleteTorrentsSafely([target], deleteFiles: true, deleteCrossSeed: true) }
                }
            )
        }
        .task(id: chartCacheKey) {
            guard showChartPanel else { return }
            let snapshot = appState.filteredTorrents
            let byTrackers = appState.settings.displayBarChartTrackers
            let sortField = BarChartSortField(rawValue: appState.settings.barChartSortFieldsIndex) ?? .torrentCount
            let reverseOrder = appState.settings.barChartReverseOrder
            let buckets = await Task.detached(priority: .utility) {
                TorrentEngine.computeChartBuckets(
                    from: snapshot,
                    byTrackers: byTrackers,
                    sortField: sortField,
                    reverseOrder: reverseOrder
                )
            }.value
            guard !Task.isCancelled else { return }
            cachedChartBuckets = buckets
        }
        .onDisappear {
            singleDeletePrepTask?.cancel()
            singleDeletePrepTask = nil
        }
        .onChange(of: appState.isMultiSelectMode) { _, _ in
            if openedSwipeTorrentID != nil {
                withAnimation(.spring(response: 0.24, dampingFraction: 0.86)) {
                    openedSwipeTorrentID = nil
                }
            }
        }
        .onChange(of: appState.selectedServerID) { _, _ in
            openedSwipeTorrentID = nil
        }
        .onChange(of: appState.selectedStatusTab) { _, _ in
            openedSwipeTorrentID = nil
        }
        .onChange(of: appState.searchText) { _, _ in
            openedSwipeTorrentID = nil
        }
    }

    @ViewBuilder
    private var dashboardHeaderSections: some View {
        serverSwitcherStrip
        if appState.settings.displayTotalSpeed || appState.settings.displayStatistical {
            statsSummaryCard
        }
        if appState.selectedServerID != nil {
            speedLineChartCard
        }
        if showChartPanel {
            trackerBarChartCard
        }
        statusTabsStrip
        if appState.settings.showSavedViewBar {
            SavedViewChipBar(
                savedPresets: appState.settings.savedFilterPresets,
                activePresetId: appState.settings.savedFilter.activePresetId,
                accentColor: appState.settings.accentColor,
                onSelectPreset: { preset in
                    appState.applySavedFilterPreset(preset)
                },
                onClearPreset: {
                    appState.clearSavedFilterPreset()
                },
                onRequestSaveCurrent: {
                    showSavePresetSheet = true
                },
                onOpenManageSheet: {
                    showManagePresetsSheet = true
                }
            )
        }
        if appState.navigation.selectedTab != .search,
           !appState.searchText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            activeSearchFilterChip
        }
        if appState.selectedStatusTab == .errored {
            trackerDiagnosticsBannerCard
        }
    }

    private var activeSearchFilterChip: some View {
        let query = appState.searchText.trimmingCharacters(in: .whitespacesAndNewlines)
        return GlassContentCard(cornerRadius: 16, tint: appState.settings.accentColor.opacity(0.08), padding: 10) {
            HStack(spacing: 8) {
                Image(systemName: "magnifyingglass")
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(appState.settings.accentColor)
                Text("搜索筛选：\(query)")
                    .font(.caption.weight(.medium))
                    .lineLimit(1)
                Spacer(minLength: 4)
                Button("编辑") {
                    appState.selectTab(.search)
                }
                .font(.caption.weight(.semibold))
                .buttonStyle(.glass)
                Button("清除") {
                    appState.searchText = ""
                }
                .font(.caption.weight(.semibold))
                .buttonStyle(.glass)
            }
        }
    }

    @ViewBuilder
    private var dashboardTorrentListSection: some View {
        let items = appState.filteredTorrents
        if items.isEmpty {
            if appState.isFilterSortPending && appState.scopedTorrentCount > 0 {
                ProgressView()
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 36)
            } else {
                noTorrentsEmptyCard
            }
        } else {
            ForEach(items) { torrent in
                torrentRowContainer(torrent)
            }
        }
    }

    private var serverSwitcherStrip: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            GlassEffectContainer(spacing: 8) {
                HStack(spacing: 8) {
                    if appState.servers.count > 1 {
                        Button {
                            appState.selectServerAndRefresh(nil, reset: false)
                        } label: {
                            GlassChip(title: "全部 (\(appState.totalTorrentCount))", isSelected: appState.selectedServerID == nil, accent: appState.settings.accentColor)
                                .glassEffectID("server_all", in: chipNamespace)
                        }
                        .buttonStyle(.plain)
                    }

                    ForEach(appState.servers) { srv in
                        let selected = appState.selectedServerID == srv.id
                        let count = appState.serverCountsByServer[srv.id]?.total ?? 0
                        let routeTag: String = if srv.hasLocalURL,
                                                  appState.connectionStates[srv.id]?.isConnected == true,
                                                  let route = appState.activeRouteByServer[srv.id] {
                            " · \(route.badgeLabel)"
                        } else {
                            ""
                        }
                        Button {
                            appState.selectServerAndRefresh(srv, reset: false)
                        } label: {
                            GlassChip(
                                title: "\(srv.name)\(routeTag) (\(count))",
                                assetImage: srv.type.assetImageName,
                                isSelected: selected,
                                accent: appState.settings.accentColor
                            )
                            .glassEffectID("server_\(srv.id)", in: chipNamespace)
                        }
                        .buttonStyle(.plain)
                    }
                }
            }
            .padding(.vertical, 2)
        }
    }

    private var statsSummaryCard: some View {
        let stats = appState.aggregatedTransferState
        return GlassContentCard(cornerRadius: 22) {
            VStack(spacing: 10) {
                HStack {
                    VStack(alignment: .leading, spacing: 2) {
                        Label("上传速度", systemImage: "arrow.up")
                            .font(.caption2)
                            .foregroundStyle(.secondary)
                        Text(Formatters.speed(stats.upInfoSpeed))
                            .font(.title3.bold().monospacedDigit())
                            .foregroundStyle(.green)
                    }
                    Spacer()
                    VStack(alignment: .trailing, spacing: 2) {
                        Label("下载速度", systemImage: "arrow.down")
                            .font(.caption2)
                            .foregroundStyle(.secondary)
                        Text(Formatters.speed(stats.dlInfoSpeed))
                            .font(.title3.bold().monospacedDigit())
                            .foregroundStyle(.blue)
                    }
                }

                if appState.settings.displayStatistical {
                    Divider().opacity(0.3)
                    HStack {
                        StatMiniItem(title: "种子总数", value: "\(appState.filteredTorrents.count)/\(appState.scopedTorrentCount)")
                        Spacer()
                        StatMiniItem(title: "剩余空间", value: Formatters.bytes(stats.freeSpaceOnDisk))
                        Spacer()
                        StatMiniItem(title: "总上传", value: Formatters.bytes(stats.alltimeUl))
                        if let srv = appState.activeServer, let cli = appState.client(for: srv.id) {
                            Spacer()
                            Button {
                                Task {
                                    do {
                                        try await cli.toggleAltSpeedLimits()
                                        AppLogger.shared.info("SpeedLimit[\(srv.name)]", "切换备用限速状态")
                                        await appState.refreshServer(srv, reset: false)
                                        appState.showToast("切换备用限速成功")
                                    } catch {
                                        AppLogger.shared.error("SpeedLimit[\(srv.name)]", "切换备用限速失败: \(error.localizedDescription)")
                                        appState.showToast("切换备用限速失败: \(error.localizedDescription)", isError: true)
                                    }
                                }
                            } label: {
                                Image(systemName: stats.useAltSpeedLimits ? "tortoise.fill" : "hare.fill")
                                    .foregroundStyle(stats.useAltSpeedLimits ? .orange : .secondary)
                                    .padding(6)
                            }
                            .buttonStyle(.glass)
                        }
                    }
                }
            }
        }
    }

    @ViewBuilder
    private var speedLineChartCard: some View {
        if let serverID = appState.selectedServerID {
            let samples = appState.speedHistoryByServer[serverID] ?? []
            let maxSpeed = samples.reduce(Int64(0)) { max($0, max($1.uploadSpeed, $1.downloadSpeed)) }
            let yUpperBound = max(1024.0, Double(maxSpeed) * 1.15)
            let firstTime = samples.first?.timestamp ?? Date()
            let rawLastTime = samples.last?.timestamp ?? firstTime
            let lastTime = rawLastTime > firstTime ? rawLastTime : firstTime.addingTimeInterval(1)
            let spanSeconds = lastTime.timeIntervalSince(firstTime)
            let useSecondPrecision = spanSeconds < 180

            GlassContentCard(cornerRadius: 22) {
                VStack(alignment: .leading, spacing: 8) {
                    HStack {
                        Label("速度趋势", systemImage: "chart.xyaxis.line")
                            .font(.caption.weight(.semibold))
                            .foregroundStyle(.secondary)
                        Spacer()
                        Text("近 \(samples.count) 次采样")
                            .font(.caption2)
                            .foregroundStyle(.tertiary)
                    }

                    if samples.count < 2 {
                        Text("等待采集数据…")
                            .font(.caption)
                            .foregroundStyle(.tertiary)
                            .frame(maxWidth: .infinity, minHeight: 100)
                    } else {
                        Chart {
                            // 先绘面积填充（显式分离 series 且禁止堆叠），再绘折线，避免双系列串联与重影
                            ForEach(samples) { s in
                                AreaMark(
                                    x: .value("时间", s.timestamp),
                                    y: .value("速度", Double(max(0, s.downloadSpeed))),
                                    series: .value("系列", "下载面积"),
                                    stacking: .unstacked
                                )
                                .foregroundStyle(
                                    .linearGradient(
                                        colors: [.blue.opacity(0.2), .blue.opacity(0.02)],
                                        startPoint: .top,
                                        endPoint: .bottom
                                    )
                                )
                                .interpolationMethod(.monotone)
                            }

                            ForEach(samples) { s in
                                AreaMark(
                                    x: .value("时间", s.timestamp),
                                    y: .value("速度", Double(max(0, s.uploadSpeed))),
                                    series: .value("系列", "上传面积"),
                                    stacking: .unstacked
                                )
                                .foregroundStyle(
                                    .linearGradient(
                                        colors: [.green.opacity(0.22), .green.opacity(0.02)],
                                        startPoint: .top,
                                        endPoint: .bottom
                                    )
                                )
                                .interpolationMethod(.monotone)
                            }

                            ForEach(samples) { s in
                                LineMark(
                                    x: .value("时间", s.timestamp),
                                    y: .value("速度", Double(max(0, s.downloadSpeed)))
                                )
                                .foregroundStyle(by: .value("类型", "下载"))
                                .lineStyle(StrokeStyle(lineWidth: 2, lineCap: .round, lineJoin: .round))
                                .interpolationMethod(.monotone)
                            }

                            ForEach(samples) { s in
                                LineMark(
                                    x: .value("时间", s.timestamp),
                                    y: .value("速度", Double(max(0, s.uploadSpeed)))
                                )
                                .foregroundStyle(by: .value("类型", "上传"))
                                .lineStyle(StrokeStyle(lineWidth: 2, lineCap: .round, lineJoin: .round))
                                .interpolationMethod(.monotone)
                            }
                        }
                        .chartForegroundStyleScale([
                            "上传": Color.green,
                            "下载": Color.blue
                        ])
                        .chartYScale(domain: 0...yUpperBound)
                        .chartXScale(domain: firstTime...lastTime)
                        .chartPlotStyle { plotArea in
                            plotArea.clipped()
                        }
                        .chartLegend(position: .top, alignment: .trailing, spacing: 4)
                        .chartLegend(.visible)
                        .chartXAxis {
                            AxisMarks(values: .automatic(desiredCount: 4)) { _ in
                                AxisGridLine(stroke: StrokeStyle(lineWidth: 0.3))
                                AxisValueLabel(
                                    format: useSecondPrecision
                                        ? .dateTime.hour().minute().second()
                                        : .dateTime.hour().minute()
                                )
                                .font(.caption2.monospacedDigit())
                            }
                        }
                        .chartYAxis {
                            AxisMarks(position: .leading, values: .automatic(desiredCount: 3)) { value in
                                AxisGridLine(stroke: StrokeStyle(lineWidth: 0.3))
                                AxisValueLabel {
                                    if let v = value.as(Double.self) {
                                        Text(Formatters.speed(max(0, Int64(v.rounded()))))
                                            .font(.caption2.monospacedDigit())
                                    }
                                }
                            }
                        }
                        .frame(height: 140)
                    }
                }
            }
        }
    }

    private var trackerBarChartCard: some View {
        let sortField = BarChartSortField(rawValue: appState.settings.barChartSortFieldsIndex) ?? .torrentCount
        let buckets = cachedChartBuckets

        return GlassContentCard(cornerRadius: 22) {
            VStack(alignment: .leading, spacing: 10) {
                HStack {
                    Text(appState.settings.displayBarChartTrackers ? "站点分布图" : "状态分布图")
                        .font(.subheadline.weight(.semibold))
                    Spacer()
                    Button(appState.settings.displayBarChartTrackers ? "切至状态" : "切至站点") {
                        appState.settings.displayBarChartTrackers.toggle()
                        appState.saveSettings()
                    }
                    .font(.caption)
                    .buttonStyle(.glass)

                    Menu {
                        ForEach(BarChartSortField.allCases) { f in
                            Button {
                                appState.settings.barChartSortFieldsIndex = f.rawValue
                                appState.saveSettings()
                            } label: {
                                Label(f.displayName, systemImage: sortField == f ? "checkmark" : "")
                            }
                        }
                        Divider()
                        Button {
                            appState.settings.barChartReverseOrder.toggle()
                            appState.saveSettings()
                        } label: {
                            Label("反转排序", systemImage: appState.settings.barChartReverseOrder ? "checkmark" : "")
                        }
                    } label: {
                        Image(systemName: "arrow.up.arrow.down")
                            .font(.caption)
                    }
                    .buttonStyle(.glass)
                }

                if buckets.isEmpty {
                    Text("暂无图表数据")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                } else {
                    Chart(buckets) { bucket in
                        BarMark(
                            x: .value("指标", bucket.metricValue(for: sortField)),
                            y: .value("分类", bucket.label)
                        )
                        .foregroundStyle(appState.settings.accentColor.gradient)
                        .cornerRadius(6)
                        .annotation(position: .trailing) {
                            Text(chartMetricLabel(bucket, field: sortField))
                                .font(.caption2.monospacedDigit())
                                .foregroundStyle(.secondary)
                        }
                    }
                    .frame(height: CGFloat(max(120, buckets.count * 28)))
                }
            }
        }
    }

    private func chartMetricLabel(_ bucket: ChartBarBucket, field: BarChartSortField) -> String {
        switch field {
        case .torrentCount: "\(bucket.count)"
        case .totalSize: Formatters.bytes(bucket.totalSize)
        case .activeSpeed: Formatters.speed(bucket.activeSpeed)
        }
    }

    private var statusTabsStrip: some View {
        let visibleTabs = appState.settings.customStatusOrder.filter(\.isVisible)
        let counts = appState.statusTabCounts
        return ScrollView(.horizontal, showsIndicators: false) {
            GlassEffectContainer(spacing: 8) {
                HStack(spacing: 8) {
                    ForEach(visibleTabs) { cfg in
                        let count = counts[cfg.key] ?? 0
                        Button {
                            withAnimation(.snappy) {
                                appState.selectedStatusTab = cfg.key
                            }
                        } label: {
                            GlassChip(
                                title: "\(cfg.key.displayName) \(count)",
                                isSelected: appState.selectedStatusTab == cfg.key,
                                accent: appState.settings.accentColor
                            )
                            .glassEffectID("tab_\(cfg.key.rawValue)", in: chipNamespace)
                        }
                        .buttonStyle(.plain)
                    }
                }
            }
            .padding(.vertical, 2)
        }
    }

    private var trackerDiagnosticsBannerCard: some View {
        let suspected = appState.scopedSuspectedRedTorrentCount
        let hasDiagnosed = !appState.diagnosedIssueIDs.isEmpty
        return GlassContentCard(cornerRadius: 16, tint: .red.opacity(0.12)) {
            HStack(spacing: 10) {
                Image(systemName: "stethoscope")
                    .font(.title3)
                    .foregroundStyle(.red)
                VStack(alignment: .leading, spacing: 2) {
                    Text("红种与 Tracker 异常诊断")
                        .font(.caption.weight(.bold))
                    Text(suspected > 0
                         ? "有 \(suspected) 个任务疑似红种或报错，点此排查原因并批量处理"
                         : "部分 PT 红种在列表里只显示等待做种，进入诊断可查出具体的 Tracker 报错")
                        .font(.caption2)
                        .foregroundStyle(.secondary)
                        .lineLimit(2)
                }
                Spacer(minLength: 4)
                HStack(spacing: 6) {
                    if suspected > 0 || hasDiagnosed {
                        Button {
                            appState.applyQuickTrackerIssueFilter()
                        } label: {
                            Text("筛选红种")
                                .font(.caption.weight(.semibold))
                        }
                        .buttonStyle(.glass)
                    }
                    Button {
                        appState.openTrackerDiagnostics(serverID: appState.selectedServerID, autoScan: true)
                    } label: {
                        Text("去诊断")
                            .font(.caption.weight(.semibold))
                    }
                    .buttonStyle(.glassProminent)
                    .tint(.red)
                }
            }
        }
    }

    @ViewBuilder
    private func torrentRowContainer(_ torrent: TorrentItem) -> some View {
        let isMultiSelect = appState.isMultiSelectMode
        let isSelected = isMultiSelect && appState.selectedTorrentIDs.contains(torrent.id)
        let diagnostic = appState.diagnosedIssueByTorrentID[torrent.id]
        let hrEvaluation: HRGuardEngine.HREvaluation? = {
            guard appState.settings.showHRBadgesInList, appState.hrRuleIndex.hasRules else { return nil }
            let eval = appState.evaluateHR(for: torrent)
            return eval.state == .untracked ? nil : eval
        }()
        SwipeToDeleteRow(
            itemID: torrent.id,
            openedID: $openedSwipeTorrentID,
            isMultiSelectMode: isMultiSelect,
            scrollTracker: scrollTracker,
            onTap: {
                appState.openTorrentDetail(torrent.id)
            },
            onMultiSelectToggle: {
                if appState.selectedTorrentIDs.contains(torrent.id) {
                    appState.selectedTorrentIDs.remove(torrent.id)
                } else {
                    appState.selectedTorrentIDs.insert(torrent.id)
                }
            },
            onLongPressMultiSelect: {
                withAnimation(.snappy(duration: 0.22)) {
                    openedSwipeTorrentID = nil
                    appState.isMultiSelectMode = true
                    appState.selectedTorrentIDs.insert(torrent.id)
                }
            },
            onDelete: {
                prepareSingleDeleteDialog(for: torrent)
            }
        ) {
            TorrentRowCard(
                torrent: torrent,
                isMultiSelectMode: isMultiSelect,
                isSelected: isSelected,
                diagnostic: diagnostic,
                hrEvaluation: hrEvaluation
            )
            .equatable()
        }
    }

    private func prepareSingleDeleteDialog(for torrent: TorrentItem) {
        singleDeletePrepTask?.cancel()
        singleDeleteHRWarning = appState.summarizeDeleteRisk(for: [torrent])
        let serverPool = appState.torrentsByServer[torrent.serverID] ?? []
        if serverPool.count <= 200 {
            singleDeleteCrossSeedCount = TorrentEngine.findCrossSeeds(for: [torrent], within: serverPool).count
            torrentPendingSingleDelete = torrent
            return
        }
        singleDeletePrepTask = Task {
            let count = await Task.detached(priority: .userInitiated) {
                TorrentEngine.findCrossSeeds(for: [torrent], within: serverPool).count
            }.value
            guard !Task.isCancelled else { return }
            singleDeleteCrossSeedCount = count
            torrentPendingSingleDelete = torrent
        }
    }

    private var noServerEmptyCard: some View {
        GlassContentCard(cornerRadius: 24) {
            VStack(spacing: 14) {
                Image("empty")
                    .resizable()
                    .scaledToFit()
                    .frame(height: 150)
                Text("尚未添加下载服务器")
                    .font(.headline)
                Text("添加 qBittorrent 或 Transmission 服务器后即可管理种子")
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
                    .multilineTextAlignment(.center)
                Button {
                    appState.openServersManagement()
                } label: {
                    Label("前往添加服务器", systemImage: "plus.circle.fill")
                }
                .buttonStyle(.glassProminent)
            }
            .frame(maxWidth: .infinity)
            .padding(.vertical, 16)
        }
    }

    private var noTorrentsEmptyCard: some View {
        GlassContentCard(cornerRadius: 24) {
            VStack(spacing: 12) {
                Image("empty")
                    .resizable()
                    .scaledToFit()
                    .frame(height: 130)
                Text("未获取到匹配种子")
                    .font(.headline)
                if !appState.settings.savedFilter.isEmpty || !appState.searchText.isEmpty {
                    Button("清除筛选与搜索") {
                        appState.searchText = ""
                        appState.settings.savedFilter.clear()
                        appState.selectedStatusTab = .all
                        appState.saveSettings()
                    }
                    .buttonStyle(.glass)
                }
            }
            .frame(maxWidth: .infinity)
            .padding(.vertical, 14)
        }
    }
}

@MainActor
private final class ScrollInteractionTracker {
    var isScrolling: Bool = false
}

#if canImport(UIKit)
@MainActor
private final class TorrentRowTouchGestureRecognizer: UIGestureRecognizer {
    var isMultiSelectMode: Bool = false {
        didSet {
            if oldValue != isMultiSelectMode {
                abortActiveGesture(settleSwipe: false, notifyCallbacks: false)
            }
        }
    }
    var isRowOpened: Bool = false
    var hasAnyOpenSwipe: Bool = false
    var isListScrollingProvider: () -> Bool = { false }
    var onArmedChange: (Bool) -> Void = { _ in }
    var onLongPressHaptic: () -> Void = {}
    var onBeganHorizontalSwipe: () -> Void = {}
    var onLiveOffsetChange: (CGFloat?) -> Void = { _ in }
    var onEndAction: (TorrentRowGestureStateMachine.EndAction) -> Void = { _ in }

    private var machine = TorrentRowGestureStateMachine()
    private var activeTouch: UITouch? = nil
    private var startWindowLocation: CGPoint = .zero
    private var lastWindowX: CGFloat = 0
    private var lastSampleTimestamp: TimeInterval = 0
    private var velocityX: Double = 0
    private var isLongPressArmed: Bool = false
    private var gestureSessionID: Int = 0
    private var longPressTask: Task<Void, Never>? = nil

    var isHorizontalSwipeActive: Bool {
        machine.phase == .horizontalSwipe
    }

    override init(target: Any?, action: Selector?) {
        super.init(target: target, action: action)
        cancelsTouchesInView = false
        delaysTouchesBegan = false
        delaysTouchesEnded = false
    }

    private func currentIsScrolling() -> Bool {
        if isListScrollingProvider() {
            return true
        }
        var ancestor = view?.superview
        while let current = ancestor {
            if let scrollView = current as? UIScrollView,
               scrollView.isDragging || scrollView.isDecelerating {
                return true
            }
            ancestor = current.superview
        }
        return false
    }

    func abortActiveGesture(settleSwipe: Bool, notifyCallbacks: Bool = true) {
        cancelLongPressTimer()
        if isLongPressArmed {
            isLongPressArmed = false
            if notifyCallbacks {
                onArmedChange(false)
            }
        }
        let hadActive = activeTouch != nil || machine.phase != .idle || state == .began || state == .changed
        guard hadActive else { return }

        let wasHorizontal = (machine.phase == .horizontalSwipe)
        if machine.phase != .idle {
            let action = machine.cancel()
            if notifyCallbacks {
                if settleSwipe && wasHorizontal {
                    onEndAction(action)
                } else {
                    onLiveOffsetChange(nil)
                }
            }
        }
        activeTouch = nil
        velocityX = 0
        if state == .possible {
            state = .failed
        } else if state == .began || state == .changed {
            state = .cancelled
        }
    }

    override func touchesBegan(_ touches: Set<UITouch>, with event: UIEvent) {
        super.touchesBegan(touches, with: event)
        guard activeTouch == nil, let touch = touches.first else { return }

        let location = touch.location(in: nil)
        let timestamp = touch.timestamp
        let scrolling = currentIsScrolling()

        activeTouch = touch
        startWindowLocation = location
        lastWindowX = location.x
        lastSampleTimestamp = timestamp
        velocityX = 0
        gestureSessionID &+= 1
        let session = gestureSessionID

        machine.begin(
            at: timestamp,
            isRowOpened: isRowOpened,
            hasAnyOpenSwipe: hasAnyOpenSwipe,
            isListScrolling: scrolling,
            isMultiSelectMode: isMultiSelectMode
        )

        if !isMultiSelectMode && !hasAnyOpenSwipe && !scrolling {
            scheduleLongPressTimer(for: session, startTimestamp: timestamp)
        }
        // 保持 .possible 状态：不抢占触摸，保证 ScrollView 纵向滚动零阻尼
    }

    override func touchesMoved(_ touches: Set<UITouch>, with event: UIEvent) {
        super.touchesMoved(touches, with: event)
        guard let touch = activeTouch, touches.contains(touch) else { return }

        if machine.phase != .horizontalSwipe && currentIsScrolling() {
            abortActiveGesture(settleSwipe: false)
            return
        }

        let location = touch.location(in: nil)
        let timestamp = touch.timestamp
        let dx = Double(location.x - startWindowLocation.x)
        let dy = Double(location.y - startWindowLocation.y)
        let dt = timestamp - lastSampleTimestamp
        if dt > 0.001 {
            let instantVx = Double(location.x - lastWindowX) / dt
            velocityX = velocityX == 0 ? instantVx : (velocityX * 0.35 + instantVx * 0.65)
            lastWindowX = location.x
            lastSampleTimestamp = timestamp
        }

        let move = machine.update(dx: dx, dy: dy, at: timestamp)

        if move.didInvalidateStationary {
            cancelLongPressTimer()
        }
        if move.armedLongPress && !isLongPressArmed {
            isLongPressArmed = true
            onArmedChange(true)
            onLongPressHaptic()
        } else if move.disarmedLongPress && isLongPressArmed {
            isLongPressArmed = false
            onArmedChange(false)
        }

        if move.beganHorizontalSwipe {
            onBeganHorizontalSwipe()
        }

        if move.isHorizontalSwipe {
            if let offset = move.liveOffset {
                onLiveOffsetChange(CGFloat(offset))
            }
            if state == .possible {
                state = .began
            } else if state == .began || state == .changed {
                state = .changed
            }
        } else if machine.phase == .verticalOrIgnored {
            cancelLongPressTimer()
            if isLongPressArmed {
                isLongPressArmed = false
                onArmedChange(false)
            }
            machine.reset()
            activeTouch = nil
            velocityX = 0
            state = .failed
        }
    }

    override func touchesEnded(_ touches: Set<UITouch>, with event: UIEvent) {
        super.touchesEnded(touches, with: event)
        guard let touch = activeTouch, touches.contains(touch) else { return }

        cancelLongPressTimer()
        if isLongPressArmed {
            isLongPressArmed = false
            onArmedChange(false)
        }

        let location = touch.location(in: nil)
        let timestamp = touch.timestamp
        let dx = Double(location.x - startWindowLocation.x)
        let dy = Double(location.y - startWindowLocation.y)
        let wasHorizontal = (machine.phase == .horizontalSwipe)
        let predictedDx = wasHorizontal
            ? dx + velocityX * TorrentRowGesturePolicy.velocityProjectionSeconds
            : dx
        let cancelledByScroll = !wasHorizontal && currentIsScrolling()

        let action = machine.end(
            dx: dx,
            dy: dy,
            predictedDx: predictedDx,
            at: timestamp,
            wasCancelled: cancelledByScroll
        )
        activeTouch = nil
        velocityX = 0

        if action != .none {
            state = .ended
            onEndAction(action)
        } else {
            state = (state == .began || state == .changed) ? .ended : .failed
            onLiveOffsetChange(nil)
        }
    }

    override func touchesCancelled(_ touches: Set<UITouch>, with event: UIEvent) {
        super.touchesCancelled(touches, with: event)
        guard let touch = activeTouch, touches.contains(touch) else { return }
        abortActiveGesture(settleSwipe: true)
    }

    override func reset() {
        super.reset()
        cancelLongPressTimer()
        if isLongPressArmed {
            isLongPressArmed = false
            onArmedChange(false)
        }
        if machine.phase != .idle {
            let wasHorizontal = (machine.phase == .horizontalSwipe)
            let action = machine.cancel()
            if wasHorizontal {
                onEndAction(action)
            } else {
                onLiveOffsetChange(nil)
            }
        }
        activeTouch = nil
        velocityX = 0
    }

    private func scheduleLongPressTimer(for session: Int, startTimestamp: TimeInterval) {
        longPressTask?.cancel()
        longPressTask = Task { @MainActor [weak self] in
            try? await Task.sleep(for: .seconds(TorrentRowGesturePolicy.longPressThreshold))
            guard let self, !Task.isCancelled, self.gestureSessionID == session else { return }
            guard !self.currentIsScrolling() else {
                self.abortActiveGesture(settleSwipe: false)
                return
            }
            let now = max(ProcessInfo.processInfo.systemUptime, startTimestamp + TorrentRowGesturePolicy.longPressThreshold)
            if self.machine.armLongPressIfEligible(at: now) {
                self.isLongPressArmed = true
                self.onArmedChange(true)
                self.onLongPressHaptic()
            }
        }
    }

    private func cancelLongPressTimer() {
        longPressTask?.cancel()
        longPressTask = nil
    }
}

private struct TorrentRowGestureRepresentable: UIGestureRecognizerRepresentable {
    let isMultiSelectMode: Bool
    let isRowOpened: Bool
    let hasAnyOpenSwipe: Bool
    let scrollTracker: ScrollInteractionTracker
    let onArmedChange: (Bool) -> Void
    let onLongPressHaptic: () -> Void
    let onBeganHorizontalSwipe: () -> Void
    let onLiveOffsetChange: (CGFloat?) -> Void
    let onEndAction: (TorrentRowGestureStateMachine.EndAction) -> Void

    @MainActor
    final class Coordinator: NSObject, UIGestureRecognizerDelegate {
        func gestureRecognizer(
            _ gestureRecognizer: UIGestureRecognizer,
            shouldRecognizeSimultaneouslyWith otherGestureRecognizer: UIGestureRecognizer
        ) -> Bool {
            guard let rowGR = gestureRecognizer as? TorrentRowTouchGestureRecognizer else {
                return true
            }
            return !rowGR.isHorizontalSwipeActive
        }
    }

    func makeCoordinator(converter: CoordinateSpaceConverter) -> Coordinator {
        Coordinator()
    }

    func makeUIGestureRecognizer(context: Context) -> TorrentRowTouchGestureRecognizer {
        let recognizer = TorrentRowTouchGestureRecognizer(target: nil, action: nil)
        recognizer.delegate = context.coordinator
        configure(recognizer)
        return recognizer
    }

    func updateUIGestureRecognizer(_ recognizer: TorrentRowTouchGestureRecognizer, context: Context) {
        configure(recognizer)
    }

    func handleUIGestureRecognizerAction(_ recognizer: TorrentRowTouchGestureRecognizer, context: Context) {}

    private func configure(_ recognizer: TorrentRowTouchGestureRecognizer) {
        recognizer.isMultiSelectMode = isMultiSelectMode
        recognizer.isRowOpened = isRowOpened
        recognizer.hasAnyOpenSwipe = hasAnyOpenSwipe
        recognizer.isListScrollingProvider = { [scrollTracker] in
            scrollTracker.isScrolling
        }
        recognizer.onArmedChange = onArmedChange
        recognizer.onLongPressHaptic = onLongPressHaptic
        recognizer.onBeganHorizontalSwipe = onBeganHorizontalSwipe
        recognizer.onLiveOffsetChange = onLiveOffsetChange
        recognizer.onEndAction = onEndAction
    }
}
#endif

private struct SwipeToDeleteRow<Content: View>: View {
    let itemID: String
    @Binding var openedID: String?
    let isMultiSelectMode: Bool
    let scrollTracker: ScrollInteractionTracker
    let onTap: () -> Void
    let onMultiSelectToggle: () -> Void
    let onLongPressMultiSelect: () -> Void
    let onDelete: () -> Void
    @ViewBuilder let content: () -> Content

    private let actionWidth: CGFloat = CGFloat(TorrentRowGesturePolicy.actionWidth)
    private let actionGap: CGFloat = 8

    @Environment(\.accessibilityReduceTransparency) private var reduceTransparency
    @State private var liveOffset: CGFloat? = nil
    @State private var isLongPressArmed: Bool = false
    @State private var longPressHapticToken: Int = 0

    private var isOpened: Bool {
        !isMultiSelectMode && openedID == itemID
    }

    private var hasAnyOpenSwipe: Bool {
        !isMultiSelectMode && openedID != nil
    }

    private var effectiveOffset: CGFloat {
        if isMultiSelectMode {
            return 0
        }
        if let liveOffset {
            return liveOffset
        }
        return isOpened ? -actionWidth : 0
    }

    var body: some View {
        let revealWidth = max(0, -effectiveOffset)
        let slotWidth = max(0, revealWidth - actionGap)
        let progress = min(1, max(0, revealWidth / actionWidth))

        ZStack {
            content()
                .scaleEffect(isLongPressArmed ? 0.985 : 1.0)
                .overlay {
                    if isLongPressArmed {
                        RoundedRectangle(cornerRadius: 18, style: .continuous)
                            .strokeBorder(Color.accentColor.opacity(0.85), lineWidth: 2)
                            .allowsHitTesting(false)
                    }
                }
                .contentShape(RoundedRectangle(cornerRadius: 18, style: .continuous))
                .offset(x: effectiveOffset)
                #if canImport(UIKit)
                .gesture(
                    TorrentRowGestureRepresentable(
                        isMultiSelectMode: isMultiSelectMode,
                        isRowOpened: isOpened,
                        hasAnyOpenSwipe: hasAnyOpenSwipe,
                        scrollTracker: scrollTracker,
                        onArmedChange: { armed in
                            if isLongPressArmed != armed {
                                withAnimation(.easeOut(duration: armed ? 0.14 : 0.12)) {
                                    isLongPressArmed = armed
                                }
                            }
                        },
                        onLongPressHaptic: {
                            longPressHapticToken &+= 1
                        },
                        onBeganHorizontalSwipe: {
                            if let existing = openedID, existing != itemID {
                                withAnimation(.spring(response: 0.25, dampingFraction: 0.86)) {
                                    openedID = nil
                                }
                            }
                        },
                        onLiveOffsetChange: { offset in
                            liveOffset = offset
                        },
                        onEndAction: { action in
                            applyEndAction(action)
                        }
                    )
                )
                #endif
                .accessibilityAction(named: isMultiSelectMode ? "切换选中状态" : "加入批量多选") {
                    if isMultiSelectMode {
                        onMultiSelectToggle()
                    } else {
                        onLongPressMultiSelect()
                    }
                }
                .accessibilityAction(named: "删除种子") {
                    onDelete()
                }
        }
        .overlay(alignment: .trailing) {
            if !isMultiSelectMode && slotWidth > 4 {
                Button(role: .destructive) {
                    withAnimation(.spring(response: 0.26, dampingFraction: 0.86)) {
                        openedID = nil
                        liveOffset = nil
                    }
                    onDelete()
                } label: {
                    VStack(spacing: 4) {
                        Image(systemName: "trash.fill")
                            .font(.body.weight(.semibold))
                        Text("删除")
                            .font(.caption.weight(.semibold))
                            .lineLimit(1)
                            .fixedSize()
                    }
                    .foregroundStyle(.white)
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                    .background {
                        if reduceTransparency {
                            RoundedRectangle(cornerRadius: 18, style: .continuous)
                                .fill(Color.red.gradient)
                        } else {
                            Color.clear
                                .glassEffect(.regular.tint(.red).interactive(), in: RoundedRectangle(cornerRadius: 18, style: .continuous))
                        }
                    }
                }
                .buttonStyle(.plain)
                .frame(width: slotWidth)
                .opacity(progress)
                .clipped()
                .accessibilityLabel("删除种子")
            }
        }
        .animation(.spring(response: 0.28, dampingFraction: 0.84), value: isOpened)
        .sensoryFeedback(.impact(weight: .medium), trigger: longPressHapticToken)
        .onChange(of: isMultiSelectMode) { _, multiSelect in
            if multiSelect {
                if isLongPressArmed {
                    withAnimation(.easeOut(duration: 0.12)) {
                        isLongPressArmed = false
                    }
                }
                if liveOffset != nil {
                    withAnimation(.spring(response: 0.24, dampingFraction: 0.86)) {
                        liveOffset = nil
                    }
                }
            }
        }
        .onDisappear {
            isLongPressArmed = false
            liveOffset = nil
        }
    }

    private func applyEndAction(_ action: TorrentRowGestureStateMachine.EndAction) {
        switch action {
        case .none:
            if liveOffset != nil {
                withAnimation(.spring(response: 0.28, dampingFraction: 0.84)) {
                    liveOffset = nil
                }
            }
        case .openDetail:
            liveOffset = nil
            onTap()
        case .toggleSelection:
            liveOffset = nil
            onMultiSelectToggle()
        case .closeOpenedSwipe:
            withAnimation(.spring(response: 0.25, dampingFraction: 0.86)) {
                openedID = nil
                liveOffset = nil
            }
        case .enterMultiSelect:
            liveOffset = nil
            onLongPressMultiSelect()
        case .settleSwipe(let shouldOpen):
            withAnimation(.spring(response: 0.28, dampingFraction: 0.84)) {
                if shouldOpen {
                    openedID = itemID
                } else if openedID == itemID {
                    openedID = nil
                }
                liveOffset = nil
            }
        }
    }
}

private struct StatMiniItem: View {
    let title: String
    let value: String

    var body: some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(title)
                .font(.caption2)
                .foregroundStyle(.secondary)
            Text(value)
                .font(.caption.weight(.semibold).monospacedDigit())
        }
    }
}

private struct SingleDeleteConfirmSheetView: View {
    let target: TorrentItem
    let crossSeedCount: Int
    let hrSummary: HRGuardEngine.HRDeleteWarningSummary
    let onCancel: () -> Void
    let onDeleteTorrentOnly: () -> Void
    let onDeleteWithFiles: () -> Void
    let onDeleteWithCrossSeeds: () -> Void

    var body: some View {
        NavigationStack {
            Form {
                if hrSummary.hasRisk {
                    Section {
                        HRDeleteWarningBanner(summary: hrSummary)
                            .listRowInsets(EdgeInsets(top: 0, leading: 0, bottom: 0, trailing: 0))
                            .listRowBackground(Color.clear)
                    }
                }

                Section("待删除种子") {
                    VStack(alignment: .leading, spacing: 6) {
                        Text(target.name)
                            .font(.subheadline.weight(.semibold))
                            .lineLimit(3)
                        HStack(spacing: 8) {
                            Text(Formatters.bytes(target.size))
                                .font(.caption.monospacedDigit())
                                .foregroundStyle(.secondary)
                            if !target.trackerDomain.isEmpty && target.trackerDomain != "无 Tracker" {
                                Text("· \(target.trackerDomain)")
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                                    .lineLimit(1)
                            }
                        }
                    }

                    if crossSeedCount > 0 {
                        HStack(alignment: .top, spacing: 8) {
                            Image(systemName: "link.circle.fill")
                                .foregroundStyle(.orange)
                                .font(.subheadline)
                                .padding(.top, 1)
                            Text("检测到 \(crossSeedCount) 个关联辅种：选择“无辅种时删除文件”时，辅种保护会自动保留共享数据文件。")
                                .font(.caption)
                                .foregroundStyle(.secondary)
                                .fixedSize(horizontal: false, vertical: true)
                        }
                    }
                }

                Section("删除操作") {
                    Button("仅删除种子（保留文件）", action: onDeleteTorrentOnly)

                    Button(
                        crossSeedCount > 0
                            ? "无辅种时删除文件（另有辅种 \(crossSeedCount)）"
                            : "删除种子并删除文件",
                        role: .destructive,
                        action: onDeleteWithFiles
                    )

                    if crossSeedCount > 0 {
                        Button(
                            "同时删除辅种与文件（共 \(crossSeedCount + 1) 个）",
                            role: .destructive,
                            action: onDeleteWithCrossSeeds
                        )
                    }
                }
            }
            .navigationTitle("删除种子")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("取消", action: onCancel)
                }
            }
        }
        .presentationDetents([.medium, .large])
    }
}

struct TorrentRowCard: View, Equatable {
    let torrent: TorrentItem
    let isMultiSelectMode: Bool
    let isSelected: Bool
    let diagnostic: TorrentTrackerDiagnostic?
    let hrEvaluation: HRGuardEngine.HREvaluation?

    init(
        torrent: TorrentItem,
        isMultiSelectMode: Bool,
        isSelected: Bool,
        diagnostic: TorrentTrackerDiagnostic? = nil,
        hrEvaluation: HRGuardEngine.HREvaluation? = nil
    ) {
        self.torrent = torrent
        self.isMultiSelectMode = isMultiSelectMode
        self.isSelected = isSelected
        self.diagnostic = diagnostic
        self.hrEvaluation = hrEvaluation
    }

    nonisolated static func == (lhs: TorrentRowCard, rhs: TorrentRowCard) -> Bool {
        lhs.isMultiSelectMode == rhs.isMultiSelectMode
            && lhs.isSelected == rhs.isSelected
            && lhs.diagnostic == rhs.diagnostic
            && lhs.hrEvaluation == rhs.hrEvaluation
            && lhs.torrent == rhs.torrent
    }

    private static func formatRatio2(_ ratio: Double) -> String {
        guard ratio.isFinite, abs(ratio) < 1e14 else {
            return ratio.isFinite ? String(format: "%.2f", ratio) : "0.00"
        }
        let scaled = Int64((ratio * 100.0).rounded())
        let sign = scaled < 0 ? "-" : ""
        let absVal = abs(scaled)
        let whole = absVal / 100
        let frac = absVal % 100
        return frac < 10 ? "\(sign)\(whole).0\(frac)" : "\(sign)\(whole).\(frac)"
    }

    var body: some View {
        GlassContentCard(cornerRadius: 18, tint: isSelected ? Color.accentColor.opacity(0.16) : nil, isSelected: isSelected) {
            HStack(spacing: 10) {
                if isMultiSelectMode {
                    Image(systemName: isSelected ? "checkmark.circle.fill" : "circle")
                        .font(.title3)
                        .foregroundStyle(isSelected ? Color.accentColor : Color.secondary)
                }

                VStack(alignment: .leading, spacing: 7) {
                    HStack(alignment: .top, spacing: 6) {
                        Image(systemName: torrent.state.systemImage)
                            .foregroundStyle(torrent.state.tintColor)
                            .font(.subheadline)
                        Text(torrent.name)
                            .font(.subheadline.weight(.semibold))
                            .lineLimit(2)
                            .multilineTextAlignment(.leading)
                        Spacer(minLength: 4)
                        Text(torrent.state.displayName)
                            .font(.caption2.weight(.semibold))
                            .padding(.horizontal, 7)
                            .padding(.vertical, 3)
                            .background(torrent.state.tintColor.opacity(0.16), in: Capsule())
                            .foregroundStyle(torrent.state.tintColor)
                    }

                    ProgressView(value: min(max(torrent.progress, 0), 1))
                        .tint(torrent.state.tintColor)

                    HStack(spacing: 10) {
                        Text("\(Formatters.bytes(torrent.size)) · \(Int(torrent.progress * 100))%")
                            .font(.caption2.monospacedDigit())
                            .foregroundStyle(.secondary)

                        Spacer()

                        if torrent.upSpeed > 0 {
                            Text("↑ \(Formatters.speed(torrent.upSpeed))")
                                .font(.caption2.weight(.semibold).monospacedDigit())
                                .foregroundStyle(.green)
                        }
                        if torrent.dlSpeed > 0 {
                            Text("↓ \(Formatters.speed(torrent.dlSpeed))")
                                .font(.caption2.weight(.semibold).monospacedDigit())
                                .foregroundStyle(.blue)
                        }
                        if torrent.dlSpeed == 0 && torrent.upSpeed == 0 {
                            Text("R: \(Self.formatRatio2(torrent.ratio))")
                                .font(.caption2.monospacedDigit())
                                .foregroundStyle(.secondary)
                        }
                    }

                    let activeHREvaluation: HRGuardEngine.HREvaluation? = {
                        guard let hrEvaluation, hrEvaluation.state != .untracked else { return nil }
                        return hrEvaluation
                    }()

                    if activeHREvaluation != nil || diagnostic != nil || !torrent.trackerDomain.isEmpty || !torrent.category.isEmpty || !torrent.tags.isEmpty {
                        HStack(spacing: 6) {
                            if let eval = activeHREvaluation {
                                HRStatusBadge(evaluation: eval, compact: true)
                                    .equatable()
                                    .fixedSize(horizontal: true, vertical: false)
                                    .layoutPriority(2)
                            }
                            if let diag = diagnostic {
                                let badgeColor: Color = diag.isHardRed ? .red : .orange
                                let badgePrefix = diag.isHardRed ? "红种" : "辅报错"
                                Text("\(badgePrefix) · \(diag.primaryCategory.shortTitle)")
                                    .font(.caption2.weight(.semibold))
                                    .padding(.horizontal, 6)
                                    .padding(.vertical, 2)
                                    .background(badgeColor.opacity(0.16), in: Capsule())
                                    .foregroundStyle(badgeColor)
                                    .lineLimit(1)
                                    .layoutPriority(1)
                            }
                            if !torrent.trackerDomain.isEmpty && torrent.trackerDomain != "无 Tracker" {
                                Text(torrent.trackerDomain)
                                    .font(.caption2)
                                    .padding(.horizontal, 6)
                                    .padding(.vertical, 2)
                                    .background(.quaternary, in: Capsule())
                                    .lineLimit(1)
                            }
                            if !torrent.category.isEmpty {
                                Text(torrent.category)
                                    .font(.caption2)
                                    .padding(.horizontal, 6)
                                    .padding(.vertical, 2)
                                    .background(.blue.opacity(0.14), in: Capsule())
                                    .foregroundStyle(.blue)
                                    .lineLimit(1)
                            }
                            ForEach(torrent.tags.prefix(2), id: \.self) { tag in
                                Text(tag)
                                    .font(.caption2)
                                    .padding(.horizontal, 6)
                                    .padding(.vertical, 2)
                                    .background(.purple.opacity(0.14), in: Capsule())
                                    .foregroundStyle(.purple)
                                    .lineLimit(1)
                            }
                            Spacer(minLength: 4)
                            if torrent.eta > 0 && torrent.eta < 8_640_000 {
                                Text("ETA \(Formatters.duration(torrent.eta))")
                                    .font(.caption2.monospacedDigit())
                                    .foregroundStyle(.secondary)
                                    .fixedSize(horizontal: true, vertical: false)
                            }
                        }
                    }
                }
            }
        }
    }
}

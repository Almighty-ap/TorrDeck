import SwiftUI

struct TrackerDiagnosticsView: View {
    @Environment(AppState.self) private var appState

    enum GroupingTab: String, CaseIterable, Identifiable {
        case byCategory = "按报错原因"
        case bySite = "按 Tracker 站点"
        var id: String { rawValue }
    }

    struct DetailPresentation: Identifiable {
        let id = UUID()
        let title: String
        let subtitle: String
        let items: [TorrentTrackerDiagnostic]
        let defaultRewriteMode: TrackerRewriteMode
        let prefillHost: String
    }

    struct RewritePresentation: Identifiable {
        let id = UUID()
        let title: String
        let items: [TorrentTrackerDiagnostic]
        let initialMode: TrackerRewriteMode
        let prefillHost: String
    }

    struct SafeDeletePresentation: Identifiable {
        let id = UUID()
        let title: String
        let items: [TorrentTrackerDiagnostic]
    }

    private static let sitePageSize = 25

    @State private var groupingTab: GroupingTab = .byCategory
    @State private var displayedSiteCount: Int = 25
    @State private var detailPresentation: DetailPresentation? = nil
    @State private var rewritePresentation: RewritePresentation? = nil
    @State private var safeDeletePresentation: SafeDeletePresentation? = nil
    @State private var isExecutingAction: Bool = false
    @Namespace private var scopeChipNamespace

    var body: some View {
        ScrollView {
            LazyVStack(spacing: 12) {
                if appState.servers.isEmpty {
                    noServerEmptyCard
                } else {
                    serverScopeStrip
                    healthHeroCard

                    if let error = appState.trackerScanError, !error.isEmpty {
                        scanErrorCard(error)
                    }

                    if let summary = appState.trackerDiagnosticSummary {
                        if let unregistered = summary.unregisteredGroup, !unregistered.items.isEmpty {
                            unregisteredQuickRescueCard(unregistered)
                        }

                        if summary.allIssues.isEmpty {
                            allHealthyCard(summary)
                        } else {
                            groupingModePicker(summary)
                            if groupingTab == .byCategory {
                                ForEach(summary.issueGroups) { group in
                                    issueGroupCard(group)
                                }
                            } else {
                                let visibleSites = Array(summary.siteHealthList.prefix(displayedSiteCount))
                                ForEach(visibleSites) { site in
                                    siteHealthCard(site)
                                        .onAppear {
                                            if site.id == visibleSites.last?.id,
                                               displayedSiteCount < summary.siteHealthList.count {
                                                displayedSiteCount = min(
                                                    summary.siteHealthList.count,
                                                    displayedSiteCount + Self.sitePageSize
                                                )
                                            }
                                        }
                                }
                                if displayedSiteCount < summary.siteHealthList.count {
                                    Button {
                                        displayedSiteCount = min(
                                            summary.siteHealthList.count,
                                            displayedSiteCount + Self.sitePageSize
                                        )
                                    } label: {
                                        Text("已显示 \(visibleSites.count) / \(summary.siteHealthList.count) 个站点 · 点击加载更多")
                                            .font(.caption.weight(.semibold))
                                            .frame(maxWidth: .infinity)
                                            .padding(.vertical, 6)
                                    }
                                    .buttonStyle(.glass)
                                }
                            }
                        }
                    } else if !appState.isScanningTrackers {
                        notScannedYetCard
                    }
                }
            }
            .padding(.horizontal, 14)
            .padding(.top, 8)
            .padding(.bottom, 28)
        }
        .scrollEdgeEffectStyle(.soft, for: .vertical)
        .refreshable {
            appState.startTrackerDiagnosticsScan()
        }
        .navigationTitle("红种与 Tracker 诊断")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItemGroup(placement: .topBarTrailing) {
                if appState.isScanningTrackers {
                    Button {
                        appState.cancelTrackerDiagnosticsScan()
                    } label: {
                        Image(systemName: "stop.circle.fill")
                            .foregroundStyle(.red)
                    }
                    .accessibilityLabel("停止扫描")
                } else {
                    Button {
                        appState.startTrackerDiagnosticsScan()
                    } label: {
                        Image(systemName: "arrow.clockwise")
                    }
                    .disabled(appState.servers.isEmpty || isExecutingAction)
                    .accessibilityLabel("重新扫描")
                }
            }
        }
        .sheet(item: $detailPresentation) { payload in
            DiagnosticGroupDetailSheet(
                title: payload.title,
                subtitle: payload.subtitle,
                items: payload.items,
                onReannounce: { selected in
                    Task {
                        isExecutingAction = true
                        await appState.batchReannounceDiagnosticItems(selected)
                        isExecutingAction = false
                    }
                },
                onOpenRewrite: { selected in
                    detailPresentation = nil
                    Task { @MainActor in
                        try? await Task.sleep(for: .milliseconds(250))
                        rewritePresentation = RewritePresentation(
                            title: payload.title,
                            items: selected,
                            initialMode: payload.defaultRewriteMode,
                            prefillHost: payload.prefillHost
                        )
                    }
                },
                onOpenSafeDelete: { selected in
                    detailPresentation = nil
                    Task { @MainActor in
                        try? await Task.sleep(for: .milliseconds(250))
                        safeDeletePresentation = SafeDeletePresentation(
                            title: payload.title,
                            items: selected
                        )
                    }
                }
            )
        }
        .sheet(item: $rewritePresentation) { payload in
            TrackerRewriteRescueSheet(
                title: payload.title,
                items: payload.items,
                initialMode: payload.initialMode,
                prefillHost: payload.prefillHost
            )
        }
        .sheet(item: $safeDeletePresentation) { payload in
            DiagnosticSafeDeleteSheet(
                title: payload.title,
                items: payload.items
            )
        }
        .task {
            appState.acknowledgeTrackerDiagnostics()
            if !appState.servers.isEmpty && appState.trackerDiagnosticSummary == nil && !appState.isScanningTrackers {
                appState.startTrackerDiagnosticsScan()
            }
        }
        .onChange(of: appState.trackerDiagnosticSummary?.scannedAt) { _, _ in
            appState.acknowledgeTrackerDiagnostics()
        }
    }

    // MARK: - Server Scope Strip

    private var serverScopeStrip: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            GlassEffectContainer(spacing: 8) {
                HStack(spacing: 8) {
                    Button {
                        if appState.trackerDiagnosticsServerFilterID != nil {
                            appState.trackerDiagnosticsServerFilterID = nil
                            appState.startTrackerDiagnosticsScan()
                        }
                    } label: {
                        GlassChip(
                            title: "全部服务器",
                            systemImage: "rectangle.stack",
                            isSelected: appState.trackerDiagnosticsServerFilterID == nil,
                            accent: appState.settings.accentColor
                        )
                        .glassEffectID("diag_scope_all", in: scopeChipNamespace)
                    }
                    .buttonStyle(.plain)

                    ForEach(appState.servers) { srv in
                        Button {
                            if appState.trackerDiagnosticsServerFilterID != srv.id {
                                appState.trackerDiagnosticsServerFilterID = srv.id
                                appState.startTrackerDiagnosticsScan()
                            }
                        } label: {
                            GlassChip(
                                title: srv.name,
                                assetImage: srv.type.assetImageName,
                                isSelected: appState.trackerDiagnosticsServerFilterID == srv.id,
                                accent: appState.settings.accentColor
                            )
                            .glassEffectID("diag_scope_\(srv.id)", in: scopeChipNamespace)
                        }
                        .buttonStyle(.plain)
                    }
                }
                .padding(.vertical, 2)
            }
        }
    }

    // MARK: - Health Hero Card

    private var healthHeroCard: some View {
        let summary = appState.trackerDiagnosticSummary
        let scopeCount = appState.trackerDiagnosticScopeCount
        let score = summary?.healthScore ?? (scopeCount == 0 ? 1.0 : max(0.0, Double(scopeCount - scopedSuspectedCount) / Double(max(1, scopeCount))))
        let ringColor: Color = score >= 0.95 ? .green : (score >= 0.8 ? .orange : .red)

        return GlassContentCard(cornerRadius: 24) {
            VStack(alignment: .leading, spacing: 14) {
                HStack(alignment: .center, spacing: 16) {
                    ZStack {
                        Circle()
                            .stroke(Color.secondary.opacity(0.18), lineWidth: 8)
                        Circle()
                            .trim(from: 0, to: CGFloat(max(0.02, min(1.0, score))))
                            .stroke(ringColor, style: StrokeStyle(lineWidth: 8, lineCap: .round))
                            .rotationEffect(.degrees(-90))
                            .animation(.spring(duration: 0.45), value: score)
                        VStack(spacing: 1) {
                            Text(String(format: "%.0f%%", score * 100))
                                .font(.headline.bold().monospacedDigit())
                                .foregroundStyle(ringColor)
                            Text("健康度")
                                .font(.system(size: 10, weight: .medium))
                                .foregroundStyle(.secondary)
                        }
                    }
                    .frame(width: 74, height: 74)

                    VStack(alignment: .leading, spacing: 6) {
                        HStack(spacing: 6) {
                            Text("Tracker 健康中心")
                                .font(.headline)
                            if isExecutingAction {
                                ProgressView()
                                    .controlSize(.small)
                            }
                        }

                        if let summary {
                            if summary.mode == .smartFast && summary.skippedUnscannedCount > 0 {
                                Text("范围 \(summary.totalTorrentsInScope) 任务 · 实测 \(summary.scannedTorrentsCount) · 快扫跳过 \(summary.skippedUnscannedCount)")
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                            } else {
                                Text("范围 \(summary.totalTorrentsInScope) 任务 · 已检 \(summary.scannedTorrentsCount) · \(summary.mode.title)")
                                    .font(.caption)
                                    .foregroundStyle(.secondary)
                            }
                        } else {
                            Text("范围 \(scopeCount) 任务 · 预检疑似异常 \(scopedSuspectedCount) 个")
                                .font(.caption)
                                .foregroundStyle(.secondary)
                        }

                        HStack(spacing: 8) {
                            let isEstimatedHealthy = (summary?.mode == .smartFast) && ((summary?.skippedUnscannedCount ?? 0) > 0)
                            metricMiniPill(
                                label: isEstimatedHealthy ? "预估健康" : "健康",
                                value: summary.map { "\($0.healthyCount)" } ?? "-",
                                color: .green
                            )
                            metricMiniPill(
                                label: "红种",
                                value: summary.map { "\($0.redCount)" } ?? "\(scopedSuspectedCount)",
                                color: .red
                            )
                            metricMiniPill(
                                label: "警告",
                                value: summary.map { "\($0.warningCount)" } ?? "-",
                                color: .orange
                            )
                        }
                    }

                    Spacer(minLength: 0)
                }

                Divider().opacity(0.28)

                VStack(alignment: .leading, spacing: 8) {
                    Picker("扫描模式", selection: Binding(
                        get: { appState.trackerScanMode },
                        set: { newMode in
                            appState.trackerScanMode = newMode
                        }
                    )) {
                        ForEach(TrackerScanMode.allCases) { mode in
                            Text(mode.title).tag(mode)
                        }
                    }
                    .pickerStyle(.segmented)
                    .disabled(appState.isScanningTrackers)

                    Text(appState.trackerScanMode.subtitle)
                        .font(.caption2)
                        .foregroundStyle(.secondary)

                    Toggle(isOn: Binding(
                        get: { appState.settings.ignoreMultiTrackerWarnings },
                        set: { appState.setIgnoreMultiTrackerWarnings($0) }
                    )) {
                        VStack(alignment: .leading, spacing: 2) {
                            Text("忽略含可用 Tracker 的警告")
                                .font(.caption.weight(.semibold))
                            if let summary, summary.ignoredWarningCount > 0 {
                                Text("已隐藏 \(summary.ignoredWarningCount) 个仍有可用 Tracker 在正常工作的任务")
                                    .font(.caption2)
                                    .foregroundStyle(.orange)
                            } else {
                                Text("存在任意工作中 Tracker 时视为正常（对齐 qB WebUI）")
                                    .font(.caption2)
                                    .foregroundStyle(.secondary)
                            }
                        }
                    }
                    .tint(appState.settings.accentColor)
                    .padding(.top, 2)
                }

                if !appState.isScanningTrackers,
                   let summary,
                   summary.mode == .smartFast,
                   summary.skippedUnscannedCount > 0 {
                    HStack(spacing: 8) {
                        Image(systemName: "info.circle.fill")
                            .font(.caption)
                            .foregroundStyle(.orange)
                        Text("快扫跳过 \(summary.skippedUnscannedCount) 个非疑似任务，排查残留旧 Tracker 或辅报错可切全量深扫")
                            .font(.caption2)
                            .foregroundStyle(.secondary)
                        Spacer(minLength: 4)
                        Button("全量深扫") {
                            appState.startTrackerDiagnosticsScan(mode: .fullDeep)
                        }
                        .font(.caption2.weight(.semibold))
                        .buttonStyle(.glass)
                        .disabled(isExecutingAction)
                    }
                    .padding(.horizontal, 10)
                    .padding(.vertical, 8)
                    .background(Color.orange.opacity(0.10), in: RoundedRectangle(cornerRadius: 12, style: .continuous))
                }

                if appState.isScanningTrackers {
                    VStack(alignment: .leading, spacing: 6) {
                        let total = max(1, appState.trackerScanProgressTotal)
                        let done = min(appState.trackerScanProgressCompleted, total)
                        ProgressView(value: Double(done), total: Double(total))
                            .tint(appState.settings.accentColor)
                        HStack {
                            Text("正在扫描 Tracker 状态：\(appState.trackerScanProgressCompleted) / \(appState.trackerScanProgressTotal)")
                                .font(.caption.monospacedDigit())
                                .foregroundStyle(.secondary)
                            Spacer()
                            Button("停止", role: .destructive) {
                                appState.cancelTrackerDiagnosticsScan()
                            }
                            .font(.caption.weight(.semibold))
                            .buttonStyle(.glass)
                        }
                    }
                } else {
                    HStack(spacing: 10) {
                        Button {
                            appState.startTrackerDiagnosticsScan()
                        } label: {
                            Label(
                                summary == nil ? "开始红种诊断" : "重新诊断",
                                systemImage: "stethoscope"
                            )
                            .font(.subheadline.weight(.semibold))
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 4)
                        }
                        .buttonStyle(.glassProminent)
                        .tint(appState.settings.accentColor)
                        .disabled(isExecutingAction)

                        if let summary, !summary.allIssues.isEmpty {
                            Button {
                                Task {
                                    isExecutingAction = true
                                    await appState.batchReannounceDiagnosticItems(summary.allIssues)
                                    isExecutingAction = false
                                }
                            } label: {
                                Label("全部重汇报", systemImage: "antenna.radiowaves.left.and.right")
                                    .font(.subheadline.weight(.semibold))
                                    .padding(.vertical, 4)
                            }
                            .buttonStyle(.glass)
                            .disabled(isExecutingAction)
                        }
                    }

                    if let summary {
                        Text("最近扫描：\(summary.scannedAt.formatted(date: .omitted, time: .standard))")
                            .font(.caption2)
                            .foregroundStyle(.secondary)
                    }
                }
            }
        }
    }

    private var scopedSuspectedCount: Int {
        appState.trackerDiagnosticScopedSuspectedCount
    }

    private func metricMiniPill(label: String, value: String, color: Color) -> some View {
        HStack(spacing: 4) {
            Circle()
                .fill(color)
                .frame(width: 6, height: 6)
            Text("\(label) \(value)")
                .font(.caption2.weight(.semibold).monospacedDigit())
                .foregroundStyle(.primary)
        }
        .padding(.horizontal, 8)
        .padding(.vertical, 4)
        .background(color.opacity(0.14), in: Capsule())
    }

    // MARK: - Unregistered Quick Rescue Card

    private func unregisteredQuickRescueCard(_ group: TrackerIssueGroup) -> some View {
        let crossSeededCount = group.items.filter(\.hasCrossSeed).count
        return GlassContentCard(cornerRadius: 20, tint: .red.opacity(0.12)) {
            VStack(alignment: .leading, spacing: 10) {
                HStack(alignment: .top, spacing: 10) {
                    Image(systemName: "trash.slash.fill")
                        .font(.title3)
                        .foregroundStyle(.red)
                        .frame(width: 32, height: 32)
                        .background(Color.red.opacity(0.16), in: RoundedRectangle(cornerRadius: 10, style: .continuous))

                    VStack(alignment: .leading, spacing: 3) {
                        Text("发现 \(group.items.count) 个已删种 / 未注册 / 未种审任务")
                            .font(.subheadline.weight(.bold))
                        Text("总占用 \(Formatters.bytes(group.totalSize)) · 其中 \(crossSeededCount) 个存在同服辅种，清理时自动触发辅种文件保护")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }
                    Spacer(minLength: 0)
                }

                HStack(spacing: 8) {
                    Button {
                        safeDeletePresentation = SafeDeletePresentation(
                            title: "已删种安全清理",
                            items: group.items
                        )
                    } label: {
                        Label("一键辅种安全清理", systemImage: "shield.lefthalf.filled.badge.checkmark")
                            .font(.caption.weight(.semibold))
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 4)
                    }
                    .buttonStyle(.glassProminent)
                    .tint(.red)
                    .disabled(isExecutingAction)

                    Button {
                        detailPresentation = DetailPresentation(
                            title: group.category.title,
                            subtitle: "\(group.items.count) 个任务 · \(Formatters.bytes(group.totalSize))",
                            items: group.items,
                            defaultRewriteMode: .replaceHost,
                            prefillHost: group.distinctDomains.first ?? ""
                        )
                    } label: {
                        Text("筛选明细")
                            .font(.caption.weight(.semibold))
                            .padding(.vertical, 4)
                    }
                    .buttonStyle(.glass)
                }
            }
        }
    }

    // MARK: - Grouping Mode Picker

    private func groupingModePicker(_ summary: TrackerDiagnosticSummary) -> some View {
        Picker("聚合维度", selection: $groupingTab) {
            Text("按报错原因 (\(summary.issueGroups.count))").tag(GroupingTab.byCategory)
            Text("按 Tracker 站点 (\(summary.siteHealthList.count))").tag(GroupingTab.bySite)
        }
        .pickerStyle(.segmented)
        .padding(.vertical, 2)
    }

    // MARK: - Issue Group Card

    private func issueGroupCard(_ group: TrackerIssueGroup) -> some View {
        let cat = group.category
        let dominantHost = group.distinctDomains.first ?? ""
        let defaultRewriteMode: TrackerRewriteMode = (cat == .passkeyAuth) ? .replacePasskey : .replaceHost

        return GlassContentCard(cornerRadius: 20) {
            VStack(alignment: .leading, spacing: 10) {
                HStack(alignment: .top, spacing: 10) {
                    Image(systemName: cat.systemImage)
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(cat.tintColor)
                        .frame(width: 34, height: 34)
                        .background(cat.tintColor.opacity(0.16), in: RoundedRectangle(cornerRadius: 10, style: .continuous))

                    VStack(alignment: .leading, spacing: 3) {
                        HStack(spacing: 6) {
                            Text(cat.title)
                                .font(.subheadline.weight(.bold))
                            Spacer(minLength: 4)
                            Text("\(group.items.count) 个")
                                .font(.caption.weight(.bold).monospacedDigit())
                                .foregroundStyle(cat.tintColor)
                                .padding(.horizontal, 8)
                                .padding(.vertical, 3)
                                .background(cat.tintColor.opacity(0.14), in: Capsule())
                        }
                        Text("\(Formatters.bytes(group.totalSize)) · \(cat.recommendedActionHint)")
                            .font(.caption2)
                            .foregroundStyle(.secondary)
                    }
                }

                if !group.distinctDomains.isEmpty {
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: 6) {
                            ForEach(Array(group.distinctDomains.prefix(5)), id: \.self) { domain in
                                Text(domain)
                                    .font(.caption2.monospaced())
                                    .foregroundStyle(.secondary)
                                    .padding(.horizontal, 7)
                                    .padding(.vertical, 3)
                                    .background(Color.secondary.opacity(0.12), in: Capsule())
                            }
                            if group.distinctDomains.count > 5 {
                                Text("+\(group.distinctDomains.count - 5) 站")
                                    .font(.caption2)
                                    .foregroundStyle(.secondary)
                            }
                        }
                    }
                }

                if !group.topMessages.isEmpty {
                    VStack(alignment: .leading, spacing: 4) {
                        ForEach(group.topMessages.prefix(3)) { entry in
                            HStack(alignment: .firstTextBaseline, spacing: 6) {
                                Text("•")
                                    .font(.caption2)
                                    .foregroundStyle(cat.tintColor)
                                Text(entry.message)
                                    .font(.caption2.monospaced())
                                    .foregroundStyle(.primary)
                                    .lineLimit(2)
                                Spacer(minLength: 4)
                                Text("×\(entry.count)")
                                    .font(.caption2.weight(.semibold).monospacedDigit())
                                    .foregroundStyle(.secondary)
                            }
                        }
                    }
                    .padding(9)
                    .background(Color.secondary.opacity(0.08), in: RoundedRectangle(cornerRadius: 12, style: .continuous))
                }

                // 一键急救操作栏
                ScrollView(.horizontal, showsIndicators: false) {
                    GlassEffectContainer(spacing: 8) {
                        HStack(spacing: 8) {
                            if cat.isDeletableCandidate {
                                rescueActionButton("辅种安全清理", icon: "trash.slash", tint: .red, prominent: true) {
                                    safeDeletePresentation = SafeDeletePresentation(
                                        title: cat.title,
                                        items: group.items
                                    )
                                }
                            }

                            if cat == .localError {
                                rescueActionButton(
                                    "一键验证种子文件",
                                    icon: "checkmark.arrow.trianglehead.counterclockwise",
                                    tint: appState.settings.accentColor,
                                    prominent: true
                                ) {
                                    Task {
                                        isExecutingAction = true
                                        await appState.batchRecheckDiagnosticItems(group.items)
                                        isExecutingAction = false
                                    }
                                }
                            }

                            if cat == .passkeyAuth {
                                rescueActionButton("替换 Passkey / 域名", icon: "key.fill", tint: appState.settings.accentColor, prominent: true) {
                                    rewritePresentation = RewritePresentation(
                                        title: cat.title,
                                        items: group.items,
                                        initialMode: .replacePasskey,
                                        prefillHost: dominantHost
                                    )
                                }
                            }

                            rescueActionButton(
                                "一键强制汇报",
                                icon: "antenna.radiowaves.left.and.right",
                                tint: (cat == .timeout || cat == .connectionRefused) ? appState.settings.accentColor : nil,
                                prominent: (cat == .timeout || cat == .connectionRefused)
                            ) {
                                Task {
                                    isExecutingAction = true
                                    await appState.batchReannounceDiagnosticItems(group.items)
                                    isExecutingAction = false
                                }
                            }

                            if cat != .passkeyAuth && cat != .localError {
                                rescueActionButton("替换域名 / Passkey", icon: "arrow.triangle.2.circlepath") {
                                    rewritePresentation = RewritePresentation(
                                        title: cat.title,
                                        items: group.items,
                                        initialMode: defaultRewriteMode,
                                        prefillHost: dominantHost
                                    )
                                }
                            }

                            if !cat.isDeletableCandidate {
                                rescueActionButton("安全删除", icon: "trash", tint: .red) {
                                    safeDeletePresentation = SafeDeletePresentation(
                                        title: cat.title,
                                        items: group.items
                                    )
                                }
                            }

                            rescueActionButton("查看明细 (\(group.items.count))", icon: "list.bullet.rectangle") {
                                detailPresentation = DetailPresentation(
                                    title: cat.title,
                                    subtitle: "\(group.items.count) 个任务 · \(Formatters.bytes(group.totalSize))",
                                    items: group.items,
                                    defaultRewriteMode: defaultRewriteMode,
                                    prefillHost: dominantHost
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    // MARK: - Site Health Card

    private func siteHealthCard(_ site: TrackerSiteHealth) -> some View {
        let ratio = site.healthRatio
        let statusColor: Color = site.issueCount == 0 ? .green : (ratio >= 0.8 ? .orange : .red)

        return GlassContentCard(cornerRadius: 18) {
            VStack(alignment: .leading, spacing: 10) {
                HStack(spacing: 8) {
                    Image(systemName: site.issueCount == 0 ? "checkmark.seal.fill" : "exclamationmark.circle.fill")
                        .foregroundStyle(statusColor)
                    Text(site.domain)
                        .font(.subheadline.weight(.semibold).monospaced())
                        .lineLimit(1)
                    Spacer(minLength: 4)
                    Text(String(format: "%.0f%%", ratio * 100))
                        .font(.caption.weight(.bold).monospacedDigit())
                        .foregroundStyle(statusColor)
                }

                ProgressView(value: ratio)
                    .tint(statusColor)

                HStack(spacing: 10) {
                    Text("异常 \(site.issueCount) / 总计 \(site.totalCount)")
                        .font(.caption.monospacedDigit())
                        .foregroundStyle(.secondary)
                    if let topCat = site.topCategory {
                        Text("主因：\(topCat.shortTitle)")
                            .font(.caption2.weight(.medium))
                            .foregroundStyle(topCat.tintColor)
                            .padding(.horizontal, 7)
                            .padding(.vertical, 2)
                            .background(topCat.tintColor.opacity(0.14), in: Capsule())
                    }
                    Spacer(minLength: 0)
                }

                if site.issueCount > 0 {
                    ScrollView(.horizontal, showsIndicators: false) {
                        GlassEffectContainer(spacing: 8) {
                            HStack(spacing: 8) {
                                rescueActionButton("强制汇报", icon: "antenna.radiowaves.left.and.right") {
                                    Task {
                                        isExecutingAction = true
                                        await appState.batchReannounceDiagnosticItems(site.issues)
                                        isExecutingAction = false
                                    }
                                }
                                rescueActionButton(
                                    "换域名 / Passkey",
                                    icon: "arrow.triangle.2.circlepath",
                                    tint: appState.settings.accentColor
                                ) {
                                    let initialMode: TrackerRewriteMode = (site.topCategory == .passkeyAuth) ? .replacePasskey : .replaceHost
                                    rewritePresentation = RewritePresentation(
                                        title: site.domain,
                                        items: site.issues,
                                        initialMode: initialMode,
                                        prefillHost: site.domain
                                    )
                                }
                                if site.unregisteredCount > 0 {
                                    rescueActionButton("清理已删种 (\(site.unregisteredCount))", icon: "trash.slash", tint: .red) {
                                        let unregisteredOnSite = site.issues.filter { $0.primaryCategory == .unregistered }
                                        safeDeletePresentation = SafeDeletePresentation(
                                            title: "\(site.domain) 已删种清理",
                                            items: unregisteredOnSite
                                        )
                                    }
                                }
                                rescueActionButton("查看明细", icon: "list.bullet") {
                                    detailPresentation = DetailPresentation(
                                        title: site.domain,
                                        subtitle: "异常 \(site.issueCount) / 总计 \(site.totalCount)",
                                        items: site.issues,
                                        defaultRewriteMode: (site.topCategory == .passkeyAuth) ? .replacePasskey : .replaceHost,
                                        prefillHost: site.domain
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    @ViewBuilder
    private func rescueActionButton(
        _ title: String,
        icon: String,
        tint: Color? = nil,
        prominent: Bool = false,
        action: @escaping () -> Void
    ) -> some View {
        let label = HStack(spacing: 5) {
            Image(systemName: icon)
            Text(title)
                .lineLimit(1)
        }
        .font(.caption.weight(.semibold))
        .padding(.horizontal, 10)
        .padding(.vertical, 6)
        .fixedSize(horizontal: true, vertical: false)

        if prominent {
            Button(action: action) { label }
                .buttonStyle(.glassProminent)
                .tint(tint ?? appState.settings.accentColor)
                .disabled(isExecutingAction)
        } else {
            Button(action: action) {
                label.foregroundStyle(tint ?? Color.primary)
            }
            .buttonStyle(.glass)
            .tint(tint)
            .disabled(isExecutingAction)
        }
    }

    // MARK: - Empty / Status Cards

    private func scanErrorCard(_ error: String) -> some View {
        GlassContentCard(cornerRadius: 16, tint: .orange.opacity(0.14)) {
            HStack(spacing: 10) {
                Image(systemName: "exclamationmark.triangle.fill")
                    .foregroundStyle(.orange)
                Text("部分服务器扫描失败：\(error)")
                    .font(.caption)
                    .foregroundStyle(.primary)
                Spacer(minLength: 0)
            }
        }
    }

    private func allHealthyCard(_ summary: TrackerDiagnosticSummary) -> some View {
        GlassContentCard(cornerRadius: 22, tint: .green.opacity(0.1)) {
            VStack(spacing: 10) {
                Image(systemName: "checkmark.shield.fill")
                    .font(.system(size: 38))
                    .foregroundStyle(.green)
                Text("未发现红种或 Tracker 异常")
                    .font(.headline)
                Text("本次在 \(summary.totalTorrentsInScope) 个任务中扫描了 \(summary.scannedTorrentsCount) 个目标，所有已检 Tracker 均工作正常。")
                    .font(.caption)
                    .foregroundStyle(.secondary)
                    .multilineTextAlignment(.center)
                if summary.mode == .smartFast && summary.scannedTorrentsCount < summary.totalTorrentsInScope {
                    Button {
                        appState.trackerScanMode = .fullDeep
                        appState.startTrackerDiagnosticsScan(mode: .fullDeep)
                    } label: {
                        Label("切换全量深扫复检", systemImage: "magnifyingglass.circle")
                            .font(.caption.weight(.semibold))
                    }
                    .buttonStyle(.glass)
                }
            }
            .frame(maxWidth: .infinity)
            .padding(.vertical, 10)
        }
    }

    private var notScannedYetCard: some View {
        GlassContentCard(cornerRadius: 22) {
            VStack(spacing: 10) {
                Image(systemName: "stethoscope")
                    .font(.system(size: 36))
                    .foregroundStyle(appState.settings.accentColor)
                Text("准备就绪，等待诊断")
                    .font(.headline)
                Text("点击上方「开始红种诊断」，自动聚合 unregistered、汇报超时、Passkey 异常与连接被拒原因。")
                    .font(.caption)
                    .foregroundStyle(.secondary)
                    .multilineTextAlignment(.center)
            }
            .frame(maxWidth: .infinity)
            .padding(.vertical, 10)
        }
    }

    private var noServerEmptyCard: some View {
        GlassContentCard(cornerRadius: 22) {
            VStack(spacing: 12) {
                Image(systemName: "server.rack")
                    .font(.system(size: 38))
                    .foregroundStyle(.secondary)
                Text("尚未添加下载服务器")
                    .font(.headline)
                Text("请先添加 qBittorrent 或 Transmission 服务器后再进行红种诊断。")
                    .font(.caption)
                    .foregroundStyle(.secondary)
                    .multilineTextAlignment(.center)
                Button {
                    appState.openServersManagement()
                } label: {
                    Label("前往服务器管理", systemImage: "plus.circle.fill")
                        .font(.subheadline.weight(.semibold))
                }
                .buttonStyle(.glassProminent)
            }
            .frame(maxWidth: .infinity)
            .padding(.vertical, 12)
        }
    }
}

// MARK: - Diagnostic Group Detail Sheet

private struct DiagnosticDetailFilterKey: Equatable, Sendable {
    let query: String
    let onlyWithoutCrossSeed: Bool
}

struct DiagnosticGroupDetailSheet: View {
    @Environment(AppState.self) private var appState
    @Environment(\.dismiss) private var dismiss

    private static let pageSize = 50

    let title: String
    let subtitle: String
    let items: [TorrentTrackerDiagnostic]
    let onReannounce: ([TorrentTrackerDiagnostic]) -> Void
    let onOpenRewrite: ([TorrentTrackerDiagnostic]) -> Void
    let onOpenSafeDelete: ([TorrentTrackerDiagnostic]) -> Void

    @State private var searchText: String = ""
    @State private var selectedIDs: Set<String>
    @State private var onlyWithoutCrossSeed: Bool = false
    @State private var cachedFilteredItems: [TorrentTrackerDiagnostic]
    @State private var displayedCount: Int = 50

    init(
        title: String,
        subtitle: String,
        items: [TorrentTrackerDiagnostic],
        onReannounce: @escaping ([TorrentTrackerDiagnostic]) -> Void,
        onOpenRewrite: @escaping ([TorrentTrackerDiagnostic]) -> Void,
        onOpenSafeDelete: @escaping ([TorrentTrackerDiagnostic]) -> Void
    ) {
        self.title = title
        self.subtitle = subtitle
        self.items = items
        self.onReannounce = onReannounce
        self.onOpenRewrite = onOpenRewrite
        self.onOpenSafeDelete = onOpenSafeDelete
        self._selectedIDs = State(initialValue: Set(items.filter(\.isHardRed).map(\.id)))
        self._cachedFilteredItems = State(initialValue: items)
    }

    nonisolated private static func filterDiagnosticItems(
        _ source: [TorrentTrackerDiagnostic],
        rawQuery: String,
        onlyWithoutCrossSeed: Bool
    ) -> [TorrentTrackerDiagnostic] {
        let query = rawQuery.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        if query.isEmpty && !onlyWithoutCrossSeed {
            return source
        }
        return source.filter { item in
            if onlyWithoutCrossSeed && item.hasCrossSeed { return false }
            return item.matchesQuery(query)
        }
    }

    private var selectionMetrics: (count: Int, bytes: Int64) {
        var count = 0
        var bytes: Int64 = 0
        for item in items where selectedIDs.contains(item.id) {
            count += 1
            bytes += max(0, item.torrent.size)
        }
        return (count, bytes)
    }

    private func buildSelectedItems() -> [TorrentTrackerDiagnostic] {
        items.filter { selectedIDs.contains($0.id) }
    }

    var body: some View {
        let metrics = selectionMetrics
        let accent = appState.settings.accentColor
        let showServerName = appState.servers.count > 1
        let visibleSlice = Array(cachedFilteredItems.prefix(displayedCount))
        let lastVisibleID = visibleSlice.last?.id

        return NavigationStack {
            List {
                ForEach(visibleSlice) { item in
                    DiagnosticDetailRowView(
                        item: item,
                        isChecked: selectedIDs.contains(item.id),
                        accentColor: accent,
                        showServerName: showServerName,
                        onToggle: {
                            if selectedIDs.contains(item.id) {
                                selectedIDs.remove(item.id)
                            } else {
                                selectedIDs.insert(item.id)
                            }
                        }
                    )
                    .onAppear {
                        if item.id == lastVisibleID, displayedCount < cachedFilteredItems.count {
                            displayedCount = min(cachedFilteredItems.count, displayedCount + Self.pageSize)
                        }
                    }
                }

                if displayedCount < cachedFilteredItems.count {
                    Button {
                        displayedCount = min(cachedFilteredItems.count, displayedCount + Self.pageSize)
                    } label: {
                        HStack {
                            Spacer()
                            Text("已加载 \(visibleSlice.count) / \(cachedFilteredItems.count) 项 · 点击继续加载")
                                .font(.caption.weight(.semibold))
                                .foregroundStyle(accent)
                            Spacer()
                        }
                        .padding(.vertical, 6)
                    }
                    .buttonStyle(.plain)
                }
            }
            .listStyle(.plain)
            .scrollEdgeEffectStyle(.soft, for: .vertical)
            .safeAreaBar(edge: .top) {
                filterHeader(metrics: metrics, accent: accent)
            }
            .safeAreaBar(edge: .bottom) {
                bottomRescueBar(selectedCount: metrics.count, accent: accent)
            }
            .navigationTitle(title)
            .navigationBarTitleDisplayMode(.inline)
            .searchable(text: $searchText, prompt: "搜索种子名、站点、报错信息")
            .navigationDestination(for: String.self) { torrentID in
                TorrentDetailView(torrentID: torrentID)
            }
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("关闭") { dismiss() }
                }
            }
            .task(id: DiagnosticDetailFilterKey(query: searchText, onlyWithoutCrossSeed: onlyWithoutCrossSeed)) {
                let rawQuery = searchText
                let safeOnly = onlyWithoutCrossSeed
                if !rawQuery.isEmpty {
                    try? await Task.sleep(for: .milliseconds(80))
                    guard !Task.isCancelled else { return }
                }
                let source = items
                let filtered = await Task.detached(priority: .userInitiated) {
                    Self.filterDiagnosticItems(source, rawQuery: rawQuery, onlyWithoutCrossSeed: safeOnly)
                }.value
                guard !Task.isCancelled else { return }
                cachedFilteredItems = filtered
                displayedCount = Self.pageSize
            }
        }
    }

    private func filterHeader(metrics: (count: Int, bytes: Int64), accent: Color) -> some View {
        let allSelected = !cachedFilteredItems.isEmpty && cachedFilteredItems.allSatisfy { selectedIDs.contains($0.id) }
        return GlassEffectContainer(spacing: 8) {
            HStack(spacing: 8) {
                Button {
                    let ids = cachedFilteredItems.map(\.id)
                    if allSelected {
                        selectedIDs.subtract(ids)
                    } else {
                        selectedIDs.formUnion(ids)
                    }
                } label: {
                    Label(allSelected ? "取消全选" : "全选", systemImage: allSelected ? "checkmark.circle.fill" : "checkmark.circle")
                        .font(.caption.weight(.semibold))
                }
                .buttonStyle(.glass)

                Button {
                    let newValue = !onlyWithoutCrossSeed
                    onlyWithoutCrossSeed = newValue
                    let immediateFiltered = Self.filterDiagnosticItems(items, rawQuery: searchText, onlyWithoutCrossSeed: newValue)
                    cachedFilteredItems = immediateFiltered
                    displayedCount = Self.pageSize
                    if newValue {
                        selectedIDs = Set(immediateFiltered.map(\.id))
                    }
                } label: {
                    Label("仅无辅种", systemImage: onlyWithoutCrossSeed ? "shield.fill" : "shield")
                        .font(.caption.weight(.semibold))
                }
                .buttonStyle(.glass)
                .tint(onlyWithoutCrossSeed ? accent : nil)

                Spacer(minLength: 4)

                Text("已选 \(metrics.count) · \(Formatters.bytes(metrics.bytes))")
                    .font(.caption2.weight(.semibold).monospacedDigit())
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
            }
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 8)
    }

    private func bottomRescueBar(selectedCount: Int, accent: Color) -> some View {
        let isEmpty = selectedCount == 0
        return GlassEffectContainer(spacing: 8) {
            HStack(spacing: 8) {
                Button {
                    let targets = buildSelectedItems()
                    dismiss()
                    onReannounce(targets)
                } label: {
                    Label("强制汇报", systemImage: "antenna.radiowaves.left.and.right")
                        .font(.caption.weight(.semibold))
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 6)
                }
                .buttonStyle(.glass)
                .disabled(isEmpty)

                Button {
                    onOpenRewrite(buildSelectedItems())
                } label: {
                    Label("替换 Tracker", systemImage: "arrow.triangle.2.circlepath")
                        .font(.caption.weight(.semibold))
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 6)
                }
                .buttonStyle(.glass)
                .tint(accent)
                .disabled(isEmpty)

                Button(role: .destructive) {
                    onOpenSafeDelete(buildSelectedItems())
                } label: {
                    Label("安全清理", systemImage: "trash.slash")
                        .font(.caption.weight(.semibold))
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 6)
                }
                .buttonStyle(.glassProminent)
                .tint(.red)
                .disabled(isEmpty)
            }
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 8)
    }
}

private struct DiagnosticDetailRowView: View {
    let item: TorrentTrackerDiagnostic
    let isChecked: Bool
    let accentColor: Color
    let showServerName: Bool
    let onToggle: () -> Void

    var body: some View {
        HStack(alignment: .top, spacing: 10) {
            Button(action: onToggle) {
                Image(systemName: isChecked ? "checkmark.circle.fill" : "circle")
                    .font(.title3)
                    .foregroundStyle(isChecked ? accentColor : Color.secondary)
                    .padding(.top, 2)
            }
            .buttonStyle(.plain)

            NavigationLink(value: item.torrent.id) {
                VStack(alignment: .leading, spacing: 4) {
                    Text(item.torrent.name)
                        .font(.subheadline.weight(.medium))
                        .foregroundStyle(.primary)
                        .lineLimit(2)

                    HStack(spacing: 6) {
                        Text(item.primaryTrackerDomain)
                            .font(.caption2.monospaced())
                            .foregroundStyle(.secondary)
                            .lineLimit(1)
                        Text("·")
                            .foregroundStyle(.secondary)
                        Text(Formatters.bytes(item.torrent.size))
                            .font(.caption2.monospacedDigit())
                            .foregroundStyle(.secondary)
                        if showServerName {
                            Text("· \(item.serverName)")
                                .font(.caption2)
                                .foregroundStyle(.secondary)
                                .lineLimit(1)
                        }
                    }

                    Text(item.primaryMessage)
                        .font(.caption2.monospaced())
                        .foregroundStyle(item.primaryCategory.tintColor)
                        .lineLimit(2)

                    if item.hasCrossSeed || item.hasWorkingTracker {
                        HStack(spacing: 6) {
                            if item.hasCrossSeed {
                                Label("含 \(item.crossSeedCount) 个辅种", systemImage: "shield.lefthalf.filled")
                                    .font(.caption2.weight(.semibold))
                                    .foregroundStyle(.teal)
                                    .padding(.horizontal, 6)
                                    .padding(.vertical, 2)
                                    .background(Color.teal.opacity(0.14), in: Capsule())
                            }
                            if item.hasWorkingTracker {
                                Text("含备用可用 Tracker")
                                    .font(.caption2)
                                    .foregroundStyle(.orange)
                                    .padding(.horizontal, 6)
                                    .padding(.vertical, 2)
                                    .background(Color.orange.opacity(0.14), in: Capsule())
                            }
                        }
                    }
                }
            }
        }
        .padding(.vertical, 4)
    }
}

// MARK: - Batch Rewrite Host / Passkey Rescue Sheet

struct TrackerRewriteRescueSheet: View {
    @Environment(AppState.self) private var appState
    @Environment(\.dismiss) private var dismiss

    let title: String
    let items: [TorrentTrackerDiagnostic]
    let initialMode: TrackerRewriteMode
    let prefillHost: String

    @State private var rule: TrackerRewriteRule
    @State private var reannounceAfter: Bool = true
    @State private var redactPreview: Bool = true
    @State private var isRunning: Bool = false
    @State private var previewSummary: TrackerRewritePreviewSummary = TrackerRewritePreviewSummary()

    init(
        title: String,
        items: [TorrentTrackerDiagnostic],
        initialMode: TrackerRewriteMode,
        prefillHost: String
    ) {
        self.title = title
        self.items = items
        self.initialMode = initialMode
        self.prefillHost = prefillHost

        var initialRule = TrackerRewriteRule(mode: initialMode)
        if !prefillHost.isEmpty && prefillHost != "无 Tracker" {
            initialRule.oldHost = prefillHost
        } else if let firstDomain = items.first?.primaryTrackerDomain, firstDomain != "无 Tracker" {
            initialRule.oldHost = firstDomain
        }
        if let sampleURL = items.first?.primaryTrackerURL,
           let detectedParam = TrackerDiagnosticsEngine.detectPasskeyParamName(in: sampleURL) {
            initialRule.passkeyParamName = detectedParam
        }
        self._rule = State(initialValue: initialRule)
    }

    var body: some View {
        NavigationStack {
            Form {
                Section("替换模式") {
                    Picker("模式", selection: $rule.mode) {
                        ForEach(TrackerRewriteMode.allCases) { m in
                            Text(m.title).tag(m)
                        }
                    }
                    .pickerStyle(.segmented)
                }

                switch rule.mode {
                case .replaceHost:
                    Section {
                        TextField("原域名（留空则匹配所选全部 Tracker）", text: $rule.oldHost)
                            .textInputAutocapitalization(.never)
                            .autocorrectionDisabled()
                            .keyboardType(.URL)
                        TextField("新域名（如 tracker.newsite.org）", text: $rule.newHost)
                            .textInputAutocapitalization(.never)
                            .autocorrectionDisabled()
                            .keyboardType(.URL)
                        Picker("协议调整", selection: $rule.schemePreference) {
                            ForEach(TrackerSchemePreference.allCases) { pref in
                                Text(pref.title).tag(pref)
                            }
                        }
                    } header: {
                        Text("域名配置")
                    } footer: {
                        Text("仅替换主机名（可选附带端口），自动保留原有路径与 Passkey 参数。")
                    }

                case .replacePasskey:
                    Section {
                        TextField("新 Passkey / 密钥", text: $rule.newPasskey)
                            .textInputAutocapitalization(.never)
                            .autocorrectionDisabled()
                        TextField("参数名（留空自动识别 passkey/authkey/路径密钥）", text: $rule.passkeyParamName)
                            .textInputAutocapitalization(.never)
                            .autocorrectionDisabled()
                    } header: {
                        Text("Passkey 配置")
                    } footer: {
                        Text("支持 NexusPHP（?passkey=...）、Gazelle/Unit3D（/<key>/announce）等常见 PT 站点格式。新密钥不会写入应用日志。")
                    }

                case .replaceSubstring:
                    Section {
                        TextField("查找原文本", text: $rule.findText)
                            .textInputAutocapitalization(.never)
                            .autocorrectionDisabled()
                            .keyboardType(.URL)
                        TextField("替换为新文本", text: $rule.replaceText)
                            .textInputAutocapitalization(.never)
                            .autocorrectionDisabled()
                            .keyboardType(.URL)
                    } header: {
                        Text("自定义文本替换")
                    } footer: {
                        Text("对命中的 Tracker URL 执行精确子串替换，可用于自定义路径或整条 URL 迁移。")
                    }
                }

                Section("执行选项") {
                    Toggle("替换完成后自动强制汇报", isOn: $reannounceAfter)
                    Toggle("预览脱敏隐藏密钥", isOn: $redactPreview)
                }

                Section {
                    if !rule.isValid {
                        Text("请输入替换参数以预览命中结果。")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    } else if previewSummary.matchedTrackerCount == 0 {
                        Label("当前规则未命中任何 Tracker，请检查域名或参数名。", systemImage: "info.circle")
                            .font(.caption)
                            .foregroundStyle(.orange)
                    } else {
                        Label("预计更新 \(previewSummary.matchedTrackerCount) 条 Tracker（涉及 \(previewSummary.affectedTorrentCount) / \(items.count) 个任务）", systemImage: "checkmark.circle.fill")
                            .font(.caption.weight(.semibold))
                            .foregroundStyle(.green)

                        ForEach(previewSummary.samples) { sample in
                            VStack(alignment: .leading, spacing: 4) {
                                Text(sample.torrentName)
                                    .font(.caption.weight(.semibold))
                                    .lineLimit(1)
                                Text("原：\(redactPreview ? TrackerDiagnosticsEngine.redactTrackerURL(sample.originalURL) : sample.originalURL)")
                                    .font(.caption2.monospaced())
                                    .foregroundStyle(.secondary)
                                    .lineLimit(2)
                                Text("新：\(redactPreview ? TrackerDiagnosticsEngine.redactTrackerURL(sample.rewrittenURL) : sample.rewrittenURL)")
                                    .font(.caption2.monospaced())
                                    .foregroundStyle(.green)
                                    .lineLimit(2)
                            }
                            .padding(.vertical, 2)
                        }
                    }
                } header: {
                    Text("变更预览")
                }
            }
            .navigationTitle("批量替换 Tracker")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("取消") { dismiss() }
                        .disabled(isRunning)
                }
                ToolbarItem(placement: .confirmationAction) {
                    if isRunning {
                        ProgressView()
                    } else {
                        Button("执行替换") {
                            Task {
                                isRunning = true
                                _ = await appState.batchRewriteTrackers(
                                    items: items,
                                    rule: rule,
                                    reannounceAfter: reannounceAfter
                                )
                                isRunning = false
                                dismiss()
                            }
                        }
                        .disabled(!rule.isValid || previewSummary.matchedTrackerCount == 0)
                    }
                }
            }
            .task(id: rule) {
                let currentRule = rule
                guard currentRule.isValid else {
                    previewSummary = TrackerRewritePreviewSummary()
                    return
                }
                try? await Task.sleep(for: .milliseconds(120))
                guard !Task.isCancelled else { return }
                let snapshotItems = items
                let summary = await Task.detached(priority: .userInitiated) {
                    TrackerDiagnosticsEngine.summarizeRewritePreview(
                        items: snapshotItems,
                        rule: currentRule,
                        sampleLimit: 3
                    )
                }.value
                guard !Task.isCancelled else { return }
                previewSummary = summary
            }
        }
    }
}

// MARK: - Cross-Seed Safe Delete Sheet

struct DiagnosticSafeDeleteSheet: View {
    @Environment(AppState.self) private var appState
    @Environment(\.dismiss) private var dismiss

    private static let pageSize = 50

    enum CrossSeedFilter: String, CaseIterable, Identifiable {
        case all = "全部"
        case safeOnly = "仅无辅种"
        case crossSeedOnly = "含辅种"
        var id: String { rawValue }
    }

    let title: String
    let items: [TorrentTrackerDiagnostic]
    private let candidateTorrents: [TorrentItem]

    @State private var selectedIDs: Set<String>
    @State private var filter: CrossSeedFilter = .all
    @State private var cachedVisibleItems: [TorrentTrackerDiagnostic]
    @State private var displayedCount: Int = 50
    @State private var candidatePeerMap: [String: [TorrentItem]] = [:]
    @State private var deleteFiles: Bool = false
    @State private var deleteCrossSeed: Bool = false
    @State private var isDeleting: Bool = false

    init(title: String, items: [TorrentTrackerDiagnostic]) {
        self.title = title
        self.items = items
        self.candidateTorrents = items.map(\.torrent)
        self._selectedIDs = State(initialValue: Set(items.filter(\.isHardRed).map(\.id)))
        self._cachedVisibleItems = State(initialValue: items)
    }

    private static func filterCandidates(
        _ source: [TorrentTrackerDiagnostic],
        by filter: CrossSeedFilter
    ) -> [TorrentTrackerDiagnostic] {
        switch filter {
        case .all:
            return source
        case .safeOnly:
            return source.filter { !$0.hasCrossSeed }
        case .crossSeedOnly:
            return source.filter(\.hasCrossSeed)
        }
    }

    var body: some View {
        let selectedCount = candidateTorrents.reduce(0) { $0 + (selectedIDs.contains($1.id) ? 1 : 0) }
        let selectedWorkingWarningCount = items.reduce(0) { $0 + ((selectedIDs.contains($1.id) && !$1.isHardRed) ? 1 : 0) }
        let metrics = TorrentEngine.computeSafeDeletePreview(
            candidates: candidateTorrents,
            selectedIDs: selectedIDs,
            peerMap: candidatePeerMap,
            deleteCrossSeed: deleteCrossSeed,
            deleteFiles: deleteFiles
        )
        let visibleSlice = Array(cachedVisibleItems.prefix(displayedCount))
        let lastVisibleID = visibleSlice.last?.id

        return NavigationStack {
            Form {
                Section("清理策略（联动辅种安全保护）") {
                    Toggle("同时删除本地文件", isOn: $deleteFiles)
                    if metrics.crossSeedCount > 0 {
                        Toggle("同时删除关联辅种 (\(metrics.crossSeedCount) 个)", isOn: $deleteCrossSeed)
                    }
                }

                Section("执行影响预览") {
                    HStack {
                        Label("删除种子 + 本地文件", systemImage: "trash.fill")
                            .foregroundStyle(metrics.withFilesCount == 0 ? Color.secondary : Color.red)
                        Spacer()
                        Text("\(metrics.withFilesCount) 个 · \(Formatters.bytes(metrics.withFilesBytes))")
                            .font(.caption.weight(.semibold).monospacedDigit())
                            .foregroundStyle(metrics.withFilesCount == 0 ? Color.secondary : Color.red)
                    }
                    HStack {
                        Label("仅删种子（保留本地文件）", systemImage: "shield.lefthalf.filled")
                            .foregroundStyle(metrics.torrentOnlyCount == 0 ? Color.secondary : Color.teal)
                        Spacer()
                        Text("\(metrics.torrentOnlyCount) 个")
                            .font(.caption.weight(.semibold).monospacedDigit())
                            .foregroundStyle(metrics.torrentOnlyCount == 0 ? Color.secondary : Color.teal)
                    }

                    if selectedWorkingWarningCount > 0 {
                        Text("风险提醒：已选任务中包含 \(selectedWorkingWarningCount) 个仍有可用 Tracker 在正常工作的种子，请确认是否真的删除。")
                            .font(.caption)
                            .foregroundStyle(.orange)
                    }

                    if metrics.crossSeedCount > 0 && deleteFiles && !deleteCrossSeed {
                        Text("辅种保护生效：检测到 \(metrics.crossSeedCount) 个关联辅种，命中辅种的 \(metrics.torrentOnlyCount) 个任务将只移除种子记录，不删除硬盘上的共享文件。")
                            .font(.caption)
                            .foregroundStyle(.teal)
                    } else if deleteFiles && deleteCrossSeed && metrics.crossSeedCount > 0 {
                        Text("注意：已勾选同时删除关联辅种，所有选定任务及其 \(metrics.crossSeedCount) 个辅种与本地文件均将被移除。")
                            .font(.caption)
                            .foregroundStyle(.red)
                    }
                }

                Section {
                    Picker("筛选", selection: $filter) {
                        ForEach(CrossSeedFilter.allCases) { f in
                            Text(f.rawValue).tag(f)
                        }
                    }
                    .pickerStyle(.segmented)

                    HStack {
                        Button("全选当前") {
                            selectedIDs.formUnion(cachedVisibleItems.map(\.id))
                        }
                        .font(.caption.weight(.semibold))
                        .buttonStyle(.borderless)
                        Spacer()
                        Button("清空选择", role: .destructive) {
                            selectedIDs.subtract(cachedVisibleItems.map(\.id))
                        }
                        .font(.caption.weight(.semibold))
                        .buttonStyle(.borderless)
                    }

                    ForEach(visibleSlice) { item in
                        DiagnosticSafeDeleteRowView(
                            item: item,
                            checked: selectedIDs.contains(item.id),
                            onToggle: {
                                if selectedIDs.contains(item.id) {
                                    selectedIDs.remove(item.id)
                                } else {
                                    selectedIDs.insert(item.id)
                                }
                            }
                        )
                        .onAppear {
                            if item.id == lastVisibleID, displayedCount < cachedVisibleItems.count {
                                displayedCount = min(cachedVisibleItems.count, displayedCount + Self.pageSize)
                            }
                        }
                    }

                    if displayedCount < cachedVisibleItems.count {
                        Button {
                            displayedCount = min(cachedVisibleItems.count, displayedCount + Self.pageSize)
                        } label: {
                            HStack {
                                Spacer()
                                Text("已显示 \(visibleSlice.count) / \(cachedVisibleItems.count) 项 · 点击加载更多")
                                    .font(.caption.weight(.semibold))
                                    .foregroundStyle(Color.accentColor)
                                Spacer()
                            }
                            .padding(.vertical, 4)
                        }
                        .buttonStyle(.plain)
                    }
                } header: {
                    Text("待清理任务 (\(selectedCount) / \(items.count))")
                }
            }
            .navigationTitle(title)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("取消") { dismiss() }
                        .disabled(isDeleting)
                }
                ToolbarItem(placement: .confirmationAction) {
                    if isDeleting {
                        ProgressView()
                    } else {
                        Button("确认清理 (\(selectedCount))", role: .destructive) {
                            let targets = candidateTorrents.filter { selectedIDs.contains($0.id) }
                            Task {
                                isDeleting = true
                                await appState.deleteDiagnosticTorrentsSafely(
                                    targets,
                                    deleteFiles: deleteFiles,
                                    deleteCrossSeed: deleteCrossSeed
                                )
                                isDeleting = false
                                dismiss()
                            }
                        }
                        .disabled(selectedCount == 0)
                    }
                }
            }
            .onChange(of: filter.rawValue) { _, _ in
                cachedVisibleItems = Self.filterCandidates(items, by: filter)
                displayedCount = Self.pageSize
            }
            .task {
                let poolSnapshot = appState.allTorrents
                let candidates = candidateTorrents
                let peerMap = await Task.detached(priority: .userInitiated) {
                    CrossSeedIndex(pool: poolSnapshot).buildCandidatePeerMap(for: candidates)
                }.value
                guard !Task.isCancelled else { return }
                candidatePeerMap = peerMap
            }
        }
    }
}

private struct DiagnosticSafeDeleteRowView: View {
    let item: TorrentTrackerDiagnostic
    let checked: Bool
    let onToggle: () -> Void

    var body: some View {
        Button(action: onToggle) {
            HStack(spacing: 10) {
                Image(systemName: checked ? "checkmark.circle.fill" : "circle")
                    .foregroundStyle(checked ? Color.red : Color.secondary)
                VStack(alignment: .leading, spacing: 2) {
                    Text(item.torrent.name)
                        .font(.caption.weight(.medium))
                        .foregroundStyle(.primary)
                        .lineLimit(1)
                    HStack(spacing: 6) {
                        Text(item.primaryTrackerDomain)
                            .font(.caption2.monospaced())
                            .foregroundStyle(.secondary)
                        Text("· \(Formatters.bytes(item.torrent.size))")
                            .font(.caption2.monospacedDigit())
                            .foregroundStyle(.secondary)
                        if item.hasCrossSeed {
                            Text("含 \(item.crossSeedCount) 辅种")
                                .font(.caption2.weight(.semibold))
                                .foregroundStyle(.teal)
                        }
                    }
                }
                Spacer(minLength: 0)
            }
        }
        .buttonStyle(.plain)
    }
}

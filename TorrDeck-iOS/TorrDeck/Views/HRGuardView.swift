import SwiftUI

// MARK: - Formatting & Display Helpers

private enum HRFormatHelpers {
    nonisolated static func pillDuration(_ seconds: Int64) -> String {
        guard seconds > 0 else { return "0m" }
        let d = seconds / 86_400
        let h = (seconds % 86_400) / 3_600
        let m = (seconds % 3_600) / 60
        if d > 0 {
            return h > 0 ? "\(d)d\(h)h" : "\(d)d"
        }
        if h > 0 {
            return m > 0 ? "\(h)h\(m)m" : "\(h)h"
        }
        if m > 0 {
            return "\(m)m"
        }
        return "<1m"
    }

    nonisolated static func readableDuration(_ seconds: Int64) -> String {
        guard seconds > 0 else { return "0 分钟" }
        let d = seconds / 86_400
        let h = (seconds % 86_400) / 3_600
        let m = (seconds % 3_600) / 60
        if d > 0 {
            return h > 0 ? "\(d)天 \(h)小时" : "\(d)天"
        }
        if h > 0 {
            return m > 0 ? "\(h)小时 \(m)分" : "\(h)小时"
        }
        if m > 0 {
            return "\(m)分钟"
        }
        return "不足 1 分钟"
    }

    nonisolated static func ratio(_ value: Double) -> String {
        guard value.isFinite else { return "0.00" }
        return String(format: "%.2f", max(0, value))
    }

    nonisolated static func hours(_ value: Double) -> String {
        guard value.isFinite, value > 0 else { return "不要求" }
        let rounded = (value * 10).rounded() / 10
        if rounded >= 24, rounded.truncatingRemainder(dividingBy: 24) == 0 {
            return "\(Int(rounded))h (\(Int(rounded / 24))天)"
        }
        if rounded.truncatingRemainder(dividingBy: 1) == 0 {
            return "\(Int(rounded))h"
        }
        return String(format: "%.1fh", rounded)
    }

    nonisolated static func normalizedRuleDomain(_ raw: String) -> String {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        if trimmed == "*" { return "*" }
        return HRGuardEngine.normalizeDomain(trimmed)
    }

    nonisolated static func ruleDisplayTitle(_ rule: SiteHRRule) -> String {
        let trimmedName = rule.displayName.trimmingCharacters(in: .whitespacesAndNewlines)
        if !trimmedName.isEmpty { return trimmedName }
        return rule.trackerDomain == "*" ? "全局兜底规则" : rule.trackerDomain
    }

    nonisolated static func satisfyModeShortLabel(_ mode: HRSatisfyMode) -> String {
        switch mode {
        case .any: "任一达标"
        case .all: "同时达标"
        }
    }

    nonisolated static func satisfyModeDescription(_ mode: HRSatisfyMode) -> String {
        switch mode {
        case .any: "满足做种时长或分享率之一即可安全撤种"
        case .all: "需同时满足做种时长与分享率要求才算达标"
        }
    }

    nonisolated static func satisfiedReasonLabel(_ evaluation: HRGuardEngine.HREvaluation) -> String {
        if evaluation.satisfiedByTime && evaluation.satisfiedByRatio {
            return "时长 & 分享率达标"
        }
        if evaluation.satisfiedByTime {
            return "时长达标"
        }
        if evaluation.satisfiedByRatio {
            return "分享率达标"
        }
        return "已达标"
    }

    nonisolated static func templateSummary(_ template: HRGuardEngine.HRRuleTemplate) -> String {
        var parts: [String] = []
        if template.minSeedingHours > 0 {
            parts.append(hours(template.minSeedingHours))
        }
        if template.minRatio > 0 {
            parts.append("分享率 \(ratio(template.minRatio))")
        }
        parts.append(satisfyModeShortLabel(template.satisfyMode))
        return parts.joined(separator: " · ")
    }
}

// MARK: - Reusable Component 1: HRStatusBadge (Torrent Row Pill)

struct HRStatusBadge: View, Equatable {
    let evaluation: HRGuardEngine.HREvaluation
    let compact: Bool

    init(evaluation: HRGuardEngine.HREvaluation, compact: Bool = true) {
        self.evaluation = evaluation
        self.compact = compact
    }

    nonisolated static func == (lhs: HRStatusBadge, rhs: HRStatusBadge) -> Bool {
        lhs.compact == rhs.compact && lhs.evaluation == rhs.evaluation
    }

    var body: some View {
        switch evaluation.state {
        case .untracked:
            EmptyView()
        case .atRisk:
            HStack(spacing: 3) {
                Image(systemName: "shield.lefthalf.filled")
                    .font(.system(size: 9, weight: .bold))
                Text(atRiskLabel)
                    .font(.caption2.weight(.semibold).monospacedDigit())
                    .lineLimit(1)
            }
            .foregroundStyle(.orange)
            .padding(.horizontal, 6)
            .padding(.vertical, 2)
            .background(Color.orange.opacity(0.16), in: Capsule())
            .accessibilityLabel("H&R 保护中，\(atRiskAccessibilityLabel)")
        case .satisfied:
            HStack(spacing: 3) {
                Image(systemName: "checkmark.shield.fill")
                    .font(.system(size: 9, weight: .bold))
                Text(compact ? "H&R ✓" : "H&R 已达标")
                    .font(.caption2.weight(.semibold))
                    .lineLimit(1)
            }
            .foregroundStyle(.green)
            .padding(.horizontal, 6)
            .padding(.vertical, 2)
            .background(Color.green.opacity(0.15), in: Capsule())
            .accessibilityLabel("H&R 已达标")
        }
    }

    private var atRiskLabel: String {
        if evaluation.remainingSeedingSeconds > 0 {
            return "H&R 剩 \(HRFormatHelpers.pillDuration(evaluation.remainingSeedingSeconds))"
        }
        if evaluation.requiredRatio > 0 && !evaluation.satisfiedByRatio {
            return compact
                ? "H&R 需率\(HRFormatHelpers.ratio(evaluation.requiredRatio))"
                : "H&R 分享率 \(HRFormatHelpers.ratio(evaluation.currentRatio))/\(HRFormatHelpers.ratio(evaluation.requiredRatio))"
        }
        return "H&R 未达标"
    }

    private var atRiskAccessibilityLabel: String {
        if evaluation.remainingSeedingSeconds > 0 {
            return "剩余 \(HRFormatHelpers.readableDuration(evaluation.remainingSeedingSeconds))"
        }
        return "尚未满足分享率要求"
    }
}

// MARK: - Reusable Component 2: HRDeleteWarningBanner (Single & Batch Delete Dialogs)

struct HRDeleteWarningBanner: View {
    let summary: HRGuardEngine.HRDeleteWarningSummary
    @Environment(\.accessibilityReduceTransparency) private var reduceTransparency
    @Environment(\.colorScheme) private var colorScheme

    init(summary: HRGuardEngine.HRDeleteWarningSummary) {
        self.summary = summary
    }

    var body: some View {
        if summary.atRiskCount > 0 {
            let shape = RoundedRectangle(cornerRadius: 16, style: .continuous)
            VStack(alignment: .leading, spacing: 8) {
                HStack(alignment: .top, spacing: 10) {
                    Image(systemName: "exclamationmark.shield.fill")
                        .font(.title3.weight(.semibold))
                        .foregroundStyle(.red)
                        .frame(width: 30, height: 30)
                        .background(Color.red.opacity(0.16), in: RoundedRectangle(cornerRadius: 9, style: .continuous))

                    VStack(alignment: .leading, spacing: 3) {
                        Text("H&R 违约风险 · \(summary.atRiskCount) 个任务未达标")
                            .font(.subheadline.weight(.bold))
                            .foregroundStyle(.red)

                        if summary.maxRemainingSeconds > 0 {
                            Text("最长还需继续做种 \(HRFormatHelpers.readableDuration(summary.maxRemainingSeconds))")
                                .font(.caption.weight(.semibold).monospacedDigit())
                                .foregroundStyle(.orange)
                        } else {
                            Text("包含未满足目标分享率要求的 H&R 保种任务")
                                .font(.caption.weight(.semibold))
                                .foregroundStyle(.orange)
                        }
                    }

                    Spacer(minLength: 0)
                }

                if !summary.affectedSites.isEmpty {
                    let previewSites = Array(summary.affectedSites.prefix(4))
                    let overflowCount = max(0, summary.affectedSites.count - previewSites.count)
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: 6) {
                            ForEach(previewSites, id: \.self) { site in
                                Text(site)
                                    .font(.caption2.weight(.medium).monospaced())
                                    .foregroundStyle(.primary)
                                    .padding(.horizontal, 7)
                                    .padding(.vertical, 3)
                                    .background(Color.red.opacity(0.12), in: Capsule())
                            }
                            if overflowCount > 0 {
                                Text("+\(overflowCount) 站")
                                    .font(.caption2.weight(.semibold))
                                    .foregroundStyle(.secondary)
                            }
                        }
                    }
                }

                Text("现在删除可能触发站点 H&R 扣分或下载权限警告，建议等待达标后再清理。")
                    .font(.caption2)
                    .foregroundStyle(.secondary)
                    .fixedSize(horizontal: false, vertical: true)
            }
            .padding(12)
            .background {
                ZStack {
                    if reduceTransparency {
                        shape.fill(Color(.secondarySystemGroupedBackground))
                        shape.fill(Color.red.opacity(colorScheme == .dark ? 0.22 : 0.12))
                    } else {
                        shape.fill(Material.ultraThinMaterial)
                        shape.fill(
                            LinearGradient(
                                colors: [
                                    Color.red.opacity(colorScheme == .dark ? 0.24 : 0.14),
                                    Color.orange.opacity(colorScheme == .dark ? 0.16 : 0.10)
                                ],
                                startPoint: .topLeading,
                                endPoint: .bottomTrailing
                            )
                        )
                    }
                    shape.strokeBorder(Color.red.opacity(0.45), lineWidth: 1)
                }
            }
            .accessibilityElement(children: .combine)
        }
    }
}

// MARK: - Reusable Component 3: HRDetailProgressCard (Torrent Detail Overview)

struct HRDetailProgressCard: View {
    let evaluation: HRGuardEngine.HREvaluation
    let isSyncing: Bool
    let onSyncShareLimits: (() -> Void)?

    init(
        evaluation: HRGuardEngine.HREvaluation,
        isSyncing: Bool = false,
        onSyncShareLimits: (() -> Void)? = nil
    ) {
        self.evaluation = evaluation
        self.isSyncing = isSyncing
        self.onSyncShareLimits = onSyncShareLimits
    }

    var body: some View {
        if evaluation.state != .untracked {
            let isAtRisk = evaluation.state == .atRisk
            let accentTint: Color = isAtRisk ? .orange : .green

            GlassContentCard(cornerRadius: 20, tint: accentTint.opacity(0.08)) {
                VStack(alignment: .leading, spacing: 12) {
                    HStack(alignment: .center, spacing: 10) {
                        Image(systemName: isAtRisk ? "shield.lefthalf.filled" : "checkmark.shield.fill")
                            .font(.subheadline.weight(.semibold))
                            .foregroundStyle(accentTint)
                            .frame(width: 34, height: 34)
                            .background(accentTint.opacity(0.16), in: RoundedRectangle(cornerRadius: 10, style: .continuous))

                        VStack(alignment: .leading, spacing: 2) {
                            HStack(spacing: 6) {
                                Text("H&R 保种守护")
                                    .font(.subheadline.weight(.bold))
                                if let rule = evaluation.matchedRule {
                                    Text(HRFormatHelpers.ruleDisplayTitle(rule))
                                        .font(.caption2.weight(.medium))
                                        .foregroundStyle(.secondary)
                                        .padding(.horizontal, 6)
                                        .padding(.vertical, 2)
                                        .background(Color.secondary.opacity(0.14), in: Capsule())
                                        .lineLimit(1)
                                }
                            }
                            Text(statusSubtitle)
                                .font(.caption)
                                .foregroundStyle(isAtRisk ? .orange : .green)
                        }

                        Spacer(minLength: 4)

                        Text(isAtRisk ? "保护中" : "已达标")
                            .font(.caption2.weight(.bold))
                            .foregroundStyle(accentTint)
                            .padding(.horizontal, 8)
                            .padding(.vertical, 4)
                            .background(accentTint.opacity(0.16), in: Capsule())
                    }

                    HRDualProgressBars(evaluation: evaluation, compact: false)

                    if let rule = evaluation.matchedRule {
                        HStack(spacing: 8) {
                            Image(systemName: "info.circle")
                                .font(.caption2)
                                .foregroundStyle(.secondary)
                            Text(HRFormatHelpers.satisfyModeDescription(rule.satisfyMode))
                                .font(.caption2)
                                .foregroundStyle(.secondary)
                            Spacer(minLength: 0)
                        }
                    }

                    if let onSyncShareLimits, evaluation.matchedRule != nil {
                        Button {
                            onSyncShareLimits()
                        } label: {
                            HStack(spacing: 6) {
                                if isSyncing {
                                    ProgressView()
                                        .controlSize(.small)
                                } else {
                                    Image(systemName: "arrow.up.to.line.compact")
                                        .font(.caption.weight(.semibold))
                                }
                                Text(isSyncing ? "正在下发限制..." : "下发服务端限制")
                                    .font(.caption.weight(.semibold))
                            }
                            .frame(maxWidth: .infinity)
                            .padding(.vertical, 8)
                            .foregroundStyle(accentTint)
                            .background(accentTint.opacity(0.14), in: RoundedRectangle(cornerRadius: 12, style: .continuous))
                        }
                        .buttonStyle(.plain)
                        .disabled(isSyncing)
                    }
                }
            }
        }
    }

    private var statusSubtitle: String {
        switch evaluation.state {
        case .untracked:
            return ""
        case .atRisk:
            if evaluation.remainingSeedingSeconds > 0 {
                return "距离时长达标还剩 \(HRFormatHelpers.readableDuration(evaluation.remainingSeedingSeconds))"
            }
            return "做种时长已满足，等待分享率达标"
        case .satisfied:
            return "可安全撤种 · \(HRFormatHelpers.satisfiedReasonLabel(evaluation))"
        }
    }
}

// MARK: - Shared Dual Progress Bars

private struct HRDualProgressBars: View {
    let evaluation: HRGuardEngine.HREvaluation
    var compact: Bool = true

    var body: some View {
        VStack(alignment: .leading, spacing: compact ? 6 : 8) {
            if evaluation.requiredSeedingSeconds > 0 {
                progressRow(
                    title: "做种时长",
                    valueText: "\(HRFormatHelpers.pillDuration(evaluation.seedingSeconds)) / \(HRFormatHelpers.pillDuration(evaluation.requiredSeedingSeconds))",
                    progress: evaluation.timeProgress,
                    satisfied: evaluation.satisfiedByTime,
                    activeTint: .orange
                )
            }

            if evaluation.requiredRatio > 0 {
                progressRow(
                    title: "分享率",
                    valueText: "\(HRFormatHelpers.ratio(evaluation.currentRatio)) / \(HRFormatHelpers.ratio(evaluation.requiredRatio))",
                    progress: evaluation.ratioProgress,
                    satisfied: evaluation.satisfiedByRatio,
                    activeTint: .blue
                )
            }
        }
    }

    private func progressRow(
        title: String,
        valueText: String,
        progress: Double,
        satisfied: Bool,
        activeTint: Color
    ) -> some View {
        let clamped = min(max(progress.isFinite ? progress : 0, 0), 1)
        let barColor: Color = satisfied ? .green : activeTint

        return VStack(alignment: .leading, spacing: 3) {
            HStack(spacing: 6) {
                Text(title)
                    .font(.caption2.weight(.medium))
                    .foregroundStyle(.secondary)
                if satisfied {
                    Image(systemName: "checkmark.circle.fill")
                        .font(.system(size: 10, weight: .semibold))
                        .foregroundStyle(.green)
                }
                Spacer(minLength: 4)
                Text(valueText)
                    .font(.caption2.weight(.semibold).monospacedDigit())
                    .foregroundStyle(satisfied ? Color.green : Color.primary)
            }

            GeometryReader { geo in
                ZStack(alignment: .leading) {
                    Capsule()
                        .fill(Color.primary.opacity(0.09))
                    if clamped > 0 {
                        Capsule()
                            .fill(barColor)
                            .frame(width: max(6, geo.size.width * clamped))
                    }
                }
            }
            .frame(height: compact ? 5 : 6)
        }
    }
}

private struct HRDomainSummary: Identifiable, Equatable, Sendable {
    let domain: String
    let torrentCount: Int

    var id: String { domain }
}

// MARK: - Main HRGuardView

struct HRGuardView: View {
    enum Segment: Int, CaseIterable, Identifiable {
        case atRisk = 0
        case satisfied = 1
        case rules = 2

        var id: Int { rawValue }
    }

    private struct HREvaluatedItem: Identifiable, Equatable, Sendable {
        let torrent: TorrentItem
        let evaluation: HRGuardEngine.HREvaluation

        var id: String { torrent.id }
    }

    private struct HRComputationSnapshot: Sendable {
        let atRiskItems: [HREvaluatedItem]
        let satisfiedItems: [HREvaluatedItem]
        let activeDomains: [HRDomainSummary]
        let enabledRuleCount: Int
    }

    private struct EvaluationTaskKey: Equatable {
        let revision: Int
        let torrentCount: Int
        let rules: [SiteHRRule]
    }

    private struct RuleEditorPresentation: Identifiable {
        let id = UUID()
        let existingRule: SiteHRRule?
        let initialDomain: String
        let initialTemplate: HRGuardEngine.HRRuleTemplate?
    }

    private static let listPageSize = 40

    let torrents: [TorrentItem]
    let torrentsRevision: Int
    let rules: [SiteHRRule]
    let accentColor: Color
    let onUpdateRules: ([SiteHRRule]) -> Void
    let onSelectTorrent: (TorrentItem) -> Void
    let onSyncShareLimits: @MainActor (TorrentItem, SiteHRRule) async -> Void

    @State private var selectedSegment: Segment = .atRisk
    @State private var atRiskItems: [HREvaluatedItem] = []
    @State private var satisfiedItems: [HREvaluatedItem] = []
    @State private var activeDomains: [HRDomainSummary] = []
    @State private var enabledRuleCount: Int = 0
    @State private var hasEvaluatedOnce: Bool = false

    @State private var displayedAtRiskCount: Int = 40
    @State private var displayedSatisfiedCount: Int = 40
    @State private var syncingTorrentIDs: Set<String> = []

    @State private var editorPresentation: RuleEditorPresentation? = nil
    @State private var showSitePickerSheet: Bool = false
    @State private var rulePendingDelete: SiteHRRule? = nil

    init(
        torrents: [TorrentItem],
        torrentsRevision: Int = 0,
        rules: [SiteHRRule],
        accentColor: Color = .accentColor,
        onUpdateRules: @escaping ([SiteHRRule]) -> Void,
        onSelectTorrent: @escaping (TorrentItem) -> Void,
        onSyncShareLimits: @escaping @MainActor (TorrentItem, SiteHRRule) async -> Void
    ) {
        self.torrents = torrents
        self.torrentsRevision = torrentsRevision
        self.rules = rules
        self.accentColor = accentColor
        self.onUpdateRules = onUpdateRules
        self.onSelectTorrent = onSelectTorrent
        self.onSyncShareLimits = onSyncShareLimits
    }

    private var evaluationTaskKey: EvaluationTaskKey {
        EvaluationTaskKey(
            revision: torrentsRevision,
            torrentCount: torrents.count,
            rules: rules
        )
    }

    var body: some View {
        ScrollView {
            LazyVStack(spacing: 12) {
                summaryMetricsSection
                segmentPickerSection

                switch selectedSegment {
                case .atRisk:
                    atRiskSection
                case .satisfied:
                    satisfiedSection
                case .rules:
                    rulesSection
                }
            }
            .padding(.horizontal, 14)
            .padding(.top, 8)
            .padding(.bottom, 28)
        }
        .scrollEdgeEffectStyle(.soft, for: .vertical)
        .navigationTitle("H&R 保种守护")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .topBarTrailing) {
                Button {
                    editorPresentation = RuleEditorPresentation(
                        existingRule: nil,
                        initialDomain: "",
                        initialTemplate: nil
                    )
                } label: {
                    Image(systemName: "plus")
                }
                .accessibilityLabel("添加 H&R 规则")
            }
        }
        .task(id: evaluationTaskKey) {
            let snapshotTorrents = torrents
            let snapshotRules = rules
            let result = await Task.detached(priority: .userInitiated) {
                Self.computeSnapshot(torrents: snapshotTorrents, rules: snapshotRules)
            }.value
            guard !Task.isCancelled else { return }
            atRiskItems = result.atRiskItems
            satisfiedItems = result.satisfiedItems
            activeDomains = result.activeDomains
            enabledRuleCount = result.enabledRuleCount
            hasEvaluatedOnce = true
        }
        .onChange(of: selectedSegment) { _, _ in
            displayedAtRiskCount = Self.listPageSize
            displayedSatisfiedCount = Self.listPageSize
        }
        .sheet(item: $editorPresentation) { payload in
            HRRuleEditorSheet(
                existingRule: payload.existingRule,
                initialDomain: payload.initialDomain,
                initialTemplate: payload.initialTemplate,
                activeDomains: activeDomains.map(\.domain),
                accentColor: accentColor
            ) { savedRule in
                upsertRule(savedRule)
            }
        }
        .sheet(isPresented: $showSitePickerSheet) {
            HRActiveSitePickerSheet(
                activeDomains: activeDomains,
                configuredDomains: Set(rules.map { HRFormatHelpers.normalizedRuleDomain($0.trackerDomain) }),
                accentColor: accentColor
            ) { selectedDomain in
                showSitePickerSheet = false
                Task { @MainActor in
                    try? await Task.sleep(for: .milliseconds(220))
                    editorPresentation = RuleEditorPresentation(
                        existingRule: nil,
                        initialDomain: selectedDomain,
                        initialTemplate: nil
                    )
                }
            }
        }
        .alert(
            "删除 H&R 规则",
            isPresented: Binding(
                get: { rulePendingDelete != nil },
                set: { if !$0 { rulePendingDelete = nil } }
            ),
            presenting: rulePendingDelete
        ) { target in
            Button("删除", role: .destructive) {
                deleteRule(target)
                rulePendingDelete = nil
            }
            Button("取消", role: .cancel) {
                rulePendingDelete = nil
            }
        } message: { target in
            Text("确认删除「\(HRFormatHelpers.ruleDisplayTitle(target))」（\(target.trackerDomain)）规则吗？删除后对应站点任务将不再触发 H&R 保护提醒。")
        }
    }

    // MARK: - Off-Main Pure Evaluation

    nonisolated private static func computeSnapshot(
        torrents: [TorrentItem],
        rules: [SiteHRRule]
    ) -> HRComputationSnapshot {
        let index = HRGuardEngine.buildIndex(rules: rules)
        var atRisk: [HREvaluatedItem] = []
        var satisfied: [HREvaluatedItem] = []
        var domainCounts: [String: Int] = [:]

        atRisk.reserveCapacity(min(torrents.count, 128))
        satisfied.reserveCapacity(min(torrents.count, 128))

        for torrent in torrents {
            let rawDomain = torrent.trackerDomain
            if !rawDomain.isEmpty && rawDomain != "无 Tracker" {
                let normalized = HRGuardEngine.normalizeDomain(rawDomain)
                if !normalized.isEmpty {
                    domainCounts[normalized, default: 0] += 1
                }
            }

            let evaluation = HRGuardEngine.evaluate(torrent: torrent, index: index)
            switch evaluation.state {
            case .untracked:
                break
            case .atRisk:
                atRisk.append(HREvaluatedItem(torrent: torrent, evaluation: evaluation))
            case .satisfied:
                satisfied.append(HREvaluatedItem(torrent: torrent, evaluation: evaluation))
            }
        }

        atRisk.sort { lhs, rhs in
            if lhs.evaluation.remainingSeedingSeconds != rhs.evaluation.remainingSeedingSeconds {
                return lhs.evaluation.remainingSeedingSeconds < rhs.evaluation.remainingSeedingSeconds
            }
            return lhs.torrent.name.localizedStandardCompare(rhs.torrent.name) == .orderedAscending
        }

        satisfied.sort { lhs, rhs in
            if lhs.evaluation.seedingSeconds != rhs.evaluation.seedingSeconds {
                return lhs.evaluation.seedingSeconds > rhs.evaluation.seedingSeconds
            }
            return lhs.torrent.name.localizedStandardCompare(rhs.torrent.name) == .orderedAscending
        }

        let sortedDomains = domainCounts
            .map { HRDomainSummary(domain: $0.key, torrentCount: $0.value) }
            .sorted { lhs, rhs in
                if lhs.torrentCount != rhs.torrentCount {
                    return lhs.torrentCount > rhs.torrentCount
                }
                return lhs.domain < rhs.domain
            }

        let enabledCount = rules.reduce(into: 0) { count, rule in
            if rule.enabled { count += 1 }
        }

        return HRComputationSnapshot(
            atRiskItems: atRisk,
            satisfiedItems: satisfied,
            activeDomains: sortedDomains,
            enabledRuleCount: enabledCount
        )
    }

    // MARK: - Summary Metric Cards

    private var summaryMetricsSection: some View {
        VStack(spacing: 10) {
            HStack(spacing: 10) {
                summaryMetricCard(
                    title: "保护中",
                    subtitle: "未达标",
                    value: hasEvaluatedOnce ? "\(atRiskItems.count)" : "-",
                    systemImage: "shield.lefthalf.filled",
                    tint: .orange,
                    isHighlighted: selectedSegment == .atRisk
                ) {
                    selectedSegment = .atRisk
                }

                summaryMetricCard(
                    title: "已达标",
                    subtitle: "可安全清理",
                    value: hasEvaluatedOnce ? "\(satisfiedItems.count)" : "-",
                    systemImage: "checkmark.shield.fill",
                    tint: .green,
                    isHighlighted: selectedSegment == .satisfied
                ) {
                    selectedSegment = .satisfied
                }

                summaryMetricCard(
                    title: "已配规则",
                    subtitle: "启用 \(enabledRuleCount)",
                    value: "\(rules.count)",
                    systemImage: "slider.horizontal.3",
                    tint: accentColor,
                    isHighlighted: selectedSegment == .rules
                ) {
                    selectedSegment = .rules
                }
            }

            if rules.isEmpty {
                GlassContentCard(cornerRadius: 18, tint: accentColor.opacity(0.08)) {
                    HStack(alignment: .center, spacing: 10) {
                        Image(systemName: "shield.checkered")
                            .font(.title3.weight(.semibold))
                            .foregroundStyle(accentColor)
                            .frame(width: 34, height: 34)
                            .background(accentColor.opacity(0.15), in: RoundedRectangle(cornerRadius: 10, style: .continuous))

                        VStack(alignment: .leading, spacing: 2) {
                            Text("尚未配置站点 H&R 规则")
                                .font(.subheadline.weight(.semibold))
                            Text("添加各站点或全局兜底规则后，将自动跟踪保种进度并在删种时预警。")
                                .font(.caption2)
                                .foregroundStyle(.secondary)
                        }

                        Spacer(minLength: 4)

                        Button {
                            selectedSegment = .rules
                        } label: {
                            Text("去配置")
                                .font(.caption.weight(.semibold))
                                .foregroundStyle(.white)
                                .padding(.horizontal, 10)
                                .padding(.vertical, 6)
                                .background(accentColor, in: Capsule())
                        }
                        .buttonStyle(.plain)
                    }
                }
            }
        }
    }

    private func summaryMetricCard(
        title: String,
        subtitle: String,
        value: String,
        systemImage: String,
        tint: Color,
        isHighlighted: Bool,
        action: @escaping () -> Void
    ) -> some View {
        Button(action: action) {
            GlassContentCard(
                cornerRadius: 18,
                tint: isHighlighted ? tint.opacity(0.10) : nil,
                isSelected: isHighlighted,
                padding: 12
            ) {
                VStack(alignment: .leading, spacing: 6) {
                    HStack(spacing: 6) {
                        Image(systemName: systemImage)
                            .font(.caption.weight(.semibold))
                            .foregroundStyle(tint)
                        Spacer(minLength: 0)
                        Text(value)
                            .font(.title3.weight(.bold).monospacedDigit())
                            .foregroundStyle(tint)
                    }
                    VStack(alignment: .leading, spacing: 1) {
                        Text(title)
                            .font(.caption.weight(.semibold))
                            .foregroundStyle(.primary)
                            .lineLimit(1)
                        Text(subtitle)
                            .font(.caption2)
                            .foregroundStyle(.secondary)
                            .lineLimit(1)
                    }
                }
                .frame(maxWidth: .infinity, alignment: .leading)
            }
        }
        .buttonStyle(.plain)
    }

    // MARK: - 3-Segment Picker

    private var segmentPickerSection: some View {
        Picker("H&R 视图切换", selection: $selectedSegment) {
            Text("保护中 (\(atRiskItems.count))").tag(Segment.atRisk)
            Text("已达标 (\(satisfiedItems.count))").tag(Segment.satisfied)
            Text("规则配置 (\(rules.count))").tag(Segment.rules)
        }
        .pickerStyle(.segmented)
        .padding(.vertical, 2)
    }

    // MARK: - Segment 1: At-Risk List

    @ViewBuilder
    private var atRiskSection: some View {
        if !hasEvaluatedOnce && !torrents.isEmpty && !rules.isEmpty {
            GlassContentCard(cornerRadius: 20) {
                HStack(spacing: 10) {
                    ProgressView()
                    Text("正在评估 H&R 保种进度...")
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                    Spacer()
                }
            }
        } else if atRiskItems.isEmpty {
            GlassContentCard(cornerRadius: 20) {
                VStack(spacing: 10) {
                    Image(systemName: rules.isEmpty ? "shield.slash" : "checkmark.shield.fill")
                        .font(.largeTitle)
                        .foregroundStyle(rules.isEmpty ? Color.secondary : Color.green)
                    Text(rules.isEmpty ? "暂无生效的 H&R 规则" : "当前无未达标 H&R 任务")
                        .font(.headline)
                    Text(
                        rules.isEmpty
                            ? "前往「规则配置」从当前站点或通用模板添加规则。"
                            : "所有匹配规则的任务均已达标，或暂未匹配到正在做种的种子。"
                    )
                    .font(.caption)
                    .foregroundStyle(.secondary)
                    .multilineTextAlignment(.center)

                    if rules.isEmpty {
                        Button {
                            selectedSegment = .rules
                        } label: {
                            Label("添加站点规则", systemImage: "plus.circle.fill")
                                .font(.caption.weight(.semibold))
                                .foregroundStyle(.white)
                                .padding(.horizontal, 14)
                                .padding(.vertical, 8)
                                .background(accentColor, in: Capsule())
                        }
                        .buttonStyle(.plain)
                        .padding(.top, 2)
                    }
                }
                .frame(maxWidth: .infinity)
                .padding(.vertical, 14)
            }
        } else {
            let visibleItems = Array(atRiskItems.prefix(displayedAtRiskCount))
            ForEach(visibleItems) { item in
                HRAtRiskTorrentCard(
                    torrent: item.torrent,
                    evaluation: item.evaluation,
                    isSyncing: syncingTorrentIDs.contains(item.torrent.id),
                    accentColor: accentColor,
                    onSelect: { onSelectTorrent(item.torrent) },
                    onSyncShareLimits: { rule in
                        triggerSyncShareLimits(torrent: item.torrent, rule: rule)
                    }
                )
                .onAppear {
                    if item.id == visibleItems.last?.id,
                       displayedAtRiskCount < atRiskItems.count {
                        displayedAtRiskCount = min(atRiskItems.count, displayedAtRiskCount + Self.listPageSize)
                    }
                }
            }

            if displayedAtRiskCount < atRiskItems.count {
                loadMoreButton(
                    shown: visibleItems.count,
                    total: atRiskItems.count
                ) {
                    displayedAtRiskCount = min(atRiskItems.count, displayedAtRiskCount + Self.listPageSize)
                }
            }
        }
    }

    // MARK: - Segment 2: Satisfied List

    @ViewBuilder
    private var satisfiedSection: some View {
        if satisfiedItems.isEmpty {
            GlassContentCard(cornerRadius: 20) {
                VStack(spacing: 10) {
                    Image(systemName: "tray")
                        .font(.largeTitle)
                        .foregroundStyle(.secondary)
                    Text("暂无已达标任务")
                        .font(.headline)
                    Text(
                        rules.isEmpty
                            ? "配置规则后，已满足做种时长或分享率要求的任务会展示在这里。"
                            : "匹配规则的任务达标后会自动归入此处，方便安心整理与清理。"
                    )
                    .font(.caption)
                    .foregroundStyle(.secondary)
                    .multilineTextAlignment(.center)
                }
                .frame(maxWidth: .infinity)
                .padding(.vertical, 14)
            }
        } else {
            let visibleItems = Array(satisfiedItems.prefix(displayedSatisfiedCount))
            ForEach(visibleItems) { item in
                HRSatisfiedTorrentCard(
                    torrent: item.torrent,
                    evaluation: item.evaluation,
                    onSelect: { onSelectTorrent(item.torrent) }
                )
                .onAppear {
                    if item.id == visibleItems.last?.id,
                       displayedSatisfiedCount < satisfiedItems.count {
                        displayedSatisfiedCount = min(satisfiedItems.count, displayedSatisfiedCount + Self.listPageSize)
                    }
                }
            }

            if displayedSatisfiedCount < satisfiedItems.count {
                loadMoreButton(
                    shown: visibleItems.count,
                    total: satisfiedItems.count
                ) {
                    displayedSatisfiedCount = min(satisfiedItems.count, displayedSatisfiedCount + Self.listPageSize)
                }
            }
        }
    }

    // MARK: - Segment 3: Rules Management

    private var rulesSection: some View {
        VStack(alignment: .leading, spacing: 12) {
            GlassContentCard(cornerRadius: 20) {
                VStack(alignment: .leading, spacing: 12) {
                    HStack {
                        Text("快速添加规则")
                            .font(.subheadline.weight(.bold))
                        Spacer()
                        if !activeDomains.isEmpty {
                            Text("识别到 \(activeDomains.count) 个活跃站点")
                                .font(.caption2.monospacedDigit())
                                .foregroundStyle(.secondary)
                        }
                    }

                    HStack(spacing: 8) {
                        Button {
                            showSitePickerSheet = true
                        } label: {
                            Label("从当前站点添加", systemImage: "plus.magnifyingglass")
                                .font(.caption.weight(.semibold))
                                .frame(maxWidth: .infinity)
                                .padding(.vertical, 9)
                                .foregroundStyle(.white)
                                .background(accentColor, in: RoundedRectangle(cornerRadius: 12, style: .continuous))
                        }
                        .buttonStyle(.plain)

                        Button {
                            editorPresentation = RuleEditorPresentation(
                                existingRule: nil,
                                initialDomain: "",
                                initialTemplate: nil
                            )
                        } label: {
                            Label("自定义规则", systemImage: "plus")
                                .font(.caption.weight(.semibold))
                                .padding(.horizontal, 14)
                                .padding(.vertical, 9)
                                .foregroundStyle(.primary)
                                .background(Color.secondary.opacity(0.14), in: RoundedRectangle(cornerRadius: 12, style: .continuous))
                        }
                        .buttonStyle(.plain)
                    }

                    VStack(alignment: .leading, spacing: 6) {
                        Text("常见 PT 规则模板（点选后填入站点域名）")
                            .font(.caption2.weight(.medium))
                            .foregroundStyle(.secondary)

                        ScrollView(.horizontal, showsIndicators: false) {
                            HStack(spacing: 8) {
                                ForEach(Array(HRGuardEngine.templates.enumerated()), id: \.offset) { _, template in
                                    Button {
                                        editorPresentation = RuleEditorPresentation(
                                            existingRule: nil,
                                            initialDomain: "",
                                            initialTemplate: template
                                        )
                                    } label: {
                                        VStack(alignment: .leading, spacing: 2) {
                                            Text(template.name)
                                                .font(.caption.weight(.semibold))
                                                .foregroundStyle(.primary)
                                            Text(HRFormatHelpers.templateSummary(template))
                                                .font(.caption2.monospacedDigit())
                                                .foregroundStyle(.secondary)
                                        }
                                        .padding(.horizontal, 10)
                                        .padding(.vertical, 7)
                                        .background(Color.secondary.opacity(0.11), in: RoundedRectangle(cornerRadius: 12, style: .continuous))
                                    }
                                    .buttonStyle(.plain)
                                }
                            }
                        }
                    }
                }
            }

            if rules.isEmpty {
                GlassContentCard(cornerRadius: 18) {
                    VStack(spacing: 8) {
                        Image(systemName: "doc.badge.gearshape")
                            .font(.title)
                            .foregroundStyle(.secondary)
                        Text("规则列表为空")
                            .font(.subheadline.weight(.semibold))
                        Text("支持按站点 Tracker 域名精细配置，或使用 * 作为全局兜底规则。")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                            .multilineTextAlignment(.center)
                    }
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 12)
                }
            } else {
                HubSectionHeader(title: "已配置规则（\(rules.count)）")
                ForEach(rules) { rule in
                    ruleCard(rule)
                }
            }
        }
    }

    private func ruleCard(_ rule: SiteHRRule) -> some View {
        GlassContentCard(cornerRadius: 18, tint: rule.enabled ? nil : Color.secondary.opacity(0.05)) {
            VStack(alignment: .leading, spacing: 10) {
                HStack(alignment: .center, spacing: 10) {
                    Image(systemName: rule.trackerDomain == "*" ? "globe" : "shield.lefthalf.filled")
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(rule.enabled ? accentColor : Color.secondary)
                        .frame(width: 32, height: 32)
                        .background(
                            (rule.enabled ? accentColor : Color.secondary).opacity(0.14),
                            in: RoundedRectangle(cornerRadius: 9, style: .continuous)
                        )

                    VStack(alignment: .leading, spacing: 2) {
                        Text(HRFormatHelpers.ruleDisplayTitle(rule))
                            .font(.subheadline.weight(.semibold))
                            .foregroundStyle(rule.enabled ? .primary : .secondary)
                            .lineLimit(1)
                        Text(rule.trackerDomain == "*" ? "*（全局兜底匹配）" : rule.trackerDomain)
                            .font(.caption2.monospaced())
                            .foregroundStyle(.secondary)
                            .lineLimit(1)
                    }

                    Spacer(minLength: 4)

                    Toggle(
                        "启用规则",
                        isOn: Binding(
                            get: { rule.enabled },
                            set: { newValue in toggleRule(rule, enabled: newValue) }
                        )
                    )
                    .labelsHidden()
                    .tint(accentColor)
                }

                HStack(spacing: 6) {
                    if rule.minSeedingHours > 0 {
                        criteriaPill(
                            icon: "clock",
                            text: "时长 ≥ \(HRFormatHelpers.hours(rule.minSeedingHours))",
                            tint: .orange
                        )
                    }
                    if rule.minRatio > 0 {
                        criteriaPill(
                            icon: "arrow.up.arrow.down",
                            text: "分享率 ≥ \(HRFormatHelpers.ratio(rule.minRatio))",
                            tint: .blue
                        )
                    }
                    criteriaPill(
                        icon: rule.satisfyMode == .all ? "checkmark.circle.badge.plus" : "checkmark.circle",
                        text: HRFormatHelpers.satisfyModeShortLabel(rule.satisfyMode),
                        tint: .secondary
                    )
                    Spacer(minLength: 0)
                }

                Divider().opacity(0.22)

                HStack(spacing: 10) {
                    Spacer()

                    Button {
                        editorPresentation = RuleEditorPresentation(
                            existingRule: rule,
                            initialDomain: rule.trackerDomain,
                            initialTemplate: nil
                        )
                    } label: {
                        Label("编辑", systemImage: "pencil")
                            .font(.caption.weight(.semibold))
                            .foregroundStyle(accentColor)
                            .padding(.horizontal, 10)
                            .padding(.vertical, 5)
                            .background(accentColor.opacity(0.12), in: Capsule())
                    }
                    .buttonStyle(.plain)

                    Button {
                        rulePendingDelete = rule
                    } label: {
                        Label("删除", systemImage: "trash")
                            .font(.caption.weight(.semibold))
                            .foregroundStyle(.red)
                            .padding(.horizontal, 10)
                            .padding(.vertical, 5)
                            .background(Color.red.opacity(0.12), in: Capsule())
                    }
                    .buttonStyle(.plain)
                }
            }
        }
    }

    private func criteriaPill(icon: String, text: String, tint: Color) -> some View {
        HStack(spacing: 3) {
            Image(systemName: icon)
                .font(.system(size: 10, weight: .semibold))
            Text(text)
                .font(.caption2.weight(.medium).monospacedDigit())
                .lineLimit(1)
        }
        .foregroundStyle(tint)
        .padding(.horizontal, 7)
        .padding(.vertical, 3)
        .background(tint.opacity(0.12), in: Capsule())
    }

    private func loadMoreButton(shown: Int, total: Int, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Text("已显示 \(shown) / \(total) 条 · 点击加载更多")
                .font(.caption.weight(.semibold).monospacedDigit())
                .foregroundStyle(accentColor)
                .frame(maxWidth: .infinity)
                .padding(.vertical, 10)
                .background(accentColor.opacity(0.12), in: RoundedRectangle(cornerRadius: 14, style: .continuous))
        }
        .buttonStyle(.plain)
    }

    // MARK: - Rule Mutations & Sync Actions

    private func upsertRule(_ saved: SiteHRRule) {
        var updated = rules
        if let idx = updated.firstIndex(where: { $0.id == saved.id }) {
            updated[idx] = saved
        } else {
            let targetDomain = HRFormatHelpers.normalizedRuleDomain(saved.trackerDomain)
            if let dupIdx = updated.firstIndex(where: { HRFormatHelpers.normalizedRuleDomain($0.trackerDomain) == targetDomain }) {
                updated[dupIdx] = saved
            } else {
                updated.append(saved)
            }
        }
        onUpdateRules(updated)
    }

    private func toggleRule(_ rule: SiteHRRule, enabled: Bool) {
        var updated = rules
        guard let idx = updated.firstIndex(where: { $0.id == rule.id }) else { return }
        updated[idx].enabled = enabled
        onUpdateRules(updated)
    }

    private func deleteRule(_ rule: SiteHRRule) {
        let updated = rules.filter { $0.id != rule.id }
        onUpdateRules(updated)
    }

    private func triggerSyncShareLimits(torrent: TorrentItem, rule: SiteHRRule) {
        guard !syncingTorrentIDs.contains(torrent.id) else { return }
        syncingTorrentIDs.insert(torrent.id)
        Task {
            await onSyncShareLimits(torrent, rule)
            syncingTorrentIDs.remove(torrent.id)
        }
    }
}

// MARK: - List Row Cards (No .glassEffect inside LazyVStack)

private struct HRAtRiskTorrentCard: View {
    let torrent: TorrentItem
    let evaluation: HRGuardEngine.HREvaluation
    let isSyncing: Bool
    let accentColor: Color
    let onSelect: () -> Void
    let onSyncShareLimits: (SiteHRRule) -> Void

    var body: some View {
        GlassContentCard(cornerRadius: 18) {
            VStack(alignment: .leading, spacing: 10) {
                Button(action: onSelect) {
                    VStack(alignment: .leading, spacing: 9) {
                        HStack(alignment: .top, spacing: 8) {
                            VStack(alignment: .leading, spacing: 4) {
                                Text(torrent.name)
                                    .font(.subheadline.weight(.semibold))
                                    .foregroundStyle(.primary)
                                    .lineLimit(2)
                                    .multilineTextAlignment(.leading)

                                HStack(spacing: 6) {
                                    if let rule = evaluation.matchedRule {
                                        Text(HRFormatHelpers.ruleDisplayTitle(rule))
                                            .font(.caption2.weight(.medium))
                                            .foregroundStyle(.secondary)
                                            .padding(.horizontal, 6)
                                            .padding(.vertical, 2)
                                            .background(Color.secondary.opacity(0.14), in: Capsule())
                                            .lineLimit(1)
                                    }
                                    if !torrent.trackerDomain.isEmpty && torrent.trackerDomain != "无 Tracker" {
                                        Text(torrent.trackerDomain)
                                            .font(.caption2.monospaced())
                                            .foregroundStyle(.secondary)
                                            .lineLimit(1)
                                    }
                                    Text(Formatters.bytes(torrent.size))
                                        .font(.caption2.monospacedDigit())
                                        .foregroundStyle(.secondary)
                                }
                            }

                            Spacer(minLength: 4)

                            VStack(alignment: .trailing, spacing: 2) {
                                Text(
                                    evaluation.remainingSeedingSeconds > 0
                                        ? "剩 \(HRFormatHelpers.pillDuration(evaluation.remainingSeedingSeconds))"
                                        : "需分享率"
                                )
                                .font(.caption.weight(.bold).monospacedDigit())
                                .foregroundStyle(.orange)
                                .padding(.horizontal, 8)
                                .padding(.vertical, 4)
                                .background(Color.orange.opacity(0.16), in: Capsule())
                                .fixedSize(horizontal: true, vertical: false)

                                Image(systemName: "chevron.right")
                                    .font(.caption2.weight(.semibold))
                                    .foregroundStyle(.tertiary)
                                    .padding(.top, 2)
                            }
                        }

                        HRDualProgressBars(evaluation: evaluation, compact: true)
                    }
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)

                if let rule = evaluation.matchedRule {
                    Divider().opacity(0.22)

                    HStack(spacing: 8) {
                        Text(HRFormatHelpers.satisfyModeShortLabel(rule.satisfyMode))
                            .font(.caption2.weight(.medium))
                            .foregroundStyle(.secondary)

                        if evaluation.remainingSeedingSeconds > 0 {
                            Text("· 还需 \(HRFormatHelpers.readableDuration(evaluation.remainingSeedingSeconds))")
                                .font(.caption2.monospacedDigit())
                                .foregroundStyle(.orange)
                                .lineLimit(1)
                        }

                        Spacer(minLength: 4)

                        Button {
                            onSyncShareLimits(rule)
                        } label: {
                            HStack(spacing: 4) {
                                if isSyncing {
                                    ProgressView()
                                        .controlSize(.mini)
                                } else {
                                    Image(systemName: "arrow.up.to.line.compact")
                                        .font(.caption2.weight(.semibold))
                                }
                                Text(isSyncing ? "下发中..." : "下发服务端限制")
                                    .font(.caption2.weight(.semibold))
                                    .lineLimit(1)
                            }
                            .foregroundStyle(accentColor)
                            .padding(.horizontal, 10)
                            .padding(.vertical, 5)
                            .background(accentColor.opacity(0.14), in: Capsule())
                        }
                        .buttonStyle(.plain)
                        .disabled(isSyncing)
                    }
                }
            }
        }
    }
}

private struct HRSatisfiedTorrentCard: View {
    let torrent: TorrentItem
    let evaluation: HRGuardEngine.HREvaluation
    let onSelect: () -> Void

    var body: some View {
        Button(action: onSelect) {
            GlassContentCard(cornerRadius: 18) {
                VStack(alignment: .leading, spacing: 8) {
                    HStack(alignment: .top, spacing: 8) {
                        Image(systemName: "checkmark.shield.fill")
                            .font(.subheadline)
                            .foregroundStyle(.green)
                            .padding(.top, 1)

                        VStack(alignment: .leading, spacing: 3) {
                            Text(torrent.name)
                                .font(.subheadline.weight(.semibold))
                                .foregroundStyle(.primary)
                                .lineLimit(2)
                                .multilineTextAlignment(.leading)

                            HStack(spacing: 6) {
                                if let rule = evaluation.matchedRule {
                                    Text(HRFormatHelpers.ruleDisplayTitle(rule))
                                        .font(.caption2.weight(.medium))
                                        .foregroundStyle(.secondary)
                                        .padding(.horizontal, 6)
                                        .padding(.vertical, 2)
                                        .background(Color.secondary.opacity(0.14), in: Capsule())
                                        .lineLimit(1)
                                }
                                if !torrent.trackerDomain.isEmpty && torrent.trackerDomain != "无 Tracker" {
                                    Text(torrent.trackerDomain)
                                        .font(.caption2.monospaced())
                                        .foregroundStyle(.secondary)
                                        .lineLimit(1)
                                }
                            }
                        }

                        Spacer(minLength: 4)

                        Text(HRFormatHelpers.satisfiedReasonLabel(evaluation))
                            .font(.caption2.weight(.semibold))
                            .foregroundStyle(.green)
                            .padding(.horizontal, 8)
                            .padding(.vertical, 4)
                            .background(Color.green.opacity(0.15), in: Capsule())
                            .fixedSize(horizontal: true, vertical: false)
                    }

                    HStack(spacing: 12) {
                        Label(
                            "做种 \(HRFormatHelpers.pillDuration(evaluation.seedingSeconds))",
                            systemImage: "clock"
                        )
                        .font(.caption2.monospacedDigit())
                        .foregroundStyle(.secondary)

                        Label(
                            "分享率 \(HRFormatHelpers.ratio(evaluation.currentRatio))",
                            systemImage: "arrow.up.arrow.down"
                        )
                        .font(.caption2.monospacedDigit())
                        .foregroundStyle(.secondary)

                        Spacer(minLength: 0)

                        Text(Formatters.bytes(torrent.size))
                            .font(.caption2.monospacedDigit())
                            .foregroundStyle(.secondary)

                        Image(systemName: "chevron.right")
                            .font(.caption2.weight(.semibold))
                            .foregroundStyle(.tertiary)
                    }
                }
                .contentShape(Rectangle())
            }
        }
        .buttonStyle(.plain)
    }
}

// MARK: - Active Site Picker Sheet

private struct HRActiveSitePickerSheet: View {
    let activeDomains: [HRDomainSummary]
    let configuredDomains: Set<String>
    let accentColor: Color
    let onSelectDomain: (String) -> Void

    @Environment(\.dismiss) private var dismiss
    @State private var searchText: String = ""

    private var filteredDomains: [HRDomainSummary] {
        let query = searchText.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        guard !query.isEmpty else { return activeDomains }
        return activeDomains.filter { $0.domain.lowercased().contains(query) }
    }

    var body: some View {
        NavigationStack {
            List {
                Section("全局兜底规则") {
                    Button {
                        onSelectDomain("*")
                    } label: {
                        HStack(spacing: 10) {
                            Image(systemName: "globe")
                                .foregroundStyle(accentColor)
                            VStack(alignment: .leading, spacing: 2) {
                                Text("*（全部未单独配置站点）")
                                    .font(.subheadline.weight(.medium))
                                    .foregroundStyle(.primary)
                                Text("为未命中专属站点规则的种子提供统一保种标准")
                                    .font(.caption2)
                                    .foregroundStyle(.secondary)
                            }
                            Spacer()
                            if configuredDomains.contains("*") {
                                Text("已配置")
                                    .font(.caption2.weight(.semibold))
                                    .foregroundStyle(.secondary)
                            }
                        }
                    }
                }

                Section("当前种子活跃 Tracker 站点（\(filteredDomains.count)）") {
                    if filteredDomains.isEmpty {
                        Text(activeDomains.isEmpty ? "当前未检测到活跃 Tracker 域名" : "未找到匹配的站点域名")
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    } else {
                        ForEach(filteredDomains) { item in
                            Button {
                                onSelectDomain(item.domain)
                            } label: {
                                HStack(spacing: 8) {
                                    Text(item.domain)
                                        .font(.subheadline.monospaced())
                                        .foregroundStyle(.primary)
                                        .lineLimit(1)
                                    Spacer()
                                    if configuredDomains.contains(item.domain) {
                                        Text("已配置")
                                            .font(.caption2.weight(.semibold))
                                            .foregroundStyle(.green)
                                            .padding(.horizontal, 6)
                                            .padding(.vertical, 2)
                                            .background(Color.green.opacity(0.14), in: Capsule())
                                    }
                                    Text("\(item.torrentCount) 个")
                                        .font(.caption.monospacedDigit())
                                        .foregroundStyle(.secondary)
                                }
                            }
                        }
                    }
                }
            }
            .searchable(text: $searchText, prompt: "搜索站点域名")
            .navigationTitle("选择站点域名")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("关闭") { dismiss() }
                }
            }
        }
    }
}

// MARK: - Modal Sheet: HRRuleEditorSheet

struct HRRuleEditorSheet: View {
    let existingRule: SiteHRRule?
    let activeDomains: [String]
    let accentColor: Color
    let onSave: (SiteHRRule) -> Void

    @Environment(\.dismiss) private var dismiss

    @State private var domainText: String
    @State private var displayNameText: String
    @State private var minSeedingHoursText: String
    @State private var minRatioText: String
    @State private var satisfyMode: HRSatisfyMode
    @State private var enabled: Bool

    private static let hourPresets: [Double] = [24, 48, 72, 120, 168, 336]
    private static let ratioPresets: [Double] = [0.5, 1.0, 1.5, 2.0]

    init(
        existingRule: SiteHRRule? = nil,
        initialDomain: String = "",
        initialTemplate: HRGuardEngine.HRRuleTemplate? = nil,
        activeDomains: [String] = [],
        accentColor: Color = .accentColor,
        onSave: @escaping (SiteHRRule) -> Void
    ) {
        self.existingRule = existingRule
        self.activeDomains = activeDomains
        self.accentColor = accentColor
        self.onSave = onSave

        if let rule = existingRule {
            _domainText = State(initialValue: rule.trackerDomain)
            _displayNameText = State(initialValue: rule.displayName)
            _minSeedingHoursText = State(initialValue: Self.formatInputNumber(rule.minSeedingHours))
            _minRatioText = State(initialValue: Self.formatInputNumber(rule.minRatio))
            _satisfyMode = State(initialValue: rule.satisfyMode)
            _enabled = State(initialValue: rule.enabled)
        } else {
            let trimmedDomain = initialDomain.trimmingCharacters(in: .whitespacesAndNewlines)
            _domainText = State(initialValue: trimmedDomain)
            _displayNameText = State(initialValue: trimmedDomain == "*" ? "全局兜底规则" : "")
            let hours = initialTemplate?.minSeedingHours ?? 72
            let ratio = initialTemplate?.minRatio ?? 1.0
            _minSeedingHoursText = State(initialValue: Self.formatInputNumber(hours))
            _minRatioText = State(initialValue: Self.formatInputNumber(ratio))
            _satisfyMode = State(initialValue: initialTemplate?.satisfyMode ?? .any)
            _enabled = State(initialValue: true)
        }
    }

    private var normalizedDomain: String {
        HRFormatHelpers.normalizedRuleDomain(domainText)
    }

    private var parsedHours: Double {
        let cleaned = minSeedingHoursText.trimmingCharacters(in: .whitespacesAndNewlines).replacingOccurrences(of: ",", with: ".")
        return max(0, Double(cleaned) ?? 0)
    }

    private var parsedRatio: Double {
        let cleaned = minRatioText.trimmingCharacters(in: .whitespacesAndNewlines).replacingOccurrences(of: ",", with: ".")
        return max(0, Double(cleaned) ?? 0)
    }

    private var canSave: Bool {
        !normalizedDomain.isEmpty && (parsedHours > 0 || parsedRatio > 0)
    }

    var body: some View {
        NavigationStack {
            Form {
                Section("快捷模板填充") {
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: 8) {
                            ForEach(Array(HRGuardEngine.templates.enumerated()), id: \.offset) { _, template in
                                Button {
                                    applyTemplate(template)
                                } label: {
                                    VStack(alignment: .leading, spacing: 2) {
                                        Text(template.name)
                                            .font(.caption.weight(.semibold))
                                            .foregroundStyle(.primary)
                                        Text(HRFormatHelpers.templateSummary(template))
                                            .font(.caption2.monospacedDigit())
                                            .foregroundStyle(.secondary)
                                    }
                                    .padding(.horizontal, 10)
                                    .padding(.vertical, 6)
                                    .background(accentColor.opacity(0.11), in: RoundedRectangle(cornerRadius: 10, style: .continuous))
                                }
                                .buttonStyle(.plain)
                            }
                        }
                        .padding(.vertical, 2)
                    }
                    .listRowInsets(EdgeInsets(top: 8, leading: 12, bottom: 8, trailing: 12))
                }

                Section {
                    TextField("Tracker 域名（如 tracker.example.org）或 *", text: $domainText)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                        .font(.subheadline.monospaced())

                    TextField("显示名称（可选，留空则显示域名）", text: $displayNameText)

                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: 6) {
                            domainQuickChip(label: "* 全局兜底", value: "*")
                            ForEach(activeDomains.prefix(20), id: \.self) { domain in
                                domainQuickChip(label: domain, value: domain)
                            }
                        }
                        .padding(.vertical, 2)
                    }
                } header: {
                    Text("站点匹配")
                } footer: {
                    if !domainText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                        Text("归一化匹配值：\(normalizedDomain.isEmpty ? "无效域名" : normalizedDomain)")
                    } else {
                        Text("支持输入完整 Tracker URL，将自动提取小写域名；输入 * 可作为全部未单独配置站点的全局兜底规则。")
                    }
                }

                Section {
                    VStack(alignment: .leading, spacing: 8) {
                        HStack {
                            Text("最低做种时长（小时）")
                                .font(.subheadline)
                            Spacer()
                            TextField("0", text: $minSeedingHoursText)
                                .keyboardType(.decimalPad)
                                .multilineTextAlignment(.trailing)
                                .font(.subheadline.monospacedDigit())
                                .frame(width: 90)
                        }
                        ScrollView(.horizontal, showsIndicators: false) {
                            HStack(spacing: 6) {
                                ForEach(Self.hourPresets, id: \.self) { preset in
                                    numericChip(
                                        title: HRFormatHelpers.hours(preset),
                                        isSelected: abs(parsedHours - preset) < 0.01
                                    ) {
                                        minSeedingHoursText = Self.formatInputNumber(preset)
                                    }
                                }
                                numericChip(
                                    title: "不要求",
                                    isSelected: parsedHours == 0
                                ) {
                                    minSeedingHoursText = "0"
                                }
                            }
                        }
                    }

                    VStack(alignment: .leading, spacing: 8) {
                        HStack {
                            Text("目标分享率")
                                .font(.subheadline)
                            Spacer()
                            TextField("0", text: $minRatioText)
                                .keyboardType(.decimalPad)
                                .multilineTextAlignment(.trailing)
                                .font(.subheadline.monospacedDigit())
                                .frame(width: 90)
                        }
                        ScrollView(.horizontal, showsIndicators: false) {
                            HStack(spacing: 6) {
                                ForEach(Self.ratioPresets, id: \.self) { preset in
                                    numericChip(
                                        title: HRFormatHelpers.ratio(preset),
                                        isSelected: abs(parsedRatio - preset) < 0.001
                                    ) {
                                        minRatioText = Self.formatInputNumber(preset)
                                    }
                                }
                                numericChip(
                                    title: "不要求",
                                    isSelected: parsedRatio == 0
                                ) {
                                    minRatioText = "0"
                                }
                            }
                        }
                    }

                    Picker("达标判定方式", selection: $satisfyMode) {
                        Text("任一达标").tag(HRSatisfyMode.any)
                        Text("同时达标").tag(HRSatisfyMode.all)
                    }
                    .pickerStyle(.segmented)

                    Toggle("启用此规则", isOn: $enabled)
                        .tint(accentColor)
                } header: {
                    Text("保种达标条件")
                } footer: {
                    if !canSave {
                        Text("请填写有效的 Tracker 域名（或 *），并至少设置做种时长或分享率之一大于 0。")
                            .foregroundStyle(.orange)
                    } else {
                        Text(HRFormatHelpers.satisfyModeDescription(satisfyMode))
                    }
                }
            }
            .navigationTitle(existingRule == nil ? "添加 H&R 规则" : "编辑 H&R 规则")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("取消") { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("保存") {
                        saveRule()
                    }
                    .fontWeight(.semibold)
                    .disabled(!canSave)
                }
            }
        }
    }

    private func domainQuickChip(label: String, value: String) -> some View {
        let isSelected = normalizedDomain == value
        return Button {
            domainText = value
            if displayNameText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                displayNameText = value == "*" ? "全局兜底规则" : value
            }
        } label: {
            Text(label)
                .font(.caption2.weight(.medium).monospaced())
                .foregroundStyle(isSelected ? Color.white : Color.primary)
                .padding(.horizontal, 9)
                .padding(.vertical, 5)
                .background(
                    isSelected ? accentColor : Color.secondary.opacity(0.14),
                    in: Capsule()
                )
        }
        .buttonStyle(.plain)
    }

    private func numericChip(title: String, isSelected: Bool, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Text(title)
                .font(.caption2.weight(.medium).monospacedDigit())
                .foregroundStyle(isSelected ? Color.white : Color.primary)
                .padding(.horizontal, 8)
                .padding(.vertical, 4)
                .background(
                    isSelected ? accentColor : Color.secondary.opacity(0.14),
                    in: Capsule()
                )
        }
        .buttonStyle(.plain)
    }

    private func applyTemplate(_ template: HRGuardEngine.HRRuleTemplate) {
        minSeedingHoursText = Self.formatInputNumber(template.minSeedingHours)
        minRatioText = Self.formatInputNumber(template.minRatio)
        satisfyMode = template.satisfyMode
    }

    private func saveRule() {
        let domain = normalizedDomain
        guard !domain.isEmpty else { return }
        let trimmedName = displayNameText.trimmingCharacters(in: .whitespacesAndNewlines)
        let finalDisplayName = trimmedName.isEmpty
            ? (domain == "*" ? "全局兜底规则" : domain)
            : trimmedName

        let rule = SiteHRRule(
            id: existingRule?.id ?? UUID().uuidString,
            trackerDomain: domain,
            displayName: finalDisplayName,
            minSeedingHours: parsedHours,
            minRatio: parsedRatio,
            satisfyMode: satisfyMode,
            enabled: enabled
        )
        onSave(rule)
        dismiss()
    }

    nonisolated private static func formatInputNumber(_ value: Double) -> String {
        guard value.isFinite, value > 0 else { return "0" }
        if value.truncatingRemainder(dividingBy: 1) == 0 {
            return "\(Int(value))"
        }
        return String(format: "%.2f", value)
            .replacingOccurrences(of: #"0+$"#, with: "", options: .regularExpression)
            .replacingOccurrences(of: #"\.$"#, with: "", options: .regularExpression)
    }
}

import Foundation

/// PT 站点 H&R（Hit & Run）保种合规评估引擎（无状态纯函数，O(1) 索引查询）
enum HRGuardEngine {
    enum HRStateKind: String, Codable, CaseIterable, Hashable, Sendable {
        case untracked
        case atRisk
        case satisfied
    }

    struct HREvaluation: Hashable, Sendable {
        let state: HRStateKind
        let matchedRule: SiteHRRule?
        let seedingSeconds: Int64
        let requiredSeedingSeconds: Int64
        let remainingSeedingSeconds: Int64
        let currentRatio: Double
        let requiredRatio: Double
        let timeProgress: Double
        let ratioProgress: Double
        let satisfiedByTime: Bool
        let satisfiedByRatio: Bool

        init(
            state: HRStateKind,
            matchedRule: SiteHRRule? = nil,
            seedingSeconds: Int64 = 0,
            requiredSeedingSeconds: Int64 = 0,
            remainingSeedingSeconds: Int64 = 0,
            currentRatio: Double = 0.0,
            requiredRatio: Double = 0.0,
            timeProgress: Double = 0.0,
            ratioProgress: Double = 0.0,
            satisfiedByTime: Bool = false,
            satisfiedByRatio: Bool = false
        ) {
            self.state = state
            self.matchedRule = matchedRule
            self.seedingSeconds = seedingSeconds
            self.requiredSeedingSeconds = requiredSeedingSeconds
            self.remainingSeedingSeconds = remainingSeedingSeconds
            self.currentRatio = currentRatio
            self.requiredRatio = requiredRatio
            self.timeProgress = timeProgress
            self.ratioProgress = ratioProgress
            self.satisfiedByTime = satisfiedByTime
            self.satisfiedByRatio = satisfiedByRatio
        }
    }

    struct HRRuleIndex: Hashable, Sendable {
        let exactByDomain: [String: SiteHRRule]
        let wildcardRule: SiteHRRule?

        static let empty = HRRuleIndex(exactByDomain: [:], wildcardRule: nil)

        var isEmpty: Bool {
            exactByDomain.isEmpty && wildcardRule == nil
        }

        var hasRules: Bool {
            !isEmpty
        }

        func match(trackerDomain: String) -> SiteHRRule? {
            let normalized = HRGuardEngine.normalizeDomain(trackerDomain)
            if !normalized.isEmpty, let exact = exactByDomain[normalized] {
                return exact
            }
            return wildcardRule
        }
    }

    struct HRDeleteWarningSummary: Hashable, Sendable {
        let atRiskTorrents: [TorrentItem]
        let atRiskCount: Int
        let maxRemainingSeconds: Int64
        let affectedSites: [String]

        static let empty = HRDeleteWarningSummary()

        var hasRisk: Bool {
            atRiskCount > 0
        }

        init(
            atRiskTorrents: [TorrentItem] = [],
            atRiskCount: Int = 0,
            maxRemainingSeconds: Int64 = 0,
            affectedSites: [String] = []
        ) {
            self.atRiskTorrents = atRiskTorrents
            self.atRiskCount = atRiskCount
            self.maxRemainingSeconds = maxRemainingSeconds
            self.affectedSites = affectedSites
        }
    }

    struct HRRuleTemplate: Identifiable, Hashable, Sendable {
        var id: String { name }
        let name: String
        let minSeedingHours: Double
        let minRatio: Double
        let satisfyMode: HRSatisfyMode
    }

    /// 5 组通用 PT H&R 规则模板（不包含任何私有站点域名）
    static let templates: [HRRuleTemplate] = [
        HRRuleTemplate(
            name: "宽松 48h / 分享率 1.0",
            minSeedingHours: 48.0,
            minRatio: 1.0,
            satisfyMode: .any
        ),
        HRRuleTemplate(
            name: "标准 72h / 分享率 1.0",
            minSeedingHours: 72.0,
            minRatio: 1.0,
            satisfyMode: .any
        ),
        HRRuleTemplate(
            name: "进阶 120h / 分享率 1.0",
            minSeedingHours: 120.0,
            minRatio: 1.0,
            satisfyMode: .any
        ),
        HRRuleTemplate(
            name: "长保 168h / 分享率 1.0",
            minSeedingHours: 168.0,
            minRatio: 1.0,
            satisfyMode: .any
        ),
        HRRuleTemplate(
            name: "严格 72h 且 分享率 1.0",
            minSeedingHours: 72.0,
            minRatio: 1.0,
            satisfyMode: .all
        )
    ]

    private static let noTrackerSentinel = "无 Tracker"

    /// 规范化 Tracker 域名：去除协议头、鉴权信息、端口、路径、末尾点及 `www.` 前缀并转小写；保留通配符 `*`。
    static func normalizeDomain(_ raw: String) -> String {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty, trimmed != noTrackerSentinel else { return "" }
        if trimmed == "*" { return "*" }

        var host = trimmed
        if let schemeRange = host.range(of: "://") {
            host = String(host[schemeRange.upperBound...])
        }

        if let endIdx = host.firstIndex(where: { $0 == "/" || $0 == "?" || $0 == "#" }) {
            host = String(host[..<endIdx])
        }

        if let atIdx = host.lastIndex(of: "@") {
            host = String(host[host.index(after: atIdx)...])
        }

        if host.hasPrefix("[") {
            if let closeBracket = host.firstIndex(of: "]") {
                let start = host.index(after: host.startIndex)
                host = String(host[start..<closeBracket])
            }
        } else if let colonIdx = host.firstIndex(of: ":") {
            host = String(host[..<colonIdx])
        }

        while host.hasSuffix(".") {
            host.removeLast()
        }

        let lowered = host.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        guard !lowered.isEmpty else { return "" }

        if lowered.hasPrefix("www."), lowered.count > 4 {
            return String(lowered.dropFirst(4))
        }
        return lowered
    }

    /// 预构建 O(1) 规则索引：跳过未启用规则，归一化域名后去重（先配置优先），支持 `*` 全局兜底规则。
    static func buildIndex(rules: [SiteHRRule]) -> HRRuleIndex {
        guard !rules.isEmpty else { return .empty }
        var exactByDomain: [String: SiteHRRule] = [:]
        exactByDomain.reserveCapacity(rules.count)
        var wildcardRule: SiteHRRule?

        for rule in rules where rule.enabled {
            let normalized = normalizeDomain(rule.trackerDomain)
            guard !normalized.isEmpty else { continue }
            if normalized == "*" {
                if wildcardRule == nil {
                    wildcardRule = rule
                }
            } else if exactByDomain[normalized] == nil {
                exactByDomain[normalized] = rule
            }
        }

        return HRRuleIndex(exactByDomain: exactByDomain, wildcardRule: wildcardRule)
    }

    /// 评估单个种子的 H&R 保种状态。
    /// 仅对已产生下载量、进度或做种时长的种子生效；未命中启用规则则返回 `.untracked`。
    static func evaluate(torrent: TorrentItem, index: HRRuleIndex) -> HREvaluation {
        let seedingSeconds = max(Int64(0), torrent.seedingTime)
        let currentRatio = (torrent.ratio.isFinite && torrent.ratio > 0.0) ? torrent.ratio : 0.0
        let hasActivity = torrent.downloaded > 0 || torrent.progress > 0.0 || torrent.seedingTime > 0

        guard hasActivity, let rule = index.match(trackerDomain: torrent.trackerDomain) else {
            return HREvaluation(
                state: .untracked,
                matchedRule: nil,
                seedingSeconds: seedingSeconds,
                requiredSeedingSeconds: 0,
                remainingSeedingSeconds: 0,
                currentRatio: currentRatio,
                requiredRatio: 0.0,
                timeProgress: 0.0,
                ratioProgress: 0.0,
                satisfiedByTime: false,
                satisfiedByRatio: false
            )
        }

        let cleanHours = (rule.minSeedingHours.isFinite && rule.minSeedingHours > 0.0) ? rule.minSeedingHours : 0.0
        let requiredSeedingSeconds = Int64((cleanHours * 3600.0).rounded())
        let requiredRatio = (rule.minRatio.isFinite && rule.minRatio > 0.0) ? rule.minRatio : 0.0
        let remainingSeedingSeconds = max(Int64(0), requiredSeedingSeconds - seedingSeconds)

        let hasTimeReq = requiredSeedingSeconds > 0
        let hasRatioReq = requiredRatio > 0.0

        let satisfiedByTime = hasTimeReq && seedingSeconds >= requiredSeedingSeconds
        let satisfiedByRatio = hasRatioReq && currentRatio >= requiredRatio

        let timeProgress: Double = hasTimeReq
            ? min(1.0, max(0.0, Double(seedingSeconds) / Double(requiredSeedingSeconds)))
            : 1.0
        let ratioProgress: Double = hasRatioReq
            ? min(1.0, max(0.0, currentRatio / requiredRatio))
            : 1.0

        let isSatisfied: Bool
        switch (hasTimeReq, hasRatioReq) {
        case (false, false):
            isSatisfied = true
        case (true, false):
            isSatisfied = satisfiedByTime
        case (false, true):
            isSatisfied = satisfiedByRatio
        case (true, true):
            switch rule.satisfyMode {
            case .any:
                isSatisfied = satisfiedByTime || satisfiedByRatio
            case .all:
                isSatisfied = satisfiedByTime && satisfiedByRatio
            }
        }

        return HREvaluation(
            state: isSatisfied ? .satisfied : .atRisk,
            matchedRule: rule,
            seedingSeconds: seedingSeconds,
            requiredSeedingSeconds: requiredSeedingSeconds,
            remainingSeedingSeconds: remainingSeedingSeconds,
            currentRatio: currentRatio,
            requiredRatio: requiredRatio,
            timeProgress: timeProgress,
            ratioProgress: ratioProgress,
            satisfiedByTime: satisfiedByTime,
            satisfiedByRatio: satisfiedByRatio
        )
    }

    /// 汇总批量待删种子的 H&R 风险（供单个/批量删种确认弹窗展示风险横幅）。
    static func summarizeDeleteRisk(torrents: [TorrentItem], rules: [SiteHRRule]) -> HRDeleteWarningSummary {
        guard !torrents.isEmpty, !rules.isEmpty else { return .empty }
        return summarizeDeleteRisk(torrents: torrents, index: buildIndex(rules: rules))
    }

    static func summarizeDeleteRisk(torrents: [TorrentItem], index: HRRuleIndex) -> HRDeleteWarningSummary {
        guard !torrents.isEmpty, index.hasRules else { return .empty }

        var atRiskTorrents: [TorrentItem] = []
        var maxRemaining: Int64 = 0
        var sites = Set<String>()

        for torrent in torrents {
            let evaluation = evaluate(torrent: torrent, index: index)
            guard evaluation.state == .atRisk else { continue }
            atRiskTorrents.append(torrent)
            if evaluation.remainingSeedingSeconds > maxRemaining {
                maxRemaining = evaluation.remainingSeedingSeconds
            }

            let normalizedDomain = normalizeDomain(torrent.trackerDomain)
            if !normalizedDomain.isEmpty {
                sites.insert(normalizedDomain)
            } else if let displayName = evaluation.matchedRule?.displayName.trimmingCharacters(in: .whitespacesAndNewlines),
                      !displayName.isEmpty {
                sites.insert(displayName)
            } else {
                sites.insert("未知站点")
            }
        }

        guard !atRiskTorrents.isEmpty else { return .empty }
        return HRDeleteWarningSummary(
            atRiskTorrents: atRiskTorrents,
            atRiskCount: atRiskTorrents.count,
            maxRemainingSeconds: maxRemaining,
            affectedSites: sites.sorted()
        )
    }
}

typealias HRStateKind = HRGuardEngine.HRStateKind
typealias HREvaluation = HRGuardEngine.HREvaluation
typealias HRRuleIndex = HRGuardEngine.HRRuleIndex
typealias HRDeleteWarningSummary = HRGuardEngine.HRDeleteWarningSummary
typealias HRRuleTemplate = HRGuardEngine.HRRuleTemplate

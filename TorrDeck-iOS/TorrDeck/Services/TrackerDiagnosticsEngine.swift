import Foundation

// MARK: - Tracker Issue Taxonomy & Models

enum TrackerIssueCategory: String, CaseIterable, Hashable, Sendable, Identifiable {
    case unregistered
    case passkeyAuth
    case timeout
    case connectionRefused
    case clientOrLimit
    case localError
    case otherError

    var id: String { rawValue }

    var title: String {
        switch self {
        case .unregistered: "已删种 / 未注册 / 未种审"
        case .passkeyAuth: "Passkey / 鉴权异常"
        case .timeout: "汇报超时"
        case .connectionRefused: "连接被拒 / 网络故障"
        case .clientOrLimit: "限流 / 客户端受限"
        case .localError: "本地文件 / 任务错误"
        case .otherError: "其他 Tracker 异常"
        }
    }

    var shortTitle: String {
        switch self {
        case .unregistered: "已删种/未种审"
        case .passkeyAuth: "Passkey 异常"
        case .timeout: "汇报超时"
        case .connectionRefused: "连接被拒"
        case .clientOrLimit: "限流/受限"
        case .localError: "本地错误"
        case .otherError: "其他异常"
        }
    }

    var systemImage: String {
        switch self {
        case .unregistered: "trash.slash.fill"
        case .passkeyAuth: "key.slash.fill"
        case .timeout: "clock.badge.exclamationmark"
        case .connectionRefused: "wifi.exclamationmark"
        case .clientOrLimit: "hand.raised.fill"
        case .localError: "externaldrive.badge.exclamationmark"
        case .otherError: "exclamationmark.triangle.fill"
        }
    }

    var recommendedActionHint: String {
        switch self {
        case .unregistered: "站点已删种、未过审或已被替代，可筛选后清理"
        case .passkeyAuth: "密钥失效或鉴权异常，可批量替换 Passkey 或域名"
        case .timeout: "Tracker 响应超时或站点波动，可批量强制汇报"
        case .connectionRefused: "连接被拒、DNS 或证书异常，可尝试汇报或切换备用域名"
        case .clientOrLimit: "触发频率或客户端限制，请稍后重试或检查版本"
        case .localError: "本地文件丢失或磁盘异常，请先校验种子或检查路径"
        case .otherError: "Tracker 未正常工作，可尝试汇报或查看原始报错"
        }
    }

    var severityRank: Int {
        switch self {
        case .unregistered: 0
        case .passkeyAuth: 1
        case .localError: 2
        case .connectionRefused: 3
        case .timeout: 4
        case .clientOrLimit: 5
        case .otherError: 6
        }
    }

    var isDeletableCandidate: Bool {
        self == .unregistered
    }
}

enum TrackerScanMode: String, CaseIterable, Hashable, Sendable, Identifiable {
    case smartFast
    case fullDeep

    var id: String { rawValue }

    var title: String {
        switch self {
        case .smartFast: "智能快扫"
        case .fullDeep: "全量深扫"
        }
    }

    var subtitle: String {
        switch self {
        case .smartFast: "只扫疑似异常与无工作 Tracker 的任务，适合保种数量较多时使用"
        case .fullDeep: "扫描范围内全部任务，包括暂停任务和备用 Tracker 报错"
        }
    }
}

struct MessageFrequency: Identifiable, Hashable, Sendable {
    var id: String { message }
    let message: String
    let count: Int
}

struct TorrentTrackerDiagnostic: Identifiable, Hashable, Sendable {
    var id: String { torrent.id }
    let torrent: TorrentItem
    let serverName: String
    let trackers: [TorrentTracker]
    let failingTrackers: [TorrentTracker]
    let primaryCategory: TrackerIssueCategory
    let primaryMessage: String
    let primaryTrackerURL: String
    let primaryTrackerDomain: String
    let hasWorkingTracker: Bool
    let crossSeedCount: Int
    let searchableText: String

    init(
        torrent: TorrentItem,
        serverName: String,
        trackers: [TorrentTracker],
        failingTrackers: [TorrentTracker],
        primaryCategory: TrackerIssueCategory,
        primaryMessage: String,
        primaryTrackerURL: String,
        primaryTrackerDomain: String,
        hasWorkingTracker: Bool,
        crossSeedCount: Int
    ) {
        self.torrent = torrent
        self.serverName = serverName
        self.trackers = trackers
        self.failingTrackers = failingTrackers
        self.primaryCategory = primaryCategory
        self.primaryMessage = primaryMessage
        self.primaryTrackerURL = primaryTrackerURL
        self.primaryTrackerDomain = primaryTrackerDomain
        self.hasWorkingTracker = hasWorkingTracker
        self.crossSeedCount = crossSeedCount
        self.searchableText = "\(torrent.name)\n\(primaryTrackerDomain)\n\(primaryMessage)\n\(serverName)".lowercased()
    }

    var isHardRed: Bool {
        !hasWorkingTracker || primaryCategory == .localError
    }

    var hasCrossSeed: Bool {
        crossSeedCount > 0
    }

    func matchesQuery(_ loweredQuery: String) -> Bool {
        guard !loweredQuery.isEmpty else { return true }
        return searchableText.contains(loweredQuery)
    }

    static func == (lhs: TorrentTrackerDiagnostic, rhs: TorrentTrackerDiagnostic) -> Bool {
        lhs.torrent.id == rhs.torrent.id
            && lhs.primaryCategory == rhs.primaryCategory
            && lhs.primaryMessage == rhs.primaryMessage
            && lhs.primaryTrackerURL == rhs.primaryTrackerURL
            && lhs.hasWorkingTracker == rhs.hasWorkingTracker
            && lhs.crossSeedCount == rhs.crossSeedCount
            && lhs.torrent.size == rhs.torrent.size
            && lhs.torrent.state == rhs.torrent.state
    }

    func hash(into hasher: inout Hasher) {
        hasher.combine(torrent.id)
        hasher.combine(primaryCategory)
        hasher.combine(primaryMessage)
        hasher.combine(hasWorkingTracker)
        hasher.combine(crossSeedCount)
    }
}

struct TrackerIssueGroup: Identifiable, Hashable, Sendable {
    var id: String { category.rawValue }
    let category: TrackerIssueCategory
    let items: [TorrentTrackerDiagnostic]
    let totalSize: Int64
    let distinctDomains: [String]
    let topMessages: [MessageFrequency]
}

struct TrackerSiteHealth: Identifiable, Hashable, Sendable {
    var id: String { domain }
    let domain: String
    let totalCount: Int
    let healthyCount: Int
    let issueCount: Int
    let unregisteredCount: Int
    let issues: [TorrentTrackerDiagnostic]
    let topCategory: TrackerIssueCategory?

    var healthRatio: Double {
        guard totalCount > 0 else { return 1.0 }
        return Double(healthyCount) / Double(totalCount)
    }
}

struct TrackerDiagnosticSummary: Sendable {
    let scannedAt: Date
    let mode: TrackerScanMode
    let totalTorrentsInScope: Int
    let scannedTorrentsCount: Int
    let skippedUnscannedCount: Int
    let healthyCount: Int
    let redCount: Int
    let warningCount: Int
    let ignoredWarningCount: Int
    let issueGroups: [TrackerIssueGroup]
    let siteHealthList: [TrackerSiteHealth]
    let allIssues: [TorrentTrackerDiagnostic]

    var totalIssueCount: Int {
        allIssues.count
    }

    var healthScore: Double {
        guard totalTorrentsInScope > 0 else { return 1.0 }
        let degraded = min(totalTorrentsInScope, redCount)
        return max(0.0, Double(totalTorrentsInScope - degraded) / Double(totalTorrentsInScope))
    }

    var unregisteredGroup: TrackerIssueGroup? {
        issueGroups.first { $0.category == .unregistered }
    }
}

// MARK: - Batch Tracker Rewrite Rules

enum TrackerRewriteMode: String, CaseIterable, Hashable, Sendable, Identifiable {
    case replaceHost
    case replacePasskey
    case replaceSubstring

    var id: String { rawValue }

    var title: String {
        switch self {
        case .replaceHost: "替换域名"
        case .replacePasskey: "替换 Passkey"
        case .replaceSubstring: "自定义替换"
        }
    }
}

enum TrackerSchemePreference: String, CaseIterable, Hashable, Sendable, Identifiable {
    case keepOriginal
    case https
    case http

    var id: String { rawValue }

    var title: String {
        switch self {
        case .keepOriginal: "保持原协议"
        case .https: "强制 HTTPS"
        case .http: "强制 HTTP"
        }
    }
}

struct TrackerRewriteRule: Hashable, Sendable {
    var mode: TrackerRewriteMode = .replaceHost
    var oldHost: String = ""
    var newHost: String = ""
    var schemePreference: TrackerSchemePreference = .keepOriginal
    var newPasskey: String = ""
    var passkeyParamName: String = ""
    var findText: String = ""
    var replaceText: String = ""

    var isValid: Bool {
        switch mode {
        case .replaceHost:
            return !newHost.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
        case .replacePasskey:
            return !newPasskey.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
        case .replaceSubstring:
            let find = findText.trimmingCharacters(in: .whitespacesAndNewlines)
            let repl = replaceText.trimmingCharacters(in: .whitespacesAndNewlines)
            return !find.isEmpty && !repl.isEmpty && find != repl
        }
    }
}

struct TrackerRewritePreview: Identifiable, Hashable, Sendable {
    var id: String { "\(torrentID)::\(originalURL)" }
    let torrentID: String
    let torrentName: String
    let originalURL: String
    let rewrittenURL: String
}

struct TrackerRewritePreviewSummary: Equatable, Sendable {
    var matchedTrackerCount: Int = 0
    var affectedTorrentCount: Int = 0
    var samples: [TrackerRewritePreview] = []
}

// MARK: - Pure Diagnostics Engine

enum TrackerDiagnosticsEngine {
    static let sensitiveQueryKeys: [String] = [
        "passkey", "authkey", "torrent_pass", "pass_key", "secret", "key", "pid", "token"
    ]

    private static let benignTrackerMessages: Set<String> = [
        "", "ok", "success", "working", "this torrent is private", "stopped", "disabled", "queued"
    ]

    /// 过滤 qBittorrent 内置伪 Tracker（DHT / PeX / LSD）与无效条目
    static func isRealTracker(_ tracker: TorrentTracker) -> Bool {
        let trimmed = tracker.url.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return false }
        if tracker.tier < 0 { return false }
        if trimmed.hasPrefix("** [") && trimmed.hasSuffix("] **") { return false }
        let lower = trimmed.lowercased()
        return lower.hasPrefix("http://")
            || lower.hasPrefix("https://")
            || lower.hasPrefix("udp://")
            || lower.hasPrefix("wss://")
            || lower.hasPrefix("ws://")
    }

    /// 零额外网络请求快速估算疑似异常/红种数量（用于侧边栏与总览角标）
    static func isSuspectedAnomaly(_ torrent: TorrentItem) -> Bool {
        let trimmedError = torrent.errorString.trimmingCharacters(in: .whitespacesAndNewlines)
        if !trimmedError.isEmpty && !isBenignTrackerMessage(trimmedError) { return true }
        if torrent.state.isErroredGroup && (trimmedError.isEmpty || !isBenignTrackerMessage(trimmedError)) { return true }
        if torrent.serverType == .qbittorrent {
            // qBittorrent 5.2+ (WebAPI >= 2.11.7) 内联 Tracker 异常标志（暂停与校验态不计为疑似红种）
            if torrent.hasInlineTrackerIssue
                && !torrent.state.isPausedGroup
                && !torrent.state.isCheckingGroup {
                return true
            }
            // qBittorrent 仅在有工作中的 Tracker 时填充 tracker 字段；
            // 当非暂停、非校验任务拥有 Tracker 且 tracker 与 trackerDomain 均为空/无 Tracker 时，大概率处于红种状态。
            // 同时校验 trackerDomain 可避免脱敏 SWR 快照（剥离 raw tracker 以保护 passkey，保留真实 trackerDomain）在筛选与角标中误报。
            if torrent.tracker.isEmpty
                && (torrent.trackerDomain.isEmpty || torrent.trackerDomain == "无 Tracker")
                && torrent.trackersCount > 0
                && !torrent.state.isPausedGroup
                && !torrent.state.isCheckingGroup {
                return true
            }
        }
        return false
    }

    /// 为数千保种规模挑选扫描目标：
    /// - Transmission 的 `trackerStats` 与 qBittorrent 5.1.0+ (`includeTrackers=true`) 可一次批量拉取，智能快扫覆盖范围内所有非暂停/疑似异常任务；
    /// - 旧版 qBittorrent 需逐种拉取 `/torrents/trackers`，总量不超过阈值时全扫，大规模时优先扫描疑似红种/报错任务。
    static func selectScanCandidates(
        from torrents: [TorrentItem],
        mode: TrackerScanMode,
        qbFastDirectThreshold: Int = 350,
        previouslyAnomalousIDs: Set<String> = [],
        batchSupportedServerIDs: Set<UUID> = []
    ) -> [TorrentItem] {
        switch mode {
        case .fullDeep:
            return torrents
        case .smartFast:
            let qbTorrents = torrents.filter { $0.serverType == .qbittorrent }
            let trTorrents = torrents.filter { $0.serverType == .transmission }

            let batchQB = qbTorrents.filter { batchSupportedServerIDs.contains($0.serverID) }
            let legacyQB = qbTorrents.filter { !batchSupportedServerIDs.contains($0.serverID) }

            let selectedBatchQB = batchQB.filter {
                !$0.state.isPausedGroup || isSuspectedAnomaly($0) || previouslyAnomalousIDs.contains($0.id)
            }

            let selectedLegacyQB: [TorrentItem]
            if legacyQB.count <= qbFastDirectThreshold {
                selectedLegacyQB = legacyQB.filter {
                    !$0.state.isPausedGroup || isSuspectedAnomaly($0) || previouslyAnomalousIDs.contains($0.id)
                }
            } else {
                selectedLegacyQB = legacyQB.filter {
                    isSuspectedAnomaly($0) || previouslyAnomalousIDs.contains($0.id)
                }
            }
            return trTorrents + selectedBatchQB + selectedLegacyQB
        }
    }

    /// 忽略非故障类提示文案（如 Transmission 备用层 "Working on another tracker: ..."）
    private static func isBenignTrackerMessage(_ rawMessage: String) -> Bool {
        let clean = rawMessage.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        if benignTrackerMessages.contains(clean) { return true }
        if clean.hasPrefix("working on another tracker") { return true }
        return false
    }

    /// 根据 Tracker 原始报错文案与任务状态归类异常原因
    static func classifyMessage(
        _ message: String,
        torrentState: TorrentUnifiedState,
        isTrackerContext: Bool = false
    ) -> TrackerIssueCategory {
        let lower = message.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()

        if !lower.isEmpty {
            // 1. 已删种 / 未注册 / 未种审（最高优先级，可联动辅种安全清理）
            let unregisteredKeywords = [
                "unregistered", "not registered", "torrent not found", "unknown torrent",
                "torrent not exists", "torrent does not exist", "torrent doesn't exist", "torrent not exist",
                "torrent deleted", "has been deleted", "torrent has been removed",
                "banned torrent", "torrent banned", "trumped", "nuked", "dupe",
                "info_hash not found", "invalid info_hash", "hash not found", "infohash not exist", "hash not exist",
                "review not approved", "not approved", "unapproved torrent", "awaiting approval", "pending review",
                "未注册", "没有在我们的 tracker 上注册", "未在我们的 tracker 上注册",
                "没有在 tracker 上注册", "未在 tracker 上注册",
                "没有在我们的tracker上注册", "未在我们的tracker上注册",
                "没有注册", "尚未注册", "已删除", "已被删除", "种子不存在", "不存在该种子",
                "已被替代", "种子被删", "已撤种", "审核未通过", "待审核", "未通过审核", "未种审"
            ]
            if unregisteredKeywords.contains(where: { lower.contains($0) }) {
                return .unregistered
            }

            // 2. Passkey / 账号 / 鉴权异常
            let passkeyKeywords = [
                "passkey", "authkey", "torrent_pass", "invalid key", "invalid pid",
                "unauthorized", "forbidden", "401", "403", "not authorized",
                "permission denied", "account disabled", "account banned", "user not found",
                "user banned", "invalid user", "invalid token", "secret", "access denied",
                "login required", "disabled account", "ratio too low", "download disabled",
                "鉴权", "认证失败", "无权限", "密钥", "通行密钥", "账号被禁", "账户被封", "封禁"
            ]
            if passkeyKeywords.contains(where: { lower.contains($0) }) {
                return .passkeyAuth
            }

            // 3. 汇报超时
            let timeoutKeywords = [
                "timed out", "timeout", "time out", "504", "522", "524",
                "gateway time", "request time", "deadline exceeded", "超时"
            ]
            if timeoutKeywords.contains(where: { lower.contains($0) }) {
                return .timeout
            }

            // 4. 连接被拒 / DNS / SSL / 网关不可达 / HTTP 404
            let connectionKeywords = [
                "connection refused", "could not connect", "couldn't connect", "unable to connect",
                "failed to connect", "connect failed", "host not found", "no such host",
                "host unreachable", "network down", "remote host closed", "empty reply", "bad response",
                "could not resolve", "couldn't resolve", "dns", "name resolution", "unresolved",
                "network is unreachable", "no route to host", "connection reset", "broken pipe",
                "end of file", "unexpected eof", "ssl", "tls", "certificate", "handshake",
                "bad gateway", "http response 404", "http response code 404", "404 (not found)",
                "http 404", "error 404", "404 not found", "(404)",
                "tracker http response", "tracker gave http response",
                "502", "503", "520", "521", "523", "525", "526",
                "service unavailable", "tracker is down", "temporarily unavailable", "500",
                "连接被拒", "无法连接", "拒绝连接", "解析失败", "网络不可达", "证书"
            ]
            if (isTrackerContext && lower == "not found") || connectionKeywords.contains(where: { lower.contains($0) }) {
                return .connectionRefused
            }

            // 5. 限流 / 汇报频率 / 客户端受限
            let limitKeywords = [
                "too many", "too frequent", "too fast", "frequently", "rate limit", "429",
                "cooldown", "slow down", "flood", "retry after", "retry-after", "request limit", "exceeded",
                "minimum interval", "announce interval", "max announce",
                "client is not allowed", "banned client", "unapproved client",
                "client not allowed", "blacklisted client", "not whitelisted", "client not white",
                "port is blacklisted", "blacklisted port", "max slot", "leech limit",
                "hit and run", "hnr", "scrape", "频繁", "限流",
                "请求过于频繁", "请求频繁", "频率过高", "汇报过于频繁", "汇报太频繁", "操作频繁",
                "客户端不被允许", "客户端受限", "禁止的客户端"
            ]
            if limitKeywords.contains(where: { lower.contains($0) }) {
                return .clientOrLimit
            }

            // 6. 本地文件 / 磁盘错误
            let localKeywords = [
                "no space left", "disk full", "file not found", "missing files",
                "no such file", "i/o error", "input/output error", "read-only file system",
                "permission denied on", "cannot open file", "文件丢失", "磁盘空间不足", "读写错误"
            ]
            if localKeywords.contains(where: { lower.contains($0) }) {
                return .localError
            }
        }

        if !isTrackerContext && torrentState.isErroredGroup {
            return .localError
        }
        return .otherError
    }

    /// 评估单个种子的 Tracker 健康度；健康任务返回 nil
    static func buildDiagnostic(
        for torrent: TorrentItem,
        serverName: String,
        trackers: [TorrentTracker],
        crossSeedCount: Int
    ) -> TorrentTrackerDiagnostic? {
        let realTrackers = trackers.filter { isRealTracker($0) }
        let workingTrackers = realTrackers.filter {
            $0.status == 2 || $0.msg.trimmingCharacters(in: .whitespacesAndNewlines).lowercased().hasPrefix("working on another tracker")
        }
        let hasWorking = !workingTrackers.isEmpty

        let failingTrackers = realTrackers.filter { tr in
            if tr.status == 2 { return false }
            if tr.msg.trimmingCharacters(in: .whitespacesAndNewlines).lowercased().hasPrefix("working on another tracker") {
                return false
            }
            if tr.status == 4 { return true }
            if !isBenignTrackerMessage(tr.msg) && tr.status != 0 {
                return true
            }
            return false
        }

        // 1. 存在明确异常的 Tracker
        if !failingTrackers.isEmpty {
            // 优先选带具体报错消息且严重度最高的 Tracker 作为主诊断项
            let ranked = failingTrackers.map { tr -> (TorrentTracker, TrackerIssueCategory, String) in
                let msg = tr.msg.trimmingCharacters(in: .whitespacesAndNewlines)
                let fallbackMsg = msg.isEmpty ? torrent.errorString.trimmingCharacters(in: .whitespacesAndNewlines) : msg
                let effectiveMsg = fallbackMsg.isEmpty ? "Tracker 未工作 (\(tr.statusText))" : fallbackMsg
                let cat = classifyMessage(fallbackMsg, torrentState: torrent.state, isTrackerContext: true)
                return (tr, cat, effectiveMsg)
            }
            .sorted { lhs, rhs in
                if lhs.1.severityRank != rhs.1.severityRank {
                    return lhs.1.severityRank < rhs.1.severityRank
                }
                let lhsHasMsg = !lhs.0.msg.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
                let rhsHasMsg = !rhs.0.msg.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
                if lhsHasMsg != rhsHasMsg { return lhsHasMsg }
                return lhs.0.tier < rhs.0.tier
            }

            let best = ranked[0]
            let url = best.0.url
            return TorrentTrackerDiagnostic(
                torrent: torrent,
                serverName: serverName,
                trackers: realTrackers,
                failingTrackers: failingTrackers,
                primaryCategory: best.1,
                primaryMessage: best.2,
                primaryTrackerURL: url,
                primaryTrackerDomain: TorrentItem.extractTrackerDomain(from: url),
                hasWorkingTracker: hasWorking,
                crossSeedCount: crossSeedCount
            )
        }

        // 2. 无 Tracker 明确报错，但任务本身处于错误态或带客户端 errorString
        let trimmedError = torrent.errorString.trimmingCharacters(in: .whitespacesAndNewlines)
        let hasActionableErrorString = !trimmedError.isEmpty && !isBenignTrackerMessage(trimmedError)
        let hasLocalErrorState = torrent.state.isErroredGroup && !hasWorking && (trimmedError.isEmpty || hasActionableErrorString)
        if hasLocalErrorState || hasActionableErrorString {
            let effectiveMsg: String
            if !trimmedError.isEmpty {
                effectiveMsg = trimmedError
            } else if torrent.state == .missingFiles {
                effectiveMsg = "本地文件丢失 (missingFiles)"
            } else {
                effectiveMsg = "任务处于错误状态 (\(torrent.rawState))"
            }
            let isTrTrackerError = torrent.serverType == .transmission && torrent.rawState.hasPrefix("tr_tracker_error")
            let cat = classifyMessage(trimmedError, torrentState: torrent.state, isTrackerContext: isTrTrackerError)
            let url = realTrackers.first?.url ?? torrent.tracker
            return TorrentTrackerDiagnostic(
                torrent: torrent,
                serverName: serverName,
                trackers: realTrackers,
                failingTrackers: [],
                primaryCategory: cat,
                primaryMessage: effectiveMsg,
                primaryTrackerURL: url,
                primaryTrackerDomain: TorrentItem.extractTrackerDomain(from: url),
                hasWorkingTracker: hasWorking,
                crossSeedCount: crossSeedCount
            )
        }

        // 3. 非暂停、非校验、有 Tracker 但全部未工作（例如刚启动一直未联系成功导致无 tracker）
        if !realTrackers.isEmpty
            && !hasWorking
            && torrent.serverType == .qbittorrent
            && torrent.tracker.isEmpty
            && !torrent.state.isPausedGroup
            && !torrent.state.isCheckingGroup {
            let firstTr = realTrackers[0]
            let msg = firstTr.msg.trimmingCharacters(in: .whitespacesAndNewlines)
            let effectiveMsg = msg.isEmpty ? "无工作中的 Tracker (\(firstTr.statusText))" : msg
            let cat = msg.isEmpty ? .otherError : classifyMessage(msg, torrentState: torrent.state)
            return TorrentTrackerDiagnostic(
                torrent: torrent,
                serverName: serverName,
                trackers: realTrackers,
                failingTrackers: realTrackers,
                primaryCategory: cat,
                primaryMessage: effectiveMsg,
                primaryTrackerURL: firstTr.url,
                primaryTrackerDomain: TorrentItem.extractTrackerDomain(from: firstTr.url),
                hasWorkingTracker: false,
                crossSeedCount: crossSeedCount
            )
        }

        return nil
    }

    /// O(N) 预计算每个种子的同服辅种数量，避免数千保种时 O(N²) 卡顿
    static func computeCrossSeedCounts(within pool: [TorrentItem]) -> [String: Int] {
        struct ContentKey: Hashable {
            let serverID: UUID
            let contentPath: String
        }
        struct NameSizeKey: Hashable {
            let serverID: UUID
            let name: String
            let totalSize: Int64
        }
        struct SaveNameKey: Hashable {
            let serverID: UUID
            let savePath: String
            let name: String
        }

        var byContent: [ContentKey: Set<String>] = [:]
        var byNameSize: [NameSizeKey: Set<String>] = [:]
        var bySaveName: [SaveNameKey: Set<String>] = [:]

        for t in pool {
            if !t.contentPath.isEmpty {
                byContent[ContentKey(serverID: t.serverID, contentPath: t.contentPath), default: []].insert(t.id)
            }
            if !t.name.isEmpty && t.totalSize > 0 {
                byNameSize[NameSizeKey(serverID: t.serverID, name: t.name, totalSize: t.totalSize), default: []].insert(t.id)
            }
            if !t.savePath.isEmpty && !t.name.isEmpty {
                bySaveName[SaveNameKey(serverID: t.serverID, savePath: t.savePath, name: t.name), default: []].insert(t.id)
            }
        }

        var counts: [String: Int] = [:]
        counts.reserveCapacity(pool.count)
        for t in pool {
            var peers = Set<String>()
            if !t.contentPath.isEmpty, let set = byContent[ContentKey(serverID: t.serverID, contentPath: t.contentPath)], set.count > 1 {
                peers.formUnion(set)
            }
            if !t.name.isEmpty && t.totalSize > 0, let set = byNameSize[NameSizeKey(serverID: t.serverID, name: t.name, totalSize: t.totalSize)], set.count > 1 {
                peers.formUnion(set)
            }
            if !t.savePath.isEmpty && !t.name.isEmpty, let set = bySaveName[SaveNameKey(serverID: t.serverID, savePath: t.savePath, name: t.name)], set.count > 1 {
                peers.formUnion(set)
            }
            peers.remove(t.id)
            if !peers.isEmpty {
                counts[t.id] = peers.count
            }
        }
        return counts
    }

    /// 汇总诊断报告（按报错原因聚合 + 按 Tracker 站点健康度聚合）
    static func buildSummary(
        mode: TrackerScanMode,
        allTorrentsInScope: [TorrentItem],
        scannedTorrentIDs: Set<String>,
        trackersByTorrentID: [String: [TorrentTracker]],
        serverNamesByID: [UUID: String],
        allTorrentsPool: [TorrentItem],
        ignoreMultiTrackerWarnings: Bool = false,
        now: Date = Date()
    ) -> TrackerDiagnosticSummary {
        let crossSeedCounts = computeCrossSeedCounts(within: allTorrentsPool)

        var allIssues: [TorrentTrackerDiagnostic] = []
        var siteTotalMap: [String: Int] = [:]
        var siteIssuesMap: [String: [TorrentTrackerDiagnostic]] = [:]
        var domainCache: [String: String] = [:]
        var scopedScannedCount = 0
        var ignoredWarningCount = 0

        func resolveDomain(for url: String) -> String {
            if let cached = domainCache[url] { return cached }
            let resolved = TorrentItem.extractTrackerDomain(from: url)
            domainCache[url] = resolved
            return resolved
        }

        for torrent in allTorrentsInScope {
            let trackers = trackersByTorrentID[torrent.id] ?? torrent.inlineTrackers
            let wasScanned = scannedTorrentIDs.contains(torrent.id)
            if wasScanned {
                scopedScannedCount += 1
            }

            // 确定该种子归属的站点域名（优先已扫描 Tracker，避免 qB 红种 tracker 字段为空导致全落入“无 Tracker”）
            let realTrackers = trackers.filter { isRealTracker($0) }
            let primaryDomain: String
            if let firstURL = realTrackers.first?.url {
                primaryDomain = resolveDomain(for: firstURL)
            } else {
                primaryDomain = torrent.trackerDomain
            }
            siteTotalMap[primaryDomain, default: 0] += 1

            if wasScanned || !realTrackers.isEmpty || torrent.state.isErroredGroup || !torrent.errorString.isEmpty {
                if let diag = buildDiagnostic(
                    for: torrent,
                    serverName: serverNamesByID[torrent.serverID] ?? "未知服务器",
                    trackers: trackers,
                    crossSeedCount: crossSeedCounts[torrent.id] ?? 0
                ) {
                    if ignoreMultiTrackerWarnings && !diag.isHardRed {
                        ignoredWarningCount += 1
                    } else {
                        allIssues.append(diag)
                        let issueDomain = diag.primaryTrackerDomain
                        siteIssuesMap[issueDomain, default: []].append(diag)
                        if issueDomain != primaryDomain {
                            siteTotalMap[issueDomain, default: 0] += 1
                            siteTotalMap[primaryDomain, default: 1] = max(0, (siteTotalMap[primaryDomain] ?? 1) - 1)
                        }
                    }
                }
            }
        }

        // 稳定排序异常列表：硬红优先 -> 严重度 -> 体积降序 -> 轻量不区分大小写文件名
        allIssues.sort { lhs, rhs in
            if lhs.isHardRed != rhs.isHardRed { return lhs.isHardRed }
            if lhs.primaryCategory.severityRank != rhs.primaryCategory.severityRank {
                return lhs.primaryCategory.severityRank < rhs.primaryCategory.severityRank
            }
            if lhs.torrent.size != rhs.torrent.size {
                return lhs.torrent.size > rhs.torrent.size
            }
            let cmp = lhs.torrent.name.caseInsensitiveCompare(rhs.torrent.name)
            if cmp != .orderedSame { return cmp == .orderedAscending }
            return lhs.torrent.id < rhs.torrent.id
        }

        // 按报错原因聚合
        let groupedByCat = Dictionary(grouping: allIssues, by: \.primaryCategory)
        let issueGroups: [TrackerIssueGroup] = groupedByCat.map { cat, items in
            let totalSize = items.reduce(Int64(0)) { $0 + $1.torrent.size }
            let domainCounts = Dictionary(grouping: items, by: \.primaryTrackerDomain).mapValues(\.count)
            let domains = domainCounts
                .sorted { $0.value == $1.value ? $0.key < $1.key : $0.value > $1.value }
                .map(\.key)
            let msgCounts = Dictionary(grouping: items, by: \.primaryMessage).mapValues(\.count)
            let topMessages = msgCounts
                .sorted { $0.value == $1.value ? $0.key < $1.key : $0.value > $1.value }
                .prefix(4)
                .map { MessageFrequency(message: $0.key, count: $0.value) }
            return TrackerIssueGroup(
                category: cat,
                items: items,
                totalSize: totalSize,
                distinctDomains: domains,
                topMessages: topMessages
            )
        }
        .sorted { lhs, rhs in
            if lhs.category.severityRank != rhs.category.severityRank {
                return lhs.category.severityRank < rhs.category.severityRank
            }
            return lhs.items.count > rhs.items.count
        }

        // 按站点聚合健康度
        let allDomains = Set(siteTotalMap.keys).union(siteIssuesMap.keys).filter { (siteTotalMap[$0] ?? 0) > 0 }
        let siteHealthList: [TrackerSiteHealth] = allDomains.map { domain in
            let total = siteTotalMap[domain] ?? 0
            let issues = siteIssuesMap[domain] ?? []
            let issueCount = issues.count
            let healthyCount = max(0, total - issueCount)
            var unregCount = 0
            var catCounts: [TrackerIssueCategory: Int] = [:]
            for issue in issues {
                if issue.primaryCategory == .unregistered {
                    unregCount += 1
                }
                catCounts[issue.primaryCategory, default: 0] += 1
            }
            let topCat = catCounts.max { $0.value < $1.value }?.key
            return TrackerSiteHealth(
                domain: domain,
                totalCount: total,
                healthyCount: healthyCount,
                issueCount: issueCount,
                unregisteredCount: unregCount,
                issues: issues,
                topCategory: topCat
            )
        }
        .sorted { lhs, rhs in
            if lhs.issueCount != rhs.issueCount { return lhs.issueCount > rhs.issueCount }
            if lhs.healthRatio != rhs.healthRatio { return lhs.healthRatio < rhs.healthRatio }
            return lhs.totalCount > rhs.totalCount
        }

        let redCount = allIssues.filter(\.isHardRed).count
        let warningCount = allIssues.count - redCount
        let healthyCount = max(0, allTorrentsInScope.count - allIssues.count)
        let skippedUnscannedCount = max(0, allTorrentsInScope.count - scopedScannedCount)

        return TrackerDiagnosticSummary(
            scannedAt: now,
            mode: mode,
            totalTorrentsInScope: allTorrentsInScope.count,
            scannedTorrentsCount: scopedScannedCount,
            skippedUnscannedCount: skippedUnscannedCount,
            healthyCount: healthyCount,
            redCount: redCount,
            warningCount: warningCount,
            ignoredWarningCount: ignoredWarningCount,
            issueGroups: issueGroups,
            siteHealthList: siteHealthList,
            allIssues: allIssues
        )
    }

    // MARK: - Tracker URL Rewrite & Redaction

    /// 自动检测 Tracker URL 中的 Passkey 查询参数名（用于替换表单智能预填）
    static func detectPasskeyParamName(in urlString: String) -> String? {
        guard let components = URLComponents(string: urlString),
              let items = components.queryItems else {
            return nil
        }
        for key in sensitiveQueryKeys {
            if let match = items.first(where: { $0.name.lowercased() == key }) {
                return match.name
            }
        }
        return nil
    }

    /// 根据重写规则生成新 Tracker URL；不匹配或无变化时返回 nil
    static func rewriteTrackerURL(_ urlString: String, rule: TrackerRewriteRule) -> String? {
        let original = urlString.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !original.isEmpty else { return nil }

        switch rule.mode {
        case .replaceHost:
            let targetNewHost = cleanHostInput(rule.newHost)
            guard !targetNewHost.isEmpty else { return nil }
            let targetOldHost = cleanHostInput(rule.oldHost)

            guard var components = URLComponents(string: original),
                  let currentHost = components.host, !currentHost.isEmpty else {
                return nil
            }
            if !targetOldHost.isEmpty && currentHost.lowercased() != targetOldHost.lowercased() {
                return nil
            }
            // 支持新域名附带端口（如 tracker.new.org:8443）
            if let colonIdx = targetNewHost.lastIndex(of: ":"),
               let port = Int(targetNewHost[targetNewHost.index(after: colonIdx)...]) {
                components.host = String(targetNewHost[..<colonIdx])
                components.port = port
            } else {
                components.host = targetNewHost
            }
            switch rule.schemePreference {
            case .keepOriginal:
                break
            case .https:
                if components.scheme?.lowercased() == "http" { components.scheme = "https" }
            case .http:
                if components.scheme?.lowercased() == "https" { components.scheme = "http" }
            }
            guard let rewritten = components.string, rewritten != original else { return nil }
            return rewritten

        case .replacePasskey:
            let newKey = rule.newPasskey.trimmingCharacters(in: .whitespacesAndNewlines)
            guard !newKey.isEmpty else { return nil }
            let customParam = rule.passkeyParamName.trimmingCharacters(in: .whitespacesAndNewlines)

            // 1) 优先精准替换查询参数（保持原参数顺序，避免 percent-encoding 破坏特殊字符）
            let candidateKeys = customParam.isEmpty ? sensitiveQueryKeys : [customParam]
            if let qStart = original.firstIndex(of: "?") {
                let prefix = String(original[..<qStart])
                let queryAndFrag = String(original[original.index(after: qStart)...])
                let fragParts = queryAndFrag.split(separator: "#", maxSplits: 1, omittingEmptySubsequences: false)
                let queryPart = String(fragParts[0])
                let fragSuffix = fragParts.count > 1 ? "#\(fragParts[1])" : ""

                var replaced = false
                let pairs = queryPart.split(separator: "&", omittingEmptySubsequences: false).map { pair -> String in
                    let kv = pair.split(separator: "=", maxSplits: 1, omittingEmptySubsequences: false)
                    guard kv.count == 2 else { return String(pair) }
                    let keyName = String(kv[0])
                    if candidateKeys.contains(where: { $0.lowercased() == keyName.lowercased() }) {
                        replaced = true
                        return "\(keyName)=\(newKey)"
                    }
                    return String(pair)
                }
                if replaced {
                    let candidate = "\(prefix)?\(pairs.joined(separator: "&"))\(fragSuffix)"
                    return candidate == original ? nil : candidate
                }
            }

            // 2) 兼容路径式 Passkey（如 Gazelle / Unit3D: https://tracker.site/<32hex>/announce 或 /announce/<32hex>）
            if var components = URLComponents(string: original) {
                var segments = components.path.split(separator: "/", omittingEmptySubsequences: false).map(String.init)
                var didReplaceSegment = false
                for idx in segments.indices {
                    let seg = segments[idx]
                    if isLikelyPathPasskeySegment(seg) {
                        segments[idx] = newKey
                        didReplaceSegment = true
                        break
                    }
                }
                if didReplaceSegment {
                    components.path = segments.joined(separator: "/")
                    if let rewritten = components.string, rewritten != original {
                        return rewritten
                    }
                }
            }
            return nil

        case .replaceSubstring:
            let find = rule.findText.trimmingCharacters(in: .whitespacesAndNewlines)
            let repl = rule.replaceText.trimmingCharacters(in: .whitespacesAndNewlines)
            guard !find.isEmpty, !repl.isEmpty, original.contains(find) else { return nil }
            let rewritten = original.replacingOccurrences(of: find, with: repl)
            return rewritten == original ? nil : rewritten
        }
    }

    /// 预览替换规则将命中的 Tracker 列表
    static func previewRewrite(
        items: [TorrentTrackerDiagnostic],
        rule: TrackerRewriteRule
    ) -> [TrackerRewritePreview] {
        guard rule.isValid else { return [] }
        var previews: [TrackerRewritePreview] = []
        for item in items {
            let sourceTrackers = item.trackers.isEmpty
                ? (item.primaryTrackerURL.isEmpty ? [] : [TorrentTracker(trId: nil, url: item.primaryTrackerURL, status: 4, tier: 0, numPeers: 0, numSeeds: 0, numLeeches: 0, numDownloaded: 0, msg: "")])
                : item.trackers
            for tr in sourceTrackers where isRealTracker(tr) {
                if let rewritten = rewriteTrackerURL(tr.url, rule: rule) {
                    previews.append(
                        TrackerRewritePreview(
                            torrentID: item.id,
                            torrentName: item.torrent.name,
                            originalURL: tr.url,
                            rewrittenURL: rewritten
                        )
                    )
                }
            }
        }
        return previews
    }

    /// 轻量统计替换预览：仅保留前 sampleLimit 条示例，避免上千错误种子时分配海量预览对象阻塞 UI
    static func summarizeRewritePreview(
        items: [TorrentTrackerDiagnostic],
        rule: TrackerRewriteRule,
        sampleLimit: Int = 3
    ) -> TrackerRewritePreviewSummary {
        guard rule.isValid, !items.isEmpty else { return TrackerRewritePreviewSummary() }
        var matchedTrackers = 0
        var affectedTorrents = 0
        var samples: [TrackerRewritePreview] = []
        samples.reserveCapacity(max(0, sampleLimit))

        for item in items {
            let sourceTrackers = item.trackers.isEmpty
                ? (item.primaryTrackerURL.isEmpty ? [] : [TorrentTracker(trId: nil, url: item.primaryTrackerURL, status: 4, tier: 0, numPeers: 0, numSeeds: 0, numLeeches: 0, numDownloaded: 0, msg: "")])
                : item.trackers
            var torrentHit = false
            for tr in sourceTrackers where isRealTracker(tr) {
                guard let rewritten = rewriteTrackerURL(tr.url, rule: rule) else { continue }
                matchedTrackers += 1
                torrentHit = true
                if samples.count < sampleLimit {
                    samples.append(
                        TrackerRewritePreview(
                            torrentID: item.id,
                            torrentName: item.torrent.name,
                            originalURL: tr.url,
                            rewrittenURL: rewritten
                        )
                    )
                }
            }
            if torrentHit {
                affectedTorrents += 1
            }
        }

        return TrackerRewritePreviewSummary(
            matchedTrackerCount: matchedTrackers,
            affectedTorrentCount: affectedTorrents,
            samples: samples
        )
    }

    /// 脱敏 Tracker URL 中的 Passkey/密钥字段，防止敏感凭证写入日志或公开界面
    static func redactTrackerURL(_ urlString: String) -> String {
        let trimmed = urlString.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return "" }

        var result = trimmed
        // 脱敏查询参数中的敏感键
        if let qStart = result.firstIndex(of: "?") {
            let prefix = String(result[..<qStart])
            let queryAndFrag = String(result[result.index(after: qStart)...])
            let fragParts = queryAndFrag.split(separator: "#", maxSplits: 1, omittingEmptySubsequences: false)
            let queryPart = String(fragParts[0])
            let fragSuffix = fragParts.count > 1 ? "#\(fragParts[1])" : ""

            let redactedPairs = queryPart.split(separator: "&", omittingEmptySubsequences: false).map { pair -> String in
                let kv = pair.split(separator: "=", maxSplits: 1, omittingEmptySubsequences: false)
                guard kv.count == 2 else { return String(pair) }
                let keyName = String(kv[0])
                let val = String(kv[1])
                if sensitiveQueryKeys.contains(where: { $0.lowercased() == keyName.lowercased() }) && !val.isEmpty {
                    let preview = val.count > 6 ? "\(val.prefix(3))***\(val.suffix(2))" : "***"
                    return "\(keyName)=\(preview)"
                }
                return String(pair)
            }
            result = "\(prefix)?\(redactedPairs.joined(separator: "&"))\(fragSuffix)"
        }

        // 脱敏路径段中的长十六进制/随机密钥段
        if var components = URLComponents(string: result) {
            var segments = components.path.split(separator: "/", omittingEmptySubsequences: false).map(String.init)
            var changed = false
            for idx in segments.indices where isLikelyPathPasskeySegment(segments[idx]) {
                let seg = segments[idx]
                segments[idx] = "\(seg.prefix(3))***\(seg.suffix(2))"
                changed = true
            }
            if changed {
                components.path = segments.joined(separator: "/")
                if let built = components.string {
                    result = built
                }
            }
        }
        return result
    }

    private static func cleanHostInput(_ raw: String) -> String {
        var text = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !text.isEmpty else { return "" }
        if text.contains("://"), let url = URL(string: text), let host = url.host {
            if let port = url.port {
                return "\(host):\(port)"
            }
            return host
        }
        if let slashIdx = text.firstIndex(of: "/") {
            text = String(text[..<slashIdx])
        }
        return text
    }

    private static func isLikelyPathPasskeySegment(_ segment: String) -> Bool {
        guard segment.count >= 16 && segment.count <= 128 else { return false }
        let lower = segment.lowercased()
        if lower == "announce" || lower.hasPrefix("announce.") { return false }
        let allowed = CharacterSet(charactersIn: "0123456789abcdefABCDEFabcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ_-")
        guard segment.unicodeScalars.allSatisfy({ allowed.contains($0) }) else { return false }
        let hasDigit = segment.unicodeScalars.contains { CharacterSet.decimalDigits.contains($0) }
        let hasLetter = segment.unicodeScalars.contains { CharacterSet.letters.contains($0) }
        return hasDigit && hasLetter
    }
}

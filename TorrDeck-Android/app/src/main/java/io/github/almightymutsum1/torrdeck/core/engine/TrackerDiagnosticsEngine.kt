package io.github.almightymutsum1.torrdeck.core.engine

import io.github.almightymutsum1.torrdeck.core.model.ServerType
import io.github.almightymutsum1.torrdeck.core.model.TorrentItem
import io.github.almightymutsum1.torrdeck.core.model.TorrentTracker
import io.github.almightymutsum1.torrdeck.core.model.TorrentUnifiedState
import java.time.Instant
import kotlin.math.max
import kotlin.math.min

enum class TrackerIssueCategory(val rawValue: String) {
    UNREGISTERED("unregistered"),
    PASSKEY_AUTH("passkeyAuth"),
    TIMEOUT("timeout"),
    CONNECTION_REFUSED("connectionRefused"),
    CLIENT_OR_LIMIT("clientOrLimit"),
    LOCAL_ERROR("localError"),
    OTHER_ERROR("otherError");

    val id: String get() = rawValue

    val title: String
        get() = when (this) {
            UNREGISTERED -> "已删种 / 未注册 / 未种审"
            PASSKEY_AUTH -> "Passkey / 鉴权异常"
            TIMEOUT -> "汇报超时"
            CONNECTION_REFUSED -> "连接被拒 / 网络故障"
            CLIENT_OR_LIMIT -> "限流 / 客户端受限"
            LOCAL_ERROR -> "本地文件 / 任务错误"
            OTHER_ERROR -> "其他 Tracker 异常"
        }

    val shortTitle: String
        get() = when (this) {
            UNREGISTERED -> "已删种/未种审"
            PASSKEY_AUTH -> "Passkey 异常"
            TIMEOUT -> "汇报超时"
            CONNECTION_REFUSED -> "连接被拒"
            CLIENT_OR_LIMIT -> "限流/受限"
            LOCAL_ERROR -> "本地错误"
            OTHER_ERROR -> "其他异常"
        }

    val recommendedActionHint: String
        get() = when (this) {
            UNREGISTERED -> "站点已删种、未过审或已被替代，可筛选后清理"
            PASSKEY_AUTH -> "密钥失效或鉴权异常，可批量替换 Passkey 或域名"
            TIMEOUT -> "Tracker 响应超时或站点波动，可批量强制汇报"
            CONNECTION_REFUSED -> "连接被拒、DNS 或证书异常，可尝试汇报或切换备用域名"
            CLIENT_OR_LIMIT -> "触发频率或客户端限制，请稍后重试或检查版本"
            LOCAL_ERROR -> "本地文件丢失或磁盘异常，请先校验种子或检查路径"
            OTHER_ERROR -> "Tracker 未正常工作，可尝试汇报或查看原始报错"
        }

    val severityRank: Int
        get() = when (this) {
            UNREGISTERED -> 0
            PASSKEY_AUTH -> 1
            LOCAL_ERROR -> 2
            CONNECTION_REFUSED -> 3
            TIMEOUT -> 4
            CLIENT_OR_LIMIT -> 5
            OTHER_ERROR -> 6
        }

    val isDeletableCandidate: Boolean
        get() = this == UNREGISTERED
}

enum class TrackerScanMode(val rawValue: String) {
    SMART_FAST("smartFast"),
    FULL_DEEP("fullDeep");

    val id: String get() = rawValue

    val title: String
        get() = when (this) {
            SMART_FAST -> "智能快扫"
            FULL_DEEP -> "全量深扫"
        }

    val subtitle: String
        get() = when (this) {
            SMART_FAST -> "只扫疑似异常与无工作 Tracker 的任务，适合保种数量较多时使用"
            FULL_DEEP -> "扫描范围内全部任务，包括暂停任务和备用 Tracker 报错"
        }
}

data class MessageFrequency(
    val message: String,
    val count: Int
) {
    val id: String get() = message
}

class TorrentTrackerDiagnostic(
    val torrent: TorrentItem,
    val serverName: String,
    val trackers: List<TorrentTracker>,
    val failingTrackers: List<TorrentTracker>,
    val primaryCategory: TrackerIssueCategory,
    val primaryMessage: String,
    val primaryTrackerURL: String,
    val primaryTrackerDomain: String,
    val hasWorkingTracker: Boolean,
    val crossSeedCount: Int
) {
    val id: String get() = torrent.id
    val searchableText: String = "${torrent.name}\n$primaryTrackerDomain\n$primaryMessage\n$serverName".lowercase()
    val isHardRed: Boolean get() = !hasWorkingTracker || primaryCategory == TrackerIssueCategory.LOCAL_ERROR
    val hasCrossSeed: Boolean get() = crossSeedCount > 0

    fun matchesQuery(loweredQuery: String): Boolean {
        if (loweredQuery.isEmpty()) return true
        return searchableText.contains(loweredQuery)
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is TorrentTrackerDiagnostic) return false
        return torrent.id == other.torrent.id &&
            primaryCategory == other.primaryCategory &&
            primaryMessage == other.primaryMessage &&
            primaryTrackerURL == other.primaryTrackerURL &&
            hasWorkingTracker == other.hasWorkingTracker &&
            crossSeedCount == other.crossSeedCount &&
            torrent.size == other.torrent.size &&
            torrent.state == other.torrent.state
    }

    override fun hashCode(): Int {
        var result = torrent.id.hashCode()
        result = 31 * result + primaryCategory.hashCode()
        result = 31 * result + primaryMessage.hashCode()
        result = 31 * result + hasWorkingTracker.hashCode()
        result = 31 * result + crossSeedCount
        return result
    }
}

data class TrackerIssueGroup(
    val category: TrackerIssueCategory,
    val items: List<TorrentTrackerDiagnostic>,
    val totalSize: Long,
    val distinctDomains: List<String>,
    val topMessages: List<MessageFrequency>
) {
    val id: String get() = category.rawValue
}

data class TrackerSiteHealth(
    val domain: String,
    val totalCount: Int,
    val healthyCount: Int,
    val issueCount: Int,
    val unregisteredCount: Int,
    val issues: List<TorrentTrackerDiagnostic>,
    val topCategory: TrackerIssueCategory?
) {
    val id: String get() = domain
    val healthRatio: Double
        get() = if (totalCount > 0) healthyCount.toDouble() / totalCount.toDouble() else 1.0
}

data class TrackerDiagnosticSummary(
    val scannedAt: Instant,
    val mode: TrackerScanMode,
    val totalTorrentsInScope: Int,
    val scannedTorrentsCount: Int,
    val skippedUnscannedCount: Int,
    val healthyCount: Int,
    val redCount: Int,
    val warningCount: Int,
    val ignoredWarningCount: Int,
    val issueGroups: List<TrackerIssueGroup>,
    val siteHealthList: List<TrackerSiteHealth>,
    val allIssues: List<TorrentTrackerDiagnostic>
) {
    val totalIssueCount: Int get() = allIssues.size

    val healthScore: Double
        get() {
            if (totalTorrentsInScope <= 0) return 1.0
            val degraded = min(totalTorrentsInScope, redCount)
            return max(0.0, (totalTorrentsInScope - degraded).toDouble() / totalTorrentsInScope.toDouble())
        }

    val unregisteredGroup: TrackerIssueGroup?
        get() = issueGroups.firstOrNull { it.category == TrackerIssueCategory.UNREGISTERED }
}

enum class TrackerRewriteMode(val rawValue: String) {
    REPLACE_HOST("replaceHost"),
    REPLACE_PASSKEY("replacePasskey"),
    REPLACE_SUBSTRING("replaceSubstring");

    val id: String get() = rawValue

    val title: String
        get() = when (this) {
            REPLACE_HOST -> "替换域名"
            REPLACE_PASSKEY -> "替换 Passkey"
            REPLACE_SUBSTRING -> "自定义替换"
        }
}

enum class TrackerSchemePreference(val rawValue: String) {
    KEEP_ORIGINAL("keepOriginal"),
    HTTPS("https"),
    HTTP("http");

    val id: String get() = rawValue

    val title: String
        get() = when (this) {
            KEEP_ORIGINAL -> "保持原协议"
            HTTPS -> "强制 HTTPS"
            HTTP -> "强制 HTTP"
        }
}

data class TrackerRewriteRule(
    val mode: TrackerRewriteMode = TrackerRewriteMode.REPLACE_HOST,
    val oldHost: String = "",
    val newHost: String = "",
    val schemePreference: TrackerSchemePreference = TrackerSchemePreference.KEEP_ORIGINAL,
    val newPasskey: String = "",
    val passkeyParamName: String = "",
    val findText: String = "",
    val replaceText: String = ""
) {
    val isValid: Boolean
        get() = when (mode) {
            TrackerRewriteMode.REPLACE_HOST -> newHost.trim().isNotEmpty()
            TrackerRewriteMode.REPLACE_PASSKEY -> newPasskey.trim().isNotEmpty()
            TrackerRewriteMode.REPLACE_SUBSTRING -> {
                val find = findText.trim()
                val repl = replaceText.trim()
                find.isNotEmpty() && repl.isNotEmpty() && find != repl
            }
        }
}

data class TrackerRewritePreview(
    val torrentID: String,
    val torrentName: String,
    val originalURL: String,
    val rewrittenURL: String
) {
    val id: String get() = "$torrentID::$originalURL"
}

data class TrackerRewritePreviewSummary(
    val matchedTrackerCount: Int = 0,
    val affectedTorrentCount: Int = 0,
    val samples: List<TrackerRewritePreview> = emptyList()
)

object TrackerDiagnosticsEngine {
    val sensitiveQueryKeys: List<String> = listOf(
        "passkey", "authkey", "torrent_pass", "pass_key", "secret", "key", "pid", "token"
    )

    private val benignTrackerMessages: Set<String> = setOf(
        "", "ok", "success", "working", "this torrent is private", "stopped", "disabled", "queued"
    )

    private val unregisteredKeywords = listOf(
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
    )

    private val passkeyKeywords = listOf(
        "passkey", "authkey", "torrent_pass", "invalid key", "invalid pid",
        "unauthorized", "forbidden", "401", "403", "not authorized",
        "permission denied", "account disabled", "account banned", "user not found",
        "user banned", "invalid user", "invalid token", "secret", "access denied",
        "login required", "disabled account", "ratio too low", "download disabled",
        "鉴权", "认证失败", "无权限", "密钥", "通行密钥", "账号被禁", "账户被封", "封禁"
    )

    private val timeoutKeywords = listOf(
        "timed out", "timeout", "time out", "504", "522", "524",
        "gateway time", "request time", "deadline exceeded", "超时"
    )

    private val connectionKeywords = listOf(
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
    )

    private val limitKeywords = listOf(
        "too many", "too frequent", "too fast", "frequently", "rate limit", "429",
        "cooldown", "slow down", "flood", "retry after", "retry-after", "request limit", "exceeded",
        "minimum interval", "announce interval", "max announce",
        "client is not allowed", "banned client", "unapproved client",
        "client not allowed", "blacklisted client", "not whitelisted", "client not white",
        "port is blacklisted", "blacklisted port", "max slot", "leech limit",
        "hit and run", "hnr", "scrape", "频繁", "限流",
        "请求过于频繁", "请求频繁", "频率过高", "汇报过于频繁", "汇报太频繁", "操作频繁",
        "客户端不被允许", "客户端受限", "禁止的客户端"
    )

    private val localKeywords = listOf(
        "no space left", "disk full", "file not found", "missing files",
        "no such file", "i/o error", "input/output error", "read-only file system",
        "permission denied on", "cannot open file", "文件丢失", "磁盘空间不足", "读写错误"
    )

    private val urlSplitRegex = Regex("""^([a-zA-Z][a-zA-Z0-9+.\-]*)://([^/?#]+)(.*)$""")
    private val pathSplitRegex = Regex("""^([a-zA-Z][a-zA-Z0-9+.\-]*://[^/?#]+)([^?#]*)(.*)$""")

    fun isRealTracker(tracker: TorrentTracker): Boolean {
        val trimmed = tracker.url.trim()
        if (trimmed.isEmpty()) return false
        if (tracker.tier < 0) return false
        if (trimmed.startsWith("** [") && trimmed.endsWith("] **")) return false
        val lower = trimmed.lowercase()
        return lower.startsWith("http://") ||
            lower.startsWith("https://") ||
            lower.startsWith("udp://") ||
            lower.startsWith("wss://") ||
            lower.startsWith("ws://")
    }

    fun isSuspectedAnomaly(torrent: TorrentItem): Boolean {
        val trimmedError = torrent.errorString.trim()
        if (trimmedError.isNotEmpty() && !isBenignTrackerMessage(trimmedError)) return true
        if (torrent.state.isErroredGroup && (trimmedError.isEmpty() || !isBenignTrackerMessage(trimmedError))) {
            return true
        }
        if (torrent.serverType == ServerType.QBITTORRENT) {
            if (!torrent.state.isPausedGroup && !torrent.state.isCheckingGroup) {
                if (torrent.hasInlineTrackerIssue) {
                    return true
                }
                val trimmedDomain = torrent.trackerDomain.trim()
                val hasKnownTrackerDomain = trimmedDomain.isNotEmpty() && trimmedDomain != "无 Tracker"
                if (torrent.tracker.isEmpty() &&
                    !hasKnownTrackerDomain &&
                    torrent.trackersCount > 0
                ) {
                    return true
                }
            }
        }
        return false
    }

    fun selectScanCandidates(
        torrents: List<TorrentItem>,
        mode: TrackerScanMode,
        qbFastDirectThreshold: Int = 350,
        previouslyAnomalousIDs: Set<String> = emptySet(),
        batchSupportedServerIDs: Set<String> = emptySet()
    ): List<TorrentItem> {
        return when (mode) {
            TrackerScanMode.FULL_DEEP -> torrents
            TrackerScanMode.SMART_FAST -> {
                val qbTorrents = torrents.filter { it.serverType == ServerType.QBITTORRENT }
                val trTorrents = torrents.filter { it.serverType == ServerType.TRANSMISSION }

                val batchQB = qbTorrents.filter { it.serverID in batchSupportedServerIDs }
                val legacyQB = qbTorrents.filter { it.serverID !in batchSupportedServerIDs }

                val selectedBatchQB = batchQB.filter {
                    !it.state.isPausedGroup || isSuspectedAnomaly(it) || it.id in previouslyAnomalousIDs
                }

                val selectedLegacyQB = if (legacyQB.size <= qbFastDirectThreshold) {
                    legacyQB.filter {
                        !it.state.isPausedGroup || isSuspectedAnomaly(it) || it.id in previouslyAnomalousIDs
                    }
                } else {
                    legacyQB.filter {
                        isSuspectedAnomaly(it) || it.id in previouslyAnomalousIDs
                    }
                }
                trTorrents + selectedBatchQB + selectedLegacyQB
            }
        }
    }

    private fun isBenignTrackerMessage(rawMessage: String): Boolean {
        val clean = rawMessage.trim().lowercase()
        if (clean in benignTrackerMessages) return true
        if (clean.startsWith("working on another tracker")) return true
        return false
    }

    fun classifyMessage(
        message: String,
        torrentState: TorrentUnifiedState,
        isTrackerContext: Boolean = false
    ): TrackerIssueCategory {
        val lower = message.trim().lowercase()

        if (lower.isNotEmpty()) {
            if (unregisteredKeywords.any { lower.contains(it) }) {
                return TrackerIssueCategory.UNREGISTERED
            }
            if (passkeyKeywords.any { lower.contains(it) }) {
                return TrackerIssueCategory.PASSKEY_AUTH
            }
            if (timeoutKeywords.any { lower.contains(it) }) {
                return TrackerIssueCategory.TIMEOUT
            }
            if ((isTrackerContext && lower == "not found") || connectionKeywords.any { lower.contains(it) }) {
                return TrackerIssueCategory.CONNECTION_REFUSED
            }
            if (limitKeywords.any { lower.contains(it) }) {
                return TrackerIssueCategory.CLIENT_OR_LIMIT
            }
            if (localKeywords.any { lower.contains(it) }) {
                return TrackerIssueCategory.LOCAL_ERROR
            }
        }

        if (!isTrackerContext && torrentState.isErroredGroup) {
            return TrackerIssueCategory.LOCAL_ERROR
        }
        return TrackerIssueCategory.OTHER_ERROR
    }

    fun buildDiagnostic(
        torrent: TorrentItem,
        serverName: String,
        trackers: List<TorrentTracker>,
        crossSeedCount: Int
    ): TorrentTrackerDiagnostic? {
        val realTrackers = trackers.filter { isRealTracker(it) }
        val workingTrackers = realTrackers.filter {
            it.status == 2 || it.msg.trim().lowercase().startsWith("working on another tracker")
        }
        val hasWorking = workingTrackers.isNotEmpty()

        val failingTrackers = realTrackers.filter { tr ->
            if (tr.status == 2) return@filter false
            if (tr.msg.trim().lowercase().startsWith("working on another tracker")) return@filter false
            if (tr.status == 4) return@filter true
            !isBenignTrackerMessage(tr.msg) && tr.status != 0
        }

        if (failingTrackers.isNotEmpty()) {
            val ranked = failingTrackers.map { tr ->
                val msg = tr.msg.trim()
                val fallbackMsg = msg.ifEmpty { torrent.errorString.trim() }
                val effectiveMsg = fallbackMsg.ifEmpty { "Tracker 未工作 (${tr.statusText})" }
                val cat = classifyMessage(fallbackMsg, torrentState = torrent.state, isTrackerContext = true)
                Triple(tr, cat, effectiveMsg)
            }.sortedWith { lhs, rhs ->
                if (lhs.second.severityRank != rhs.second.severityRank) {
                    lhs.second.severityRank.compareTo(rhs.second.severityRank)
                } else {
                    val lhsHasMsg = lhs.first.msg.trim().isNotEmpty()
                    val rhsHasMsg = rhs.first.msg.trim().isNotEmpty()
                    if (lhsHasMsg != rhsHasMsg) {
                        if (lhsHasMsg) -1 else 1
                    } else {
                        lhs.first.tier.compareTo(rhs.first.tier)
                    }
                }
            }

            val best = ranked[0]
            val url = best.first.url
            return TorrentTrackerDiagnostic(
                torrent = torrent,
                serverName = serverName,
                trackers = realTrackers,
                failingTrackers = failingTrackers,
                primaryCategory = best.second,
                primaryMessage = best.third,
                primaryTrackerURL = url,
                primaryTrackerDomain = TorrentItem.extractTrackerDomain(url),
                hasWorkingTracker = hasWorking,
                crossSeedCount = crossSeedCount
            )
        }

        val trimmedError = torrent.errorString.trim()
        val hasActionableErrorString = trimmedError.isNotEmpty() && !isBenignTrackerMessage(trimmedError)
        val hasLocalErrorState = torrent.state.isErroredGroup && !hasWorking && (trimmedError.isEmpty() || hasActionableErrorString)
        if (hasLocalErrorState || hasActionableErrorString) {
            val effectiveMsg = when {
                trimmedError.isNotEmpty() -> trimmedError
                torrent.state == TorrentUnifiedState.MISSING_FILES -> "本地文件丢失 (missingFiles)"
                else -> "任务处于错误状态 (${torrent.rawState})"
            }
            val isTrTrackerError = torrent.serverType == ServerType.TRANSMISSION && torrent.rawState.startsWith("tr_tracker_error")
            val cat = classifyMessage(trimmedError, torrentState = torrent.state, isTrackerContext = isTrTrackerError)
            val url = realTrackers.firstOrNull()?.url ?: torrent.tracker
            return TorrentTrackerDiagnostic(
                torrent = torrent,
                serverName = serverName,
                trackers = realTrackers,
                failingTrackers = emptyList(),
                primaryCategory = cat,
                primaryMessage = effectiveMsg,
                primaryTrackerURL = url,
                primaryTrackerDomain = TorrentItem.extractTrackerDomain(url),
                hasWorkingTracker = hasWorking,
                crossSeedCount = crossSeedCount
            )
        }

        if (realTrackers.isNotEmpty() &&
            !hasWorking &&
            torrent.serverType == ServerType.QBITTORRENT &&
            torrent.tracker.isEmpty() &&
            !torrent.state.isPausedGroup &&
            !torrent.state.isCheckingGroup
        ) {
            val firstTr = realTrackers[0]
            val msg = firstTr.msg.trim()
            val effectiveMsg = msg.ifEmpty { "无工作中的 Tracker (${firstTr.statusText})" }
            val cat = if (msg.isEmpty()) TrackerIssueCategory.OTHER_ERROR else classifyMessage(msg, torrentState = torrent.state)
            return TorrentTrackerDiagnostic(
                torrent = torrent,
                serverName = serverName,
                trackers = realTrackers,
                failingTrackers = realTrackers,
                primaryCategory = cat,
                primaryMessage = effectiveMsg,
                primaryTrackerURL = firstTr.url,
                primaryTrackerDomain = TorrentItem.extractTrackerDomain(firstTr.url),
                hasWorkingTracker = false,
                crossSeedCount = crossSeedCount
            )
        }

        return null
    }

    fun computeCrossSeedCounts(pool: List<TorrentItem>): Map<String, Int> {
        data class ContentKey(val serverID: String, val contentPath: String)
        data class NameSizeKey(val serverID: String, val name: String, val totalSize: Long)
        data class SaveNameKey(val serverID: String, val savePath: String, val name: String)

        val byContent = mutableMapOf<ContentKey, MutableSet<String>>()
        val byNameSize = mutableMapOf<NameSizeKey, MutableSet<String>>()
        val bySaveName = mutableMapOf<SaveNameKey, MutableSet<String>>()

        for (t in pool) {
            if (t.contentPath.isNotEmpty()) {
                byContent.getOrPut(ContentKey(t.serverID, t.contentPath)) { mutableSetOf() }.add(t.id)
            }
            if (t.name.isNotEmpty() && t.totalSize > 0L) {
                byNameSize.getOrPut(NameSizeKey(t.serverID, t.name, t.totalSize)) { mutableSetOf() }.add(t.id)
            }
            if (t.savePath.isNotEmpty() && t.name.isNotEmpty()) {
                bySaveName.getOrPut(SaveNameKey(t.serverID, t.savePath, t.name)) { mutableSetOf() }.add(t.id)
            }
        }

        val counts = HashMap<String, Int>(pool.size)
        for (t in pool) {
            val peers = mutableSetOf<String>()
            if (t.contentPath.isNotEmpty()) {
                val set = byContent[ContentKey(t.serverID, t.contentPath)]
                if (set != null && set.size > 1) peers.addAll(set)
            }
            if (t.name.isNotEmpty() && t.totalSize > 0L) {
                val set = byNameSize[NameSizeKey(t.serverID, t.name, t.totalSize)]
                if (set != null && set.size > 1) peers.addAll(set)
            }
            if (t.savePath.isNotEmpty() && t.name.isNotEmpty()) {
                val set = bySaveName[SaveNameKey(t.serverID, t.savePath, t.name)]
                if (set != null && set.size > 1) peers.addAll(set)
            }
            peers.remove(t.id)
            if (peers.isNotEmpty()) {
                counts[t.id] = peers.size
            }
        }
        return counts
    }

    fun buildSummary(
        mode: TrackerScanMode,
        allTorrentsInScope: List<TorrentItem>,
        scannedTorrentIDs: Set<String>,
        trackersByTorrentID: Map<String, List<TorrentTracker>>,
        serverNamesByID: Map<String, String>,
        allTorrentsPool: List<TorrentItem>,
        ignoreMultiTrackerWarnings: Boolean = false,
        now: Instant = Instant.now()
    ): TrackerDiagnosticSummary {
        val crossSeedCounts = computeCrossSeedCounts(allTorrentsPool)

        val allIssues = mutableListOf<TorrentTrackerDiagnostic>()
        val siteTotalMap = mutableMapOf<String, Int>()
        val siteIssuesMap = mutableMapOf<String, MutableList<TorrentTrackerDiagnostic>>()
        val domainCache = mutableMapOf<String, String>()
        var scopedScannedCount = 0
        var ignoredWarningCount = 0

        fun resolveDomain(url: String): String =
            domainCache.getOrPut(url) { TorrentItem.extractTrackerDomain(url) }

        for (torrent in allTorrentsInScope) {
            val trackers = trackersByTorrentID[torrent.id] ?: torrent.inlineTrackers
            val wasScanned = torrent.id in scannedTorrentIDs
            if (wasScanned) {
                scopedScannedCount += 1
            }

            val realTrackers = trackers.filter { isRealTracker(it) }
            val firstURL = realTrackers.firstOrNull()?.url
            val primaryDomain = if (firstURL != null) resolveDomain(firstURL) else torrent.trackerDomain
            siteTotalMap[primaryDomain] = (siteTotalMap[primaryDomain] ?: 0) + 1

            if (wasScanned || realTrackers.isNotEmpty() || torrent.state.isErroredGroup || torrent.errorString.isNotEmpty()) {
                val diag = buildDiagnostic(
                    torrent = torrent,
                    serverName = serverNamesByID[torrent.serverID] ?: "未知服务器",
                    trackers = trackers,
                    crossSeedCount = crossSeedCounts[torrent.id] ?: 0
                )
                if (diag != null) {
                    if (ignoreMultiTrackerWarnings && !diag.isHardRed) {
                        ignoredWarningCount += 1
                    } else {
                        allIssues.add(diag)
                        val issueDomain = diag.primaryTrackerDomain
                        siteIssuesMap.getOrPut(issueDomain) { mutableListOf() }.add(diag)
                        if (issueDomain != primaryDomain) {
                            siteTotalMap[issueDomain] = (siteTotalMap[issueDomain] ?: 0) + 1
                            siteTotalMap[primaryDomain] = max(0, (siteTotalMap[primaryDomain] ?: 1) - 1)
                        }
                    }
                }
            }
        }

        allIssues.sortWith { lhs, rhs ->
            if (lhs.isHardRed != rhs.isHardRed) return@sortWith if (lhs.isHardRed) -1 else 1
            if (lhs.primaryCategory.severityRank != rhs.primaryCategory.severityRank) {
                return@sortWith lhs.primaryCategory.severityRank.compareTo(rhs.primaryCategory.severityRank)
            }
            if (lhs.torrent.size != rhs.torrent.size) {
                return@sortWith rhs.torrent.size.compareTo(lhs.torrent.size)
            }
            val nameCmp = lhs.torrent.name.compareTo(rhs.torrent.name, ignoreCase = true)
            if (nameCmp != 0) return@sortWith nameCmp
            lhs.torrent.id.compareTo(rhs.torrent.id)
        }

        val groupedByCat = allIssues.groupBy { it.primaryCategory }
        val issueGroups = groupedByCat.map { (cat, items) ->
            val totalSize = items.fold(0L) { acc, item -> acc + item.torrent.size }
            val domainCounts = items.groupingBy { it.primaryTrackerDomain }.eachCount()
            val domains = domainCounts.entries
                .sortedWith { a, b ->
                    if (a.value == b.value) a.key.compareTo(b.key) else b.value.compareTo(a.value)
                }
                .map { it.key }
            val msgCounts = items.groupingBy { it.primaryMessage }.eachCount()
            val topMessages = msgCounts.entries
                .sortedWith { a, b ->
                    if (a.value == b.value) a.key.compareTo(b.key) else b.value.compareTo(a.value)
                }
                .take(4)
                .map { MessageFrequency(message = it.key, count = it.value) }
            TrackerIssueGroup(
                category = cat,
                items = items,
                totalSize = totalSize,
                distinctDomains = domains,
                topMessages = topMessages
            )
        }.sortedWith { lhs, rhs ->
            if (lhs.category.severityRank != rhs.category.severityRank) {
                lhs.category.severityRank.compareTo(rhs.category.severityRank)
            } else {
                rhs.items.size.compareTo(lhs.items.size)
            }
        }

        val allDomains = (siteTotalMap.keys + siteIssuesMap.keys)
            .filter { (siteTotalMap[it] ?: 0) > 0 }

        val siteHealthList = allDomains.map { domain ->
            val total = siteTotalMap[domain] ?: 0
            val issues = siteIssuesMap[domain].orEmpty()
            val issueCount = issues.size
            val healthyCount = max(0, total - issueCount)
            var unregCount = 0
            val catCounts = mutableMapOf<TrackerIssueCategory, Int>()
            for (issue in issues) {
                if (issue.primaryCategory == TrackerIssueCategory.UNREGISTERED) {
                    unregCount += 1
                }
                catCounts[issue.primaryCategory] = (catCounts[issue.primaryCategory] ?: 0) + 1
            }
            val topCat = catCounts.maxByOrNull { it.value }?.key
            TrackerSiteHealth(
                domain = domain,
                totalCount = total,
                healthyCount = healthyCount,
                issueCount = issueCount,
                unregisteredCount = unregCount,
                issues = issues,
                topCategory = topCat
            )
        }.sortedWith { lhs, rhs ->
            if (lhs.issueCount != rhs.issueCount) {
                rhs.issueCount.compareTo(lhs.issueCount)
            } else if (lhs.healthRatio != rhs.healthRatio) {
                lhs.healthRatio.compareTo(rhs.healthRatio)
            } else {
                rhs.totalCount.compareTo(lhs.totalCount)
            }
        }

        val redCount = allIssues.count { it.isHardRed }
        val warningCount = allIssues.size - redCount
        val healthyCount = max(0, allTorrentsInScope.size - allIssues.size)
        val skippedUnscannedCount = max(0, allTorrentsInScope.size - scopedScannedCount)

        return TrackerDiagnosticSummary(
            scannedAt = now,
            mode = mode,
            totalTorrentsInScope = allTorrentsInScope.size,
            scannedTorrentsCount = scopedScannedCount,
            skippedUnscannedCount = skippedUnscannedCount,
            healthyCount = healthyCount,
            redCount = redCount,
            warningCount = warningCount,
            ignoredWarningCount = ignoredWarningCount,
            issueGroups = issueGroups,
            siteHealthList = siteHealthList,
            allIssues = allIssues
        )
    }

    fun detectPasskeyParamName(urlString: String): String? {
        val qIdx = urlString.indexOf('?')
        if (qIdx < 0) return null
        val query = urlString.substring(qIdx + 1).substringBefore('#')
        val keys = query.split('&').mapNotNull { pair ->
            val eqIdx = pair.indexOf('=')
            if (eqIdx > 0) pair.substring(0, eqIdx) else null
        }
        for (sensitiveKey in sensitiveQueryKeys) {
            val match = keys.firstOrNull { it.equals(sensitiveKey, ignoreCase = true) }
            if (match != null) return match
        }
        return null
    }

    fun rewriteTrackerURL(urlString: String, rule: TrackerRewriteRule): String? {
        val original = urlString.trim()
        if (original.isEmpty()) return null

        return when (rule.mode) {
            TrackerRewriteMode.REPLACE_HOST -> {
                val targetNewHost = cleanHostInput(rule.newHost)
                if (targetNewHost.isEmpty()) return null
                val targetOldHost = cleanHostInput(rule.oldHost)

                val match = urlSplitRegex.matchEntire(original) ?: return null
                val origScheme = match.groupValues[1]
                val origAuthority = match.groupValues[2]
                val rest = match.groupValues[3]

                val atIdx = origAuthority.lastIndexOf('@')
                val userInfoPrefix = if (atIdx >= 0) origAuthority.substring(0, atIdx + 1) else ""
                val hostPort = if (atIdx >= 0) origAuthority.substring(atIdx + 1) else origAuthority
                val (currentHost, currentPort) = splitHostPort(hostPort)
                if (currentHost.isEmpty()) return null

                if (targetOldHost.isNotEmpty()) {
                    val (oldHostOnly, _) = splitHostPort(targetOldHost)
                    if (!currentHost.equals(oldHostOnly, ignoreCase = true) &&
                        !hostPort.equals(targetOldHost, ignoreCase = true)
                    ) {
                        return null
                    }
                }

                val (newHostOnly, newPortOpt) = splitHostPort(targetNewHost)
                val finalPort = newPortOpt ?: currentPort
                val newAuthority = buildString {
                    append(userInfoPrefix)
                    append(newHostOnly)
                    if (finalPort != null) {
                        append(':').append(finalPort)
                    }
                }

                val newScheme = when (rule.schemePreference) {
                    TrackerSchemePreference.KEEP_ORIGINAL -> origScheme
                    TrackerSchemePreference.HTTPS -> if (origScheme.equals("http", ignoreCase = true)) "https" else origScheme
                    TrackerSchemePreference.HTTP -> if (origScheme.equals("https", ignoreCase = true)) "http" else origScheme
                }

                val rewritten = "$newScheme://$newAuthority$rest"
                if (rewritten == original) null else rewritten
            }

            TrackerRewriteMode.REPLACE_PASSKEY -> {
                val newKey = rule.newPasskey.trim()
                if (newKey.isEmpty()) return null
                val customParam = rule.passkeyParamName.trim()

                val candidateKeys = if (customParam.isEmpty()) sensitiveQueryKeys else listOf(customParam)
                val qIdx = original.indexOf('?')
                if (qIdx >= 0) {
                    val prefix = original.substring(0, qIdx)
                    val queryAndFrag = original.substring(qIdx + 1)
                    val hashIdx = queryAndFrag.indexOf('#')
                    val queryPart = if (hashIdx >= 0) queryAndFrag.substring(0, hashIdx) else queryAndFrag
                    val fragSuffix = if (hashIdx >= 0) queryAndFrag.substring(hashIdx) else ""

                    var replaced = false
                    val pairs = queryPart.split('&').map { pair ->
                        val eqIdx = pair.indexOf('=')
                        if (eqIdx < 0) return@map pair
                        val keyName = pair.substring(0, eqIdx)
                        if (candidateKeys.any { it.equals(keyName, ignoreCase = true) }) {
                            replaced = true
                            "$keyName=$newKey"
                        } else {
                            pair
                        }
                    }
                    if (replaced) {
                        val candidate = "$prefix?${pairs.joinToString("&")}$fragSuffix"
                        return if (candidate == original) null else candidate
                    }
                }

                val pathMatch = pathSplitRegex.matchEntire(original) ?: return null
                val schemeAndAuth = pathMatch.groupValues[1]
                val pathPart = pathMatch.groupValues[2]
                val suffix = pathMatch.groupValues[3]
                val segments = pathPart.split('/').toMutableList()
                var didReplaceSegment = false
                for (idx in segments.indices) {
                    if (isLikelyPathPasskeySegment(segments[idx])) {
                        segments[idx] = newKey
                        didReplaceSegment = true
                        break
                    }
                }
                if (didReplaceSegment) {
                    val rewritten = "$schemeAndAuth${segments.joinToString("/")}$suffix"
                    return if (rewritten == original) null else rewritten
                }
                null
            }

            TrackerRewriteMode.REPLACE_SUBSTRING -> {
                val find = rule.findText.trim()
                val repl = rule.replaceText.trim()
                if (find.isEmpty() || repl.isEmpty() || !original.contains(find)) return null
                val rewritten = original.replace(find, repl)
                if (rewritten == original) null else rewritten
            }
        }
    }

    fun previewRewrite(
        items: List<TorrentTrackerDiagnostic>,
        rule: TrackerRewriteRule
    ): List<TrackerRewritePreview> {
        if (!rule.isValid) return emptyList()
        val previews = mutableListOf<TrackerRewritePreview>()
        for (item in items) {
            val sourceTrackers = if (item.trackers.isEmpty()) {
                if (item.primaryTrackerURL.isEmpty()) emptyList()
                else listOf(TorrentTracker(null, item.primaryTrackerURL, 4, 0, 0, 0, 0, 0, ""))
            } else {
                item.trackers
            }
            for (tr in sourceTrackers) {
                if (!isRealTracker(tr)) continue
                val rewritten = rewriteTrackerURL(tr.url, rule)
                if (rewritten != null) {
                    previews.add(
                        TrackerRewritePreview(
                            torrentID = item.id,
                            torrentName = item.torrent.name,
                            originalURL = tr.url,
                            rewrittenURL = rewritten
                        )
                    )
                }
            }
        }
        return previews
    }

    fun summarizeRewritePreview(
        items: List<TorrentTrackerDiagnostic>,
        rule: TrackerRewriteRule,
        sampleLimit: Int = 3
    ): TrackerRewritePreviewSummary {
        if (!rule.isValid || items.isEmpty()) return TrackerRewritePreviewSummary()
        var matchedTrackers = 0
        var affectedTorrents = 0
        val samples = ArrayList<TrackerRewritePreview>(max(0, sampleLimit))

        for (item in items) {
            val sourceTrackers = if (item.trackers.isEmpty()) {
                if (item.primaryTrackerURL.isEmpty()) emptyList()
                else listOf(TorrentTracker(null, item.primaryTrackerURL, 4, 0, 0, 0, 0, 0, ""))
            } else {
                item.trackers
            }
            var torrentHit = false
            for (tr in sourceTrackers) {
                if (!isRealTracker(tr)) continue
                val rewritten = rewriteTrackerURL(tr.url, rule) ?: continue
                matchedTrackers += 1
                torrentHit = true
                if (samples.size < sampleLimit) {
                    samples.add(
                        TrackerRewritePreview(
                            torrentID = item.id,
                            torrentName = item.torrent.name,
                            originalURL = tr.url,
                            rewrittenURL = rewritten
                        )
                    )
                }
            }
            if (torrentHit) {
                affectedTorrents += 1
            }
        }

        return TrackerRewritePreviewSummary(
            matchedTrackerCount = matchedTrackers,
            affectedTorrentCount = affectedTorrents,
            samples = samples
        )
    }

    fun redactTrackerURL(urlString: String): String {
        val trimmed = urlString.trim()
        if (trimmed.isEmpty()) return ""

        var result = trimmed
        val qIdx = result.indexOf('?')
        if (qIdx >= 0) {
            val prefix = result.substring(0, qIdx)
            val queryAndFrag = result.substring(qIdx + 1)
            val hashIdx = queryAndFrag.indexOf('#')
            val queryPart = if (hashIdx >= 0) queryAndFrag.substring(0, hashIdx) else queryAndFrag
            val fragSuffix = if (hashIdx >= 0) queryAndFrag.substring(hashIdx) else ""

            val redactedPairs = queryPart.split('&').map { pair ->
                val eqIdx = pair.indexOf('=')
                if (eqIdx < 0) return@map pair
                val keyName = pair.substring(0, eqIdx)
                val value = pair.substring(eqIdx + 1)
                if (sensitiveQueryKeys.any { it.equals(keyName, ignoreCase = true) } && value.isNotEmpty()) {
                    val preview = if (value.length > 6) "${value.take(3)}***${value.takeLast(2)}" else "***"
                    "$keyName=$preview"
                } else {
                    pair
                }
            }
            result = "$prefix?${redactedPairs.joinToString("&")}$fragSuffix"
        }

        val pathMatch = pathSplitRegex.matchEntire(result)
        if (pathMatch != null) {
            val schemeAndAuth = pathMatch.groupValues[1]
            val pathPart = pathMatch.groupValues[2]
            val suffix = pathMatch.groupValues[3]
            val segments = pathPart.split('/').toMutableList()
            var changed = false
            for (idx in segments.indices) {
                val seg = segments[idx]
                if (isLikelyPathPasskeySegment(seg)) {
                    segments[idx] = "${seg.take(3)}***${seg.takeLast(2)}"
                    changed = true
                }
            }
            if (changed) {
                result = "$schemeAndAuth${segments.joinToString("/")}$suffix"
            }
        }
        return result
    }

    private fun cleanHostInput(raw: String): String {
        var text = raw.trim()
        if (text.isEmpty()) return ""
        val match = urlSplitRegex.matchEntire(text)
        if (match != null) {
            val authority = match.groupValues[2]
            val atIdx = authority.lastIndexOf('@')
            return if (atIdx >= 0) authority.substring(atIdx + 1) else authority
        }
        val slashIdx = text.indexOf('/')
        if (slashIdx >= 0) {
            text = text.substring(0, slashIdx)
        }
        return text
    }

    private fun splitHostPort(hostPort: String): Pair<String, Int?> {
        if (hostPort.startsWith("[")) {
            val closeIdx = hostPort.indexOf(']')
            if (closeIdx > 0 && closeIdx + 1 < hostPort.length && hostPort[closeIdx + 1] == ':') {
                val port = hostPort.substring(closeIdx + 2).toIntOrNull()
                if (port != null) {
                    return hostPort.substring(0, closeIdx + 1) to port
                }
            }
            return hostPort to null
        }
        val colonIdx = hostPort.lastIndexOf(':')
        if (colonIdx > 0) {
            val port = hostPort.substring(colonIdx + 1).toIntOrNull()
            if (port != null) {
                return hostPort.substring(0, colonIdx) to port
            }
        }
        return hostPort to null
    }

    private fun isLikelyPathPasskeySegment(segment: String): Boolean {
        if (segment.length !in 16..128) return false
        val lower = segment.lowercase()
        if (lower == "announce" || lower.startsWith("announce.")) return false
        var hasDigit = false
        var hasLetter = false
        for (ch in segment) {
            val allowed = (ch in '0'..'9') || (ch in 'a'..'z') || (ch in 'A'..'Z') || ch == '_' || ch == '-'
            if (!allowed) return false
            if (ch.isDigit()) hasDigit = true
            if (ch.isLetter()) hasLetter = true
        }
        return hasDigit && hasLetter
    }
}

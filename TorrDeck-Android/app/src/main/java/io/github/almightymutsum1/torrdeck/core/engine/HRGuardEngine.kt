package io.github.almightymutsum1.torrdeck.core.engine

import io.github.almightymutsum1.torrdeck.core.model.HRSatisfyMode
import io.github.almightymutsum1.torrdeck.core.model.SiteHRRule
import io.github.almightymutsum1.torrdeck.core.model.TorrentItem
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToLong

object HRGuardEngine {

    enum class HRStateKind {
        UNTRACKED,
        AT_RISK,
        SATISFIED
    }

    data class HREvaluation(
        val state: HRStateKind,
        val matchedRule: SiteHRRule? = null,
        val seedingSeconds: Long = 0L,
        val requiredSeedingSeconds: Long = 0L,
        val remainingSeedingSeconds: Long = 0L,
        val currentRatio: Double = 0.0,
        val requiredRatio: Double = 0.0,
        val timeProgress: Double = 0.0,
        val ratioProgress: Double = 0.0,
        val satisfiedByTime: Boolean = false,
        val satisfiedByRatio: Boolean = false
    ) {
        companion object {
            val UNTRACKED = HREvaluation(state = HRStateKind.UNTRACKED)
        }
    }

    class HRRuleIndex internal constructor(
        private val byDomain: Map<String, SiteHRRule>,
        private val wildcardRule: SiteHRRule?
    ) {
        val isEmpty: Boolean
            get() = byDomain.isEmpty() && wildcardRule == null

        val hasRules: Boolean
            get() = !isEmpty

        fun match(trackerDomain: String): SiteHRRule? {
            if (isEmpty) return null
            val normalized = normalizeDomain(trackerDomain)
            if (normalized.isNotEmpty() && normalized != WILDCARD_DOMAIN) {
                byDomain[normalized]?.let { return it }
            }
            return wildcardRule
        }

        companion object {
            val EMPTY = HRRuleIndex(emptyMap(), null)
        }
    }

    data class HRDeleteWarningSummary(
        val atRiskTorrents: List<TorrentItem> = emptyList(),
        val atRiskCount: Int = 0,
        val maxRemainingSeconds: Long = 0L,
        val affectedSites: List<String> = emptyList()
    ) {
        val hasRisk: Boolean
            get() = atRiskCount > 0
    }

    data class HRRuleTemplate(
        val name: String,
        val minSeedingHours: Double,
        val minRatio: Double,
        val satisfyMode: HRSatisfyMode
    )

    private const val WILDCARD_DOMAIN = "*"
    private const val NO_TRACKER_LABEL = "无 Tracker"

    val templates: List<HRRuleTemplate> = listOf(
        HRRuleTemplate(
            name = "宽松保种（48h 或 1.0）",
            minSeedingHours = 48.0,
            minRatio = 1.0,
            satisfyMode = HRSatisfyMode.ANY
        ),
        HRRuleTemplate(
            name = "标准 H&R（72h 或 1.0）",
            minSeedingHours = 72.0,
            minRatio = 1.0,
            satisfyMode = HRSatisfyMode.ANY
        ),
        HRRuleTemplate(
            name = "进阶保种（120h 或 1.0）",
            minSeedingHours = 120.0,
            minRatio = 1.0,
            satisfyMode = HRSatisfyMode.ANY
        ),
        HRRuleTemplate(
            name = "长周期 H&R（168h 或 1.0）",
            minSeedingHours = 168.0,
            minRatio = 1.0,
            satisfyMode = HRSatisfyMode.ANY
        ),
        HRRuleTemplate(
            name = "严格双达标（72h 且 1.0）",
            minSeedingHours = 72.0,
            minRatio = 1.0,
            satisfyMode = HRSatisfyMode.ALL
        )
    )

    fun normalizeDomain(raw: String): String {
        var value = raw.trim()
        if (value.isEmpty()) return ""
        if (value == WILDCARD_DOMAIN) return WILDCARD_DOMAIN

        val schemeIdx = value.indexOf("://")
        if (schemeIdx >= 0) {
            value = value.substring(schemeIdx + 3)
        }

        // Strip path, query, fragment
        val endIdx = value.indexOfAny(charArrayOf('/', '?', '#'))
        if (endIdx >= 0) {
            value = value.substring(0, endIdx)
        }

        // Strip optional userinfo (user:pass@host)
        val atIdx = value.lastIndexOf('@')
        if (atIdx >= 0) {
            value = value.substring(atIdx + 1)
        }

        // Strip port while preserving IPv6 bracket notation
        if (value.startsWith("[")) {
            val closeBracket = value.indexOf(']')
            if (closeBracket > 0) {
                value = value.substring(0, closeBracket + 1)
            }
        } else {
            val colonIdx = value.indexOf(':')
            if (colonIdx >= 0) {
                value = value.substring(0, colonIdx)
            }
        }

        value = value.trim().lowercase(Locale.ROOT)
        while (value.endsWith(".")) {
            value = value.dropLast(1)
        }
        if (value.startsWith("www.") && value.length > 4) {
            value = value.substring(4)
        }
        return value
    }

    fun buildIndex(rules: List<SiteHRRule>): HRRuleIndex {
        if (rules.isEmpty()) return HRRuleIndex.EMPTY
        val byDomain = HashMap<String, SiteHRRule>(rules.size)
        var wildcard: SiteHRRule? = null

        for (rule in rules) {
            if (!rule.enabled) continue
            val normalized = normalizeDomain(rule.trackerDomain)
            if (normalized.isEmpty()) continue
            if (normalized == WILDCARD_DOMAIN) {
                if (wildcard == null) {
                    wildcard = rule
                }
            } else {
                byDomain.putIfAbsent(normalized, rule)
            }
        }

        return if (byDomain.isEmpty() && wildcard == null) {
            HRRuleIndex.EMPTY
        } else {
            HRRuleIndex(byDomain = byDomain, wildcardRule = wildcard)
        }
    }

    fun evaluate(torrent: TorrentItem, index: HRRuleIndex): HREvaluation {
        if (index.isEmpty) return HREvaluation.UNTRACKED

        val isTrackable = torrent.downloaded > 0L || torrent.progress > 0.0 || torrent.seedingTime > 0L
        if (!isTrackable) return HREvaluation.UNTRACKED

        val rule = index.match(torrent.trackerDomain) ?: return HREvaluation.UNTRACKED

        val seedingSeconds = max(0L, torrent.seedingTime)
        val requiredSeedingSeconds = if (rule.minSeedingHours.isFinite() && rule.minSeedingHours > 0.0) {
            (rule.minSeedingHours * 3600.0).roundToLong()
        } else {
            0L
        }
        val remainingSeedingSeconds = max(0L, requiredSeedingSeconds - seedingSeconds)

        val currentRatio = if (torrent.ratio.isFinite()) max(0.0, torrent.ratio) else 0.0
        val requiredRatio = if (rule.minRatio.isFinite() && rule.minRatio > 0.0) rule.minRatio else 0.0

        val hasTimeReq = requiredSeedingSeconds > 0L
        val hasRatioReq = requiredRatio > 0.0

        val timeProgress = if (hasTimeReq) {
            (seedingSeconds.toDouble() / requiredSeedingSeconds.toDouble()).coerceIn(0.0, 1.0)
        } else {
            1.0
        }
        val ratioProgress = if (hasRatioReq) {
            (currentRatio / requiredRatio).coerceIn(0.0, 1.0)
        } else {
            1.0
        }

        val satisfiedByTime = hasTimeReq && seedingSeconds >= requiredSeedingSeconds
        val satisfiedByRatio = hasRatioReq && currentRatio >= requiredRatio

        val isSatisfied = when {
            !hasTimeReq && !hasRatioReq -> true
            hasTimeReq && !hasRatioReq -> satisfiedByTime
            !hasTimeReq && hasRatioReq -> satisfiedByRatio
            rule.satisfyMode == HRSatisfyMode.ANY -> satisfiedByTime || satisfiedByRatio
            else -> satisfiedByTime && satisfiedByRatio
        }

        return HREvaluation(
            state = if (isSatisfied) HRStateKind.SATISFIED else HRStateKind.AT_RISK,
            matchedRule = rule,
            seedingSeconds = seedingSeconds,
            requiredSeedingSeconds = requiredSeedingSeconds,
            remainingSeedingSeconds = remainingSeedingSeconds,
            currentRatio = currentRatio,
            requiredRatio = requiredRatio,
            timeProgress = timeProgress,
            ratioProgress = ratioProgress,
            satisfiedByTime = satisfiedByTime,
            satisfiedByRatio = satisfiedByRatio
        )
    }

    fun summarizeDeleteRisk(
        torrents: List<TorrentItem>,
        rules: List<SiteHRRule>
    ): HRDeleteWarningSummary {
        if (torrents.isEmpty() || rules.isEmpty()) return HRDeleteWarningSummary()
        return summarizeDeleteRisk(torrents, buildIndex(rules))
    }

    fun summarizeDeleteRisk(
        torrents: List<TorrentItem>,
        index: HRRuleIndex
    ): HRDeleteWarningSummary {
        if (torrents.isEmpty() || index.isEmpty) return HRDeleteWarningSummary()

        val atRisk = ArrayList<TorrentItem>()
        val sites = LinkedHashSet<String>()
        var maxRemaining = 0L

        for (torrent in torrents) {
            val eval = evaluate(torrent, index)
            if (eval.state == HRStateKind.AT_RISK) {
                atRisk.add(torrent)
                if (eval.remainingSeedingSeconds > maxRemaining) {
                    maxRemaining = eval.remainingSeedingSeconds
                }
                val rule = eval.matchedRule
                val rawDomain = torrent.trackerDomain
                val normalizedDomain = if (rawDomain == NO_TRACKER_LABEL) "" else normalizeDomain(rawDomain)
                val siteLabel = when {
                    rule != null && normalizeDomain(rule.trackerDomain) != WILDCARD_DOMAIN && rule.displayName.isNotBlank() ->
                        rule.displayName.trim()
                    normalizedDomain.isNotEmpty() ->
                        normalizedDomain
                    rule != null && rule.displayName.isNotBlank() ->
                        rule.displayName.trim()
                    else ->
                        rawDomain
                }
                if (siteLabel.isNotEmpty()) {
                    sites.add(siteLabel)
                }
            }
        }

        if (atRisk.isEmpty()) return HRDeleteWarningSummary()
        return HRDeleteWarningSummary(
            atRiskTorrents = atRisk,
            atRiskCount = atRisk.size,
            maxRemainingSeconds = maxRemaining,
            affectedSites = sites.toList()
        )
    }
}

typealias HRStateKind = HRGuardEngine.HRStateKind
typealias HREvaluation = HRGuardEngine.HREvaluation
typealias HRRuleIndex = HRGuardEngine.HRRuleIndex
typealias HRDeleteWarningSummary = HRGuardEngine.HRDeleteWarningSummary
typealias HRRuleTemplate = HRGuardEngine.HRRuleTemplate

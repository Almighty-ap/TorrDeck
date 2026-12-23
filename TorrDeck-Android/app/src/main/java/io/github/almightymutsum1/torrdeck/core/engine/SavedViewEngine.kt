package io.github.almightymutsum1.torrdeck.core.engine

import io.github.almightymutsum1.torrdeck.core.model.HRFilterMode
import io.github.almightymutsum1.torrdeck.core.model.NumericFilterCriteria
import io.github.almightymutsum1.torrdeck.core.model.SavedFilterPreset
import io.github.almightymutsum1.torrdeck.core.model.StatusTabKey
import io.github.almightymutsum1.torrdeck.core.model.TorrentFilterState
import io.github.almightymutsum1.torrdeck.core.model.TorrentItem
import io.github.almightymutsum1.torrdeck.core.model.TorrentSortField
import io.github.almightymutsum1.torrdeck.core.model.newUuidString
import kotlin.math.roundToLong

object SavedViewEngine {

    private const val SECONDS_PER_DAY = 86_400L
    private const val BYTES_PER_GIB = 1024L * 1024L * 1024L
    private const val BYTES_PER_MIB = 1024.0 * 1024.0

    data class BuiltInSavedView(
        val id: String,
        val name: String,
        val subtitle: String,
        val preset: SavedFilterPreset
    )

    data class PresetApplication(
        val filter: TorrentFilterState,
        val statusTab: StatusTabKey? = null,
        val sortField: TorrentSortField? = null,
        val sortDescending: Boolean? = null
    )

    val builtInViews: List<BuiltInSavedView> = listOf(
        BuiltInSavedView(
            id = "builtin_hr_risk",
            name = "未过 H&R",
            subtitle = "尚未满足保种规则",
            preset = SavedFilterPreset(
                id = "builtin_hr_risk",
                name = "未过 H&R",
                sortField = TorrentSortField.ADDED_ON.rawValue,
                sortAscending = false,
                hrFilterMode = HRFilterMode.AT_RISK
            )
        ),
        BuiltInSavedView(
            id = "builtin_stale_30d",
            name = "30天零活跃",
            subtitle = "超过 30 天无传输活动",
            preset = SavedFilterPreset(
                id = "builtin_stale_30d",
                name = "30天零活跃",
                sortField = TorrentSortField.LAST_ACTIVITY.rawValue,
                sortAscending = true,
                inactiveDaysMin = 30
            )
        ),
        BuiltInSavedView(
            id = "builtin_low_ratio",
            name = "分享率 < 1",
            subtitle = "分享率低于 1.0",
            preset = SavedFilterPreset(
                id = "builtin_low_ratio",
                name = "分享率 < 1",
                sortField = TorrentSortField.RATIO.rawValue,
                sortAscending = true,
                maxRatio = 1.0
            )
        ),
        BuiltInSavedView(
            id = "builtin_large_50g",
            name = "大体积 ≥ 50G",
            subtitle = "单种体积不少于 50 GiB",
            preset = SavedFilterPreset(
                id = "builtin_large_50g",
                name = "大体积 ≥ 50G",
                sortField = TorrentSortField.SIZE.rawValue,
                sortAscending = false,
                minSizeBytes = 50L * BYTES_PER_GIB
            )
        ),
        BuiltInSavedView(
            id = "builtin_rare_seeds",
            name = "稀缺保种 ≤ 3",
            subtitle = "做种人数不超过 3",
            preset = SavedFilterPreset(
                id = "builtin_rare_seeds",
                name = "稀缺保种 ≤ 3",
                statusKey = StatusTabKey.SEEDING.rawValue,
                sortField = TorrentSortField.NUM_SEEDS.rawValue,
                sortAscending = true,
                maxSeeders = 3
            )
        )
    )

    fun matchesNumericCriteria(
        torrent: TorrentItem,
        criteria: NumericFilterCriteria,
        hrIndex: HRGuardEngine.HRRuleIndex = HRGuardEngine.HRRuleIndex.EMPTY,
        nowEpochSeconds: Long = System.currentTimeMillis() / 1000L,
        isTransmission: Boolean = false
    ): Boolean {
        if (criteria.isEmpty) return true

        criteria.minRatio?.let { minRatio ->
            if (!torrent.ratio.isFinite() || torrent.ratio < minRatio) {
                return false
            }
        }

        criteria.maxRatio?.let { maxRatio ->
            if (!torrent.ratio.isFinite()) return false
            if (maxRatio <= 0.0) {
                if (torrent.ratio > 0.0) return false
            } else if (torrent.ratio >= maxRatio) {
                return false
            }
        }

        val effectiveSize = if (torrent.totalSize > 0L) torrent.totalSize else torrent.size
        criteria.minSizeBytes?.let { minBytes ->
            if (minBytes > 0L && effectiveSize < minBytes) {
                return false
            }
        }
        criteria.maxSizeBytes?.let { maxBytes ->
            if (maxBytes > 0L && effectiveSize > maxBytes) {
                return false
            }
        }

        criteria.inactiveDaysMin?.let { inactiveDays ->
            if (inactiveDays > 0) {
                val referenceEpoch = if (torrent.lastActivity > 0L) torrent.lastActivity else torrent.addedOn
                if (referenceEpoch <= 0L) return false
                val elapsedSeconds = nowEpochSeconds - referenceEpoch
                val requiredSeconds = inactiveDays.toLong() * SECONDS_PER_DAY
                if (elapsedSeconds < requiredSeconds) {
                    return false
                }
            }
        }

        criteria.maxSeeders?.let { maxSeeders ->
            // On Transmission, numComplete may only reflect connected peers rather than global swarm seeders;
            // skip maxSeeders filtering on TR to avoid false matches.
            if (maxSeeders >= 0 && !isTransmission) {
                if (torrent.numComplete !in 0..maxSeeders) {
                    return false
                }
            }
        }

        when (criteria.hrFilterMode) {
            HRFilterMode.ALL -> Unit
            HRFilterMode.AT_RISK -> {
                if (HRGuardEngine.evaluate(torrent, hrIndex).state != HRGuardEngine.HRStateKind.AT_RISK) {
                    return false
                }
            }
            HRFilterMode.SATISFIED -> {
                if (HRGuardEngine.evaluate(torrent, hrIndex).state != HRGuardEngine.HRStateKind.SATISFIED) {
                    return false
                }
            }
        }

        return true
    }

    fun resolveStatusTab(preset: SavedFilterPreset): StatusTabKey? {
        val raw = preset.statusKey?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return StatusTabKey.fromRaw(raw)
    }

    fun resolveSortField(preset: SavedFilterPreset): TorrentSortField? {
        val raw = preset.sortField?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return TorrentSortField.fromRaw(raw)
    }

    fun resolveSortDescending(preset: SavedFilterPreset): Boolean? =
        preset.sortAscending?.let { !it }

    fun applyPreset(
        preset: SavedFilterPreset,
        @Suppress("UNUSED_PARAMETER") current: TorrentFilterState = TorrentFilterState()
    ): TorrentFilterState {
        return TorrentFilterState(
            selectedStates = emptySet(),
            selectedTrackers = preset.trackerDomain
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?.let { setOf(it) }
                ?: emptySet(),
            selectedCategories = preset.category
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?.let { setOf(it) }
                ?: emptySet(),
            selectedTags = preset.tag
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
                ?.let { setOf(it) }
                ?: emptySet(),
            selectedSavePaths = emptySet(),
            minSizeMB = 0.0,
            maxSizeMB = 0.0,
            onlyTrackerIssues = false,
            numeric = preset.toNumericCriteria(),
            activePresetId = preset.id
        )
    }

    fun applyPresetFull(
        preset: SavedFilterPreset,
        current: TorrentFilterState = TorrentFilterState()
    ): PresetApplication {
        return PresetApplication(
            filter = applyPreset(preset, current),
            statusTab = resolveStatusTab(preset),
            sortField = resolveSortField(preset),
            sortDescending = resolveSortDescending(preset)
        )
    }

    fun createPresetFromFilter(
        name: String,
        filter: TorrentFilterState,
        statusTab: StatusTabKey? = null,
        sortField: TorrentSortField? = null,
        sortDescending: Boolean? = null,
        id: String = newUuidString()
    ): SavedFilterPreset {
        val trimmedName = name.trim().ifEmpty { "自定义视图" }
        val minSizeBytes = filter.numeric.minSizeBytes
            ?: filter.minSizeMB.takeIf { it > 0.0 }?.let { (it * BYTES_PER_MIB).roundToLong() }
        val maxSizeBytes = filter.numeric.maxSizeBytes
            ?: filter.maxSizeMB.takeIf { it > 0.0 }?.let { (it * BYTES_PER_MIB).roundToLong() }

        return SavedFilterPreset(
            id = id,
            name = trimmedName,
            statusKey = statusTab?.takeIf { it != StatusTabKey.ALL }?.rawValue,
            category = filter.selectedCategories.firstOrNull(),
            tag = filter.selectedTags.firstOrNull(),
            trackerDomain = filter.selectedTrackers.firstOrNull(),
            sortField = sortField?.rawValue,
            sortAscending = sortDescending?.let { !it },
            minRatio = filter.numeric.minRatio,
            maxRatio = filter.numeric.maxRatio,
            minSizeBytes = minSizeBytes,
            maxSizeBytes = maxSizeBytes,
            inactiveDaysMin = filter.numeric.inactiveDaysMin,
            maxSeeders = filter.numeric.maxSeeders,
            hrFilterMode = filter.numeric.hrFilterMode
        )
    }

    fun findPresetById(
        id: String?,
        customPresets: List<SavedFilterPreset>
    ): SavedFilterPreset? {
        if (id.isNullOrBlank()) return null
        builtInViews.firstOrNull { it.id == id }?.let { return it.preset }
        return customPresets.firstOrNull { it.id == id }
    }
}

typealias BuiltInSavedView = SavedViewEngine.BuiltInSavedView
typealias PresetApplication = SavedViewEngine.PresetApplication

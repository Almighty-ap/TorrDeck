package io.github.almightymutsum1.torrdeck.core.engine

import io.github.almightymutsum1.torrdeck.core.model.BarChartSortField
import io.github.almightymutsum1.torrdeck.core.model.ServerConfig
import io.github.almightymutsum1.torrdeck.core.model.ServerTransferState
import io.github.almightymutsum1.torrdeck.core.model.ServerType
import io.github.almightymutsum1.torrdeck.core.model.SpeedSample
import io.github.almightymutsum1.torrdeck.core.model.StatusTabKey
import io.github.almightymutsum1.torrdeck.core.model.TorrentFilterState
import io.github.almightymutsum1.torrdeck.core.model.TorrentItem
import io.github.almightymutsum1.torrdeck.core.model.TorrentSortField
import io.github.almightymutsum1.torrdeck.core.model.compareStandardNatural
import java.time.Duration
import java.time.Instant
import kotlin.math.max
import kotlin.math.min

data class CrossSeedMatch(
    val torrent: TorrentItem,
    val matchReason: String
) {
    val id: String get() = torrent.id
}

data class SafeDeletePreviewMetrics(
    val crossSeedCount: Int = 0,
    val withFilesCount: Int = 0,
    val withFilesBytes: Long = 0,
    val torrentOnlyCount: Int = 0
)

data class SafeDeleteSplitResult(
    val withFiles: List<TorrentItem>,
    val torrentOnly: List<TorrentItem>
)

data class ServerDragLayoutSlot(
    val id: String,
    val minY: Double,
    val height: Double
) {
    val midY: Double get() = minY + height / 2.0
    val maxY: Double get() = minY + height
}

data class ServerDragReorderDecision(
    val targetID: String,
    val predictedMidY: Double,
    val updatedSlots: List<ServerDragLayoutSlot>
)

data class FacetCountItem(
    val key: String,
    val label: String,
    val count: Int,
    val totalSize: Long
) {
    val id: String get() = key
}

data class FilterSheetFacets(
    val issueMatchCount: Int = 0,
    val stateFacets: List<FacetCountItem> = emptyList(),
    val trackerFacets: List<FacetCountItem> = emptyList(),
    val categoryFacets: List<FacetCountItem> = emptyList(),
    val tagFacets: List<FacetCountItem> = emptyList(),
    val savePathFacets: List<FacetCountItem> = emptyList()
)

data class ChartBarBucket(
    val label: String,
    val count: Int,
    val totalSize: Long,
    val activeSpeed: Long
) {
    val id: String get() = label

    fun metricValue(forField: BarChartSortField): Double = when (forField) {
        BarChartSortField.TORRENT_COUNT -> count.toDouble()
        BarChartSortField.TOTAL_SIZE -> totalSize.toDouble() / (1024.0 * 1024.0 * 1024.0)
        BarChartSortField.ACTIVE_SPEED -> activeSpeed.toDouble() / (1024.0 * 1024.0)
    }
}

enum class FacetKind {
    STATUS,
    TRACKER,
    CATEGORY,
    TAG,
    SAVE_PATH
}

data class SpeedHistoryThresholds(
    val minInterval: Double,
    val maxGap: Double,
    val maxWindow: Double
)

/**
 * O(N) same-server cross-seed hash bucket index to avoid O(M * N) UI stalls.
 */
class CrossSeedIndex(pool: List<TorrentItem>) {
    private data class ContentKey(val serverID: String, val contentPath: String)
    private data class NameSizeKey(val serverID: String, val name: String, val totalSize: Long)
    private data class SaveNameKey(val serverID: String, val savePath: String, val name: String)

    private val byContent: Map<ContentKey, List<TorrentItem>>
    private val byNameSize: Map<NameSizeKey, List<TorrentItem>>
    private val bySaveName: Map<SaveNameKey, List<TorrentItem>>

    init {
        val contentMap = mutableMapOf<ContentKey, MutableList<TorrentItem>>()
        val nameSizeMap = mutableMapOf<NameSizeKey, MutableList<TorrentItem>>()
        val saveNameMap = mutableMapOf<SaveNameKey, MutableList<TorrentItem>>()

        for (candidate in pool) {
            if (candidate.contentPath.isNotEmpty()) {
                contentMap.getOrPut(ContentKey(candidate.serverID, candidate.contentPath)) { mutableListOf() }
                    .add(candidate)
            }
            if (candidate.name.isNotEmpty() && candidate.totalSize > 0L) {
                nameSizeMap.getOrPut(NameSizeKey(candidate.serverID, candidate.name, candidate.totalSize)) { mutableListOf() }
                    .add(candidate)
            }
            if (candidate.savePath.isNotEmpty() && candidate.name.isNotEmpty()) {
                saveNameMap.getOrPut(SaveNameKey(candidate.serverID, candidate.savePath, candidate.name)) { mutableListOf() }
                    .add(candidate)
            }
        }

        byContent = contentMap
        byNameSize = nameSizeMap
        bySaveName = saveNameMap
    }

    fun findCrossSeeds(targets: List<TorrentItem>): List<CrossSeedMatch> {
        if (targets.isEmpty()) return emptyList()
        val targetIds = targets.mapTo(mutableSetOf()) { it.id }
        val seenIds = mutableSetOf<String>()
        val matches = mutableListOf<CrossSeedMatch>()

        for (target in targets) {
            if (target.contentPath.isNotEmpty()) {
                val bucket = byContent[ContentKey(target.serverID, target.contentPath)]
                if (bucket != null) {
                    for (candidate in bucket) {
                        if (candidate.id !in targetIds && seenIds.add(candidate.id)) {
                            matches.add(CrossSeedMatch(torrent = candidate, matchReason = "相同内容路径"))
                        }
                    }
                }
            }
            if (target.name.isNotEmpty() && target.totalSize > 0L) {
                val bucket = byNameSize[NameSizeKey(target.serverID, target.name, target.totalSize)]
                if (bucket != null) {
                    for (candidate in bucket) {
                        if (candidate.id !in targetIds && seenIds.add(candidate.id)) {
                            matches.add(CrossSeedMatch(torrent = candidate, matchReason = "相同名称与体积"))
                        }
                    }
                }
            }
            if (target.savePath.isNotEmpty() && target.name.isNotEmpty()) {
                val bucket = bySaveName[SaveNameKey(target.serverID, target.savePath, target.name)]
                if (bucket != null) {
                    for (candidate in bucket) {
                        if (candidate.id !in targetIds && seenIds.add(candidate.id)) {
                            matches.add(CrossSeedMatch(torrent = candidate, matchReason = "相同名称与体积"))
                        }
                    }
                }
            }
        }
        return matches
    }

    fun hasRemainingCrossSeed(target: TorrentItem, excludingIDs: Set<String>): Boolean {
        if (target.contentPath.isNotEmpty()) {
            val bucket = byContent[ContentKey(target.serverID, target.contentPath)]
            if (bucket != null && bucket.any { it.id != target.id && it.id !in excludingIDs }) {
                return true
            }
        }
        if (target.name.isNotEmpty() && target.totalSize > 0L) {
            val bucket = byNameSize[NameSizeKey(target.serverID, target.name, target.totalSize)]
            if (bucket != null && bucket.any { it.id != target.id && it.id !in excludingIDs }) {
                return true
            }
        }
        if (target.savePath.isNotEmpty() && target.name.isNotEmpty()) {
            val bucket = bySaveName[SaveNameKey(target.serverID, target.savePath, target.name)]
            if (bucket != null && bucket.any { it.id != target.id && it.id !in excludingIDs }) {
                return true
            }
        }
        return false
    }

    fun buildCandidatePeerMap(candidates: List<TorrentItem>): Map<String, List<TorrentItem>> {
        if (candidates.isEmpty()) return emptyMap()
        val result = HashMap<String, List<TorrentItem>>(candidates.size)

        for (target in candidates) {
            val seen = mutableSetOf<String>()
            val peers = mutableListOf<TorrentItem>()

            if (target.contentPath.isNotEmpty()) {
                val bucket = byContent[ContentKey(target.serverID, target.contentPath)]
                if (bucket != null) {
                    for (c in bucket) {
                        if (c.id != target.id && seen.add(c.id)) peers.add(c)
                    }
                }
            }
            if (target.name.isNotEmpty() && target.totalSize > 0L) {
                val bucket = byNameSize[NameSizeKey(target.serverID, target.name, target.totalSize)]
                if (bucket != null) {
                    for (c in bucket) {
                        if (c.id != target.id && seen.add(c.id)) peers.add(c)
                    }
                }
            }
            if (target.savePath.isNotEmpty() && target.name.isNotEmpty()) {
                val bucket = bySaveName[SaveNameKey(target.serverID, target.savePath, target.name)]
                if (bucket != null) {
                    for (c in bucket) {
                        if (c.id != target.id && seen.add(c.id)) peers.add(c)
                    }
                }
            }

            if (peers.isNotEmpty()) {
                result[target.id] = peers
            }
        }
        return result
    }

    fun batchSafeDeleteSplit(
        selected: List<TorrentItem>,
        deleteCrossSeed: Boolean,
        deleteDataIfNotCrossSeed: Boolean
    ): SafeDeleteSplitResult {
        if (selected.isEmpty()) return SafeDeleteSplitResult(emptyList(), emptyList())
        if (deleteCrossSeed) {
            val cross = findCrossSeeds(selected).map { it.torrent }
            val combined = selected.toMutableList()
            val existingIds = selected.mapTo(mutableSetOf()) { it.id }
            for (c in cross) {
                if (c.id !in existingIds) {
                    combined.add(c)
                    existingIds.add(c.id)
                }
            }
            return SafeDeleteSplitResult(withFiles = combined, torrentOnly = emptyList())
        }
        if (!deleteDataIfNotCrossSeed) {
            return SafeDeleteSplitResult(withFiles = emptyList(), torrentOnly = selected)
        }
        val withFiles = mutableListOf<TorrentItem>()
        val torrentOnly = mutableListOf<TorrentItem>()
        val selectedIds = selected.mapTo(mutableSetOf()) { it.id }
        for (item in selected) {
            if (hasRemainingCrossSeed(item, excludingIDs = selectedIds)) {
                torrentOnly.add(item)
            } else {
                withFiles.add(item)
            }
        }
        return SafeDeleteSplitResult(withFiles = withFiles, torrentOnly = torrentOnly)
    }
}

object TorrentEngine {
    fun findCrossSeeds(targets: List<TorrentItem>, pool: List<TorrentItem>): List<CrossSeedMatch> {
        if (targets.isEmpty() || pool.isEmpty()) return emptyList()
        return CrossSeedIndex(pool).findCrossSeeds(targets)
    }

    fun computeSafeDeletePreview(
        candidates: List<TorrentItem>,
        selectedIDs: Set<String>,
        peerMap: Map<String, List<TorrentItem>>,
        deleteCrossSeed: Boolean,
        deleteFiles: Boolean
    ): SafeDeletePreviewMetrics {
        if (candidates.isEmpty() || selectedIDs.isEmpty()) {
            return SafeDeletePreviewMetrics()
        }

        var selectedCount = 0
        var selectedSize = 0L
        val externalPeerIDs = mutableSetOf<String>()
        var externalPeersSize = 0L
        var isolatedCount = 0
        var isolatedSize = 0L
        var protectedCount = 0

        for (item in candidates) {
            if (item.id !in selectedIDs) continue
            selectedCount += 1
            selectedSize += max(0L, item.size)

            var hasExternalPeer = false
            val peers = peerMap[item.id]
            if (peers != null) {
                for (peer in peers) {
                    if (peer.id in selectedIDs) continue
                    hasExternalPeer = true
                    if (externalPeerIDs.add(peer.id)) {
                        externalPeersSize += max(0L, peer.size)
                    }
                }
            }
            if (hasExternalPeer) {
                protectedCount += 1
            } else {
                isolatedCount += 1
                isolatedSize += max(0L, item.size)
            }
        }

        if (deleteCrossSeed) {
            return SafeDeletePreviewMetrics(
                crossSeedCount = externalPeerIDs.size,
                withFilesCount = selectedCount + externalPeerIDs.size,
                withFilesBytes = selectedSize + externalPeersSize,
                torrentOnlyCount = 0
            )
        }

        if (!deleteFiles) {
            return SafeDeletePreviewMetrics(
                crossSeedCount = externalPeerIDs.size,
                withFilesCount = 0,
                withFilesBytes = 0L,
                torrentOnlyCount = selectedCount
            )
        }

        return SafeDeletePreviewMetrics(
            crossSeedCount = externalPeerIDs.size,
            withFilesCount = isolatedCount,
            withFilesBytes = isolatedSize,
            torrentOnlyCount = protectedCount
        )
    }

    fun filter(
        torrents: List<TorrentItem>,
        searchText: String,
        statusTab: StatusTabKey,
        filterState: TorrentFilterState,
        diagnosedIssueIDs: Set<String> = emptySet(),
        hrIndex: HRGuardEngine.HRRuleIndex = HRGuardEngine.HRRuleIndex.EMPTY,
        nowEpochSeconds: Long = System.currentTimeMillis() / 1000L,
        isTransmission: Boolean? = null
    ): List<TorrentItem> {
        if (torrents.isEmpty()) return emptyList()
        val query = searchText.trim().lowercase()
        val hasQuery = query.isNotEmpty()
        val onlyIssues = filterState.onlyTrackerIssues
        val selectedStates = filterState.selectedStates
        val hasStates = selectedStates.isNotEmpty()
        val selectedTrackers = filterState.selectedTrackers
        val hasTrackers = selectedTrackers.isNotEmpty()
        val selectedCategories = filterState.selectedCategories
        val hasCategories = selectedCategories.isNotEmpty()
        val selectedTags = filterState.selectedTags
        val hasTags = selectedTags.isNotEmpty()
        val hasUntaggedFilter = hasTags && "无标签" in selectedTags
        val selectedSavePaths = filterState.selectedSavePaths
        val hasSavePaths = selectedSavePaths.isNotEmpty()
        val hasMinSize = filterState.minSizeMB > 0.0
        val minSizeBytes = if (hasMinSize) filterState.minSizeMB * (1024.0 * 1024.0) else 0.0
        val hasMaxSize = filterState.maxSizeMB > 0.0
        val maxSizeBytes = if (hasMaxSize) filterState.maxSizeMB * (1024.0 * 1024.0) else 0.0
        val numeric = filterState.numeric
        val hasNumeric = !numeric.isEmpty

        // Fast path: no filters active at all
        if (statusTab == StatusTabKey.ALL &&
            !onlyIssues &&
            !hasQuery &&
            !hasStates &&
            !hasTrackers &&
            !hasCategories &&
            !hasTags &&
            !hasSavePaths &&
            !hasMinSize &&
            !hasMaxSize &&
            !hasNumeric
        ) {
            return torrents
        }

        val out = ArrayList<TorrentItem>(min(torrents.size, 64))
        for (torrent in torrents) {
            if (!statusTab.matches(torrent)) continue

            if (onlyIssues) {
                if (torrent.id !in diagnosedIssueIDs && !TrackerDiagnosticsEngine.isSuspectedAnomaly(torrent)) {
                    continue
                }
            }

            if (hasQuery && !torrent.searchKeyLower.contains(query)) {
                continue
            }

            if (hasStates && torrent.state !in selectedStates) {
                continue
            }
            if (hasTrackers && torrent.trackerDomain !in selectedTrackers) {
                continue
            }
            if (hasCategories) {
                val catKey = torrent.category.ifEmpty { "未分类" }
                if (catKey !in selectedCategories) continue
            }
            if (hasTags) {
                if (hasUntaggedFilter && torrent.tags.isEmpty()) {
                    // matched untagged
                } else {
                    var matchedTag = false
                    for (tag in torrent.tags) {
                        if (tag in selectedTags) {
                            matchedTag = true
                            break
                        }
                    }
                    if (!matchedTag) continue
                }
            }
            if (hasSavePaths && torrent.savePath !in selectedSavePaths) {
                continue
            }

            if (hasMinSize && torrent.size.toDouble() < minSizeBytes) {
                continue
            }
            if (hasMaxSize && torrent.size.toDouble() > maxSizeBytes) {
                continue
            }
            if (hasNumeric) {
                val torrentIsTr = isTransmission ?: (torrent.serverType == ServerType.TRANSMISSION)
                if (!SavedViewEngine.matchesNumericCriteria(
                        torrent = torrent,
                        criteria = numeric,
                        hrIndex = hrIndex,
                        nowEpochSeconds = nowEpochSeconds,
                        isTransmission = torrentIsTr
                    )
                ) {
                    continue
                }
            }
            out.add(torrent)
        }
        return out
    }

    fun sort(torrents: List<TorrentItem>, field: TorrentSortField, descending: Boolean): List<TorrentItem> {
        if (torrents.size <= 1) return torrents
        val comparator = Comparator<TorrentItem> { a, b ->
            val cmp = when (field) {
                TorrentSortField.ADDED_ON -> a.addedOn.compareTo(b.addedOn)
                TorrentSortField.NAME -> compareStandardNatural(a.name, b.name)
                TorrentSortField.SIZE -> a.size.compareTo(b.size)
                TorrentSortField.DL_SPEED -> a.dlSpeed.compareTo(b.dlSpeed)
                TorrentSortField.UP_SPEED -> a.upSpeed.compareTo(b.upSpeed)
                TorrentSortField.PROGRESS -> a.progress.compareTo(b.progress)
                TorrentSortField.RATIO -> a.ratio.compareTo(b.ratio)
                TorrentSortField.ETA -> a.eta.compareTo(b.eta)
                TorrentSortField.STATE -> a.state.displayName.compareTo(b.state.displayName)
                TorrentSortField.CATEGORY -> compareStandardNatural(a.category, b.category)
                TorrentSortField.NUM_SEEDS -> a.numSeeds.compareTo(b.numSeeds)
                TorrentSortField.NUM_LEECHS -> a.numLeechs.compareTo(b.numLeechs)
                TorrentSortField.UPLOADED -> a.uploaded.compareTo(b.uploaded)
                TorrentSortField.DOWNLOADED -> a.downloaded.compareTo(b.downloaded)
                TorrentSortField.LAST_ACTIVITY -> a.lastActivity.compareTo(b.lastActivity)
            }
            if (descending) -cmp else cmp
        }
        return torrents.sortedWith(comparator)
    }

    private class FacetAccumulator(val key: String, val label: String) {
        var count: Int = 0
        var totalSize: Long = 0L

        fun add(size: Long) {
            count += 1
            totalSize += size
        }

        fun toItem(): FacetCountItem = FacetCountItem(key, label, count, totalSize)
    }

    /**
     * Single-pass computation of all 5 filter-sheet facets plus tracker-issue match count.
     * Avoids 5x `facetPool()` rescans and 5x `groupBy` intermediate list allocations.
     */
    fun computeFilterFacets(
        torrents: List<TorrentItem>,
        filterState: TorrentFilterState,
        crossCalculation: Boolean,
        diagnosedIssueIDs: Set<String> = emptySet(),
        hrIndex: HRGuardEngine.HRRuleIndex = HRGuardEngine.HRRuleIndex.EMPTY,
        nowEpochSeconds: Long = System.currentTimeMillis() / 1000L,
        isTransmission: Boolean? = null
    ): FilterSheetFacets {
        if (torrents.isEmpty()) return FilterSheetFacets()

        val stateMap = LinkedHashMap<String, FacetAccumulator>(16)
        val trackerMap = LinkedHashMap<String, FacetAccumulator>(32)
        val categoryMap = LinkedHashMap<String, FacetAccumulator>(16)
        val tagMap = LinkedHashMap<String, FacetAccumulator>(32)
        val savePathMap = LinkedHashMap<String, FacetAccumulator>(16)

        val onlyIssues = filterState.onlyTrackerIssues
        val selectedStates = filterState.selectedStates
        val hasStates = selectedStates.isNotEmpty()
        val selectedTrackers = filterState.selectedTrackers
        val hasTrackers = selectedTrackers.isNotEmpty()
        val selectedCategories = filterState.selectedCategories
        val hasCategories = selectedCategories.isNotEmpty()
        val selectedTags = filterState.selectedTags
        val hasTags = selectedTags.isNotEmpty()
        val hasUntaggedFilter = hasTags && "无标签" in selectedTags
        val selectedSavePaths = filterState.selectedSavePaths
        val hasSavePaths = selectedSavePaths.isNotEmpty()
        val hasMinSize = filterState.minSizeMB > 0.0
        val minSizeBytes = if (hasMinSize) filterState.minSizeMB * (1024.0 * 1024.0) else 0.0
        val hasMaxSize = filterState.maxSizeMB > 0.0
        val maxSizeBytes = if (hasMaxSize) filterState.maxSizeMB * (1024.0 * 1024.0) else 0.0
        val numeric = filterState.numeric
        val hasNumeric = !numeric.isEmpty

        var issueMatchCount = 0

        for (t in torrents) {
            val isIssue = t.id in diagnosedIssueIDs || TrackerDiagnosticsEngine.isSuspectedAnomaly(t)
            if (isIssue) issueMatchCount += 1

            val includeStatus: Boolean
            val includeTracker: Boolean
            val includeCategory: Boolean
            val includeTag: Boolean
            val includeSavePath: Boolean

            if (!crossCalculation) {
                includeStatus = true
                includeTracker = true
                includeCategory = true
                includeTag = true
                includeSavePath = true
            } else {
                if (onlyIssues && !isIssue) continue
                if (hasMinSize && t.size.toDouble() < minSizeBytes) continue
                if (hasMaxSize && t.size.toDouble() > maxSizeBytes) continue
                if (hasNumeric) {
                    val torrentIsTr = isTransmission ?: (t.serverType == ServerType.TRANSMISSION)
                    if (!SavedViewEngine.matchesNumericCriteria(
                            torrent = t,
                            criteria = numeric,
                            hrIndex = hrIndex,
                            nowEpochSeconds = nowEpochSeconds,
                            isTransmission = torrentIsTr
                        )
                    ) {
                        continue
                    }
                }

                val okState = !hasStates || t.state in selectedStates
                val okTracker = !hasTrackers || t.trackerDomain in selectedTrackers
                val okCategory = !hasCategories || t.category.ifEmpty { "未分类" } in selectedCategories
                val okTag = !hasTags || (hasUntaggedFilter && t.tags.isEmpty()) || t.tags.any { it in selectedTags }
                val okSavePath = !hasSavePaths || t.savePath in selectedSavePaths

                includeStatus = okTracker && okCategory && okTag && okSavePath
                includeTracker = okState && okCategory && okTag && okSavePath
                includeCategory = okState && okTracker && okTag && okSavePath
                includeTag = okState && okTracker && okCategory && okSavePath
                includeSavePath = okState && okTracker && okCategory && okTag
            }

            if (includeStatus) {
                val st = t.state
                stateMap.getOrPut(st.rawValue) { FacetAccumulator(st.rawValue, st.displayName) }.add(t.size)
            }
            if (includeTracker) {
                val domain = t.trackerDomain
                trackerMap.getOrPut(domain) { FacetAccumulator(domain, domain) }.add(t.size)
            }
            if (includeCategory) {
                val cat = t.category.ifEmpty { "未分类" }
                categoryMap.getOrPut(cat) { FacetAccumulator(cat, cat) }.add(t.size)
            }
            if (includeTag) {
                if (t.tags.isEmpty()) {
                    tagMap.getOrPut("无标签") { FacetAccumulator("无标签", "无标签") }.add(t.size)
                } else {
                    for (tag in t.tags) {
                        tagMap.getOrPut(tag) { FacetAccumulator(tag, tag) }.add(t.size)
                    }
                }
            }
            if (includeSavePath && t.savePath.isNotEmpty()) {
                val path = t.savePath
                savePathMap.getOrPut(path) { FacetAccumulator(path, path) }.add(t.size)
            }
        }

        fun finalizeFacets(map: Map<String, FacetAccumulator>): List<FacetCountItem> {
            if (map.isEmpty()) return emptyList()
            val list = ArrayList<FacetCountItem>(map.size)
            for (acc in map.values) {
                list.add(acc.toItem())
            }
            list.sortByDescending { it.count }
            return list
        }

        return FilterSheetFacets(
            issueMatchCount = issueMatchCount,
            stateFacets = finalizeFacets(stateMap),
            trackerFacets = finalizeFacets(trackerMap),
            categoryFacets = finalizeFacets(categoryMap),
            tagFacets = finalizeFacets(tagMap),
            savePathFacets = finalizeFacets(savePathMap)
        )
    }

    fun facetPool(
        allTorrents: List<TorrentItem>,
        excluding: FacetKind,
        filterState: TorrentFilterState,
        crossCalculation: Boolean,
        diagnosedIssueIDs: Set<String> = emptySet(),
        hrIndex: HRGuardEngine.HRRuleIndex = HRGuardEngine.HRRuleIndex.EMPTY,
        nowEpochSeconds: Long = System.currentTimeMillis() / 1000L,
        isTransmission: Boolean? = null
    ): List<TorrentItem> {
        if (!crossCalculation) return allTorrents
        val partial = when (excluding) {
            FacetKind.STATUS -> filterState.copy(selectedStates = emptySet())
            FacetKind.TRACKER -> filterState.copy(selectedTrackers = emptySet())
            FacetKind.CATEGORY -> filterState.copy(selectedCategories = emptySet())
            FacetKind.TAG -> filterState.copy(selectedTags = emptySet())
            FacetKind.SAVE_PATH -> filterState.copy(selectedSavePaths = emptySet())
        }
        return filter(
            torrents = allTorrents,
            searchText = "",
            statusTab = StatusTabKey.ALL,
            filterState = partial,
            diagnosedIssueIDs = diagnosedIssueIDs,
            hrIndex = hrIndex,
            nowEpochSeconds = nowEpochSeconds,
            isTransmission = isTransmission
        )
    }

    fun computeChartBuckets(
        torrents: List<TorrentItem>,
        byTrackers: Boolean,
        sortField: BarChartSortField,
        reverseOrder: Boolean,
        limit: Int = 8
    ): List<ChartBarBucket> {
        val groups = mutableMapOf<String, Triple<Int, Long, Long>>()
        for (t in torrents) {
            val key = if (byTrackers) t.trackerDomain else t.state.displayName
            val cur = groups[key] ?: Triple(0, 0L, 0L)
            groups[key] = Triple(
                cur.first + 1,
                cur.second + max(0L, t.size),
                cur.third + max(0L, t.dlSpeed + t.upSpeed)
            )
        }
        val buckets = groups.map { (key, v) ->
            ChartBarBucket(label = key, count = v.first, totalSize = v.second, activeSpeed = v.third)
        }.sortedWith { lhs, rhs ->
            val cmp = lhs.metricValue(sortField).compareTo(rhs.metricValue(sortField))
            if (reverseOrder) cmp else -cmp
        }
        return if (buckets.size > limit) buckets.take(limit) else buckets
    }

    fun batchSafeDeleteSplit(
        selected: List<TorrentItem>,
        allTorrents: List<TorrentItem>,
        deleteCrossSeed: Boolean,
        deleteDataIfNotCrossSeed: Boolean
    ): SafeDeleteSplitResult {
        if (selected.isEmpty()) return SafeDeleteSplitResult(emptyList(), emptyList())
        if (!deleteCrossSeed && !deleteDataIfNotCrossSeed) {
            return SafeDeleteSplitResult(withFiles = emptyList(), torrentOnly = selected)
        }
        return CrossSeedIndex(allTorrents).batchSafeDeleteSplit(
            selected = selected,
            deleteCrossSeed = deleteCrossSeed,
            deleteDataIfNotCrossSeed = deleteDataIfNotCrossSeed
        )
    }

    fun aggregateTransferStates(states: List<ServerTransferState>): ServerTransferState {
        var dlInfoSpeed = 0L
        var upInfoSpeed = 0L
        var dlInfoData = 0L
        var upInfoData = 0L
        var alltimeDl = 0L
        var alltimeUl = 0L
        var freeSpaceOnDisk = 0L
        var dlRateLimit = 0L
        var upRateLimit = 0L
        var useAltSpeedLimits = false

        for (st in states) {
            dlInfoSpeed += st.dlInfoSpeed
            upInfoSpeed += st.upInfoSpeed
            dlInfoData += st.dlInfoData
            upInfoData += st.upInfoData
            alltimeDl += st.alltimeDl
            alltimeUl += st.alltimeUl
            freeSpaceOnDisk += st.freeSpaceOnDisk
            dlRateLimit += st.dlRateLimit
            upRateLimit += st.upRateLimit
            if (st.useAltSpeedLimits) useAltSpeedLimits = true
        }
        return ServerTransferState(
            dlInfoSpeed = dlInfoSpeed,
            upInfoSpeed = upInfoSpeed,
            dlInfoData = dlInfoData,
            upInfoData = upInfoData,
            alltimeDl = alltimeDl,
            alltimeUl = alltimeUl,
            freeSpaceOnDisk = freeSpaceOnDisk,
            dlRateLimit = dlRateLimit,
            upRateLimit = upRateLimit,
            useAltSpeedLimits = useAltSpeedLimits
        )
    }

    fun reorderServers(
        servers: List<ServerConfig>,
        movingID: String,
        toTargetID: String
    ): List<ServerConfig> {
        if (movingID == toTargetID) return servers
        val fromIndex = servers.indexOfFirst { it.id == movingID }
        val toIndex = servers.indexOfFirst { it.id == toTargetID }
        if (fromIndex < 0 || toIndex < 0) return servers

        val updated = servers.toMutableList()
        val moved = updated.removeAt(fromIndex)
        updated.add(toIndex, moved)
        return updated.mapIndexed { idx, srv -> srv.copy(sortOrder = idx) }
    }

    fun evaluateServerDragReorder(
        orderedSlots: List<ServerDragLayoutSlot>,
        draggingID: String,
        desiredMidY: Double,
        spacing: Double = 12.0
    ): ServerDragReorderDecision? {
        if (orderedSlots.size <= 1) return null
        val fromIndex = orderedSlots.indexOfFirst { it.id == draggingID }
        if (fromIndex < 0) return null

        val current = orderedSlots[fromIndex]
        var targetIndex: Int? = null

        if (desiredMidY > current.midY && fromIndex + 1 < orderedSlots.size) {
            for (idx in (fromIndex + 1) until orderedSlots.size) {
                if (desiredMidY > orderedSlots[idx].midY) {
                    targetIndex = idx
                } else {
                    break
                }
            }
        } else if (desiredMidY < current.midY && fromIndex > 0) {
            for (idx in (fromIndex - 1) downTo 0) {
                if (desiredMidY < orderedSlots[idx].midY) {
                    targetIndex = idx
                } else {
                    break
                }
            }
        }

        val toIndex = targetIndex ?: return null
        if (toIndex == fromIndex) return null

        val targetSlot = orderedSlots[toIndex]
        val reordered = orderedSlots.toMutableList()
        val moved = reordered.removeAt(fromIndex)
        reordered.add(toIndex, moved)

        var cursorY = orderedSlots[0].minY
        val updatedSlots = ArrayList<ServerDragLayoutSlot>(reordered.size)
        for ((idx, slot) in reordered.withIndex()) {
            updatedSlots.add(ServerDragLayoutSlot(id = slot.id, minY = cursorY, height = slot.height))
            if (idx + 1 < reordered.size) {
                cursorY += slot.height + spacing
            }
        }

        val predictedMidY = updatedSlots[toIndex].midY
        return ServerDragReorderDecision(
            targetID = targetSlot.id,
            predictedMidY = predictedMidY,
            updatedSlots = updatedSlots
        )
    }

    fun speedHistoryThresholds(
        pollingInterval: Double,
        maxSamples: Int
    ): SpeedHistoryThresholds {
        val interval = max(1.0, pollingInterval)
        val minInterval = max(0.8, min(1.5, interval * 0.4))
        val maxGap = max(90.0, interval * 15.0)
        val maxWindow = max(600.0, interval * max(1, maxSamples).toDouble() * 3.0)
        return SpeedHistoryThresholds(minInterval, maxGap, maxWindow)
    }

    fun pruneSpeedHistory(
        samples: List<SpeedSample>,
        now: Instant = Instant.now(),
        pollingInterval: Double = 3.0,
        maxSamples: Int = 60
    ): List<SpeedSample> {
        if (maxSamples <= 0 || samples.isEmpty()) return emptyList()
        val thresholds = speedHistoryThresholds(pollingInterval, maxSamples)
        val minTimestamp = now.minusMillis((thresholds.maxWindow * 1000.0).toLong())
        val maxTimestamp = now.plusMillis(5000L)

        val sorted = samples
            .filter { !it.timestamp.isBefore(minTimestamp) && !it.timestamp.isAfter(maxTimestamp) }
            .sortedBy { it.timestamp }
            .map {
                SpeedSample(
                    id = it.id,
                    timestamp = it.timestamp,
                    downloadSpeed = max(0L, it.downloadSpeed),
                    uploadSpeed = max(0L, it.uploadSpeed)
                )
            }

        val latest = sorted.lastOrNull() ?: return emptyList()
        if (elapsedSeconds(latest.timestamp, now) > thresholds.maxGap) {
            return emptyList()
        }

        var startIndex = 0
        if (sorted.size > 1) {
            for (idx in 1 until sorted.size) {
                if (elapsedSeconds(sorted[idx - 1].timestamp, sorted[idx].timestamp) > thresholds.maxGap) {
                    startIndex = idx
                }
            }
        }

        val compacted = ArrayList<SpeedSample>(sorted.size - startIndex)
        for (idx in startIndex until sorted.size) {
            val sample = sorted[idx]
            val last = compacted.lastOrNull()
            if (last != null && elapsedSeconds(last.timestamp, sample.timestamp) < thresholds.minInterval) {
                compacted[compacted.lastIndex] = SpeedSample(
                    id = last.id,
                    timestamp = sample.timestamp,
                    downloadSpeed = sample.downloadSpeed,
                    uploadSpeed = sample.uploadSpeed
                )
            } else {
                compacted.add(sample)
            }
        }

        return if (compacted.size > maxSamples) {
            compacted.takeLast(maxSamples)
        } else {
            compacted
        }
    }

    fun recordSpeedSample(
        sample: SpeedSample,
        history: List<SpeedSample>,
        pollingInterval: Double = 3.0,
        maxSamples: Int = 60
    ): List<SpeedSample> {
        if (maxSamples <= 0) return emptyList()
        val sanitized = SpeedSample(
            id = sample.id,
            timestamp = sample.timestamp,
            downloadSpeed = max(0L, sample.downloadSpeed),
            uploadSpeed = max(0L, sample.uploadSpeed)
        )
        val thresholds = speedHistoryThresholds(pollingInterval, maxSamples)
        val base = pruneSpeedHistory(
            samples = history,
            now = sanitized.timestamp,
            pollingInterval = pollingInterval,
            maxSamples = maxSamples
        ).toMutableList()

        val last = base.lastOrNull()
        if (last != null) {
            val delta = elapsedSeconds(last.timestamp, sanitized.timestamp)
            if (delta < 0.0) {
                return base
            }
            if (delta > thresholds.maxGap) {
                return listOf(sanitized)
            }
            if (delta < thresholds.minInterval) {
                base[base.lastIndex] = SpeedSample(
                    id = last.id,
                    timestamp = sanitized.timestamp,
                    downloadSpeed = sanitized.downloadSpeed,
                    uploadSpeed = sanitized.uploadSpeed
                )
                return base
            }
        }

        base.add(sanitized)
        return if (base.size > maxSamples) base.takeLast(maxSamples) else base
    }

    private fun elapsedSeconds(from: Instant, to: Instant): Double =
        Duration.between(from, to).toNanos().toDouble() / 1_000_000_000.0
}

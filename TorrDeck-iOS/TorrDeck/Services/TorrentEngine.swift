import Foundation

struct CrossSeedMatch: Identifiable, Hashable, Sendable {
    var id: String { torrent.id }
    let torrent: TorrentItem
    let matchReason: String
}

struct SafeDeletePreviewMetrics: Equatable, Sendable {
    var crossSeedCount: Int = 0
    var withFilesCount: Int = 0
    var withFilesBytes: Int64 = 0
    var torrentOnlyCount: Int = 0
}

struct ServerDragLayoutSlot: Equatable, Sendable {
    let id: UUID
    let minY: Double
    let height: Double

    var midY: Double { minY + height / 2 }
    var maxY: Double { minY + height }
}

struct ServerDragReorderDecision: Equatable, Sendable {
    let targetID: UUID
    let predictedMidY: Double
    let updatedSlots: [ServerDragLayoutSlot]
}

/// 预构建 O(N) 同服务器辅种哈希桶索引，消除大批量清理与筛选时的 O(M × N) 主线程卡顿
struct CrossSeedIndex: Sendable {
    private struct ContentKey: Hashable, Sendable {
        let serverID: UUID
        let contentPath: String
    }

    private struct NameSizeKey: Hashable, Sendable {
        let serverID: UUID
        let name: String
        let totalSize: Int64
    }

    private struct SaveNameKey: Hashable, Sendable {
        let serverID: UUID
        let savePath: String
        let name: String
    }

    private let byContent: [ContentKey: [TorrentItem]]
    private let byNameSize: [NameSizeKey: [TorrentItem]]
    private let bySaveName: [SaveNameKey: [TorrentItem]]

    init(pool: [TorrentItem]) {
        var contentMap: [ContentKey: [TorrentItem]] = [:]
        var nameSizeMap: [NameSizeKey: [TorrentItem]] = [:]
        var saveNameMap: [SaveNameKey: [TorrentItem]] = [:]

        for candidate in pool {
            if !candidate.contentPath.isEmpty {
                contentMap[ContentKey(serverID: candidate.serverID, contentPath: candidate.contentPath), default: []].append(candidate)
            }
            if !candidate.name.isEmpty && candidate.totalSize > 0 {
                nameSizeMap[NameSizeKey(serverID: candidate.serverID, name: candidate.name, totalSize: candidate.totalSize), default: []].append(candidate)
            }
            if !candidate.savePath.isEmpty && !candidate.name.isEmpty {
                saveNameMap[SaveNameKey(serverID: candidate.serverID, savePath: candidate.savePath, name: candidate.name), default: []].append(candidate)
            }
        }

        self.byContent = contentMap
        self.byNameSize = nameSizeMap
        self.bySaveName = saveNameMap
    }

    func findCrossSeeds(for targets: [TorrentItem]) -> [CrossSeedMatch] {
        guard !targets.isEmpty else { return [] }
        let targetIds = Set(targets.map(\.id))
        var seenIds = Set<String>()
        var matches: [CrossSeedMatch] = []

        for target in targets {
            if !target.contentPath.isEmpty,
               let bucket = byContent[ContentKey(serverID: target.serverID, contentPath: target.contentPath)] {
                for candidate in bucket where !targetIds.contains(candidate.id) && seenIds.insert(candidate.id).inserted {
                    matches.append(CrossSeedMatch(torrent: candidate, matchReason: "相同内容路径"))
                }
            }
            if !target.name.isEmpty && target.totalSize > 0,
               let bucket = byNameSize[NameSizeKey(serverID: target.serverID, name: target.name, totalSize: target.totalSize)] {
                for candidate in bucket where !targetIds.contains(candidate.id) && seenIds.insert(candidate.id).inserted {
                    matches.append(CrossSeedMatch(torrent: candidate, matchReason: "相同名称与体积"))
                }
            }
            if !target.savePath.isEmpty && !target.name.isEmpty,
               let bucket = bySaveName[SaveNameKey(serverID: target.serverID, savePath: target.savePath, name: target.name)] {
                for candidate in bucket where !targetIds.contains(candidate.id) && seenIds.insert(candidate.id).inserted {
                    matches.append(CrossSeedMatch(torrent: candidate, matchReason: "相同名称与体积"))
                }
            }
        }
        return matches
    }

    func hasRemainingCrossSeed(for target: TorrentItem, excluding excludedIDs: Set<String>) -> Bool {
        if !target.contentPath.isEmpty,
           let bucket = byContent[ContentKey(serverID: target.serverID, contentPath: target.contentPath)],
           bucket.contains(where: { $0.id != target.id && !excludedIDs.contains($0.id) }) {
            return true
        }
        if !target.name.isEmpty && target.totalSize > 0,
           let bucket = byNameSize[NameSizeKey(serverID: target.serverID, name: target.name, totalSize: target.totalSize)],
           bucket.contains(where: { $0.id != target.id && !excludedIDs.contains($0.id) }) {
            return true
        }
        if !target.savePath.isEmpty && !target.name.isEmpty,
           let bucket = bySaveName[SaveNameKey(serverID: target.serverID, savePath: target.savePath, name: target.name)],
           bucket.contains(where: { $0.id != target.id && !excludedIDs.contains($0.id) }) {
            return true
        }
        return false
    }

    func buildCandidatePeerMap(for candidates: [TorrentItem]) -> [String: [TorrentItem]] {
        guard !candidates.isEmpty else { return [:] }
        var result: [String: [TorrentItem]] = [:]
        result.reserveCapacity(candidates.count)

        for target in candidates {
            var seen = Set<String>()
            var peers: [TorrentItem] = []

            if !target.contentPath.isEmpty,
               let bucket = byContent[ContentKey(serverID: target.serverID, contentPath: target.contentPath)] {
                for c in bucket where c.id != target.id && seen.insert(c.id).inserted {
                    peers.append(c)
                }
            }
            if !target.name.isEmpty && target.totalSize > 0,
               let bucket = byNameSize[NameSizeKey(serverID: target.serverID, name: target.name, totalSize: target.totalSize)] {
                for c in bucket where c.id != target.id && seen.insert(c.id).inserted {
                    peers.append(c)
                }
            }
            if !target.savePath.isEmpty && !target.name.isEmpty,
               let bucket = bySaveName[SaveNameKey(serverID: target.serverID, savePath: target.savePath, name: target.name)] {
                for c in bucket where c.id != target.id && seen.insert(c.id).inserted {
                    peers.append(c)
                }
            }

            if !peers.isEmpty {
                result[target.id] = peers
            }
        }
        return result
    }

    func batchSafeDeleteSplit(
        selected: [TorrentItem],
        deleteCrossSeed: Bool,
        deleteDataIfNotCrossSeed: Bool
    ) -> (withFiles: [TorrentItem], torrentOnly: [TorrentItem]) {
        guard !selected.isEmpty else { return (withFiles: [], torrentOnly: []) }
        if deleteCrossSeed {
            let cross = findCrossSeeds(for: selected).map(\.torrent)
            var combined = selected
            let existingIds = Set(selected.map(\.id))
            for c in cross where !existingIds.contains(c.id) {
                combined.append(c)
            }
            return (withFiles: combined, torrentOnly: [])
        }
        if !deleteDataIfNotCrossSeed {
            return (withFiles: [], torrentOnly: selected)
        }
        var withFiles: [TorrentItem] = []
        var torrentOnly: [TorrentItem] = []
        let selectedIds = Set(selected.map(\.id))
        for item in selected {
            if hasRemainingCrossSeed(for: item, excluding: selectedIds) {
                torrentOnly.append(item)
            } else {
                withFiles.append(item)
            }
        }
        return (withFiles: withFiles, torrentOnly: torrentOnly)
    }
}

struct FacetCountItem: Identifiable, Hashable, Sendable {
    var id: String { key }
    let key: String
    let label: String
    let count: Int
    let totalSize: Int64
}

struct ComputedFilterFacets: Equatable, Sendable {
    var issueMatchCount: Int = 0
    var statusFacets: [FacetCountItem] = []
    var trackerFacets: [FacetCountItem] = []
    var categoryFacets: [FacetCountItem] = []
    var tagFacets: [FacetCountItem] = []
    var savePathFacets: [FacetCountItem] = []
}

struct ChartBarBucket: Identifiable, Hashable, Sendable {
    var id: String { label }
    let label: String
    let count: Int
    let totalSize: Int64
    let activeSpeed: Int64

    func metricValue(for field: BarChartSortField) -> Double {
        switch field {
        case .torrentCount: Double(count)
        case .totalSize: Double(totalSize) / (1024 * 1024 * 1024)
        case .activeSpeed: Double(activeSpeed) / (1024 * 1024)
        }
    }
}

enum TorrentEngine {
    static func findCrossSeeds(for targets: [TorrentItem], within pool: [TorrentItem]) -> [CrossSeedMatch] {
        guard !targets.isEmpty, !pool.isEmpty else { return [] }
        return CrossSeedIndex(pool: pool).findCrossSeeds(for: targets)
    }

    static func computeSafeDeletePreview(
        candidates: [TorrentItem],
        selectedIDs: Set<String>,
        peerMap: [String: [TorrentItem]],
        deleteCrossSeed: Bool,
        deleteFiles: Bool
    ) -> SafeDeletePreviewMetrics {
        guard !candidates.isEmpty, !selectedIDs.isEmpty else {
            return SafeDeletePreviewMetrics()
        }

        var selectedCount = 0
        var selectedSize: Int64 = 0
        var externalPeerIDs = Set<String>()
        var externalPeersSize: Int64 = 0
        var isolatedCount = 0
        var isolatedSize: Int64 = 0
        var protectedCount = 0

        for item in candidates where selectedIDs.contains(item.id) {
            selectedCount += 1
            selectedSize += max(0, item.size)

            var hasExternalPeer = false
            if let peers = peerMap[item.id] {
                for peer in peers where !selectedIDs.contains(peer.id) {
                    hasExternalPeer = true
                    if externalPeerIDs.insert(peer.id).inserted {
                        externalPeersSize += max(0, peer.size)
                    }
                }
            }
            if hasExternalPeer {
                protectedCount += 1
            } else {
                isolatedCount += 1
                isolatedSize += max(0, item.size)
            }
        }

        if deleteCrossSeed {
            return SafeDeletePreviewMetrics(
                crossSeedCount: externalPeerIDs.count,
                withFilesCount: selectedCount + externalPeerIDs.count,
                withFilesBytes: selectedSize + externalPeersSize,
                torrentOnlyCount: 0
            )
        }

        if !deleteFiles {
            return SafeDeletePreviewMetrics(
                crossSeedCount: externalPeerIDs.count,
                withFilesCount: 0,
                withFilesBytes: 0,
                torrentOnlyCount: selectedCount
            )
        }

        return SafeDeletePreviewMetrics(
            crossSeedCount: externalPeerIDs.count,
            withFilesCount: isolatedCount,
            withFilesBytes: isolatedSize,
            torrentOnlyCount: protectedCount
        )
    }

    static func filter(
        _ torrents: [TorrentItem],
        searchText: String,
        statusTab: StatusTabKey,
        filterState: TorrentFilterState,
        diagnosedIssueIDs: Set<String> = [],
        hrIndex: HRGuardEngine.HRRuleIndex = .empty,
        nowEpochSeconds: Int64 = Int64(Date().timeIntervalSince1970),
        isTransmission: Bool = false
    ) -> [TorrentItem] {
        guard !torrents.isEmpty else { return [] }
        let query = searchText.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        let hasQuery = !query.isEmpty
        let onlyIssues = filterState.onlyTrackerIssues
        let selectedStates = filterState.selectedStates
        let hasStates = !selectedStates.isEmpty
        let selectedTrackers = filterState.selectedTrackers
        let hasTrackers = !selectedTrackers.isEmpty
        let selectedCategories = filterState.selectedCategories
        let hasCategories = !selectedCategories.isEmpty
        let selectedTags = filterState.selectedTags
        let hasTags = !selectedTags.isEmpty
        let hasUntaggedFilter = hasTags && selectedTags.contains("无标签")
        let selectedSavePaths = filterState.selectedSavePaths
        let hasSavePaths = !selectedSavePaths.isEmpty
        let hasMinSize = filterState.minSizeMB > 0
        let hasMaxSize = filterState.maxSizeMB > 0
        let hasNumeric = !filterState.numeric.isEmpty

        // Fast path: no status tab, no search query, and no active filters -> return original array CoW
        if statusTab == .all &&
            !onlyIssues &&
            !hasQuery &&
            !hasStates &&
            !hasTrackers &&
            !hasCategories &&
            !hasTags &&
            !hasSavePaths &&
            !hasMinSize &&
            !hasMaxSize &&
            !hasNumeric {
            return torrents
        }

        var result: [TorrentItem] = []
        result.reserveCapacity(min(torrents.count, 64))
        for torrent in torrents {
            if !statusTab.matches(torrent) { continue }

            if onlyIssues {
                if !diagnosedIssueIDs.contains(torrent.id) && !TrackerDiagnosticsEngine.isSuspectedAnomaly(torrent) {
                    continue
                }
            }

            if hasQuery && !torrent.searchKeyLower.contains(query) {
                continue
            }

            if hasStates && !selectedStates.contains(torrent.state) {
                continue
            }
            if hasTrackers && !selectedTrackers.contains(torrent.trackerDomain) {
                continue
            }
            if hasCategories {
                let catKey = torrent.category.isEmpty ? "未分类" : torrent.category
                if !selectedCategories.contains(catKey) { continue }
            }
            if hasTags {
                if hasUntaggedFilter && torrent.tags.isEmpty {
                    // matched untagged
                } else if !torrent.tags.contains(where: { selectedTags.contains($0) }) {
                    continue
                }
            }
            if hasSavePaths && !selectedSavePaths.contains(torrent.savePath) {
                continue
            }
            if hasMinSize || hasMaxSize {
                let sizeMB = Double(torrent.size) / (1024.0 * 1024.0)
                if hasMinSize && sizeMB < filterState.minSizeMB {
                    continue
                }
                if hasMaxSize && sizeMB > filterState.maxSizeMB {
                    continue
                }
            }
            if hasNumeric {
                let effectiveIsTransmission = isTransmission || torrent.serverType == .transmission
                if !SavedViewEngine.matchesNumericCriteria(
                    torrent: torrent,
                    criteria: filterState.numeric,
                    hrIndex: hrIndex,
                    nowEpochSeconds: nowEpochSeconds,
                    isTransmission: effectiveIsTransmission
                ) {
                    continue
                }
            }
            result.append(torrent)
        }
        return result
    }

    private static func compareComparable<T: Comparable>(_ lhs: T, _ rhs: T) -> ComparisonResult {
        if lhs < rhs { return .orderedAscending }
        if lhs > rhs { return .orderedDescending }
        return .orderedSame
    }

    private static func compareDoubles(_ lhs: Double, _ rhs: Double) -> ComparisonResult {
        if lhs.isNaN && rhs.isNaN { return .orderedSame }
        if lhs.isNaN { return .orderedAscending }
        if rhs.isNaN { return .orderedDescending }
        if lhs < rhs { return .orderedAscending }
        if lhs > rhs { return .orderedDescending }
        return .orderedSame
    }

    static func sort(_ torrents: [TorrentItem], by field: TorrentSortField, descending: Bool) -> [TorrentItem] {
        guard torrents.count > 1 else { return torrents }
        return torrents.sorted { a, b in
            let order: ComparisonResult = switch field {
            case .addedOn: compareComparable(a.addedOn, b.addedOn)
            case .name: TorrentItem.compareStandardNatural(a.name, b.name)
            case .size: compareComparable(a.size, b.size)
            case .dlSpeed: compareComparable(a.dlSpeed, b.dlSpeed)
            case .upSpeed: compareComparable(a.upSpeed, b.upSpeed)
            case .progress: compareDoubles(a.progress, b.progress)
            case .ratio: compareDoubles(a.ratio, b.ratio)
            case .eta: compareComparable(a.eta, b.eta)
            case .state: compareComparable(a.state.displayName, b.state.displayName)
            case .category: TorrentItem.compareStandardNatural(a.category, b.category)
            case .numSeeds: compareComparable(a.numSeeds, b.numSeeds)
            case .numLeechs: compareComparable(a.numLeechs, b.numLeechs)
            case .uploaded: compareComparable(a.uploaded, b.uploaded)
            case .downloaded: compareComparable(a.downloaded, b.downloaded)
            case .lastActivity: compareComparable(a.lastActivity, b.lastActivity)
            }
            if order != .orderedSame {
                return descending ? (order == .orderedDescending) : (order == .orderedAscending)
            }
            // Strict weak ordering deterministic tie-breaker
            return a.id < b.id
        }
    }

    private struct FacetAccumulator {
        let key: String
        let label: String
        var count: Int = 0
        var totalSize: Int64 = 0

        mutating func add(_ size: Int64) {
            count += 1
            totalSize += size
        }

        func toItem() -> FacetCountItem {
            FacetCountItem(key: key, label: label, count: count, totalSize: totalSize)
        }
    }

    /// Single-pass O(N) computation of all 5 filter-sheet facet dimensions plus tracker-issue match count.
    /// Produces exact parity with 5 separate `facetPool` + grouping passes while eliminating intermediate allocations.
    static func computeFilterFacets(
        allTorrents: [TorrentItem],
        filterState: TorrentFilterState,
        crossCalculation: Bool,
        diagnosedIssueIDs: Set<String> = [],
        hrIndex: HRGuardEngine.HRRuleIndex = .empty,
        nowEpochSeconds: Int64 = Int64(Date().timeIntervalSince1970),
        isTransmission: Bool = false
    ) -> ComputedFilterFacets {
        guard !allTorrents.isEmpty else { return ComputedFilterFacets() }

        var stateMap: [String: FacetAccumulator] = [:]
        stateMap.reserveCapacity(16)
        var trackerMap: [String: FacetAccumulator] = [:]
        trackerMap.reserveCapacity(32)
        var categoryMap: [String: FacetAccumulator] = [:]
        categoryMap.reserveCapacity(16)
        var tagMap: [String: FacetAccumulator] = [:]
        tagMap.reserveCapacity(32)
        var savePathMap: [String: FacetAccumulator] = [:]
        savePathMap.reserveCapacity(16)

        let onlyIssues = filterState.onlyTrackerIssues
        let selectedStates = filterState.selectedStates
        let hasStates = !selectedStates.isEmpty
        let selectedTrackers = filterState.selectedTrackers
        let hasTrackers = !selectedTrackers.isEmpty
        let selectedCategories = filterState.selectedCategories
        let hasCategories = !selectedCategories.isEmpty
        let selectedTags = filterState.selectedTags
        let hasTags = !selectedTags.isEmpty
        let hasUntaggedFilter = hasTags && selectedTags.contains("无标签")
        let selectedSavePaths = filterState.selectedSavePaths
        let hasSavePaths = !selectedSavePaths.isEmpty
        let hasMinSize = filterState.minSizeMB > 0
        let hasMaxSize = filterState.maxSizeMB > 0
        let hasNumeric = !filterState.numeric.isEmpty

        var issueMatchCount = 0

        for t in allTorrents {
            let isIssue = diagnosedIssueIDs.contains(t.id) || TrackerDiagnosticsEngine.isSuspectedAnomaly(t)
            if isIssue {
                issueMatchCount += 1
            }

            let includeStatus: Bool
            let includeTracker: Bool
            let includeCategory: Bool
            let includeTag: Bool
            let includeSavePath: Bool

            let catKey = t.category.isEmpty ? "未分类" : t.category

            if !crossCalculation {
                includeStatus = true
                includeTracker = true
                includeCategory = true
                includeTag = true
                includeSavePath = true
            } else {
                if onlyIssues && !isIssue { continue }
                if hasMinSize || hasMaxSize {
                    let sizeMB = Double(t.size) / (1024.0 * 1024.0)
                    if hasMinSize && sizeMB < filterState.minSizeMB { continue }
                    if hasMaxSize && sizeMB > filterState.maxSizeMB { continue }
                }
                if hasNumeric {
                    let effectiveIsTransmission = isTransmission || t.serverType == .transmission
                    if !SavedViewEngine.matchesNumericCriteria(
                        torrent: t,
                        criteria: filterState.numeric,
                        hrIndex: hrIndex,
                        nowEpochSeconds: nowEpochSeconds,
                        isTransmission: effectiveIsTransmission
                    ) {
                        continue
                    }
                }

                let okState = !hasStates || selectedStates.contains(t.state)
                let okTracker = !hasTrackers || selectedTrackers.contains(t.trackerDomain)
                let okCategory = !hasCategories || selectedCategories.contains(catKey)
                let okTag: Bool
                if !hasTags {
                    okTag = true
                } else if hasUntaggedFilter && t.tags.isEmpty {
                    okTag = true
                } else {
                    okTag = t.tags.contains { selectedTags.contains($0) }
                }
                let okSavePath = !hasSavePaths || selectedSavePaths.contains(t.savePath)

                includeStatus = okTracker && okCategory && okTag && okSavePath
                includeTracker = okState && okCategory && okTag && okSavePath
                includeCategory = okState && okTracker && okTag && okSavePath
                includeTag = okState && okTracker && okCategory && okSavePath
                includeSavePath = okState && okTracker && okCategory && okTag
            }

            if includeStatus {
                let rawKey = t.state.rawValue
                stateMap[rawKey, default: FacetAccumulator(key: rawKey, label: t.state.displayName)].add(t.size)
            }
            if includeTracker {
                let domain = t.trackerDomain
                trackerMap[domain, default: FacetAccumulator(key: domain, label: domain)].add(t.size)
            }
            if includeCategory {
                categoryMap[catKey, default: FacetAccumulator(key: catKey, label: catKey)].add(t.size)
            }
            if includeTag {
                if t.tags.isEmpty {
                    tagMap["无标签", default: FacetAccumulator(key: "无标签", label: "无标签")].add(t.size)
                } else {
                    for tag in t.tags {
                        tagMap[tag, default: FacetAccumulator(key: tag, label: tag)].add(t.size)
                    }
                }
            }
            if includeSavePath && !t.savePath.isEmpty {
                let path = t.savePath
                savePathMap[path, default: FacetAccumulator(key: path, label: path)].add(t.size)
            }
        }

        func finalize(_ map: [String: FacetAccumulator]) -> [FacetCountItem] {
            guard !map.isEmpty else { return [] }
            var items: [FacetCountItem] = []
            items.reserveCapacity(map.count)
            for acc in map.values {
                items.append(acc.toItem())
            }
            items.sort { lhs, rhs in
                if lhs.count != rhs.count { return lhs.count > rhs.count }
                return lhs.key < rhs.key
            }
            return items
        }

        return ComputedFilterFacets(
            issueMatchCount: issueMatchCount,
            statusFacets: finalize(stateMap),
            trackerFacets: finalize(trackerMap),
            categoryFacets: finalize(categoryMap),
            tagFacets: finalize(tagMap),
            savePathFacets: finalize(savePathMap)
        )
    }

    static func facetPool(
        allTorrents: [TorrentItem],
        excluding facet: FacetKind,
        filterState: TorrentFilterState,
        crossCalculation: Bool,
        diagnosedIssueIDs: Set<String> = [],
        hrIndex: HRGuardEngine.HRRuleIndex = .empty,
        nowEpochSeconds: Int64 = Int64(Date().timeIntervalSince1970),
        isTransmission: Bool = false
    ) -> [TorrentItem] {
        guard crossCalculation else { return allTorrents }
        var partial = filterState
        switch facet {
        case .status: partial.selectedStates.removeAll()
        case .tracker: partial.selectedTrackers.removeAll()
        case .category: partial.selectedCategories.removeAll()
        case .tag: partial.selectedTags.removeAll()
        case .savePath: partial.selectedSavePaths.removeAll()
        }
        return filter(
            allTorrents,
            searchText: "",
            statusTab: .all,
            filterState: partial,
            diagnosedIssueIDs: diagnosedIssueIDs,
            hrIndex: hrIndex,
            nowEpochSeconds: nowEpochSeconds,
            isTransmission: isTransmission
        )
    }

    enum FacetKind {
        case status, tracker, category, tag, savePath
    }

    static func computeChartBuckets(
        from torrents: [TorrentItem],
        byTrackers: Bool,
        sortField: BarChartSortField,
        reverseOrder: Bool,
        limit: Int = 8
    ) -> [ChartBarBucket] {
        var groups: [String: (count: Int, size: Int64, speed: Int64)] = [:]
        for t in torrents {
            let key = byTrackers ? t.trackerDomain : t.state.displayName
            var cur = groups[key] ?? (0, 0, 0)
            cur.count += 1
            cur.size += max(0, t.size)
            cur.speed += max(0, t.dlSpeed + t.upSpeed)
            groups[key] = cur
        }
        var buckets = groups.map { key, val in
            ChartBarBucket(label: key, count: val.count, totalSize: val.size, activeSpeed: val.speed)
        }
        buckets.sort { lhs, rhs in
            let order = compareDoubles(lhs.metricValue(for: sortField), rhs.metricValue(for: sortField))
            if order != .orderedSame {
                return reverseOrder ? (order == .orderedAscending) : (order == .orderedDescending)
            }
            return lhs.label < rhs.label
        }
        if buckets.count > limit {
            return Array(buckets.prefix(limit))
        }
        return buckets
    }

    static func batchSafeDeleteSplit(
        selected: [TorrentItem],
        allTorrents: [TorrentItem],
        deleteCrossSeed: Bool,
        deleteDataIfNotCrossSeed: Bool
    ) -> (withFiles: [TorrentItem], torrentOnly: [TorrentItem]) {
        guard !selected.isEmpty else { return (withFiles: [], torrentOnly: []) }
        if !deleteCrossSeed && !deleteDataIfNotCrossSeed {
            return (withFiles: [], torrentOnly: selected)
        }
        return CrossSeedIndex(pool: allTorrents).batchSafeDeleteSplit(
            selected: selected,
            deleteCrossSeed: deleteCrossSeed,
            deleteDataIfNotCrossSeed: deleteDataIfNotCrossSeed
        )
    }

    static func aggregateTransferStates(_ states: [ServerTransferState]) -> ServerTransferState {
        var total = ServerTransferState()
        for st in states {
            total.dlInfoSpeed += st.dlInfoSpeed
            total.upInfoSpeed += st.upInfoSpeed
            total.dlInfoData += st.dlInfoData
            total.upInfoData += st.upInfoData
            total.alltimeDl += st.alltimeDl
            total.alltimeUl += st.alltimeUl
            total.freeSpaceOnDisk += st.freeSpaceOnDisk
            total.dlRateLimit += st.dlRateLimit
            total.upRateLimit += st.upRateLimit
            if st.useAltSpeedLimits { total.useAltSpeedLimits = true }
        }
        return total
    }

    static func reorderServers(
        _ servers: [ServerConfig],
        movingID: UUID,
        toTargetID: UUID
    ) -> [ServerConfig] {
        guard movingID != toTargetID,
              let fromIndex = servers.firstIndex(where: { $0.id == movingID }),
              let toIndex = servers.firstIndex(where: { $0.id == toTargetID }) else {
            return servers
        }
        var updated = servers
        let moved = updated.remove(at: fromIndex)
        updated.insert(moved, at: toIndex)
        for idx in updated.indices {
            updated[idx].sortOrder = idx
        }
        return updated
    }

    static func evaluateServerDragReorder(
        orderedSlots: [ServerDragLayoutSlot],
        draggingID: UUID,
        desiredMidY: Double,
        spacing: Double = 12
    ) -> ServerDragReorderDecision? {
        guard orderedSlots.count > 1,
              let fromIndex = orderedSlots.firstIndex(where: { $0.id == draggingID }) else {
            return nil
        }

        let current = orderedSlots[fromIndex]
        var targetIndex: Int? = nil

        if desiredMidY > current.midY, fromIndex + 1 < orderedSlots.count {
            for idx in (fromIndex + 1)..<orderedSlots.count {
                if desiredMidY > orderedSlots[idx].midY {
                    targetIndex = idx
                } else {
                    break
                }
            }
        } else if desiredMidY < current.midY, fromIndex > 0 {
            for idx in stride(from: fromIndex - 1, through: 0, by: -1) {
                if desiredMidY < orderedSlots[idx].midY {
                    targetIndex = idx
                } else {
                    break
                }
            }
        }

        guard let toIndex = targetIndex, toIndex != fromIndex else { return nil }

        let targetSlot = orderedSlots[toIndex]
        var reordered = orderedSlots
        let moved = reordered.remove(at: fromIndex)
        reordered.insert(moved, at: toIndex)

        var cursorY = orderedSlots[0].minY
        var updatedSlots: [ServerDragLayoutSlot] = []
        updatedSlots.reserveCapacity(reordered.count)
        for (idx, slot) in reordered.enumerated() {
            updatedSlots.append(ServerDragLayoutSlot(id: slot.id, minY: cursorY, height: slot.height))
            if idx + 1 < reordered.count {
                cursorY += slot.height + spacing
            }
        }

        let predictedMidY = updatedSlots[toIndex].midY
        return ServerDragReorderDecision(
            targetID: targetSlot.id,
            predictedMidY: predictedMidY,
            updatedSlots: updatedSlots
        )
    }

    static func speedHistoryThresholds(
        pollingInterval: TimeInterval,
        maxSamples: Int
    ) -> (minInterval: TimeInterval, maxGap: TimeInterval, maxWindow: TimeInterval) {
        let interval = max(1.0, pollingInterval)
        let minInterval = max(0.8, min(1.5, interval * 0.4))
        let maxGap = max(90.0, interval * 15.0)
        let maxWindow = max(600.0, interval * Double(max(1, maxSamples)) * 3.0)
        return (minInterval, maxGap, maxWindow)
    }

    /// 清理历史速率采样：剔除过期或跨越长断档的旧会话片段，并合并过密重复点，保证时间轴单调递增。
    static func pruneSpeedHistory(
        _ samples: [SpeedSample],
        now: Date = Date(),
        pollingInterval: TimeInterval = 3.0,
        maxSamples: Int = 60
    ) -> [SpeedSample] {
        guard maxSamples > 0, !samples.isEmpty else { return [] }
        let thresholds = speedHistoryThresholds(pollingInterval: pollingInterval, maxSamples: maxSamples)
        let minTimestamp = now.addingTimeInterval(-thresholds.maxWindow)
        let maxTimestamp = now.addingTimeInterval(5.0)

        let sorted = samples
            .filter { $0.timestamp >= minTimestamp && $0.timestamp <= maxTimestamp }
            .sorted { $0.timestamp < $1.timestamp }
            .map {
                SpeedSample(
                    id: $0.id,
                    timestamp: $0.timestamp,
                    downloadSpeed: max(0, $0.downloadSpeed),
                    uploadSpeed: max(0, $0.uploadSpeed)
                )
            }

        guard let latest = sorted.last else { return [] }
        if now.timeIntervalSince(latest.timestamp) > thresholds.maxGap {
            return []
        }

        var startIndex = 0
        if sorted.count > 1 {
            for idx in 1..<sorted.count {
                if sorted[idx].timestamp.timeIntervalSince(sorted[idx - 1].timestamp) > thresholds.maxGap {
                    startIndex = idx
                }
            }
        }

        var compacted: [SpeedSample] = []
        compacted.reserveCapacity(sorted.count - startIndex)
        for sample in sorted[startIndex...] {
            if let last = compacted.last,
               sample.timestamp.timeIntervalSince(last.timestamp) < thresholds.minInterval {
                compacted[compacted.count - 1] = SpeedSample(
                    id: last.id,
                    timestamp: sample.timestamp,
                    downloadSpeed: sample.downloadSpeed,
                    uploadSpeed: sample.uploadSpeed
                )
            } else {
                compacted.append(sample)
            }
        }

        if compacted.count > maxSamples {
            return Array(compacted.suffix(maxSamples))
        }
        return compacted
    }

    /// 记录单次速率采样：合并并发导致的亚秒级重复点，并在长后台断档后开启新连续窗口。
    static func recordSpeedSample(
        _ sample: SpeedSample,
        into history: [SpeedSample],
        pollingInterval: TimeInterval = 3.0,
        maxSamples: Int = 60
    ) -> [SpeedSample] {
        guard maxSamples > 0 else { return [] }
        let sanitized = SpeedSample(
            id: sample.id,
            timestamp: sample.timestamp,
            downloadSpeed: max(0, sample.downloadSpeed),
            uploadSpeed: max(0, sample.uploadSpeed)
        )
        let thresholds = speedHistoryThresholds(pollingInterval: pollingInterval, maxSamples: maxSamples)
        var base = pruneSpeedHistory(
            history,
            now: sanitized.timestamp,
            pollingInterval: pollingInterval,
            maxSamples: maxSamples
        )

        if let last = base.last {
            let delta = sanitized.timestamp.timeIntervalSince(last.timestamp)
            if delta < 0 {
                return base
            }
            if delta > thresholds.maxGap {
                return [sanitized]
            }
            if delta < thresholds.minInterval {
                base[base.count - 1] = SpeedSample(
                    id: last.id,
                    timestamp: sanitized.timestamp,
                    downloadSpeed: sanitized.downloadSpeed,
                    uploadSpeed: sanitized.uploadSpeed
                )
                return base
            }
        }

        base.append(sanitized)
        if base.count > maxSamples {
            return Array(base.suffix(maxSamples))
        }
        return base
    }
}

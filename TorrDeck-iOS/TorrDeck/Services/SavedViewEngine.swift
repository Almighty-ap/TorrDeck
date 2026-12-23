import Foundation

/// 保存视图与数值/H&R 条件筛选引擎（无状态纯函数）
enum SavedViewEngine {
    struct BuiltInSavedView: Identifiable, Hashable, Sendable {
        let id: String
        let name: String
        let subtitle: String
        let preset: SavedFilterPreset
    }

    private static let fiftyGiBBytes: Int64 = 50 * 1024 * 1024 * 1024
    private static let secondsPerDay: Int64 = 86_400

    /// 5 组内置 PT 保种常用视图
    static let builtInViews: [BuiltInSavedView] = [
        BuiltInSavedView(
            id: "builtin_hr_risk",
            name: "未过 H&R",
            subtitle: "尚未满足站点 H&R 保种要求",
            preset: SavedFilterPreset(
                id: "builtin_hr_risk",
                name: "未过 H&R",
                hrFilterMode: .atRisk
            )
        ),
        BuiltInSavedView(
            id: "builtin_stale_30d",
            name: "30天零活跃",
            subtitle: "最近 30 天无上传与下载活动",
            preset: SavedFilterPreset(
                id: "builtin_stale_30d",
                name: "30天零活跃",
                sortField: TorrentSortField.lastActivity.rawValue,
                sortAscending: true,
                inactiveDaysMin: 30
            )
        ),
        BuiltInSavedView(
            id: "builtin_low_ratio",
            name: "分享率 < 1",
            subtitle: "当前分享率低于 1.0",
            preset: SavedFilterPreset(
                id: "builtin_low_ratio",
                name: "分享率 < 1",
                sortField: TorrentSortField.ratio.rawValue,
                sortAscending: true,
                maxRatio: 1.0
            )
        ),
        BuiltInSavedView(
            id: "builtin_large_50g",
            name: "大体积 ≥ 50G",
            subtitle: "种子总大小达到或超过 50 GiB",
            preset: SavedFilterPreset(
                id: "builtin_large_50g",
                name: "大体积 ≥ 50G",
                sortField: TorrentSortField.size.rawValue,
                sortAscending: false,
                minSizeBytes: fiftyGiBBytes
            )
        ),
        BuiltInSavedView(
            id: "builtin_rare_seeds",
            name: "稀缺保种 ≤ 3",
            subtitle: "全网做种人数不超过 3 人",
            preset: SavedFilterPreset(
                id: "builtin_rare_seeds",
                name: "稀缺保种 ≤ 3",
                sortField: TorrentSortField.numSeeds.rawValue,
                sortAscending: true,
                maxSeeders: 3
            )
        )
    ]

    /// 评估单个种子是否满足扩展数值条件（分享率区间、体积区间、零活跃天数、稀缺做种数、H&R 状态）。
    static func matchesNumericCriteria(
        torrent: TorrentItem,
        criteria: NumericFilterCriteria,
        hrIndex: HRGuardEngine.HRRuleIndex,
        nowEpochSeconds: Int64 = Int64(Date().timeIntervalSince1970),
        isTransmission: Bool = false
    ) -> Bool {
        if criteria.isEmpty {
            return true
        }

        let safeRatio = torrent.ratio.isFinite ? torrent.ratio : 0.0
        if let minRatio = criteria.minRatio, minRatio.isFinite, safeRatio < minRatio {
            return false
        }
        if let maxRatio = criteria.maxRatio, maxRatio.isFinite {
            if let minRatio = criteria.minRatio, minRatio.isFinite, minRatio == maxRatio {
                if safeRatio > maxRatio {
                    return false
                }
            } else if safeRatio >= maxRatio {
                return false
            }
        }

        if criteria.minSizeBytes != nil || criteria.maxSizeBytes != nil {
            let effectiveSize = torrent.totalSize > 0 ? torrent.totalSize : torrent.size
            if let minSizeBytes = criteria.minSizeBytes, minSizeBytes > 0, effectiveSize < minSizeBytes {
                return false
            }
            if let maxSizeBytes = criteria.maxSizeBytes, maxSizeBytes > 0, effectiveSize > maxSizeBytes {
                return false
            }
        }

        if let inactiveDaysMin = criteria.inactiveDaysMin, inactiveDaysMin > 0 {
            let referenceEpoch = torrent.lastActivity > 0 ? torrent.lastActivity : torrent.addedOn
            guard referenceEpoch > 0 else { return false }
            let thresholdSeconds = Int64(inactiveDaysMin) * secondsPerDay
            if nowEpochSeconds - referenceEpoch < thresholdSeconds {
                return false
            }
        }

        if let maxSeeders = criteria.maxSeeders, maxSeeders >= 0 {
            // Transmission 不提供可靠的全网做种人数统计，避免 numComplete == 0 产生大面积误匹配
            if isTransmission {
                return false
            }
            if torrent.numComplete < 0 || torrent.numComplete > maxSeeders {
                return false
            }
        }

        switch criteria.hrFilterMode {
        case .all:
            break
        case .atRisk:
            if HRGuardEngine.evaluate(torrent: torrent, index: hrIndex).state != .atRisk {
                return false
            }
        case .satisfied:
            if HRGuardEngine.evaluate(torrent: torrent, index: hrIndex).state != .satisfied {
                return false
            }
        }

        return true
    }

    /// 将保存视图预设转换为新的筛选状态，避免残留上一个视图的筛选条件。
    static func applyPreset(
        _ preset: SavedFilterPreset,
        current: TorrentFilterState = TorrentFilterState()
    ) -> TorrentFilterState {
        _ = current
        var next = TorrentFilterState()

        if let category = preset.category?.trimmingCharacters(in: .whitespacesAndNewlines), !category.isEmpty {
            next.selectedCategories = [category]
        }
        if let tag = preset.tag?.trimmingCharacters(in: .whitespacesAndNewlines), !tag.isEmpty {
            next.selectedTags = [tag]
        }
        if let trackerDomain = preset.trackerDomain?.trimmingCharacters(in: .whitespacesAndNewlines), !trackerDomain.isEmpty {
            next.selectedTrackers = [trackerDomain]
        }

        next.numeric = preset.toNumericCriteria()
        next.activePresetId = preset.id
        return next
    }

    /// 从当前筛选状态捕获为可持久化的保存视图预设。
    static func createPresetFromFilter(
        name: String,
        filter: TorrentFilterState,
        statusTab: StatusTabKey? = nil,
        sortField: TorrentSortField? = nil,
        sortAscending: Bool? = nil,
        id: String = UUID().uuidString
    ) -> SavedFilterPreset {
        let trimmedName = name.trimmingCharacters(in: .whitespacesAndNewlines)
        let resolvedName = trimmedName.isEmpty ? "自定义视图" : trimmedName
        let resolvedStatusKey: String? = if let statusTab, statusTab != .all {
            statusTab.rawValue
        } else {
            nil
        }

        let minSizeBytes: Int64? = filter.numeric.minSizeBytes
            ?? (filter.minSizeMB.isFinite && filter.minSizeMB > 0 ? Int64((filter.minSizeMB * 1024.0 * 1024.0).rounded()) : nil)
        let maxSizeBytes: Int64? = filter.numeric.maxSizeBytes
            ?? (filter.maxSizeMB.isFinite && filter.maxSizeMB > 0 ? Int64((filter.maxSizeMB * 1024.0 * 1024.0).rounded()) : nil)

        return SavedFilterPreset(
            id: id,
            name: resolvedName,
            statusKey: resolvedStatusKey,
            category: filter.selectedCategories.sorted().first,
            tag: filter.selectedTags.sorted().first,
            trackerDomain: filter.selectedTrackers.sorted().first,
            sortField: sortField?.rawValue,
            sortAscending: sortAscending,
            minRatio: filter.numeric.minRatio,
            maxRatio: filter.numeric.maxRatio,
            minSizeBytes: minSizeBytes,
            maxSizeBytes: maxSizeBytes,
            inactiveDaysMin: filter.numeric.inactiveDaysMin,
            maxSeeders: filter.numeric.maxSeeders,
            hrFilterMode: filter.numeric.hrFilterMode
        )
    }

    /// 解析预设对应的状态页签（若未指定或无效则返回 nil）。
    static func resolvedStatusTab(for preset: SavedFilterPreset) -> StatusTabKey? {
        guard let raw = preset.statusKey, !raw.isEmpty else { return nil }
        return StatusTabKey(rawValue: raw)
    }

    /// 解析预设对应的排序字段（若未指定或无效则返回 nil）。
    static func resolvedSortField(for preset: SavedFilterPreset) -> TorrentSortField? {
        guard let raw = preset.sortField, !raw.isEmpty else { return nil }
        return TorrentSortField(rawValue: raw)
    }
}

typealias BuiltInSavedView = SavedViewEngine.BuiltInSavedView

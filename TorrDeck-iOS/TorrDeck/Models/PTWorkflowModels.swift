import Foundation

struct NumericFilterCriteria: Codable, Hashable, Sendable {
    var minRatio: Double? = nil
    var maxRatio: Double? = nil
    var minSizeBytes: Int64? = nil
    var maxSizeBytes: Int64? = nil
    var inactiveDaysMin: Int? = nil
    var maxSeeders: Int? = nil

    init(
        minRatio: Double? = nil,
        maxRatio: Double? = nil,
        minSizeBytes: Int64? = nil,
        maxSizeBytes: Int64? = nil,
        inactiveDaysMin: Int? = nil,
        maxSeeders: Int? = nil
    ) {
        self.minRatio = minRatio
        self.maxRatio = maxRatio
        self.minSizeBytes = minSizeBytes
        self.maxSizeBytes = maxSizeBytes
        self.inactiveDaysMin = inactiveDaysMin
        self.maxSeeders = maxSeeders
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        minRatio = try c.decodeIfPresent(Double.self, forKey: .minRatio)
        maxRatio = try c.decodeIfPresent(Double.self, forKey: .maxRatio)
        minSizeBytes = try c.decodeIfPresent(Int64.self, forKey: .minSizeBytes)
        maxSizeBytes = try c.decodeIfPresent(Int64.self, forKey: .maxSizeBytes)
        inactiveDaysMin = try c.decodeIfPresent(Int.self, forKey: .inactiveDaysMin)
        maxSeeders = try c.decodeIfPresent(Int.self, forKey: .maxSeeders)
    }

    var activeCount: Int {
        var count = 0
        if minRatio != nil { count += 1 }
        if maxRatio != nil { count += 1 }
        if minSizeBytes != nil { count += 1 }
        if maxSizeBytes != nil { count += 1 }
        if inactiveDaysMin != nil { count += 1 }
        if maxSeeders != nil { count += 1 }
        return count
    }

    var isEmpty: Bool {
        activeCount == 0
    }
}

struct SavedFilterPreset: Codable, Hashable, Sendable, Identifiable {
    var id: String
    var name: String
    var statusKey: String? = nil
    var category: String? = nil
    var tag: String? = nil
    var trackerDomain: String? = nil
    var sortField: String? = nil
    var sortAscending: Bool? = nil
    var minRatio: Double? = nil
    var maxRatio: Double? = nil
    var minSizeBytes: Int64? = nil
    var maxSizeBytes: Int64? = nil
    var inactiveDaysMin: Int? = nil
    var maxSeeders: Int? = nil

    init(
        id: String = UUID().uuidString,
        name: String,
        statusKey: String? = nil,
        category: String? = nil,
        tag: String? = nil,
        trackerDomain: String? = nil,
        sortField: String? = nil,
        sortAscending: Bool? = nil,
        minRatio: Double? = nil,
        maxRatio: Double? = nil,
        minSizeBytes: Int64? = nil,
        maxSizeBytes: Int64? = nil,
        inactiveDaysMin: Int? = nil,
        maxSeeders: Int? = nil
    ) {
        self.id = id
        self.name = name
        self.statusKey = statusKey
        self.category = category
        self.tag = tag
        self.trackerDomain = trackerDomain
        self.sortField = sortField
        self.sortAscending = sortAscending
        self.minRatio = minRatio
        self.maxRatio = maxRatio
        self.minSizeBytes = minSizeBytes
        self.maxSizeBytes = maxSizeBytes
        self.inactiveDaysMin = inactiveDaysMin
        self.maxSeeders = maxSeeders
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decodeIfPresent(String.self, forKey: .id) ?? UUID().uuidString
        name = try c.decodeIfPresent(String.self, forKey: .name) ?? ""
        statusKey = try c.decodeIfPresent(String.self, forKey: .statusKey)
        category = try c.decodeIfPresent(String.self, forKey: .category)
        tag = try c.decodeIfPresent(String.self, forKey: .tag)
        trackerDomain = try c.decodeIfPresent(String.self, forKey: .trackerDomain)
        sortField = try c.decodeIfPresent(String.self, forKey: .sortField)
        sortAscending = try c.decodeIfPresent(Bool.self, forKey: .sortAscending)
        minRatio = try c.decodeIfPresent(Double.self, forKey: .minRatio)
        maxRatio = try c.decodeIfPresent(Double.self, forKey: .maxRatio)
        minSizeBytes = try c.decodeIfPresent(Int64.self, forKey: .minSizeBytes)
        maxSizeBytes = try c.decodeIfPresent(Int64.self, forKey: .maxSizeBytes)
        inactiveDaysMin = try c.decodeIfPresent(Int.self, forKey: .inactiveDaysMin)
        maxSeeders = try c.decodeIfPresent(Int.self, forKey: .maxSeeders)
    }

    func toNumericCriteria() -> NumericFilterCriteria {
        NumericFilterCriteria(
            minRatio: minRatio,
            maxRatio: maxRatio,
            minSizeBytes: minSizeBytes,
            maxSizeBytes: maxSizeBytes,
            inactiveDaysMin: inactiveDaysMin,
            maxSeeders: maxSeeders
        )
    }
}

struct SpeedLimitPreset: Codable, Hashable, Sendable, Identifiable {
    var id: String
    var name: String
    var downloadLimitBytes: Int64
    var uploadLimitBytes: Int64

    init(
        id: String = UUID().uuidString,
        name: String,
        downloadLimitBytes: Int64 = 0,
        uploadLimitBytes: Int64 = 0
    ) {
        self.id = id
        self.name = name
        self.downloadLimitBytes = downloadLimitBytes
        self.uploadLimitBytes = uploadLimitBytes
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decodeIfPresent(String.self, forKey: .id) ?? UUID().uuidString
        name = try c.decodeIfPresent(String.self, forKey: .name) ?? ""
        downloadLimitBytes = try c.decodeIfPresent(Int64.self, forKey: .downloadLimitBytes) ?? 0
        uploadLimitBytes = try c.decodeIfPresent(Int64.self, forKey: .uploadLimitBytes) ?? 0
    }

    static let defaultPresets: [SpeedLimitPreset] = [
        SpeedLimitPreset(
            id: "preset_unlimited",
            name: "不限速",
            downloadLimitBytes: 0,
            uploadLimitBytes: 0
        ),
        SpeedLimitPreset(
            id: "preset_anti_ban",
            name: "防封上传",
            downloadLimitBytes: 0,
            uploadLimitBytes: 1_572_864
        ),
        SpeedLimitPreset(
            id: "preset_daily_seed",
            name: "日常保种",
            downloadLimitBytes: 0,
            uploadLimitBytes: 3_145_728
        )
    ]

    static let builtInIDs: Set<String> = [
        "preset_unlimited",
        "preset_anti_ban",
        "preset_daily_seed"
    ]

    private static let legacyDefaultPresets: [SpeedLimitPreset] = [
        SpeedLimitPreset(
            id: "preset_unlimited",
            name: "不限速",
            downloadLimitBytes: 0,
            uploadLimitBytes: 0
        ),
        SpeedLimitPreset(
            id: "preset_light",
            name: "日常轻限",
            downloadLimitBytes: 10_485_760,
            uploadLimitBytes: 5_242_880
        ),
        SpeedLimitPreset(
            id: "preset_seed_cap",
            name: "保种控上",
            downloadLimitBytes: 0,
            uploadLimitBytes: 10_485_760
        ),
        SpeedLimitPreset(
            id: "preset_eco",
            name: "观影低占",
            downloadLimitBytes: 2_097_152,
            uploadLimitBytes: 1_048_576
        )
    ]

    /// 若持久化列表严格等于旧版默认 4 档且字节值未改，则平滑升级为新版默认 3 档；否则保留用户配置。
    static func migrateLegacyDefaultsIfUntouched(_ presets: [SpeedLimitPreset]) -> [SpeedLimitPreset] {
        guard presets.count == legacyDefaultPresets.count else {
            return presets
        }
        let matchesLegacy = zip(presets, legacyDefaultPresets).allSatisfy { current, legacy in
            current.id == legacy.id &&
            current.downloadLimitBytes == legacy.downloadLimitBytes &&
            current.uploadLimitBytes == legacy.uploadLimitBytes
        }
        return matchesLegacy ? defaultPresets : presets
    }
}

struct AddTorrentPreset: Codable, Hashable, Sendable, Identifiable {
    var id: String
    var name: String
    var savePath: String = ""
    var category: String = ""
    var tags: [String] = []
    var paused: Bool = false
    var skipHashCheck: Bool = false
    var autoTmm: Bool? = nil
    var sequentialDownload: Bool = false
    var firstLastPiecePrio: Bool = false
    var downloadLimitBytes: Int64 = 0
    var uploadLimitBytes: Int64 = 0
    var serverId: String? = nil

    init(
        id: String = UUID().uuidString,
        name: String,
        savePath: String = "",
        category: String = "",
        tags: [String] = [],
        paused: Bool = false,
        skipHashCheck: Bool = false,
        autoTmm: Bool? = nil,
        sequentialDownload: Bool = false,
        firstLastPiecePrio: Bool = false,
        downloadLimitBytes: Int64 = 0,
        uploadLimitBytes: Int64 = 0,
        serverId: String? = nil
    ) {
        self.id = id
        self.name = name
        self.savePath = savePath
        self.category = category
        self.tags = tags
        self.paused = paused
        self.skipHashCheck = skipHashCheck
        self.autoTmm = autoTmm
        self.sequentialDownload = sequentialDownload
        self.firstLastPiecePrio = firstLastPiecePrio
        self.downloadLimitBytes = downloadLimitBytes
        self.uploadLimitBytes = uploadLimitBytes
        self.serverId = serverId
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decodeIfPresent(String.self, forKey: .id) ?? UUID().uuidString
        name = try c.decodeIfPresent(String.self, forKey: .name) ?? ""
        savePath = try c.decodeIfPresent(String.self, forKey: .savePath) ?? ""
        category = try c.decodeIfPresent(String.self, forKey: .category) ?? ""
        tags = try c.decodeIfPresent([String].self, forKey: .tags) ?? []
        paused = try c.decodeIfPresent(Bool.self, forKey: .paused) ?? false
        skipHashCheck = try c.decodeIfPresent(Bool.self, forKey: .skipHashCheck) ?? false
        autoTmm = try c.decodeIfPresent(Bool.self, forKey: .autoTmm)
        sequentialDownload = try c.decodeIfPresent(Bool.self, forKey: .sequentialDownload) ?? false
        firstLastPiecePrio = try c.decodeIfPresent(Bool.self, forKey: .firstLastPiecePrio) ?? false
        downloadLimitBytes = try c.decodeIfPresent(Int64.self, forKey: .downloadLimitBytes) ?? 0
        uploadLimitBytes = try c.decodeIfPresent(Int64.self, forKey: .uploadLimitBytes) ?? 0
        serverId = try c.decodeIfPresent(String.self, forKey: .serverId)
    }
}

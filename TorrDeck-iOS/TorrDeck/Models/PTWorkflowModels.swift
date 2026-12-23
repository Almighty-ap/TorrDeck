import Foundation

enum HRFilterMode: String, Codable, CaseIterable, Hashable, Sendable, Identifiable {
    case all
    case atRisk
    case satisfied

    var id: String { rawValue }

    var displayName: String {
        switch self {
        case .all: "全部"
        case .atRisk: "未过 H&R"
        case .satisfied: "已达标"
        }
    }
}

enum HRSatisfyMode: String, Codable, CaseIterable, Hashable, Sendable, Identifiable {
    case any
    case all

    var id: String { rawValue }

    var displayName: String {
        switch self {
        case .any: "满足时长或分享率之一"
        case .all: "时长与分享率皆需满足"
        }
    }
}

struct NumericFilterCriteria: Codable, Hashable, Sendable {
    var minRatio: Double? = nil
    var maxRatio: Double? = nil
    var minSizeBytes: Int64? = nil
    var maxSizeBytes: Int64? = nil
    var inactiveDaysMin: Int? = nil
    var maxSeeders: Int? = nil
    var hrFilterMode: HRFilterMode = .all

    init(
        minRatio: Double? = nil,
        maxRatio: Double? = nil,
        minSizeBytes: Int64? = nil,
        maxSizeBytes: Int64? = nil,
        inactiveDaysMin: Int? = nil,
        maxSeeders: Int? = nil,
        hrFilterMode: HRFilterMode = .all
    ) {
        self.minRatio = minRatio
        self.maxRatio = maxRatio
        self.minSizeBytes = minSizeBytes
        self.maxSizeBytes = maxSizeBytes
        self.inactiveDaysMin = inactiveDaysMin
        self.maxSeeders = maxSeeders
        self.hrFilterMode = hrFilterMode
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        minRatio = try c.decodeIfPresent(Double.self, forKey: .minRatio)
        maxRatio = try c.decodeIfPresent(Double.self, forKey: .maxRatio)
        minSizeBytes = try c.decodeIfPresent(Int64.self, forKey: .minSizeBytes)
        maxSizeBytes = try c.decodeIfPresent(Int64.self, forKey: .maxSizeBytes)
        inactiveDaysMin = try c.decodeIfPresent(Int.self, forKey: .inactiveDaysMin)
        maxSeeders = try c.decodeIfPresent(Int.self, forKey: .maxSeeders)
        hrFilterMode = try c.decodeIfPresent(HRFilterMode.self, forKey: .hrFilterMode) ?? .all
    }

    var activeCount: Int {
        var count = 0
        if minRatio != nil { count += 1 }
        if maxRatio != nil { count += 1 }
        if minSizeBytes != nil { count += 1 }
        if maxSizeBytes != nil { count += 1 }
        if inactiveDaysMin != nil { count += 1 }
        if maxSeeders != nil { count += 1 }
        if hrFilterMode != .all { count += 1 }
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
    var hrFilterMode: HRFilterMode = .all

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
        maxSeeders: Int? = nil,
        hrFilterMode: HRFilterMode = .all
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
        self.hrFilterMode = hrFilterMode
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
        hrFilterMode = try c.decodeIfPresent(HRFilterMode.self, forKey: .hrFilterMode) ?? .all
    }

    func toNumericCriteria() -> NumericFilterCriteria {
        NumericFilterCriteria(
            minRatio: minRatio,
            maxRatio: maxRatio,
            minSizeBytes: minSizeBytes,
            maxSizeBytes: maxSizeBytes,
            inactiveDaysMin: inactiveDaysMin,
            maxSeeders: maxSeeders,
            hrFilterMode: hrFilterMode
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

struct SiteHRRule: Codable, Hashable, Sendable, Identifiable {
    var id: String
    var trackerDomain: String
    var displayName: String
    var minSeedingHours: Double
    var minRatio: Double
    var satisfyMode: HRSatisfyMode = .any
    var enabled: Bool = true

    init(
        id: String = UUID().uuidString,
        trackerDomain: String,
        displayName: String,
        minSeedingHours: Double,
        minRatio: Double,
        satisfyMode: HRSatisfyMode = .any,
        enabled: Bool = true
    ) {
        self.id = id
        self.trackerDomain = trackerDomain
        self.displayName = displayName
        self.minSeedingHours = minSeedingHours
        self.minRatio = minRatio
        self.satisfyMode = satisfyMode
        self.enabled = enabled
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decodeIfPresent(String.self, forKey: .id) ?? UUID().uuidString
        trackerDomain = try c.decodeIfPresent(String.self, forKey: .trackerDomain) ?? ""
        displayName = try c.decodeIfPresent(String.self, forKey: .displayName) ?? ""
        minSeedingHours = try c.decodeIfPresent(Double.self, forKey: .minSeedingHours) ?? 0
        minRatio = try c.decodeIfPresent(Double.self, forKey: .minRatio) ?? 0
        satisfyMode = try c.decodeIfPresent(HRSatisfyMode.self, forKey: .satisfyMode) ?? .any
        enabled = try c.decodeIfPresent(Bool.self, forKey: .enabled) ?? true
    }
}

import Foundation
import SwiftUI

enum TorrentSortField: String, Codable, CaseIterable, Sendable, Identifiable {
    case addedOn
    case name
    case size
    case upSpeed
    case dlSpeed
    case progress
    case ratio
    case eta
    case state
    case category
    case numSeeds
    case numLeechs
    case uploaded
    case downloaded
    case lastActivity

    var id: String { rawValue }

    var displayName: String {
        switch self {
        case .addedOn: "添加时间"
        case .name: "种子名称"
        case .size: "种子大小"
        case .dlSpeed: "下载速度"
        case .upSpeed: "上传速度"
        case .progress: "种子进度"
        case .ratio: "分享率"
        case .eta: "剩余时间"
        case .state: "种子状态"
        case .category: "种子分类"
        case .numSeeds: "做种人数"
        case .numLeechs: "下载人数"
        case .uploaded: "总计上传"
        case .downloaded: "总计下载"
        case .lastActivity: "最后活动"
        }
    }
}

enum StatusTabKey: String, Codable, CaseIterable, Sendable, Identifiable {
    case all
    case downloading
    case seeding
    case paused
    case active
    case checking
    case errored

    var id: String { rawValue }

    var displayName: String {
        switch self {
        case .all: "全部"
        case .downloading: "下载中"
        case .seeding: "做种中"
        case .paused: "已暂停"
        case .active: "活跃中"
        case .checking: "校验中"
        case .errored: "错误"
        }
    }

    func matches(_ torrent: TorrentItem) -> Bool {
        switch self {
        case .all: true
        case .downloading: torrent.state.isDownloadingGroup
        case .seeding: torrent.state.isSeedingGroup
        case .paused: torrent.state.isPausedGroup
        case .active: torrent.state.isActiveTransfer || torrent.dlSpeed > 0 || torrent.upSpeed > 0
        case .checking: torrent.state.isCheckingGroup
        case .errored: torrent.state.isErroredGroup
        }
    }
}

struct StatusTabConfig: Codable, Hashable, Identifiable, Sendable {
    var key: StatusTabKey
    var isVisible: Bool
    var id: String { key.rawValue }

    static let defaultOrder: [StatusTabConfig] = StatusTabKey.allCases.map {
        StatusTabConfig(key: $0, isVisible: true)
    }
}

enum BarChartSortField: Int, Codable, CaseIterable, Sendable, Identifiable {
    case torrentCount = 0
    case totalSize = 1
    case activeSpeed = 2

    var id: Int { rawValue }

    var displayName: String {
        switch self {
        case .torrentCount: "种子数量"
        case .totalSize: "总大小"
        case .activeSpeed: "当前速率"
        }
    }
}

enum AppThemeMode: Int, Codable, CaseIterable, Sendable, Identifiable {
    case system = 0
    case light = 1
    case dark = 2

    var id: Int { rawValue }

    var displayName: String {
        switch self {
        case .system: "跟随系统"
        case .light: "浅色"
        case .dark: "深色"
        }
    }

    var colorScheme: ColorScheme? {
        switch self {
        case .system: nil
        case .light: .light
        case .dark: .dark
        }
    }
}

enum BackgroundMode: String, Codable, CaseIterable, Sendable, Identifiable {
    case defaultGlass = "glass"
    case customImage = "custom"

    var id: String { rawValue }

    var displayName: String {
        switch self {
        case .defaultGlass: "默认背景"
        case .customImage: "自定义图片"
        }
    }

    init(from decoder: Decoder) throws {
        let raw = try decoder.singleValueContainer().decode(String.self)
        switch raw {
        case "glass": self = .defaultGlass
        case "custom": self = .customImage
        // 历史存档兼容：旧值 "default" / "solid" 均映射为 .defaultGlass
        case "default", "solid": self = .defaultGlass
        default: self = .defaultGlass
        }
    }
}

struct TorrentFilterState: Codable, Hashable, Sendable {
    var selectedStates: Set<TorrentUnifiedState> = []
    var selectedTrackers: Set<String> = []
    var selectedCategories: Set<String> = []
    var selectedTags: Set<String> = []
    var selectedSavePaths: Set<String> = []
    var minSizeMB: Double = 0
    var maxSizeMB: Double = 0
    var onlyTrackerIssues: Bool = false
    var numeric: NumericFilterCriteria = NumericFilterCriteria()
    var activePresetId: String? = nil

    init(
        selectedStates: Set<TorrentUnifiedState> = [],
        selectedTrackers: Set<String> = [],
        selectedCategories: Set<String> = [],
        selectedTags: Set<String> = [],
        selectedSavePaths: Set<String> = [],
        minSizeMB: Double = 0,
        maxSizeMB: Double = 0,
        onlyTrackerIssues: Bool = false,
        numeric: NumericFilterCriteria = NumericFilterCriteria(),
        activePresetId: String? = nil
    ) {
        self.selectedStates = selectedStates
        self.selectedTrackers = selectedTrackers
        self.selectedCategories = selectedCategories
        self.selectedTags = selectedTags
        self.selectedSavePaths = selectedSavePaths
        self.minSizeMB = minSizeMB
        self.maxSizeMB = maxSizeMB
        self.onlyTrackerIssues = onlyTrackerIssues
        self.numeric = numeric
        self.activePresetId = activePresetId
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        selectedStates = try c.decodeIfPresent(Set<TorrentUnifiedState>.self, forKey: .selectedStates) ?? []
        selectedTrackers = try c.decodeIfPresent(Set<String>.self, forKey: .selectedTrackers) ?? []
        selectedCategories = try c.decodeIfPresent(Set<String>.self, forKey: .selectedCategories) ?? []
        selectedTags = try c.decodeIfPresent(Set<String>.self, forKey: .selectedTags) ?? []
        selectedSavePaths = try c.decodeIfPresent(Set<String>.self, forKey: .selectedSavePaths) ?? []
        minSizeMB = try c.decodeIfPresent(Double.self, forKey: .minSizeMB) ?? 0
        maxSizeMB = try c.decodeIfPresent(Double.self, forKey: .maxSizeMB) ?? 0
        onlyTrackerIssues = try c.decodeIfPresent(Bool.self, forKey: .onlyTrackerIssues) ?? false
        numeric = try c.decodeIfPresent(NumericFilterCriteria.self, forKey: .numeric) ?? NumericFilterCriteria()
        activePresetId = try c.decodeIfPresent(String.self, forKey: .activePresetId)
    }

    var isEmpty: Bool {
        selectedStates.isEmpty &&
        selectedTrackers.isEmpty &&
        selectedCategories.isEmpty &&
        selectedTags.isEmpty &&
        selectedSavePaths.isEmpty &&
        minSizeMB <= 0 &&
        maxSizeMB <= 0 &&
        !onlyTrackerIssues &&
        numeric.isEmpty
    }

    mutating func clear() {
        self = TorrentFilterState()
    }
}

struct BackgroundCropSettings: Codable, Hashable, Sendable {
    var scale: Double = 1.0
    var offsetX: Double = 0.0
    var offsetY: Double = 0.0

    init(scale: Double = 1.0, offsetX: Double = 0.0, offsetY: Double = 0.0) {
        self.scale = scale
        self.offsetX = offsetX
        self.offsetY = offsetY
    }

    init(from decoder: Decoder) throws {
        let container = try decoder.container(keyedBy: CodingKeys.self)
        self.scale = try container.decodeIfPresent(Double.self, forKey: .scale) ?? 1.0
        self.offsetX = try container.decodeIfPresent(Double.self, forKey: .offsetX) ?? 0.0
        self.offsetY = try container.decodeIfPresent(Double.self, forKey: .offsetY) ?? 0.0
    }
}

/// Computes deterministic aspect-fill dimensions and clamped pixel offsets
/// so background crop preview and final rendering match exactly.
struct BackgroundImageLayout: Sendable {
    let scaledSize: CGSize
    let maxOffset: CGSize
    let appliedOffset: CGSize

    init(containerSize: CGSize, imageSize: CGSize, crop: BackgroundCropSettings) {
        let safeW = max(1, containerSize.width)
        let safeH = max(1, containerSize.height)
        let imgW = max(1, imageSize.width)
        let imgH = max(1, imageSize.height)

        let containerRatio = safeW / safeH
        let imageRatio = imgW / imgH

        let baseSize: CGSize
        if imageRatio > containerRatio {
            baseSize = CGSize(width: safeH * imageRatio, height: safeH)
        } else {
            baseSize = CGSize(width: safeW, height: safeW / imageRatio)
        }

        let clampedScale = max(1.0, min(4.0, crop.scale))
        let scaled = CGSize(
            width: baseSize.width * clampedScale,
            height: baseSize.height * clampedScale
        )
        let maxX = max(0, (scaled.width - safeW) / 2)
        let maxY = max(0, (scaled.height - safeH) / 2)

        let normX = max(-1.0, min(1.0, crop.offsetX))
        let normY = max(-1.0, min(1.0, crop.offsetY))

        self.scaledSize = scaled
        self.maxOffset = CGSize(width: maxX, height: maxY)
        self.appliedOffset = CGSize(width: normX * maxX, height: normY * maxY)
    }
}

enum ClipboardSniffMode: String, Codable, CaseIterable, Hashable, Sendable, Identifiable {
    case silentBanner = "silent"
    case autoDetect = "auto"
    case disabled = "disabled"

    var id: String { rawValue }

    var displayName: String {
        switch self {
        case .silentBanner: "静默胶囊（无系统弹窗）"
        case .autoDetect: "自动解析"
        case .disabled: "关闭"
        }
    }
}

enum RedTorrentBadgeMode: String, Codable, CaseIterable, Hashable, Sendable, Identifiable {
    case off = "off"
    case newOnly = "new_only"
    case always = "always"

    var id: String { rawValue }

    var displayName: String {
        switch self {
        case .off: "关闭（推荐）"
        case .newOnly: "仅新增异常"
        case .always: "始终显示总数"
        }
    }
}

enum TrackerBadgeCalculator {
    static func tabBadgeCount(
        mode: RedTorrentBadgeMode,
        totalIssueCount: Int,
        diagnosedIssueIDs: Set<String>,
        acknowledgedIssueIDs: Set<String>,
        hasAcknowledgedInSession: Bool,
        persistedAcknowledgedCount: Int
    ) -> Int {
        guard totalIssueCount > 0 else { return 0 }
        switch mode {
        case .off:
            return 0
        case .always:
            return totalIssueCount
        case .newOnly:
            if hasAcknowledgedInSession && !diagnosedIssueIDs.isEmpty {
                return diagnosedIssueIDs.subtracting(acknowledgedIssueIDs).count
            }
            return max(0, totalIssueCount - max(0, persistedAcknowledgedCount))
        }
    }
}

struct GlobalSettings: Codable, Hashable, Sendable {
    var pollingIntervalSeconds: Double = 3.0
    var isHideAddress: Bool = false
    var displayGroup: Bool = false
    var displayGroupExpand: Bool = true
    var displayGroupMode: Int = 0
    var displayStatistical: Bool = true
    var displayTotalSpeed: Bool = true
    var displayBarChartTrackers: Bool = true
    var barChartSortFieldsIndex: Int = 0
    var barChartReverseOrder: Bool = false
    var displayFilterSize: Bool = true
    var crossCalculation: Bool = true

    var deleteDefaultFiles: Bool = false
    var deleteDefaultCrossSeed: Bool = false
    var deleteDataIfNotCrossSeed: Bool = true
    var reannounceBeforeDelete: Bool = false

    var peerSortIndex: Int = 0
    var peerReverseOrder: Bool = false

    var sortField: TorrentSortField = .addedOn
    var sortDescending: Bool = true
    var customStatusOrder: [StatusTabConfig] = StatusTabConfig.defaultOrder

    var customThemeModeIndex: Int = 0
    var themeAccentHex: String = "#0A84FF"
    var backgroundMode: BackgroundMode = .defaultGlass
    var backgroundAlpha: Double = 0.25
    var drawerBackgroundAlpha: Double = 0.85
    var hasCustomBackgroundImage: Bool = false
    var hasCustomDrawerBackgroundImage: Bool = false
    var backgroundCrop: BackgroundCropSettings = BackgroundCropSettings()
    var drawerBackgroundCrop: BackgroundCropSettings = BackgroundCropSettings()

    var agreedPrivacyPolicy: Bool = false
    var savedFilter: TorrentFilterState = TorrentFilterState()
    var clipboardSniffMode: ClipboardSniffMode = .silentBanner
    var ignoreMultiTrackerWarnings: Bool = true
    var redTorrentBadgeMode: RedTorrentBadgeMode = .off
    var acknowledgedRedTorrentCount: Int = 0
    var enablePeerGeoLookup: Bool = true
    var savedFilterPresets: [SavedFilterPreset] = []
    var speedLimitPresets: [SpeedLimitPreset] = SpeedLimitPreset.defaultPresets
    var addTorrentPresets: [AddTorrentPreset] = []
    var siteHRRules: [SiteHRRule] = []
    var showHRBadgesInList: Bool = true
    var showSavedViewBar: Bool = true

    init() {}

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        pollingIntervalSeconds = try c.decodeIfPresent(Double.self, forKey: .pollingIntervalSeconds) ?? 3.0
        isHideAddress = try c.decodeIfPresent(Bool.self, forKey: .isHideAddress) ?? false
        displayGroup = try c.decodeIfPresent(Bool.self, forKey: .displayGroup) ?? false
        displayGroupExpand = try c.decodeIfPresent(Bool.self, forKey: .displayGroupExpand) ?? true
        displayGroupMode = try c.decodeIfPresent(Int.self, forKey: .displayGroupMode) ?? 0
        displayStatistical = try c.decodeIfPresent(Bool.self, forKey: .displayStatistical) ?? true
        displayTotalSpeed = try c.decodeIfPresent(Bool.self, forKey: .displayTotalSpeed) ?? true
        displayBarChartTrackers = try c.decodeIfPresent(Bool.self, forKey: .displayBarChartTrackers) ?? true
        barChartSortFieldsIndex = try c.decodeIfPresent(Int.self, forKey: .barChartSortFieldsIndex) ?? 0
        barChartReverseOrder = try c.decodeIfPresent(Bool.self, forKey: .barChartReverseOrder) ?? false
        displayFilterSize = try c.decodeIfPresent(Bool.self, forKey: .displayFilterSize) ?? true
        crossCalculation = try c.decodeIfPresent(Bool.self, forKey: .crossCalculation) ?? true

        deleteDefaultFiles = try c.decodeIfPresent(Bool.self, forKey: .deleteDefaultFiles) ?? false
        deleteDefaultCrossSeed = try c.decodeIfPresent(Bool.self, forKey: .deleteDefaultCrossSeed) ?? false
        deleteDataIfNotCrossSeed = try c.decodeIfPresent(Bool.self, forKey: .deleteDataIfNotCrossSeed) ?? true
        reannounceBeforeDelete = try c.decodeIfPresent(Bool.self, forKey: .reannounceBeforeDelete) ?? false

        peerSortIndex = try c.decodeIfPresent(Int.self, forKey: .peerSortIndex) ?? 0
        peerReverseOrder = try c.decodeIfPresent(Bool.self, forKey: .peerReverseOrder) ?? false

        sortField = try c.decodeIfPresent(TorrentSortField.self, forKey: .sortField) ?? .addedOn
        sortDescending = try c.decodeIfPresent(Bool.self, forKey: .sortDescending) ?? true
        customStatusOrder = try c.decodeIfPresent([StatusTabConfig].self, forKey: .customStatusOrder) ?? StatusTabConfig.defaultOrder

        customThemeModeIndex = try c.decodeIfPresent(Int.self, forKey: .customThemeModeIndex) ?? 0
        themeAccentHex = try c.decodeIfPresent(String.self, forKey: .themeAccentHex) ?? "#0A84FF"
        backgroundMode = try c.decodeIfPresent(BackgroundMode.self, forKey: .backgroundMode) ?? .defaultGlass
        backgroundAlpha = try c.decodeIfPresent(Double.self, forKey: .backgroundAlpha) ?? 0.25
        drawerBackgroundAlpha = try c.decodeIfPresent(Double.self, forKey: .drawerBackgroundAlpha) ?? 0.85
        hasCustomBackgroundImage = try c.decodeIfPresent(Bool.self, forKey: .hasCustomBackgroundImage) ?? false
        hasCustomDrawerBackgroundImage = try c.decodeIfPresent(Bool.self, forKey: .hasCustomDrawerBackgroundImage) ?? false
        backgroundCrop = try c.decodeIfPresent(BackgroundCropSettings.self, forKey: .backgroundCrop) ?? BackgroundCropSettings()
        drawerBackgroundCrop = try c.decodeIfPresent(BackgroundCropSettings.self, forKey: .drawerBackgroundCrop) ?? BackgroundCropSettings()

        agreedPrivacyPolicy = try c.decodeIfPresent(Bool.self, forKey: .agreedPrivacyPolicy) ?? false
        savedFilter = try c.decodeIfPresent(TorrentFilterState.self, forKey: .savedFilter) ?? TorrentFilterState()
        clipboardSniffMode = try c.decodeIfPresent(ClipboardSniffMode.self, forKey: .clipboardSniffMode) ?? .silentBanner
        ignoreMultiTrackerWarnings = try c.decodeIfPresent(Bool.self, forKey: .ignoreMultiTrackerWarnings) ?? true
        redTorrentBadgeMode = try c.decodeIfPresent(RedTorrentBadgeMode.self, forKey: .redTorrentBadgeMode) ?? .off
        acknowledgedRedTorrentCount = try c.decodeIfPresent(Int.self, forKey: .acknowledgedRedTorrentCount) ?? 0
        enablePeerGeoLookup = try c.decodeIfPresent(Bool.self, forKey: .enablePeerGeoLookup) ?? true
        savedFilterPresets = try c.decodeIfPresent([SavedFilterPreset].self, forKey: .savedFilterPresets) ?? []
        speedLimitPresets = try c.decodeIfPresent([SpeedLimitPreset].self, forKey: .speedLimitPresets) ?? SpeedLimitPreset.defaultPresets
        addTorrentPresets = try c.decodeIfPresent([AddTorrentPreset].self, forKey: .addTorrentPresets) ?? []
        siteHRRules = try c.decodeIfPresent([SiteHRRule].self, forKey: .siteHRRules) ?? []
        showHRBadgesInList = try c.decodeIfPresent(Bool.self, forKey: .showHRBadgesInList) ?? true
        showSavedViewBar = try c.decodeIfPresent(Bool.self, forKey: .showSavedViewBar) ?? true
    }

    var themeMode: AppThemeMode {
        get { AppThemeMode(rawValue: customThemeModeIndex) ?? .system }
        set { customThemeModeIndex = newValue.rawValue }
    }

    var accentColor: Color {
        Color(hex: themeAccentHex) ?? .blue
    }
}

struct BackupArchive: Codable, Sendable {
    var version: String
    var exportedAt: Date
    var savedServers: [ServerConfig]
    var savedGlobalData: GlobalSettings
}

struct Formatters {
    private static let byteUnits = ["B", "KB", "MB", "GB", "TB", "PB"]

    static func bytes(_ value: Int64) -> String {
        let clamped = max(0, value)
        if clamped == 0 { return "0 B" }
        var num = Double(clamped)
        var idx = 0
        while num >= 1024.0 && idx < byteUnits.count - 1 {
            num /= 1024.0
            idx += 1
        }
        switch idx {
        case 0:
            return "\(clamped) B"
        case 1:
            return String(format: "%.1f %@", num, byteUnits[idx])
        default:
            return String(format: "%.2f %@", num, byteUnits[idx])
        }
    }

    static func speed(_ bytesPerSec: Int64) -> String {
        if bytesPerSec <= 0 { return "0 B/s" }
        return "\(bytes(bytesPerSec))/s"
    }

    static func duration(_ seconds: Int64) -> String {
        if seconds < 0 || seconds >= 8_640_000 { return "∞" }
        if seconds == 0 { return "0s" }
        let d = seconds / 86400
        let h = (seconds % 86400) / 3600
        let m = (seconds % 3600) / 60
        let s = seconds % 60
        if d > 0 { return "\(d)d \(h)h" }
        if h > 0 { return "\(h)h \(m)m" }
        if m > 0 { return "\(m)m \(s)s" }
        return "\(s)s"
    }

    static func timestamp(_ unixSeconds: Int64) -> String {
        guard unixSeconds > 0 else { return "-" }
        var rawTime = time_t(unixSeconds)
        var localTM = tm()
        guard localtime_r(&rawTime, &localTM) != nil else { return "-" }
        return String(
            format: "%04d-%02d-%02d %02d:%02d",
            Int(localTM.tm_year) + 1900,
            Int(localTM.tm_mon) + 1,
            Int(localTM.tm_mday),
            Int(localTM.tm_hour),
            Int(localTM.tm_min)
        )
    }

    /// 规范化服务端版本号展示：保留已有 `v`/`V` 前缀，避免 qBittorrent 等返回带 `v` 版本号时重复拼接成 `vv4.3.9`。
    static func serverVersion(_ raw: String) -> String {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return "" }
        return trimmed.lowercased().hasPrefix("v") ? trimmed : "v\(trimmed)"
    }

    /// 格式化 Peer 地址端点：IPv4 为 `ip:port`，IPv6 为 `[ipv6]:port`（满足 qBittorrent banPeers 接口要求）。
    static func peerEndpoint(ip: String, port: Int) -> String {
        let trimmed = ip.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return ":\(port)" }
        if trimmed.contains(":"), !(trimmed.hasPrefix("[") && trimmed.hasSuffix("]")) {
            return "[\(trimmed)]:\(port)"
        }
        return "\(trimmed):\(port)"
    }
}

extension Color {
    init?(hex: String) {
        var cleaned = hex.trimmingCharacters(in: .whitespacesAndNewlines)
        if cleaned.hasPrefix("#") { cleaned.removeFirst() }
        guard cleaned.count == 6, let value = UInt64(cleaned, radix: 16) else { return nil }
        let r = Double((value >> 16) & 0xFF) / 255.0
        let g = Double((value >> 8) & 0xFF) / 255.0
        let b = Double(value & 0xFF) / 255.0
        self.init(red: r, green: g, blue: b)
    }

    func toHex() -> String {
        #if canImport(UIKit)
        let ui = UIColor(self)
        var r: CGFloat = 0, g: CGFloat = 0, b: CGFloat = 0, a: CGFloat = 0
        guard ui.getRed(&r, green: &g, blue: &b, alpha: &a) else { return "#0A84FF" }
        return String(format: "#%02X%02X%02X", Int(r * 255), Int(g * 255), Int(b * 255))
        #else
        return "#0A84FF"
        #endif
    }
}

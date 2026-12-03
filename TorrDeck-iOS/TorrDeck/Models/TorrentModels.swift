import Foundation

enum TorrentUnifiedState: String, Codable, CaseIterable, Hashable, Sendable, Identifiable {
    case downloading
    case stalledDL
    case metaDL
    case forcedDL
    case queuedDL
    case pausedDL
    case uploading
    case stalledUP
    case forcedUP
    case queuedUP
    case pausedUP
    case checkingDL
    case checkingUP
    case checkingResumeData
    case allocating
    case moving
    case missingFiles
    case error
    case unknown

    var id: String { rawValue }

    var displayName: String {
        switch self {
        case .downloading: "正在下载"
        case .stalledDL: "等待下载"
        case .metaDL: "下载元数据"
        case .forcedDL: "强制下载"
        case .queuedDL: "排队下载"
        case .pausedDL: "暂停下载"
        case .uploading: "正在做种"
        case .stalledUP: "做种等待"
        case .forcedUP: "强制做种"
        case .queuedUP: "排队做种"
        case .pausedUP: "暂停上传"
        case .checkingDL, .checkingUP, .checkingResumeData: "校验中"
        case .allocating: "分配空间"
        case .moving: "正在移动"
        case .missingFiles: "文件丢失"
        case .error: "错误"
        case .unknown: "未知"
        }
    }

    var isDownloadingGroup: Bool {
        switch self {
        case .downloading, .stalledDL, .metaDL, .forcedDL, .queuedDL, .allocating: true
        default: false
        }
    }

    var isSeedingGroup: Bool {
        switch self {
        case .uploading, .stalledUP, .forcedUP, .queuedUP: true
        default: false
        }
    }

    var isPausedGroup: Bool {
        self == .pausedDL || self == .pausedUP
    }

    var isCheckingGroup: Bool {
        self == .checkingDL || self == .checkingUP || self == .checkingResumeData
    }

    var isActiveTransfer: Bool {
        self == .downloading || self == .forcedDL || self == .uploading || self == .forcedUP || self == .metaDL
    }

    var isErroredGroup: Bool {
        self == .error || self == .missingFiles
    }

    static func fromQbState(_ raw: String) -> TorrentUnifiedState {
        switch raw {
        case "downloading": .downloading
        case "stalledDL": .stalledDL
        case "metaDL": .metaDL
        case "forcedDL": .forcedDL
        case "queuedDL": .queuedDL
        case "pausedDL", "stoppedDL": .pausedDL
        case "uploading": .uploading
        case "stalledUP": .stalledUP
        case "forcedUP": .forcedUP
        case "queuedUP": .queuedUP
        case "pausedUP", "stoppedUP": .pausedUP
        case "checkingDL": .checkingDL
        case "checkingUP": .checkingUP
        case "checkingResumeData": .checkingResumeData
        case "allocating": .allocating
        case "moving": .moving
        case "missingFiles": .missingFiles
        case "error": .error
        default: .unknown
        }
    }

    /// Transmission RPC `status` integers:
    /// 0: stopped, 1: check wait, 2: checking, 3: download wait, 4: downloading, 5: seed wait, 6: seeding
    static func fromTrStatus(_ status: Int, isFinished: Bool, error: Int, isStalled: Bool, rateDownload: Int64, rateUpload: Int64) -> TorrentUnifiedState {
        if error > 0 { return .error }
        switch status {
        case 0: return isFinished ? .pausedUP : .pausedDL
        case 1, 2: return isFinished ? .checkingUP : .checkingDL
        case 3: return .queuedDL
        case 4:
            if isStalled && rateDownload == 0 { return .stalledDL }
            return .downloading
        case 5: return .queuedUP
        case 6:
            if isStalled && rateUpload == 0 { return .stalledUP }
            return .uploading
        default: return .unknown
        }
    }
}

struct TorrentItem: Identifiable, Hashable, Sendable {
    var id: String
    var serverID: UUID
    var serverType: ServerType
    var trNumericID: Int?
    var hash: String
    var name: String
    var size: Int64
    var totalSize: Int64
    var progress: Double
    var state: TorrentUnifiedState
    var rawState: String
    var dlSpeed: Int64
    var upSpeed: Int64
    var eta: Int64
    var ratio: Double
    var category: String
    var tags: [String]
    var savePath: String
    var contentPath: String
    var tracker: String
    var trackersCount: Int
    var numSeeds: Int
    var numComplete: Int
    var numLeechs: Int
    var numIncomplete: Int
    var downloaded: Int64
    var uploaded: Int64
    var amountLeft: Int64
    var addedOn: Int64
    var completionOn: Int64
    var lastActivity: Int64
    var timeActive: Int64
    var seedingTime: Int64
    var availability: Double
    var priority: Int
    var autoTmm: Bool
    var forceStart: Bool
    var superSeeding: Bool
    var sequentialDownload: Bool
    var firstLastPiecePrio: Bool
    var dlLimit: Int64
    var upLimit: Int64
    var ratioLimit: Double
    var seedingTimeLimit: Int64
    var magnetUri: String
    var comment: String
    var errorString: String

    // Optional cached transmission inline details to reduce extra calls
    var inlineTrackers: [TorrentTracker] = []
    var inlinePeers: [TorrentPeer] = []
    var inlineFiles: [TorrentFileEntry] = []

    // 缓存解析后的 tracker 域名，避免万次级重复 URL 解析
    var trackerDomain: String

    /// 解析 tracker URL 提取域名，增加正则兜底兼容非标准 URL
    static func extractTrackerDomain(from tracker: String) -> String {
        guard !tracker.isEmpty else { return "无 Tracker" }
        // 优先尝试标准 URL 解析
        if let host = URL(string: tracker)?.host, !host.isEmpty {
            return host
        }
        // 正则兜底：匹配 scheme://host 形式
        if let range = tracker.range(of: #"^[a-zA-Z0-9+.\-]+://([^/:?#]+)"#, options: .regularExpression),
           let hostRange = tracker[range].range(of: #"://([^/:?#]+)"#, options: .regularExpression) {
            let afterScheme = tracker[hostRange].dropFirst(3) // 跳过 "://"
            if !afterScheme.isEmpty { return String(afterScheme) }
        }
        return "无 Tracker"
    }
}

struct ServerTransferState: Hashable, Sendable {
    var dlInfoSpeed: Int64 = 0
    var upInfoSpeed: Int64 = 0
    var dlInfoData: Int64 = 0
    var upInfoData: Int64 = 0
    var alltimeDl: Int64 = 0
    var alltimeUl: Int64 = 0
    var freeSpaceOnDisk: Int64 = 0
    var dlRateLimit: Int64 = 0
    var upRateLimit: Int64 = 0
    var useAltSpeedLimits: Bool = false
    var connectionStatus: String = "connected"
}

struct SpeedSample: Identifiable, Codable, Sendable {
    var id = UUID()
    let timestamp: Date
    let downloadSpeed: Int64
    let uploadSpeed: Int64
}

struct TorrentCategory: Identifiable, Hashable, Codable, Sendable {
    var id: String { name }
    var name: String
    var savePath: String
}

struct TorrentTracker: Identifiable, Hashable, Sendable {
    var id: String { "\(tier)::\(url)" }
    var trId: Int?
    var url: String
    var status: Int
    var tier: Int
    var numPeers: Int
    var numSeeds: Int
    var numLeeches: Int
    var numDownloaded: Int
    var msg: String

    var statusText: String {
        switch status {
        case 0: "已禁用"
        case 1: "未联系"
        case 2: "工作中"
        case 3: "更新中"
        case 4: "未工作"
        default: "状态 \(status)"
        }
    }
}

struct TorrentPeer: Identifiable, Hashable, Sendable {
    var id: String { "\(ip):\(port)" }
    var ip: String
    var port: Int
    var client: String
    var flags: String
    var progress: Double
    var dlSpeed: Int64
    var upSpeed: Int64
    var downloaded: Int64
    var uploaded: Int64
    var relevance: Double
    var country: String
    var countryCode: String
    var connection: String
}

struct PeerGeoInfo: Hashable, Codable, Sendable {
    var ip: String
    var country: String
    var province: String
    var city: String
    var isp: String
    var source: String

    var summaryText: String {
        [country, province, city, isp]
            .map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }
            .filter { !$0.isEmpty }
            .joined(separator: " · ")
    }
}

struct TorrentFileEntry: Identifiable, Hashable, Sendable {
    var id: Int
    var name: String
    var size: Int64
    var progress: Double
    var priority: Int // 0 = Do Not Download, 1 = Normal, 6 = High, 7 = Maximal
    var isSeed: Bool
    var availability: Double

    var priorityLabel: String {
        switch priority {
        case 0: "不下载"
        case 1: "正常"
        case 6: "高"
        case 7: "最高"
        default: "正常"
        }
    }
}

struct TorrentFileTreeNode: Identifiable, Hashable, Sendable {
    var id: String
    var name: String
    var fullPath: String
    var isFolder: Bool
    var fileIndex: Int?
    var size: Int64
    var progress: Double
    var priority: Int
    var children: [TorrentFileTreeNode]

    var fileIndicesRecursive: [Int] {
        if let idx = fileIndex, !isFolder { return [idx] }
        return children.flatMap { $0.fileIndicesRecursive }
    }

    var isAllSelected: Bool {
        if !isFolder { return priority > 0 }
        guard !children.isEmpty else { return false }
        return children.allSatisfy { $0.isAllSelected }
    }

    var isPartiallySelected: Bool {
        if !isFolder { return priority > 0 }
        let anySelected = children.contains { $0.isAllSelected || $0.isPartiallySelected }
        return anySelected && !isAllSelected
    }
}

enum FileTreeBuilder {
    static func buildTree(from files: [TorrentFileEntry]) -> [TorrentFileTreeNode] {
        final class MutableNode {
            let id: String
            let name: String
            let fullPath: String
            var isFolder: Bool
            var file: TorrentFileEntry?
            var childMap: [String: MutableNode] = [:]
            var orderedChildNames: [String] = []

            init(id: String, name: String, fullPath: String, isFolder: Bool) {
                self.id = id
                self.name = name
                self.fullPath = fullPath
                self.isFolder = isFolder
            }

            func toImmutable() -> TorrentFileTreeNode {
                if !isFolder, let file {
                    return TorrentFileTreeNode(
                        id: id,
                        name: name,
                        fullPath: fullPath,
                        isFolder: false,
                        fileIndex: file.id,
                        size: file.size,
                        progress: file.progress,
                        priority: file.priority,
                        children: []
                    )
                }
                let builtChildren = orderedChildNames.compactMap { childMap[$0]?.toImmutable() }
                    .sorted { lhs, rhs in
                        if lhs.isFolder != rhs.isFolder { return lhs.isFolder }
                        return lhs.name.localizedStandardCompare(rhs.name) == .orderedAscending
                    }
                let totalSize = builtChildren.reduce(Int64(0)) { $0 + $1.size }
                let weightedDone = builtChildren.reduce(0.0) { $0 + Double($1.size) * $1.progress }
                let avgProgress = totalSize > 0 ? weightedDone / Double(totalSize) : 0.0
                return TorrentFileTreeNode(
                    id: id,
                    name: name,
                    fullPath: fullPath,
                    isFolder: true,
                    fileIndex: nil,
                    size: totalSize,
                    progress: avgProgress,
                    priority: 1,
                    children: builtChildren
                )
            }
        }

        let root = MutableNode(id: "root", name: "", fullPath: "", isFolder: true)
        for file in files {
            let parts = file.name.split(separator: "/", omittingEmptySubsequences: true).map(String.init)
            guard !parts.isEmpty else { continue }
            var current = root
            var accumPath = ""
            for (i, part) in parts.enumerated() {
                accumPath = accumPath.isEmpty ? part : "\(accumPath)/\(part)"
                let isLeaf = (i == parts.count - 1)
                if let existing = current.childMap[part] {
                    if isLeaf {
                        existing.file = file
                    }
                    current = existing
                } else {
                    let node = MutableNode(
                        id: isLeaf ? "file:\(file.id):\(accumPath)" : "dir:\(accumPath)",
                        name: part,
                        fullPath: accumPath,
                        isFolder: !isLeaf
                    )
                    if isLeaf {
                        node.file = file
                    }
                    current.childMap[part] = node
                    current.orderedChildNames.append(part)
                    current = node
                }
            }
        }
        return root.toImmutable().children
    }
}

struct ServerPreferences: Hashable, Codable, Sendable {
    var dlLimit: Int64 = 0            // bytes/sec (qB) or KB/s converted smoothly in UI
    var upLimit: Int64 = 0
    var altDlLimit: Int64 = 0
    var altUpLimit: Int64 = 0
    var altSpeedEnabled: Bool = false
    var savePath: String = ""
    var tempPath: String = ""
    var tempPathEnabled: Bool = false
    var incompleteFilesExt: Bool = false
    var preallocateAll: Bool = false
    var maxConnec: Int = 500
    var maxConnecPerTorrent: Int = 100
    var maxUploads: Int = 20
    var maxUploadsPerTorrent: Int = 4
    var queueingEnabled: Bool = false
    var maxActiveDownloads: Int = 3
    var maxActiveUploads: Int = 3
    var maxActiveTorrents: Int = 5
    var maxRatioEnabled: Bool = false
    var maxRatio: Double = -1
    var maxSeedingTimeEnabled: Bool = false
    var maxSeedingTime: Int = -1
}

struct QbLogEntry: Identifiable, Hashable, Codable, Sendable {
    var id: Int
    var message: String
    var timestamp: Int64
    var type: Int // 1=Normal, 2=Info, 4=Warning, 8=Critical

    var levelName: String {
        switch type {
        case 1: "普通"
        case 2: "信息"
        case 4: "警告"
        case 8: "严重"
        default: "日志"
        }
    }
}

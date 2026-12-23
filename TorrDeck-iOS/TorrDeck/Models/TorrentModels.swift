import Foundation
import os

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

    // qBittorrent 5.2+ (WebAPI >= 2.11.7) 内联 Tracker 异常标志
    var hasTrackerWarning: Bool = false
    var hasTrackerError: Bool = false
    var hasOtherAnnounceError: Bool = false
    var isPrivate: Bool? = nil

    /// qBittorrent 5.2+ 内联 Tracker 异常汇总信号
    var hasInlineTrackerIssue: Bool {
        hasTrackerWarning || hasTrackerError || hasOtherAnnounceError
    }

    private struct SearchKeyInput: Hashable, Sendable {
        let name: String
        let hash: String
        let trackerDomain: String
        let category: String
        let savePath: String
        let tags: [String]
    }

    private struct SearchKeyCacheState: Sendable {
        var current: [SearchKeyInput: String] = [:]
        var previous: [SearchKeyInput: String] = [:]
    }

    private static let noTrackerLabel = "无 Tracker"
    private static let maxTrackerDomainCacheSize = 4096
    private static let maxSearchKeyGenerationSize = 8192
    private static let trackerDomainCache = OSAllocatedUnfairLock(initialState: [String: String]())
    private static let searchKeyCache = OSAllocatedUnfairLock(initialState: SearchKeyCacheState())

    /// 线程安全、值语义安全的全小写搜索键（字段变更不会命中旧缓存，不改变 Equatable/Hashable 语义）
    var searchKeyLower: String {
        let input = SearchKeyInput(
            name: name,
            hash: hash,
            trackerDomain: trackerDomain,
            category: category,
            savePath: savePath,
            tags: tags
        )
        let cached: String? = Self.searchKeyCache.withLock { state in
            if let hit = state.current[input] {
                return hit
            }
            if let prev = state.previous[input] {
                if state.current.count >= Self.maxSearchKeyGenerationSize {
                    state.previous = state.current
                    state.current = [:]
                }
                state.current[input] = prev
                return prev
            }
            return nil
        }
        if let cached {
            return cached
        }
        let built = Self.buildSearchKeyLower(input)
        Self.searchKeyCache.withLock { state in
            if state.current.count >= Self.maxSearchKeyGenerationSize {
                state.previous = state.current
                state.current = [:]
            }
            state.current[input] = built
        }
        return built
    }

    private static func buildSearchKeyLower(_ input: SearchKeyInput) -> String {
        var bytes: [UInt8] = []
        let estimated = input.name.utf8.count
            + input.hash.utf8.count
            + input.trackerDomain.utf8.count
            + input.category.utf8.count
            + input.savePath.utf8.count
            + 16
        bytes.reserveCapacity(estimated)
        appendLowercased(input.name, into: &bytes)
        bytes.append(0)
        appendLowercased(input.hash, into: &bytes)
        bytes.append(0)
        appendLowercased(input.trackerDomain, into: &bytes)
        bytes.append(0)
        appendLowercased(input.category, into: &bytes)
        bytes.append(0)
        appendLowercased(input.savePath, into: &bytes)
        for tag in input.tags {
            bytes.append(0)
            appendLowercased(tag, into: &bytes)
        }
        return String(decoding: bytes, as: UTF8.self)
    }

    private static func appendLowercased(_ value: String, into bytes: inout [UInt8]) {
        let utf8 = value.utf8
        var isASCII = true
        for b in utf8 {
            if b >= 0x80 {
                isASCII = false
                break
            }
        }
        if isASCII {
            for b in utf8 {
                if b >= 0x41 && b <= 0x5A {
                    bytes.append(b &+ 32)
                } else {
                    bytes.append(b)
                }
            }
        } else {
            bytes.append(contentsOf: value.lowercased().utf8)
        }
    }

    /// 纯 UTF-8 扫描、零子串分配的自然排序比较，正确处理前导零、任意长数字与大小写不敏感比较
    static func compareStandardNatural(_ lhs: String, _ rhs: String) -> ComparisonResult {
        let utf8A = lhs.utf8
        let utf8B = rhs.utf8
        var i = utf8A.startIndex
        var j = utf8B.startIndex
        let endA = utf8A.endIndex
        let endB = utf8B.endIndex

        @inline(__always)
        func isAsciiDigit(_ b: UInt8) -> Bool {
            b >= 0x30 && b <= 0x39
        }

        @inline(__always)
        func foldAsciiLower(_ b: UInt8) -> UInt8 {
            (b >= 0x41 && b <= 0x5A) ? (b &+ 32) : b
        }

        while i < endA && j < endB {
            let ba = utf8A[i]
            let bb = utf8B[j]
            if isAsciiDigit(ba) && isAsciiDigit(bb) {
                var numEndA = i
                var rawLenA = 0
                while numEndA < endA && isAsciiDigit(utf8A[numEndA]) {
                    numEndA = utf8A.index(after: numEndA)
                    rawLenA += 1
                }
                var numEndB = j
                var rawLenB = 0
                while numEndB < endB && isAsciiDigit(utf8B[numEndB]) {
                    numEndB = utf8B.index(after: numEndB)
                    rawLenB += 1
                }

                var nzA = i
                var leadZerosA = 0
                while nzA < numEndA && utf8A[nzA] == 0x30 {
                    nzA = utf8A.index(after: nzA)
                    leadZerosA += 1
                }
                var nzB = j
                var leadZerosB = 0
                while nzB < numEndB && utf8B[nzB] == 0x30 {
                    nzB = utf8B.index(after: nzB)
                    leadZerosB += 1
                }

                let sigLenA = rawLenA - leadZerosA
                let sigLenB = rawLenB - leadZerosB
                if sigLenA != sigLenB {
                    return sigLenA < sigLenB ? .orderedAscending : .orderedDescending
                }

                var pa = nzA
                var pb = nzB
                while pa < numEndA {
                    let da = utf8A[pa]
                    let db = utf8B[pb]
                    if da != db {
                        return da < db ? .orderedAscending : .orderedDescending
                    }
                    pa = utf8A.index(after: pa)
                    pb = utf8B.index(after: pb)
                }

                if rawLenA != rawLenB {
                    return rawLenA < rawLenB ? .orderedAscending : .orderedDescending
                }

                i = numEndA
                j = numEndB
            } else {
                let la = foldAsciiLower(ba)
                let lb = foldAsciiLower(bb)
                if la != lb {
                    return la < lb ? .orderedAscending : .orderedDescending
                }
                i = utf8A.index(after: i)
                j = utf8B.index(after: j)
            }
        }

        if i == endA && j == endB {
            return .orderedSame
        }
        return i == endA ? .orderedAscending : .orderedDescending
    }

    internal static var trackerDomainCacheCount: Int {
        trackerDomainCache.withLock { $0.count }
    }

    private static func extractHostFast(from tracker: String) -> String? {
        let utf8 = tracker.utf8
        let start = utf8.startIndex
        let end = utf8.endIndex
        var idx = start
        var schemeEnd: String.UTF8View.Index? = nil

        while idx < end {
            let b = utf8[idx]
            if b == 0x3A { // ':'
                let n1 = utf8.index(after: idx)
                if n1 < end && utf8[n1] == 0x2F { // '/'
                    let n2 = utf8.index(after: n1)
                    if n2 < end && utf8[n2] == 0x2F { // '/'
                        schemeEnd = idx
                        break
                    }
                }
                return nil
            }
            let validScheme =
                (b >= 0x61 && b <= 0x7A) ||
                (b >= 0x41 && b <= 0x5A) ||
                (b >= 0x30 && b <= 0x39) ||
                b == 0x2B || b == 0x2E || b == 0x2D
            if !validScheme {
                return nil
            }
            idx = utf8.index(after: idx)
        }

        guard let schemeIdx = schemeEnd, schemeIdx > start else { return nil }
        let hostStart = utf8.index(schemeIdx, offsetBy: 3)
        guard hostStart < end else { return nil }

        var hostEnd = end
        var seenColon = false
        var cur = hostStart
        while cur < end {
            let b = utf8[cur]
            if b == 0x2F || b == 0x3F || b == 0x23 { // '/', '?', '#'
                if !seenColon { hostEnd = cur }
                break
            }
            // Userinfo, IPv6 brackets, whitespace/control, or non-ASCII: defer to URL/regex fallback
            if b == 0x40 || b == 0x5B || b == 0x5D || b <= 0x20 || b > 0x7F {
                return nil
            }
            if b == 0x3A && !seenColon { // ':'
                hostEnd = cur
                seenColon = true
            }
            cur = utf8.index(after: cur)
        }
        guard hostEnd > hostStart else { return nil }
        return String(decoding: utf8[hostStart..<hostEnd], as: UTF8.self)
    }

    /// 解析 tracker URL 提取域名：有界缓存 + 纯 ASCII 快路径 + URL/正则兜底
    static func extractTrackerDomain(from tracker: String) -> String {
        guard !tracker.isEmpty else { return noTrackerLabel }
        if let cached = trackerDomainCache.withLock({ $0[tracker] }) {
            return cached
        }

        let resolved: String
        if let fastHost = extractHostFast(from: tracker) {
            resolved = fastHost
        } else if let host = URL(string: tracker)?.host, !host.isEmpty {
            resolved = host
        } else if let range = tracker.range(of: #"^[a-zA-Z0-9+.\-]+://([^/:?#]+)"#, options: .regularExpression),
                  let hostRange = tracker[range].range(of: #"://([^/:?#]+)"#, options: .regularExpression) {
            let afterScheme = tracker[hostRange].dropFirst(3) // 跳过 "://"
            resolved = afterScheme.isEmpty ? noTrackerLabel : String(afterScheme)
        } else {
            resolved = noTrackerLabel
        }

        trackerDomainCache.withLock { cache in
            if cache.count < maxTrackerDomainCacheSize {
                cache[tracker] = resolved
            }
        }
        return resolved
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
    var dhtNodes: Int = 0
    var totalPeerConnections: Int = 0
    var queuedIoJobs: Int = 0
    var readCacheHits: Double = 0.0
    var lastExternalAddressV4: String = ""
    var portOpen: Bool? = nil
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
    var schedulerEnabled: Bool = false
    var scheduleFromHour: Int = 8
    var scheduleFromMinute: Int = 0
    var scheduleToHour: Int = 20
    var scheduleToMinute: Int = 0
    var scheduleDaysMask: Int = 127
    var listenPort: Int = 0
    var upnpEnabled: Bool = false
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

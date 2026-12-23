import Foundation
import os

/// Sanitized performance telemetry logger shared across Main App and Widget Extension.
/// Callers MUST NEVER include server IPs, URLs, credentials, cookies, or torrent names.
enum TorrDeckPerfLog {
    private static let logger = Logger(
        subsystem: "io.github.almightymutsum1.torrdeck",
        category: "TorrDeckPerf"
    )

    static func info(_ message: String) {
        logger.info("\(message, privacy: .public)")
    }

    static func debug(_ message: String) {
        logger.debug("\(message, privacy: .public)")
    }

    static func i(_ message: String) {
        info(message)
    }
}

struct SyncPerfMetrics: Equatable, Sendable {
    var httpMs: Int = 0
    var parseMs: Int = 0
    var mergeMs: Int = 0
    var payloadBytes: Int64 = 0
    var totalTorrents: Int = 0
    var changedTorrents: Int = 0
    var fullUpdate: Bool = false
    var rid: Int = 0

    var totalMs: Int {
        httpMs + parseMs + mergeMs
    }
}

enum TorrentClientError: LocalizedError, Sendable {
    case invalidURL
    case authenticationFailed(String)
    case ipBanned
    case networkError(String)
    case serverError(Int, String)
    case invalidResponse(String)
    case unsupported(String)

    var errorDescription: String? {
        switch self {
        case .invalidURL:
            return "服务器地址无效，请检查 URL 格式"
        case .authenticationFailed(let detail):
            return detail.isEmpty ? "身份验证失败，请检查账号密码" : detail
        case .ipBanned:
            return "IP因登录尝试失败次数过多而被禁止"
        case .networkError(let detail):
            return "网络请求失败: \(detail)"
        case .serverError(let code, let detail):
            return "服务器错误 (\(code)): \(detail)"
        case .invalidResponse(let detail):
            return "数据解析失败: \(detail)"
        case .unsupported(let detail):
            return detail
        }
    }
}

struct AddTorrentRequest: Sendable {
    var urlsText: String = ""
    var torrentFiles: [(filename: String, data: Data)] = []
    var savePath: String = ""
    var category: String = ""
    var tags: [String] = []
    var startPaused: Bool = false
    var skipHashCheck: Bool = false
    var autoTMM: Bool? = nil
    var sequentialDownload: Bool = false
    var firstLastPiecePrio: Bool = false
    var dlLimitBytesPerSec: Int64 = 0
    var upLimitBytesPerSec: Int64 = 0
}

struct SyncDeltaResult: Sendable {
    var fullUpdate: Bool
    var rid: Int
    var version: String
    var torrents: [TorrentItem]
    var removedHashes: [String]
    var updatedTorrents: [String: TorrentItem] = [:]
    var categories: [TorrentCategory]
    var categoriesRemoved: [String]
    var tags: [String]
    var tagsRemoved: [String]
    var transferState: ServerTransferState
    var activeRoute: ServerEndpointRoute = .remote
    var torrentsChanged: Bool = true
    var perfMetrics: SyncPerfMetrics? = nil
}

protocol TorrentClientProtocol: Sendable {
    func testConnection() async throws -> String
    func syncMaindata(reset: Bool) async throws -> SyncDeltaResult
    func syncForWidget() async throws -> SyncDeltaResult
    func invalidateInFlightNormalSync() async
    func addTorrents(_ request: AddTorrentRequest) async throws

    func startTorrents(_ torrents: [TorrentItem]) async throws
    func pauseTorrents(_ torrents: [TorrentItem]) async throws
    func recheckTorrents(_ torrents: [TorrentItem]) async throws
    func reannounceTorrents(_ torrents: [TorrentItem]) async throws
    func deleteTorrents(_ torrents: [TorrentItem], deleteFiles: Bool) async throws

    func renameTorrent(_ torrent: TorrentItem, newName: String) async throws
    func setLocation(_ torrents: [TorrentItem], location: String, moveFiles: Bool) async throws
    func setCategory(_ torrents: [TorrentItem], category: String) async throws
    func createCategory(name: String, savePath: String) async throws
    func editCategory(name: String, savePath: String) async throws
    func removeCategories(_ names: [String]) async throws

    func addTags(_ torrents: [TorrentItem], tags: [String]) async throws
    func removeTags(_ torrents: [TorrentItem], tags: [String]) async throws
    func createTags(_ tags: [String]) async throws
    func deleteTags(_ tags: [String]) async throws

    func setDownloadLimit(_ torrents: [TorrentItem], bytesPerSec: Int64) async throws
    func setUploadLimit(_ torrents: [TorrentItem], bytesPerSec: Int64) async throws
    func setShareLimits(_ torrents: [TorrentItem], ratioLimit: Double, seedingTimeMinutes: Int64) async throws
    func setAutoManagement(_ torrents: [TorrentItem], enabled: Bool) async throws
    func setForceStart(_ torrents: [TorrentItem], enabled: Bool) async throws
    func setSuperSeeding(_ torrents: [TorrentItem], enabled: Bool) async throws
    func toggleSequentialDownload(_ torrents: [TorrentItem]) async throws
    func toggleFirstLastPiecePrio(_ torrents: [TorrentItem]) async throws
    func adjustQueue(_ torrents: [TorrentItem], action: QueueAction) async throws

    func fetchTrackers(for torrent: TorrentItem) async throws -> [TorrentTracker]
    func fetchTrackersBatch(
        for torrents: [TorrentItem],
        maxConcurrency: Int,
        onProgress: (@Sendable (Int, Int) -> Void)?
    ) async throws -> [String: [TorrentTracker]]
    var supportsBatchTrackers: Bool { get async }
    func addTrackers(to torrent: TorrentItem, urls: [String]) async throws
    func editTracker(on torrent: TorrentItem, origUrl: String, newUrl: String, trackerId: Int?) async throws
    func removeTrackers(from torrent: TorrentItem, urls: [String], trackerIds: [Int]) async throws

    func fetchPeers(for torrent: TorrentItem) async throws -> [TorrentPeer]
    func banPeer(ipPort: String) async throws

    func fetchFiles(for torrent: TorrentItem) async throws -> [TorrentFileEntry]
    func setFilesPriority(on torrent: TorrentItem, fileIndices: [Int], priority: Int) async throws

    func exportTorrent(_ torrent: TorrentItem) async throws -> Data
    func toggleAltSpeedLimits() async throws
    func setGlobalSpeedLimits(downloadLimit: Int64, uploadLimit: Int64) async throws
    func testPortConnectivity() async throws -> Bool
    func fetchPreferences() async throws -> ServerPreferences
    func updatePreferences(_ prefs: ServerPreferences) async throws
    func fetchServerLogs(lastKnownId: Int) async throws -> [QbLogEntry]
}

extension TorrentClientProtocol {
    var supportsBatchTrackers: Bool {
        get async { false }
    }

    func syncForWidget() async throws -> SyncDeltaResult {
        try await syncMaindata(reset: true)
    }

    func invalidateInFlightNormalSync() async {}

    func setGlobalSpeedLimits(downloadLimit: Int64, uploadLimit: Int64) async throws {}

    func testPortConnectivity() async throws -> Bool {
        false
    }
}

enum QueueAction: String, Sendable {
    case top
    case up
    case down
    case bottom
}

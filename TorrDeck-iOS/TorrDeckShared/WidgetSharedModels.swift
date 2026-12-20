import Foundation
import SwiftUI

enum TorrDeckWidgetConstants {
    static let defaultAppGroupID = "group.io.github.almightymutsum1.torrdeck"
    static let overviewWidgetKind = "TorrDeckOverviewWidget"
    static let serverWidgetKind = "TorrDeckServerWidget"
    static let snapshotStorageKey = "torrdeck.widget.dashboardSnapshot.v1"
    static let snapshotFileName = "widget_dashboard_snapshot_v1.json"
    static let urlScheme = "torrdeck"

    static var overviewURL: URL {
        URL(string: "\(urlScheme)://overview")!
    }

    static var torrentsURL: URL {
        URL(string: "\(urlScheme)://torrents")!
    }

    static func serverURL(id: UUID) -> URL {
        URL(string: "\(urlScheme)://server/\(id.uuidString)")!
    }

    static func parseDeepLink(_ url: URL) -> WidgetDeepLinkTarget? {
        guard url.scheme?.lowercased() == urlScheme else { return nil }
        let host = url.host?.lowercased() ?? ""
        switch host {
        case "overview", "":
            return .overview
        case "torrents":
            return .torrents
        case "server":
            let rawID = url.pathComponents.dropFirst().first ?? ""
            if let uuid = UUID(uuidString: rawID) {
                return .server(uuid)
            }
            return .overview
        default:
            return nil
        }
    }
}

enum WidgetDeepLinkTarget: Equatable, Sendable {
    case overview
    case torrents
    case server(UUID)
}

enum WidgetClientKind: String, Codable, Hashable, Sendable {
    case qbittorrent = "qb"
    case transmission = "tr"

    var displayName: String {
        switch self {
        case .qbittorrent: "qBittorrent"
        case .transmission: "Transmission"
        }
    }

    var shortBadge: String {
        switch self {
        case .qbittorrent: "qB"
        case .transmission: "TR"
        }
    }

    var assetImageName: String {
        switch self {
        case .qbittorrent: "qbittorrent"
        case .transmission: "transmission"
        }
    }
}

struct WidgetActiveTorrentSnapshot: Identifiable, Codable, Hashable, Sendable {
    var id: String
    var name: String
    var progress: Double
    var dlSpeed: Int64
    var upSpeed: Int64
    var isDownloading: Bool
}

struct WidgetServerSnapshot: Identifiable, Codable, Hashable, Sendable {
    var id: UUID
    var name: String
    var clientKind: WidgetClientKind
    var isDefault: Bool
    var sortOrder: Int
    var isConnected: Bool
    var isConnecting: Bool
    var statusText: String
    var version: String
    var dlSpeed: Int64
    var upSpeed: Int64
    var dlSessionBytes: Int64
    var upSessionBytes: Int64
    var freeSpaceOnDisk: Int64
    var useAltSpeedLimits: Bool
    var totalTorrentCount: Int
    var activeTorrentCount: Int
    var downloadingCount: Int
    var seedingCount: Int
    var pausedCount: Int
    var erroredCount: Int

    var statusShortLabel: String {
        if isConnected { return "在线" }
        if isConnecting { return "连接中" }
        return "离线"
    }
}

struct WidgetDashboardSnapshot: Codable, Hashable, Sendable {
    var updatedAt: Date
    var accentHex: String
    var totalDownloadSpeed: Int64
    var totalUploadSpeed: Int64
    var totalSessionDownloaded: Int64
    var totalSessionUploaded: Int64
    var totalFreeSpaceOnDisk: Int64
    var totalTorrentCount: Int
    var activeTorrentCount: Int
    var downloadingCount: Int
    var seedingCount: Int
    var pausedCount: Int
    var erroredCount: Int
    var onlineServerCount: Int
    var totalServerCount: Int
    var servers: [WidgetServerSnapshot]
    var topActiveTorrents: [WidgetActiveTorrentSnapshot]

    var hasServers: Bool {
        totalServerCount > 0 && !servers.isEmpty
    }

    func resolvedServer(matching id: UUID?) -> WidgetServerSnapshot? {
        if let id, let matched = servers.first(where: { $0.id == id }) {
            return matched
        }
        return servers.first(where: \.isDefault) ?? servers.first
    }

    static let empty = WidgetDashboardSnapshot(
        updatedAt: Date(),
        accentHex: "#0A84FF",
        totalDownloadSpeed: 0,
        totalUploadSpeed: 0,
        totalSessionDownloaded: 0,
        totalSessionUploaded: 0,
        totalFreeSpaceOnDisk: 0,
        totalTorrentCount: 0,
        activeTorrentCount: 0,
        downloadingCount: 0,
        seedingCount: 0,
        pausedCount: 0,
        erroredCount: 0,
        onlineServerCount: 0,
        totalServerCount: 0,
        servers: [],
        topActiveTorrents: []
    )

    static let placeholder: WidgetDashboardSnapshot = {
        let nasID = UUID(uuidString: "11111111-2222-3333-4444-555555555555")!
        let boxID = UUID(uuidString: "66666666-7777-8888-9999-AAAAAAAAAAAA")!
        return WidgetDashboardSnapshot(
            updatedAt: Date(),
            accentHex: "#0A84FF",
            totalDownloadSpeed: 50_960_793,
            totalUploadSpeed: 20_132_659,
            totalSessionDownloaded: 38_654_705_664,
            totalSessionUploaded: 92_341_796_864,
            totalFreeSpaceOnDisk: 4_617_948_836_659,
            totalTorrentCount: 128,
            activeTorrentCount: 6,
            downloadingCount: 2,
            seedingCount: 94,
            pausedCount: 32,
            erroredCount: 0,
            onlineServerCount: 2,
            totalServerCount: 2,
            servers: [
                WidgetServerSnapshot(
                    id: nasID,
                    name: "家庭 NAS",
                    clientKind: .qbittorrent,
                    isDefault: true,
                    sortOrder: 0,
                    isConnected: true,
                    isConnecting: false,
                    statusText: "已连接 (v5.0.4)",
                    version: "v5.0.4",
                    dlSpeed: 38_377_881,
                    upSpeed: 6_815_744,
                    dlSessionBytes: 24_696_061_952,
                    upSessionBytes: 31_138_512_896,
                    freeSpaceOnDisk: 3_518_437_208_883,
                    useAltSpeedLimits: false,
                    totalTorrentCount: 86,
                    activeTorrentCount: 4,
                    downloadingCount: 2,
                    seedingCount: 62,
                    pausedCount: 22,
                    erroredCount: 0
                ),
                WidgetServerSnapshot(
                    id: boxID,
                    name: "保种服务器",
                    clientKind: .transmission,
                    isDefault: false,
                    sortOrder: 1,
                    isConnected: true,
                    isConnecting: false,
                    statusText: "已连接 (4.0.6)",
                    version: "4.0.6",
                    dlSpeed: 12_582_912,
                    upSpeed: 13_316_915,
                    dlSessionBytes: 13_958_643_712,
                    upSessionBytes: 61_203_283_968,
                    freeSpaceOnDisk: 1_099_511_627_776,
                    useAltSpeedLimits: false,
                    totalTorrentCount: 42,
                    activeTorrentCount: 2,
                    downloadingCount: 0,
                    seedingCount: 32,
                    pausedCount: 10,
                    erroredCount: 0
                )
            ],
            topActiveTorrents: [
                WidgetActiveTorrentSnapshot(
                    id: "sample-1",
                    name: "Ubuntu-26.04-Desktop-arm64.iso",
                    progress: 0.74,
                    dlSpeed: 38_377_881,
                    upSpeed: 2_097_152,
                    isDownloading: true
                ),
                WidgetActiveTorrentSnapshot(
                    id: "sample-2",
                    name: "Debian-13.2-amd64-dvd-1.iso",
                    progress: 1.0,
                    dlSpeed: 0,
                    upSpeed: 13_316_915,
                    isDownloading: false
                )
            ]
        )
    }()
}

enum WidgetFormatters {
    private static let units = ["B", "KB", "MB", "GB", "TB", "PB"]
    private static let compactUnits = ["B", "K", "M", "G", "T", "P"]

    static func bytes(_ value: Int64) -> String {
        formatBinary(value, unitLabels: units, spaceBeforeUnit: true)
    }

    static func compactBytes(_ value: Int64) -> String {
        formatBinary(value, unitLabels: compactUnits, spaceBeforeUnit: false)
    }

    static func speed(_ bytesPerSec: Int64) -> String {
        if bytesPerSec <= 0 { return "0 B/s" }
        return "\(bytes(bytesPerSec))/s"
    }

    static func compactSpeed(_ bytesPerSec: Int64) -> String {
        if bytesPerSec <= 0 { return "0B/s" }
        return "\(compactBytes(bytesPerSec))/s"
    }

    private static func formatBinary(_ value: Int64, unitLabels: [String], spaceBeforeUnit: Bool) -> String {
        let clamped = max(0, value)
        if clamped < 1024 {
            let sep = spaceBeforeUnit ? " " : ""
            return "\(clamped)\(sep)\(unitLabels[0])"
        }
        var scaled = Double(clamped)
        var unitIndex = 0
        while scaled >= 1024.0 && unitIndex < unitLabels.count - 1 {
            scaled /= 1024.0
            unitIndex += 1
        }
        let sep = spaceBeforeUnit ? " " : ""
        let numberText: String
        if scaled >= 100 {
            numberText = String(format: "%.0f", scaled)
        } else if scaled >= 10 {
            numberText = String(format: "%.1f", scaled)
        } else {
            numberText = String(format: "%.2f", scaled)
        }
        return "\(numberText)\(sep)\(unitLabels[unitIndex])"
    }

    static func timeShort(_ date: Date) -> String {
        let timestamp = date.timeIntervalSince1970
        guard timestamp.isFinite, abs(timestamp) <= 253_402_300_800 else { return "--:--" }
        let comps = Calendar.autoupdatingCurrent.dateComponents([.hour, .minute], from: date)
        guard let hour = comps.hour, let minute = comps.minute,
              (0...23).contains(hour), (0...59).contains(minute) else {
            return "--:--"
        }
        return String(format: "%02d:%02d", hour, minute)
    }

    static func accentColor(hex: String) -> Color {
        var cleaned = hex.trimmingCharacters(in: .whitespacesAndNewlines)
        if cleaned.hasPrefix("#") { cleaned.removeFirst() }
        guard cleaned.count == 6, let value = UInt64(cleaned, radix: 16) else {
            return .blue
        }
        let r = Double((value >> 16) & 0xFF) / 255.0
        let g = Double((value >> 8) & 0xFF) / 255.0
        let b = Double(value & 0xFF) / 255.0
        return Color(red: r, green: g, blue: b)
    }
}

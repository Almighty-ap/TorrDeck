import Darwin
import Foundation
import os

struct CachedServerSnapshot: Sendable {
    let serverID: UUID
    let serverType: ServerType
    let savedAtEpochMs: Int64
    let torrents: [TorrentItem]
    let transferState: ServerTransferState
    let categories: [TorrentCategory]
    let tags: [String]

    init(
        serverID: UUID,
        serverType: ServerType? = nil,
        savedAtEpochMs: Int64,
        torrents: [TorrentItem],
        transferState: ServerTransferState,
        categories: [TorrentCategory],
        tags: [String]
    ) {
        self.serverID = serverID
        self.serverType = serverType ?? torrents.first?.serverType ?? .qbittorrent
        self.savedAtEpochMs = savedAtEpochMs
        self.torrents = torrents
        self.transferState = transferState
        self.categories = categories
        self.tags = tags
    }
}

/// Compact, sanitized Stale-While-Revalidate (SWR) binary snapshot cache for instant cold-start list display.
///
/// Main App ONLY (excluded from Widget Extension).
///
/// Security & durability invariants:
/// - Stored under `<Caches>/torrdeck_snapshots/<serverID>.bin` (or an injected custom `directoryURL`).
/// - NEVER persists server URLs, credentials, cookies, custom headers, raw `tracker` URLs (which may
///   contain PT passkeys), `magnetUri`, or `comment`.
/// - Persists only safe `trackerDomain` and redacts `errorString` via `AppLogger.redactCredentials`.
/// - Writes atomically via temp file + POSIX `rename` (zero torn reads, zero main-thread dependency).
/// - Corrupt, truncated, version-mismatched, or `serverID`-mismatched files are silently deleted.
/// - Fully immutable & lock-free (`Sendable`), safe for parallel multi-server reads.
final class TorrentSnapshotCache: Sendable {
    struct WriteToken: Sendable, Equatable {
        let serverEpoch: UInt64
        let globalEpoch: UInt64
    }

    private struct EpochState: Sendable {
        var perServer: [UUID: UInt64] = [:]
        var global: UInt64 = 0
        var pendingDestructiveOps: Int = 0
    }

    private static let magic: UInt32 = 0x54445343 // "TDSC"
    private static let schemaVersion: UInt32 = 2
    private static let fileExtension = ".bin"
    private static let tmpExtension = ".tmp"
    private static let staleTmpAgeSeconds: TimeInterval = 300

    private static let maxTorrents = 200_000
    private static let maxCollection = 100_000
    private static let maxStringBytes = 1_048_576
    private static let maxTagsPerTorrent = 4_096

    private static let flagHasTrNumericID: UInt16 = 1 << 0
    private static let flagAutoTmm: UInt16 = 1 << 1
    private static let flagForceStart: UInt16 = 1 << 2
    private static let flagSuperSeeding: UInt16 = 1 << 3
    private static let flagSequentialDownload: UInt16 = 1 << 4
    private static let flagFirstLastPiecePrio: UInt16 = 1 << 5
    private static let flagTrackerWarning: UInt16 = 1 << 6
    private static let flagTrackerError: UInt16 = 1 << 7
    private static let flagOtherAnnounceError: UInt16 = 1 << 8
    private static let flagIsTransmission: UInt16 = 1 << 9

    private static let stateByRawValue: [String: TorrentUnifiedState] = {
        var map: [String: TorrentUnifiedState] = [:]
        map.reserveCapacity(TorrentUnifiedState.allCases.count)
        for state in TorrentUnifiedState.allCases {
            map[state.rawValue] = state
        }
        return map
    }()

    let directoryURL: URL
    private let ioQueue = DispatchQueue(label: "com.torrdeck.snapshotCache.io", qos: .utility)
    private let epochState = OSAllocatedUnfairLock(initialState: EpochState())

    init(directoryURL: URL? = nil) {
        if let directoryURL {
            self.directoryURL = directoryURL
        } else {
            let base = FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask).first
                ?? FileManager.default.temporaryDirectory
            self.directoryURL = base.appendingPathComponent("torrdeck_snapshots", isDirectory: true)
        }
    }

    func snapshotFileURL(for serverID: UUID) -> URL {
        let safeKey = Self.sanitizeFileKey(serverID.uuidString)
        return directoryURL.appendingPathComponent("\(safeKey)\(Self.fileExtension)", isDirectory: false)
    }

    func captureWriteToken(for serverID: UUID) -> WriteToken {
        epochState.withLock { state in
            WriteToken(
                serverEpoch: state.perServer[serverID] ?? 0,
                globalEpoch: state.global
            )
        }
    }

    private func isTokenCurrent(_ token: WriteToken, for serverID: UUID) -> Bool {
        epochState.withLock { state in
            state.global == token.globalEpoch && (state.perServer[serverID] ?? 0) == token.serverEpoch
        }
    }

    func invalidateServer(_ serverID: UUID) {
        epochState.withLock { state in
            state.perServer[serverID, default: 0] &+= 1
        }
    }

    func invalidateAll() {
        epochState.withLock { state in
            state.global &+= 1
        }
    }

    func drainPendingIO() async {
        await withCheckedContinuation { (continuation: CheckedContinuation<Void, Never>) in
            ioQueue.async {
                continuation.resume()
            }
        }
    }

    func saveSnapshot(_ snapshot: CachedServerSnapshot, token: WriteToken? = nil) -> Bool {
        let effectiveToken = token ?? captureWriteToken(for: snapshot.serverID)
        guard !Task.isCancelled, isTokenCurrent(effectiveToken, for: snapshot.serverID) else {
            return false
        }

        let fm = FileManager.default
        do {
            try fm.createDirectory(at: directoryURL, withIntermediateDirectories: true)
        } catch {
            return false
        }

        let encoded = Self.encode(snapshot)
        guard !Task.isCancelled, isTokenCurrent(effectiveToken, for: snapshot.serverID) else {
            return false
        }

        let targetURL = snapshotFileURL(for: snapshot.serverID)
        let safeKey = Self.sanitizeFileKey(snapshot.serverID.uuidString)
        let tmpURL = directoryURL.appendingPathComponent("\(safeKey).\(UUID().uuidString)\(Self.tmpExtension)", isDirectory: false)

        defer {
            if fm.fileExists(atPath: tmpURL.path) {
                try? fm.removeItem(at: tmpURL)
            }
        }

        do {
            try encoded.write(to: tmpURL, options: [])
        } catch {
            return false
        }

        return ioQueue.sync {
            guard !Task.isCancelled, isTokenCurrent(effectiveToken, for: snapshot.serverID) else {
                return false
            }
            let localFM = FileManager.default
            do {
                if rename(tmpURL.path, targetURL.path) == 0 {
                    return true
                }
                if localFM.fileExists(atPath: targetURL.path) {
                    _ = try localFM.replaceItemAt(targetURL, withItemAt: tmpURL)
                } else {
                    try localFM.moveItem(at: tmpURL, to: targetURL)
                }
                return true
            } catch {
                return false
            }
        }
    }

    func loadSnapshot(serverID: UUID) -> CachedServerSnapshot? {
        if epochState.withLock({ $0.pendingDestructiveOps > 0 }) {
            ioQueue.sync {}
        }
        let readToken = captureWriteToken(for: serverID)
        let fileURL = snapshotFileURL(for: serverID)
        let fm = FileManager.default
        guard fm.fileExists(atPath: fileURL.path) else {
            return nil
        }

        do {
            let data = try Data(contentsOf: fileURL, options: .mappedIfSafe)
            return try Self.decode(data, expectedServerID: serverID)
        } catch {
            ioQueue.sync {
                if isTokenCurrent(readToken, for: serverID) {
                    try? FileManager.default.removeItem(at: fileURL)
                }
            }
            return nil
        }
    }

    func deleteSnapshot(serverID: UUID) {
        invalidateServer(serverID)
        let fileURL = snapshotFileURL(for: serverID)
        ioQueue.sync {
            try? FileManager.default.removeItem(at: fileURL)
        }
    }

    func enqueueDeleteSnapshot(serverID: UUID) {
        epochState.withLock { state in
            state.perServer[serverID, default: 0] &+= 1
            state.pendingDestructiveOps += 1
        }
        let fileURL = snapshotFileURL(for: serverID)
        ioQueue.async { [self] in
            defer {
                epochState.withLock { state in
                    state.pendingDestructiveOps = max(0, state.pendingDestructiveOps - 1)
                }
            }
            try? FileManager.default.removeItem(at: fileURL)
        }
    }

    func enqueueClearAllSnapshots() {
        epochState.withLock { state in
            state.global &+= 1
            state.pendingDestructiveOps += 1
        }
        ioQueue.async { [self] in
            defer {
                epochState.withLock { state in
                    state.pendingDestructiveOps = max(0, state.pendingDestructiveOps - 1)
                }
            }
            pruneSnapshotsLocked(validServerIDs: [])
        }
    }

    func pruneSnapshots(validServerIDs: Set<UUID>) {
        ioQueue.sync {
            pruneSnapshotsLocked(validServerIDs: validServerIDs)
        }
    }

    private func pruneSnapshotsLocked(validServerIDs: Set<UUID>) {
        let fm = FileManager.default
        var isDir: ObjCBool = false
        guard fm.fileExists(atPath: directoryURL.path, isDirectory: &isDir), isDir.boolValue else {
            return
        }
        let allowedNames = Set(validServerIDs.map { "\(Self.sanitizeFileKey($0.uuidString))\(Self.fileExtension)" })
        guard let children = try? fm.contentsOfDirectory(
            at: directoryURL,
            includingPropertiesForKeys: [.isRegularFileKey, .contentModificationDateKey],
            options: []
        ) else {
            return
        }
        let staleTmpCutoff = Date().addingTimeInterval(-Self.staleTmpAgeSeconds)
        for child in children {
            let values = try? child.resourceValues(forKeys: [.isRegularFileKey, .contentModificationDateKey])
            guard values?.isRegularFile == true else { continue }
            let fileName = child.lastPathComponent
            if fileName.hasSuffix(Self.fileExtension) {
                if !allowedNames.contains(fileName) {
                    try? fm.removeItem(at: child)
                }
            } else if fileName.hasSuffix(Self.tmpExtension) {
                // Never delete active `.tmp` files created by concurrent saveSnapshot calls;
                // only reclaim orphaned `.tmp` files older than 5 minutes.
                if let modified = values?.contentModificationDate, modified < staleTmpCutoff {
                    try? fm.removeItem(at: child)
                }
            }
        }
    }

    // MARK: - Binary Encoding

    private static func encode(_ snapshot: CachedServerSnapshot) -> Data {
        var writer = BinaryWriter(estimatedCapacity: 512 + snapshot.torrents.count * 280)

        writer.writeUInt32(magic)
        writer.writeUInt32(schemaVersion)
        writer.writeString(snapshot.serverID.uuidString)
        writer.writeString(snapshot.serverType.rawValue)
        writer.writeInt64(snapshot.savedAtEpochMs)

        // ServerTransferState
        let tr = snapshot.transferState
        writer.writeInt64(tr.dlInfoSpeed)
        writer.writeInt64(tr.upInfoSpeed)
        writer.writeInt64(tr.dlInfoData)
        writer.writeInt64(tr.upInfoData)
        writer.writeInt64(tr.alltimeDl)
        writer.writeInt64(tr.alltimeUl)
        writer.writeInt64(tr.freeSpaceOnDisk)
        writer.writeInt64(tr.dlRateLimit)
        writer.writeInt64(tr.upRateLimit)
        writer.writeBool(tr.useAltSpeedLimits)
        writer.writeString(tr.connectionStatus)

        // Categories
        writer.writeInt32(Int32(clamping: snapshot.categories.count))
        for cat in snapshot.categories {
            writer.writeString(cat.name)
            writer.writeString(cat.savePath)
        }

        // Tags
        writer.writeInt32(Int32(clamping: snapshot.tags.count))
        for tag in snapshot.tags {
            writer.writeString(tag)
        }

        // Torrents (sanitized: NO raw tracker URL, NO magnetUri, NO comment, redacted errorString)
        writer.writeInt32(Int32(clamping: snapshot.torrents.count))
        for t in snapshot.torrents {
            writer.writeString(t.hash)
            var flags: UInt16 = 0
            if t.trNumericID != nil { flags |= flagHasTrNumericID }
            if t.autoTmm { flags |= flagAutoTmm }
            if t.forceStart { flags |= flagForceStart }
            if t.superSeeding { flags |= flagSuperSeeding }
            if t.sequentialDownload { flags |= flagSequentialDownload }
            if t.firstLastPiecePrio { flags |= flagFirstLastPiecePrio }
            if t.hasTrackerWarning { flags |= flagTrackerWarning }
            if t.hasTrackerError { flags |= flagTrackerError }
            if t.hasOtherAnnounceError { flags |= flagOtherAnnounceError }
            if t.serverType == .transmission { flags |= flagIsTransmission }
            writer.writeUInt16(flags)
            if let trId = t.trNumericID {
                writer.writeInt32(Int32(clamping: trId))
            }

            writer.writeString(t.name)
            writer.writeInt64(t.size)
            writer.writeInt64(t.totalSize)
            writer.writeDouble(t.progress)
            writer.writeString(t.state.rawValue)
            writer.writeString(t.rawState)
            writer.writeInt64(t.dlSpeed)
            writer.writeInt64(t.upSpeed)
            writer.writeInt64(t.eta)
            writer.writeDouble(t.ratio)
            writer.writeString(t.category)
            writer.writeInt32(Int32(clamping: t.tags.count))
            for tag in t.tags {
                writer.writeString(tag)
            }
            writer.writeString(t.savePath)
            writer.writeString(t.contentPath)
            writer.writeString(t.trackerDomain)
            writer.writeInt32(Int32(clamping: t.trackersCount))
            writer.writeInt32(Int32(clamping: t.numSeeds))
            writer.writeInt32(Int32(clamping: t.numComplete))
            writer.writeInt32(Int32(clamping: t.numLeechs))
            writer.writeInt32(Int32(clamping: t.numIncomplete))
            writer.writeInt64(t.downloaded)
            writer.writeInt64(t.uploaded)
            writer.writeInt64(t.amountLeft)
            writer.writeInt64(t.addedOn)
            writer.writeInt64(t.completionOn)
            writer.writeInt64(t.lastActivity)
            writer.writeInt64(t.timeActive)
            writer.writeInt64(t.seedingTime)
            writer.writeDouble(t.availability)
            writer.writeInt32(Int32(clamping: t.priority))
            writer.writeInt64(t.dlLimit)
            writer.writeInt64(t.upLimit)
            writer.writeDouble(t.ratioLimit)
            writer.writeInt64(t.seedingTimeLimit)
            let safeError = t.errorString.isEmpty ? "" : AppLogger.redactCredentials(t.errorString)
            writer.writeString(safeError)
        }

        return writer.data
    }

    // MARK: - Binary Decoding

    private enum DecodeError: Error {
        case invalidHeader
        case serverIDMismatch
        case limitExceeded
        case truncated
    }

    private static func decode(_ data: Data, expectedServerID: UUID) throws -> CachedServerSnapshot {
        try data.withUnsafeBytes { rawBuffer in
            let bytes = rawBuffer.bindMemory(to: UInt8.self)
            var reader = BinaryReader(bytes: bytes)

            let readMagic = try reader.readUInt32()
            let readVersion = try reader.readUInt32()
            guard readMagic == magic, readVersion == schemaVersion else {
                throw DecodeError.invalidHeader
            }

            let serverIDString = try reader.readString(maxBytes: maxStringBytes)
            guard let parsedUUID = UUID(uuidString: serverIDString), parsedUUID == expectedServerID else {
                throw DecodeError.serverIDMismatch
            }
            let serverTypeRaw = try reader.readString(maxBytes: maxStringBytes)
            guard let snapshotServerType = ServerType(rawValue: serverTypeRaw) else {
                throw DecodeError.invalidHeader
            }
            let savedAtEpochMs = try reader.readInt64()

            let transferState = ServerTransferState(
                dlInfoSpeed: try reader.readInt64(),
                upInfoSpeed: try reader.readInt64(),
                dlInfoData: try reader.readInt64(),
                upInfoData: try reader.readInt64(),
                alltimeDl: try reader.readInt64(),
                alltimeUl: try reader.readInt64(),
                freeSpaceOnDisk: try reader.readInt64(),
                dlRateLimit: try reader.readInt64(),
                upRateLimit: try reader.readInt64(),
                useAltSpeedLimits: try reader.readBool(),
                connectionStatus: try reader.readString(maxBytes: maxStringBytes)
            )

            let catCount = try reader.readBoundedCount(max: maxCollection)
            var categories: [TorrentCategory] = []
            categories.reserveCapacity(catCount)
            for _ in 0..<catCount {
                let name = try reader.readString(maxBytes: maxStringBytes)
                let savePath = try reader.readString(maxBytes: maxStringBytes)
                categories.append(TorrentCategory(name: name, savePath: savePath))
            }

            let tagCount = try reader.readBoundedCount(max: maxCollection)
            var tags: [String] = []
            tags.reserveCapacity(tagCount)
            for _ in 0..<tagCount {
                tags.append(try reader.readString(maxBytes: maxStringBytes))
            }

            let torrentCount = try reader.readBoundedCount(max: maxTorrents)
            var torrents: [TorrentItem] = []
            torrents.reserveCapacity(torrentCount)
            let canonicalServerIDString = parsedUUID.uuidString

            for _ in 0..<torrentCount {
                let hash = try reader.readString(maxBytes: maxStringBytes)
                let flags = try reader.readUInt16()
                let trNumericID: Int? = (flags & flagHasTrNumericID) != 0 ? Int(try reader.readInt32()) : nil
                let serverType: ServerType = (flags & flagIsTransmission) != 0 ? .transmission : .qbittorrent

                let name = try reader.readString(maxBytes: maxStringBytes)
                let size = try reader.readInt64()
                let totalSize = try reader.readInt64()
                let progress = try reader.readDouble()
                let stateRaw = try reader.readString(maxBytes: maxStringBytes)
                let rawState = try reader.readString(maxBytes: maxStringBytes)
                let dlSpeed = try reader.readInt64()
                let upSpeed = try reader.readInt64()
                let eta = try reader.readInt64()
                let ratio = try reader.readDouble()
                let category = try reader.readString(maxBytes: maxStringBytes)

                let itemTagCount = try reader.readBoundedCount(max: maxTagsPerTorrent)
                var itemTags: [String] = []
                if itemTagCount > 0 {
                    itemTags.reserveCapacity(itemTagCount)
                    for _ in 0..<itemTagCount {
                        itemTags.append(try reader.readString(maxBytes: maxStringBytes))
                    }
                }

                let savePath = try reader.readString(maxBytes: maxStringBytes)
                let contentPath = try reader.readString(maxBytes: maxStringBytes)
                let trackerDomainRaw = try reader.readString(maxBytes: maxStringBytes)
                let trackersCount = Int(try reader.readInt32())
                let numSeeds = Int(try reader.readInt32())
                let numComplete = Int(try reader.readInt32())
                let numLeechs = Int(try reader.readInt32())
                let numIncomplete = Int(try reader.readInt32())
                let downloaded = try reader.readInt64()
                let uploaded = try reader.readInt64()
                let amountLeft = try reader.readInt64()
                let addedOn = try reader.readInt64()
                let completionOn = try reader.readInt64()
                let lastActivity = try reader.readInt64()
                let timeActive = try reader.readInt64()
                let seedingTime = try reader.readInt64()
                let availability = try reader.readDouble()
                let priority = Int(try reader.readInt32())
                let dlLimit = try reader.readInt64()
                let upLimit = try reader.readInt64()
                let ratioLimit = try reader.readDouble()
                let seedingTimeLimit = try reader.readInt64()
                let errorString = try reader.readString(maxBytes: maxStringBytes)

                torrents.append(
                    TorrentItem(
                        id: "\(canonicalServerIDString)::\(hash)",
                        serverID: parsedUUID,
                        serverType: serverType,
                        trNumericID: trNumericID,
                        hash: hash,
                        name: name,
                        size: size,
                        totalSize: totalSize,
                        progress: progress,
                        state: stateByRawValue[stateRaw] ?? .unknown,
                        rawState: rawState,
                        dlSpeed: dlSpeed,
                        upSpeed: upSpeed,
                        eta: eta,
                        ratio: ratio,
                        category: category,
                        tags: itemTags,
                        savePath: savePath,
                        contentPath: contentPath,
                        tracker: "",
                        trackersCount: trackersCount,
                        numSeeds: numSeeds,
                        numComplete: numComplete,
                        numLeechs: numLeechs,
                        numIncomplete: numIncomplete,
                        downloaded: downloaded,
                        uploaded: uploaded,
                        amountLeft: amountLeft,
                        addedOn: addedOn,
                        completionOn: completionOn,
                        lastActivity: lastActivity,
                        timeActive: timeActive,
                        seedingTime: seedingTime,
                        availability: availability,
                        priority: priority,
                        autoTmm: (flags & flagAutoTmm) != 0,
                        forceStart: (flags & flagForceStart) != 0,
                        superSeeding: (flags & flagSuperSeeding) != 0,
                        sequentialDownload: (flags & flagSequentialDownload) != 0,
                        firstLastPiecePrio: (flags & flagFirstLastPiecePrio) != 0,
                        dlLimit: dlLimit,
                        upLimit: upLimit,
                        ratioLimit: ratioLimit,
                        seedingTimeLimit: seedingTimeLimit,
                        magnetUri: "",
                        comment: "",
                        errorString: errorString,
                        inlineTrackers: [],
                        inlinePeers: [],
                        inlineFiles: [],
                        trackerDomain: trackerDomainRaw.isEmpty ? "无 Tracker" : trackerDomainRaw,
                        hasTrackerWarning: (flags & flagTrackerWarning) != 0,
                        hasTrackerError: (flags & flagTrackerError) != 0,
                        hasOtherAnnounceError: (flags & flagOtherAnnounceError) != 0
                    )
                )
            }

            return CachedServerSnapshot(
                serverID: parsedUUID,
                serverType: snapshotServerType,
                savedAtEpochMs: savedAtEpochMs,
                torrents: torrents,
                transferState: transferState,
                categories: categories,
                tags: tags
            )
        }
    }

    private static func sanitizeFileKey(_ raw: String) -> String {
        var out = ""
        out.reserveCapacity(raw.utf8.count)
        for ch in raw {
            if ch.isASCII && (ch.isLetter || ch.isNumber || ch == "-" || ch == "_") {
                out.append(ch)
            } else {
                out.append("_")
            }
        }
        return out.isEmpty ? "server" : out
    }

    // MARK: - Low-Level Binary Primitives

    private struct BinaryWriter {
        var data: Data

        init(estimatedCapacity: Int) {
            self.data = Data()
            self.data.reserveCapacity(estimatedCapacity)
        }

        mutating func writeBool(_ value: Bool) {
            data.append(value ? 1 : 0)
        }

        mutating func writeUInt16(_ value: UInt16) {
            data.append(UInt8((value >> 8) & 0xFF))
            data.append(UInt8(value & 0xFF))
        }

        mutating func writeUInt32(_ value: UInt32) {
            data.append(UInt8((value >> 24) & 0xFF))
            data.append(UInt8((value >> 16) & 0xFF))
            data.append(UInt8((value >> 8) & 0xFF))
            data.append(UInt8(value & 0xFF))
        }

        mutating func writeInt32(_ value: Int32) {
            writeUInt32(UInt32(bitPattern: value))
        }

        mutating func writeUInt64(_ value: UInt64) {
            data.append(UInt8((value >> 56) & 0xFF))
            data.append(UInt8((value >> 48) & 0xFF))
            data.append(UInt8((value >> 40) & 0xFF))
            data.append(UInt8((value >> 32) & 0xFF))
            data.append(UInt8((value >> 24) & 0xFF))
            data.append(UInt8((value >> 16) & 0xFF))
            data.append(UInt8((value >> 8) & 0xFF))
            data.append(UInt8(value & 0xFF))
        }

        mutating func writeInt64(_ value: Int64) {
            writeUInt64(UInt64(bitPattern: value))
        }

        mutating func writeDouble(_ value: Double) {
            writeUInt64(value.bitPattern)
        }

        mutating func writeString(_ value: String) {
            let utf8 = value.utf8
            let count = utf8.count
            writeInt32(Int32(clamping: count))
            if count > 0 {
                data.append(contentsOf: utf8)
            }
        }
    }

    private struct BinaryReader {
        let bytes: UnsafeBufferPointer<UInt8>
        var offset: Int = 0

        mutating func readBool() throws -> Bool {
            guard bytes.count - offset >= 1 else { throw DecodeError.truncated }
            let v = bytes[offset]
            offset += 1
            return v != 0
        }

        mutating func readUInt16() throws -> UInt16 {
            guard bytes.count - offset >= 2 else { throw DecodeError.truncated }
            let v = (UInt16(bytes[offset]) << 8) | UInt16(bytes[offset + 1])
            offset += 2
            return v
        }

        mutating func readUInt32() throws -> UInt32 {
            guard bytes.count - offset >= 4 else { throw DecodeError.truncated }
            let v = (UInt32(bytes[offset]) << 24)
                | (UInt32(bytes[offset + 1]) << 16)
                | (UInt32(bytes[offset + 2]) << 8)
                | UInt32(bytes[offset + 3])
            offset += 4
            return v
        }

        mutating func readInt32() throws -> Int32 {
            Int32(bitPattern: try readUInt32())
        }

        mutating func readUInt64() throws -> UInt64 {
            guard bytes.count - offset >= 8 else { throw DecodeError.truncated }
            let hi = (UInt64(bytes[offset]) << 56)
                | (UInt64(bytes[offset + 1]) << 48)
                | (UInt64(bytes[offset + 2]) << 40)
                | (UInt64(bytes[offset + 3]) << 32)
            let lo = (UInt64(bytes[offset + 4]) << 24)
                | (UInt64(bytes[offset + 5]) << 16)
                | (UInt64(bytes[offset + 6]) << 8)
                | UInt64(bytes[offset + 7])
            offset += 8
            return hi | lo
        }

        mutating func readInt64() throws -> Int64 {
            Int64(bitPattern: try readUInt64())
        }

        mutating func readDouble() throws -> Double {
            Double(bitPattern: try readUInt64())
        }

        mutating func readBoundedCount(max: Int) throws -> Int {
            let raw = Int(try readInt32())
            guard raw >= 0 && raw <= max else { throw DecodeError.limitExceeded }
            return raw
        }

        mutating func readString(maxBytes: Int) throws -> String {
            let byteCount = try readBoundedCount(max: maxBytes)
            guard byteCount > 0 else { return "" }
            guard bytes.count - offset >= byteCount else { throw DecodeError.truncated }
            let slice = bytes[offset..<(offset + byteCount)]
            offset += byteCount
            return String(decoding: slice, as: UTF8.self)
        }
    }
}

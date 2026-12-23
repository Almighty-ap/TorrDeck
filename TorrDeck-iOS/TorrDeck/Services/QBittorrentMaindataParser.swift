import Foundation

struct ParsedMaindata: Sendable {
    let rid: Int?
    let fullUpdate: Bool?
    let torrents: [String: TorrentItem]
    let removedHashes: [String]
    let incompleteNewHashes: Set<String>
    let torrentsChanged: Bool
    let categories: [String: TorrentCategory]
    let categoriesChanged: Bool
    let categoriesRemoved: [String]
    let tagsAdded: [String]
    let tagsRemoved: [String]
    let serverState: ServerTransferState?
    let parsedTorrentEntries: Int

    var ridSelfHealRequired: Bool {
        let effectiveFull = fullUpdate ?? (rid == 1)
        return !effectiveFull && !incompleteNewHashes.isEmpty
    }
}

struct ParsedTorrentsInfoTrackers: Sendable {
    let byHash: [String: [TorrentTracker]]
    let sawTrackersField: Bool
    let count: Int
}

/// Pure Swift 6 UTF-8 byte-stream JSON parser for qBittorrent WebUI API v2.
///
/// Eliminates ObjC `JSONSerialization` dictionary-tree allocations and Swift bridging overhead:
/// - Scans `Data.withUnsafeBytes` directly with zero intermediate AST.
/// - Constructs `TorrentItem` directly on `full_update: true`.
/// - Performs field-by-field delta comparison on incremental updates so unchanged items avoid writes
///   and zero-change polls short-circuit (`torrentsChanged == false`).
/// - Skips large unused fields (e.g. top-level `"trackers"`, unknown nested objects/arrays) via an
///   iterative explicit stack capped at depth 512.
/// - Compatible with Main App and Widget Extension (`APPLICATION_EXTENSION_API_ONLY: YES`).
enum QBittorrentMaindataParser {
    private static let maxSkipDepth = 512

    static func parseMaindata(
        _ data: Data,
        serverID: UUID,
        existingTorrents: [String: TorrentItem],
        existingCategories: [String: TorrentCategory],
        existingTransferState: ServerTransferState,
        expectReset: Bool
    ) throws -> ParsedMaindata {
        let outcome: ParsedMaindata? = try data.withUnsafeBytes { rawBuffer in
            let bytes = rawBuffer.bindMemory(to: UInt8.self)
            let reader = UTF8JsonReader(bytes: bytes)
            reader.skipOptionalUtf8Bom()

            var rid: Int? = nil
            var fullUpdate: Bool? = nil
            var sawFullUpdateField = false
            var parsedAnySectionSpeculatively = false

            var parsedTorrents: [String: TorrentItem] = [:]
            parsedTorrents.reserveCapacity(expectReset || existingTorrents.isEmpty ? 64 : 16)
            var incompleteNewHashes: Set<String> = []
            var torrentsChanged = false
            var parsedTorrentEntries = 0

            var removedHashes: [String] = []
            var categories: [String: TorrentCategory] = [:]
            var categoriesChanged = false
            var categoriesRemoved: [String] = []
            var tagsAdded: [String] = []
            var tagsRemoved: [String] = []
            var serverState: ServerTransferState? = nil

            try reader.forEachObjectField { topKey in
                switch topKey {
                case "rid":
                    rid = try reader.readIntOrNull()
                case "full_update":
                    if let flag = try reader.readBooleanOrNull() {
                        fullUpdate = flag
                        sawFullUpdateField = true
                    }
                case "torrents":
                    let peek = reader.skipWhitespace()
                    if peek == 0x6E { // 'n'
                        try reader.expectLiteral("null")
                    } else if peek != 0x7B { // '{'
                        try reader.skipValue()
                    } else {
                        let definitelyFull = expectReset || (sawFullUpdateField && fullUpdate == true)
                        if !definitelyFull {
                            parsedAnySectionSpeculatively = true
                        }
                        try reader.forEachObjectField { hash in
                            let entryPeek = reader.skipWhitespace()
                            if entryPeek != 0x7B { // '{'
                                try reader.skipValue()
                            } else {
                                parsedTorrentEntries += 1
                                let existing = definitelyFull ? nil : existingTorrents[hash]
                                if let existing {
                                    let delta = try parseDeltaTorrentObject(reader: reader, existing: existing)
                                    if delta.changed {
                                        parsedTorrents[hash] = delta.item
                                        torrentsChanged = true
                                    }
                                } else {
                                    let fullRes = try parseFullTorrentObject(
                                        reader: reader,
                                        hash: hash,
                                        serverID: serverID
                                    )
                                    if definitelyFull || fullRes.sawAddedOn {
                                        parsedTorrents[hash] = fullRes.item
                                        torrentsChanged = true
                                    } else {
                                        incompleteNewHashes.insert(hash)
                                    }
                                }
                            }
                        }
                    }
                case "torrents_removed":
                    removedHashes = try reader.readStringList()
                    if !removedHashes.isEmpty {
                        torrentsChanged = true
                    }
                case "categories":
                    let peek = reader.skipWhitespace()
                    if peek == 0x6E {
                        try reader.expectLiteral("null")
                    } else if peek != 0x7B {
                        try reader.skipValue()
                    } else {
                        let definitelyFull = expectReset || (sawFullUpdateField && fullUpdate == true)
                        if !definitelyFull {
                            parsedAnySectionSpeculatively = true
                        }
                        try reader.forEachObjectField { catName in
                            let cPeek = reader.skipWhitespace()
                            if cPeek != 0x7B {
                                try reader.skipValue()
                            } else {
                                let existingCat = definitelyFull ? nil : existingCategories[catName]
                                var savePath = existingCat?.savePath ?? ""
                                try reader.forEachObjectField { catField in
                                    if catField == "savePath" {
                                        if let v = try reader.readStringOrNull() {
                                            savePath = v
                                        }
                                    } else {
                                        try reader.skipValue()
                                    }
                                }
                                let item = TorrentCategory(name: catName, savePath: savePath)
                                categories[catName] = item
                                if existingCat == nil || existingCat != item {
                                    categoriesChanged = true
                                }
                            }
                        }
                    }
                case "categories_removed":
                    categoriesRemoved = try reader.readStringList()
                    if !categoriesRemoved.isEmpty {
                        categoriesChanged = true
                    }
                case "tags":
                    tagsAdded = try reader.readStringList()
                case "tags_removed":
                    tagsRemoved = try reader.readStringList()
                case "server_state":
                    let peek = reader.skipWhitespace()
                    if peek == 0x6E {
                        try reader.expectLiteral("null")
                    } else if peek != 0x7B {
                        try reader.skipValue()
                    } else {
                        let definitelyFull = expectReset || (sawFullUpdateField && fullUpdate == true)
                        if !definitelyFull {
                            parsedAnySectionSpeculatively = true
                        }
                        let base = definitelyFull ? ServerTransferState() : existingTransferState
                        serverState = try parseServerStateObject(reader: reader, base: base)
                    }
                default:
                    // Skip large unused top-level fields (such as "trackers") with zero allocation
                    try reader.skipValue()
                }
            }

            let effectiveFullUpdate = fullUpdate ?? (rid == 1)
            // When any section ("categories", "torrents", "server_state") was parsed before seeing
            // `"full_update": true` (or implicit `rid == 1`) with `expectReset == false`, re-parse
            // cleanly with `expectReset: true` and empty existing maps so zero stale fields survive.
            if effectiveFullUpdate && parsedAnySectionSpeculatively {
                return nil
            }

            let resolvedIncomplete: Set<String>
            if effectiveFullUpdate {
                resolvedIncomplete = []
                torrentsChanged = true
            } else {
                resolvedIncomplete = incompleteNewHashes
            }

            return ParsedMaindata(
                rid: rid,
                fullUpdate: fullUpdate,
                torrents: parsedTorrents,
                removedHashes: removedHashes,
                incompleteNewHashes: resolvedIncomplete,
                torrentsChanged: torrentsChanged,
                categories: categories,
                categoriesChanged: categoriesChanged || effectiveFullUpdate,
                categoriesRemoved: categoriesRemoved,
                tagsAdded: tagsAdded,
                tagsRemoved: tagsRemoved,
                serverState: serverState,
                parsedTorrentEntries: parsedTorrentEntries
            )
        }

        if let outcome {
            return outcome
        }
        return try parseMaindata(
            data,
            serverID: serverID,
            existingTorrents: [:],
            existingCategories: [:],
            existingTransferState: ServerTransferState(),
            expectReset: true
        )
    }

    static func parseWidgetTransferInfo(_ data: Data) throws -> ServerTransferState {
        try data.withUnsafeBytes { rawBuffer in
            let bytes = rawBuffer.bindMemory(to: UInt8.self)
            let reader = UTF8JsonReader(bytes: bytes)
            reader.skipOptionalUtf8Bom()
            return try parseServerStateObject(reader: reader, base: ServerTransferState())
        }
    }

    static func parseWidgetTorrentsInfo(_ data: Data, serverID: UUID) throws -> [TorrentItem] {
        try data.withUnsafeBytes { rawBuffer in
            let bytes = rawBuffer.bindMemory(to: UInt8.self)
            let reader = UTF8JsonReader(bytes: bytes)
            reader.skipOptionalUtf8Bom()

            var items: [TorrentItem] = []
            items.reserveCapacity(64)
            let serverIDString = serverID.uuidString

            try reader.forEachArrayElement {
                let peek = reader.skipWhitespace()
                if peek != 0x7B {
                    try reader.skipValue()
                    return
                }
                var hash = ""
                var name: String? = nil
                var progress: Double = 0
                var rawState = "unknown"
                var dlSpeed: Int64 = 0
                var upSpeed: Int64 = 0

                try reader.forEachObjectField { field in
                    switch field {
                    case "hash":
                        if let v = try reader.readStringOrNull() { hash = v }
                    case "name":
                        if let v = try reader.readStringOrNull() { name = v }
                    case "progress":
                        if let v = try reader.readDoubleOrNull() { progress = v }
                    case "state":
                        if let v = try reader.readStringOrNull() { rawState = v }
                    case "dlspeed":
                        if let v = try reader.readInt64OrNull() { dlSpeed = v }
                    case "upspeed":
                        if let v = try reader.readInt64OrNull() { upSpeed = v }
                    default:
                        try reader.skipValue()
                    }
                }

                guard !hash.isEmpty else { return }
                items.append(
                    TorrentItem(
                        id: "\(serverIDString)::\(hash)",
                        serverID: serverID,
                        serverType: .qbittorrent,
                        trNumericID: nil,
                        hash: hash,
                        name: name ?? hash,
                        size: 0,
                        totalSize: 0,
                        progress: progress,
                        state: TorrentUnifiedState.fromQbState(rawState),
                        rawState: rawState,
                        dlSpeed: dlSpeed,
                        upSpeed: upSpeed,
                        eta: 0,
                        ratio: 0,
                        category: "",
                        tags: [],
                        savePath: "",
                        contentPath: "",
                        tracker: "",
                        trackersCount: 0,
                        numSeeds: 0,
                        numComplete: 0,
                        numLeechs: 0,
                        numIncomplete: 0,
                        downloaded: 0,
                        uploaded: 0,
                        amountLeft: 0,
                        addedOn: 0,
                        completionOn: 0,
                        lastActivity: 0,
                        timeActive: 0,
                        seedingTime: 0,
                        availability: 0,
                        priority: 0,
                        autoTmm: false,
                        forceStart: false,
                        superSeeding: false,
                        sequentialDownload: false,
                        firstLastPiecePrio: false,
                        dlLimit: 0,
                        upLimit: 0,
                        ratioLimit: -2,
                        seedingTimeLimit: -2,
                        magnetUri: "",
                        comment: "",
                        errorString: "",
                        inlineTrackers: [],
                        inlinePeers: [],
                        inlineFiles: [],
                        trackerDomain: "无 Tracker"
                    )
                )
            }
            return items
        }
    }

    static func parseTorrentsInfoTrackers(_ data: Data) throws -> ParsedTorrentsInfoTrackers {
        try data.withUnsafeBytes { rawBuffer in
            let bytes = rawBuffer.bindMemory(to: UInt8.self)
            let reader = UTF8JsonReader(bytes: bytes)
            reader.skipOptionalUtf8Bom()

            var byHash: [String: [TorrentTracker]] = [:]
            byHash.reserveCapacity(64)
            var sawTrackersField = false
            var count = 0

            try reader.forEachArrayElement {
                let peek = reader.skipWhitespace()
                if peek != 0x7B {
                    try reader.skipValue()
                    return
                }
                count += 1
                var hash: String? = nil
                var trackers: [TorrentTracker]? = nil

                try reader.forEachObjectField { field in
                    switch field {
                    case "hash":
                        hash = try reader.readStringOrNull()
                    case "trackers":
                        let tPeek = reader.skipWhitespace()
                        if tPeek == 0x5B { // '['
                            sawTrackersField = true
                            trackers = try parseTrackersArray(reader: reader)
                        } else {
                            try reader.skipValue()
                        }
                    default:
                        try reader.skipValue()
                    }
                }

                if let h = hash, !h.isEmpty, let list = trackers {
                    byHash[h] = list
                }
            }

            return ParsedTorrentsInfoTrackers(
                byHash: byHash,
                sawTrackersField: sawTrackersField,
                count: count
            )
        }
    }

    static func parseTrackers(_ data: Data) throws -> [TorrentTracker] {
        try data.withUnsafeBytes { rawBuffer in
            let bytes = rawBuffer.bindMemory(to: UInt8.self)
            let reader = UTF8JsonReader(bytes: bytes)
            reader.skipOptionalUtf8Bom()
            return try parseTrackersArray(reader: reader)
        }
    }

    static func parseTagsString(_ raw: String) -> [String] {
        guard !raw.isEmpty else { return [] }
        let utf8 = raw.utf8
        let start = utf8.startIndex
        let end = utf8.endIndex
        var pos = start
        var result: [String]? = nil

        while true {
            var comma = pos
            while comma < end && utf8[comma] != 0x2C { // ','
                comma = utf8.index(after: comma)
            }
            var s = pos
            var e = comma
            while s < e && utf8[s] <= 0x20 {
                s = utf8.index(after: s)
            }
            while e > s {
                let prev = utf8.index(before: e)
                if utf8[prev] <= 0x20 {
                    e = prev
                } else {
                    break
                }
            }
            let hasMore = comma < end
            if s < e {
                let tag: String
                if s == start && e == end {
                    tag = raw
                } else {
                    tag = String(decoding: utf8[s..<e], as: UTF8.self)
                }
                if result == nil {
                    if !hasMore {
                        return [tag]
                    }
                    result = []
                    result?.reserveCapacity(4)
                }
                result?.append(tag)
            }
            if !hasMore { break }
            pos = utf8.index(after: comma)
        }
        return result ?? []
    }

    // MARK: - Object Parsers

    private static func parseTrackersArray(reader: UTF8JsonReader) throws -> [TorrentTracker] {
        var list: [TorrentTracker] = []
        list.reserveCapacity(4)
        try reader.forEachArrayElement {
            let peek = reader.skipWhitespace()
            if peek != 0x7B {
                try reader.skipValue()
                return
            }
            var url = ""
            var status = 0
            var tier = 0
            var numPeers = 0
            var numSeeds = 0
            var numLeeches: Int? = nil
            var numLeechsFallback = 0
            var numDownloaded = 0
            var msg = ""

            try reader.forEachObjectField { field in
                switch field {
                case "url":
                    if let v = try reader.readStringOrNull() { url = v }
                case "status":
                    if let v = try reader.readIntOrNull() { status = v }
                case "tier":
                    if let v = try reader.readIntOrNull() { tier = v }
                case "num_peers":
                    if let v = try reader.readIntOrNull() { numPeers = v }
                case "num_seeds":
                    if let v = try reader.readIntOrNull() { numSeeds = v }
                case "num_leeches":
                    if let v = try reader.readIntOrNull() { numLeeches = v }
                case "num_leechs":
                    if let v = try reader.readIntOrNull() { numLeechsFallback = v }
                case "num_downloaded":
                    if let v = try reader.readIntOrNull() { numDownloaded = v }
                case "msg":
                    if let v = try reader.readStringOrNull() { msg = v }
                default:
                    try reader.skipValue()
                }
            }

            list.append(
                TorrentTracker(
                    trId: nil,
                    url: url,
                    status: status,
                    tier: tier,
                    numPeers: numPeers,
                    numSeeds: numSeeds,
                    numLeeches: numLeeches ?? numLeechsFallback,
                    numDownloaded: numDownloaded,
                    msg: msg
                )
            )
        }
        return list
    }

    static func inferPortOpen(from connectionStatus: String) -> Bool? {
        switch connectionStatus.lowercased() {
        case "connected": return true
        case "firewalled", "disconnected": return false
        default: return nil
        }
    }

    private static func parseServerStateObject(
        reader: UTF8JsonReader,
        base: ServerTransferState
    ) throws -> ServerTransferState {
        var next = base
        try reader.forEachObjectField { key in
            switch key {
            case "dl_info_speed":
                if let v = try reader.readInt64OrNull() { next.dlInfoSpeed = v }
            case "up_info_speed":
                if let v = try reader.readInt64OrNull() { next.upInfoSpeed = v }
            case "dl_info_data":
                if let v = try reader.readInt64OrNull() { next.dlInfoData = v }
            case "up_info_data":
                if let v = try reader.readInt64OrNull() { next.upInfoData = v }
            case "alltime_dl":
                if let v = try reader.readInt64OrNull() { next.alltimeDl = v }
            case "alltime_ul":
                if let v = try reader.readInt64OrNull() { next.alltimeUl = v }
            case "free_space_on_disk":
                if let v = try reader.readInt64OrNull() { next.freeSpaceOnDisk = v }
            case "dl_rate_limit":
                if let v = try reader.readInt64OrNull() { next.dlRateLimit = v }
            case "up_rate_limit":
                if let v = try reader.readInt64OrNull() { next.upRateLimit = v }
            case "use_alt_speed_limits":
                if let v = try reader.readBooleanOrNull() { next.useAltSpeedLimits = v }
            case "connection_status":
                if let v = try reader.readStringOrNull() {
                    next.connectionStatus = v
                    next.portOpen = Self.inferPortOpen(from: v)
                }
            case "dht_nodes":
                if let v = try reader.readIntOrNull() { next.dhtNodes = v }
            case "total_peer_connections":
                if let v = try reader.readIntOrNull() { next.totalPeerConnections = v }
            case "queued_io_jobs":
                if let v = try reader.readIntOrNull() { next.queuedIoJobs = v }
            case "read_cache_hits":
                if let v = try reader.readDoubleOrStringOrNull() { next.readCacheHits = v }
            case "last_external_address_v4":
                if let v = try reader.readStringOrNull() { next.lastExternalAddressV4 = v }
            default:
                try reader.skipValue()
            }
        }
        return next
    }

    private static func parseFullTorrentObject(
        reader: UTF8JsonReader,
        hash: String,
        serverID: UUID
    ) throws -> (item: TorrentItem, sawAddedOn: Bool) {
        var name: String? = nil
        var size: Int64 = 0
        var rawTotalSize: Int64 = 0
        var progress: Double = 0
        var rawState = "unknown"
        var dlSpeed: Int64 = 0
        var upSpeed: Int64 = 0
        var eta: Int64 = 0
        var ratio: Double = 0
        var category = ""
        var tags: [String] = []
        var savePath = ""
        var contentPath = ""
        var tracker = ""
        var trackersCount = 0
        var numSeeds = 0
        var numComplete = 0
        var numLeechs = 0
        var numIncomplete = 0
        var downloaded: Int64 = 0
        var uploaded: Int64 = 0
        var amountLeft: Int64 = 0
        var addedOn: Int64 = 0
        var sawAddedOn = false
        var completionOn: Int64 = 0
        var lastActivity: Int64 = 0
        var timeActive: Int64 = 0
        var seedingTime: Int64 = 0
        var availability: Double = 0
        var priority = 0
        var autoTmm = false
        var forceStart = false
        var superSeeding = false
        var sequentialDownload = false
        var firstLastPiecePrio = false
        var dlLimit: Int64 = 0
        var upLimit: Int64 = 0
        var ratioLimit: Double = -2
        var seedingTimeLimit: Int64 = 0
        var magnetUri = ""
        var comment = ""
        var hasTrackerWarning = false
        var hasTrackerError = false
        var hasOtherAnnounceError = false
        var isPrivate: Bool? = nil

        try reader.forEachObjectField { key in
            switch key {
            case "name":
                if let v = try reader.readStringOrNull() { name = v }
            case "size":
                if let v = try reader.readInt64OrNull() { size = v }
            case "total_size":
                if let v = try reader.readInt64OrNull() { rawTotalSize = v }
            case "progress":
                if let v = try reader.readDoubleOrNull() { progress = v }
            case "state":
                if let v = try reader.readStringOrNull() { rawState = v }
            case "dlspeed":
                if let v = try reader.readInt64OrNull() { dlSpeed = v }
            case "upspeed":
                if let v = try reader.readInt64OrNull() { upSpeed = v }
            case "eta":
                if let v = try reader.readInt64OrNull() { eta = v }
            case "ratio":
                if let v = try reader.readDoubleOrNull() { ratio = v }
            case "category":
                if let v = try reader.readStringOrNull() { category = v }
            case "tags":
                if let v = try reader.readStringOrNull() { tags = parseTagsString(v) }
            case "save_path":
                if let v = try reader.readStringOrNull() { savePath = v }
            case "content_path":
                if let v = try reader.readStringOrNull() { contentPath = v }
            case "tracker":
                if let v = try reader.readStringOrNull() { tracker = v }
            case "trackers_count":
                if let v = try reader.readIntOrNull() { trackersCount = v }
            case "num_seeds":
                if let v = try reader.readIntOrNull() { numSeeds = v }
            case "num_complete":
                if let v = try reader.readIntOrNull() { numComplete = v }
            case "num_leechs":
                if let v = try reader.readIntOrNull() { numLeechs = v }
            case "num_incomplete":
                if let v = try reader.readIntOrNull() { numIncomplete = v }
            case "downloaded":
                if let v = try reader.readInt64OrNull() { downloaded = v }
            case "uploaded":
                if let v = try reader.readInt64OrNull() { uploaded = v }
            case "amount_left":
                if let v = try reader.readInt64OrNull() { amountLeft = v }
            case "added_on":
                if let v = try reader.readInt64OrNull() {
                    addedOn = v
                    sawAddedOn = true
                }
            case "completion_on":
                if let v = try reader.readInt64OrNull() { completionOn = v }
            case "last_activity":
                if let v = try reader.readInt64OrNull() { lastActivity = v }
            case "time_active":
                if let v = try reader.readInt64OrNull() { timeActive = v }
            case "seeding_time":
                if let v = try reader.readInt64OrNull() { seedingTime = v }
            case "availability":
                if let v = try reader.readDoubleOrNull() { availability = v }
            case "priority":
                if let v = try reader.readIntOrNull() { priority = v }
            case "auto_tmm":
                if let v = try reader.readBooleanOrNull() { autoTmm = v }
            case "force_start":
                if let v = try reader.readBooleanOrNull() { forceStart = v }
            case "super_seeding":
                if let v = try reader.readBooleanOrNull() { superSeeding = v }
            case "seq_dl":
                if let v = try reader.readBooleanOrNull() { sequentialDownload = v }
            case "f_l_piece_prio":
                if let v = try reader.readBooleanOrNull() { firstLastPiecePrio = v }
            case "dl_limit":
                if let v = try reader.readInt64OrNull() { dlLimit = v }
            case "up_limit":
                if let v = try reader.readInt64OrNull() { upLimit = v }
            case "ratio_limit":
                if let v = try reader.readDoubleOrNull() { ratioLimit = v }
            case "seeding_time_limit":
                if let v = try reader.readInt64OrNull() { seedingTimeLimit = v }
            case "magnet_uri":
                if let v = try reader.readStringOrNull() { magnetUri = v }
            case "comment":
                if let v = try reader.readStringOrNull() { comment = v }
            case "has_tracker_warning":
                if let v = try reader.readBooleanOrNull() { hasTrackerWarning = v }
            case "has_tracker_error":
                if let v = try reader.readBooleanOrNull() { hasTrackerError = v }
            case "has_other_announce_error":
                if let v = try reader.readBooleanOrNull() { hasOtherAnnounceError = v }
            case "private":
                if let v = try reader.readBooleanOrNull() { isPrivate = v }
            default:
                try reader.skipValue()
            }
        }

        let item = TorrentItem(
            id: "\(serverID.uuidString)::\(hash)",
            serverID: serverID,
            serverType: .qbittorrent,
            trNumericID: nil,
            hash: hash,
            name: name ?? hash,
            size: size,
            totalSize: max(rawTotalSize, size),
            progress: progress,
            state: TorrentUnifiedState.fromQbState(rawState),
            rawState: rawState,
            dlSpeed: dlSpeed,
            upSpeed: upSpeed,
            eta: eta,
            ratio: ratio,
            category: category,
            tags: tags,
            savePath: savePath,
            contentPath: contentPath,
            tracker: tracker,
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
            autoTmm: autoTmm,
            forceStart: forceStart,
            superSeeding: superSeeding,
            sequentialDownload: sequentialDownload,
            firstLastPiecePrio: firstLastPiecePrio,
            dlLimit: dlLimit,
            upLimit: upLimit,
            ratioLimit: ratioLimit,
            seedingTimeLimit: seedingTimeLimit,
            magnetUri: magnetUri,
            comment: comment,
            errorString: "",
            trackerDomain: TorrentItem.extractTrackerDomain(from: tracker),
            hasTrackerWarning: hasTrackerWarning,
            hasTrackerError: hasTrackerError,
            hasOtherAnnounceError: hasOtherAnnounceError,
            isPrivate: isPrivate
        )
        return (item, sawAddedOn)
    }

    /// Applies only genuinely modified fields onto `existing`.
    /// When all present delta values equal `existing`, returns `(existing, false)` for structural sharing.
    private static func parseDeltaTorrentObject(
        reader: UTF8JsonReader,
        existing: TorrentItem
    ) throws -> (item: TorrentItem, changed: Bool) {
        var next = existing
        var rawTotalSize = existing.totalSize
        var sawSizeOrTotal = false
        var changed = false

        try reader.forEachObjectField { key in
            switch key {
            case "name":
                if let v = try reader.readStringOrNull(), v != next.name {
                    next.name = v
                    changed = true
                }
            case "size":
                if let v = try reader.readInt64OrNull() {
                    sawSizeOrTotal = true
                    if v != next.size {
                        next.size = v
                        changed = true
                    }
                }
            case "total_size":
                if let v = try reader.readInt64OrNull() {
                    sawSizeOrTotal = true
                    rawTotalSize = v
                }
            case "progress":
                if let v = try reader.readDoubleOrNull(), v != next.progress {
                    next.progress = v
                    changed = true
                }
            case "state":
                if let v = try reader.readStringOrNull(), v != next.rawState {
                    next.rawState = v
                    next.state = TorrentUnifiedState.fromQbState(v)
                    changed = true
                }
            case "dlspeed":
                if let v = try reader.readInt64OrNull(), v != next.dlSpeed {
                    next.dlSpeed = v
                    changed = true
                }
            case "upspeed":
                if let v = try reader.readInt64OrNull(), v != next.upSpeed {
                    next.upSpeed = v
                    changed = true
                }
            case "eta":
                if let v = try reader.readInt64OrNull(), v != next.eta {
                    next.eta = v
                    changed = true
                }
            case "ratio":
                if let v = try reader.readDoubleOrNull(), v != next.ratio {
                    next.ratio = v
                    changed = true
                }
            case "category":
                if let v = try reader.readStringOrNull(), v != next.category {
                    next.category = v
                    changed = true
                }
            case "tags":
                if let v = try reader.readStringOrNull() {
                    let parsed = parseTagsString(v)
                    if parsed != next.tags {
                        next.tags = parsed
                        changed = true
                    }
                }
            case "save_path":
                if let v = try reader.readStringOrNull(), v != next.savePath {
                    next.savePath = v
                    changed = true
                }
            case "content_path":
                if let v = try reader.readStringOrNull(), v != next.contentPath {
                    next.contentPath = v
                    changed = true
                }
            case "tracker":
                if let v = try reader.readStringOrNull(), v != next.tracker {
                    next.tracker = v
                    next.trackerDomain = TorrentItem.extractTrackerDomain(from: v)
                    changed = true
                }
            case "trackers_count":
                if let v = try reader.readIntOrNull(), v != next.trackersCount {
                    next.trackersCount = v
                    changed = true
                }
            case "num_seeds":
                if let v = try reader.readIntOrNull(), v != next.numSeeds {
                    next.numSeeds = v
                    changed = true
                }
            case "num_complete":
                if let v = try reader.readIntOrNull(), v != next.numComplete {
                    next.numComplete = v
                    changed = true
                }
            case "num_leechs":
                if let v = try reader.readIntOrNull(), v != next.numLeechs {
                    next.numLeechs = v
                    changed = true
                }
            case "num_incomplete":
                if let v = try reader.readIntOrNull(), v != next.numIncomplete {
                    next.numIncomplete = v
                    changed = true
                }
            case "downloaded":
                if let v = try reader.readInt64OrNull(), v != next.downloaded {
                    next.downloaded = v
                    changed = true
                }
            case "uploaded":
                if let v = try reader.readInt64OrNull(), v != next.uploaded {
                    next.uploaded = v
                    changed = true
                }
            case "amount_left":
                if let v = try reader.readInt64OrNull(), v != next.amountLeft {
                    next.amountLeft = v
                    changed = true
                }
            case "added_on":
                if let v = try reader.readInt64OrNull(), v != next.addedOn {
                    next.addedOn = v
                    changed = true
                }
            case "completion_on":
                if let v = try reader.readInt64OrNull(), v != next.completionOn {
                    next.completionOn = v
                    changed = true
                }
            case "last_activity":
                if let v = try reader.readInt64OrNull(), v != next.lastActivity {
                    next.lastActivity = v
                    changed = true
                }
            case "time_active":
                if let v = try reader.readInt64OrNull(), v != next.timeActive {
                    next.timeActive = v
                    changed = true
                }
            case "seeding_time":
                if let v = try reader.readInt64OrNull(), v != next.seedingTime {
                    next.seedingTime = v
                    changed = true
                }
            case "availability":
                if let v = try reader.readDoubleOrNull(), v != next.availability {
                    next.availability = v
                    changed = true
                }
            case "priority":
                if let v = try reader.readIntOrNull(), v != next.priority {
                    next.priority = v
                    changed = true
                }
            case "auto_tmm":
                if let v = try reader.readBooleanOrNull(), v != next.autoTmm {
                    next.autoTmm = v
                    changed = true
                }
            case "force_start":
                if let v = try reader.readBooleanOrNull(), v != next.forceStart {
                    next.forceStart = v
                    changed = true
                }
            case "super_seeding":
                if let v = try reader.readBooleanOrNull(), v != next.superSeeding {
                    next.superSeeding = v
                    changed = true
                }
            case "seq_dl":
                if let v = try reader.readBooleanOrNull(), v != next.sequentialDownload {
                    next.sequentialDownload = v
                    changed = true
                }
            case "f_l_piece_prio":
                if let v = try reader.readBooleanOrNull(), v != next.firstLastPiecePrio {
                    next.firstLastPiecePrio = v
                    changed = true
                }
            case "dl_limit":
                if let v = try reader.readInt64OrNull(), v != next.dlLimit {
                    next.dlLimit = v
                    changed = true
                }
            case "up_limit":
                if let v = try reader.readInt64OrNull(), v != next.upLimit {
                    next.upLimit = v
                    changed = true
                }
            case "ratio_limit":
                if let v = try reader.readDoubleOrNull(), v != next.ratioLimit {
                    next.ratioLimit = v
                    changed = true
                }
            case "seeding_time_limit":
                if let v = try reader.readInt64OrNull(), v != next.seedingTimeLimit {
                    next.seedingTimeLimit = v
                    changed = true
                }
            case "magnet_uri":
                if let v = try reader.readStringOrNull(), v != next.magnetUri {
                    next.magnetUri = v
                    changed = true
                }
            case "comment":
                if let v = try reader.readStringOrNull(), v != next.comment {
                    next.comment = v
                    changed = true
                }
            case "has_tracker_warning":
                if let v = try reader.readBooleanOrNull(), v != next.hasTrackerWarning {
                    next.hasTrackerWarning = v
                    changed = true
                }
            case "has_tracker_error":
                if let v = try reader.readBooleanOrNull(), v != next.hasTrackerError {
                    next.hasTrackerError = v
                    changed = true
                }
            case "has_other_announce_error":
                if let v = try reader.readBooleanOrNull(), v != next.hasOtherAnnounceError {
                    next.hasOtherAnnounceError = v
                    changed = true
                }
            case "private":
                if let v = try reader.readBooleanOrNull(), v != next.isPrivate {
                    next.isPrivate = v
                    changed = true
                }
            default:
                try reader.skipValue()
            }
        }

        if sawSizeOrTotal {
            let clampedTotal = max(rawTotalSize, next.size)
            if clampedTotal != next.totalSize {
                next.totalSize = clampedTotal
                changed = true
            }
        }

        return changed ? (next, true) : (existing, false)
    }

    // MARK: - Low-Level RFC 8259 UTF-8 Reader

    /// Non-escaping, single-threaded UTF-8 JSON scanner scoped strictly inside `Data.withUnsafeBytes`.
    private final class UTF8JsonReader {
        private let bytes: UnsafeBufferPointer<UInt8>
        private let count: Int
        private var pos: Int = 0
        private var unescapeBuf: [UInt8] = []
        private var skipStack: [UInt8] = []

        init(bytes: UnsafeBufferPointer<UInt8>) {
            self.bytes = bytes
            self.count = bytes.count
            self.unescapeBuf.reserveCapacity(128)
            self.skipStack.reserveCapacity(32)
        }

        private func malformed(_ detail: String) -> TorrentClientError {
            TorrentClientError.invalidResponse("maindata JSON 解析失败: \(detail)")
        }

        func skipOptionalUtf8Bom() {
            if count >= 3 && bytes[0] == 0xEF && bytes[1] == 0xBB && bytes[2] == 0xBF {
                pos = 3
            }
        }

        @discardableResult
        func skipWhitespace() -> Int {
            while pos < count {
                let b = bytes[pos]
                if b > 0x20 {
                    return Int(b)
                }
                if b == 0x20 || b == 0x0A || b == 0x0D || b == 0x09 {
                    pos += 1
                } else {
                    return Int(b)
                }
            }
            return -1
        }

        func expectByte(_ expected: UInt8) throws {
            let b = skipWhitespace()
            guard b == Int(expected) else {
                let got = b < 0 ? "EOF" : "byte(\(b))"
                throw malformed("Expected byte(\(expected)) but got \(got)")
            }
            pos += 1
        }

        func expectLiteral(_ literal: StaticString) throws {
            let len = literal.utf8CodeUnitCount
            guard pos + len <= count else {
                throw malformed("Unexpected EOF while reading literal '\(literal)'")
            }
            let ptr = literal.utf8Start
            for i in 0..<len {
                if bytes[pos + i] != ptr[i] {
                    throw malformed("Invalid literal while expecting '\(literal)'")
                }
            }
            pos += len
        }

        func forEachObjectField(_ onField: (String) throws -> Void) throws {
            try expectByte(0x7B) // '{'
            let first = skipWhitespace()
            if first == 0x7D { // '}'
                pos += 1
                return
            }
            if first < 0 {
                throw malformed("Unexpected EOF inside JSON object")
            }
            while true {
                let key = try readString()
                try expectByte(0x3A) // ':'
                try onField(key)
                let next = skipWhitespace()
                if next == 0x2C { // ','
                    pos += 1
                } else if next == 0x7D { // '}'
                    pos += 1
                    return
                } else {
                    let got = next < 0 ? "EOF" : "byte(\(next))"
                    throw malformed("Expected ',' or '}' in object, got \(got)")
                }
            }
        }

        func forEachArrayElement(_ onElement: () throws -> Void) throws {
            try expectByte(0x5B) // '['
            let first = skipWhitespace()
            if first == 0x5D { // ']'
                pos += 1
                return
            }
            if first < 0 {
                throw malformed("Unexpected EOF inside JSON array")
            }
            while true {
                try onElement()
                let next = skipWhitespace()
                if next == 0x2C { // ','
                    pos += 1
                } else if next == 0x5D { // ']'
                    pos += 1
                    return
                } else {
                    let got = next < 0 ? "EOF" : "byte(\(next))"
                    throw malformed("Expected ',' or ']' in array, got \(got)")
                }
            }
        }

        func readStringList() throws -> [String] {
            let peek = skipWhitespace()
            if peek == 0x6E { // 'n'
                try expectLiteral("null")
                return []
            }
            if peek != 0x5B { // '['
                try skipValue()
                return []
            }
            var result: [String] = []
            try forEachArrayElement {
                if let s = try readStringOrNull() {
                    result.append(s)
                }
            }
            return result
        }

        func readString() throws -> String {
            try expectByte(0x22) // '"'
            let start = pos
            while pos < count {
                let b = bytes[pos]
                if b == 0x22 { // '"' fast path (no escapes)
                    let out = (pos == start) ? "" : String(decoding: bytes[start..<pos], as: UTF8.self)
                    pos += 1
                    return out
                }
                if b == 0x5C { // '\\'
                    break
                }
                pos += 1
            }
            guard pos < count else {
                throw malformed("Unterminated JSON string")
            }

            // Escape path
            unescapeBuf.removeAll(keepingCapacity: true)
            if pos > start {
                unescapeBuf.append(contentsOf: bytes[start..<pos])
            }

            while true {
                // Current byte is '\\'
                pos += 1
                guard pos < count else {
                    throw malformed("Unterminated escape in JSON string")
                }
                let esc = bytes[pos]
                pos += 1
                switch esc {
                case 0x22: unescapeBuf.append(0x22) // '"'
                case 0x5C: unescapeBuf.append(0x5C) // '\\'
                case 0x2F: unescapeBuf.append(0x2F) // '/'
                case 0x62: unescapeBuf.append(0x08) // '\b'
                case 0x66: unescapeBuf.append(0x0C) // '\f'
                case 0x6E: unescapeBuf.append(0x0A) // '\n'
                case 0x72: unescapeBuf.append(0x0D) // '\r'
                case 0x74: unescapeBuf.append(0x09) // '\t'
                case 0x75: // 'u'
                    let codeUnit = try readHex4()
                    if codeUnit >= 0xD800 && codeUnit <= 0xDBFF {
                        // High surrogate: check for immediately following \uXXXX low surrogate
                        if pos + 6 <= count && bytes[pos] == 0x5C && bytes[pos + 1] == 0x75 {
                            let savedPos = pos
                            pos += 2
                            let low = try readHex4()
                            if low >= 0xDC00 && low <= 0xDFFF {
                                let scalar = 0x10000 + ((codeUnit - 0xD800) << 10) + (low - 0xDC00)
                                appendUnicodeScalarUTF8(scalar)
                            } else {
                                pos = savedPos
                                appendReplacementCharUTF8()
                            }
                        } else {
                            appendReplacementCharUTF8()
                        }
                    } else if codeUnit >= 0xDC00 && codeUnit <= 0xDFFF {
                        // Unpaired low surrogate
                        appendReplacementCharUTF8()
                    } else {
                        appendUnicodeScalarUTF8(codeUnit)
                    }
                default:
                    throw malformed("Invalid escape byte(\(esc)) in JSON string")
                }

                let chunkStart = pos
                while pos < count {
                    let b = bytes[pos]
                    if b == 0x22 || b == 0x5C {
                        break
                    }
                    pos += 1
                }
                guard pos < count else {
                    throw malformed("Unterminated JSON string")
                }
                if pos > chunkStart {
                    unescapeBuf.append(contentsOf: bytes[chunkStart..<pos])
                }
                if bytes[pos] == 0x22 {
                    pos += 1
                    return String(decoding: unescapeBuf, as: UTF8.self)
                }
            }
        }

        private func readHex4() throws -> UInt32 {
            guard pos + 4 <= count else {
                throw malformed("Truncated \\uXXXX escape in JSON string")
            }
            var value: UInt32 = 0
            for _ in 0..<4 {
                let b = bytes[pos]
                pos += 1
                let digit: UInt32
                if b >= 0x30 && b <= 0x39 {
                    digit = UInt32(b - 0x30)
                } else if b >= 0x61 && b <= 0x66 {
                    digit = UInt32(b - 0x61 + 10)
                } else if b >= 0x41 && b <= 0x46 {
                    digit = UInt32(b - 0x41 + 10)
                } else {
                    throw malformed("Invalid hex byte(\(b)) in \\uXXXX escape")
                }
                value = (value << 4) | digit
            }
            return value
        }

        private func appendUnicodeScalarUTF8(_ scalar: UInt32) {
            if scalar < 0x80 {
                unescapeBuf.append(UInt8(scalar))
            } else if scalar < 0x800 {
                unescapeBuf.append(UInt8(0xC0 | (scalar >> 6)))
                unescapeBuf.append(UInt8(0x80 | (scalar & 0x3F)))
            } else if scalar < 0x10000 {
                unescapeBuf.append(UInt8(0xE0 | (scalar >> 12)))
                unescapeBuf.append(UInt8(0x80 | ((scalar >> 6) & 0x3F)))
                unescapeBuf.append(UInt8(0x80 | (scalar & 0x3F)))
            } else {
                unescapeBuf.append(UInt8(0xF0 | (scalar >> 18)))
                unescapeBuf.append(UInt8(0x80 | ((scalar >> 12) & 0x3F)))
                unescapeBuf.append(UInt8(0x80 | ((scalar >> 6) & 0x3F)))
                unescapeBuf.append(UInt8(0x80 | (scalar & 0x3F)))
            }
        }

        private func appendReplacementCharUTF8() {
            unescapeBuf.append(0xEF)
            unescapeBuf.append(0xBF)
            unescapeBuf.append(0xBD)
        }

        func readStringOrNull() throws -> String? {
            let b = skipWhitespace()
            if b == 0x22 { // '"'
                return try readString()
            }
            if b == 0x6E { // 'n'
                try expectLiteral("null")
                return nil
            }
            try skipValue()
            return nil
        }

        func readBooleanOrNull() throws -> Bool? {
            let b = skipWhitespace()
            if b == 0x74 { // 't'
                try expectLiteral("true")
                return true
            }
            if b == 0x66 { // 'f'
                try expectLiteral("false")
                return false
            }
            if b == 0x6E { // 'n'
                try expectLiteral("null")
                return nil
            }
            try skipValue()
            return nil
        }

        func readIntOrNull() throws -> Int? {
            guard let v = try readInt64OrNull() else { return nil }
            return Int(clamping: v)
        }

        func readInt64OrNull() throws -> Int64? {
            let b = skipWhitespace()
            if b == 0x6E { // 'n'
                try expectLiteral("null")
                return nil
            }
            if b != 0x2D && !(b >= 0x30 && b <= 0x39) {
                try skipValue()
                return nil
            }

            let numStart = pos
            var negative = false
            if b == 0x2D {
                negative = true
                pos += 1
            }

            var acc: Int64 = 0
            var digits = 0
            var needsFallback = false

            while pos < count {
                let c = bytes[pos]
                if c >= 0x30 && c <= 0x39 {
                    if digits < 18 {
                        acc = acc &* 10 &+ Int64(c - 0x30)
                        digits += 1
                        pos += 1
                    } else {
                        needsFallback = true
                        break
                    }
                } else if c == 0x2E || c == 0x65 || c == 0x45 { // '.', 'e', 'E'
                    needsFallback = true
                    break
                } else {
                    break
                }
            }

            if !needsFallback {
                guard digits > 0 else {
                    throw malformed("Invalid JSON integer")
                }
                return negative ? -acc : acc
            }

            // Fallback: 19-digit Int64 extremes, decimals, or scientific notation
            advanceNumberRemainder()
            let raw = String(decoding: bytes[numStart..<pos], as: UTF8.self)
            if let exact = Int64(raw) {
                return exact
            }
            if let d = Double(raw), d.isFinite {
                if d >= Double(Int64.max) { return Int64.max }
                if d <= Double(Int64.min) { return Int64.min }
                return Int64(d)
            }
            throw malformed("Invalid JSON number: \(raw)")
        }

        func readDoubleOrStringOrNull() throws -> Double? {
            let b = skipWhitespace()
            if b == 0x22 { // '"'
                let str = try readString()
                let cleaned = str.trimmingCharacters(in: .whitespacesAndNewlines)
                    .replacingOccurrences(of: "%", with: "")
                guard let parsed = Double(cleaned), parsed.isFinite else {
                    return nil
                }
                return parsed
            }
            return try readDoubleOrNull()
        }

        func readDoubleOrNull() throws -> Double? {
            let b = skipWhitespace()
            if b == 0x6E { // 'n'
                try expectLiteral("null")
                return nil
            }
            if b != 0x2D && !(b >= 0x30 && b <= 0x39) {
                try skipValue()
                return nil
            }

            let numStart = pos
            var negative = false
            if b == 0x2D {
                negative = true
                pos += 1
            }

            var acc: Int64 = 0
            var digits = 0
            var needsFallback = false

            while pos < count {
                let c = bytes[pos]
                if c >= 0x30 && c <= 0x39 {
                    if digits < 15 {
                        acc = acc &* 10 &+ Int64(c - 0x30)
                        digits += 1
                        pos += 1
                    } else {
                        needsFallback = true
                        break
                    }
                } else if c == 0x2E || c == 0x65 || c == 0x45 {
                    needsFallback = true
                    break
                } else {
                    break
                }
            }

            if !needsFallback {
                guard digits > 0 else {
                    throw malformed("Invalid JSON double")
                }
                let d = Double(acc)
                return negative ? -d : d
            }

            advanceNumberRemainder()
            let raw = String(decoding: bytes[numStart..<pos], as: UTF8.self)
            guard let parsed = Double(raw), parsed.isFinite else {
                throw malformed("Invalid JSON double: \(raw)")
            }
            return parsed
        }

        private func advanceNumberRemainder() {
            while pos < count {
                let c = bytes[pos]
                if (c >= 0x30 && c <= 0x39) ||
                    c == 0x2E || c == 0x65 || c == 0x45 || c == 0x2B || c == 0x2D {
                    pos += 1
                } else {
                    break
                }
            }
        }

        func skipValue() throws {
            let b = skipWhitespace()
            switch b {
            case 0x22: // '"'
                pos += 1
                try skipStringBody()
            case 0x7B, 0x5B: // '{', '['
                try skipComposite(openingByte: UInt8(b))
            case 0x74: // 't'
                try expectLiteral("true")
            case 0x66: // 'f'
                try expectLiteral("false")
            case 0x6E: // 'n'
                try expectLiteral("null")
            case 0x2D, 0x30...0x39:
                try skipNumber()
            default:
                let got = b < 0 ? "EOF" : "byte(\(b))"
                throw malformed("Unexpected token while skipping JSON value: \(got)")
            }
        }

        private func skipStringBody() throws {
            while pos < count {
                let b = bytes[pos]
                pos += 1
                if b == 0x22 { // '"'
                    return
                }
                if b == 0x5C { // '\\'
                    guard pos < count else {
                        throw malformed("Unterminated escape in skipped JSON string")
                    }
                    let esc = bytes[pos]
                    pos += 1
                    if esc == 0x75 { // 'u'
                        guard pos + 4 <= count else {
                            throw malformed("Truncated \\uXXXX in skipped JSON string")
                        }
                        pos += 4
                    }
                }
            }
            throw malformed("Unterminated skipped JSON string")
        }

        private func skipNumber() throws {
            var consumed = 0
            while pos < count {
                let c = bytes[pos]
                if (c >= 0x30 && c <= 0x39) ||
                    c == 0x2D || c == 0x2B || c == 0x2E || c == 0x65 || c == 0x45 {
                    pos += 1
                    consumed += 1
                } else {
                    break
                }
            }
            guard consumed > 0 else {
                throw malformed("Invalid skipped JSON number")
            }
        }

        private func skipComposite(openingByte: UInt8) throws {
            pos += 1 // consume opening '{' or '['
            skipStack.removeAll(keepingCapacity: true)
            skipStack.append(openingByte == 0x7B ? 0x7D : 0x5D)

            while !skipStack.isEmpty {
                while pos < count {
                    let b = bytes[pos]
                    pos += 1
                    if b == 0x22 { // '"'
                        try skipStringBody()
                    } else if b == 0x7B { // '{'
                        guard skipStack.count < QBittorrentMaindataParser.maxSkipDepth else {
                            throw malformed("JSON nesting depth exceeded \(QBittorrentMaindataParser.maxSkipDepth)")
                        }
                        skipStack.append(0x7D)
                    } else if b == 0x5B { // '['
                        guard skipStack.count < QBittorrentMaindataParser.maxSkipDepth else {
                            throw malformed("JSON nesting depth exceeded \(QBittorrentMaindataParser.maxSkipDepth)")
                        }
                        skipStack.append(0x5D)
                    } else if b == 0x7D || b == 0x5D { // '}', ']'
                        let expected = skipStack.removeLast()
                        guard b == expected else {
                            throw malformed("Mismatched closing bracket byte(\(b)), expected byte(\(expected))")
                        }
                        if skipStack.isEmpty {
                            return
                        }
                    }
                }
                if !skipStack.isEmpty {
                    throw malformed("Unterminated JSON object/array")
                }
            }
        }
    }
}

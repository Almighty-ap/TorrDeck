import Foundation

actor TransmissionClient: TorrentClientProtocol {
    private let server: ServerConfig
    private let session: URLSession
    private let ownsSession: Bool
    private let networkPath: any NetworkPathProviding
    private var router: EndpointRouter
    private var sessionId: String?
    private var authenticatedRoute: ServerEndpointRoute?
    private var cachedVersion: String = ""
    private var cachedTorrentsByHash: [String: TorrentItem] = [:]
    private var lastSnapshotTorrents: [TorrentItem] = []
    private var lastSnapshotTags: [String] = []
    private var numericIdToHash: [Int: String] = [:]
    private var hasFullSync: Bool = false
    private var syncRid: Int = 0
    private var syncGateLocked: Bool = false
    private var syncGateWaiters: [CheckedContinuation<Void, Never>] = []
    private var cachedPortOpen: Bool? = nil

    private static let torrentFields: [String] = [
        "id", "hashString", "name", "totalSize", "percentDone", "status",
        "rateDownload", "rateUpload", "eta", "uploadRatio", "labels",
        "downloadDir", "trackers",
        "peersSendingToUs", "peersGettingFromUs", "peersConnected",
        "addedDate", "doneDate", "activityDate", "secondsDownloading",
        "secondsSeeding", "downloadedEver", "uploadedEver", "leftUntilDone",
        "downloadLimit", "downloadLimited", "uploadLimit", "uploadLimited",
        "seedRatioLimit", "seedRatioMode", "seedIdleLimit", "seedIdleMode",
        "queuePosition", "error", "errorString",
        "isFinished", "isStalled", "bandwidthPriority",
        "magnetLink", "comment", "sequentialDownload", "isPrivate"
    ]

    private static let widgetTorrentFields: [String] = [
        "id", "hashString", "name", "percentDone", "status",
        "rateDownload", "rateUpload", "error", "isFinished", "isStalled"
    ]

    init(
        server: ServerConfig,
        session: URLSession? = nil,
        networkPath: any NetworkPathProviding = NetworkPathMonitorService.shared
    ) {
        self.server = server
        if let session {
            self.session = session
            self.ownsSession = false
        } else {
            let built = ServerURLSessionFactory.makeSession(for: server)
            self.session = built.session
            self.ownsSession = built.ownsSession
        }
        self.networkPath = networkPath
        self.router = EndpointRouter(server: server)
    }

    deinit {
        if ownsSession {
            session.finishTasksAndInvalidate()
        }
    }

    private func rpcEndpoint(baseURL: String) throws -> URL {
        let full = baseURL.hasSuffix("/transmission/rpc") ? baseURL : "\(baseURL)/transmission/rpc"
        guard let url = URL(string: full) else {
            throw TorrentClientError.invalidURL
        }
        return url
    }

    private func rpcCall(
        method: String,
        arguments: [String: Any]? = nil,
        retriesLeft: Int = 2,
        forceReprobe: Bool = false,
        allowFallback: Bool = true
    ) async throws -> [String: Any] {
        let candidate = router.currentCandidate(
            isCellularOnly: networkPath.isCellularOnly,
            pathGeneration: networkPath.pathGeneration,
            forceReprobe: forceReprobe
        )
        if authenticatedRoute != candidate.route {
            sessionId = nil
        }

        do {
            let result = try await rpcCallOnCandidate(
                candidate,
                method: method,
                arguments: arguments,
                retriesLeft: retriesLeft
            )
            authenticatedRoute = candidate.route
            router.markSuccess(route: candidate.route)
            return result
        } catch {
            if error.isTaskCancellation || Task.isCancelled {
                throw CancellationError()
            }
            if allowFallback,
               candidate.route == .local,
               EndpointRouter.isFallbackEligible(error),
               router.recordLocalFailure() {
                sessionId = nil
                authenticatedRoute = nil
                hasFullSync = false
                #if TORRDECK_MAIN_APP
                let serverName = server.name
                Task { @MainActor in
                    AppLogger.shared.info("Route[\(serverName)]", "内网地址不可达，已自动回退至公网/主地址")
                }
                #endif
                return try await rpcCall(
                    method: method,
                    arguments: arguments,
                    retriesLeft: retriesLeft,
                    forceReprobe: false,
                    allowFallback: false
                )
            }
            throw error
        }
    }

    private func rpcCallOnCandidate(
        _ candidate: EndpointCandidate,
        method: String,
        arguments: [String: Any]?,
        retriesLeft: Int
    ) async throws -> [String: Any] {
        let url = try rpcEndpoint(baseURL: candidate.baseURL)
        var req = URLRequest(url: url)
        req.httpMethod = "POST"
        req.timeoutInterval = router.effectiveTimeout(for: candidate)
        req.setValue("application/json", forHTTPHeaderField: "Content-Type")
        ServerRequestHeaderInjector.applyHeaders(
            from: server,
            route: candidate.route,
            to: &req
        )
        if let sid = sessionId, !sid.isEmpty {
            req.setValue(sid, forHTTPHeaderField: "X-Transmission-Session-Id")
        }
        if !ServerRequestHeaderInjector.hasCustomAuthorization(in: server, route: candidate.route),
           (!server.username.isEmpty || !server.password.isEmpty) {
            let creds = "\(server.username):\(server.password)"
            if let credData = creds.data(using: .utf8) {
                req.setValue("Basic \(credData.base64EncodedString())", forHTTPHeaderField: "Authorization")
            }
        }

        var payload: [String: Any] = ["method": method]
        if let arguments {
            payload["arguments"] = arguments
        }
        req.httpBody = try JSONSerialization.data(withJSONObject: payload)

        let (data, response): (Data, URLResponse)
        do {
            (data, response) = try await session.data(for: req)
        } catch {
            if error.isTaskCancellation || Task.isCancelled {
                throw CancellationError()
            }
            throw TorrentClientError.networkError(error.localizedDescription)
        }

        guard let http = response as? HTTPURLResponse else {
            throw TorrentClientError.invalidResponse("非 HTTP 响应")
        }

        if http.statusCode == 409 {
            if let nextSid = http.value(forHTTPHeaderField: "X-Transmission-Session-Id"),
               retriesLeft > 0 {
                sessionId = nextSid
                authenticatedRoute = candidate.route
                return try await rpcCallOnCandidate(
                    candidate,
                    method: method,
                    arguments: arguments,
                    retriesLeft: retriesLeft - 1
                )
            }
            throw TorrentClientError.serverError(409, "无法获取 X-Transmission-Session-Id")
        }

        if http.statusCode == 401 || http.statusCode == 403 {
            throw TorrentClientError.authenticationFailed("Transmission 账号密码错误 (HTTP \(http.statusCode))")
        }

        guard (200...299).contains(http.statusCode) else {
            let text = String(data: data, encoding: .utf8) ?? ""
            throw TorrentClientError.serverError(http.statusCode, text)
        }

        guard let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else {
            throw TorrentClientError.invalidResponse("Transmission JSON 解析失败")
        }

        let resultStr = (root["result"] as? String) ?? ""
        if resultStr != "success" {
            throw TorrentClientError.serverError(400, resultStr.isEmpty ? "RPC 调用失败" : resultStr)
        }

        return (root["arguments"] as? [String: Any]) ?? [:]
    }

    private func numericIds(_ torrents: [TorrentItem]) -> [Any] {
        torrents.map { t -> Any in
            if let numId = t.trNumericID { return numId }
            return t.hash
        }
    }

    private func acquireSyncGate() async {
        if !syncGateLocked {
            syncGateLocked = true
            return
        }
        await withCheckedContinuation { continuation in
            syncGateWaiters.append(continuation)
        }
    }

    private func releaseSyncGate() {
        if !syncGateWaiters.isEmpty {
            let next = syncGateWaiters.removeFirst()
            next.resume()
        } else {
            syncGateLocked = false
        }
    }

    func testConnection() async throws -> String {
        await acquireSyncGate()
        defer { releaseSyncGate() }
        try Task.checkCancellation()
        let args = try await rpcCall(method: "session-get", forceReprobe: true)
        let ver = (args["version"] as? String) ?? ""
        cachedVersion = ver
        return ver
    }

    private nonisolated static func elapsedMs(since start: ContinuousClock.Instant) -> Int {
        let dur = start.duration(to: ContinuousClock.now)
        let ms = dur.components.seconds * 1000 + dur.components.attoseconds / 1_000_000_000_000_000
        return Int(max(0, ms))
    }

    func syncMaindata(reset: Bool) async throws -> SyncDeltaResult {
        await acquireSyncGate()
        defer { releaseSyncGate() }
        try Task.checkCancellation()
        return try await executeSyncMaindataLocked(reset: reset)
    }

    private func executeSyncMaindataLocked(reset: Bool) async throws -> SyncDeltaResult {
        let doFullSync = reset || !hasFullSync

        let httpStart = ContinuousClock.now
        // session-get 先行确保 sessionId 有效，再串行拉取 stats 和种子列表
        // 注：actor 隔离要求 rpcCall 返回的 non-Sendable [String: Any] 不可跨隔离边界，
        // 因此不能使用 async let 并发（Swift 6 严格并发限制）
        let sessionArgs = try await rpcCall(method: "session-get", forceReprobe: reset)
        let statsArgs = try await rpcCall(method: "session-stats")
        var torrentReqArgs: [String: Any] = ["fields": Self.torrentFields]
        if !doFullSync {
            torrentReqArgs["ids"] = "recently-active"
        }
        let torrentArgs = try await rpcCall(method: "torrent-get", arguments: torrentReqArgs)
        let httpMs = Self.elapsedMs(since: httpStart)

        if let v = sessionArgs["version"] as? String, !v.isEmpty {
            cachedVersion = v
        }

        var freeSpace = (sessionArgs["download-dir-free-space"] as? Int64) ?? Int64((sessionArgs["download-dir-free-space"] as? Int) ?? 0)
        if freeSpace == 0, let dlDir = sessionArgs["download-dir"] as? String, !dlDir.isEmpty {
            if let fsArgs = try? await rpcCall(method: "free-space", arguments: ["path": dlDir]) {
                freeSpace = (fsArgs["size-bytes"] as? Int64) ?? Int64((fsArgs["size-bytes"] as? Int) ?? 0)
            }
        }

        let dlSpeed = (statsArgs["downloadSpeed"] as? Int64) ?? Int64((statsArgs["downloadSpeed"] as? Int) ?? 0)
        let upSpeed = (statsArgs["uploadSpeed"] as? Int64) ?? Int64((statsArgs["uploadSpeed"] as? Int) ?? 0)
        let curStats = statsArgs["current-stats"] as? [String: Any]
        let cumStats = statsArgs["cumulative-stats"] as? [String: Any]

        let dlLimitEnabled = (sessionArgs["speed-limit-down-enabled"] as? Bool) ?? false
        let upLimitEnabled = (sessionArgs["speed-limit-up-enabled"] as? Bool) ?? false
        let dlLimitKb = (sessionArgs["speed-limit-down"] as? Int64) ?? Int64((sessionArgs["speed-limit-down"] as? Int) ?? 0)
        let upLimitKb = (sessionArgs["speed-limit-up"] as? Int64) ?? Int64((sessionArgs["speed-limit-up"] as? Int) ?? 0)

        let transfer = ServerTransferState(
            dlInfoSpeed: dlSpeed,
            upInfoSpeed: upSpeed,
            dlInfoData: (curStats?["downloadedBytes"] as? Int64) ?? 0,
            upInfoData: (curStats?["uploadedBytes"] as? Int64) ?? 0,
            alltimeDl: (cumStats?["downloadedBytes"] as? Int64) ?? 0,
            alltimeUl: (cumStats?["uploadedBytes"] as? Int64) ?? 0,
            freeSpaceOnDisk: freeSpace,
            dlRateLimit: dlLimitEnabled ? dlLimitKb * 1024 : 0,
            upRateLimit: upLimitEnabled ? upLimitKb * 1024 : 0,
            useAltSpeedLimits: (sessionArgs["alt-speed-enabled"] as? Bool) ?? false,
            connectionStatus: cachedPortOpen == false ? "firewalled" : "connected",
            portOpen: cachedPortOpen
        )

        let mergeStart = ContinuousClock.now
        if doFullSync {
            cachedTorrentsByHash.removeAll()
            lastSnapshotTorrents = []
            lastSnapshotTags = []
            numericIdToHash.removeAll()
        }

        var removedHashes: [String] = []
        if let rawRemoved = torrentArgs["removed"] as? [Any] {
            for elem in rawRemoved {
                let removedId: Int? = if let i = elem as? Int { i }
                else if let i64 = elem as? Int64 { Int(i64) }
                else if let d = elem as? Double { Int(d) }
                else { nil }
                if let removedId, let removedHash = numericIdToHash.removeValue(forKey: removedId) {
                    cachedTorrentsByHash.removeValue(forKey: removedHash)
                    removedHashes.append(removedHash)
                }
            }
        }

        let rawList = (torrentArgs["torrents"] as? [[String: Any]]) ?? []
        let parsedBatch = rawList.map { Self.parseTrTorrent($0, serverID: server.id) }
        var deltaMap: [String: TorrentItem] = [:]
        var changedCount = removedHashes.count
        for t in parsedBatch {
            let previous = cachedTorrentsByHash[t.hash]
            if doFullSync || previous != t {
                cachedTorrentsByHash[t.hash] = t
                deltaMap[t.hash] = t
                changedCount += 1
            }
            if let numId = t.trNumericID {
                numericIdToHash[numId] = t.hash
            }
        }

        let torrentsChanged = doFullSync || !deltaMap.isEmpty || !removedHashes.isEmpty
        if doFullSync {
            hasFullSync = true
        }
        syncRid += 1

        if torrentsChanged || (lastSnapshotTorrents.isEmpty && !cachedTorrentsByHash.isEmpty) {
            let allItems = Array(cachedTorrentsByHash.values)
            lastSnapshotTorrents = allItems
            var allTagsSet = Set<String>()
            for t in allItems {
                allTagsSet.formUnion(t.tags)
            }
            lastSnapshotTags = allTagsSet.sorted()
        }

        let mergeMs = Self.elapsedMs(since: mergeStart)
        let metrics = SyncPerfMetrics(
            httpMs: httpMs,
            parseMs: 0,
            mergeMs: mergeMs,
            payloadBytes: 0,
            totalTorrents: lastSnapshotTorrents.count,
            changedTorrents: changedCount,
            fullUpdate: doFullSync,
            rid: syncRid
        )

        return SyncDeltaResult(
            fullUpdate: doFullSync,
            rid: syncRid,
            version: cachedVersion,
            torrents: lastSnapshotTorrents,
            removedHashes: removedHashes,
            updatedTorrents: torrentsChanged ? deltaMap : [:],
            categories: [],
            categoriesRemoved: [],
            tags: lastSnapshotTags,
            tagsRemoved: [],
            transferState: transfer,
            activeRoute: router.activeRoute,
            torrentsChanged: torrentsChanged,
            perfMetrics: metrics
        )
    }

    /// Lightweight widget sync requesting only the 10 minimal status/speed fields
    /// to stay well under WidgetKit's 30MB extension memory limit.
    func syncForWidget() async throws -> SyncDeltaResult {
        let sessionArgs = try await rpcCall(method: "session-get", forceReprobe: true)
        let statsArgs = try await rpcCall(method: "session-stats")
        let torrentArgs = try await rpcCall(method: "torrent-get", arguments: ["fields": Self.widgetTorrentFields])

        if let v = sessionArgs["version"] as? String, !v.isEmpty {
            cachedVersion = v
        }
        let freeSpace = (sessionArgs["download-dir-free-space"] as? Int64) ?? Int64((sessionArgs["download-dir-free-space"] as? Int) ?? 0)
        let dlSpeed = (statsArgs["downloadSpeed"] as? Int64) ?? Int64((statsArgs["downloadSpeed"] as? Int) ?? 0)
        let upSpeed = (statsArgs["uploadSpeed"] as? Int64) ?? Int64((statsArgs["uploadSpeed"] as? Int) ?? 0)
        let curStats = statsArgs["current-stats"] as? [String: Any]
        let cumStats = statsArgs["cumulative-stats"] as? [String: Any]

        let dlLimitEnabled = (sessionArgs["speed-limit-down-enabled"] as? Bool) ?? false
        let upLimitEnabled = (sessionArgs["speed-limit-up-enabled"] as? Bool) ?? false
        let dlLimitKb = (sessionArgs["speed-limit-down"] as? Int64) ?? Int64((sessionArgs["speed-limit-down"] as? Int) ?? 0)
        let upLimitKb = (sessionArgs["speed-limit-up"] as? Int64) ?? Int64((sessionArgs["speed-limit-up"] as? Int) ?? 0)

        let transfer = ServerTransferState(
            dlInfoSpeed: dlSpeed,
            upInfoSpeed: upSpeed,
            dlInfoData: (curStats?["downloadedBytes"] as? Int64) ?? 0,
            upInfoData: (curStats?["uploadedBytes"] as? Int64) ?? 0,
            alltimeDl: (cumStats?["downloadedBytes"] as? Int64) ?? 0,
            alltimeUl: (cumStats?["uploadedBytes"] as? Int64) ?? 0,
            freeSpaceOnDisk: freeSpace,
            dlRateLimit: dlLimitEnabled ? dlLimitKb * 1024 : 0,
            upRateLimit: upLimitEnabled ? upLimitKb * 1024 : 0,
            useAltSpeedLimits: (sessionArgs["alt-speed-enabled"] as? Bool) ?? false,
            connectionStatus: cachedPortOpen == false ? "firewalled" : "connected",
            portOpen: cachedPortOpen
        )
        let rawList = (torrentArgs["torrents"] as? [[String: Any]]) ?? []
        let items = rawList.map { Self.parseTrTorrent($0, serverID: server.id) }
        return SyncDeltaResult(
            fullUpdate: true,
            rid: 1,
            version: cachedVersion,
            torrents: items,
            removedHashes: [],
            updatedTorrents: [:],
            categories: [],
            categoriesRemoved: [],
            tags: [],
            tagsRemoved: [],
            transferState: transfer,
            activeRoute: router.activeRoute
        )
    }

    static func parseTrTorrent(_ dict: [String: Any], serverID: UUID) -> TorrentItem {
        func int64Val(_ key: String) -> Int64 {
            if let v = dict[key] as? Int64 { return v }
            if let v = dict[key] as? Int { return Int64(v) }
            if let v = dict[key] as? Double { return Int64(v) }
            return 0
        }
        func intVal(_ key: String) -> Int {
            if let v = dict[key] as? Int { return v }
            if let v = dict[key] as? Int64 { return Int(v) }
            return 0
        }

        let hash = (dict["hashString"] as? String) ?? UUID().uuidString
        let status = intVal("status")
        let isFinished = (dict["isFinished"] as? Bool) ?? false
        let errCode = intVal("error")
        let isStalled = (dict["isStalled"] as? Bool) ?? false
        let dlSpeed = int64Val("rateDownload")
        let upSpeed = int64Val("rateUpload")

        // 优先使用轻量级计数字段（列表轮询），兼容单种详情查询返回的内联数组
        let trackerStatsArr = (dict["trackerStats"] as? [[String: Any]]) ?? []
        let trackersArr = (dict["trackers"] as? [[String: Any]]) ?? []

        let trackers: [TorrentTracker]
        if !trackerStatsArr.isEmpty {
            // 单种详情或批量诊断查询返回了完整 trackerStats
            trackers = trackerStatsArr.map { ts in
                let succeeded = (ts["lastAnnounceSucceeded"] as? Bool) ?? false
                let hasAnnounced = (ts["hasAnnounced"] as? Bool) ?? true
                let timedOut = (ts["lastAnnounceTimedOut"] as? Bool) ?? false
                let announceState = (ts["announceState"] as? Int) ?? 0
                let rawResult = (ts["lastAnnounceResult"] as? String) ?? ""
                let resolvedStatus: Int
                let resolvedMsg: String
                if succeeded {
                    resolvedStatus = 2
                    resolvedMsg = rawResult
                } else if !hasAnnounced && rawResult.isEmpty && !timedOut {
                    resolvedStatus = (announceState == 2 || announceState == 3) ? 3 : 1
                    resolvedMsg = rawResult
                } else {
                    resolvedStatus = 4
                    resolvedMsg = (rawResult.isEmpty && timedOut) ? "Announce timed out" : rawResult
                }
                return TorrentTracker(
                    trId: ts["id"] as? Int,
                    url: (ts["announce"] as? String) ?? "",
                    status: resolvedStatus,
                    tier: (ts["tier"] as? Int) ?? 0,
                    numPeers: (ts["leeches"] as? Int) ?? 0,
                    numSeeds: (ts["seederCount"] as? Int) ?? 0,
                    numLeeches: (ts["leecherCount"] as? Int) ?? 0,
                    numDownloaded: (ts["downloadCount"] as? Int) ?? 0,
                    msg: resolvedMsg
                )
            }
        } else {
            // 轻量轮询：仅有 trackers 基本信息
            trackers = trackersArr.map { t in
                TorrentTracker(
                    trId: t["id"] as? Int,
                    url: (t["announce"] as? String) ?? "",
                    status: 0,
                    tier: (t["tier"] as? Int) ?? 0,
                    numPeers: 0,
                    numSeeds: 0,
                    numLeeches: 0,
                    numDownloaded: 0,
                    msg: ""
                )
            }
        }

        let peersArr = (dict["peers"] as? [[String: Any]]) ?? []
        let peers: [TorrentPeer] = peersArr.map { p in
            TorrentPeer(
                ip: (p["address"] as? String) ?? "",
                port: (p["port"] as? Int) ?? 0,
                client: (p["clientName"] as? String) ?? "",
                flags: (p["flagStr"] as? String) ?? "",
                progress: (p["progress"] as? Double) ?? 0,
                dlSpeed: (p["rateToClient"] as? Int64) ?? Int64((p["rateToClient"] as? Int) ?? 0),
                upSpeed: (p["rateToPeer"] as? Int64) ?? Int64((p["rateToPeer"] as? Int) ?? 0),
                downloaded: 0,
                uploaded: 0,
                relevance: 0,
                country: "",
                countryCode: "",
                connection: ((p["isUTP"] as? Bool) ?? false) ? "uTP" : "BT"
            )
        }

        let filesArr = (dict["files"] as? [[String: Any]]) ?? []
        let statsArr = (dict["fileStats"] as? [[String: Any]]) ?? []
        let files: [TorrentFileEntry] = filesArr.enumerated().map { idx, f in
            let length = (f["length"] as? Int64) ?? Int64((f["length"] as? Int) ?? 0)
            let done = (f["bytesCompleted"] as? Int64) ?? Int64((f["bytesCompleted"] as? Int) ?? 0)
            let fs = idx < statsArr.count ? statsArr[idx] : [:]
            let wanted = (fs["wanted"] as? Bool) ?? true
            let rawPrio = (fs["priority"] as? Int) ?? 0
            let mappedPrio: Int = !wanted ? 0 : (rawPrio > 0 ? 6 : 1)
            return TorrentFileEntry(
                id: idx,
                name: (f["name"] as? String) ?? "file_\(idx)",
                size: length,
                progress: length > 0 ? Double(done) / Double(length) : 0,
                priority: mappedPrio,
                isSeed: isFinished,
                availability: 1.0
            )
        }

        let labels = (dict["labels"] as? [String]) ?? []
        let totalSize = int64Val("totalSize")
        let left = int64Val("leftUntilDone")
        let primaryTracker = trackers.first?.url ?? ""
        // 轻量轮询使用计数字段，详情查询兼容内联数组
        let peersSendingToUs = intVal("peersSendingToUs")
        let peersGettingFromUs = intVal("peersGettingFromUs")
        let totalSeeds = trackerStatsArr.isEmpty ? peersSendingToUs : (trackers.map(\.numSeeds).max() ?? 0)
        let totalLeeches = trackerStatsArr.isEmpty ? peersGettingFromUs : (trackers.map(\.numLeeches).max() ?? 0)

        let dlLimited = (dict["downloadLimited"] as? Bool) ?? false
        let upLimited = (dict["uploadLimited"] as? Bool) ?? false
        let seedRatioMode = intVal("seedRatioMode")

        return TorrentItem(
            id: "\(serverID.uuidString)::\(hash)",
            serverID: serverID,
            serverType: .transmission,
            trNumericID: intVal("id"),
            hash: hash,
            name: (dict["name"] as? String) ?? hash,
            size: totalSize,
            totalSize: totalSize,
            progress: (dict["percentDone"] as? Double) ?? 0,
            state: TorrentUnifiedState.fromTrStatus(status, isFinished: isFinished, error: errCode, isStalled: isStalled, rateDownload: dlSpeed, rateUpload: upSpeed),
            rawState: errCode == 3 ? "tr_local_error_\(status)" : (errCode > 0 ? "tr_tracker_error_\(status)" : "tr_\(status)"),
            dlSpeed: dlSpeed,
            upSpeed: upSpeed,
            eta: int64Val("eta"),
            ratio: max(0, (dict["uploadRatio"] as? Double) ?? 0),
            category: "",
            tags: labels,
            savePath: (dict["downloadDir"] as? String) ?? "",
            contentPath: "\((dict["downloadDir"] as? String) ?? "")/\((dict["name"] as? String) ?? "")",
            tracker: primaryTracker,
            trackersCount: trackers.count,
            numSeeds: !peersArr.isEmpty ? peers.count : peersSendingToUs,
            numComplete: totalSeeds,
            numLeechs: !peersArr.isEmpty ? 0 : peersGettingFromUs,
            numIncomplete: totalLeeches,
            downloaded: int64Val("downloadedEver"),
            uploaded: int64Val("uploadedEver"),
            amountLeft: left,
            addedOn: int64Val("addedDate"),
            completionOn: int64Val("doneDate"),
            lastActivity: int64Val("activityDate"),
            timeActive: int64Val("secondsDownloading") + int64Val("secondsSeeding"),
            seedingTime: int64Val("secondsSeeding"),
            availability: 1.0,
            priority: intVal("queuePosition"),
            autoTmm: false,
            forceStart: false,
            superSeeding: false,
            sequentialDownload: (dict["sequentialDownload"] as? Bool) ?? false,
            firstLastPiecePrio: false,
            dlLimit: dlLimited ? int64Val("downloadLimit") * 1024 : 0,
            upLimit: upLimited ? int64Val("uploadLimit") * 1024 : 0,
            ratioLimit: seedRatioMode == 1 ? ((dict["seedRatioLimit"] as? Double) ?? -1) : (seedRatioMode == 2 ? -1 : -2),
            seedingTimeLimit: {
                let idleMode = intVal("seedIdleMode")
                return idleMode == 1 ? int64Val("seedIdleLimit") : (idleMode == 2 ? -1 : -2)
            }(),
            magnetUri: (dict["magnetLink"] as? String) ?? "",
            comment: (dict["comment"] as? String) ?? "",
            errorString: (dict["errorString"] as? String) ?? "",
            inlineTrackers: trackers,
            inlinePeers: peers,
            inlineFiles: files,
            trackerDomain: TorrentItem.extractTrackerDomain(from: primaryTracker),
            isPrivate: dict["isPrivate"] as? Bool
        )
    }

    func addTorrents(_ request: AddTorrentRequest) async throws {
        let lines = request.urlsText
            .split(whereSeparator: \.isNewline)
            .map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }
            .filter { !$0.isEmpty }

        for line in lines {
            var args: [String: Any] = [
                "filename": line,
                "paused": request.startPaused
            ]
            if !request.savePath.isEmpty { args["download-dir"] = request.savePath }
            if !request.tags.isEmpty { args["labels"] = request.tags }
            _ = try await rpcCall(method: "torrent-add", arguments: args)
        }

        for file in request.torrentFiles {
            var args: [String: Any] = [
                "metainfo": file.data.base64EncodedString(),
                "paused": request.startPaused
            ]
            if !request.savePath.isEmpty { args["download-dir"] = request.savePath }
            if !request.tags.isEmpty { args["labels"] = request.tags }
            _ = try await rpcCall(method: "torrent-add", arguments: args)
        }
    }

    func startTorrents(_ torrents: [TorrentItem]) async throws {
        guard !torrents.isEmpty else { return }
        _ = try await rpcCall(method: "torrent-start", arguments: ["ids": numericIds(torrents)])
    }

    func pauseTorrents(_ torrents: [TorrentItem]) async throws {
        guard !torrents.isEmpty else { return }
        _ = try await rpcCall(method: "torrent-stop", arguments: ["ids": numericIds(torrents)])
    }

    func recheckTorrents(_ torrents: [TorrentItem]) async throws {
        guard !torrents.isEmpty else { return }
        _ = try await rpcCall(method: "torrent-verify", arguments: ["ids": numericIds(torrents)])
    }

    func reannounceTorrents(_ torrents: [TorrentItem]) async throws {
        guard !torrents.isEmpty else { return }
        let chunkSize = 200
        var index = 0
        while index < torrents.count {
            let end = min(index + chunkSize, torrents.count)
            let chunk = Array(torrents[index..<end])
            _ = try await rpcCall(method: "torrent-reannounce", arguments: ["ids": numericIds(chunk)])
            index = end
        }
    }

    func deleteTorrents(_ torrents: [TorrentItem], deleteFiles: Bool) async throws {
        guard !torrents.isEmpty else { return }
        let chunkSize = 200
        var index = 0
        while index < torrents.count {
            let end = min(index + chunkSize, torrents.count)
            let chunk = Array(torrents[index..<end])
            _ = try await rpcCall(method: "torrent-remove", arguments: [
                "ids": numericIds(chunk),
                "delete-local-data": deleteFiles
            ])
            index = end
        }
    }

    func renameTorrent(_ torrent: TorrentItem, newName: String) async throws {
        _ = try await rpcCall(method: "torrent-rename-path", arguments: [
            "ids": numericIds([torrent]),
            "path": torrent.name,
            "name": newName
        ])
    }

    func setLocation(_ torrents: [TorrentItem], location: String, moveFiles: Bool) async throws {
        guard !torrents.isEmpty else { return }
        _ = try await rpcCall(method: "torrent-set-location", arguments: [
            "ids": numericIds(torrents),
            "location": location,
            "move": moveFiles
        ])
    }

    func setCategory(_ torrents: [TorrentItem], category: String) async throws {
        throw TorrentClientError.unsupported("Transmission 不支持分类，请使用标签 (Labels)")
    }

    func createCategory(name: String, savePath: String) async throws {
        throw TorrentClientError.unsupported("Transmission 不支持分类")
    }

    func editCategory(name: String, savePath: String) async throws {
        throw TorrentClientError.unsupported("Transmission 不支持分类")
    }

    func removeCategories(_ names: [String]) async throws {
        throw TorrentClientError.unsupported("Transmission 不支持分类")
    }

    func addTags(_ torrents: [TorrentItem], tags: [String]) async throws {
        for t in torrents {
            let merged = Array(Set(t.tags).union(tags)).sorted()
            _ = try await rpcCall(method: "torrent-set", arguments: [
                "ids": numericIds([t]),
                "labels": merged
            ])
        }
    }

    func removeTags(_ torrents: [TorrentItem], tags: [String]) async throws {
        let removeSet = Set(tags)
        for t in torrents {
            let remaining = t.tags.filter { !removeSet.contains($0) }
            _ = try await rpcCall(method: "torrent-set", arguments: [
                "ids": numericIds([t]),
                "labels": remaining
            ])
        }
    }

    func createTags(_ tags: [String]) async throws {}
    func deleteTags(_ tags: [String]) async throws {}

    func setDownloadLimit(_ torrents: [TorrentItem], bytesPerSec: Int64) async throws {
        let kbps = max(0, bytesPerSec / 1024)
        _ = try await rpcCall(method: "torrent-set", arguments: [
            "ids": numericIds(torrents),
            "downloadLimit": kbps,
            "downloadLimited": kbps > 0
        ])
    }

    func setUploadLimit(_ torrents: [TorrentItem], bytesPerSec: Int64) async throws {
        let kbps = max(0, bytesPerSec / 1024)
        _ = try await rpcCall(method: "torrent-set", arguments: [
            "ids": numericIds(torrents),
            "uploadLimit": kbps,
            "uploadLimited": kbps > 0
        ])
    }

    func setShareLimits(_ torrents: [TorrentItem], ratioLimit: Double, seedingTimeMinutes: Int64) async throws {
        var args: [String: Any] = ["ids": numericIds(torrents)]
        if ratioLimit >= 0 {
            args["seedRatioLimit"] = ratioLimit
            args["seedRatioMode"] = 1
        } else {
            args["seedRatioMode"] = ratioLimit == -1 ? 2 : 0
        }
        if seedingTimeMinutes >= 0 {
            args["seedIdleLimit"] = seedingTimeMinutes
            args["seedIdleMode"] = 1
        } else {
            args["seedIdleMode"] = seedingTimeMinutes == -1 ? 2 : 0
        }
        _ = try await rpcCall(method: "torrent-set", arguments: args)
    }

    func setAutoManagement(_ torrents: [TorrentItem], enabled: Bool) async throws {
        throw TorrentClientError.unsupported("Transmission 不支持自动种子管理")
    }

    func setForceStart(_ torrents: [TorrentItem], enabled: Bool) async throws {
        if enabled {
            _ = try await rpcCall(method: "torrent-start-now", arguments: ["ids": numericIds(torrents)])
        } else {
            _ = try await rpcCall(method: "torrent-stop", arguments: ["ids": numericIds(torrents)])
        }
    }

    func setSuperSeeding(_ torrents: [TorrentItem], enabled: Bool) async throws {
        throw TorrentClientError.unsupported("Transmission 不支持超级做种")
    }

    func toggleSequentialDownload(_ torrents: [TorrentItem]) async throws {
        for t in torrents {
            _ = try await rpcCall(method: "torrent-set", arguments: [
                "ids": numericIds([t]),
                "sequentialDownload": !t.sequentialDownload
            ])
        }
    }

    func toggleFirstLastPiecePrio(_ torrents: [TorrentItem]) async throws {
        throw TorrentClientError.unsupported("Transmission 不支持首尾块优先切换")
    }

    func adjustQueue(_ torrents: [TorrentItem], action: QueueAction) async throws {
        let method = switch action {
        case .top: "queue-move-top"
        case .up: "queue-move-up"
        case .down: "queue-move-down"
        case .bottom: "queue-move-bottom"
        }
        _ = try await rpcCall(method: method, arguments: ["ids": numericIds(torrents)])
    }

    func fetchTrackers(for torrent: TorrentItem) async throws -> [TorrentTracker] {
        let args = try await rpcCall(method: "torrent-get", arguments: [
            "ids": numericIds([torrent]),
            "fields": ["id", "hashString", "name", "trackers", "trackerStats", "totalSize", "status", "percentDone"]
        ])
        let list = (args["torrents"] as? [[String: Any]]) ?? []
        return list.first.map { Self.parseTrTorrent($0, serverID: server.id).inlineTrackers } ?? []
    }

    private static func parseTrTrackersOnly(_ dict: [String: Any]) -> (hash: String, trackers: [TorrentTracker])? {
        guard let hash = dict["hashString"] as? String, !hash.isEmpty else { return nil }
        let trackerStatsArr = (dict["trackerStats"] as? [[String: Any]]) ?? []
        if !trackerStatsArr.isEmpty {
            let parsed = trackerStatsArr.map { ts -> TorrentTracker in
                let succeeded = (ts["lastAnnounceSucceeded"] as? Bool) ?? false
                let hasAnnounced = (ts["hasAnnounced"] as? Bool) ?? true
                let timedOut = (ts["lastAnnounceTimedOut"] as? Bool) ?? false
                let announceState = (ts["announceState"] as? Int) ?? 0
                let rawResult = (ts["lastAnnounceResult"] as? String) ?? ""
                let resolvedStatus: Int
                let resolvedMsg: String
                if succeeded {
                    resolvedStatus = 2
                    resolvedMsg = rawResult
                } else if !hasAnnounced && rawResult.isEmpty && !timedOut {
                    resolvedStatus = (announceState == 2 || announceState == 3) ? 3 : 1
                    resolvedMsg = rawResult
                } else {
                    resolvedStatus = 4
                    resolvedMsg = (rawResult.isEmpty && timedOut) ? "Announce timed out" : rawResult
                }
                return TorrentTracker(
                    trId: ts["id"] as? Int,
                    url: (ts["announce"] as? String) ?? "",
                    status: resolvedStatus,
                    tier: (ts["tier"] as? Int) ?? 0,
                    numPeers: (ts["leeches"] as? Int) ?? 0,
                    numSeeds: (ts["seederCount"] as? Int) ?? 0,
                    numLeeches: (ts["leecherCount"] as? Int) ?? 0,
                    numDownloaded: (ts["downloadCount"] as? Int) ?? 0,
                    msg: resolvedMsg
                )
            }
            return (hash, parsed)
        }
        let trackersArr = (dict["trackers"] as? [[String: Any]]) ?? []
        let fallback = trackersArr.map { t in
            TorrentTracker(
                trId: t["id"] as? Int,
                url: (t["announce"] as? String) ?? "",
                status: 0,
                tier: (t["tier"] as? Int) ?? 0,
                numPeers: 0,
                numSeeds: 0,
                numLeeches: 0,
                numDownloaded: 0,
                msg: ""
            )
        }
        return (hash, fallback)
    }

    var supportsBatchTrackers: Bool { true }

    func fetchTrackersBatch(
        for torrents: [TorrentItem],
        maxConcurrency: Int,
        onProgress: (@Sendable (Int, Int) -> Void)?
    ) async throws -> [String: [TorrentTracker]] {
        let total = torrents.count
        guard total > 0 else { return [:] }
        let chunkSize = 400
        var results: [String: [TorrentTracker]] = [:]
        results.reserveCapacity(total)
        var completed = 0

        var index = 0
        while index < total {
            try Task.checkCancellation()
            let end = min(index + chunkSize, total)
            let chunk = Array(torrents[index..<end])
            let args = try await rpcCall(method: "torrent-get", arguments: [
                "ids": numericIds(chunk),
                "fields": ["id", "hashString", "trackers", "trackerStats"]
            ])
            let list = (args["torrents"] as? [[String: Any]]) ?? []
            for dict in list {
                if let entry = Self.parseTrTrackersOnly(dict) {
                    results[entry.hash] = entry.trackers
                }
            }
            completed += chunk.count
            onProgress?(completed, total)
            index = end
        }
        return results
    }

    func addTrackers(to torrent: TorrentItem, urls: [String]) async throws {
        guard !urls.isEmpty else { return }
        _ = try await rpcCall(method: "torrent-set", arguments: [
            "ids": numericIds([torrent]),
            "trackerAdd": urls
        ])
    }

    func editTracker(on torrent: TorrentItem, origUrl: String, newUrl: String, trackerId: Int?) async throws {
        if let trackerId {
            _ = try await rpcCall(method: "torrent-set", arguments: [
                "ids": numericIds([torrent]),
                "trackerReplace": [trackerId, newUrl]
            ])
            return
        }
        let trackers = try await fetchTrackers(for: torrent)
        guard let target = trackers.first(where: { $0.url == origUrl }), let id = target.trId else {
            throw TorrentClientError.invalidResponse("未找到对应 Tracker")
        }
        _ = try await rpcCall(method: "torrent-set", arguments: [
            "ids": numericIds([torrent]),
            "trackerReplace": [id, newUrl]
        ])
    }

    func removeTrackers(from torrent: TorrentItem, urls: [String], trackerIds: [Int]) async throws {
        var idsToRemove = trackerIds
        if idsToRemove.isEmpty && !urls.isEmpty {
            let trackers = try await fetchTrackers(for: torrent)
            let urlSet = Set(urls)
            idsToRemove = trackers.filter { urlSet.contains($0.url) }.compactMap(\.trId)
        }
        guard !idsToRemove.isEmpty else { return }
        _ = try await rpcCall(method: "torrent-set", arguments: [
            "ids": numericIds([torrent]),
            "trackerRemove": idsToRemove
        ])
    }

    func fetchPeers(for torrent: TorrentItem) async throws -> [TorrentPeer] {
        let args = try await rpcCall(method: "torrent-get", arguments: [
            "ids": numericIds([torrent]),
            "fields": ["id", "hashString", "name", "peers", "totalSize", "status", "percentDone"]
        ])
        let list = (args["torrents"] as? [[String: Any]]) ?? []
        return list.first.map { Self.parseTrTorrent($0, serverID: server.id).inlinePeers } ?? []
    }

    func banPeer(ipPort: String) async throws {
        throw TorrentClientError.unsupported("Transmission RPC 不支持单 IP 动态封禁")
    }

    func fetchFiles(for torrent: TorrentItem) async throws -> [TorrentFileEntry] {
        let args = try await rpcCall(method: "torrent-get", arguments: [
            "ids": numericIds([torrent]),
            "fields": ["id", "hashString", "name", "files", "fileStats", "totalSize", "status", "percentDone"]
        ])
        let list = (args["torrents"] as? [[String: Any]]) ?? []
        return list.first.map { Self.parseTrTorrent($0, serverID: server.id).inlineFiles } ?? []
    }

    func setFilesPriority(on torrent: TorrentItem, fileIndices: [Int], priority: Int) async throws {
        guard !fileIndices.isEmpty else { return }
        var args: [String: Any] = ["ids": numericIds([torrent])]
        if priority == 0 {
            args["files-unwanted"] = fileIndices
        } else {
            args["files-wanted"] = fileIndices
            if priority >= 6 {
                args["priority-high"] = fileIndices
            } else {
                args["priority-normal"] = fileIndices
            }
        }
        _ = try await rpcCall(method: "torrent-set", arguments: args)
    }

    func exportTorrent(_ torrent: TorrentItem) async throws -> Data {
        throw TorrentClientError.unsupported("Transmission RPC 不支持导出 .torrent 原文件，可复制磁力链接")
    }

    func toggleAltSpeedLimits() async throws {
        let cur = try await rpcCall(method: "session-get")
        let enabled = (cur["alt-speed-enabled"] as? Bool) ?? false
        _ = try await rpcCall(method: "session-set", arguments: ["alt-speed-enabled": !enabled])
    }

    func setGlobalSpeedLimits(downloadLimit: Int64, uploadLimit: Int64) async throws {
        let dlEnabled = downloadLimit > 0
        let upEnabled = uploadLimit > 0
        let dlKbps = dlEnabled ? max(1, downloadLimit / 1024) : 0
        let upKbps = upEnabled ? max(1, uploadLimit / 1024) : 0
        _ = try await rpcCall(method: "session-set", arguments: [
            "speed-limit-down-enabled": dlEnabled,
            "speed-limit-down": dlKbps,
            "speed-limit-up-enabled": upEnabled,
            "speed-limit-up": upKbps
        ])
    }

    func testPortConnectivity() async throws -> Bool {
        let args = try await rpcCall(method: "port-test")
        let isOpen = (args["port-is-open"] as? Bool) ?? false
        cachedPortOpen = isOpen
        return isOpen
    }

    func fetchPreferences() async throws -> ServerPreferences {
        let d = try await rpcCall(method: "session-get")
        let dlEnabled = (d["speed-limit-down-enabled"] as? Bool) ?? false
        let upEnabled = (d["speed-limit-up-enabled"] as? Bool) ?? false
        let dlKb = (d["speed-limit-down"] as? Int64) ?? Int64((d["speed-limit-down"] as? Int) ?? 0)
        let upKb = (d["speed-limit-up"] as? Int64) ?? Int64((d["speed-limit-up"] as? Int) ?? 0)
        let altDlKb = (d["alt-speed-down"] as? Int64) ?? Int64((d["alt-speed-down"] as? Int) ?? 0)
        let altUpKb = (d["alt-speed-up"] as? Int64) ?? Int64((d["alt-speed-up"] as? Int) ?? 0)
        let beginMinutes = max(0, min(1439, (d["alt-speed-time-begin"] as? Int) ?? (8 * 60)))
        let endMinutes = max(0, min(1439, (d["alt-speed-time-end"] as? Int) ?? (20 * 60)))
        let scheduleDaysMask = ((d["alt-speed-time-day"] as? Int) ?? 127) & 127

        return ServerPreferences(
            dlLimit: dlEnabled ? dlKb * 1024 : 0,
            upLimit: upEnabled ? upKb * 1024 : 0,
            altDlLimit: altDlKb * 1024,
            altUpLimit: altUpKb * 1024,
            altSpeedEnabled: (d["alt-speed-enabled"] as? Bool) ?? false,
            savePath: (d["download-dir"] as? String) ?? "",
            tempPath: (d["incomplete-dir"] as? String) ?? "",
            tempPathEnabled: (d["incomplete-dir-enabled"] as? Bool) ?? false,
            incompleteFilesExt: (d["rename-partial-files"] as? Bool) ?? false,
            preallocateAll: false,
            maxConnec: (d["peer-limit-global"] as? Int) ?? 200,
            maxConnecPerTorrent: (d["peer-limit-per-torrent"] as? Int) ?? 50,
            maxUploads: 0,
            maxUploadsPerTorrent: 0,
            queueingEnabled: (d["download-queue-enabled"] as? Bool) ?? false,
            maxActiveDownloads: (d["download-queue-size"] as? Int) ?? 5,
            maxActiveUploads: (d["seed-queue-size"] as? Int) ?? 5,
            maxActiveTorrents: 5,
            maxRatioEnabled: (d["seedRatioLimited"] as? Bool) ?? false,
            maxRatio: (d["seedRatioLimit"] as? Double) ?? 2.0,
            maxSeedingTimeEnabled: (d["idle-seeding-limit-enabled"] as? Bool) ?? false,
            maxSeedingTime: (d["idle-seeding-limit"] as? Int) ?? 30,
            schedulerEnabled: (d["alt-speed-time-enabled"] as? Bool) ?? false,
            scheduleFromHour: beginMinutes / 60,
            scheduleFromMinute: beginMinutes % 60,
            scheduleToHour: endMinutes / 60,
            scheduleToMinute: endMinutes % 60,
            scheduleDaysMask: scheduleDaysMask,
            listenPort: (d["peer-port"] as? Int) ?? 0,
            upnpEnabled: (d["port-forwarding-enabled"] as? Bool) ?? false
        )
    }

    func updatePreferences(_ prefs: ServerPreferences) async throws {
        let beginMinutes = max(0, min(23, prefs.scheduleFromHour)) * 60 + max(0, min(59, prefs.scheduleFromMinute))
        let endMinutes = max(0, min(23, prefs.scheduleToHour)) * 60 + max(0, min(59, prefs.scheduleToMinute))
        var args: [String: Any] = [
            "speed-limit-down-enabled": prefs.dlLimit > 0,
            "speed-limit-down": prefs.dlLimit > 0 ? max(1, prefs.dlLimit / 1024) : 0,
            "speed-limit-up-enabled": prefs.upLimit > 0,
            "speed-limit-up": prefs.upLimit > 0 ? max(1, prefs.upLimit / 1024) : 0,
            "alt-speed-down": max(0, prefs.altDlLimit / 1024),
            "alt-speed-up": max(0, prefs.altUpLimit / 1024),
            "alt-speed-enabled": prefs.altSpeedEnabled,
            "download-dir": prefs.savePath,
            "incomplete-dir": prefs.tempPath,
            "incomplete-dir-enabled": prefs.tempPathEnabled,
            "rename-partial-files": prefs.incompleteFilesExt,
            "peer-limit-global": prefs.maxConnec,
            "peer-limit-per-torrent": prefs.maxConnecPerTorrent,
            "download-queue-enabled": prefs.queueingEnabled,
            "download-queue-size": prefs.maxActiveDownloads,
            "seed-queue-size": prefs.maxActiveUploads,
            "seedRatioLimited": prefs.maxRatioEnabled,
            "seedRatioLimit": max(0, prefs.maxRatio),
            "idle-seeding-limit-enabled": prefs.maxSeedingTimeEnabled,
            "idle-seeding-limit": max(0, prefs.maxSeedingTime),
            "alt-speed-time-enabled": prefs.schedulerEnabled,
            "alt-speed-time-begin": beginMinutes,
            "alt-speed-time-end": endMinutes,
            "alt-speed-time-day": prefs.scheduleDaysMask & 127,
            "port-forwarding-enabled": prefs.upnpEnabled
        ]
        if (1...65535).contains(prefs.listenPort) {
            args["peer-port"] = prefs.listenPort
        }
        _ = try await rpcCall(method: "session-set", arguments: args)
    }

    func fetchServerLogs(lastKnownId: Int) async throws -> [QbLogEntry] {
        throw TorrentClientError.unsupported("Transmission RPC 不提供服务器端日志查询")
    }
}

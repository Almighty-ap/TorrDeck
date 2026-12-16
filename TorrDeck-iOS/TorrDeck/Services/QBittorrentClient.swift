import Foundation

actor QBittorrentClient: TorrentClientProtocol {
    private let server: ServerConfig
    private let session: URLSession
    private let ownsSession: Bool
    private let networkPath: any NetworkPathProviding
    private var router: EndpointRouter
    private var sidCookie: String?
    private var authenticatedRoute: ServerEndpointRoute?
    private var rid: Int = 0
    private var cachedVersion: String = ""
    private var cachedWebApiVersion: String = ""
    private var usesV5PauseResume: Bool = false
    private var supportsIncludeTrackers: Bool = false
    private var cachedTorrents: [String: TorrentItem] = [:]
    private var cachedCategories: [String: TorrentCategory] = [:]
    private var cachedTags: Set<String> = []
    private var cachedTransferState = ServerTransferState()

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

    private func endpoint(_ path: String, baseURL: String) throws -> URL {
        guard let url = URL(string: "\(baseURL)\(path)") else {
            throw TorrentClientError.invalidURL
        }
        return url
    }

    private static let formAllowedCharacters = CharacterSet(
        charactersIn: "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~"
    )

    nonisolated static func formEncode(_ params: [(String, String)]) -> Data {
        let encoded = params.map { key, value in
            let k = key.addingPercentEncoding(withAllowedCharacters: formAllowedCharacters) ?? key
            let v = value.addingPercentEncoding(withAllowedCharacters: formAllowedCharacters) ?? value
            return "\(k)=\(v)"
        }.joined(separator: "&")
        return Data(encoded.utf8)
    }

    private func formEncode(_ params: [(String, String)]) -> Data? {
        Self.formEncode(params)
    }

    private func login(using candidate: EndpointCandidate) async throws {
        let url = try endpoint("/api/v2/auth/login", baseURL: candidate.baseURL)
        var req = URLRequest(url: url)
        req.httpMethod = "POST"
        req.timeoutInterval = candidate.timeout
        req.setValue("application/x-www-form-urlencoded; charset=utf-8", forHTTPHeaderField: "Content-Type")
        ServerRequestHeaderInjector.applyHeaders(
            from: server,
            route: candidate.route,
            to: &req,
            defaultReferer: candidate.baseURL
        )
        req.httpBody = formEncode([("username", server.username), ("password", server.password)])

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
        let text = String(data: data, encoding: .utf8) ?? ""
        if http.statusCode == 403 {
            if text.lowercased().contains("banned") || text.contains("禁止") {
                throw TorrentClientError.ipBanned
            }
            throw TorrentClientError.authenticationFailed("登录被拒绝 (403)")
        }
        if (502...504).contains(http.statusCode) {
            throw TorrentClientError.serverError(http.statusCode, text)
        }
        if http.statusCode != 200 || text.trimmingCharacters(in: .whitespacesAndNewlines) == "Fails." {
            throw TorrentClientError.authenticationFailed("账号或密码错误")
        }

        if let setCookie = http.value(forHTTPHeaderField: "Set-Cookie"),
           let extracted = Self.extractSID(from: setCookie) {
            sidCookie = extracted
        } else if let cookies = HTTPCookieStorage.shared.cookies(for: url),
                  let sid = cookies.first(where: { $0.name == "SID" })?.value {
            sidCookie = sid
        } else {
            // IP whitelisted qBittorrent instances return Ok. without SID cookie
            sidCookie = ""
        }

        authenticatedRoute = candidate.route
        router.markSuccess(route: candidate.route)
        _ = try? await detectVersion(using: candidate)
    }

    static func extractSID(from setCookieHeader: String) -> String? {
        for part in setCookieHeader.split(separator: ";") {
            let trimmed = part.trimmingCharacters(in: .whitespaces)
            if trimmed.hasPrefix("SID=") {
                return String(trimmed.dropFirst(4))
            }
        }
        return nil
    }

    private func detectVersion(using candidate: EndpointCandidate) async throws -> String {
        let data = try await sendAuthorizedOnCandidate(
            candidate,
            path: "/api/v2/app/version",
            method: "GET",
            body: nil,
            contentType: nil,
            retryOnAuthFailure: false
        )
        let ver = String(data: data, encoding: .utf8)?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        cachedVersion = ver
        let cleaned = ver.lowercased().replacingOccurrences(of: "v", with: "")
        if let majorStr = cleaned.split(separator: ".").first, let major = Int(majorStr) {
            usesV5PauseResume = major >= 5
        }
        if let apiData = try? await sendAuthorizedOnCandidate(
            candidate,
            path: "/api/v2/app/webapiVersion",
            method: "GET",
            body: nil,
            contentType: nil,
            retryOnAuthFailure: false
        ) {
            cachedWebApiVersion = String(data: apiData, encoding: .utf8)?
                .trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        } else {
            cachedWebApiVersion = ""
        }
        supportsIncludeTrackers = Self.supportsIncludeTrackers(
            appVersion: cachedVersion,
            webApiVersion: cachedWebApiVersion
        )
        return ver
    }

    static func parseSemver(_ raw: String) -> (major: Int, minor: Int, patch: Int)? {
        var cleaned = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        if cleaned.hasPrefix("v") || cleaned.hasPrefix("V") {
            cleaned.removeFirst()
        }
        guard !cleaned.isEmpty else { return nil }
        let core = cleaned.split(whereSeparator: { $0 == "-" || $0 == "+" || $0 == " " }).first.map(String.init) ?? cleaned
        let parts = core.split(separator: ".")
        guard let majorStr = parts.first, let major = Int(majorStr) else { return nil }
        let minor = parts.count > 1 ? (Int(parts[1]) ?? 0) : 0
        let patch = parts.count > 2 ? (Int(parts[2]) ?? 0) : 0
        return (major, minor, patch)
    }

    static func supportsIncludeTrackers(appVersion: String, webApiVersion: String) -> Bool {
        if let api = parseSemver(webApiVersion) {
            return (api.major, api.minor, api.patch) >= (2, 11, 4)
        }
        if let app = parseSemver(appVersion) {
            return (app.major, app.minor, app.patch) >= (5, 1, 0)
        }
        return false
    }

    private func sendAuthorized(
        path: String,
        method: String,
        body: Data? = nil,
        contentType: String? = "application/x-www-form-urlencoded; charset=utf-8",
        retryOnAuthFailure: Bool = true,
        forceReprobe: Bool = false,
        allowFallback: Bool = true
    ) async throws -> Data {
        let candidate = router.currentCandidate(
            isCellularOnly: networkPath.isCellularOnly,
            pathGeneration: networkPath.pathGeneration,
            forceReprobe: forceReprobe
        )
        if authenticatedRoute != candidate.route {
            sidCookie = nil
        }

        do {
            let data = try await sendAuthorizedOnCandidate(
                candidate,
                path: path,
                method: method,
                body: body,
                contentType: contentType,
                retryOnAuthFailure: retryOnAuthFailure
            )
            router.markSuccess(route: candidate.route)
            return data
        } catch {
            if error.isTaskCancellation || Task.isCancelled {
                throw CancellationError()
            }
            if allowFallback,
               candidate.route == .local,
               EndpointRouter.isFallbackEligible(error),
               router.recordLocalFailure() {
                sidCookie = nil
                authenticatedRoute = nil
                #if TORRDECK_MAIN_APP
                let serverName = server.name
                Task { @MainActor in
                    AppLogger.shared.info("Route[\(serverName)]", "内网地址不可达，已自动回退至公网/主地址")
                }
                #endif
                return try await sendAuthorized(
                    path: path,
                    method: method,
                    body: body,
                    contentType: contentType,
                    retryOnAuthFailure: retryOnAuthFailure,
                    forceReprobe: false,
                    allowFallback: false
                )
            }
            throw error
        }
    }

    private func sendAuthorizedOnCandidate(
        _ candidate: EndpointCandidate,
        path: String,
        method: String,
        body: Data?,
        contentType: String?,
        retryOnAuthFailure: Bool
    ) async throws -> Data {
        if sidCookie == nil {
            try await login(using: candidate)
        }

        let url = try endpoint(path, baseURL: candidate.baseURL)
        var req = URLRequest(url: url)
        req.httpMethod = method
        req.timeoutInterval = candidate.timeout
        if let contentType, body != nil {
            req.setValue(contentType, forHTTPHeaderField: "Content-Type")
        }
        let defaultCookie = (sidCookie?.isEmpty == false) ? "SID=\(sidCookie!)" : nil
        ServerRequestHeaderInjector.applyHeaders(
            from: server,
            route: candidate.route,
            to: &req,
            defaultCookie: defaultCookie,
            defaultReferer: candidate.baseURL
        )
        req.httpBody = body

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
            throw TorrentClientError.invalidResponse("无有效 HTTP 状态码")
        }
        if http.statusCode == 403 {
            if retryOnAuthFailure {
                sidCookie = nil
                try await login(using: candidate)
                return try await sendAuthorizedOnCandidate(
                    candidate,
                    path: path,
                    method: method,
                    body: body,
                    contentType: contentType,
                    retryOnAuthFailure: false
                )
            }
            let bodyText = String(data: data, encoding: .utf8) ?? ""
            if bodyText.lowercased().contains("banned") {
                throw TorrentClientError.ipBanned
            }
            throw TorrentClientError.authenticationFailed("会话已失效 (403)")
        }
        guard (200...299).contains(http.statusCode) else {
            let msg = String(data: data, encoding: .utf8) ?? ""
            throw TorrentClientError.serverError(http.statusCode, msg)
        }
        return data
    }

    private func postForm(_ path: String, params: [(String, String)]) async throws {
        _ = try await sendAuthorized(path: path, method: "POST", body: formEncode(params))
    }

    private func postWithFallback(primaryPath: String, fallbackPath: String, params: [(String, String)]) async throws {
        do {
            try await postForm(primaryPath, params: params)
        } catch TorrentClientError.serverError(let code, _) where code == 404 {
            try await postForm(fallbackPath, params: params)
        }
    }

    func testConnection() async throws -> String {
        rid = 0
        sidCookie = nil
        authenticatedRoute = nil
        cachedVersion = ""
        cachedWebApiVersion = ""
        supportsIncludeTrackers = false
        let candidate = router.currentCandidate(
            isCellularOnly: networkPath.isCellularOnly,
            pathGeneration: networkPath.pathGeneration,
            forceReprobe: true
        )
        do {
            try await login(using: candidate)
            if cachedVersion.isEmpty {
                return try await detectVersion(using: candidate)
            }
            return cachedVersion
        } catch {
            if error.isTaskCancellation || Task.isCancelled {
                throw CancellationError()
            }
            if candidate.route == .local,
               EndpointRouter.isFallbackEligible(error),
               router.recordLocalFailure() {
                sidCookie = nil
                authenticatedRoute = nil
                let fallback = router.currentCandidate(
                    isCellularOnly: networkPath.isCellularOnly,
                    pathGeneration: networkPath.pathGeneration,
                    forceReprobe: false
                )
                try await login(using: fallback)
                if cachedVersion.isEmpty {
                    return try await detectVersion(using: fallback)
                }
                return cachedVersion
            }
            throw error
        }
    }

    func syncMaindata(reset: Bool) async throws -> SyncDeltaResult {
        if reset {
            rid = 0
            cachedTorrents.removeAll()
            cachedCategories.removeAll()
            cachedTags.removeAll()
            cachedTransferState = ServerTransferState()
        }
        let data = try await sendAuthorized(
            path: "/api/v2/sync/maindata?rid=\(rid)",
            method: "GET",
            forceReprobe: reset
        )
        guard let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else {
            throw TorrentClientError.invalidResponse("maindata JSON 解析失败")
        }

        let nextRid = root["rid"] as? Int ?? rid
        rid = nextRid
        let fullUpdate = (root["full_update"] as? Bool) ?? (nextRid == 1)

        if fullUpdate {
            cachedTorrents.removeAll()
            cachedCategories.removeAll()
            cachedTags.removeAll()
        }

        if let torrentsDict = root["torrents"] as? [String: [String: Any]] {
            for (hash, dict) in torrentsDict {
                if fullUpdate || cachedTorrents[hash] == nil {
                    cachedTorrents[hash] = Self.parseTorrentDict(hash: hash, dict: dict, serverID: server.id)
                } else {
                    cachedTorrents[hash] = Self.mergeDeltaTorrent(cachedTorrents[hash], hash: hash, rawDict: dict, serverID: server.id)
                }
            }
        }

        let removedHashes = (root["torrents_removed"] as? [String]) ?? []
        for h in removedHashes {
            cachedTorrents.removeValue(forKey: h)
        }

        if let catsDict = root["categories"] as? [String: [String: Any]] {
            for (name, cdict) in catsDict {
                cachedCategories[name] = TorrentCategory(name: name, savePath: (cdict["savePath"] as? String) ?? "")
            }
        }
        let categoriesRemoved = (root["categories_removed"] as? [String]) ?? []
        for c in categoriesRemoved {
            cachedCategories.removeValue(forKey: c)
        }

        if let newTags = root["tags"] as? [String] {
            cachedTags.formUnion(newTags)
        }
        let tagsRemoved = (root["tags_removed"] as? [String]) ?? []
        for t in tagsRemoved {
            cachedTags.remove(t)
        }

        if let stateDict = root["server_state"] as? [String: Any] {
            cachedTransferState = Self.mergeServerState(cachedTransferState, with: stateDict)
        }

        return SyncDeltaResult(
            fullUpdate: fullUpdate,
            rid: nextRid,
            version: cachedVersion,
            torrents: Array(cachedTorrents.values),
            removedHashes: removedHashes,
            updatedTorrents: cachedTorrents,
            categories: cachedCategories.values.sorted { $0.name < $1.name },
            categoriesRemoved: categoriesRemoved,
            tags: cachedTags.sorted(),
            tagsRemoved: tagsRemoved,
            transferState: cachedTransferState,
            activeRoute: router.activeRoute
        )
    }

    static func mergeServerState(_ current: ServerTransferState, with dict: [String: Any]) -> ServerTransferState {
        var next = current
        func int64Opt(_ key: String) -> Int64? {
            if let v = dict[key] as? Int64 { return v }
            if let v = dict[key] as? Int { return Int64(v) }
            if let v = dict[key] as? Double { return Int64(v) }
            return nil
        }
        if let v = int64Opt("dl_info_speed") { next.dlInfoSpeed = v }
        if let v = int64Opt("up_info_speed") { next.upInfoSpeed = v }
        if let v = int64Opt("dl_info_data") { next.dlInfoData = v }
        if let v = int64Opt("up_info_data") { next.upInfoData = v }
        if let v = int64Opt("alltime_dl") { next.alltimeDl = v }
        if let v = int64Opt("alltime_ul") { next.alltimeUl = v }
        if let v = int64Opt("free_space_on_disk") { next.freeSpaceOnDisk = v }
        if let v = int64Opt("dl_rate_limit") { next.dlRateLimit = v }
        if let v = int64Opt("up_rate_limit") { next.upRateLimit = v }
        if let v = dict["use_alt_speed_limits"] as? Bool { next.useAltSpeedLimits = v }
        if let v = dict["connection_status"] as? String { next.connectionStatus = v }
        return next
    }

    static func mergeDeltaTorrent(_ existing: TorrentItem?, hash: String, rawDict: [String: Any], serverID: UUID) -> TorrentItem {
        guard var item = existing else {
            return parseTorrentDict(hash: hash, dict: rawDict, serverID: serverID)
        }
        if let v = rawDict["name"] as? String { item.name = v }
        if let v = rawDict["size"] as? Int64 { item.size = v } else if let v = rawDict["size"] as? Int { item.size = Int64(v) }
        if let v = rawDict["total_size"] as? Int64 { item.totalSize = v } else if let v = rawDict["total_size"] as? Int { item.totalSize = Int64(v) }
        if let v = rawDict["progress"] as? Double { item.progress = v }
        if let v = rawDict["state"] as? String {
            item.rawState = v
            item.state = TorrentUnifiedState.fromQbState(v)
        }
        if let v = rawDict["dlspeed"] as? Int64 { item.dlSpeed = v } else if let v = rawDict["dlspeed"] as? Int { item.dlSpeed = Int64(v) }
        if let v = rawDict["upspeed"] as? Int64 { item.upSpeed = v } else if let v = rawDict["upspeed"] as? Int { item.upSpeed = Int64(v) }
        if let v = rawDict["eta"] as? Int64 { item.eta = v } else if let v = rawDict["eta"] as? Int { item.eta = Int64(v) }
        if let v = rawDict["ratio"] as? Double { item.ratio = v }
        if let v = rawDict["category"] as? String { item.category = v }
        if let v = rawDict["tags"] as? String {
            item.tags = v.split(separator: ",").map { $0.trimmingCharacters(in: .whitespaces) }.filter { !$0.isEmpty }
        }
        if let v = rawDict["save_path"] as? String { item.savePath = v }
        if let v = rawDict["content_path"] as? String { item.contentPath = v }
        if let v = rawDict["tracker"] as? String {
            item.tracker = v
            item.trackerDomain = TorrentItem.extractTrackerDomain(from: v)
        }
        if let v = rawDict["trackers_count"] as? Int { item.trackersCount = v }
        if let v = rawDict["num_seeds"] as? Int { item.numSeeds = v }
        if let v = rawDict["num_complete"] as? Int { item.numComplete = v }
        if let v = rawDict["num_leechs"] as? Int { item.numLeechs = v }
        if let v = rawDict["num_incomplete"] as? Int { item.numIncomplete = v }
        if let v = rawDict["downloaded"] as? Int64 { item.downloaded = v }
        if let v = rawDict["uploaded"] as? Int64 { item.uploaded = v }
        if let v = rawDict["amount_left"] as? Int64 { item.amountLeft = v }
        if let v = rawDict["added_on"] as? Int64 { item.addedOn = v }
        if let v = rawDict["completion_on"] as? Int64 { item.completionOn = v }
        if let v = rawDict["last_activity"] as? Int64 { item.lastActivity = v }
        if let v = rawDict["time_active"] as? Int64 { item.timeActive = v }
        if let v = rawDict["seeding_time"] as? Int64 { item.seedingTime = v }
        if let v = rawDict["availability"] as? Double { item.availability = v }
        if let v = rawDict["priority"] as? Int { item.priority = v }
        if let v = rawDict["auto_tmm"] as? Bool { item.autoTmm = v }
        if let v = rawDict["force_start"] as? Bool { item.forceStart = v }
        if let v = rawDict["super_seeding"] as? Bool { item.superSeeding = v }
        if let v = rawDict["seq_dl"] as? Bool { item.sequentialDownload = v }
        if let v = rawDict["f_l_piece_prio"] as? Bool { item.firstLastPiecePrio = v }
        if let v = rawDict["dl_limit"] as? Int64 { item.dlLimit = v }
        if let v = rawDict["up_limit"] as? Int64 { item.upLimit = v }
        if let v = rawDict["ratio_limit"] as? Double { item.ratioLimit = v }
        if let v = rawDict["seeding_time_limit"] as? Int64 { item.seedingTimeLimit = v }
        if let v = rawDict["magnet_uri"] as? String { item.magnetUri = v }
        return item
    }

    static func parseTorrentDict(hash: String, dict: [String: Any], serverID: UUID) -> TorrentItem {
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
        let rawState = (dict["state"] as? String) ?? "unknown"
        let tagsRaw = (dict["tags"] as? String) ?? ""
        let parsedTags = tagsRaw.split(separator: ",").map { $0.trimmingCharacters(in: .whitespaces) }.filter { !$0.isEmpty }

        let trackerUrl = (dict["tracker"] as? String) ?? ""
        return TorrentItem(
            id: "\(serverID.uuidString)::\(hash)",
            serverID: serverID,
            serverType: .qbittorrent,
            trNumericID: nil,
            hash: hash,
            name: (dict["name"] as? String) ?? hash,
            size: int64Val("size"),
            totalSize: max(int64Val("total_size"), int64Val("size")),
            progress: (dict["progress"] as? Double) ?? 0,
            state: TorrentUnifiedState.fromQbState(rawState),
            rawState: rawState,
            dlSpeed: int64Val("dlspeed"),
            upSpeed: int64Val("upspeed"),
            eta: int64Val("eta"),
            ratio: (dict["ratio"] as? Double) ?? 0,
            category: (dict["category"] as? String) ?? "",
            tags: parsedTags,
            savePath: (dict["save_path"] as? String) ?? "",
            contentPath: (dict["content_path"] as? String) ?? "",
            tracker: trackerUrl,
            trackersCount: intVal("trackers_count"),
            numSeeds: intVal("num_seeds"),
            numComplete: intVal("num_complete"),
            numLeechs: intVal("num_leechs"),
            numIncomplete: intVal("num_incomplete"),
            downloaded: int64Val("downloaded"),
            uploaded: int64Val("uploaded"),
            amountLeft: int64Val("amount_left"),
            addedOn: int64Val("added_on"),
            completionOn: int64Val("completion_on"),
            lastActivity: int64Val("last_activity"),
            timeActive: int64Val("time_active"),
            seedingTime: int64Val("seeding_time"),
            availability: (dict["availability"] as? Double) ?? 0,
            priority: intVal("priority"),
            autoTmm: (dict["auto_tmm"] as? Bool) ?? false,
            forceStart: (dict["force_start"] as? Bool) ?? false,
            superSeeding: (dict["super_seeding"] as? Bool) ?? false,
            sequentialDownload: (dict["seq_dl"] as? Bool) ?? false,
            firstLastPiecePrio: (dict["f_l_piece_prio"] as? Bool) ?? false,
            dlLimit: int64Val("dl_limit"),
            upLimit: int64Val("up_limit"),
            ratioLimit: (dict["ratio_limit"] as? Double) ?? -2,
            seedingTimeLimit: int64Val("seeding_time_limit"),
            magnetUri: (dict["magnet_uri"] as? String) ?? "",
            comment: (dict["comment"] as? String) ?? "",
            errorString: "",
            trackerDomain: TorrentItem.extractTrackerDomain(from: trackerUrl)
        )
    }

    static func parseServerState(_ dict: [String: Any]) -> ServerTransferState {
        func int64Val(_ key: String) -> Int64 {
            if let v = dict[key] as? Int64 { return v }
            if let v = dict[key] as? Int { return Int64(v) }
            if let v = dict[key] as? Double { return Int64(v) }
            return 0
        }
        return ServerTransferState(
            dlInfoSpeed: int64Val("dl_info_speed"),
            upInfoSpeed: int64Val("up_info_speed"),
            dlInfoData: int64Val("dl_info_data"),
            upInfoData: int64Val("up_info_data"),
            alltimeDl: int64Val("alltime_dl"),
            alltimeUl: int64Val("alltime_ul"),
            freeSpaceOnDisk: int64Val("free_space_on_disk"),
            dlRateLimit: int64Val("dl_rate_limit"),
            upRateLimit: int64Val("up_rate_limit"),
            useAltSpeedLimits: (dict["use_alt_speed_limits"] as? Bool) ?? false,
            connectionStatus: (dict["connection_status"] as? String) ?? "connected"
        )
    }

    func addTorrents(_ request: AddTorrentRequest) async throws {
        let boundary = "Boundary-\(UUID().uuidString)"
        var body = Data()

        func appendField(_ name: String, _ value: String) {
            body.append("--\(boundary)\r\n".data(using: .utf8)!)
            body.append("Content-Disposition: form-data; name=\"\(name)\"\r\n\r\n".data(using: .utf8)!)
            body.append("\(value)\r\n".data(using: .utf8)!)
        }

        if !request.urlsText.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            appendField("urls", request.urlsText.trimmingCharacters(in: .whitespacesAndNewlines))
        }
        if !request.savePath.isEmpty {
            appendField("savepath", request.savePath)
        }
        if !request.category.isEmpty {
            appendField("category", request.category)
        }
        if !request.tags.isEmpty {
            appendField("tags", request.tags.joined(separator: ","))
        }
        if request.startPaused {
            appendField(usesV5PauseResume ? "stopped" : "paused", "true")
            appendField("paused", "true")
        }
        if request.skipHashCheck {
            appendField("skip_checking", "true")
        }
        if let autoTMM = request.autoTMM {
            appendField("autoTMM", autoTMM ? "true" : "false")
        }
        if request.sequentialDownload {
            appendField("sequentialDownload", "true")
        }
        if request.firstLastPiecePrio {
            appendField("firstLastPiecePrio", "true")
        }
        if request.dlLimitBytesPerSec > 0 {
            appendField("dlLimit", "\(request.dlLimitBytesPerSec)")
        }
        if request.upLimitBytesPerSec > 0 {
            appendField("upLimit", "\(request.upLimitBytesPerSec)")
        }

        for file in request.torrentFiles {
            body.append("--\(boundary)\r\n".data(using: .utf8)!)
            body.append("Content-Disposition: form-data; name=\"torrents\"; filename=\"\(file.filename)\"\r\n".data(using: .utf8)!)
            body.append("Content-Type: application/x-bittorrent\r\n\r\n".data(using: .utf8)!)
            body.append(file.data)
            body.append("\r\n".data(using: .utf8)!)
        }
        body.append("--\(boundary)--\r\n".data(using: .utf8)!)

        let respData = try await sendAuthorized(
            path: "/api/v2/torrents/add",
            method: "POST",
            body: body,
            contentType: "multipart/form-data; boundary=\(boundary)"
        )
        let str = String(data: respData, encoding: .utf8)?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        if str == "Fails." {
            throw TorrentClientError.serverError(400, "添加种子被服务器拒绝")
        }
    }

    private func hashesString(_ torrents: [TorrentItem]) -> String {
        torrents.map(\.hash).joined(separator: "|")
    }

    func startTorrents(_ torrents: [TorrentItem]) async throws {
        guard !torrents.isEmpty else { return }
        let params = [("hashes", hashesString(torrents))]
        if usesV5PauseResume {
            try await postWithFallback(primaryPath: "/api/v2/torrents/start", fallbackPath: "/api/v2/torrents/resume", params: params)
        } else {
            try await postWithFallback(primaryPath: "/api/v2/torrents/resume", fallbackPath: "/api/v2/torrents/start", params: params)
        }
    }

    func pauseTorrents(_ torrents: [TorrentItem]) async throws {
        guard !torrents.isEmpty else { return }
        let params = [("hashes", hashesString(torrents))]
        if usesV5PauseResume {
            try await postWithFallback(primaryPath: "/api/v2/torrents/stop", fallbackPath: "/api/v2/torrents/pause", params: params)
        } else {
            try await postWithFallback(primaryPath: "/api/v2/torrents/pause", fallbackPath: "/api/v2/torrents/stop", params: params)
        }
    }

    func recheckTorrents(_ torrents: [TorrentItem]) async throws {
        guard !torrents.isEmpty else { return }
        try await postForm("/api/v2/torrents/recheck", params: [("hashes", hashesString(torrents))])
    }

    func reannounceTorrents(_ torrents: [TorrentItem]) async throws {
        guard !torrents.isEmpty else { return }
        let chunkSize = 200
        var index = 0
        while index < torrents.count {
            let end = min(index + chunkSize, torrents.count)
            let chunk = Array(torrents[index..<end])
            try await postForm("/api/v2/torrents/reannounce", params: [("hashes", hashesString(chunk))])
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
            try await postForm("/api/v2/torrents/delete", params: [
                ("hashes", hashesString(chunk)),
                ("deleteFiles", deleteFiles ? "true" : "false")
            ])
            index = end
        }
    }

    func renameTorrent(_ torrent: TorrentItem, newName: String) async throws {
        try await postForm("/api/v2/torrents/rename", params: [("hash", torrent.hash), ("name", newName)])
    }

    func setLocation(_ torrents: [TorrentItem], location: String, moveFiles: Bool) async throws {
        guard !torrents.isEmpty else { return }
        try await postForm("/api/v2/torrents/setLocation", params: [
            ("hashes", hashesString(torrents)),
            ("location", location)
        ])
    }

    func setCategory(_ torrents: [TorrentItem], category: String) async throws {
        guard !torrents.isEmpty else { return }
        try await postForm("/api/v2/torrents/setCategory", params: [
            ("hashes", hashesString(torrents)),
            ("category", category)
        ])
    }

    func createCategory(name: String, savePath: String) async throws {
        try await postForm("/api/v2/torrents/createCategory", params: [
            ("category", name),
            ("savePath", savePath)
        ])
    }

    func editCategory(name: String, savePath: String) async throws {
        try await postForm("/api/v2/torrents/editCategory", params: [
            ("category", name),
            ("savePath", savePath)
        ])
    }

    func removeCategories(_ names: [String]) async throws {
        guard !names.isEmpty else { return }
        try await postForm("/api/v2/torrents/removeCategories", params: [
            ("categories", names.joined(separator: "\n"))
        ])
    }

    func addTags(_ torrents: [TorrentItem], tags: [String]) async throws {
        guard !torrents.isEmpty, !tags.isEmpty else { return }
        try await postForm("/api/v2/torrents/addTags", params: [
            ("hashes", hashesString(torrents)),
            ("tags", tags.joined(separator: ","))
        ])
    }

    func removeTags(_ torrents: [TorrentItem], tags: [String]) async throws {
        guard !torrents.isEmpty else { return }
        try await postForm("/api/v2/torrents/removeTags", params: [
            ("hashes", hashesString(torrents)),
            ("tags", tags.joined(separator: ","))
        ])
    }

    func createTags(_ tags: [String]) async throws {
        guard !tags.isEmpty else { return }
        try await postForm("/api/v2/torrents/createTags", params: [("tags", tags.joined(separator: ","))])
    }

    func deleteTags(_ tags: [String]) async throws {
        guard !tags.isEmpty else { return }
        try await postForm("/api/v2/torrents/deleteTags", params: [("tags", tags.joined(separator: ","))])
    }

    func setDownloadLimit(_ torrents: [TorrentItem], bytesPerSec: Int64) async throws {
        guard !torrents.isEmpty else { return }
        try await postForm("/api/v2/torrents/setDownloadLimit", params: [
            ("hashes", hashesString(torrents)),
            ("limit", "\(max(0, bytesPerSec))")
        ])
    }

    func setUploadLimit(_ torrents: [TorrentItem], bytesPerSec: Int64) async throws {
        guard !torrents.isEmpty else { return }
        try await postForm("/api/v2/torrents/setUploadLimit", params: [
            ("hashes", hashesString(torrents)),
            ("limit", "\(max(0, bytesPerSec))")
        ])
    }

    func setShareLimits(_ torrents: [TorrentItem], ratioLimit: Double, seedingTimeMinutes: Int64) async throws {
        guard !torrents.isEmpty else { return }
        try await postForm("/api/v2/torrents/setShareLimits", params: [
            ("hashes", hashesString(torrents)),
            ("ratioLimit", String(ratioLimit)),
            ("seedingTimeLimit", "\(seedingTimeMinutes)"),
            ("inactiveSeedingTimeLimit", "-2")
        ])
    }

    func setAutoManagement(_ torrents: [TorrentItem], enabled: Bool) async throws {
        guard !torrents.isEmpty else { return }
        try await postForm("/api/v2/torrents/setAutoManagement", params: [
            ("hashes", hashesString(torrents)),
            ("enable", enabled ? "true" : "false")
        ])
    }

    func setForceStart(_ torrents: [TorrentItem], enabled: Bool) async throws {
        guard !torrents.isEmpty else { return }
        try await postForm("/api/v2/torrents/setForceStart", params: [
            ("hashes", hashesString(torrents)),
            ("value", enabled ? "true" : "false")
        ])
    }

    func setSuperSeeding(_ torrents: [TorrentItem], enabled: Bool) async throws {
        guard !torrents.isEmpty else { return }
        try await postForm("/api/v2/torrents/setSuperSeeding", params: [
            ("hashes", hashesString(torrents)),
            ("value", enabled ? "true" : "false")
        ])
    }

    func toggleSequentialDownload(_ torrents: [TorrentItem]) async throws {
        guard !torrents.isEmpty else { return }
        try await postForm("/api/v2/torrents/toggleSequentialDownload", params: [("hashes", hashesString(torrents))])
    }

    func toggleFirstLastPiecePrio(_ torrents: [TorrentItem]) async throws {
        guard !torrents.isEmpty else { return }
        try await postForm("/api/v2/torrents/toggleFirstLastPiecePrio", params: [("hashes", hashesString(torrents))])
    }

    func adjustQueue(_ torrents: [TorrentItem], action: QueueAction) async throws {
        guard !torrents.isEmpty else { return }
        let suffix: String = switch action {
        case .top: "topPrio"
        case .up: "increasePrio"
        case .down: "decreasePrio"
        case .bottom: "bottomPrio"
        }
        try await postForm("/api/v2/torrents/\(suffix)", params: [("hashes", hashesString(torrents))])
    }

    var supportsBatchTrackers: Bool {
        get async {
            if sidCookie == nil {
                try? await ensureSessionInitialized()
            }
            return supportsIncludeTrackers
        }
    }

    private func ensureSessionInitialized() async throws {
        if sidCookie != nil { return }
        let candidate = router.currentCandidate(
            isCellularOnly: networkPath.isCellularOnly,
            pathGeneration: networkPath.pathGeneration,
            forceReprobe: false
        )
        do {
            try await login(using: candidate)
            router.markSuccess(route: candidate.route)
        } catch {
            if error.isTaskCancellation || Task.isCancelled {
                throw CancellationError()
            }
            if candidate.route == .local,
               EndpointRouter.isFallbackEligible(error),
               router.recordLocalFailure() {
                sidCookie = nil
                authenticatedRoute = nil
                let fallback = router.currentCandidate(
                    isCellularOnly: networkPath.isCellularOnly,
                    pathGeneration: networkPath.pathGeneration,
                    forceReprobe: false
                )
                try await login(using: fallback)
                router.markSuccess(route: fallback.route)
                return
            }
            throw error
        }
    }

    static func parseTrackersArray(_ arr: [[String: Any]]) -> [TorrentTracker] {
        arr.map { item in
            TorrentTracker(
                trId: nil,
                url: (item["url"] as? String) ?? "",
                status: (item["status"] as? Int) ?? 0,
                tier: (item["tier"] as? Int) ?? 0,
                numPeers: (item["num_peers"] as? Int) ?? 0,
                numSeeds: (item["num_seeds"] as? Int) ?? 0,
                numLeeches: (item["num_leeches"] as? Int) ?? (item["num_leechs"] as? Int) ?? 0,
                numDownloaded: (item["num_downloaded"] as? Int) ?? 0,
                msg: (item["msg"] as? String) ?? ""
            )
        }
    }

    func fetchTrackers(for torrent: TorrentItem) async throws -> [TorrentTracker] {
        let data = try await sendAuthorized(path: "/api/v2/torrents/trackers?hash=\(torrent.hash)", method: "GET")
        guard let arr = try? JSONSerialization.jsonObject(with: data) as? [[String: Any]] else {
            return []
        }
        return Self.parseTrackersArray(arr)
    }

    private func fetchTrackersInfoChunk(path: String) async throws -> (byHash: [String: [TorrentTracker]], sawTrackersField: Bool, count: Int) {
        let data = try await sendAuthorized(path: path, method: "GET")
        guard let arr = try? JSONSerialization.jsonObject(with: data) as? [[String: Any]] else {
            throw TorrentClientError.invalidResponse("torrents/info JSON 解析失败")
        }
        var byHash: [String: [TorrentTracker]] = [:]
        byHash.reserveCapacity(arr.count)
        var sawTrackersField = false
        for item in arr {
            guard let hash = item["hash"] as? String, !hash.isEmpty else { continue }
            if let rawTrackers = item["trackers"] as? [[String: Any]] {
                sawTrackersField = true
                byHash[hash] = Self.parseTrackersArray(rawTrackers)
            }
        }
        return (byHash, sawTrackersField, arr.count)
    }

    private func fetchTrackersViaInfo(
        for torrents: [TorrentItem],
        maxConcurrency: Int,
        onProgress: (@Sendable (Int, Int) -> Void)?
    ) async throws -> (results: [String: [TorrentTracker]], supported: Bool) {
        let total = torrents.count
        let fetchUnfiltered = (!cachedTorrents.isEmpty && total * 2 >= cachedTorrents.count)
            || (cachedTorrents.isEmpty && total > 80)

        if fetchUnfiltered {
            let parsed = try await fetchTrackersInfoChunk(path: "/api/v2/torrents/info?includeTrackers=true")
            if parsed.count > 0 && !parsed.sawTrackersField {
                return ([:], false)
            }
            var results: [String: [TorrentTracker]] = [:]
            results.reserveCapacity(total)
            for t in torrents {
                if let list = parsed.byHash[t.hash] {
                    results[t.hash] = list
                }
            }
            onProgress?(total, total)
            return (results, true)
        }

        let chunkSize = 80
        var chunks: [[TorrentItem]] = []
        var idx = 0
        while idx < total {
            let end = min(idx + chunkSize, total)
            chunks.append(Array(torrents[idx..<end]))
            idx = end
        }

        if chunks.count == 1, let onlyChunk = chunks.first {
            let hashesParam = onlyChunk.map(\.hash).joined(separator: "%7C")
            let parsed = try await fetchTrackersInfoChunk(path: "/api/v2/torrents/info?includeTrackers=true&hashes=\(hashesParam)")
            if parsed.count > 0 && !parsed.sawTrackersField {
                return ([:], false)
            }
            var results: [String: [TorrentTracker]] = [:]
            results.reserveCapacity(onlyChunk.count)
            for t in onlyChunk {
                if let list = parsed.byHash[t.hash] {
                    results[t.hash] = list
                }
            }
            onProgress?(total, total)
            return (results, true)
        }

        let limit = max(1, min(maxConcurrency, min(8, chunks.count)))
        var results: [String: [TorrentTracker]] = [:]
        results.reserveCapacity(total)
        var completed = 0
        var anyNonEmptySawTrackers = false
        var anyNonEmptyMissingTrackers = false

        try await withThrowingTaskGroup(of: (chunk: [TorrentItem], byHash: [String: [TorrentTracker]], sawTrackersField: Bool, count: Int).self) { group in
            var nextChunkIdx = 0
            for _ in 0..<limit {
                let chunk = chunks[nextChunkIdx]
                nextChunkIdx += 1
                group.addTask {
                    let hashesParam = chunk.map(\.hash).joined(separator: "%7C")
                    let parsed = try await self.fetchTrackersInfoChunk(path: "/api/v2/torrents/info?includeTrackers=true&hashes=\(hashesParam)")
                    return (chunk, parsed.byHash, parsed.sawTrackersField, parsed.count)
                }
            }

            var lastProgressEmit = ContinuousClock.now
            while let res = try await group.next() {
                if res.count > 0 {
                    if res.sawTrackersField {
                        anyNonEmptySawTrackers = true
                    } else {
                        anyNonEmptyMissingTrackers = true
                        group.cancelAll()
                        break
                    }
                }
                for t in res.chunk {
                    if let list = res.byHash[t.hash] {
                        results[t.hash] = list
                    }
                }
                completed += res.chunk.count
                if let onProgress {
                    let now = ContinuousClock.now
                    if completed == total || now - lastProgressEmit >= .milliseconds(80) {
                        lastProgressEmit = now
                        onProgress(completed, total)
                    }
                }
                if Task.isCancelled {
                    group.cancelAll()
                    throw CancellationError()
                }
                if nextChunkIdx < chunks.count {
                    let chunk = chunks[nextChunkIdx]
                    nextChunkIdx += 1
                    group.addTask {
                        let hashesParam = chunk.map(\.hash).joined(separator: "%7C")
                        let parsed = try await self.fetchTrackersInfoChunk(path: "/api/v2/torrents/info?includeTrackers=true&hashes=\(hashesParam)")
                        return (chunk, parsed.byHash, parsed.sawTrackersField, parsed.count)
                    }
                }
            }
        }

        if anyNonEmptyMissingTrackers && !anyNonEmptySawTrackers {
            return ([:], false)
        }
        return (results, true)
    }

    func fetchTrackersBatch(
        for torrents: [TorrentItem],
        maxConcurrency: Int,
        onProgress: (@Sendable (Int, Int) -> Void)?
    ) async throws -> [String: [TorrentTracker]] {
        let total = torrents.count
        guard total > 0 else { return [:] }

        if sidCookie == nil {
            try await ensureSessionInitialized()
        }

        if supportsIncludeTrackers {
            do {
                let batch = try await fetchTrackersViaInfo(
                    for: torrents,
                    maxConcurrency: maxConcurrency,
                    onProgress: onProgress
                )
                if batch.supported {
                    return batch.results
                }
                supportsIncludeTrackers = false
            } catch is CancellationError {
                throw CancellationError()
            } catch let err as TorrentClientError {
                switch err {
                case .authenticationFailed, .ipBanned, .networkError:
                    throw err
                case .invalidURL, .serverError, .invalidResponse, .unsupported:
                    supportsIncludeTrackers = false
                }
            }
        }

        let limit = max(1, min(maxConcurrency, 16))
        var results: [String: [TorrentTracker]] = [:]
        results.reserveCapacity(total)
        var completed = 0
        var firstError: (any Error)? = nil
        var startIndex = 0

        // 若尚未建立会话 Cookie，先串行完成首条请求以复用 SID，避免并发触发多次登录
        if sidCookie == nil, let first = torrents.first {
            try Task.checkCancellation()
            do {
                let list = try await self.fetchTrackers(for: first)
                results[first.hash] = list
            } catch {
                if case TorrentClientError.authenticationFailed = error { throw error }
                if case TorrentClientError.ipBanned = error { throw error }
                firstError = error
            }
            completed = 1
            onProgress?(completed, total)
            startIndex = 1
        }

        if startIndex < total {
            try await withThrowingTaskGroup(of: (String, [TorrentTracker]?, (any Error)?).self) { group in
                var nextIndex = startIndex
                let remaining = total - startIndex
                let initialCount = min(limit, remaining)
                for _ in 0..<initialCount {
                    let torrent = torrents[nextIndex]
                    nextIndex += 1
                    group.addTask {
                        do {
                            let list = try await self.fetchTrackers(for: torrent)
                            return (torrent.hash, list, nil)
                        } catch {
                            return (torrent.hash, nil, error)
                        }
                    }
                }

                var lastProgressEmit = ContinuousClock.now
                while let (hash, trackers, error) = try await group.next() {
                    completed += 1
                    if let trackers {
                        results[hash] = trackers
                    } else if let error {
                        if case TorrentClientError.authenticationFailed = error {
                            group.cancelAll()
                            throw error
                        }
                        if case TorrentClientError.ipBanned = error {
                            group.cancelAll()
                            throw error
                        }
                        if firstError == nil {
                            firstError = error
                        }
                    }
                    if let onProgress {
                        let now = ContinuousClock.now
                        if completed == total || now - lastProgressEmit >= .milliseconds(80) {
                            lastProgressEmit = now
                            onProgress(completed, total)
                        }
                    }

                    if Task.isCancelled {
                        group.cancelAll()
                        throw CancellationError()
                    }

                    if nextIndex < total {
                        let torrent = torrents[nextIndex]
                        nextIndex += 1
                        group.addTask {
                            do {
                                let list = try await self.fetchTrackers(for: torrent)
                                return (torrent.hash, list, nil)
                            } catch {
                                return (torrent.hash, nil, error)
                            }
                        }
                    }
                }
            }
        }

        if results.isEmpty, let firstError {
            throw firstError
        }
        return results
    }

    func addTrackers(to torrent: TorrentItem, urls: [String]) async throws {
        guard !urls.isEmpty else { return }
        try await postForm("/api/v2/torrents/addTrackers", params: [
            ("hash", torrent.hash),
            ("urls", urls.joined(separator: "\n"))
        ])
    }

    func editTracker(on torrent: TorrentItem, origUrl: String, newUrl: String, trackerId: Int?) async throws {
        try await postForm("/api/v2/torrents/editTracker", params: [
            ("hash", torrent.hash),
            ("origUrl", origUrl),
            ("newUrl", newUrl)
        ])
    }

    func removeTrackers(from torrent: TorrentItem, urls: [String], trackerIds: [Int]) async throws {
        guard !urls.isEmpty else { return }
        try await postForm("/api/v2/torrents/removeTrackers", params: [
            ("hash", torrent.hash),
            ("urls", urls.joined(separator: "|"))
        ])
    }

    func fetchPeers(for torrent: TorrentItem) async throws -> [TorrentPeer] {
        let data = try await sendAuthorized(path: "/api/v2/sync/torrentPeers?hash=\(torrent.hash)&rid=0", method: "GET")
        guard let obj = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let peersMap = obj["peers"] as? [String: [String: Any]] else {
            return []
        }
        return peersMap.map { _, p in
            TorrentPeer(
                ip: (p["ip"] as? String) ?? "",
                port: (p["port"] as? Int) ?? 0,
                client: (p["client"] as? String) ?? "",
                flags: (p["flags"] as? String) ?? "",
                progress: (p["progress"] as? Double) ?? 0,
                dlSpeed: (p["dl_speed"] as? Int64) ?? Int64((p["dl_speed"] as? Int) ?? 0),
                upSpeed: (p["up_speed"] as? Int64) ?? Int64((p["up_speed"] as? Int) ?? 0),
                downloaded: (p["downloaded"] as? Int64) ?? Int64((p["downloaded"] as? Int) ?? 0),
                uploaded: (p["uploaded"] as? Int64) ?? Int64((p["uploaded"] as? Int) ?? 0),
                relevance: (p["relevance"] as? Double) ?? 0,
                country: (p["country"] as? String) ?? "",
                countryCode: (p["country_code"] as? String) ?? "",
                connection: (p["connection"] as? String) ?? ""
            )
        }
    }

    func banPeer(ipPort: String) async throws {
        let normalized = Self.normalizeBanPeerEndpoint(ipPort)
        try await postForm("/api/v2/transfer/banPeers", params: [("peers", normalized)])
    }

    nonisolated static func normalizeBanPeerEndpoint(_ raw: String) -> String {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        if trimmed.hasPrefix("[") { return trimmed }
        if let firstColon = trimmed.firstIndex(of: ":"),
           let lastColon = trimmed.lastIndex(of: ":"),
           firstColon != lastColon {
            let host = String(trimmed[..<lastColon])
            let port = String(trimmed[trimmed.index(after: lastColon)...])
            if !port.isEmpty, port.allSatisfy(\.isNumber) {
                return "[\(host)]:\(port)"
            }
        }
        return trimmed
    }

    private struct WidgetQBTransferDTO: Decodable {
        let dl_info_speed: Int64?
        let up_info_speed: Int64?
        let dl_info_data: Int64?
        let up_info_data: Int64?
        let dl_rate_limit: Int64?
        let up_rate_limit: Int64?
        let connection_status: String?
    }

    private struct WidgetQBTorrentDTO: Decodable {
        let hash: String?
        let name: String?
        let progress: Double?
        let state: String?
        let dlspeed: Int64?
        let upspeed: Int64?
    }

    /// Low-memory widget sync using minimal Decodable DTOs to stay well within WidgetKit's 30MB cap.
    func syncForWidget() async throws -> SyncDeltaResult {
        let transferData = try await sendAuthorized(path: "/api/v2/transfer/info", method: "GET", forceReprobe: true)
        let torrentsData = try await sendAuthorized(path: "/api/v2/torrents/info", method: "GET")
        let decoder = JSONDecoder()
        let transferDTO = try? decoder.decode(WidgetQBTransferDTO.self, from: transferData)
        let torrentDTOs = (try? decoder.decode([WidgetQBTorrentDTO].self, from: torrentsData)) ?? []

        var useAlt = false
        if let altData = try? await sendAuthorized(path: "/api/v2/transfer/speedLimitsMode", method: "GET"),
           let altText = String(data: altData, encoding: .utf8)?.trimmingCharacters(in: .whitespacesAndNewlines) {
            useAlt = (altText == "1")
        }

        let transfer = ServerTransferState(
            dlInfoSpeed: transferDTO?.dl_info_speed ?? 0,
            upInfoSpeed: transferDTO?.up_info_speed ?? 0,
            dlInfoData: transferDTO?.dl_info_data ?? 0,
            upInfoData: transferDTO?.up_info_data ?? 0,
            alltimeDl: 0,
            alltimeUl: 0,
            freeSpaceOnDisk: 0,
            dlRateLimit: transferDTO?.dl_rate_limit ?? 0,
            upRateLimit: transferDTO?.up_rate_limit ?? 0,
            useAltSpeedLimits: useAlt,
            connectionStatus: transferDTO?.connection_status ?? "connected"
        )

        let items: [TorrentItem] = torrentDTOs.compactMap { dto in
            guard let hash = dto.hash, !hash.isEmpty else { return nil }
            let rawState = dto.state ?? "unknown"
            return TorrentItem(
                id: "\(server.id.uuidString)::\(hash)",
                serverID: server.id,
                serverType: .qbittorrent,
                trNumericID: nil,
                hash: hash,
                name: dto.name ?? hash,
                size: 0,
                totalSize: 0,
                progress: dto.progress ?? 0,
                state: TorrentUnifiedState.fromQbState(rawState),
                rawState: rawState,
                dlSpeed: dto.dlspeed ?? 0,
                upSpeed: dto.upspeed ?? 0,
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
        }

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

    func fetchFiles(for torrent: TorrentItem) async throws -> [TorrentFileEntry] {
        let data = try await sendAuthorized(path: "/api/v2/torrents/files?hash=\(torrent.hash)", method: "GET")
        guard let arr = try? JSONSerialization.jsonObject(with: data) as? [[String: Any]] else {
            return []
        }
        return arr.enumerated().map { idx, f in
            TorrentFileEntry(
                id: (f["index"] as? Int) ?? idx,
                name: (f["name"] as? String) ?? "file_\(idx)",
                size: (f["size"] as? Int64) ?? Int64((f["size"] as? Int) ?? 0),
                progress: (f["progress"] as? Double) ?? 0,
                priority: (f["priority"] as? Int) ?? 1,
                isSeed: (f["is_seed"] as? Bool) ?? false,
                availability: (f["availability"] as? Double) ?? 0
            )
        }
    }

    func setFilesPriority(on torrent: TorrentItem, fileIndices: [Int], priority: Int) async throws {
        guard !fileIndices.isEmpty else { return }
        try await postForm("/api/v2/torrents/filePrio", params: [
            ("hash", torrent.hash),
            ("id", fileIndices.map(String.init).joined(separator: "|")),
            ("priority", "\(priority)")
        ])
    }

    func exportTorrent(_ torrent: TorrentItem) async throws -> Data {
        do {
            return try await sendAuthorized(path: "/api/v2/torrents/export?hash=\(torrent.hash)", method: "GET")
        } catch TorrentClientError.serverError(let code, _) where code == 404 {
            throw TorrentClientError.unsupported("QB版本过低不支持导出种子")
        }
    }

    func toggleAltSpeedLimits() async throws {
        try await postForm("/api/v2/transfer/toggleSpeedLimitsMode", params: [])
    }

    func fetchPreferences() async throws -> ServerPreferences {
        let data = try await sendAuthorized(path: "/api/v2/app/preferences", method: "GET")
        guard let dict = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else {
            throw TorrentClientError.invalidResponse("无法解析服务器偏好设置")
        }
        return ServerPreferences(
            dlLimit: (dict["dl_limit"] as? Int64) ?? Int64((dict["dl_limit"] as? Int) ?? 0),
            upLimit: (dict["up_limit"] as? Int64) ?? Int64((dict["up_limit"] as? Int) ?? 0),
            altDlLimit: (dict["alt_dl_limit"] as? Int64) ?? Int64((dict["alt_dl_limit"] as? Int) ?? 0),
            altUpLimit: (dict["alt_up_limit"] as? Int64) ?? Int64((dict["alt_up_limit"] as? Int) ?? 0),
            altSpeedEnabled: false,
            savePath: (dict["save_path"] as? String) ?? "",
            tempPath: (dict["temp_path"] as? String) ?? "",
            tempPathEnabled: (dict["temp_path_enabled"] as? Bool) ?? false,
            incompleteFilesExt: (dict["incomplete_files_ext"] as? Bool) ?? false,
            preallocateAll: (dict["preallocate_all"] as? Bool) ?? false,
            maxConnec: (dict["max_connec"] as? Int) ?? 500,
            maxConnecPerTorrent: (dict["max_connec_per_torrent"] as? Int) ?? 100,
            maxUploads: (dict["max_uploads"] as? Int) ?? 20,
            maxUploadsPerTorrent: (dict["max_uploads_per_torrent"] as? Int) ?? 4,
            queueingEnabled: (dict["queueing_enabled"] as? Bool) ?? false,
            maxActiveDownloads: (dict["max_active_downloads"] as? Int) ?? 3,
            maxActiveUploads: (dict["max_active_uploads"] as? Int) ?? 3,
            maxActiveTorrents: (dict["max_active_torrents"] as? Int) ?? 5,
            maxRatioEnabled: (dict["max_ratio_enabled"] as? Bool) ?? false,
            maxRatio: (dict["max_ratio"] as? Double) ?? -1,
            maxSeedingTimeEnabled: (dict["max_seeding_time_enabled"] as? Bool) ?? false,
            maxSeedingTime: (dict["max_seeding_time"] as? Int) ?? -1
        )
    }

    func updatePreferences(_ prefs: ServerPreferences) async throws {
        let payload: [String: Any] = [
            "dl_limit": prefs.dlLimit,
            "up_limit": prefs.upLimit,
            "alt_dl_limit": prefs.altDlLimit,
            "alt_up_limit": prefs.altUpLimit,
            "save_path": prefs.savePath,
            "temp_path": prefs.tempPath,
            "temp_path_enabled": prefs.tempPathEnabled,
            "incomplete_files_ext": prefs.incompleteFilesExt,
            "preallocate_all": prefs.preallocateAll,
            "max_connec": prefs.maxConnec,
            "max_connec_per_torrent": prefs.maxConnecPerTorrent,
            "max_uploads": prefs.maxUploads,
            "max_uploads_per_torrent": prefs.maxUploadsPerTorrent,
            "queueing_enabled": prefs.queueingEnabled,
            "max_active_downloads": prefs.maxActiveDownloads,
            "max_active_uploads": prefs.maxActiveUploads,
            "max_active_torrents": prefs.maxActiveTorrents,
            "max_ratio_enabled": prefs.maxRatioEnabled,
            "max_ratio": prefs.maxRatio,
            "max_seeding_time_enabled": prefs.maxSeedingTimeEnabled,
            "max_seeding_time": prefs.maxSeedingTime
        ]
        let jsonData = try JSONSerialization.data(withJSONObject: payload)
        let jsonStr = String(data: jsonData, encoding: .utf8) ?? "{}"
        try await postForm("/api/v2/app/setPreferences", params: [("json", jsonStr)])
    }

    func fetchServerLogs(lastKnownId: Int) async throws -> [QbLogEntry] {
        let path = "/api/v2/log/main?normal=true&info=true&warning=true&critical=true&last_known_id=\(lastKnownId)"
        let data = try await sendAuthorized(path: path, method: "GET")
        guard let arr = try? JSONSerialization.jsonObject(with: data) as? [[String: Any]] else {
            return []
        }
        return arr.map { item in
            QbLogEntry(
                id: (item["id"] as? Int) ?? 0,
                message: (item["message"] as? String) ?? "",
                timestamp: (item["timestamp"] as? Int64) ?? Int64((item["timestamp"] as? Int) ?? 0),
                type: (item["type"] as? Int) ?? 1
            )
        }
    }
}

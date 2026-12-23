import Foundation
import os

actor QBittorrentClient: TorrentClientProtocol {
    private static let versionProbeSyncGraceNs: UInt64 = 150_000_000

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
    private var versionDetected: Bool = false
    private var versionProbeGeneration: UInt64 = 0
    private var versionProbeTask: Task<Void, Never>?

    private var inFlightLoginTask: Task<String, Error>?
    private var inFlightLoginRoute: ServerEndpointRoute?
    private var loginGeneration: UInt64 = 0

    private var inFlightNormalSyncTask: Task<SyncDeltaResult, Error>?
    private var normalSyncGeneration: UInt64 = 0
    private var syncGateLocked: Bool = false
    private var syncGateWaiters: [CheckedContinuation<Void, Never>] = []

    private var cachedTorrents: [String: TorrentItem] = [:]
    private var lastSnapshotTorrents: [TorrentItem] = []
    private var cachedCategories: [String: TorrentCategory] = [:]
    private var lastSnapshotCategories: [TorrentCategory] = []
    private var cachedTags: Set<String> = []
    private var lastSnapshotTags: [String] = []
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
        versionProbeTask?.cancel()
        if ownsSession {
            session.finishTasksAndInvalidate()
        }
    }

    private nonisolated static func elapsedMs(since start: ContinuousClock.Instant) -> Int {
        let dur = start.duration(to: ContinuousClock.now)
        let ms = dur.components.seconds * 1000 + dur.components.attoseconds / 1_000_000_000_000_000
        return Int(max(0, ms))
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

    private nonisolated static func endpoint(_ path: String, baseURL: String) throws -> URL {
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

    private func invalidateVersionProbe() {
        versionProbeGeneration &+= 1
        versionProbeTask?.cancel()
        versionProbeTask = nil
        versionDetected = false
    }

    private func invalidateAuthSession() {
        loginGeneration &+= 1
        inFlightLoginTask = nil
        inFlightLoginRoute = nil
        sidCookie = nil
        authenticatedRoute = nil
        invalidateVersionProbe()
    }

    private func clearInFlightLoginIfMatching(generation: UInt64) {
        if loginGeneration == generation {
            inFlightLoginTask = nil
            inFlightLoginRoute = nil
        }
    }

    private func clearInFlightNormalSyncIfMatching(generation: UInt64) {
        if normalSyncGeneration == generation {
            inFlightNormalSyncTask = nil
        }
    }

    private func runInFlightLoginHandshake(
        generation: UInt64,
        using candidate: EndpointCandidate,
        launchVersionProbe: Bool
    ) async throws -> String {
        defer {
            clearInFlightLoginIfMatching(generation: generation)
        }
        return try await performLoginHandshake(
            generation: generation,
            using: candidate,
            launchVersionProbe: launchVersionProbe
        )
    }

    private func performLoginHandshake(
        generation: UInt64,
        using candidate: EndpointCandidate,
        launchVersionProbe: Bool
    ) async throws -> String {
        let url = try Self.endpoint("/api/v2/auth/login", baseURL: candidate.baseURL)
        var req = URLRequest(url: url)
        req.httpMethod = "POST"
        req.timeoutInterval = router.effectiveTimeout(for: candidate)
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

        let extractedSid: String
        if let setCookie = http.value(forHTTPHeaderField: "Set-Cookie"),
           let extracted = Self.extractSID(from: setCookie) {
            extractedSid = extracted
        } else {
            // IP whitelisted qBittorrent instances return Ok. without SID cookie.
            // Never fall back to HTTPCookieStorage.shared (prevents cross-server SID leakage).
            extractedSid = ""
        }

        guard generation == loginGeneration else {
            if let current = sidCookie, authenticatedRoute == candidate.route {
                return current
            }
            return extractedSid
        }
        authenticatedRoute = candidate.route
        router.markSuccess(route: candidate.route)
        invalidateVersionProbe()
        // Register & launch parallel version probe BEFORE publishing sidCookie so concurrent
        // callers of awaitVersionDetected() never observe sidCookie != nil with probe == nil.
        if launchVersionProbe {
            triggerVersionDetectionAsync(using: candidate, sid: extractedSid, forceRestart: true)
        }
        sidCookie = extractedSid
        return extractedSid
    }

    private func ensureAuthenticated(
        candidate: EndpointCandidate,
        forceReloginIfMatchingSid: String? = nil,
        launchVersionProbe: Bool = true
    ) async throws -> String {
        if let matchingSid = forceReloginIfMatchingSid {
            if let current = sidCookie,
               authenticatedRoute == candidate.route {
                if current != matchingSid {
                    if launchVersionProbe && !versionDetected {
                        triggerVersionDetectionAsync(using: candidate, sid: current, forceRestart: false)
                    }
                    return current
                }
                // Clear the known-rejected SID immediately so concurrent callers coalesce
                // onto the singleflight re-login instead of reusing the stale SID.
                sidCookie = nil
            }
        } else if let current = sidCookie, authenticatedRoute == candidate.route {
            if launchVersionProbe && !versionDetected {
                triggerVersionDetectionAsync(using: candidate, sid: current, forceRestart: false)
            }
            return current
        }

        let loginTask: Task<String, Error>
        if let existing = inFlightLoginTask, inFlightLoginRoute == candidate.route {
            loginTask = existing
        } else {
            loginGeneration &+= 1
            let gen = loginGeneration
            let created: Task<String, Error> = Task.detached { [self] in
                try await self.runInFlightLoginHandshake(
                    generation: gen,
                    using: candidate,
                    launchVersionProbe: launchVersionProbe
                )
            }
            inFlightLoginTask = created
            inFlightLoginRoute = candidate.route
            loginTask = created
        }

        let sid = try await loginTask.value
        if launchVersionProbe && !versionDetected {
            triggerVersionDetectionAsync(using: candidate, sid: sid, forceRestart: false)
        }
        return sid
    }

    static func extractSID(from setCookieHeader: String) -> String? {
        for rawCookie in setCookieHeader.split(separator: ",") {
            for part in rawCookie.split(separator: ";") {
                let trimmed = part.trimmingCharacters(in: .whitespaces)
                if trimmed.hasPrefix("SID=") {
                    return String(trimmed.dropFirst(4))
                }
            }
        }
        return nil
    }

    @discardableResult
    private func triggerVersionDetectionAsync(
        using candidate: EndpointCandidate,
        sid: String,
        forceRestart: Bool
    ) -> Task<Void, Never> {
        if !forceRestart {
            if versionDetected {
                return versionProbeTask ?? Task.detached {}
            }
            if let existing = versionProbeTask, !existing.isCancelled {
                return existing
            }
        } else {
            versionProbeGeneration &+= 1
            versionProbeTask?.cancel()
            versionProbeTask = nil
            versionDetected = false
        }

        let gen = versionProbeGeneration
        let timeout = router.effectiveTimeout(for: candidate)
        let promoted = EndpointCandidate(
            route: candidate.route,
            baseURL: candidate.baseURL,
            timeout: timeout
        )
        let serverSnapshot = server
        let sessionSnapshot = session

        let task: Task<Void, Never> = Task.detached { [weak self] in
            do {
                let (ver, webApi) = try await QBittorrentClient.fetchVersionsParallel(
                    server: serverSnapshot,
                    session: sessionSnapshot,
                    candidate: promoted,
                    sid: sid
                )
                if Task.isCancelled { return }
                guard let self else { return }
                await self.commitVersionProbeResult(
                    generation: gen,
                    appVersion: ver,
                    webApiVersion: webApi
                )
            } catch is CancellationError {
                return
            } catch {
                if Task.isCancelled || error.isTaskCancellation {
                    return
                }
                guard let self else { return }
                await self.markVersionProbeFinishedIfCurrent(generation: gen)
            }
        }
        versionProbeTask = task
        return task
    }

    private func commitVersionProbeResult(
        generation: UInt64,
        appVersion: String,
        webApiVersion: String
    ) {
        guard generation == versionProbeGeneration else { return }
        cachedVersion = appVersion
        cachedWebApiVersion = webApiVersion
        let cleaned = appVersion.lowercased().replacingOccurrences(of: "v", with: "")
        if let majorStr = cleaned.split(separator: ".").first, let major = Int(majorStr) {
            usesV5PauseResume = major >= 5
        }
        supportsIncludeTrackers = Self.supportsIncludeTrackers(
            appVersion: appVersion,
            webApiVersion: webApiVersion
        )
        versionDetected = true
    }

    private func markVersionProbeFinishedIfCurrent(generation: UInt64) {
        guard generation == versionProbeGeneration else { return }
        versionDetected = true
    }

    private struct TimeoutState: Sendable {
        var resumed: Bool = false
        var timer: Task<Void, Never>? = nil
    }

    private static func awaitWithTimeout(
        _ task: Task<Void, Never>,
        timeoutNanoseconds: UInt64
    ) async {
        await withCheckedContinuation { (continuation: CheckedContinuation<Void, Never>) in
            let state = OSAllocatedUnfairLock(initialState: TimeoutState())
            let finish: @Sendable () -> Void = {
                let outcome: (shouldResume: Bool, timerToCancel: Task<Void, Never>?) = state.withLock { s in
                    if s.resumed { return (false, nil) }
                    s.resumed = true
                    let t = s.timer
                    s.timer = nil
                    return (true, t)
                }
                outcome.timerToCancel?.cancel()
                if outcome.shouldResume {
                    continuation.resume()
                }
            }
            let timerTask = Task {
                try? await Task.sleep(nanoseconds: timeoutNanoseconds)
                finish()
            }
            let alreadyDone = state.withLock { s -> Bool in
                if s.resumed { return true }
                s.timer = timerTask
                return false
            }
            if alreadyDone {
                timerTask.cancel()
            }
            Task {
                await task.value
                finish()
            }
        }
    }

    private func waitForVersionProbeGracePeriod() async {
        guard !versionDetected, let probe = versionProbeTask else { return }
        await Self.awaitWithTimeout(probe, timeoutNanoseconds: Self.versionProbeSyncGraceNs)
    }

    private func awaitVersionDetected() async {
        if versionDetected { return }
        if sidCookie == nil {
            try? await ensureSessionInitialized(forceReprobe: false)
        }
        if versionDetected { return }
        var probe = versionProbeTask
        if probe == nil || probe?.isCancelled == true {
            if let sid = sidCookie {
                let candidate = router.currentCandidate(
                    isCellularOnly: networkPath.isCellularOnly,
                    pathGeneration: networkPath.pathGeneration,
                    forceReprobe: false
                )
                probe = triggerVersionDetectionAsync(using: candidate, sid: sid, forceRestart: false)
            }
        }
        if let probe {
            await probe.value
        }
    }

    private nonisolated static func executeRawAuthorized(
        server: ServerConfig,
        session: URLSession,
        candidate: EndpointCandidate,
        timeout: TimeInterval,
        sid: String,
        path: String,
        method: String,
        body: Data?,
        contentType: String?
    ) async throws -> (data: Data, statusCode: Int) {
        let url = try Self.endpoint(path, baseURL: candidate.baseURL)
        var req = URLRequest(url: url)
        req.httpMethod = method
        req.timeoutInterval = timeout
        if let contentType, body != nil {
            req.setValue(contentType, forHTTPHeaderField: "Content-Type")
        }
        let defaultCookie = sid.isEmpty ? nil : "SID=\(sid)"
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
        return (data, http.statusCode)
    }

    private nonisolated static func fetchAppVersion(
        server: ServerConfig,
        session: URLSession,
        candidate: EndpointCandidate,
        sid: String
    ) async throws -> String {
        let (data, status) = try await Self.executeRawAuthorized(
            server: server,
            session: session,
            candidate: candidate,
            timeout: candidate.timeout,
            sid: sid,
            path: "/api/v2/app/version",
            method: "GET",
            body: nil,
            contentType: nil
        )
        guard (200...299).contains(status) else {
            let msg = String(data: data, encoding: .utf8) ?? ""
            throw TorrentClientError.serverError(status, msg)
        }
        return String(data: data, encoding: .utf8)?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
    }

    private nonisolated static func fetchWebApiVersion(
        server: ServerConfig,
        session: URLSession,
        candidate: EndpointCandidate,
        sid: String
    ) async throws -> String {
        do {
            let (data, status) = try await Self.executeRawAuthorized(
                server: server,
                session: session,
                candidate: candidate,
                timeout: candidate.timeout,
                sid: sid,
                path: "/api/v2/app/webapiVersion",
                method: "GET",
                body: nil,
                contentType: nil
            )
            guard (200...299).contains(status) else { return "" }
            return String(data: data, encoding: .utf8)?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        } catch {
            if error.isTaskCancellation || Task.isCancelled {
                throw CancellationError()
            }
            return ""
        }
    }

    private nonisolated static func fetchVersionsParallel(
        server: ServerConfig,
        session: URLSession,
        candidate: EndpointCandidate,
        sid: String
    ) async throws -> (appVersion: String, webApiVersion: String) {
        async let verFetch = fetchAppVersion(
            server: server,
            session: session,
            candidate: candidate,
            sid: sid
        )
        async let webApiFetch = fetchWebApiVersion(
            server: server,
            session: session,
            candidate: candidate,
            sid: sid
        )
        let ver = try await verFetch
        let webApi = try await webApiFetch
        return (ver, webApi)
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
                invalidateAuthSession()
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
        let currentSid = try await ensureAuthenticated(candidate: candidate)
        // Re-evaluate timeout AFTER ensureAuthenticated: a successful LAN login marks
        // router.localConfirmed = true, promoting sync/maindata to normalTimeout (15s) immediately.
        let timeout = router.effectiveTimeout(for: candidate)
        let (data, statusCode) = try await Self.executeRawAuthorized(
            server: server,
            session: session,
            candidate: candidate,
            timeout: timeout,
            sid: currentSid,
            path: path,
            method: method,
            body: body,
            contentType: contentType
        )
        if statusCode == 403 {
            if retryOnAuthFailure {
                _ = try await ensureAuthenticated(
                    candidate: candidate,
                    forceReloginIfMatchingSid: currentSid
                )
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
            if bodyText.lowercased().contains("banned") || bodyText.contains("禁止") {
                throw TorrentClientError.ipBanned
            }
            throw TorrentClientError.authenticationFailed("会话已失效 (403)")
        }
        guard (200...299).contains(statusCode) else {
            let msg = String(data: data, encoding: .utf8) ?? ""
            throw TorrentClientError.serverError(statusCode, msg)
        }
        return data
    }

    private func postForm(_ path: String, params: [(String, String)]) async throws {
        _ = try await sendAuthorized(path: path, method: "POST", body: formEncode(params))
        resetInFlightNormalSync()
    }

    private func postWithFallback(primaryPath: String, fallbackPath: String, params: [(String, String)]) async throws {
        do {
            try await postForm(primaryPath, params: params)
        } catch TorrentClientError.serverError(let code, _) where code == 404 {
            try await postForm(fallbackPath, params: params)
        }
    }

    private func resetInFlightNormalSync() {
        normalSyncGeneration &+= 1
        inFlightNormalSyncTask = nil
    }

    func invalidateInFlightNormalSync() async {
        resetInFlightNormalSync()
    }

    func testConnection() async throws -> String {
        await acquireSyncGate()
        defer { releaseSyncGate() }
        try Task.checkCancellation()
        rid = 0
        resetInFlightNormalSync()
        invalidateAuthSession()
        cachedVersion = ""
        cachedWebApiVersion = ""
        usesV5PauseResume = false
        supportsIncludeTrackers = false
        let candidate = router.currentCandidate(
            isCellularOnly: networkPath.isCellularOnly,
            pathGeneration: networkPath.pathGeneration,
            forceReprobe: true
        )
        do {
            let sid = try await ensureAuthenticated(candidate: candidate, launchVersionProbe: false)
            let gen = versionProbeGeneration
            let promoted = EndpointCandidate(
                route: candidate.route,
                baseURL: candidate.baseURL,
                timeout: router.effectiveTimeout(for: candidate)
            )
            let (ver, webApi) = try await Self.fetchVersionsParallel(
                server: server,
                session: session,
                candidate: promoted,
                sid: sid
            )
            commitVersionProbeResult(generation: gen, appVersion: ver, webApiVersion: webApi)
            return ver
        } catch {
            if error.isTaskCancellation || Task.isCancelled {
                throw CancellationError()
            }
            if candidate.route == .local,
               EndpointRouter.isFallbackEligible(error),
               router.recordLocalFailure() {
                invalidateAuthSession()
                let fallback = router.currentCandidate(
                    isCellularOnly: networkPath.isCellularOnly,
                    pathGeneration: networkPath.pathGeneration,
                    forceReprobe: false
                )
                let sid = try await ensureAuthenticated(candidate: fallback, launchVersionProbe: false)
                let gen = versionProbeGeneration
                let promoted = EndpointCandidate(
                    route: fallback.route,
                    baseURL: fallback.baseURL,
                    timeout: router.effectiveTimeout(for: fallback)
                )
                let (ver, webApi) = try await Self.fetchVersionsParallel(
                    server: server,
                    session: session,
                    candidate: promoted,
                    sid: sid
                )
                commitVersionProbeResult(generation: gen, appVersion: ver, webApiVersion: webApi)
                return ver
            }
            throw error
        }
    }

    func syncMaindata(reset: Bool) async throws -> SyncDeltaResult {
        if reset {
            await acquireSyncGate()
            defer { releaseSyncGate() }
            try Task.checkCancellation()
            resetInFlightNormalSync()
            return try await executeSyncMaindataLocked(reset: true)
        }

        // Per-server singleflight deduplication for concurrent non-reset syncMaindata calls.
        // Executes inside an unstructured Task isolated from any individual caller's cancellation
        // so SwiftUI `.task` teardown cannot abort an in-flight delta and desync qBittorrent `rid`.
        let task: Task<SyncDeltaResult, Error>
        if let existing = inFlightNormalSyncTask {
            task = existing
        } else {
            normalSyncGeneration &+= 1
            let gen = normalSyncGeneration
            let created: Task<SyncDeltaResult, Error> = Task.detached { [self] in
                try await self.runSerializedNormalSync(generation: gen)
            }
            inFlightNormalSyncTask = created
            task = created
        }
        return try await task.value
    }

    private func runSerializedNormalSync(generation: UInt64) async throws -> SyncDeltaResult {
        await acquireSyncGate()
        defer {
            clearInFlightNormalSyncIfMatching(generation: generation)
            releaseSyncGate()
        }
        return try await executeSyncMaindataLocked(reset: false)
    }

    private func executeSyncMaindataLocked(reset: Bool) async throws -> SyncDeltaResult {
        try Task.checkCancellation()
        if reset {
            rid = 0
            cachedTorrents.removeAll()
            lastSnapshotTorrents = []
            cachedCategories.removeAll()
            lastSnapshotCategories = []
            cachedTags.removeAll()
            lastSnapshotTags = []
            cachedTransferState = ServerTransferState()
        }

        let currentRid = rid
        let httpStart = ContinuousClock.now
        let data: Data
        do {
            data = try await sendAuthorized(
                path: "/api/v2/sync/maindata?rid=\(currentRid)",
                method: "GET",
                forceReprobe: reset
            )
        } catch {
            // Packet-loss safety (qB < 5.3.0): reset rid=0 when an incremental request fails
            // so the next sync recovers cleanly, while keeping cachedTorrents to avoid UI flash.
            if !error.isTaskCancellation && !Task.isCancelled && currentRid > 0 && rid == currentRid {
                rid = 0
            }
            throw error
        }
        let httpMs = Self.elapsedMs(since: httpStart)

        let parseStart = ContinuousClock.now
        let parsed: ParsedMaindata
        do {
            parsed = try QBittorrentMaindataParser.parseMaindata(
                data,
                serverID: server.id,
                existingTorrents: cachedTorrents,
                existingCategories: cachedCategories,
                existingTransferState: cachedTransferState,
                expectReset: reset || currentRid == 0
            )
        } catch {
            if currentRid > 0 && rid == currentRid {
                rid = 0
            }
            throw error
        }
        let parseMs = Self.elapsedMs(since: parseStart)

        // Bounded grace join (150ms) for background version probe so fast servers fill version
        // immediately while slow version probes never stall cold-start maindata display.
        await waitForVersionProbeGracePeriod()

        let mergeStart = ContinuousClock.now
        let nextRid = parsed.rid ?? rid
        let fullUpdate = parsed.fullUpdate ?? (nextRid == 1)

        if parsed.ridSelfHealRequired {
            rid = 0
            TorrDeckPerfLog.info("sync_rid_self_heal incompleteNew=\(parsed.incompleteNewHashes.count)")
        } else {
            rid = nextRid
        }

        var changedTorrentsCount = 0
        let torrentsChanged: Bool
        if fullUpdate {
            cachedTorrents.removeAll(keepingCapacity: true)
            cachedTorrents.reserveCapacity(parsed.torrents.count)
            for (h, item) in parsed.torrents {
                cachedTorrents[h] = item
            }
            for h in parsed.removedHashes {
                cachedTorrents.removeValue(forKey: h)
            }
            changedTorrentsCount = cachedTorrents.count
            torrentsChanged = true
        } else {
            var mutated = false
            for (h, item) in parsed.torrents {
                cachedTorrents[h] = item
                changedTorrentsCount += 1
                mutated = true
            }
            for h in parsed.removedHashes {
                if cachedTorrents.removeValue(forKey: h) != nil {
                    changedTorrentsCount += 1
                    mutated = true
                }
            }
            torrentsChanged = mutated
        }

        if torrentsChanged || (lastSnapshotTorrents.isEmpty && !cachedTorrents.isEmpty) {
            lastSnapshotTorrents = cachedTorrents.isEmpty ? [] : Array(cachedTorrents.values)
        }

        var catsChanged = fullUpdate
        if fullUpdate {
            cachedCategories.removeAll(keepingCapacity: true)
        }
        for (name, cat) in parsed.categories {
            if cachedCategories[name] != cat {
                cachedCategories[name] = cat
                catsChanged = true
            }
        }
        for c in parsed.categoriesRemoved {
            if cachedCategories.removeValue(forKey: c) != nil {
                catsChanged = true
            }
        }
        if catsChanged {
            lastSnapshotCategories = cachedCategories.isEmpty
                ? []
                : cachedCategories.values.sorted { $0.name < $1.name }
        }

        var tagsChanged = fullUpdate
        if fullUpdate {
            cachedTags.removeAll(keepingCapacity: true)
        }
        for t in parsed.tagsAdded {
            if cachedTags.insert(t).inserted {
                tagsChanged = true
            }
        }
        for t in parsed.tagsRemoved {
            if cachedTags.remove(t) != nil {
                tagsChanged = true
            }
        }
        if tagsChanged {
            lastSnapshotTags = cachedTags.isEmpty ? [] : cachedTags.sorted()
        }

        if let state = parsed.serverState {
            cachedTransferState = state
        }

        let mergeMs = Self.elapsedMs(since: mergeStart)
        let metrics = SyncPerfMetrics(
            httpMs: httpMs,
            parseMs: parseMs,
            mergeMs: mergeMs,
            payloadBytes: Int64(data.count),
            totalTorrents: lastSnapshotTorrents.count,
            changedTorrents: changedTorrentsCount,
            fullUpdate: fullUpdate,
            rid: nextRid
        )
        TorrDeckPerfLog.info(
            "sync_maindata rid=\(nextRid) full=\(fullUpdate) torrents=\(lastSnapshotTorrents.count) " +
            "changed=\(torrentsChanged) changedCount=\(changedTorrentsCount) bytes=\(data.count) " +
            "httpMs=\(httpMs) parseMs=\(parseMs) mergeMs=\(mergeMs)"
        )

        return SyncDeltaResult(
            fullUpdate: fullUpdate,
            rid: nextRid,
            version: cachedVersion,
            torrents: lastSnapshotTorrents,
            removedHashes: parsed.removedHashes,
            updatedTorrents: torrentsChanged ? parsed.torrents : [:],
            categories: lastSnapshotCategories,
            categoriesRemoved: parsed.categoriesRemoved,
            tags: lastSnapshotTags,
            tagsRemoved: parsed.tagsRemoved,
            transferState: cachedTransferState,
            activeRoute: router.activeRoute,
            torrentsChanged: torrentsChanged,
            perfMetrics: metrics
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
        func intOpt(_ key: String) -> Int? {
            if let v = dict[key] as? Int { return v }
            if let v = dict[key] as? Int64 { return Int(clamping: v) }
            if let v = dict[key] as? Double, v.isFinite { return Int(v) }
            return nil
        }
        func doubleOrStringOpt(_ key: String) -> Double? {
            if let v = dict[key] as? Double, v.isFinite { return v }
            if let v = dict[key] as? Int { return Double(v) }
            if let v = dict[key] as? Int64 { return Double(v) }
            if let s = dict[key] as? String {
                let cleaned = s.trimmingCharacters(in: .whitespacesAndNewlines)
                    .replacingOccurrences(of: "%", with: "")
                if let d = Double(cleaned), d.isFinite { return d }
            }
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
        if let v = dict["connection_status"] as? String {
            next.connectionStatus = v
            next.portOpen = QBittorrentMaindataParser.inferPortOpen(from: v)
        }
        if let v = intOpt("dht_nodes") { next.dhtNodes = v }
        if let v = intOpt("total_peer_connections") { next.totalPeerConnections = v }
        if let v = intOpt("queued_io_jobs") { next.queuedIoJobs = v }
        if let v = doubleOrStringOpt("read_cache_hits") { next.readCacheHits = v }
        if let v = dict["last_external_address_v4"] as? String { next.lastExternalAddressV4 = v }
        return next
    }

    static func mergeDeltaTorrent(_ existing: TorrentItem?, hash: String, rawDict: [String: Any], serverID: UUID) -> TorrentItem {
        guard var item = existing else {
            return parseTorrentDict(hash: hash, dict: rawDict, serverID: serverID)
        }
        func int64Opt(_ key: String) -> Int64? {
            if let v = rawDict[key] as? Int64 { return v }
            if let v = rawDict[key] as? Int { return Int64(v) }
            if let v = rawDict[key] as? Double, v.isFinite { return Int64(v) }
            return nil
        }
        func intOpt(_ key: String) -> Int? {
            if let v = rawDict[key] as? Int { return v }
            if let v = rawDict[key] as? Int64 { return Int(clamping: v) }
            if let v = rawDict[key] as? Double, v.isFinite { return Int(v) }
            return nil
        }
        func doubleOpt(_ key: String) -> Double? {
            if let v = rawDict[key] as? Double { return v }
            if let v = rawDict[key] as? Int { return Double(v) }
            if let v = rawDict[key] as? Int64 { return Double(v) }
            return nil
        }
        if let v = rawDict["name"] as? String { item.name = v }
        if let v = int64Opt("size") { item.size = v }
        if let v = int64Opt("total_size") { item.totalSize = max(v, item.size) } else { item.totalSize = max(item.totalSize, item.size) }
        if let v = doubleOpt("progress") { item.progress = v }
        if let v = rawDict["state"] as? String {
            item.rawState = v
            item.state = TorrentUnifiedState.fromQbState(v)
        }
        if let v = int64Opt("dlspeed") { item.dlSpeed = v }
        if let v = int64Opt("upspeed") { item.upSpeed = v }
        if let v = int64Opt("eta") { item.eta = v }
        if let v = doubleOpt("ratio") { item.ratio = v }
        if let v = rawDict["category"] as? String { item.category = v }
        if let v = rawDict["tags"] as? String {
            item.tags = QBittorrentMaindataParser.parseTagsString(v)
        }
        if let v = rawDict["save_path"] as? String { item.savePath = v }
        if let v = rawDict["content_path"] as? String { item.contentPath = v }
        if let v = rawDict["tracker"] as? String {
            item.tracker = v
            item.trackerDomain = TorrentItem.extractTrackerDomain(from: v)
        }
        if let v = intOpt("trackers_count") { item.trackersCount = v }
        if let v = intOpt("num_seeds") { item.numSeeds = v }
        if let v = intOpt("num_complete") { item.numComplete = v }
        if let v = intOpt("num_leechs") { item.numLeechs = v }
        if let v = intOpt("num_incomplete") { item.numIncomplete = v }
        if let v = int64Opt("downloaded") { item.downloaded = v }
        if let v = int64Opt("uploaded") { item.uploaded = v }
        if let v = int64Opt("amount_left") { item.amountLeft = v }
        if let v = int64Opt("added_on") { item.addedOn = v }
        if let v = int64Opt("completion_on") { item.completionOn = v }
        if let v = int64Opt("last_activity") { item.lastActivity = v }
        if let v = int64Opt("time_active") { item.timeActive = v }
        if let v = int64Opt("seeding_time") { item.seedingTime = v }
        if let v = doubleOpt("availability") { item.availability = v }
        if let v = intOpt("priority") { item.priority = v }
        if let v = rawDict["auto_tmm"] as? Bool { item.autoTmm = v }
        if let v = rawDict["force_start"] as? Bool { item.forceStart = v }
        if let v = rawDict["super_seeding"] as? Bool { item.superSeeding = v }
        if let v = rawDict["seq_dl"] as? Bool { item.sequentialDownload = v }
        if let v = rawDict["f_l_piece_prio"] as? Bool { item.firstLastPiecePrio = v }
        if let v = int64Opt("dl_limit") { item.dlLimit = v }
        if let v = int64Opt("up_limit") { item.upLimit = v }
        if let v = doubleOpt("ratio_limit") { item.ratioLimit = v }
        if let v = int64Opt("seeding_time_limit") { item.seedingTimeLimit = v }
        if let v = rawDict["magnet_uri"] as? String { item.magnetUri = v }
        if let v = rawDict["comment"] as? String { item.comment = v }
        if let v = rawDict["has_tracker_warning"] as? Bool { item.hasTrackerWarning = v }
        if let v = rawDict["has_tracker_error"] as? Bool { item.hasTrackerError = v }
        if let v = rawDict["has_other_announce_error"] as? Bool { item.hasOtherAnnounceError = v }
        if let v = rawDict["private"] as? Bool { item.isPrivate = v }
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
            trackerDomain: TorrentItem.extractTrackerDomain(from: trackerUrl),
            hasTrackerWarning: (dict["has_tracker_warning"] as? Bool) ?? false,
            hasTrackerError: (dict["has_tracker_error"] as? Bool) ?? false,
            hasOtherAnnounceError: (dict["has_other_announce_error"] as? Bool) ?? false,
            isPrivate: dict["private"] as? Bool
        )
    }

    static func parseServerState(_ dict: [String: Any]) -> ServerTransferState {
        mergeServerState(ServerTransferState(), with: dict)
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
            await awaitVersionDetected()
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
        resetInFlightNormalSync()
    }

    private func hashesString(_ torrents: [TorrentItem]) -> String {
        torrents.map(\.hash).joined(separator: "|")
    }

    func startTorrents(_ torrents: [TorrentItem]) async throws {
        guard !torrents.isEmpty else { return }
        await awaitVersionDetected()
        let params = [("hashes", hashesString(torrents))]
        if usesV5PauseResume {
            try await postWithFallback(primaryPath: "/api/v2/torrents/start", fallbackPath: "/api/v2/torrents/resume", params: params)
        } else {
            try await postWithFallback(primaryPath: "/api/v2/torrents/resume", fallbackPath: "/api/v2/torrents/start", params: params)
        }
    }

    func pauseTorrents(_ torrents: [TorrentItem]) async throws {
        guard !torrents.isEmpty else { return }
        await awaitVersionDetected()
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
            await awaitVersionDetected()
            return supportsIncludeTrackers
        }
    }

    private func ensureSessionInitialized(forceReprobe: Bool = false) async throws {
        let candidate = router.currentCandidate(
            isCellularOnly: networkPath.isCellularOnly,
            pathGeneration: networkPath.pathGeneration,
            forceReprobe: forceReprobe
        )
        if sidCookie != nil && authenticatedRoute == candidate.route {
            return
        }
        do {
            _ = try await ensureAuthenticated(candidate: candidate)
            router.markSuccess(route: candidate.route)
        } catch {
            if error.isTaskCancellation || Task.isCancelled {
                throw CancellationError()
            }
            if candidate.route == .local,
               EndpointRouter.isFallbackEligible(error),
               router.recordLocalFailure() {
                invalidateAuthSession()
                let fallback = router.currentCandidate(
                    isCellularOnly: networkPath.isCellularOnly,
                    pathGeneration: networkPath.pathGeneration,
                    forceReprobe: false
                )
                _ = try await ensureAuthenticated(candidate: fallback)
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
        return (try? QBittorrentMaindataParser.parseTrackers(data)) ?? []
    }

    private func fetchTrackersInfoChunk(path: String) async throws -> (byHash: [String: [TorrentTracker]], sawTrackersField: Bool, count: Int) {
        let data = try await sendAuthorized(path: path, method: "GET")
        let parsed = try QBittorrentMaindataParser.parseTorrentsInfoTrackers(data)
        return (parsed.byHash, parsed.sawTrackersField, parsed.count)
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
            try await ensureSessionInitialized(forceReprobe: false)
        }
        await awaitVersionDetected()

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

    private func fetchWidgetTransferInfo() async throws -> (state: ServerTransferState, httpMs: Int, parseMs: Int, bytes: Int64) {
        let httpStart = ContinuousClock.now
        let data = try await sendAuthorized(
            path: "/api/v2/transfer/info",
            method: "GET",
            forceReprobe: false
        )
        let httpMs = Self.elapsedMs(since: httpStart)
        let parseStart = ContinuousClock.now
        let state = try QBittorrentMaindataParser.parseWidgetTransferInfo(data)
        let parseMs = Self.elapsedMs(since: parseStart)
        return (state, httpMs, parseMs, Int64(data.count))
    }

    private func fetchWidgetTorrentsInfo(serverID: UUID) async throws -> (items: [TorrentItem], httpMs: Int, parseMs: Int, bytes: Int64) {
        let httpStart = ContinuousClock.now
        let data = try await sendAuthorized(
            path: "/api/v2/torrents/info",
            method: "GET",
            forceReprobe: false
        )
        let httpMs = Self.elapsedMs(since: httpStart)
        let parseStart = ContinuousClock.now
        let items = try QBittorrentMaindataParser.parseWidgetTorrentsInfo(data, serverID: serverID)
        let parseMs = Self.elapsedMs(since: parseStart)
        return (items, httpMs, parseMs, Int64(data.count))
    }

    private func fetchWidgetAltSpeedEnabled() async throws -> Bool {
        do {
            let data = try await sendAuthorized(
                path: "/api/v2/transfer/speedLimitsMode",
                method: "GET",
                forceReprobe: false,
                allowFallback: false
            )
            let text = String(data: data, encoding: .utf8)?.trimmingCharacters(in: .whitespacesAndNewlines)
            return text == "1"
        } catch {
            if error.isTaskCancellation || Task.isCancelled {
                throw CancellationError()
            }
            return false
        }
    }

    /// Low-memory parallel widget sync using streaming UTF-8 parsers to stay well within WidgetKit's 30MB cap.
    /// Avoids contending with `/api/v2/sync/maindata` `rid` state; falls back to `syncMaindata(reset: true)` only on HTTP 404.
    func syncForWidget() async throws -> SyncDeltaResult {
        do {
            try await ensureSessionInitialized(forceReprobe: true)
            let serverID = server.id

            async let transferFetch = fetchWidgetTransferInfo()
            async let torrentsFetch = fetchWidgetTorrentsInfo(serverID: serverID)
            async let altSpeedFetch = fetchWidgetAltSpeedEnabled()

            let transferResult = try await transferFetch
            let torrentsResult = try await torrentsFetch
            let useAlt = try await altSpeedFetch

            await waitForVersionProbeGracePeriod()

            var transfer = transferResult.state
            transfer.useAltSpeedLimits = useAlt

            let metrics = SyncPerfMetrics(
                httpMs: transferResult.httpMs + torrentsResult.httpMs,
                parseMs: transferResult.parseMs + torrentsResult.parseMs,
                mergeMs: 0,
                payloadBytes: transferResult.bytes + torrentsResult.bytes,
                totalTorrents: torrentsResult.items.count,
                changedTorrents: torrentsResult.items.count,
                fullUpdate: true,
                rid: 0
            )
            TorrDeckPerfLog.info(
                "sync_widget torrents=\(torrentsResult.items.count) bytes=\(metrics.payloadBytes) " +
                "httpMs=\(metrics.httpMs) parseMs=\(metrics.parseMs)"
            )

            return SyncDeltaResult(
                fullUpdate: true,
                rid: 0,
                version: cachedVersion,
                torrents: torrentsResult.items,
                removedHashes: [],
                updatedTorrents: [:],
                categories: [],
                categoriesRemoved: [],
                tags: [],
                tagsRemoved: [],
                transferState: transfer,
                activeRoute: router.activeRoute,
                torrentsChanged: true,
                perfMetrics: metrics
            )
        } catch TorrentClientError.serverError(let code, _) where code == 404 {
            return try await syncMaindata(reset: true)
        }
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

    nonisolated static func qbSchedulerDaysToMask(_ qbDays: Int) -> Int {
        switch qbDays {
        case 0: return 127
        case 1: return 62
        case 2: return 65
        case 3: return 2
        case 4: return 4
        case 5: return 8
        case 6: return 16
        case 7: return 32
        case 8: return 64
        case 9: return 1
        default: return 127
        }
    }

    nonisolated static func maskToQbSchedulerDays(_ mask: Int) -> Int {
        switch mask & 127 {
        case 127: return 0
        case 62: return 1
        case 65: return 2
        case 2: return 3
        case 4: return 4
        case 8: return 5
        case 16: return 6
        case 32: return 7
        case 64: return 8
        case 1: return 9
        default: return 0
        }
    }

    func toggleAltSpeedLimits() async throws {
        try await postForm("/api/v2/transfer/toggleSpeedLimitsMode", params: [])
    }

    func setGlobalSpeedLimits(downloadLimit: Int64, uploadLimit: Int64) async throws {
        let dl = max(0, downloadLimit)
        let ul = max(0, uploadLimit)
        try await postForm("/api/v2/transfer/setDownloadLimit", params: [("limit", "\(dl)")])
        try await postForm("/api/v2/transfer/setUploadLimit", params: [("limit", "\(ul)")])
    }

    func testPortConnectivity() async throws -> Bool {
        let data = try await sendAuthorized(path: "/api/v2/transfer/info", method: "GET")
        let state = try QBittorrentMaindataParser.parseWidgetTransferInfo(data)
        let isOpen = state.connectionStatus.lowercased() == "connected"
        cachedTransferState.connectionStatus = state.connectionStatus
        cachedTransferState.portOpen = isOpen
        return isOpen
    }

    private func fetchAltSpeedLimitsModeOptional() async throws -> Bool? {
        do {
            let data = try await sendAuthorized(
                path: "/api/v2/transfer/speedLimitsMode",
                method: "GET",
                forceReprobe: false,
                allowFallback: false
            )
            let text = String(data: data, encoding: .utf8)?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
            if text == "1" { return true }
            if text == "0" { return false }
            return nil
        } catch {
            if error.isTaskCancellation || Task.isCancelled {
                throw CancellationError()
            }
            return nil
        }
    }

    func fetchPreferences() async throws -> ServerPreferences {
        let data = try await sendAuthorized(path: "/api/v2/app/preferences", method: "GET")
        var (prefs, dictAltSpeed) = try Self.decodePreferences(from: data)
        let fetchedAltMode = try await fetchAltSpeedLimitsModeOptional()
        prefs.altSpeedEnabled = fetchedAltMode ?? dictAltSpeed ?? cachedTransferState.useAltSpeedLimits
        return prefs
    }

    private nonisolated static func decodePreferences(from data: Data) throws -> (ServerPreferences, Bool?) {
        guard let dict = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else {
            throw TorrentClientError.invalidResponse("无法解析服务器偏好设置")
        }
        let dictAltSpeed = dict["use_alt_speed_limits"] as? Bool
        let prefs = ServerPreferences(
            dlLimit: (dict["dl_limit"] as? Int64) ?? Int64((dict["dl_limit"] as? Int) ?? 0),
            upLimit: (dict["up_limit"] as? Int64) ?? Int64((dict["up_limit"] as? Int) ?? 0),
            altDlLimit: (dict["alt_dl_limit"] as? Int64) ?? Int64((dict["alt_dl_limit"] as? Int) ?? 0),
            altUpLimit: (dict["alt_up_limit"] as? Int64) ?? Int64((dict["alt_up_limit"] as? Int) ?? 0),
            altSpeedEnabled: dictAltSpeed ?? false,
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
            maxSeedingTime: (dict["max_seeding_time"] as? Int) ?? -1,
            schedulerEnabled: (dict["scheduler_enabled"] as? Bool) ?? false,
            scheduleFromHour: (dict["schedule_from_hour"] as? Int) ?? 8,
            scheduleFromMinute: (dict["schedule_from_min"] as? Int) ?? 0,
            scheduleToHour: (dict["schedule_to_hour"] as? Int) ?? 20,
            scheduleToMinute: (dict["schedule_to_min"] as? Int) ?? 0,
            scheduleDaysMask: Self.qbSchedulerDaysToMask((dict["scheduler_days"] as? Int) ?? 0),
            listenPort: (dict["listen_port"] as? Int) ?? 0,
            upnpEnabled: (dict["upnp"] as? Bool) ?? false
        )
        return (prefs, dictAltSpeed)
    }

    func updatePreferences(_ prefs: ServerPreferences) async throws {
        var payload: [String: Any] = [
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
            "max_seeding_time": prefs.maxSeedingTime,
            "scheduler_enabled": prefs.schedulerEnabled,
            "schedule_from_hour": max(0, min(23, prefs.scheduleFromHour)),
            "schedule_from_min": max(0, min(59, prefs.scheduleFromMinute)),
            "schedule_to_hour": max(0, min(23, prefs.scheduleToHour)),
            "schedule_to_min": max(0, min(59, prefs.scheduleToMinute)),
            "scheduler_days": Self.maskToQbSchedulerDays(prefs.scheduleDaysMask),
            "upnp": prefs.upnpEnabled
        ]
        if (1...65535).contains(prefs.listenPort) {
            payload["listen_port"] = prefs.listenPort
        }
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

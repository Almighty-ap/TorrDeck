package io.github.almightymutsum1.torrdeck.core.network

import io.github.almightymutsum1.torrdeck.core.engine.AppLogger
import io.github.almightymutsum1.torrdeck.core.model.QbLogEntry
import io.github.almightymutsum1.torrdeck.core.model.ServerConfig
import io.github.almightymutsum1.torrdeck.core.model.ServerEndpointRoute
import io.github.almightymutsum1.torrdeck.core.model.ServerPreferences
import io.github.almightymutsum1.torrdeck.core.model.ServerTransferState
import io.github.almightymutsum1.torrdeck.core.model.ServerType
import io.github.almightymutsum1.torrdeck.core.model.TorrDeckJson
import io.github.almightymutsum1.torrdeck.core.model.TorrDeckPerfLog
import io.github.almightymutsum1.torrdeck.core.model.TorrentCategory
import io.github.almightymutsum1.torrdeck.core.model.TorrentFileEntry
import io.github.almightymutsum1.torrdeck.core.model.TorrentItem
import io.github.almightymutsum1.torrdeck.core.model.TorrentPeer
import io.github.almightymutsum1.torrdeck.core.model.TorrentTracker
import io.github.almightymutsum1.torrdeck.core.model.TorrentUnifiedState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSource
import java.io.IOException
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.max

class QBittorrentClient(
    private val server: ServerConfig,
    private val networkPath: NetworkPathProviding = FixedNetworkPathProvider(),
    private val baseHttpClient: OkHttpClient = DefaultTorrentClientFactory.defaultTorrDeckHttpClient(),
    private val clock: () -> Instant = { Instant.now() }
) : TorrentClientProtocol {

    private val httpClient: OkHttpClient = if (server.allowInvalidTLS && server.configuredHosts.isNotEmpty()) {
        SelfSignedTls.configure(baseHttpClient.newBuilder(), server).build()
    } else {
        baseHttpClient
    }

    private val router = EndpointRouter(server = server, clock = clock)
    private val clientScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val stateLock = Any()
    private val syncControlLock = Any()
    private val syncExecutionMutex = Mutex()
    private val loginMutex = Mutex()

    private var inFlightNormalSync: Deferred<SyncDeltaResult>? = null
    private var versionProbeDeferred: Deferred<Unit>? = null

    @Volatile
    private var sidCookie: String? = null

    @Volatile
    private var authenticatedRoute: ServerEndpointRoute? = null

    @Volatile
    private var rid: Int = 0

    @Volatile
    private var cachedVersion: String = ""

    @Volatile
    private var versionDetected: Boolean = false

    @Volatile
    private var cachedWebApiVersion: String = ""

    @Volatile
    private var usesV5PauseResume: Boolean = false

    @Volatile
    private var supportsIncludeTrackers: Boolean = false

    private val cachedTorrents = LinkedHashMap<String, TorrentItem>()
    private var lastSnapshotTorrents: List<TorrentItem> = emptyList()
    private var lastSnapshotMap: Map<String, TorrentItem> = emptyMap()
    private val cachedCategories = LinkedHashMap<String, TorrentCategory>()
    private var lastSnapshotCategories: List<TorrentCategory> = emptyList()
    private val cachedTags = LinkedHashSet<String>()
    private var lastSnapshotTags: List<String> = emptyList()
    private var cachedTransferState = ServerTransferState()

    private fun endpoint(path: String, baseURL: String): HttpUrl {
        return "$baseURL$path".toHttpUrlOrNull() ?: throw TorrentClientError.InvalidURL()
    }

    private fun formBody(params: List<Pair<String, String>>): RequestBody {
        val builder = FormBody.Builder(Charsets.UTF_8)
        for ((k, v) in params) {
            builder.add(k, v)
        }
        return builder.build()
    }

    private suspend fun performCall(request: Request, timeoutSeconds: Double): HttpResult {
        return try {
            httpClient.withTimeoutSeconds(timeoutSeconds).executeCall(request)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: IOException) {
            currentCoroutineContext().ensureActive()
            throw TorrentClientError.NetworkError(e.message ?: e.javaClass.simpleName)
        }
    }

    private suspend fun <T> performStreamingCall(
        request: Request,
        connectTimeoutSeconds: Double,
        readTimeoutSeconds: Double,
        parser: (BufferedSource) -> T
    ): StreamHttpResult<T> {
        return try {
            httpClient
                .withStreamingTimeoutSeconds(connectTimeoutSeconds, readTimeoutSeconds)
                .executeCallStreaming(request, parser)
        } catch (ce: CancellationException) {
            throw ce
        } catch (me: MalformedMaindataJsonException) {
            throw TorrentClientError.InvalidResponse("maindata JSON 解析失败: ${me.message}")
        } catch (e: IOException) {
            currentCoroutineContext().ensureActive()
            throw TorrentClientError.NetworkError(e.message ?: e.javaClass.simpleName)
        }
    }

    private suspend fun resetSessionStateLocked(clearVersionInfo: Boolean = false) {
        loginMutex.withLock {
            sidCookie = null
            authenticatedRoute = null
            synchronized(syncControlLock) {
                versionProbeDeferred?.cancel()
                versionProbeDeferred = null
                versionDetected = false
                if (clearVersionInfo) {
                    cachedVersion = ""
                    cachedWebApiVersion = ""
                    supportsIncludeTrackers = false
                    usesV5PauseResume = false
                }
            }
        }
    }

    override fun invalidateInFlightSync() {
        synchronized(syncControlLock) {
            inFlightNormalSync = null
        }
    }

    override fun close() {
        synchronized(syncControlLock) {
            inFlightNormalSync?.cancel()
            inFlightNormalSync = null
            versionProbeDeferred?.cancel()
            versionProbeDeferred = null
            versionDetected = false
        }
        clientScope.cancel()
    }

    private fun invalidateVersionProbe() {
        synchronized(syncControlLock) {
            versionProbeDeferred?.cancel()
            versionProbeDeferred = null
            versionDetected = false
        }
    }

    /**
     * Performs ONLY the `/api/v2/auth/login` handshake.
     * Caller MUST hold [loginMutex]; this function must NEVER call back into
     * [sendAuthorizedOnCandidate] or re-acquire [loginMutex] to avoid non-reentrant deadlock.
     */
    private suspend fun loginLocked(
        candidate: EndpointCandidate,
        launchVersionProbe: Boolean
    ): String {
        val url = endpoint("/api/v2/auth/login", candidate.baseURL)
        val reqBuilder = Request.Builder()
            .url(url)
            .post(formBody(listOf("username" to server.username, "password" to server.password)))
        ServerRequestHeaderInjector.applyHeaders(
            server = server,
            route = candidate.route,
            builder = reqBuilder,
            defaultReferer = candidate.baseURL
        )

        val result = performCall(reqBuilder.build(), candidate.timeout)
        val text = result.bodyBytes.toString(Charsets.UTF_8)
        if (result.code == 403) {
            if (text.lowercase().contains("banned") || text.contains("禁止")) {
                throw TorrentClientError.IpBanned()
            }
            throw TorrentClientError.AuthenticationFailed("登录被拒绝 (403)")
        }
        if (result.code in 502..504) {
            throw TorrentClientError.ServerError(result.code, text)
        }
        if (result.code != 200 || text.trim() == "Fails.") {
            throw TorrentClientError.AuthenticationFailed("账号或密码错误")
        }

        val extractedSid = result.setCookies.firstNotNullOfOrNull { extractSID(it) } ?: ""
        authenticatedRoute = candidate.route
        router.markSuccess(candidate.route)
        invalidateVersionProbe()
        // Register & launch version probe BEFORE publishing sidCookie so concurrent callers
        // of awaitVersionDetected() can never observe sidCookie != null with probe == null.
        if (launchVersionProbe) {
            triggerVersionDetectionAsync(candidate, extractedSid, forceRestart = true)
        }
        sidCookie = extractedSid
        return extractedSid
    }

    /**
     * Acquires a valid SID under [loginMutex] and immediately releases callers (e.g. `sync/maindata`)
     * without waiting for version endpoints. Launches parallel `app/version` + `app/webapiVersion`
     * detection asynchronously on [Dispatchers.IO] so cold start takes 2 RTTs instead of 4.
     */
    private suspend fun ensureAuthenticated(
        candidate: EndpointCandidate,
        forceReloginIfMatchingSid: String? = null,
        launchVersionProbe: Boolean = true
    ): String {
        return loginMutex.withLock {
            val current = sidCookie
            val needsLogin = if (forceReloginIfMatchingSid != null) {
                current == null || current == forceReloginIfMatchingSid
            } else {
                current == null || authenticatedRoute != candidate.route
            }
            if (needsLogin) {
                loginLocked(candidate, launchVersionProbe = launchVersionProbe)
            } else {
                val existingSid = current ?: ""
                if (launchVersionProbe && !versionDetected) {
                    triggerVersionDetectionAsync(candidate, existingSid, forceRestart = false)
                }
                existingSid
            }
        }
    }

    private fun triggerVersionDetectionAsync(
        candidate: EndpointCandidate,
        sid: String,
        forceRestart: Boolean
    ): Deferred<Unit> {
        val promoted = candidate.copy(timeout = router.effectiveTimeout(candidate))
        val deferred: Deferred<Unit> = synchronized(syncControlLock) {
            val existing = versionProbeDeferred
            if (!forceRestart && existing != null &&
                ((!existing.isCompleted && !existing.isCancelled) || versionDetected)
            ) {
                return@synchronized existing
            }
            if (forceRestart && existing != null && !existing.isCompleted && !existing.isCancelled) {
                existing.cancel()
            }
            var selfRef: Deferred<Unit>? = null
            val created: Deferred<Unit> = clientScope.async(start = CoroutineStart.LAZY) {
                try {
                    detectVersionParallel(promoted, sid) {
                        synchronized(syncControlLock) { versionProbeDeferred === selfRef }
                    }
                    synchronized(syncControlLock) {
                        if (versionProbeDeferred === selfRef) {
                            versionDetected = true
                        }
                    }
                } catch (ce: CancellationException) {
                    // Never clobber versionDetected when cancelled by a newer session / testConnection
                    throw ce
                } catch (_: Throwable) {
                    // Version detection failure after successful login is non-fatal,
                    // but only commit if this probe is still the active one.
                    synchronized(syncControlLock) {
                        if (versionProbeDeferred === selfRef) {
                            versionDetected = true
                        }
                    }
                }
                Unit
            }
            selfRef = created
            versionProbeDeferred = created
            created
        }
        deferred.start()
        return deferred
    }

    private suspend fun awaitVersionDetected() {
        if (versionDetected) return
        if (sidCookie == null) {
            ensureSessionInitialized()
        }
        if (versionDetected) return
        var probe = synchronized(syncControlLock) { versionProbeDeferred }
        if (probe == null || probe.isCancelled || (probe.isCompleted && !versionDetected)) {
            val sid = sidCookie
            if (sid != null) {
                val candidate = router.currentCandidate(
                    isCellularOnly = networkPath.isCellularOnly,
                    pathGeneration = networkPath.pathGeneration,
                    forceReprobe = false
                )
                probe = triggerVersionDetectionAsync(candidate, sid, forceRestart = false)
            }
        }
        if (probe != null) {
            probe.start()
            if (!probe.isCompleted) {
                try {
                    probe.await()
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Throwable) {
                }
            }
        }
    }

    /** Executes an authorized HTTP call directly with an explicit [sid], never acquiring [loginMutex]. */
    private suspend fun executeAuthorizedRaw(
        candidate: EndpointCandidate,
        sid: String,
        path: String,
        method: String,
        body: RequestBody?
    ): HttpResult {
        val url = endpoint(path, candidate.baseURL)
        val reqBuilder = Request.Builder().url(url)
        if (method == "POST") {
            reqBuilder.post(body ?: FormBody.Builder(Charsets.UTF_8).build())
        } else {
            reqBuilder.method(method, body)
        }
        val defaultCookie = if (sid.isNotEmpty()) "SID=$sid" else null
        ServerRequestHeaderInjector.applyHeaders(
            server = server,
            route = candidate.route,
            builder = reqBuilder,
            defaultCookie = defaultCookie,
            defaultReferer = candidate.baseURL
        )
        return performCall(reqBuilder.build(), router.effectiveTimeout(candidate))
    }

    private suspend fun detectVersionParallel(
        candidate: EndpointCandidate,
        sid: String,
        shouldCommit: () -> Boolean = { true }
    ): String =
        coroutineScope {
            val verDeferred = async(Dispatchers.IO) {
                val verResult = executeAuthorizedRaw(
                    candidate = candidate,
                    sid = sid,
                    path = "/api/v2/app/version",
                    method = "GET",
                    body = null
                )
                if (verResult.code !in 200..299) {
                    throw TorrentClientError.ServerError(
                        verResult.code,
                        verResult.bodyBytes.toString(Charsets.UTF_8)
                    )
                }
                verResult.bodyBytes.toString(Charsets.UTF_8).trim()
            }
            val webApiDeferred = async(Dispatchers.IO) {
                try {
                    val apiResult = executeAuthorizedRaw(
                        candidate = candidate,
                        sid = sid,
                        path = "/api/v2/app/webapiVersion",
                        method = "GET",
                        body = null
                    )
                    if (apiResult.code in 200..299) {
                        apiResult.bodyBytes.toString(Charsets.UTF_8).trim()
                    } else {
                        ""
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Throwable) {
                    ""
                }
            }

            val ver = verDeferred.await()
            val webApi = webApiDeferred.await()
            val cleaned = ver.lowercase().replace("v", "")
            val major = cleaned.split('.').firstOrNull()?.toIntOrNull()
            val includeTrackers = supportsIncludeTrackers(
                appVersion = ver,
                webApiVersion = webApi
            )
            synchronized(syncControlLock) {
                if (shouldCommit()) {
                    cachedVersion = ver
                    if (major != null) {
                        usesV5PauseResume = major >= 5
                    }
                    cachedWebApiVersion = webApi
                    supportsIncludeTrackers = includeTrackers
                }
            }
            ver
        }

    private suspend fun sendAuthorized(
        path: String,
        method: String,
        body: RequestBody? = null,
        retryOnAuthFailure: Boolean = true,
        forceReprobe: Boolean = false,
        allowFallback: Boolean = true
    ): ByteArray {
        val candidate = router.currentCandidate(
            isCellularOnly = networkPath.isCellularOnly,
            pathGeneration = networkPath.pathGeneration,
            forceReprobe = forceReprobe
        )

        return try {
            val data = sendAuthorizedOnCandidate(
                candidate = candidate,
                path = path,
                method = method,
                body = body,
                retryOnAuthFailure = retryOnAuthFailure
            )
            router.markSuccess(candidate.route)
            data
        } catch (ce: CancellationException) {
            throw ce
        } catch (error: Throwable) {
            if (allowFallback &&
                candidate.route == ServerEndpointRoute.LOCAL &&
                EndpointRouter.isFallbackEligible(error) &&
                router.recordLocalFailure()
            ) {
                resetSessionStateLocked(clearVersionInfo = false)
                AppLogger.shared.info("Route[${server.name}]", "内网地址不可达，已自动回退至公网/主地址")
                sendAuthorized(
                    path = path,
                    method = method,
                    body = body,
                    retryOnAuthFailure = retryOnAuthFailure,
                    forceReprobe = false,
                    allowFallback = false
                )
            } else {
                throw error
            }
        }
    }

    private suspend fun <T> sendAuthorizedStreaming(
        path: String,
        method: String = "GET",
        body: RequestBody? = null,
        retryOnAuthFailure: Boolean = true,
        forceReprobe: Boolean = false,
        allowFallback: Boolean = true,
        parser: (BufferedSource) -> T
    ): StreamHttpResult<T> {
        val candidate = router.currentCandidate(
            isCellularOnly = networkPath.isCellularOnly,
            pathGeneration = networkPath.pathGeneration,
            forceReprobe = forceReprobe
        )

        return try {
            val result = sendAuthorizedStreamingOnCandidate(
                candidate = candidate,
                path = path,
                method = method,
                body = body,
                retryOnAuthFailure = retryOnAuthFailure,
                parser = parser
            )
            router.markSuccess(candidate.route)
            result
        } catch (ce: CancellationException) {
            throw ce
        } catch (error: Throwable) {
            if (allowFallback &&
                candidate.route == ServerEndpointRoute.LOCAL &&
                EndpointRouter.isFallbackEligible(error) &&
                router.recordLocalFailure()
            ) {
                resetSessionStateLocked(clearVersionInfo = false)
                AppLogger.shared.info("Route[${server.name}]", "内网地址不可达，已自动回退至公网/主地址")
                sendAuthorizedStreaming(
                    path = path,
                    method = method,
                    body = body,
                    retryOnAuthFailure = retryOnAuthFailure,
                    forceReprobe = false,
                    allowFallback = false,
                    parser = parser
                )
            } else {
                throw error
            }
        }
    }

    private suspend fun <T> sendAuthorizedStreamingOnCandidate(
        candidate: EndpointCandidate,
        path: String,
        method: String,
        body: RequestBody?,
        retryOnAuthFailure: Boolean,
        parser: (BufferedSource) -> T
    ): StreamHttpResult<T> {
        val currentSid = ensureAuthenticated(candidate)
        // Re-evaluate timeout after ensureAuthenticated: a successful LAN login marks
        // router.localConfirmed = true, promoting sync/maindata to normalTimeout (15s)
        // immediately instead of inheriting the 2.5s probe timeout.
        val effectiveTimeout = router.effectiveTimeout(candidate)
        val url = endpoint(path, candidate.baseURL)
        val reqBuilder = Request.Builder().url(url)
        if (method == "POST") {
            reqBuilder.post(body ?: FormBody.Builder(Charsets.UTF_8).build())
        } else {
            reqBuilder.method(method, body)
        }
        val defaultCookie = if (currentSid.isNotEmpty()) "SID=$currentSid" else null
        ServerRequestHeaderInjector.applyHeaders(
            server = server,
            route = candidate.route,
            builder = reqBuilder,
            defaultCookie = defaultCookie,
            defaultReferer = candidate.baseURL
        )

        val result = performStreamingCall(
            request = reqBuilder.build(),
            connectTimeoutSeconds = effectiveTimeout,
            readTimeoutSeconds = effectiveTimeout,
            parser = parser
        )
        if (result.code == 403) {
            if (retryOnAuthFailure) {
                ensureAuthenticated(candidate, forceReloginIfMatchingSid = currentSid)
                return sendAuthorizedStreamingOnCandidate(
                    candidate = candidate,
                    path = path,
                    method = method,
                    body = body,
                    retryOnAuthFailure = false,
                    parser = parser
                )
            }
            if (result.errorBody.lowercase().contains("banned") || result.errorBody.contains("禁止")) {
                throw TorrentClientError.IpBanned()
            }
            throw TorrentClientError.AuthenticationFailed("会话已失效 (403)")
        }
        if (result.code !in 200..299) {
            throw TorrentClientError.ServerError(result.code, result.errorBody)
        }
        return result
    }

    private suspend fun sendAuthorizedOnCandidate(
        candidate: EndpointCandidate,
        path: String,
        method: String,
        body: RequestBody?,
        retryOnAuthFailure: Boolean
    ): ByteArray {
        val currentSid = ensureAuthenticated(candidate)
        val result = executeAuthorizedRaw(
            candidate = candidate,
            sid = currentSid,
            path = path,
            method = method,
            body = body
        )
        if (result.code == 403) {
            if (retryOnAuthFailure) {
                ensureAuthenticated(candidate, forceReloginIfMatchingSid = currentSid)
                return sendAuthorizedOnCandidate(
                    candidate = candidate,
                    path = path,
                    method = method,
                    body = body,
                    retryOnAuthFailure = false
                )
            }
            val bodyText = result.bodyBytes.toString(Charsets.UTF_8)
            if (bodyText.lowercase().contains("banned") || bodyText.contains("禁止")) {
                throw TorrentClientError.IpBanned()
            }
            throw TorrentClientError.AuthenticationFailed("会话已失效 (403)")
        }
        if (result.code !in 200..299) {
            val msg = result.bodyBytes.toString(Charsets.UTF_8)
            throw TorrentClientError.ServerError(result.code, msg)
        }
        return result.bodyBytes
    }

    private suspend fun postForm(path: String, params: List<Pair<String, String>>) {
        sendAuthorized(path = path, method = "POST", body = formBody(params))
        invalidateInFlightSync()
    }

    private suspend fun postWithFallback(
        primaryPath: String,
        fallbackPath: String,
        params: List<Pair<String, String>>
    ) {
        try {
            postForm(primaryPath, params)
        } catch (e: TorrentClientError.ServerError) {
            if (e.code == 404) {
                postForm(fallbackPath, params)
            } else {
                throw e
            }
        }
    }

    override suspend fun testConnection(): String = withContext(Dispatchers.IO) {
        synchronized(stateLock) {
            rid = 0
        }
        invalidateInFlightSync()
        resetSessionStateLocked(clearVersionInfo = true)
        val candidate = router.currentCandidate(
            isCellularOnly = networkPath.isCellularOnly,
            pathGeneration = networkPath.pathGeneration,
            forceReprobe = true
        )
        try {
            val sid = ensureAuthenticated(candidate, launchVersionProbe = false)
            val promoted = candidate.copy(timeout = router.effectiveTimeout(candidate))
            detectVersionParallel(promoted, sid).also {
                synchronized(syncControlLock) {
                    versionDetected = true
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (error: Throwable) {
            if (candidate.route == ServerEndpointRoute.LOCAL &&
                EndpointRouter.isFallbackEligible(error) &&
                router.recordLocalFailure()
            ) {
                resetSessionStateLocked(clearVersionInfo = false)
                val fallback = router.currentCandidate(
                    isCellularOnly = networkPath.isCellularOnly,
                    pathGeneration = networkPath.pathGeneration,
                    forceReprobe = false
                )
                val sid = ensureAuthenticated(fallback, launchVersionProbe = false)
                val promoted = fallback.copy(timeout = router.effectiveTimeout(fallback))
                detectVersionParallel(promoted, sid).also {
                    synchronized(syncControlLock) {
                        versionDetected = true
                    }
                }
            } else {
                throw error
            }
        }
    }

    override suspend fun syncMaindata(reset: Boolean): SyncDeltaResult {
        if (reset) {
            return withContext(Dispatchers.IO) {
                syncExecutionMutex.withLock {
                    executeSyncMaindataLocked(reset = true)
                }
            }
        }

        // Per-server singleflight deduplication for concurrent non-reset syncMaindata calls.
        // Executes on clientScope (Dispatchers.IO) so one caller cancelling does not abort
        // an in-flight request and desynchronize qBittorrent's server-side rid.
        val deferred: Deferred<SyncDeltaResult> = synchronized(syncControlLock) {
            val existing = inFlightNormalSync
            // Check !isCompleted && !isCancelled (NOT isActive) so a LAZY deferred in the
            // brief New state prior to start() is strictly coalesced with concurrent callers.
            if (existing != null && !existing.isCompleted && !existing.isCancelled) {
                existing
            } else {
                var selfRef: Deferred<SyncDeltaResult>? = null
                val created = clientScope.async(start = CoroutineStart.LAZY) {
                    try {
                        syncExecutionMutex.withLock {
                            executeSyncMaindataLocked(reset = false)
                        }
                    } finally {
                        synchronized(syncControlLock) {
                            if (inFlightNormalSync === selfRef) {
                                inFlightNormalSync = null
                            }
                        }
                    }
                }
                selfRef = created
                inFlightNormalSync = created
                created
            }
        }
        deferred.start()
        return deferred.await()
    }

    private suspend fun executeSyncMaindataLocked(reset: Boolean): SyncDeltaResult =
        withContext(Dispatchers.IO) {
            val totalStartNs = System.nanoTime()
            if (reset) {
                synchronized(stateLock) {
                    rid = 0
                    cachedTorrents.clear()
                    lastSnapshotTorrents = emptyList()
                    lastSnapshotMap = emptyMap()
                    cachedCategories.clear()
                    lastSnapshotCategories = emptyList()
                    cachedTags.clear()
                    lastSnapshotTags = emptyList()
                    cachedTransferState = ServerTransferState()
                }
            }

            val currentRid = synchronized(stateLock) { rid }
            val streamResult = try {
                sendAuthorizedStreaming(
                    path = "/api/v2/sync/maindata?rid=$currentRid",
                    method = "GET",
                    forceReprobe = reset,
                    parser = { source ->
                        QBittorrentMaindataStreamParser.parseMaindata(
                            source = source,
                            serverID = server.id,
                            existingTorrents = cachedTorrents,
                            existingCategories = cachedCategories,
                            existingTransferState = cachedTransferState,
                            expectReset = reset || currentRid == 0
                        )
                    }
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (error: Throwable) {
                // Packet-loss safety (qB < 5.3.0): reset rid=0 when an incremental request fails
                // so the next sync recovers cleanly, while keeping cachedTorrents to avoid UI flash.
                if (currentRid > 0) {
                    synchronized(stateLock) {
                        if (rid == currentRid) {
                            rid = 0
                        }
                    }
                }
                throw error
            }

            val parsed = streamResult.value
                ?: throw TorrentClientError.InvalidResponse("maindata JSON 解析失败")

            // Bounded grace join for the parallel cold-start version probe:
            // on real networks maindata >= app/version RTT (0ms wait); on fast localhost mocks
            // waits ~1-2ms so initial version is populated cleanly without dangling requests.
            val probe = synchronized(syncControlLock) { versionProbeDeferred }
            if (probe != null && !probe.isCompleted) {
                probe.start()
                withTimeoutOrNull(VERSION_PROBE_SYNC_GRACE_MS) {
                    probe.await()
                }
            }

            val mergeStartNs = System.nanoTime()
            val result = synchronized(stateLock) {
                val nextRid = parsed.rid ?: rid
                val fullUpdate = parsed.fullUpdate ?: (nextRid == 1)

                if (!fullUpdate && parsed.incompleteNewHashes.isNotEmpty()) {
                    rid = 0
                    TorrDeckPerfLog.i(
                        "sync_rid_self_heal incompleteNew=${parsed.incompleteNewHashes.size}"
                    )
                } else {
                    rid = nextRid
                }

                val torrentsChanged: Boolean
                if (fullUpdate) {
                    cachedTorrents.clear()
                    cachedTorrents.putAll(parsed.torrents)
                    for (h in parsed.removedHashes) {
                        cachedTorrents.remove(h)
                    }
                    torrentsChanged = true
                } else {
                    var mutated = false
                    for ((h, item) in parsed.torrents) {
                        val prev = cachedTorrents[h]
                        if (prev !== item) {
                            cachedTorrents[h] = item
                            mutated = true
                        }
                    }
                    for (h in parsed.removedHashes) {
                        if (cachedTorrents.remove(h) != null) {
                            mutated = true
                        }
                    }
                    torrentsChanged = mutated
                }

                if (torrentsChanged || (lastSnapshotTorrents.isEmpty() && cachedTorrents.isNotEmpty())) {
                    val list = if (cachedTorrents.isEmpty()) {
                        emptyList()
                    } else {
                        ArrayList<TorrentItem>(cachedTorrents.values)
                    }
                    lastSnapshotTorrents = list
                    lastSnapshotMap = if (list.isEmpty()) emptyMap() else LazyTorrentHashMapView(list)
                }

                var catsChanged = fullUpdate
                if (fullUpdate) {
                    cachedCategories.clear()
                }
                for ((name, cat) in parsed.categories) {
                    if (cachedCategories[name] != cat) {
                        cachedCategories[name] = cat
                        catsChanged = true
                    }
                }
                for (c in parsed.categoriesRemoved) {
                    if (cachedCategories.remove(c) != null) {
                        catsChanged = true
                    }
                }
                if (catsChanged) {
                    lastSnapshotCategories = if (cachedCategories.isEmpty()) {
                        emptyList()
                    } else {
                        cachedCategories.values.sortedBy { it.name }
                    }
                }

                var tagsChanged = fullUpdate
                if (fullUpdate) {
                    cachedTags.clear()
                }
                for (t in parsed.tagsAdded) {
                    if (cachedTags.add(t)) {
                        tagsChanged = true
                    }
                }
                for (t in parsed.tagsRemoved) {
                    if (cachedTags.remove(t)) {
                        tagsChanged = true
                    }
                }
                if (tagsChanged) {
                    lastSnapshotTags = if (cachedTags.isEmpty()) emptyList() else cachedTags.sorted()
                }

                parsed.serverState?.let { state ->
                    cachedTransferState = state
                }

                val mergeMs = (System.nanoTime() - mergeStartNs) / 1_000_000L
                val totalMs = (System.nanoTime() - totalStartNs) / 1_000_000L
                val metrics = SyncPerfMetrics(
                    httpMs = streamResult.httpMs,
                    parseMs = streamResult.parseMs,
                    mergeMs = mergeMs,
                    totalMs = totalMs,
                    payloadBytes = streamResult.payloadBytes,
                    rid = nextRid,
                    isFullUpdate = fullUpdate,
                    torrentCount = lastSnapshotTorrents.size
                )

                SyncDeltaResult(
                    fullUpdate = fullUpdate,
                    rid = nextRid,
                    version = cachedVersion,
                    torrents = lastSnapshotTorrents,
                    removedHashes = parsed.removedHashes,
                    updatedTorrents = lastSnapshotMap,
                    categories = lastSnapshotCategories,
                    categoriesRemoved = parsed.categoriesRemoved,
                    tags = lastSnapshotTags,
                    tagsRemoved = parsed.tagsRemoved,
                    transferState = cachedTransferState,
                    activeRoute = router.activeRoute,
                    torrentsChanged = torrentsChanged,
                    perfMetrics = metrics
                )
            }

            result.perfMetrics?.let { m ->
                TorrDeckPerfLog.i(
                    "sync_maindata rid=${m.rid} full=${m.isFullUpdate} " +
                        "torrents=${m.torrentCount} changed=${result.torrentsChanged} " +
                        "bytes=${m.payloadBytes} httpMs=${m.httpMs} " +
                        "parseMs=${m.parseMs} mergeMs=${m.mergeMs} totalMs=${m.totalMs}"
                )
            }
            result
        }

    /**
     * Lightweight widget sync using `/api/v2/transfer/info` + streaming `/api/v2/torrents/info`
     * (reading only the 6 fields needed for widget aggregates). Avoids touching `/api/v2/sync/maindata`
     * and contending with main-session `rid` state. Falls back to [syncMaindata] only on 404.
     */
    override suspend fun syncForWidget(): SyncDeltaResult = withContext(Dispatchers.IO) {
        val totalStartNs = System.nanoTime()
        try {
            ensureSessionInitialized(forceReprobe = true)
            val (transferResult, torrentsResult, useAltSpeedLimits) = coroutineScope {
                val transferDeferred = async(Dispatchers.IO) {
                    sendAuthorizedStreaming(
                        path = "/api/v2/transfer/info",
                        method = "GET",
                        forceReprobe = false,
                        parser = { source -> QBittorrentMaindataStreamParser.parseWidgetTransferInfo(source) }
                    )
                }
                val torrentsDeferred = async(Dispatchers.IO) {
                    sendAuthorizedStreaming(
                        path = "/api/v2/torrents/info",
                        method = "GET",
                        forceReprobe = false,
                        parser = { source ->
                            QBittorrentMaindataStreamParser.parseWidgetTorrentsInfo(source, server.id)
                        }
                    )
                }
                val altDeferred = async(Dispatchers.IO) {
                    try {
                        val data = sendAuthorized(
                            path = "/api/v2/transfer/speedLimitsMode",
                            method = "GET",
                            allowFallback = false
                        )
                        data.toString(Charsets.UTF_8).trim() == "1"
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (_: Throwable) {
                        false
                    }
                }
                Triple(transferDeferred.await(), torrentsDeferred.await(), altDeferred.await())
            }

            val probe = synchronized(syncControlLock) { versionProbeDeferred }
            if (probe != null && !probe.isCompleted) {
                probe.start()
                withTimeoutOrNull(VERSION_PROBE_SYNC_GRACE_MS) {
                    probe.await()
                }
            }

            val baseTransfer = transferResult.value ?: ServerTransferState()
            val cachedFreeSpace = synchronized(stateLock) { cachedTransferState.freeSpaceOnDisk }
            val resolvedFreeSpace = if (baseTransfer.freeSpaceOnDisk > 0L) {
                baseTransfer.freeSpaceOnDisk
            } else {
                max(0L, cachedFreeSpace)
            }
            val transfer = baseTransfer.copy(
                freeSpaceOnDisk = resolvedFreeSpace,
                useAltSpeedLimits = useAltSpeedLimits
            )
            val items = torrentsResult.value ?: emptyList()
            val totalMs = (System.nanoTime() - totalStartNs) / 1_000_000L
            val metrics = SyncPerfMetrics(
                httpMs = transferResult.httpMs + torrentsResult.httpMs,
                parseMs = transferResult.parseMs + torrentsResult.parseMs,
                mergeMs = 0L,
                totalMs = totalMs,
                payloadBytes = transferResult.payloadBytes + torrentsResult.payloadBytes,
                rid = 0,
                isFullUpdate = true,
                torrentCount = items.size
            )
            TorrDeckPerfLog.i(
                "sync_widget torrents=${items.size} bytes=${metrics.payloadBytes} " +
                    "httpMs=${metrics.httpMs} parseMs=${metrics.parseMs} totalMs=${metrics.totalMs}"
            )
            SyncDeltaResult(
                fullUpdate = true,
                rid = 0,
                version = cachedVersion,
                torrents = items,
                removedHashes = emptyList(),
                updatedTorrents = emptyMap(),
                categories = emptyList(),
                categoriesRemoved = emptyList(),
                tags = emptyList(),
                tagsRemoved = emptyList(),
                transferState = transfer,
                activeRoute = router.activeRoute,
                torrentsChanged = true,
                perfMetrics = metrics
            )
        } catch (e: TorrentClientError.ServerError) {
            if (e.code == 404) {
                syncMaindata(reset = true)
            } else {
                throw e
            }
        }
    }

    override suspend fun addTorrents(request: AddTorrentRequest) {
        val trimmedUrls = request.urlsText.trim()
        if (trimmedUrls.isEmpty() && request.torrentFiles.isEmpty()) {
            return
        }
        val multipart = MultipartBody.Builder().setType(MultipartBody.FORM)
        if (trimmedUrls.isNotEmpty()) {
            multipart.addFormDataPart("urls", trimmedUrls)
        }
        if (request.savePath.isNotEmpty()) {
            multipart.addFormDataPart("savepath", request.savePath)
        }
        if (request.category.isNotEmpty()) {
            multipart.addFormDataPart("category", request.category)
        }
        if (request.tags.isNotEmpty()) {
            multipart.addFormDataPart("tags", request.tags.joinToString(","))
        }
        if (request.startPaused) {
            awaitVersionDetected()
            if (usesV5PauseResume) {
                multipart.addFormDataPart("stopped", "true")
            }
            multipart.addFormDataPart("paused", "true")
        }
        if (request.skipHashCheck) {
            multipart.addFormDataPart("skip_checking", "true")
        }
        request.autoTMM?.let { autoTMM ->
            multipart.addFormDataPart("autoTMM", if (autoTMM) "true" else "false")
        }
        if (request.sequentialDownload) {
            multipart.addFormDataPart("sequentialDownload", "true")
        }
        if (request.firstLastPiecePrio) {
            multipart.addFormDataPart("firstLastPiecePrio", "true")
        }
        if (request.dlLimitBytesPerSec > 0L) {
            multipart.addFormDataPart("dlLimit", request.dlLimitBytesPerSec.toString())
        }
        if (request.upLimitBytesPerSec > 0L) {
            multipart.addFormDataPart("upLimit", request.upLimitBytesPerSec.toString())
        }

        val torrentMediaType = "application/x-bittorrent".toMediaType()
        for (file in request.torrentFiles) {
            multipart.addFormDataPart(
                "torrents",
                file.filename,
                file.data.toRequestBody(torrentMediaType)
            )
        }

        val respData = sendAuthorized(
            path = "/api/v2/torrents/add",
            method = "POST",
            body = multipart.build()
        )
        val str = respData.toString(Charsets.UTF_8).trim()
        if (str == "Fails.") {
            throw TorrentClientError.ServerError(400, "添加种子被服务器拒绝")
        }
        invalidateInFlightSync()
    }

    private fun hashesString(torrents: List<TorrentItem>): String =
        torrents.joinToString("|") { it.hash }

    override suspend fun startTorrents(torrents: List<TorrentItem>) {
        if (torrents.isEmpty()) return
        awaitVersionDetected()
        val params = listOf("hashes" to hashesString(torrents))
        if (usesV5PauseResume) {
            postWithFallback("/api/v2/torrents/start", "/api/v2/torrents/resume", params)
        } else {
            postWithFallback("/api/v2/torrents/resume", "/api/v2/torrents/start", params)
        }
    }

    override suspend fun pauseTorrents(torrents: List<TorrentItem>) {
        if (torrents.isEmpty()) return
        awaitVersionDetected()
        val params = listOf("hashes" to hashesString(torrents))
        if (usesV5PauseResume) {
            postWithFallback("/api/v2/torrents/stop", "/api/v2/torrents/pause", params)
        } else {
            postWithFallback("/api/v2/torrents/pause", "/api/v2/torrents/stop", params)
        }
    }

    override suspend fun recheckTorrents(torrents: List<TorrentItem>) {
        if (torrents.isEmpty()) return
        postForm("/api/v2/torrents/recheck", listOf("hashes" to hashesString(torrents)))
    }

    override suspend fun reannounceTorrents(torrents: List<TorrentItem>) {
        if (torrents.isEmpty()) return
        for (chunk in torrents.chunked(200)) {
            postForm("/api/v2/torrents/reannounce", listOf("hashes" to hashesString(chunk)))
        }
    }

    override suspend fun deleteTorrents(torrents: List<TorrentItem>, deleteFiles: Boolean) {
        if (torrents.isEmpty()) return
        val deleteStr = if (deleteFiles) "true" else "false"
        for (chunk in torrents.chunked(200)) {
            postForm(
                "/api/v2/torrents/delete",
                listOf("hashes" to hashesString(chunk), "deleteFiles" to deleteStr)
            )
        }
    }

    override suspend fun renameTorrent(torrent: TorrentItem, newName: String) {
        postForm("/api/v2/torrents/rename", listOf("hash" to torrent.hash, "name" to newName))
    }

    override suspend fun setLocation(torrents: List<TorrentItem>, location: String, moveFiles: Boolean) {
        if (torrents.isEmpty()) return
        postForm(
            "/api/v2/torrents/setLocation",
            listOf("hashes" to hashesString(torrents), "location" to location)
        )
    }

    override suspend fun setCategory(torrents: List<TorrentItem>, category: String) {
        if (torrents.isEmpty()) return
        postForm(
            "/api/v2/torrents/setCategory",
            listOf("hashes" to hashesString(torrents), "category" to category)
        )
    }

    override suspend fun createCategory(name: String, savePath: String) {
        postForm("/api/v2/torrents/createCategory", listOf("category" to name, "savePath" to savePath))
    }

    override suspend fun editCategory(name: String, savePath: String) {
        postForm("/api/v2/torrents/editCategory", listOf("category" to name, "savePath" to savePath))
    }

    override suspend fun removeCategories(names: List<String>) {
        if (names.isEmpty()) return
        postForm("/api/v2/torrents/removeCategories", listOf("categories" to names.joinToString("\n")))
    }

    override suspend fun addTags(torrents: List<TorrentItem>, tags: List<String>) {
        if (torrents.isEmpty() || tags.isEmpty()) return
        postForm(
            "/api/v2/torrents/addTags",
            listOf("hashes" to hashesString(torrents), "tags" to tags.joinToString(","))
        )
    }

    override suspend fun removeTags(torrents: List<TorrentItem>, tags: List<String>) {
        if (torrents.isEmpty()) return
        postForm(
            "/api/v2/torrents/removeTags",
            listOf("hashes" to hashesString(torrents), "tags" to tags.joinToString(","))
        )
    }

    override suspend fun createTags(tags: List<String>) {
        if (tags.isEmpty()) return
        postForm("/api/v2/torrents/createTags", listOf("tags" to tags.joinToString(",")))
    }

    override suspend fun deleteTags(tags: List<String>) {
        if (tags.isEmpty()) return
        postForm("/api/v2/torrents/deleteTags", listOf("tags" to tags.joinToString(",")))
    }

    override suspend fun setDownloadLimit(torrents: List<TorrentItem>, bytesPerSec: Long) {
        if (torrents.isEmpty()) return
        postForm(
            "/api/v2/torrents/setDownloadLimit",
            listOf("hashes" to hashesString(torrents), "limit" to max(0L, bytesPerSec).toString())
        )
    }

    override suspend fun setUploadLimit(torrents: List<TorrentItem>, bytesPerSec: Long) {
        if (torrents.isEmpty()) return
        postForm(
            "/api/v2/torrents/setUploadLimit",
            listOf("hashes" to hashesString(torrents), "limit" to max(0L, bytesPerSec).toString())
        )
    }

    override suspend fun setShareLimits(
        torrents: List<TorrentItem>,
        ratioLimit: Double,
        seedingTimeMinutes: Long
    ) {
        if (torrents.isEmpty()) return
        postForm(
            "/api/v2/torrents/setShareLimits",
            listOf(
                "hashes" to hashesString(torrents),
                "ratioLimit" to ratioLimit.toString(),
                "seedingTimeLimit" to seedingTimeMinutes.toString(),
                "inactiveSeedingTimeLimit" to "-2"
            )
        )
    }

    override suspend fun setAutoManagement(torrents: List<TorrentItem>, enabled: Boolean) {
        if (torrents.isEmpty()) return
        postForm(
            "/api/v2/torrents/setAutoManagement",
            listOf("hashes" to hashesString(torrents), "enable" to if (enabled) "true" else "false")
        )
    }

    override suspend fun setForceStart(torrents: List<TorrentItem>, enabled: Boolean) {
        if (torrents.isEmpty()) return
        postForm(
            "/api/v2/torrents/setForceStart",
            listOf("hashes" to hashesString(torrents), "value" to if (enabled) "true" else "false")
        )
    }

    override suspend fun setSuperSeeding(torrents: List<TorrentItem>, enabled: Boolean) {
        if (torrents.isEmpty()) return
        postForm(
            "/api/v2/torrents/setSuperSeeding",
            listOf("hashes" to hashesString(torrents), "value" to if (enabled) "true" else "false")
        )
    }

    override suspend fun toggleSequentialDownload(torrents: List<TorrentItem>) {
        if (torrents.isEmpty()) return
        postForm("/api/v2/torrents/toggleSequentialDownload", listOf("hashes" to hashesString(torrents)))
    }

    override suspend fun toggleFirstLastPiecePrio(torrents: List<TorrentItem>) {
        if (torrents.isEmpty()) return
        postForm("/api/v2/torrents/toggleFirstLastPiecePrio", listOf("hashes" to hashesString(torrents)))
    }

    override suspend fun adjustQueue(torrents: List<TorrentItem>, action: QueueAction) {
        if (torrents.isEmpty()) return
        val suffix = when (action) {
            QueueAction.TOP -> "topPrio"
            QueueAction.UP -> "increasePrio"
            QueueAction.DOWN -> "decreasePrio"
            QueueAction.BOTTOM -> "bottomPrio"
        }
        postForm("/api/v2/torrents/$suffix", listOf("hashes" to hashesString(torrents)))
    }

    override suspend fun supportsBatchTrackers(): Boolean {
        try {
            awaitVersionDetected()
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
        }
        return supportsIncludeTrackers
    }

    private suspend fun ensureSessionInitialized(forceReprobe: Boolean = false) {
        if (sidCookie != null) return
        val candidate = router.currentCandidate(
            isCellularOnly = networkPath.isCellularOnly,
            pathGeneration = networkPath.pathGeneration,
            forceReprobe = forceReprobe
        )
        try {
            ensureAuthenticated(candidate)
            router.markSuccess(candidate.route)
        } catch (ce: CancellationException) {
            throw ce
        } catch (error: Throwable) {
            if (candidate.route == ServerEndpointRoute.LOCAL &&
                EndpointRouter.isFallbackEligible(error) &&
                router.recordLocalFailure()
            ) {
                sidCookie = null
                authenticatedRoute = null
                val fallback = router.currentCandidate(
                    isCellularOnly = networkPath.isCellularOnly,
                    pathGeneration = networkPath.pathGeneration,
                    forceReprobe = false
                )
                ensureAuthenticated(fallback)
                router.markSuccess(fallback.route)
            } else {
                throw error
            }
        }
    }

    override suspend fun fetchTrackers(torrent: TorrentItem): List<TorrentTracker> {
        val data = sendAuthorized(path = "/api/v2/torrents/trackers?hash=${torrent.hash}", method = "GET")
        val arr = try {
            TorrDeckJson.compact.parseToJsonElement(data.toString(Charsets.UTF_8)) as? JsonArray
        } catch (_: Throwable) {
            null
        } ?: return emptyList()
        return parseTrackersArray(arr)
    }

    private suspend fun fetchTrackersInfoChunk(path: String): ParsedTorrentsInfoTrackers {
        val result = sendAuthorizedStreaming(
            path = path,
            method = "GET",
            parser = { source -> QBittorrentMaindataStreamParser.parseTorrentsInfoTrackers(source) }
        )
        return result.value ?: throw TorrentClientError.InvalidResponse("torrents/info JSON 解析失败")
    }

    private suspend fun fetchTrackersViaInfo(
        torrents: List<TorrentItem>,
        maxConcurrency: Int,
        onProgress: ((completed: Int, total: Int) -> Unit)?
    ): Pair<Map<String, List<TorrentTracker>>, Boolean> {
        val total = torrents.size
        val cachedTorrentCount = synchronized(stateLock) { cachedTorrents.size }
        val fetchUnfiltered = (cachedTorrentCount > 0 && total * 2 >= cachedTorrentCount) ||
            (cachedTorrentCount == 0 && total > 80)

        if (fetchUnfiltered) {
            val parsed = fetchTrackersInfoChunk("/api/v2/torrents/info?includeTrackers=true")
            if (parsed.count > 0 && !parsed.sawTrackersField) {
                return emptyMap<String, List<TorrentTracker>>() to false
            }
            val results = LinkedHashMap<String, List<TorrentTracker>>(total)
            for (t in torrents) {
                parsed.byHash[t.hash]?.let { results[t.hash] = it }
            }
            onProgress?.invoke(total, total)
            return results to true
        }

        val chunks = torrents.chunked(80)
        if (chunks.size == 1) {
            val onlyChunk = chunks[0]
            val hashesParam = onlyChunk.joinToString("%7C") { it.hash }
            val parsed = fetchTrackersInfoChunk("/api/v2/torrents/info?includeTrackers=true&hashes=$hashesParam")
            if (parsed.count > 0 && !parsed.sawTrackersField) {
                return emptyMap<String, List<TorrentTracker>>() to false
            }
            val results = LinkedHashMap<String, List<TorrentTracker>>(onlyChunk.size)
            for (t in onlyChunk) {
                parsed.byHash[t.hash]?.let { results[t.hash] = it }
            }
            onProgress?.invoke(total, total)
            return results to true
        }

        val limit = maxConcurrency.coerceIn(1, minOf(8, chunks.size))
        val results = ConcurrentHashMap<String, List<TorrentTracker>>(total)
        val completedCount = AtomicInteger(0)
        val cursor = AtomicInteger(0)
        val anyNonEmptySawTrackers = AtomicBoolean(false)
        val anyNonEmptyMissingTrackers = AtomicBoolean(false)
        val progressLock = Any()
        var lastProgressNanos = System.nanoTime()

        coroutineScope {
            repeat(limit) {
                launch {
                    while (!anyNonEmptyMissingTrackers.get()) {
                        ensureActive()
                        val idx = cursor.getAndIncrement()
                        if (idx >= chunks.size) break
                        val chunk = chunks[idx]
                        val hashesParam = chunk.joinToString("%7C") { it.hash }
                        val parsed = fetchTrackersInfoChunk("/api/v2/torrents/info?includeTrackers=true&hashes=$hashesParam")
                        if (parsed.count > 0) {
                            if (parsed.sawTrackersField) {
                                anyNonEmptySawTrackers.set(true)
                            } else {
                                anyNonEmptyMissingTrackers.set(true)
                                return@launch
                            }
                        }
                        for (t in chunk) {
                            parsed.byHash[t.hash]?.let { results[t.hash] = it }
                        }
                        val done = completedCount.addAndGet(chunk.size)
                        if (onProgress != null) {
                            synchronized(progressLock) {
                                val now = System.nanoTime()
                                if (done == total || (now - lastProgressNanos) >= 80_000_000L) {
                                    lastProgressNanos = now
                                    onProgress(done, total)
                                }
                            }
                        }
                    }
                }
            }
        }

        if (anyNonEmptyMissingTrackers.get() && !anyNonEmptySawTrackers.get()) {
            return emptyMap<String, List<TorrentTracker>>() to false
        }
        return results.toMap() to true
    }

    override suspend fun fetchTrackersBatch(
        torrents: List<TorrentItem>,
        maxConcurrency: Int,
        onProgress: ((completed: Int, total: Int) -> Unit)?
    ): Map<String, List<TorrentTracker>> {
        val total = torrents.size
        if (total == 0) return emptyMap()

        awaitVersionDetected()

        if (supportsIncludeTrackers) {
            try {
                val (batch, supported) = fetchTrackersViaInfo(
                    torrents = torrents,
                    maxConcurrency = maxConcurrency,
                    onProgress = onProgress
                )
                if (supported) {
                    return batch
                }
                supportsIncludeTrackers = false
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: TorrentClientError) {
                when (e) {
                    is TorrentClientError.AuthenticationFailed,
                    is TorrentClientError.IpBanned,
                    is TorrentClientError.NetworkError -> throw e
                    is TorrentClientError.InvalidURL,
                    is TorrentClientError.ServerError,
                    is TorrentClientError.InvalidResponse,
                    is TorrentClientError.Unsupported -> {
                        supportsIncludeTrackers = false
                    }
                }
            }
        }

        val limit = maxConcurrency.coerceIn(1, 16)
        val results = ConcurrentHashMap<String, List<TorrentTracker>>(total)
        val completedCount = AtomicInteger(0)
        val firstError = AtomicReference<Throwable?>(null)
        val authFailure = AtomicReference<Throwable?>(null)
        val progressLock = Any()
        var startIndex = 0

        if (sidCookie == null) {
            val first = torrents.first()
            currentCoroutineContext().ensureActive()
            try {
                results[first.hash] = fetchTrackers(first)
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Throwable) {
                if (e is TorrentClientError.AuthenticationFailed || e is TorrentClientError.IpBanned) {
                    throw e
                }
                firstError.compareAndSet(null, e)
            }
            val done = completedCount.incrementAndGet()
            onProgress?.invoke(done, total)
            startIndex = 1
        }

        if (startIndex < total) {
            val cursor = AtomicInteger(startIndex)
            val workerCount = minOf(limit, total - startIndex)
            var lastProgressNanos = System.nanoTime()

            try {
                coroutineScope {
                    val scope: CoroutineScope = this
                    repeat(workerCount) {
                        launch {
                            while (true) {
                                ensureActive()
                                val idx = cursor.getAndIncrement()
                                if (idx >= total) break
                                val torrent = torrents[idx]
                                try {
                                    val list = fetchTrackers(torrent)
                                    results[torrent.hash] = list
                                } catch (ce: CancellationException) {
                                    throw ce
                                } catch (e: Throwable) {
                                    if (e is TorrentClientError.AuthenticationFailed || e is TorrentClientError.IpBanned) {
                                        authFailure.compareAndSet(null, e)
                                        scope.cancel(CancellationException("Auth failure", e))
                                        return@launch
                                    }
                                    firstError.compareAndSet(null, e)
                                }
                                val done = completedCount.incrementAndGet()
                                if (onProgress != null) {
                                    synchronized(progressLock) {
                                        val now = System.nanoTime()
                                        if (done == total || (now - lastProgressNanos) >= 80_000_000L) {
                                            lastProgressNanos = now
                                            onProgress(done, total)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            } catch (ce: CancellationException) {
                authFailure.get()?.let { throw it }
                throw ce
            }
            authFailure.get()?.let { throw it }
        }

        val err = firstError.get()
        if (results.isEmpty() && err != null) {
            throw err
        }
        return results.toMap()
    }

    override suspend fun addTrackers(torrent: TorrentItem, urls: List<String>) {
        if (urls.isEmpty()) return
        postForm(
            "/api/v2/torrents/addTrackers",
            listOf("hash" to torrent.hash, "urls" to urls.joinToString("\n"))
        )
    }

    override suspend fun editTracker(
        torrent: TorrentItem,
        origUrl: String,
        newUrl: String,
        trackerId: Int?
    ) {
        postForm(
            "/api/v2/torrents/editTracker",
            listOf("hash" to torrent.hash, "origUrl" to origUrl, "newUrl" to newUrl)
        )
    }

    override suspend fun removeTrackers(
        torrent: TorrentItem,
        urls: List<String>,
        trackerIds: List<Int>
    ) {
        if (urls.isEmpty()) return
        postForm(
            "/api/v2/torrents/removeTrackers",
            listOf("hash" to torrent.hash, "urls" to urls.joinToString("|"))
        )
    }

    override suspend fun fetchPeers(torrent: TorrentItem): List<TorrentPeer> {
        val data = sendAuthorized(
            path = "/api/v2/sync/torrentPeers?hash=${torrent.hash}&rid=0",
            method = "GET"
        )
        val root = try {
            TorrDeckJson.compact.parseToJsonElement(data.toString(Charsets.UTF_8)) as? JsonObject
        } catch (_: Throwable) {
            null
        } ?: return emptyList()

        val peersMap = root.obj("peers") ?: return emptyList()
        return peersMap.values.mapNotNull { elem ->
            val p = elem as? JsonObject ?: return@mapNotNull null
            TorrentPeer(
                ip = p.str("ip") ?: "",
                port = p.intVal("port"),
                client = p.str("client") ?: "",
                flags = p.str("flags") ?: "",
                progress = p.doubleVal("progress"),
                dlSpeed = p.longVal("dl_speed"),
                upSpeed = p.longVal("up_speed"),
                downloaded = p.longVal("downloaded"),
                uploaded = p.longVal("uploaded"),
                relevance = p.doubleVal("relevance"),
                country = p.str("country") ?: "",
                countryCode = p.str("country_code") ?: "",
                connection = p.str("connection") ?: ""
            )
        }
    }

    override suspend fun banPeer(ipPort: String) {
        val normalized = normalizeBanPeerEndpoint(ipPort)
        postForm("/api/v2/transfer/banPeers", listOf("peers" to normalized))
    }

    private fun normalizeBanPeerEndpoint(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.startsWith("[")) return trimmed
        val firstColon = trimmed.indexOf(':')
        val lastColon = trimmed.lastIndexOf(':')
        // Unbracketed IPv6 with trailing :port -> [ipv6]:port
        if (firstColon >= 0 && lastColon > firstColon) {
            val host = trimmed.substring(0, lastColon)
            val port = trimmed.substring(lastColon + 1)
            if (port.all { it.isDigit() } && port.isNotEmpty()) {
                return "[$host]:$port"
            }
        }
        return trimmed
    }

    override suspend fun fetchFiles(torrent: TorrentItem): List<TorrentFileEntry> {
        val data = sendAuthorized(path = "/api/v2/torrents/files?hash=${torrent.hash}", method = "GET")
        val arr = try {
            TorrDeckJson.compact.parseToJsonElement(data.toString(Charsets.UTF_8)) as? JsonArray
        } catch (_: Throwable) {
            null
        } ?: return emptyList()

        return arr.mapIndexedNotNull { idx, elem ->
            val f = elem as? JsonObject ?: return@mapIndexedNotNull null
            TorrentFileEntry(
                id = f.intOpt("index") ?: idx,
                name = f.str("name") ?: "file_$idx",
                size = f.longVal("size"),
                progress = f.doubleVal("progress"),
                priority = f.intOpt("priority") ?: 1,
                isSeed = f.boolVal("is_seed"),
                availability = f.doubleVal("availability")
            )
        }
    }

    override suspend fun setFilesPriority(
        torrent: TorrentItem,
        fileIndices: List<Int>,
        priority: Int
    ) {
        if (fileIndices.isEmpty()) return
        postForm(
            "/api/v2/torrents/filePrio",
            listOf(
                "hash" to torrent.hash,
                "id" to fileIndices.joinToString("|"),
                "priority" to priority.toString()
            )
        )
    }

    override suspend fun exportTorrent(torrent: TorrentItem): ByteArray {
        return try {
            sendAuthorized(path = "/api/v2/torrents/export?hash=${torrent.hash}", method = "GET")
        } catch (e: TorrentClientError.ServerError) {
            if (e.code == 404) {
                throw TorrentClientError.Unsupported("QB版本过低不支持导出种子")
            }
            throw e
        }
    }

    override suspend fun toggleAltSpeedLimits() {
        postForm("/api/v2/transfer/toggleSpeedLimitsMode", emptyList())
    }

    override suspend fun setGlobalSpeedLimits(downloadLimit: Long, uploadLimit: Long) {
        postForm("/api/v2/transfer/setDownloadLimit", listOf("limit" to max(0L, downloadLimit).toString()))
        postForm("/api/v2/transfer/setUploadLimit", listOf("limit" to max(0L, uploadLimit).toString()))
    }

    override suspend fun testPortConnectivity(): Boolean {
        val data = sendAuthorized(path = "/api/v2/transfer/info", method = "GET")
        val dict = try {
            TorrDeckJson.compact.parseToJsonElement(data.toString(Charsets.UTF_8)) as? JsonObject
        } catch (_: Throwable) {
            null
        } ?: throw TorrentClientError.InvalidResponse("无法解析传输状态")
        val status = dict.str("connection_status") ?: ""
        return status == "connected"
    }

    override suspend fun fetchPreferences(): ServerPreferences {
        val data = sendAuthorized(path = "/api/v2/app/preferences", method = "GET")
        val dict = try {
            TorrDeckJson.compact.parseToJsonElement(data.toString(Charsets.UTF_8)) as? JsonObject
        } catch (_: Throwable) {
            null
        } ?: throw TorrentClientError.InvalidResponse("无法解析服务器偏好设置")

        val altSpeedEnabled = try {
            val modeBytes = sendAuthorized(
                path = "/api/v2/transfer/speedLimitsMode",
                method = "GET",
                allowFallback = false
            )
            modeBytes.toString(Charsets.UTF_8).trim() == "1"
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            synchronized(stateLock) { cachedTransferState.useAltSpeedLimits }
        }

        return ServerPreferences(
            dlLimit = dict.longVal("dl_limit"),
            upLimit = dict.longVal("up_limit"),
            altDlLimit = dict.longVal("alt_dl_limit"),
            altUpLimit = dict.longVal("alt_up_limit"),
            altSpeedEnabled = altSpeedEnabled,
            savePath = dict.str("save_path") ?: "",
            tempPath = dict.str("temp_path") ?: "",
            tempPathEnabled = dict.boolVal("temp_path_enabled"),
            incompleteFilesExt = dict.boolVal("incomplete_files_ext"),
            preallocateAll = dict.boolVal("preallocate_all"),
            maxConnec = dict.intVal("max_connec", 500),
            maxConnecPerTorrent = dict.intVal("max_connec_per_torrent", 100),
            maxUploads = dict.intVal("max_uploads", 20),
            maxUploadsPerTorrent = dict.intVal("max_uploads_per_torrent", 4),
            queueingEnabled = dict.boolVal("queueing_enabled"),
            maxActiveDownloads = dict.intVal("max_active_downloads", 3),
            maxActiveUploads = dict.intVal("max_active_uploads", 3),
            maxActiveTorrents = dict.intVal("max_active_torrents", 5),
            maxRatioEnabled = dict.boolVal("max_ratio_enabled"),
            maxRatio = dict.doubleVal("max_ratio", -1.0),
            maxSeedingTimeEnabled = dict.boolVal("max_seeding_time_enabled"),
            maxSeedingTime = dict.intVal("max_seeding_time", -1),
            schedulerEnabled = dict.boolVal("scheduler_enabled"),
            scheduleFromHour = dict.intVal("schedule_from_hour", 8).coerceIn(0, 23),
            scheduleFromMinute = dict.intVal("schedule_from_min", 0).coerceIn(0, 59),
            scheduleToHour = dict.intVal("schedule_to_hour", 20).coerceIn(0, 23),
            scheduleToMinute = dict.intVal("schedule_to_min", 0).coerceIn(0, 59),
            scheduleDaysMask = qbSchedulerDaysToMask(dict.intVal("scheduler_days", 0)),
            listenPort = dict.intVal("listen_port", 0),
            upnpEnabled = dict.boolVal("upnp")
        )
    }

    override suspend fun updatePreferences(prefs: ServerPreferences) {
        val payload = buildJsonObject {
            put("dl_limit", prefs.dlLimit)
            put("up_limit", prefs.upLimit)
            put("alt_dl_limit", prefs.altDlLimit)
            put("alt_up_limit", prefs.altUpLimit)
            put("save_path", prefs.savePath)
            put("temp_path", prefs.tempPath)
            put("temp_path_enabled", prefs.tempPathEnabled)
            put("incomplete_files_ext", prefs.incompleteFilesExt)
            put("preallocate_all", prefs.preallocateAll)
            put("max_connec", prefs.maxConnec)
            put("max_connec_per_torrent", prefs.maxConnecPerTorrent)
            put("max_uploads", prefs.maxUploads)
            put("max_uploads_per_torrent", prefs.maxUploadsPerTorrent)
            put("queueing_enabled", prefs.queueingEnabled)
            put("max_active_downloads", prefs.maxActiveDownloads)
            put("max_active_uploads", prefs.maxActiveUploads)
            put("max_active_torrents", prefs.maxActiveTorrents)
            put("max_ratio_enabled", prefs.maxRatioEnabled)
            put("max_ratio", prefs.maxRatio)
            put("max_seeding_time_enabled", prefs.maxSeedingTimeEnabled)
            put("max_seeding_time", prefs.maxSeedingTime)
            put("scheduler_enabled", prefs.schedulerEnabled)
            put("schedule_from_hour", prefs.scheduleFromHour.coerceIn(0, 23))
            put("schedule_from_min", prefs.scheduleFromMinute.coerceIn(0, 59))
            put("schedule_to_hour", prefs.scheduleToHour.coerceIn(0, 23))
            put("schedule_to_min", prefs.scheduleToMinute.coerceIn(0, 59))
            put("scheduler_days", maskToQbSchedulerDays(prefs.scheduleDaysMask))
            if (prefs.listenPort in 1..65535) {
                put("listen_port", prefs.listenPort)
            }
            put("upnp", prefs.upnpEnabled)
        }
        postForm(
            "/api/v2/app/setPreferences",
            listOf("json" to TorrDeckJson.compact.encodeToString(JsonObject.serializer(), payload))
        )
    }

    override suspend fun fetchServerLogs(lastKnownId: Int): List<QbLogEntry> {
        val path = "/api/v2/log/main?normal=true&info=true&warning=true&critical=true&last_known_id=$lastKnownId"
        val data = sendAuthorized(path = path, method = "GET")
        val arr = try {
            TorrDeckJson.compact.parseToJsonElement(data.toString(Charsets.UTF_8)) as? JsonArray
        } catch (_: Throwable) {
            null
        } ?: return emptyList()

        return arr.mapNotNull { elem ->
            val item = elem as? JsonObject ?: return@mapNotNull null
            QbLogEntry(
                id = item.intVal("id"),
                message = item.str("message") ?: "",
                timestamp = item.longVal("timestamp"),
                type = item.intVal("type", 1)
            )
        }
    }

    companion object {
        fun parseSemver(raw: String): Triple<Int, Int, Int>? {
            var cleaned = raw.trim()
            if (cleaned.startsWith("v") || cleaned.startsWith("V")) {
                cleaned = cleaned.drop(1)
            }
            if (cleaned.isEmpty()) return null
            val core = cleaned.split('-', '+', ' ').firstOrNull().orEmpty()
            val parts = core.split('.')
            val major = parts.firstOrNull()?.toIntOrNull() ?: return null
            val minor = parts.getOrNull(1)?.toIntOrNull() ?: 0
            val patch = parts.getOrNull(2)?.toIntOrNull() ?: 0
            return Triple(major, minor, patch)
        }

        private fun isVersionAtLeast(v: Triple<Int, Int, Int>, reqMajor: Int, reqMinor: Int, reqPatch: Int): Boolean {
            if (v.first != reqMajor) return v.first > reqMajor
            if (v.second != reqMinor) return v.second > reqMinor
            return v.third >= reqPatch
        }

        fun supportsIncludeTrackers(appVersion: String, webApiVersion: String): Boolean {
            parseSemver(webApiVersion)?.let { api ->
                return isVersionAtLeast(api, 2, 11, 4)
            }
            parseSemver(appVersion)?.let { app ->
                return isVersionAtLeast(app, 5, 1, 0)
            }
            return false
        }

        fun parseTrackersArray(arr: JsonArray): List<TorrentTracker> =
            arr.mapNotNull { elem ->
                val item = elem as? JsonObject ?: return@mapNotNull null
                TorrentTracker(
                    trId = null,
                    url = item.str("url") ?: "",
                    status = item.intVal("status"),
                    tier = item.intVal("tier"),
                    numPeers = item.intVal("num_peers"),
                    numSeeds = item.intVal("num_seeds"),
                    numLeeches = item.intOpt("num_leeches") ?: item.intVal("num_leechs"),
                    numDownloaded = item.intVal("num_downloaded"),
                    msg = item.str("msg") ?: ""
                )
            }

        fun extractSID(setCookieHeader: String): String? {
            for (part in setCookieHeader.split(';')) {
                val trimmed = part.trim()
                if (trimmed.startsWith("SID=")) {
                    return trimmed.drop(4)
                }
            }
            return null
        }

        fun qbSchedulerDaysToMask(qbDays: Int): Int = when (qbDays) {
            0 -> 127
            1 -> 62
            2 -> 65
            3 -> 2
            4 -> 4
            5 -> 8
            6 -> 16
            7 -> 32
            8 -> 64
            9 -> 1
            else -> 127
        }

        fun maskToQbSchedulerDays(mask: Int): Int {
            val normalized = mask and 127
            return when (normalized) {
                127 -> 0
                62 -> 1
                65 -> 2
                2 -> 3
                4 -> 4
                8 -> 5
                16 -> 6
                32 -> 7
                64 -> 8
                1 -> 9
                else -> when {
                    normalized == 0 -> 0
                    (normalized and 62) == normalized -> 1
                    (normalized and 65) == normalized -> 2
                    else -> 0
                }
            }
        }

        fun mergeServerState(current: ServerTransferState, dict: JsonObject): ServerTransferState {
            val newStatus = dict.str("connection_status")
            return current.copy(
                dlInfoSpeed = dict.longOpt("dl_info_speed") ?: current.dlInfoSpeed,
                upInfoSpeed = dict.longOpt("up_info_speed") ?: current.upInfoSpeed,
                dlInfoData = dict.longOpt("dl_info_data") ?: current.dlInfoData,
                upInfoData = dict.longOpt("up_info_data") ?: current.upInfoData,
                alltimeDl = dict.longOpt("alltime_dl") ?: current.alltimeDl,
                alltimeUl = dict.longOpt("alltime_ul") ?: current.alltimeUl,
                freeSpaceOnDisk = dict.longOpt("free_space_on_disk") ?: current.freeSpaceOnDisk,
                dlRateLimit = dict.longOpt("dl_rate_limit") ?: current.dlRateLimit,
                upRateLimit = dict.longOpt("up_rate_limit") ?: current.upRateLimit,
                useAltSpeedLimits = dict.boolOpt("use_alt_speed_limits") ?: current.useAltSpeedLimits,
                connectionStatus = newStatus ?: current.connectionStatus,
                dhtNodes = dict.intOpt("dht_nodes") ?: current.dhtNodes,
                totalPeerConnections = dict.intOpt("total_peer_connections") ?: current.totalPeerConnections,
                queuedIoJobs = dict.intOpt("queued_io_jobs") ?: current.queuedIoJobs,
                readCacheHits = dict.doubleOpt("read_cache_hits") ?: current.readCacheHits,
                lastExternalAddressV4 = dict.str("last_external_address_v4") ?: current.lastExternalAddressV4,
                portOpen = if (newStatus != null) {
                    QBittorrentMaindataStreamParser.inferQbPortOpen(newStatus)
                } else {
                    current.portOpen
                }
            )
        }

        fun parseServerState(dict: JsonObject): ServerTransferState {
            val rawStatus = dict.str("connection_status")
            return ServerTransferState(
                dlInfoSpeed = dict.longVal("dl_info_speed"),
                upInfoSpeed = dict.longVal("up_info_speed"),
                dlInfoData = dict.longVal("dl_info_data"),
                upInfoData = dict.longVal("up_info_data"),
                alltimeDl = dict.longVal("alltime_dl"),
                alltimeUl = dict.longVal("alltime_ul"),
                freeSpaceOnDisk = dict.longVal("free_space_on_disk"),
                dlRateLimit = dict.longVal("dl_rate_limit"),
                upRateLimit = dict.longVal("up_rate_limit"),
                useAltSpeedLimits = dict.boolVal("use_alt_speed_limits"),
                connectionStatus = rawStatus ?: "connected",
                dhtNodes = dict.intVal("dht_nodes"),
                totalPeerConnections = dict.intVal("total_peer_connections"),
                queuedIoJobs = dict.intVal("queued_io_jobs"),
                readCacheHits = dict.doubleVal("read_cache_hits"),
                lastExternalAddressV4 = dict.str("last_external_address_v4") ?: "",
                portOpen = rawStatus?.let { QBittorrentMaindataStreamParser.inferQbPortOpen(it) }
            )
        }

        fun mergeDeltaTorrent(
            existing: TorrentItem?,
            hash: String,
            rawDict: JsonObject,
            serverID: String
        ): TorrentItem {
            if (existing == null) {
                return parseTorrentDict(hash = hash, dict = rawDict, serverID = serverID)
            }
            val rawState = rawDict.str("state")
            val newTracker = rawDict.str("tracker")
            val tagsRaw = rawDict.str("tags")

            return existing.copy(
                name = rawDict.str("name") ?: existing.name,
                size = rawDict.longOpt("size") ?: existing.size,
                totalSize = rawDict.longOpt("total_size") ?: existing.totalSize,
                progress = rawDict.doubleOpt("progress") ?: existing.progress,
                rawState = rawState ?: existing.rawState,
                state = if (rawState != null) TorrentUnifiedState.fromQbState(rawState) else existing.state,
                dlSpeed = rawDict.longOpt("dlspeed") ?: existing.dlSpeed,
                upSpeed = rawDict.longOpt("upspeed") ?: existing.upSpeed,
                eta = rawDict.longOpt("eta") ?: existing.eta,
                ratio = rawDict.doubleOpt("ratio") ?: existing.ratio,
                category = rawDict.str("category") ?: existing.category,
                tags = tagsRaw?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() } ?: existing.tags,
                savePath = rawDict.str("save_path") ?: existing.savePath,
                contentPath = rawDict.str("content_path") ?: existing.contentPath,
                tracker = newTracker ?: existing.tracker,
                trackerDomain = if (newTracker != null) {
                    TorrentItem.extractTrackerDomain(newTracker)
                } else {
                    existing.trackerDomain
                },
                trackersCount = rawDict.intOpt("trackers_count") ?: existing.trackersCount,
                numSeeds = rawDict.intOpt("num_seeds") ?: existing.numSeeds,
                numComplete = rawDict.intOpt("num_complete") ?: existing.numComplete,
                numLeechs = rawDict.intOpt("num_leechs") ?: existing.numLeechs,
                numIncomplete = rawDict.intOpt("num_incomplete") ?: existing.numIncomplete,
                downloaded = rawDict.longOpt("downloaded") ?: existing.downloaded,
                uploaded = rawDict.longOpt("uploaded") ?: existing.uploaded,
                amountLeft = rawDict.longOpt("amount_left") ?: existing.amountLeft,
                addedOn = rawDict.longOpt("added_on") ?: existing.addedOn,
                completionOn = rawDict.longOpt("completion_on") ?: existing.completionOn,
                lastActivity = rawDict.longOpt("last_activity") ?: existing.lastActivity,
                timeActive = rawDict.longOpt("time_active") ?: existing.timeActive,
                seedingTime = rawDict.longOpt("seeding_time") ?: existing.seedingTime,
                availability = rawDict.doubleOpt("availability") ?: existing.availability,
                priority = rawDict.intOpt("priority") ?: existing.priority,
                autoTmm = rawDict.boolOpt("auto_tmm") ?: existing.autoTmm,
                forceStart = rawDict.boolOpt("force_start") ?: existing.forceStart,
                superSeeding = rawDict.boolOpt("super_seeding") ?: existing.superSeeding,
                sequentialDownload = rawDict.boolOpt("seq_dl") ?: existing.sequentialDownload,
                firstLastPiecePrio = rawDict.boolOpt("f_l_piece_prio") ?: existing.firstLastPiecePrio,
                dlLimit = rawDict.longOpt("dl_limit") ?: existing.dlLimit,
                upLimit = rawDict.longOpt("up_limit") ?: existing.upLimit,
                ratioLimit = rawDict.doubleOpt("ratio_limit") ?: existing.ratioLimit,
                seedingTimeLimit = rawDict.longOpt("seeding_time_limit") ?: existing.seedingTimeLimit,
                magnetUri = rawDict.str("magnet_uri") ?: existing.magnetUri,
                comment = rawDict.str("comment") ?: existing.comment,
                hasTrackerWarning = rawDict.boolOpt("has_tracker_warning") ?: existing.hasTrackerWarning,
                hasTrackerError = rawDict.boolOpt("has_tracker_error") ?: existing.hasTrackerError,
                hasOtherAnnounceError = rawDict.boolOpt("has_other_announce_error") ?: existing.hasOtherAnnounceError,
                isPrivate = rawDict.boolOpt("private") ?: existing.isPrivate
            )
        }

        fun parseTorrentDict(
            hash: String,
            dict: JsonObject,
            serverID: String
        ): TorrentItem {
            val rawState = dict.str("state") ?: "unknown"
            val tagsRaw = dict.str("tags") ?: ""
            val parsedTags = QBittorrentMaindataStreamParser.parseTagsString(tagsRaw)
            val trackerUrl = dict.str("tracker") ?: ""
            val size = dict.longVal("size")
            val totalSize = max(dict.longVal("total_size"), size)

            return TorrentItem(
                id = "$serverID::$hash",
                serverID = serverID,
                serverType = ServerType.QBITTORRENT,
                trNumericID = null,
                hash = hash,
                name = dict.str("name") ?: hash,
                size = size,
                totalSize = totalSize,
                progress = dict.doubleVal("progress"),
                state = TorrentUnifiedState.fromQbState(rawState),
                rawState = rawState,
                dlSpeed = dict.longVal("dlspeed"),
                upSpeed = dict.longVal("upspeed"),
                eta = dict.longVal("eta"),
                ratio = dict.doubleVal("ratio"),
                category = dict.str("category") ?: "",
                tags = parsedTags,
                savePath = dict.str("save_path") ?: "",
                contentPath = dict.str("content_path") ?: "",
                tracker = trackerUrl,
                trackersCount = dict.intVal("trackers_count"),
                numSeeds = dict.intVal("num_seeds"),
                numComplete = dict.intVal("num_complete"),
                numLeechs = dict.intVal("num_leechs"),
                numIncomplete = dict.intVal("num_incomplete"),
                downloaded = dict.longVal("downloaded"),
                uploaded = dict.longVal("uploaded"),
                amountLeft = dict.longVal("amount_left"),
                addedOn = dict.longVal("added_on"),
                completionOn = dict.longVal("completion_on"),
                lastActivity = dict.longVal("last_activity"),
                timeActive = dict.longVal("time_active"),
                seedingTime = dict.longVal("seeding_time"),
                availability = dict.doubleVal("availability"),
                priority = dict.intVal("priority"),
                autoTmm = dict.boolVal("auto_tmm"),
                forceStart = dict.boolVal("force_start"),
                superSeeding = dict.boolVal("super_seeding"),
                sequentialDownload = dict.boolVal("seq_dl"),
                firstLastPiecePrio = dict.boolVal("f_l_piece_prio"),
                dlLimit = dict.longVal("dl_limit"),
                upLimit = dict.longVal("up_limit"),
                ratioLimit = dict.doubleVal("ratio_limit", -2.0),
                seedingTimeLimit = dict.longVal("seeding_time_limit"),
                magnetUri = dict.str("magnet_uri") ?: "",
                comment = dict.str("comment") ?: "",
                errorString = "",
                trackerDomain = TorrentItem.extractTrackerDomain(trackerUrl),
                hasTrackerWarning = dict.boolVal("has_tracker_warning"),
                hasTrackerError = dict.boolVal("has_tracker_error"),
                hasOtherAnnounceError = dict.boolVal("has_other_announce_error"),
                isPrivate = dict.boolOpt("private")
            )
        }

        private const val VERSION_PROBE_SYNC_GRACE_MS = 150L
    }

    /**
     * Lazy snapshot-isolated map view backed by an immutable [List] of [TorrentItem].
     * Avoids allocating a full `HashMap` copy on every sync when callers (such as `AppState`)
     * only read `SyncDeltaResult.torrents`, while remaining 100% compatible with tests or
     * consumers reading `SyncDeltaResult.updatedTorrents`.
     */
    private class LazyTorrentHashMapView(
        private val items: List<TorrentItem>
    ) : Map<String, TorrentItem> {
        private val backing: Map<String, TorrentItem> by lazy(LazyThreadSafetyMode.PUBLICATION) {
            HashMap<String, TorrentItem>(items.size * 4 / 3 + 1).apply {
                for (item in items) {
                    put(item.hash, item)
                }
            }
        }

        override val entries: Set<Map.Entry<String, TorrentItem>> get() = backing.entries
        override val keys: Set<String> get() = backing.keys
        override val size: Int get() = items.size
        override val values: Collection<TorrentItem> get() = backing.values
        override fun containsKey(key: String): Boolean = backing.containsKey(key)
        override fun containsValue(value: TorrentItem): Boolean = backing.containsValue(value)
        override fun get(key: String): TorrentItem? = backing[key]
        override fun isEmpty(): Boolean = items.isEmpty()
        override fun equals(other: Any?): Boolean = backing == other
        override fun hashCode(): Int = backing.hashCode()
        override fun toString(): String = backing.toString()
    }
}

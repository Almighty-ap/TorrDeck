package io.github.almightymutsum1.torrdeck.core.network

import io.github.almightymutsum1.torrdeck.core.engine.AppLogger
import io.github.almightymutsum1.torrdeck.core.model.QbLogEntry
import io.github.almightymutsum1.torrdeck.core.model.ServerConfig
import io.github.almightymutsum1.torrdeck.core.model.ServerEndpointRoute
import io.github.almightymutsum1.torrdeck.core.model.ServerPreferences
import io.github.almightymutsum1.torrdeck.core.model.ServerTransferState
import io.github.almightymutsum1.torrdeck.core.model.ServerType
import io.github.almightymutsum1.torrdeck.core.model.TorrDeckJson
import io.github.almightymutsum1.torrdeck.core.model.TorrentCategory
import io.github.almightymutsum1.torrdeck.core.model.TorrentFileEntry
import io.github.almightymutsum1.torrdeck.core.model.TorrentItem
import io.github.almightymutsum1.torrdeck.core.model.TorrentPeer
import io.github.almightymutsum1.torrdeck.core.model.TorrentTracker
import io.github.almightymutsum1.torrdeck.core.model.TorrentUnifiedState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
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
    private val stateLock = Any()
    private val loginMutex = Mutex()
    private val versionDetectMutex = Mutex()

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

    private val cachedTorrents = mutableMapOf<String, TorrentItem>()
    private val cachedCategories = mutableMapOf<String, TorrentCategory>()
    private val cachedTags = mutableSetOf<String>()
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

    private suspend fun performStreamingJsonCall(request: Request, timeoutSeconds: Double): StreamingJsonHttpResult {
        return try {
            httpClient.withTimeoutSeconds(timeoutSeconds).executeCallStreamingJson(request)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: IOException) {
            currentCoroutineContext().ensureActive()
            throw TorrentClientError.NetworkError(e.message ?: e.javaClass.simpleName)
        }
    }

    /**
     * Performs ONLY the `/api/v2/auth/login` handshake.
     * Caller MUST hold [loginMutex]; this function must NEVER call back into
     * [sendAuthorizedOnCandidate] or re-acquire [loginMutex] to avoid non-reentrant deadlock.
     */
    private suspend fun loginLocked(candidate: EndpointCandidate): String {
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
        sidCookie = extractedSid
        authenticatedRoute = candidate.route
        versionDetected = false
        router.markSuccess(candidate.route)
        return extractedSid
    }

    /**
     * Acquires a valid SID under [loginMutex], releases it, and coordinates one-time
     * version detection under a separate [versionDetectMutex] so concurrent requests
     * observe consistent version/capabilities while never nesting [loginMutex].
     */
    private suspend fun ensureAuthenticated(
        candidate: EndpointCandidate,
        forceReloginIfMatchingSid: String? = null
    ): String {
        var didLogin = false
        val resolvedSid = loginMutex.withLock {
            val current = sidCookie
            val needsLogin = if (forceReloginIfMatchingSid != null) {
                current == null || current == forceReloginIfMatchingSid
            } else {
                current == null || authenticatedRoute != candidate.route
            }
            if (needsLogin) {
                didLogin = true
                loginLocked(candidate)
            } else {
                current ?: ""
            }
        }
        if (didLogin || !versionDetected) {
            versionDetectMutex.withLock {
                if (!versionDetected) {
                    try {
                        detectVersion(candidate, resolvedSid)
                        versionDetected = true
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (_: Throwable) {
                        // Version detection failure after successful login is non-fatal
                        versionDetected = true
                    }
                }
            }
        }
        return resolvedSid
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
        return performCall(reqBuilder.build(), candidate.timeout)
    }

    private suspend fun detectVersion(candidate: EndpointCandidate, sid: String): String {
        val verResult = executeAuthorizedRaw(
            candidate = candidate,
            sid = sid,
            path = "/api/v2/app/version",
            method = "GET",
            body = null
        )
        if (verResult.code !in 200..299) {
            throw TorrentClientError.ServerError(verResult.code, verResult.bodyBytes.toString(Charsets.UTF_8))
        }
        val ver = verResult.bodyBytes.toString(Charsets.UTF_8).trim()
        cachedVersion = ver
        val cleaned = ver.lowercase().replace("v", "")
        val major = cleaned.split('.').firstOrNull()?.toIntOrNull()
        if (major != null) {
            usesV5PauseResume = major >= 5
        }
        cachedWebApiVersion = try {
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
        supportsIncludeTrackers = supportsIncludeTrackers(
            appVersion = cachedVersion,
            webApiVersion = cachedWebApiVersion
        )
        return ver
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
                sidCookie = null
                authenticatedRoute = null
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

    private suspend fun sendAuthorizedStreamingJson(
        path: String,
        method: String = "GET",
        body: RequestBody? = null,
        retryOnAuthFailure: Boolean = true,
        forceReprobe: Boolean = false,
        allowFallback: Boolean = true
    ): JsonElement? {
        val candidate = router.currentCandidate(
            isCellularOnly = networkPath.isCellularOnly,
            pathGeneration = networkPath.pathGeneration,
            forceReprobe = forceReprobe
        )

        return try {
            val json = sendAuthorizedStreamingJsonOnCandidate(
                candidate = candidate,
                path = path,
                method = method,
                body = body,
                retryOnAuthFailure = retryOnAuthFailure
            )
            router.markSuccess(candidate.route)
            json
        } catch (ce: CancellationException) {
            throw ce
        } catch (error: Throwable) {
            if (allowFallback &&
                candidate.route == ServerEndpointRoute.LOCAL &&
                EndpointRouter.isFallbackEligible(error) &&
                router.recordLocalFailure()
            ) {
                sidCookie = null
                authenticatedRoute = null
                AppLogger.shared.info("Route[${server.name}]", "内网地址不可达，已自动回退至公网/主地址")
                sendAuthorizedStreamingJson(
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

    private suspend fun sendAuthorizedStreamingJsonOnCandidate(
        candidate: EndpointCandidate,
        path: String,
        method: String,
        body: RequestBody?,
        retryOnAuthFailure: Boolean
    ): JsonElement? {
        val currentSid = ensureAuthenticated(candidate)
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

        val result = performStreamingJsonCall(reqBuilder.build(), candidate.timeout)
        if (result.code == 403) {
            if (retryOnAuthFailure) {
                ensureAuthenticated(candidate, forceReloginIfMatchingSid = currentSid)
                return sendAuthorizedStreamingJsonOnCandidate(
                    candidate = candidate,
                    path = path,
                    method = method,
                    body = body,
                    retryOnAuthFailure = false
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
        return result.json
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

    override suspend fun testConnection(): String {
        rid = 0
        sidCookie = null
        authenticatedRoute = null
        cachedVersion = ""
        cachedWebApiVersion = ""
        versionDetected = false
        supportsIncludeTrackers = false
        val candidate = router.currentCandidate(
            isCellularOnly = networkPath.isCellularOnly,
            pathGeneration = networkPath.pathGeneration,
            forceReprobe = true
        )
        return try {
            val sid = ensureAuthenticated(candidate)
            if (cachedVersion.isEmpty()) {
                detectVersion(candidate, sid)
            } else {
                cachedVersion
            }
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
                val sid = ensureAuthenticated(fallback)
                if (cachedVersion.isEmpty()) {
                    detectVersion(fallback, sid)
                } else {
                    cachedVersion
                }
            } else {
                throw error
            }
        }
    }

    override suspend fun syncMaindata(reset: Boolean): SyncDeltaResult {
        if (reset) {
            synchronized(stateLock) {
                rid = 0
                cachedTorrents.clear()
                cachedCategories.clear()
                cachedTags.clear()
                cachedTransferState = ServerTransferState()
            }
        }
        val currentRid = rid
        val root = (sendAuthorizedStreamingJson(
            path = "/api/v2/sync/maindata?rid=$currentRid",
            method = "GET",
            forceReprobe = reset
        ) as? JsonObject) ?: throw TorrentClientError.InvalidResponse("maindata JSON 解析失败")

        return synchronized(stateLock) {
            val nextRid = root.intOpt("rid") ?: rid
            rid = nextRid
            val fullUpdate = root.boolOpt("full_update") ?: (nextRid == 1)

            if (fullUpdate) {
                cachedTorrents.clear()
                cachedCategories.clear()
                cachedTags.clear()
            }

            root.obj("torrents")?.forEach { (hash, elem) ->
                val dict = elem as? JsonObject ?: return@forEach
                val existing = cachedTorrents[hash]
                cachedTorrents[hash] = if (fullUpdate || existing == null) {
                    parseTorrentDict(hash = hash, dict = dict, serverID = server.id)
                } else {
                    mergeDeltaTorrent(existing = existing, hash = hash, rawDict = dict, serverID = server.id)
                }
            }

            val removedHashes = root.strList("torrents_removed")
            for (h in removedHashes) {
                cachedTorrents.remove(h)
            }

            root.obj("categories")?.forEach { (name, elem) ->
                val cdict = elem as? JsonObject ?: return@forEach
                cachedCategories[name] = TorrentCategory(
                    name = name,
                    savePath = cdict.str("savePath") ?: ""
                )
            }
            val categoriesRemoved = root.strList("categories_removed")
            for (c in categoriesRemoved) {
                cachedCategories.remove(c)
            }

            val newTags = root.strList("tags")
            cachedTags.addAll(newTags)
            val tagsRemoved = root.strList("tags_removed")
            cachedTags.removeAll(tagsRemoved.toSet())

            root.obj("server_state")?.let { stateDict ->
                cachedTransferState = mergeServerState(cachedTransferState, stateDict)
            }

            val snapshotTorrents = cachedTorrents.values.toList()
            val snapshotMap = cachedTorrents.toMap()
            val snapshotCategories = cachedCategories.values.sortedBy { it.name }
            val snapshotTags = cachedTags.sorted()

            SyncDeltaResult(
                fullUpdate = fullUpdate,
                rid = nextRid,
                version = cachedVersion,
                torrents = snapshotTorrents,
                removedHashes = removedHashes,
                updatedTorrents = snapshotMap,
                categories = snapshotCategories,
                categoriesRemoved = categoriesRemoved,
                tags = snapshotTags,
                tagsRemoved = tagsRemoved,
                transferState = cachedTransferState,
                activeRoute = router.activeRoute
            )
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
    }

    private fun hashesString(torrents: List<TorrentItem>): String =
        torrents.joinToString("|") { it.hash }

    override suspend fun startTorrents(torrents: List<TorrentItem>) {
        if (torrents.isEmpty()) return
        val params = listOf("hashes" to hashesString(torrents))
        if (usesV5PauseResume) {
            postWithFallback("/api/v2/torrents/start", "/api/v2/torrents/resume", params)
        } else {
            postWithFallback("/api/v2/torrents/resume", "/api/v2/torrents/start", params)
        }
    }

    override suspend fun pauseTorrents(torrents: List<TorrentItem>) {
        if (torrents.isEmpty()) return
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
        if (sidCookie == null) {
            try {
                ensureSessionInitialized()
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
            }
        }
        return supportsIncludeTrackers
    }

    private suspend fun ensureSessionInitialized() {
        if (sidCookie != null) return
        val candidate = router.currentCandidate(
            isCellularOnly = networkPath.isCellularOnly,
            pathGeneration = networkPath.pathGeneration,
            forceReprobe = false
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

    private data class TrackersInfoChunkResult(
        val byHash: Map<String, List<TorrentTracker>>,
        val sawTrackersField: Boolean,
        val count: Int
    )

    private suspend fun fetchTrackersInfoChunk(path: String): TrackersInfoChunkResult {
        val arr = (sendAuthorizedStreamingJson(path = path, method = "GET") as? JsonArray)
            ?: throw TorrentClientError.InvalidResponse("torrents/info JSON 解析失败")

        val byHash = HashMap<String, List<TorrentTracker>>(arr.size)
        var sawTrackersField = false
        for (elem in arr) {
            val item = elem as? JsonObject ?: continue
            val hash = item.str("hash") ?: continue
            if (hash.isEmpty()) continue
            val rawTrackers = item["trackers"] as? JsonArray
            if (rawTrackers != null) {
                sawTrackersField = true
                byHash[hash] = parseTrackersArray(rawTrackers)
            }
        }
        return TrackersInfoChunkResult(byHash = byHash, sawTrackersField = sawTrackersField, count = arr.size)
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

        if (sidCookie == null) {
            ensureSessionInitialized()
        }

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

    override suspend fun fetchPreferences(): ServerPreferences {
        val data = sendAuthorized(path = "/api/v2/app/preferences", method = "GET")
        val dict = try {
            TorrDeckJson.compact.parseToJsonElement(data.toString(Charsets.UTF_8)) as? JsonObject
        } catch (_: Throwable) {
            null
        } ?: throw TorrentClientError.InvalidResponse("无法解析服务器偏好设置")

        return ServerPreferences(
            dlLimit = dict.longVal("dl_limit"),
            upLimit = dict.longVal("up_limit"),
            altDlLimit = dict.longVal("alt_dl_limit"),
            altUpLimit = dict.longVal("alt_up_limit"),
            altSpeedEnabled = false,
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
            maxSeedingTime = dict.intVal("max_seeding_time", -1)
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

        fun mergeServerState(current: ServerTransferState, dict: JsonObject): ServerTransferState =
            current.copy(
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
                connectionStatus = dict.str("connection_status") ?: current.connectionStatus
            )

        fun parseServerState(dict: JsonObject): ServerTransferState =
            ServerTransferState(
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
                connectionStatus = dict.str("connection_status") ?: "connected"
            )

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
                magnetUri = rawDict.str("magnet_uri") ?: existing.magnetUri
            )
        }

        fun parseTorrentDict(
            hash: String,
            dict: JsonObject,
            serverID: String
        ): TorrentItem {
            val rawState = dict.str("state") ?: "unknown"
            val tagsRaw = dict.str("tags") ?: ""
            val parsedTags = tagsRaw.split(',').map { it.trim() }.filter { it.isNotEmpty() }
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
                trackerDomain = TorrentItem.extractTrackerDomain(trackerUrl)
            )
        }
    }
}

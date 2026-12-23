package io.github.almightymutsum1.torrdeck.core.network

import io.github.almightymutsum1.torrdeck.core.engine.AppLogger
import io.github.almightymutsum1.torrdeck.core.model.QbLogEntry
import io.github.almightymutsum1.torrdeck.core.model.ServerConfig
import io.github.almightymutsum1.torrdeck.core.model.ServerEndpointRoute
import io.github.almightymutsum1.torrdeck.core.model.ServerPreferences
import io.github.almightymutsum1.torrdeck.core.model.ServerTransferState
import io.github.almightymutsum1.torrdeck.core.model.ServerType
import io.github.almightymutsum1.torrdeck.core.model.TorrDeckJson
import io.github.almightymutsum1.torrdeck.core.model.TorrentFileEntry
import io.github.almightymutsum1.torrdeck.core.model.TorrentItem
import io.github.almightymutsum1.torrdeck.core.model.TorrentPeer
import io.github.almightymutsum1.torrdeck.core.model.TorrentTracker
import io.github.almightymutsum1.torrdeck.core.model.TorrentUnifiedState
import io.github.almightymutsum1.torrdeck.core.model.newUuidString
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.Credentials
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.time.Instant
import java.util.Base64
import kotlin.math.max

class TransmissionClient(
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

    @Volatile
    private var sessionId: String? = null

    @Volatile
    private var authenticatedRoute: ServerEndpointRoute? = null

    @Volatile
    private var cachedVersion: String = ""

    private val stateLock = Any()
    private val cachedTorrentsByHash = LinkedHashMap<String, TorrentItem>()
    private val numericIdToHash = HashMap<Int, String>()

    @Volatile
    private var hasFullSync: Boolean = false

    @Volatile
    private var syncRid: Int = 0

    private fun rpcEndpoint(baseURL: String): HttpUrl {
        val full = if (baseURL.endsWith("/transmission/rpc")) baseURL else "$baseURL/transmission/rpc"
        return full.toHttpUrlOrNull() ?: throw TorrentClientError.InvalidURL()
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

    private suspend fun rpcCall(
        method: String,
        arguments: JsonObject? = null,
        retriesLeft: Int = 2,
        forceReprobe: Boolean = false,
        allowFallback: Boolean = true
    ): JsonObject {
        val candidate = router.currentCandidate(
            isCellularOnly = networkPath.isCellularOnly,
            pathGeneration = networkPath.pathGeneration,
            forceReprobe = forceReprobe
        )
        if (authenticatedRoute != candidate.route) {
            sessionId = null
        }

        return try {
            val result = rpcCallOnCandidate(
                candidate = candidate,
                method = method,
                arguments = arguments,
                retriesLeft = retriesLeft
            )
            authenticatedRoute = candidate.route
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
                sessionId = null
                authenticatedRoute = null
                synchronized(stateLock) {
                    hasFullSync = false
                }
                AppLogger.shared.info("Route[${server.name}]", "内网地址不可达，已自动回退至公网/主地址")
                rpcCall(
                    method = method,
                    arguments = arguments,
                    retriesLeft = retriesLeft,
                    forceReprobe = false,
                    allowFallback = false
                )
            } else {
                throw error
            }
        }
    }

    private suspend fun rpcCallOnCandidate(
        candidate: EndpointCandidate,
        method: String,
        arguments: JsonObject?,
        retriesLeft: Int
    ): JsonObject {
        val url = rpcEndpoint(candidate.baseURL)
        val payload = buildJsonObject {
            put("method", method)
            if (arguments != null) {
                put("arguments", arguments)
            }
        }
        val bodyBytes = TorrDeckJson.compact.encodeToString(JsonObject.serializer(), payload)
            .toByteArray(Charsets.UTF_8)

        val reqBuilder = Request.Builder()
            .url(url)
            .post(bodyBytes.toRequestBody(JSON_MEDIA_TYPE))
            .header("Content-Type", "application/json")

        ServerRequestHeaderInjector.applyHeaders(
            server = server,
            route = candidate.route,
            builder = reqBuilder
        )
        val currentSid = sessionId
        if (!currentSid.isNullOrEmpty()) {
            reqBuilder.header("X-Transmission-Session-Id", currentSid)
        }
        if (!ServerRequestHeaderInjector.hasCustomAuthorization(server, candidate.route) &&
            (server.username.isNotEmpty() || server.password.isNotEmpty())
        ) {
            reqBuilder.header("Authorization", Credentials.basic(server.username, server.password, Charsets.UTF_8))
        }

        val result = performStreamingJsonCall(reqBuilder.build(), candidate.timeout)
        if (result.code == 409) {
            val nextSid = result.transmissionSessionId
            if (!nextSid.isNullOrEmpty() && retriesLeft > 0) {
                sessionId = nextSid
                authenticatedRoute = candidate.route
                return rpcCallOnCandidate(
                    candidate = candidate,
                    method = method,
                    arguments = arguments,
                    retriesLeft = retriesLeft - 1
                )
            }
            throw TorrentClientError.ServerError(409, "无法获取 X-Transmission-Session-Id")
        }

        if (result.code == 401 || result.code == 403) {
            throw TorrentClientError.AuthenticationFailed("Transmission 账号密码错误 (HTTP ${result.code})")
        }

        if (result.code !in 200..299) {
            throw TorrentClientError.ServerError(result.code, result.errorBody)
        }

        val root = (result.json as? JsonObject)
            ?: throw TorrentClientError.InvalidResponse("Transmission JSON 解析失败")

        val resultStr = root.str("result") ?: ""
        if (resultStr != "success") {
            throw TorrentClientError.ServerError(400, resultStr.ifEmpty { "RPC 调用失败" })
        }
        return root.obj("arguments") ?: buildJsonObject {}
    }

    private fun numericIds(torrents: List<TorrentItem>): JsonArray =
        buildJsonArray {
            for (t in torrents) {
                val numId = t.trNumericID
                if (numId != null) {
                    add(JsonPrimitive(numId))
                } else {
                    add(JsonPrimitive(t.hash))
                }
            }
        }

    override suspend fun testConnection(): String {
        val args = rpcCall(method = "session-get", forceReprobe = true)
        val ver = args.str("version") ?: ""
        cachedVersion = ver
        return ver
    }

    override suspend fun syncMaindata(reset: Boolean): SyncDeltaResult {
        val doFullSync = synchronized(stateLock) {
            if (reset || !hasFullSync) {
                cachedTorrentsByHash.clear()
                numericIdToHash.clear()
                hasFullSync = false
                true
            } else {
                false
            }
        }

        val sessionArgs = rpcCall(method = "session-get", forceReprobe = reset)
        val statsArgs = rpcCall(method = "session-stats")
        val torrentArgs = rpcCall(
            method = "torrent-get",
            arguments = buildJsonObject {
                if (!doFullSync) {
                    put("ids", "recently-active")
                }
                put("fields", buildJsonArray {
                    for (field in TORRENT_FIELDS) add(JsonPrimitive(field))
                })
            }
        )

        val ver = sessionArgs.str("version")
        if (!ver.isNullOrEmpty()) {
            cachedVersion = ver
        }

        var freeSpace = sessionArgs.longVal("download-dir-free-space")
        val dlDir = sessionArgs.str("download-dir")
        if (freeSpace == 0L && !dlDir.isNullOrEmpty()) {
            try {
                val fsArgs = rpcCall(
                    method = "free-space",
                    arguments = buildJsonObject { put("path", dlDir) }
                )
                freeSpace = fsArgs.longVal("size-bytes")
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                // Optional free-space fallback
            }
        }

        val dlSpeed = statsArgs.longVal("downloadSpeed")
        val upSpeed = statsArgs.longVal("uploadSpeed")
        val curStats = statsArgs.obj("current-stats")
        val cumStats = statsArgs.obj("cumulative-stats")

        val dlLimitEnabled = sessionArgs.boolVal("speed-limit-down-enabled")
        val upLimitEnabled = sessionArgs.boolVal("speed-limit-up-enabled")

        val transfer = ServerTransferState(
            dlInfoSpeed = dlSpeed,
            upInfoSpeed = upSpeed,
            dlInfoData = curStats?.longVal("downloadedBytes") ?: 0L,
            upInfoData = curStats?.longVal("uploadedBytes") ?: 0L,
            alltimeDl = cumStats?.longVal("downloadedBytes") ?: 0L,
            alltimeUl = cumStats?.longVal("uploadedBytes") ?: 0L,
            freeSpaceOnDisk = freeSpace,
            dlRateLimit = if (dlLimitEnabled) sessionArgs.longVal("speed-limit-down") * 1024L else 0L,
            upRateLimit = if (upLimitEnabled) sessionArgs.longVal("speed-limit-up") * 1024L else 0L,
            useAltSpeedLimits = sessionArgs.boolVal("alt-speed-enabled"),
            connectionStatus = "connected"
        )

        val rawList = torrentArgs.arr("torrents")
        val parsedBatch = rawList?.mapNotNull { elem ->
            val obj = elem as? JsonObject ?: return@mapNotNull null
            parseTrTorrent(obj, serverID = server.id)
        } ?: emptyList()

        val removedNumericIds = torrentArgs.arr("removed")?.mapNotNull { elem ->
            val p = elem as? JsonPrimitive ?: return@mapNotNull null
            p.content.toIntOrNull()
        } ?: emptyList()

        return synchronized(stateLock) {
            if (doFullSync) {
                cachedTorrentsByHash.clear()
                numericIdToHash.clear()
            }

            val removedHashes = mutableListOf<String>()
            for (removedId in removedNumericIds) {
                val removedHash = numericIdToHash.remove(removedId)
                if (removedHash != null) {
                    cachedTorrentsByHash.remove(removedHash)
                    removedHashes.add(removedHash)
                }
            }

            val updatedMap = LinkedHashMap<String, TorrentItem>(parsedBatch.size)
            for (t in parsedBatch) {
                cachedTorrentsByHash[t.hash] = t
                t.trNumericID?.let { numericIdToHash[it] = t.hash }
                updatedMap[t.hash] = t
            }

            hasFullSync = true
            syncRid += 1

            val allItems = cachedTorrentsByHash.values.toList()
            val allTagsSet = mutableSetOf<String>()
            for (t in allItems) {
                allTagsSet.addAll(t.tags)
            }

            SyncDeltaResult(
                fullUpdate = doFullSync,
                rid = syncRid,
                version = cachedVersion,
                torrents = allItems,
                removedHashes = removedHashes,
                updatedTorrents = updatedMap,
                categories = emptyList(),
                categoriesRemoved = emptyList(),
                tags = allTagsSet.sorted(),
                tagsRemoved = emptyList(),
                transferState = transfer,
                activeRoute = router.activeRoute
            )
        }
    }

    override suspend fun addTorrents(request: AddTorrentRequest) {
        val lines = request.urlsText
            .lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toList()

        for (line in lines) {
            val args = buildJsonObject {
                put("filename", line)
                put("paused", request.startPaused)
                if (request.savePath.isNotEmpty()) put("download-dir", request.savePath)
                if (request.tags.isNotEmpty()) {
                    put("labels", buildJsonArray { request.tags.forEach { add(JsonPrimitive(it)) } })
                }
            }
            rpcCall(method = "torrent-add", arguments = args)
        }

        val encoder = Base64.getEncoder()
        for (file in request.torrentFiles) {
            val args = buildJsonObject {
                put("metainfo", encoder.encodeToString(file.data))
                put("paused", request.startPaused)
                if (request.savePath.isNotEmpty()) put("download-dir", request.savePath)
                if (request.tags.isNotEmpty()) {
                    put("labels", buildJsonArray { request.tags.forEach { add(JsonPrimitive(it)) } })
                }
            }
            rpcCall(method = "torrent-add", arguments = args)
        }
    }

    override suspend fun startTorrents(torrents: List<TorrentItem>) {
        if (torrents.isEmpty()) return
        rpcCall("torrent-start", buildJsonObject { put("ids", numericIds(torrents)) })
    }

    override suspend fun pauseTorrents(torrents: List<TorrentItem>) {
        if (torrents.isEmpty()) return
        rpcCall("torrent-stop", buildJsonObject { put("ids", numericIds(torrents)) })
    }

    override suspend fun recheckTorrents(torrents: List<TorrentItem>) {
        if (torrents.isEmpty()) return
        rpcCall("torrent-verify", buildJsonObject { put("ids", numericIds(torrents)) })
    }

    override suspend fun reannounceTorrents(torrents: List<TorrentItem>) {
        if (torrents.isEmpty()) return
        for (chunk in torrents.chunked(200)) {
            rpcCall("torrent-reannounce", buildJsonObject { put("ids", numericIds(chunk)) })
        }
    }

    override suspend fun deleteTorrents(torrents: List<TorrentItem>, deleteFiles: Boolean) {
        if (torrents.isEmpty()) return
        for (chunk in torrents.chunked(200)) {
            rpcCall(
                "torrent-remove",
                buildJsonObject {
                    put("ids", numericIds(chunk))
                    put("delete-local-data", deleteFiles)
                }
            )
        }
    }

    override suspend fun renameTorrent(torrent: TorrentItem, newName: String) {
        rpcCall(
            "torrent-rename-path",
            buildJsonObject {
                put("ids", numericIds(listOf(torrent)))
                put("path", torrent.name)
                put("name", newName)
            }
        )
    }

    override suspend fun setLocation(torrents: List<TorrentItem>, location: String, moveFiles: Boolean) {
        if (torrents.isEmpty()) return
        rpcCall(
            "torrent-set-location",
            buildJsonObject {
                put("ids", numericIds(torrents))
                put("location", location)
                put("move", moveFiles)
            }
        )
    }

    override suspend fun setCategory(torrents: List<TorrentItem>, category: String) {
        throw TorrentClientError.Unsupported("Transmission 不支持分类，请使用标签 (Labels)")
    }

    override suspend fun createCategory(name: String, savePath: String) {
        throw TorrentClientError.Unsupported("Transmission 不支持分类")
    }

    override suspend fun editCategory(name: String, savePath: String) {
        throw TorrentClientError.Unsupported("Transmission 不支持分类")
    }

    override suspend fun removeCategories(names: List<String>) {
        throw TorrentClientError.Unsupported("Transmission 不支持分类")
    }

    override suspend fun addTags(torrents: List<TorrentItem>, tags: List<String>) {
        for (t in torrents) {
            val merged = (t.tags + tags).toSet().sorted()
            rpcCall(
                "torrent-set",
                buildJsonObject {
                    put("ids", numericIds(listOf(t)))
                    put("labels", buildJsonArray { merged.forEach { add(JsonPrimitive(it)) } })
                }
            )
        }
    }

    override suspend fun removeTags(torrents: List<TorrentItem>, tags: List<String>) {
        val removeSet = tags.toSet()
        for (t in torrents) {
            val remaining = t.tags.filter { it !in removeSet }
            rpcCall(
                "torrent-set",
                buildJsonObject {
                    put("ids", numericIds(listOf(t)))
                    put("labels", buildJsonArray { remaining.forEach { add(JsonPrimitive(it)) } })
                }
            )
        }
    }

    override suspend fun createTags(tags: List<String>) {}

    override suspend fun deleteTags(tags: List<String>) {}

    override suspend fun setDownloadLimit(torrents: List<TorrentItem>, bytesPerSec: Long) {
        val kbps = max(0L, bytesPerSec / 1024L)
        rpcCall(
            "torrent-set",
            buildJsonObject {
                put("ids", numericIds(torrents))
                put("downloadLimit", kbps)
                put("downloadLimited", kbps > 0L)
            }
        )
    }

    override suspend fun setUploadLimit(torrents: List<TorrentItem>, bytesPerSec: Long) {
        val kbps = max(0L, bytesPerSec / 1024L)
        rpcCall(
            "torrent-set",
            buildJsonObject {
                put("ids", numericIds(torrents))
                put("uploadLimit", kbps)
                put("uploadLimited", kbps > 0L)
            }
        )
    }

    override suspend fun setShareLimits(
        torrents: List<TorrentItem>,
        ratioLimit: Double,
        seedingTimeMinutes: Long
    ) {
        val args = buildJsonObject {
            put("ids", numericIds(torrents))
            if (ratioLimit >= 0.0) {
                put("seedRatioLimit", ratioLimit)
                put("seedRatioMode", 1)
            } else {
                put("seedRatioMode", if (ratioLimit == -1.0) 2 else 0)
            }
            if (seedingTimeMinutes >= 0L) {
                put("seedIdleLimit", seedingTimeMinutes)
                put("seedIdleMode", 1)
            } else {
                put("seedIdleMode", if (seedingTimeMinutes == -1L) 2 else 0)
            }
        }
        rpcCall("torrent-set", args)
    }

    override suspend fun setAutoManagement(torrents: List<TorrentItem>, enabled: Boolean) {
        throw TorrentClientError.Unsupported("Transmission 不支持自动种子管理")
    }

    override suspend fun setForceStart(torrents: List<TorrentItem>, enabled: Boolean) {
        if (enabled) {
            rpcCall("torrent-start-now", buildJsonObject { put("ids", numericIds(torrents)) })
        } else {
            rpcCall("torrent-stop", buildJsonObject { put("ids", numericIds(torrents)) })
        }
    }

    override suspend fun setSuperSeeding(torrents: List<TorrentItem>, enabled: Boolean) {
        throw TorrentClientError.Unsupported("Transmission 不支持超级做种")
    }

    override suspend fun toggleSequentialDownload(torrents: List<TorrentItem>) {
        for (t in torrents) {
            rpcCall(
                "torrent-set",
                buildJsonObject {
                    put("ids", numericIds(listOf(t)))
                    put("sequentialDownload", !t.sequentialDownload)
                }
            )
        }
    }

    override suspend fun toggleFirstLastPiecePrio(torrents: List<TorrentItem>) {
        throw TorrentClientError.Unsupported("Transmission 不支持首尾块优先切换")
    }

    override suspend fun adjustQueue(torrents: List<TorrentItem>, action: QueueAction) {
        val method = when (action) {
            QueueAction.TOP -> "queue-move-top"
            QueueAction.UP -> "queue-move-up"
            QueueAction.DOWN -> "queue-move-down"
            QueueAction.BOTTOM -> "queue-move-bottom"
        }
        rpcCall(method, buildJsonObject { put("ids", numericIds(torrents)) })
    }

    override suspend fun fetchTrackers(torrent: TorrentItem): List<TorrentTracker> {
        val args = rpcCall(
            "torrent-get",
            buildJsonObject {
                put("ids", numericIds(listOf(torrent)))
                put("fields", buildJsonArray {
                    listOf("id", "hashString", "name", "trackers", "trackerStats", "totalSize", "status", "percentDone")
                        .forEach { add(JsonPrimitive(it)) }
                })
            }
        )
        val first = args.arr("torrents")?.firstOrNull() as? JsonObject ?: return emptyList()
        return parseTrTorrent(first, serverID = server.id).inlineTrackers
    }

    override suspend fun supportsBatchTrackers(): Boolean = true

    override suspend fun fetchTrackersBatch(
        torrents: List<TorrentItem>,
        maxConcurrency: Int,
        onProgress: ((completed: Int, total: Int) -> Unit)?
    ): Map<String, List<TorrentTracker>> {
        val total = torrents.size
        if (total == 0) return emptyMap()

        val results = LinkedHashMap<String, List<TorrentTracker>>(total)
        var completed = 0

        for (chunk in torrents.chunked(400)) {
            currentCoroutineContext().ensureActive()
            val args = rpcCall(
                "torrent-get",
                buildJsonObject {
                    put("ids", numericIds(chunk))
                    put("fields", buildJsonArray {
                        listOf("id", "hashString", "trackers", "trackerStats")
                            .forEach { add(JsonPrimitive(it)) }
                    })
                }
            )
            args.arr("torrents")?.forEach { elem ->
                val obj = elem as? JsonObject ?: return@forEach
                val parsed = parseTrTrackersOnly(obj)
                if (parsed != null) {
                    results[parsed.first] = parsed.second
                }
            }
            completed += chunk.size
            onProgress?.invoke(completed, total)
        }
        return results
    }

    override suspend fun addTrackers(torrent: TorrentItem, urls: List<String>) {
        if (urls.isEmpty()) return
        rpcCall(
            "torrent-set",
            buildJsonObject {
                put("ids", numericIds(listOf(torrent)))
                put("trackerAdd", buildJsonArray { urls.forEach { add(JsonPrimitive(it)) } })
            }
        )
    }

    override suspend fun editTracker(
        torrent: TorrentItem,
        origUrl: String,
        newUrl: String,
        trackerId: Int?
    ) {
        val resolvedId = trackerId ?: run {
            val trackers = fetchTrackers(torrent)
            trackers.firstOrNull { it.url == origUrl }?.trId
                ?: throw TorrentClientError.InvalidResponse("未找到对应 Tracker")
        }
        rpcCall(
            "torrent-set",
            buildJsonObject {
                put("ids", numericIds(listOf(torrent)))
                put("trackerReplace", buildJsonArray {
                    add(JsonPrimitive(resolvedId))
                    add(JsonPrimitive(newUrl))
                })
            }
        )
    }

    override suspend fun removeTrackers(
        torrent: TorrentItem,
        urls: List<String>,
        trackerIds: List<Int>
    ) {
        val idsToRemove = if (trackerIds.isEmpty() && urls.isNotEmpty()) {
            val urlSet = urls.toSet()
            fetchTrackers(torrent).filter { it.url in urlSet }.mapNotNull { it.trId }
        } else {
            trackerIds
        }
        if (idsToRemove.isEmpty()) return
        rpcCall(
            "torrent-set",
            buildJsonObject {
                put("ids", numericIds(listOf(torrent)))
                put("trackerRemove", buildJsonArray { idsToRemove.forEach { add(JsonPrimitive(it)) } })
            }
        )
    }

    override suspend fun fetchPeers(torrent: TorrentItem): List<TorrentPeer> {
        val args = rpcCall(
            "torrent-get",
            buildJsonObject {
                put("ids", numericIds(listOf(torrent)))
                put("fields", buildJsonArray {
                    listOf("id", "hashString", "name", "peers", "totalSize", "status", "percentDone")
                        .forEach { add(JsonPrimitive(it)) }
                })
            }
        )
        val first = args.arr("torrents")?.firstOrNull() as? JsonObject ?: return emptyList()
        return parseTrTorrent(first, serverID = server.id).inlinePeers
    }

    override suspend fun banPeer(ipPort: String) {
        throw TorrentClientError.Unsupported("Transmission RPC 不支持单 IP 动态封禁")
    }

    override suspend fun fetchFiles(torrent: TorrentItem): List<TorrentFileEntry> {
        val args = rpcCall(
            "torrent-get",
            buildJsonObject {
                put("ids", numericIds(listOf(torrent)))
                put("fields", buildJsonArray {
                    listOf("id", "hashString", "name", "files", "fileStats", "totalSize", "status", "percentDone")
                        .forEach { add(JsonPrimitive(it)) }
                })
            }
        )
        val first = args.arr("torrents")?.firstOrNull() as? JsonObject ?: return emptyList()
        return parseTrTorrent(first, serverID = server.id).inlineFiles
    }

    override suspend fun setFilesPriority(
        torrent: TorrentItem,
        fileIndices: List<Int>,
        priority: Int
    ) {
        if (fileIndices.isEmpty()) return
        val indicesArray = buildJsonArray { fileIndices.forEach { add(JsonPrimitive(it)) } }
        val args = buildJsonObject {
            put("ids", numericIds(listOf(torrent)))
            if (priority == 0) {
                put("files-unwanted", indicesArray)
            } else {
                put("files-wanted", indicesArray)
                if (priority >= 6) {
                    put("priority-high", indicesArray)
                } else {
                    put("priority-normal", indicesArray)
                }
            }
        }
        rpcCall("torrent-set", args)
    }

    override suspend fun exportTorrent(torrent: TorrentItem): ByteArray {
        throw TorrentClientError.Unsupported("Transmission RPC 不支持导出 .torrent 原文件，可复制磁力链接")
    }

    override suspend fun toggleAltSpeedLimits() {
        val cur = rpcCall("session-get")
        val enabled = cur.boolVal("alt-speed-enabled")
        rpcCall("session-set", buildJsonObject { put("alt-speed-enabled", !enabled) })
    }

    override suspend fun setGlobalSpeedLimits(downloadLimit: Long, uploadLimit: Long) {
        val dlEnabled = downloadLimit > 0L
        val upEnabled = uploadLimit > 0L
        val dlKbps = if (dlEnabled) max(1L, downloadLimit / 1024L) else 0L
        val upKbps = if (upEnabled) max(1L, uploadLimit / 1024L) else 0L
        rpcCall(
            "session-set",
            buildJsonObject {
                put("speed-limit-down-enabled", dlEnabled)
                put("speed-limit-down", dlKbps)
                put("speed-limit-up-enabled", upEnabled)
                put("speed-limit-up", upKbps)
            }
        )
    }

    override suspend fun testPortConnectivity(): Boolean {
        val args = rpcCall("port-test")
        return args.boolOpt("port-is-open") ?: args.boolVal("port_is_open")
    }

    override suspend fun fetchPreferences(): ServerPreferences {
        val d = rpcCall("session-get")
        val dlEnabled = d.boolVal("speed-limit-down-enabled")
        val upEnabled = d.boolVal("speed-limit-up-enabled")
        val dlKb = d.longVal("speed-limit-down")
        val upKb = d.longVal("speed-limit-up")
        val altDlKb = d.longVal("alt-speed-down")
        val altUpKb = d.longVal("alt-speed-up")
        val beginMinutes = d.intVal("alt-speed-time-begin", 480).coerceIn(0, 1439)
        val endMinutes = d.intVal("alt-speed-time-end", 1200).coerceIn(0, 1439)

        return ServerPreferences(
            dlLimit = if (dlEnabled) dlKb * 1024L else 0L,
            upLimit = if (upEnabled) upKb * 1024L else 0L,
            altDlLimit = altDlKb * 1024L,
            altUpLimit = altUpKb * 1024L,
            altSpeedEnabled = d.boolVal("alt-speed-enabled"),
            savePath = d.str("download-dir") ?: "",
            tempPath = d.str("incomplete-dir") ?: "",
            tempPathEnabled = d.boolVal("incomplete-dir-enabled"),
            incompleteFilesExt = d.boolVal("rename-partial-files"),
            preallocateAll = false,
            maxConnec = d.intVal("peer-limit-global", 200),
            maxConnecPerTorrent = d.intVal("peer-limit-per-torrent", 50),
            maxUploads = 0,
            maxUploadsPerTorrent = 0,
            queueingEnabled = d.boolVal("download-queue-enabled"),
            maxActiveDownloads = d.intVal("download-queue-size", 5),
            maxActiveUploads = d.intVal("seed-queue-size", 5),
            maxActiveTorrents = 5,
            maxRatioEnabled = d.boolVal("seedRatioLimited"),
            maxRatio = d.doubleVal("seedRatioLimit", 2.0),
            maxSeedingTimeEnabled = d.boolVal("idle-seeding-limit-enabled"),
            maxSeedingTime = d.intVal("idle-seeding-limit", 30),
            schedulerEnabled = d.boolVal("alt-speed-time-enabled"),
            scheduleFromHour = beginMinutes / 60,
            scheduleFromMinute = beginMinutes % 60,
            scheduleToHour = endMinutes / 60,
            scheduleToMinute = endMinutes % 60,
            scheduleDaysMask = d.intVal("alt-speed-time-day", 127) and 127,
            listenPort = d.intVal("peer-port", 0),
            upnpEnabled = d.boolVal("port-forwarding-enabled")
        )
    }

    override suspend fun updatePreferences(prefs: ServerPreferences) {
        val beginMinutes = prefs.scheduleFromHour.coerceIn(0, 23) * 60 + prefs.scheduleFromMinute.coerceIn(0, 59)
        val endMinutes = prefs.scheduleToHour.coerceIn(0, 23) * 60 + prefs.scheduleToMinute.coerceIn(0, 59)
        val args = buildJsonObject {
            put("speed-limit-down-enabled", prefs.dlLimit > 0L)
            put("speed-limit-down", max(0L, prefs.dlLimit / 1024L))
            put("speed-limit-up-enabled", prefs.upLimit > 0L)
            put("speed-limit-up", max(0L, prefs.upLimit / 1024L))
            put("alt-speed-down", max(0L, prefs.altDlLimit / 1024L))
            put("alt-speed-up", max(0L, prefs.altUpLimit / 1024L))
            put("alt-speed-enabled", prefs.altSpeedEnabled)
            put("download-dir", prefs.savePath)
            put("incomplete-dir", prefs.tempPath)
            put("incomplete-dir-enabled", prefs.tempPathEnabled)
            put("rename-partial-files", prefs.incompleteFilesExt)
            put("peer-limit-global", prefs.maxConnec)
            put("peer-limit-per-torrent", prefs.maxConnecPerTorrent)
            put("download-queue-enabled", prefs.queueingEnabled)
            put("download-queue-size", prefs.maxActiveDownloads)
            put("seed-queue-size", prefs.maxActiveUploads)
            put("seedRatioLimited", prefs.maxRatioEnabled)
            put("seedRatioLimit", max(0.0, prefs.maxRatio))
            put("idle-seeding-limit-enabled", prefs.maxSeedingTimeEnabled)
            put("idle-seeding-limit", max(0, prefs.maxSeedingTime))
            put("alt-speed-time-enabled", prefs.schedulerEnabled)
            put("alt-speed-time-begin", beginMinutes)
            put("alt-speed-time-end", endMinutes)
            put("alt-speed-time-day", prefs.scheduleDaysMask and 127)
            if (prefs.listenPort in 1..65535) {
                put("peer-port", prefs.listenPort)
            }
            put("port-forwarding-enabled", prefs.upnpEnabled)
        }
        rpcCall("session-set", args)
    }

    override suspend fun fetchServerLogs(lastKnownId: Int): List<QbLogEntry> {
        throw TorrentClientError.Unsupported("Transmission RPC 不提供服务器端日志查询")
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        private val TORRENT_FIELDS = listOf(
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
        )

        private fun parseTrackerStatsItem(ts: JsonObject): TorrentTracker {
            val succeeded = ts.boolVal("lastAnnounceSucceeded")
            val hasAnnounced = ts.boolOpt("hasAnnounced") ?: true
            val timedOut = ts.boolVal("lastAnnounceTimedOut")
            val announceState = ts.intVal("announceState")
            val rawResult = ts.str("lastAnnounceResult") ?: ""

            val resolvedStatus: Int
            val resolvedMsg: String
            if (succeeded) {
                resolvedStatus = 2
                resolvedMsg = rawResult
            } else if (!hasAnnounced && rawResult.isEmpty() && !timedOut) {
                resolvedStatus = if (announceState == 2 || announceState == 3) 3 else 1
                resolvedMsg = rawResult
            } else {
                resolvedStatus = 4
                resolvedMsg = if (rawResult.isEmpty() && timedOut) "Announce timed out" else rawResult
            }

            return TorrentTracker(
                trId = ts.intOpt("id"),
                url = ts.str("announce") ?: "",
                status = resolvedStatus,
                tier = ts.intVal("tier"),
                numPeers = ts.intVal("leeches"),
                numSeeds = ts.intVal("seederCount"),
                numLeeches = ts.intVal("leecherCount"),
                numDownloaded = ts.intVal("downloadCount"),
                msg = resolvedMsg
            )
        }

        private fun parseSimpleTrackerItem(t: JsonObject): TorrentTracker =
            TorrentTracker(
                trId = t.intOpt("id"),
                url = t.str("announce") ?: "",
                status = 0,
                tier = t.intVal("tier"),
                numPeers = 0,
                numSeeds = 0,
                numLeeches = 0,
                numDownloaded = 0,
                msg = ""
            )

        private fun parseTrTrackersOnly(dict: JsonObject): Pair<String, List<TorrentTracker>>? {
            val hash = dict.str("hashString")
            if (hash.isNullOrEmpty()) return null

            val trackerStatsArr = dict.arr("trackerStats")
            if (trackerStatsArr != null && trackerStatsArr.isNotEmpty()) {
                val parsed = trackerStatsArr.mapNotNull { elem ->
                    (elem as? JsonObject)?.let(::parseTrackerStatsItem)
                }
                return hash to parsed
            }
            val trackersArr = dict.arr("trackers")
            val fallback = trackersArr?.mapNotNull { elem ->
                (elem as? JsonObject)?.let(::parseSimpleTrackerItem)
            } ?: emptyList()
            return hash to fallback
        }

        fun parseTrTorrent(dict: JsonObject, serverID: String): TorrentItem {
            val hash = dict.str("hashString") ?: newUuidString()
            val status = dict.intVal("status")
            val isFinished = dict.boolVal("isFinished")
            val errCode = dict.intVal("error")
            val isStalled = dict.boolVal("isStalled")
            val dlSpeed = dict.longVal("rateDownload")
            val upSpeed = dict.longVal("rateUpload")

            val trackerStatsArr = dict.arr("trackerStats")
            val trackersArr = dict.arr("trackers")

            val hasTrackerStats = trackerStatsArr != null && trackerStatsArr.isNotEmpty()
            val trackers: List<TorrentTracker> = if (hasTrackerStats) {
                trackerStatsArr!!.mapNotNull { (it as? JsonObject)?.let(::parseTrackerStatsItem) }
            } else {
                trackersArr?.mapNotNull { (it as? JsonObject)?.let(::parseSimpleTrackerItem) } ?: emptyList()
            }

            val peersArr = dict.arr("peers")
            val peers: List<TorrentPeer> = peersArr?.mapNotNull { elem ->
                val p = elem as? JsonObject ?: return@mapNotNull null
                TorrentPeer(
                    ip = p.str("address") ?: "",
                    port = p.intVal("port"),
                    client = p.str("clientName") ?: "",
                    flags = p.str("flagStr") ?: "",
                    progress = p.doubleVal("progress"),
                    dlSpeed = p.longVal("rateToClient"),
                    upSpeed = p.longVal("rateToPeer"),
                    downloaded = 0L,
                    uploaded = 0L,
                    relevance = 0.0,
                    country = "",
                    countryCode = "",
                    connection = if (p.boolVal("isUTP")) "uTP" else "BT"
                )
            } ?: emptyList()

            val filesArr = dict.arr("files")
            val statsArr = dict.arr("fileStats")
            val files: List<TorrentFileEntry> = filesArr?.mapIndexedNotNull { idx, elem ->
                val f = elem as? JsonObject ?: return@mapIndexedNotNull null
                val length = f.longVal("length")
                val done = f.longVal("bytesCompleted")
                val fs = if (statsArr != null && idx < statsArr.size) statsArr[idx] as? JsonObject else null
                val wanted = fs?.boolOpt("wanted") ?: true
                val rawPrio = fs?.intVal("priority") ?: 0
                val mappedPrio = if (!wanted) 0 else if (rawPrio > 0) 6 else 1
                TorrentFileEntry(
                    id = idx,
                    name = f.str("name") ?: "file_$idx",
                    size = length,
                    progress = if (length > 0L) done.toDouble() / length.toDouble() else 0.0,
                    priority = mappedPrio,
                    isSeed = isFinished,
                    availability = 1.0
                )
            } ?: emptyList()

            val labels = dict.strList("labels")
            val totalSize = dict.longVal("totalSize")
            val left = dict.longVal("leftUntilDone")
            val primaryTracker = trackers.firstOrNull()?.url ?: ""

            val peersSendingToUs = dict.intVal("peersSendingToUs")
            val peersGettingFromUs = dict.intVal("peersGettingFromUs")
            val totalSeeds = if (!hasTrackerStats) {
                peersSendingToUs
            } else {
                trackers.maxOfOrNull { it.numSeeds } ?: 0
            }
            val totalLeeches = if (!hasTrackerStats) {
                peersGettingFromUs
            } else {
                trackers.maxOfOrNull { it.numLeeches } ?: 0
            }

            val dlLimited = dict.boolVal("downloadLimited")
            val upLimited = dict.boolVal("uploadLimited")
            val seedRatioMode = dict.intVal("seedRatioMode")
            val seedIdleMode = dict.intVal("seedIdleMode")
            val downloadDir = dict.str("downloadDir") ?: ""
            val name = dict.str("name") ?: hash

            val rawState = when {
                errCode == 3 -> "tr_local_error_$status"
                errCode > 0 -> "tr_tracker_error_$status"
                else -> "tr_$status"
            }

            return TorrentItem(
                id = "$serverID::$hash",
                serverID = serverID,
                serverType = ServerType.TRANSMISSION,
                trNumericID = dict.intOpt("id"),
                hash = hash,
                name = name,
                size = totalSize,
                totalSize = totalSize,
                progress = dict.doubleVal("percentDone"),
                state = TorrentUnifiedState.fromTrStatus(
                    status = status,
                    isFinished = isFinished,
                    error = errCode,
                    isStalled = isStalled,
                    rateDownload = dlSpeed,
                    rateUpload = upSpeed
                ),
                rawState = rawState,
                dlSpeed = dlSpeed,
                upSpeed = upSpeed,
                eta = dict.longVal("eta"),
                ratio = max(0.0, dict.doubleVal("uploadRatio")),
                category = "",
                tags = labels,
                savePath = downloadDir,
                contentPath = "$downloadDir/$name",
                tracker = primaryTracker,
                trackersCount = trackers.size,
                numSeeds = if (peers.isNotEmpty()) peers.size else peersSendingToUs,
                numComplete = totalSeeds,
                numLeechs = if (peers.isNotEmpty()) 0 else peersGettingFromUs,
                numIncomplete = totalLeeches,
                downloaded = dict.longVal("downloadedEver"),
                uploaded = dict.longVal("uploadedEver"),
                amountLeft = left,
                addedOn = dict.longVal("addedDate"),
                completionOn = dict.longVal("doneDate"),
                lastActivity = dict.longVal("activityDate"),
                timeActive = dict.longVal("secondsDownloading") + dict.longVal("secondsSeeding"),
                seedingTime = dict.longVal("secondsSeeding"),
                availability = 1.0,
                priority = dict.intVal("queuePosition"),
                autoTmm = false,
                forceStart = false,
                superSeeding = false,
                sequentialDownload = dict.boolVal("sequentialDownload"),
                firstLastPiecePrio = false,
                dlLimit = if (dlLimited) dict.longVal("downloadLimit") * 1024L else 0L,
                upLimit = if (upLimited) dict.longVal("uploadLimit") * 1024L else 0L,
                ratioLimit = when (seedRatioMode) {
                    1 -> dict.doubleVal("seedRatioLimit", -1.0)
                    2 -> -1.0
                    else -> -2.0
                },
                seedingTimeLimit = when (seedIdleMode) {
                    1 -> dict.longVal("seedIdleLimit")
                    2 -> -1L
                    else -> -2L
                },
                magnetUri = dict.str("magnetLink") ?: "",
                comment = dict.str("comment") ?: "",
                errorString = dict.str("errorString") ?: "",
                inlineTrackers = trackers,
                inlinePeers = peers,
                inlineFiles = files,
                trackerDomain = TorrentItem.extractTrackerDomain(primaryTracker),
                isPrivate = dict.boolOpt("isPrivate")
            )
        }
    }
}

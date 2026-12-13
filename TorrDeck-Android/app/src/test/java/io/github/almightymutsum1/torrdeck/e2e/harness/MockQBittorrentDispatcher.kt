package io.github.almightymutsum1.torrdeck.e2e.harness

import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import java.net.URLDecoder
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Stateful MockWebServer dispatcher simulating qBittorrent WebUI API v2 (v4 and v5).
 * Supports SID auth, 403/ipBanned, 404 v4/v5 fallback, rid delta sync, chunked delete/reannounce,
 * bounded concurrent tracker fetches, preferences, logs, files, peers, and .torrent export.
 */
class MockQBittorrentDispatcher(
    var apiVersion: String = "v5.0.3",
    var expectedUsername: String = "admin",
    var expectedPassword: String = "secret",
    var issuedSid: String = "qb-sid-abc123"
) : Dispatcher() {

    enum class LoginBehavior {
        OK,
        FAILS_BODY,
        FORBIDDEN_403,
        IP_BANNED_403,
        SERVER_502,
        SERVER_503,
        SERVER_504
    }

    var loginBehavior: LoginBehavior = LoginBehavior.OK
    var requireValidSid: Boolean = true
    var expireSidOnNextAuthorizedCall: Boolean = false
    var simulate404OnStop: Boolean = false
    var simulate404OnPause: Boolean = false
    var simulate404OnResume: Boolean = false
    var simulate404OnStart: Boolean = false
    var simulate404OnExport: Boolean = false
    var simulateAddFails: Boolean = false
    var forceNextAuthorizedCode: Int? = null
    var forceNextAuthorizedBody: String = ""

    val recordedPaths = Collections.synchronizedList(mutableListOf<String>())
    val recordedFormBodies = Collections.synchronizedMap(mutableMapOf<String, MutableList<String>>())
    val recordedRawRequests = Collections.synchronizedList(mutableListOf<RecordedRequest>())
    val recordedHeadersByPath = ConcurrentHashMap<String, Map<String, String>>()

    val loginCount = AtomicInteger(0)
    val activeTrackerRequests = AtomicInteger(0)
    val maxConcurrentTrackerRequests = AtomicInteger(0)
    val trackerDelayMs = AtomicInteger(0)

    var fullUpdateTorrentsJson: String = """
        {
          "hash1": {"name": "Ubuntu 24.04", "size": 2000000000, "progress": 0.5, "state": "downloading", "dlspeed": 102400, "upspeed": 10240, "category": "linux", "tags": "iso,lts", "save_path": "/downloads", "content_path": "/downloads/Ubuntu 24.04", "tracker": "https://tracker.ubuntu.org/announce", "trackers_count": 1},
          "hash2": {"name": "Debian 12", "size": 1000000000, "progress": 1.0, "state": "uploading", "dlspeed": 0, "upspeed": 51200, "category": "linux", "tags": "iso", "save_path": "/downloads", "content_path": "/downloads/Debian 12", "tracker": "https://tracker.debian.org/announce", "trackers_count": 1}
        }
    """.trimIndent()

    var deltaUpdateTorrentsJson: String = """
        {
          "hash1": {"dlspeed": 204800, "progress": 0.75}
        }
    """.trimIndent()

    var deltaRemovedJson: String = """["hash2"]"""

    var serverStateJson: String = """
        {"dl_info_speed": 102400, "up_info_speed": 51200, "dl_info_data": 5000000, "up_info_data": 2000000, "alltime_dl": 50000000, "alltime_ul": 120000000, "free_space_on_disk": 50000000000, "use_alt_speed_limits": false}
    """.trimIndent()

    var categoriesJson: String = """
        {"linux": {"name": "linux", "savePath": "/downloads/linux"}, "movies": {"name": "movies", "savePath": "/downloads/movies"}}
    """.trimIndent()

    var tagsJson: String = """["iso", "lts", "4k"]"""

    val trackersByHash = ConcurrentHashMap<String, String>()
    val peersByHash = ConcurrentHashMap<String, String>()
    val filesByHash = ConcurrentHashMap<String, String>()
    val exportBytesByHash = ConcurrentHashMap<String, ByteArray>()

    var preferencesJson: String = """
        {
          "dl_limit": 1024000,
          "up_limit": 512000,
          "alt_dl_limit": 204800,
          "alt_up_limit": 102400,
          "save_path": "/downloads",
          "temp_path": "/incomplete",
          "temp_path_enabled": true,
          "incomplete_files_ext": true,
          "preallocate_all": false,
          "max_connec": 500,
          "max_connec_per_torrent": 100,
          "max_uploads": 20,
          "max_uploads_per_torrent": 4,
          "queueing_enabled": true,
          "max_active_downloads": 3,
          "max_active_uploads": 5,
          "max_active_torrents": 8,
          "max_ratio_enabled": true,
          "max_ratio": 2.5,
          "max_seeding_time_enabled": false,
          "max_seeding_time": -1
        }
    """.trimIndent()

    var logsJson: String = """
        [
          {"id": 1, "message": "qBittorrent started", "timestamp": 1760000000, "type": 1},
          {"id": 2, "message": "Listening on port 51413", "timestamp": 1760000010, "type": 2},
          {"id": 3, "message": "Tracker warning timeout", "timestamp": 1760000020, "type": 4},
          {"id": 4, "message": "Disk I/O critical error", "timestamp": 1760000030, "type": 8}
        ]
    """.trimIndent()

    private val currentRid = AtomicInteger(0)
    private val validSids = Collections.synchronizedSet(mutableSetOf<String>())

    override fun dispatch(request: RecordedRequest): MockResponse {
        val url = request.requestUrl ?: return MockResponse().setResponseCode(404)
        val path = url.encodedPath
        recordedPaths.add(path)
        recordedRawRequests.add(request)

        val headersMap = mutableMapOf<String, String>()
        for (name in request.headers.names()) {
            headersMap[name] = request.headers.values(name).joinToString("; ")
        }
        recordedHeadersByPath[path] = headersMap

        val bodyText = if (request.method == "POST") {
            request.body.readUtf8()
        } else {
            ""
        }
        if (bodyText.isNotEmpty()) {
            recordedFormBodies.getOrPut(path) { Collections.synchronizedList(mutableListOf()) }.add(bodyText)
        }

        if (path == "/api/v2/auth/login") {
            loginCount.incrementAndGet()
            return handleLogin(bodyText)
        }

        val forcedCode = forceNextAuthorizedCode
        if (forcedCode != null) {
            forceNextAuthorizedCode = null
            return MockResponse().setResponseCode(forcedCode).setBody(forceNextAuthorizedBody)
        }

        if (expireSidOnNextAuthorizedCall) {
            expireSidOnNextAuthorizedCall = false
            validSids.clear()
            return MockResponse().setResponseCode(403).setBody("Forbidden")
        }

        if (requireValidSid) {
            val cookie = request.getHeader("Cookie") ?: ""
            val hasSid = validSids.any { sid -> cookie.contains("SID=$sid") }
            if (!hasSid) {
                return MockResponse().setResponseCode(403).setBody("Forbidden")
            }
        }

        return when (path) {
            "/api/v2/app/version" -> MockResponse().setResponseCode(200).setBody(apiVersion)

            "/api/v2/sync/maindata" -> handleSyncMaindata(url.queryParameter("rid"))

            "/api/v2/torrents/add" -> {
                if (simulateAddFails) {
                    MockResponse().setResponseCode(200).setBody("Fails.")
                } else {
                    MockResponse().setResponseCode(200).setBody("Ok.")
                }
            }

            "/api/v2/torrents/stop" -> if (simulate404OnStop) MockResponse().setResponseCode(404) else MockResponse().setResponseCode(200)
            "/api/v2/torrents/pause" -> if (simulate404OnPause) MockResponse().setResponseCode(404) else MockResponse().setResponseCode(200)
            "/api/v2/torrents/start" -> if (simulate404OnStart) MockResponse().setResponseCode(404) else MockResponse().setResponseCode(200)
            "/api/v2/torrents/resume" -> if (simulate404OnResume) MockResponse().setResponseCode(404) else MockResponse().setResponseCode(200)

            "/api/v2/torrents/recheck",
            "/api/v2/torrents/reannounce",
            "/api/v2/torrents/delete",
            "/api/v2/torrents/rename",
            "/api/v2/torrents/setLocation",
            "/api/v2/torrents/setCategory",
            "/api/v2/torrents/createCategory",
            "/api/v2/torrents/editCategory",
            "/api/v2/torrents/removeCategories",
            "/api/v2/torrents/addTags",
            "/api/v2/torrents/removeTags",
            "/api/v2/torrents/createTags",
            "/api/v2/torrents/deleteTags",
            "/api/v2/torrents/setDownloadLimit",
            "/api/v2/torrents/setUploadLimit",
            "/api/v2/torrents/setShareLimits",
            "/api/v2/torrents/setAutoManagement",
            "/api/v2/torrents/setForceStart",
            "/api/v2/torrents/setSuperSeeding",
            "/api/v2/torrents/toggleSequentialDownload",
            "/api/v2/torrents/toggleFirstLastPiecePrio",
            "/api/v2/torrents/topPrio",
            "/api/v2/torrents/increasePrio",
            "/api/v2/torrents/decreasePrio",
            "/api/v2/torrents/bottomPrio",
            "/api/v2/torrents/addTrackers",
            "/api/v2/torrents/editTracker",
            "/api/v2/torrents/removeTrackers",
            "/api/v2/transfer/banPeers",
            "/api/v2/torrents/filePrio",
            "/api/v2/transfer/toggleSpeedLimitsMode" -> MockResponse().setResponseCode(200)

            "/api/v2/torrents/trackers" -> handleTrackers(url.queryParameter("hash"))
            "/api/v2/sync/torrentPeers" -> handlePeers(url.queryParameter("hash"))
            "/api/v2/torrents/files" -> handleFiles(url.queryParameter("hash"))
            "/api/v2/torrents/export" -> handleExport(url.queryParameter("hash"))

            "/api/v2/app/preferences" -> MockResponse().setResponseCode(200).setBody(preferencesJson)
            "/api/v2/app/setPreferences" -> {
                val form = parseForm(bodyText)
                form["json"]?.let { preferencesJson = it }
                MockResponse().setResponseCode(200)
            }

            "/api/v2/log/main" -> MockResponse().setResponseCode(200).setBody(logsJson)

            else -> MockResponse().setResponseCode(404)
        }
    }

    private fun handleLogin(bodyText: String): MockResponse {
        return when (loginBehavior) {
            LoginBehavior.FORBIDDEN_403 -> MockResponse().setResponseCode(403).setBody("Forbidden")
            LoginBehavior.IP_BANNED_403 -> MockResponse().setResponseCode(403).setBody("Your IP is banned from logging in")
            LoginBehavior.SERVER_502 -> MockResponse().setResponseCode(502).setBody("Bad Gateway")
            LoginBehavior.SERVER_503 -> MockResponse().setResponseCode(503).setBody("Service Unavailable")
            LoginBehavior.SERVER_504 -> MockResponse().setResponseCode(504).setBody("Gateway Timeout")
            LoginBehavior.FAILS_BODY -> MockResponse().setResponseCode(200).setBody("Fails.")
            LoginBehavior.OK -> {
                val params = parseForm(bodyText)
                val userOk = expectedUsername.isEmpty() || params["username"] == expectedUsername
                val passOk = expectedPassword.isEmpty() || params["password"] == expectedPassword
                if (!userOk || !passOk) {
                    MockResponse().setResponseCode(200).setBody("Fails.")
                } else {
                    val sid = "$issuedSid-${loginCount.get()}"
                    validSids.add(sid)
                    MockResponse()
                        .setResponseCode(200)
                        .addHeader("Set-Cookie", "SID=$sid; path=/; HttpOnly")
                        .setBody("Ok.")
                }
            }
        }
    }

    private fun handleSyncMaindata(ridParam: String?): MockResponse {
        val ridNum = ridParam?.toIntOrNull()
        if (ridNum == null || ridNum < 0) {
            return MockResponse().setResponseCode(400).setBody("Invalid rid")
        }
        val nextRid = currentRid.incrementAndGet()
        return if (ridNum == 0) {
            MockResponse().setResponseCode(200).setBody(
                """
                {
                  "rid": $nextRid,
                  "full_update": true,
                  "torrents": $fullUpdateTorrentsJson,
                  "categories": $categoriesJson,
                  "tags": $tagsJson,
                  "server_state": $serverStateJson
                }
                """.trimIndent()
            )
        } else {
            MockResponse().setResponseCode(200).setBody(
                """
                {
                  "rid": $nextRid,
                  "full_update": false,
                  "torrents": $deltaUpdateTorrentsJson,
                  "torrents_removed": $deltaRemovedJson
                }
                """.trimIndent()
            )
        }
    }

    private fun handleTrackers(hash: String?): MockResponse {
        val cur = activeTrackerRequests.incrementAndGet()
        maxConcurrentTrackerRequests.updateAndGet { prev -> maxOf(prev, cur) }
        try {
            val delay = trackerDelayMs.get()
            if (delay > 0) {
                Thread.sleep(delay.toLong())
            }
            if (hash.isNullOrBlank()) return MockResponse().setResponseCode(404)
            if (hash == "missing_hash" || hash.startsWith("missing")) {
                return MockResponse().setResponseCode(404).setBody("Not Found")
            }
            val json = trackersByHash[hash] ?: """
                [
                  {"url": "** [DHT] **", "status": 0, "tier": -1, "msg": "This torrent is private"},
                  {"url": "https://tracker.example.org/announce?passkey=1234567890abcdef", "status": 2, "tier": 0, "num_peers": 5, "num_seeds": 12, "num_leechs": 2, "num_downloaded": 40, "msg": "Working"}
                ]
            """.trimIndent()
            return MockResponse().setResponseCode(200).setBody(json)
        } finally {
            activeTrackerRequests.decrementAndGet()
        }
    }

    private fun handlePeers(hash: String?): MockResponse {
        if (hash.isNullOrBlank()) return MockResponse().setResponseCode(404)
        val json = peersByHash[hash] ?: """
            {
              "full_update": true,
              "peers": {
                "127.0.0.1:51413": {"ip": "127.0.0.1", "port": 51413, "client": "qBittorrent 5.0", "flags": "uE", "progress": 1.0, "dl_speed": 0, "up_speed": 65536, "downloaded": 100000, "uploaded": 500000, "relevance": 1.0, "country": "", "country_code": "", "connection": "BT"},
                "114.114.114.114:51413": {"ip": "114.114.114.114", "port": 51413, "client": "Transmission 4.0", "flags": "D", "progress": 0.6, "dl_speed": 102400, "up_speed": 0, "downloaded": 400000, "uploaded": 0, "relevance": 0.8, "country": "", "country_code": "", "connection": "uTP"}
              }
            }
        """.trimIndent()
        return MockResponse().setResponseCode(200).setBody(json)
    }

    private fun handleFiles(hash: String?): MockResponse {
        if (hash.isNullOrBlank()) return MockResponse().setResponseCode(404)
        val json = filesByHash[hash] ?: """
            [
              {"index": 0, "name": "Show/Season1/ep01.mkv", "size": 1000, "progress": 1.0, "priority": 1, "is_seed": true, "availability": 1.0},
              {"index": 1, "name": "Show/Season1/ep02.mkv", "size": 2000, "progress": 0.5, "priority": 0, "is_seed": false, "availability": 1.0},
              {"index": 2, "name": "Show/poster.jpg", "size": 500, "progress": 1.0, "priority": 6, "is_seed": true, "availability": 1.0}
            ]
        """.trimIndent()
        return MockResponse().setResponseCode(200).setBody(json)
    }

    private fun handleExport(hash: String?): MockResponse {
        if (simulate404OnExport || hash.isNullOrBlank() || hash.startsWith("missing")) {
            return MockResponse().setResponseCode(404)
        }
        val bytes = exportBytesByHash[hash] ?: "d8:announce31:https://tracker.org/announce4:infod4:name4:demo12:piece lengthi16384e6:pieces20:01234567890123456789ee".toByteArray()
        return MockResponse().setResponseCode(200).setBody(Buffer().write(bytes))
    }

    companion object {
        fun parseForm(body: String): Map<String, String> {
            if (body.isBlank()) return emptyMap()
            return body.split('&').mapNotNull { part ->
                val idx = part.indexOf('=')
                if (idx <= 0) null
                else {
                    val k = URLDecoder.decode(part.substring(0, idx), "UTF-8")
                    val v = URLDecoder.decode(part.substring(idx + 1), "UTF-8")
                    k to v
                }
            }.toMap()
        }
    }
}

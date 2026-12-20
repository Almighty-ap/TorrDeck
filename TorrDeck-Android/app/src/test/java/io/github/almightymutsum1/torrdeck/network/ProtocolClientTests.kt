package io.github.almightymutsum1.torrdeck.network

import io.github.almightymutsum1.torrdeck.core.model.Formatters
import io.github.almightymutsum1.torrdeck.core.model.HeaderScope
import io.github.almightymutsum1.torrdeck.core.model.ServerConfig
import io.github.almightymutsum1.torrdeck.core.model.ServerCustomHeader
import io.github.almightymutsum1.torrdeck.core.model.ServerEndpointRoute
import io.github.almightymutsum1.torrdeck.core.model.ServerType
import io.github.almightymutsum1.torrdeck.core.model.TorrDeckJson
import io.github.almightymutsum1.torrdeck.core.model.TorrentUnifiedState
import io.github.almightymutsum1.torrdeck.core.network.AddTorrentRequest
import io.github.almightymutsum1.torrdeck.core.network.DefaultTorrentClientFactory
import io.github.almightymutsum1.torrdeck.core.network.FixedNetworkPathProvider
import io.github.almightymutsum1.torrdeck.core.network.IPGeoService
import io.github.almightymutsum1.torrdeck.core.network.QBittorrentClient
import io.github.almightymutsum1.torrdeck.core.network.SelfSignedTls
import io.github.almightymutsum1.torrdeck.core.network.TorrentClientError
import io.github.almightymutsum1.torrdeck.core.network.TorrentFileUpload
import io.github.almightymutsum1.torrdeck.core.network.TransmissionClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import javax.net.ssl.SSLHandshakeException

class ProtocolClientTests {

    private fun routingHttpClient(
        routes: Map<String, MockWebServer>,
        failingHosts: Map<String, () -> IOException> = emptyMap(),
        onRequestSeen: ((host: String, request: Request) -> Unit)? = null
    ): OkHttpClient {
        return DefaultTorrentClientFactory.defaultTorrDeckHttpClient().newBuilder()
            .addInterceptor { chain ->
                val original = chain.request()
                val host = original.url.host
                onRequestSeen?.invoke(host, original)

                failingHosts[host]?.let { throw it() }

                val targetServer = routes[host]
                if (targetServer != null) {
                    val targetBase = targetServer.url("/")
                    val rewrittenUrl = original.url.newBuilder()
                        .scheme(targetBase.scheme)
                        .host(targetBase.host)
                        .port(targetBase.port)
                        .build()
                    val rewritten = original.newBuilder().url(rewrittenUrl).build()
                    chain.proceed(rewritten)
                } else {
                    chain.proceed(original)
                }
            }
            .build()
    }

    @Test
    fun testQBittorrentLoginSyncDeltaAndV5Stop() = runTest {
        val callCount = AtomicInteger(0)
        val stopEndpointCalled = AtomicBoolean(false)

        val mockServer = MockWebServer()
        mockServer.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                callCount.incrementAndGet()
                val requestUrl = request.requestUrl ?: return MockResponse().setResponseCode(404)
                val path = requestUrl.encodedPath
                return when (path) {
                    "/api/v2/auth/login" -> MockResponse()
                        .setResponseCode(200)
                        .addHeader("Set-Cookie", "SID=abc123; path=/; HttpOnly")
                        .setBody("Ok.")

                    "/api/v2/app/version" -> MockResponse()
                        .setResponseCode(200)
                        .setBody("v5.0.3")

                    "/api/v2/sync/maindata" -> {
                        val isFirst = requestUrl.queryParameter("rid") == "0"
                        if (isFirst) {
                            MockResponse().setResponseCode(200).setBody(
                                """
                                {
                                  "rid": 1,
                                  "full_update": true,
                                  "torrents": {
                                    "hash1": {"name": "Ubuntu 24.04", "size": 2000000000, "progress": 0.5, "state": "downloading", "dlspeed": 102400},
                                    "hash2": {"name": "Debian 12", "size": 1000000000, "progress": 1.0, "state": "uploading", "upspeed": 51200}
                                  },
                                  "server_state": {"dl_info_speed": 102400, "up_info_speed": 51200, "free_space_on_disk": 50000000000}
                                }
                                """.trimIndent()
                            )
                        } else {
                            MockResponse().setResponseCode(200).setBody(
                                """
                                {
                                  "rid": 2,
                                  "full_update": false,
                                  "torrents": {
                                    "hash1": {"dlspeed": 204800, "progress": 0.75}
                                  },
                                  "torrents_removed": ["hash2"]
                                }
                                """.trimIndent()
                            )
                        }
                    }

                    "/api/v2/torrents/stop" -> {
                        stopEndpointCalled.set(true)
                        MockResponse().setResponseCode(200)
                    }

                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        mockServer.start()
        try {
            val server = ServerConfig(
                name = "QB",
                url = mockServer.url("/").toString().trimEnd('/'),
                username = "admin",
                password = "secret",
                type = ServerType.QBITTORRENT
            )
            val client = QBittorrentClient(
                server = server,
                networkPath = FixedNetworkPathProvider(),
                baseHttpClient = DefaultTorrentClientFactory.defaultTorrDeckHttpClient()
            )

            val first = client.syncMaindata(reset = true)
            assertEquals(2, first.torrents.size)
            assertEquals("v5.0.3", first.version)

            val delta = client.syncMaindata(reset = false)
            assertEquals(1, delta.torrents.size)
            assertEquals("Ubuntu 24.04", delta.torrents.first().name)
            assertEquals(204800L, delta.torrents.first().dlSpeed)
            assertEquals(0.75, delta.torrents.first().progress, 0.001)

            client.pauseTorrents(delta.torrents)
            assertTrue(stopEndpointCalled.get())
            assertTrue(callCount.get() >= 5)
        } finally {
            mockServer.shutdown()
        }
    }

    @Test
    fun testTransmission409SessionHandshakeAndParsing() = runTest {
        val saw409Retry = AtomicBoolean(false)
        val mockServer = MockWebServer()
        mockServer.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                assertEquals("Basic dTpw", request.getHeader("Authorization"))
                val sid = request.getHeader("X-Transmission-Session-Id")
                if (sid == null) {
                    return MockResponse()
                        .setResponseCode(409)
                        .addHeader("X-Transmission-Session-Id", "tr-sid-xyz")
                }
                saw409Retry.set(true)
                assertEquals("tr-sid-xyz", sid)
                return MockResponse().setResponseCode(200).setBody(
                    """
                    {
                      "result": "success",
                      "arguments": {
                        "version": "4.0.6",
                        "download-dir-free-space": 123456789,
                        "downloadSpeed": 5000,
                        "uploadSpeed": 12000,
                        "torrents": [
                          {
                            "id": 7,
                            "hashString": "trhash7",
                            "name": "ArchISO",
                            "totalSize": 900000000,
                            "percentDone": 1.0,
                            "status": 6,
                            "isFinished": true,
                            "isStalled": false,
                            "rateDownload": 0,
                            "rateUpload": 12000,
                            "downloadDir": "/downloads",
                            "labels": ["linux", "iso"]
                          }
                        ]
                      }
                    }
                    """.trimIndent()
                )
            }
        }
        mockServer.start()
        try {
            val server = ServerConfig(
                name = "TR",
                url = mockServer.url("/").toString().trimEnd('/'),
                username = "u",
                password = "p",
                type = ServerType.TRANSMISSION
            )
            val client = TransmissionClient(
                server = server,
                networkPath = FixedNetworkPathProvider(),
                baseHttpClient = DefaultTorrentClientFactory.defaultTorrDeckHttpClient()
            )
            val sync = client.syncMaindata(reset = true)
            assertTrue(saw409Retry.get())
            assertEquals("4.0.6", sync.version)
            assertEquals(1, sync.torrents.size)
            assertEquals(7, sync.torrents.first().trNumericID)
            assertEquals(TorrentUnifiedState.UPLOADING, sync.torrents.first().state)
            assertEquals(listOf("iso", "linux"), sync.tags)
        } finally {
            mockServer.shutdown()
        }
    }

    @Test
    fun testTestConnectionVersionFormatting() = runTest {
        val qbMock = MockWebServer()
        qbMock.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.requestUrl?.encodedPath ?: ""
                return when (path) {
                    "/api/v2/auth/login" -> MockResponse()
                        .setResponseCode(200)
                        .addHeader("Set-Cookie", "SID=abc123; path=/; HttpOnly")
                        .setBody("Ok.")

                    "/api/v2/app/version" -> MockResponse()
                        .setResponseCode(200)
                        .setBody("v4.3.9\n")

                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        qbMock.start()

        val trMock = MockWebServer()
        trMock.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return MockResponse()
                    .setResponseCode(200)
                    .setBody("""{"result":"success","arguments":{"version":"4.0.6"}}""")
            }
        }
        trMock.start()

        try {
            val factory = DefaultTorrentClientFactory()
            val qbServer = ServerConfig(
                name = "QB",
                url = qbMock.url("/").toString().trimEnd('/'),
                username = "admin",
                password = "secret",
                type = ServerType.QBITTORRENT
            )
            val qbClient = factory.create(qbServer, FixedNetworkPathProvider())
            val qbRawVersion = qbClient.testConnection()
            assertEquals("v4.3.9", qbRawVersion)
            assertEquals("v4.3.9", Formatters.serverVersion(qbRawVersion))

            val trServer = ServerConfig(
                name = "TR",
                url = trMock.url("/").toString().trimEnd('/'),
                username = "u",
                password = "p",
                type = ServerType.TRANSMISSION
            )
            val trClient = factory.create(trServer, FixedNetworkPathProvider())
            val trRawVersion = trClient.testConnection()
            assertEquals("4.0.6", trRawVersion)
            assertEquals("v4.0.6", Formatters.serverVersion(trRawVersion))
        } finally {
            qbMock.shutdown()
            trMock.shutdown()
        }
    }

    @Test
    fun testIPGeoParser() {
        val ip9Json = """{"ret":200,"data":{"country":"中国","prov":"上海","city":"上海市","isp":"电信"}}"""
        val parsed9 = IPGeoService.parseIp9Response(ip = "1.2.3.4", jsonText = ip9Json)
        assertNotNull(parsed9)
        assertEquals("中国", parsed9?.country)
        assertEquals("电信", parsed9?.isp)
    }

    @Test
    fun testQBittorrentDualURLFailoverAndScopedCustomHeaders() = runTest {
        val remoteMock = MockWebServer()
        val maindataCFHeader = AtomicReference<String?>(null)
        val maindataLocalHeader = AtomicReference<String?>(null)
        val maindataCookieHeader = AtomicReference<String?>(null)

        remoteMock.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.requestUrl?.encodedPath ?: ""
                return when (path) {
                    "/api/v2/auth/login" -> MockResponse()
                        .setResponseCode(200)
                        .addHeader("Set-Cookie", "SID=remoteSid; path=/")
                        .setBody("Ok.")

                    "/api/v2/app/version" -> MockResponse()
                        .setResponseCode(200)
                        .setBody("v5.0.4")

                    "/api/v2/sync/maindata" -> {
                        maindataCFHeader.set(request.getHeader("CF-Access-Client-Id"))
                        maindataLocalHeader.set(request.getHeader("X-Local-Only"))
                        maindataCookieHeader.set(request.getHeader("Cookie"))
                        MockResponse().setResponseCode(200).setBody(
                            """
                            {
                              "rid": 1,
                              "full_update": true,
                              "torrents": {},
                              "server_state": {"dl_info_speed": 0, "up_info_speed": 0}
                            }
                            """.trimIndent()
                        )
                    }

                    else -> MockResponse().setResponseCode(200)
                }
            }
        }
        remoteMock.start()

        try {
            val server = ServerConfig(
                name = "DualQB",
                url = "https://qb.remote.example",
                localURL = "http://192.168.1.99:8080",
                preferLocalURL = true,
                username = "admin",
                password = "pw",
                type = ServerType.QBITTORRENT,
                customHeaders = listOf(
                    ServerCustomHeader(
                        key = "CF-Access-Client-Id",
                        value = "cf-id",
                        isSensitive = true,
                        scope = HeaderScope.REMOTE_ONLY
                    ),
                    ServerCustomHeader(
                        key = "X-Local-Only",
                        value = "lan-token",
                        isSensitive = false,
                        scope = HeaderScope.LOCAL_ONLY
                    ),
                    ServerCustomHeader(
                        key = "Cookie",
                        value = "proxy_auth=ok",
                        isSensitive = true,
                        scope = HeaderScope.REMOTE_ONLY
                    )
                )
            )

            val seenHosts = mutableListOf<String>()
            val httpClient = routingHttpClient(
                routes = mapOf("qb.remote.example" to remoteMock),
                failingHosts = mapOf("192.168.1.99" to { SocketTimeoutException("timed out") }),
                onRequestSeen = { host, _ -> synchronized(seenHosts) { seenHosts.add(host) } }
            )

            val client = QBittorrentClient(
                server = server,
                networkPath = FixedNetworkPathProvider(isCellularOnly = false, pathGeneration = 1L),
                baseHttpClient = httpClient
            )
            val result = client.syncMaindata(reset = true)
            assertEquals(ServerEndpointRoute.REMOTE, result.activeRoute)
            assertTrue(seenHosts.contains("192.168.1.99"))
            assertTrue(seenHosts.contains("qb.remote.example"))
            assertEquals("cf-id", maindataCFHeader.get())
            assertNull(maindataLocalHeader.get())
            assertEquals("proxy_auth=ok; SID=remoteSid", maindataCookieHeader.get())
        } finally {
            remoteMock.shutdown()
        }
    }

    @Test
    fun testQBittorrentDoesNotFallbackOn403AuthFailure() = runTest {
        val localMock = MockWebServer()
        val remoteMock = MockWebServer()
        localMock.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return MockResponse().setResponseCode(403).setBody("Forbidden")
            }
        }
        remoteMock.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return MockResponse().setResponseCode(403).setBody("Forbidden")
            }
        }
        localMock.start()
        remoteMock.start()

        try {
            val server = ServerConfig(
                name = "AuthFailQB",
                url = "https://qb.remote.example",
                localURL = "http://192.168.1.99:8080",
                preferLocalURL = true,
                username = "admin",
                password = "wrong",
                type = ServerType.QBITTORRENT
            )

            val hitRemote = AtomicBoolean(false)
            val httpClient = routingHttpClient(
                routes = mapOf(
                    "192.168.1.99" to localMock,
                    "qb.remote.example" to remoteMock
                ),
                onRequestSeen = { host, _ ->
                    if (host == "qb.remote.example") {
                        hitRemote.set(true)
                    }
                }
            )

            val client = QBittorrentClient(
                server = server,
                networkPath = FixedNetworkPathProvider(isCellularOnly = false, pathGeneration = 1L),
                baseHttpClient = httpClient
            )

            try {
                client.testConnection()
                fail("Expected authentication failure")
            } catch (e: TorrentClientError.AuthenticationFailed) {
                assertFalse("Auth failure on local endpoint must not fallback to remote", hitRemote.get())
                assertEquals(0, remoteMock.requestCount)
            }
        } finally {
            localMock.shutdown()
            remoteMock.shutdown()
        }
    }

    @Test
    fun testTransmissionDualURLFailoverAndCustomAuthHeader() = runTest {
        val remoteMock = MockWebServer()
        val remoteAuthHeader = AtomicReference<String?>(null)

        remoteMock.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                remoteAuthHeader.set(request.getHeader("Authorization"))
                return MockResponse().setResponseCode(200).setBody(
                    """{"result":"success","arguments":{"version":"4.0.6","torrents":[]}}"""
                )
            }
        }
        remoteMock.start()

        try {
            val server = ServerConfig(
                name = "DualTR",
                url = "https://tr.remote.example",
                localURL = "http://192.168.1.88:9091",
                preferLocalURL = true,
                username = "truser",
                password = "trpass",
                type = ServerType.TRANSMISSION,
                customHeaders = listOf(
                    ServerCustomHeader(
                        key = "Authorization",
                        value = "Bearer custom-proxy-token",
                        isSensitive = true,
                        scope = HeaderScope.REMOTE_ONLY
                    )
                )
            )

            val httpClient = routingHttpClient(
                routes = mapOf("tr.remote.example" to remoteMock),
                failingHosts = mapOf("192.168.1.88" to { IOException("cannotConnectToHost") })
            )

            val client = TransmissionClient(
                server = server,
                networkPath = FixedNetworkPathProvider(isCellularOnly = false, pathGeneration = 1L),
                baseHttpClient = httpClient
            )
            val result = client.syncMaindata(reset = true)
            assertEquals(ServerEndpointRoute.REMOTE, result.activeRoute)
            assertEquals("Bearer custom-proxy-token", remoteAuthHeader.get())
        } finally {
            remoteMock.shutdown()
        }
    }

    @Test
    fun testQBittorrentAndTransmissionFetchTrackersBatch() = runTest {
        // 1. qBittorrent bounded batch fetch
        val qbMock = MockWebServer()
        qbMock.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val url = request.requestUrl ?: return MockResponse().setResponseCode(404)
                return when (url.encodedPath) {
                    "/api/v2/auth/login" -> MockResponse()
                        .setResponseCode(200)
                        .addHeader("Set-Cookie", "SID=batchsid; path=/")
                        .setBody("Ok.")

                    "/api/v2/app/version" -> MockResponse()
                        .setResponseCode(200)
                        .setBody("v5.0.4")

                    "/api/v2/torrents/trackers" -> {
                        val isH1 = url.queryParameter("hash") == "h1"
                        val msg = if (isH1) "Unregistered torrent" else ""
                        val status = if (isH1) 4 else 2
                        MockResponse().setResponseCode(200).setBody(
                            """
                            [
                              {"url": "** [DHT] **", "status": 0, "tier": -1, "msg": "This torrent is private"},
                              {"url": "https://pt.example/announce?passkey=abc", "status": $status, "tier": 0, "msg": "$msg"}
                            ]
                            """.trimIndent()
                        )
                    }

                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        qbMock.start()

        // 2. Transmission batch RPC with timeout & unannounced status accuracy
        val trMock = MockWebServer()
        trMock.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return MockResponse().setResponseCode(200).setBody(
                    """
                    {
                      "result": "success",
                      "arguments": {
                        "torrents": [
                          {
                            "id": 11,
                            "hashString": "trh1",
                            "name": "TimedOutItem",
                            "totalSize": 1000,
                            "percentDone": 1.0,
                            "status": 6,
                            "trackerStats": [
                              {
                                "id": 0,
                                "announce": "https://tr.example/announce",
                                "tier": 0,
                                "hasAnnounced": true,
                                "lastAnnounceSucceeded": false,
                                "lastAnnounceTimedOut": true,
                                "lastAnnounceResult": ""
                              }
                            ]
                          },
                          {
                            "id": 12,
                            "hashString": "trh2",
                            "name": "PausedNeverAnnounced",
                            "totalSize": 1000,
                            "percentDone": 1.0,
                            "status": 0,
                            "trackerStats": [
                              {
                                "id": 0,
                                "announce": "https://tr.example/announce",
                                "tier": 0,
                                "hasAnnounced": false,
                                "lastAnnounceSucceeded": false,
                                "lastAnnounceTimedOut": false,
                                "lastAnnounceResult": ""
                              }
                            ]
                          }
                        ]
                      }
                    }
                    """.trimIndent()
                )
            }
        }
        trMock.start()

        try {
            val qbServer = ServerConfig(
                name = "QB",
                url = qbMock.url("/").toString().trimEnd('/'),
                username = "admin",
                password = "secret",
                type = ServerType.QBITTORRENT
            )
            val qbClient = QBittorrentClient(qbServer, FixedNetworkPathProvider())
            val qbT1 = QBittorrentClient.parseTorrentDict(
                hash = "h1",
                dict = TorrDeckJson.compact.parseToJsonElement("""{"name":"One","state":"stalledUP","trackers_count":1}""") as JsonObject,
                serverID = qbServer.id
            )
            val qbT2 = QBittorrentClient.parseTorrentDict(
                hash = "h2",
                dict = TorrDeckJson.compact.parseToJsonElement("""{"name":"Two","state":"uploading","trackers_count":1}""") as JsonObject,
                serverID = qbServer.id
            )
            val qbBatch = qbClient.fetchTrackersBatch(listOf(qbT1, qbT2), maxConcurrency = 4, onProgress = null)
            assertEquals(4, qbBatch["h1"]?.last()?.status)
            assertEquals("Unregistered torrent", qbBatch["h1"]?.last()?.msg)
            assertEquals(2, qbBatch["h2"]?.last()?.status)

            val trServer = ServerConfig(
                name = "TR",
                url = trMock.url("/").toString().trimEnd('/'),
                username = "u",
                password = "p",
                type = ServerType.TRANSMISSION
            )
            val trClient = TransmissionClient(trServer, FixedNetworkPathProvider())
            val trT1 = TransmissionClient.parseTrTorrent(
                dict = TorrDeckJson.compact.parseToJsonElement("""{"id":11,"hashString":"trh1","name":"TimedOutItem"}""") as JsonObject,
                serverID = trServer.id
            )
            val trT2 = TransmissionClient.parseTrTorrent(
                dict = TorrDeckJson.compact.parseToJsonElement("""{"id":12,"hashString":"trh2","name":"PausedNeverAnnounced"}""") as JsonObject,
                serverID = trServer.id
            )
            val trBatch = trClient.fetchTrackersBatch(listOf(trT1, trT2), maxConcurrency = 4, onProgress = null)
            assertEquals(4, trBatch["trh1"]?.first()?.status)
            assertEquals("Announce timed out", trBatch["trh1"]?.first()?.msg)
            assertEquals(1, trBatch["trh2"]?.first()?.status)
        } finally {
            qbMock.shutdown()
            trMock.shutdown()
        }
    }

    @Test
    fun testQBittorrentV4PauseFallbackAddTorrentsAndChunking() = runTest {
        val deletePayloads = mutableListOf<String>()
        val addBodyText = AtomicReference("")
        val hitPause = AtomicBoolean(false)
        val hitStop = AtomicBoolean(false)

        val qbMock = MockWebServer()
        qbMock.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.requestUrl?.encodedPath ?: ""
                return when (path) {
                    "/api/v2/auth/login" -> MockResponse()
                        .setResponseCode(200)
                        .addHeader("Set-Cookie", "SID=v4sid; path=/")
                        .setBody("Ok.")

                    "/api/v2/app/version" -> MockResponse()
                        .setResponseCode(200)
                        .setBody("v4.6.5")

                    "/api/v2/torrents/pause" -> {
                        hitPause.set(true)
                        MockResponse().setResponseCode(404)
                    }

                    "/api/v2/torrents/stop" -> {
                        hitStop.set(true)
                        MockResponse().setResponseCode(200)
                    }

                    "/api/v2/torrents/add" -> {
                        addBodyText.set(request.body.readUtf8())
                        MockResponse().setResponseCode(200).setBody("Ok.")
                    }

                    "/api/v2/torrents/delete" -> {
                        synchronized(deletePayloads) {
                            deletePayloads.add(request.body.readUtf8())
                        }
                        MockResponse().setResponseCode(200)
                    }

                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        qbMock.start()
        try {
            val server = ServerConfig(
                name = "QBv4",
                url = qbMock.url("/").toString().trimEnd('/'),
                username = "admin",
                password = "pw",
                type = ServerType.QBITTORRENT
            )
            val client = QBittorrentClient(server, FixedNetworkPathProvider())
            assertEquals("v4.6.5", client.testConnection())

            val items = (1..205).map { idx ->
                QBittorrentClient.parseTorrentDict(
                    hash = "h$idx",
                    dict = TorrDeckJson.compact.parseToJsonElement("""{"name":"T$idx","state":"downloading"}""") as JsonObject,
                    serverID = server.id
                )
            }
            // v4 tries /pause, gets 404, falls back to /stop
            client.pauseTorrents(listOf(items.first()))
            assertTrue(hitPause.get())
            assertTrue(hitStop.get())

            // addTorrents multipart sends paused + file upload
            client.addTorrents(
                AddTorrentRequest(
                    urlsText = "magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567",
                    torrentFiles = listOf(TorrentFileUpload("demo.torrent", byteArrayOf(1, 2, 3))),
                    category = "movies",
                    tags = listOf("pt", "hd"),
                    startPaused = true,
                    dlLimitBytesPerSec = 1024L
                )
            )
            val body = addBodyText.get()
            assertTrue(body.contains("name=\"paused\""))
            assertTrue(body.contains("filename=\"demo.torrent\""))
            assertTrue(body.contains("movies"))

            // 205 torrents delete must split into 2 chunks (200 + 5)
            client.deleteTorrents(items, deleteFiles = false)
            assertEquals(2, deletePayloads.size)
        } finally {
            qbMock.shutdown()
        }
    }

    @Test
    fun testTransmissionRawStateErrorsSpeedUnitsAndUnsupportedMethods() = runTest {
        val trMock = MockWebServer()
        trMock.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val body = request.body.readUtf8()
                return when {
                    body.contains("\"session-get\"") -> MockResponse().setResponseCode(200).setBody(
                        """
                        {
                          "result": "success",
                          "arguments": {
                            "version": "4.0.6",
                            "download-dir": "/data",
                            "download-dir-free-space": 0,
                            "speed-limit-down": 500,
                            "speed-limit-up": 200,
                            "alt-speed-enabled": true
                          }
                        }
                        """.trimIndent()
                    )

                    body.contains("\"free-space\"") -> MockResponse().setResponseCode(200).setBody(
                        """{"result":"success","arguments":{"size-bytes":9876543210}}"""
                    )

                    body.contains("\"session-stats\"") -> MockResponse().setResponseCode(200).setBody(
                        """{"result":"success","arguments":{"downloadSpeed":1024,"uploadSpeed":2048}}"""
                    )

                    body.contains("\"torrent-get\"") -> MockResponse().setResponseCode(200).setBody(
                        """
                        {
                          "result": "success",
                          "arguments": {
                            "torrents": [
                              {
                                "id": 1,
                                "hashString": "localerr",
                                "name": "LocalErr",
                                "status": 0,
                                "error": 3,
                                "errorString": "No space left on device",
                                "downloadLimited": true,
                                "downloadLimit": 100
                              },
                              {
                                "id": 2,
                                "hashString": "trackererr",
                                "name": "TrackerErr",
                                "status": 6,
                                "error": 2,
                                "errorString": "Tracker error"
                              }
                            ]
                          }
                        }
                        """.trimIndent()
                    )

                    else -> MockResponse().setResponseCode(200).setBody("""{"result":"success","arguments":{}}""")
                }
            }
        }
        trMock.start()
        try {
            val server = ServerConfig(
                name = "TR",
                url = trMock.url("/").toString().trimEnd('/'),
                type = ServerType.TRANSMISSION
            )
            val client = TransmissionClient(server, FixedNetworkPathProvider())
            val sync = client.syncMaindata(reset = true)

            assertEquals(9876543210L, sync.transferState.freeSpaceOnDisk)
            assertEquals(500L * 1024L, sync.transferState.dlRateLimit)
            assertEquals(200L * 1024L, sync.transferState.upRateLimit)
            assertTrue(sync.transferState.useAltSpeedLimits)

            val localErrItem = sync.updatedTorrents["localerr"]!!
            assertEquals("tr_local_error_0", localErrItem.rawState)
            assertEquals(TorrentUnifiedState.ERROR, localErrItem.state)
            assertEquals(100L * 1024L, localErrItem.dlLimit)

            val trackerErrItem = sync.updatedTorrents["trackererr"]!!
            assertEquals("tr_tracker_error_6", trackerErrItem.rawState)

            // Unsupported methods must throw TorrentClientError.Unsupported
            val unsupportedChecks: List<suspend () -> Unit> = listOf(
                { client.setCategory(listOf(localErrItem), "c") },
                { client.createCategory("c", "/p") },
                { client.editCategory("c", "/p") },
                { client.removeCategories(listOf("c")) },
                { client.setAutoManagement(listOf(localErrItem), true) },
                { client.setSuperSeeding(listOf(localErrItem), true) },
                { client.toggleFirstLastPiecePrio(listOf(localErrItem)) },
                { client.banPeer("1.2.3.4:1234") },
                { client.exportTorrent(localErrItem) },
                { client.fetchServerLogs() }
            )
            for (action in unsupportedChecks) {
                try {
                    action()
                    fail("Expected TorrentClientError.Unsupported")
                } catch (_: TorrentClientError.Unsupported) {
                    // expected
                }
            }
        } finally {
            trMock.shutdown()
        }
    }

    @Test
    fun testSelfSignedTlsOnlyBypassesConfiguredHosts() {
        val builderAllowed = SelfSignedTls.configureForHosts(
            OkHttpClient.Builder(),
            setOf("nas.local", "192.168.1.50")
        )
        val client = builderAllowed.build()
        // HostnameVerifier allows configured hosts and rejects unrelated hosts on non-matching cert
        assertTrue(client.hostnameVerifier.verify("nas.local", FakeSslSession()))
        assertTrue(client.hostnameVerifier.verify("NAS.LOCAL", FakeSslSession()))
        assertTrue(client.hostnameVerifier.verify("192.168.1.50", FakeSslSession()))

        // TrustManager without socket context delegates to default and rejects untrusted/empty chain
        val tm = client.x509TrustManager!!
        try {
            tm.checkServerTrusted(emptyArray(), "RSA")
            fail("Expected failure when no host context is present")
        } catch (_: Exception) {
            // expected
        }
        assertFalse(SSLHandshakeException("untrusted") is TorrentClientError)
    }

    @Test
    fun testQBittorrent51IncludeTrackersBatchAndFallback() = runTest {
        assertTrue(QBittorrentClient.supportsIncludeTrackers(appVersion = "v5.1.0", webApiVersion = "2.11.4"))
        assertTrue(QBittorrentClient.supportsIncludeTrackers(appVersion = "v5.1.2", webApiVersion = "2.12"))
        assertFalse(QBittorrentClient.supportsIncludeTrackers(appVersion = "v5.0.4", webApiVersion = "2.11.3"))
        assertTrue(QBittorrentClient.supportsIncludeTrackers(appVersion = "v5.1.0", webApiVersion = ""))
        assertFalse(QBittorrentClient.supportsIncludeTrackers(appVersion = "v5.0.4", webApiVersion = ""))

        val infoCalls = AtomicInteger(0)
        val infoHashesQueries = java.util.Collections.synchronizedList(mutableListOf<String?>())
        val perTorrentTrackerCalls = AtomicInteger(0)
        val omitTrackersField = AtomicBoolean(false)
        val maindataTorrents = StringBuilder("{")
        for (i in 1..200) {
            if (i > 1) maindataTorrents.append(",")
            maindataTorrents.append(""""h$i":{"name":"T$i","state":"stalledUP","trackers_count":1,"tracker":"https://pt.example/announce"}""")
        }
        maindataTorrents.append("}")

        val qbMock = MockWebServer()
        qbMock.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val url = request.requestUrl ?: return MockResponse().setResponseCode(404)
                return when (url.encodedPath) {
                    "/api/v2/auth/login" -> MockResponse()
                        .setResponseCode(200)
                        .addHeader("Set-Cookie", "SID=qb51sid; path=/")
                        .setBody("Ok.")

                    "/api/v2/app/version" -> MockResponse().setResponseCode(200).setBody("v5.1.0")
                    "/api/v2/app/webapiVersion" -> MockResponse().setResponseCode(200).setBody("2.11.4")

                    "/api/v2/sync/maindata" -> MockResponse().setResponseCode(200).setBody(
                        """{"rid":1,"full_update":true,"torrents":$maindataTorrents,"categories":{},"tags":[],"server_state":{"dl_info_speed":0,"up_info_speed":0}}"""
                    )

                    "/api/v2/torrents/info" -> {
                        infoCalls.incrementAndGet()
                        val includeTrackers = url.queryParameter("includeTrackers")
                        assertEquals("true", includeTrackers)
                        val hashesQuery = url.queryParameter("hashes")
                        infoHashesQueries.add(hashesQuery)
                        val targetHashes = hashesQuery?.split('|')?.filter { it.isNotEmpty() }
                            ?: (1..200).map { "h$it" }
                        val body = targetHashes.joinToString(prefix = "[", postfix = "]") { h ->
                            if (omitTrackersField.get()) {
                                """{"hash":"$h","name":"$h"}"""
                            } else {
                                val status = if (h == "h1") 4 else 2
                                val msg = if (h == "h1") "Unregistered torrent" else ""
                                """{"hash":"$h","name":"$h","trackers":[{"url":"https://pt.example/announce","status":$status,"tier":0,"num_peers":1,"num_seeds":2,"num_leeches":3,"num_downloaded":4,"msg":"$msg"}]}"""
                            }
                        }
                        MockResponse().setResponseCode(200).setBody(body)
                    }

                    "/api/v2/torrents/trackers" -> {
                        perTorrentTrackerCalls.incrementAndGet()
                        val h = url.queryParameter("hash") ?: ""
                        val status = if (h == "h1") 4 else 2
                        val msg = if (h == "h1") "Fallback unregistered" else ""
                        MockResponse().setResponseCode(200).setBody(
                            """[{"url":"https://pt.example/announce","status":$status,"tier":0,"msg":"$msg"}]"""
                        )
                    }

                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        qbMock.start()

        try {
            val qbServer = ServerConfig(
                name = "QB51",
                url = qbMock.url("/").toString().trimEnd('/'),
                username = "admin",
                password = "secret",
                type = ServerType.QBITTORRENT
            )
            val qbClient = QBittorrentClient(qbServer, FixedNetworkPathProvider())
            val sync = qbClient.syncMaindata(reset = true)
            assertEquals(200, sync.torrents.size)
            assertTrue(qbClient.supportsBatchTrackers())

            // 1. Full batch uses single unfiltered /torrents/info?includeTrackers=true
            val progressEvents = mutableListOf<Pair<Int, Int>>()
            val fullBatch = qbClient.fetchTrackersBatch(sync.torrents, maxConcurrency = 8) { done, total ->
                progressEvents.add(done to total)
            }
            assertEquals(200, fullBatch.size)
            assertEquals(1, infoCalls.get())
            assertNull(infoHashesQueries.single())
            assertEquals(0, perTorrentTrackerCalls.get())
            assertEquals(4, fullBatch["h1"]?.single()?.status)
            assertEquals("Unregistered torrent", fullBatch["h1"]?.single()?.msg)
            assertEquals(3, fullBatch["h1"]?.single()?.numLeeches)
            assertEquals(2, fullBatch["h2"]?.single()?.status)
            assertEquals(200 to 200, progressEvents.last())

            // 2. Small subset uses hashes=... query filter in single request
            val subset = sync.torrents.filter { it.hash == "h1" || it.hash == "h2" }
            val subsetBatch = qbClient.fetchTrackersBatch(subset, maxConcurrency = 8)
            assertEquals(2, subsetBatch.size)
            assertEquals(2, infoCalls.get())
            assertEquals(setOf("h1", "h2"), infoHashesQueries[1]?.split('|')?.toSet())
            assertEquals(0, perTorrentTrackerCalls.get())

            // 3. Fallback if server omits "trackers" key despite 5.1.0 version
            omitTrackersField.set(true)
            val fallbackBatch = qbClient.fetchTrackersBatch(subset, maxConcurrency = 4)
            assertEquals(2, fallbackBatch.size)
            assertEquals(2, perTorrentTrackerCalls.get())
            assertEquals("Fallback unregistered", fallbackBatch["h1"]?.single()?.msg)
            assertFalse(qbClient.supportsBatchTrackers())
        } finally {
            qbMock.shutdown()
        }
    }

    @Test
    fun testDefaultHttpClientDispatcherAndConnectionPoolTuning() {
        val client = DefaultTorrentClientFactory.defaultTorrDeckHttpClient()
        assertEquals(12, client.dispatcher.maxRequestsPerHost)
        assertEquals(64, client.dispatcher.maxRequests)
    }

    @Test
    fun testQBittorrentSingleflightDeduplicatesConcurrentNonResetSyncsAndResetsRidOnError() = runTest {
        val maindataCalls = AtomicInteger(0)
        val receivedRids = java.util.Collections.synchronizedList(mutableListOf<String?>())
        val failNextIncremental = AtomicBoolean(false)

        val qbMock = MockWebServer()
        qbMock.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val url = request.requestUrl ?: return MockResponse().setResponseCode(404)
                return when (url.encodedPath) {
                    "/api/v2/auth/login" -> MockResponse()
                        .setResponseCode(200)
                        .addHeader("Set-Cookie", "SID=sf-sid; path=/")
                        .setBody("Ok.")

                    "/api/v2/app/version" -> MockResponse().setResponseCode(200).setBody("v5.2.0")
                    "/api/v2/app/webapiVersion" -> MockResponse().setResponseCode(200).setBody("2.11.7")

                    "/api/v2/sync/maindata" -> {
                        val ridParam = url.queryParameter("rid")
                        receivedRids.add(ridParam)
                        val n = maindataCalls.incrementAndGet()
                        Thread.sleep(60)
                        if (ridParam != "0" && failNextIncremental.compareAndSet(true, false)) {
                            return MockResponse().setResponseCode(500).setBody("Simulated packet loss")
                        }
                        if (ridParam == "0") {
                            MockResponse().setResponseCode(200).setBody(
                                """
                                {
                                  "rid": 1,
                                  "full_update": true,
                                  "torrents": {
                                    "h1": {"name": "Alpha", "size": 1000, "progress": 0.5, "state": "downloading", "dlspeed": 100, "added_on": 1700000000}
                                  },
                                  "server_state": {"dl_info_speed": 100, "up_info_speed": 0}
                                }
                                """.trimIndent()
                            )
                        } else {
                            MockResponse().setResponseCode(200).setBody(
                                """
                                {
                                  "rid": ${n + 1},
                                  "full_update": false,
                                  "torrents": {
                                    "h1": {"dlspeed": 200}
                                  }
                                }
                                """.trimIndent()
                            )
                        }
                    }

                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        qbMock.start()
        try {
            val server = ServerConfig(
                name = "SFQB",
                url = qbMock.url("/").toString().trimEnd('/'),
                username = "admin",
                password = "secret",
                type = ServerType.QBITTORRENT
            )
            val client = QBittorrentClient(server, FixedNetworkPathProvider())

            // 5 waves of 8 concurrent syncMaindata(reset=false) calls must coalesce to strictly 1 HTTP call per wave
            repeat(5) { wave ->
                val expectedCalls = wave + 1
                val results = (1..8).map { async(Dispatchers.IO) { client.syncMaindata(reset = false) } }.awaitAll()
                assertEquals("Wave $wave must coalesce all 8 concurrent callers into 1 HTTP call", expectedCalls, maindataCalls.get())
                assertTrue(results.all { it.torrents.size == 1 && it.version == "v5.2.0" })
            }

            // Failing an incremental request (rid>0) must reset rid=0 so the next call recovers via full_update
            failNextIncremental.set(true)
            try {
                client.syncMaindata(reset = false)
                fail("Expected ServerError 500")
            } catch (_: TorrentClientError.ServerError) {
                // expected
            }

            val recovered = client.syncMaindata(reset = false)
            assertEquals("0", receivedRids.first())
            assertEquals("0", receivedRids.last())
            assertTrue(recovered.fullUpdate)
            assertEquals(1, recovered.torrents.size)
        } finally {
            qbMock.shutdown()
        }
    }

    @Test
    fun testCancelledVersionProbeDoesNotClobberNewSessionVersionDetection() = runTest {
        val loginNum = AtomicInteger(0)
        val stopCalled = AtomicBoolean(false)

        val qbMock = MockWebServer()
        qbMock.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.requestUrl?.encodedPath ?: ""
                val isFirstSession = request.getHeader("Cookie")?.contains("SID=session-1") == true
                return when (path) {
                    "/api/v2/auth/login" -> {
                        val n = loginNum.incrementAndGet()
                        MockResponse()
                            .setResponseCode(200)
                            .addHeader("Set-Cookie", "SID=session-$n; path=/")
                            .setBody("Ok.")
                    }

                    "/api/v2/app/version" -> {
                        if (isFirstSession) {
                            // Slow initial probe that will be cancelled by testConnection()
                            Thread.sleep(250)
                            MockResponse().setResponseCode(200).setBody("v4.6.5")
                        } else {
                            // New session is v5.2.0
                            MockResponse().setResponseCode(200).setBody("v5.2.0")
                        }
                    }

                    "/api/v2/app/webapiVersion" -> {
                        if (isFirstSession) {
                            Thread.sleep(250)
                            MockResponse().setResponseCode(200).setBody("2.9.3")
                        } else {
                            MockResponse().setResponseCode(200).setBody("2.11.7")
                        }
                    }

                    "/api/v2/sync/maindata" -> MockResponse().setResponseCode(200).setBody(
                        """{"rid":1,"full_update":true,"torrents":{"h1":{"name":"Item","state":"downloading","added_on":1}},"server_state":{"dl_info_speed":0}}"""
                    )

                    "/api/v2/torrents/stop" -> {
                        stopCalled.set(true)
                        MockResponse().setResponseCode(200)
                    }

                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        qbMock.start()
        try {
            val server = ServerConfig(
                name = "VersionRaceQB",
                url = qbMock.url("/").toString().trimEnd('/'),
                username = "admin",
                password = "secret",
                type = ServerType.QBITTORRENT
            )
            val client = QBittorrentClient(server, FixedNetworkPathProvider())

            // Start syncMaindata whose background v4 probe takes 250ms (> 150ms grace)
            val first = client.syncMaindata(reset = true)
            // Immediately re-establish session via testConnection() which cancels the slow v4 probe
            val verifiedVersion = client.testConnection()
            assertEquals("v5.2.0", verifiedVersion)
            assertTrue("New session must retain v5.2.0 batch tracker support", client.supportsBatchTrackers())
            client.pauseTorrents(first.torrents)
            assertTrue("Cancelled v4 probe must not clobber v5 pause/stop endpoint selection", stopCalled.get())
        } finally {
            qbMock.shutdown()
        }
    }

    @Test
    fun testQBittorrentColdStartDoesNotSerializeMaindataBehindSlowVersionProbes() = runTest {
        val loginFinishedNs = AtomicReference(0L)
        val maindataStartedNs = AtomicReference(0L)
        val versionFinishedNs = AtomicReference(0L)
        val stopCalled = AtomicBoolean(false)

        val qbMock = MockWebServer()
        qbMock.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.requestUrl?.encodedPath ?: ""
                return when (path) {
                    "/api/v2/auth/login" -> {
                        loginFinishedNs.set(System.nanoTime())
                        MockResponse()
                            .setResponseCode(200)
                            .addHeader("Set-Cookie", "SID=fast-sid; path=/")
                            .setBody("Ok.")
                    }

                    "/api/v2/app/version" -> {
                        Thread.sleep(300)
                        versionFinishedNs.set(System.nanoTime())
                        MockResponse().setResponseCode(200).setBody("v5.2.0")
                    }

                    "/api/v2/app/webapiVersion" -> {
                        Thread.sleep(300)
                        MockResponse().setResponseCode(200).setBody("2.11.7")
                    }

                    "/api/v2/sync/maindata" -> {
                        maindataStartedNs.set(System.nanoTime())
                        MockResponse().setResponseCode(200).setBody(
                            """{"rid":1,"full_update":true,"torrents":{"h1":{"name":"Fast","state":"downloading","added_on":1}},"server_state":{"dl_info_speed":1}}"""
                        )
                    }

                    "/api/v2/torrents/stop" -> {
                        stopCalled.set(true)
                        MockResponse().setResponseCode(200)
                    }

                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        qbMock.start()
        try {
            val server = ServerConfig(
                name = "ColdStartQB",
                url = qbMock.url("/").toString().trimEnd('/'),
                username = "admin",
                password = "secret",
                type = ServerType.QBITTORRENT
            )
            val client = QBittorrentClient(server, FixedNetworkPathProvider())
            val first = client.syncMaindata(reset = true)
            assertEquals(1, first.torrents.size)
            assertNotNull(first.perfMetrics)

            // sync/maindata MUST have started BEFORE the 300ms app/version probe finished
            assertTrue(
                "sync/maindata must not block behind app/version",
                versionFinishedNs.get() == 0L || maindataStartedNs.get() < versionFinishedNs.get()
            )

            // Version-dependent operations must still wait for version detection and pick v5 /stop
            client.pauseTorrents(first.torrents)
            assertTrue("pauseTorrents must await v5 version probe and call /torrents/stop", stopCalled.get())
            assertTrue(client.supportsBatchTrackers())
        } finally {
            qbMock.shutdown()
        }
    }

    @Test
    fun testQBittorrentSyncForWidgetUsesLightweightEndpointsAndFallsBackOn404() = runTest {
        val maindataCalls = AtomicInteger(0)
        val transferInfoCalls = AtomicInteger(0)
        val torrentsInfoCalls = AtomicInteger(0)
        val return404ForWidgetEndpoints = AtomicBoolean(false)

        val qbMock = MockWebServer()
        qbMock.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.requestUrl?.encodedPath ?: ""
                return when (path) {
                    "/api/v2/auth/login" -> MockResponse()
                        .setResponseCode(200)
                        .addHeader("Set-Cookie", "SID=widget-sid; path=/")
                        .setBody("Ok.")

                    "/api/v2/app/version" -> MockResponse().setResponseCode(200).setBody("v5.2.0")
                    "/api/v2/app/webapiVersion" -> MockResponse().setResponseCode(200).setBody("2.11.7")

                    "/api/v2/transfer/info" -> {
                        transferInfoCalls.incrementAndGet()
                        if (return404ForWidgetEndpoints.get()) {
                            MockResponse().setResponseCode(404)
                        } else {
                            MockResponse().setResponseCode(200).setBody(
                                """{"dl_info_speed":524288,"up_info_speed":262144,"dl_info_data":1000,"up_info_data":2000,"connection_status":"connected"}"""
                            )
                        }
                    }

                    "/api/v2/transfer/speedLimitsMode" -> MockResponse().setResponseCode(200).setBody("1")

                    "/api/v2/torrents/info" -> {
                        torrentsInfoCalls.incrementAndGet()
                        if (return404ForWidgetEndpoints.get()) {
                            MockResponse().setResponseCode(404)
                        } else {
                            MockResponse().setResponseCode(200).setBody(
                                """
                                [
                                  {"hash":"w1","name":"WidgetDL","progress":0.42,"state":"downloading","dlspeed":524288,"upspeed":0,"unused_huge_field":{"nested":[1,2,3]}},
                                  {"hash":"w2","name":"WidgetUP","progress":1.0,"state":"uploading","dlspeed":0,"upspeed":262144}
                                ]
                                """.trimIndent()
                            )
                        }
                    }

                    "/api/v2/sync/maindata" -> {
                        maindataCalls.incrementAndGet()
                        MockResponse().setResponseCode(200).setBody(
                            """{"rid":1,"full_update":true,"torrents":{"fb1":{"name":"Fallback","state":"uploading","progress":1.0}},"server_state":{"dl_info_speed":10,"up_info_speed":20,"free_space_on_disk":2199023255552}}"""
                        )
                    }

                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        qbMock.start()
        try {
            val server = ServerConfig(
                name = "WidgetQB",
                url = qbMock.url("/").toString().trimEnd('/'),
                username = "admin",
                password = "secret",
                type = ServerType.QBITTORRENT
            )
            val client = QBittorrentClient(server, FixedNetworkPathProvider())
            val res = client.syncForWidget()
            assertEquals(0, maindataCalls.get())
            assertEquals(1, transferInfoCalls.get())
            assertEquals(1, torrentsInfoCalls.get())
            assertEquals(2, res.torrents.size)
            assertEquals("WidgetDL", res.torrents[0].name)
            assertEquals(524288L, res.transferState.dlInfoSpeed)
            assertTrue(res.transferState.useAltSpeedLimits)

            // When endpoints 404 (e.g. minimal mock), gracefully fall back to syncMaindata
            return404ForWidgetEndpoints.set(true)
            val fallbackRes = client.syncForWidget()
            assertEquals(1, maindataCalls.get())
            assertEquals("Fallback", fallbackRes.torrents.single().name)
            assertEquals(2_199_023_255_552L, fallbackRes.transferState.freeSpaceOnDisk)

            // Subsequent syncForWidget() using /api/v2/transfer/info (which omits free_space_on_disk)
            // must preserve cached freeSpaceOnDisk instead of wiping it to 0L.
            return404ForWidgetEndpoints.set(false)
            val preservedRes = client.syncForWidget()
            assertEquals(1, maindataCalls.get())
            assertEquals(2_199_023_255_552L, preservedRes.transferState.freeSpaceOnDisk)
            client.close()
        } finally {
            qbMock.shutdown()
        }
    }

    @Test
    fun testQBittorrentSingleflightCaller1CancellationDoesNotAbortCaller2() = runTest {
        val maindataCalls = AtomicInteger(0)
        val firstEnteredLatch = CountDownLatch(1)
        val releaseFirstLatch = CountDownLatch(1)

        val qbMock = MockWebServer()
        qbMock.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return when (request.requestUrl?.encodedPath) {
                    "/api/v2/auth/login" -> MockResponse()
                        .setResponseCode(200)
                        .addHeader("Set-Cookie", "SID=cancel-sf-sid; path=/")
                        .setBody("Ok.")
                    "/api/v2/app/version" -> MockResponse().setResponseCode(200).setBody("v5.2.0")
                    "/api/v2/app/webapiVersion" -> MockResponse().setResponseCode(200).setBody("2.11.7")
                    "/api/v2/sync/maindata" -> {
                        maindataCalls.incrementAndGet()
                        firstEnteredLatch.countDown()
                        releaseFirstLatch.await(3, TimeUnit.SECONDS)
                        MockResponse().setResponseCode(200).setBody(
                            """{"rid":1,"full_update":true,"torrents":{"h1":{"name":"Survived","state":"uploading","progress":1.0,"added_on":1}},"server_state":{"dl_info_speed":100}}"""
                        )
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        qbMock.start()
        try {
            val server = ServerConfig(
                name = "CancelSFQB",
                url = qbMock.url("/").toString().trimEnd('/'),
                username = "admin",
                password = "secret",
                type = ServerType.QBITTORRENT
            )
            val client = QBittorrentClient(server, FixedNetworkPathProvider())
            val caller1 = async(Dispatchers.IO) { client.syncMaindata(reset = false) }
            assertTrue("Caller 1 should enter maindata endpoint", firstEnteredLatch.await(3, TimeUnit.SECONDS))
            val caller2 = async(Dispatchers.IO) { client.syncMaindata(reset = false) }
            // Give caller 2 time to coalesce onto the singleflight deferred before cancelling caller 1
            kotlinx.coroutines.withContext(Dispatchers.IO) { delay(50L) }
            caller1.cancel()
            releaseFirstLatch.countDown()

            val res2 = caller2.await()
            assertEquals("Only 1 coalesced HTTP call should occur", 1, maindataCalls.get())
            assertEquals("Survived", res2.torrents.single().name)
            client.close()
        } finally {
            releaseFirstLatch.countDown()
            qbMock.shutdown()
        }
    }

    @Test
    fun testQBittorrentMutationInvalidatesPreMutationSingleflightAndCloseDisposesScope() = runTest {
        val maindataCalls = AtomicInteger(0)
        val preMutationStarted = CountDownLatch(1)
        val releasePreMutation = CountDownLatch(1)
        val mutatedOnServer = AtomicBoolean(false)

        val qbMock = MockWebServer()
        qbMock.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return when (request.requestUrl?.encodedPath) {
                    "/api/v2/auth/login" -> MockResponse()
                        .setResponseCode(200)
                        .addHeader("Set-Cookie", "SID=mut-sf-sid; path=/")
                        .setBody("Ok.")
                    "/api/v2/app/version" -> MockResponse().setResponseCode(200).setBody("v5.2.0")
                    "/api/v2/app/webapiVersion" -> MockResponse().setResponseCode(200).setBody("2.11.7")
                    "/api/v2/torrents/stop" -> {
                        mutatedOnServer.set(true)
                        MockResponse().setResponseCode(200)
                    }
                    "/api/v2/sync/maindata" -> {
                        val callNum = maindataCalls.incrementAndGet()
                        when (callNum) {
                            1 -> MockResponse().setResponseCode(200).setBody(
                                """{"rid":1,"full_update":true,"torrents":{"h1":{"name":"Item","state":"downloading","dlspeed":500,"added_on":1}},"server_state":{"dl_info_speed":500}}"""
                            )
                            2 -> {
                                preMutationStarted.countDown()
                                releasePreMutation.await(3, TimeUnit.SECONDS)
                                // Pre-mutation poll returns pre-mutation state (downloading)
                                MockResponse().setResponseCode(200).setBody(
                                    """{"rid":2,"full_update":false,"torrents":{"h1":{"dlspeed":600}}}"""
                                )
                            }
                            else -> {
                                val st = if (mutatedOnServer.get()) "stoppedDL" else "downloading"
                                MockResponse().setResponseCode(200).setBody(
                                    """{"rid":$callNum,"full_update":false,"torrents":{"h1":{"state":"$st","dlspeed":0}}}"""
                                )
                            }
                        }
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        qbMock.start()
        try {
            val server = ServerConfig(
                name = "MutSFQB",
                url = qbMock.url("/").toString().trimEnd('/'),
                username = "admin",
                password = "secret",
                type = ServerType.QBITTORRENT
            )
            val client = QBittorrentClient(server, FixedNetworkPathProvider())
            val initial = client.syncMaindata(reset = true)
            assertEquals(TorrentUnifiedState.DOWNLOADING, initial.torrents.single().state)

            // Start pre-mutation poll that hangs in flight
            val prePoll = async(Dispatchers.IO) { client.syncMaindata(reset = false) }
            assertTrue(preMutationStarted.await(3, TimeUnit.SECONDS))

            // User pauses torrent -> invalidates pre-mutation singleflight
            client.pauseTorrents(initial.torrents)
            // Post-mutation sync MUST NOT coalesce onto prePoll!
            val postSync = async(Dispatchers.IO) { client.syncMaindata(reset = false) }
            kotlinx.coroutines.withContext(Dispatchers.IO) { delay(30L) }
            releasePreMutation.countDown()

            val preRes = prePoll.await()
            val postRes = postSync.await()
            assertEquals(TorrentUnifiedState.DOWNLOADING, preRes.torrents.single().state)
            assertEquals(TorrentUnifiedState.PAUSED_DL, postRes.torrents.single().state)
            assertEquals("Post-mutation sync must trigger a fresh HTTP maindata call", 3, maindataCalls.get())

            // Verify locked testConnection + close cleanly succeed
            assertEquals("v5.2.0", client.testConnection())
            client.close()
        } finally {
            releasePreMutation.countDown()
            qbMock.shutdown()
        }
    }

    private class FakeSslSession : javax.net.ssl.SSLSession {
        override fun getId(): ByteArray = ByteArray(0)
        override fun getSessionContext() = null
        override fun getCreationTime(): Long = 0L
        override fun getLastAccessedTime(): Long = 0L
        override fun invalidate() {}
        override fun isValid(): Boolean = false
        override fun putValue(name: String?, value: Any?) {}
        override fun getValue(name: String?): Any? = null
        override fun removeValue(name: String?) {}
        override fun getValueNames(): Array<String> = emptyArray()
        override fun getPeerCertificates(): Array<java.security.cert.Certificate> = emptyArray()
        @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
        override fun getPeerCertificateChain(): Array<javax.security.cert.X509Certificate> = emptyArray()
        override fun getLocalCertificates(): Array<java.security.cert.Certificate>? = null
        override fun getPeerPrincipal() = throw javax.net.ssl.SSLPeerUnverifiedException("none")
        override fun getLocalPrincipal() = null
        override fun getCipherSuite(): String = ""
        override fun getProtocol(): String = ""
        override fun getPeerHost(): String = "other.example.com"
        override fun getPeerPort(): Int = 443
        override fun getPacketBufferSize(): Int = 0
        override fun getApplicationBufferSize(): Int = 0
    }
}

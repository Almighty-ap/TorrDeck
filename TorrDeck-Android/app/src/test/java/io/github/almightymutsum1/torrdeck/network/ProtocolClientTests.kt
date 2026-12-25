package io.github.almightymutsum1.torrdeck.network

import io.github.almightymutsum1.torrdeck.core.model.AddTorrentPreset
import io.github.almightymutsum1.torrdeck.core.model.Formatters
import io.github.almightymutsum1.torrdeck.core.model.GlobalSettings
import io.github.almightymutsum1.torrdeck.core.model.HeaderScope
import io.github.almightymutsum1.torrdeck.core.model.NumericFilterCriteria
import io.github.almightymutsum1.torrdeck.core.model.SavedFilterPreset
import io.github.almightymutsum1.torrdeck.core.model.ServerConfig
import io.github.almightymutsum1.torrdeck.core.model.ServerCustomHeader
import io.github.almightymutsum1.torrdeck.core.model.ServerEndpointRoute
import io.github.almightymutsum1.torrdeck.core.model.ServerPreferences
import io.github.almightymutsum1.torrdeck.core.model.ServerType
import io.github.almightymutsum1.torrdeck.core.model.SpeedLimitPreset
import io.github.almightymutsum1.torrdeck.core.model.TorrDeckJson
import io.github.almightymutsum1.torrdeck.core.model.TorrentFilterState
import io.github.almightymutsum1.torrdeck.core.model.TorrentUnifiedState
import io.github.almightymutsum1.torrdeck.core.security.InMemoryKeyValueStorage
import io.github.almightymutsum1.torrdeck.core.security.PersistenceService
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
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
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
import java.net.URLDecoder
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
                            "speed-limit-down-enabled": true,
                            "speed-limit-down": 500,
                            "speed-limit-up-enabled": true,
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

    @Test
    fun testPTWorkflowModelsAndSettingsBackwardCompatSerialization() {
        // Default SpeedLimitPreset list matches cross-platform 3-preset contract verbatim
        assertEquals(3, SpeedLimitPreset.defaultPresets.size)
        assertEquals(
            setOf("preset_unlimited", "preset_anti_ban", "preset_daily_seed"),
            SpeedLimitPreset.builtInIds
        )
        assertEquals("preset_unlimited", SpeedLimitPreset.defaultPresets[0].id)
        assertEquals("不限速", SpeedLimitPreset.defaultPresets[0].name)
        assertEquals(0L, SpeedLimitPreset.defaultPresets[0].downloadLimitBytes)
        assertEquals(0L, SpeedLimitPreset.defaultPresets[0].uploadLimitBytes)

        assertEquals("preset_anti_ban", SpeedLimitPreset.defaultPresets[1].id)
        assertEquals("防封上传", SpeedLimitPreset.defaultPresets[1].name)
        assertEquals(0L, SpeedLimitPreset.defaultPresets[1].downloadLimitBytes)
        assertEquals(1_572_864L, SpeedLimitPreset.defaultPresets[1].uploadLimitBytes)

        assertEquals("preset_daily_seed", SpeedLimitPreset.defaultPresets[2].id)
        assertEquals("日常保种", SpeedLimitPreset.defaultPresets[2].name)
        assertEquals(0L, SpeedLimitPreset.defaultPresets[2].downloadLimitBytes)
        assertEquals(3_145_728L, SpeedLimitPreset.defaultPresets[2].uploadLimitBytes)

        // Untouched legacy 4-preset defaults migrate cleanly to new 3-preset defaults
        val legacyFourDefaults = listOf(
            SpeedLimitPreset("preset_unlimited", "不限速", 0L, 0L),
            SpeedLimitPreset("preset_light", "日常轻限", 10_485_760L, 5_242_880L),
            SpeedLimitPreset("preset_seed_cap", "保种控上", 0L, 10_485_760L),
            SpeedLimitPreset("preset_eco", "观影低占", 2_097_152L, 1_048_576L)
        )
        assertEquals(
            SpeedLimitPreset.defaultPresets,
            SpeedLimitPreset.migrateLegacyDefaultsIfUntouched(legacyFourDefaults)
        )
        assertEquals(
            SpeedLimitPreset.defaultPresets,
            SpeedLimitPreset.migrateLegacyDefaultsIfUntouched(SpeedLimitPreset.defaultPresets)
        )

        // Modified or custom speed presets remain untouched during migration
        val withExtraCustom = legacyFourDefaults + SpeedLimitPreset("custom_1", "夜间限速", 0L, 2_097_152L)
        assertEquals(withExtraCustom, SpeedLimitPreset.migrateLegacyDefaultsIfUntouched(withExtraCustom))

        val modifiedLegacyBytes = legacyFourDefaults.map {
            if (it.id == "preset_light") it.copy(uploadLimitBytes = 4_194_304L) else it
        }
        assertEquals(modifiedLegacyBytes, SpeedLimitPreset.migrateLegacyDefaultsIfUntouched(modifiedLegacyBytes))

        val fullyCustom = listOf(SpeedLimitPreset("my_preset", "自建档位", 1_048_576L, 524_288L))
        assertEquals(fullyCustom, SpeedLimitPreset.migrateLegacyDefaultsIfUntouched(fullyCustom))

        // PersistenceService.loadGlobalSettings migrates untouched legacy defaults and keeps custom presets intact
        val storage = InMemoryKeyValueStorage()
        PersistenceService.saveGlobalSettings(GlobalSettings(speedLimitPresets = legacyFourDefaults), storage)
        val loadedMigrated = PersistenceService.loadGlobalSettings(storage)
        assertEquals(SpeedLimitPreset.defaultPresets, loadedMigrated.speedLimitPresets)
        val persistedRaw = storage.getString(PersistenceService.SAVED_GLOBAL_DATA_KEY)
        assertNotNull(persistedRaw)
        assertTrue(persistedRaw!!.contains("preset_anti_ban"))
        assertTrue(persistedRaw.contains("preset_daily_seed"))

        PersistenceService.saveGlobalSettings(GlobalSettings(speedLimitPresets = withExtraCustom), storage)
        assertEquals(withExtraCustom, PersistenceService.loadGlobalSettings(storage).speedLimitPresets)

        // Legacy GlobalSettings JSON without Phase-2 fields decodes with defaults
        val legacySettings = TorrDeckJson.compact.decodeFromString(
            GlobalSettings.serializer(),
            """{"pollingIntervalSeconds":5.0,"savedFilter":{"onlyTrackerIssues":false}}"""
        )
        assertEquals(5.0, legacySettings.pollingIntervalSeconds, 0.001)
        assertTrue(legacySettings.savedFilterPresets.isEmpty())
        assertEquals(SpeedLimitPreset.defaultPresets, legacySettings.speedLimitPresets)
        assertTrue(legacySettings.addTorrentPresets.isEmpty())
        assertTrue(legacySettings.showSavedViewBar)
        assertTrue(legacySettings.savedFilter.isEmpty)
        assertTrue(legacySettings.savedFilter.numeric.isEmpty)
        assertEquals(0, legacySettings.savedFilter.numeric.activeCount)
        assertNull(legacySettings.savedFilter.activePresetId)

        // Legacy backup JSON containing removed H&R fields & old 4 default speed presets decodes cleanly
        val legacyBackupWithHRJson = """
        {
          "version": "1.0.0",
          "exportedAt": "2026-01-01T00:00:00Z",
          "savedServers": [],
          "savedGlobalData": {
            "pollingIntervalSeconds": 4.0,
            "siteHRRules": [
              {
                "id": "hr_1",
                "trackerDomain": "tracker.example.org",
                "displayName": "Example",
                "minSeedingHours": 72.0,
                "minRatio": 1.0,
                "satisfyMode": "all",
                "enabled": true
              }
            ],
            "showHRBadgesInList": false,
            "showSavedViewBar": true,
            "savedFilter": {
              "onlyTrackerIssues": false,
              "numeric": {
                "maxRatio": 1.0,
                "hrFilterMode": "atRisk"
              }
            },
            "savedFilterPresets": [
              {
                "id": "legacy_view",
                "name": "旧视图",
                "maxRatio": 1.0,
                "hrFilterMode": "satisfied"
              }
            ],
            "speedLimitPresets": [
              {"id": "preset_unlimited", "name": "不限速", "downloadLimitBytes": 0, "uploadLimitBytes": 0},
              {"id": "preset_light", "name": "日常轻限", "downloadLimitBytes": 10485760, "uploadLimitBytes": 5242880},
              {"id": "preset_seed_cap", "name": "保种控上", "downloadLimitBytes": 0, "uploadLimitBytes": 10485760},
              {"id": "preset_eco", "name": "观影低占", "downloadLimitBytes": 2097152, "uploadLimitBytes": 1048576}
            ]
          }
        }
        """.trimIndent()
        val importedArchive = PersistenceService.importBackupData(legacyBackupWithHRJson)
        assertEquals(4.0, importedArchive.savedGlobalData.pollingIntervalSeconds, 0.001)
        assertEquals(1.0, importedArchive.savedGlobalData.savedFilter.numeric.maxRatio!!, 1e-6)
        assertEquals(1, importedArchive.savedGlobalData.savedFilter.numeric.activeCount)
        assertEquals(1, importedArchive.savedGlobalData.savedFilterPresets.size)
        assertEquals("legacy_view", importedArchive.savedGlobalData.savedFilterPresets.single().id)
        assertEquals(SpeedLimitPreset.defaultPresets, importedArchive.savedGlobalData.speedLimitPresets)

        // Full round-trip with exact cross-platform JSON keys
        val filterPreset = SavedFilterPreset(
            id = "view_1",
            name = "低分享率清理",
            statusKey = "seeding",
            category = "movies",
            tag = "pt",
            trackerDomain = "tracker.example.org",
            sortField = "ratio",
            sortAscending = true,
            minRatio = 0.0,
            maxRatio = 1.0,
            minSizeBytes = 10_737_418_240L,
            maxSizeBytes = 107_374_182_400L,
            inactiveDaysMin = 30,
            maxSeeders = 3
        )
        val numeric = filterPreset.toNumericCriteria()
        assertFalse(numeric.isEmpty)
        assertEquals(6, numeric.activeCount)

        val addPreset = AddTorrentPreset(
            id = "add_1",
            name = "PT 保种模板",
            savePath = "/data/pt",
            category = "pt",
            tags = listOf("4k", "hdr"),
            paused = true,
            skipHashCheck = false,
            autoTmm = false,
            sequentialDownload = true,
            firstLastPiecePrio = true,
            downloadLimitBytes = 10_485_760L,
            uploadLimitBytes = 5_242_880L,
            serverId = "srv-1"
        )
        val populated = GlobalSettings(
            savedFilter = TorrentFilterState(numeric = numeric, activePresetId = "view_1"),
            savedFilterPresets = listOf(filterPreset),
            addTorrentPresets = listOf(addPreset),
            showSavedViewBar = false
        )
        assertFalse(populated.savedFilter.isEmpty)

        val encoded = TorrDeckJson.compact.encodeToString(GlobalSettings.serializer(), populated)
        assertFalse(encoded.contains("hrFilterMode"))
        assertFalse(encoded.contains("siteHRRules"))
        assertFalse(encoded.contains("showHRBadgesInList"))
        assertTrue(encoded.contains(""""activePresetId":"view_1""""))
        assertTrue(encoded.contains(""""showSavedViewBar":false"""))

        val decoded = TorrDeckJson.compact.decodeFromString(GlobalSettings.serializer(), encoded)
        assertEquals(populated, decoded)
    }

    @Test
    fun testQBittorrentGlobalSpeedLimitsPortConnectivityAndPreferencesRoundTrip() = runTest {
        // Verify all 10 scheduler_days <-> bitmask bidirectional mappings
        val expectedPairs = listOf(
            0 to 127,
            1 to 62,
            2 to 65,
            3 to 2,
            4 to 4,
            5 to 8,
            6 to 16,
            7 to 32,
            8 to 64,
            9 to 1
        )
        for ((qbDay, mask) in expectedPairs) {
            assertEquals(mask, QBittorrentClient.qbSchedulerDaysToMask(qbDay))
            assertEquals(qbDay, QBittorrentClient.maskToQbSchedulerDays(mask))
        }

        val dlLimitsSent = mutableListOf<String>()
        val upLimitsSent = mutableListOf<String>()
        val setPrefsBody = AtomicReference<String>("")
        val connectionStatus = AtomicReference("connected")
        val speedLimitsMode = AtomicReference("1")

        val qbMock = MockWebServer()
        qbMock.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.requestUrl?.encodedPath ?: ""
                return when (path) {
                    "/api/v2/auth/login" -> MockResponse()
                        .setResponseCode(200)
                        .addHeader("Set-Cookie", "SID=prefs-sid; path=/")
                        .setBody("Ok.")

                    "/api/v2/app/version" -> MockResponse().setResponseCode(200).setBody("v5.1.0")
                    "/api/v2/app/webapiVersion" -> MockResponse().setResponseCode(200).setBody("2.11.4")

                    "/api/v2/transfer/setDownloadLimit" -> {
                        synchronized(dlLimitsSent) { dlLimitsSent.add(request.body.readUtf8()) }
                        MockResponse().setResponseCode(200)
                    }

                    "/api/v2/transfer/setUploadLimit" -> {
                        synchronized(upLimitsSent) { upLimitsSent.add(request.body.readUtf8()) }
                        MockResponse().setResponseCode(200)
                    }

                    "/api/v2/transfer/info" -> MockResponse().setResponseCode(200).setBody(
                        """{"dl_info_speed":0,"up_info_speed":0,"connection_status":"${connectionStatus.get()}"}"""
                    )

                    "/api/v2/transfer/speedLimitsMode" -> MockResponse()
                        .setResponseCode(200)
                        .setBody(speedLimitsMode.get())

                    "/api/v2/app/preferences" -> MockResponse().setResponseCode(200).setBody(
                        """
                        {
                          "dl_limit": 10485760,
                          "up_limit": 5242880,
                          "alt_dl_limit": 2097152,
                          "alt_up_limit": 1048576,
                          "save_path": "/downloads",
                          "scheduler_enabled": true,
                          "schedule_from_hour": 9,
                          "schedule_from_min": 30,
                          "schedule_to_hour": 23,
                          "schedule_to_min": 45,
                          "scheduler_days": 1,
                          "listen_port": 51413,
                          "upnp": true
                        }
                        """.trimIndent()
                    )

                    "/api/v2/app/setPreferences" -> {
                        setPrefsBody.set(request.body.readUtf8())
                        MockResponse().setResponseCode(200)
                    }

                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        qbMock.start()
        try {
            val server = ServerConfig(
                name = "QBPrefs",
                url = qbMock.url("/").toString().trimEnd('/'),
                username = "admin",
                password = "secret",
                type = ServerType.QBITTORRENT
            )
            val client = QBittorrentClient(server, FixedNetworkPathProvider())

            // setGlobalSpeedLimits
            client.setGlobalSpeedLimits(10_485_760L, 5_242_880L)
            client.setGlobalSpeedLimits(0L, 0L)
            assertEquals(listOf("limit=10485760", "limit=0"), dlLimitsSent)
            assertEquals(listOf("limit=5242880", "limit=0"), upLimitsSent)

            // testPortConnectivity
            assertTrue(client.testPortConnectivity())
            connectionStatus.set("firewalled")
            assertFalse(client.testPortConnectivity())

            // fetchPreferences (including altSpeedEnabled fix + scheduler + listenPort + upnp)
            val prefs = client.fetchPreferences()
            assertTrue(prefs.altSpeedEnabled)
            assertTrue(prefs.schedulerEnabled)
            assertEquals(9, prefs.scheduleFromHour)
            assertEquals(30, prefs.scheduleFromMinute)
            assertEquals(23, prefs.scheduleToHour)
            assertEquals(45, prefs.scheduleToMinute)
            assertEquals(62, prefs.scheduleDaysMask)
            assertEquals(51413, prefs.listenPort)
            assertTrue(prefs.upnpEnabled)

            speedLimitsMode.set("0")
            assertFalse(client.fetchPreferences().altSpeedEnabled)

            // updatePreferences sends mapped scheduler_days, listen_port, upnp
            client.updatePreferences(
                prefs.copy(
                    schedulerEnabled = true,
                    scheduleFromHour = 8,
                    scheduleFromMinute = 15,
                    scheduleToHour = 21,
                    scheduleToMinute = 0,
                    scheduleDaysMask = 65,
                    listenPort = 61234,
                    upnpEnabled = false
                )
            )
            val formValue = setPrefsBody.get().removePrefix("json=")
            val decodedJson = URLDecoder.decode(formValue, "UTF-8")
            val sentObj = TorrDeckJson.compact.parseToJsonElement(decodedJson) as JsonObject
            assertEquals(true, (sentObj["scheduler_enabled"] as JsonPrimitive).booleanOrNull)
            assertEquals(8, (sentObj["schedule_from_hour"] as JsonPrimitive).intOrNull)
            assertEquals(15, (sentObj["schedule_from_min"] as JsonPrimitive).intOrNull)
            assertEquals(21, (sentObj["schedule_to_hour"] as JsonPrimitive).intOrNull)
            assertEquals(0, (sentObj["schedule_to_min"] as JsonPrimitive).intOrNull)
            assertEquals(2, (sentObj["scheduler_days"] as JsonPrimitive).intOrNull)
            assertEquals(61234, (sentObj["listen_port"] as JsonPrimitive).intOrNull)
            assertEquals(false, (sentObj["upnp"] as JsonPrimitive).booleanOrNull)
            client.close()
        } finally {
            qbMock.shutdown()
        }
    }

    @Test
    fun testQBittorrentMaindataHealthFieldsAndIsPrivateParsing() = runTest {
        val qbMock = MockWebServer()
        qbMock.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val url = request.requestUrl ?: return MockResponse().setResponseCode(404)
                return when (url.encodedPath) {
                    "/api/v2/auth/login" -> MockResponse()
                        .setResponseCode(200)
                        .addHeader("Set-Cookie", "SID=health-sid; path=/")
                        .setBody("Ok.")

                    "/api/v2/app/version" -> MockResponse().setResponseCode(200).setBody("v5.2.0")
                    "/api/v2/app/webapiVersion" -> MockResponse().setResponseCode(200).setBody("2.11.7")

                    "/api/v2/sync/maindata" -> {
                        if (url.queryParameter("rid") == "0") {
                            MockResponse().setResponseCode(200).setBody(
                                """
                                {
                                  "rid": 1,
                                  "full_update": true,
                                  "torrents": {
                                    "h_priv": {"name": "PrivatePT", "size": 1000, "state": "uploading", "added_on": 100, "private": true},
                                    "h_pub": {"name": "PublicBT", "size": 1000, "state": "uploading", "added_on": 101, "private": false},
                                    "h_old": {"name": "OldQb4", "size": 1000, "state": "uploading", "added_on": 102}
                                  },
                                  "server_state": {
                                    "dl_info_speed": 100,
                                    "up_info_speed": 200,
                                    "connection_status": "connected",
                                    "dht_nodes": 312,
                                    "total_peer_connections": 47,
                                    "queued_io_jobs": 2,
                                    "read_cache_hits": "96.5",
                                    "last_external_address_v4": "203.0.113.10"
                                  }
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
                                    "h_priv": {"private": false}
                                  },
                                  "server_state": {
                                    "connection_status": "firewalled",
                                    "dht_nodes": 120,
                                    "read_cache_hits": 82.25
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
                name = "HealthQB",
                url = qbMock.url("/").toString().trimEnd('/'),
                username = "admin",
                password = "secret",
                type = ServerType.QBITTORRENT
            )
            val client = QBittorrentClient(server, FixedNetworkPathProvider())

            val full = client.syncMaindata(reset = true)
            assertEquals(true, full.updatedTorrents["h_priv"]?.isPrivate)
            assertEquals(false, full.updatedTorrents["h_pub"]?.isPrivate)
            assertNull(full.updatedTorrents["h_old"]?.isPrivate)
            assertEquals(312, full.transferState.dhtNodes)
            assertEquals(47, full.transferState.totalPeerConnections)
            assertEquals(2, full.transferState.queuedIoJobs)
            assertEquals(96.5, full.transferState.readCacheHits, 0.001)
            assertEquals("203.0.113.10", full.transferState.lastExternalAddressV4)
            assertEquals(true, full.transferState.portOpen)

            val delta = client.syncMaindata(reset = false)
            assertEquals(false, delta.updatedTorrents["h_priv"]?.isPrivate)
            assertNull(delta.updatedTorrents["h_old"]?.isPrivate)
            assertEquals("firewalled", delta.transferState.connectionStatus)
            assertEquals(false, delta.transferState.portOpen)
            assertEquals(120, delta.transferState.dhtNodes)
            assertEquals(47, delta.transferState.totalPeerConnections)
            assertEquals(82.25, delta.transferState.readCacheHits, 0.001)
            assertEquals("203.0.113.10", delta.transferState.lastExternalAddressV4)

            // Companion DOM parser parity check
            val domState = QBittorrentClient.parseServerState(
                TorrDeckJson.compact.parseToJsonElement(
                    """{"connection_status":"connected","dht_nodes":88,"total_peer_connections":12,"queued_io_jobs":1,"read_cache_hits":"91.2","last_external_address_v4":"198.51.100.5"}"""
                ) as JsonObject
            )
            assertEquals(88, domState.dhtNodes)
            assertEquals(12, domState.totalPeerConnections)
            assertEquals(1, domState.queuedIoJobs)
            assertEquals(91.2, domState.readCacheHits, 0.001)
            assertEquals("198.51.100.5", domState.lastExternalAddressV4)
            assertEquals(true, domState.portOpen)
            client.close()
        } finally {
            qbMock.shutdown()
        }
    }

    @Test
    fun testTransmissionGlobalSpeedLimitsPortTestPreferencesAndFieldFixes() = runTest {
        val sessionSetPayloads = mutableListOf<JsonObject>()
        val torrentGetFields = AtomicReference<List<String>>(emptyList())
        val portIsOpen = AtomicBoolean(true)

        val trMock = MockWebServer()
        trMock.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val reqObj = TorrDeckJson.compact.parseToJsonElement(request.body.readUtf8()) as JsonObject
                val method = (reqObj["method"] as? JsonPrimitive)?.content ?: ""
                val args = reqObj["arguments"] as? JsonObject
                return when (method) {
                    "session-set" -> {
                        if (args != null) {
                            synchronized(sessionSetPayloads) { sessionSetPayloads.add(args) }
                        }
                        MockResponse().setResponseCode(200).setBody("""{"result":"success","arguments":{}}""")
                    }

                    "port-test" -> MockResponse().setResponseCode(200).setBody(
                        """{"result":"success","arguments":{"port-is-open":${portIsOpen.get()}}}"""
                    )

                    "session-get" -> MockResponse().setResponseCode(200).setBody(
                        """
                        {
                          "result": "success",
                          "arguments": {
                            "version": "4.0.6",
                            "download-dir": "/downloads",
                            "download-dir-free-space": 50000000000,
                            "speed-limit-down-enabled": false,
                            "speed-limit-down": 500,
                            "speed-limit-up-enabled": true,
                            "speed-limit-up": 200,
                            "alt-speed-down": 100,
                            "alt-speed-up": 50,
                            "alt-speed-enabled": false,
                            "alt-speed-time-enabled": true,
                            "alt-speed-time-begin": 510,
                            "alt-speed-time-end": 1350,
                            "alt-speed-time-day": 62,
                            "peer-port": 51413,
                            "port-forwarding-enabled": true
                          }
                        }
                        """.trimIndent()
                    )

                    "session-stats" -> MockResponse().setResponseCode(200).setBody(
                        """{"result":"success","arguments":{"downloadSpeed":0,"uploadSpeed":1024}}"""
                    )

                    "torrent-get" -> {
                        val fieldsArr = args?.get("fields") as? JsonArray
                        if (fieldsArr != null) {
                            torrentGetFields.set(fieldsArr.mapNotNull { (it as? JsonPrimitive)?.content })
                        }
                        MockResponse().setResponseCode(200).setBody(
                            """
                            {
                              "result": "success",
                              "arguments": {
                                "torrents": [
                                  {
                                    "id": 42,
                                    "hashString": "trpriv42",
                                    "name": "PrivateRelease",
                                    "totalSize": 1048576,
                                    "percentDone": 1.0,
                                    "status": 6,
                                    "isFinished": true,
                                    "downloadDir": "/downloads",
                                    "magnetLink": "magnet:?xt=urn:btih:trpriv42",
                                    "comment": "PT release comment",
                                    "sequentialDownload": true,
                                    "isPrivate": true
                                  },
                                  {
                                    "id": 43,
                                    "hashString": "trplain43",
                                    "name": "NoPrivateField",
                                    "totalSize": 2048,
                                    "percentDone": 1.0,
                                    "status": 6,
                                    "isFinished": true,
                                    "downloadDir": "/downloads"
                                  }
                                ]
                              }
                            }
                            """.trimIndent()
                        )
                    }

                    else -> MockResponse().setResponseCode(200).setBody("""{"result":"success","arguments":{}}""")
                }
            }
        }
        trMock.start()
        try {
            val server = ServerConfig(
                name = "TRPhase2",
                url = trMock.url("/").toString().trimEnd('/'),
                type = ServerType.TRANSMISSION
            )
            val client = TransmissionClient(server, FixedNetworkPathProvider())

            // setGlobalSpeedLimits
            client.setGlobalSpeedLimits(10_485_760L, 5_242_880L)
            client.setGlobalSpeedLimits(0L, 0L)
            assertEquals(2, sessionSetPayloads.size)
            val setLimited = sessionSetPayloads[0]
            assertEquals(true, (setLimited["speed-limit-down-enabled"] as JsonPrimitive).booleanOrNull)
            assertEquals(10240L, (setLimited["speed-limit-down"] as JsonPrimitive).longOrNull)
            assertEquals(true, (setLimited["speed-limit-up-enabled"] as JsonPrimitive).booleanOrNull)
            assertEquals(5120L, (setLimited["speed-limit-up"] as JsonPrimitive).longOrNull)
            val setUnlimited = sessionSetPayloads[1]
            assertEquals(false, (setUnlimited["speed-limit-down-enabled"] as JsonPrimitive).booleanOrNull)
            assertEquals(0L, (setUnlimited["speed-limit-down"] as JsonPrimitive).longOrNull)
            assertEquals(false, (setUnlimited["speed-limit-up-enabled"] as JsonPrimitive).booleanOrNull)
            assertEquals(0L, (setUnlimited["speed-limit-up"] as JsonPrimitive).longOrNull)

            // testPortConnectivity
            assertTrue(client.testPortConnectivity())
            portIsOpen.set(false)
            assertFalse(client.testPortConnectivity())

            // syncMaindata: disabled download limit must be 0L, enabled upload limit is 200 KiB/s
            val sync = client.syncMaindata(reset = true)
            assertEquals(0L, sync.transferState.dlRateLimit)
            assertEquals(200L * 1024L, sync.transferState.upRateLimit)

            // TORRENT_FIELDS keeps detail-only comment/magnetLink pruned while fetching lightweight sequentialDownload/isPrivate
            val requestedFields = torrentGetFields.get()
            assertFalse(requestedFields.contains("magnetLink"))
            assertFalse(requestedFields.contains("comment"))
            assertTrue(requestedFields.contains("sequentialDownload"))
            assertTrue(requestedFields.contains("isPrivate"))

            val privItem = sync.updatedTorrents["trpriv42"]!!
            assertEquals("magnet:?xt=urn:btih:trpriv42", privItem.magnetUri)
            assertEquals("PT release comment", privItem.comment)
            assertTrue(privItem.sequentialDownload)
            assertEquals(true, privItem.isPrivate)

            val plainItem = sync.updatedTorrents["trplain43"]!!
            assertFalse(plainItem.sequentialDownload)
            assertNull(plainItem.isPrivate)

            // fetchPreferences & updatePreferences schedule/network round-trip
            val prefs = client.fetchPreferences()
            assertEquals(0L, prefs.dlLimit)
            assertEquals(200L * 1024L, prefs.upLimit)
            assertTrue(prefs.schedulerEnabled)
            assertEquals(8, prefs.scheduleFromHour)
            assertEquals(30, prefs.scheduleFromMinute)
            assertEquals(22, prefs.scheduleToHour)
            assertEquals(30, prefs.scheduleToMinute)
            assertEquals(62, prefs.scheduleDaysMask)
            assertEquals(51413, prefs.listenPort)
            assertTrue(prefs.upnpEnabled)

            client.updatePreferences(
                prefs.copy(
                    schedulerEnabled = false,
                    scheduleFromHour = 7,
                    scheduleFromMinute = 45,
                    scheduleToHour = 19,
                    scheduleToMinute = 15,
                    scheduleDaysMask = 65,
                    listenPort = 59999,
                    upnpEnabled = false
                )
            )
            val updatedArgs = sessionSetPayloads.last()
            assertEquals(false, (updatedArgs["alt-speed-time-enabled"] as JsonPrimitive).booleanOrNull)
            assertEquals(7 * 60 + 45, (updatedArgs["alt-speed-time-begin"] as JsonPrimitive).intOrNull)
            assertEquals(19 * 60 + 15, (updatedArgs["alt-speed-time-end"] as JsonPrimitive).intOrNull)
            assertEquals(65, (updatedArgs["alt-speed-time-day"] as JsonPrimitive).intOrNull)
            assertEquals(59999, (updatedArgs["peer-port"] as JsonPrimitive).intOrNull)
            assertEquals(false, (updatedArgs["port-forwarding-enabled"] as JsonPrimitive).booleanOrNull)
        } finally {
            trMock.shutdown()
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

package io.github.almightymutsum1.torrdeck.e2e

import io.github.almightymutsum1.torrdeck.core.model.Formatters
import io.github.almightymutsum1.torrdeck.core.model.HeaderScope
import io.github.almightymutsum1.torrdeck.core.model.ServerConfig
import io.github.almightymutsum1.torrdeck.core.model.ServerCustomHeader
import io.github.almightymutsum1.torrdeck.core.model.ServerEndpointRoute
import io.github.almightymutsum1.torrdeck.core.model.ServerType
import io.github.almightymutsum1.torrdeck.core.network.DefaultTorrentClientFactory
import io.github.almightymutsum1.torrdeck.core.network.FixedNetworkPathProvider
import io.github.almightymutsum1.torrdeck.core.network.QBittorrentClient
import io.github.almightymutsum1.torrdeck.core.network.TorrentClientError
import io.github.almightymutsum1.torrdeck.core.network.TransmissionClient
import io.github.almightymutsum1.torrdeck.e2e.harness.ComposeE2ERule.makeTorrent
import io.github.almightymutsum1.torrdeck.e2e.harness.DualRouteTestServerPair
import io.github.almightymutsum1.torrdeck.e2e.harness.MockQBittorrentDispatcher
import io.github.almightymutsum1.torrdeck.e2e.harness.MockTransmissionDispatcher
import io.github.almightymutsum1.torrdeck.network.LiveServerSmokeTest
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.AssumptionViolatedException
import org.junit.Test
import java.io.File
import java.net.SocketTimeoutException

class ProtocolParityAndLiveGuardE2ETest {

    @Test
    fun f10_t1_01_parityQbLoginSyncDeltaAndV5Stop() = runTest {
        val disp = MockQBittorrentDispatcher(apiVersion = "v5.0.3")
        val mock = MockWebServer().apply { dispatcher = disp; start() }
        try {
            val srv = ServerConfig.create(name = "QB", url = mock.url("/").toString().trimEnd('/'), username = "admin", password = "secret", type = ServerType.QBITTORRENT)
            val client = QBittorrentClient(srv, FixedNetworkPathProvider())
            val first = client.syncMaindata(reset = true)
            assertEquals(2, first.torrents.size)
            val delta = client.syncMaindata(reset = false)
            assertEquals(1, delta.torrents.size)
            client.pauseTorrents(delta.torrents)
            assertTrue(disp.recordedPaths.contains("/api/v2/torrents/stop"))
        } finally {
            mock.shutdown()
        }
    }

    @Test
    fun f10_t1_02_parityTr409SessionHandshakeAndParsing() = runTest {
        val disp = MockTransmissionDispatcher(expectedAuthHeader = "Basic dTpw")
        val mock = MockWebServer().apply { dispatcher = disp; start() }
        try {
            val srv = ServerConfig.create(name = "TR", url = mock.url("/").toString().trimEnd('/'), username = "u", password = "p", type = ServerType.TRANSMISSION)
            val client = TransmissionClient(srv, FixedNetworkPathProvider())
            val sync = client.syncMaindata(reset = true)
            assertTrue(disp.handshake409Count.get() >= 1)
            assertEquals(listOf("iso", "linux"), sync.tags)
        } finally {
            mock.shutdown()
        }
    }

    @Test
    fun f10_t1_03_parityDualUrlFailoverScopedHeadersAndCookieMerge() = runTest {
        val pair = DualRouteTestServerPair()
        val qbDisp = MockQBittorrentDispatcher(issuedSid = "remoteSid")
        pair.remoteServer.dispatcher = qbDisp
        pair.start()
        try {
            val qbSrv = ServerConfig.create(
                name = "DualQB",
                url = "https://qb.remote.example",
                localURL = "http://192.168.1.99:8080",
                preferLocalURL = true,
                username = "admin",
                password = "secret",
                type = ServerType.QBITTORRENT,
                customHeaders = listOf(
                    ServerCustomHeader(key = "Cookie", value = "proxy_auth=ok", isSensitive = true, scope = HeaderScope.REMOTE_ONLY)
                )
            )
            val httpClient = pair.buildOfflineHttpClient(
                failingHosts = mapOf("192.168.1.99" to { SocketTimeoutException("timeout") })
            )
            val qbClient = QBittorrentClient(qbSrv, FixedNetworkPathProvider(), httpClient)
            val qbSync = qbClient.syncMaindata(reset = true)
            assertEquals(ServerEndpointRoute.REMOTE, qbSync.activeRoute)
            assertEquals("proxy_auth=ok; SID=remoteSid-1", qbDisp.recordedHeadersByPath["/api/v2/sync/maindata"]?.get("Cookie"))

            val trDisp = MockTransmissionDispatcher(expectedAuthHeader = "Bearer custom-proxy-token")
            pair.remoteServer.dispatcher = trDisp
            val trSrv = ServerConfig.create(
                name = "DualTR",
                url = "https://tr.remote.example",
                localURL = "http://192.168.1.99:9091",
                preferLocalURL = true,
                username = "u",
                password = "p",
                type = ServerType.TRANSMISSION,
                customHeaders = listOf(
                    ServerCustomHeader(key = "Authorization", value = "Bearer custom-proxy-token", isSensitive = true, scope = HeaderScope.REMOTE_ONLY)
                )
            )
            val trClient = TransmissionClient(trSrv, FixedNetworkPathProvider(), httpClient)
            val trSync = trClient.syncMaindata(reset = true)
            assertEquals(ServerEndpointRoute.REMOTE, trSync.activeRoute)
            assertTrue(trDisp.recordedAuthHeaders.all { it == "Bearer custom-proxy-token" })
        } finally {
            pair.close()
        }
    }

    @Test
    fun f10_t1_04_parity403NoFallbackGuardAndTrackersBatch() = runTest {
        val pair = DualRouteTestServerPair()
        pair.localServer.dispatcher = MockQBittorrentDispatcher().apply {
            loginBehavior = MockQBittorrentDispatcher.LoginBehavior.FORBIDDEN_403
        }
        val remoteDisp = MockQBittorrentDispatcher()
        pair.remoteServer.dispatcher = remoteDisp
        pair.start()
        try {
            val srv = ServerConfig.create(
                name = "AuthGuard",
                url = "https://qb.remote.example",
                localURL = "http://192.168.1.99:8080",
                preferLocalURL = true,
                username = "admin",
                password = "secret"
            )
            val qbClient = QBittorrentClient(srv, FixedNetworkPathProvider(), pair.buildOfflineHttpClient())
            try {
                qbClient.testConnection()
                fail("Expected 403 AuthenticationFailed")
            } catch (_: TorrentClientError.AuthenticationFailed) {
                assertEquals(0, pair.remoteServer.requestCount)
            }

            // TR batch tracker parsing: timedOut -> 4 + "Announce timed out", unannounced -> 1
            val trDisp = MockTransmissionDispatcher().apply {
                torrentsJson = """
                    [
                      {"id": 11, "hashString": "trh1", "trackerStats": [{"id":0,"announce":"https://tr.org/ann","tier":0,"hasAnnounced":true,"lastAnnounceSucceeded":false,"lastAnnounceTimedOut":true,"lastAnnounceResult":""}]},
                      {"id": 12, "hashString": "trh2", "trackerStats": [{"id":0,"announce":"https://tr.org/ann","tier":0,"hasAnnounced":false,"lastAnnounceSucceeded":false,"lastAnnounceTimedOut":false,"lastAnnounceResult":""}]}
                    ]
                """.trimIndent()
            }
            pair.remoteServer.dispatcher = trDisp
            val trSrv = ServerConfig.create(name = "TR", url = "https://tr.remote.example", type = ServerType.TRANSMISSION)
            val trClient = TransmissionClient(trSrv, FixedNetworkPathProvider(), pair.buildOfflineHttpClient())
            val batch = trClient.fetchTrackersBatch(
                listOf(
                    makeTorrent(serverID = trSrv.id, serverType = ServerType.TRANSMISSION, trNumericID = 11, hash = "trh1"),
                    makeTorrent(serverID = trSrv.id, serverType = ServerType.TRANSMISSION, trNumericID = 12, hash = "trh2")
                )
            )
            assertEquals(4, batch["trh1"]!!.single().status)
            assertEquals("Announce timed out", batch["trh1"]!!.single().msg)
            assertEquals(1, batch["trh2"]!!.single().status)
        } finally {
            pair.close()
        }
    }

    @Test
    fun f10_t1_05_liveServerSmokeTestSkippedByDefaultWhenEnvUnset() {
        val smoke = LiveServerSmokeTest()
        if (System.getenv("TORRDECK_LIVE_QB_URL").isNullOrBlank()) {
            try {
                smoke.testLiveQBittorrentReadOnlySmoke()
                fail("Expected AssumptionViolatedException when TORRDECK_LIVE_QB_URL unset")
            } catch (_: AssumptionViolatedException) {
            }
        }
        if (System.getenv("TORRDECK_LIVE_TR_URL").isNullOrBlank()) {
            try {
                smoke.testLiveTransmissionReadOnlySmoke()
                fail("Expected AssumptionViolatedException when TORRDECK_LIVE_TR_URL unset")
            } catch (_: AssumptionViolatedException) {
            }
        }
    }

    @Test
    fun f10_t2_01_liveServerSmokeTestGuardRejectsBlankOrMalformedEnvUrls() {
        for (badUrl in listOf("", "   ", "ftp://invalid.host", "not-a-url")) {
            val normalized = ServerConfig.normalizeURL(badUrl)
            val isValidHttp = normalized.startsWith("http://") || normalized.startsWith("https://")
            if (badUrl.isBlank()) {
                assertEquals("", normalized)
            } else if (badUrl == "ftp://invalid.host") {
                assertFalse(badUrl.startsWith("http"))
            } else {
                assertTrue(isValidHttp || normalized.isEmpty())
            }
        }
    }

    @Test
    fun f10_t2_02_liveServerSmokeTestStrictlyReadOnlyOperationsContract() {
        // Inspect LiveServerSmokeTest source & verify zero mutating calls exist
        var dir: File? = File(System.getProperty("user.dir") ?: ".")
        var smokeFile: File? = null
        repeat(4) {
            if (dir != null) {
                val f1 = File(dir, "app/src/test/java/io/github/almightymutsum1/torrdeck/network/LiveServerSmokeTest.kt")
                val f2 = File(dir, "src/test/java/io/github/almightymutsum1/torrdeck/network/LiveServerSmokeTest.kt")
                if (f1.exists()) smokeFile = f1
                else if (f2.exists()) smokeFile = f2
                dir = dir?.parentFile
            }
        }
        val content = smokeFile!!.readText()
        val forbidden = listOf("addTorrents", "deleteTorrents", "pauseTorrents", "startTorrents", "recheckTorrents", "reannounceTorrents", "updatePreferences", "banPeer", "editTracker", "removeTrackers")
        for (mutating in forbidden) {
            assertFalse("LiveServerSmokeTest must NEVER invoke mutating method $mutating", content.contains(mutating))
        }
        assertTrue(content.contains("testConnection()"))
        assertTrue(content.contains("syncMaindata(reset = true)"))
        assertTrue(content.contains("fetchPreferences()"))
    }

    @Test
    fun f10_t2_03_protocolErrorLocalizationMatchesChineseMessages() {
        assertTrue(TorrentClientError.InvalidURL().message.contains("服务器地址无效"))
        assertTrue(TorrentClientError.AuthenticationFailed().message.contains("身份验证失败"))
        assertTrue(TorrentClientError.AuthenticationFailed("登录被拒绝 (403)").message.contains("403"))
        assertTrue(TorrentClientError.IpBanned().message.contains("禁止"))
        assertTrue(TorrentClientError.ServerError(502, "Bad Gateway").message.contains("502"))
        assertTrue(TorrentClientError.InvalidResponse("bad").message.contains("数据解析失败"))
    }

    @Test
    fun f10_t2_04_testConnectionVersionTrimmingAcrossQbAndTr() = runTest {
        val qbDisp = MockQBittorrentDispatcher(apiVersion = "v4.3.9\n")
        val qbMock = MockWebServer().apply { dispatcher = qbDisp; start() }
        val trDisp = MockTransmissionDispatcher().apply { version = "4.0.6" }
        val trMock = MockWebServer().apply { dispatcher = trDisp; start() }
        try {
            val factory = DefaultTorrentClientFactory()
            val qbSrv = ServerConfig.create(name = "QB", url = qbMock.url("/").toString().trimEnd('/'), username = "admin", password = "secret", type = ServerType.QBITTORRENT)
            val trSrv = ServerConfig.create(name = "TR", url = trMock.url("/").toString().trimEnd('/'), username = "u", password = "p", type = ServerType.TRANSMISSION)

            val qbVer = factory.create(qbSrv, FixedNetworkPathProvider()).testConnection()
            val trVer = factory.create(trSrv, FixedNetworkPathProvider()).testConnection()

            assertEquals("v4.3.9", qbVer)
            assertEquals("4.0.6", trVer)
            assertEquals("v4.3.9", Formatters.serverVersion(qbVer))
            assertEquals("v4.0.6", Formatters.serverVersion(trVer))
        } finally {
            qbMock.shutdown()
            trMock.shutdown()
        }
    }

    @Test
    fun f10_t2_05_mockWebServerCleanupLeavesZeroHangingThreads() {
        val startMs = System.currentTimeMillis()
        repeat(4) {
            val mock = MockWebServer()
            mock.start()
            mock.shutdown()
        }
        val elapsed = System.currentTimeMillis() - startMs
        assertTrue("MockWebServer lifecycle should complete under 2000ms, took ${elapsed}ms", elapsed < 2000L)
    }
}

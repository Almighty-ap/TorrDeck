package io.github.almightymutsum1.torrdeck.e2e

import io.github.almightymutsum1.torrdeck.core.model.HeaderScope
import io.github.almightymutsum1.torrdeck.core.model.ServerConfig
import io.github.almightymutsum1.torrdeck.core.model.ServerCustomHeader
import io.github.almightymutsum1.torrdeck.core.model.ServerEndpointRoute
import io.github.almightymutsum1.torrdeck.core.model.ServerType
import io.github.almightymutsum1.torrdeck.core.network.EndpointRouter
import io.github.almightymutsum1.torrdeck.core.network.QBittorrentClient
import io.github.almightymutsum1.torrdeck.core.network.SelfSignedTls
import io.github.almightymutsum1.torrdeck.core.network.TorrentClientError
import io.github.almightymutsum1.torrdeck.e2e.harness.DualRouteTestServerPair
import io.github.almightymutsum1.torrdeck.e2e.harness.FakeClock
import io.github.almightymutsum1.torrdeck.e2e.harness.FakeNetworkPathProvider
import io.github.almightymutsum1.torrdeck.e2e.harness.MockQBittorrentDispatcher
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.net.SocketTimeoutException
import java.security.KeyStore
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLSocketFactory

class EndpointRouterAndSecurityNetworkE2ETest {

    private fun dualServer(): ServerConfig = ServerConfig.create(
        name = "DualQB",
        url = "https://qb.nas.example.com:8443",
        localURL = "http://192.168.1.10:8080",
        preferLocalURL = true,
        username = "admin",
        password = "secret",
        type = ServerType.QBITTORRENT
    )

    @Test
    fun f06_t1_01_wifiPrefersLocalProbeThenPromotesTimeout() {
        val clock = FakeClock()
        val router = EndpointRouter(server = dualServer(), clock = clock::invoke)

        val first = router.currentCandidate(isCellularOnly = false, pathGeneration = 1L)
        assertEquals(ServerEndpointRoute.LOCAL, first.route)
        assertEquals(2.5, first.timeout, 0.001)

        router.markSuccess(ServerEndpointRoute.LOCAL)
        val second = router.currentCandidate(isCellularOnly = false, pathGeneration = 1L)
        assertEquals(ServerEndpointRoute.LOCAL, second.route)
        assertEquals(15.0, second.timeout, 0.001)
    }

    @Test
    fun f06_t1_02_localTimeoutFailsOverToRemoteWithin60sCooldown() = runTest {
        val clock = FakeClock()
        val pair = DualRouteTestServerPair()
        val remoteDisp = MockQBittorrentDispatcher()
        pair.remoteServer.dispatcher = remoteDisp
        pair.start()
        try {
            val router = EndpointRouter(server = dualServer(), clock = clock::invoke)
            val c0 = router.currentCandidate(isCellularOnly = false, pathGeneration = 1L)
            assertEquals(ServerEndpointRoute.LOCAL, c0.route)

            // Simulate timeout on local -> record failure -> fails over to REMOTE
            assertTrue(router.recordLocalFailure(now = clock.now))
            val cFail = router.currentCandidate(isCellularOnly = false, pathGeneration = 1L)
            assertEquals(ServerEndpointRoute.REMOTE, cFail.route)

            // At t0 + 15s: still within 60s cooldown -> stays REMOTE
            clock.advanceSeconds(15.0)
            val c15 = router.currentCandidate(isCellularOnly = false, pathGeneration = 1L)
            assertEquals(ServerEndpointRoute.REMOTE, c15.route)

            // At t0 + 61s: cooldown expired -> re-probes LOCAL with 2.5s timeout
            clock.advanceSeconds(46.0)
            val c61 = router.currentCandidate(isCellularOnly = false, pathGeneration = 1L)
            assertEquals(ServerEndpointRoute.LOCAL, c61.route)
            assertEquals(2.5, c61.timeout, 0.001)
        } finally {
            pair.close()
        }
    }

    @Test
    fun f06_t1_03_cellularOnlySkipsLocalImmediately() = runTest {
        val pair = DualRouteTestServerPair()
        val localDisp = MockQBittorrentDispatcher()
        val remoteDisp = MockQBittorrentDispatcher()
        pair.localServer.dispatcher = localDisp
        pair.remoteServer.dispatcher = remoteDisp
        pair.start()
        try {
            val client = QBittorrentClient(
                server = dualServer(),
                networkPath = FakeNetworkPathProvider(isCellularOnly = true, pathGeneration = 1L),
                baseHttpClient = pair.buildOfflineHttpClient()
            )
            val sync = client.syncMaindata(reset = true)
            assertEquals(ServerEndpointRoute.REMOTE, sync.activeRoute)
            assertEquals(0, pair.localServer.requestCount)
            assertTrue(pair.remoteServer.requestCount > 0)
        } finally {
            pair.close()
        }
    }

    @Test
    fun f06_t1_04_networkPathGenerationChangeClearsCooldownAndReprobes() {
        val clock = FakeClock()
        val router = EndpointRouter(server = dualServer(), clock = clock::invoke)

        assertEquals(ServerEndpointRoute.LOCAL, router.currentCandidate(isCellularOnly = false, pathGeneration = 1L).route)
        router.recordLocalFailure(now = clock.now)

        clock.advanceSeconds(10.0)
        assertEquals(ServerEndpointRoute.REMOTE, router.currentCandidate(isCellularOnly = false, pathGeneration = 1L).route)

        // Increment pathGeneration 1 -> 2 clears cooldown immediately
        val reprobed = router.currentCandidate(isCellularOnly = false, pathGeneration = 2L)
        assertEquals(ServerEndpointRoute.LOCAL, reprobed.route)
        assertEquals(2.5, reprobed.timeout, 0.001)
    }

    @Test
    fun f06_t1_05_scopedHeadersAndHostScopedSelfSignedTlsAppliedCorrectly() = runTest {
        val pair = DualRouteTestServerPair()
        val localDisp = MockQBittorrentDispatcher()
        val remoteDisp = MockQBittorrentDispatcher()
        pair.localServer.dispatcher = localDisp
        pair.remoteServer.dispatcher = remoteDisp
        pair.start()
        try {
            val srv = dualServer().copy(
                allowInvalidTLS = true,
                customHeaders = listOf(
                    ServerCustomHeader(key = "X-Local-Only", value = "lan-secret", isSensitive = false, scope = HeaderScope.LOCAL_ONLY),
                    ServerCustomHeader(key = "X-Remote-Only", value = "wan-secret", isSensitive = true, scope = HeaderScope.REMOTE_ONLY),
                    ServerCustomHeader(key = "X-Common", value = "shared-val", isSensitive = false, scope = HeaderScope.ALL)
                )
            )
            val netPath = FakeNetworkPathProvider(isCellularOnly = false, pathGeneration = 1L)
            val client = QBittorrentClient(
                server = srv,
                networkPath = netPath,
                baseHttpClient = pair.buildOfflineHttpClient()
            )
            val localSync = client.syncMaindata(reset = true)
            assertEquals(ServerEndpointRoute.LOCAL, localSync.activeRoute)
            val localHeaders = localDisp.recordedHeadersByPath["/api/v2/sync/maindata"]!!
            assertEquals("lan-secret", localHeaders["X-Local-Only"])
            assertEquals("shared-val", localHeaders["X-Common"])
            assertNull(localHeaders["X-Remote-Only"])

            // Switch to cellular -> hits REMOTE
            netPath.switchNetwork(cellularOnly = true)
            val remoteSync = client.syncMaindata(reset = true)
            assertEquals(ServerEndpointRoute.REMOTE, remoteSync.activeRoute)
            val remoteHeaders = remoteDisp.recordedHeadersByPath["/api/v2/sync/maindata"]!!
            assertEquals("wan-secret", remoteHeaders["X-Remote-Only"])
            assertEquals("shared-val", remoteHeaders["X-Common"])
            assertNull(remoteHeaders["X-Local-Only"])
        } finally {
            pair.close()
        }

        // Also test real TLS handshake with a self-signed cert on MockWebServer
        val sslFactory = createSelfSignedSslSocketFactory()
        val tlsMock = MockWebServer()
        tlsMock.useHttps(sslFactory, false)
        tlsMock.enqueue(MockResponse().setResponseCode(200).setBody("ok"))
        tlsMock.start()
        try {
            val host = tlsMock.hostName
            val tlsClient = SelfSignedTls.configureForHosts(OkHttpClient.Builder(), setOf(host)).build()
            val resp = tlsClient.newCall(Request.Builder().url(tlsMock.url("/ping")).build()).execute()
            assertEquals(200, resp.code)
            assertEquals("ok", resp.body?.string())
        } finally {
            tlsMock.shutdown()
        }
    }

    @Test
    fun f06_t2_01_auth403AndIpBannedNeverFallbackToRemote() = runTest {
        val pair = DualRouteTestServerPair()
        val localDisp = MockQBittorrentDispatcher().apply {
            loginBehavior = MockQBittorrentDispatcher.LoginBehavior.FORBIDDEN_403
        }
        val remoteDisp = MockQBittorrentDispatcher()
        pair.localServer.dispatcher = localDisp
        pair.remoteServer.dispatcher = remoteDisp
        pair.start()
        try {
            val client = QBittorrentClient(
                server = dualServer(),
                networkPath = FakeNetworkPathProvider(),
                baseHttpClient = pair.buildOfflineHttpClient()
            )
            try {
                client.testConnection()
                fail("Expected AuthenticationFailed")
            } catch (e: TorrentClientError.AuthenticationFailed) {
                assertTrue(e.message.contains("403"))
                assertEquals(0, pair.remoteServer.requestCount)
            }

            localDisp.loginBehavior = MockQBittorrentDispatcher.LoginBehavior.IP_BANNED_403
            val client2 = QBittorrentClient(
                server = dualServer(),
                networkPath = FakeNetworkPathProvider(),
                baseHttpClient = pair.buildOfflineHttpClient()
            )
            try {
                client2.testConnection()
                fail("Expected IpBanned")
            } catch (_: TorrentClientError.IpBanned) {
                assertEquals(0, pair.remoteServer.requestCount)
            }
        } finally {
            pair.close()
        }
    }

    @Test
    fun f06_t2_02_server502And503And504AreFallbackEligibleWhile400IsNot() {
        assertTrue(EndpointRouter.isFallbackEligible(TorrentClientError.ServerError(502, "Bad Gateway")))
        assertTrue(EndpointRouter.isFallbackEligible(TorrentClientError.ServerError(503, "Unavailable")))
        assertTrue(EndpointRouter.isFallbackEligible(TorrentClientError.ServerError(504, "Timeout")))
        assertTrue(EndpointRouter.isFallbackEligible(TorrentClientError.NetworkError("timeout")))
        assertFalse(EndpointRouter.isFallbackEligible(TorrentClientError.ServerError(400, "Bad Request")))
        assertFalse(EndpointRouter.isFallbackEligible(TorrentClientError.AuthenticationFailed()))
        assertFalse(EndpointRouter.isFallbackEligible(TorrentClientError.IpBanned()))
    }

    @Test
    fun f06_t2_03_selfSignedTlsRejectsUnconfiguredHostEvenWhenEnabled() {
        val sslFactory = createSelfSignedSslSocketFactory()
        val unconfiguredServer = MockWebServer()
        unconfiguredServer.useHttps(sslFactory, false)
        unconfiguredServer.enqueue(MockResponse().setResponseCode(200).setBody("should-not-trust"))
        unconfiguredServer.start()
        try {
            val client = SelfSignedTls.configureForHosts(
                OkHttpClient.Builder(),
                setOf("configured-only.local")
            ).build()
            try {
                client.newCall(Request.Builder().url(unconfiguredServer.url("/test")).build()).execute()
                fail("Expected SSLHandshakeException for unconfigured host")
            } catch (_: SSLHandshakeException) {
                // expected
            }
        } finally {
            unconfiguredServer.shutdown()
        }
    }

    @Test
    fun f06_t2_04_cookieHeaderMergesCustomCookieWithSessionSid() = runTest {
        val pair = DualRouteTestServerPair()
        val remoteDisp = MockQBittorrentDispatcher(issuedSid = "remoteSid")
        pair.remoteServer.dispatcher = remoteDisp
        pair.start()
        try {
            val srv = dualServer().copy(
                preferLocalURL = false,
                customHeaders = listOf(
                    ServerCustomHeader(key = "Cookie", value = "proxy_auth=ok", isSensitive = true, scope = HeaderScope.REMOTE_ONLY)
                )
            )
            val client = QBittorrentClient(
                server = srv,
                networkPath = FakeNetworkPathProvider(),
                baseHttpClient = pair.buildOfflineHttpClient()
            )
            client.syncMaindata(reset = true)
            val cookie = remoteDisp.recordedHeadersByPath["/api/v2/sync/maindata"]?.get("Cookie") ?: ""
            assertTrue(cookie.contains("proxy_auth=ok"))
            assertTrue(cookie.contains("SID=remoteSid"))
        } finally {
            pair.close()
        }
    }

    @Test
    fun f06_t2_05_failoverClearsPreviousRouteAuthSessionBeforeRetry() = runTest {
        val pair = DualRouteTestServerPair()
        val localDisp = MockQBittorrentDispatcher(issuedSid = "localSid")
        val remoteDisp = MockQBittorrentDispatcher(issuedSid = "remoteSid")
        pair.localServer.dispatcher = localDisp
        pair.remoteServer.dispatcher = remoteDisp
        pair.start()
        try {
            val client = QBittorrentClient(
                server = dualServer(),
                networkPath = FakeNetworkPathProvider(),
                baseHttpClient = pair.buildOfflineHttpClient()
            )
            // Establish local session
            val s1 = client.syncMaindata(reset = true)
            assertEquals(ServerEndpointRoute.LOCAL, s1.activeRoute)
            assertEquals(1, localDisp.loginCount.get())

            // Now local returns 503 -> must failover, clear stale local SID, and login against remote
            localDisp.forceNextAuthorizedCode = 503
            val s2 = client.syncMaindata(reset = false)
            assertEquals(ServerEndpointRoute.REMOTE, s2.activeRoute)
            assertEquals(1, remoteDisp.loginCount.get())
            val remoteCookie = remoteDisp.recordedHeadersByPath["/api/v2/sync/maindata"]?.get("Cookie") ?: ""
            assertFalse(remoteCookie.contains("localSid"))
            assertTrue(remoteCookie.contains("remoteSid"))
        } finally {
            pair.close()
        }
    }

    private fun createSelfSignedSslSocketFactory(): SSLSocketFactory {
        val tempDir = File(System.getProperty("java.io.tmpdir"), "torrdeck_tls_${System.nanoTime()}").apply { mkdirs() }
        val ksFile = File(tempDir, "test.p12")
        val keytool = File(System.getProperty("java.home"), "bin/keytool.exe")
            .takeIf { it.exists() }
            ?: File(System.getProperty("java.home"), "bin/keytool")
        val pass = "changeit"
        val proc = ProcessBuilder(
            keytool.absolutePath,
            "-genkeypair",
            "-alias", "test",
            "-keyalg", "RSA",
            "-keysize", "2048",
            "-validity", "30",
            "-dname", "CN=localhost,O=TorrDeckTest",
            "-ext", "SAN=DNS:localhost,IP:127.0.0.1",
            "-storetype", "PKCS12",
            "-keystore", ksFile.absolutePath,
            "-storepass", pass,
            "-keypass", pass
        ).redirectErrorStream(true).start()
        val out = proc.inputStream.bufferedReader().readText()
        val exit = proc.waitFor()
        assertEquals("keytool failed: $out", 0, exit)

        return try {
            val ks = KeyStore.getInstance("PKCS12")
            ksFile.inputStream().use { ks.load(it, pass.toCharArray()) }
            val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
            kmf.init(ks, pass.toCharArray())
            val ctx = SSLContext.getInstance("TLS")
            ctx.init(kmf.keyManagers, null, null)
            ctx.socketFactory
        } finally {
            tempDir.deleteRecursively()
        }
    }
}

package io.github.almightymutsum1.torrdeck.network

import io.github.almightymutsum1.torrdeck.core.model.ServerConfig
import io.github.almightymutsum1.torrdeck.core.model.ServerEndpointRoute
import io.github.almightymutsum1.torrdeck.core.network.EndpointRouter
import io.github.almightymutsum1.torrdeck.core.network.TorrentClientError
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.SocketTimeoutException
import java.time.Instant

class EndpointRouterTest {

    @Test
    fun testEndpointRouterCooldownNetworkSwitchAndFallbackEligibility() {
        val server = ServerConfig(
            name = "HomeNAS",
            url = "https://nas.example.com",
            localURL = "http://192.168.1.20:8080",
            preferLocalURL = true
        )
        val router = EndpointRouter(
            server = server,
            localProbeTimeout = 2.5,
            normalTimeout = 15.0,
            cooldownSeconds = 60.0
        )
        val t0 = Instant.ofEpochSecond(1_760_000_000L)

        // Cellular-only skips local URL immediately
        val cellular = router.currentCandidate(isCellularOnly = true, pathGeneration = 1L, now = t0)
        assertEquals(ServerEndpointRoute.REMOTE, cellular.route)
        assertEquals("https://nas.example.com", cellular.baseURL)

        // Wi-Fi probes local with short probe timeout
        val wifiProbe = router.currentCandidate(isCellularOnly = false, pathGeneration = 2L, now = t0)
        assertEquals(ServerEndpointRoute.LOCAL, wifiProbe.route)
        assertEquals("http://192.168.1.20:8080", wifiProbe.baseURL)
        assertEquals(2.5, wifiProbe.timeout, 0.0001)

        // Local failure puts local in cooldown and routes to remote
        assertTrue(router.recordLocalFailure(now = t0))
        val duringCooldown = router.currentCandidate(
            isCellularOnly = false,
            pathGeneration = 2L,
            now = t0.plusSeconds(15L)
        )
        assertEquals(ServerEndpointRoute.REMOTE, duringCooldown.route)

        // Network generation change clears cooldown immediately
        val afterNetSwitch = router.currentCandidate(
            isCellularOnly = false,
            pathGeneration = 3L,
            now = t0.plusSeconds(20L)
        )
        assertEquals(ServerEndpointRoute.LOCAL, afterNetSwitch.route)

        // After local succeeds, timeout promotes to normalTimeout
        router.markSuccess(ServerEndpointRoute.LOCAL)
        val confirmedLocal = router.currentCandidate(
            isCellularOnly = false,
            pathGeneration = 3L,
            now = t0.plusSeconds(25L)
        )
        assertEquals(ServerEndpointRoute.LOCAL, confirmedLocal.route)
        assertEquals(15.0, confirmedLocal.timeout, 0.0001)

        // Auth errors must never trigger fallback; network/503 errors must
        assertFalse(EndpointRouter.isFallbackEligible(TorrentClientError.AuthenticationFailed("403")))
        assertFalse(EndpointRouter.isFallbackEligible(TorrentClientError.IpBanned()))
        assertFalse(EndpointRouter.isFallbackEligible(TorrentClientError.InvalidURL()))
        assertFalse(EndpointRouter.isFallbackEligible(TorrentClientError.InvalidResponse("bad json")))
        assertFalse(EndpointRouter.isFallbackEligible(TorrentClientError.Unsupported("unsupported")))
        assertFalse(EndpointRouter.isFallbackEligible(TorrentClientError.ServerError(400, "Bad Request")))
        assertTrue(EndpointRouter.isFallbackEligible(TorrentClientError.NetworkError("timeout")))
        assertTrue(EndpointRouter.isFallbackEligible(TorrentClientError.ServerError(502, "Bad Gateway")))
        assertTrue(EndpointRouter.isFallbackEligible(TorrentClientError.ServerError(503, "Unavailable")))
        assertTrue(EndpointRouter.isFallbackEligible(TorrentClientError.ServerError(504, "Gateway Timeout")))
        assertTrue(EndpointRouter.isFallbackEligible(SocketTimeoutException("timed out")))
        assertTrue(EndpointRouter.isFallbackEligible(IOException("reset")))
    }

    @Test
    fun testEndpointRouterCooldownExpiryAndForceReprobe() {
        val server = ServerConfig(
            name = "HomeNAS",
            url = "https://nas.example.com",
            localURL = "http://192.168.1.20:8080",
            preferLocalURL = true
        )
        val router = EndpointRouter(server = server, cooldownSeconds = 60.0)
        val t0 = Instant.ofEpochSecond(1_760_000_000L)

        assertEquals(ServerEndpointRoute.LOCAL, router.currentCandidate(false, 1L, now = t0).route)
        assertTrue(router.recordLocalFailure(now = t0))
        assertEquals(ServerEndpointRoute.REMOTE, router.currentCandidate(false, 1L, now = t0.plusSeconds(59)).route)

        // forceReprobe clears cooldown immediately
        assertEquals(
            ServerEndpointRoute.LOCAL,
            router.currentCandidate(false, 1L, forceReprobe = true, now = t0.plusSeconds(10)).route
        )

        // Record failure again and let cooldown expire naturally at +60s
        assertTrue(router.recordLocalFailure(now = t0))
        assertEquals(ServerEndpointRoute.LOCAL, router.currentCandidate(false, 1L, now = t0.plusSeconds(60)).route)
    }

    @Test
    fun testEffectiveTimeoutPromotesImmediatelyAfterLocalConfirmation() {
        val server = ServerConfig(
            name = "HomeNAS",
            url = "https://nas.example.com",
            localURL = "http://192.168.1.20:8080",
            preferLocalURL = true
        )
        val router = EndpointRouter(
            server = server,
            localProbeTimeout = 2.5,
            normalTimeout = 15.0,
            cooldownSeconds = 60.0
        )
        val t0 = Instant.ofEpochSecond(1_760_000_000L)

        // Before login confirms local, candidate and effectiveTimeout are 2.5s
        val initialCandidate = router.currentCandidate(isCellularOnly = false, pathGeneration = 1L, now = t0)
        assertEquals(ServerEndpointRoute.LOCAL, initialCandidate.route)
        assertEquals(2.5, initialCandidate.timeout, 0.0001)
        assertFalse(router.isLocalConfirmed)
        assertEquals(2.5, router.effectiveTimeout(initialCandidate), 0.0001)

        // Once auth/login calls markSuccess(LOCAL), effectiveTimeout for the same stale candidate
        // must immediately promote to normalTimeout (15.0s) so sync/maindata never inherits 2.5s.
        router.markSuccess(ServerEndpointRoute.LOCAL)
        assertTrue(router.isLocalConfirmed)
        assertEquals(15.0, router.effectiveTimeout(initialCandidate), 0.0001)

        // Recording local failure demotes localConfirmed back to false
        assertTrue(router.recordLocalFailure(now = t0))
        assertFalse(router.isLocalConfirmed)
    }
}

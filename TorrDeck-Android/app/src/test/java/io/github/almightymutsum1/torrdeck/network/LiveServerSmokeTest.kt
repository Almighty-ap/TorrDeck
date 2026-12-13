package io.github.almightymutsum1.torrdeck.network

import io.github.almightymutsum1.torrdeck.core.model.ServerConfig
import io.github.almightymutsum1.torrdeck.core.model.ServerType
import io.github.almightymutsum1.torrdeck.core.network.DefaultTorrentClientFactory
import io.github.almightymutsum1.torrdeck.core.network.FixedNetworkPathProvider
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Strictly read-only, opt-in live connectivity smoke test.
 * Skipped cleanly by default unless TORRDECK_LIVE_QB_URL / TORRDECK_LIVE_TR_URL env vars are set.
 * NEVER adds, starts, pauses, edits, or deletes any torrent.
 */
class LiveServerSmokeTest {

    @Test
    fun testLiveQBittorrentReadOnlySmoke() = runTest {
        val url = System.getenv("TORRDECK_LIVE_QB_URL")?.trim().orEmpty()
        assumeTrue("TORRDECK_LIVE_QB_URL is unset; skipping live qBittorrent smoke test", url.isNotEmpty())

        val server = ServerConfig(
            name = "LiveQB",
            url = url,
            username = System.getenv("TORRDECK_LIVE_QB_USERNAME") ?: "",
            password = System.getenv("TORRDECK_LIVE_QB_PASSWORD") ?: "",
            type = ServerType.QBITTORRENT,
            allowInvalidTLS = System.getenv("TORRDECK_LIVE_ALLOW_INVALID_TLS") == "true"
        )
        val client = DefaultTorrentClientFactory().create(server, FixedNetworkPathProvider())
        val version = client.testConnection()
        assertTrue("Expected non-empty qBittorrent version", version.isNotBlank())
        val sync = client.syncMaindata(reset = true)
        assertTrue(sync.rid >= 0)
        client.fetchPreferences()
    }

    @Test
    fun testLiveTransmissionReadOnlySmoke() = runTest {
        val url = System.getenv("TORRDECK_LIVE_TR_URL")?.trim().orEmpty()
        assumeTrue("TORRDECK_LIVE_TR_URL is unset; skipping live Transmission smoke test", url.isNotEmpty())

        val server = ServerConfig(
            name = "LiveTR",
            url = url,
            username = System.getenv("TORRDECK_LIVE_TR_USERNAME") ?: "",
            password = System.getenv("TORRDECK_LIVE_TR_PASSWORD") ?: "",
            type = ServerType.TRANSMISSION,
            allowInvalidTLS = System.getenv("TORRDECK_LIVE_ALLOW_INVALID_TLS") == "true"
        )
        val client = DefaultTorrentClientFactory().create(server, FixedNetworkPathProvider())
        val version = client.testConnection()
        assertTrue("Expected non-empty Transmission version", version.isNotBlank())
        val sync = client.syncMaindata(reset = true)
        assertTrue(sync.fullUpdate)
        client.fetchPreferences()
    }
}

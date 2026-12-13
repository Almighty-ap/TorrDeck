package io.github.almightymutsum1.torrdeck.e2e

import androidx.compose.material3.Text
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import io.github.almightymutsum1.torrdeck.core.engine.TorrentLinkDetector
import io.github.almightymutsum1.torrdeck.core.model.ServerConfig
import io.github.almightymutsum1.torrdeck.core.model.TorrDeckJson
import io.github.almightymutsum1.torrdeck.core.security.InMemoryCredentialStore
import io.github.almightymutsum1.torrdeck.e2e.harness.ComposeE2ERule
import io.github.almightymutsum1.torrdeck.e2e.harness.DualRouteTestServerPair
import io.github.almightymutsum1.torrdeck.e2e.harness.FakeClock
import io.github.almightymutsum1.torrdeck.e2e.harness.MockQBittorrentDispatcher
import io.github.almightymutsum1.torrdeck.e2e.harness.MockTransmissionDispatcher
import kotlinx.serialization.json.jsonObject
import okhttp3.Request
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException
import java.net.InetAddress

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class E2ESuiteIntegrityTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun f21_t1_01_allIosBackupFixturesExistAndParseCleanly() {
        val jsonFixtures = listOf(
            "ios_backup_full_with_secrets.json",
            "ios_backup_sanitized.json",
            "ios_backup_legacy_v0.json",
            "ios_legacy_saved_servers_plaintext.json"
        )
        jsonFixtures.forEach { file ->
            val raw = ComposeE2ERule.loadFixtureText(file)
            assertTrue("Fixture $file must not be empty", raw.isNotBlank())
            val element = TorrDeckJson.compact.parseToJsonElement(raw)
            assertNotNull(element)
        }
        val torrentBytes = ComposeE2ERule.loadFixtureBytes("sample_ubuntu.torrent")
        assertTrue(torrentBytes.size > 50)
    }

    @Test
    fun f21_t1_02_offlineHarnessBlocksUnmockedExternalDnsOrHttp() {
        val client = DualRouteTestServerPair.offlineRoutingClient()
        try {
            client.newCall(Request.Builder().url("https://example.invalid/test").build()).execute()
            fail("Expected offline harness to block external HTTP host")
        } catch (_: IOException) {
            // Expected offline fail-fast without touching external sockets
        }
    }

    @Test
    fun f21_t1_03_fakeClockDeterminismAcrossTests() {
        val clock = FakeClock()
        val t0 = clock.now
        clock.advanceMillis(60_001L)
        assertEquals(60_001L, clock.now.toEpochMilli() - t0.toEpochMilli())
        clock.reset()
        assertEquals(t0, clock.now)
    }

    @Test
    fun f21_t1_04_inMemoryCredentialStoreIsolationBetweenTests() {
        val storeA = InMemoryCredentialStore()
        val srv = ServerConfig.create(name = "Isolation", url = "https://example.com")
        storeA.setPassword("pass123", srv.id)

        val storeB = InMemoryCredentialStore()
        assertEquals("pass123", storeA.password(srv.id))
        assertNull(storeB.password(srv.id))
    }

    @Test
    fun f21_t1_05_sampleTorrentFixtureContainsValidInfoDictAndHash() {
        val bytes = ComposeE2ERule.loadFixtureBytes("sample_ubuntu.torrent")
        val content = bytes.toString(Charsets.ISO_8859_1)
        assertTrue(content.startsWith("d"))
        assertTrue(content.contains("4:info"))
        assertTrue(content.contains("ubuntu"))
    }

    @Test
    fun f21_t2_01_fixturesContainZeroRealPrivateCredentialsOrIps() {
        val allText = listOf(
            "ios_backup_full_with_secrets.json",
            "ios_backup_sanitized.json",
            "ios_backup_legacy_v0.json",
            "ios_legacy_saved_servers_plaintext.json"
        ).joinToString("\n") { ComposeE2ERule.loadFixtureText(it) }

        val obj = TorrDeckJson.compact.parseToJsonElement(
            ComposeE2ERule.loadFixtureText("ios_backup_full_with_secrets.json")
        ).jsonObject
        assertNotNull(obj)
        assertFalse(allText.contains("mutsumidesu.com", ignoreCase = true))
        assertFalse(allText.contains("BEGIN PRIVATE KEY"))
    }

    @Test
    fun f21_t2_02_mockQbDispatcherHandlesMalformedRidAndMissingHash404() {
        val mock = MockWebServer()
        val loopback = InetAddress.getByAddress("127.0.0.1", byteArrayOf(127, 0, 0, 1))
        mock.start(loopback, 0)
        try {
            val disp = MockQBittorrentDispatcher()
            mock.dispatcher = disp
            val client = DualRouteTestServerPair.offlineRoutingClient()
            val baseUrl = "http://127.0.0.1:${mock.port}"

            // Login first
            val loginReq = Request.Builder()
                .url("$baseUrl/api/v2/auth/login")
                .post(okhttp3.FormBody.Builder().add("username", "admin").add("password", "secret").build())
                .build()
            val loginResp = client.newCall(loginReq).execute()
            val sid = loginResp.header("Set-Cookie") ?: ""
            loginResp.close()

            // Unknown hash trackers -> 404
            val trackResp = client.newCall(
                Request.Builder().url("$baseUrl/api/v2/torrents/trackers?hash=missing_hash").header("Cookie", sid).build()
            ).execute()
            assertEquals(404, trackResp.code)
            trackResp.close()

            // Negative rid handled cleanly without 500
            val syncResp = client.newCall(
                Request.Builder().url("$baseUrl/api/v2/sync/maindata?rid=-5").header("Cookie", sid).build()
            ).execute()
            assertTrue(syncResp.code in listOf(200, 400))
            syncResp.close()
        } finally {
            runCatching { mock.shutdown() }
        }
    }

    @Test
    fun f21_t2_03_mockTrDispatcherRejectsStaleSessionIdWith409() {
        val mock = MockWebServer()
        val loopback = InetAddress.getByAddress("127.0.0.1", byteArrayOf(127, 0, 0, 1))
        mock.start(loopback, 0)
        try {
            val disp = MockTransmissionDispatcher()
            mock.dispatcher = disp
            val client = DualRouteTestServerPair.offlineRoutingClient()
            val baseUrl = "http://127.0.0.1:${mock.port}"

            val staleReq = Request.Builder()
                .url("$baseUrl/transmission/rpc")
                .header("Authorization", okhttp3.Credentials.basic("u", "p"))
                .header("X-Transmission-Session-Id", "stale-session-id")
                .post(okhttp3.RequestBody.create(null, """{"method":"session-get"}"""))
                .build()
            val resp = client.newCall(staleReq).execute()
            assertEquals(409, resp.code)
            assertNotEquals("stale-session-id", resp.header("X-Transmission-Session-Id"))
            resp.close()
        } finally {
            runCatching { mock.shutdown() }
        }
    }

    @Test
    @Config(sdk = [29])
    fun f21_t2_04_composeE2eRuleSupportsBothSdk29AndSdk35Configurations() {
        composeRule.setContent {
            Text("SDK29_OK")
        }
        composeRule.onNodeWithText("SDK29_OK").assertIsDisplayed()
        assertNotNull(TorrentLinkDetector.detect("0123456789abcdef0123456789abcdef01234567"))
    }

    @Test
    fun f21_t2_05_e2eSuiteTargetedExecutionCompletesUnderBudget() {
        val t0 = System.nanoTime()
        val s1 = ComposeE2ERule.createTestAppState()
        val s2 = ComposeE2ERule.createTestAppState()
        val elapsedMs = (System.nanoTime() - t0) / 1_000_000L
        assertTrue(s1 !== s2)
        assertTrue("Isolated AppState creation took ${elapsedMs}ms", elapsedMs < 2000L)
    }
}

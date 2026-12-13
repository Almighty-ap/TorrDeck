package io.github.almightymutsum1.torrdeck.e2e

import io.github.almightymutsum1.torrdeck.core.engine.AppLogger
import io.github.almightymutsum1.torrdeck.core.model.ClipboardSniffMode
import io.github.almightymutsum1.torrdeck.core.model.GlobalSettings
import io.github.almightymutsum1.torrdeck.core.model.ServerConfig
import io.github.almightymutsum1.torrdeck.core.model.ServerType
import io.github.almightymutsum1.torrdeck.core.model.WidgetDashboardSnapshot
import io.github.almightymutsum1.torrdeck.core.security.InMemoryCredentialStore
import io.github.almightymutsum1.torrdeck.core.security.InMemoryKeyValueStorage
import io.github.almightymutsum1.torrdeck.core.security.PersistenceService
import io.github.almightymutsum1.torrdeck.e2e.harness.ComposeE2ERule
import io.github.almightymutsum1.torrdeck.e2e.harness.FakeClock
import io.github.almightymutsum1.torrdeck.e2e.harness.RecordingClientFactory
import io.github.almightymutsum1.torrdeck.ui.viewmodel.AppState
import io.github.almightymutsum1.torrdeck.ui.viewmodel.ClipboardPromptState
import io.github.almightymutsum1.torrdeck.ui.viewmodel.RootDestination
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AppStateAndIntentsE2ETest {

    private fun twoServers(): Pair<ServerConfig, ServerConfig> {
        val s1 = ServerConfig.create(
            id = "11111111-1111-1111-1111-111111111111",
            name = "HomeNAS-qB",
            url = "https://qb.nas.example.com:8443",
            username = "admin",
            password = "pw1",
            type = ServerType.QBITTORRENT,
            isDefault = true
        )
        val s2 = ServerConfig.create(
            id = "22222222-2222-2222-2222-222222222222",
            name = "Seedbox-TR",
            url = "https://tr.seedbox.example.com:9091",
            username = "u2",
            password = "pw2",
            type = ServerType.TRANSMISSION
        )
        return s1 to s2
    }

    @Test
    fun f11_t1_01_appStatePollingScopedVsOverviewMode() = runTest {
        val (s1, s2) = twoServers()
        val factory = RecordingClientFactory()
        val state = ComposeE2ERule.createTestAppState(
            servers = listOf(s1, s2),
            clientFactory = factory
        )

        state.openOverview()
        state.selectedServerID = s1.id
        state.refreshAllServers(reset = false)
        assertEquals(1, factory.getOrCreate(s1).syncCalls)
        assertEquals(1, factory.getOrCreate(s2).syncCalls)

        state.openTorrents()
        state.selectedServerID = s1.id
        state.refreshAllServers(reset = false)
        assertEquals(2, factory.getOrCreate(s1).syncCalls)
        assertEquals(1, factory.getOrCreate(s2).syncCalls)
    }

    @Test
    fun f11_t1_02_deepLinkTorrdeckOverviewTorrentsAndServerUuid() {
        val (s1, s2) = twoServers()
        val state = ComposeE2ERule.createTestAppState(servers = listOf(s1, s2))

        state.handleIncomingUri("torrdeck://torrents")
        assertEquals(RootDestination.TORRENTS, state.activeDestination)
        assertNull(state.selectedServerID)

        state.handleIncomingUri("torrdeck://server/${s2.id}")
        assertEquals(RootDestination.TORRENTS, state.activeDestination)
        assertEquals(s2.id, state.selectedServerID)

        state.handleIncomingUri("torrdeck://overview")
        assertEquals(RootDestination.OVERVIEW, state.activeDestination)
    }

    @Test
    fun f11_t1_03_deepLinkMagnetAndTorrentFileOpensAddSheet() {
        val (s1, _) = twoServers()
        val state = ComposeE2ERule.createTestAppState(servers = listOf(s1))
        val magnet = "magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567"
        state.handleIncomingUri(magnet)
        assertEquals(RootDestination.TORRENTS, state.activeDestination)
        assertEquals(magnet, state.pendingMagnetOrURLText)
        assertTrue(state.showAddTorrentSheet)

        state.showAddTorrentSheet = false
        val sampleBytes = ComposeE2ERule.loadFixtureBytes("sample_ubuntu.torrent")
        state.handleIncomingUri("content://downloads/sample_ubuntu.torrent") {
            "sample_ubuntu.torrent" to sampleBytes
        }
        assertEquals(RootDestination.TORRENTS, state.activeDestination)
        assertTrue(state.showAddTorrentSheet)
        assertEquals(1, state.pendingTorrentFiles.size)
        assertEquals("sample_ubuntu.torrent", state.pendingTorrentFiles.single().filename)
        assertTrue(state.pendingTorrentFiles.single().data.contentEquals(sampleBytes))
    }

    @Test
    fun f11_t1_04_clipboardSniffSilentBannerVsAutoDetectModes() {
        val (s1, _) = twoServers()
        val infoHash = "0123456789abcdef0123456789abcdef01234567"

        // SILENT_BANNER mode
        val silentState = ComposeE2ERule.createTestAppState(
            servers = listOf(s1),
            settings = GlobalSettings(agreedPrivacyPolicy = true, clipboardSniffMode = ClipboardSniffMode.SILENT_BANNER)
        )
        var clipboardReadCount = 0
        silentState.checkClipboardOnForeground(
            changeToken = 1,
            hasPotentialContent = true,
            readText = {
                clipboardReadCount += 1
                infoHash
            }
        )
        assertEquals(0, clipboardReadCount)
        assertTrue(silentState.pendingClipboardPrompt is ClipboardPromptState.SilentChange)
        assertFalse(silentState.showAddTorrentSheet)

        silentState.handleClipboardPastedText(infoHash)
        assertNull(silentState.pendingClipboardPrompt)
        assertTrue(silentState.showAddTorrentSheet)
        assertEquals("magnet:?xt=urn:btih:$infoHash", silentState.pendingMagnetOrURLText)

        // AUTO_DETECT mode
        val autoState = ComposeE2ERule.createTestAppState(
            servers = listOf(s1),
            settings = GlobalSettings(agreedPrivacyPolicy = true, clipboardSniffMode = ClipboardSniffMode.AUTO_DETECT)
        )
        autoState.checkClipboardOnForeground(
            changeToken = 2,
            hasPotentialContent = true,
            readText = { infoHash }
        )
        assertTrue(autoState.showAddTorrentSheet)
        assertEquals("magnet:?xt=urn:btih:$infoHash", autoState.pendingMagnetOrURLText)
    }

    @Test
    fun f11_t1_05_clipboardDeduplicationSkipsRepeatForegroundSameDigest() {
        val (s1, _) = twoServers()
        val state = ComposeE2ERule.createTestAppState(
            servers = listOf(s1),
            settings = GlobalSettings(agreedPrivacyPolicy = true, clipboardSniffMode = ClipboardSniffMode.AUTO_DETECT)
        )
        val hash = "abcdef0123456789abcdef0123456789abcdef01"
        state.checkClipboardOnForeground(changeToken = 1, hasPotentialContent = true, readText = { hash })
        assertTrue(state.showAddTorrentSheet)

        state.showAddTorrentSheet = false
        state.pendingMagnetOrURLText = ""
        // New change token, same digest -> deduplicated!
        state.checkClipboardOnForeground(changeToken = 2, hasPotentialContent = true, readText = { hash })
        assertFalse(state.showAddTorrentSheet)
        assertEquals("", state.pendingMagnetOrURLText)
    }

    @Test
    fun f11_t2_01_deepLinkUnknownServerUuidFallsBackToOverview() {
        val (s1, _) = twoServers()
        val state = ComposeE2ERule.createTestAppState(servers = listOf(s1))
        state.openTorrents()
        state.selectedServerID = s1.id

        state.handleIncomingUri("torrdeck://server/99999999-9999-9999-9999-999999999999")
        assertEquals(RootDestination.OVERVIEW, state.activeDestination)
        assertNull(state.activeDetailTorrentID)
    }

    @Test
    fun f11_t2_02_clipboardSniffDisabledOrPrivacyBlockingOrEmptyServersSkips() {
        val (s1, _) = twoServers()
        var reads = 0
        val reader = {
            reads += 1
            "magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567"
        }

        // Disabled
        val disabled = ComposeE2ERule.createTestAppState(
            servers = listOf(s1),
            settings = GlobalSettings(agreedPrivacyPolicy = true, clipboardSniffMode = ClipboardSniffMode.DISABLED)
        )
        disabled.checkClipboardOnForeground(1, hasPotentialContent = true, readText = reader)
        assertNull(disabled.pendingClipboardPrompt)
        assertFalse(disabled.showAddTorrentSheet)

        // Privacy sheet blocking
        val privacy = ComposeE2ERule.createTestAppState(
            servers = listOf(s1),
            settings = GlobalSettings(agreedPrivacyPolicy = false, clipboardSniffMode = ClipboardSniffMode.AUTO_DETECT)
        )
        privacy.checkClipboardOnForeground(1, hasPotentialContent = true, readText = reader)
        assertFalse(privacy.showAddTorrentSheet)

        // Empty servers
        val emptyServers = ComposeE2ERule.createTestAppState(
            servers = emptyList(),
            settings = GlobalSettings(agreedPrivacyPolicy = true, clipboardSniffMode = ClipboardSniffMode.AUTO_DETECT)
        )
        emptyServers.checkClipboardOnForeground(1, hasPotentialContent = true, readText = reader)
        assertFalse(emptyServers.showAddTorrentSheet)
        assertEquals(0, reads)
    }

    @Test
    fun f11_t2_03_pollingIntervalClampedToMinimumOneSecondAndStopsOnBackground() {
        val dispatcher = StandardTestDispatcher()
        val testScope = TestScope(dispatcher)
        val (s1, _) = twoServers()
        val factory = RecordingClientFactory()
        val storage = InMemoryKeyValueStorage()
        val creds = InMemoryCredentialStore()
        PersistenceService.saveServers(listOf(s1), storage, creds)
        PersistenceService.saveGlobalSettings(
            GlobalSettings(agreedPrivacyPolicy = true, pollingIntervalSeconds = 0.1),
            storage
        )
        var syncedWidget: WidgetDashboardSnapshot? = null
        val clock = FakeClock()
        val state = AppState(
            storage = storage,
            credentialStore = creds,
            clientFactory = factory,
            networkPathProvider = io.github.almightymutsum1.torrdeck.e2e.harness.FakeNetworkPathProvider(),
            scope = testScope,
            ioDispatcher = dispatcher,
            clock = clock::invoke,
            onWidgetSnapshotUpdated = { syncedWidget = it }
        )

        state.startPolling()
        testScope.runCurrent()
        val initialSyncs = factory.getOrCreate(s1).syncCalls
        assertEquals(1, initialSyncs)

        // 500ms < 1.0s minimum clamp -> must NOT trigger a second poll yet
        testScope.advanceTimeBy(500L)
        testScope.runCurrent()
        assertEquals(1, factory.getOrCreate(s1).syncCalls)

        // 600ms more -> total 1100ms >= 1000ms -> second poll runs
        testScope.advanceTimeBy(600L)
        testScope.runCurrent()
        assertEquals(2, factory.getOrCreate(s1).syncCalls)

        // stopPolling cancels job, flushes speed history, syncs widget snapshot
        syncedWidget = null
        state.stopPolling()
        assertNotNull(syncedWidget)
        val loadedHistory = PersistenceService.loadSpeedHistory(storage)
        assertTrue(loadedHistory[s1.id]?.isNotEmpty() == true)

        testScope.advanceTimeBy(5_000L)
        testScope.runCurrent()
        assertEquals(2, factory.getOrCreate(s1).syncCalls)
    }

    @Test
    fun f11_t2_04_toastOverlayAutoDismissesAfterDuration() {
        val dispatcher = StandardTestDispatcher()
        val testScope = TestScope(dispatcher)
        val state = AppState(
            storage = InMemoryKeyValueStorage(),
            credentialStore = InMemoryCredentialStore(),
            clientFactory = RecordingClientFactory(),
            networkPathProvider = io.github.almightymutsum1.torrdeck.e2e.harness.FakeNetworkPathProvider(),
            scope = testScope,
            ioDispatcher = dispatcher
        )
        state.showToast("连接异常", isError = true)
        assertNotNull(state.activeToast)
        assertEquals("连接异常", state.activeToast?.text)
        assertTrue(state.activeToast?.isError == true)

        testScope.advanceTimeBy(2_000L)
        testScope.runCurrent()
        assertNotNull(state.activeToast)

        testScope.advanceTimeBy(700L)
        testScope.runCurrent()
        assertNull(state.activeToast)
    }

    @Test
    fun f11_t2_05_malformedDeepLinkUriIgnoredSafely() {
        AppLogger.shared.clear()
        val (s1, _) = twoServers()
        val state = ComposeE2ERule.createTestAppState(servers = listOf(s1))
        state.openServersManagement()

        // Unknown / empty URIs preserve current destination and never throw
        state.handleIncomingUri("")
        state.handleIncomingUri("torrdeck://unknown-route")
        state.handleIncomingUri("not a valid uri :::")
        assertEquals(RootDestination.SERVERS, state.activeDestination)
        assertFalse(state.showAddTorrentSheet)

        // Malformed server UUID falls back safely to OVERVIEW (matching iOS TorrDeckWidgetConstants.parseDeepLink)
        state.handleIncomingUri("torrdeck://server/not-a-uuid")
        assertEquals(RootDestination.OVERVIEW, state.activeDestination)

        // Bare magnet scheme switches to TORRENTS and opens add sheet cleanly
        state.handleIncomingUri("magnet:")
        assertEquals(RootDestination.TORRENTS, state.activeDestination)
        assertTrue(state.showAddTorrentSheet)
    }
}

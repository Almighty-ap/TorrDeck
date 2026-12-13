package io.github.almightymutsum1.torrdeck.e2e

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import io.github.almightymutsum1.torrdeck.core.engine.TrackerScanMode
import io.github.almightymutsum1.torrdeck.core.model.ServerConfig
import io.github.almightymutsum1.torrdeck.core.model.ServerType
import io.github.almightymutsum1.torrdeck.core.model.TorrentTracker
import io.github.almightymutsum1.torrdeck.core.model.TorrentUnifiedState
import io.github.almightymutsum1.torrdeck.e2e.harness.ComposeE2ERule
import io.github.almightymutsum1.torrdeck.e2e.harness.RecordingClientFactory
import io.github.almightymutsum1.torrdeck.ui.screens.diagnostics.TrackerDiagnosticsScreen
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class TrackerDiagnosticsE2ETest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun seedDiagnostics(): Pair<io.github.almightymutsum1.torrdeck.ui.viewmodel.AppState, ServerConfig> {
        val srv = ServerConfig.create(
            name = "HomeNAS-qB",
            url = "https://qb.nas.example.com:8443",
            username = "admin",
            password = "pw",
            type = ServerType.QBITTORRENT,
            isDefault = true
        )
        val factory = RecordingClientFactory()
        val cli = factory.getOrCreate(srv)
        val healthy = (1..6).map { idx ->
            val t = ComposeE2ERule.makeTorrent(serverID = srv.id, hash = "ok$idx", name = "Healthy.$idx.mkv", state = TorrentUnifiedState.UPLOADING)
            cli.trackersByHash[t.hash] = listOf(
                TorrentTracker(url = "https://good.org/announce?passkey=goodkey12345", status = 2, tier = 0, numPeers = 5, numSeeds = 5, numLeeches = 0, numDownloaded = 10, msg = "Working")
            )
            t
        }
        val red = (1..3).map { idx ->
            val t = ComposeE2ERule.makeTorrent(
                serverID = srv.id,
                hash = "red$idx",
                name = "Red.$idx.mkv",
                state = TorrentUnifiedState.ERROR,
                errorString = "torrent not registered with this tracker"
            )
            cli.trackersByHash[t.hash] = listOf(
                TorrentTracker(url = "https://old.tracker.org/announce?passkey=1234567890abcdef", status = 4, tier = 0, numPeers = 0, numSeeds = 0, numLeeches = 0, numDownloaded = 0, msg = "Unregistered")
            )
            t
        }
        val ignoredWarn = ComposeE2ERule.makeTorrent(
            serverID = srv.id,
            hash = "warn1",
            name = "MultiTracker.Warn.mkv",
            state = TorrentUnifiedState.UPLOADING,
            trackersCount = 2
        )
        cli.trackersByHash[ignoredWarn.hash] = listOf(
            TorrentTracker(url = "https://good.org/announce", status = 2, tier = 0, numPeers = 1, numSeeds = 1, numLeeches = 0, numDownloaded = 0, msg = "Working"),
            TorrentTracker(url = "https://dead.org/announce", status = 4, tier = 1, numPeers = 0, numSeeds = 0, numLeeches = 0, numDownloaded = 0, msg = "Timed out")
        )

        cli.torrents = healthy + red + ignoredWarn
        val state = ComposeE2ERule.createTestAppState(servers = listOf(srv), clientFactory = factory)
        runBlocking {
            state.refreshAllServers(reset = true)
            state.startTrackerDiagnosticsScan(TrackerScanMode.FULL_DEEP)
        }
        return state to srv
    }

    @Test
    @Config(sdk = [35], qualifiers = ComposeE2ERule.PHONE_QUALIFIER)
    fun f17_t1_01_diagnosticsScreenShowsHealthRingCountsAndRescanControls() {
        val (state, _) = seedDiagnostics()
        ComposeE2ERule.setThemedContent(composeRule, state) {
            TrackerDiagnosticsScreen(appState = state)
        }

        composeRule.onNodeWithTag("screen_trackerDiagnostics").assertIsDisplayed()
        composeRule.onNodeWithTag("diag_health_hero_card").assertIsDisplayed()
        composeRule.onNodeWithText("70%", substring = true).assertIsDisplayed()
        composeRule.onNodeWithTag("diag_rescan_button").assertIsDisplayed()
        composeRule.onNodeWithTag("diag_reannounce_all_button").assertIsDisplayed()
        composeRule.onNodeWithTag("diag_ignore_warnings_switch").assertIsDisplayed()
        composeRule.onNodeWithText("健康 7", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("红种 3", substring = true).assertIsDisplayed()
    }

    @Test
    @Config(sdk = [35], qualifiers = ComposeE2ERule.PHONE_QUALIFIER)
    fun f17_t1_02_issueGroupingAndSiteGroupingTabsPaginateAndFilter() {
        val srv = ServerConfig.create(name = "qB", url = "https://qb.example.com:8443", username = "a", password = "b")
        val factory = RecordingClientFactory()
        val cli = factory.getOrCreate(srv)
        val items = (1..30).map { idx ->
            val t = ComposeE2ERule.makeTorrent(
                serverID = srv.id,
                hash = "s$idx",
                name = "SiteItem.$idx.mkv",
                state = TorrentUnifiedState.ERROR,
                tracker = "https://site$idx.example.org/announce",
                errorString = "Unregistered"
            )
            cli.trackersByHash[t.hash] = listOf(
                TorrentTracker(url = "https://site$idx.example.org/announce", status = 4, tier = 0, numPeers = 0, numSeeds = 0, numLeeches = 0, numDownloaded = 0, msg = "Unregistered")
            )
            t
        }
        cli.torrents = items
        val state = ComposeE2ERule.createTestAppState(servers = listOf(srv), clientFactory = factory)
        runBlocking {
            state.refreshAllServers(reset = true)
            state.startTrackerDiagnosticsScan(TrackerScanMode.SMART_FAST)
        }

        ComposeE2ERule.setThemedContent(composeRule, state) {
            TrackerDiagnosticsScreen(appState = state)
        }

        val verticalLazyColumn = hasScrollToNodeAction() and
            SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange)
        composeRule.onNode(verticalLazyColumn)
            .performScrollToNode(hasTestTag("diag_issue_group_unregistered"))
        composeRule.onNodeWithTag("diag_issue_group_unregistered").assertIsDisplayed()
        composeRule.onNode(verticalLazyColumn)
            .performScrollToNode(hasText("按 Tracker 站点 (30)"))
        composeRule.onNodeWithText("按 Tracker 站点 (30)").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("diag_site_site1.example.org").assertIsDisplayed()
        composeRule.onNode(verticalLazyColumn)
            .performScrollToNode(hasTestTag("diag_load_more_sites"))
        composeRule.onNodeWithTag("diag_load_more_sites").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        composeRule.onNode(verticalLazyColumn)
            .performScrollToNode(hasTestTag("diag_site_site30.example.org"))
        composeRule.onNodeWithTag("diag_site_site30.example.org").assertIsDisplayed()
    }

    @Test
    @Config(sdk = [35], qualifiers = ComposeE2ERule.PHONE_QUALIFIER)
    fun f17_t1_03_diagnosticGroupDetailSheetSearchDebounceAndPagination() {
        val srv = ServerConfig.create(name = "qB", url = "https://qb.example.com:8443", username = "a", password = "b")
        val factory = RecordingClientFactory()
        val cli = factory.getOrCreate(srv)
        val items = (1..65).map { idx ->
            val t = ComposeE2ERule.makeTorrent(
                serverID = srv.id,
                hash = "d$idx",
                name = "Batch.Release.$idx.mkv",
                state = TorrentUnifiedState.ERROR,
                errorString = "Unregistered"
            )
            cli.trackersByHash[t.hash] = listOf(
                TorrentTracker(url = "https://old.tracker.org/announce", status = 4, tier = 0, numPeers = 0, numSeeds = 0, numLeeches = 0, numDownloaded = 0, msg = "Unregistered")
            )
            t
        }
        cli.torrents = items
        val state = ComposeE2ERule.createTestAppState(servers = listOf(srv), clientFactory = factory)
        runBlocking {
            state.refreshAllServers(reset = true)
            state.startTrackerDiagnosticsScan(TrackerScanMode.SMART_FAST)
        }

        ComposeE2ERule.setThemedContent(composeRule, state) {
            TrackerDiagnosticsScreen(appState = state)
        }

        composeRule.onNodeWithTag("diag_quick_filter_detail_button").performClick()
        composeRule.waitUntil(timeoutMillis = 3000L) {
            composeRule.onAllNodes(hasTestTag("diag_group_detail_sheet")).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("diag_group_detail_sheet").assertIsDisplayed()
        composeRule.onNode(
            androidx.compose.ui.test.hasScrollToNodeAction() and
                androidx.compose.ui.test.hasAnyAncestor(hasTestTag("diag_group_detail_sheet"))
        ).performScrollToNode(hasTestTag("diag_detail_load_more"))
        composeRule.onNodeWithTag("diag_detail_load_more").assertIsDisplayed()
        composeRule.onNodeWithTag("diag_detail_no_cross_seed_filter").performClick()
        composeRule.onNodeWithTag("diag_detail_search_input").performTextInput("Release.12")
        composeRule.waitUntil(timeoutMillis = 2000L) {
            composeRule.onAllNodesWithText("Batch.Release.12.mkv").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("diag_detail_reannounce_button").assertIsDisplayed()
        composeRule.onNodeWithTag("diag_detail_rewrite_button").assertIsDisplayed()
        composeRule.onNodeWithTag("diag_detail_safe_delete_button").assertIsDisplayed()
    }

    @Test
    @Config(sdk = [35], qualifiers = ComposeE2ERule.PHONE_QUALIFIER)
    fun f17_t1_04_trackerRewriteRescueSheetRedactsPreviewAndRewritesWithReannounce() {
        val (state, srv) = seedDiagnostics()
        val cli = state.client(srv.id) as io.github.almightymutsum1.torrdeck.e2e.harness.RecordingTorrentClient

        ComposeE2ERule.setThemedContent(composeRule, state) {
            TrackerDiagnosticsScreen(appState = state)
        }

        composeRule.onNodeWithTag("diag_quick_filter_detail_button").performClick()
        composeRule.waitUntil(timeoutMillis = 3000L) {
            composeRule.onAllNodes(hasTestTag("diag_detail_rewrite_button")).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("diag_detail_rewrite_button").performClick()
        composeRule.waitUntil(timeoutMillis = 3000L) {
            composeRule.onAllNodes(hasTestTag("diag_rewrite_sheet")).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("diag_rewrite_sheet").assertIsDisplayed()

        composeRule.onNodeWithTag("diag_rewrite_mode_replacePasskey").performClick()
        composeRule.onNodeWithTag("diag_rewrite_new_passkey_input").performTextInput("newsecretkey999999")
        composeRule.waitUntil(timeoutMillis = 2000L) {
            composeRule.onAllNodesWithText("123***ef", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("diag_rewrite_confirm_button").performClick()
        composeRule.waitForIdle()
        assertTrue(cli.editedTrackers.any { it.third.contains("newsecretkey999999") })
        assertTrue(cli.reannouncedHashes.isNotEmpty())
    }

    @Test
    @Config(sdk = [35], qualifiers = ComposeE2ERule.PHONE_QUALIFIER)
    fun f17_t1_05_diagnosticSafeDeleteSheetPreviewsCrossSeedImpactAndDeletes() {
        val srv = ServerConfig.create(name = "qB", url = "https://qb.example.com:8443", username = "a", password = "b")
        val factory = RecordingClientFactory()
        val cli = factory.getOrCreate(srv)
        val crossKeep = ComposeE2ERule.makeTorrent(serverID = srv.id, hash = "k1", name = "Shared.Film.mkv", state = TorrentUnifiedState.UPLOADING, contentPath = "/dl/Shared.Film.mkv")
        val unregProtected = ComposeE2ERule.makeTorrent(serverID = srv.id, hash = "u1", name = "Shared.Film.mkv", state = TorrentUnifiedState.ERROR, contentPath = "/dl/Shared.Film.mkv", errorString = "Unregistered")
        val unregSafe = ComposeE2ERule.makeTorrent(serverID = srv.id, hash = "u2", name = "Isolated.Trash.mkv", state = TorrentUnifiedState.ERROR, contentPath = "/dl/Isolated.Trash.mkv", errorString = "Unregistered")
        cli.torrents = listOf(crossKeep, unregProtected, unregSafe)
        cli.trackersByHash["k1"] = listOf(TorrentTracker(url = "https://good.org/ann", status = 2, tier = 0, numPeers = 1, numSeeds = 1, numLeeches = 0, numDownloaded = 0, msg = "Working"))
        cli.trackersByHash["u1"] = listOf(TorrentTracker(url = "https://bad.org/ann", status = 4, tier = 0, numPeers = 0, numSeeds = 0, numLeeches = 0, numDownloaded = 0, msg = "Unregistered"))
        cli.trackersByHash["u2"] = listOf(TorrentTracker(url = "https://bad.org/ann", status = 4, tier = 0, numPeers = 0, numSeeds = 0, numLeeches = 0, numDownloaded = 0, msg = "Unregistered"))

        val state = ComposeE2ERule.createTestAppState(servers = listOf(srv), clientFactory = factory)
        runBlocking {
            state.refreshAllServers(reset = true)
            state.startTrackerDiagnosticsScan(TrackerScanMode.SMART_FAST)
        }

        ComposeE2ERule.setThemedContent(composeRule, state) {
            TrackerDiagnosticsScreen(appState = state)
        }

        composeRule.onNodeWithTag("diag_quick_safe_delete_button").performClick()
        composeRule.onNodeWithTag("diag_safe_delete_sheet").assertIsDisplayed()
        composeRule.onNodeWithTag("diag_safe_delete_files_switch").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("1 个 ·", substring = true).assertIsDisplayed()
        composeRule.onNodeWithTag("diag_safe_delete_confirm_button").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf("u2"), cli.deletedWithFilesHashes)
        assertEquals(listOf("u1"), cli.deletedTorrentOnlyHashes)
    }

    @Test
    @Config(sdk = [35], qualifiers = ComposeE2ERule.PHONE_QUALIFIER)
    fun f17_t2_01_cancelMidScanPreservesStabilityAndResetsProgress() {
        val srv = ServerConfig.create(name = "qB", url = "https://qb.example.com:8443", username = "a", password = "b")
        val factory = RecordingClientFactory()
        val cli = factory.getOrCreate(srv).apply {
            trackerFetchDelayMs = 150L
            torrents = (1..20).map { i ->
                ComposeE2ERule.makeTorrent(
                    serverID = srv.id,
                    hash = "m$i",
                    name = "Item.$i",
                    state = TorrentUnifiedState.ERROR,
                    errorString = "Unregistered"
                )
            }
        }
        val state = ComposeE2ERule.createTestAppState(servers = listOf(srv), clientFactory = factory)
        state.torrentsByServer = mapOf(srv.id to cli.torrents)

        ComposeE2ERule.setThemedContent(composeRule, state) {
            TrackerDiagnosticsScreen(appState = state)
        }

        if (!state.isScanningTrackers &&
            composeRule.onAllNodes(hasTestTag("diag_start_scan_button")).fetchSemanticsNodes().isNotEmpty()
        ) {
            composeRule.onNodeWithTag("diag_start_scan_button").performClick()
        }
        composeRule.waitUntil(timeoutMillis = 2000L) { state.isScanningTrackers }
        composeRule.onNodeWithTag("diag_stop_button").performClick()
        composeRule.waitForIdle()
        assertFalse(state.isScanningTrackers)
    }

    @Test
    @Config(sdk = [35], qualifiers = ComposeE2ERule.PHONE_QUALIFIER)
    fun f17_t2_02_ignoreMultiTrackerWarningsToggleUpdatesCountsImmediately() {
        val (state, _) = seedDiagnostics()
        ComposeE2ERule.setThemedContent(composeRule, state) {
            TrackerDiagnosticsScreen(appState = state)
        }

        assertEquals(0, state.trackerDiagnosticSummary?.warningCount)
        assertEquals(1, state.trackerDiagnosticSummary?.ignoredWarningCount)

        composeRule.onNodeWithTag("diag_ignore_warnings_switch").performClick()
        composeRule.waitForIdle()
        assertEquals(1, state.trackerDiagnosticSummary?.warningCount)
        assertEquals(0, state.trackerDiagnosticSummary?.ignoredWarningCount)
    }

    @Test
    @Config(sdk = [35], qualifiers = ComposeE2ERule.PHONE_QUALIFIER)
    fun f17_t2_03_rewritePreviewToggleOffShowsFullNewPasskey() {
        val (state, _) = seedDiagnostics()
        ComposeE2ERule.setThemedContent(composeRule, state) {
            TrackerDiagnosticsScreen(appState = state)
        }

        composeRule.onNodeWithTag("diag_quick_filter_detail_button").performClick()
        composeRule.waitUntil(timeoutMillis = 3000L) {
            composeRule.onAllNodes(hasTestTag("diag_detail_rewrite_button")).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("diag_detail_rewrite_button").performClick()
        composeRule.waitUntil(timeoutMillis = 3000L) {
            composeRule.onAllNodes(hasTestTag("diag_rewrite_mode_replacePasskey")).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("diag_rewrite_mode_replacePasskey").performClick()
        composeRule.onNodeWithTag("diag_rewrite_new_passkey_input").performTextInput("unredactedFullSecret")
        composeRule.onNodeWithTag("diag_rewrite_redact_switch").performClick()
        composeRule.waitUntil(timeoutMillis = 2000L) {
            composeRule.onAllNodesWithText("unredactedFullSecret", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    @Config(sdk = [35], qualifiers = ComposeE2ERule.PHONE_QUALIFIER)
    fun f17_t2_04_safeDeleteFilterTabsAllVsIsolatedVsCrossSeed() {
        val srv = ServerConfig.create(name = "qB", url = "https://qb.example.com:8443", username = "a", password = "b")
        val factory = RecordingClientFactory()
        val cli = factory.getOrCreate(srv)
        val keep = ComposeE2ERule.makeTorrent(serverID = srv.id, hash = "k1", name = "Shared.mkv", state = TorrentUnifiedState.UPLOADING, contentPath = "/dl/Shared.mkv")
        val uCross = ComposeE2ERule.makeTorrent(serverID = srv.id, hash = "u1", name = "Shared.mkv", state = TorrentUnifiedState.ERROR, contentPath = "/dl/Shared.mkv", errorString = "Unregistered")
        val uIso = ComposeE2ERule.makeTorrent(serverID = srv.id, hash = "u2", name = "Lonely.mkv", state = TorrentUnifiedState.ERROR, contentPath = "/dl/Lonely.mkv", errorString = "Unregistered")
        cli.torrents = listOf(keep, uCross, uIso)
        cli.trackersByHash["k1"] = listOf(TorrentTracker(url = "https://good.org/ann", status = 2, tier = 0, numPeers = 1, numSeeds = 1, numLeeches = 0, numDownloaded = 0, msg = "Working"))
        cli.trackersByHash["u1"] = listOf(TorrentTracker(url = "https://bad.org/ann", status = 4, tier = 0, numPeers = 0, numSeeds = 0, numLeeches = 0, numDownloaded = 0, msg = "Unregistered"))
        cli.trackersByHash["u2"] = listOf(TorrentTracker(url = "https://bad.org/ann", status = 4, tier = 0, numPeers = 0, numSeeds = 0, numLeeches = 0, numDownloaded = 0, msg = "Unregistered"))

        val state = ComposeE2ERule.createTestAppState(servers = listOf(srv), clientFactory = factory)
        runBlocking {
            state.refreshAllServers(reset = true)
            state.startTrackerDiagnosticsScan(TrackerScanMode.SMART_FAST)
        }

        ComposeE2ERule.setThemedContent(composeRule, state) {
            TrackerDiagnosticsScreen(appState = state)
        }

        composeRule.onNodeWithTag("diag_quick_safe_delete_button").performClick()
        composeRule.onNodeWithText("仅无辅种").performClick()
        composeRule.onNodeWithText("Lonely.mkv").assertIsDisplayed()
        composeRule.onNodeWithText("含辅种").performClick()
        composeRule.onNodeWithText("Shared.mkv").assertIsDisplayed()
        composeRule.onNodeWithText("全部").performClick()
    }

    @Test
    @Config(sdk = [35], qualifiers = ComposeE2ERule.PHONE_QUALIFIER)
    fun f17_t2_05_serverScopeChipFiltersDiagnosticsToSingleServer() {
        val srv1 = ServerConfig.create(name = "Home-qB", url = "https://qb.example.com:8443", username = "a", password = "b", isDefault = true)
        val srv2 = ServerConfig.create(name = "Seedbox-TR", url = "https://tr.example.com:9091", username = "u", password = "p", type = ServerType.TRANSMISSION)
        val factory = RecordingClientFactory()
        factory.getOrCreate(srv1).apply {
            val t = ComposeE2ERule.makeTorrent(serverID = srv1.id, hash = "h1", state = TorrentUnifiedState.UPLOADING)
            torrents = listOf(t)
            trackersByHash[t.hash] = listOf(TorrentTracker(url = "https://good.org/ann", status = 2, tier = 0, numPeers = 1, numSeeds = 1, numLeeches = 0, numDownloaded = 0, msg = "Working"))
        }
        factory.getOrCreate(srv2).apply {
            val t = ComposeE2ERule.makeTorrent(serverID = srv2.id, serverType = ServerType.TRANSMISSION, trNumericID = 1, hash = "h2", state = TorrentUnifiedState.ERROR, errorString = "Unregistered")
            torrents = listOf(t)
            trackersByHash[t.hash] = listOf(TorrentTracker(url = "https://bad.org/ann", status = 4, tier = 0, numPeers = 0, numSeeds = 0, numLeeches = 0, numDownloaded = 0, msg = "Unregistered"))
        }

        val state = ComposeE2ERule.createTestAppState(servers = listOf(srv1, srv2), clientFactory = factory)
        runBlocking {
            state.refreshAllServers(reset = true)
            state.startTrackerDiagnosticsScan(TrackerScanMode.SMART_FAST)
        }

        ComposeE2ERule.setThemedContent(composeRule, state) {
            TrackerDiagnosticsScreen(appState = state)
        }

        composeRule.onNodeWithTag("diag_scope_${srv2.id}").performClick()
        composeRule.waitForIdle()
        assertEquals(1, state.trackerDiagnosticSummary?.redCount)
        assertEquals(0, state.trackerDiagnosticSummary?.healthyCount)
    }
}

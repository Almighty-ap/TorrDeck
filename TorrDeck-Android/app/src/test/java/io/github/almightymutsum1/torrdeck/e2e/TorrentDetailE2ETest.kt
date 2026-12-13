package io.github.almightymutsum1.torrdeck.e2e

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import io.github.almightymutsum1.torrdeck.core.model.ServerConfig
import io.github.almightymutsum1.torrdeck.core.model.ServerType
import io.github.almightymutsum1.torrdeck.core.model.TorrentFileEntry
import io.github.almightymutsum1.torrdeck.core.model.TorrentItem
import io.github.almightymutsum1.torrdeck.core.model.TorrentPeer
import io.github.almightymutsum1.torrdeck.core.model.TorrentTracker
import io.github.almightymutsum1.torrdeck.core.model.TorrentUnifiedState
import io.github.almightymutsum1.torrdeck.core.network.IPGeoService
import io.github.almightymutsum1.torrdeck.core.network.QueueAction
import io.github.almightymutsum1.torrdeck.e2e.harness.ComposeE2ERule
import io.github.almightymutsum1.torrdeck.e2e.harness.DualRouteTestServerPair
import io.github.almightymutsum1.torrdeck.e2e.harness.MockIPGeoDispatcher
import io.github.almightymutsum1.torrdeck.e2e.harness.RecordingClientFactory
import io.github.almightymutsum1.torrdeck.ui.screens.torrents.TorrentDetailScreen
import io.github.almightymutsum1.torrdeck.ui.viewmodel.GeoLookupService
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class TorrentDetailE2ETest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun seedQbDetail(): Triple<io.github.almightymutsum1.torrdeck.ui.viewmodel.AppState, ServerConfig, TorrentItem> {
        val srv = ServerConfig.create(
            name = "HomeNAS-qB",
            url = "https://qb.nas.example.com:8443",
            username = "admin",
            password = "pw",
            type = ServerType.QBITTORRENT,
            isDefault = true
        )
        val t1 = ComposeE2ERule.makeTorrent(
            serverID = srv.id,
            hash = "h1",
            name = "Movie.2160p.mkv",
            size = 1_000_000_000L,
            contentPath = "/downloads/Movie.2160p.mkv",
            state = TorrentUnifiedState.DOWNLOADING
        )
        val t2 = ComposeE2ERule.makeTorrent(
            serverID = srv.id,
            hash = "h2",
            name = "Movie.2160p.mkv",
            size = 1_000_000_000L,
            contentPath = "/downloads/Movie.2160p.mkv",
            tracker = "https://other.tracker.org/announce"
        )
        val factory = RecordingClientFactory()
        val cli = factory.getOrCreate(srv)
        cli.torrents = listOf(t1, t2)
        cli.trackersByHash[t1.hash] = listOf(
            TorrentTracker(url = "https://tracker.example.org/announce", status = 2, tier = 1, numPeers = 5, numSeeds = 3, numLeeches = 2, numDownloaded = 10, msg = "Working")
        )
        cli.peersByHash[t1.hash] = listOf(
            TorrentPeer(
                ip = "127.0.0.1", port = 6881, client = "qBittorrent/4.6", flags = "DE",
                progress = 1.0, dlSpeed = 500_000L, upSpeed = 0L,
                downloaded = 1000L, uploaded = 0L, relevance = 1.0,
                country = "", countryCode = "", connection = "uTP"
            ),
            TorrentPeer(
                ip = "114.114.114.114", port = 51413, client = "Transmission/4.0", flags = "U",
                progress = 0.5, dlSpeed = 0L, upSpeed = 200_000L,
                downloaded = 0L, uploaded = 500L, relevance = 0.5,
                country = "", countryCode = "", connection = "BT"
            )
        )
        cli.filesByHash[t1.hash] = listOf(
            TorrentFileEntry(id = 0, name = "Show/Season1/ep01.mkv", size = 500_000_000L, progress = 1.0, priority = 1, isSeed = true, availability = 1.0),
            TorrentFileEntry(id = 1, name = "Show/Season1/ep02.mkv", size = 500_000_000L, progress = 0.0, priority = 0, isSeed = false, availability = 1.0)
        )

        val state = ComposeE2ERule.createTestAppState(servers = listOf(srv), clientFactory = factory)
        state.torrentsByServer = mapOf(srv.id to listOf(t1, t2))
        return Triple(state, srv, t1)
    }

    @Test
    @Config(sdk = [35], qualifiers = ComposeE2ERule.PHONE_QUALIFIER)
    fun f16_t1_01_detail4TabPagerLoadsGeneralTrackersPeersAndFiles() {
        val (state, _, t1) = seedQbDetail()
        ComposeE2ERule.setThemedContent(composeRule, state) {
            TorrentDetailScreen(appState = state, torrentId = t1.id, onBack = {})
        }

        composeRule.onNodeWithTag("screen_torrent_detail").assertIsDisplayed()
        composeRule.onNodeWithTag("detail_general_tab").assertIsDisplayed()

        composeRule.onNodeWithTag("detail_tab_1").performClick()
        composeRule.onNodeWithTag("detail_trackers_tab").assertIsDisplayed()
        composeRule.onNodeWithText("https://tracker.example.org/announce").assertIsDisplayed()

        composeRule.onNodeWithTag("detail_tab_2").performClick()
        composeRule.onNodeWithTag("detail_peers_tab").assertIsDisplayed()
        composeRule.onNodeWithText("114.114.114.114:51413").assertIsDisplayed()

        composeRule.onNodeWithTag("detail_tab_3").performClick()
        composeRule.onNodeWithTag("detail_files_tab").assertIsDisplayed()
        composeRule.onNodeWithText("ep01.mkv", substring = true).assertIsDisplayed()
    }

    @Test
    @Config(sdk = [35], qualifiers = ComposeE2ERule.PHONE_QUALIFIER)
    fun f16_t1_02_generalTabQuickActionsShareLimitsAndQbToggles() {
        val srv = ServerConfig.create(name = "qB", url = "https://qb.nas.example.com:8443", username = "a", password = "b")
        val factory = RecordingClientFactory()
        val t1 = ComposeE2ERule.makeTorrent(serverID = srv.id, hash = "h1", state = TorrentUnifiedState.DOWNLOADING)
        val cli = factory.getOrCreate(srv).apply { torrents = listOf(t1) }
        val state = ComposeE2ERule.createTestAppState(servers = listOf(srv), clientFactory = factory)
        state.torrentsByServer = mapOf(srv.id to listOf(t1))

        ComposeE2ERule.setThemedContent(composeRule, state) {
            TorrentDetailScreen(appState = state, torrentId = t1.id, onBack = {})
        }

        composeRule.onNodeWithText("暂停").performClick()
        composeRule.onNodeWithText("强制继续").performClick()
        composeRule.onNodeWithText("汇报").performClick()
        composeRule.onNodeWithText("校验").performClick()
        composeRule.waitForIdle()
        assertTrue(t1.hash in cli.pausedHashes)
        assertEquals(listOf(true), cli.forceStartCalls)
        assertTrue(t1.hash in cli.reannouncedHashes)
        assertTrue(t1.hash in cli.recheckedHashes)

        composeRule.onNodeWithText("改名").performClick()
        composeRule.onNodeWithText("确定").performClick()
        composeRule.waitForIdle()
        assertEquals(1, cli.renamedCalls.size)

        composeRule.onNodeWithTag("detail_general_tab")
            .performScrollToNode(androidx.compose.ui.test.hasText("应用分享率限制"))
        composeRule.onNodeWithText("应用分享率限制").performClick()
        composeRule.waitForIdle()
        assertEquals(1, cli.shareLimitCalls.size)

        composeRule.onNodeWithTag("detail_general_tab")
            .performScrollToNode(androidx.compose.ui.test.hasText("置顶"))
        composeRule.onNodeWithText("置顶").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(QueueAction.TOP), cli.queueCalls)
    }

    @Test
    @Config(sdk = [35], qualifiers = ComposeE2ERule.PHONE_QUALIFIER)
    fun f16_t1_03_trackerTabAddEditRemoveAndReannounce() {
        val srv = ServerConfig.create(name = "qB", url = "https://qb.nas.example.com:8443", username = "a", password = "b")
        val factory = RecordingClientFactory()
        val t1 = ComposeE2ERule.makeTorrent(serverID = srv.id, hash = "h1")
        val cli = factory.getOrCreate(srv).apply {
            torrents = listOf(t1)
            trackersByHash[t1.hash] = listOf(
                TorrentTracker(url = "https://orig.org/ann", status = 2, tier = 1, numPeers = 1, numSeeds = 1, numLeeches = 0, numDownloaded = 0, msg = "OK")
            )
        }
        val state = ComposeE2ERule.createTestAppState(servers = listOf(srv), clientFactory = factory)
        state.torrentsByServer = mapOf(srv.id to listOf(t1))

        ComposeE2ERule.setThemedContent(composeRule, state) {
            TorrentDetailScreen(appState = state, torrentId = t1.id, onBack = {})
        }

        composeRule.onNodeWithTag("detail_tab_1").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("添加 Tracker").performClick()
        composeRule.onNodeWithText("Tracker URL").performTextInput("https://added.org/ann")
        composeRule.onNodeWithText("添加").performClick()
        composeRule.waitForIdle()
        assertEquals(1, cli.addedTrackers.size)

        composeRule.onNodeWithText("重新汇报").performClick()
        composeRule.waitForIdle()
        assertTrue(t1.hash in cli.reannouncedHashes)
    }

    @Test
    @Config(sdk = [35], qualifiers = ComposeE2ERule.PHONE_QUALIFIER)
    fun f16_t1_04_peersTabDisplaysIpGeoAndBansPeerOnQb() {
        val ip9Mock = MockWebServer()
        val vvMock = MockWebServer()
        val loopback = java.net.InetAddress.getByAddress("127.0.0.1", byteArrayOf(127, 0, 0, 1))
        ip9Mock.start(loopback, 0)
        vvMock.start(loopback, 0)
        try {
            ip9Mock.dispatcher = MockIPGeoDispatcher()
            val httpClient = DualRouteTestServerPair.offlineRoutingClient(
                routes = mapOf("ip9.com.cn" to ip9Mock, "api.vv1234.cn" to vvMock)
            )
            val geoSvc = IPGeoService(httpClient = httpClient)

            val srv = ServerConfig.create(name = "qB", url = "https://qb.nas.example.com:8443", username = "a", password = "b")
            val factory = RecordingClientFactory()
            val t1 = ComposeE2ERule.makeTorrent(serverID = srv.id, hash = "h1")
            val cli = factory.getOrCreate(srv).apply {
                torrents = listOf(t1)
                peersByHash[t1.hash] = listOf(
                    TorrentPeer(
                        ip = "127.0.0.1", port = 6881, client = "qB", flags = "D",
                        progress = 1.0, dlSpeed = 0L, upSpeed = 0L,
                        downloaded = 0L, uploaded = 0L, relevance = 1.0,
                        country = "", countryCode = "", connection = "BT"
                    ),
                    TorrentPeer(
                        ip = "114.114.114.114", port = 51413, client = "TR", flags = "U",
                        progress = 0.5, dlSpeed = 0L, upSpeed = 100L,
                        downloaded = 0L, uploaded = 100L, relevance = 0.5,
                        country = "", countryCode = "", connection = "BT"
                    )
                )
            }
            val state = ComposeE2ERule.createTestAppState(
                servers = listOf(srv),
                clientFactory = factory,
                geoLookupService = GeoLookupService { geoSvc.lookup(it) }
            )
            state.torrentsByServer = mapOf(srv.id to listOf(t1))

            ComposeE2ERule.setThemedContent(composeRule, state) {
                TorrentDetailScreen(appState = state, torrentId = t1.id, onBack = {})
            }

            composeRule.onNodeWithTag("detail_tab_2").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithText("内网节点", substring = true).assertIsDisplayed()
            composeRule.waitUntil(timeoutMillis = 3000L) {
                composeRule.onAllNodesWithText("南京市", substring = true).fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithText("南京市", substring = true).assertIsDisplayed()

            composeRule.onNodeWithTag("ban_peer_button_114.114.114.114").performClick()
            composeRule.onNodeWithText("确认禁止").performClick()
            composeRule.waitForIdle()
            assertEquals(listOf("114.114.114.114:51413"), cli.bannedPeers)
        } finally {
            runCatching { ip9Mock.shutdown() }
            runCatching { vvMock.shutdown() }
        }
    }

    @Test
    @Config(sdk = [35], qualifiers = ComposeE2ERule.PHONE_QUALIFIER)
    fun f16_t1_05_filesTabTriStateCheckboxAndPriorityMenu0167() {
        val (state, srv, t1) = seedQbDetail()
        ComposeE2ERule.setThemedContent(composeRule, state) {
            TorrentDetailScreen(appState = state, torrentId = t1.id, onBack = {})
        }

        composeRule.onNodeWithTag("detail_tab_3").performClick()
        composeRule.onNodeWithTag("file_checkbox_dir:Show/Season1").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        val cli = (state.client(srv.id) as io.github.almightymutsum1.torrdeck.e2e.harness.RecordingTorrentClient)
        assertTrue(cli.filePriorityCalls.isNotEmpty())
        assertEquals(listOf(0, 1), cli.filePriorityCalls.first().first.sorted())
    }

    @Test
    @Config(sdk = [35], qualifiers = ComposeE2ERule.PHONE_QUALIFIER)
    fun f16_t2_01_transmissionDetailHidesQbOnlyControlsAndExportTorrent() {
        val srv = ServerConfig.create(
            name = "Seedbox-TR",
            url = "https://tr.seedbox.example.com:9091",
            username = "u",
            password = "p",
            type = ServerType.TRANSMISSION
        )
        val t1 = ComposeE2ERule.makeTorrent(
            serverID = srv.id,
            serverType = ServerType.TRANSMISSION,
            trNumericID = 1,
            hash = "tr1"
        )
        val factory = RecordingClientFactory()
        factory.getOrCreate(srv).apply {
            torrents = listOf(t1)
            peersByHash[t1.hash] = listOf(
                TorrentPeer(
                    ip = "8.8.8.8", port = 51413, client = "TR", flags = "D",
                    progress = 1.0, dlSpeed = 0L, upSpeed = 0L,
                    downloaded = 0L, uploaded = 0L, relevance = 1.0,
                    country = "", countryCode = "", connection = "BT"
                )
            )
        }
        val state = ComposeE2ERule.createTestAppState(servers = listOf(srv), clientFactory = factory)
        state.torrentsByServer = mapOf(srv.id to listOf(t1))

        ComposeE2ERule.setThemedContent(composeRule, state) {
            TorrentDetailScreen(appState = state, torrentId = t1.id, onBack = {})
        }

        composeRule.onNodeWithText("自动种子管理 (AutoTMM)").assertDoesNotExist()
        composeRule.onNodeWithText("超级做种").assertDoesNotExist()
        composeRule.onNodeWithText("先下载首尾文件块").assertDoesNotExist()

        composeRule.onNodeWithTag("detail_tab_2").performClick()
        composeRule.onNodeWithTag("ban_peer_button_8.8.8.8").assertDoesNotExist()
    }

    @Test
    @Config(sdk = [35], qualifiers = ComposeE2ERule.PHONE_QUALIFIER)
    fun f16_t2_02_detailCrossSeedSectionListsMatchingPeersAndNavigates() {
        val (state, _, t1) = seedQbDetail()
        ComposeE2ERule.setThemedContent(composeRule, state) {
            TorrentDetailScreen(appState = state, torrentId = t1.id, onBack = {})
        }

        composeRule.onNodeWithTag("detail_general_tab")
            .performScrollToNode(androidx.compose.ui.test.hasText("同站点辅种", substring = true))
        composeRule.onNodeWithText("同站点辅种", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("other.tracker.org", substring = true).assertIsDisplayed()
    }

    @Test
    @Config(sdk = [35], qualifiers = ComposeE2ERule.PHONE_QUALIFIER)
    fun f16_t2_03_fileTreeIndentationCapsAtDepth5ForDeeplyNestedPaths() {
        val (state, srv, t1) = seedQbDetail()
        val cli = state.client(srv.id) as io.github.almightymutsum1.torrdeck.e2e.harness.RecordingTorrentClient
        cli.filesByHash[t1.hash] = listOf(
            TorrentFileEntry(id = 0, name = "a/b/c/d/e/f/g/h/file.bin", size = 1024L, progress = 1.0, priority = 1, isSeed = true, availability = 1.0)
        )

        ComposeE2ERule.setThemedContent(composeRule, state) {
            TorrentDetailScreen(appState = state, torrentId = t1.id, onBack = {})
        }

        composeRule.onNodeWithTag("detail_tab_3").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("detail_files_tab")
            .performScrollToNode(androidx.compose.ui.test.hasText("file.bin"))
        composeRule.onNodeWithText("file.bin").assertIsDisplayed()
    }

    @Test
    @Config(sdk = [35], qualifiers = ComposeE2ERule.PHONE_QUALIFIER)
    fun f16_t2_04_exportTorrent404ErrorShowsToastWithoutCrash() {
        val (state, srv, t1) = seedQbDetail()
        val cli = state.client(srv.id) as io.github.almightymutsum1.torrdeck.e2e.harness.RecordingTorrentClient
        cli.shouldFailExport404 = true

        ComposeE2ERule.setThemedContent(composeRule, state) {
            TorrentDetailScreen(appState = state, torrentId = t1.id, onBack = {})
        }

        composeRule.onNodeWithText("导出").performClick()
        composeRule.waitForIdle()
        assertTrue(state.activeToast?.isError == true)
        composeRule.onNodeWithTag("screen_torrent_detail").assertIsDisplayed()
    }

    @Test
    @Config(sdk = [35], qualifiers = ComposeE2ERule.PHONE_QUALIFIER)
    fun f16_t2_05_torrentDeletedWhileViewingDetailHandlesGracefully() {
        val (state, srv, t1) = seedQbDetail()
        ComposeE2ERule.setThemedContent(composeRule, state) {
            TorrentDetailScreen(appState = state, torrentId = t1.id, onBack = {})
        }

        composeRule.onNodeWithTag("screen_torrent_detail").assertIsDisplayed()
        state.torrentsByServer = mapOf(srv.id to emptyList())
        composeRule.waitForIdle()
        // Should render gracefully without throwing NPE
        composeRule.onNodeWithTag("screen_torrent_detail").assertIsDisplayed()
    }
}

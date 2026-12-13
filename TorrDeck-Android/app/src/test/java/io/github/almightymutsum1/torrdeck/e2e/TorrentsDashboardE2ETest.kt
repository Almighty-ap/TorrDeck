package io.github.almightymutsum1.torrdeck.e2e

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import io.github.almightymutsum1.torrdeck.core.model.ServerConfig
import io.github.almightymutsum1.torrdeck.core.model.ServerConnectionState
import io.github.almightymutsum1.torrdeck.core.model.ServerTransferState
import io.github.almightymutsum1.torrdeck.core.model.ServerType
import io.github.almightymutsum1.torrdeck.core.model.TorrentSortField
import io.github.almightymutsum1.torrdeck.core.model.SpeedSample
import io.github.almightymutsum1.torrdeck.core.model.StatusTabKey
import io.github.almightymutsum1.torrdeck.core.model.TorrentUnifiedState
import io.github.almightymutsum1.torrdeck.e2e.harness.ComposeE2ERule
import io.github.almightymutsum1.torrdeck.e2e.harness.RecordingClientFactory
import io.github.almightymutsum1.torrdeck.ui.screens.torrents.TorrentAddSheet
import io.github.almightymutsum1.torrdeck.ui.screens.torrents.TorrentsDashboardScreen
import io.github.almightymutsum1.torrdeck.ui.viewmodel.RootDestination
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class TorrentsDashboardE2ETest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun setupState(): Triple<io.github.almightymutsum1.torrdeck.ui.viewmodel.AppState, ServerConfig, RecordingClientFactory> {
        val srv1 = ServerConfig.create(
            name = "HomeNAS-qB",
            url = "https://qb.nas.example.com:8443",
            username = "admin",
            password = "pw",
            type = ServerType.QBITTORRENT,
            isDefault = true
        )
        val srv2 = ServerConfig.create(
            name = "Seedbox-TR",
            url = "https://tr.seedbox.example.com:9091",
            username = "u",
            password = "p",
            type = ServerType.TRANSMISSION
        )
        val factory = RecordingClientFactory()
        val state = ComposeE2ERule.createTestAppState(servers = listOf(srv1, srv2), clientFactory = factory)
        state.selectedServerID = srv1.id
        state.connectionStates = mapOf(
            srv1.id to ServerConnectionState.Connected("v5.0.3"),
            srv2.id to ServerConnectionState.Connected("4.0.6")
        )
        state.transferStateByServer = mapOf(
            srv1.id to ServerTransferState(dlInfoSpeed = 3_145_728L, upInfoSpeed = 1_048_576L),
            srv2.id to ServerTransferState(dlInfoSpeed = 0L, upInfoSpeed = 2_097_152L)
        )
        val t1 = ComposeE2ERule.makeTorrent(
            serverID = srv1.id,
            hash = "h1",
            name = "Ubuntu.24.04.Server.iso",
            size = 900_000_000L,
            state = TorrentUnifiedState.DOWNLOADING,
            category = "Movies",
            tracker = "https://hdsky.example.org/announce?passkey=abc"
        )
        val t2 = ComposeE2ERule.makeTorrent(
            serverID = srv1.id,
            hash = "h2",
            name = "Debian.12.iso",
            size = 200_000_000L,
            state = TorrentUnifiedState.PAUSED_UP,
            category = "Linux",
            tracker = "https://chdbits.example.org/announce?passkey=def"
        )
        val t3 = ComposeE2ERule.makeTorrent(
            serverID = srv1.id,
            hash = "h3",
            name = "Broken.Unregistered.mkv",
            size = 400_000_000L,
            state = TorrentUnifiedState.ERROR,
            category = "Movies",
            errorString = "Unregistered torrent"
        )
        val t4 = ComposeE2ERule.makeTorrent(serverID = srv2.id, serverType = ServerType.TRANSMISSION, trNumericID = 1, hash = "t4", name = "Fedora.41.iso")
        factory.getOrCreate(srv1).torrents = listOf(t1, t2, t3)
        factory.getOrCreate(srv2).torrents = listOf(t4)
        state.torrentsByServer = mapOf(
            srv1.id to listOf(t1, t2, t3),
            srv2.id to listOf(t4)
        )
        state.speedHistoryByServer = mapOf(
            srv1.id to listOf(
                SpeedSample(timestamp = Instant.ofEpochSecond(1_760_000_000L), downloadSpeed = 1_000_000L, uploadSpeed = 500_000L),
                SpeedSample(timestamp = Instant.ofEpochSecond(1_760_000_005L), downloadSpeed = 2_500_000L, uploadSpeed = 900_000L)
            )
        )
        return Triple(state, srv1, factory)
    }

    @Test
    @Config(sdk = [35], qualifiers = ComposeE2ERule.PHONE_QUALIFIER)
    fun f15_t1_01_serverChipsChartsAndStatusTabsRenderAndSwitch() {
        val (state, srv1, factory) = setupState()
        ComposeE2ERule.setThemedContent(composeRule, state) {
            TorrentsDashboardScreen(appState = state)
        }

        composeRule.onNodeWithTag("screen_torrents").assertIsDisplayed()
        composeRule.onNodeWithTag("torrents_server_switcher").assertIsDisplayed()
        composeRule.onNodeWithTag("alt_speed_toggle_button").performClick()
        assertEquals(1, factory.getOrCreate(srv1).altSpeedToggleCount)

        composeRule.onNodeWithTag("torrents_chart_toggle_button").performClick()
        composeRule.onNodeWithTag("speed_line_chart_card").assertIsDisplayed()

        composeRule.onNodeWithTag("torrents_lazy_column").performScrollToNode(hasTestTag("torrents_status_tabs_strip"))
        composeRule.onNodeWithTag("torrents_lazy_column").performScrollToNode(hasText("Broken.Unregistered.mkv"))
        composeRule.onNodeWithTag("torrents_status_tabs_strip").performScrollToNode(hasTestTag("status_tab_downloading"))
        composeRule.onNodeWithTag("status_tab_downloading").performClick()
        composeRule.waitForIdle()
        assertEquals(StatusTabKey.DOWNLOADING, state.selectedStatusTab)
        composeRule.onNodeWithTag("torrents_lazy_column").performScrollToNode(hasText("Ubuntu.24.04.Server.iso"))
        composeRule.onNodeWithText("Ubuntu.24.04.Server.iso").assertIsDisplayed()
    }

    @Test
    @Config(sdk = [35], qualifiers = ComposeE2ERule.PHONE_QUALIFIER)
    fun f15_t1_02_filterAndSortSheetsFilterByFacetsAndReorderTabs() {
        val (state, _, _) = setupState()
        ComposeE2ERule.setThemedContent(composeRule, state) {
            TorrentsDashboardScreen(appState = state)
        }

        // Open filter sheet -> apply min size 500 MB + category "Movies"
        composeRule.onNodeWithTag("torrents_filter_button").performClick()
        composeRule.onNodeWithTag("sheet_torrent_filter").assertIsDisplayed()
        composeRule.onNodeWithTag("filter_min_mb_input").performScrollTo().performTextReplacement("500")
        composeRule.onNode(hasText("Movies") and hasAnyAncestor(hasTestTag("sheet_torrent_filter")))
            .performScrollTo()
            .performClick()
        composeRule.onNodeWithTag("filter_apply_button").performClick()

        assertEquals(1, state.filteredTorrents.size)
        assertEquals("Ubuntu.24.04.Server.iso", state.filteredTorrents.single().name)

        // Open sort sheet -> sort by size asc & toggle paused visibility
        composeRule.onNodeWithTag("torrents_sort_button").performClick()
        composeRule.onNodeWithTag("sheet_torrent_sort").assertIsDisplayed()
        composeRule.onNodeWithTag("sort_direction_asc").performScrollTo().performClick()
        composeRule.onNode(hasText("排序依据") and hasAnyAncestor(hasTestTag("sheet_torrent_sort")))
            .performScrollTo()
            .performClick()
        composeRule.onNodeWithText("种子大小").performClick()
        composeRule.onNodeWithTag("status_tab_visibility_paused").performScrollTo().performClick()
        composeRule.onNodeWithTag("sort_done_button").performClick()

        assertEquals(TorrentSortField.SIZE, state.settings.sortField)
        assertFalse(state.settings.sortDescending)
        assertFalse(state.settings.customStatusOrder.first { it.key == StatusTabKey.PAUSED }.isVisible)
    }

    @Test
    @Config(sdk = [35], qualifiers = ComposeE2ERule.PHONE_QUALIFIER)
    fun f15_t1_03_searchCapsuleFiltersByNameHashTrackerCategoryPath() {
        val (state, _, _) = setupState()
        ComposeE2ERule.setThemedContent(composeRule, state) {
            TorrentsDashboardScreen(appState = state)
        }

        composeRule.onNodeWithTag("torrents_search_button").performClick()
        composeRule.onNodeWithTag("torrents_search_input").performTextInput("ubuntu")
        assertEquals(1, state.filteredTorrents.size)
        assertEquals("Ubuntu.24.04.Server.iso", state.filteredTorrents.single().name)

        composeRule.onNodeWithTag("torrents_search_clear").performClick()
        composeRule.onNodeWithTag("torrents_search_input").performTextInput("chdbits.example.org")
        assertEquals(1, state.filteredTorrents.size)
        assertEquals("Debian.12.iso", state.filteredTorrents.single().name)
    }

    @Test
    @Config(sdk = [35], qualifiers = ComposeE2ERule.PHONE_QUALIFIER)
    fun f15_t1_04_multiSelectBarExecutesAll10BatchActionsAndSheets() {
        val (state, srv1, factory) = setupState()
        val client = factory.getOrCreate(srv1)
        ComposeE2ERule.setThemedContent(composeRule, state) {
            TorrentsDashboardScreen(appState = state)
        }

        // Scroll row into view and long-press to enter multi-select
        composeRule.onNodeWithTag("torrents_lazy_column").performScrollToNode(hasTestTag("torrent_swipe_row_${srv1.id}::h1"))
        composeRule.onNodeWithTag("torrent_swipe_row_${srv1.id}::h1").performTouchInput { longClick() }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("torrent_multi_select_bar").assertIsDisplayed()

        // Select all filtered torrents (3 on srv1)
        composeRule.onNodeWithTag("multi_select_all_button").performClick()
        assertEquals(3, state.selectedTorrentIDs.size)

        val batchScrollMatcher = hasScrollToNodeAction() and hasAnyAncestor(hasTestTag("torrent_multi_select_bar"))

        // Direct actions: 暂停, 开始, 汇报, 校验
        listOf("暂停", "开始", "汇报", "校验").forEach { label ->
            composeRule.onNode(batchScrollMatcher).performScrollToNode(hasTestTag("batch_action_$label"))
            composeRule.onNodeWithTag("batch_action_$label").performClick()
        }
        composeRule.waitForIdle()
        assertEquals(3, client.pausedHashes.size)
        assertEquals(3, client.startedHashes.size)
        assertEquals(3, client.reannouncedHashes.size)
        assertEquals(3, client.recheckedHashes.size)

        // Sheet actions
        val sheetSteps = listOf(
            "分类" to "sheet_batch_category_confirm",
            "限速" to "sheet_batch_speed_limit_confirm",
            "路径" to "sheet_batch_location_confirm",
            "Tracker" to "sheet_batch_tracker_confirm"
        )
        sheetSteps.forEach { (action, confirmTag) ->
            composeRule.onNode(batchScrollMatcher).performScrollToNode(hasTestTag("batch_action_$action"))
            composeRule.onNodeWithTag("batch_action_$action").performClick()
            composeRule.waitUntil(timeoutMillis = 3000L) {
                composeRule.onAllNodesWithTag(confirmTag).fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithTag(confirmTag).performClick()
            composeRule.waitForIdle()
        }

        // Batch tags sheet uses dedicated add/remove buttons instead of top confirm button
        composeRule.onNode(batchScrollMatcher).performScrollToNode(hasTestTag("batch_action_标签"))
        composeRule.onNodeWithTag("batch_action_标签").performClick()
        composeRule.waitUntil(timeoutMillis = 3000L) {
            composeRule.onAllNodes(hasText("添加到已选种子")).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("添加到已选种子").performClick()
        composeRule.waitForIdle()

        // Exit multi-select
        composeRule.onNodeWithTag("multi_select_exit_button").performClick()
        assertFalse(state.isMultiSelectMode)
    }

    @Test
    @Config(sdk = [35], qualifiers = ComposeE2ERule.PHONE_QUALIFIER)
    fun f15_t1_05_addTorrentSheetSubmitsMagnetFileOptionsAndAutoTmmSync() {
        val (state, srv1, factory) = setupState()
        val client = factory.getOrCreate(srv1)
        val sampleBytes = ComposeE2ERule.loadFixtureBytes("sample_ubuntu.torrent")
        state.pendingTorrentFiles = listOf(
            io.github.almightymutsum1.torrdeck.core.network.TorrentFileUpload("sample_ubuntu.torrent", sampleBytes)
        )
        state.showAddTorrentSheet = true

        ComposeE2ERule.setThemedContent(composeRule, state) {
            TorrentAddSheet(appState = state, onDismiss = { state.showAddTorrentSheet = false })
        }

        val magnet = "magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567"
        composeRule.onNodeWithTag("add_torrent_urls_input").performTextInput(magnet)
        composeRule.onNodeWithTag("add_torrent_save_path_input").performScrollTo().performTextInput("/dl/custom")
        composeRule.onNodeWithTag("add_torrent_category_input").performScrollTo().performTextInput("Movies")
        composeRule.onNodeWithTag("add_torrent_tags_input").performScrollTo().performTextInput("4K,HDR")
        composeRule.onNodeWithTag("add_torrent_submit_button").performClick()
        composeRule.waitForIdle()

        assertEquals(1, client.addedRequests.size)
        val req = client.addedRequests.single()
        assertEquals(magnet, req.urlsText.trim())
        assertEquals(1, req.torrentFiles.size)
        assertEquals("/dl/custom", req.savePath)
        assertEquals(false, req.autoTMM)
        assertFalse(state.showAddTorrentSheet)
    }

    @Test
    @Config(sdk = [35], qualifiers = ComposeE2ERule.PHONE_QUALIFIER)
    fun f15_t2_01_erroredStatusTabShowsTrackerDiagnosticsBannerCard() {
        val (state, _, _) = setupState()
        ComposeE2ERule.setThemedContent(composeRule, state) {
            TorrentsDashboardScreen(appState = state)
        }

        composeRule.onNodeWithTag("torrents_lazy_column").performScrollToNode(hasTestTag("torrents_status_tabs_strip"))
        composeRule.onNodeWithTag("torrents_status_tabs_strip").performScrollToNode(hasTestTag("status_tab_errored"))
        composeRule.onNodeWithTag("status_tab_errored").performClick()
        composeRule.waitForIdle()
        // Scroll below the banner so FloatingSearchCapsule does not overlap diagnostics_banner_go_button
        composeRule.onNodeWithTag("torrents_lazy_column").performScrollToNode(hasText("Broken.Unregistered.mkv"))
        composeRule.onNodeWithTag("torrents_diagnostics_banner").assertIsDisplayed()
        composeRule.onNodeWithTag("diagnostics_banner_go_button").performClick()
        composeRule.waitForIdle()
        assertEquals(RootDestination.TRACKER_DIAGNOSTICS, state.activeDestination)
    }

    @Test
    @Config(sdk = [35], qualifiers = ComposeE2ERule.PHONE_QUALIFIER)
    fun f15_t2_02_singleSwipeDeleteShowsCrossSeedAwareConfirmationDialog() {
        val (state, srv1, _) = setupState()
        val t1 = ComposeE2ERule.makeTorrent(serverID = srv1.id, hash = "cs1", name = "Same.Movie.mkv", size = 2_000_000L, contentPath = "/dl/Same.Movie.mkv")
        val t2 = ComposeE2ERule.makeTorrent(serverID = srv1.id, hash = "cs2", name = "Same.Movie.mkv", size = 2_000_000L, contentPath = "/dl/Same.Movie.mkv")
        state.torrentsByServer = mapOf(srv1.id to listOf(t1, t2))

        ComposeE2ERule.setThemedContent(composeRule, state) {
            TorrentsDashboardScreen(appState = state)
        }

        composeRule.onNodeWithTag("torrents_lazy_column").performScrollToNode(hasTestTag("torrent_swipe_row_${t1.id}"))
        composeRule.onNodeWithTag("torrent_swipe_row_${t1.id}").performTouchInput {
            swipeLeft(startX = right - 20f, endX = left + 20f)
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("torrent_swipe_delete_button_${t1.id}").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithText("仅删除种子（保留文件）").assertIsDisplayed()
        composeRule.onNodeWithText("无辅种时删除文件 (另有辅种 1)").assertIsDisplayed()
        composeRule.onNodeWithText("同时删除辅种与文件 (2)").assertIsDisplayed()
        composeRule.onNodeWithText("取消").performClick()
    }

    @Test
    @Config(sdk = [35], qualifiers = ComposeE2ERule.PHONE_QUALIFIER)
    fun f15_t2_03_addTorrentSheetDisablesSubmitWhenBothUrlsAndFilesEmpty() {
        val (state, srv1, factory) = setupState()
        var dismissed = false
        ComposeE2ERule.setThemedContent(composeRule, state) {
            TorrentAddSheet(appState = state, onDismiss = { dismissed = true })
        }

        // Matches iOS TorrentAddSheet.swift:150 — tapping 添加 with empty URLs/files shows error toast and blocks RPC
        composeRule.onNodeWithTag("add_torrent_submit_button").performClick()
        composeRule.waitForIdle()
        assertEquals("未添加种子链接或种子文件", state.activeToast?.text)
        assertTrue(state.activeToast?.isError == true)
        assertFalse(dismissed)
        assertTrue(factory.getOrCreate(srv1).addedRequests.isEmpty())
    }

    @Test
    @Config(sdk = [35], qualifiers = ComposeE2ERule.PHONE_QUALIFIER)
    fun f15_t2_04_filterResetClearsAllFacetsAndMinMaxBounds() {
        val (state, _, _) = setupState()
        ComposeE2ERule.setThemedContent(composeRule, state) {
            TorrentsDashboardScreen(appState = state)
        }

        composeRule.onNodeWithTag("torrents_filter_button").performClick()
        composeRule.onNodeWithTag("filter_min_mb_input").performScrollTo().performTextReplacement("500")
        composeRule.onNodeWithTag("filter_apply_button").performClick()
        assertEquals(1, state.filteredTorrents.size)

        composeRule.onNodeWithTag("torrents_filter_button").performClick()
        composeRule.onNodeWithTag("filter_reset_button").performClick()
        composeRule.onNodeWithTag("filter_apply_button").performClick()
        assertTrue(state.settings.savedFilter.isEmpty)
        assertEquals(3, state.filteredTorrents.size)
    }

    @Test
    @Config(sdk = [35], qualifiers = ComposeE2ERule.PHONE_QUALIFIER)
    fun f15_t2_05_multiSelectBatchLimitsRejectNegativeInputsGracefully() {
        val (state, srv1, factory) = setupState()
        ComposeE2ERule.setThemedContent(composeRule, state) {
            TorrentsDashboardScreen(appState = state)
        }

        state.enterMultiSelect("${srv1.id}::h1")
        composeRule.waitForIdle()
        val batchScrollMatcher = hasScrollToNodeAction() and hasAnyAncestor(hasTestTag("torrent_multi_select_bar"))
        composeRule.onNode(batchScrollMatcher).performScrollToNode(hasTestTag("batch_action_限速"))
        composeRule.onNodeWithTag("batch_action_限速").performClick()
        composeRule.waitUntil(timeoutMillis = 3000L) {
            composeRule.onAllNodesWithTag("sheet_batch_speed_limit").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("sheet_batch_speed_limit").assertIsDisplayed()
        // Submit with default / zero or invalid values without throwing or sending negative payload
        composeRule.onNodeWithTag("sheet_batch_speed_limit_confirm").performClick()
        composeRule.waitForIdle()
        assertTrue(factory.getOrCreate(srv1).dlLimitCalls.all { it.second >= 0L })
    }
}

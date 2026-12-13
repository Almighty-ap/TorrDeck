package io.github.almightymutsum1.torrdeck.e2e

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import io.github.almightymutsum1.torrdeck.core.model.GlobalSettings
import io.github.almightymutsum1.torrdeck.core.model.ServerConfig
import io.github.almightymutsum1.torrdeck.core.model.ServerConnectionState
import io.github.almightymutsum1.torrdeck.core.model.ServerEndpointRoute
import io.github.almightymutsum1.torrdeck.core.model.ServerTransferState
import io.github.almightymutsum1.torrdeck.core.model.ServerType
import io.github.almightymutsum1.torrdeck.core.model.StatusTabKey
import io.github.almightymutsum1.torrdeck.core.model.TorrentUnifiedState
import io.github.almightymutsum1.torrdeck.e2e.harness.ComposeE2ERule
import io.github.almightymutsum1.torrdeck.e2e.harness.RecordingClientFactory
import io.github.almightymutsum1.torrdeck.ui.screens.overview.OverviewDashboardScreen
import io.github.almightymutsum1.torrdeck.ui.viewmodel.RootDestination
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class OverviewDashboardE2ETest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun seedTwoServers(): Pair<ServerConfig, ServerConfig> {
        val qb = ServerConfig.create(
            name = "HomeNAS-qB",
            url = "https://qb.nas.example.com:8443",
            localURL = "http://nas.local:8080",
            preferLocalURL = true,
            username = "admin",
            password = "pw",
            type = ServerType.QBITTORRENT,
            isDefault = true
        )
        val tr = ServerConfig.create(
            name = "Seedbox-TR",
            url = "https://tr.seedbox.example.com:9091",
            username = "tr",
            password = "pw",
            type = ServerType.TRANSMISSION
        )
        return qb to tr
    }

    @Test
    @Config(sdk = [35], qualifiers = ComposeE2ERule.PHONE_QUALIFIER)
    fun f14_t1_01_overviewAggregateCardShowsCountsSpeedsAnd3x2Metrics() {
        val (qb, tr) = seedTwoServers()
        val factory = RecordingClientFactory()
        factory.getOrCreate(qb).apply {
            torrents = listOf(
                ComposeE2ERule.makeTorrent(serverID = qb.id, hash = "h1", state = TorrentUnifiedState.DOWNLOADING, dlSpeed = 2_097_152L, upSpeed = 0L),
                ComposeE2ERule.makeTorrent(serverID = qb.id, hash = "h2", state = TorrentUnifiedState.UPLOADING, dlSpeed = 0L, upSpeed = 5_242_880L)
            )
            transferState = ServerTransferState(dlInfoSpeed = 2_097_152L, upInfoSpeed = 5_242_880L, dlInfoData = 10_000_000_000L, upInfoData = 20_000_000_000L, freeSpaceOnDisk = 1_000_000_000_000L)
            version = "v4.3.9"
        }
        factory.getOrCreate(tr).apply {
            torrents = listOf(
                ComposeE2ERule.makeTorrent(serverID = tr.id, serverType = ServerType.TRANSMISSION, trNumericID = 1, hash = "h3", state = TorrentUnifiedState.ERROR, errorString = "Unregistered", dlSpeed = 0L, upSpeed = 0L)
            )
            transferState = ServerTransferState(dlInfoSpeed = 0L, upInfoSpeed = 0L, dlInfoData = 5_000_000_000L, upInfoData = 10_000_000_000L, freeSpaceOnDisk = 2_000_000_000_000L)
            version = "4.0.6"
        }
        val state = ComposeE2ERule.createTestAppState(servers = listOf(qb, tr), clientFactory = factory)
        runBlocking { state.refreshAllServers(reset = true) }

        ComposeE2ERule.setThemedContent(composeRule, state) {
            OverviewDashboardScreen(appState = state)
        }

        composeRule.onNodeWithTag("overview_summary_card").assertIsDisplayed()
        composeRule.onNodeWithText("全服数据总览").assertIsDisplayed()
        composeRule.onAllNodesWithText("2/2 台在线", substring = true).onFirst().assertIsDisplayed()
        composeRule.onNodeWithTag("overview_diagnostics_pill").assertIsDisplayed()
        composeRule.onNodeWithText("红种 1", substring = true, useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("overview_all_torrents_pill").assertIsDisplayed()
        listOf("总上传速度", "总下载速度", "本次上传", "本次下载", "总剩余空间", "累计上传", "累计下载", "累计分享率").forEach { label ->
            composeRule.onNode(
                hasText(label) and hasAnyAncestor(hasTestTag("overview_summary_card"))
            ).assertIsDisplayed()
        }
    }

    @Test
    @Config(sdk = [35], qualifiers = ComposeE2ERule.PHONE_QUALIFIER)
    fun f14_t1_02_overviewRedAndAllTorrentsPillsNavigateWithFilter() {
        val (qb, _) = seedTwoServers()
        val state = ComposeE2ERule.createTestAppState(servers = listOf(qb))
        state.torrentsByServer = mapOf(
            qb.id to listOf(
                ComposeE2ERule.makeTorrent(serverID = qb.id, hash = "err1", state = TorrentUnifiedState.ERROR)
            )
        )
        state.connectionStates = mapOf(qb.id to ServerConnectionState.Connected("v4.3.9"))

        ComposeE2ERule.setThemedContent(composeRule, state) {
            OverviewDashboardScreen(appState = state)
        }

        composeRule.onNodeWithTag("overview_diagnostics_pill").performClick()
        assertEquals(RootDestination.TRACKER_DIAGNOSTICS, state.activeDestination)

        state.openOverview()
        state.selectedServerID = qb.id
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("overview_all_torrents_pill").performClick()
        assertEquals(RootDestination.TORRENTS, state.activeDestination)
        assertNull(state.selectedServerID)
        assertEquals(StatusTabKey.ALL, state.selectedStatusTab)
    }

    @Test
    @Config(sdk = [35], qualifiers = ComposeE2ERule.PHONE_QUALIFIER)
    fun f14_t1_03_serverCardShowsRoutePillVersionBadgeAndAltSpeedTortoise() {
        val (qb, _) = seedTwoServers()
        val state = ComposeE2ERule.createTestAppState(servers = listOf(qb))
        state.connectionStates = mapOf(qb.id to ServerConnectionState.Connected("v4.3.9"))
        state.activeRouteByServer = mapOf(qb.id to ServerEndpointRoute.LOCAL)
        state.transferStateByServer = mapOf(
            qb.id to ServerTransferState(useAltSpeedLimits = true, alltimeUl = 2000L, alltimeDl = 1000L)
        )
        state.torrentsByServer = mapOf(
            qb.id to listOf(ComposeE2ERule.makeTorrent(serverID = qb.id, hash = "h1", state = TorrentUnifiedState.ERROR))
        )

        ComposeE2ERule.setThemedContent(composeRule, state) {
            OverviewDashboardScreen(appState = state)
        }

        composeRule.onNodeWithTag("overview_lazy_column").performScrollToNode(hasTestTag("overview_server_card_${qb.id}"))
        composeRule.onNodeWithText("内网").assertIsDisplayed()
        composeRule.onNodeWithText("v4.3.9").assertIsDisplayed()
        composeRule.onAllNodesWithText("累计分享率", substring = true).onLast().assertIsDisplayed()
        composeRule.onNodeWithText("异常种子", substring = true).assertIsDisplayed()
    }

    @Test
    @Config(sdk = [35], qualifiers = ComposeE2ERule.PHONE_QUALIFIER)
    fun f14_t1_04_tappingServerCardNavigatesToScopedTorrents() {
        val (qb, tr) = seedTwoServers()
        val state = ComposeE2ERule.createTestAppState(servers = listOf(qb, tr))
        state.connectionStates = mapOf(
            qb.id to ServerConnectionState.Connected("v4.3.9"),
            tr.id to ServerConnectionState.Connected("4.0.6")
        )

        ComposeE2ERule.setThemedContent(composeRule, state) {
            OverviewDashboardScreen(appState = state)
        }

        composeRule.onNodeWithTag("overview_lazy_column").performScrollToNode(hasTestTag("overview_server_card_${qb.id}"))
        composeRule.onNodeWithTag("overview_server_card_${qb.id}").performClick()
        assertEquals(qb.id, state.selectedServerID)
        assertEquals(RootDestination.TORRENTS, state.activeDestination)
    }

    @Test
    @Config(sdk = [35], qualifiers = ComposeE2ERule.PHONE_QUALIFIER)
    fun f14_t1_05_serverCardContextMenuOpensServerSettingsAndManagement() {
        val (qb, _) = seedTwoServers()
        val state = ComposeE2ERule.createTestAppState(servers = listOf(qb))
        state.connectionStates = mapOf(qb.id to ServerConnectionState.Connected("v4.3.9"))

        ComposeE2ERule.setThemedContent(composeRule, state) {
            OverviewDashboardScreen(appState = state)
        }

        composeRule.onNodeWithTag("overview_lazy_column").performScrollToNode(hasTestTag("overview_server_menu_${qb.id}"))
        composeRule.onNodeWithTag("overview_server_menu_${qb.id}").performClick()
        composeRule.onNodeWithText("服务器设置").performClick()
        assertEquals(RootDestination.SERVER_SETTINGS, state.activeDestination)
        assertEquals(qb.id, state.selectedServerID)

        state.openOverview()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("overview_manage_servers_button").performClick()
        assertEquals(RootDestination.SERVERS, state.activeDestination)
    }

    @Test
    @Config(sdk = [35], qualifiers = ComposeE2ERule.PHONE_QUALIFIER)
    fun f14_t2_01_overviewEmptyStateShownWhenNoServersConfigured() {
        val state = ComposeE2ERule.createTestAppState(servers = emptyList())
        ComposeE2ERule.setThemedContent(composeRule, state) {
            OverviewDashboardScreen(appState = state)
        }

        composeRule.onNodeWithTag("overview_empty_card").assertIsDisplayed()
        composeRule.onNodeWithText("前往添加服务器").assertIsDisplayed().performClick()
        assertEquals(RootDestination.SERVERS, state.activeDestination)
    }

    @Test
    @Config(sdk = [35], qualifiers = ComposeE2ERule.PHONE_QUALIFIER)
    fun f14_t2_02_disconnectedServerShowsInlineErrorAndRetryButton() {
        val (qb, tr) = seedTwoServers()
        val factory = RecordingClientFactory()
        factory.getOrCreate(tr).apply {
            shouldFailSync = "连接超时"
        }
        val state = ComposeE2ERule.createTestAppState(servers = listOf(qb, tr), clientFactory = factory)
        state.connectionStates = mapOf(
            qb.id to ServerConnectionState.Connected("v4.3.9"),
            tr.id to ServerConnectionState.Error("连接超时")
        )
        state.transferStateByServer = mapOf(
            qb.id to ServerTransferState(dlInfoSpeed = 1_048_576L, upInfoSpeed = 524_288L)
        )

        ComposeE2ERule.setThemedContent(composeRule, state) {
            OverviewDashboardScreen(appState = state)
        }

        composeRule.onNodeWithTag("overview_lazy_column").performScrollToNode(hasTestTag("overview_server_card_${tr.id}"))
        composeRule.onNodeWithText("连接超时").assertIsDisplayed()
        composeRule.onNodeWithText("重试").assertIsDisplayed().performClick()
        assertTrue(factory.getOrCreate(tr).syncCalls >= 1)
    }

    @Test
    @Config(sdk = [35], qualifiers = ComposeE2ERule.PHONE_QUALIFIER)
    fun f14_t2_03_singleUrlServerHidesRouteBadgeEvenWhenConnected() {
        val single = ServerConfig.create(
            name = "SingleRemote",
            url = "https://seedbox.example.com:8443",
            localURL = "",
            username = "u",
            password = "p"
        )
        val state = ComposeE2ERule.createTestAppState(servers = listOf(single))
        state.connectionStates = mapOf(single.id to ServerConnectionState.Connected("v5.0.0"))
        state.activeRouteByServer = mapOf(single.id to ServerEndpointRoute.REMOTE)

        ComposeE2ERule.setThemedContent(composeRule, state) {
            OverviewDashboardScreen(appState = state)
        }

        composeRule.onNodeWithTag("overview_lazy_column").performScrollToNode(hasTestTag("overview_server_card_${single.id}"))
        composeRule.onNodeWithText("内网").assertDoesNotExist()
        composeRule.onNodeWithText("公网").assertDoesNotExist()
    }

    @Test
    @Config(sdk = [35], qualifiers = ComposeE2ERule.PHONE_QUALIFIER)
    fun f14_t2_04_privacyHideAddressMasksServerCardUrl() {
        val (qb, _) = seedTwoServers()
        val state = ComposeE2ERule.createTestAppState(
            servers = listOf(qb),
            settings = GlobalSettings(agreedPrivacyPolicy = true, isHideAddress = true)
        )
        state.connectionStates = mapOf(qb.id to ServerConnectionState.Connected("v4.3.9"))

        ComposeE2ERule.setThemedContent(composeRule, state) {
            OverviewDashboardScreen(appState = state)
        }

        composeRule.onNodeWithTag("overview_lazy_column").performScrollToNode(hasTestTag("overview_server_card_${qb.id}"))
        assertTrue(composeRule.onAllNodesWithText("qb.nas.example.com", substring = true).fetchSemanticsNodes().isEmpty())
    }

    @Test
    @Config(sdk = [35], qualifiers = ComposeE2ERule.PHONE_QUALIFIER)
    fun f14_t2_05_overviewTopBarAddAndRefreshButtonsTriggerActions() {
        val (qb, tr) = seedTwoServers()
        val factory = RecordingClientFactory()
        val state = ComposeE2ERule.createTestAppState(servers = listOf(qb, tr), clientFactory = factory)
        ComposeE2ERule.setThemedContent(composeRule, state) {
            OverviewDashboardScreen(appState = state)
        }

        composeRule.onNodeWithTag("overview_add_torrent_button").performClick()
        assertTrue(state.showAddTorrentSheet)

        composeRule.onNodeWithTag("overview_refresh_button").performClick()
        composeRule.waitForIdle()
        assertEquals(1, factory.getOrCreate(qb).syncCalls)
        assertEquals(1, factory.getOrCreate(tr).syncCalls)
    }
}

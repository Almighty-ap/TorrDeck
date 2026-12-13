package io.github.almightymutsum1.torrdeck.e2e

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.github.almightymutsum1.torrdeck.core.engine.TorrentLinkDetector
import io.github.almightymutsum1.torrdeck.core.model.GlobalSettings
import io.github.almightymutsum1.torrdeck.core.model.RedTorrentBadgeMode
import io.github.almightymutsum1.torrdeck.core.model.ServerConfig
import io.github.almightymutsum1.torrdeck.core.model.ServerType
import io.github.almightymutsum1.torrdeck.core.model.TorrentUnifiedState
import io.github.almightymutsum1.torrdeck.e2e.harness.ComposeE2ERule
import io.github.almightymutsum1.torrdeck.e2e.harness.RecordingClientFactory
import io.github.almightymutsum1.torrdeck.ui.viewmodel.AppTab
import io.github.almightymutsum1.torrdeck.ui.viewmodel.ClipboardPromptState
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
class AdaptiveNavigationShellE2ETest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun twoServers(): List<ServerConfig> = listOf(
        ServerConfig.create(
            name = "HomeNAS-qB",
            url = "https://nas.example.com:8443",
            username = "admin",
            password = "pw",
            type = ServerType.QBITTORRENT,
            isDefault = true
        ),
        ServerConfig.create(
            name = "Seedbox-TR",
            url = "http://seedbox.example.com:9091",
            username = "u",
            password = "p",
            type = ServerType.TRANSMISSION
        )
    )

    @Test
    @Config(sdk = [35], qualifiers = ComposeE2ERule.PHONE_QUALIFIER)
    fun f13_t1_01_phoneCompactLayoutShowsM3BottomNavigationBarAndSwitchesTabs() {
        val state = ComposeE2ERule.createTestAppState(servers = twoServers())
        ComposeE2ERule.setShellContent(composeRule, state, widthDp = 390, heightDp = 844)

        composeRule.onNodeWithTag("phone_compact_shell").assertIsDisplayed()
        composeRule.onNodeWithTag("bottom_nav_bar").assertIsDisplayed()
        composeRule.onNodeWithTag("nav_tab_data").assertIsDisplayed()
        composeRule.onNodeWithTag("nav_tab_tools").assertIsDisplayed()
        composeRule.onNodeWithTag("nav_tab_settings").assertIsDisplayed()

        composeRule.onNodeWithTag("nav_tab_tools").performClick()
        assertEquals(AppTab.TOOLS, state.navigation.selectedTab)
        composeRule.onNodeWithTag("screen_tools_hub").assertIsDisplayed()

        composeRule.onNodeWithTag("nav_tab_settings").performClick()
        assertEquals(AppTab.SETTINGS, state.navigation.selectedTab)
        composeRule.onNodeWithTag("screen_settings_hub").assertIsDisplayed()
    }

    @Test
    @Config(sdk = [35], qualifiers = ComposeE2ERule.TABLET_QUALIFIER)
    fun f13_t1_02_tabletExpandedLayoutShowsM3NavigationRail() {
        val state = ComposeE2ERule.createTestAppState(servers = twoServers())
        ComposeE2ERule.setShellContent(composeRule, state, widthDp = 1024, heightDp = 768)

        composeRule.onNodeWithTag("tablet_rail_shell").assertIsDisplayed()
        composeRule.onNodeWithTag("tablet_nav_rail").assertIsDisplayed()
        composeRule.onNodeWithTag("tablet_rail_content").assertIsDisplayed()
        composeRule.onNodeWithTag("bottom_nav_bar").assertDoesNotExist()
    }

    @Test
    @Config(sdk = [35], qualifiers = ComposeE2ERule.PHONE_QUALIFIER)
    fun f13_t1_03_toolsTabDisplaysDiagnosticsBadgeAccordingToPolicy(): Unit = runBlocking {
        val srvs = twoServers()
        val factory = RecordingClientFactory()
        factory.getOrCreate(srvs[0]).torrents = (1..12).map { i ->
            ComposeE2ERule.makeTorrent(
                serverID = srvs[0].id,
                hash = "err$i",
                state = TorrentUnifiedState.ERROR,
                errorString = "Unregistered"
            )
        }
        val state = ComposeE2ERule.createTestAppState(
            servers = srvs,
            settings = GlobalSettings(
                agreedPrivacyPolicy = true,
                redTorrentBadgeMode = RedTorrentBadgeMode.ALWAYS
            ),
            clientFactory = factory
        )
        state.refreshAllServers(reset = true)
        ComposeE2ERule.setShellContent(composeRule, state, widthDp = 390, heightDp = 844)

        composeRule.onNodeWithTag("nav_tab_tools_badge", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText("12", useUnmergedTree = true).assertIsDisplayed()

        composeRule.onNodeWithTag("nav_tab_tools").performClick()
        composeRule.onNodeWithTag("tools_hub_diagnostics_row").assertIsDisplayed()
        composeRule.onNodeWithTag("tools_hub_qb_logs_row").assertIsDisplayed()
        composeRule.onNodeWithTag("tools_hub_app_logs_row").assertIsDisplayed()
        composeRule.onNodeWithTag("tools_hub_servers_row").assertIsDisplayed()
    }

    @Test
    @Config(sdk = [35], qualifiers = ComposeE2ERule.PHONE_QUALIFIER)
    fun f13_t1_04_privacyPolicySheetBlocksFirstLaunchUntilAgreed() {
        val state = ComposeE2ERule.createTestAppState(
            settings = GlobalSettings(agreedPrivacyPolicy = false)
        )
        ComposeE2ERule.setShellContent(composeRule, state, widthDp = 390, heightDp = 844)

        composeRule.onNodeWithTag("privacy_policy_sheet").assertIsDisplayed()
        composeRule.onNodeWithTag("privacy_agree_button").performClick()

        composeRule.onNodeWithTag("privacy_policy_sheet").assertDoesNotExist()
        assertTrue(state.settings.agreedPrivacyPolicy)
    }

    @Test
    @Config(sdk = [35], qualifiers = ComposeE2ERule.TABLET_QUALIFIER)
    fun f13_t1_05_privacyModeInOverviewMasksServerAddresses() {
        val srvs = twoServers()
        val state = ComposeE2ERule.createTestAppState(
            servers = srvs,
            settings = GlobalSettings(agreedPrivacyPolicy = true, isHideAddress = true)
        )
        ComposeE2ERule.setShellContent(composeRule, state, widthDp = 1024, heightDp = 768)

        composeRule.onNodeWithText("nas.example.com", substring = true).assertDoesNotExist()
    }

    @Test
    @Config(sdk = [35], qualifiers = ComposeE2ERule.PHONE_QUALIFIER)
    fun f13_t2_01_settingsHubNavigatesToServersAndBack() {
        val state = ComposeE2ERule.createTestAppState(servers = emptyList())
        ComposeE2ERule.setShellContent(composeRule, state, widthDp = 390, heightDp = 844)

        composeRule.onNodeWithTag("nav_tab_settings").performClick()
        composeRule.onNodeWithTag("settings_hub_servers_row").assertIsDisplayed().performClick()
        assertEquals(RootDestination.SERVERS, state.activeDestination)
        composeRule.onNodeWithTag("top_bar_back_button").assertIsDisplayed().performClick()
        assertEquals(RootDestination.SETTINGS_HUB, state.activeDestination)
    }

    @Test
    @Config(sdk = [35], qualifiers = ComposeE2ERule.TABLET_QUALIFIER)
    fun f13_t2_02_retappingActiveDataTabPopsDetailToOverview() {
        val srvs = twoServers()
        val torrent = ComposeE2ERule.makeTorrent(serverID = srvs[0].id)
        val state = ComposeE2ERule.createTestAppState(servers = srvs)
        state.torrentsByServer = mapOf(srvs[0].id to listOf(torrent))
        state.openTorrentDetail(torrent.id)

        ComposeE2ERule.setShellContent(composeRule, state, widthDp = 1024, heightDp = 768)
        composeRule.onNodeWithTag("screen_torrent_detail").assertIsDisplayed()

        composeRule.onNodeWithTag("nav_tab_data").performClick()
        assertEquals(RootDestination.OVERVIEW, state.activeDestination)
        assertNull(state.activeDetailTorrentID)
    }

    @Test
    @Config(sdk = [35], qualifiers = ComposeE2ERule.PHONE_QUALIFIER)
    fun f13_t2_03_switchingTabsPreservesEachTabBackStack() {
        val srvs = twoServers()
        val state = ComposeE2ERule.createTestAppState(servers = srvs)
        state.openTorrents()

        ComposeE2ERule.setShellContent(composeRule, state, widthDp = 390, heightDp = 844)
        composeRule.onNodeWithTag("screen_torrents").assertIsDisplayed()

        composeRule.onNodeWithTag("nav_tab_settings").performClick()
        composeRule.onNodeWithTag("settings_hub_about_row").performClick()
        composeRule.onNodeWithTag("screen_about").assertIsDisplayed()

        composeRule.onNodeWithTag("nav_tab_data").performClick()
        composeRule.onNodeWithTag("screen_torrents").assertIsDisplayed()
        assertEquals(RootDestination.TORRENTS, state.activeDestination)
    }

    @Test
    @Config(sdk = [35], qualifiers = ComposeE2ERule.PHONE_QUALIFIER)
    fun f13_t2_04_diagnosticsBadgeHiddenByDefaultOffMode(): Unit = runBlocking {
        val srvs = twoServers()
        val factory = RecordingClientFactory()
        factory.getOrCreate(srvs[0]).torrents = listOf(
            ComposeE2ERule.makeTorrent(
                serverID = srvs[0].id,
                hash = "err1",
                state = TorrentUnifiedState.ERROR,
                errorString = "Unregistered"
            )
        )
        val state = ComposeE2ERule.createTestAppState(servers = srvs, clientFactory = factory)
        state.refreshAllServers(reset = true)
        ComposeE2ERule.setShellContent(composeRule, state, widthDp = 390, heightDp = 844)

        assertEquals(RedTorrentBadgeMode.OFF, state.settings.redTorrentBadgeMode)
        composeRule.onNodeWithTag("nav_tab_tools_badge", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    @Config(sdk = [35], qualifiers = ComposeE2ERule.PHONE_QUALIFIER)
    fun f13_t2_05_clipboardBannerRendersSilentAndDetectedStatesAndDismisses() {
        val state = ComposeE2ERule.createTestAppState(servers = twoServers())
        ComposeE2ERule.setShellContent(
            composeRule,
            state,
            widthDp = 390,
            heightDp = 844,
            onPasteFromClipboard = {
                state.handleClipboardPastedText("0123456789abcdef0123456789abcdef01234567")
            }
        )

        state.pendingClipboardPrompt = ClipboardPromptState.SilentChange(changeCount = 1)
        composeRule.onNodeWithTag("clipboard_sniff_banner").assertIsDisplayed()
        composeRule.onNodeWithTag("clipboard_paste_button").assertIsDisplayed()

        val detected = TorrentLinkDetector.detect(
            "magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567\n" +
                "magnet:?xt=urn:btih:fedcba9876543210fedcba9876543210fedcba98"
        )!!
        state.pendingClipboardPrompt = ClipboardPromptState.Detected(detected)
        composeRule.onNodeWithTag("clipboard_accept_button").assertIsDisplayed()
        composeRule.onNodeWithTag("clipboard_dismiss_button").performClick()
        assertNull(state.pendingClipboardPrompt)
    }
}

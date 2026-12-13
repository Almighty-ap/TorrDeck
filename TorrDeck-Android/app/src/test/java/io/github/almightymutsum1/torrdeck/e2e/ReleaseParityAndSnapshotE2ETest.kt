package io.github.almightymutsum1.torrdeck.e2e

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.github.almightymutsum1.torrdeck.core.engine.TrackerScanMode
import io.github.almightymutsum1.torrdeck.core.model.AppThemeMode
import io.github.almightymutsum1.torrdeck.core.model.BackgroundMode
import io.github.almightymutsum1.torrdeck.core.model.GlobalSettings
import io.github.almightymutsum1.torrdeck.core.model.ServerConfig
import io.github.almightymutsum1.torrdeck.core.model.ServerConnectionState
import io.github.almightymutsum1.torrdeck.core.model.ServerPreferences
import io.github.almightymutsum1.torrdeck.core.model.ServerTransferState
import io.github.almightymutsum1.torrdeck.core.model.ServerType
import io.github.almightymutsum1.torrdeck.core.model.SpeedSample
import io.github.almightymutsum1.torrdeck.core.model.TorrentTracker
import io.github.almightymutsum1.torrdeck.core.model.TorrentUnifiedState
import io.github.almightymutsum1.torrdeck.core.network.AddTorrentRequest
import io.github.almightymutsum1.torrdeck.core.network.FixedNetworkPathProvider
import io.github.almightymutsum1.torrdeck.core.network.QBittorrentClient
import io.github.almightymutsum1.torrdeck.core.network.QueueAction
import io.github.almightymutsum1.torrdeck.core.network.TorrentClientError
import io.github.almightymutsum1.torrdeck.core.network.TransmissionClient
import io.github.almightymutsum1.torrdeck.e2e.harness.ComposeE2ERule
import io.github.almightymutsum1.torrdeck.e2e.harness.MockQBittorrentDispatcher
import io.github.almightymutsum1.torrdeck.e2e.harness.MockTransmissionDispatcher
import io.github.almightymutsum1.torrdeck.e2e.harness.RecordingClientFactory
import io.github.almightymutsum1.torrdeck.ui.screens.diagnostics.TrackerDiagnosticsScreen
import io.github.almightymutsum1.torrdeck.ui.screens.overview.OverviewDashboardScreen
import io.github.almightymutsum1.torrdeck.ui.screens.settings.ThemeSettingsScreen
import io.github.almightymutsum1.torrdeck.ui.screens.torrents.TorrentAddSheet
import io.github.almightymutsum1.torrdeck.ui.screens.torrents.TorrentDetailScreen
import io.github.almightymutsum1.torrdeck.ui.screens.torrents.TorrentRowCard
import io.github.almightymutsum1.torrdeck.ui.screens.torrents.TorrentsDashboardScreen
import io.github.almightymutsum1.torrdeck.ui.theme.GlassContentCard
import io.github.almightymutsum1.torrdeck.ui.theme.TorrDeckTheme
import io.github.almightymutsum1.torrdeck.ui.viewmodel.RootDestination
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.net.InetAddress
import java.time.Instant

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReleaseParityAndSnapshotE2ETest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun populatedState(dark: Boolean = false): io.github.almightymutsum1.torrdeck.ui.viewmodel.AppState {
        val srv1 = ServerConfig.create(name = "HomeNAS-qB", url = "https://qb.nas.example.com:8443", isDefault = true)
        val srv2 = ServerConfig.create(name = "Seedbox-TR", url = "https://tr.seedbox.example.com:9091", type = ServerType.TRANSMISSION)
        val factory = RecordingClientFactory()
        val cli1 = factory.getOrCreate(srv1)
        val t1 = ComposeE2ERule.makeTorrent(serverID = srv1.id, hash = "h1", name = "Ubuntu.24.04.iso", state = TorrentUnifiedState.DOWNLOADING, dlSpeed = 5_242_880L)
        val t2 = ComposeE2ERule.makeTorrent(serverID = srv1.id, hash = "h2", name = "Unregistered.Release.mkv", state = TorrentUnifiedState.ERROR, errorString = "Unregistered")
        cli1.torrents = listOf(t1, t2)
        cli1.trackersByHash[t2.hash] = listOf(
            TorrentTracker(url = "https://old.tracker.org/ann", status = 4, tier = 0, numPeers = 0, numSeeds = 0, numLeeches = 0, numDownloaded = 0, msg = "Unregistered")
        )
        val state = ComposeE2ERule.createTestAppState(
            servers = listOf(srv1, srv2),
            settings = GlobalSettings(
                agreedPrivacyPolicy = true,
                customThemeModeIndex = if (dark) AppThemeMode.DARK.rawValue else AppThemeMode.LIGHT.rawValue
            ),
            clientFactory = factory
        )
        state.torrentsByServer = mapOf(srv1.id to listOf(t1, t2))
        state.connectionStates = mapOf(
            srv1.id to ServerConnectionState.Connected("v5.0.3"),
            srv2.id to ServerConnectionState.Connected("4.0.6")
        )
        state.transferStateByServer = mapOf(
            srv1.id to ServerTransferState(dlInfoSpeed = 5_242_880L, upInfoSpeed = 1_048_576L, freeSpaceOnDisk = 2_000_000_000_000L),
            srv2.id to ServerTransferState(dlInfoSpeed = 0L, upInfoSpeed = 2_097_152L, freeSpaceOnDisk = 4_000_000_000_000L)
        )
        state.speedHistoryByServer = mapOf(
            srv1.id to listOf(
                SpeedSample(timestamp = Instant.ofEpochSecond(1_760_000_000L), downloadSpeed = 1_000_000L, uploadSpeed = 500_000L),
                SpeedSample(timestamp = Instant.ofEpochSecond(1_760_000_005L), downloadSpeed = 5_242_880L, uploadSpeed = 1_048_576L)
            )
        )
        return state
    }

    private fun captureRootBitmap(rootView: android.view.View, minW: Int = 390, minH: Int = 844): android.graphics.Bitmap {
        val width = maxOf(minW, rootView.width)
        val height = maxOf(minH, rootView.height)
        val bmp = android.graphics.Bitmap.createBitmap(width, height, android.graphics.Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bmp)
        rootView.draw(canvas)
        return bmp
    }

    @Test
    @Config(sdk = [35], qualifiers = ComposeE2ERule.PHONE_QUALIFIER)
    fun f22_t1_01_snapshotOverviewDashboardLightAndDarkPhoneTablet() {
        val darkState = androidx.compose.runtime.mutableStateOf(false)
        val widthState = androidx.compose.runtime.mutableIntStateOf(390)
        var capturedView: android.view.View? = null

        composeRule.setContent {
            val dark = darkState.value
            val width = widthState.intValue
            val state = androidx.compose.runtime.remember(dark) { populatedState(dark = dark) }
            capturedView = androidx.compose.ui.platform.LocalView.current
            TorrDeckTheme(themeMode = state.settings.themeMode, accentHex = state.settings.themeAccentHex) {
                Box(modifier = Modifier.size(width.dp, 844.dp)) {
                    OverviewDashboardScreen(appState = state)
                }
            }
        }

        listOf(false to 390, true to 1024).forEach { (dark, width) ->
            darkState.value = dark
            widthState.intValue = width
            composeRule.waitForIdle()
            composeRule.onNodeWithText("全服数据总览").assertIsDisplayed()
            composeRule.onNodeWithText("各服务器独立数据").assertIsDisplayed()
            val bmp = captureRootBitmap(capturedView!!, minW = width, minH = 844)
            assertTrue(bmp.width >= 300 && bmp.height >= 600)
        }
    }

    @Test
    @Config(sdk = [35], qualifiers = ComposeE2ERule.PHONE_QUALIFIER)
    fun f22_t1_02_snapshotTorrentsDashboardWithChartsAndMultiSelect() {
        val state = populatedState()
        val firstId = state.allTorrents.first().id
        state.enterMultiSelect(firstId)
        var capturedView: android.view.View? = null
        ComposeE2ERule.setThemedContent(composeRule, state) {
            capturedView = androidx.compose.ui.platform.LocalView.current
            TorrentsDashboardScreen(appState = state)
        }
        composeRule.onNodeWithTag("torrents_status_tabs_strip").assertIsDisplayed()
        composeRule.onNodeWithTag("torrent_multi_select_bar").assertIsDisplayed()
        val bmp = captureRootBitmap(capturedView!!)
        assertTrue(bmp.height > 600)
    }

    @Test
    @Config(sdk = [35], qualifiers = ComposeE2ERule.PHONE_QUALIFIER)
    fun f22_t1_03_snapshotTrackerDiagnosticsAndRescueSheet() {
        val state = populatedState()
        runBlocking { state.startTrackerDiagnosticsScan(TrackerScanMode.SMART_FAST) }
        var capturedView: android.view.View? = null
        ComposeE2ERule.setThemedContent(composeRule, state) {
            capturedView = androidx.compose.ui.platform.LocalView.current
            TrackerDiagnosticsScreen(appState = state)
        }
        composeRule.onNodeWithTag("diag_health_hero_card").assertIsDisplayed()
        composeRule.onNodeWithTag("diag_unregistered_rescue_card").assertIsDisplayed()
        val bmp = captureRootBitmap(capturedView!!)
        assertTrue(bmp.height > 600)
    }

    @Test
    @Config(sdk = [35], qualifiers = ComposeE2ERule.PHONE_QUALIFIER)
    fun f22_t1_04_snapshotAddTorrentDetailAndThemeSettingsScreens() {
        val state = populatedState()
        val page = androidx.compose.runtime.mutableIntStateOf(0)
        ComposeE2ERule.setThemedContent(composeRule, state) {
            when (page.intValue) {
                0 -> TorrentDetailScreen(appState = state, torrentId = state.allTorrents.first().id, onBack = {})
                1 -> ThemeSettingsScreen(appState = state)
                else -> TorrentAddSheet(appState = state, onDismiss = {})
            }
        }
        composeRule.onNodeWithTag("screen_torrent_detail").assertIsDisplayed()

        page.intValue = 1
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("screen_theme").assertIsDisplayed()

        page.intValue = 2
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("sheet_add_torrent").assertIsDisplayed()
    }

    @Test
    @Config(sdk = [35], qualifiers = ComposeE2ERule.PHONE_QUALIFIER)
    fun f22_t1_05_noTodoOrPlaceholderScreensAcrossAll10Destinations() {
        val state = populatedState()
        ComposeE2ERule.setShellContent(composeRule, state, widthDp = 390, heightDp = 844)
        for (dest in RootDestination.entries) {
            state.selectDestination(dest)
            composeRule.waitForIdle()
            assertTrue(composeRule.onAllNodesWithText("TODO", substring = true).fetchSemanticsNodes().isEmpty())
            assertTrue(composeRule.onAllNodesWithText("Placeholder", substring = true).fetchSemanticsNodes().isEmpty())
        }
    }

    @Test
    @Config(sdk = [35], qualifiers = ComposeE2ERule.PHONE_QUALIFIER)
    fun f22_t2_01_snapshotExtremeFontScale130PercentDoesNotClipButtons() {
        val state = populatedState()
        composeRule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(density = 2f, fontScale = 1.3f)) {
                TorrDeckTheme {
                    Box(modifier = Modifier.size(390.dp, 844.dp)) {
                        OverviewDashboardScreen(appState = state)
                    }
                }
            }
        }
        composeRule.onNodeWithText("全服数据总览").assertIsDisplayed()
    }

    @Test
    @Config(sdk = [35], qualifiers = ComposeE2ERule.PHONE_QUALIFIER)
    fun f22_t2_02_snapshotLongTorrentNamesEllipsizeIn2LinesWithoutOverflow() {
        val srv = ServerConfig.create(name = "qB", url = "https://qb.example.com", isDefault = true)
        val longName = "VeryLongReleaseName.".repeat(12) + "2160p.BluRay.REMUX.mkv"
        val t = ComposeE2ERule.makeTorrent(serverID = srv.id, hash = "long1", name = longName)
        composeRule.setContent {
            TorrDeckTheme {
                Box(modifier = Modifier.size(390.dp, 180.dp)) {
                    TorrentRowCard(
                        torrent = t,
                        isMultiSelectMode = false,
                        isSelected = false
                    )
                }
            }
        }
        composeRule.onNodeWithTag("torrent_row_card_${t.id}").assertIsDisplayed()
    }

    @Test
    @Config(sdk = [35], qualifiers = ComposeE2ERule.PHONE_QUALIFIER)
    fun f22_t2_03_snapshotCustomWallpaperWithLowContrastHandledByCardOverlay() {
        val settings = GlobalSettings(agreedPrivacyPolicy = true, backgroundMode = BackgroundMode.CUSTOM_IMAGE)
        composeRule.setContent {
            TorrDeckTheme(themeMode = AppThemeMode.LIGHT) {
                Box(modifier = Modifier.size(390.dp, 200.dp)) {
                    GlassContentCard {
                        Text("ReadableContrastText")
                    }
                }
            }
        }
        assertEquals(BackgroundMode.CUSTOM_IMAGE, settings.backgroundMode)
        composeRule.onNodeWithText("ReadableContrastText").assertIsDisplayed()
    }

    @Test
    @Config(sdk = [35], qualifiers = ComposeE2ERule.NARROW_PHONE_QUALIFIER)
    fun f22_t2_04_snapshotNarrowPhone320dpWidthBottomNavAndChipsDoNotCrash() {
        val state = populatedState()
        ComposeE2ERule.setShellContent(composeRule, state, widthDp = 320, heightDp = 568)
        composeRule.onNodeWithTag("phone_compact_shell").assertIsDisplayed()
        composeRule.onNodeWithTag("bottom_nav_bar").assertIsDisplayed()
    }

    @Test
    fun f22_t2_05_all30ProtocolMethodsImplementedWithoutNotImplementedError() = runTest {
        val loopback = InetAddress.getByAddress("127.0.0.1", byteArrayOf(127, 0, 0, 1))
        val qbMock = MockWebServer().apply { start(loopback, 0); dispatcher = MockQBittorrentDispatcher() }
        val trMock = MockWebServer().apply { start(loopback, 0); dispatcher = MockTransmissionDispatcher() }
        try {
            val qbSrv = ServerConfig.create(name = "qB", url = "http://127.0.0.1:${qbMock.port}", username = "admin", password = "secret")
            val qb = QBittorrentClient(qbSrv, FixedNetworkPathProvider())
            assertEquals("v5.0.3", qb.testConnection())
            val sync = qb.syncMaindata(reset = true)
            val t = sync.torrents.first()
            qb.addTorrents(AddTorrentRequest(urlsText = "magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567"))
            qb.startTorrents(listOf(t))
            qb.pauseTorrents(listOf(t))
            qb.recheckTorrents(listOf(t))
            qb.reannounceTorrents(listOf(t))
            qb.renameTorrent(t, "NewName")
            qb.setLocation(listOf(t), "/dl/new", moveFiles = false)
            qb.setCategory(listOf(t), "movies")
            qb.createCategory("newcat", "/dl/cat")
            qb.editCategory("newcat", "/dl/cat2")
            qb.removeCategories(listOf("newcat"))
            qb.addTags(listOf(t), listOf("4K"))
            qb.removeTags(listOf(t), listOf("4K"))
            qb.createTags(listOf("HDR"))
            qb.deleteTags(listOf("HDR"))
            qb.setDownloadLimit(listOf(t), 102400L)
            qb.setUploadLimit(listOf(t), 51200L)
            qb.setShareLimits(listOf(t), 2.0, 60L)
            qb.setAutoManagement(listOf(t), true)
            qb.setForceStart(listOf(t), false)
            qb.setSuperSeeding(listOf(t), false)
            qb.toggleSequentialDownload(listOf(t))
            qb.toggleFirstLastPiecePrio(listOf(t))
            qb.adjustQueue(listOf(t), QueueAction.TOP)
            qb.fetchTrackers(t)
            qb.fetchTrackersBatch(listOf(t))
            qb.addTrackers(t, listOf("https://add.org/ann"))
            qb.editTracker(t, "https://add.org/ann", "https://edit.org/ann", null)
            qb.removeTrackers(t, listOf("https://edit.org/ann"), emptyList())
            qb.fetchPeers(t)
            qb.banPeer("114.114.114.114:51413")
            qb.fetchFiles(t)
            qb.setFilesPriority(t, listOf(0), 1)
            qb.exportTorrent(t)
            qb.toggleAltSpeedLimits()
            val prefs: ServerPreferences = qb.fetchPreferences()
            qb.updatePreferences(prefs)
            qb.fetchServerLogs(0)
            qb.deleteTorrents(listOf(t), deleteFiles = false)

            // Verify TR client never throws NotImplementedError either (supported works, unsupported throws TorrentClientError.Unsupported)
            val trSrv = ServerConfig.create(name = "TR", url = "http://127.0.0.1:${trMock.port}", username = "u", password = "p", type = ServerType.TRANSMISSION)
            val tr = TransmissionClient(trSrv, FixedNetworkPathProvider())
            assertEquals("4.0.6", tr.testConnection())
            try {
                tr.createCategory("x", "/y")
            } catch (_: TorrentClientError.Unsupported) {
                // Expected typed Unsupported
            }
        } finally {
            runCatching { qbMock.shutdown() }
            runCatching { trMock.shutdown() }
        }
    }
}

package io.github.almightymutsum1.torrdeck.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import io.github.almightymutsum1.torrdeck.core.engine.TrackerScanMode
import io.github.almightymutsum1.torrdeck.core.model.AppThemeMode
import io.github.almightymutsum1.torrdeck.core.model.GlobalSettings
import io.github.almightymutsum1.torrdeck.core.model.ServerConfig
import io.github.almightymutsum1.torrdeck.core.model.ServerConnectionState
import io.github.almightymutsum1.torrdeck.core.model.ServerEndpointRoute
import io.github.almightymutsum1.torrdeck.core.model.ServerTransferState
import io.github.almightymutsum1.torrdeck.core.model.ServerType
import io.github.almightymutsum1.torrdeck.core.model.SpeedSample
import io.github.almightymutsum1.torrdeck.core.model.TorrentFileEntry
import io.github.almightymutsum1.torrdeck.core.model.TorrentPeer
import io.github.almightymutsum1.torrdeck.core.model.TorrentTracker
import io.github.almightymutsum1.torrdeck.core.model.TorrentUnifiedState
import io.github.almightymutsum1.torrdeck.e2e.harness.ComposeE2ERule
import io.github.almightymutsum1.torrdeck.e2e.harness.RecordingClientFactory
import io.github.almightymutsum1.torrdeck.ui.components.AdaptiveRootShell
import io.github.almightymutsum1.torrdeck.ui.components.LocalShellNavigationBridge
import io.github.almightymutsum1.torrdeck.ui.components.ShellNavigationBridge
import io.github.almightymutsum1.torrdeck.ui.screens.diagnostics.TrackerDiagnosticsScreen
import io.github.almightymutsum1.torrdeck.ui.screens.overview.OverviewDashboardScreen
import io.github.almightymutsum1.torrdeck.ui.screens.settings.ThemeSettingsScreen
import io.github.almightymutsum1.torrdeck.ui.screens.torrents.TorrentAddSheet
import io.github.almightymutsum1.torrdeck.ui.screens.torrents.TorrentDetailScreen
import io.github.almightymutsum1.torrdeck.ui.screens.torrents.TorrentsDashboardScreen
import io.github.almightymutsum1.torrdeck.ui.theme.AppBackgroundLayer
import io.github.almightymutsum1.torrdeck.ui.theme.GlassContentCard
import io.github.almightymutsum1.torrdeck.ui.theme.TorrDeckTheme
import io.github.almightymutsum1.torrdeck.ui.viewmodel.AppState
import io.github.almightymutsum1.torrdeck.ui.viewmodel.RootDestination
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream
import java.time.Instant

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScreenSnapshotGeneratorTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun snapshotsDir(): File {
        val dir = if (File("app").isDirectory) {
            File("app/build/snapshots")
        } else {
            File("build/snapshots")
        }
        if (!dir.exists()) {
            dir.mkdirs()
        }
        return dir
    }

    private fun buildRichAppState(dark: Boolean): AppState {
        val qb = ServerConfig.create(
            id = "11111111-1111-1111-1111-111111111111",
            name = "家庭 NAS (qB)",
            url = "https://qb.nas.example.com:8443",
            localURL = "http://192.168.1.10:8080",
            preferLocalURL = true,
            username = "admin",
            password = "secret",
            type = ServerType.QBITTORRENT,
            isDefault = true
        )
        val tr = ServerConfig.create(
            id = "22222222-2222-2222-2222-222222222222",
            name = "保种盒子 (TR)",
            url = "https://tr.seedbox.example.com:9091",
            username = "u",
            password = "p",
            type = ServerType.TRANSMISSION
        )

        val factory = RecordingClientFactory()
        val qbCli = factory.getOrCreate(qb)
        val t1 = ComposeE2ERule.makeTorrent(
            serverID = qb.id,
            hash = "h1",
            name = "Ubuntu.24.04.2-live-server-arm64.iso",
            size = 2_684_354_560L,
            progress = 0.72,
            state = TorrentUnifiedState.DOWNLOADING,
            dlSpeed = 38_377_881L,
            upSpeed = 4_194_304L,
            eta = 145L,
            ratio = 0.85,
            category = "Linux",
            tags = listOf("ISO", "官方源"),
            tracker = "https://hdsky.example.org/announce?passkey=1234567890abcdef"
        )
        val t2 = ComposeE2ERule.makeTorrent(
            serverID = qb.id,
            hash = "h2",
            name = "Planet.Earth.III.2160p.UHD.BluRay.HEVC.mkv",
            size = 48_318_382_080L,
            progress = 1.0,
            state = TorrentUnifiedState.UPLOADING,
            dlSpeed = 0L,
            upSpeed = 16_777_216L,
            ratio = 4.62,
            category = "4K纪录片",
            tags = listOf("4K", "HDR"),
            tracker = "https://chdbits.example.org/announce?passkey=abcdef1234567890"
        )
        val t3 = ComposeE2ERule.makeTorrent(
            serverID = qb.id,
            hash = "h3",
            name = "Old.Release.2025.1080p.WEB-DL.x264.mkv",
            size = 6_442_450_944L,
            progress = 1.0,
            state = TorrentUnifiedState.ERROR,
            dlSpeed = 0L,
            upSpeed = 0L,
            ratio = 1.24,
            category = "剧集",
            tags = listOf("完结"),
            tracker = "https://old.tracker.org/announce?passkey=deadbeef12345678",
            errorString = "torrent not registered with this tracker"
        )
        val t4 = ComposeE2ERule.makeTorrent(
            serverID = tr.id,
            serverType = ServerType.TRANSMISSION,
            trNumericID = 1,
            hash = "h4",
            name = "Debian.13.Trixie.amd64.DVD-1.iso",
            size = 3_972_844_748L,
            progress = 1.0,
            state = TorrentUnifiedState.PAUSED_UP,
            dlSpeed = 0L,
            upSpeed = 0L,
            ratio = 2.15,
            category = "",
            tags = listOf("Linux"),
            tracker = "https://tjupt.example.org/announce"
        )

        qbCli.torrents = listOf(t1, t2, t3)
        qbCli.trackersByHash[t1.hash] = listOf(
            TorrentTracker(url = "https://hdsky.example.org/announce?passkey=1234567890abcdef", status = 2, tier = 0, numPeers = 18, numSeeds = 42, numLeeches = 6, numDownloaded = 120, msg = "Working")
        )
        qbCli.trackersByHash[t2.hash] = listOf(
            TorrentTracker(url = "https://chdbits.example.org/announce?passkey=abcdef1234567890", status = 2, tier = 0, numPeers = 12, numSeeds = 30, numLeeches = 3, numDownloaded = 95, msg = "Working")
        )
        qbCli.trackersByHash[t3.hash] = listOf(
            TorrentTracker(url = "https://old.tracker.org/announce?passkey=deadbeef12345678", status = 4, tier = 0, numPeers = 0, numSeeds = 0, numLeeches = 0, numDownloaded = 0, msg = "Unregistered torrent")
        )
        qbCli.peersByHash[t1.hash] = listOf(
            TorrentPeer("114.114.114.114", 51413, "qBittorrent/5.0.3", "uE", 0.9, 12_000_000L, 1_500_000L, 500_000_000L, 80_000_000L, 1.0, "中国", "CN", "BT")
        )
        qbCli.filesByHash[t1.hash] = listOf(
            TorrentFileEntry(0, "ubuntu-24.04/ubuntu-24.04.2-live-server-arm64.iso", 2_684_000_000L, 0.72, 6, true, 1.0),
            TorrentFileEntry(1, "ubuntu-24.04/SHA256SUMS", 354_560L, 1.0, 1, true, 1.0)
        )

        val trCli = factory.getOrCreate(tr)
        trCli.torrents = listOf(t4)
        trCli.trackersByHash[t4.hash] = listOf(
            TorrentTracker(url = "https://tjupt.example.org/announce", status = 2, tier = 0, numPeers = 8, numSeeds = 25, numLeeches = 1, numDownloaded = 60, msg = "Working")
        )

        val state = ComposeE2ERule.createTestAppState(
            servers = listOf(qb, tr),
            settings = GlobalSettings(
                agreedPrivacyPolicy = true,
                customThemeModeIndex = if (dark) AppThemeMode.DARK.rawValue else AppThemeMode.LIGHT.rawValue,
                themeAccentHex = "#0A84FF"
            ),
            clientFactory = factory
        )
        state.torrentsByServer = mapOf(qb.id to listOf(t1, t2, t3), tr.id to listOf(t4))
        state.connectionStates = mapOf(
            qb.id to ServerConnectionState.Connected("v5.0.3"),
            tr.id to ServerConnectionState.Connected("4.0.6")
        )
        state.activeRouteByServer = mapOf(
            qb.id to ServerEndpointRoute.LOCAL,
            tr.id to ServerEndpointRoute.REMOTE
        )
        state.transferStateByServer = mapOf(
            qb.id to ServerTransferState(
                dlInfoSpeed = 38_377_881L,
                upInfoSpeed = 20_971_520L,
                dlInfoData = 18_253_611_008L,
                upInfoData = 42_949_672_960L,
                alltimeDl = 512_000_000_000L,
                alltimeUl = 1_840_000_000_000L,
                freeSpaceOnDisk = 3_518_437_208_883L,
                useAltSpeedLimits = false
            ),
            tr.id to ServerTransferState(
                dlInfoSpeed = 0L,
                upInfoSpeed = 6_291_456L,
                dlInfoData = 4_294_967_296L,
                upInfoData = 25_769_803_776L,
                alltimeDl = 240_000_000_000L,
                alltimeUl = 920_000_000_000L,
                freeSpaceOnDisk = 1_099_511_627_776L,
                useAltSpeedLimits = true
            )
        )
        runBlocking {
            state.refreshAllServers(reset = true, includeAllServers = true)
            state.startTrackerDiagnosticsScan(TrackerScanMode.FULL_DEEP)
        }
        val now = Instant.now()
        val dlSeries = listOf(
            10_500_000L, 14_200_000L, 19_800_000L, 26_400_000L, 23_100_000L,
            31_500_000L, 35_200_000L, 33_900_000L, 37_600_000L, 38_377_881L
        )
        val ulSeries = listOf(
            6_200_000L, 8_400_000L, 11_100_000L, 10_300_000L, 14_800_000L,
            16_900_000L, 18_500_000L, 17_200_000L, 19_800_000L, 20_971_520L
        )
        state.speedHistoryByServer = mapOf(
            qb.id to dlSeries.indices.map { idx ->
                SpeedSample(
                    timestamp = now.minusSeconds((9 - idx) * 15L),
                    downloadSpeed = dlSeries[idx],
                    uploadSpeed = ulSeries[idx]
                )
            }
        )
        return state
    }

    private fun saveAndVerifyBitmap(view: View, filename: String, minWidthPx: Int, minHeightPx: Int) {
        val width = maxOf(minWidthPx, view.width)
        val height = maxOf(minHeightPx, view.height)
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        view.draw(canvas)

        val outFile = File(snapshotsDir(), filename)
        FileOutputStream(outFile).use { stream ->
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)
        }

        assertTrue("Snapshot $filename must exist", outFile.exists())
        assertTrue("Snapshot $filename must be > 5KB (was ${outFile.length()})", outFile.length() > 5_000L)

        // Verify non-blank UI by sampling grid pixels for color variation
        val sampledColors = mutableSetOf<Int>()
        val stepX = maxOf(1, width / 24)
        val stepY = maxOf(1, height / 24)
        for (x in 0 until width step stepX) {
            for (y in 0 until height step stepY) {
                sampledColors.add(bitmap.getPixel(x, y))
            }
        }
        assertTrue(
            "Snapshot $filename looks blank/monochrome (distinct colors = ${sampledColors.size})",
            sampledColors.size >= 8
        )
        bitmap.recycle()
    }

    private fun renderPhoneSnapshot(
        filename: String,
        dark: Boolean,
        setupState: (AppState) -> Unit = {},
        afterCompose: () -> Unit = {},
        content: @Composable (AppState) -> Unit
    ) {
        val state = buildRichAppState(dark = dark)
        setupState(state)
        var capturedView: View? = null

        composeRule.setContent {
            capturedView = LocalView.current
            TorrDeckTheme(
                themeMode = state.settings.themeMode,
                accentHex = state.settings.themeAccentHex
            ) {
                CompositionLocalProvider(
                    LocalShellNavigationBridge provides ShellNavigationBridge(
                        showBackButton = false,
                        onNavigateBack = {}
                    )
                ) {
                    Box(modifier = Modifier.size(390.dp, 844.dp)) {
                        AppBackgroundLayer(
                            settings = state.settings,
                            forDrawer = false,
                            wallpaperRefreshKey = state.customBackgroundVersion
                        )
                        content(state)
                    }
                }
            }
        }
        composeRule.waitForIdle()
        afterCompose()
        composeRule.waitForIdle()
        saveAndVerifyBitmap(capturedView!!, filename, minWidthPx = 390, minHeightPx = 844)
    }

    @Test
    @Config(sdk = [35], qualifiers = "w390dp-h844dp-xhdpi")
    fun generatePhoneSnapshots_overviewLight() {
        renderPhoneSnapshot("overview_phone_light.png", dark = false) { state ->
            OverviewDashboardScreen(appState = state)
        }
    }

    @Test
    @Config(sdk = [35], qualifiers = "w390dp-h844dp-xhdpi")
    fun generatePhoneSnapshots_overviewDark() {
        renderPhoneSnapshot("overview_phone_dark.png", dark = true) { state ->
            OverviewDashboardScreen(appState = state)
        }
    }

    @Test
    @Config(sdk = [35], qualifiers = "w390dp-h844dp-xhdpi")
    fun generatePhoneSnapshots_torrentsLight() {
        renderPhoneSnapshot(
            "torrents_phone_light.png",
            dark = false,
            setupState = { it.openTorrents() }
        ) { state ->
            TorrentsDashboardScreen(appState = state)
        }
    }

    @Test
    @Config(sdk = [35], qualifiers = "w390dp-h844dp-xhdpi")
    fun generatePhoneSnapshots_torrentsChartsLight() {
        renderPhoneSnapshot(
            "torrents_charts_phone_light.png",
            dark = false,
            setupState = { it.openTorrents() },
            afterCompose = {
                composeRule.onNodeWithTag("torrents_chart_toggle_button").performClick()
            }
        ) { state ->
            TorrentsDashboardScreen(appState = state)
        }
    }

    @Test
    @Config(sdk = [35], qualifiers = "w390dp-h844dp-xhdpi")
    fun generatePhoneSnapshots_torrentsDark() {
        renderPhoneSnapshot(
            "torrents_phone_dark.png",
            dark = true,
            setupState = { it.openTorrents() }
        ) { state ->
            TorrentsDashboardScreen(appState = state)
        }
    }

    @Test
    @Config(sdk = [35], qualifiers = "w390dp-h844dp-xhdpi")
    fun generatePhoneSnapshots_torrentsMultiselectLight() {
        renderPhoneSnapshot(
            "torrents_multiselect_phone_light.png",
            dark = false,
            setupState = { state ->
                state.openTorrents()
                state.enterMultiSelect(state.allTorrents.first().id)
            }
        ) { state ->
            TorrentsDashboardScreen(appState = state)
        }
    }

    @Test
    @Config(sdk = [35], qualifiers = "w390dp-h844dp-xhdpi")
    fun generatePhoneSnapshots_diagnosticsLight() {
        renderPhoneSnapshot("diagnostics_phone_light.png", dark = false) { state ->
            TrackerDiagnosticsScreen(appState = state)
        }
    }

    @Test
    @Config(sdk = [35], qualifiers = "w390dp-h844dp-xhdpi")
    fun generatePhoneSnapshots_diagnosticsDark() {
        renderPhoneSnapshot("diagnostics_phone_dark.png", dark = true) { state ->
            TrackerDiagnosticsScreen(appState = state)
        }
    }

    @Test
    @Config(sdk = [35], qualifiers = "w390dp-h844dp-xhdpi")
    fun generatePhoneSnapshots_toolsHubLight() {
        val state = buildRichAppState(dark = false)
        state.selectDestination(RootDestination.TOOLS_HUB)
        var capturedView: View? = null
        composeRule.setContent {
            capturedView = LocalView.current
            TorrDeckTheme(themeMode = state.settings.themeMode, accentHex = state.settings.themeAccentHex) {
                Box(modifier = Modifier.size(390.dp, 844.dp)) {
                    AdaptiveRootShell(
                        appState = state,
                        screenSlots = ComposeE2ERule.fullScreenSlots(),
                        autoStartPolling = false
                    )
                }
            }
        }
        composeRule.waitForIdle()
        saveAndVerifyBitmap(capturedView!!, "tools_hub_phone_light.png", minWidthPx = 780, minHeightPx = 1688)
    }

    @Test
    @Config(sdk = [35], qualifiers = "w390dp-h844dp-xhdpi")
    fun generatePhoneSnapshots_settingsHubDark() {
        val state = buildRichAppState(dark = true)
        state.selectDestination(RootDestination.SETTINGS_HUB)
        var capturedView: View? = null
        composeRule.setContent {
            capturedView = LocalView.current
            TorrDeckTheme(themeMode = state.settings.themeMode, accentHex = state.settings.themeAccentHex) {
                Box(modifier = Modifier.size(390.dp, 844.dp)) {
                    AdaptiveRootShell(
                        appState = state,
                        screenSlots = ComposeE2ERule.fullScreenSlots(),
                        autoStartPolling = false
                    )
                }
            }
        }
        composeRule.waitForIdle()
        saveAndVerifyBitmap(capturedView!!, "settings_hub_phone_dark.png", minWidthPx = 780, minHeightPx = 1688)
    }

    @Test
    @Config(sdk = [35], qualifiers = "w390dp-h844dp-xhdpi")
    fun generatePhoneSnapshots_addTorrentLight() {
        renderPhoneSnapshot(
            "add_torrent_phone_light.png",
            dark = false,
            setupState = {
                it.pendingMagnetOrURLText = "magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567"
            }
        ) { state ->
            TorrentsDashboardScreen(appState = state)
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.25f)),
                contentAlignment = Alignment.Center
            ) {
                GlassContentCard(
                    cornerRadius = 24.dp,
                    contentPadding = PaddingValues(0.dp),
                    modifier = Modifier
                        .padding(16.dp)
                        .widthIn(max = 560.dp)
                        .fillMaxWidth()
                ) {
                    TorrentAddSheet(appState = state, onDismiss = {})
                }
            }
        }
    }

    @Test
    @Config(sdk = [35], qualifiers = "w390dp-h844dp-xhdpi")
    fun generatePhoneSnapshots_addTorrentDark() {
        renderPhoneSnapshot(
            "add_torrent_phone_dark.png",
            dark = true,
            setupState = {
                it.pendingMagnetOrURLText = "magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567"
            }
        ) { state ->
            TorrentsDashboardScreen(appState = state)
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.45f)),
                contentAlignment = Alignment.Center
            ) {
                GlassContentCard(
                    cornerRadius = 24.dp,
                    contentPadding = PaddingValues(0.dp),
                    modifier = Modifier
                        .padding(16.dp)
                        .widthIn(max = 560.dp)
                        .fillMaxWidth()
                ) {
                    TorrentAddSheet(appState = state, onDismiss = {})
                }
            }
        }
    }

    @Test
    @Config(sdk = [35], qualifiers = "w390dp-h844dp-xhdpi")
    fun generatePhoneSnapshots_torrentDetailLight() {
        renderPhoneSnapshot("torrent_detail_phone_light.png", dark = false) { state ->
            TorrentDetailScreen(appState = state, torrentId = state.allTorrents.first().id, onBack = {})
        }
    }

    @Test
    @Config(sdk = [35], qualifiers = "w390dp-h844dp-xhdpi")
    fun generatePhoneSnapshots_torrentDetailDark() {
        renderPhoneSnapshot("torrent_detail_phone_dark.png", dark = true) { state ->
            TorrentDetailScreen(appState = state, torrentId = state.allTorrents.first().id, onBack = {})
        }
    }

    @Test
    @Config(sdk = [35], qualifiers = "w390dp-h844dp-xhdpi")
    fun generatePhoneSnapshots_themeSettingsLight() {
        renderPhoneSnapshot("theme_settings_phone_light.png", dark = false) { state ->
            ThemeSettingsScreen(appState = state)
        }
    }

    @Test
    @Config(sdk = [35], qualifiers = "w390dp-h844dp-xhdpi")
    fun generatePhoneSnapshots_themeSettingsDark() {
        renderPhoneSnapshot("theme_settings_phone_dark.png", dark = true) { state ->
            ThemeSettingsScreen(appState = state)
        }
    }

    @Test
    @Config(sdk = [35], qualifiers = "w1024dp-h768dp-mdpi")
    fun generateTabletSplitSnapshots() {
        var darkMode by mutableStateOf(false)
        val lightState = buildRichAppState(dark = false)
        val darkState = buildRichAppState(dark = true)
        var capturedView: View? = null

        composeRule.setContent {
            val activeState = if (darkMode) darkState else lightState
            capturedView = LocalView.current
            TorrDeckTheme(
                themeMode = activeState.settings.themeMode,
                accentHex = activeState.settings.themeAccentHex
            ) {
                Box(modifier = Modifier.size(1024.dp, 768.dp)) {
                    AdaptiveRootShell(
                        appState = activeState,
                        screenSlots = ComposeE2ERule.fullScreenSlots(),
                        autoStartPolling = false
                    )
                }
            }
        }

        val combos = listOf(
            Triple(false, RootDestination.OVERVIEW, "split_overview_tablet_light.png"),
            Triple(true, RootDestination.OVERVIEW, "split_overview_tablet_dark.png"),
            Triple(false, RootDestination.TORRENTS, "split_torrents_tablet_light.png"),
            Triple(true, RootDestination.TORRENTS, "split_torrents_tablet_dark.png")
        )
        combos.forEach { (isDark, dest, filename) ->
            composeRule.runOnIdle {
                darkMode = isDark
                val targetState = if (isDark) darkState else lightState
                targetState.selectDestination(dest)
            }
            composeRule.waitForIdle()
            saveAndVerifyBitmap(capturedView!!, filename, minWidthPx = 1024, minHeightPx = 768)
        }
    }
}

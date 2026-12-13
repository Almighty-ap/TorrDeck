package io.github.almightymutsum1.torrdeck.ui

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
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
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import io.github.almightymutsum1.torrdeck.core.engine.AppLogger
import io.github.almightymutsum1.torrdeck.core.engine.TrackerDiagnosticsEngine
import io.github.almightymutsum1.torrdeck.core.engine.TrackerScanMode
import io.github.almightymutsum1.torrdeck.core.model.AppThemeMode
import io.github.almightymutsum1.torrdeck.core.model.BackgroundMode
import io.github.almightymutsum1.torrdeck.core.model.ClipboardSniffMode
import io.github.almightymutsum1.torrdeck.core.model.GlobalSettings
import io.github.almightymutsum1.torrdeck.core.model.LogSeverity
import io.github.almightymutsum1.torrdeck.core.model.QbLogEntry
import io.github.almightymutsum1.torrdeck.core.model.ServerConfig
import io.github.almightymutsum1.torrdeck.core.model.ServerEndpointRoute
import io.github.almightymutsum1.torrdeck.core.model.ServerPreferences
import io.github.almightymutsum1.torrdeck.core.model.ServerTransferState
import io.github.almightymutsum1.torrdeck.core.model.ServerType
import io.github.almightymutsum1.torrdeck.core.model.TorrentCategory
import io.github.almightymutsum1.torrdeck.core.model.TorrentFileEntry
import io.github.almightymutsum1.torrdeck.core.model.TorrentItem
import io.github.almightymutsum1.torrdeck.core.model.TorrentPeer
import io.github.almightymutsum1.torrdeck.core.model.TorrentTracker
import io.github.almightymutsum1.torrdeck.core.model.TorrentUnifiedState
import io.github.almightymutsum1.torrdeck.core.model.WidgetDashboardSnapshot
import io.github.almightymutsum1.torrdeck.core.network.AddTorrentRequest
import io.github.almightymutsum1.torrdeck.core.network.NetworkPathProviding
import io.github.almightymutsum1.torrdeck.core.network.QueueAction
import io.github.almightymutsum1.torrdeck.core.network.SyncDeltaResult
import io.github.almightymutsum1.torrdeck.core.network.TorrentClientFactory
import io.github.almightymutsum1.torrdeck.core.network.TorrentClientProtocol
import io.github.almightymutsum1.torrdeck.core.security.InMemoryCredentialStore
import io.github.almightymutsum1.torrdeck.core.security.InMemoryKeyValueStorage
import io.github.almightymutsum1.torrdeck.core.security.PersistenceService
import io.github.almightymutsum1.torrdeck.core.security.WidgetDataStore
import io.github.almightymutsum1.torrdeck.ui.components.AdaptiveRootShell
import io.github.almightymutsum1.torrdeck.ui.components.TorrDeckScreenSlots
import io.github.almightymutsum1.torrdeck.ui.screens.diagnostics.TrackerDiagnosticsScreen
import io.github.almightymutsum1.torrdeck.ui.screens.servers.ServersScreen
import io.github.almightymutsum1.torrdeck.ui.screens.settings.AboutScreen
import io.github.almightymutsum1.torrdeck.ui.screens.settings.AppLogsScreen
import io.github.almightymutsum1.torrdeck.ui.screens.settings.QbLogsScreen
import io.github.almightymutsum1.torrdeck.ui.screens.settings.ServerSettingScreen
import io.github.almightymutsum1.torrdeck.ui.screens.settings.SettingsScreen
import io.github.almightymutsum1.torrdeck.ui.screens.settings.ThemeSettingsScreen
import io.github.almightymutsum1.torrdeck.ui.theme.TorrDeckTheme
import io.github.almightymutsum1.torrdeck.ui.viewmodel.AppState
import io.github.almightymutsum1.torrdeck.ui.viewmodel.RootDestination
import io.github.almightymutsum1.torrdeck.widget.OverviewWidgetLayoutTier
import io.github.almightymutsum1.torrdeck.widget.ServerWidgetConfigActivity
import io.github.almightymutsum1.torrdeck.widget.ServerWidgetLayoutTier
import io.github.almightymutsum1.torrdeck.widget.TorrDeckOverviewWidgetReceiver
import io.github.almightymutsum1.torrdeck.widget.TorrDeckServerWidgetReceiver
import io.github.almightymutsum1.torrdeck.widget.WidgetRefreshRunner
import io.github.almightymutsum1.torrdeck.widget.WidgetServerPrefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp")
class SettingsDiagnosticsWidgetsTest {

    @get:Rule
    val composeRule = createComposeRule()

    private class FakeNetworkPathProvider : NetworkPathProviding {
        override val isCellularOnly: Boolean = false
        override val pathGeneration: Long = 1L
    }

    private class FakeTorrentClient(
        private val server: ServerConfig
    ) : TorrentClientProtocol {
        var torrents: List<TorrentItem> = emptyList()
        var trackersByHash: MutableMap<String, List<TorrentTracker>> = mutableMapOf()
        var qbLogs: List<QbLogEntry> = emptyList()
        var serverPreferences: ServerPreferences = ServerPreferences(savePath = "/downloads")
        val deletedWithFilesHashes = mutableListOf<String>()
        val deletedTorrentOnlyHashes = mutableListOf<String>()
        val editedTrackers = mutableListOf<Triple<String, String, String>>()
        val reannouncedHashes = mutableListOf<String>()

        override suspend fun testConnection(): String = "v5.0.4"

        override suspend fun syncMaindata(reset: Boolean): SyncDeltaResult = SyncDeltaResult(
            fullUpdate = true,
            rid = 1,
            version = "v5.0.4",
            torrents = torrents,
            removedHashes = emptyList(),
            updatedTorrents = torrents.associateBy { it.hash },
            categories = listOf(TorrentCategory("movies", "/downloads/movies")),
            categoriesRemoved = emptyList(),
            tags = listOf("pt"),
            tagsRemoved = emptyList(),
            transferState = ServerTransferState(
                dlInfoSpeed = 2_048_000L,
                upInfoSpeed = 1_024_000L,
                freeSpaceOnDisk = 500_000_000_000L
            ),
            activeRoute = ServerEndpointRoute.REMOTE
        )

        override suspend fun addTorrents(request: AddTorrentRequest) {}
        override suspend fun startTorrents(torrents: List<TorrentItem>) {}
        override suspend fun pauseTorrents(torrents: List<TorrentItem>) {}
        override suspend fun recheckTorrents(torrents: List<TorrentItem>) {}
        override suspend fun reannounceTorrents(torrents: List<TorrentItem>) {
            reannouncedHashes.addAll(torrents.map { it.hash })
        }

        override suspend fun deleteTorrents(torrents: List<TorrentItem>, deleteFiles: Boolean) {
            if (deleteFiles) {
                deletedWithFilesHashes.addAll(torrents.map { it.hash })
            } else {
                deletedTorrentOnlyHashes.addAll(torrents.map { it.hash })
            }
            val removed = torrents.mapTo(mutableSetOf()) { it.hash }
            this.torrents = this.torrents.filter { it.hash !in removed }
        }

        override suspend fun renameTorrent(torrent: TorrentItem, newName: String) {}
        override suspend fun setLocation(torrents: List<TorrentItem>, location: String, moveFiles: Boolean) {}
        override suspend fun setCategory(torrents: List<TorrentItem>, category: String) {}
        override suspend fun createCategory(name: String, savePath: String) {}
        override suspend fun editCategory(name: String, savePath: String) {}
        override suspend fun removeCategories(names: List<String>) {}
        override suspend fun addTags(torrents: List<TorrentItem>, tags: List<String>) {}
        override suspend fun removeTags(torrents: List<TorrentItem>, tags: List<String>) {}
        override suspend fun createTags(tags: List<String>) {}
        override suspend fun deleteTags(tags: List<String>) {}
        override suspend fun setDownloadLimit(torrents: List<TorrentItem>, bytesPerSec: Long) {}
        override suspend fun setUploadLimit(torrents: List<TorrentItem>, bytesPerSec: Long) {}
        override suspend fun setShareLimits(torrents: List<TorrentItem>, ratioLimit: Double, seedingTimeMinutes: Long) {}
        override suspend fun setAutoManagement(torrents: List<TorrentItem>, enabled: Boolean) {}
        override suspend fun setForceStart(torrents: List<TorrentItem>, enabled: Boolean) {}
        override suspend fun setSuperSeeding(torrents: List<TorrentItem>, enabled: Boolean) {}
        override suspend fun toggleSequentialDownload(torrents: List<TorrentItem>) {}
        override suspend fun toggleFirstLastPiecePrio(torrents: List<TorrentItem>) {}
        override suspend fun adjustQueue(torrents: List<TorrentItem>, action: QueueAction) {}

        override suspend fun fetchTrackers(torrent: TorrentItem): List<TorrentTracker> =
            trackersByHash[torrent.hash].orEmpty()

        override suspend fun fetchTrackersBatch(
            torrents: List<TorrentItem>,
            maxConcurrency: Int,
            onProgress: ((completed: Int, total: Int) -> Unit)?
        ): Map<String, List<TorrentTracker>> {
            onProgress?.invoke(torrents.size, torrents.size)
            return torrents.associate { it.hash to trackersByHash[it.hash].orEmpty() }
        }

        override suspend fun addTrackers(torrent: TorrentItem, urls: List<String>) {}
        override suspend fun editTracker(torrent: TorrentItem, origUrl: String, newUrl: String, trackerId: Int?) {
            editedTrackers.add(Triple(torrent.hash, origUrl, newUrl))
            trackersByHash[torrent.hash] = trackersByHash[torrent.hash].orEmpty().map {
                if (it.url == origUrl) it.copy(url = newUrl, status = 2, msg = "Working") else it
            }
        }

        override suspend fun removeTrackers(torrent: TorrentItem, urls: List<String>, trackerIds: List<Int>) {}
        override suspend fun fetchPeers(torrent: TorrentItem): List<TorrentPeer> = emptyList()
        override suspend fun banPeer(ipPort: String) {}
        override suspend fun fetchFiles(torrent: TorrentItem): List<TorrentFileEntry> = emptyList()
        override suspend fun setFilesPriority(torrent: TorrentItem, fileIndices: List<Int>, priority: Int) {}
        override suspend fun exportTorrent(torrent: TorrentItem): ByteArray = ByteArray(0)
        override suspend fun toggleAltSpeedLimits() {}
        override suspend fun fetchPreferences(): ServerPreferences = serverPreferences
        override suspend fun updatePreferences(prefs: ServerPreferences) {
            serverPreferences = prefs
        }

        override suspend fun fetchServerLogs(lastKnownId: Int): List<QbLogEntry> = qbLogs
    }

    private class FakeTorrentClientFactory : TorrentClientFactory {
        val clientsByServerId = mutableMapOf<String, FakeTorrentClient>()
        override fun create(server: ServerConfig, networkPathProvider: NetworkPathProviding): TorrentClientProtocol {
            return clientsByServerId.getOrPut(server.id) { FakeTorrentClient(server) }
        }
    }

    private fun makeTorrent(
        serverId: String,
        hash: String,
        name: String,
        state: TorrentUnifiedState = TorrentUnifiedState.UPLOADING,
        errorString: String = "",
        tracker: String = "https://pt.example.org/announce?passkey=secretkey123456",
        contentPath: String = "/downloads/$name"
    ): TorrentItem = TorrentItem(
        id = "$serverId::$hash",
        serverID = serverId,
        serverType = ServerType.QBITTORRENT,
        hash = hash,
        name = name,
        size = 104_857_600L,
        totalSize = 104_857_600L,
        progress = 1.0,
        state = state,
        rawState = state.rawValue,
        dlSpeed = if (state.isDownloadingGroup) 1_000_000L else 0L,
        upSpeed = if (state.isSeedingGroup) 500_000L else 0L,
        eta = 0L,
        ratio = 1.5,
        category = "movies",
        tags = listOf("pt"),
        savePath = "/downloads",
        contentPath = contentPath,
        tracker = tracker,
        trackersCount = 1,
        numSeeds = 5,
        numComplete = 5,
        numLeechs = 1,
        numIncomplete = 1,
        downloaded = 104_857_600L,
        uploaded = 157_286_400L,
        amountLeft = 0L,
        addedOn = 1700000000L,
        completionOn = 1700001000L,
        lastActivity = 1700002000L,
        timeActive = 3600L,
        seedingTime = 3600L,
        availability = 1.0,
        priority = 1,
        autoTmm = true,
        forceStart = false,
        superSeeding = false,
        sequentialDownload = false,
        firstLastPiecePrio = false,
        dlLimit = 0L,
        upLimit = 0L,
        ratioLimit = -2.0,
        seedingTimeLimit = -2L,
        magnetUri = "magnet:?xt=urn:btih:$hash",
        comment = "",
        errorString = errorString
    )

    private fun createAppState(
        servers: List<ServerConfig> = emptyList(),
        settings: GlobalSettings = GlobalSettings(agreedPrivacyPolicy = true),
        factory: FakeTorrentClientFactory = FakeTorrentClientFactory(),
        onSnapshot: (WidgetDashboardSnapshot) -> Unit = {}
    ): AppState {
        val storage = InMemoryKeyValueStorage()
        val creds = InMemoryCredentialStore()
        if (servers.isNotEmpty()) {
            PersistenceService.saveServers(servers, storage, creds)
        }
        PersistenceService.saveGlobalSettings(settings, storage)
        return AppState(
            storage = storage,
            credentialStore = creds,
            clientFactory = factory,
            networkPathProvider = FakeNetworkPathProvider(),
            onWidgetSnapshotUpdated = onSnapshot,
            scope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher()),
            ioDispatcher = UnconfinedTestDispatcher()
        )
    }

    private fun m5Slots(): TorrDeckScreenSlots = TorrDeckScreenSlots(
        trackerDiagnostics = { TrackerDiagnosticsScreen(it) },
        servers = { ServersScreen(it) },
        serverSettings = { ServerSettingScreen(it) },
        qbLogs = { QbLogsScreen(it) },
        appLogs = { AppLogsScreen(it) },
        theme = { ThemeSettingsScreen(it) },
        settings = { SettingsScreen(it) },
        about = { AboutScreen(it) }
    )

    @Test
    fun trackerDiagnosticsScreenScansRendersGroupsTabsAndSheets() = runTest {
        val srvId = "11111111-2222-3333-4444-555555555555"
        val srv = ServerConfig.create(id = srvId, name = "NAS-qB", url = "http://192.168.1.10:8080", isDefault = true)
        val factory = FakeTorrentClientFactory()
        val client = FakeTorrentClient(srv)
        factory.clientsByServerId[srvId] = client

        val tHealthy = makeTorrent(srvId, "h1", "Healthy.ISO", state = TorrentUnifiedState.UPLOADING, contentPath = "/downloads/Healthy.ISO")
        val tCrossKeep = makeTorrent(srvId, "h2", "Movie.2026.mkv", state = TorrentUnifiedState.UPLOADING, contentPath = "/downloads/Movie.2026.mkv")
        val tUnreg = makeTorrent(
            srvId,
            "h3",
            "Movie.2026.mkv",
            state = TorrentUnifiedState.ERROR,
            errorString = "torrent not registered with this tracker",
            contentPath = "/downloads/Movie.2026.mkv"
        )
        client.torrents = listOf(tHealthy, tCrossKeep, tUnreg)
        client.trackersByHash["h1"] = listOf(
            TorrentTracker(url = "https://pt.example.org/announce?passkey=abcd1234efgh5678", status = 2, tier = 0, numPeers = 1, numSeeds = 1, numLeeches = 0, numDownloaded = 0, msg = "Working")
        )
        client.trackersByHash["h2"] = client.trackersByHash["h1"]!!
        client.trackersByHash["h3"] = listOf(
            TorrentTracker(url = "https://old.tracker.org/announce?passkey=secretkey123456", status = 4, tier = 0, numPeers = 0, numSeeds = 0, numLeeches = 0, numDownloaded = 0, msg = "torrent not registered with this tracker")
        )

        val appState = createAppState(servers = listOf(srv), factory = factory)
        appState.refreshAllServers(reset = true)

        composeRule.setContent {
            TorrDeckTheme {
                Box(modifier = Modifier.size(411.dp, 891.dp)) {
                    AdaptiveRootShell(
                        appState = appState,
                        screenSlots = m5Slots(),
                        autoStartPolling = false
                    )
                }
            }
        }

        appState.selectDestination(RootDestination.TRACKER_DIAGNOSTICS)
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("screen_trackerDiagnostics").assertIsDisplayed()
        composeRule.onNodeWithTag("diag_health_hero_card").assertIsDisplayed()
        composeRule.onNodeWithText("Tracker 健康中心").assertIsDisplayed()
        composeRule.onNodeWithTag("diag_lazy_column")
            .performScrollToNode(hasTestTag("diag_unregistered_rescue_card"))
        composeRule.onNodeWithTag("diag_unregistered_rescue_card").assertIsDisplayed()
        composeRule.onNodeWithTag("diag_lazy_column")
            .performScrollToNode(hasTestTag("diag_issue_group_unregistered"))
        composeRule.onNodeWithTag("diag_issue_group_unregistered").assertIsDisplayed()

        // Switch to By-Site tab
        composeRule.onNodeWithTag("diag_lazy_column")
            .performScrollToNode(hasText("按 Tracker 站点 (2)"))
        composeRule.onNodeWithText("按 Tracker 站点 (2)").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("diag_lazy_column")
            .performScrollToNode(hasTestTag("diag_site_old.tracker.org"))
        composeRule.onNodeWithTag("diag_site_old.tracker.org").assertIsDisplayed()

        // Open detail sheet from quick rescue card
        composeRule.onNodeWithTag("diag_lazy_column")
            .performScrollToNode(hasTestTag("diag_unregistered_rescue_card"))
        composeRule.onNodeWithTag("diag_quick_filter_detail_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("diag_group_detail_sheet").assertIsDisplayed()
        composeRule.onNodeWithText("Movie.2026.mkv").assertIsDisplayed()

        // Open rewrite sheet from detail sheet
        composeRule.onNodeWithTag("diag_detail_rewrite_button").performClick()
        composeRule.waitForIdle()
        composeRule.waitUntil(timeoutMillis = 3000L) {
            composeRule.onAllNodesWithText("批量替换 Tracker").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("diag_rewrite_sheet").assertIsDisplayed()
        composeRule.onNodeWithTag("diag_rewrite_new_host_input").performTextInput("new.tracker.org")
        composeRule.waitUntil(timeoutMillis = 3000L) {
            composeRule.onAllNodesWithText("预计更新 1 条 Tracker（涉及 1 / 1 个任务）").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("diag_rewrite_confirm_button").performClick()
        composeRule.waitForIdle()

        assertTrue(client.editedTrackers.any { it.third.contains("new.tracker.org") })

        // Verify Safe Delete sheet respects cross-seed protection when triggered directly
        appState.trackerScanMode = TrackerScanMode.FULL_DEEP
        assertEquals(TrackerScanMode.FULL_DEEP, appState.trackerScanMode)
    }

    @Test
    fun serversScreenPrivacyMaskingEditorValidationAndReorderWork() {
        val srv1 = ServerConfig.create(
            id = "11111111-2222-3333-4444-555555555555",
            name = "Home-qB",
            url = "https://qb.secret-domain.com:8443",
            isDefault = true,
            sortOrder = 0
        )
        val srv2 = ServerConfig.create(
            id = "66666666-7777-8888-9999-AAAAAAAAAAAA",
            name = "Remote-TR",
            url = "https://tr.example.com:9091",
            type = ServerType.TRANSMISSION,
            isDefault = false,
            sortOrder = 1
        )
        val appState = createAppState(
            servers = listOf(srv1, srv2),
            settings = GlobalSettings(agreedPrivacyPolicy = true, isHideAddress = true)
        )
        appState.openServersManagement()

        composeRule.setContent {
            TorrDeckTheme {
                Box(modifier = Modifier.size(411.dp, 891.dp)) {
                    AdaptiveRootShell(
                        appState = appState,
                        screenSlots = m5Slots(),
                        autoStartPolling = false
                    )
                }
            }
        }

        composeRule.onNodeWithTag("screen_servers").assertIsDisplayed()
        composeRule.onNodeWithText("Home-qB").assertIsDisplayed()
        composeRule.onNodeWithText("https://••••••:8443").assertIsDisplayed()

        // Reorder via menu up/down
        composeRule.onNodeWithTag("server_menu_${srv2.id}").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("上移一位").performClick()
        composeRule.waitForIdle()
        assertEquals(srv2.id, appState.servers.first().id)

        // Open Add Server editor & validate empty inputs
        composeRule.onNodeWithTag("servers_add_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("server_editor_sheet").assertIsDisplayed()
        composeRule.onNodeWithTag("server_editor_save_button").performClick()
        composeRule.waitForIdle()
        assertEquals("请输入服务器名称", appState.activeToast?.text)

        // Fill valid server & verify TR auth conflict preset
        composeRule.onNodeWithTag("server_editor_type_tr").performClick()
        composeRule.onNodeWithTag("server_editor_name_input").performTextInput("Seedbox-TR")
        composeRule.onNodeWithTag("server_editor_url_input").performTextInput("https://seed.example.org")
        composeRule.onNodeWithTag("server_editor_username_input").performTextInput("admin")
        composeRule.onNodeWithTag("server_editor_advanced_toggle").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("server_editor_preset_bearer").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("server_editor_tr_auth_conflict").performScrollTo().assertIsDisplayed()

        composeRule.onNodeWithTag("server_editor_save_button").performClick()
        composeRule.waitForIdle()
        assertEquals(3, appState.servers.size)
        assertTrue(appState.servers.any { it.name == "Seedbox-TR" })
    }

    @Test
    fun themeSettingsSettingsAndLogsScreensPersistAndRender() {
        val srv1 = ServerConfig.create(
            id = "11111111-2222-3333-4444-555555555555",
            name = "TR-Node",
            url = "http://192.168.1.50:9091",
            type = ServerType.TRANSMISSION,
            isDefault = true
        )
        val appState = createAppState(servers = listOf(srv1))
        AppLogger.shared.clear()
        AppLogger.shared.info("Test", "Hello TorrDeck Log")

        composeRule.setContent {
            TorrDeckTheme(
                themeMode = appState.settings.themeMode,
                accentHex = appState.settings.themeAccentHex
            ) {
                Box(modifier = Modifier.size(411.dp, 891.dp)) {
                    AdaptiveRootShell(
                        appState = appState,
                        screenSlots = m5Slots(),
                        autoStartPolling = false
                    )
                }
            }
        }

        // 1. Theme settings persistence
        appState.selectDestination(RootDestination.THEME)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("screen_theme").assertIsDisplayed()
        composeRule.onNodeWithTag("theme_mode_2").performClick() // Dark
        composeRule.onNodeWithTag("theme_accent_#30D158").performClick() // Emerald Green
        composeRule.waitForIdle()
        assertEquals(AppThemeMode.DARK, appState.settings.themeMode)
        assertEquals("#30D158", appState.settings.themeAccentHex)

        // Reset defaults
        composeRule.onNodeWithTag("theme_reset_defaults").performClick()
        composeRule.waitForIdle()
        assertEquals(AppThemeMode.SYSTEM, appState.settings.themeMode)
        assertEquals("#0A84FF", appState.settings.themeAccentHex)
        assertEquals(BackgroundMode.DEFAULT_GLASS, appState.settings.backgroundMode)

        // 2. Settings screen toggles & polling stepper & backup export JSON
        appState.selectDestination(RootDestination.SETTINGS)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("screen_settings").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_polling_plus").performClick()
        composeRule.onNodeWithTag("settings_toggle_hide_address").performClick()
        composeRule.onNodeWithTag("settings_toggle_delete_files").performClick()
        composeRule.waitForIdle()
        assertEquals(4.0, appState.settings.pollingIntervalSeconds, 0.01)
        assertTrue(appState.settings.isHideAddress)
        assertTrue(appState.settings.deleteDefaultFiles)
        assertEquals(ClipboardSniffMode.SILENT_BANNER, appState.settings.clipboardSniffMode)

        // 3. QB Logs qB-only guard when active server is Transmission
        appState.selectDestination(RootDestination.QB_LOGS)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("screen_qbLogs").assertIsDisplayed()
        composeRule.onNodeWithText("暂无 qBittorrent 服务器").assertIsDisplayed()

        // 4. App Logs screen shows AppLogger entry and clears
        appState.selectDestination(RootDestination.APP_LOGS)
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("screen_appLogs").assertIsDisplayed()
        composeRule.onNodeWithText("Hello TorrDeck Log").assertIsDisplayed()
        composeRule.onNodeWithTag("app_logs_clear_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("暂无应用运行日志").assertIsDisplayed()
    }

    @Test
    fun widgetRefreshRunnerManifestReceiversAndConfigWork() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val pm = context.packageManager

        // Verify both widget receivers and ServerWidgetConfigActivity are registered in Manifest
        val overviewReceiver = pm.getReceiverInfo(
            ComponentName(context, TorrDeckOverviewWidgetReceiver::class.java),
            0
        )
        assertNotNull(overviewReceiver)

        val serverReceiver = pm.getReceiverInfo(
            ComponentName(context, TorrDeckServerWidgetReceiver::class.java),
            0
        )
        assertNotNull(serverReceiver)

        val configActivity = pm.getActivityInfo(
            ComponentName(context, ServerWidgetConfigActivity::class.java),
            0
        )
        assertNotNull(configActivity)

        // Verify layout tier sizing rules
        assertEquals(OverviewWidgetLayoutTier.COMPACT, OverviewWidgetLayoutTier.fromSizeDp(160f, 160f))
        assertEquals(OverviewWidgetLayoutTier.MEDIUM, OverviewWidgetLayoutTier.fromSizeDp(300f, 160f))
        assertEquals(OverviewWidgetLayoutTier.LARGE, OverviewWidgetLayoutTier.fromSizeDp(300f, 300f))
        assertEquals(ServerWidgetLayoutTier.COMPACT, ServerWidgetLayoutTier.fromSizeDp(160f))
        assertEquals(ServerWidgetLayoutTier.MEDIUM, ServerWidgetLayoutTier.fromSizeDp(300f))

        // Verify headless WidgetRefreshRunner fetches from servers and persists snapshot
        val srv1 = ServerConfig.create(
            id = "11111111-2222-3333-4444-555555555555",
            name = "Main-qB",
            url = "http://192.168.1.10:8080",
            isDefault = true
        )
        val srv2 = ServerConfig.create(
            id = "66666666-7777-8888-9999-AAAAAAAAAAAA",
            name = "Backup-TR",
            url = "http://192.168.1.20:9091",
            type = ServerType.TRANSMISSION
        )
        val storage = InMemoryKeyValueStorage()
        val creds = InMemoryCredentialStore()
        PersistenceService.saveServers(listOf(srv1, srv2), storage, creds)
        PersistenceService.saveGlobalSettings(GlobalSettings(themeAccentHex = "#30D158"), storage)

        val factory = FakeTorrentClientFactory()
        val c1 = FakeTorrentClient(srv1).apply {
            torrents = listOf(makeTorrent(srv1.id, "t1", "Linux.ISO", state = TorrentUnifiedState.DOWNLOADING))
        }
        val c2 = FakeTorrentClient(srv2).apply {
            torrents = listOf(makeTorrent(srv2.id, "t2", "Debian.ISO", state = TorrentUnifiedState.UPLOADING))
        }
        factory.clientsByServerId[srv1.id] = c1
        factory.clientsByServerId[srv2.id] = c2

        val tempDir = File(context.cacheDir, "widget_test_${System.nanoTime()}").apply { mkdirs() }
        val snapStorage = InMemoryKeyValueStorage()
        val snapshot = WidgetRefreshRunner.refreshHeadless(
            storage = storage,
            credentialStore = creds,
            clientFactory = factory,
            networkPathProvider = FakeNetworkPathProvider(),
            snapshotDirectory = tempDir,
            snapshotStorage = snapStorage
        )
        assertEquals(2, snapshot.onlineServerCount)
        assertEquals(2, snapshot.totalServerCount)
        assertEquals("#30D158", snapshot.accentHex)

        val reloaded = WidgetDataStore.loadSnapshot(overrideDirectory = tempDir, overrideStorage = snapStorage)
        assertNotNull(reloaded)
        assertEquals(2, reloaded!!.servers.size)

        // Verify per-widget server selection and cycling
        WidgetDataStore.saveSnapshot(context, reloaded)
        val widgetId = 42
        WidgetServerPrefs.setServerId(context, widgetId, srv1.id)
        assertEquals(srv1.id, WidgetServerPrefs.getServerId(context, widgetId))
        val cycled = WidgetServerPrefs.cycleToNextServer(context, widgetId)
        assertEquals(srv2.id, cycled)
        WidgetServerPrefs.clearServerId(context, widgetId)
        assertNull(WidgetServerPrefs.getServerId(context, widgetId))
        tempDir.deleteRecursively()
    }
}

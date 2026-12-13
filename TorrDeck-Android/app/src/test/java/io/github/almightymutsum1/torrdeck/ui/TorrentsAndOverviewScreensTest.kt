package io.github.almightymutsum1.torrdeck.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.unit.dp
import io.github.almightymutsum1.torrdeck.core.model.GlobalSettings
import io.github.almightymutsum1.torrdeck.core.model.PeerGeoInfo
import io.github.almightymutsum1.torrdeck.core.model.QbLogEntry
import io.github.almightymutsum1.torrdeck.core.model.ServerConfig
import io.github.almightymutsum1.torrdeck.core.model.ServerConnectionState
import io.github.almightymutsum1.torrdeck.core.model.ServerEndpointRoute
import io.github.almightymutsum1.torrdeck.core.model.ServerPreferences
import io.github.almightymutsum1.torrdeck.core.model.ServerTransferState
import io.github.almightymutsum1.torrdeck.core.model.ServerType
import io.github.almightymutsum1.torrdeck.core.model.SpeedSample
import io.github.almightymutsum1.torrdeck.core.model.StatusTabKey
import io.github.almightymutsum1.torrdeck.core.model.TorrentCategory
import io.github.almightymutsum1.torrdeck.core.model.TorrentFileEntry
import io.github.almightymutsum1.torrdeck.core.model.TorrentItem
import io.github.almightymutsum1.torrdeck.core.model.TorrentPeer
import io.github.almightymutsum1.torrdeck.core.model.TorrentSortField
import io.github.almightymutsum1.torrdeck.core.model.TorrentTracker
import io.github.almightymutsum1.torrdeck.core.model.TorrentUnifiedState
import io.github.almightymutsum1.torrdeck.core.network.AddTorrentRequest
import io.github.almightymutsum1.torrdeck.core.network.NetworkPathProviding
import io.github.almightymutsum1.torrdeck.core.network.QueueAction
import io.github.almightymutsum1.torrdeck.core.network.SyncDeltaResult
import io.github.almightymutsum1.torrdeck.core.network.TorrentClientFactory
import io.github.almightymutsum1.torrdeck.core.network.TorrentClientProtocol
import io.github.almightymutsum1.torrdeck.core.security.InMemoryCredentialStore
import io.github.almightymutsum1.torrdeck.core.security.InMemoryKeyValueStorage
import io.github.almightymutsum1.torrdeck.core.security.PersistenceService
import io.github.almightymutsum1.torrdeck.ui.components.AdaptiveRootShell
import io.github.almightymutsum1.torrdeck.ui.components.TorrDeckScreenSlots
import io.github.almightymutsum1.torrdeck.ui.screens.overview.OverviewDashboardScreen
import io.github.almightymutsum1.torrdeck.ui.screens.torrents.TorrentAddSheet
import io.github.almightymutsum1.torrdeck.ui.screens.torrents.TorrentDetailScreen
import io.github.almightymutsum1.torrdeck.ui.screens.torrents.TorrentFilterSheetContent
import io.github.almightymutsum1.torrdeck.ui.screens.torrents.TorrentSortSheetContent
import io.github.almightymutsum1.torrdeck.ui.screens.torrents.TorrentsDashboardScreen
import io.github.almightymutsum1.torrdeck.ui.theme.TorrDeckTheme
import io.github.almightymutsum1.torrdeck.ui.viewmodel.AppState
import io.github.almightymutsum1.torrdeck.ui.viewmodel.GeoLookupService
import io.github.almightymutsum1.torrdeck.ui.viewmodel.RootDestination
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
import java.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w412dp-h915dp")
class TorrentsAndOverviewScreensTest {

    @get:Rule
    val composeRule = createComposeRule()

    private class FakeNetworkPathProvider : NetworkPathProviding {
        override val isCellularOnly: Boolean = false
        override val pathGeneration: Long = 1L
    }

    private class RecordingTorrentClient(
        private val server: ServerConfig
    ) : TorrentClientProtocol {
        var torrents: List<TorrentItem> = emptyList()
        var transferState: ServerTransferState = ServerTransferState(
            dlInfoSpeed = 2_097_152L,
            upInfoSpeed = 1_048_576L,
            dlInfoData = 10_000_000_000L,
            upInfoData = 20_000_000_000L,
            alltimeDl = 50_000_000_000L,
            alltimeUl = 150_000_000_000L,
            freeSpaceOnDisk = 500_000_000_000L,
            useAltSpeedLimits = false
        )
        var trackersByHash: MutableMap<String, List<TorrentTracker>> = mutableMapOf()
        var peersByHash: MutableMap<String, List<TorrentPeer>> = mutableMapOf()
        var filesByHash: MutableMap<String, List<TorrentFileEntry>> = mutableMapOf()

        val addedRequests = mutableListOf<AddTorrentRequest>()
        val startedHashes = mutableListOf<String>()
        val pausedHashes = mutableListOf<String>()
        val reannouncedHashes = mutableListOf<String>()
        val recheckedHashes = mutableListOf<String>()
        val deletedWithFilesHashes = mutableListOf<String>()
        val deletedTorrentOnlyHashes = mutableListOf<String>()
        val bannedPeers = mutableListOf<String>()
        val filePriorityCalls = mutableListOf<Pair<List<Int>, Int>>()
        val shareLimitCalls = mutableListOf<Pair<Double, Long>>()
        val queueCalls = mutableListOf<QueueAction>()
        var altSpeedToggleCount = 0
        var shouldFailSync = false

        override suspend fun testConnection(): String = "v5.0.4"

        override suspend fun syncMaindata(reset: Boolean): SyncDeltaResult {
            if (shouldFailSync) {
                throw IllegalStateException("连接超时")
            }
            return SyncDeltaResult(
                fullUpdate = true,
                rid = 1,
                version = "v5.0.4",
                torrents = torrents,
                removedHashes = emptyList(),
                updatedTorrents = torrents.associateBy { it.hash },
                categories = listOf(TorrentCategory("movies", "/downloads/movies")),
                categoriesRemoved = emptyList(),
                tags = listOf("pt", "4k"),
                tagsRemoved = emptyList(),
                transferState = transferState,
                activeRoute = if (server.hasLocalURL && server.preferLocalURL) {
                    ServerEndpointRoute.LOCAL
                } else {
                    ServerEndpointRoute.REMOTE
                }
            )
        }

        override suspend fun addTorrents(request: AddTorrentRequest) {
            addedRequests.add(request)
        }

        override suspend fun startTorrents(torrents: List<TorrentItem>) {
            startedHashes.addAll(torrents.map { it.hash })
        }

        override suspend fun pauseTorrents(torrents: List<TorrentItem>) {
            pausedHashes.addAll(torrents.map { it.hash })
        }

        override suspend fun recheckTorrents(torrents: List<TorrentItem>) {
            recheckedHashes.addAll(torrents.map { it.hash })
        }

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

        override suspend fun setShareLimits(
            torrents: List<TorrentItem>,
            ratioLimit: Double,
            seedingTimeMinutes: Long
        ) {
            shareLimitCalls.add(ratioLimit to seedingTimeMinutes)
        }

        override suspend fun setAutoManagement(torrents: List<TorrentItem>, enabled: Boolean) {}
        override suspend fun setForceStart(torrents: List<TorrentItem>, enabled: Boolean) {}
        override suspend fun setSuperSeeding(torrents: List<TorrentItem>, enabled: Boolean) {}
        override suspend fun toggleSequentialDownload(torrents: List<TorrentItem>) {}
        override suspend fun toggleFirstLastPiecePrio(torrents: List<TorrentItem>) {}

        override suspend fun adjustQueue(torrents: List<TorrentItem>, action: QueueAction) {
            queueCalls.add(action)
        }

        override suspend fun fetchTrackers(torrent: TorrentItem): List<TorrentTracker> =
            trackersByHash[torrent.hash].orEmpty()

        override suspend fun fetchTrackersBatch(
            torrents: List<TorrentItem>,
            maxConcurrency: Int,
            onProgress: ((completed: Int, total: Int) -> Unit)?
        ): Map<String, List<TorrentTracker>> =
            torrents.associate { it.hash to trackersByHash[it.hash].orEmpty() }

        override suspend fun addTrackers(torrent: TorrentItem, urls: List<String>) {
            val existing = trackersByHash[torrent.hash].orEmpty()
            val added = urls.map {
                TorrentTracker(url = it, status = 2, tier = 1, numPeers = 0, numSeeds = 0, numLeeches = 0, numDownloaded = 0, msg = "Working")
            }
            trackersByHash[torrent.hash] = existing + added
        }

        override suspend fun editTracker(torrent: TorrentItem, origUrl: String, newUrl: String, trackerId: Int?) {}
        override suspend fun removeTrackers(torrent: TorrentItem, urls: List<String>, trackerIds: List<Int>) {}

        override suspend fun fetchPeers(torrent: TorrentItem): List<TorrentPeer> =
            peersByHash[torrent.hash].orEmpty()

        override suspend fun banPeer(ipPort: String) {
            bannedPeers.add(ipPort)
        }

        override suspend fun fetchFiles(torrent: TorrentItem): List<TorrentFileEntry> =
            filesByHash[torrent.hash].orEmpty()

        override suspend fun setFilesPriority(torrent: TorrentItem, fileIndices: List<Int>, priority: Int) {
            filePriorityCalls.add(fileIndices to priority)
            val current = filesByHash[torrent.hash].orEmpty()
            filesByHash[torrent.hash] = current.map { entry ->
                if (entry.id in fileIndices) entry.copy(priority = priority) else entry
            }
        }

        override suspend fun exportTorrent(torrent: TorrentItem): ByteArray = byteArrayOf(0x64, 0x65)

        override suspend fun toggleAltSpeedLimits() {
            altSpeedToggleCount += 1
            transferState = transferState.copy(useAltSpeedLimits = !transferState.useAltSpeedLimits)
        }

        override suspend fun fetchPreferences(): ServerPreferences = ServerPreferences()
        override suspend fun updatePreferences(prefs: ServerPreferences) {}
        override suspend fun fetchServerLogs(lastKnownId: Int): List<QbLogEntry> = emptyList()
    }

    private class RecordingClientFactory : TorrentClientFactory {
        val clientsByServerId = mutableMapOf<String, RecordingTorrentClient>()

        override fun create(server: ServerConfig, networkPathProvider: NetworkPathProviding): TorrentClientProtocol {
            return clientsByServerId.getOrPut(server.id) { RecordingTorrentClient(server) }
        }
    }

    private fun m4ScreenSlots() = TorrDeckScreenSlots(
        overview = { OverviewDashboardScreen(it) },
        torrents = { TorrentsDashboardScreen(it) },
        torrentDetail = { state, id, onBack -> TorrentDetailScreen(state, id, onBack) },
        torrentAddSheet = { state, onDismiss -> TorrentAddSheet(state, onDismiss) }
    )

    private fun makeTorrent(
        serverId: String,
        hash: String,
        name: String,
        state: TorrentUnifiedState = TorrentUnifiedState.UPLOADING,
        size: Long = 1_048_576L * 500,
        tracker: String = "https://pt.site-a.org/announce?passkey=secret",
        category: String = "movies",
        tags: List<String> = listOf("pt"),
        contentPath: String = "/downloads/$name",
        savePath: String = "/downloads"
    ): TorrentItem = TorrentItem(
        id = "$serverId::$hash",
        serverID = serverId,
        serverType = ServerType.QBITTORRENT,
        hash = hash,
        name = name,
        size = size,
        totalSize = size,
        progress = if (state.isDownloadingGroup) 0.55 else 1.0,
        state = state,
        rawState = state.rawValue,
        dlSpeed = if (state.isDownloadingGroup) 3_145_728L else 0L,
        upSpeed = if (state.isSeedingGroup) 1_048_576L else 0L,
        eta = if (state.isDownloadingGroup) 125L else 0L,
        ratio = 2.45,
        category = category,
        tags = tags,
        savePath = savePath,
        contentPath = contentPath,
        tracker = tracker,
        trackersCount = 1,
        numSeeds = 12,
        numComplete = 20,
        numLeechs = 3,
        numIncomplete = 5,
        downloaded = size,
        uploaded = (size * 2.45).toLong(),
        amountLeft = 0L,
        addedOn = 1700000000L,
        completionOn = 1700001000L,
        lastActivity = 1700002000L,
        timeActive = 7200L,
        seedingTime = 5400L,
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
        comment = "Test torrent comment",
        errorString = if (state.isErroredGroup) "torrent not registered" else ""
    )

    private fun createAppState(
        servers: List<ServerConfig> = emptyList(),
        settings: GlobalSettings = GlobalSettings(agreedPrivacyPolicy = true),
        factory: RecordingClientFactory = RecordingClientFactory(),
        geoLookup: GeoLookupService? = null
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
            geoLookupService = geoLookup,
            scope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher()),
            ioDispatcher = UnconfinedTestDispatcher()
        )
    }

    @Test
    fun overviewScreenRendersEmptyAndPopulatedMaskedServersWithRoutesAndErrorRetry() = runTest {
        // 1. Empty state
        val emptyApp = createAppState(servers = emptyList())
        composeRule.setContent {
            TorrDeckTheme {
                Box(modifier = Modifier.size(412.dp, 915.dp)) {
                    AdaptiveRootShell(
                        appState = emptyApp,
                        screenSlots = m4ScreenSlots(),
                        autoStartPolling = false
                    )
                }
            }
        }
        composeRule.onNodeWithTag("overview_empty_card").assertIsDisplayed()
        composeRule.onNodeWithText("暂未配置下载服务器").assertIsDisplayed()
        composeRule.onNodeWithText("前往添加服务器").performClick()
        composeRule.waitForIdle()
        assertEquals(RootDestination.SERVERS, emptyApp.activeDestination)
    }

    @Test
    fun overviewScreenDisplaysAggregateCardMaskedAddressRouteBadgeAndServerContextMenu() = runTest {
        val srv1 = ServerConfig.create(
            id = "srv-1",
            name = "Home-qB",
            url = "https://qb.secret.example.com:8443",
            localURL = "http://192.168.1.10:8080",
            preferLocalURL = true,
            type = ServerType.QBITTORRENT,
            isDefault = true
        )
        val srv2 = ServerConfig.create(
            id = "srv-2",
            name = "Seedbox-TR",
            url = "https://tr.secret.example.com:9091",
            type = ServerType.TRANSMISSION
        )
        val factory = RecordingClientFactory()
        val client1 = RecordingTorrentClient(srv1).apply {
            torrents = listOf(
                makeTorrent("srv-1", "h1", "Movie.4K", TorrentUnifiedState.DOWNLOADING),
                makeTorrent("srv-1", "h2", "Broken.ISO", TorrentUnifiedState.ERROR)
            )
            transferState = transferState.copy(useAltSpeedLimits = true)
        }
        val client2 = RecordingTorrentClient(srv2).apply {
            shouldFailSync = true
        }
        factory.clientsByServerId["srv-1"] = client1
        factory.clientsByServerId["srv-2"] = client2

        val appState = createAppState(
            servers = listOf(srv1, srv2),
            settings = GlobalSettings(agreedPrivacyPolicy = true, isHideAddress = true),
            factory = factory
        )
        appState.refreshAllServers(reset = true, includeAllServers = true)

        composeRule.setContent {
            TorrDeckTheme {
                Box(modifier = Modifier.size(412.dp, 915.dp)) {
                    AdaptiveRootShell(
                        appState = appState,
                        screenSlots = m4ScreenSlots(),
                        autoStartPolling = false
                    )
                }
            }
        }

        composeRule.onNodeWithTag("overview_summary_card").assertIsDisplayed()
        composeRule.onNodeWithText("全服数据总览").assertIsDisplayed()
        composeRule.onNodeWithText("Home-qB").assertIsDisplayed()
        // Masked LAN URL + route badge
        composeRule.onNodeWithText("http://••••••:8080").assertIsDisplayed()
        composeRule.onNodeWithText("内网").assertIsDisplayed()
        composeRule.onNodeWithText("v5.0.4").assertIsDisplayed()
        composeRule.onNodeWithText("异常种子: 1").assertIsDisplayed()

        // Server 2 shows inline error + retry (scroll down to reveal bottom of srv-2 card)
        composeRule.onNodeWithTag("overview_lazy_column")
            .performScrollToNode(hasTestTag("overview_server_card_srv-2"))
        composeRule.onNodeWithText("连接超时").performScrollTo().assertIsDisplayed()
        client2.shouldFailSync = false
        client2.torrents = listOf(makeTorrent("srv-2", "h3", "Arch.ISO"))
        composeRule.onNodeWithText("重试").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertTrue(appState.connectionStates["srv-2"] is ServerConnectionState.Connected)

        // Scroll back to srv-1 and tap server menu -> 查看种子 navigates to TORRENTS scoped to srv-1
        composeRule.onNodeWithTag("overview_lazy_column")
            .performScrollToNode(hasTestTag("overview_server_card_srv-1"))
        composeRule.onNodeWithTag("overview_server_menu_srv-1").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("查看种子").performClick()
        composeRule.waitForIdle()
        assertEquals(RootDestination.TORRENTS, appState.activeDestination)
        assertEquals("srv-1", appState.selectedServerID)
    }

    @Test
    fun torrentsDashboardSupportsChartsFilterSortStatusTabsAndAltSpeedToggle() = runTest {
        val srv1 = ServerConfig.create(
            id = "srv-1",
            name = "Demo01",
            url = "https://demo01.example.com",
            localURL = "http://10.0.0.5:8080",
            preferLocalURL = true,
            isDefault = true
        )
        val factory = RecordingClientFactory()
        val client1 = RecordingTorrentClient(srv1).apply {
            torrents = listOf(
                makeTorrent("srv-1", "h1", "Ubuntu.24.04", TorrentUnifiedState.UPLOADING, tracker = "https://site-alpha.org/announce"),
                makeTorrent("srv-1", "h2", "Debian.12", TorrentUnifiedState.DOWNLOADING, tracker = "https://site-beta.org/announce"),
                makeTorrent("srv-1", "h3", "RedSeed.Task", TorrentUnifiedState.ERROR, tracker = "https://site-alpha.org/announce")
            )
        }
        factory.clientsByServerId["srv-1"] = client1

        val appState = createAppState(servers = listOf(srv1), factory = factory)
        appState.openTorrents()
        appState.refreshServer(srv1, reset = true)
        // Add second speed sample so SpeedLineChartCard renders chart canvas
        val now = Instant.now()
        appState.speedHistoryByServer = mapOf(
            "srv-1" to listOf(
                SpeedSample(timestamp = now.minusSeconds(10), downloadSpeed = 1_000_000L, uploadSpeed = 500_000L),
                SpeedSample(timestamp = now, downloadSpeed = 2_000_000L, uploadSpeed = 1_200_000L)
            )
        )

        composeRule.setContent {
            TorrDeckTheme {
                Box(modifier = Modifier.size(412.dp, 915.dp)) {
                    AdaptiveRootShell(
                        appState = appState,
                        screenSlots = m4ScreenSlots(),
                        autoStartPolling = false
                    )
                }
            }
        }

        composeRule.onNodeWithTag("screen_torrents").assertIsDisplayed()
        composeRule.onNodeWithTag("speed_line_chart_card").assertIsDisplayed()
        composeRule.onNodeWithText("近 2 次采样").assertIsDisplayed()

        // Toggle alt speed limits
        composeRule.onNodeWithTag("alt_speed_toggle_button").performClick()
        composeRule.waitForIdle()
        assertEquals(1, client1.altSpeedToggleCount)

        // Toggle bar chart panel
        composeRule.onNodeWithTag("torrents_chart_toggle_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("torrents_lazy_column")
            .performScrollToNode(hasTestTag("tracker_bar_chart_card"))
        composeRule.onNodeWithTag("tracker_bar_chart_card").assertIsDisplayed()
        composeRule.onNodeWithText("站点分布图").assertIsDisplayed()
        composeRule.onNodeWithTag("chart_mode_toggle_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("状态分布图").assertIsDisplayed()

        // Status tab switch to ERRORED displays diagnostics banner and filters to RedSeed.Task
        composeRule.onNodeWithTag("torrents_lazy_column")
            .performScrollToNode(hasText("Ubuntu.24.04"))
        composeRule.onNodeWithTag("torrents_lazy_column")
            .performScrollToNode(hasTestTag("torrents_status_tabs_strip"))
        composeRule.onNodeWithTag("torrents_status_tabs_strip")
            .performScrollToNode(hasTestTag("status_tab_errored"))
        composeRule.onNodeWithTag("status_tab_errored").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("torrents_lazy_column")
            .performScrollToNode(hasTestTag("torrents_diagnostics_banner"))
        composeRule.onNodeWithTag("torrents_diagnostics_banner").assertIsDisplayed()
        composeRule.onNodeWithTag("torrents_lazy_column")
            .performScrollToNode(hasText("RedSeed.Task"))
        composeRule.onNodeWithText("RedSeed.Task").assertIsDisplayed()
        composeRule.onNodeWithText("Ubuntu.24.04").assertDoesNotExist()

        // Reset to ALL and test search capsule
        composeRule.onNodeWithTag("torrents_lazy_column")
            .performScrollToNode(hasTestTag("torrents_status_tabs_strip"))
        composeRule.onNodeWithTag("torrents_status_tabs_strip")
            .performScrollToNode(hasTestTag("status_tab_all"))
        composeRule.onNodeWithTag("status_tab_all").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("torrents_search_button").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("torrents_search_input").performTextInput("Debian")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("torrents_lazy_column")
            .performScrollToNode(hasText("Debian.12"))
        composeRule.onNodeWithText("Debian.12").assertIsDisplayed()
        composeRule.onNodeWithText("Ubuntu.24.04").assertDoesNotExist()
        composeRule.onNodeWithTag("torrents_search_clear").performClick()
        composeRule.waitForIdle()
    }

    @Test
    fun filterAndSortSheetsUpdateAppSettingsAndTabVisibility() = runTest {
        val srv1 = ServerConfig.create(id = "srv-1", name = "Main", url = "http://127.0.0.1:8080", isDefault = true)
        val factory = RecordingClientFactory()
        factory.clientsByServerId["srv-1"] = RecordingTorrentClient(srv1).apply {
            torrents = listOf(
                makeTorrent("srv-1", "h1", "Small", size = 10L * 1024 * 1024, state = TorrentUnifiedState.UPLOADING),
                makeTorrent("srv-1", "h2", "LargeRed", size = 800L * 1024 * 1024, state = TorrentUnifiedState.ERROR)
            )
        }
        val appState = createAppState(servers = listOf(srv1), factory = factory)
        appState.refreshServer(srv1, reset = true)

        var filterDismissed = false
        composeRule.setContent {
            TorrDeckTheme {
                TorrentFilterSheetContent(appState = appState, onDismiss = { filterDismissed = true })
            }
        }

        composeRule.onNodeWithTag("filter_only_tracker_issues_switch").performClick()
        composeRule.onNodeWithTag("filter_min_mb_input").performTextInput("100")
        composeRule.onNodeWithTag("filter_apply_button").performClick()
        composeRule.waitForIdle()

        assertTrue(filterDismissed)
        assertTrue(appState.settings.savedFilter.onlyTrackerIssues)
        assertEquals(100.0, appState.settings.savedFilter.minSizeMB, 0.01)
        assertEquals(1, appState.filteredTorrents.size)
        assertEquals("LargeRed", appState.filteredTorrents.first().name)
    }

    @Test
    fun sortSheetTogglesTabVisibilityAndReorders() {
        val appState = createAppState()
        composeRule.setContent {
            TorrDeckTheme {
                TorrentSortSheetContent(appState = appState, onDismiss = {})
            }
        }

        // Toggle visibility of PAUSED tab
        composeRule.onNodeWithTag("status_tab_visibility_paused").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertFalse(appState.settings.customStatusOrder.first { it.key == StatusTabKey.PAUSED }.isVisible)

        // Move DOWNLOADING up (index 1 -> index 0)
        composeRule.onNodeWithTag("status_tab_move_up_downloading").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(StatusTabKey.DOWNLOADING, appState.settings.customStatusOrder.first().key)

        // Switch sort direction to ascending
        composeRule.onNodeWithTag("sort_direction_asc").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertFalse(appState.settings.sortDescending)
    }

    @Test
    fun torrentRowGesturesTapLongPressSwipeAndMultiSelectSafeDeleteWork() = runTest {
        val srv1 = ServerConfig.create(id = "srv-1", name = "Main", url = "http://127.0.0.1:8080", isDefault = true)
        val factory = RecordingClientFactory()
        val client1 = RecordingTorrentClient(srv1)
        val t1 = makeTorrent("srv-1", "h1", "Movie.Part1", contentPath = "/downloads/Movie")
        val t1Cross = makeTorrent("srv-1", "h1_cross", "Movie.Part1", contentPath = "/downloads/Movie", tracker = "https://site-b.org/announce")
        val t2Isolated = makeTorrent("srv-1", "h2", "Isolated.ISO", contentPath = "/downloads/Isolated.ISO")
        client1.torrents = listOf(t1, t1Cross, t2Isolated)
        factory.clientsByServerId["srv-1"] = client1

        val appState = createAppState(servers = listOf(srv1), factory = factory)
        appState.openTorrents()
        appState.refreshServer(srv1, reset = true)

        composeRule.setContent {
            TorrDeckTheme {
                Box(modifier = Modifier.size(412.dp, 915.dp)) {
                    AdaptiveRootShell(
                        appState = appState,
                        screenSlots = m4ScreenSlots(),
                        autoStartPolling = false
                    )
                }
            }
        }

        // 1. Scroll t2Isolated into view and stationary tap opens detail
        composeRule.onNodeWithTag("torrents_lazy_column")
            .performScrollToNode(hasTestTag("torrent_swipe_row_${t2Isolated.id}"))
        composeRule.onNodeWithTag("torrent_swipe_row_${t2Isolated.id}").performTouchInput {
            click()
        }
        composeRule.waitForIdle()
        assertEquals(t2Isolated.id, appState.activeDetailTorrentID)
        composeRule.onNodeWithTag("screen_torrent_detail").assertIsDisplayed()

        // Navigate back
        composeRule.onNodeWithTag("top_bar_back_button").performClick()
        composeRule.waitForIdle()
        assertNull(appState.activeDetailTorrentID)

        // 2. Scroll so both t1Cross and t2Isolated are visible on screen without scrolling between swipe & tap
        composeRule.onNodeWithTag("torrents_lazy_column")
            .performScrollToNode(hasTestTag("torrent_swipe_row_${t2Isolated.id}"))
        composeRule.onNodeWithTag("torrent_swipe_row_${t1Cross.id}").performTouchInput {
            swipeLeft(startX = right - 20f, endX = left + 20f)
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("torrent_swipe_delete_button_${t1Cross.id}").assertIsDisplayed()

        // Tapping t2Isolated while t1Cross swipe is open (no scroll!) should close swipe rather than opening detail
        composeRule.onNodeWithTag("torrent_swipe_row_${t2Isolated.id}").performTouchInput {
            click()
        }
        composeRule.waitForIdle()
        assertNull(appState.activeDetailTorrentID)
        composeRule.onNodeWithTag("torrent_swipe_delete_button_${t1Cross.id}").assertDoesNotExist()

        // 3. Long press enters multi-select mode and selects t1
        composeRule.onNodeWithTag("torrents_lazy_column")
            .performScrollToNode(hasTestTag("torrent_swipe_row_${t1.id}"))
        composeRule.onNodeWithTag("torrent_swipe_row_${t1.id}").performTouchInput {
            longClick()
        }
        composeRule.waitForIdle()
        assertTrue(appState.isMultiSelectMode)
        assertTrue(t1.id in appState.selectedTorrentIDs)
        composeRule.onNodeWithTag("torrent_multi_select_bar").assertIsDisplayed()

        // Select t2Isolated via tap in multi-select mode
        composeRule.onNodeWithTag("torrents_lazy_column")
            .performScrollToNode(hasTestTag("torrent_swipe_row_${t2Isolated.id}"))
        composeRule.onNodeWithTag("torrent_swipe_row_${t2Isolated.id}").performTouchInput {
            click()
        }
        composeRule.waitForIdle()
        assertTrue(t2Isolated.id in appState.selectedTorrentIDs)
        composeRule.onNodeWithText("已选 2 个").assertIsDisplayed()

        // Trigger batch start
        composeRule.onNodeWithTag("batch_action_开始").performClick()
        composeRule.waitForIdle()
        assertTrue(client1.startedHashes.containsAll(listOf("h1", "h2")))

        // Open batch delete confirmation sheet -> verify cross-seed warning & safe delete split
        composeRule.onNodeWithTag("batch_action_删除").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("sheet_batch_delete").assertIsDisplayed()
        composeRule.onNodeWithText("同时删除辅种 (1 个关联种子)").assertIsDisplayed()

        composeRule.onNodeWithTag("batch_delete_files_switch").performClick()
        composeRule.onNodeWithTag("sheet_batch_delete_confirm").performClick()
        composeRule.waitForIdle()

        // h1 is cross-seeded by h1_cross -> kept data (torrentOnly); h2 is isolated -> deleted with files
        assertEquals(listOf("h2"), client1.deletedWithFilesHashes)
        assertEquals(listOf("h1"), client1.deletedTorrentOnlyHashes)
        assertFalse(appState.isMultiSelectMode)
    }

    @Test
    fun torrentAddSheetValidatesInputsDisablesAutoTmmOnSavePathAndSubmits() = runTest {
        val srv1 = ServerConfig.create(id = "srv-1", name = "Main", url = "http://127.0.0.1:8080", isDefault = true)
        val factory = RecordingClientFactory()
        val client1 = RecordingTorrentClient(srv1)
        factory.clientsByServerId["srv-1"] = client1

        val appState = createAppState(servers = listOf(srv1), factory = factory)
        var dismissed = false

        composeRule.setContent {
            TorrDeckTheme {
                TorrentAddSheet(appState = appState, onDismiss = { dismissed = true })
            }
        }

        // Empty submit shows validation toast
        composeRule.onNodeWithTag("add_torrent_submit_button").performClick()
        composeRule.waitForIdle()
        assertEquals("未添加种子链接或种子文件", appState.activeToast?.text)
        assertFalse(dismissed)

        // Enable AutoTMM, then type savePath -> AutoTMM auto-turns off
        composeRule.onNodeWithTag("add_torrent_autotmm_switch").performScrollTo().performClick()
        composeRule.onNodeWithTag("add_torrent_autotmm_switch").assertIsOn()
        composeRule.onNodeWithTag("add_torrent_save_path_input").performScrollTo().performTextInput("/data/movies")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("add_torrent_autotmm_switch").assertIsOff()

        // Fill magnet URL and category and submit
        val magnet = "magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567"
        composeRule.onNodeWithTag("add_torrent_urls_input").performScrollTo().performTextInput(magnet)
        composeRule.onNodeWithTag("add_torrent_category_input").performScrollTo().performTextInput("movies")
        composeRule.onNodeWithTag("add_torrent_paused_switch").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("add_torrent_submit_button").performClick()
        composeRule.waitForIdle()

        assertTrue(dismissed)
        assertEquals(1, client1.addedRequests.size)
        val req = client1.addedRequests.first()
        assertEquals(magnet, req.urlsText)
        assertEquals("/data/movies", req.savePath)
        assertEquals("movies", req.category)
        assertTrue(req.startPaused)
        assertEquals(false, req.autoTMM)
    }

    @Test
    fun torrentDetailScreenSupportsAllFourTabsShareLimitsTrackersPeersGeoBanAndFileTree() = runTest {
        val srv1 = ServerConfig.create(id = "srv-1", name = "Main", url = "http://127.0.0.1:8080", isDefault = true)
        val factory = RecordingClientFactory()
        val client1 = RecordingTorrentClient(srv1)
        val t1 = makeTorrent("srv-1", "h1", "Linux.Distro.Collection")
        client1.torrents = listOf(t1)
        client1.trackersByHash["h1"] = listOf(
            TorrentTracker(
                trId = 1,
                url = "https://tracker.test.org/announce",
                status = 2,
                tier = 0,
                numPeers = 4,
                numSeeds = 10,
                numLeeches = 2,
                numDownloaded = 50,
                msg = "Working"
            )
        )
        client1.peersByHash["h1"] = listOf(
            TorrentPeer(
                ip = "203.0.113.5",
                port = 51413,
                client = "qBittorrent 5.0",
                flags = "uE",
                progress = 0.8,
                dlSpeed = 512_000L,
                upSpeed = 128_000L,
                downloaded = 1_000_000L,
                uploaded = 500_000L,
                relevance = 1.0,
                country = "",
                countryCode = "",
                connection = "BT"
            )
        )
        client1.filesByHash["h1"] = listOf(
            TorrentFileEntry(id = 0, name = "Season1/Ep01.mkv", size = 500_000_000L, progress = 1.0, priority = 1, isSeed = true, availability = 1.0),
            TorrentFileEntry(id = 1, name = "Season1/Ep02.mkv", size = 500_000_000L, progress = 0.5, priority = 0, isSeed = false, availability = 1.0)
        )
        factory.clientsByServerId["srv-1"] = client1

        val appState = createAppState(
            servers = listOf(srv1),
            factory = factory,
            geoLookup = GeoLookupService { ip ->
                PeerGeoInfo(ip = ip, country = "中国", province = "上海", city = "上海", isp = "电信", source = "mock")
            }
        )
        appState.refreshServer(srv1, reset = true)

        composeRule.setContent {
            TorrDeckTheme {
                Box(modifier = Modifier.size(412.dp, 915.dp)) {
                    TorrentDetailScreen(
                        appState = appState,
                        torrentId = t1.id,
                        onBack = {}
                    )
                }
            }
        }

        // Tab 0: General
        composeRule.onNodeWithTag("detail_general_tab").assertIsDisplayed()
        composeRule.onNodeWithText("分享率与做种限制").assertIsDisplayed()
        composeRule.onNodeWithText("应用分享率限制").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(1, client1.shareLimitCalls.size)

        // Tab 1: Trackers
        composeRule.onNodeWithTag("detail_tab_1").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("https://tracker.test.org/announce").assertIsDisplayed()
        composeRule.onNodeWithText("工作中").assertIsDisplayed()

        // Tab 2: Peers + IPGeo + qB Ban IP
        composeRule.onNodeWithTag("detail_tab_2").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("203.0.113.5:51413").assertIsDisplayed()
        composeRule.onNodeWithText("中国 · 上海 · 上海 · 电信").assertIsDisplayed()
        composeRule.onNodeWithTag("ban_peer_button_203.0.113.5").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("确认禁止").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf("203.0.113.5:51413"), client1.bannedPeers)

        // Tab 3: File Tree hierarchy + tri-state toggle + priority menu
        composeRule.onNodeWithTag("detail_tab_3").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Season1").assertIsDisplayed()
        composeRule.onNodeWithText("Ep01.mkv").assertIsDisplayed()
        composeRule.onNodeWithText("Ep02.mkv").assertIsDisplayed()

        // Click folder tri-state checkbox (partially selected -> sets all to 1)
        composeRule.onNodeWithTag("file_checkbox_dir:Season1").performClick()
        composeRule.waitForIdle()
        assertTrue(client1.filePriorityCalls.any { it.first == listOf(0, 1) && it.second == 1 })

        // Change Ep01 priority to High (6)
        composeRule.onNodeWithTag("file_priority_file:0:Season1/Ep01.mkv").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("高优先级 (6)").performClick()
        composeRule.waitForIdle()
        assertTrue(client1.filePriorityCalls.any { it.first == listOf(0) && it.second == 6 })
    }
}

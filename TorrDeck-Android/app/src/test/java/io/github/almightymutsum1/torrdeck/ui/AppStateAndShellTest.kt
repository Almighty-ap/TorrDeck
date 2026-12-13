package io.github.almightymutsum1.torrdeck.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import io.github.almightymutsum1.torrdeck.core.model.ClipboardSniffMode
import io.github.almightymutsum1.torrdeck.core.model.GlobalSettings
import io.github.almightymutsum1.torrdeck.core.model.QbLogEntry
import io.github.almightymutsum1.torrdeck.core.model.ServerConfig
import io.github.almightymutsum1.torrdeck.core.model.ServerEndpointRoute
import io.github.almightymutsum1.torrdeck.core.model.ServerPreferences
import io.github.almightymutsum1.torrdeck.core.model.ServerTransferState
import io.github.almightymutsum1.torrdeck.core.model.ServerType
import io.github.almightymutsum1.torrdeck.core.model.StatusTabKey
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
import io.github.almightymutsum1.torrdeck.ui.components.AdaptiveRootShell
import io.github.almightymutsum1.torrdeck.ui.components.TorrDeckScreenSlots
import io.github.almightymutsum1.torrdeck.ui.theme.GlassSurfaceMode
import io.github.almightymutsum1.torrdeck.ui.theme.GlassSurfaceModeKey
import io.github.almightymutsum1.torrdeck.ui.theme.LiquidGlassCard
import io.github.almightymutsum1.torrdeck.ui.theme.TorrDeckTheme
import io.github.almightymutsum1.torrdeck.ui.viewmodel.AppState
import io.github.almightymutsum1.torrdeck.ui.viewmodel.ClipboardPromptState
import io.github.almightymutsum1.torrdeck.ui.viewmodel.RootDestination
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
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
@Config(sdk = [34], qualifiers = "w1024dp-h900dp")
class AppStateAndShellTest {

    @get:Rule
    val composeRule = createComposeRule()

    private class FakeNetworkPathProvider : NetworkPathProviding {
        override val isCellularOnly: Boolean = false
        override val pathGeneration: Long = 1L
    }

    private class FakeTorrentClient(
        private val server: ServerConfig
    ) : TorrentClientProtocol {
        var syncCalls = 0
        var torrents: List<TorrentItem> = emptyList()
        var transferState: ServerTransferState = ServerTransferState(
            dlInfoSpeed = 1024_000L,
            upInfoSpeed = 512_000L,
            freeSpaceOnDisk = 100_000_000_000L
        )
        var trackersByHash: MutableMap<String, List<TorrentTracker>> = mutableMapOf()
        val deletedWithFilesHashes = mutableListOf<String>()
        val deletedTorrentOnlyHashes = mutableListOf<String>()
        val editedTrackers = mutableListOf<Triple<String, String, String>>()
        val reannouncedHashes = mutableListOf<String>()

        override suspend fun testConnection(): String = "v5.0.4"

        override suspend fun syncMaindata(reset: Boolean): SyncDeltaResult {
            syncCalls += 1
            return SyncDeltaResult(
                fullUpdate = true,
                rid = syncCalls,
                version = "v5.0.4",
                torrents = torrents,
                removedHashes = emptyList(),
                updatedTorrents = torrents.associateBy { it.hash },
                categories = listOf(TorrentCategory("movies", "/downloads/movies")),
                categoriesRemoved = emptyList(),
                tags = listOf("pt", "hd"),
                tagsRemoved = emptyList(),
                transferState = transferState,
                activeRoute = if (server.hasLocalURL && server.preferLocalURL) {
                    ServerEndpointRoute.LOCAL
                } else {
                    ServerEndpointRoute.REMOTE
                }
            )
        }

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

        override suspend fun editTracker(
            torrent: TorrentItem,
            origUrl: String,
            newUrl: String,
            trackerId: Int?
        ) {
            editedTrackers.add(Triple(torrent.hash, origUrl, newUrl))
            val current = trackersByHash[torrent.hash].orEmpty()
            trackersByHash[torrent.hash] = current.map {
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
        override suspend fun fetchPreferences(): ServerPreferences = ServerPreferences()
        override suspend fun updatePreferences(prefs: ServerPreferences) {}
        override suspend fun fetchServerLogs(lastKnownId: Int): List<QbLogEntry> = emptyList()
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
        size: Long = 1_048_576L * 100,
        tracker: String = "https://tracker.example.org/announce?passkey=abc1234567890xyz",
        errorString: String = "",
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
        progress = 1.0,
        state = state,
        rawState = state.rawValue,
        dlSpeed = if (state.isDownloadingGroup) 2_000_000L else 0L,
        upSpeed = if (state.isSeedingGroup) 500_000L else 0L,
        eta = 0L,
        ratio = 2.0,
        category = "movies",
        tags = listOf("pt"),
        savePath = savePath,
        contentPath = contentPath,
        tracker = tracker,
        trackersCount = 1,
        numSeeds = 5,
        numComplete = 5,
        numLeechs = 1,
        numIncomplete = 1,
        downloaded = size,
        uploaded = size * 2,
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
        scope: CoroutineScope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher()),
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
            scope = scope,
            ioDispatcher = UnconfinedTestDispatcher()
        )
    }

    @Test
    fun privacyPolicySheetGatesUntilAgreedAndPersists() {
        val appState = createAppState(
            settings = GlobalSettings(agreedPrivacyPolicy = false)
        )
        assertTrue(appState.showPrivacySheet)

        composeRule.setContent {
            TorrDeckTheme {
                Box(modifier = Modifier.size(393.dp, 852.dp)) {
                    AdaptiveRootShell(
                        appState = appState,
                        autoStartPolling = false
                    )
                }
            }
        }

        composeRule.onNodeWithTag("privacy_policy_sheet").assertIsDisplayed()
        composeRule.onNodeWithText("隐私说明").assertIsDisplayed()

        // Clicking agree enables dismissal and persists agreedPrivacyPolicy = true
        composeRule.onNodeWithTag("privacy_agree_button").performClick()
        composeRule.waitForIdle()

        assertTrue(appState.settings.agreedPrivacyPolicy)
        assertFalse(appState.showPrivacySheet)
        assertTrue(PersistenceService.loadGlobalSettings(appState.storage).agreedPrivacyPolicy)
        composeRule.onNodeWithTag("privacy_policy_sheet").assertDoesNotExist()
    }

    @Test
    fun phoneCompactShellUsesBottomNavigationBarAndNavigatesToTheme() {
        val srv1 = ServerConfig.create(
            id = "11111111-2222-3333-4444-555555555555",
            name = "Home-qB",
            url = "https://qb.example.com:8443",
            isDefault = true
        )
        val appState = createAppState(
            servers = listOf(srv1),
            settings = GlobalSettings(agreedPrivacyPolicy = true, isHideAddress = true)
        )

        composeRule.setContent {
            TorrDeckTheme {
                Box(modifier = Modifier.size(393.dp, 852.dp)) {
                    AdaptiveRootShell(
                        appState = appState,
                        autoStartPolling = false
                    )
                }
            }
        }

        composeRule.onNodeWithTag("phone_compact_shell").assertIsDisplayed()
        composeRule.onNodeWithTag("tablet_rail_shell").assertDoesNotExist()
        composeRule.onNodeWithTag("bottom_nav_bar").assertIsDisplayed()

        // Switch to Settings tab and push Theme screen
        composeRule.onNodeWithTag("nav_tab_settings").performClick()
        composeRule.waitForIdle()
        assertEquals(RootDestination.SETTINGS_HUB, appState.activeDestination)

        appState.openThemeSettings()
        composeRule.waitForIdle()
        assertEquals(RootDestination.THEME, appState.activeDestination)
        composeRule.onNodeWithTag("screen_theme").assertIsDisplayed()
        composeRule.onNodeWithTag("top_bar_back_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        assertEquals(RootDestination.SETTINGS_HUB, appState.activeDestination)
    }

    @Test
    fun tabletRailLayoutRendersNavigationRailAndContentPane() {
        val appState = createAppState(
            servers = emptyList(),
            settings = GlobalSettings(agreedPrivacyPolicy = true)
        )

        composeRule.setContent {
            TorrDeckTheme {
                Box(modifier = Modifier.size(900.dp, 720.dp)) {
                    AdaptiveRootShell(
                        appState = appState,
                        autoStartPolling = false
                    )
                }
            }
        }

        composeRule.onNodeWithTag("tablet_rail_shell").assertIsDisplayed()
        composeRule.onNodeWithTag("tablet_nav_rail").assertIsDisplayed()
        composeRule.onNodeWithTag("tablet_rail_content").assertIsDisplayed()
        composeRule.onNodeWithTag("phone_compact_shell").assertDoesNotExist()
        composeRule.onNodeWithTag("bottom_nav_bar").assertDoesNotExist()

        composeRule.onNodeWithTag("nav_tab_tools").performClick()
        composeRule.waitForIdle()
        assertEquals(RootDestination.TOOLS_HUB, appState.activeDestination)
        composeRule.onNodeWithTag("screen_toolsHub").assertIsDisplayed()
    }

    @Test
    fun toastOverlayDisplaysAndAutoDismissesAfterTimeout() = runTest {
        val testDispatcher = StandardTestDispatcher(testScheduler)
        val appState = createAppState(
            scope = CoroutineScope(SupervisorJob() + testDispatcher)
        )

        composeRule.setContent {
            TorrDeckTheme {
                Box(modifier = Modifier.size(393.dp, 852.dp)) {
                    AdaptiveRootShell(
                        appState = appState,
                        autoStartPolling = false
                    )
                }
            }
        }

        appState.showToast("已完成操作")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("toast_overlay_capsule").assertIsDisplayed()
        composeRule.onNodeWithText("已完成操作").assertIsDisplayed()

        // Advance past 2.6s auto-dismiss window
        testScheduler.advanceTimeBy(2700L)
        testScheduler.runCurrent()
        composeRule.waitForIdle()
        assertNull(appState.activeToast)
        composeRule.onNodeWithTag("toast_overlay_capsule").assertDoesNotExist()
    }

    @Test
    fun clipboardSniffBannerSupportsSilentChangeAndAutoDetectModes() {
        val srv = ServerConfig.create(
            id = "11111111-2222-3333-4444-555555555555",
            name = "NAS",
            url = "http://192.168.1.10:8080"
        )
        val appState = createAppState(
            servers = listOf(srv),
            settings = GlobalSettings(
                agreedPrivacyPolicy = true,
                clipboardSniffMode = ClipboardSniffMode.SILENT_BANNER
            )
        )

        var readTextInvoked = false
        val magnet = "magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567"

        composeRule.setContent {
            TorrDeckTheme {
                Box(modifier = Modifier.size(393.dp, 852.dp)) {
                    AdaptiveRootShell(
                        appState = appState,
                        onPasteFromClipboard = { appState.handleClipboardPastedText(magnet) },
                        autoStartPolling = false
                    )
                }
            }
        }

        // Silent mode MUST NOT read clipboard text upfront
        appState.checkClipboardOnForeground(
            changeToken = 1,
            hasPotentialContent = true,
            readText = {
                readTextInvoked = true
                magnet
            }
        )
        assertFalse("Silent banner must not read clipboard before user taps Paste", readTextInvoked)
        assertTrue(appState.pendingClipboardPrompt is ClipboardPromptState.SilentChange)
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("clipboard_sniff_banner").assertIsDisplayed()
        composeRule.onNodeWithText("剪贴板内容已更新").assertIsDisplayed()

        // Tapping Paste triggers parsing and opens Add Torrent sheet
        composeRule.onNodeWithTag("clipboard_paste_button").performClick()
        composeRule.waitForIdle()
        assertTrue(appState.showAddTorrentSheet)
        assertEquals(magnet, appState.pendingMagnetOrURLText)
        assertNull(appState.pendingClipboardPrompt)

        // Close sheet, switch to AUTO_DETECT, verify automatic parsing on new change token
        appState.showAddTorrentSheet = false
        appState.pendingMagnetOrURLText = ""
        appState.updateSettings { it.copy(clipboardSniffMode = ClipboardSniffMode.AUTO_DETECT) }

        val hash40 = "fedcba9876543210fedcba9876543210fedcba98"
        appState.checkClipboardOnForeground(
            changeToken = 2,
            hasPotentialContent = true,
            readText = { hash40 }
        )
        composeRule.waitForIdle()
        assertTrue(appState.showAddTorrentSheet)
        assertEquals("magnet:?xt=urn:btih:$hash40", appState.pendingMagnetOrURLText)
    }

    @Test
    fun liquidGlassSurfaceSelectsApi29FallbackApi31BlurAndReduceTransparency() {
        var apiOverride by mutableIntStateOf(29)
        var reduceTransOverride by mutableStateOf(false)

        composeRule.setContent {
            TorrDeckTheme(
                apiLevelOverride = apiOverride,
                reduceTransparencyOverride = reduceTransOverride
            ) {
                LiquidGlassCard {
                    Text("GlassCard-$apiOverride-$reduceTransOverride")
                }
            }
        }

        composeRule.onNode(
            SemanticsMatcher.expectValue(GlassSurfaceModeKey, GlassSurfaceMode.FROSTED_FALLBACK_PRE_API31)
        ).assertExists()

        // Recompose with API 31+
        apiOverride = 31
        reduceTransOverride = false
        composeRule.waitForIdle()
        composeRule.onNode(
            SemanticsMatcher.expectValue(GlassSurfaceModeKey, GlassSurfaceMode.REALTIME_BLUR_API31)
        ).assertExists()

        // Recompose with reduceTransparency = true
        reduceTransOverride = true
        composeRule.waitForIdle()
        composeRule.onNode(
            SemanticsMatcher.expectValue(GlassSurfaceModeKey, GlassSurfaceMode.REDUCED_TRANSPARENCY)
        ).assertExists()
    }

    @Test
    fun appStatePollingDeepLinksFilteringSafeDeleteDiagnosticsAndBackupWork() = runTest {
        val srv1Id = "11111111-2222-3333-4444-555555555555"
        val srv2Id = "66666666-7777-8888-9999-AAAAAAAAAAAA"
        val srv1 = ServerConfig.create(id = srv1Id, name = "Main-qB", url = "http://192.168.1.10:8080", isDefault = true)
        val srv2 = ServerConfig.create(id = srv2Id, name = "Box-qB", url = "https://box.example.com")

        val factory = FakeTorrentClientFactory()
        val client1 = FakeTorrentClient(srv1)
        val client2 = FakeTorrentClient(srv2)
        factory.clientsByServerId[srv1Id] = client1
        factory.clientsByServerId[srv2Id] = client2

        val t1 = makeTorrent(
            serverId = srv1Id,
            hash = "hash1",
            name = "Ubuntu.ISO",
            state = TorrentUnifiedState.DOWNLOADING
        )
        val t1Cross = makeTorrent(
            serverId = srv1Id,
            hash = "hash1_cross",
            name = "Ubuntu.ISO",
            state = TorrentUnifiedState.ERROR,
            errorString = "torrent not registered with this tracker",
            contentPath = "/downloads/Ubuntu.ISO"
        )
        val t2Isolated = makeTorrent(
            serverId = srv1Id,
            hash = "hash2",
            name = "Debian.ISO",
            state = TorrentUnifiedState.UPLOADING,
            contentPath = "/downloads/Debian.ISO"
        )
        val t3OtherServer = makeTorrent(
            serverId = srv2Id,
            hash = "hash3",
            name = "Arch.ISO",
            state = TorrentUnifiedState.PAUSED_UP
        )

        client1.torrents = listOf(t1, t1Cross, t2Isolated)
        client1.trackersByHash["hash1_cross"] = listOf(
            TorrentTracker(
                url = "https://pt.example.com/announce?passkey=secretkey123456",
                status = 4,
                tier = 0,
                numPeers = 0,
                numSeeds = 0,
                numLeeches = 0,
                numDownloaded = 0,
                msg = "torrent not registered with this tracker"
            )
        )
        client1.trackersByHash["hash1"] = listOf(
            TorrentTracker(
                url = "https://pt.example.com/announce?passkey=secretkey123456",
                status = 2,
                tier = 0,
                numPeers = 1,
                numSeeds = 1,
                numLeeches = 0,
                numDownloaded = 0,
                msg = "Working"
            )
        )
        client1.trackersByHash["hash2"] = client1.trackersByHash["hash1"]!!
        client2.torrents = listOf(t3OtherServer)

        val snapshots = mutableListOf<WidgetDashboardSnapshot>()
        val appState = createAppState(
            servers = listOf(srv1, srv2),
            factory = factory,
            scope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher()),
            onSnapshot = { snapshots.add(it) }
        )

        // 1. Overview polls all servers
        appState.openOverview()
        appState.refreshAllServers(reset = true)
        assertEquals(1, client1.syncCalls)
        assertEquals(1, client2.syncCalls)
        assertTrue(snapshots.isNotEmpty())
        assertEquals(2, snapshots.last().onlineServerCount)

        // 2. Scoped polling on TORRENTS only polls selectedServerID
        appState.openTorrents()
        appState.selectedServerID = srv1Id
        appState.refreshAllServers(reset = false)
        assertEquals(2, client1.syncCalls)
        assertEquals(1, client2.syncCalls)

        // 3. Filtering & status tab
        assertEquals(3, appState.scopedTorrents.size)
        appState.selectedStatusTab = StatusTabKey.ERRORED
        assertEquals(1, appState.filteredTorrents.size)
        assertEquals("hash1_cross", appState.filteredTorrents.first().hash)
        appState.selectedStatusTab = StatusTabKey.ALL
        appState.searchText = "Debian"
        assertEquals(1, appState.filteredTorrents.size)
        assertEquals("hash2", appState.filteredTorrents.first().hash)
        appState.searchText = ""

        // 4. Deep links
        appState.handleIncomingUri("torrdeck://server/$srv2Id")
        assertEquals(RootDestination.TORRENTS, appState.activeDestination)
        assertEquals(srv2Id, appState.selectedServerID)

        appState.handleIncomingUri("torrdeck://server/99999999-9999-9999-9999-999999999999")
        assertEquals(RootDestination.OVERVIEW, appState.activeDestination)

        appState.handleIncomingUri("magnet:?xt=urn:btih:aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa")
        assertEquals(RootDestination.TORRENTS, appState.activeDestination)
        assertTrue(appState.showAddTorrentSheet)
        appState.showAddTorrentSheet = false

        // 5. Tracker Diagnostics scan
        appState.openTrackerDiagnostics(serverID = null, autoScan = true)
        assertEquals(RootDestination.TRACKER_DIAGNOSTICS, appState.activeDestination)
        assertNotNull(appState.trackerDiagnosticSummary)
        assertEquals(1, appState.trackerDiagnosticBadgeCount)

        // 6. Safe cross-seed delete split: deleting t1Cross + t2Isolated with deleteFiles=true, deleteCrossSeed=false
        //    should preserve files for t1Cross (cross-seeded by t1) and delete files for t2Isolated!
        appState.deleteTorrentsSafely(
            torrents = listOf(t1Cross, t2Isolated),
            deleteFiles = true,
            deleteCrossSeed = false
        )
        assertEquals(listOf("hash2"), client1.deletedWithFilesHashes)
        assertEquals(listOf("hash1_cross"), client1.deletedTorrentOnlyHashes)

        // 7. Backup export (sanitized) & re-import
        val sanitizedJson = appState.exportBackupJson(includeSecrets = false)
        val importedApp = createAppState()
        val importResult = importedApp.importBackupJson(sanitizedJson)
        assertTrue(importResult.isSuccess)
        assertEquals(2, importResult.getOrNull())
        assertEquals(2, importedApp.servers.size)
    }
}

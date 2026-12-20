package io.github.almightymutsum1.torrdeck.ui

import io.github.almightymutsum1.torrdeck.core.engine.FacetKind
import io.github.almightymutsum1.torrdeck.core.engine.TorrentEngine
import io.github.almightymutsum1.torrdeck.core.engine.WidgetSnapshotBuilder
import io.github.almightymutsum1.torrdeck.core.model.GlobalSettings
import io.github.almightymutsum1.torrdeck.core.model.QbLogEntry
import io.github.almightymutsum1.torrdeck.core.model.ServerConfig
import io.github.almightymutsum1.torrdeck.core.model.ServerConnectionState
import io.github.almightymutsum1.torrdeck.core.model.ServerEndpointRoute
import io.github.almightymutsum1.torrdeck.core.model.ServerPreferences
import io.github.almightymutsum1.torrdeck.core.model.ServerTransferState
import io.github.almightymutsum1.torrdeck.core.model.ServerType
import io.github.almightymutsum1.torrdeck.core.model.StatusTabKey
import io.github.almightymutsum1.torrdeck.core.model.TorrentCategory
import io.github.almightymutsum1.torrdeck.core.model.TorrentFileEntry
import io.github.almightymutsum1.torrdeck.core.model.TorrentFilterState
import io.github.almightymutsum1.torrdeck.core.model.TorrentItem
import io.github.almightymutsum1.torrdeck.core.model.TorrentPeer
import io.github.almightymutsum1.torrdeck.core.model.TorrentSortField
import io.github.almightymutsum1.torrdeck.core.model.TorrentTracker
import io.github.almightymutsum1.torrdeck.core.model.TorrentUnifiedState
import io.github.almightymutsum1.torrdeck.core.model.WidgetDashboardSnapshot
import io.github.almightymutsum1.torrdeck.core.network.AddTorrentRequest
import io.github.almightymutsum1.torrdeck.core.network.NetworkPathProviding
import io.github.almightymutsum1.torrdeck.core.network.QueueAction
import io.github.almightymutsum1.torrdeck.core.network.SyncDeltaResult
import io.github.almightymutsum1.torrdeck.core.network.SyncPerfMetrics
import io.github.almightymutsum1.torrdeck.core.network.TorrentClientFactory
import io.github.almightymutsum1.torrdeck.core.network.TorrentClientProtocol
import io.github.almightymutsum1.torrdeck.core.security.InMemoryCredentialStore
import io.github.almightymutsum1.torrdeck.core.security.InMemoryKeyValueStorage
import io.github.almightymutsum1.torrdeck.core.security.PersistenceService
import io.github.almightymutsum1.torrdeck.core.security.TorrentSnapshotCache
import io.github.almightymutsum1.torrdeck.ui.viewmodel.AppState
import io.github.almightymutsum1.torrdeck.ui.viewmodel.AppTab
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.Instant
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

@OptIn(ExperimentalCoroutinesApi::class)
class AppStatePerformanceTest {

    private class FakeNetworkPathProvider : NetworkPathProviding {
        override val isCellularOnly: Boolean = false
        override val pathGeneration: Long = 1L
    }

    private class ControlledSyncClient(
        private val serverId: String
    ) : TorrentClientProtocol {
        val resetFlags = CopyOnWriteArrayList<Boolean>()
        val startedSyncCalls = AtomicInteger(0)
        val cancelledSyncCalls = AtomicInteger(0)
        val invalidateInFlightCalls = AtomicInteger(0)
        val closeCalls = AtomicInteger(0)
        var nextResultProvider: suspend (reset: Boolean, callIndex: Int) -> SyncDeltaResult = { reset, idx ->
            SyncDeltaResult(
                fullUpdate = reset || idx == 1,
                rid = idx,
                version = "v5.2.0",
                torrents = emptyList(),
                removedHashes = emptyList(),
                categories = emptyList(),
                categoriesRemoved = emptyList(),
                tags = emptyList(),
                tagsRemoved = emptyList(),
                transferState = ServerTransferState(),
                activeRoute = ServerEndpointRoute.LOCAL,
                torrentsChanged = reset || idx == 1,
                perfMetrics = SyncPerfMetrics(totalMs = 15L, rid = idx, isFullUpdate = reset || idx == 1)
            )
        }

        override suspend fun testConnection(): String = "v5.2.0"

        override suspend fun syncMaindata(reset: Boolean): SyncDeltaResult {
            val idx = startedSyncCalls.incrementAndGet()
            resetFlags.add(reset)
            return try {
                nextResultProvider(reset, idx)
            } catch (ce: CancellationException) {
                cancelledSyncCalls.incrementAndGet()
                throw ce
            }
        }

        override fun invalidateInFlightSync() {
            invalidateInFlightCalls.incrementAndGet()
        }

        override fun close() {
            closeCalls.incrementAndGet()
        }

        override suspend fun addTorrents(request: AddTorrentRequest) = Unit
        override suspend fun startTorrents(torrents: List<TorrentItem>) = Unit
        override suspend fun pauseTorrents(torrents: List<TorrentItem>) = Unit
        override suspend fun recheckTorrents(torrents: List<TorrentItem>) = Unit
        override suspend fun reannounceTorrents(torrents: List<TorrentItem>) = Unit
        override suspend fun deleteTorrents(torrents: List<TorrentItem>, deleteFiles: Boolean) = Unit
        override suspend fun renameTorrent(torrent: TorrentItem, newName: String) = Unit
        override suspend fun setLocation(torrents: List<TorrentItem>, location: String, moveFiles: Boolean) = Unit
        override suspend fun setCategory(torrents: List<TorrentItem>, category: String) = Unit
        override suspend fun createCategory(name: String, savePath: String) = Unit
        override suspend fun editCategory(name: String, savePath: String) = Unit
        override suspend fun removeCategories(names: List<String>) = Unit
        override suspend fun addTags(torrents: List<TorrentItem>, tags: List<String>) = Unit
        override suspend fun removeTags(torrents: List<TorrentItem>, tags: List<String>) = Unit
        override suspend fun createTags(tags: List<String>) = Unit
        override suspend fun deleteTags(tags: List<String>) = Unit
        override suspend fun setDownloadLimit(torrents: List<TorrentItem>, bytesPerSec: Long) = Unit
        override suspend fun setUploadLimit(torrents: List<TorrentItem>, bytesPerSec: Long) = Unit
        override suspend fun setShareLimits(torrents: List<TorrentItem>, ratioLimit: Double, seedingTimeMinutes: Long) = Unit
        override suspend fun setAutoManagement(torrents: List<TorrentItem>, enabled: Boolean) = Unit
        override suspend fun setForceStart(torrents: List<TorrentItem>, enabled: Boolean) = Unit
        override suspend fun setSuperSeeding(torrents: List<TorrentItem>, enabled: Boolean) = Unit
        override suspend fun toggleSequentialDownload(torrents: List<TorrentItem>) = Unit
        override suspend fun toggleFirstLastPiecePrio(torrents: List<TorrentItem>) = Unit
        override suspend fun adjustQueue(torrents: List<TorrentItem>, action: QueueAction) = Unit
        override suspend fun fetchTrackers(torrent: TorrentItem): List<TorrentTracker> = emptyList()
        override suspend fun fetchTrackersBatch(
            torrents: List<TorrentItem>,
            maxConcurrency: Int,
            onProgress: ((completed: Int, total: Int) -> Unit)?
        ): Map<String, List<TorrentTracker>> = emptyMap()
        override suspend fun addTrackers(torrent: TorrentItem, urls: List<String>) = Unit
        override suspend fun editTracker(torrent: TorrentItem, origUrl: String, newUrl: String, trackerId: Int?) = Unit
        override suspend fun removeTrackers(torrent: TorrentItem, urls: List<String>, trackerIds: List<Int>) = Unit
        override suspend fun fetchPeers(torrent: TorrentItem): List<TorrentPeer> = emptyList()
        override suspend fun banPeer(ipPort: String) = Unit
        override suspend fun fetchFiles(torrent: TorrentItem): List<TorrentFileEntry> = emptyList()
        override suspend fun setFilesPriority(torrent: TorrentItem, fileIndices: List<Int>, priority: Int) = Unit
        override suspend fun exportTorrent(torrent: TorrentItem): ByteArray = ByteArray(0)
        override suspend fun toggleAltSpeedLimits() = Unit
        override suspend fun fetchPreferences(): ServerPreferences = ServerPreferences()
        override suspend fun updatePreferences(prefs: ServerPreferences) = Unit
        override suspend fun fetchServerLogs(lastKnownId: Int): List<QbLogEntry> = emptyList()
    }

    private fun makeTorrent(
        serverId: String,
        index: Int,
        state: TorrentUnifiedState = TorrentUnifiedState.UPLOADING,
        name: String = "Release.S01E$index.2160p.mkv",
        category: String = if (index % 3 == 0) "Movies" else if (index % 3 == 1) "TV" else "",
        tags: List<String> = if (index % 2 == 0) listOf("pt", "4k") else emptyList(),
        tracker: String = "https://tracker${index % 10}.example.org/announce?passkey=SUPER_SECRET_PASSKEY_$index",
        size: Long = (index + 1).toLong() * 100_000_000L,
        dlSpeed: Long = if (state.isDownloadingGroup) (index % 50).toLong() * 100_000L else 0L,
        upSpeed: Long = if (state.isSeedingGroup) (index % 30).toLong() * 50_000L else 0L,
        errorString: String = "",
        hasTrackerError: Boolean = false
    ): TorrentItem {
        val hash = "h${index.toString().padStart(8, '0')}"
        return TorrentItem(
            id = "$serverId::$hash",
            serverID = serverId,
            serverType = ServerType.QBITTORRENT,
            hash = hash,
            name = name,
            size = size,
            totalSize = size,
            progress = if (state.isDownloadingGroup) 0.5 else 1.0,
            state = state,
            rawState = state.rawValue,
            dlSpeed = dlSpeed,
            upSpeed = upSpeed,
            eta = if (state.isDownloadingGroup) 300L else 0L,
            ratio = 1.75,
            category = category,
            tags = tags,
            savePath = "/downloads/${index % 5}",
            contentPath = "/downloads/${index % 5}/$name",
            tracker = tracker,
            trackersCount = 1,
            numSeeds = 5,
            numComplete = 10,
            numLeechs = 2,
            numIncomplete = 4,
            downloaded = size,
            uploaded = size * 2,
            amountLeft = if (state.isDownloadingGroup) size / 2 else 0L,
            addedOn = 1_700_000_000L + index,
            completionOn = 1_700_001_000L + index,
            lastActivity = 1_700_002_000L + index,
            timeActive = 3600L,
            seedingTime = 1800L,
            availability = 1.0,
            priority = index,
            autoTmm = true,
            forceStart = false,
            superSeeding = false,
            sequentialDownload = false,
            firstLastPiecePrio = false,
            dlLimit = 0L,
            upLimit = 0L,
            ratioLimit = -2.0,
            seedingTimeLimit = -2L,
            magnetUri = "magnet:?xt=urn:btih:$hash&tr=$tracker",
            comment = "private comment",
            errorString = errorString,
            hasTrackerError = hasTrackerError
        )
    }

    @Test
    fun startPollingIsIdempotentAndDoesNotCancelInFlightFirstSync() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = TestScope(dispatcher)
        val srv = ServerConfig.create(id = "srv-1", name = "NAS", url = "http://10.0.0.1:8080", isDefault = true)
        val client = ControlledSyncClient(srv.id)
        val firstRequestGate = CompletableDeferred<Unit>()
        client.nextResultProvider = { reset, idx ->
            if (idx == 1) firstRequestGate.await()
            SyncDeltaResult(
                fullUpdate = idx == 1,
                rid = idx,
                version = "v5.2.0",
                torrents = listOf(makeTorrent(srv.id, 1)),
                removedHashes = emptyList(),
                categories = emptyList(),
                categoriesRemoved = emptyList(),
                tags = emptyList(),
                tagsRemoved = emptyList(),
                transferState = ServerTransferState(),
                torrentsChanged = idx == 1
            )
        }

        val storage = InMemoryKeyValueStorage()
        val creds = InMemoryCredentialStore()
        PersistenceService.saveServers(listOf(srv), storage, creds)
        PersistenceService.saveGlobalSettings(GlobalSettings(agreedPrivacyPolicy = true, pollingIntervalSeconds = 3.0), storage)

        val state = AppState(
            storage = storage,
            credentialStore = creds,
            clientFactory = object : TorrentClientFactory {
                override fun create(server: ServerConfig, networkPathProvider: NetworkPathProviding) = client
            },
            networkPathProvider = FakeNetworkPathProvider(),
            scope = scope,
            ioDispatcher = dispatcher
        )

        // Simulate MainActivity.onResume() + AdaptiveRootShell.LaunchedEffect calling startPolling() back-to-back
        state.startPolling()
        scope.runCurrent()
        assertEquals(1, client.startedSyncCalls.get())

        state.startPolling()
        scope.runCurrent()
        assertEquals("Second startPolling() with same interval must be idempotent", 1, client.startedSyncCalls.get())
        assertEquals("In-flight first sync must NOT be cancelled", 0, client.cancelledSyncCalls.get())

        firstRequestGate.complete(Unit)
        scope.runCurrent()
        assertEquals(1, state.torrentsByServer[srv.id]?.size)

        // Changing polling interval DOES restart polling cleanly
        state.updateSettings { it.copy(pollingIntervalSeconds = 5.0) }
        state.startPolling()
        scope.runCurrent()
        assertEquals(2, client.startedSyncCalls.get())

        state.stopPolling()
    }

    @Test
    fun pollingPausesOnSettingsAndLogsTabsAndResumesImmediatelyOnDataTab() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = TestScope(dispatcher)
        val srv = ServerConfig.create(id = "srv-1", name = "NAS", url = "http://10.0.0.1:8080", isDefault = true)
        val client = ControlledSyncClient(srv.id)
        val storage = InMemoryKeyValueStorage()
        val creds = InMemoryCredentialStore()
        PersistenceService.saveServers(listOf(srv), storage, creds)
        PersistenceService.saveGlobalSettings(GlobalSettings(agreedPrivacyPolicy = true, pollingIntervalSeconds = 3.0), storage)

        val state = AppState(
            storage = storage,
            credentialStore = creds,
            clientFactory = object : TorrentClientFactory {
                override fun create(server: ServerConfig, networkPathProvider: NetworkPathProviding) = client
            },
            networkPathProvider = FakeNetworkPathProvider(),
            scope = scope,
            ioDispatcher = dispatcher
        )

        state.startPolling()
        scope.runCurrent()
        assertEquals(1, client.startedSyncCalls.get())

        // Switch to Settings tab -> polling suspends and issues 0 requests over 15s
        state.selectTab(AppTab.SETTINGS)
        assertFalse(state.shouldPollCurrentDestination)
        scope.advanceTimeBy(15_000L)
        scope.runCurrent()
        assertEquals("Must not poll while on Settings tab", 1, client.startedSyncCalls.get())

        // Switch to App Logs under Tools -> still suspended
        state.openAppLogs()
        assertFalse(state.shouldPollCurrentDestination)
        scope.advanceTimeBy(10_000L)
        scope.runCurrent()
        assertEquals("Must not poll while on Logs screen", 1, client.startedSyncCalls.get())

        // Return to Data/Overview -> wakes up immediately and runs incremental sync
        state.openOverview()
        assertTrue(state.shouldPollCurrentDestination)
        scope.runCurrent()
        assertEquals("Returning to Overview must wake polling immediately", 2, client.startedSyncCalls.get())
        assertEquals(false, client.resetFlags.last())

        state.stopPolling()
    }

    @Test
    fun openServerTorrentsAndSelectServerAndRefreshUseIncrementalResetFalse() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = TestScope(dispatcher)
        val srv1 = ServerConfig.create(id = "srv-1", name = "A", url = "http://10.0.0.1:8080", isDefault = true)
        val srv2 = ServerConfig.create(id = "srv-2", name = "B", url = "http://10.0.0.2:8080")
        val client1 = ControlledSyncClient(srv1.id)
        val client2 = ControlledSyncClient(srv2.id)
        val storage = InMemoryKeyValueStorage()
        val creds = InMemoryCredentialStore()
        PersistenceService.saveServers(listOf(srv1, srv2), storage, creds)

        val state = AppState(
            storage = storage,
            credentialStore = creds,
            clientFactory = object : TorrentClientFactory {
                override fun create(server: ServerConfig, networkPathProvider: NetworkPathProviding) =
                    if (server.id == srv1.id) client1 else client2
            },
            networkPathProvider = FakeNetworkPathProvider(),
            scope = scope,
            ioDispatcher = dispatcher
        )

        state.openServerTorrents(srv1)
        scope.runCurrent()
        assertEquals(listOf(false), client1.resetFlags)

        state.selectServerAndRefresh(srv2)
        scope.runCurrent()
        assertEquals(listOf(false), client2.resetFlags)

        state.selectServerAndRefresh(null)
        scope.runCurrent()
        assertEquals(listOf(false, false), client1.resetFlags)
        assertEquals(listOf(false, false), client2.resetFlags)
    }

    @Test
    fun noChangeDeltaPreservesExactTorrentsListReferenceAndSkipsChurn() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = TestScope(dispatcher)
        val srv = ServerConfig.create(id = "srv-1", name = "NAS", url = "http://10.0.0.1:8080", isDefault = true)
        val initialList = listOf(makeTorrent(srv.id, 1), makeTorrent(srv.id, 2))
        val client = ControlledSyncClient(srv.id)
        client.nextResultProvider = { _, idx ->
            SyncDeltaResult(
                fullUpdate = idx == 1,
                rid = idx,
                version = "v5.2.0",
                // Deliberately pass a fresh copy when torrentsChanged=false to verify AppState ignores it
                torrents = if (idx == 1) initialList else initialList.toList(),
                removedHashes = emptyList(),
                categories = listOf(TorrentCategory("Movies", "/dl/movies")),
                categoriesRemoved = emptyList(),
                tags = listOf("pt"),
                tagsRemoved = emptyList(),
                transferState = ServerTransferState(dlInfoSpeed = 100L),
                torrentsChanged = idx == 1
            )
        }
        val storage = InMemoryKeyValueStorage()
        val creds = InMemoryCredentialStore()
        PersistenceService.saveServers(listOf(srv), storage, creds)

        val state = AppState(
            storage = storage,
            credentialStore = creds,
            clientFactory = object : TorrentClientFactory {
                override fun create(server: ServerConfig, networkPathProvider: NetworkPathProviding) = client
            },
            networkPathProvider = FakeNetworkPathProvider(),
            scope = scope,
            ioDispatcher = dispatcher
        )

        state.refreshServer(srv, reset = false)
        scope.runCurrent()
        val refAfterFirstSync = state.torrentsByServer[srv.id]
        assertSame(initialList, refAfterFirstSync)

        // Second sync returns torrentsChanged = false -> List reference must stay identical
        state.refreshServer(srv, reset = false)
        scope.runCurrent()
        assertSame(
            "torrentsChanged=false must NOT replace torrentsByServer List reference",
            refAfterFirstSync,
            state.torrentsByServer[srv.id]
        )
    }

    @Test
    fun dynamicSyncComputesAdaptiveBackoffAndAppliesInPollingLoop() = runTest {
        // Pure formula verification
        assertEquals(3_000L, AppState.computeNextPollingDelayMs(configuredIntervalSeconds = 3.0, lastSyncDurationMs = 80L))
        assertEquals(3_000L, AppState.computeNextPollingDelayMs(configuredIntervalSeconds = 3.0, lastSyncDurationMs = 1_500L))
        assertEquals(8_000L, AppState.computeNextPollingDelayMs(configuredIntervalSeconds = 3.0, lastSyncDurationMs = 4_000L))
        assertEquals(30_000L, AppState.computeNextPollingDelayMs(configuredIntervalSeconds = 3.0, lastSyncDurationMs = 20_000L))
        assertEquals(45_000L, AppState.computeNextPollingDelayMs(configuredIntervalSeconds = 45.0, lastSyncDurationMs = 20_000L))

        // Live polling loop verification: 4s sync duration backs off 3s interval to 8s
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = TestScope(dispatcher)
        val srv = ServerConfig.create(id = "srv-1", name = "SlowNAS", url = "http://10.0.0.1:8080", isDefault = true)
        val client = ControlledSyncClient(srv.id)
        client.nextResultProvider = { _, idx ->
            SyncDeltaResult(
                fullUpdate = idx == 1,
                rid = idx,
                version = "v5.2.0",
                torrents = emptyList(),
                removedHashes = emptyList(),
                categories = emptyList(),
                categoriesRemoved = emptyList(),
                tags = emptyList(),
                tagsRemoved = emptyList(),
                transferState = ServerTransferState(),
                torrentsChanged = false,
                perfMetrics = SyncPerfMetrics(totalMs = 4_000L)
            )
        }
        val storage = InMemoryKeyValueStorage()
        val creds = InMemoryCredentialStore()
        PersistenceService.saveServers(listOf(srv), storage, creds)
        PersistenceService.saveGlobalSettings(GlobalSettings(agreedPrivacyPolicy = true, pollingIntervalSeconds = 3.0), storage)

        val state = AppState(
            storage = storage,
            credentialStore = creds,
            clientFactory = object : TorrentClientFactory {
                override fun create(server: ServerConfig, networkPathProvider: NetworkPathProviding) = client
            },
            networkPathProvider = FakeNetworkPathProvider(),
            scope = scope,
            ioDispatcher = dispatcher
        )

        state.startPolling()
        scope.runCurrent()
        assertEquals(1, client.startedSyncCalls.get())

        // After 5s (< 8s adaptive delay), second poll must NOT have fired yet
        scope.advanceTimeBy(5_000L)
        scope.runCurrent()
        assertEquals(1, client.startedSyncCalls.get())

        // After 3.1s more (total 8.1s >= 8s), second poll fires
        scope.advanceTimeBy(3_100L)
        scope.runCurrent()
        assertEquals(2, client.startedSyncCalls.get())

        state.stopPolling()
    }

    @Test
    fun optimisticUiUpdatesPauseStartCategoryTagsAndDeleteImmediately() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = TestScope(dispatcher)
        val srv = ServerConfig.create(id = "srv-1", name = "NAS", url = "http://10.0.0.1:8080", isDefault = true)
        val t1 = makeTorrent(srv.id, 1, state = TorrentUnifiedState.DOWNLOADING, category = "OldCat", tags = listOf("tA"))
        val t2 = makeTorrent(srv.id, 2, state = TorrentUnifiedState.UPLOADING, category = "Movies", tags = listOf("tB"))

        val serverTorrents = mutableListOf(t1, t2)
        var syncGate: CompletableDeferred<Unit>? = null
        val client = ControlledSyncClient(srv.id)
        client.nextResultProvider = { _, idx ->
            if (idx > 1) {
                syncGate?.await()
            }
            SyncDeltaResult(
                fullUpdate = idx == 1,
                rid = idx,
                version = "v5.2.0",
                torrents = serverTorrents.toList(),
                removedHashes = emptyList(),
                categories = emptyList(),
                categoriesRemoved = emptyList(),
                tags = emptyList(),
                tagsRemoved = emptyList(),
                transferState = ServerTransferState(),
                torrentsChanged = true
            )
        }
        val storage = InMemoryKeyValueStorage()
        val creds = InMemoryCredentialStore()
        PersistenceService.saveServers(listOf(srv), storage, creds)

        val state = AppState(
            storage = storage,
            credentialStore = creds,
            clientFactory = object : TorrentClientFactory {
                override fun create(server: ServerConfig, networkPathProvider: NetworkPathProviding) = client
            },
            networkPathProvider = FakeNetworkPathProvider(),
            scope = scope,
            ioDispatcher = dispatcher,
            reannounceBeforeDeleteDelayMs = 0L
        )

        state.refreshServer(srv, reset = false)
        scope.runCurrent()
        assertEquals(2, state.torrentsByServer[srv.id]?.size)

        // Optimistic pause updates UI BEFORE follow-up sync completes
        syncGate = CompletableDeferred()
        val pauseJob = scope.launch { state.pauseTorrents(listOf(t1)) }
        scope.runCurrent()
        val pausedT1 = state.findTorrentById(t1.id)!!
        assertEquals(TorrentUnifiedState.PAUSED_DL, pausedT1.state)
        assertEquals(0L, pausedT1.dlSpeed)
        serverTorrents[0] = pausedT1
        syncGate!!.complete(Unit)
        scope.runCurrent()
        pauseJob.join()

        // Optimistic resume updates UI BEFORE follow-up sync completes
        syncGate = CompletableDeferred()
        val startJob = scope.launch { state.startTorrents(listOf(pausedT1)) }
        scope.runCurrent()
        val resumedT1 = state.findTorrentById(t1.id)!!
        assertEquals(TorrentUnifiedState.DOWNLOADING, resumedT1.state)
        serverTorrents[0] = resumedT1
        syncGate!!.complete(Unit)
        scope.runCurrent()
        startJob.join()

        // Optimistic category & tags update UI BEFORE follow-up sync completes
        syncGate = CompletableDeferred()
        val catJob = scope.launch { state.setCategory(listOf(resumedT1), "Anime") }
        scope.runCurrent()
        assertEquals("Anime", state.findTorrentById(t1.id)?.category)
        serverTorrents[0] = state.findTorrentById(t1.id)!!
        syncGate!!.complete(Unit)
        scope.runCurrent()
        catJob.join()

        syncGate = CompletableDeferred()
        val addTagJob = scope.launch { state.addTags(listOf(serverTorrents[0]), listOf("HDR", "4K")) }
        scope.runCurrent()
        assertEquals(listOf("tA", "HDR", "4K"), state.findTorrentById(t1.id)?.tags)
        serverTorrents[0] = state.findTorrentById(t1.id)!!
        syncGate!!.complete(Unit)
        scope.runCurrent()
        addTagJob.join()

        syncGate = CompletableDeferred()
        val rmTagJob = scope.launch { state.removeTags(listOf(serverTorrents[0]), listOf("tA")) }
        scope.runCurrent()
        val updatedT1 = state.findTorrentById(t1.id)!!
        assertEquals("Anime", updatedT1.category)
        assertEquals(listOf("HDR", "4K"), updatedT1.tags)
        serverTorrents[0] = updatedT1
        syncGate!!.complete(Unit)
        scope.runCurrent()
        rmTagJob.join()

        // Optimistic delete removes item IMMEDIATELY before follow-up sync finishes
        syncGate = CompletableDeferred()
        val delJob = scope.launch { state.deleteTorrentsSafely(listOf(updatedT1), deleteFiles = false, deleteCrossSeed = false) }
        scope.runCurrent()
        assertNull(state.findTorrentById(t1.id))
        assertEquals(1, state.torrentsByServer[srv.id]?.size)
        serverTorrents.removeAt(0)
        syncGate!!.complete(Unit)
        scope.runCurrent()
        delJob.join()
        assertNull(state.findTorrentById(t1.id))
        assertEquals(1, state.torrentsByServer[srv.id]?.size)
    }

    @Test
    fun snapshotCacheRoundtripSanitizesSecretsRecoversCorruptFileAndEnablesColdStartSwr() = runTest {
        val tempDir = File(System.getProperty("java.io.tmpdir"), "torrdeck-snap-test-${UUID.randomUUID()}")
        try {
            val srv = ServerConfig.create(
                id = "srv-swr-1",
                name = "PrivateNAS",
                url = "https://secret-host.example.com:8443",
                username = "admin",
                password = "UltraSecretPassword123!",
                type = ServerType.QBITTORRENT,
                isDefault = true
            )
            val cachedTorrents = (1..200).map { idx ->
                makeTorrent(
                    serverId = srv.id,
                    index = idx,
                    errorString = if (idx == 1) "Failed at https://pt.site.org/ann?passkey=SECRET_ERR_KEY_999" else "",
                    hasTrackerError = idx == 1
                )
            }
            val savedBytes = TorrentSnapshotCache.saveSnapshot(
                cacheDir = tempDir,
                snapshot = TorrentSnapshotCache.ServerSnapshot(
                    serverId = srv.id,
                    serverType = srv.type,
                    savedAtEpochMs = 1_760_000_000_000L,
                    version = "v5.2.0",
                    transferState = ServerTransferState(dlInfoSpeed = 12_345L, upInfoSpeed = 6_789L),
                    categories = listOf(TorrentCategory("Movies", "/dl/movies")),
                    tags = listOf("pt", "4k"),
                    torrents = cachedTorrents
                )
            )
            assertTrue("Snapshot bytes should be > 0", savedBytes > 0L)

            // Verify raw cache file on disk NEVER contains secrets, passkeys, URLs, or magnet URIs
            val rawDiskBytes = TorrentSnapshotCache.snapshotFile(tempDir, srv.id).readBytes()
            val rawDiskText = String(rawDiskBytes, Charsets.ISO_8859_1)
            assertFalse(rawDiskText.contains("UltraSecretPassword123"))
            assertFalse(rawDiskText.contains("secret-host.example.com"))
            assertFalse(rawDiskText.contains("SUPER_SECRET_PASSKEY"))
            assertFalse(rawDiskText.contains("SECRET_ERR_KEY_999"))
            assertFalse(rawDiskText.contains("magnet:?xt="))
            assertTrue("Tracker domain must be preserved", rawDiskText.contains("tracker1.example.org"))

            // Verify roundtrip
            val loaded = TorrentSnapshotCache.loadSnapshot(tempDir, srv.id)
            assertNotNull(loaded)
            assertEquals(200, loaded!!.torrents.size)
            assertEquals("", loaded.torrents.first().tracker)
            assertEquals("", loaded.torrents.first().magnetUri)
            assertEquals("tracker1.example.org", loaded.torrents.first().trackerDomain)
            assertTrue(loaded.torrents.first().hasTrackerError)
            assertFalse(loaded.torrents.first().errorString.contains("SECRET_ERR_KEY_999"))

            // Verify cold-start SWR populates torrentsByServer BEFORE network finishes, then replaces atomically
            val dispatcher = StandardTestDispatcher(testScheduler)
            val scope = TestScope(dispatcher)
            val storage = InMemoryKeyValueStorage()
            val creds = InMemoryCredentialStore()
            PersistenceService.saveServers(listOf(srv), storage, creds)
            val liveList = listOf(makeTorrent(srv.id, 999, name = "Fresh.Live.Torrent.mkv"))
            val client = ControlledSyncClient(srv.id)
            client.nextResultProvider = { _, _ ->
                SyncDeltaResult(
                    fullUpdate = true,
                    rid = 1,
                    version = "v5.2.0",
                    torrents = liveList,
                    removedHashes = emptyList(),
                    categories = emptyList(),
                    categoriesRemoved = emptyList(),
                    tags = emptyList(),
                    tagsRemoved = emptyList(),
                    transferState = ServerTransferState(dlInfoSpeed = 99_999L),
                    torrentsChanged = true
                )
            }

            val coldState = AppState(
                storage = storage,
                credentialStore = creds,
                clientFactory = object : TorrentClientFactory {
                    override fun create(server: ServerConfig, networkPathProvider: NetworkPathProviding) = client
                },
                networkPathProvider = FakeNetworkPathProvider(),
                scope = scope,
                ioDispatcher = dispatcher,
                snapshotCacheDir = tempDir
            )
            scope.runCurrent()
            assertEquals("Cold start SWR must populate cached torrents immediately", 200, coldState.torrentsByServer[srv.id]?.size)
            assertTrue(coldState.isShowingCachedSnapshot(srv.id))
            assertEquals(200, coldState.filteredTorrents.size)
            // P1 #1 regression: sanitized SWR snapshots (tracker="" + real trackerDomain) must NOT false-positive as 200 red torrents!
            assertEquals("Cold start SWR must report exact suspected red count (1, not 200)", 1, coldState.suspectedRedTorrentCount)
            val swrList = coldState.torrentsByServer[srv.id]!!
            val swrOnlyIssues = TorrentEngine.filter(
                torrents = swrList,
                searchText = "",
                statusTab = StatusTabKey.ALL,
                filterState = TorrentFilterState(onlyTrackerIssues = true)
            )
            assertEquals("onlyTrackerIssues on SWR snapshot must match only the 1 real red torrent", 1, swrOnlyIssues.size)
            val swrFacets = TorrentEngine.computeFilterFacets(swrList, TorrentFilterState(), crossCalculation = false)
            assertEquals("computeFilterFacets issueMatchCount on SWR snapshot must be 1", 1, swrFacets.issueMatchCount)

            // Network sync completes -> atomically replaces stale cache
            coldState.refreshServer(srv, reset = false)
            scope.runCurrent()
            assertFalse(coldState.isShowingCachedSnapshot(srv.id))
            assertSame(liveList, coldState.torrentsByServer[srv.id])
            assertEquals(1, coldState.filteredTorrents.size)
            assertEquals("Fresh.Live.Torrent.mkv", coldState.filteredTorrents.single().name)

            // Verify corrupt cache file is silently ignored and deleted
            val file = TorrentSnapshotCache.snapshotFile(tempDir, srv.id)
            file.writeBytes(byteArrayOf(0x01, 0x02, 0x03, 0x04, 0x05))
            assertNull(TorrentSnapshotCache.loadSnapshot(tempDir, srv.id))
            assertFalse("Corrupt snapshot file must be deleted", file.exists())
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun offMainThreadFilterSortDebounceAndWidgetThrottleWorkOnDispatchersDefault() = runBlocking {
        val srv = ServerConfig.create(id = "srv-bg", name = "BigNAS", url = "http://10.0.0.1:8080", isDefault = true)
        val storage = InMemoryKeyValueStorage()
        val creds = InMemoryCredentialStore()
        PersistenceService.saveServers(listOf(srv), storage, creds)

        val nowRef = AtomicReference(Instant.ofEpochSecond(1_760_000_000L))
        val widgetCallbacks = AtomicInteger(0)
        val widgetLatch1 = CountDownLatch(1)
        val widgetLatch2 = CountDownLatch(1)
        val widgetThreadName = AtomicReference<String?>(null)

        val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val state = AppState(
            storage = storage,
            credentialStore = creds,
            clientFactory = object : TorrentClientFactory {
                override fun create(server: ServerConfig, networkPathProvider: NetworkPathProviding) =
                    ControlledSyncClient(srv.id)
            },
            networkPathProvider = FakeNetworkPathProvider(),
            onWidgetSnapshotUpdated = {
                widgetThreadName.set(Thread.currentThread().name)
                val c = widgetCallbacks.incrementAndGet()
                if (c == 1) widgetLatch1.countDown()
                if (c == 2) widgetLatch2.countDown()
            },
            scope = appScope,
            ioDispatcher = Dispatchers.IO,
            clock = { nowRef.get() },
            computeDispatcher = Dispatchers.Default,
            searchDebounceMs = 100L,
            snapshotCacheDir = null
        )

        try {
            // Initial widget snapshot fires asynchronously on Dispatchers.Default
            assertTrue(widgetLatch1.await(2, TimeUnit.SECONDS))
            assertEquals(1, widgetCallbacks.get())
            assertTrue(
                "Widget snapshot should build on Dispatchers.Default worker thread, got ${widgetThreadName.get()}",
                widgetThreadName.get()?.contains("DefaultDispatcher") == true
            )

            // Calling syncWidgetSnapshot within 15s MUST be throttled (no build!)
            nowRef.set(nowRef.get().plusSeconds(5))
            state.syncWidgetSnapshot(forceReload = false)
            delay(80L)
            assertEquals("Calls within 15s must be throttled", 1, widgetCallbacks.get())

            // After >=15s, syncWidgetSnapshot fires again
            nowRef.set(nowRef.get().plusSeconds(11))
            state.syncWidgetSnapshot(forceReload = false)
            assertTrue(widgetLatch2.await(2, TimeUnit.SECONDS))
            assertEquals(2, widgetCallbacks.get())

            // Populate 3,000 torrents and test debounced background search + O(1) lookup
            val bigList = (1..3_000).map { i ->
                makeTorrent(
                    serverId = srv.id,
                    index = i,
                    state = when (i % 4) {
                        0 -> TorrentUnifiedState.DOWNLOADING
                        1 -> TorrentUnifiedState.UPLOADING
                        2 -> TorrentUnifiedState.PAUSED_UP
                        else -> TorrentUnifiedState.ERROR
                    }
                )
            }
            state.torrentsByServer = mapOf(srv.id to bigList)

            // Wait for background filter+sort of 3,000 items
            var waited = 0
            while (state.filteredTorrents.size != 3_000 && waited < 100) {
                delay(20L)
                waited += 1
            }
            assertEquals(3_000, state.filteredTorrents.size)
            assertEquals(3_000, state.totalTorrentCount)
            assertEquals(750, state.statusTabCounts[StatusTabKey.ERRORED])
            assertEquals(bigList[1999], state.findTorrentById(bigList[1999].id))

            // Rapid search keystrokes coalesce via 100ms debounce
            state.searchText = "S01E1"
            state.searchText = "S01E15"
            state.searchText = "S01E1500"
            // Wait past 100ms debounce + compute
            waited = 0
            while (state.filteredTorrents.size != 1 && waited < 100) {
                delay(20L)
                waited += 1
            }
            assertEquals(1, state.filteredTorrents.size)
            assertEquals("Release.S01E1500.2160p.mkv", state.filteredTorrents.single().name)
        } finally {
            state.dispose()
        }
    }

    @Test
    fun largeLibrary3000TorrentsEngineFilterSortFacetsAndWidgetTop3ParityAndSpeed() {
        val srvId = "srv-perf"
        val srv = ServerConfig.create(id = srvId, name = "BigNAS", url = "http://10.0.0.1:8080", isDefault = true)
        val pool = (1..3_000).map { i ->
            makeTorrent(
                serverId = srvId,
                index = i,
                state = when (i % 5) {
                    0 -> TorrentUnifiedState.DOWNLOADING
                    1 -> TorrentUnifiedState.UPLOADING
                    2 -> TorrentUnifiedState.PAUSED_UP
                    3 -> TorrentUnifiedState.STALLED_UP
                    else -> TorrentUnifiedState.ERROR
                },
                dlSpeed = if (i % 5 == 0) i.toLong() * 1000L else 0L,
                upSpeed = if (i % 5 == 1) i.toLong() * 500L else 0L
            )
        }

        // 1. Verify computeFilterFacets matches legacy facetPool() exactly for both crossCalculation=true and false
        val filterState = TorrentFilterState(
            selectedCategories = setOf("Movies"),
            selectedTags = setOf("pt")
        )
        for (cross in listOf(false, true)) {
            val fastFacets = TorrentEngine.computeFilterFacets(
                torrents = pool,
                filterState = filterState,
                crossCalculation = cross
            )
            val expectedStates = TorrentEngine.facetPool(pool, FacetKind.STATUS, filterState, cross)
                .groupBy { it.state }.mapValues { it.value.size }
            val actualStates = fastFacets.stateFacets.associate { TorrentUnifiedState.fromRaw(it.key) to it.count }
            assertEquals("State facet parity (cross=$cross)", expectedStates, actualStates)

            val expectedTrackers = TorrentEngine.facetPool(pool, FacetKind.TRACKER, filterState, cross)
                .groupBy { it.trackerDomain }.mapValues { it.value.size }
            val actualTrackers = fastFacets.trackerFacets.associate { it.key to it.count }
            assertEquals("Tracker facet parity (cross=$cross)", expectedTrackers, actualTrackers)

            val expectedCategories = TorrentEngine.facetPool(pool, FacetKind.CATEGORY, filterState, cross)
                .groupBy { it.category.ifEmpty { "未分类" } }.mapValues { it.value.size }
            val actualCategories = fastFacets.categoryFacets.associate { it.key to it.count }
            assertEquals("Category facet parity (cross=$cross)", expectedCategories, actualCategories)
        }

        // 2. Verify WidgetSnapshotBuilder O(N) top-3 selection picks exact top 3 fastest active torrents
        val widgetSnap = WidgetSnapshotBuilder.buildSnapshot(
            servers = listOf(srv),
            torrentsByServer = mapOf(srvId to pool),
            transferStateByServer = mapOf(srvId to ServerTransferState(dlInfoSpeed = 10_000_000L)),
            connectionStates = mapOf(srvId to ServerConnectionState.Connected("v5.2.0")),
            accentHex = "#0A84FF"
        )
        assertEquals(3, widgetSnap.topActiveTorrents.size)
        // Highest speeds are index 3000 (3,000,000), 2995 (2,995,000), 2990 (2,990,000)
        assertEquals(
            listOf("Release.S01E3000.2160p.mkv", "Release.S01E2995.2160p.mkv", "Release.S01E2990.2160p.mkv"),
            widgetSnap.topActiveTorrents.map { it.name }
        )

        // 3. Verify filter + natural name sort across 3,000 torrents finishes cleanly
        val filtered = TorrentEngine.filter(
            torrents = pool,
            searchText = "tracker3.example.org",
            statusTab = StatusTabKey.ALL,
            filterState = TorrentFilterState()
        )
        assertEquals(300, filtered.size)

        val sortedByName = TorrentEngine.sort(pool, TorrentSortField.NAME, descending = false)
        assertEquals("Release.S01E1.2160p.mkv", sortedByName.first().name)
        assertEquals("Release.S01E2.2160p.mkv", sortedByName[1].name)
        assertEquals("Release.S01E10.2160p.mkv", sortedByName[9].name)
        assertEquals("Release.S01E3000.2160p.mkv", sortedByName.last().name)
    }

    @Test
    fun snapshotCacheThrottleIs60SecondsSkipsNoChangeAndFlushesDirtyOnStopPolling() = runTest {
        assertEquals(60_000L, AppState.SNAPSHOT_SAVE_THROTTLE_MS)
        val tempDir = File(System.getProperty("java.io.tmpdir"), "torrdeck-throttle-test-${UUID.randomUUID()}")
        try {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val scope = TestScope(dispatcher)
            val srv = ServerConfig.create(id = "srv-throttle", name = "NAS", url = "http://10.0.0.1:8080", isDefault = true)
            val nowRef = AtomicReference(Instant.ofEpochSecond(1_760_000_000L))
            val t1 = makeTorrent(srv.id, 1, name = "Initial.mkv")
            val t2 = makeTorrent(srv.id, 2, name = "Updated15s.mkv")
            val t3 = makeTorrent(srv.id, 3, name = "Updated65s.mkv")

            val client = ControlledSyncClient(srv.id)
            var nextTorrents = listOf(t1)
            var nextChanged = true
            var nextFull = true
            client.nextResultProvider = { _, idx ->
                SyncDeltaResult(
                    fullUpdate = nextFull,
                    rid = idx,
                    version = "v5.2.0",
                    torrents = nextTorrents,
                    removedHashes = emptyList(),
                    categories = emptyList(),
                    categoriesRemoved = emptyList(),
                    tags = emptyList(),
                    tagsRemoved = emptyList(),
                    transferState = ServerTransferState(),
                    torrentsChanged = nextChanged
                )
            }
            val storage = InMemoryKeyValueStorage()
            val creds = InMemoryCredentialStore()
            PersistenceService.saveServers(listOf(srv), storage, creds)

            val state = AppState(
                storage = storage,
                credentialStore = creds,
                clientFactory = object : TorrentClientFactory {
                    override fun create(server: ServerConfig, networkPathProvider: NetworkPathProviding) = client
                },
                networkPathProvider = FakeNetworkPathProvider(),
                scope = scope,
                ioDispatcher = dispatcher,
                clock = { nowRef.get() },
                snapshotCacheDir = tempDir
            )

            // 1. First sync (full) saves snapshot immediately
            state.refreshServer(srv, reset = false)
            scope.runCurrent()
            val firstLoaded = TorrentSnapshotCache.loadSnapshot(tempDir, srv.id)
            assertNotNull(firstLoaded)
            assertEquals(listOf("Initial.mkv"), firstLoaded!!.torrents.map { it.name })
            assertEquals(nowRef.get().toEpochMilli(), firstLoaded.savedAtEpochMs)

            // 2. +15s incremental change (< 60s throttle) must NOT rewrite disk yet (marks dirty)
            nowRef.set(nowRef.get().plusSeconds(15))
            nextFull = false
            nextChanged = true
            nextTorrents = listOf(t1, t2)
            state.refreshServer(srv, reset = false)
            scope.runCurrent()
            val after15s = TorrentSnapshotCache.loadSnapshot(tempDir, srv.id)!!
            assertEquals("Snapshot must be throttled within 60s window", 1, after15s.torrents.size)

            // 3. stopPolling() flushes dirty snapshot immediately to disk
            state.stopPolling()
            scope.runCurrent()
            val afterStop = TorrentSnapshotCache.loadSnapshot(tempDir, srv.id)!!
            assertEquals("stopPolling must flush dirty snapshot immediately", 2, afterStop.torrents.size)
            assertEquals(nowRef.get().toEpochMilli(), afterStop.savedAtEpochMs)

            // 4. +65s with torrentsChanged=false must NOT trigger disk write
            val savedTsBeforeNoChange = afterStop.savedAtEpochMs
            nowRef.set(nowRef.get().plusSeconds(65))
            nextFull = false
            nextChanged = false
            state.refreshServer(srv, reset = false)
            scope.runCurrent()
            val afterNoChange = TorrentSnapshotCache.loadSnapshot(tempDir, srv.id)!!
            assertEquals(
                "torrentsChanged=false must not rewrite snapshot even after 60s",
                savedTsBeforeNoChange,
                afterNoChange.savedAtEpochMs
            )

            // 5. +65s with torrentsChanged=true DOES write snapshot after 60s throttle expires
            nextChanged = true
            nextTorrents = listOf(t1, t2, t3)
            state.refreshServer(srv, reset = false)
            scope.runCurrent()
            val after65sChanged = TorrentSnapshotCache.loadSnapshot(tempDir, srv.id)!!
            assertEquals(3, after65sChanged.torrents.size)
            assertEquals(nowRef.get().toEpochMilli(), after65sChanged.savedAtEpochMs)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun optimisticUiResistsPreMutationPollToctouAndReconcilesOnZeroChangeSkip() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = TestScope(dispatcher)
        val srv = ServerConfig.create(id = "srv-race", name = "NAS", url = "http://10.0.0.1:8080", isDefault = true)
        val t1 = makeTorrent(srv.id, 1, state = TorrentUnifiedState.DOWNLOADING)
        val t2 = makeTorrent(srv.id, 2, state = TorrentUnifiedState.UPLOADING)

        val prePollGate = CompletableDeferred<Unit>()
        val postMutGate = CompletableDeferred<Unit>()
        val client = ControlledSyncClient(srv.id)
        val authoritativeOnNoOp = listOf(t1, t2)
        val pausedServerList = listOf(
            t1.copy(
                state = TorrentUnifiedState.PAUSED_DL,
                rawState = "pausedDL",
                dlSpeed = 0L,
                lastActivity = t1.lastActivity + 10L
            ),
            t2
        )

        client.nextResultProvider = { _, idx ->
            when (idx) {
                1 -> SyncDeltaResult(
                    fullUpdate = true, rid = 1, version = "v5.2.0",
                    torrents = listOf(t1, t2), removedHashes = emptyList(),
                    categories = emptyList(), categoriesRemoved = emptyList(),
                    tags = emptyList(), tagsRemoved = emptyList(),
                    transferState = ServerTransferState(), torrentsChanged = true
                )
                2 -> {
                    // Pre-mutation poll hangs until AFTER mutation + post-mutation sync
                    prePollGate.await()
                    SyncDeltaResult(
                        fullUpdate = false, rid = 2, version = "v5.2.0",
                        torrents = listOf(t1.copy(dlSpeed = 999_999L), t2), removedHashes = emptyList(),
                        categories = emptyList(), categoriesRemoved = emptyList(),
                        tags = emptyList(), tagsRemoved = emptyList(),
                        transferState = ServerTransferState(), torrentsChanged = true
                    )
                }
                3 -> {
                    // Post-mutation sync returns server-authoritative PAUSED_DL
                    postMutGate.await()
                    SyncDeltaResult(
                        fullUpdate = false, rid = 3, version = "v5.2.0",
                        torrents = pausedServerList, removedHashes = emptyList(),
                        categories = emptyList(), categoriesRemoved = emptyList(),
                        tags = emptyList(), tagsRemoved = emptyList(),
                        transferState = ServerTransferState(), torrentsChanged = true
                    )
                }
                4 -> {
                    // Server ignores resume mutation and returns torrentsChanged=false with PAUSED_DL still authoritative
                    SyncDeltaResult(
                        fullUpdate = false, rid = 4, version = "v5.2.0",
                        torrents = pausedServerList, removedHashes = emptyList(),
                        categories = emptyList(), categoriesRemoved = emptyList(),
                        tags = emptyList(), tagsRemoved = emptyList(),
                        transferState = ServerTransferState(), torrentsChanged = false
                    )
                }
                else -> SyncDeltaResult(
                    fullUpdate = false, rid = idx, version = "v5.2.0",
                    torrents = authoritativeOnNoOp, removedHashes = emptyList(),
                    categories = emptyList(), categoriesRemoved = emptyList(),
                    tags = emptyList(), tagsRemoved = emptyList(),
                    transferState = ServerTransferState(), torrentsChanged = false
                )
            }
        }
        val storage = InMemoryKeyValueStorage()
        val creds = InMemoryCredentialStore()
        PersistenceService.saveServers(listOf(srv), storage, creds)

        val state = AppState(
            storage = storage,
            credentialStore = creds,
            clientFactory = object : TorrentClientFactory {
                override fun create(server: ServerConfig, networkPathProvider: NetworkPathProviding) = client
            },
            networkPathProvider = FakeNetworkPathProvider(),
            scope = scope,
            ioDispatcher = dispatcher
        )

        // 1. Initial sync
        state.refreshServer(srv, reset = false)
        scope.runCurrent()
        assertEquals(TorrentUnifiedState.DOWNLOADING, state.findTorrentById(t1.id)?.state)

        // 2. Start pre-mutation poll (call #2)
        val stalePollJob = scope.launch { state.refreshServer(srv, reset = false) }
        scope.runCurrent()

        // 3. User pauses t1 while call #2 is in-flight -> invalidates singleflight & applies optimistic patch
        val mutJob = scope.launch { state.pauseTorrents(listOf(t1)) }
        scope.runCurrent()
        assertEquals("Mutation must invalidate in-flight singleflight sync", 1, client.invalidateInFlightCalls.get())
        assertEquals(TorrentUnifiedState.PAUSED_DL, state.findTorrentById(t1.id)?.state)

        // Release stale pre-mutation poll #2 FIRST: must NOT overwrite optimistic PAUSED_DL with DOWNLOADING!
        prePollGate.complete(Unit)
        scope.runCurrent()
        stalePollJob.join()
        assertEquals(
            "Stale pre-mutation poll must NOT overwrite optimistic state",
            TorrentUnifiedState.PAUSED_DL,
            state.findTorrentById(t1.id)?.state
        )

        // Release post-mutation sync #3
        postMutGate.complete(Unit)
        scope.runCurrent()
        mutJob.join()
        assertSame(pausedServerList, state.torrentsByServer[srv.id])

        // 4. Permanent divergence regression: user tries to resume t1, optimistic patch sets DOWNLOADING,
        //    but server ignores it and returns torrentsChanged=false with pausedServerList -> MUST reconcile back!
        state.startTorrents(listOf(pausedServerList[0]))
        scope.runCurrent()
        assertSame("Optimistic dirty state must reconcile even when torrentsChanged=false", pausedServerList, state.torrentsByServer[srv.id])
        assertEquals(TorrentUnifiedState.PAUSED_DL, state.findTorrentById(t1.id)?.state)

        // 5. After reconciliation cleared optimisticDirtyServers, subsequent torrentsChanged=false takes 0-change skip!
        state.refreshServer(srv, reset = false)
        scope.runCurrent()
        assertSame(
            "Normal unchanged poll after reconciliation must still take 0-change skip",
            pausedServerList,
            state.torrentsByServer[srv.id]
        )
    }

    @Test
    fun optimisticPatchRebasesWhenConcurrentRefreshLandsDuringCompute() = runTest {
        val mainDispatcher = StandardTestDispatcher(testScheduler)
        val computeQueue = ArrayDeque<Runnable>()
        val manualComputeDispatcher = object : kotlinx.coroutines.CoroutineDispatcher() {
            override fun dispatch(context: kotlin.coroutines.CoroutineContext, block: Runnable) {
                computeQueue.addLast(block)
            }
        }
        fun drainCompute() {
            while (computeQueue.isNotEmpty()) {
                computeQueue.removeFirst().run()
            }
        }
        val scope = TestScope(mainDispatcher)
        val srv = ServerConfig.create(id = "srv-toctou", name = "NAS", url = "http://10.0.0.1:8080", isDefault = true)
        val t1 = makeTorrent(srv.id, 1, state = TorrentUnifiedState.DOWNLOADING, category = "Old")
        val t2 = makeTorrent(srv.id, 2, state = TorrentUnifiedState.UPLOADING, category = "Keep")
        val t3NewFromRefresh = makeTorrent(srv.id, 3, state = TorrentUnifiedState.UPLOADING, name = "NewlyAddedByRefresh.mkv")

        val postMutGate = CompletableDeferred<Unit>()
        val client = ControlledSyncClient(srv.id)
        client.nextResultProvider = { _, idx ->
            when (idx) {
                1 -> SyncDeltaResult(
                    fullUpdate = true, rid = 1, version = "v5.2.0",
                    torrents = listOf(t1, t2), removedHashes = emptyList(),
                    categories = emptyList(), categoriesRemoved = emptyList(),
                    tags = emptyList(), tagsRemoved = emptyList(),
                    transferState = ServerTransferState(), torrentsChanged = true
                )
                else -> {
                    postMutGate.await()
                    SyncDeltaResult(
                        fullUpdate = false, rid = idx, version = "v5.2.0",
                        torrents = listOf(t1.copy(category = "Anime"), t2, t3NewFromRefresh),
                        removedHashes = emptyList(), categories = emptyList(), categoriesRemoved = emptyList(),
                        tags = emptyList(), tagsRemoved = emptyList(),
                        transferState = ServerTransferState(), torrentsChanged = true
                    )
                }
            }
        }
        val storage = InMemoryKeyValueStorage()
        val creds = InMemoryCredentialStore()
        PersistenceService.saveServers(listOf(srv), storage, creds)

        val state = AppState(
            storage = storage,
            credentialStore = creds,
            clientFactory = object : TorrentClientFactory {
                override fun create(server: ServerConfig, networkPathProvider: NetworkPathProviding) = client
            },
            networkPathProvider = FakeNetworkPathProvider(),
            scope = scope,
            ioDispatcher = mainDispatcher,
            computeDispatcher = manualComputeDispatcher
        )

        val initJob = scope.launch { state.refreshServer(srv, reset = false) }
        mainDispatcher.scheduler.runCurrent()
        drainCompute()
        mainDispatcher.scheduler.runCurrent()
        initJob.join()
        assertEquals(2, state.torrentsByServer[srv.id]?.size)

        // Start setCategory -> captures [t1, t2] and suspends on manualComputeDispatcher
        val mutJob = scope.launch { state.setCategory(listOf(t1), "Anime") }
        mainDispatcher.scheduler.runCurrent()
        assertTrue("Optimistic patch should be suspended on computeDispatcher", computeQueue.isNotEmpty())

        // Simulate a newer list landing in torrentsByServer while optimisticPatch is suspended on computeDispatcher!
        state.torrentsByServer = mapOf(srv.id to listOf(t1, t2, t3NewFromRefresh))

        // Pass 1 finishes with stale base [t1, t2] -> TOCTOU guard rejects stale install & schedules re-based pass 2!
        drainCompute()
        mainDispatcher.scheduler.runCurrent()
        assertTrue("TOCTOU guard must retry optimistic patch against newer list", computeQueue.isNotEmpty())

        // Pass 2 finishes against [t1, t2, t3NewFromRefresh] -> preserves t3 and applies Anime category to t1!
        drainCompute()
        mainDispatcher.scheduler.runCurrent()
        assertNotNull("Newly arrived t3 must NOT be clobbered by stale-base optimistic patch", state.findTorrentById(t3NewFromRefresh.id))
        assertEquals("Anime", state.findTorrentById(t1.id)?.category)

        postMutGate.complete(Unit)
        mainDispatcher.scheduler.runCurrent()
        drainCompute()
        mainDispatcher.scheduler.runCurrent()
        mutJob.join()
    }

    @Test
    fun swrCacheInvalidatesOnServerEditRejectsTypeMismatchPreservesTmpAndPreventsDeleteResurrection() = runTest {
        val tempDir = File(System.getProperty("java.io.tmpdir"), "torrdeck-cache-inv-${UUID.randomUUID()}")
        try {
            val dispatcher = StandardTestDispatcher(testScheduler)
            val scope = TestScope(dispatcher)
            val srv = ServerConfig.create(
                id = "srv-inv-1",
                name = "PrimaryQB",
                url = "http://10.0.0.1:8080",
                type = ServerType.QBITTORRENT,
                isDefault = true
            )
            val tRed = makeTorrent(srv.id, 1, errorString = "Unregistered torrent")
            val tOk = makeTorrent(srv.id, 2)

            // 1. Prune preserves active .tmp files while cleaning stale .bin and old orphan .tmp >= 5 min
            tempDir.mkdirs()
            val activeTmp = File(tempDir, "srv-inv-1.1.12345.tmp").apply { writeText("writing") }
            val oldOrphanTmp = File(tempDir, "srv-old.1.99999.tmp").apply {
                writeText("orphan")
                setLastModified(System.currentTimeMillis() - 10 * 60 * 1000L)
            }
            val staleBin = File(tempDir, "deleted-srv.bin").apply { writeText("old") }
            TorrentSnapshotCache.pruneSnapshots(tempDir, setOf(srv.id))
            assertTrue("Active .tmp must NOT be deleted by pruneSnapshots", activeTmp.exists())
            assertFalse("Orphan .tmp >= 5min should be pruned", oldOrphanTmp.exists())
            assertFalse("Invalid server .bin must be pruned", staleBin.exists())
            activeTmp.delete()

            // 2. Direct torrentsByServer setter updates suspectedRedCountByServer (P2 #6)
            val createdClients = mutableListOf<ControlledSyncClient>()
            val syncGate = CompletableDeferred<Unit>()
            var blockNextSync = false
            val storage = InMemoryKeyValueStorage()
            val creds = InMemoryCredentialStore()
            PersistenceService.saveServers(listOf(srv), storage, creds)

            val state = AppState(
                storage = storage,
                credentialStore = creds,
                clientFactory = object : TorrentClientFactory {
                    override fun create(server: ServerConfig, networkPathProvider: NetworkPathProviding): TorrentClientProtocol {
                        return ControlledSyncClient(server.id).also { cli ->
                            cli.nextResultProvider = { _, idx ->
                                if (blockNextSync) syncGate.await()
                                SyncDeltaResult(
                                    fullUpdate = true, rid = idx, version = "v5.2.0",
                                    torrents = listOf(tRed, tOk), removedHashes = emptyList(),
                                    categories = emptyList(), categoriesRemoved = emptyList(),
                                    tags = emptyList(), tagsRemoved = emptyList(),
                                    transferState = ServerTransferState(), torrentsChanged = true
                                )
                            }
                            createdClients.add(cli)
                        }
                    }
                },
                networkPathProvider = FakeNetworkPathProvider(),
                scope = scope,
                ioDispatcher = dispatcher,
                snapshotCacheDir = tempDir
            )
            state.torrentsByServer = mapOf(srv.id to listOf(tRed, tOk))
            assertEquals("Direct torrentsByServer set must update suspectedRedCountByServer", 1, state.suspectedRedTorrentCount)

            // Persist a QBITTORRENT snapshot on disk for srv-inv-1
            state.refreshServer(srv, reset = true)
            scope.runCurrent()
            assertTrue(TorrentSnapshotCache.snapshotFile(tempDir, srv.id).exists())

            // 3. saveServer changing URL & type invalidates .bin, clears stale torrents, and closes old client
            blockNextSync = true
            val firstClient = createdClients.last()
            val editedSrv = srv.copy(url = "http://10.0.0.99:9091", type = ServerType.TRANSMISSION)
            state.saveServer(editedSrv)
            scope.runCurrent()
            assertEquals("saveServer must close previous client", 1, firstClient.closeCalls.get())
            assertNull("saveServer URL/type change must clear stale torrentsByServer", state.torrentsByServer[srv.id])
            assertFalse("saveServer must delete stale snapshot .bin", TorrentSnapshotCache.snapshotFile(tempDir, srv.id).exists())

            // 4. loadCachedSnapshotsAsync rejects snapshot whose serverType mismatches persisted ServerConfig.type
            TorrentSnapshotCache.saveSnapshot(
                cacheDir = tempDir,
                snapshot = TorrentSnapshotCache.ServerSnapshot(
                    serverId = editedSrv.id,
                    serverType = ServerType.QBITTORRENT, // mismatches TRANSMISSION!
                    savedAtEpochMs = 1_760_000_000_000L,
                    version = "v5.2.0",
                    transferState = ServerTransferState(),
                    categories = emptyList(),
                    tags = emptyList(),
                    torrents = listOf(tOk)
                )
            )
            val mismatchedColdState = AppState(
                storage = storage,
                credentialStore = creds,
                clientFactory = object : TorrentClientFactory {
                    override fun create(server: ServerConfig, networkPathProvider: NetworkPathProviding) =
                        ControlledSyncClient(server.id)
                },
                networkPathProvider = FakeNetworkPathProvider(),
                scope = scope,
                ioDispatcher = dispatcher,
                snapshotCacheDir = tempDir
            )
            scope.runCurrent()
            assertNull(
                "Cold start must reject cached snapshot when snap.serverType != srv.type",
                mismatchedColdState.torrentsByServer[editedSrv.id]
            )
            assertFalse(
                "Mismatched serverType snapshot should be deleted",
                TorrentSnapshotCache.snapshotFile(tempDir, editedSrv.id).exists()
            )
            mismatchedColdState.dispose()

            // 5. deleteServer mid-sync prevents in-flight refreshServer from resurrecting torrents/connection/.bin
            val secondClient = createdClients.last()
            state.deleteServer(editedSrv)
            scope.runCurrent()
            assertEquals("deleteServer must close removed client", 1, secondClient.closeCalls.get())

            // Release the in-flight refreshServer that started before deleteServer!
            syncGate.complete(Unit)
            scope.runCurrent()
            assertNull("Deleted server torrents must NOT be resurrected by in-flight refresh", state.torrentsByServer[editedSrv.id])
            assertNull("Deleted server connectionState must NOT be resurrected", state.connectionStates[editedSrv.id])
            assertFalse("Deleted server .bin must NOT be resurrected on disk", TorrentSnapshotCache.snapshotFile(tempDir, editedSrv.id).exists())

            state.dispose()
        } finally {
            tempDir.deleteRecursively()
        }
    }
}

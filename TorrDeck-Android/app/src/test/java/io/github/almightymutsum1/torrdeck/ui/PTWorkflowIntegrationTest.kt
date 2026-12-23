package io.github.almightymutsum1.torrdeck.ui

import io.github.almightymutsum1.torrdeck.core.engine.AppLogger
import io.github.almightymutsum1.torrdeck.core.engine.HRGuardEngine
import io.github.almightymutsum1.torrdeck.core.engine.SavedViewEngine
import io.github.almightymutsum1.torrdeck.core.engine.TorrentEngine
import io.github.almightymutsum1.torrdeck.core.model.AddTorrentPreset
import io.github.almightymutsum1.torrdeck.core.model.HRFilterMode
import io.github.almightymutsum1.torrdeck.core.model.HRSatisfyMode
import io.github.almightymutsum1.torrdeck.core.model.NumericFilterCriteria
import io.github.almightymutsum1.torrdeck.core.model.QbLogEntry
import io.github.almightymutsum1.torrdeck.core.model.ServerConfig
import io.github.almightymutsum1.torrdeck.core.model.ServerEndpointRoute
import io.github.almightymutsum1.torrdeck.core.model.ServerPreferences
import io.github.almightymutsum1.torrdeck.core.model.ServerTransferState
import io.github.almightymutsum1.torrdeck.core.model.ServerType
import io.github.almightymutsum1.torrdeck.core.model.SiteHRRule
import io.github.almightymutsum1.torrdeck.core.model.SpeedLimitPreset
import io.github.almightymutsum1.torrdeck.core.model.StatusTabKey
import io.github.almightymutsum1.torrdeck.core.model.TorrentCategory
import io.github.almightymutsum1.torrdeck.core.model.TorrentFileEntry
import io.github.almightymutsum1.torrdeck.core.model.TorrentFilterState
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
import io.github.almightymutsum1.torrdeck.ui.viewmodel.AppState
import io.github.almightymutsum1.torrdeck.ui.viewmodel.AppTab
import io.github.almightymutsum1.torrdeck.ui.viewmodel.RootDestination
import io.github.almightymutsum1.torrdeck.ui.viewmodel.ToolsRoute
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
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
import java.io.IOException
import java.time.Instant

@OptIn(ExperimentalCoroutinesApi::class)
class PTWorkflowIntegrationTest {

    private class FakeNetworkPathProvider : NetworkPathProviding {
        override val isCellularOnly: Boolean = false
        override val pathGeneration: Long = 1L
    }

    private data class ShareLimitCall(
        val torrentHashes: List<String>,
        val ratioLimit: Double,
        val seedingTimeMinutes: Long
    )

    private class FakePTClient(
        private val server: ServerConfig
    ) : TorrentClientProtocol {
        var torrents: List<TorrentItem> = emptyList()
        var categories: List<TorrentCategory> = emptyList()
        var transferState: ServerTransferState = ServerTransferState()
        var preferences: ServerPreferences = ServerPreferences()
        var portConnectivityResult: Boolean = true
        var portConnectivityError: Exception? = null
        var speedLimitError: Exception? = null

        val globalSpeedLimitCalls = mutableListOf<Pair<Long, Long>>()
        val updatedPreferencesCalls = mutableListOf<ServerPreferences>()
        val shareLimitCalls = mutableListOf<ShareLimitCall>()
        var portTestCalls = 0
        var syncCalls = 0

        override suspend fun testConnection(): String = "v5.1.0"

        override suspend fun syncMaindata(reset: Boolean): SyncDeltaResult {
            syncCalls += 1
            return SyncDeltaResult(
                fullUpdate = true,
                rid = syncCalls,
                version = "v5.1.0",
                torrents = torrents,
                removedHashes = emptyList(),
                updatedTorrents = torrents.associateBy { it.hash },
                categories = categories,
                categoriesRemoved = emptyList(),
                tags = listOf("pt"),
                tagsRemoved = emptyList(),
                transferState = transferState,
                activeRoute = ServerEndpointRoute.REMOTE
            )
        }

        override suspend fun setGlobalSpeedLimits(downloadLimit: Long, uploadLimit: Long) {
            speedLimitError?.let { throw it }
            globalSpeedLimitCalls.add(downloadLimit to uploadLimit)
            transferState = transferState.copy(dlRateLimit = downloadLimit, upRateLimit = uploadLimit)
        }

        override suspend fun testPortConnectivity(): Boolean {
            portTestCalls += 1
            portConnectivityError?.let { throw it }
            return portConnectivityResult
        }

        override suspend fun setShareLimits(
            torrents: List<TorrentItem>,
            ratioLimit: Double,
            seedingTimeMinutes: Long
        ) {
            shareLimitCalls.add(
                ShareLimitCall(
                    torrentHashes = torrents.map { it.hash },
                    ratioLimit = ratioLimit,
                    seedingTimeMinutes = seedingTimeMinutes
                )
            )
        }

        override suspend fun fetchPreferences(): ServerPreferences = preferences

        override suspend fun updatePreferences(prefs: ServerPreferences) {
            updatedPreferencesCalls.add(prefs)
            preferences = prefs
        }

        override suspend fun addTorrents(request: AddTorrentRequest) {}
        override suspend fun startTorrents(torrents: List<TorrentItem>) {}
        override suspend fun pauseTorrents(torrents: List<TorrentItem>) {}
        override suspend fun recheckTorrents(torrents: List<TorrentItem>) {}
        override suspend fun reannounceTorrents(torrents: List<TorrentItem>) {}
        override suspend fun deleteTorrents(torrents: List<TorrentItem>, deleteFiles: Boolean) {}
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
        override suspend fun setAutoManagement(torrents: List<TorrentItem>, enabled: Boolean) {}
        override suspend fun setForceStart(torrents: List<TorrentItem>, enabled: Boolean) {}
        override suspend fun setSuperSeeding(torrents: List<TorrentItem>, enabled: Boolean) {}
        override suspend fun toggleSequentialDownload(torrents: List<TorrentItem>) {}
        override suspend fun toggleFirstLastPiecePrio(torrents: List<TorrentItem>) {}
        override suspend fun adjustQueue(torrents: List<TorrentItem>, action: QueueAction) {}
        override suspend fun fetchTrackers(torrent: TorrentItem): List<TorrentTracker> = emptyList()
        override suspend fun fetchTrackersBatch(
            torrents: List<TorrentItem>,
            maxConcurrency: Int,
            onProgress: ((completed: Int, total: Int) -> Unit)?
        ): Map<String, List<TorrentTracker>> = emptyMap()
        override suspend fun addTrackers(torrent: TorrentItem, urls: List<String>) {}
        override suspend fun editTracker(torrent: TorrentItem, origUrl: String, newUrl: String, trackerId: Int?) {}
        override suspend fun removeTrackers(torrent: TorrentItem, urls: List<String>, trackerIds: List<Int>) {}
        override suspend fun fetchPeers(torrent: TorrentItem): List<TorrentPeer> = emptyList()
        override suspend fun banPeer(ipPort: String) {}
        override suspend fun fetchFiles(torrent: TorrentItem): List<TorrentFileEntry> = emptyList()
        override suspend fun setFilesPriority(torrent: TorrentItem, fileIndices: List<Int>, priority: Int) {}
        override suspend fun exportTorrent(torrent: TorrentItem): ByteArray = ByteArray(0)
        override suspend fun toggleAltSpeedLimits() {
            transferState = transferState.copy(useAltSpeedLimits = !transferState.useAltSpeedLimits)
        }
        override suspend fun fetchServerLogs(lastKnownId: Int): List<QbLogEntry> = emptyList()
    }

    private class FakePTClientFactory : TorrentClientFactory {
        val clientsByServerId = mutableMapOf<String, FakePTClient>()
        override fun create(server: ServerConfig, networkPathProvider: NetworkPathProviding): TorrentClientProtocol {
            return clientsByServerId.getOrPut(server.id) { FakePTClient(server) }
        }
    }

    private val fixedNowEpoch = 1_750_000_000L

    private fun makeServer(
        id: String,
        name: String = "Server-$id",
        type: ServerType = ServerType.QBITTORRENT,
        isDefault: Boolean = false
    ) = ServerConfig(
        id = id,
        name = name,
        type = type,
        url = "https://example.invalid:8080",
        username = "admin",
        password = "secret",
        isDefault = isDefault
    )

    private fun makeTorrent(
        serverId: String,
        hash: String,
        name: String,
        serverType: ServerType = ServerType.QBITTORRENT,
        state: TorrentUnifiedState = TorrentUnifiedState.UPLOADING,
        size: Long = 10L * 1024L * 1024L * 1024L,
        ratio: Double = 1.5,
        seedingTime: Long = 3600L * 48L,
        lastActivity: Long = fixedNowEpoch - 3600L,
        addedOn: Long = fixedNowEpoch - 86_400L * 5L,
        numComplete: Int = 10,
        tracker: String = "https://tracker.alpha.example/announce",
        category: String = "movies",
        savePath: String = "/data/movies",
        downloaded: Long = size
    ): TorrentItem = TorrentItem(
        id = "$serverId::$hash",
        serverID = serverId,
        serverType = serverType,
        hash = hash,
        name = name,
        size = size,
        totalSize = size,
        progress = 1.0,
        state = state,
        rawState = state.rawValue,
        dlSpeed = 0L,
        upSpeed = if (state.isSeedingGroup) 100_000L else 0L,
        eta = 0L,
        ratio = ratio,
        category = category,
        tags = listOf("pt"),
        savePath = savePath,
        contentPath = "$savePath/$name",
        tracker = tracker,
        trackersCount = 1,
        numSeeds = numComplete,
        numComplete = numComplete,
        numLeechs = 1,
        numIncomplete = 1,
        downloaded = downloaded,
        uploaded = (downloaded * ratio).toLong(),
        amountLeft = 0L,
        addedOn = addedOn,
        completionOn = addedOn + 600L,
        lastActivity = lastActivity,
        timeActive = seedingTime,
        seedingTime = seedingTime,
        availability = 1.0,
        priority = 1,
        autoTmm = false,
        forceStart = false,
        superSeeding = false,
        sequentialDownload = false,
        firstLastPiecePrio = false,
        dlLimit = 0L,
        upLimit = 0L,
        ratioLimit = -2.0,
        seedingTimeLimit = -2L,
        magnetUri = "",
        comment = "",
        errorString = ""
    )

    private fun createAppState(
        testScope: TestScope,
        servers: List<ServerConfig>,
        factory: FakePTClientFactory,
        storage: InMemoryKeyValueStorage = InMemoryKeyValueStorage()
    ): Pair<AppState, InMemoryKeyValueStorage> {
        val creds = InMemoryCredentialStore()
        PersistenceService.saveServers(servers, storage, creds)
        val dispatcher = StandardTestDispatcher(testScope.testScheduler)
        val state = AppState(
            storage = storage,
            credentialStore = creds,
            clientFactory = factory,
            networkPathProvider = FakeNetworkPathProvider(),
            scope = CoroutineScope(SupervisorJob() + dispatcher),
            ioDispatcher = dispatcher,
            computeDispatcher = dispatcher,
            clock = { Instant.ofEpochSecond(fixedNowEpoch) },
            searchDebounceMs = 0L,
            snapshotCacheDir = null
        )
        return state to storage
    }

    @Test
    fun testSavedFilterPresetApplyClearSaveAndDelete() = runTest {
        val qbServer = makeServer("qb1", "qB-Main", ServerType.QBITTORRENT, isDefault = true)
        val factory = FakePTClientFactory()
        val (appState, storage) = createAppState(this, listOf(qbServer), factory)

        val rareSeed = makeTorrent("qb1", "h1", "Rare-Seed", state = TorrentUnifiedState.UPLOADING, numComplete = 2, ratio = 0.6)
        val crowdSeed = makeTorrent("qb1", "h2", "Crowd-Seed", state = TorrentUnifiedState.UPLOADING, numComplete = 25, ratio = 0.4)
        val pausedLow = makeTorrent("qb1", "h3", "Paused-Low", state = TorrentUnifiedState.PAUSED_UP, numComplete = 1, ratio = 0.2)
        appState.torrentsByServer = mapOf("qb1" to listOf(rareSeed, crowdSeed, pausedLow))
        runCurrent()

        val rarePreset = SavedViewEngine.builtInViews.first { it.id == "builtin_rare_seeds" }.preset
        appState.applySavedFilterPreset(rarePreset)
        runCurrent()

        assertEquals("builtin_rare_seeds", appState.settings.savedFilter.activePresetId)
        assertEquals(StatusTabKey.SEEDING, appState.selectedStatusTab)
        assertEquals(TorrentSortField.NUM_SEEDS, appState.settings.sortField)
        assertFalse(appState.settings.sortDescending)
        assertEquals(listOf("qb1::h1"), appState.filteredTorrents.map { it.id })

        // Manual numeric filter change must clear activePresetId and persist
        appState.updateNumericFilter(NumericFilterCriteria(maxRatio = 1.0))
        runCurrent()
        assertNull(appState.settings.savedFilter.activePresetId)
        assertEquals(1.0, PersistenceService.loadGlobalSettings(storage).savedFilter.numeric.maxRatio)
        assertEquals(setOf("qb1::h1", "qb1::h2"), appState.filteredTorrents.map { it.id }.toSet())

        // Save current filter as custom preset
        appState.saveCurrentFilterAsPreset("低分享率保种")
        runCurrent()
        assertEquals(1, appState.settings.savedFilterPresets.size)
        val savedPreset = appState.settings.savedFilterPresets.first()
        assertEquals("低分享率保种", savedPreset.name)
        assertEquals(savedPreset.id, appState.settings.savedFilter.activePresetId)
        assertEquals(1, PersistenceService.loadGlobalSettings(storage).savedFilterPresets.size)

        // Manual status tab switch clears activePresetId
        appState.selectedStatusTab = StatusTabKey.ALL
        runCurrent()
        assertNull(appState.settings.savedFilter.activePresetId)
        assertEquals(3, appState.filteredTorrents.size)

        // Re-apply custom preset then delete it
        appState.applySavedFilterPreset(savedPreset)
        runCurrent()
        assertEquals(savedPreset.id, appState.settings.savedFilter.activePresetId)
        appState.deleteSavedFilterPreset(savedPreset.id)
        runCurrent()
        assertTrue(appState.settings.savedFilterPresets.isEmpty())
        assertNull(appState.settings.savedFilter.activePresetId)

        // Clear preset resets filter and status tab
        appState.applySavedFilterPreset(rarePreset)
        runCurrent()
        appState.clearSavedFilterPreset()
        runCurrent()
        assertTrue(appState.settings.savedFilter.isEmpty)
        assertNull(appState.settings.savedFilter.activePresetId)
        assertEquals(StatusTabKey.ALL, appState.selectedStatusTab)
        assertEquals(3, appState.filteredTorrents.size)

        appState.dispose()
    }

    @Test
    fun testNumericFilterPipelineHRIndexCacheAndTransmissionGuard() = runTest {
        val qbServer = makeServer("qb1", "qB", ServerType.QBITTORRENT, isDefault = true)
        val trServer = makeServer("tr1", "TR", ServerType.TRANSMISSION)
        val factory = FakePTClientFactory()
        val (appState, _) = createAppState(this, listOf(qbServer, trServer), factory)

        val gib = 1024L * 1024L * 1024L
        val qbRisk = makeTorrent(
            serverId = "qb1",
            hash = "r1",
            name = "QB-HR-Risk",
            size = 60L * gib,
            ratio = 0.5,
            seedingTime = 3600L * 10L,
            lastActivity = fixedNowEpoch - 86_400L * 40L,
            numComplete = 2,
            tracker = "https://tracker.site-a.example/announce"
        )
        val qbSafe = makeTorrent(
            serverId = "qb1",
            hash = "s1",
            name = "QB-HR-Safe",
            size = 20L * gib,
            ratio = 2.0,
            seedingTime = 3600L * 100L,
            lastActivity = fixedNowEpoch - 3600L,
            numComplete = 20,
            tracker = "https://tracker.site-a.example/announce"
        )
        val trTorrent = makeTorrent(
            serverId = "tr1",
            hash = "t1",
            name = "TR-Many-Seeders-Unknown",
            serverType = ServerType.TRANSMISSION,
            size = 60L * gib,
            ratio = 0.8,
            seedingTime = 3600L * 10L,
            lastActivity = fixedNowEpoch - 86_400L * 35L,
            numComplete = 99,
            tracker = "https://tracker.site-b.example/announce"
        )

        appState.selectServer(null)
        appState.torrentsByServer = mapOf(
            "qb1" to listOf(qbRisk, qbSafe),
            "tr1" to listOf(trTorrent)
        )
        runCurrent()

        val initialIndex = appState.hrRuleIndex
        assertTrue(initialIndex.isEmpty)

        // Unrelated settings update must NOT rebuild hrRuleIndex
        appState.updateSettings { it.copy(isHideAddress = true) }
        assertSame(initialIndex, appState.hrRuleIndex)

        // Updating siteHRRules rebuilds hrRuleIndex
        val ruleA = SiteHRRule(
            id = "rule_a",
            trackerDomain = "tracker.site-a.example",
            displayName = "Site A",
            minSeedingHours = 72.0,
            minRatio = 1.0,
            satisfyMode = HRSatisfyMode.ANY,
            enabled = true
        )
        appState.updateSiteHRRules(listOf(ruleA))
        val rebuiltIndex = appState.hrRuleIndex
        assertNotSame(initialIndex, rebuiltIndex)
        assertTrue(rebuiltIndex.hasRules)

        // Numeric filter with HRFilterMode.AT_RISK
        appState.updateNumericFilter(NumericFilterCriteria(hrFilterMode = HRFilterMode.AT_RISK))
        runCurrent()
        assertEquals(listOf("qb1::r1"), appState.filteredTorrents.map { it.id })

        // Numeric filter with maxSeeders + inactiveDaysMin + minSizeBytes:
        // TR torrent is not excluded by maxSeeders (TR guard), while qB with 20 seeders is excluded
        appState.updateNumericFilter(
            NumericFilterCriteria(
                minSizeBytes = 50L * gib,
                inactiveDaysMin = 30,
                maxSeeders = 3
            )
        )
        runCurrent()
        assertEquals(setOf("qb1::r1", "tr1::t1"), appState.filteredTorrents.map { it.id }.toSet())

        // Direct TorrentEngine.filter sanity check for HRFilterMode.SATISFIED
        val satisfiedOnly = TorrentEngine.filter(
            torrents = listOf(qbRisk, qbSafe, trTorrent),
            searchText = "",
            statusTab = StatusTabKey.ALL,
            filterState = TorrentFilterState(numeric = NumericFilterCriteria(hrFilterMode = HRFilterMode.SATISFIED)),
            hrIndex = rebuiltIndex,
            nowEpochSeconds = fixedNowEpoch
        )
        assertEquals(listOf("qb1::s1"), satisfiedOnly.map { it.id })

        appState.dispose()
    }

    @Test
    fun testHRSummaryEvaluationAndShareLimitsDispatch() = runTest {
        val qbServer = makeServer("qb1", "qB", ServerType.QBITTORRENT, isDefault = true)
        val factory = FakePTClientFactory()
        val (appState, _) = createAppState(this, listOf(qbServer), factory)

        val rule = SiteHRRule(
            id = "rule_pt",
            trackerDomain = "tracker.site-a.example",
            displayName = "Site A",
            minSeedingHours = 72.0,
            minRatio = 1.5,
            satisfyMode = HRSatisfyMode.ANY,
            enabled = true
        )
        appState.updateSiteHRRules(listOf(rule))

        val atRisk = makeTorrent(
            serverId = "qb1",
            hash = "risk1",
            name = "Need-More-Time",
            ratio = 0.4,
            seedingTime = 3600L * 24L,
            tracker = "https://tracker.site-a.example/announce"
        )
        val satisfied = makeTorrent(
            serverId = "qb1",
            hash = "ok1",
            name = "Already-Done",
            ratio = 2.0,
            seedingTime = 3600L * 10L,
            tracker = "https://tracker.site-a.example/announce"
        )
        val untracked = makeTorrent(
            serverId = "qb1",
            hash = "none1",
            name = "Other-Site",
            ratio = 0.1,
            seedingTime = 100L,
            tracker = "https://tracker.other.example/announce"
        )

        assertEquals(HRGuardEngine.HRStateKind.AT_RISK, appState.evaluateHR(atRisk).state)
        assertEquals(HRGuardEngine.HRStateKind.SATISFIED, appState.evaluateHR(satisfied).state)
        assertEquals(HRGuardEngine.HRStateKind.UNTRACKED, appState.evaluateHR(untracked).state)

        val summary = appState.summarizeDeleteRisk(listOf(atRisk, satisfied, untracked))
        assertTrue(summary.hasRisk)
        assertEquals(1, summary.atRiskCount)
        assertEquals(3600L * 48L, summary.maxRemainingSeconds)
        assertEquals(listOf("Site A"), summary.affectedSites)

        appState.syncShareLimitsForHR(atRisk, rule)
        runCurrent()

        val client = factory.clientsByServerId.getValue("qb1")
        assertEquals(1, client.shareLimitCalls.size)
        val call = client.shareLimitCalls.first()
        assertEquals(listOf("risk1"), call.torrentHashes)
        assertEquals(1.5, call.ratioLimit, 0.0001)
        assertEquals(4320L, call.seedingTimeMinutes)

        appState.dispose()
    }

    @Test
    fun testSpeedLimitsSchedulePresetsAndPortConnectivityDispatch() = runTest {
        val trServer = makeServer("tr1", "TR-Node", ServerType.TRANSMISSION, isDefault = true)
        val factory = FakePTClientFactory()
        val (appState, storage) = createAppState(this, listOf(trServer), factory)
        val client = factory.clientsByServerId.getValue("tr1")

        // Apply global speed limits
        appState.applyGlobalSpeedLimits("tr1", 10_485_760L, 5_242_880L)
        runCurrent()
        assertEquals(listOf(10_485_760L to 5_242_880L), client.globalSpeedLimitCalls)
        assertEquals(10_485_760L, appState.transferStateByServer["tr1"]?.dlRateLimit)
        assertEquals(5_242_880L, appState.transferStateByServer["tr1"]?.upRateLimit)

        // Save speed schedule
        val schedulePrefs = ServerPreferences(
            schedulerEnabled = true,
            scheduleFromHour = 22,
            scheduleFromMinute = 30,
            scheduleToHour = 8,
            scheduleToMinute = 0,
            scheduleDaysMask = 62
        )
        appState.saveSpeedSchedule("tr1", schedulePrefs)
        runCurrent()
        assertEquals(1, client.updatedPreferencesCalls.size)
        assertEquals(schedulePrefs, client.updatedPreferencesCalls.first())

        // Update speed presets & verify persistence
        val customPreset = SpeedLimitPreset("custom_night", "夜间保种", 0L, 20_971_520L)
        val updatedPresets = SpeedLimitPreset.defaultPresets + customPreset
        appState.updateSpeedLimitPresets(updatedPresets)
        assertEquals(updatedPresets, PersistenceService.loadGlobalSettings(storage).speedLimitPresets)

        // Test port connectivity success -> updates transferState.portOpen & TR connectionStatus
        client.portConnectivityResult = true
        val openResult = appState.testPortConnectivity("tr1")
        assertEquals(true, openResult)
        assertEquals(true, appState.transferStateByServer["tr1"]?.portOpen)
        assertEquals("connected", appState.transferStateByServer["tr1"]?.connectionStatus)

        // Test port connectivity failure -> returns null without throwing and logs error
        val logCountBefore = AppLogger.shared.entries.size
        client.portConnectivityError = IOException("connection refused")
        val errorResult = appState.testPortConnectivity("tr1")
        assertNull(errorResult)
        assertTrue(AppLogger.shared.entries.size > logCountBefore)

        appState.dispose()
    }

    @Test
    fun testAddPresetsPathSuggestionsAndHRGuardNavigation() = runTest {
        val qbServer = makeServer("qb1", "qB", ServerType.QBITTORRENT, isDefault = true)
        val factory = FakePTClientFactory()
        val (appState, storage) = createAppState(this, listOf(qbServer), factory)

        val preset = AddTorrentPreset(
            id = "preset_movie",
            name = "电影入库",
            savePath = "/media/movies/",
            category = "movies",
            tags = listOf("4k"),
            serverId = "qb1"
        )
        appState.saveAddTorrentPreset(preset)
        assertEquals(1, appState.settings.addTorrentPresets.size)
        assertEquals("电影入库", PersistenceService.loadGlobalSettings(storage).addTorrentPresets.first().name)

        // Update existing preset by ID
        appState.saveAddTorrentPreset(preset.copy(name = "4K 电影"))
        assertEquals(1, appState.settings.addTorrentPresets.size)
        assertEquals("4K 电影", appState.settings.addTorrentPresets.first().name)

        appState.categoriesByServer = mapOf(
            "qb1" to listOf(TorrentCategory("tv", "/media/tv"))
        )
        appState.torrentsByServer = mapOf(
            "qb1" to listOf(
                makeTorrent("qb1", "h1", "Movie1", savePath = "/media/movies"),
                makeTorrent("qb1", "h2", "Doc1", savePath = "/media/docs")
            )
        )
        runCurrent()

        val suggestions = appState.pathSuggestions("qb1")
        val paths = suggestions.map { it.path }
        assertTrue("/media/movies" in paths)
        assertTrue("/media/tv" in paths)
        assertTrue("/media/docs" in paths)

        appState.deleteAddTorrentPreset("preset_movie")
        assertTrue(appState.settings.addTorrentPresets.isEmpty())

        // Navigation to H&R Guard
        appState.navigateToHRGuard()
        assertEquals(AppTab.TOOLS, appState.navigation.selectedTab)
        assertEquals(RootDestination.HR_GUARD, appState.activeDestination)
        assertEquals(listOf(ToolsRoute.HRGuard), appState.navigation.toolsPath)
        assertNotNull(RootDestination.HR_GUARD.icon)
        assertTrue(appState.popBack())
        assertEquals(RootDestination.TOOLS_HUB, appState.activeDestination)

        appState.dispose()
    }
}

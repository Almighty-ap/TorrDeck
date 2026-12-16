package io.github.almightymutsum1.torrdeck.e2e.harness

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.unit.dp
import io.github.almightymutsum1.torrdeck.core.model.GlobalSettings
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
import io.github.almightymutsum1.torrdeck.core.model.newUuidString
import io.github.almightymutsum1.torrdeck.core.network.AddTorrentRequest
import io.github.almightymutsum1.torrdeck.core.network.NetworkPathProviding
import io.github.almightymutsum1.torrdeck.core.network.QueueAction
import io.github.almightymutsum1.torrdeck.core.network.SyncDeltaResult
import io.github.almightymutsum1.torrdeck.core.network.TorrentClientError
import io.github.almightymutsum1.torrdeck.core.network.TorrentClientFactory
import io.github.almightymutsum1.torrdeck.core.network.TorrentClientProtocol
import io.github.almightymutsum1.torrdeck.core.security.InMemoryCredentialStore
import io.github.almightymutsum1.torrdeck.core.security.InMemoryKeyValueStorage
import io.github.almightymutsum1.torrdeck.core.security.PersistenceService
import io.github.almightymutsum1.torrdeck.ui.components.AdaptiveRootShell
import io.github.almightymutsum1.torrdeck.ui.components.TorrDeckScreenSlots
import io.github.almightymutsum1.torrdeck.ui.screens.diagnostics.TrackerDiagnosticsScreen
import io.github.almightymutsum1.torrdeck.ui.screens.overview.OverviewDashboardScreen
import io.github.almightymutsum1.torrdeck.ui.screens.servers.ServersScreen
import io.github.almightymutsum1.torrdeck.ui.screens.settings.AboutScreen
import io.github.almightymutsum1.torrdeck.ui.screens.settings.AppLogsScreen
import io.github.almightymutsum1.torrdeck.ui.screens.settings.QbLogsScreen
import io.github.almightymutsum1.torrdeck.ui.screens.settings.ServerSettingScreen
import io.github.almightymutsum1.torrdeck.ui.screens.settings.SettingsHubScreen
import io.github.almightymutsum1.torrdeck.ui.screens.settings.SettingsScreen
import io.github.almightymutsum1.torrdeck.ui.screens.settings.ThemeSettingsScreen
import io.github.almightymutsum1.torrdeck.ui.screens.tools.ToolsHubScreen
import io.github.almightymutsum1.torrdeck.ui.screens.torrents.TorrentAddSheet
import io.github.almightymutsum1.torrdeck.ui.screens.torrents.TorrentDetailScreen
import io.github.almightymutsum1.torrdeck.ui.screens.torrents.TorrentsDashboardScreen
import io.github.almightymutsum1.torrdeck.ui.theme.TorrDeckTheme
import io.github.almightymutsum1.torrdeck.ui.viewmodel.AppState
import io.github.almightymutsum1.torrdeck.ui.viewmodel.GeoLookupService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import java.io.File
import java.time.Instant

/**
 * Shared E2E harness helpers for Robolectric + Compose UI tests, fixture loading,
 * full screen slot wiring, and recording client fakes.
 */
object ComposeE2ERule {

    const val PHONE_QUALIFIER = "w390dp-h844dp"
    const val TABLET_QUALIFIER = "w1024dp-h768dp"
    const val NARROW_PHONE_QUALIFIER = "w320dp-h568dp"

    fun fullScreenSlots(): TorrDeckScreenSlots = TorrDeckScreenSlots(
        overview = { OverviewDashboardScreen(it) },
        torrents = { TorrentsDashboardScreen(it) },
        toolsHub = { ToolsHubScreen(it) },
        settingsHub = { SettingsHubScreen(it) },
        trackerDiagnostics = { TrackerDiagnosticsScreen(it) },
        servers = { ServersScreen(it) },
        serverSettings = { ServerSettingScreen(it) },
        qbLogs = { QbLogsScreen(it) },
        appLogs = { AppLogsScreen(it) },
        theme = { ThemeSettingsScreen(it) },
        settings = { SettingsScreen(it) },
        about = { AboutScreen(it) },
        torrentDetail = { state, torrentId, onBack ->
            TorrentDetailScreen(
                appState = state,
                torrentId = torrentId,
                onBack = onBack
            )
        },
        torrentAddSheet = { state, onDismiss ->
            TorrentAddSheet(
                appState = state,
                onDismiss = onDismiss
            )
        }
    )

    fun setShellContent(
        composeRule: ComposeContentTestRule,
        appState: AppState,
        widthDp: Int = 390,
        heightDp: Int = 844,
        apiLevelOverride: Int? = null,
        reduceTransparencyOverride: Boolean? = null,
        onPasteFromClipboard: () -> Unit = {},
        autoStartPolling: Boolean = false
    ) {
        composeRule.setContent {
            TorrDeckTheme(
                themeMode = appState.settings.themeMode,
                accentHex = appState.settings.themeAccentHex,
                apiLevelOverride = apiLevelOverride,
                reduceTransparencyOverride = reduceTransparencyOverride
            ) {
                Box(modifier = Modifier.size(widthDp.dp, heightDp.dp)) {
                    AdaptiveRootShell(
                        appState = appState,
                        screenSlots = fullScreenSlots(),
                        onPasteFromClipboard = onPasteFromClipboard,
                        autoStartPolling = autoStartPolling
                    )
                }
            }
        }
    }

    fun setThemedContent(
        composeRule: ComposeContentTestRule,
        appState: AppState,
        widthDp: Int = 390,
        heightDp: Int = 844,
        apiLevelOverride: Int? = null,
        reduceTransparencyOverride: Boolean? = null,
        content: @Composable () -> Unit
    ) {
        composeRule.setContent {
            TorrDeckTheme(
                themeMode = appState.settings.themeMode,
                accentHex = appState.settings.themeAccentHex,
                apiLevelOverride = apiLevelOverride,
                reduceTransparencyOverride = reduceTransparencyOverride
            ) {
                Box(modifier = Modifier.size(widthDp.dp, heightDp.dp)) {
                    content()
                }
            }
        }
    }

    fun loadFixtureText(name: String): String {
        val stream = ComposeE2ERule::class.java.classLoader
            ?.getResourceAsStream("fixtures/$name")
            ?: error("Missing fixture resource: fixtures/$name")
        return stream.bufferedReader(Charsets.UTF_8).use { it.readText() }
    }

    fun loadFixtureBytes(name: String): ByteArray {
        val stream = ComposeE2ERule::class.java.classLoader
            ?.getResourceAsStream("fixtures/$name")
            ?: error("Missing fixture resource: fixtures/$name")
        return stream.use { it.readBytes() }
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    fun createTestAppState(
        servers: List<ServerConfig> = emptyList(),
        settings: GlobalSettings = GlobalSettings(agreedPrivacyPolicy = true),
        clientFactory: TorrentClientFactory = RecordingClientFactory(),
        networkPathProvider: NetworkPathProviding = FakeNetworkPathProvider(),
        geoLookupService: GeoLookupService? = null,
        customImagesDir: File? = null,
        clock: () -> Instant = { Instant.now() },
        scope: CoroutineScope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher()),
        onWidgetSnapshotUpdated: (WidgetDashboardSnapshot) -> Unit = {},
        reannounceBeforeDeleteDelayMs: Long = 0L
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
            clientFactory = clientFactory,
            networkPathProvider = networkPathProvider,
            geoLookupService = geoLookupService,
            customImagesDir = customImagesDir,
            onWidgetSnapshotUpdated = onWidgetSnapshotUpdated,
            scope = scope,
            ioDispatcher = UnconfinedTestDispatcher(),
            clock = clock,
            reannounceBeforeDeleteDelayMs = reannounceBeforeDeleteDelayMs
        )
    }

    fun makeTorrent(
        serverID: String = newUuidString(),
        serverType: ServerType = ServerType.QBITTORRENT,
        trNumericID: Int? = if (serverType == ServerType.TRANSMISSION) 1 else null,
        hash: String = "hash_${newUuidString().take(8)}",
        name: String = "Ubuntu.24.04.LTS.iso",
        size: Long = 1_048_576L * 500,
        totalSize: Long = size,
        progress: Double = 1.0,
        state: TorrentUnifiedState = TorrentUnifiedState.UPLOADING,
        rawState: String = state.rawValue,
        dlSpeed: Long = if (state.isDownloadingGroup) 2_097_152L else 0L,
        upSpeed: Long = if (state.isSeedingGroup) 1_048_576L else 0L,
        eta: Long = if (state.isDownloadingGroup) 180L else 0L,
        ratio: Double = 1.5,
        category: String = "movies",
        tags: List<String> = listOf("pt"),
        savePath: String = "/downloads",
        contentPath: String = "$savePath/$name",
        tracker: String = "https://tracker.example.org/announce?passkey=1234567890abcdef",
        trackersCount: Int = 1,
        errorString: String = "",
        addedOn: Long = 1_700_000_000L,
        lastActivity: Long = 1_700_001_000L,
        numSeeds: Int = 10,
        numLeechs: Int = 2,
        downloaded: Long = size,
        uploaded: Long = (size * 1.5).toLong()
    ): TorrentItem = TorrentItem(
        id = "$serverID::$hash",
        serverID = serverID,
        serverType = serverType,
        trNumericID = trNumericID,
        hash = hash,
        name = name,
        size = size,
        totalSize = totalSize,
        progress = progress,
        state = state,
        rawState = rawState,
        dlSpeed = dlSpeed,
        upSpeed = upSpeed,
        eta = eta,
        ratio = ratio,
        category = category,
        tags = tags,
        savePath = savePath,
        contentPath = contentPath,
        tracker = tracker,
        trackersCount = trackersCount,
        numSeeds = numSeeds,
        numComplete = numSeeds * 2,
        numLeechs = numLeechs,
        numIncomplete = numLeechs * 2,
        downloaded = downloaded,
        uploaded = uploaded,
        amountLeft = maxOf(0L, size - downloaded),
        addedOn = addedOn,
        completionOn = if (progress >= 1.0) addedOn + 600L else 0L,
        lastActivity = lastActivity,
        timeActive = 3600L,
        seedingTime = 1800L,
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
        comment = "Test torrent",
        errorString = errorString
    )
}

class RecordingClientFactory : TorrentClientFactory {
    val clientsByServerId = mutableMapOf<String, RecordingTorrentClient>()

    fun getOrCreate(server: ServerConfig): RecordingTorrentClient =
        clientsByServerId.getOrPut(server.id) { RecordingTorrentClient(server) }

    override fun create(server: ServerConfig, networkPathProvider: NetworkPathProviding): TorrentClientProtocol =
        getOrCreate(server)
}

class RecordingTorrentClient(
    val server: ServerConfig
) : TorrentClientProtocol {
    var version: String = if (server.type == ServerType.QBITTORRENT) "v5.0.3" else "4.0.6"
    var torrents: List<TorrentItem> = emptyList()
    var transferState: ServerTransferState = ServerTransferState(
        dlInfoSpeed = 2_097_152L,
        upInfoSpeed = 1_048_576L,
        dlInfoData = 5_000_000_000L,
        upInfoData = 12_000_000_000L,
        alltimeDl = 50_000_000_000L,
        alltimeUl = 150_000_000_000L,
        freeSpaceOnDisk = 500_000_000_000L,
        useAltSpeedLimits = false
    )
    var categories: MutableList<TorrentCategory> = mutableListOf(
        TorrentCategory("Movies", "/downloads/movies"),
        TorrentCategory("Linux", "/downloads/linux")
    )
    var tags: MutableList<String> = mutableListOf("4K", "HDR", "pt")
    var trackersByHash = mutableMapOf<String, List<TorrentTracker>>()
    var peersByHash = mutableMapOf<String, List<TorrentPeer>>()
    var filesByHash = mutableMapOf<String, List<TorrentFileEntry>>()
    var preferences: ServerPreferences = ServerPreferences(savePath = "/downloads")
    var qbLogs: List<QbLogEntry> = emptyList()
    var activeRoute: ServerEndpointRoute =
        if (server.hasLocalURL && server.preferLocalURL) ServerEndpointRoute.LOCAL else ServerEndpointRoute.REMOTE

    var syncCalls = 0
    var shouldFailSync: String? = null
    var shouldFailExport404: Boolean = false
    var trackerFetchDelayMs: Long = 0L

    val addedRequests = mutableListOf<AddTorrentRequest>()
    val startedHashes = mutableListOf<String>()
    val pausedHashes = mutableListOf<String>()
    val recheckedHashes = mutableListOf<String>()
    val reannouncedHashes = mutableListOf<String>()
    val deletedWithFilesHashes = mutableListOf<String>()
    val deletedTorrentOnlyHashes = mutableListOf<String>()
    val renamedCalls = mutableListOf<Pair<String, String>>()
    val locationCalls = mutableListOf<Triple<List<String>, String, Boolean>>()
    val categoryCalls = mutableListOf<Pair<List<String>, String>>()
    val createdCategories = mutableListOf<Pair<String, String>>()
    val removedCategories = mutableListOf<String>()
    val addedTagsCalls = mutableListOf<Pair<List<String>, List<String>>>()
    val removedTagsCalls = mutableListOf<Pair<List<String>, List<String>>>()
    val createdTags = mutableListOf<String>()
    val deletedTags = mutableListOf<String>()
    val dlLimitCalls = mutableListOf<Pair<List<String>, Long>>()
    val ulLimitCalls = mutableListOf<Pair<List<String>, Long>>()
    val shareLimitCalls = mutableListOf<Pair<Double, Long>>()
    val autoTmmCalls = mutableListOf<Boolean>()
    val forceStartCalls = mutableListOf<Boolean>()
    val superSeedingCalls = mutableListOf<Boolean>()
    var sequentialToggleCount = 0
    var firstLastToggleCount = 0
    val queueCalls = mutableListOf<QueueAction>()
    val addedTrackers = mutableListOf<Pair<String, List<String>>>()
    val editedTrackers = mutableListOf<Triple<String, String, String>>()
    val removedTrackers = mutableListOf<Pair<String, List<String>>>()
    val bannedPeers = mutableListOf<String>()
    val filePriorityCalls = mutableListOf<Pair<List<Int>, Int>>()
    var altSpeedToggleCount = 0
    val updatedPreferences = mutableListOf<ServerPreferences>()

    override suspend fun testConnection(): String {
        shouldFailSync?.let { throw TorrentClientError.NetworkError(it) }
        return version
    }

    override suspend fun syncMaindata(reset: Boolean): SyncDeltaResult {
        syncCalls += 1
        shouldFailSync?.let { throw TorrentClientError.NetworkError(it) }
        return SyncDeltaResult(
            fullUpdate = true,
            rid = syncCalls,
            version = version,
            torrents = torrents,
            removedHashes = emptyList(),
            updatedTorrents = torrents.associateBy { it.hash },
            categories = categories.toList(),
            categoriesRemoved = emptyList(),
            tags = tags.toList(),
            tagsRemoved = emptyList(),
            transferState = transferState,
            activeRoute = activeRoute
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

    override suspend fun renameTorrent(torrent: TorrentItem, newName: String) {
        renamedCalls.add(torrent.hash to newName)
    }

    override suspend fun setLocation(torrents: List<TorrentItem>, location: String, moveFiles: Boolean) {
        locationCalls.add(Triple(torrents.map { it.hash }, location, moveFiles))
    }

    override suspend fun setCategory(torrents: List<TorrentItem>, category: String) {
        categoryCalls.add(torrents.map { it.hash } to category)
    }

    override suspend fun createCategory(name: String, savePath: String) {
        createdCategories.add(name to savePath)
        categories.add(TorrentCategory(name, savePath))
    }

    override suspend fun editCategory(name: String, savePath: String) {
        categories.removeAll { it.name == name }
        categories.add(TorrentCategory(name, savePath))
    }

    override suspend fun removeCategories(names: List<String>) {
        removedCategories.addAll(names)
        categories.removeAll { it.name in names }
    }

    override suspend fun addTags(torrents: List<TorrentItem>, tags: List<String>) {
        addedTagsCalls.add(torrents.map { it.hash } to tags)
    }

    override suspend fun removeTags(torrents: List<TorrentItem>, tags: List<String>) {
        removedTagsCalls.add(torrents.map { it.hash } to tags)
    }

    override suspend fun createTags(tags: List<String>) {
        createdTags.addAll(tags)
        this.tags.addAll(tags)
    }

    override suspend fun deleteTags(tags: List<String>) {
        deletedTags.addAll(tags)
        this.tags.removeAll(tags.toSet())
    }

    override suspend fun setDownloadLimit(torrents: List<TorrentItem>, bytesPerSec: Long) {
        dlLimitCalls.add(torrents.map { it.hash } to bytesPerSec)
    }

    override suspend fun setUploadLimit(torrents: List<TorrentItem>, bytesPerSec: Long) {
        ulLimitCalls.add(torrents.map { it.hash } to bytesPerSec)
    }

    override suspend fun setShareLimits(torrents: List<TorrentItem>, ratioLimit: Double, seedingTimeMinutes: Long) {
        shareLimitCalls.add(ratioLimit to seedingTimeMinutes)
    }

    override suspend fun setAutoManagement(torrents: List<TorrentItem>, enabled: Boolean) {
        autoTmmCalls.add(enabled)
    }

    override suspend fun setForceStart(torrents: List<TorrentItem>, enabled: Boolean) {
        forceStartCalls.add(enabled)
    }

    override suspend fun setSuperSeeding(torrents: List<TorrentItem>, enabled: Boolean) {
        superSeedingCalls.add(enabled)
    }

    override suspend fun toggleSequentialDownload(torrents: List<TorrentItem>) {
        sequentialToggleCount += 1
    }

    override suspend fun toggleFirstLastPiecePrio(torrents: List<TorrentItem>) {
        firstLastToggleCount += 1
    }

    override suspend fun adjustQueue(torrents: List<TorrentItem>, action: QueueAction) {
        queueCalls.add(action)
    }

    override suspend fun fetchTrackers(torrent: TorrentItem): List<TorrentTracker> =
        trackersByHash[torrent.hash].orEmpty()

    override suspend fun fetchTrackersBatch(
        torrents: List<TorrentItem>,
        maxConcurrency: Int,
        onProgress: ((completed: Int, total: Int) -> Unit)?
    ): Map<String, List<TorrentTracker>> {
        val result = mutableMapOf<String, List<TorrentTracker>>()
        torrents.forEachIndexed { idx, t ->
            if (trackerFetchDelayMs > 0) {
                kotlinx.coroutines.delay(trackerFetchDelayMs)
            }
            result[t.hash] = trackersByHash[t.hash].orEmpty()
            onProgress?.invoke(idx + 1, torrents.size)
        }
        return result
    }

    override suspend fun addTrackers(torrent: TorrentItem, urls: List<String>) {
        addedTrackers.add(torrent.hash to urls)
        val existing = trackersByHash[torrent.hash].orEmpty()
        trackersByHash[torrent.hash] = existing + urls.map {
            TorrentTracker(url = it, status = 2, tier = 1, numPeers = 0, numSeeds = 0, numLeeches = 0, numDownloaded = 0, msg = "Working")
        }
    }

    override suspend fun editTracker(torrent: TorrentItem, origUrl: String, newUrl: String, trackerId: Int?) {
        editedTrackers.add(Triple(torrent.hash, origUrl, newUrl))
        trackersByHash[torrent.hash] = trackersByHash[torrent.hash].orEmpty().map {
            if (it.url == origUrl) it.copy(url = newUrl, status = 2, msg = "Working") else it
        }
    }

    override suspend fun removeTrackers(torrent: TorrentItem, urls: List<String>, trackerIds: List<Int>) {
        removedTrackers.add(torrent.hash to urls)
        trackersByHash[torrent.hash] = trackersByHash[torrent.hash].orEmpty().filter { it.url !in urls }
    }

    override suspend fun fetchPeers(torrent: TorrentItem): List<TorrentPeer> =
        peersByHash[torrent.hash].orEmpty()

    override suspend fun banPeer(ipPort: String) {
        bannedPeers.add(ipPort)
    }

    override suspend fun fetchFiles(torrent: TorrentItem): List<TorrentFileEntry> =
        filesByHash[torrent.hash].orEmpty()

    override suspend fun setFilesPriority(torrent: TorrentItem, fileIndices: List<Int>, priority: Int) {
        filePriorityCalls.add(fileIndices to priority)
        filesByHash[torrent.hash] = filesByHash[torrent.hash].orEmpty().map { entry ->
            if (entry.id in fileIndices) entry.copy(priority = priority) else entry
        }
    }

    override suspend fun exportTorrent(torrent: TorrentItem): ByteArray {
        if (shouldFailExport404) {
            throw TorrentClientError.Unsupported("QB版本过低不支持导出种子")
        }
        return byteArrayOf(0x64, 0x38, 0x3A)
    }

    override suspend fun toggleAltSpeedLimits() {
        altSpeedToggleCount += 1
        transferState = transferState.copy(useAltSpeedLimits = !transferState.useAltSpeedLimits)
    }

    override suspend fun fetchPreferences(): ServerPreferences = preferences

    override suspend fun updatePreferences(prefs: ServerPreferences) {
        preferences = prefs
        updatedPreferences.add(prefs)
    }

    override suspend fun fetchServerLogs(lastKnownId: Int): List<QbLogEntry> = qbLogs
}

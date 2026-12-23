package io.github.almightymutsum1.torrdeck.ui.viewmodel

import io.github.almightymutsum1.torrdeck.ui.theme.TorrDeckIcons
import io.github.almightymutsum1.torrdeck.ui.theme.StethoscopeIcon
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.vector.ImageVector
import io.github.almightymutsum1.torrdeck.core.engine.AppLogger
import io.github.almightymutsum1.torrdeck.core.engine.ClipboardDetectionResult
import io.github.almightymutsum1.torrdeck.core.engine.HRGuardEngine
import io.github.almightymutsum1.torrdeck.core.engine.PathSuggestionEngine
import io.github.almightymutsum1.torrdeck.core.engine.SavedViewEngine
import io.github.almightymutsum1.torrdeck.core.engine.TorrentEngine
import io.github.almightymutsum1.torrdeck.core.engine.TorrentLinkDetector
import io.github.almightymutsum1.torrdeck.core.engine.TorrentTrackerDiagnostic
import io.github.almightymutsum1.torrdeck.core.engine.TrackerDiagnosticSummary
import io.github.almightymutsum1.torrdeck.core.engine.TrackerDiagnosticsEngine
import io.github.almightymutsum1.torrdeck.core.engine.TrackerRewriteRule
import io.github.almightymutsum1.torrdeck.core.engine.TrackerScanMode
import io.github.almightymutsum1.torrdeck.core.engine.WidgetSnapshotBuilder
import io.github.almightymutsum1.torrdeck.core.model.AddTorrentPreset
import io.github.almightymutsum1.torrdeck.core.model.ClipboardSniffMode
import io.github.almightymutsum1.torrdeck.core.model.GlobalSettings
import io.github.almightymutsum1.torrdeck.core.model.HRFilterMode
import io.github.almightymutsum1.torrdeck.core.model.NumericFilterCriteria
import io.github.almightymutsum1.torrdeck.core.model.PeerGeoInfo
import io.github.almightymutsum1.torrdeck.core.model.RedTorrentBadgeMode
import io.github.almightymutsum1.torrdeck.core.model.SavedFilterPreset
import io.github.almightymutsum1.torrdeck.core.model.ServerConfig
import io.github.almightymutsum1.torrdeck.core.model.ServerConnectionState
import io.github.almightymutsum1.torrdeck.core.model.ServerEndpointRoute
import io.github.almightymutsum1.torrdeck.core.model.ServerPreferences
import io.github.almightymutsum1.torrdeck.core.model.ServerTransferState
import io.github.almightymutsum1.torrdeck.core.model.ServerType
import io.github.almightymutsum1.torrdeck.core.model.SiteHRRule
import io.github.almightymutsum1.torrdeck.core.model.SpeedLimitPreset
import io.github.almightymutsum1.torrdeck.core.model.SpeedSample
import io.github.almightymutsum1.torrdeck.core.model.StatusTabKey
import io.github.almightymutsum1.torrdeck.core.model.TorrDeckPerfLog
import io.github.almightymutsum1.torrdeck.core.model.TorrDeckWidgetConstants
import io.github.almightymutsum1.torrdeck.core.model.TorrentCategory
import io.github.almightymutsum1.torrdeck.core.model.TorrentFilterState
import io.github.almightymutsum1.torrdeck.core.model.TorrentItem
import io.github.almightymutsum1.torrdeck.core.model.TorrentSortField
import io.github.almightymutsum1.torrdeck.core.model.TorrentTracker
import io.github.almightymutsum1.torrdeck.core.model.TorrentUnifiedState
import io.github.almightymutsum1.torrdeck.core.model.TrackerBadgeCalculator
import io.github.almightymutsum1.torrdeck.core.model.WidgetDashboardSnapshot
import io.github.almightymutsum1.torrdeck.core.model.WidgetDeepLinkTarget
import io.github.almightymutsum1.torrdeck.core.model.newUuidString
import io.github.almightymutsum1.torrdeck.core.network.NetworkPathProviding
import io.github.almightymutsum1.torrdeck.core.network.TorrentClientFactory
import io.github.almightymutsum1.torrdeck.core.network.TorrentClientProtocol
import io.github.almightymutsum1.torrdeck.core.network.TorrentFileUpload
import io.github.almightymutsum1.torrdeck.core.security.CredentialStorageException
import io.github.almightymutsum1.torrdeck.core.security.EncryptedBackupPassphraseRequiredException
import io.github.almightymutsum1.torrdeck.core.security.KeyValueStorage
import io.github.almightymutsum1.torrdeck.core.security.PersistenceService
import io.github.almightymutsum1.torrdeck.core.security.ServerCredentialStoring
import io.github.almightymutsum1.torrdeck.core.security.TorrentSnapshotCache
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.net.URI
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

enum class AppTab(val rawValue: String, val title: String) {
    DATA("data", "数据"),
    TOOLS("tools", "工具"),
    SETTINGS("settings", "设置");

    val id: String get() = rawValue

    val icon: ImageVector
        get() = when (this) {
            DATA -> TorrDeckIcons.GridView
            TOOLS -> TorrDeckIcons.Build
            SETTINGS -> TorrDeckIcons.Settings
        }
}

sealed interface DataRoute {
    data object Torrents : DataRoute
    data class TorrentDetail(val torrentID: String) : DataRoute
    data object Servers : DataRoute
    data object ServerSettings : DataRoute
}

sealed interface ToolsRoute {
    data object TrackerDiagnostics : ToolsRoute
    data object HRGuard : ToolsRoute
    data object QbLogs : ToolsRoute
    data object AppLogs : ToolsRoute
    data object Servers : ToolsRoute
    data object ServerSettings : ToolsRoute
}

sealed interface SettingsRoute {
    data object Theme : SettingsRoute
    data object AppSettings : SettingsRoute
    data object Servers : SettingsRoute
    data object ServerSettings : SettingsRoute
    data object About : SettingsRoute
}

enum class RootDestination(val rawValue: String, val title: String) {
    OVERVIEW("overview", "数据总览"),
    TORRENTS("torrents", "种子列表"),
    TOOLS_HUB("toolsHub", "工具"),
    SETTINGS_HUB("settingsHub", "设置"),
    TRACKER_DIAGNOSTICS("trackerDiagnostics", "红种诊断"),
    HR_GUARD("hrGuard", "H&R 护航"),
    SERVERS("servers", "服务器管理"),
    SERVER_SETTINGS("serverSettings", "服务器设置"),
    QB_LOGS("qbLogs", "QB 实时日志"),
    APP_LOGS("appLogs", "应用日志"),
    THEME("theme", "主题与背景"),
    SETTINGS("settings", "应用设置"),
    ABOUT("about", "关于");

    val id: String get() = rawValue

    val icon: ImageVector
        get() = when (this) {
            OVERVIEW -> TorrDeckIcons.GridView
            TORRENTS -> TorrDeckIcons.DownloadForOffline
            TOOLS_HUB -> TorrDeckIcons.Build
            SETTINGS_HUB -> TorrDeckIcons.Settings
            TRACKER_DIAGNOSTICS -> StethoscopeIcon
            HR_GUARD -> TorrDeckIcons.Shield
            SERVERS -> TorrDeckIcons.Dns
            SERVER_SETTINGS -> TorrDeckIcons.Tune
            QB_LOGS -> TorrDeckIcons.Terminal
            APP_LOGS -> TorrDeckIcons.FindInPage
            THEME -> TorrDeckIcons.Palette
            SETTINGS -> TorrDeckIcons.Settings
            ABOUT -> TorrDeckIcons.Info
        }
}

data class AppNavigationState(
    val selectedTab: AppTab = AppTab.DATA,
    val dataPath: List<DataRoute> = emptyList(),
    val toolsPath: List<ToolsRoute> = emptyList(),
    val settingsPath: List<SettingsRoute> = emptyList()
) {
    val isViewingOverview: Boolean
        get() = selectedTab == AppTab.DATA && dataPath.isEmpty()

    val isViewingTorrents: Boolean
        get() = selectedTab == AppTab.DATA && dataPath.lastOrNull() == DataRoute.Torrents

    val activeDetailTorrentID: String?
        get() = if (selectedTab == AppTab.DATA) {
            (dataPath.lastOrNull() as? DataRoute.TorrentDetail)?.torrentID
        } else {
            null
        }

    val canPopCurrentTab: Boolean
        get() = when (selectedTab) {
            AppTab.DATA -> dataPath.isNotEmpty()
            AppTab.TOOLS -> toolsPath.isNotEmpty()
            AppTab.SETTINGS -> settingsPath.isNotEmpty()
        }

    val currentDestination: RootDestination
        get() = when (selectedTab) {
            AppTab.DATA -> when (dataPath.lastOrNull()) {
                null -> RootDestination.OVERVIEW
                DataRoute.Torrents, is DataRoute.TorrentDetail -> RootDestination.TORRENTS
                DataRoute.Servers -> RootDestination.SERVERS
                DataRoute.ServerSettings -> RootDestination.SERVER_SETTINGS
            }
            AppTab.TOOLS -> when (toolsPath.lastOrNull()) {
                null -> RootDestination.TOOLS_HUB
                ToolsRoute.TrackerDiagnostics -> RootDestination.TRACKER_DIAGNOSTICS
                ToolsRoute.HRGuard -> RootDestination.HR_GUARD
                ToolsRoute.QbLogs -> RootDestination.QB_LOGS
                ToolsRoute.AppLogs -> RootDestination.APP_LOGS
                ToolsRoute.Servers -> RootDestination.SERVERS
                ToolsRoute.ServerSettings -> RootDestination.SERVER_SETTINGS
            }
            AppTab.SETTINGS -> when (settingsPath.lastOrNull()) {
                null -> RootDestination.SETTINGS_HUB
                SettingsRoute.Theme -> RootDestination.THEME
                SettingsRoute.AppSettings -> RootDestination.SETTINGS
                SettingsRoute.Servers -> RootDestination.SERVERS
                SettingsRoute.ServerSettings -> RootDestination.SERVER_SETTINGS
                SettingsRoute.About -> RootDestination.ABOUT
            }
        }

    fun selectTab(tab: AppTab): AppNavigationState {
        return if (tab == selectedTab) {
            popToRoot(tab)
        } else {
            copy(selectedTab = tab)
        }
    }

    fun popToRoot(tab: AppTab): AppNavigationState = when (tab) {
        AppTab.DATA -> copy(dataPath = emptyList())
        AppTab.TOOLS -> copy(toolsPath = emptyList())
        AppTab.SETTINGS -> copy(settingsPath = emptyList())
    }

    fun popCurrentTab(): AppNavigationState = when (selectedTab) {
        AppTab.DATA -> if (dataPath.isNotEmpty()) copy(dataPath = dataPath.dropLast(1)) else this
        AppTab.TOOLS -> if (toolsPath.isNotEmpty()) copy(toolsPath = toolsPath.dropLast(1)) else this
        AppTab.SETTINGS -> if (settingsPath.isNotEmpty()) copy(settingsPath = settingsPath.dropLast(1)) else this
    }

    fun openOverview(): AppNavigationState = copy(
        selectedTab = AppTab.DATA,
        dataPath = emptyList()
    )

    fun openTorrents(): AppNavigationState = copy(
        selectedTab = AppTab.DATA,
        dataPath = listOf(DataRoute.Torrents)
    )

    fun openTorrentDetail(torrentID: String): AppNavigationState {
        val base = if (dataPath.contains(DataRoute.Torrents)) {
            dataPath.filterNot { it is DataRoute.TorrentDetail }
        } else {
            listOf(DataRoute.Torrents)
        }
        return copy(
            selectedTab = AppTab.DATA,
            dataPath = base + DataRoute.TorrentDetail(torrentID)
        )
    }

    fun clearTorrentDetails(): AppNavigationState = copy(
        dataPath = dataPath.filterNot { it is DataRoute.TorrentDetail }
    )

    fun openTrackerDiagnostics(): AppNavigationState = copy(
        selectedTab = AppTab.TOOLS,
        toolsPath = listOf(ToolsRoute.TrackerDiagnostics)
    )

    fun openHRGuard(): AppNavigationState = copy(
        selectedTab = AppTab.TOOLS,
        toolsPath = listOf(ToolsRoute.HRGuard)
    )

    fun openQbLogs(): AppNavigationState = copy(
        selectedTab = AppTab.TOOLS,
        toolsPath = listOf(ToolsRoute.QbLogs)
    )

    fun openAppLogs(): AppNavigationState = copy(
        selectedTab = AppTab.TOOLS,
        toolsPath = listOf(ToolsRoute.AppLogs)
    )

    fun openTheme(): AppNavigationState = copy(
        selectedTab = AppTab.SETTINGS,
        settingsPath = listOf(SettingsRoute.Theme)
    )

    fun openAppSettings(): AppNavigationState = copy(
        selectedTab = AppTab.SETTINGS,
        settingsPath = listOf(SettingsRoute.AppSettings)
    )

    fun openAbout(): AppNavigationState = copy(
        selectedTab = AppTab.SETTINGS,
        settingsPath = listOf(SettingsRoute.About)
    )

    fun openServersManagement(): AppNavigationState = when (selectedTab) {
        AppTab.DATA -> if (dataPath.lastOrNull() == DataRoute.Servers) this else copy(dataPath = dataPath + DataRoute.Servers)
        AppTab.TOOLS -> if (toolsPath.lastOrNull() == ToolsRoute.Servers) this else copy(toolsPath = toolsPath + ToolsRoute.Servers)
        AppTab.SETTINGS -> if (settingsPath.lastOrNull() == SettingsRoute.Servers) this else copy(settingsPath = settingsPath + SettingsRoute.Servers)
    }

    fun openServerSettings(): AppNavigationState = when (selectedTab) {
        AppTab.DATA -> if (dataPath.lastOrNull() == DataRoute.ServerSettings) this else copy(dataPath = dataPath + DataRoute.ServerSettings)
        AppTab.TOOLS -> if (toolsPath.lastOrNull() == ToolsRoute.ServerSettings) this else copy(toolsPath = toolsPath + ToolsRoute.ServerSettings)
        AppTab.SETTINGS -> if (settingsPath.lastOrNull() == SettingsRoute.ServerSettings) this else copy(settingsPath = settingsPath + SettingsRoute.ServerSettings)
    }
}

data class ToastMessage(
    val id: String = newUuidString(),
    val text: String,
    val isError: Boolean = false
)

sealed class ClipboardPromptState {
    data class SilentChange(val changeCount: Int) : ClipboardPromptState()
    data class Detected(val result: ClipboardDetectionResult) : ClipboardPromptState()
}

data class RewriteBatchResult(
    val updated: Int,
    val skipped: Int,
    val failed: Int
)

data class ServerTorrentCounts(
    val total: Int = 0,
    val downloading: Int = 0,
    val seeding: Int = 0,
    val paused: Int = 0,
    val activeTab: Int = 0,
    val activeTransfer: Int = 0,
    val checking: Int = 0,
    val errored: Int = 0
)

fun interface GeoLookupService {
    suspend fun lookup(ip: String): PeerGeoInfo?
}

@Stable
class AppState(
    val storage: KeyValueStorage,
    val credentialStore: ServerCredentialStoring,
    private val clientFactory: TorrentClientFactory,
    private val networkPathProvider: NetworkPathProviding,
    val geoLookupService: GeoLookupService? = null,
    val customImagesDir: File? = null,
    private val onWidgetSnapshotUpdated: (WidgetDashboardSnapshot) -> Unit = {},
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val clock: () -> Instant = { Instant.now() },
    private val reannounceBeforeDeleteDelayMs: Long = DEFAULT_REANNOUNCE_GRACE_MS,
    val computeDispatcher: CoroutineDispatcher = defaultComputeDispatcher(ioDispatcher),
    private val searchDebounceMs: Long = defaultSearchDebounceMs(ioDispatcher),
    snapshotCacheDir: File? = defaultSnapshotCacheDir(customImagesDir)
) {
    companion object {
        const val MAX_SPEED_SAMPLES = 60
        const val DEFAULT_REANNOUNCE_GRACE_MS = 3_000L
        const val DEFAULT_SEARCH_DEBOUNCE_MS = 100L
        const val SNAPSHOT_SAVE_THROTTLE_MS = 60_000L
        const val MAX_ADAPTIVE_POLLING_DELAY_MS = 30_000L
        private const val TOAST_DURATION_MS = 2600L

        internal fun defaultComputeDispatcher(ioDispatcher: CoroutineDispatcher): CoroutineDispatcher =
            if (ioDispatcher === Dispatchers.IO) Dispatchers.Default else ioDispatcher

        internal fun defaultSearchDebounceMs(ioDispatcher: CoroutineDispatcher): Long =
            if (ioDispatcher === Dispatchers.IO) DEFAULT_SEARCH_DEBOUNCE_MS else 0L

        internal fun defaultSnapshotCacheDir(customImagesDir: File?): File? {
            val dir = customImagesDir ?: return null
            val parent = dir.parentFile ?: return null
            return if (dir.name == "files") File(parent, "cache/torrdeck_snapshots") else null
        }

        internal fun computeNextPollingDelayMs(
            configuredIntervalSeconds: Double,
            lastSyncDurationMs: Long
        ): Long {
            val baseMs = (max(1.0, configuredIntervalSeconds) * 1000.0).toLong()
            if (lastSyncDurationMs <= 0L) return baseMs
            val adaptiveMs = min(lastSyncDurationMs * 2L, MAX_ADAPTIVE_POLLING_DELAY_MS)
            return max(baseMs, adaptiveMs)
        }
    }

    private data class ComputedServerTorrentMeta(
        val counts: ServerTorrentCounts,
        val suspectedRedCount: Int,
        val indexById: Map<String, TorrentItem>
    )

    private data class FilterSortRequest(
        val torrentsByServer: Map<String, List<TorrentItem>>,
        val selectedServerID: String?,
        val searchText: String,
        val statusTab: StatusTabKey,
        val filterState: TorrentFilterState,
        val sortField: TorrentSortField,
        val sortDescending: Boolean,
        val diagnosedIssueIDs: Set<String>,
        val hrRuleIndex: HRGuardEngine.HRRuleIndex,
        val nowEpochSeconds: Long,
        val isSearchChange: Boolean,
        val generation: Long
    )

    private val appInitMonoNs: Long = System.nanoTime()
    private var isInitialized: Boolean = false
    private val loggedColdStartCacheHit = AtomicBoolean(false)
    private val loggedColdStartNetworkFirstSync = AtomicBoolean(false)

    private var activeSnapshotCacheDir: File? = snapshotCacheDir
    private var loadedCacheDirPath: String? = null
    private val networkSyncedServerIDs = ConcurrentHashMap.newKeySet<String>()
    private val cachedSnapshotServerIDs = ConcurrentHashMap.newKeySet<String>()
    private val lastSnapshotSavedEpochMsByServer = ConcurrentHashMap<String, Long>()
    private val dirtySnapshotServerIDs = ConcurrentHashMap.newKeySet<String>()
    private val lastSyncDurationMsByServer = ConcurrentHashMap<String, Long>()
    private val snapshotSaveJobs = ConcurrentHashMap<String, Job>()
    private val refreshGenerationByServer = ConcurrentHashMap<String, AtomicLong>()
    private val mutationGenerationByServer = ConcurrentHashMap<String, AtomicLong>()
    private val serverEpochByServer = ConcurrentHashMap<String, AtomicLong>()
    private val optimisticDirtyServers = ConcurrentHashMap.newKeySet<String>()
    private var snapshotCacheLoadJob: Job? = null
    private var filterSortJob: Job? = null
    private val filterSortGeneration = AtomicLong(0L)
    private var widgetSnapshotJob: Job? = null
    private var activePollingIntervalSeconds: Double? = null
    private val pollingDestinationActiveFlow = MutableStateFlow(true)

    @Volatile
    private var activeServerIdSet: Set<String> = emptySet()

    private fun nextRefreshGeneration(serverId: String): Long =
        refreshGenerationByServer.computeIfAbsent(serverId) { AtomicLong(0L) }.incrementAndGet()

    private fun currentRefreshGeneration(serverId: String): Long =
        refreshGenerationByServer[serverId]?.get() ?: 0L

    private fun nextMutationGeneration(serverId: String): Long =
        mutationGenerationByServer.computeIfAbsent(serverId) { AtomicLong(0L) }.incrementAndGet()

    private fun currentMutationGeneration(serverId: String): Long =
        mutationGenerationByServer[serverId]?.get() ?: 0L

    private fun nextServerEpoch(serverId: String): Long =
        serverEpochByServer.computeIfAbsent(serverId) { AtomicLong(0L) }.incrementAndGet()

    private fun currentServerEpoch(serverId: String): Long =
        serverEpochByServer[serverId]?.get() ?: 0L

    var credentialStoreError by mutableStateOf<String?>(null)
        private set

    private val _serversState = mutableStateOf<List<ServerConfig>>(emptyList())
    var servers: List<ServerConfig>
        get() = _serversState.value
        set(value) {
            _serversState.value = value
            activeServerIdSet = if (value.isEmpty()) {
                emptySet()
            } else {
                value.mapTo(HashSet(value.size)) { it.id }
            }
        }

    private var isApplyingSavedPreset: Boolean = false

    private val _hrRuleIndexState = mutableStateOf(HRGuardEngine.HRRuleIndex.EMPTY)
    val hrRuleIndex: HRGuardEngine.HRRuleIndex
        get() = _hrRuleIndexState.value

    private val _settingsState = mutableStateOf(GlobalSettings())
    var settings: GlobalSettings
        get() = _settingsState.value
        set(value) {
            val prev = _settingsState.value
            val normalizedValue = if (
                !isApplyingSavedPreset &&
                prev.savedFilter != value.savedFilter &&
                prev.savedFilter.activePresetId != null &&
                prev.savedFilter.activePresetId == value.savedFilter.activePresetId
            ) {
                value.copy(savedFilter = value.savedFilter.copy(activePresetId = null))
            } else {
                value
            }
            if (prev == normalizedValue) return
            _settingsState.value = normalizedValue
            val hrRulesChanged = prev.siteHRRules != normalizedValue.siteHRRules
            if (hrRulesChanged) {
                _hrRuleIndexState.value = HRGuardEngine.buildIndex(normalizedValue.siteHRRules)
            }
            if (isInitialized && (
                    prev.savedFilter != normalizedValue.savedFilter ||
                        prev.sortField != normalizedValue.sortField ||
                        prev.sortDescending != normalizedValue.sortDescending ||
                        (hrRulesChanged && normalizedValue.savedFilter.numeric.hrFilterMode != HRFilterMode.ALL)
                    )
            ) {
                scheduleFilterSort(isSearchChange = false)
            }
        }

    private val _selectedServerIDState = mutableStateOf<String?>(null)
    var selectedServerID: String?
        get() = _selectedServerIDState.value
        set(value) {
            if (_selectedServerIDState.value == value) return
            _selectedServerIDState.value = value
            if (isInitialized) {
                scheduleFilterSort(isSearchChange = false)
            }
        }

    var navigation by mutableStateOf(AppNavigationState())
    var navigationResetToken by mutableIntStateOf(0)

    private val _selectedStatusTabState = mutableStateOf(StatusTabKey.ALL)
    var selectedStatusTab: StatusTabKey
        get() = _selectedStatusTabState.value
        set(value) {
            if (_selectedStatusTabState.value == value) return
            _selectedStatusTabState.value = value
            if (isInitialized && !isApplyingSavedPreset && _settingsState.value.savedFilter.activePresetId != null) {
                updateSettings { it.copy(savedFilter = it.savedFilter.copy(activePresetId = null)) }
            } else if (isInitialized) {
                scheduleFilterSort(isSearchChange = false)
            }
        }

    private val _searchTextState = mutableStateOf("")
    var searchText: String
        get() = _searchTextState.value
        set(value) {
            if (_searchTextState.value == value) return
            _searchTextState.value = value
            if (isInitialized) {
                scheduleFilterSort(isSearchChange = true)
            }
        }

    var isTorrentSearchExpanded by mutableStateOf(false)

    val activeDestination: RootDestination
        get() = navigation.currentDestination

    val activeDetailTorrentID: String?
        get() = navigation.activeDetailTorrentID

    val shouldPollCurrentDestination: Boolean
        get() = when (navigation.currentDestination) {
            RootDestination.OVERVIEW,
            RootDestination.TORRENTS -> true
            else -> false
        }

    private val _torrentsByServerState = mutableStateOf<Map<String, List<TorrentItem>>>(emptyMap())
    var torrentsByServer: Map<String, List<TorrentItem>>
        get() = _torrentsByServerState.value
        set(value) {
            val prev = _torrentsByServerState.value
            if (prev === value) return
            _torrentsByServerState.value = value
            syncDerivedServerMetadataAfterDirectSet(prev, value)
            if (isInitialized) {
                val sid = selectedServerID
                val scopeAffected = sid == null || prev[sid] !== value[sid]
                if (scopeAffected) {
                    scheduleFilterSort(isSearchChange = false)
                }
            }
        }

    var serverCountsByServer by mutableStateOf<Map<String, ServerTorrentCounts>>(emptyMap())
        private set

    private var torrentIndexByServer by mutableStateOf<Map<String, Map<String, TorrentItem>>>(emptyMap())

    private val _filteredTorrentsState = mutableStateOf<List<TorrentItem>>(emptyList())
    val filteredTorrents: List<TorrentItem>
        get() = _filteredTorrentsState.value

    var transferStateByServer by mutableStateOf<Map<String, ServerTransferState>>(emptyMap())
    var categoriesByServer by mutableStateOf<Map<String, List<TorrentCategory>>>(emptyMap())
    var tagsByServer by mutableStateOf<Map<String, List<String>>>(emptyMap())
    var connectionStates by mutableStateOf<Map<String, ServerConnectionState>>(emptyMap())
    var activeRouteByServer by mutableStateOf<Map<String, ServerEndpointRoute>>(emptyMap())
    var speedHistoryByServer by mutableStateOf<Map<String, List<SpeedSample>>>(emptyMap())

    var isMultiSelectMode by mutableStateOf(false)
    var selectedTorrentIDs by mutableStateOf<Set<String>>(emptySet())
    var activeToast by mutableStateOf<ToastMessage?>(null)
    var pendingClipboardPrompt by mutableStateOf<ClipboardPromptState?>(null)

    // Tracker Diagnostics state
    var trackerDiagnosticSummary by mutableStateOf<TrackerDiagnosticSummary?>(null)
    var diagnosedIssueByTorrentID by mutableStateOf<Map<String, TorrentTrackerDiagnostic>>(emptyMap())

    private val _diagnosedIssueIDsState = mutableStateOf<Set<String>>(emptySet())
    var diagnosedIssueIDs: Set<String>
        get() = _diagnosedIssueIDsState.value
        set(value) {
            if (_diagnosedIssueIDsState.value == value) return
            _diagnosedIssueIDsState.value = value
            if (isInitialized && settings.savedFilter.onlyTrackerIssues) {
                scheduleFilterSort(isSearchChange = false)
            }
        }
    var isScanningTrackers by mutableStateOf(false)
    var trackerScanMode by mutableStateOf(TrackerScanMode.SMART_FAST)
    var trackerScanProgressCompleted by mutableIntStateOf(0)
    var trackerScanProgressTotal by mutableIntStateOf(0)
    var trackerScanError by mutableStateOf<String?>(null)
    var trackerDiagnosticsServerFilterID by mutableStateOf<String?>(null)

    var suspectedRedCountByServer by mutableStateOf<Map<String, Int>>(emptyMap())
        private set
    private var acknowledgedDiagnosticIssueIDs by mutableStateOf<Set<String>>(emptySet())
    private var hasAcknowledgedDiagnosticsInSession by mutableStateOf(false)
    private var cachedScannedTrackersByTorrentID = mutableMapOf<String, List<TorrentTracker>>()
    private var cachedScannedTorrentIDs = mutableSetOf<String>()
    private var knownAnomalousTorrentIDs = mutableSetOf<String>()
    private var trackerScanJob: Job? = null
    private var trackerSummaryGeneration: Int = 0

    private var lastSeenClipboardToken: Int = -1
    private var lastHandledClipboardDigest: String = ""

    var showAddTorrentSheet by mutableStateOf(false)
    var pendingMagnetOrURLText by mutableStateOf("")
    var pendingTorrentFiles by mutableStateOf<List<TorrentFileUpload>>(emptyList())
    var showPrivacySheet by mutableStateOf(false)
    var viewportWidthDp by mutableStateOf(393f)
    var viewportHeightDp by mutableStateOf(852f)
    var isRegularLayout by mutableStateOf(false)
    var customBackgroundVersion by mutableIntStateOf(0)

    private val clients = mutableMapOf<String, TorrentClientProtocol>()
    private var pollingJob: Job? = null
    private var toastJob: Job? = null
    private val lastSyncErrorByServer = ConcurrentHashMap<String, String>()
    private var lastWidgetReloadInstant: Instant = Instant.EPOCH
    private var lastSpeedHistorySavedInstant: Instant = Instant.EPOCH

    init {
        val loadedServers = try {
            PersistenceService.loadServers(storage, credentialStore)
        } catch (e: CredentialStorageException) {
            val reason = e.message ?: "系统安全凭证库不可用"
            credentialStoreError = reason
            AppLogger.shared.error("Security", "$reason（已暂停自动连接以防使用空密码触发服务器封禁）")
            PersistenceService.loadServerMetadataOnly(storage)
        }
        val loadedSettings = PersistenceService.loadGlobalSettings(storage)
        servers = loadedServers
        settings = loadedSettings

        val loadedHistory = PersistenceService.loadSpeedHistory(storage)
        val now = clock()
        val interval = loadedSettings.pollingIntervalSeconds
        val cleanedHistory = mutableMapOf<String, List<SpeedSample>>()
        for ((id, samples) in loadedHistory) {
            val recent = TorrentEngine.pruneSpeedHistory(
                samples = samples,
                now = now,
                pollingInterval = interval,
                maxSamples = MAX_SPEED_SAMPLES
            )
            if (recent.isNotEmpty()) {
                cleanedHistory[id] = recent
            }
        }
        speedHistoryByServer = cleanedHistory

        val initialServer = loadedServers.firstOrNull { it.isDefault } ?: loadedServers.firstOrNull()
        selectedServerID = initialServer?.id

        val initialConn = mutableMapOf<String, ServerConnectionState>()
        val credErr = credentialStoreError
        for (srv in loadedServers) {
            if (credErr != null) {
                initialConn[srv.id] = ServerConnectionState.Error("安全凭证库不可用")
            } else {
                clients[srv.id] = makeClient(srv)
                initialConn[srv.id] = ServerConnectionState.Idle
            }
        }
        connectionStates = initialConn

        if (!loadedSettings.agreedPrivacyPolicy) {
            showPrivacySheet = true
        }

        if (credErr != null) {
            showToast(credErr, isError = true)
        } else if (loadedServers.isEmpty()) {
            AppLogger.shared.info("App", "TorrDeck 启动完成，尚未配置下载服务器")
        } else {
            AppLogger.shared.info("App", "TorrDeck 启动完成，已加载 ${loadedServers.count()} 台服务器")
        }

        syncWidgetSnapshot(forceReload = false)
        isInitialized = true
        activeSnapshotCacheDir?.let { dir ->
            if (loadedServers.isNotEmpty() && credErr == null) {
                loadCachedSnapshotsAsync(dir)
            }
        }
    }

    fun attachSnapshotCacheDir(dir: File?) {
        if (dir == null) return
        val normalizedPath = dir.absolutePath
        if (loadedCacheDirPath == normalizedPath) return
        activeSnapshotCacheDir = dir
        if (servers.isNotEmpty() && credentialStoreError == null && networkSyncedServerIDs.size < servers.size) {
            loadCachedSnapshotsAsync(dir)
        } else {
            loadedCacheDirPath = normalizedPath
        }
    }

    fun isShowingCachedSnapshot(serverId: String): Boolean = serverId in cachedSnapshotServerIDs

    fun findTorrentById(torrentId: String): TorrentItem? {
        val sep = torrentId.indexOf("::")
        if (sep > 0) {
            val sid = torrentId.substring(0, sep)
            torrentIndexByServer[sid]?.get(torrentId)?.let { return it }
        }
        for (map in torrentIndexByServer.values) {
            map[torrentId]?.let { return it }
        }
        return null
    }

    private fun computeServerTorrentMeta(torrents: List<TorrentItem>): ComputedServerTorrentMeta {
        if (torrents.isEmpty()) {
            return ComputedServerTorrentMeta(
                counts = ServerTorrentCounts(),
                suspectedRedCount = 0,
                indexById = emptyMap()
            )
        }
        var downloading = 0
        var seeding = 0
        var paused = 0
        var activeTab = 0
        var activeTransfer = 0
        var checking = 0
        var errored = 0
        var suspectedRed = 0
        val index = HashMap<String, TorrentItem>(max(16, (torrents.size * 4) / 3 + 1))
        for (t in torrents) {
            index[t.id] = t
            val st = t.state
            if (st.isDownloadingGroup) downloading += 1
            if (st.isSeedingGroup) seeding += 1
            if (st.isPausedGroup) paused += 1
            if (st.isActiveTransfer) {
                activeTransfer += 1
                activeTab += 1
            } else if (t.dlSpeed > 0L || t.upSpeed > 0L) {
                activeTab += 1
            }
            if (st.isCheckingGroup) checking += 1
            if (st.isErroredGroup) errored += 1
            if (TrackerDiagnosticsEngine.isSuspectedAnomaly(t)) suspectedRed += 1
        }
        return ComputedServerTorrentMeta(
            counts = ServerTorrentCounts(
                total = torrents.size,
                downloading = downloading,
                seeding = seeding,
                paused = paused,
                activeTab = activeTab,
                activeTransfer = activeTransfer,
                checking = checking,
                errored = errored
            ),
            suspectedRedCount = suspectedRed,
            indexById = index
        )
    }

    private fun syncDerivedServerMetadataAfterDirectSet(
        prev: Map<String, List<TorrentItem>>,
        next: Map<String, List<TorrentItem>>
    ) {
        if (next.isEmpty()) {
            if (serverCountsByServer.isNotEmpty()) serverCountsByServer = emptyMap()
            if (torrentIndexByServer.isNotEmpty()) torrentIndexByServer = emptyMap()
            if (suspectedRedCountByServer.isNotEmpty()) suspectedRedCountByServer = emptyMap()
            return
        }
        val nextCounts = LinkedHashMap<String, ServerTorrentCounts>(next.size)
        val nextIndex = LinkedHashMap<String, Map<String, TorrentItem>>(next.size)
        val nextSuspected = LinkedHashMap<String, Int>(next.size)
        val existingCounts = serverCountsByServer
        val existingIndex = torrentIndexByServer
        val existingSuspected = suspectedRedCountByServer
        for ((sid, list) in next) {
            if (prev[sid] === list && sid in existingCounts && sid in existingIndex && sid in existingSuspected) {
                nextCounts[sid] = existingCounts.getValue(sid)
                nextIndex[sid] = existingIndex.getValue(sid)
                nextSuspected[sid] = existingSuspected.getValue(sid)
            } else {
                val meta = computeServerTorrentMeta(list)
                nextCounts[sid] = meta.counts
                nextIndex[sid] = meta.indexById
                nextSuspected[sid] = meta.suspectedRedCount
            }
        }
        serverCountsByServer = nextCounts
        torrentIndexByServer = nextIndex
        suspectedRedCountByServer = nextSuspected
    }

    private fun installServerTorrents(
        serverId: String,
        torrents: List<TorrentItem>,
        meta: ComputedServerTorrentMeta,
        updateSuspectedCount: Boolean = true
    ) {
        _torrentsByServerState.value = _torrentsByServerState.value + (serverId to torrents)
        serverCountsByServer = serverCountsByServer + (serverId to meta.counts)
        torrentIndexByServer = torrentIndexByServer + (serverId to meta.indexById)
        if (updateSuspectedCount) {
            suspectedRedCountByServer = suspectedRedCountByServer + (serverId to meta.suspectedRedCount)
        }
        if (isInitialized && (selectedServerID == null || selectedServerID == serverId)) {
            scheduleFilterSort(isSearchChange = false)
        }
    }

    private fun scheduleFilterSort(isSearchChange: Boolean) {
        val gen = filterSortGeneration.incrementAndGet()
        val req = FilterSortRequest(
            torrentsByServer = _torrentsByServerState.value,
            selectedServerID = _selectedServerIDState.value,
            searchText = _searchTextState.value,
            statusTab = _selectedStatusTabState.value,
            filterState = _settingsState.value.savedFilter,
            sortField = _settingsState.value.sortField,
            sortDescending = _settingsState.value.sortDescending,
            diagnosedIssueIDs = _diagnosedIssueIDsState.value,
            hrRuleIndex = _hrRuleIndexState.value,
            nowEpochSeconds = clock().epochSecond,
            isSearchChange = isSearchChange,
            generation = gen
        )
        filterSortJob?.cancel()
        filterSortJob = scope.launch {
            if (req.isSearchChange && searchDebounceMs > 0L && req.searchText.isNotBlank()) {
                delay(searchDebounceMs)
            }
            val startNs = System.nanoTime()
            val (inputSize, result) = withContext(computeDispatcher) {
                val input: List<TorrentItem> = if (req.selectedServerID != null) {
                    req.torrentsByServer[req.selectedServerID].orEmpty()
                } else if (req.torrentsByServer.size == 1) {
                    req.torrentsByServer.values.first()
                } else {
                    val totalSize = req.torrentsByServer.values.sumOf { it.size }
                    ArrayList<TorrentItem>(totalSize).apply {
                        for (list in req.torrentsByServer.values) {
                            addAll(list)
                        }
                    }
                }
                if (input.isEmpty()) {
                    0 to emptyList()
                } else {
                    val filtered = TorrentEngine.filter(
                        torrents = input,
                        searchText = req.searchText,
                        statusTab = req.statusTab,
                        filterState = req.filterState,
                        diagnosedIssueIDs = req.diagnosedIssueIDs,
                        hrIndex = req.hrRuleIndex,
                        nowEpochSeconds = req.nowEpochSeconds,
                        isTransmission = null
                    )
                    val sorted = TorrentEngine.sort(
                        torrents = filtered,
                        field = req.sortField,
                        descending = req.sortDescending
                    )
                    input.size to sorted
                }
            }
            if (gen != filterSortGeneration.get()) return@launch
            _filteredTorrentsState.value = result
            val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
            if (inputSize >= 100 || elapsedMs >= 5L) {
                TorrDeckPerfLog.i(
                    "filter_sort input=$inputSize output=${result.size} hasQuery=${req.searchText.isNotBlank()} sort=${req.sortField.rawValue} desc=${req.sortDescending} ms=$elapsedMs"
                )
            }
        }
    }

    private fun loadCachedSnapshotsAsync(dir: File) {
        loadedCacheDirPath = dir.absolutePath
        val serverSnapshot = servers
        val loadStartEpochByServer = serverSnapshot.associate { it.id to currentServerEpoch(it.id) }
        snapshotCacheLoadJob?.cancel()
        snapshotCacheLoadJob = scope.launch {
            val startNs = System.nanoTime()
            val loaded = withContext(ioDispatcher) {
                val validIds = serverSnapshot.mapTo(mutableSetOf()) { it.id }
                TorrentSnapshotCache.pruneSnapshots(dir, validIds)
                coroutineScope {
                    serverSnapshot.map { srv ->
                        async {
                            val snap = TorrentSnapshotCache.loadSnapshot(dir, srv.id) ?: return@async null
                            if (snap.serverType != srv.type) {
                                TorrentSnapshotCache.deleteSnapshot(dir, srv.id)
                                return@async null
                            }
                            snap to computeServerTorrentMeta(snap.torrents)
                        }
                    }.awaitAll().filterNotNull()
                }
            }
            if (loaded.isEmpty()) return@launch
            var appliedServers = 0
            var appliedTorrents = 0
            for ((snap, meta) in loaded) {
                if (snap.serverId in networkSyncedServerIDs) continue
                val currentSrv = servers.firstOrNull { it.id == snap.serverId } ?: continue
                if (currentSrv.type != snap.serverType) continue
                if (currentServerEpoch(snap.serverId) != loadStartEpochByServer[snap.serverId]) continue
                installServerTorrents(snap.serverId, snap.torrents, meta)
                if (snap.serverId !in transferStateByServer) {
                    transferStateByServer = transferStateByServer + (snap.serverId to snap.transferState)
                }
                if (snap.serverId !in categoriesByServer && snap.categories.isNotEmpty()) {
                    categoriesByServer = categoriesByServer + (snap.serverId to snap.categories)
                }
                if (snap.serverId !in tagsByServer && snap.tags.isNotEmpty()) {
                    tagsByServer = tagsByServer + (snap.serverId to snap.tags)
                }
                cachedSnapshotServerIDs.add(snap.serverId)
                appliedServers += 1
                appliedTorrents += snap.torrents.size
            }
            if (appliedServers > 0) {
                val loadMs = (System.nanoTime() - startNs) / 1_000_000L
                TorrDeckPerfLog.i("snapshot_cache op=load servers=$appliedServers torrents=$appliedTorrents ms=$loadMs")
                if (appliedTorrents > 0 && loggedColdStartCacheHit.compareAndSet(false, true)) {
                    val coldMs = (System.nanoTime() - appInitMonoNs) / 1_000_000L
                    TorrDeckPerfLog.i("cold_start source=cache_hit ms=$coldMs servers=$appliedServers torrents=$appliedTorrents")
                }
            }
        }
    }

    private fun scheduleSnapshotSave(
        server: ServerConfig,
        version: String,
        force: Boolean = false
    ) {
        val dir = activeSnapshotCacheDir ?: return
        if (servers.none { it.id == server.id }) return
        val nowMs = clock().toEpochMilli()
        val lastSaved = lastSnapshotSavedEpochMsByServer[server.id] ?: Long.MIN_VALUE
        if (!force && lastSaved != Long.MIN_VALUE && (nowMs - lastSaved) < SNAPSHOT_SAVE_THROTTLE_MS) {
            dirtySnapshotServerIDs.add(server.id)
            return
        }
        dirtySnapshotServerIDs.remove(server.id)
        lastSnapshotSavedEpochMsByServer[server.id] = nowMs
        val saveServerEpoch = currentServerEpoch(server.id)
        val snap = TorrentSnapshotCache.ServerSnapshot(
            serverId = server.id,
            serverType = server.type,
            savedAtEpochMs = nowMs,
            version = version,
            transferState = transferStateByServer[server.id] ?: ServerTransferState(),
            categories = categoriesByServer[server.id].orEmpty(),
            tags = tagsByServer[server.id].orEmpty(),
            torrents = torrentsByServer[server.id].orEmpty()
        )
        snapshotSaveJobs[server.id]?.cancel()
        snapshotSaveJobs[server.id] = scope.launch(ioDispatcher) {
            val startNs = System.nanoTime()
            val bytes = TorrentSnapshotCache.saveSnapshot(
                cacheDir = dir,
                snapshot = snap,
                shouldCommit = {
                    isActive &&
                        currentServerEpoch(server.id) == saveServerEpoch &&
                        server.id in activeServerIdSet
                }
            )
            val saveMs = (System.nanoTime() - startNs) / 1_000_000L
            if (bytes >= 0L) {
                TorrDeckPerfLog.i("snapshot_cache op=save torrents=${snap.torrents.size} bytes=$bytes ms=$saveMs")
            }
        }
    }

    private fun flushDirtySnapshots() {
        if (activeSnapshotCacheDir == null || dirtySnapshotServerIDs.isEmpty()) return
        val toFlush = dirtySnapshotServerIDs.toList()
        for (sid in toFlush) {
            val srv = servers.firstOrNull { it.id == sid } ?: continue
            val ver = (connectionStates[sid] as? ServerConnectionState.Connected)?.version.orEmpty()
            scheduleSnapshotSave(server = srv, version = ver, force = true)
        }
    }

    // MARK: - Layout Metrics

    val mainBackgroundAspectRatio: Float
        get() = max(0.3f, min(2.5f, viewportWidthDp / max(1f, viewportHeightDp)))

    // MARK: - Client & Navigation Helpers

    fun makeClient(server: ServerConfig): TorrentClientProtocol =
        clientFactory.create(server, networkPathProvider)

    fun client(serverID: String): TorrentClientProtocol? {
        clients[serverID]?.let { return it }
        val srv = servers.firstOrNull { it.id == serverID } ?: return null
        return makeClient(srv).also { created ->
            clients[serverID] = created
        }
    }

    private fun updateNavigation(transform: (AppNavigationState) -> AppNavigationState) {
        val wasViewingTorrents = navigation.isViewingTorrents
        val next = transform(navigation)
        navigation = next
        pollingDestinationActiveFlow.value = shouldPollCurrentDestination
        if (wasViewingTorrents && !next.isViewingTorrents) {
            exitMultiSelect()
            isTorrentSearchExpanded = false
        }
    }

    fun selectTab(tab: AppTab) {
        val wasSame = navigation.selectedTab == tab
        updateNavigation { it.selectTab(tab) }
        if (wasSame && tab == AppTab.DATA) {
            exitMultiSelect()
            isTorrentSearchExpanded = false
            navigationResetToken += 1
        }
    }

    fun popTabToRoot(tab: AppTab) {
        updateNavigation { it.popToRoot(tab) }
        if (tab == AppTab.DATA) {
            exitMultiSelect()
            isTorrentSearchExpanded = false
        }
        navigationResetToken += 1
    }

    fun popBack(): Boolean {
        if (!navigation.canPopCurrentTab) return false
        updateNavigation { it.popCurrentTab() }
        return true
    }

    fun popToRoot() {
        popTabToRoot(navigation.selectedTab)
    }

    fun openOverview() {
        updateNavigation { it.openOverview() }
        navigationResetToken += 1
    }

    fun openTorrents() {
        updateNavigation { it.openTorrents() }
        navigationResetToken += 1
    }

    fun openTorrentDetail(torrentID: String) {
        updateNavigation { it.openTorrentDetail(torrentID) }
    }

    fun openDetail(torrentID: String) {
        openTorrentDetail(torrentID)
    }

    fun closeDetail() {
        clearTorrentDetailsIfNeeded()
    }

    fun clearTorrentDetailsIfNeeded() {
        updateNavigation { it.clearTorrentDetails() }
    }

    fun selectServer(serverID: String?) {
        selectedServerID = serverID
        clearTorrentDetailsIfNeeded()
    }

    fun openServersManagement() {
        updateNavigation { it.openServersManagement() }
    }

    fun openServerSettings(forServer: ServerConfig? = null) {
        if (forServer != null) {
            selectedServerID = forServer.id
        }
        updateNavigation { it.openServerSettings() }
    }

    fun openQbLogs() {
        updateNavigation { it.openQbLogs() }
    }

    fun openAppLogs() {
        updateNavigation { it.openAppLogs() }
    }

    fun openThemeSettings() {
        updateNavigation { it.openTheme() }
    }

    fun openAppSettings() {
        updateNavigation { it.openAppSettings() }
    }

    fun openAbout() {
        updateNavigation { it.openAbout() }
    }

    fun navigateToHRGuard() {
        updateNavigation { it.openHRGuard() }
        navigationResetToken += 1
    }

    fun selectDestination(destination: RootDestination) {
        when (destination) {
            RootDestination.OVERVIEW -> openOverview()
            RootDestination.TORRENTS -> openTorrents()
            RootDestination.TOOLS_HUB -> {
                updateNavigation { it.copy(selectedTab = AppTab.TOOLS, toolsPath = emptyList()) }
                navigationResetToken += 1
            }
            RootDestination.SETTINGS_HUB -> {
                updateNavigation { it.copy(selectedTab = AppTab.SETTINGS, settingsPath = emptyList()) }
                navigationResetToken += 1
            }
            RootDestination.TRACKER_DIAGNOSTICS -> {
                updateNavigation { it.openTrackerDiagnostics() }
                navigationResetToken += 1
            }
            RootDestination.HR_GUARD -> navigateToHRGuard()
            RootDestination.SERVERS -> openServersManagement()
            RootDestination.SERVER_SETTINGS -> openServerSettings()
            RootDestination.QB_LOGS -> openQbLogs()
            RootDestination.APP_LOGS -> openAppLogs()
            RootDestination.THEME -> openThemeSettings()
            RootDestination.SETTINGS -> openAppSettings()
            RootDestination.ABOUT -> openAbout()
        }
    }

    fun openServerTorrents(server: ServerConfig?, reset: Boolean = false) {
        exitMultiSelect()
        selectedServerID = server?.id
        updateNavigation { it.openTorrents() }
        navigationResetToken += 1
        refreshAfterServerSwitch(server = server, reset = reset)
    }

    fun selectServerAndRefresh(server: ServerConfig?, reset: Boolean = false) {
        selectServer(server?.id)
        refreshAfterServerSwitch(server = server, reset = reset)
    }

    private fun refreshAfterServerSwitch(server: ServerConfig?, reset: Boolean) {
        val switchStartNs = System.nanoTime()
        scope.launch {
            if (server != null) {
                refreshServer(server, reset = reset)
            } else {
                refreshAllServers(reset = reset, includeAllServers = true)
            }
            val switchMs = (System.nanoTime() - switchStartNs) / 1_000_000L
            val count = if (server != null) {
                serverCountsByServer[server.id]?.total ?: 0
            } else {
                totalTorrentCount
            }
            TorrDeckPerfLog.i(
                "switch_server target=${if (server != null) "single" else "all"} reset=$reset ms=$switchMs torrents=$count"
            )
        }
    }

    // MARK: - Derived Collections (cached via derivedStateOf to avoid recomputing on every recomposition)

    val activeServer: ServerConfig? by derivedStateOf {
        val sid = selectedServerID ?: return@derivedStateOf null
        servers.firstOrNull { it.id == sid }
    }

    val allTorrents: List<TorrentItem> by derivedStateOf {
        torrentsByServer.values.flatten()
    }

    val totalTorrentCount: Int by derivedStateOf {
        var total = 0
        for (c in serverCountsByServer.values) {
            total += c.total
        }
        total
    }

    val totalActiveTransferCount: Int by derivedStateOf {
        var active = 0
        for (c in serverCountsByServer.values) {
            active += c.activeTransfer
        }
        active
    }

    val scopedTorrentCount: Int by derivedStateOf {
        val sid = selectedServerID
        if (sid != null) {
            serverCountsByServer[sid]?.total ?: 0
        } else {
            totalTorrentCount
        }
    }

    val scopedTorrents: List<TorrentItem> by derivedStateOf {
        val sid = selectedServerID
        if (sid != null) {
            torrentsByServer[sid].orEmpty()
        } else {
            allTorrents
        }
    }

    /** O(1) / O(S) status tab counts backed by precomputed per-server ServerTorrentCounts. */
    val statusTabCounts: Map<StatusTabKey, Int> by derivedStateOf {
        val sid = selectedServerID
        if (sid != null) {
            val c = serverCountsByServer[sid] ?: ServerTorrentCounts()
            mapOf(
                StatusTabKey.ALL to c.total,
                StatusTabKey.DOWNLOADING to c.downloading,
                StatusTabKey.SEEDING to c.seeding,
                StatusTabKey.PAUSED to c.paused,
                StatusTabKey.ACTIVE to c.activeTab,
                StatusTabKey.CHECKING to c.checking,
                StatusTabKey.ERRORED to c.errored
            )
        } else {
            var total = 0
            var downloading = 0
            var seeding = 0
            var paused = 0
            var active = 0
            var checking = 0
            var errored = 0
            for (c in serverCountsByServer.values) {
                total += c.total
                downloading += c.downloading
                seeding += c.seeding
                paused += c.paused
                active += c.activeTab
                checking += c.checking
                errored += c.errored
            }
            mapOf(
                StatusTabKey.ALL to total,
                StatusTabKey.DOWNLOADING to downloading,
                StatusTabKey.SEEDING to seeding,
                StatusTabKey.PAUSED to paused,
                StatusTabKey.ACTIVE to active,
                StatusTabKey.CHECKING to checking,
                StatusTabKey.ERRORED to errored
            )
        }
    }

    val allServersTransferState: ServerTransferState by derivedStateOf {
        TorrentEngine.aggregateTransferStates(
            servers.mapNotNull { transferStateByServer[it.id] }
        )
    }

    val aggregatedTransferState: ServerTransferState by derivedStateOf {
        val targets = if (selectedServerID != null) {
            listOfNotNull(selectedServerID)
        } else {
            servers.map { it.id }
        }
        TorrentEngine.aggregateTransferStates(
            targets.mapNotNull { transferStateByServer[it] }
        )
    }

    val connectedServerCount: Int by derivedStateOf {
        servers.count { connectionStates[it.id]?.isConnected == true }
    }

    val scopedCategories: List<TorrentCategory> by derivedStateOf {
        val sid = selectedServerID
        if (sid != null) {
            categoriesByServer[sid].orEmpty()
        } else {
            val seen = mutableSetOf<String>()
            categoriesByServer.values.flatten().filter { seen.add(it.name) }
        }
    }

    val scopedTags: List<String> by derivedStateOf {
        val sid = selectedServerID
        if (sid != null) {
            tagsByServer[sid].orEmpty()
        } else {
            tagsByServer.values.flatten().toSet().sorted()
        }
    }

    val scopedSavePaths: List<String> by derivedStateOf {
        scopedTorrents.map { it.savePath }.filter { it.isNotEmpty() }.toSet().sorted()
    }

    val selectedTorrents: List<TorrentItem> by derivedStateOf {
        scopedTorrents.filter { it.id in selectedTorrentIDs }
    }

    val selectedTorrentsTotalSize: Long by derivedStateOf {
        selectedTorrents.sumOf { max(0L, it.size) }
    }

    // MARK: - Polling & Sync

    fun startPolling(forceRestart: Boolean = false) {
        val desiredInterval = max(1.0, settings.pollingIntervalSeconds)
        if (!forceRestart && pollingJob?.isActive == true && activePollingIntervalSeconds == desiredInterval) {
            return
        }
        val wasRunning = pollingJob?.isActive == true
        pollingJob?.cancel()
        activePollingIntervalSeconds = desiredInterval
        pollingDestinationActiveFlow.value = shouldPollCurrentDestination
        if (!wasRunning && servers.isNotEmpty()) {
            AppLogger.shared.debug(
                "Polling",
                "启动自动轮询 (间隔 ${desiredInterval.toInt()}s)"
            )
        }
        pollingJob = scope.launch {
            while (isActive) {
                if (!shouldPollCurrentDestination) {
                    pollingDestinationActiveFlow.first { it }
                }
                val polledServerIds = refreshAllServersReturningTargets(reset = false)
                val maxSyncDurationMs = polledServerIds.maxOfOrNull { lastSyncDurationMsByServer[it] ?: 0L } ?: 0L
                val delayMs = computeNextPollingDelayMs(
                    configuredIntervalSeconds = settings.pollingIntervalSeconds,
                    lastSyncDurationMs = maxSyncDurationMs
                )
                delay(delayMs)
            }
        }
    }

    fun stopPolling() {
        if (pollingJob != null) {
            AppLogger.shared.debug("Polling", "暂停自动轮询")
        }
        pollingJob?.cancel()
        pollingJob = null
        activePollingIntervalSeconds = null
        PersistenceService.saveSpeedHistory(speedHistoryByServer, storage)
        lastSpeedHistorySavedInstant = clock()
        flushDirtySnapshots()
        syncWidgetSnapshot(forceReload = true)
    }

    suspend fun refreshAllServersForWidget() {
        refreshAllServers(reset = false, includeAllServers = true)
        syncWidgetSnapshot(forceReload = true)
    }

    fun syncWidgetSnapshot(forceReload: Boolean = false) {
        val now = clock()
        val elapsedSec = (now.toEpochMilli() - lastWidgetReloadInstant.toEpochMilli()) / 1000.0
        if (!forceReload && lastWidgetReloadInstant != Instant.EPOCH && elapsedSec < 15.0) {
            return
        }
        lastWidgetReloadInstant = now
        val serversSnap = servers
        val torrentsSnap = torrentsByServer
        val transferSnap = transferStateByServer
        val connSnap = connectionStates
        val accentHex = settings.themeAccentHex

        if (computeDispatcher === Dispatchers.Default) {
            widgetSnapshotJob?.cancel()
            widgetSnapshotJob = scope.launch {
                val snapshot = withContext(computeDispatcher) {
                    WidgetSnapshotBuilder.buildSnapshot(
                        servers = serversSnap,
                        torrentsByServer = torrentsSnap,
                        transferStateByServer = transferSnap,
                        connectionStates = connSnap,
                        accentHex = accentHex,
                        now = now
                    )
                }
                onWidgetSnapshotUpdated(snapshot)
            }
        } else {
            val snapshot = WidgetSnapshotBuilder.buildSnapshot(
                servers = serversSnap,
                torrentsByServer = torrentsSnap,
                transferStateByServer = transferSnap,
                connectionStates = connSnap,
                accentHex = accentHex,
                now = now
            )
            onWidgetSnapshotUpdated(snapshot)
        }
    }

    suspend fun refreshAllServers(reset: Boolean = true, includeAllServers: Boolean = false) {
        refreshAllServersReturningTargets(reset = reset, includeAllServers = includeAllServers)
    }

    private suspend fun refreshAllServersReturningTargets(
        reset: Boolean = true,
        includeAllServers: Boolean = false
    ): List<String> {
        if (servers.isEmpty()) return emptyList()
        val sid = selectedServerID
        val targetServers: List<ServerConfig> = if (
            !includeAllServers &&
            !navigation.isViewingOverview &&
            sid != null
        ) {
            servers.firstOrNull { it.id == sid }?.let { listOf(it) } ?: servers
        } else {
            servers
        }

        coroutineScope {
            targetServers.map { srv ->
                async { refreshServer(srv, reset = reset) }
            }.awaitAll()
        }
        return targetServers.map { it.id }
    }

    suspend fun refreshServer(server: ServerConfig, reset: Boolean = false) {
        if (servers.none { it.id == server.id }) return
        val cli = client(server.id) ?: return
        val credErr = credentialStoreError
        if (credErr != null) {
            connectionStates = connectionStates + (server.id to ServerConnectionState.Error("安全凭证库不可用"))
            return
        }
        val syncStartServerEpoch = currentServerEpoch(server.id)
        val syncStartMutationGen = currentMutationGeneration(server.id)
        val currentState = connectionStates[server.id]
        val wasConnected = currentState?.isConnected == true
        val prevCount = serverCountsByServer[server.id]?.total
        if (reset || currentState == null || currentState == ServerConnectionState.Idle) {
            connectionStates = connectionStates + (server.id to ServerConnectionState.Connecting)
        }

        val syncStartNs = System.nanoTime()
        try {
            val result = cli.syncMaindata(reset = reset)
            if (servers.none { it.id == server.id } ||
                currentServerEpoch(server.id) != syncStartServerEpoch ||
                clients[server.id] !== cli
            ) {
                return
            }
            if (currentMutationGeneration(server.id) != syncStartMutationGen) {
                return
            }

            val wallSyncMs = max(0L, (System.nanoTime() - syncStartNs) / 1_000_000L)
            val effectiveSyncMs = result.perfMetrics?.totalMs?.takeIf { it > 0L } ?: wallSyncMs
            lastSyncDurationMsByServer[server.id] = effectiveSyncMs

            val hadNetworkSync = server.id in networkSyncedServerIDs
            networkSyncedServerIDs.add(server.id)
            val hadCache = cachedSnapshotServerIDs.remove(server.id)
            val isOptimisticDirty = server.id in optimisticDirtyServers
            val shouldApplyTorrents = reset ||
                result.fullUpdate ||
                result.torrentsChanged ||
                isOptimisticDirty ||
                !hadNetworkSync ||
                torrentsByServer[server.id] == null

            if (shouldApplyTorrents) {
                val applyRefreshGen = nextRefreshGeneration(server.id)
                val incomingTorrents = result.torrents
                val meta = withContext(computeDispatcher) {
                    computeServerTorrentMeta(incomingTorrents)
                }
                if (servers.none { it.id == server.id } ||
                    currentServerEpoch(server.id) != syncStartServerEpoch ||
                    clients[server.id] !== cli
                ) {
                    return
                }
                if (currentMutationGeneration(server.id) != syncStartMutationGen) {
                    return
                }
                if (currentRefreshGeneration(server.id) != applyRefreshGen) {
                    return
                }
                optimisticDirtyServers.remove(server.id)
                installServerTorrents(server.id, incomingTorrents, meta)
            }

            if (transferStateByServer[server.id] != result.transferState) {
                transferStateByServer = transferStateByServer + (server.id to result.transferState)
            }

            val now = clock()
            val sample = SpeedSample(
                timestamp = now,
                downloadSpeed = result.transferState.dlInfoSpeed,
                uploadSpeed = result.transferState.upInfoSpeed
            )
            val updatedHistory = TorrentEngine.recordSpeedSample(
                sample = sample,
                history = speedHistoryByServer[server.id].orEmpty(),
                pollingInterval = settings.pollingIntervalSeconds,
                maxSamples = MAX_SPEED_SAMPLES
            )
            speedHistoryByServer = speedHistoryByServer + (server.id to updatedHistory)

            val elapsedSinceSave = (now.toEpochMilli() - lastSpeedHistorySavedInstant.toEpochMilli()) / 1000.0
            if (elapsedSinceSave >= 15.0) {
                lastSpeedHistorySavedInstant = now
                PersistenceService.saveSpeedHistory(speedHistoryByServer, storage)
            }

            if (categoriesByServer[server.id] != result.categories) {
                categoriesByServer = categoriesByServer + (server.id to result.categories)
            }
            if (tagsByServer[server.id] != result.tags) {
                tagsByServer = tagsByServer + (server.id to result.tags)
            }
            val nextConn = ServerConnectionState.Connected(result.version)
            if (connectionStates[server.id] != nextConn) {
                connectionStates = connectionStates + (server.id to nextConn)
            }
            if (activeRouteByServer[server.id] != result.activeRoute) {
                activeRouteByServer = activeRouteByServer + (server.id to result.activeRoute)
            }
            lastSyncErrorByServer.remove(server.id)

            if (loggedColdStartNetworkFirstSync.compareAndSet(false, true)) {
                val coldMs = (System.nanoTime() - appInitMonoNs) / 1_000_000L
                TorrDeckPerfLog.i(
                    "cold_start source=network_first_sync ms=$coldMs syncMs=$effectiveSyncMs torrents=${result.torrents.size} changed=$shouldApplyTorrents hadCache=$hadCache"
                )
            }

            val hasSavedSnapshot = lastSnapshotSavedEpochMsByServer.containsKey(server.id)
            val shouldScheduleSave = if (!hasSavedSnapshot) {
                shouldApplyTorrents
            } else {
                result.fullUpdate || result.torrentsChanged
            }
            if (shouldScheduleSave) {
                scheduleSnapshotSave(server = server, version = result.version, force = false)
            }

            syncWidgetSnapshot(forceReload = reset || !wasConnected)

            val newCount = serverCountsByServer[server.id]?.total ?: result.torrents.size
            if (reset || !wasConnected) {
                val verLabel = result.version.ifEmpty { server.type.displayName }
                AppLogger.shared.info("Sync[${server.name}]", "已连接 $verLabel，同步 $newCount 个种子")
            } else if (prevCount != null && prevCount != newCount) {
                AppLogger.shared.debug("Sync[${server.name}]", "种子列表变更: $prevCount -> $newCount")
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            if (servers.none { it.id == server.id } ||
                currentServerEpoch(server.id) != syncStartServerEpoch ||
                clients[server.id] !== cli
            ) {
                return
            }
            val wallSyncMs = max(0L, (System.nanoTime() - syncStartNs) / 1_000_000L)
            lastSyncDurationMsByServer[server.id] = wallSyncMs
            val msg = e.message ?: "同步失败"
            connectionStates = connectionStates + (server.id to ServerConnectionState.Error(msg))
            syncWidgetSnapshot(forceReload = reset || wasConnected)
            if (reset || lastSyncErrorByServer[server.id] != msg) {
                lastSyncErrorByServer[server.id] = msg
                AppLogger.shared.error("Sync[${server.name}]", msg)
            }
        }
    }

    // MARK: - Server CRUD & Reorder

    fun saveServer(server: ServerConfig) {
        val previousServer = servers.firstOrNull { it.id == server.id }
        val isUpdate = previousServer != null
        val mutable = servers.toMutableList()
        val idx = mutable.indexOfFirst { it.id == server.id }
        val savedServer: ServerConfig
        if (idx >= 0) {
            mutable[idx] = server
            savedServer = server
        } else {
            val isFirst = mutable.isEmpty()
            savedServer = server.copy(
                sortOrder = mutable.size,
                isDefault = if (isFirst) true else server.isDefault
            )
            if (isFirst) {
                selectedServerID = savedServer.id
            }
            mutable.add(savedServer)
        }
        val finalized = if (savedServer.isDefault) {
            mutable.map { it.copy(isDefault = (it.id == savedServer.id)) }
        } else {
            mutable
        }
        try {
            PersistenceService.saveServers(finalized, storage, credentialStore)
        } catch (e: CredentialStorageException) {
            val msg = e.message ?: "写入系统安全凭证库失败"
            credentialStoreError = msg
            AppLogger.shared.error("Security", "保存服务器「${savedServer.name}」凭证失败: $msg")
            showToast("保存失败: $msg", isError = true)
            return
        }
        credentialStoreError = null
        servers = finalized
        nextServerEpoch(savedServer.id)
        clients.put(savedServer.id, makeClient(savedServer))?.close()
        if (previousServer != null) {
            snapshotSaveJobs.remove(savedServer.id)?.cancel()
            cachedSnapshotServerIDs.remove(savedServer.id)
            networkSyncedServerIDs.remove(savedServer.id)
            dirtySnapshotServerIDs.remove(savedServer.id)
            lastSnapshotSavedEpochMsByServer.remove(savedServer.id)
            optimisticDirtyServers.remove(savedServer.id)
            val endpointOrTypeChanged = previousServer.url != savedServer.url ||
                previousServer.localURL != savedServer.localURL ||
                previousServer.type != savedServer.type
            if (endpointOrTypeChanged) {
                torrentsByServer = torrentsByServer - savedServer.id
                suspectedRedCountByServer = suspectedRedCountByServer - savedServer.id
                transferStateByServer = transferStateByServer - savedServer.id
                categoriesByServer = categoriesByServer - savedServer.id
                tagsByServer = tagsByServer - savedServer.id
                activeRouteByServer = activeRouteByServer - savedServer.id
                connectionStates = connectionStates + (savedServer.id to ServerConnectionState.Idle)
            }
        }
        syncWidgetSnapshot(forceReload = true)
        AppLogger.shared.info(
            "Server",
            "${if (isUpdate) "更新" else "添加"}服务器: ${savedServer.name} (${savedServer.type.displayName})"
        )
        showToast("已保存服务器: ${savedServer.name}")
        val cacheDir = activeSnapshotCacheDir
        scope.launch {
            if (isUpdate && cacheDir != null) {
                withContext(ioDispatcher) {
                    TorrentSnapshotCache.deleteSnapshot(cacheDir, savedServer.id)
                }
            }
            refreshServer(savedServer, reset = true)
        }
    }

    fun deleteServer(server: ServerConfig) {
        val updated = servers
            .filter { it.id != server.id }
            .mapIndexed { idx, srv -> srv.copy(sortOrder = idx) }
        try {
            PersistenceService.deleteServerCredentials(server.id, credentialStore)
            PersistenceService.saveServers(updated, storage, credentialStore)
        } catch (e: CredentialStorageException) {
            val msg = e.message ?: "更新系统安全凭证库失败"
            credentialStoreError = msg
            AppLogger.shared.error("Security", "删除服务器「${server.name}」凭证失败: $msg")
            showToast("删除失败: $msg", isError = true)
            return
        }
        servers = updated
        nextServerEpoch(server.id)
        clients.remove(server.id)?.close()
        optimisticDirtyServers.remove(server.id)
        torrentsByServer = torrentsByServer - server.id
        suspectedRedCountByServer = suspectedRedCountByServer - server.id
        transferStateByServer = transferStateByServer - server.id
        categoriesByServer = categoriesByServer - server.id
        tagsByServer = tagsByServer - server.id
        connectionStates = connectionStates - server.id
        activeRouteByServer = activeRouteByServer - server.id
        speedHistoryByServer = speedHistoryByServer - server.id
        lastSyncErrorByServer.remove(server.id)
        networkSyncedServerIDs.remove(server.id)
        cachedSnapshotServerIDs.remove(server.id)
        lastSyncDurationMsByServer.remove(server.id)
        lastSnapshotSavedEpochMsByServer.remove(server.id)
        dirtySnapshotServerIDs.remove(server.id)
        snapshotSaveJobs.remove(server.id)?.cancel()
        activeSnapshotCacheDir?.let { dir ->
            scope.launch(ioDispatcher) { TorrentSnapshotCache.deleteSnapshot(dir, server.id) }
        }

        if (selectedServerID == server.id) {
            selectedServerID = updated.firstOrNull()?.id
        }

        syncWidgetSnapshot(forceReload = true)
        AppLogger.shared.info("Server", "删除服务器: ${server.name}")
        showToast("已删除服务器: ${server.name}")
    }

    fun moveServer(fromID: String, toID: String, persist: Boolean = true) {
        val updated = TorrentEngine.reorderServers(servers, movingID = fromID, toTargetID = toID)
        if (updated == servers) return
        servers = updated
        if (persist) {
            commitServerOrder()
        }
    }

    fun commitServerOrder() {
        try {
            PersistenceService.saveServers(servers, storage, credentialStore)
        } catch (e: CredentialStorageException) {
            val msg = e.message ?: "保存服务器排序失败"
            AppLogger.shared.error("Security", msg)
            showToast(msg, isError = true)
            return
        }
        syncWidgetSnapshot(forceReload = true)
        AppLogger.shared.debug("Server", "已调整服务器排序")
    }

    fun moveServer(id: String, step: Int) {
        val idx = servers.indexOfFirst { it.id == id }
        if (idx < 0 || servers.isEmpty()) return
        val targetIdx = max(0, min(servers.lastIndex, idx + step))
        if (targetIdx == idx) return
        moveServer(fromID = id, toID = servers[targetIdx].id)
    }

    // MARK: - Settings, Privacy & Backup

    fun saveSettings() {
        PersistenceService.saveGlobalSettings(settings, storage)
        syncWidgetSnapshot(forceReload = true)
    }

    fun updateSettings(transform: (GlobalSettings) -> GlobalSettings) {
        settings = transform(settings)
        saveSettings()
    }

    fun agreePrivacyPolicy() {
        updateSettings { it.copy(agreedPrivacyPolicy = true) }
        showPrivacySheet = false
    }

    fun notifyCustomBackgroundChanged() {
        customBackgroundVersion += 1
    }

    fun exportBackupJson(includeSecrets: Boolean): String =
        PersistenceService.exportBackupJson(
            servers = servers,
            settings = settings,
            includeSecrets = includeSecrets,
            exportedAt = clock()
        )

    fun exportEncryptedBackupJson(passphrase: String): String =
        PersistenceService.exportEncryptedBackupJson(
            servers = servers,
            settings = settings,
            passphrase = passphrase,
            exportedAt = clock()
        )

    fun importBackupJson(json: String, passphrase: String? = null): Result<Int> = try {
        val archive = PersistenceService.importBackupData(json, passphrase = passphrase)
        val previousIds = (
            servers.map { it.id } +
                PersistenceService.loadServerMetadataOnly(storage).map { it.id }
            ).toSet()
        val importedIds = archive.savedServers.map { it.id }.toSet()
        val removedServerIds = previousIds - importedIds

        PersistenceService.saveServers(archive.savedServers, storage, credentialStore)
        for (removedId in removedServerIds) {
            PersistenceService.deleteServerCredentials(removedId, credentialStore)
        }
        PersistenceService.saveGlobalSettings(archive.savedGlobalData, storage)

        val reloadedServers = PersistenceService.loadServers(storage, credentialStore)
        val reloadedSettings = PersistenceService.loadGlobalSettings(storage)
        credentialStoreError = null
        servers = reloadedServers
        settings = reloadedSettings

        val oldClients = clients.values.toList()
        clients.clear()
        oldClients.forEach { it.close() }
        for (id in previousIds + importedIds) {
            nextServerEpoch(id)
        }
        val nextConn = mutableMapOf<String, ServerConnectionState>()
        for (srv in reloadedServers) {
            clients[srv.id] = makeClient(srv)
            nextConn[srv.id] = ServerConnectionState.Idle
        }
        connectionStates = nextConn
        torrentsByServer = emptyMap()
        transferStateByServer = emptyMap()
        categoriesByServer = emptyMap()
        tagsByServer = emptyMap()
        activeRouteByServer = emptyMap()
        suspectedRedCountByServer = emptyMap()
        networkSyncedServerIDs.clear()
        cachedSnapshotServerIDs.clear()
        lastSyncDurationMsByServer.clear()
        lastSnapshotSavedEpochMsByServer.clear()
        dirtySnapshotServerIDs.clear()
        optimisticDirtyServers.clear()
        snapshotCacheLoadJob?.cancel()
        snapshotSaveJobs.values.forEach { it.cancel() }
        snapshotSaveJobs.clear()
        val cacheDir = activeSnapshotCacheDir
        speedHistoryByServer = speedHistoryByServer.filterKeys { it in importedIds }
        PersistenceService.saveSpeedHistory(speedHistoryByServer, storage)
        lastSyncErrorByServer.clear()
        isMultiSelectMode = false
        selectedTorrentIDs = emptySet()
        trackerDiagnosticSummary = null
        diagnosedIssueByTorrentID = emptyMap()
        diagnosedIssueIDs = emptySet()

        selectedServerID = (reloadedServers.firstOrNull { it.isDefault } ?: reloadedServers.firstOrNull())?.id
        syncWidgetSnapshot(forceReload = true)
        AppLogger.shared.info("Backup", "导入配置成功，共 ${reloadedServers.size} 台服务器")
        showToast("已导入配置 (${reloadedServers.size} 台服务器)")
        scope.launch {
            if (cacheDir != null) {
                withContext(ioDispatcher) {
                    for (prevId in previousIds) {
                        TorrentSnapshotCache.deleteSnapshot(cacheDir, prevId)
                    }
                    TorrentSnapshotCache.pruneSnapshots(cacheDir, importedIds)
                }
            }
            refreshAllServers(reset = true, includeAllServers = true)
        }
        Result.success(reloadedServers.size)
    } catch (e: EncryptedBackupPassphraseRequiredException) {
        Result.failure(e)
    } catch (e: Exception) {
        val msg = e.message ?: "备份文件解析失败"
        AppLogger.shared.error("Backup", "导入配置失败: $msg")
        showToast("导入配置失败: $msg", isError = true)
        Result.failure(e)
    }

    // MARK: - Toast

    fun showToast(message: String, isError: Boolean = false) {
        toastJob?.cancel()
        activeToast = ToastMessage(text = message, isError = isError)
        toastJob = scope.launch {
            delay(TOAST_DURATION_MS)
            activeToast = null
        }
    }

    // MARK: - Multi-select helpers

    fun enterMultiSelect(initialTorrentId: String? = null) {
        isMultiSelectMode = true
        if (initialTorrentId != null) {
            selectedTorrentIDs = selectedTorrentIDs + initialTorrentId
        }
    }

    fun exitMultiSelect() {
        isMultiSelectMode = false
        selectedTorrentIDs = emptySet()
    }

    fun toggleTorrentSelection(torrentId: String) {
        selectedTorrentIDs = if (torrentId in selectedTorrentIDs) {
            selectedTorrentIDs - torrentId
        } else {
            selectedTorrentIDs + torrentId
        }
    }

    fun selectAllFilteredTorrents() {
        selectedTorrentIDs = filteredTorrents.mapTo(mutableSetOf()) { it.id }
    }

    fun deselectAllTorrents() {
        selectedTorrentIDs = emptySet()
    }

    // MARK: - Clipboard Sniffing

    /**
     * Triggered when the app returns to foreground.
     * In SILENT_BANNER mode, [readText] and [readTorrentBytes] are NOT invoked here so Android 12+
     * does not display a system "pasted from clipboard" toast until the user taps Paste.
     */
    fun checkClipboardOnForeground(
        changeToken: Int,
        hasPotentialContent: Boolean,
        readTorrentBytes: (() -> ByteArray?)? = null,
        readText: (() -> String?)? = null
    ) {
        if (settings.clipboardSniffMode == ClipboardSniffMode.DISABLED ||
            servers.isEmpty() ||
            showAddTorrentSheet ||
            showPrivacySheet
        ) {
            return
        }
        if (changeToken == lastSeenClipboardToken) return
        lastSeenClipboardToken = changeToken

        when (settings.clipboardSniffMode) {
            ClipboardSniffMode.DISABLED -> return
            ClipboardSniffMode.SILENT_BANNER -> {
                if (!hasPotentialContent) return
                pendingClipboardPrompt = ClipboardPromptState.SilentChange(changeCount = changeToken)
            }
            ClipboardSniffMode.AUTO_DETECT -> {
                val torrentData = readTorrentBytes?.invoke()
                if (torrentData != null && torrentData.isNotEmpty()) {
                    val digest = TorrentLinkDetector.sha256Hex(torrentData)
                    if (digest == lastHandledClipboardDigest) return
                    lastHandledClipboardDigest = digest
                    pendingClipboardPrompt = null
                    pendingTorrentFiles = pendingTorrentFiles + TorrentFileUpload("clipboard.torrent", torrentData)
                    showAddTorrentSheet = true
                    AppLogger.shared.info("Clipboard", "剪贴板自动解析 .torrent 文件，已呼出添加种子页")
                    return
                }

                val raw = readText?.invoke() ?: return
                val detected = TorrentLinkDetector.detect(raw) ?: return
                if (detected.digest == lastHandledClipboardDigest) return
                acceptDetectedClipboard(detected)
            }
        }
    }

    fun handleClipboardPastedText(rawText: String) {
        pendingClipboardPrompt = null
        val detected = TorrentLinkDetector.detect(rawText)
        if (detected == null) {
            showToast("剪贴板中未检测到磁力链、InfoHash 或 .torrent 链接", isError = true)
            return
        }
        acceptDetectedClipboard(detected)
    }

    fun acceptDetectedClipboard(result: ClipboardDetectionResult) {
        lastHandledClipboardDigest = result.digest
        pendingClipboardPrompt = null
        pendingMagnetOrURLText = result.joinedURLsText
        showAddTorrentSheet = true
        AppLogger.shared.info("Clipboard", "剪贴板导入：${result.summaryText}")
    }

    fun dismissClipboardPrompt() {
        val current = pendingClipboardPrompt
        if (current is ClipboardPromptState.Detected) {
            lastHandledClipboardDigest = current.result.digest
        }
        pendingClipboardPrompt = null
    }

    // MARK: - Deep Links & .torrent URIs

    fun handleIncomingUri(
        rawUri: String,
        readFileBytes: (() -> Pair<String, ByteArray>?)? = null
    ) {
        val widgetTarget = TorrDeckWidgetConstants.parseDeepLink(rawUri)
        if (widgetTarget != null) {
            when (widgetTarget) {
                WidgetDeepLinkTarget.Overview -> {
                    exitMultiSelect()
                    openOverview()
                    scope.launch { refreshAllServers(reset = false, includeAllServers = true) }
                    AppLogger.shared.info("DeepLink", "通过小组件打开全服数据总览")
                }
                WidgetDeepLinkTarget.Torrents -> {
                    openServerTorrents(null)
                    AppLogger.shared.info("DeepLink", "通过小组件打开全部种子列表")
                }
                is WidgetDeepLinkTarget.Server -> {
                    val srv = servers.firstOrNull { it.id.equals(widgetTarget.serverId, ignoreCase = true) }
                    if (srv != null) {
                        openServerTorrents(srv)
                        AppLogger.shared.info("DeepLink", "通过小组件打开服务器: ${srv.name}")
                    } else {
                        openOverview()
                        scope.launch { refreshAllServers(reset = false, includeAllServers = true) }
                        AppLogger.shared.info("DeepLink", "小组件目标服务器不存在，已回退至数据总览")
                    }
                }
            }
            return
        }

        val trimmed = rawUri.trim()
        if (trimmed.lowercase().startsWith("magnet:")) {
            pendingMagnetOrURLText = trimmed
            openTorrents()
            showAddTorrentSheet = true
            AppLogger.shared.info("DeepLink", "接收到磁力链接导入请求")
            return
        }

        val isFileOrContent = trimmed.lowercase().startsWith("file://") ||
            trimmed.lowercase().startsWith("content://") ||
            trimmed.lowercase().endsWith(".torrent")
        if (isFileOrContent && readFileBytes != null) {
            val loaded = readFileBytes.invoke()
            if (loaded != null && loaded.second.isNotEmpty()) {
                pendingTorrentFiles = pendingTorrentFiles + TorrentFileUpload(loaded.first, loaded.second)
                openTorrents()
                showAddTorrentSheet = true
                AppLogger.shared.info("DeepLink", "导入种子文件: ${loaded.first}")
            } else {
                AppLogger.shared.warn("DeepLink", "读取种子文件失败: $trimmed")
            }
        }
    }

    // MARK: - Torrent Operations

    suspend fun performAction(
        torrents: List<TorrentItem>,
        label: String,
        operation: suspend (TorrentClientProtocol, List<TorrentItem>) -> Unit
    ) = executeAction(torrents = torrents, label = label, optimisticPatch = null, operation = operation)

    private suspend fun executeAction(
        torrents: List<TorrentItem>,
        label: String,
        optimisticPatch: ((current: List<TorrentItem>, targetIds: Set<String>) -> List<TorrentItem>)?,
        operation: suspend (TorrentClientProtocol, List<TorrentItem>) -> Unit
    ) {
        val grouped = torrents.groupBy { it.serverID }
        var okCount = 0
        var failedCount = 0
        var lastError: String? = null
        for ((sid, items) in grouped) {
            val cli = client(sid)
            if (cli == null) {
                failedCount += items.size
                lastError = "未找到对应服务器客户端"
                continue
            }
            try {
                operation(cli, items)
                okCount += items.size
                val mutGen = nextMutationGeneration(sid)
                cli.invalidateInFlightSync()
                if (optimisticPatch != null) {
                    var attempts = 0
                    while (attempts < 3) {
                        val baseTorrents = torrentsByServer[sid] ?: break
                        val baseRefreshGen = currentRefreshGeneration(sid)
                        val targetIds = items.mapTo(mutableSetOf()) { it.id }
                        val (patched, meta) = withContext(computeDispatcher) {
                            val nextList = optimisticPatch(baseTorrents, targetIds)
                            nextList to computeServerTorrentMeta(nextList)
                        }
                        if (servers.none { it.id == sid }) break
                        if (currentMutationGeneration(sid) != mutGen) break
                        if (currentRefreshGeneration(sid) == baseRefreshGen && torrentsByServer[sid] === baseTorrents) {
                            optimisticDirtyServers.add(sid)
                            installServerTorrents(sid, patched, meta)
                            break
                        }
                        attempts += 1
                    }
                }
                servers.firstOrNull { it.id == sid }?.let { srv ->
                    refreshServer(srv, reset = false)
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                val msg = e.message ?: "操作失败"
                failedCount += items.size
                lastError = msg
                AppLogger.shared.error(label, msg)
            }
        }
        when {
            failedCount > 0 && okCount == 0 -> {
                showToast("${label}失败: ${lastError ?: "未知错误"}", isError = true)
            }
            failedCount > 0 && okCount > 0 -> {
                val detail = lastError?.let { " ($it)" } ?: ""
                AppLogger.shared.warn(label, "部分失败: 成功 $okCount, 失败 $failedCount$detail")
                showToast("${label}部分失败 (成功 $okCount，失败 $failedCount)", isError = true)
            }
            else -> {
                AppLogger.shared.info(label, "成功处理 $okCount 个种子")
                showToast("${label}成功 ($okCount)")
            }
        }
    }

    suspend fun startTorrents(torrents: List<TorrentItem>) =
        executeAction(
            torrents = torrents,
            label = "继续",
            optimisticPatch = { current, targetIds ->
                current.map { item ->
                    if (item.id !in targetIds || !item.state.isPausedGroup) {
                        item
                    } else {
                        val nextState = if (item.progress >= 1.0) {
                            TorrentUnifiedState.STALLED_UP
                        } else {
                            TorrentUnifiedState.DOWNLOADING
                        }
                        item.copy(state = nextState, rawState = nextState.rawValue)
                    }
                }
            }
        ) { cli, items -> cli.startTorrents(items) }

    suspend fun pauseTorrents(torrents: List<TorrentItem>) =
        executeAction(
            torrents = torrents,
            label = "暂停",
            optimisticPatch = { current, targetIds ->
                current.map { item ->
                    if (item.id !in targetIds) {
                        item
                    } else {
                        val nextState = if (item.progress >= 1.0 || item.state.isSeedingGroup) {
                            TorrentUnifiedState.PAUSED_UP
                        } else {
                            TorrentUnifiedState.PAUSED_DL
                        }
                        item.copy(
                            state = nextState,
                            rawState = nextState.rawValue,
                            dlSpeed = 0L,
                            upSpeed = 0L
                        )
                    }
                }
            }
        ) { cli, items -> cli.pauseTorrents(items) }

    suspend fun recheckTorrents(torrents: List<TorrentItem>) =
        performAction(torrents, "校验") { cli, items -> cli.recheckTorrents(items) }

    suspend fun reannounceTorrents(torrents: List<TorrentItem>) =
        performAction(torrents, "强制汇报") { cli, items -> cli.reannounceTorrents(items) }

    suspend fun setCategory(torrents: List<TorrentItem>, category: String) =
        executeAction(
            torrents = torrents,
            label = "设置分类",
            optimisticPatch = { current, targetIds ->
                current.map { item ->
                    if (item.id !in targetIds) item else item.copy(category = category)
                }
            }
        ) { cli, items -> cli.setCategory(items, category) }

    suspend fun addTags(torrents: List<TorrentItem>, tags: List<String>) =
        executeAction(
            torrents = torrents,
            label = "添加标签",
            optimisticPatch = { current, targetIds ->
                if (tags.isEmpty()) current else current.map { item ->
                    if (item.id !in targetIds) {
                        item
                    } else {
                        val merged = LinkedHashSet<String>(item.tags.size + tags.size)
                        merged.addAll(item.tags)
                        for (tag in tags) {
                            val trimmed = tag.trim()
                            if (trimmed.isNotEmpty()) merged.add(trimmed)
                        }
                        item.copy(tags = merged.toList())
                    }
                }
            }
        ) { cli, items -> cli.addTags(items, tags) }

    suspend fun removeTags(torrents: List<TorrentItem>, tags: List<String>) =
        executeAction(
            torrents = torrents,
            label = "移除标签",
            optimisticPatch = { current, targetIds ->
                val removeSet = tags.mapTo(mutableSetOf()) { it.trim() }
                if (removeSet.isEmpty()) current else current.map { item ->
                    if (item.id !in targetIds) item else item.copy(tags = item.tags.filter { it !in removeSet })
                }
            }
        ) { cli, items -> cli.removeTags(items, tags) }

    suspend fun setLocation(torrents: List<TorrentItem>, location: String, moveFiles: Boolean) =
        performAction(torrents, "修改保存路径") { cli, items -> cli.setLocation(items, location, moveFiles) }

    suspend fun setDownloadLimit(torrents: List<TorrentItem>, bytesPerSec: Long) =
        performAction(torrents, "设置下载限速") { cli, items -> cli.setDownloadLimit(items, bytesPerSec) }

    suspend fun setUploadLimit(torrents: List<TorrentItem>, bytesPerSec: Long) =
        performAction(torrents, "设置上传限速") { cli, items -> cli.setUploadLimit(items, bytesPerSec) }

    suspend fun toggleAltSpeedLimits(server: ServerConfig) {
        val cli = client(server.id) ?: return
        try {
            cli.toggleAltSpeedLimits()
            nextMutationGeneration(server.id)
            cli.invalidateInFlightSync()
            refreshServer(server, reset = false)
            val currentAlt = transferStateByServer[server.id]?.useAltSpeedLimits == true
            showToast(if (currentAlt) "${server.name}: 已开启备用限速" else "${server.name}: 已关闭备用限速")
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            showToast("切换备用限速失败: ${e.message ?: "未知错误"}", isError = true)
        }
    }

    suspend fun deleteTorrentsSafely(
        torrents: List<TorrentItem>,
        deleteFiles: Boolean,
        deleteCrossSeed: Boolean
    ) {
        val poolSnapshot = allTorrents
        val split = withContext(ioDispatcher) {
            TorrentEngine.batchSafeDeleteSplit(
                selected = torrents,
                allTorrents = poolSnapshot,
                deleteCrossSeed = deleteCrossSeed,
                deleteDataIfNotCrossSeed = deleteFiles
            )
        }
        val allToDelete = split.withFiles + split.torrentOnly
        if (settings.reannounceBeforeDelete && allToDelete.isNotEmpty()) {
            val grouped = allToDelete.groupBy { it.serverID }
            var anyReannounced = false
            for ((sid, items) in grouped) {
                val cli = client(sid) ?: continue
                try {
                    cli.reannounceTorrents(items)
                    anyReannounced = true
                } catch (ce: CancellationException) {
                    throw ce
                } catch (e: Exception) {
                    AppLogger.shared.warn("Reannounce", "删除前强制汇报失败，将继续执行删除: ${e.message ?: "未知错误"}")
                }
            }
            if (anyReannounced && reannounceBeforeDeleteDelayMs > 0L) {
                showToast("正在向 Tracker 汇报，稍候执行删除...")
                delay(reannounceBeforeDeleteDelayMs)
            }
        }
        if (split.withFiles.isNotEmpty()) {
            executeAction(
                torrents = split.withFiles,
                label = "删除种子及文件",
                optimisticPatch = { current, targetIds -> current.filter { it.id !in targetIds } }
            ) { cli, items ->
                cli.deleteTorrents(items, deleteFiles = true)
            }
        }
        if (split.torrentOnly.isNotEmpty()) {
            executeAction(
                torrents = split.torrentOnly,
                label = "删除种子(保留辅种文件)",
                optimisticPatch = { current, targetIds -> current.filter { it.id !in targetIds } }
            ) { cli, items ->
                cli.deleteTorrents(items, deleteFiles = false)
            }
        }
        isMultiSelectMode = false
        selectedTorrentIDs = emptySet()
    }

    suspend fun batchAddTracker(url: String, torrents: List<TorrentItem>) {
        val cleaned = url.trim()
        if (cleaned.isEmpty()) {
            showToast("Tracker 地址为空", isError = true)
            return
        }
        var success = 0
        var fail = 0
        for (t in torrents) {
            val cli = client(t.serverID)
            if (cli == null) {
                fail += 1
                continue
            }
            try {
                cli.addTrackers(t, listOf(cleaned))
                success += 1
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                fail += 1
                AppLogger.shared.error("BatchAddTracker", "${t.name}: ${e.message ?: "失败"}")
            }
        }
        refreshAllServers(reset = false)
        if (success > 0) {
            AppLogger.shared.info("BatchAddTracker", "添加 Tracker 成功: $success, 失败: $fail")
        }
        showToast("添加 Tracker 完成 (成功: $success, 失败: $fail)", isError = fail > 0)
    }

    suspend fun batchReplaceTracker(origUrl: String, newUrl: String, torrents: List<TorrentItem>) {
        val orig = origUrl.trim()
        val repl = newUrl.trim()
        if (orig.isEmpty() || repl.isEmpty()) {
            showToast("请输入原 Tracker 与新 Tracker", isError = true)
            return
        }
        var success = 0
        var skipped = 0
        var fail = 0
        for (t in torrents) {
            val cli = client(t.serverID)
            if (cli == null) {
                fail += 1
                continue
            }
            try {
                val trackers = cli.fetchTrackers(t)
                val match = trackers.firstOrNull { it.url == orig }
                if (match != null) {
                    cli.editTracker(t, origUrl = orig, newUrl = repl, trackerId = match.trId)
                    success += 1
                } else {
                    skipped += 1
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                fail += 1
                AppLogger.shared.error("BatchEditTracker", "${t.name}: ${e.message ?: "失败"}")
            }
        }
        refreshAllServers(reset = false)
        if (success > 0) {
            AppLogger.shared.info("BatchEditTracker", "修改 Tracker 成功: $success, 跳过: $skipped, 失败: $fail")
        }
        showToast("修改 Tracker 完成 (成功: $success, 跳过: $skipped, 失败: $fail)", isError = fail > 0)
    }

    suspend fun batchRemoveTracker(url: String, torrents: List<TorrentItem>) {
        val target = url.trim()
        if (target.isEmpty()) {
            showToast("请输入要删除的 Tracker", isError = true)
            return
        }
        var success = 0
        var skipped = 0
        var fail = 0
        for (t in torrents) {
            val cli = client(t.serverID)
            if (cli == null) {
                fail += 1
                continue
            }
            try {
                val trackers = cli.fetchTrackers(t)
                val matches = trackers.filter { it.url == target }
                if (matches.isNotEmpty()) {
                    cli.removeTrackers(t, urls = listOf(target), trackerIds = matches.mapNotNull { it.trId })
                    success += 1
                } else {
                    skipped += 1
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                fail += 1
                AppLogger.shared.error("BatchRemoveTracker", "${t.name}: ${e.message ?: "失败"}")
            }
        }
        refreshAllServers(reset = false)
        if (success > 0) {
            AppLogger.shared.info("BatchRemoveTracker", "删除 Tracker 成功: $success, 跳过: $skipped, 失败: $fail")
        }
        showToast("删除 Tracker 完成 (成功: $success, 跳过: $skipped, 失败: $fail)", isError = fail > 0)
    }

    // MARK: - Tracker Health & Red Torrent Diagnostics

    val suspectedRedTorrentCount: Int
        get() = servers.sumOf { suspectedRedCountByServer[it.id] ?: 0 }

    val scopedSuspectedRedTorrentCount: Int
        get() {
            val sid = selectedServerID
            return if (sid != null) suspectedRedCountByServer[sid] ?: 0 else suspectedRedTorrentCount
        }

    val trackerDiagnosticBadgeCount: Int
        get() {
            val summary = trackerDiagnosticSummary
            if (summary != null && trackerDiagnosticsServerFilterID == null) {
                return summary.totalIssueCount
            }
            return suspectedRedTorrentCount
        }

    val toolsTabBadgeCount: Int
        get() = TrackerBadgeCalculator.tabBadgeCount(
            mode = settings.redTorrentBadgeMode,
            totalIssueCount = trackerDiagnosticBadgeCount,
            diagnosedIssueIDs = diagnosedIssueIDs,
            acknowledgedIssueIDs = acknowledgedDiagnosticIssueIDs,
            hasAcknowledgedInSession = hasAcknowledgedDiagnosticsInSession,
            persistedAcknowledgedCount = settings.acknowledgedRedTorrentCount
        )

    fun acknowledgeTrackerDiagnostics() {
        hasAcknowledgedDiagnosticsInSession = true
        if (diagnosedIssueIDs.isNotEmpty()) {
            acknowledgedDiagnosticIssueIDs = diagnosedIssueIDs
        }
        val currentTotal = trackerDiagnosticBadgeCount
        if (settings.acknowledgedRedTorrentCount != currentTotal) {
            updateSettings { it.copy(acknowledgedRedTorrentCount = currentTotal) }
        }
    }

    val trackerDiagnosticScopeCount: Int
        get() {
            val sid = trackerDiagnosticsServerFilterID
            if (sid != null && servers.any { it.id == sid }) {
                return torrentsByServer[sid]?.size ?: 0
            }
            return servers.sumOf { torrentsByServer[it.id]?.size ?: 0 }
        }

    val trackerDiagnosticScopedSuspectedCount: Int
        get() {
            val sid = trackerDiagnosticsServerFilterID
            if (sid != null && servers.any { it.id == sid }) {
                return suspectedRedCountByServer[sid] ?: 0
            }
            return suspectedRedTorrentCount
        }

    val trackerDiagnosticScopedTorrents: List<TorrentItem>
        get() {
            val sid = trackerDiagnosticsServerFilterID
            if (sid != null && servers.any { it.id == sid }) {
                return torrentsByServer[sid].orEmpty()
            }
            return allTorrents
        }

    fun openTrackerDiagnostics(serverID: String? = null, autoScan: Boolean = true) {
        trackerDiagnosticsServerFilterID = serverID
        updateNavigation { it.openTrackerDiagnostics() }
        navigationResetToken += 1
        if (autoScan && !isScanningTrackers && servers.isNotEmpty()) {
            startTrackerDiagnosticsScan()
        }
    }

    fun setIgnoreMultiTrackerWarnings(enabled: Boolean) {
        if (settings.ignoreMultiTrackerWarnings == enabled) return
        updateSettings { it.copy(ignoreMultiTrackerWarnings = enabled) }
        if (trackerDiagnosticSummary != null) {
            scope.launch { rebuildTrackerDiagnosticSummary() }
        }
    }

    fun applyQuickTrackerIssueFilter() {
        selectedStatusTab = StatusTabKey.ALL
        updateSettings { it.copy(savedFilter = it.savedFilter.copy(onlyTrackerIssues = true, activePresetId = null)) }
        showToast("已筛选红种 / Tracker 异常任务")
    }

    // MARK: - PT Daily Seeding Workflow (Saved Views, H&R Guard, Speed Limits, Port Health, Add Presets)

    fun applySavedFilterPreset(preset: SavedFilterPreset) {
        val applied = SavedViewEngine.applyPresetFull(preset, settings.savedFilter)
        isApplyingSavedPreset = true
        try {
            selectedStatusTab = applied.statusTab ?: StatusTabKey.ALL
            updateSettings { cur ->
                cur.copy(
                    savedFilter = applied.filter,
                    sortField = applied.sortField ?: cur.sortField,
                    sortDescending = applied.sortDescending ?: cur.sortDescending
                )
            }
        } finally {
            isApplyingSavedPreset = false
        }
        showToast("已应用视图: ${preset.name}")
    }

    fun clearSavedFilterPreset() {
        isApplyingSavedPreset = true
        try {
            selectedStatusTab = StatusTabKey.ALL
            updateSettings { it.copy(savedFilter = TorrentFilterState()) }
        } finally {
            isApplyingSavedPreset = false
        }
    }

    fun saveCurrentFilterAsPreset(name: String) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) {
            showToast("请输入视图名称", isError = true)
            return
        }
        val preset = SavedViewEngine.createPresetFromFilter(
            name = trimmed,
            filter = settings.savedFilter,
            statusTab = selectedStatusTab,
            sortField = settings.sortField,
            sortDescending = settings.sortDescending
        )
        isApplyingSavedPreset = true
        try {
            updateSettings { cur ->
                cur.copy(
                    savedFilterPresets = cur.savedFilterPresets + preset,
                    savedFilter = cur.savedFilter.copy(activePresetId = preset.id)
                )
            }
        } finally {
            isApplyingSavedPreset = false
        }
        showToast("已保存视图: ${preset.name}")
    }

    fun deleteSavedFilterPreset(id: String) {
        updateSettings { cur ->
            val remaining = cur.savedFilterPresets.filterNot { it.id == id }
            val nextFilter = if (cur.savedFilter.activePresetId == id) {
                cur.savedFilter.copy(activePresetId = null)
            } else {
                cur.savedFilter
            }
            cur.copy(
                savedFilterPresets = remaining,
                savedFilter = nextFilter
            )
        }
    }

    fun updateNumericFilter(criteria: NumericFilterCriteria) {
        updateSettings { cur ->
            cur.copy(
                savedFilter = cur.savedFilter.copy(
                    numeric = criteria,
                    activePresetId = null
                )
            )
        }
    }

    fun evaluateHR(torrent: TorrentItem): HRGuardEngine.HREvaluation =
        HRGuardEngine.evaluate(torrent, hrRuleIndex)

    fun summarizeDeleteRisk(torrents: List<TorrentItem>): HRGuardEngine.HRDeleteWarningSummary =
        HRGuardEngine.summarizeDeleteRisk(torrents, hrRuleIndex)

    fun updateSiteHRRules(rules: List<SiteHRRule>) {
        updateSettings { it.copy(siteHRRules = rules) }
    }

    fun syncShareLimitsForHR(torrent: TorrentItem, rule: SiteHRRule) {
        val ratioLimit = if (rule.minRatio.isFinite() && rule.minRatio > 0.0) rule.minRatio else -1.0
        val seedingTimeMinutes = if (rule.minSeedingHours.isFinite() && rule.minSeedingHours > 0.0) {
            ceil(rule.minSeedingHours * 60.0).toLong().coerceAtLeast(1L)
        } else {
            -1L
        }
        scope.launch {
            performAction(listOf(torrent), "下发 H&R 分享限制") { cli, items ->
                cli.setShareLimits(
                    torrents = items,
                    ratioLimit = ratioLimit,
                    seedingTimeMinutes = seedingTimeMinutes
                )
            }
        }
    }

    fun applyGlobalSpeedLimits(serverId: String, downloadLimit: Long, uploadLimit: Long) {
        val dl = max(0L, downloadLimit)
        val ul = max(0L, uploadLimit)
        scope.launch {
            val cli = client(serverId)
            val srv = servers.firstOrNull { it.id == serverId }
            if (cli == null) {
                showToast("未找到对应服务器客户端", isError = true)
                return@launch
            }
            try {
                cli.setGlobalSpeedLimits(downloadLimit = dl, uploadLimit = ul)
                nextMutationGeneration(serverId)
                cli.invalidateInFlightSync()
                val current = transferStateByServer[serverId] ?: ServerTransferState()
                transferStateByServer = transferStateByServer + (
                    serverId to current.copy(dlRateLimit = dl, upRateLimit = ul)
                )
                if (srv != null) {
                    refreshServer(srv, reset = false)
                }
                val serverLabel = srv?.name ?: serverId
                AppLogger.shared.info("SpeedLimit[$serverLabel]", "已更新全局限速: dl=$dl, ul=$ul")
                showToast(
                    if (dl == 0L && ul == 0L) "$serverLabel: 已取消全局限速"
                    else "$serverLabel: 已应用全局限速"
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                val msg = e.message ?: "未知错误"
                AppLogger.shared.error("SpeedLimit", "设置全局限速失败: $msg")
                showToast("设置全局限速失败: $msg", isError = true)
            }
        }
    }

    fun saveSpeedSchedule(serverId: String, prefs: ServerPreferences) {
        scope.launch {
            val cli = client(serverId)
            val srv = servers.firstOrNull { it.id == serverId }
            if (cli == null) {
                showToast("未找到对应服务器客户端", isError = true)
                return@launch
            }
            try {
                cli.updatePreferences(prefs)
                nextMutationGeneration(serverId)
                cli.invalidateInFlightSync()
                if (srv != null) {
                    refreshServer(srv, reset = false)
                }
                val serverLabel = srv?.name ?: serverId
                AppLogger.shared.info(
                    "SpeedSchedule[$serverLabel]",
                    "已保存定时备用限速计划 (enabled=${prefs.schedulerEnabled})"
                )
                showToast("$serverLabel: 已保存定时限速计划")
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                val msg = e.message ?: "未知错误"
                AppLogger.shared.error("SpeedSchedule", "保存定时限速计划失败: $msg")
                showToast("保存定时限速计划失败: $msg", isError = true)
            }
        }
    }

    fun updateSpeedLimitPresets(presets: List<SpeedLimitPreset>) {
        updateSettings { it.copy(speedLimitPresets = presets) }
    }

    suspend fun testPortConnectivity(serverId: String): Boolean? {
        val srv = servers.firstOrNull { it.id == serverId }
        val serverLabel = srv?.name ?: serverId
        val cli = client(serverId)
        if (cli == null) {
            AppLogger.shared.warn("PortTest[$serverLabel]", "未找到对应服务器客户端")
            return null
        }
        return try {
            val isOpen = cli.testPortConnectivity()
            val current = transferStateByServer[serverId] ?: ServerTransferState()
            val nextConnectionStatus = when {
                srv?.type == ServerType.TRANSMISSION -> if (isOpen) "connected" else "firewalled"
                isOpen -> "connected"
                current.connectionStatus.isBlank() -> "firewalled"
                else -> current.connectionStatus
            }
            transferStateByServer = transferStateByServer + (
                serverId to current.copy(
                    portOpen = isOpen,
                    connectionStatus = nextConnectionStatus
                )
            )
            AppLogger.shared.info(
                "PortTest[$serverLabel]",
                if (isOpen) "入站端口检测正常" else "入站端口可能受防火墙限制"
            )
            isOpen
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            val msg = e.message ?: "未知错误"
            AppLogger.shared.error("PortTest[$serverLabel]", "端口连通性测试失败: $msg")
            null
        }
    }

    fun pathSuggestions(serverId: String?): List<PathSuggestionEngine.PathSuggestion> {
        val torrents = if (serverId != null) {
            torrentsByServer[serverId].orEmpty()
        } else {
            allTorrents
        }
        val categories = if (serverId != null) {
            categoriesByServer[serverId].orEmpty()
        } else {
            categoriesByServer.values.flatten()
        }
        return PathSuggestionEngine.computeSuggestions(
            torrents = torrents,
            categories = categories,
            presets = settings.addTorrentPresets,
            serverId = serverId
        )
    }

    fun saveAddTorrentPreset(preset: AddTorrentPreset) {
        updateSettings { cur ->
            val idx = cur.addTorrentPresets.indexOfFirst { it.id == preset.id }
            val updated = if (idx >= 0) {
                cur.addTorrentPresets.toMutableList().apply { this[idx] = preset }
            } else {
                cur.addTorrentPresets + preset
            }
            cur.copy(addTorrentPresets = updated)
        }
        showToast("已保存添加预设: ${preset.name}")
    }

    fun deleteAddTorrentPreset(id: String) {
        updateSettings { cur ->
            cur.copy(addTorrentPresets = cur.addTorrentPresets.filterNot { it.id == id })
        }
    }

    private fun recommendedTrackerScanConcurrency(server: ServerConfig): Int {
        if (activeRouteByServer[server.id] == ServerEndpointRoute.LOCAL) return 12
        if (isPrivateLANURL(server.normalizedBaseURL)) return 12
        return 8
    }

    private fun isPrivateLANURL(urlString: String): Boolean {
        val host = try {
            URI(urlString).host?.lowercase().orEmpty()
        } catch (_: Exception) {
            ""
        }
        if (host.isEmpty()) return false
        if (host == "localhost" || host == "::1" ||
            host.startsWith("127.") || host.startsWith("10.") || host.startsWith("192.168.")
        ) {
            return true
        }
        if (host.endsWith(".local") || host.endsWith(".lan")) return true
        if (host.startsWith("172.")) {
            val second = host.split('.').getOrNull(1)?.toIntOrNull()
            if (second != null && second in 16..31) return true
        }
        return false
    }

    fun cancelTrackerDiagnosticsScan() {
        trackerScanJob?.cancel()
        trackerScanJob = null
        isScanningTrackers = false
    }

    fun startTrackerDiagnosticsScan(mode: TrackerScanMode? = null) {
        if (mode != null) {
            trackerScanMode = mode
        }
        val activeMode = trackerScanMode
        trackerScanJob?.cancel()
        trackerScanError = null

        trackerScanJob = scope.launch {
            isScanningTrackers = true
            trackerScanProgressCompleted = 0
            trackerScanProgressTotal = 0

            try {
                if (trackerDiagnosticScopedTorrents.isEmpty() && servers.isNotEmpty()) {
                    val sid = trackerDiagnosticsServerFilterID
                    val srv = sid?.let { id -> servers.firstOrNull { it.id == id } }
                    if (srv != null) {
                        refreshServer(srv, reset = false)
                    } else {
                        refreshAllServers(reset = false, includeAllServers = true)
                    }
                }

                if (!isActive) return@launch

                val scopeTorrents = trackerDiagnosticScopedTorrents
                val sid = trackerDiagnosticsServerFilterID
                val scopedServerIDs: Set<String> = if (sid != null && servers.any { it.id == sid }) {
                    setOf(sid)
                } else {
                    servers.mapTo(mutableSetOf()) { it.id }
                }

                val batchSupportedServerIDs = mutableSetOf<String>()
                for (srv in servers) {
                    if (srv.id in scopedServerIDs && srv.type == ServerType.QBITTORRENT) {
                        val cli = client(srv.id) ?: continue
                        if (!isActive) return@launch
                        if (cli.supportsBatchTrackers()) {
                            batchSupportedServerIDs.add(srv.id)
                        }
                    }
                }
                if (!isActive) return@launch

                val candidates = TrackerDiagnosticsEngine.selectScanCandidates(
                    torrents = scopeTorrents,
                    mode = activeMode,
                    previouslyAnomalousIDs = knownAnomalousTorrentIDs,
                    batchSupportedServerIDs = batchSupportedServerIDs
                )
                trackerScanProgressTotal = candidates.size

                val grouped = candidates.groupBy { it.serverID }
                val fetchedByTorrentID = mutableMapOf<String, List<TorrentTracker>>()
                val scannedIDs = mutableSetOf<String>()
                var baseCompleted = 0
                val errorMessages = mutableListOf<String>()

                for (srv in servers) {
                    val serverCandidates = grouped[srv.id].orEmpty()
                    if (serverCandidates.isEmpty()) continue
                    val cli = client(srv.id) ?: continue
                    if (!isActive) return@launch

                    val currentBase = baseCompleted
                    val concurrency = recommendedTrackerScanConcurrency(srv)
                    try {
                        val batch = cli.fetchTrackersBatch(
                            torrents = serverCandidates,
                            maxConcurrency = concurrency
                        ) { done, _ ->
                            val updatedDone = currentBase + done
                            scope.launch {
                                if (isScanningTrackers && updatedDone > trackerScanProgressCompleted) {
                                    trackerScanProgressCompleted = updatedDone
                                }
                            }
                        }
                        for (t in serverCandidates) {
                            scannedIDs.add(t.id)
                            batch[t.hash]?.let { fetchedByTorrentID[t.id] = it }
                        }
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (e: Exception) {
                        val msg = "${srv.name}: ${e.message ?: "扫描失败"}"
                        errorMessages.add(msg)
                        AppLogger.shared.error("TrackerDiag", "扫描失败 - $msg")
                    }
                    baseCompleted += serverCandidates.size
                    trackerScanProgressCompleted = max(trackerScanProgressCompleted, baseCompleted)
                }

                if (!isActive) return@launch

                val scopedPrefixes = scopedServerIDs.map { "$it::" }
                val retainedTrackers = cachedScannedTrackersByTorrentID
                    .filterKeys { key -> scopedPrefixes.none { key.startsWith(it) } }
                    .toMutableMap()
                retainedTrackers.putAll(fetchedByTorrentID)
                cachedScannedTrackersByTorrentID = retainedTrackers

                val retainedScanned = cachedScannedTorrentIDs
                    .filter { key -> scopedPrefixes.none { key.startsWith(it) } }
                    .toMutableSet()
                retainedScanned.addAll(scannedIDs)
                cachedScannedTorrentIDs = retainedScanned

                trackerScanError = if (errorMessages.isEmpty()) null else errorMessages.joinToString("；")
                rebuildTrackerDiagnosticSummary(mode = activeMode)

                trackerDiagnosticSummary?.let { summary ->
                    AppLogger.shared.info(
                        "TrackerDiag",
                        "诊断完成 (${activeMode.title})：范围 ${summary.totalTorrentsInScope}，已检 ${summary.scannedTorrentsCount}，跳过 ${summary.skippedUnscannedCount}，红种 ${summary.redCount}，警告 ${summary.warningCount}，忽略警告 ${summary.ignoredWarningCount}"
                    )
                }
            } finally {
                isScanningTrackers = false
                trackerScanJob = null
            }
        }
    }

    private suspend fun rebuildTrackerDiagnosticSummary(mode: TrackerScanMode? = null) {
        val activeMode = mode ?: trackerDiagnosticSummary?.mode ?: trackerScanMode
        val serverNames = servers.associate { it.id to it.name }
        val scopeTorrents = trackerDiagnosticScopedTorrents
        val scannedSnapshot = cachedScannedTorrentIDs.toSet()
        val trackersSnapshot = cachedScannedTrackersByTorrentID.toMap()
        val poolSnapshot = allTorrents
        val ignoreWarnings = settings.ignoreMultiTrackerWarnings
        val sid = trackerDiagnosticsServerFilterID
        val scopedServerIDs: Set<String> = if (sid != null && servers.any { it.id == sid }) {
            setOf(sid)
        } else {
            servers.mapTo(mutableSetOf()) { it.id }
        }
        trackerSummaryGeneration += 1
        val generation = trackerSummaryGeneration

        val summary = withContext(ioDispatcher) {
            TrackerDiagnosticsEngine.buildSummary(
                mode = activeMode,
                allTorrentsInScope = scopeTorrents,
                scannedTorrentIDs = scannedSnapshot,
                trackersByTorrentID = trackersSnapshot,
                serverNamesByID = serverNames,
                allTorrentsPool = poolSnapshot,
                ignoreMultiTrackerWarnings = ignoreWarnings,
                now = clock()
            )
        }

        if (generation != trackerSummaryGeneration) return
        trackerDiagnosticSummary = summary

        val liveIDs = allTorrents.mapTo(mutableSetOf()) { it.id }
        val nextIssueMap = diagnosedIssueByTorrentID
            .filter { (id, diag) -> id in liveIDs && diag.torrent.serverID !in scopedServerIDs }
            .toMutableMap()
        val currentScopeIssueIDs = mutableSetOf<String>()
        for (diag in summary.allIssues) {
            nextIssueMap[diag.id] = diag
            currentScopeIssueIDs.add(diag.id)
        }
        diagnosedIssueByTorrentID = nextIssueMap
        diagnosedIssueIDs = nextIssueMap.keys.toSet()

        val scannedInScope = scopeTorrents.mapTo(mutableSetOf()) { it.id }.intersect(scannedSnapshot)
        knownAnomalousTorrentIDs.removeAll(scannedInScope - currentScopeIssueIDs)
        knownAnomalousTorrentIDs.addAll(currentScopeIssueIDs)
        knownAnomalousTorrentIDs.retainAll(liveIDs)
    }

    suspend fun rescanDiagnosticItems(items: List<TorrentTrackerDiagnostic>) {
        if (items.isEmpty()) return
        val grouped = items.map { it.torrent }.groupBy { it.serverID }
        for ((sid, torrents) in grouped) {
            val cli = client(sid) ?: continue
            try {
                val batch = cli.fetchTrackersBatch(torrents, maxConcurrency = 8, onProgress = null)
                for (t in torrents) {
                    cachedScannedTorrentIDs.add(t.id)
                    batch[t.hash]?.let { cachedScannedTrackersByTorrentID[t.id] = it }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Exception) {
            }
        }
        rebuildTrackerDiagnosticSummary()
    }

    suspend fun batchReannounceDiagnosticItems(items: List<TorrentTrackerDiagnostic>) {
        val torrents = items.map { it.torrent }
        if (torrents.isEmpty()) return
        performAction(torrents, "批量强制汇报") { cli, list -> cli.reannounceTorrents(list) }
        delay(1200L)
        rescanDiagnosticItems(items)
    }

    suspend fun batchRecheckDiagnosticItems(items: List<TorrentTrackerDiagnostic>) {
        val torrents = items.map { it.torrent }
        if (torrents.isEmpty()) return
        performAction(torrents, "一键验证种子文件") { cli, list -> cli.recheckTorrents(list) }
        delay(1200L)
        rescanDiagnosticItems(items)
    }

    suspend fun batchRewriteTrackers(
        items: List<TorrentTrackerDiagnostic>,
        rule: TrackerRewriteRule,
        reannounceAfter: Boolean
    ): RewriteBatchResult {
        if (!rule.isValid) {
            showToast("请填写完整的替换参数", isError = true)
            return RewriteBatchResult(0, 0, 0)
        }

        data class Outcome(
            val torrent: TorrentItem,
            val updatedTrackers: Int,
            val errorMessage: String?
        )

        var updatedTrackers = 0
        var skippedTorrents = 0
        var failedCount = 0
        val updatedTorrents = mutableListOf<TorrentItem>()
        val affectedServerIDs = mutableSetOf<String>()

        val groupedByServer = items.groupBy { it.torrent.serverID }
        for ((serverID, serverItems) in groupedByServer) {
            val cli = client(serverID)
            if (cli == null) {
                failedCount += serverItems.size
                continue
            }
            val semaphore = Semaphore(min(6, max(1, serverItems.size)))
            val outcomes = coroutineScope {
                serverItems.map { item ->
                    async {
                        semaphore.withPermit {
                            try {
                                val trackers = item.trackers.ifEmpty { cli.fetchTrackers(item.torrent) }
                                var count = 0
                                for (tr in trackers) {
                                    if (!TrackerDiagnosticsEngine.isRealTracker(tr)) continue
                                    val newURL = TrackerDiagnosticsEngine.rewriteTrackerURL(tr.url, rule) ?: continue
                                    cli.editTracker(item.torrent, origUrl = tr.url, newUrl = newURL, trackerId = tr.trId)
                                    count += 1
                                }
                                Outcome(item.torrent, count, null)
                            } catch (ce: CancellationException) {
                                throw ce
                            } catch (e: Exception) {
                                Outcome(item.torrent, 0, e.message ?: "替换失败")
                            }
                        }
                    }
                }.awaitAll()
            }

            for (outcome in outcomes) {
                if (outcome.errorMessage != null) {
                    failedCount += 1
                    AppLogger.shared.error("TrackerRescue", "${outcome.torrent.name}: 替换 Tracker 失败 - ${outcome.errorMessage}")
                } else if (outcome.updatedTrackers > 0) {
                    updatedTrackers += outcome.updatedTrackers
                    updatedTorrents.add(outcome.torrent)
                    affectedServerIDs.add(outcome.torrent.serverID)
                } else {
                    skippedTorrents += 1
                }
            }
        }

        if (reannounceAfter && updatedTorrents.isNotEmpty()) {
            for ((sid, list) in updatedTorrents.groupBy { it.serverID }) {
                val cli = client(sid) ?: continue
                try {
                    cli.reannounceTorrents(list)
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Exception) {
                }
            }
        }

        for (sid in affectedServerIDs) {
            nextMutationGeneration(sid)
            client(sid)?.invalidateInFlightSync()
            servers.firstOrNull { it.id == sid }?.let { srv ->
                refreshServer(srv, reset = false)
            }
        }

        if (reannounceAfter && updatedTorrents.isNotEmpty()) {
            delay(1000L)
        }
        rescanDiagnosticItems(items)

        AppLogger.shared.info(
            "TrackerRescue",
            "批量替换 Tracker 完成 (模式: ${rule.mode.title}, 更新: $updatedTrackers, 跳过: $skippedTorrents, 失败: $failedCount)"
        )
        showToast(
            "替换 Tracker 完成 (更新 $updatedTrackers 条，跳过 $skippedTorrents，失败 $failedCount)",
            isError = updatedTrackers == 0 && failedCount > 0
        )
        return RewriteBatchResult(updatedTrackers, skippedTorrents, failedCount)
    }

    suspend fun deleteDiagnosticTorrentsSafely(
        torrents: List<TorrentItem>,
        deleteFiles: Boolean,
        deleteCrossSeed: Boolean
    ) {
        if (torrents.isEmpty()) return
        deleteTorrentsSafely(torrents, deleteFiles = deleteFiles, deleteCrossSeed = deleteCrossSeed)
        val deletedIDs = torrents.mapTo(mutableSetOf()) { it.id }
        for (id in deletedIDs) {
            cachedScannedTrackersByTorrentID.remove(id)
            cachedScannedTorrentIDs.remove(id)
            knownAnomalousTorrentIDs.remove(id)
        }
        diagnosedIssueByTorrentID = diagnosedIssueByTorrentID - deletedIDs
        diagnosedIssueIDs = diagnosedIssueIDs - deletedIDs
        rebuildTrackerDiagnosticSummary()
    }

    fun dispose() {
        pollingJob?.cancel()
        pollingJob = null
        activePollingIntervalSeconds = null
        filterSortJob?.cancel()
        widgetSnapshotJob?.cancel()
        snapshotCacheLoadJob?.cancel()
        snapshotSaveJobs.values.forEach { it.cancel() }
        snapshotSaveJobs.clear()
        trackerScanJob?.cancel()
        toastJob?.cancel()
        val oldClients = clients.values.toList()
        clients.clear()
        oldClients.forEach { it.close() }
        scope.cancel()
    }
}

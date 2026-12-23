package io.github.almightymutsum1.torrdeck.ui.screens.torrents

import io.github.almightymutsum1.torrdeck.ui.theme.TorrDeckIcons
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import io.github.almightymutsum1.torrdeck.ui.theme.StethoscopeIcon
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.almightymutsum1.torrdeck.R
import io.github.almightymutsum1.torrdeck.core.engine.HRGuardEngine
import io.github.almightymutsum1.torrdeck.core.engine.TorrentEngine
import io.github.almightymutsum1.torrdeck.core.model.Formatters
import io.github.almightymutsum1.torrdeck.core.model.ServerConfig
import io.github.almightymutsum1.torrdeck.core.model.ServerPreferences
import io.github.almightymutsum1.torrdeck.core.model.ServerTransferState
import io.github.almightymutsum1.torrdeck.core.model.ServerType
import io.github.almightymutsum1.torrdeck.core.model.StatusTabKey
import io.github.almightymutsum1.torrdeck.core.model.TorrentFilterState
import io.github.almightymutsum1.torrdeck.core.model.TorrentItem
import io.github.almightymutsum1.torrdeck.ui.components.GlassTopBackButton
import io.github.almightymutsum1.torrdeck.ui.components.GlassTopBar
import io.github.almightymutsum1.torrdeck.ui.screens.overview.HareIcon
import io.github.almightymutsum1.torrdeck.ui.screens.overview.TortoiseIcon
import io.github.almightymutsum1.torrdeck.ui.screens.tools.HRDeleteWarningBanner
import io.github.almightymutsum1.torrdeck.ui.screens.tools.QuickSpeedSheet
import io.github.almightymutsum1.torrdeck.ui.theme.GlassChip
import io.github.almightymutsum1.torrdeck.ui.theme.GlassContentCard
import io.github.almightymutsum1.torrdeck.ui.theme.GlassIconButton
import io.github.almightymutsum1.torrdeck.ui.theme.GlassPillGroup
import io.github.almightymutsum1.torrdeck.ui.theme.LiquidGlassSurface
import io.github.almightymutsum1.torrdeck.ui.theme.LocalTorrDeckTheme
import io.github.almightymutsum1.torrdeck.ui.theme.withTabularDigits
import io.github.almightymutsum1.torrdeck.ui.viewmodel.AppState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TorrentsDashboardScreen(
    appState: AppState
) {
    val tokens = LocalTorrDeckTheme.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()

    var showFilterSheet by remember { mutableStateOf(false) }
    var showSortSheet by remember { mutableStateOf(false) }
    var showChartPanel by remember { mutableStateOf(false) }
    var showMoreMenu by remember { mutableStateOf(false) }
    var showSavePresetDialog by remember { mutableStateOf(false) }
    var showManagePresetsSheet by remember { mutableStateOf(false) }
    var quickSpeedServer by remember { mutableStateOf<ServerConfig?>(null) }
    var quickSpeedPrefs by remember { mutableStateOf<ServerPreferences?>(null) }
    var isLoadingQuickSpeedPrefs by remember { mutableStateOf(false) }
    var isRefreshing by remember { mutableStateOf(false) }
    var torrentPendingSingleDelete by remember { mutableStateOf<TorrentItem?>(null) }
    var openedSwipeTorrentID by remember { mutableStateOf<String?>(null) }
    val searchFocusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current

    LaunchedEffect(quickSpeedServer?.id) {
        val srv = quickSpeedServer
        if (srv == null) {
            quickSpeedPrefs = null
            isLoadingQuickSpeedPrefs = false
            return@LaunchedEffect
        }
        isLoadingQuickSpeedPrefs = true
        quickSpeedPrefs = try {
            appState.client(srv.id)?.fetchPreferences()
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
            null
        } finally {
            isLoadingQuickSpeedPrefs = false
        }
    }

    LaunchedEffect(appState.isTorrentSearchExpanded) {
        if (appState.isTorrentSearchExpanded) {
            try {
                searchFocusRequester.requestFocus()
            } catch (_: Exception) {
            }
            keyboardController?.show()
        } else {
            keyboardController?.hide()
        }
    }

    LaunchedEffect(listState) {
        snapshotFlow { listState.isScrollInProgress }.collect { scrolling ->
            if (scrolling) {
                if (openedSwipeTorrentID != null) {
                    openedSwipeTorrentID = null
                }
                if (appState.isTorrentSearchExpanded) {
                    keyboardController?.hide()
                }
            }
        }
    }
    LaunchedEffect(
        appState.isMultiSelectMode,
        appState.selectedServerID,
        appState.selectedStatusTab,
        appState.searchText
    ) {
        if (openedSwipeTorrentID != null) {
            openedSwipeTorrentID = null
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .testTag("screen_torrents")
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            TorrentsTopBar(
                appState = appState,
                showChartPanel = showChartPanel,
                onToggleChartPanel = { showChartPanel = !showChartPanel },
                onShowFilterSheet = { showFilterSheet = true },
                onShowSortSheet = { showSortSheet = true },
                showMoreMenu = showMoreMenu,
                onShowMoreMenuChange = { showMoreMenu = it },
                onForceFullRefresh = { scope.launch { appState.refreshAllServers(reset = true) } },
                searchFocusRequester = searchFocusRequester
            )

            PullToRefreshBox(
                isRefreshing = isRefreshing,
                onRefresh = {
                    if (appState.servers.isNotEmpty()) {
                        scope.launch {
                            isRefreshing = true
                            try {
                                appState.refreshAllServers(reset = true)
                            } finally {
                                isRefreshing = false
                            }
                        }
                    }
                },
                modifier = Modifier.weight(1f)
            ) {
                TorrentsListContent(
                    appState = appState,
                    listState = listState,
                    showChartPanel = showChartPanel,
                    openedSwipeTorrentID = openedSwipeTorrentID,
                    onOpenedSwipeTorrentIDChange = { openedSwipeTorrentID = it },
                    onToggleAltSpeed = { srv -> scope.launch { appState.toggleAltSpeedLimits(srv) } },
                    onOpenQuickSpeed = { srv -> quickSpeedServer = srv },
                    onRequestSaveCurrentView = { showSavePresetDialog = true },
                    onOpenManagePresets = { showManagePresetsSheet = true },
                    onRequestSingleDelete = { torrentPendingSingleDelete = it }
                )
            }
        }

        // Bottom floating multi-select bar
        if (appState.isMultiSelectMode) {
            TorrentMultiSelectBar(
                appState = appState,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .windowInsetsPadding(WindowInsets.navigationBars)
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            )
        }
    }

    if (showFilterSheet) {
        TorrentFilterSheetDialog(
            appState = appState,
            onDismiss = { showFilterSheet = false }
        )
    }

    if (showSortSheet) {
        TorrentSortSheetDialog(
            appState = appState,
            onDismiss = { showSortSheet = false }
        )
    }

    if (showSavePresetDialog) {
        SaveFilterPresetDialog(
            onDismiss = { showSavePresetDialog = false },
            onConfirm = { name ->
                showSavePresetDialog = false
                appState.saveCurrentFilterAsPreset(name)
            }
        )
    }

    if (showManagePresetsSheet) {
        ManageSavedPresetsSheet(
            presets = appState.settings.savedFilterPresets,
            onApply = { preset -> appState.applySavedFilterPreset(preset) },
            onDelete = { preset -> appState.deleteSavedFilterPreset(preset.id) },
            onDismiss = { showManagePresetsSheet = false }
        )
    }

    quickSpeedServer?.let { srv ->
        QuickSpeedSheet(
            serverName = srv.name,
            serverType = srv.type,
            transferState = appState.transferStateByServer[srv.id] ?: ServerTransferState(),
            preferences = quickSpeedPrefs,
            presets = appState.settings.speedLimitPresets,
            isLoadingPreferences = isLoadingQuickSpeedPrefs,
            onApplyLimits = { dl, ul ->
                appState.applyGlobalSpeedLimits(srv.id, dl, ul)
            },
            onToggleAltSpeed = { _ ->
                scope.launch { appState.toggleAltSpeedLimits(srv) }
            },
            onSaveSchedule = { prefs ->
                quickSpeedPrefs = prefs
                appState.saveSpeedSchedule(srv.id, prefs)
            },
            onUpdatePresets = { presets ->
                appState.updateSpeedLimitPresets(presets)
            },
            onDismiss = { quickSpeedServer = null }
        )
    }

    torrentPendingSingleDelete?.let { target ->
        val serverPool = appState.torrentsByServer[target.serverID] ?: appState.allTorrents
        val crossCount = remember(target.id, serverPool) {
            TorrentEngine.findCrossSeeds(listOf(target), serverPool).size
        }
        val hrDeleteRisk = remember(
            target.id,
            target.seedingTime,
            target.ratio,
            target.trackerDomain,
            appState.hrRuleIndex
        ) {
            appState.summarizeDeleteRisk(listOf(target))
        }

        AlertDialog(
            onDismissRequest = { torrentPendingSingleDelete = null },
            title = {
                Text(
                    text = "删除种子：${target.name}",
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    HRDeleteWarningBanner(summary = hrDeleteRisk)

                    Text(
                        text = if (crossCount > 0) {
                            "检测到同服务器另有 $crossCount 个辅种任务，请选择删除方式："
                        } else {
                            "请选择删除方式："
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = tokens.textSecondary
                    )

                    TextButton(
                        onClick = {
                            torrentPendingSingleDelete = null
                            scope.launch {
                                appState.deleteTorrentsSafely(
                                    listOf(target),
                                    deleteFiles = false,
                                    deleteCrossSeed = false
                                )
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("仅删除种子（保留文件）", modifier = Modifier.fillMaxWidth())
                    }

                    TextButton(
                        onClick = {
                            torrentPendingSingleDelete = null
                            scope.launch {
                                appState.deleteTorrentsSafely(
                                    listOf(target),
                                    deleteFiles = true,
                                    deleteCrossSeed = false
                                )
                            }
                        },
                        colors = ButtonDefaults.textButtonColors(contentColor = tokens.red),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = if (crossCount > 0) "无辅种时删除文件 (另有辅种 $crossCount)" else "删除种子并删除文件",
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    if (crossCount > 0) {
                        TextButton(
                            onClick = {
                                torrentPendingSingleDelete = null
                                scope.launch {
                                    appState.deleteTorrentsSafely(
                                        listOf(target),
                                        deleteFiles = true,
                                        deleteCrossSeed = true
                                    )
                                }
                            },
                            colors = ButtonDefaults.textButtonColors(contentColor = tokens.red),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("同时删除辅种与文件 (${crossCount + 1})", modifier = Modifier.fillMaxWidth())
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = { torrentPendingSingleDelete = null }) {
                    Text("取消")
                }
            }
        )
    }
}

@Composable
private fun TorrentsTopBar(
    appState: AppState,
    showChartPanel: Boolean,
    onToggleChartPanel: () -> Unit,
    onShowFilterSheet: () -> Unit,
    onShowSortSheet: () -> Unit,
    showMoreMenu: Boolean,
    onShowMoreMenuChange: (Boolean) -> Unit,
    onForceFullRefresh: () -> Unit,
    searchFocusRequester: FocusRequester
) {
    val tokens = LocalTorrDeckTheme.current
    if (appState.isTorrentSearchExpanded) {
        GlassTopBar(
            title = "",
            leadingOverride = {
                GlassTopBackButton(
                    onClick = { appState.isTorrentSearchExpanded = false },
                    modifier = Modifier.testTag("torrents_search_close")
                )
            },
            titleContent = {
                InlineTopBarSearchField(
                    query = appState.searchText,
                    onQueryChange = { appState.searchText = it },
                    focusRequester = searchFocusRequester,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        )
    } else {
        val stats = appState.aggregatedTransferState
        val dashboardSubtitle = if (appState.servers.isEmpty()) {
            null
        } else {
            "${appState.filteredTorrents.size}/${appState.scopedTorrentCount} 种子 · ↑${Formatters.speed(stats.upInfoSpeed)} ↓${Formatters.speed(stats.dlInfoSpeed)}"
        }
        GlassTopBar(
            title = appState.activeServer?.name ?: "全部服务器",
            subtitle = dashboardSubtitle,
            actions = {
                GlassPillGroup {
                    if (appState.servers.isNotEmpty()) {
                        ToolbarPillIcon(
                            icon = TorrDeckIcons.Search,
                            contentDescription = "搜索种子",
                            tint = if (appState.searchText.isNotBlank()) tokens.accent else tokens.textPrimary,
                            onClick = { appState.isTorrentSearchExpanded = true },
                            testTag = "torrents_search_button"
                        )
                    }
                    ToolbarPillIcon(
                        icon = TorrDeckIcons.BarChart,
                        contentDescription = "统计图表",
                        tint = if (showChartPanel) tokens.accent else tokens.textPrimary,
                        onClick = onToggleChartPanel,
                        testTag = "torrents_chart_toggle_button"
                    )
                    ToolbarPillIcon(
                        icon = TorrDeckIcons.FilterList,
                        contentDescription = "筛选种子",
                        tint = if (appState.settings.savedFilter.isEmpty) tokens.textPrimary else tokens.accent,
                        onClick = onShowFilterSheet,
                        testTag = "torrents_filter_button"
                    )
                    ToolbarPillIcon(
                        icon = TorrDeckIcons.SwapVert,
                        contentDescription = "排序与标签布局",
                        tint = tokens.textPrimary,
                        onClick = onShowSortSheet,
                        testTag = "torrents_sort_button"
                    )
                }

                GlassPillGroup {
                    if (appState.isMultiSelectMode) {
                        Text(
                            text = "完成",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = tokens.accent,
                            modifier = Modifier
                                .clip(CircleShape)
                                .clickable { appState.exitMultiSelect() }
                                .padding(horizontal = 10.dp, vertical = 6.dp)
                                .testTag("torrents_multi_select_done_button")
                        )
                    } else {
                        ToolbarPillIcon(
                            icon = TorrDeckIcons.Add,
                            contentDescription = "添加种子",
                            tint = tokens.accent,
                            onClick = { appState.showAddTorrentSheet = true },
                            testTag = "torrents_add_button"
                        )
                    }

                    Box {
                        ToolbarPillIcon(
                            icon = TorrDeckIcons.MoreHoriz,
                            contentDescription = "更多操作",
                            tint = tokens.textPrimary,
                            onClick = { onShowMoreMenuChange(true) },
                            testTag = "torrents_more_button"
                        )

                        DropdownMenu(
                            expanded = showMoreMenu,
                            onDismissRequest = { onShowMoreMenuChange(false) }
                        ) {
                            DropdownMenuItem(
                                text = { Text("添加种子") },
                                leadingIcon = { Icon(TorrDeckIcons.AddCircle, contentDescription = null) },
                                onClick = {
                                    onShowMoreMenuChange(false)
                                    appState.showAddTorrentSheet = true
                                }
                            )
                            DropdownMenuItem(
                                text = { Text(if (appState.isMultiSelectMode) "退出多选" else "批量多选") },
                                leadingIcon = { Icon(TorrDeckIcons.Checklist, contentDescription = null) },
                                onClick = {
                                    onShowMoreMenuChange(false)
                                    if (appState.isMultiSelectMode) {
                                        appState.exitMultiSelect()
                                    } else {
                                        appState.enterMultiSelect()
                                    }
                                }
                            )
                            if (appState.isMultiSelectMode) {
                                DropdownMenuItem(
                                    text = { Text("全选当前列表") },
                                    leadingIcon = { Icon(TorrDeckIcons.CheckCircle, contentDescription = null) },
                                    onClick = {
                                        onShowMoreMenuChange(false)
                                        appState.selectAllFilteredTorrents()
                                    }
                                )
                            }
                            DropdownMenuItem(
                                text = { Text("红种与 Tracker 诊断") },
                                leadingIcon = { Icon(StethoscopeIcon, contentDescription = null) },
                                onClick = {
                                    onShowMoreMenuChange(false)
                                    appState.openTrackerDiagnostics(
                                        serverID = appState.selectedServerID,
                                        autoScan = true
                                    )
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("全量强制刷新") },
                                leadingIcon = { Icon(TorrDeckIcons.Refresh, contentDescription = null) },
                                onClick = {
                                    onShowMoreMenuChange(false)
                                    onForceFullRefresh()
                                }
                            )
                        }
                    }
                }
            }
        )
    }
}

@Composable
private fun TorrentsListContent(
    appState: AppState,
    listState: androidx.compose.foundation.lazy.LazyListState,
    showChartPanel: Boolean,
    openedSwipeTorrentID: String?,
    onOpenedSwipeTorrentIDChange: (String?) -> Unit,
    onToggleAltSpeed: (ServerConfig) -> Unit,
    onOpenQuickSpeed: (ServerConfig) -> Unit,
    onRequestSaveCurrentView: () -> Unit,
    onOpenManagePresets: () -> Unit,
    onRequestSingleDelete: (TorrentItem) -> Unit
) {
    val filteredItems = appState.filteredTorrents
    val bottomPadding = if (appState.isMultiSelectMode) 156.dp else 20.dp
    val showHrBadges = appState.settings.showHRBadgesInList
    val hrRuleIndex = appState.hrRuleIndex

    LazyColumn(
        state = listState,
        modifier = Modifier
            .fillMaxSize()
            .testTag("torrents_lazy_column"),
        contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 6.dp, bottom = bottomPadding),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (appState.servers.isEmpty()) {
            item(key = "no_server_empty", contentType = "empty_server") {
                NoServerEmptyCard(
                    onAddServer = { appState.openServersManagement() }
                )
            }
        } else {
            item(key = "server_switcher", contentType = "server_switcher") {
                ServerSwitcherStrip(
                    appState = appState,
                    onSelectAll = { appState.selectServerAndRefresh(null, reset = false) },
                    onSelectServer = { srv -> appState.selectServerAndRefresh(srv, reset = false) }
                )
            }

            if (appState.settings.displayTotalSpeed || appState.settings.displayStatistical) {
                item(key = "stats_summary", contentType = "stats_summary") {
                    TorrentsStatsSummaryCard(
                        appState = appState,
                        onToggleAltSpeed = onToggleAltSpeed,
                        onOpenQuickSpeed = onOpenQuickSpeed
                    )
                }
            }

            appState.selectedServerID?.let { sid ->
                item(key = "speed_chart_$sid", contentType = "speed_chart") {
                    SpeedLineChartCard(
                        samples = appState.speedHistoryByServer[sid].orEmpty()
                    )
                }
            }

            if (showChartPanel) {
                item(key = "bar_chart", contentType = "bar_chart") {
                    TrackerBarChartCard(appState = appState)
                }
            }

            item(key = "status_tabs", contentType = "status_tabs") {
                StatusTabsStrip(appState = appState)
            }

            if (appState.settings.showSavedViewBar) {
                item(key = "saved_view_bar", contentType = "saved_view_bar") {
                    SavedViewChipBar(
                        savedPresets = appState.settings.savedFilterPresets,
                        activePresetId = appState.settings.savedFilter.activePresetId,
                        onApplyPreset = { preset -> appState.applySavedFilterPreset(preset) },
                        onClearPreset = { appState.clearSavedFilterPreset() },
                        onRequestSaveCurrent = onRequestSaveCurrentView,
                        onOpenManageSheet = onOpenManagePresets
                    )
                }
            }

            val activeQuery = appState.searchText.trim()
            if (!appState.isTorrentSearchExpanded && activeQuery.isNotEmpty()) {
                item(key = "active_search_filter_chip", contentType = "active_search_chip") {
                    ActiveSearchFilterChip(
                        query = activeQuery,
                        onEdit = { appState.isTorrentSearchExpanded = true },
                        onClear = { appState.searchText = "" }
                    )
                }
            }

            if (appState.selectedStatusTab == StatusTabKey.ERRORED) {
                item(key = "diagnostics_banner", contentType = "diagnostics_banner") {
                    TrackerDiagnosticsBannerCard(appState = appState)
                }
            }

            if (filteredItems.isEmpty()) {
                item(key = "empty_torrents", contentType = "empty_torrents") {
                    NoTorrentsEmptyCard(
                        hasFilters = !appState.settings.savedFilter.isEmpty || appState.searchText.isNotEmpty(),
                        onClearFilters = {
                            appState.searchText = ""
                            appState.selectedStatusTab = StatusTabKey.ALL
                            appState.updateSettings { it.copy(savedFilter = TorrentFilterState()) }
                        }
                    )
                }
            } else {
                items(
                    items = filteredItems,
                    key = { it.id },
                    contentType = { "torrent_row" }
                ) { torrent ->
                    val isMultiSelect = appState.isMultiSelectMode
                    val isSelected = isMultiSelect && torrent.id in appState.selectedTorrentIDs
                    val diagnostic = appState.diagnosedIssueByTorrentID[torrent.id]
                    val hrEvaluation = remember(
                        torrent.id,
                        torrent.seedingTime,
                        torrent.ratio,
                        torrent.trackerDomain,
                        hrRuleIndex,
                        showHrBadges
                    ) {
                        if (showHrBadges && hrRuleIndex.hasRules) {
                            HRGuardEngine.evaluate(torrent, hrRuleIndex)
                        } else {
                            null
                        }
                    }

                    SwipeToDeleteRow(
                        itemId = torrent.id,
                        openedId = openedSwipeTorrentID,
                        onOpenedIdChange = onOpenedSwipeTorrentIDChange,
                        isMultiSelectMode = isMultiSelect,
                        isListScrollingProvider = { listState.isScrollInProgress },
                        onTap = { appState.openDetail(torrent.id) },
                        onMultiSelectToggle = { appState.toggleTorrentSelection(torrent.id) },
                        onLongPressMultiSelect = {
                            onOpenedSwipeTorrentIDChange(null)
                            appState.enterMultiSelect(torrent.id)
                        },
                        onDelete = { onRequestSingleDelete(torrent) }
                    ) {
                        TorrentRowCard(
                            torrent = torrent,
                            isMultiSelectMode = isMultiSelect,
                            isSelected = isSelected,
                            diagnostic = diagnostic,
                            hrEvaluation = hrEvaluation
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ToolbarPillIcon(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
    tint: Color,
    onClick: () -> Unit,
    testTag: String
) {
    Box(
        modifier = Modifier
            .size(34.dp)
            .clip(CircleShape)
            .clickable(onClickLabel = contentDescription, onClick = onClick)
            .testTag(testTag),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = tint,
            modifier = Modifier.size(19.dp)
        )
    }
}

@Composable
private fun ServerSwitcherStrip(
    appState: AppState,
    onSelectAll: () -> Unit,
    onSelectServer: (io.github.almightymutsum1.torrdeck.core.model.ServerConfig) -> Unit
) {
    LazyRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(vertical = 2.dp),
        modifier = Modifier.testTag("torrents_server_switcher")
    ) {
        if (appState.servers.size > 1) {
            item(key = "srv_all") {
                GlassChip(
                    title = "全部 (${appState.totalTorrentCount})",
                    isSelected = appState.selectedServerID == null,
                    onClick = onSelectAll,
                    modifier = Modifier.testTag("server_chip_all")
                )
            }
        }
        items(
            items = appState.servers,
            key = { it.id }
        ) { srv ->
            val selected = appState.selectedServerID == srv.id
            val count = appState.serverCountsByServer[srv.id]?.total ?: 0
            val conn = appState.connectionStates[srv.id]
            val route = appState.activeRouteByServer[srv.id]
            val routeTag = if (srv.hasLocalURL && conn?.isConnected == true && route != null) {
                " · ${route.badgeLabel}"
            } else {
                ""
            }
            val assetId = when (srv.type) {
                ServerType.QBITTORRENT -> R.drawable.qbittorrent
                ServerType.TRANSMISSION -> R.drawable.transmission
            }
            GlassChip(
                title = "${srv.name}$routeTag ($count)",
                assetResId = assetId,
                isSelected = selected,
                onClick = { onSelectServer(srv) },
                modifier = Modifier.testTag("server_chip_${srv.id}")
            )
        }
    }
}

@Composable
private fun TorrentsStatsSummaryCard(
    appState: AppState,
    onToggleAltSpeed: (ServerConfig) -> Unit,
    onOpenQuickSpeed: (ServerConfig) -> Unit
) {
    val tokens = LocalTorrDeckTheme.current
    val stats = appState.aggregatedTransferState
    val activeSrv = appState.activeServer

    GlassContentCard(
        cornerRadius = 22.dp,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("torrents_stats_summary_card")
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(
                    horizontalAlignment = Alignment.Start,
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Icon(
                            imageVector = TorrDeckIcons.ArrowUpward,
                            contentDescription = null,
                            tint = tokens.textSecondary,
                            modifier = Modifier.size(11.dp)
                        )
                        Text(
                            text = "上传速度",
                            style = MaterialTheme.typography.labelSmall,
                            color = tokens.textSecondary
                        )
                    }
                    Text(
                        text = Formatters.speed(stats.upInfoSpeed),
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontSize = 19.sp,
                            fontWeight = FontWeight.Bold
                        ).withTabularDigits(),
                        color = tokens.uploadGreen
                    )
                }

                Column(
                    horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Icon(
                            imageVector = TorrDeckIcons.ArrowDownward,
                            contentDescription = null,
                            tint = tokens.textSecondary,
                            modifier = Modifier.size(11.dp)
                        )
                        Text(
                            text = "下载速度",
                            style = MaterialTheme.typography.labelSmall,
                            color = tokens.textSecondary
                        )
                    }
                    Text(
                        text = Formatters.speed(stats.dlInfoSpeed),
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontSize = 19.sp,
                            fontWeight = FontWeight.Bold
                        ).withTabularDigits(),
                        color = tokens.downloadBlue
                    )
                }
            }

            if (appState.settings.displayStatistical) {
                HorizontalDivider(
                    thickness = 0.75.dp,
                    color = tokens.textPrimary.copy(alpha = 0.10f)
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    StatMiniItem(
                        title = "种子总数",
                        value = "${appState.filteredTorrents.size}/${appState.scopedTorrentCount}",
                        modifier = Modifier.weight(1f)
                    )
                    StatMiniItem(
                        title = "剩余空间",
                        value = Formatters.bytes(stats.freeSpaceOnDisk),
                        modifier = Modifier.weight(1f)
                    )
                    StatMiniItem(
                        title = "总上传",
                        value = Formatters.bytes(stats.alltimeUl),
                        modifier = Modifier.weight(1f)
                    )
                    if (activeSrv != null) {
                        val hasCustomSpeedLimit = stats.dlRateLimit > 0L || stats.upRateLimit > 0L
                        GlassIconButton(
                            onClick = { onOpenQuickSpeed(activeSrv) },
                            contentDescription = "快捷限速与定时计划",
                            size = 36.dp,
                            modifier = Modifier.testTag("torrents_quick_speed_button")
                        ) {
                            Icon(
                                imageVector = TorrDeckIcons.Speed,
                                contentDescription = "快捷限速与定时计划",
                                tint = if (hasCustomSpeedLimit) tokens.accent else tokens.textSecondary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        GlassIconButton(
                            onClick = { onToggleAltSpeed(activeSrv) },
                            contentDescription = "切换备用限速",
                            size = 36.dp,
                            modifier = Modifier.testTag("alt_speed_toggle_button")
                        ) {
                            Icon(
                                imageVector = if (stats.useAltSpeedLimits) TortoiseIcon else HareIcon,
                                contentDescription = "切换备用限速",
                                tint = if (stats.useAltSpeedLimits) tokens.orange else tokens.textSecondary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StatMiniItem(
    title: String,
    value: String,
    modifier: Modifier = Modifier
) {
    val tokens = LocalTorrDeckTheme.current
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
            color = tokens.textSecondary,
            maxLines = 1
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall.copy(
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold
            ).withTabularDigits(),
            color = tokens.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun StatusTabsStrip(appState: AppState) {
    val visibleTabs = appState.settings.customStatusOrder.filter { it.isVisible }
    val counts = appState.statusTabCounts

    LazyRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(vertical = 2.dp),
        modifier = Modifier.testTag("torrents_status_tabs_strip")
    ) {
        items(
            items = visibleTabs,
            key = { it.key.rawValue }
        ) { cfg ->
            val count = counts[cfg.key] ?: 0
            GlassChip(
                title = "${cfg.key.displayName} $count",
                isSelected = appState.selectedStatusTab == cfg.key,
                onClick = { appState.selectedStatusTab = cfg.key },
                modifier = Modifier.testTag("status_tab_${cfg.key.rawValue}")
            )
        }
    }
}

@Composable
private fun TrackerDiagnosticsBannerCard(appState: AppState) {
    val tokens = LocalTorrDeckTheme.current
    val suspected = appState.scopedSuspectedRedTorrentCount
    val hasDiagnosed = appState.diagnosedIssueIDs.isNotEmpty()

    GlassContentCard(
        cornerRadius = 16.dp,
        tint = tokens.red.copy(alpha = 0.12f),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("torrents_diagnostics_banner")
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = StethoscopeIcon,
                contentDescription = null,
                tint = tokens.red,
                modifier = Modifier.size(22.dp)
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = "红种与 Tracker 异常诊断",
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                    color = tokens.textPrimary
                )
                Text(
                    text = if (suspected > 0) {
                        "有 $suspected 个任务疑似红种或报错，点此排查原因并批量处理"
                    } else {
                        "部分 PT 红种在列表里只显示等待做种，进入诊断可查出具体的 Tracker 报错"
                    },
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                    color = tokens.textSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (suspected > 0 || hasDiagnosed) {
                    LiquidGlassSurface(
                        shape = CircleShape,
                        modifier = Modifier.clickable { appState.applyQuickTrackerIssueFilter() }
                    ) {
                        Text(
                            text = "筛选红种",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = tokens.accent,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp)
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(tokens.red)
                        .clickable {
                            appState.openTrackerDiagnostics(
                                serverID = appState.selectedServerID,
                                autoScan = true
                            )
                        }
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                        .testTag("diagnostics_banner_go_button")
                ) {
                    Text(
                        text = "去诊断",
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = Color.White
                    )
                }
            }
        }
    }
}

@Composable
private fun InlineTopBarSearchField(
    query: String,
    onQueryChange: (String) -> Unit,
    focusRequester: FocusRequester,
    modifier: Modifier = Modifier
) {
    val tokens = LocalTorrDeckTheme.current

    LiquidGlassSurface(
        shape = CircleShape,
        modifier = modifier.testTag("torrents_search_capsule")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = TorrDeckIcons.Search,
                contentDescription = "搜索",
                tint = tokens.textSecondary,
                modifier = Modifier.size(18.dp)
            )
            Box(modifier = Modifier.weight(1f)) {
                if (query.isEmpty()) {
                    Text(
                        text = "搜索名称、Hash、Tracker、分类、路径",
                        style = MaterialTheme.typography.bodyMedium,
                        color = tokens.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                BasicTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyMedium.copy(color = tokens.textPrimary),
                    cursorBrush = SolidColor(tokens.accent),
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(focusRequester)
                        .testTag("torrents_search_input")
                )
            }
            if (query.isNotEmpty()) {
                Icon(
                    imageVector = TorrDeckIcons.Cancel,
                    contentDescription = "清空搜索",
                    tint = tokens.textSecondary,
                    modifier = Modifier
                        .size(18.dp)
                        .clickable { onQueryChange("") }
                        .testTag("torrents_search_clear")
                )
            }
        }
    }
}

@Composable
private fun ActiveSearchFilterChip(
    query: String,
    onEdit: () -> Unit,
    onClear: () -> Unit
) {
    val tokens = LocalTorrDeckTheme.current
    GlassContentCard(
        cornerRadius = 16.dp,
        tint = tokens.accent.copy(alpha = 0.08f),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("torrents_active_search_chip")
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = TorrDeckIcons.Search,
                contentDescription = null,
                tint = tokens.accent,
                modifier = Modifier.size(16.dp)
            )
            Text(
                text = "搜索筛选：$query",
                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                color = tokens.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            LiquidGlassSurface(
                shape = CircleShape,
                modifier = Modifier
                    .clickable(onClick = onEdit)
                    .testTag("torrents_active_search_edit")
            ) {
                Text(
                    text = "编辑",
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = tokens.accent,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                )
            }
            LiquidGlassSurface(
                shape = CircleShape,
                modifier = Modifier
                    .clickable(onClick = onClear)
                    .testTag("torrents_active_search_clear")
            ) {
                Text(
                    text = "清除",
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = tokens.textSecondary,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                )
            }
        }
    }
}

@Composable
private fun NoServerEmptyCard(onAddServer: () -> Unit) {
    val tokens = LocalTorrDeckTheme.current
    GlassContentCard(
        cornerRadius = 24.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Image(
                painter = painterResource(id = R.drawable.empty),
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier.height(150.dp)
            )
            Text(
                text = "尚未添加下载服务器",
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = tokens.textPrimary
            )
            Text(
                text = "添加 qBittorrent 或 Transmission 服务器后即可管理种子",
                style = MaterialTheme.typography.bodyMedium,
                color = tokens.textSecondary,
                textAlign = TextAlign.Center
            )
            Button(
                onClick = onAddServer,
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(containerColor = tokens.accent)
            ) {
                Icon(TorrDeckIcons.AddCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("前往添加服务器")
            }
        }
    }
}

@Composable
private fun NoTorrentsEmptyCard(
    hasFilters: Boolean,
    onClearFilters: () -> Unit
) {
    val tokens = LocalTorrDeckTheme.current
    GlassContentCard(
        cornerRadius = 24.dp,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("torrents_empty_card")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Image(
                painter = painterResource(id = R.drawable.empty),
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier.height(130.dp)
            )
            Text(
                text = "未获取到匹配种子",
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = tokens.textPrimary
            )
            if (hasFilters) {
                LiquidGlassSurface(
                    shape = CircleShape,
                    modifier = Modifier.clickable(onClick = onClearFilters)
                ) {
                    Text(
                        text = "清除筛选与搜索",
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = tokens.accent,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                    )
                }
            }
        }
    }
}

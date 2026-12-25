package io.github.almightymutsum1.torrdeck.ui.screens.overview

import io.github.almightymutsum1.torrdeck.ui.theme.TorrDeckIcons
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.almightymutsum1.torrdeck.R
import io.github.almightymutsum1.torrdeck.core.engine.AppLogger
import io.github.almightymutsum1.torrdeck.core.model.Formatters
import io.github.almightymutsum1.torrdeck.core.model.ServerConfig
import io.github.almightymutsum1.torrdeck.core.model.ServerConnectionState
import io.github.almightymutsum1.torrdeck.core.model.ServerEndpointRoute
import io.github.almightymutsum1.torrdeck.core.model.ServerPreferences
import io.github.almightymutsum1.torrdeck.core.model.ServerTransferState
import io.github.almightymutsum1.torrdeck.core.model.ServerType
import io.github.almightymutsum1.torrdeck.ui.components.GlassTopBar
import io.github.almightymutsum1.torrdeck.ui.screens.tools.QuickSpeedSheet
import io.github.almightymutsum1.torrdeck.ui.theme.GlassContentCard
import io.github.almightymutsum1.torrdeck.ui.theme.GlassIconButton
import io.github.almightymutsum1.torrdeck.ui.theme.LiquidGlassSurface
import io.github.almightymutsum1.torrdeck.ui.theme.LocalTorrDeckTheme
import io.github.almightymutsum1.torrdeck.ui.theme.withTabularDigits
import io.github.almightymutsum1.torrdeck.ui.viewmodel.AppState
import io.github.almightymutsum1.torrdeck.ui.viewmodel.RootDestination
import io.github.almightymutsum1.torrdeck.ui.viewmodel.ServerTorrentCounts
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.util.Locale

internal val TortoiseIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "Tortoise",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        path(
            fill = SolidColor(Color.Black),
            stroke = null
        ) {
            // Dome shell
            moveTo(4f, 14f)
            curveTo(4f, 9.2f, 7.6f, 6.5f, 11.5f, 6.5f)
            curveTo(14.8f, 6.5f, 17.5f, 8.8f, 18f, 12.2f)
            lineTo(18f, 14f)
            close()
            // Head
            moveTo(18.2f, 11.5f)
            curveTo(20.2f, 11.2f, 21.8f, 12.2f, 21.8f, 13.5f)
            curveTo(21.8f, 14.6f, 20.5f, 15.2f, 18.2f, 15f)
            close()
            // Legs & tail
            moveTo(6f, 14.5f)
            lineTo(8.2f, 14.5f)
            lineTo(7.8f, 17.5f)
            lineTo(5.6f, 17.5f)
            close()
            moveTo(13.8f, 14.5f)
            lineTo(16f, 14.5f)
            lineTo(15.6f, 17.5f)
            lineTo(13.4f, 17.5f)
            close()
            moveTo(2.4f, 13.6f)
            lineTo(4.2f, 13.2f)
            lineTo(4.2f, 14.5f)
            close()
        }
    }.build()
}

internal val HareIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "Hare",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        path(
            fill = SolidColor(Color.Black),
            stroke = null
        ) {
            // Body
            moveTo(5.5f, 15f)
            curveTo(5.5f, 11.8f, 8.5f, 9.8f, 12.5f, 10.2f)
            curveTo(15.2f, 10.5f, 17f, 12.2f, 16.8f, 15f)
            lineTo(16.5f, 17f)
            lineTo(6.5f, 17f)
            close()
            // Head & ears
            moveTo(15.4f, 10.8f)
            curveTo(15.4f, 9f, 16.8f, 7.8f, 18.6f, 8f)
            curveTo(20.1f, 8.2f, 21.2f, 9.3f, 21f, 10.6f)
            curveTo(20.8f, 11.7f, 19.6f, 12.3f, 18f, 12.4f)
            close()
            // Long ear
            moveTo(15.6f, 8.2f)
            lineTo(13.4f, 4.2f)
            lineTo(14.9f, 3.6f)
            lineTo(17.2f, 7.8f)
            close()
            moveTo(17.5f, 7.8f)
            lineTo(16.6f, 3.8f)
            lineTo(18f, 3.6f)
            lineTo(19f, 8f)
            close()
            // Tail
            moveTo(4f, 14.4f)
            curveTo(3.2f, 14.4f, 2.8f, 15.6f, 3.6f, 16.2f)
            curveTo(4.4f, 16.8f, 5.5f, 16.2f, 5.5f, 15.2f)
            close()
        }
    }.build()
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OverviewDashboardScreen(
    appState: AppState
) {
    val tokens = LocalTorrDeckTheme.current
    val scope = rememberCoroutineScope()
    var isRefreshing by remember { mutableStateOf(false) }
    var serverToDelete by remember { mutableStateOf<ServerConfig?>(null) }
    var editingServer by remember { mutableStateOf<ServerConfig?>(null) }
    var healthSheetServer by remember { mutableStateOf<ServerConfig?>(null) }
    var healthPrefs by remember { mutableStateOf<ServerPreferences?>(null) }
    var isLoadingHealthPrefs by remember { mutableStateOf(false) }
    var isTestingPort by remember { mutableStateOf(false) }
    var lastPortTestResult by remember { mutableStateOf<Boolean?>(null) }
    var portTestError by remember { mutableStateOf<String?>(null) }
    var quickSpeedServer by remember { mutableStateOf<ServerConfig?>(null) }
    var quickSpeedPrefs by remember { mutableStateOf<ServerPreferences?>(null) }
    var isLoadingQuickSpeedPrefs by remember { mutableStateOf(false) }

    LaunchedEffect(healthSheetServer?.id) {
        val srv = healthSheetServer
        lastPortTestResult = null
        portTestError = null
        if (srv == null) {
            healthPrefs = null
            isLoadingHealthPrefs = false
            return@LaunchedEffect
        }
        val cli = appState.client(srv.id)
        if (cli == null) {
            healthPrefs = null
            isLoadingHealthPrefs = false
            return@LaunchedEffect
        }
        isLoadingHealthPrefs = true
        try {
            healthPrefs = cli.fetchPreferences()
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            AppLogger.shared.error("ServerHealth[${srv.name}]", "获取服务器设置失败: ${e.message ?: "未知错误"}")
            healthPrefs = null
        } finally {
            isLoadingHealthPrefs = false
        }
    }

    LaunchedEffect(quickSpeedServer?.id) {
        val srv = quickSpeedServer
        if (srv == null) {
            quickSpeedPrefs = null
            isLoadingQuickSpeedPrefs = false
            return@LaunchedEffect
        }
        val cli = appState.client(srv.id)
        if (cli == null) {
            quickSpeedPrefs = null
            isLoadingQuickSpeedPrefs = false
            return@LaunchedEffect
        }
        isLoadingQuickSpeedPrefs = true
        try {
            quickSpeedPrefs = cli.fetchPreferences()
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            AppLogger.shared.error("QuickSpeed[${srv.name}]", "获取服务器设置失败: ${e.message ?: "未知错误"}")
            quickSpeedPrefs = null
        } finally {
            isLoadingQuickSpeedPrefs = false
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .testTag("screen_overview")
    ) {
        OverviewTopBar(
            appState = appState,
            isRefreshing = isRefreshing,
            onRefreshAll = {
                if (appState.servers.isNotEmpty() && !isRefreshing) {
                    scope.launch {
                        isRefreshing = true
                        try {
                            appState.refreshAllServers(reset = true, includeAllServers = true)
                        } finally {
                            isRefreshing = false
                        }
                    }
                }
            }
        )

        PullToRefreshBox(
            isRefreshing = isRefreshing,
            onRefresh = {
                if (appState.servers.isNotEmpty()) {
                    scope.launch {
                        isRefreshing = true
                        try {
                            appState.refreshAllServers(reset = true, includeAllServers = true)
                        } finally {
                            isRefreshing = false
                        }
                    }
                }
            },
            modifier = Modifier.weight(1f)
        ) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.navigationBars)
                    .testTag("overview_lazy_column"),
                contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 8.dp, bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                if (appState.servers.isEmpty()) {
                    item(key = "empty_servers", contentType = "empty_servers") {
                        EmptyServersOverviewCard(
                            onAddServer = { appState.openServersManagement() }
                        )
                    }
                } else {
                    item(key = "overall_summary", contentType = "overall_summary") {
                        OverallSummaryCard(appState = appState)
                    }

                    item(key = "server_section_header", contentType = "server_section_header") {
                        ServerSectionHeader(
                            serverCount = appState.servers.size,
                            onManageClick = { appState.openServersManagement() }
                        )
                    }

                    itemsIndexed(
                        items = appState.servers,
                        key = { _, srv -> srv.id },
                        contentType = { _, _ -> "server_card" }
                    ) { index, srv ->
                        ServerOverviewCard(
                            appState = appState,
                            server = srv,
                            serverIndex = index,
                            totalServers = appState.servers.size,
                            onOpenTorrents = { appState.openServerTorrents(srv) },
                            onOpenHealth = { healthSheetServer = srv },
                            onOpenQuickSpeed = { quickSpeedServer = srv },
                            onOpenSettings = {
                                appState.openServerSettings(forServer = srv)
                            },
                            onEdit = { editingServer = srv },
                            onRefresh = {
                                scope.launch { appState.refreshServer(srv, reset = true) }
                            },
                            onMoveUp = { appState.moveServer(id = srv.id, step = -1) },
                            onMoveDown = { appState.moveServer(id = srv.id, step = 1) },
                            onRequestDelete = { serverToDelete = srv }
                        )
                    }
                }
            }
        }
    }

    serverToDelete?.let { srv ->
        AlertDialog(
            onDismissRequest = { serverToDelete = null },
            title = { Text("确认删除该服务器？") },
            text = { Text(srv.name) },
            confirmButton = {
                TextButton(
                    onClick = {
                        appState.deleteServer(srv)
                        serverToDelete = null
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = tokens.red)
                ) {
                    Text("删除")
                }
            },
            dismissButton = {
                TextButton(onClick = { serverToDelete = null }) {
                    Text("取消")
                }
            }
        )
    }

    editingServer?.let { srv ->
        OverviewServerEditDialog(
            initial = srv,
            onDismiss = { editingServer = null },
            onSave = { updated ->
                appState.saveServer(updated)
                editingServer = null
            }
        )
    }

    healthSheetServer?.let { srv ->
        val rawStats = appState.transferStateByServer[srv.id] ?: ServerTransferState()
        val conn = appState.connectionStates[srv.id]
        val effectiveStats = if (conn is ServerConnectionState.Error && rawStats.connectionStatus.isBlank()) {
            rawStats.copy(connectionStatus = "disconnected")
        } else {
            rawStats
        }
        ServerHealthSheet(
            serverName = srv.name,
            serverType = srv.type,
            transferState = effectiveStats,
            preferences = healthPrefs,
            hideServerAddress = appState.settings.isHideAddress,
            isTestingPort = isTestingPort,
            lastPortTestResult = lastPortTestResult,
            portTestError = portTestError,
            isLoadingPreferences = isLoadingHealthPrefs,
            onTestPort = {
                if (!isTestingPort) {
                    scope.launch {
                        isTestingPort = true
                        portTestError = null
                        try {
                            val open = appState.testPortConnectivity(srv.id)
                            if (open != null) {
                                lastPortTestResult = open
                            } else {
                                lastPortTestResult = null
                                portTestError = "端口检测失败，请检查服务器连接或稍后重试"
                            }
                        } finally {
                            isTestingPort = false
                        }
                    }
                }
            },
            onOpenQuickSpeed = {
                val target = srv
                healthSheetServer = null
                quickSpeedServer = target
            },
            onDismiss = { healthSheetServer = null }
        )
    }

    quickSpeedServer?.let { srv ->
        val stats = appState.transferStateByServer[srv.id] ?: ServerTransferState()
        QuickSpeedSheet(
            serverName = srv.name,
            serverType = srv.type,
            transferState = stats,
            preferences = quickSpeedPrefs,
            presets = appState.settings.speedLimitPresets,
            isLoadingPreferences = isLoadingQuickSpeedPrefs,
            onApplyLimits = { dl, ul ->
                appState.applyGlobalSpeedLimits(srv.id, dl, ul)
            },
            onToggleAltSpeed = { enabled ->
                val currentAlt = appState.transferStateByServer[srv.id]?.useAltSpeedLimits == true
                if (enabled != currentAlt) {
                    scope.launch { appState.toggleAltSpeedLimits(srv) }
                }
            },
            onSaveSchedule = { updated ->
                quickSpeedPrefs = updated
                appState.saveSpeedSchedule(srv.id, updated)
            },
            onUpdatePresets = { presets ->
                appState.updateSpeedLimitPresets(presets)
            },
            onDismiss = { quickSpeedServer = null }
        )
    }
}

@Composable
private fun OverviewTopBar(
    appState: AppState,
    isRefreshing: Boolean,
    onRefreshAll: () -> Unit
) {
    val tokens = LocalTorrDeckTheme.current
    val total = appState.allServersTransferState
    val overviewSubtitle = if (appState.servers.isEmpty()) {
        null
    } else {
        "${appState.connectedServerCount}/${appState.servers.size} 台在线 · ↑${Formatters.speed(total.upInfoSpeed)} ↓${Formatters.speed(total.dlInfoSpeed)}"
    }

    GlassTopBar(
        title = "数据总览",
        subtitle = overviewSubtitle,
        actions = {
            if (appState.servers.isNotEmpty()) {
                GlassIconButton(
                    onClick = { appState.showAddTorrentSheet = true },
                    contentDescription = "添加种子",
                    modifier = Modifier.testTag("overview_add_torrent_button")
                ) {
                    Icon(
                        imageVector = TorrDeckIcons.Add,
                        contentDescription = "添加种子",
                        tint = tokens.accent,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
            GlassIconButton(
                onClick = onRefreshAll,
                contentDescription = "刷新全部服务器",
                modifier = Modifier
                    .alpha(if (appState.servers.isEmpty() || isRefreshing) 0.45f else 1f)
                    .testTag("overview_refresh_button")
            ) {
                Icon(
                    imageVector = TorrDeckIcons.Refresh,
                    contentDescription = "刷新全部服务器",
                    tint = tokens.accent,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    )
}

@Composable
private fun OverallSummaryCard(
    appState: AppState
) {
    val tokens = LocalTorrDeckTheme.current
    val total = appState.allServersTransferState
    val onlineCount = appState.connectedServerCount
    val totalTorrents = appState.totalTorrentCount
    val activeCount = appState.totalActiveTransferCount
    val badgeCount = appState.trackerDiagnosticBadgeCount

    GlassContentCard(
        cornerRadius = 24.dp,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("overview_summary_card")
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "全服数据总览",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = tokens.textPrimary,
                        maxLines = 1
                    )
                    Text(
                        text = "$onlineCount/${appState.servers.size} 台在线 · 活跃 $activeCount / $totalTorrents 种子",
                        style = MaterialTheme.typography.labelSmall.withTabularDigits(),
                        color = tokens.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    val redColor = if (badgeCount > 0) tokens.red else tokens.textPrimary
                    LiquidGlassSurface(
                        shape = CircleShape,
                        tint = if (badgeCount > 0) tokens.red.copy(alpha = 0.25f) else null,
                        modifier = Modifier
                            .weight(1f)
                            .clickable {
                                appState.openTrackerDiagnostics(serverID = null, autoScan = true)
                            }
                            .testTag("overview_diagnostics_pill")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 9.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = StethoscopeIcon,
                                contentDescription = null,
                                tint = redColor,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(modifier = Modifier.width(5.dp))
                            Text(
                                text = if (badgeCount > 0) "红种 $badgeCount" else "红种诊断",
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontWeight = FontWeight.SemiBold
                                ).withTabularDigits(),
                                color = redColor,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    LiquidGlassSurface(
                        shape = CircleShape,
                        modifier = Modifier
                            .weight(1f)
                            .clickable {
                                appState.openServerTorrents(null)
                            }
                            .testTag("overview_all_torrents_pill")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 9.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = TorrDeckIcons.FormatListBulleted,
                                contentDescription = null,
                                tint = tokens.accent,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(modifier = Modifier.width(5.dp))
                            Text(
                                text = "全部种子",
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontWeight = FontWeight.SemiBold
                                ),
                                color = tokens.accent,
                                maxLines = 1
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(
                    horizontalAlignment = Alignment.Start,
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = TorrDeckIcons.ArrowUpward,
                            contentDescription = null,
                            tint = tokens.textSecondary,
                            modifier = Modifier.size(12.dp)
                        )
                        Text(
                            text = "总上传速度",
                            style = MaterialTheme.typography.labelSmall,
                            color = tokens.textSecondary
                        )
                    }
                    Text(
                        text = Formatters.speed(total.upInfoSpeed),
                        style = MaterialTheme.typography.headlineSmall.copy(
                            fontSize = 22.sp,
                            fontWeight = FontWeight.Bold
                        ).withTabularDigits(),
                        color = tokens.uploadGreen
                    )
                }

                Column(
                    horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = TorrDeckIcons.ArrowDownward,
                            contentDescription = null,
                            tint = tokens.textSecondary,
                            modifier = Modifier.size(12.dp)
                        )
                        Text(
                            text = "总下载速度",
                            style = MaterialTheme.typography.labelSmall,
                            color = tokens.textSecondary
                        )
                    }
                    Text(
                        text = Formatters.speed(total.dlInfoSpeed),
                        style = MaterialTheme.typography.headlineSmall.copy(
                            fontSize = 22.sp,
                            fontWeight = FontWeight.Bold
                        ).withTabularDigits(),
                        color = tokens.downloadBlue
                    )
                }
            }

            HorizontalDivider(
                thickness = 0.75.dp,
                color = tokens.textPrimary.copy(alpha = 0.10f)
            )

            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OverviewMetricCell(
                        title = "本次上传",
                        value = Formatters.bytes(total.upInfoData),
                        modifier = Modifier.weight(1f)
                    )
                    OverviewMetricCell(
                        title = "本次下载",
                        value = Formatters.bytes(total.dlInfoData),
                        modifier = Modifier.weight(1f)
                    )
                    OverviewMetricCell(
                        title = "总剩余空间",
                        value = Formatters.bytes(total.freeSpaceOnDisk),
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OverviewMetricCell(
                        title = "累计上传",
                        value = Formatters.bytes(total.alltimeUl),
                        modifier = Modifier.weight(1f)
                    )
                    OverviewMetricCell(
                        title = "累计下载",
                        value = Formatters.bytes(total.alltimeDl),
                        modifier = Modifier.weight(1f)
                    )
                    OverviewMetricCell(
                        title = "累计分享率",
                        value = formatRatio(total.alltimeUl, total.alltimeDl),
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }
}

@Composable
private fun ServerSectionHeader(
    serverCount: Int,
    onManageClick: () -> Unit
) {
    val tokens = LocalTorrDeckTheme.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "各服务器独立数据",
            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
            color = tokens.textPrimary
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = "$serverCount 台",
            style = MaterialTheme.typography.labelSmall.withTabularDigits(),
            color = tokens.textSecondary
        )
        Spacer(modifier = Modifier.weight(1f))
        LiquidGlassSurface(
            shape = CircleShape,
            modifier = Modifier
                .clickable(onClick = onManageClick)
                .testTag("overview_manage_servers_button")
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Icon(
                    imageVector = TorrDeckIcons.Dns,
                    contentDescription = null,
                    tint = tokens.accent,
                    modifier = Modifier.size(14.dp)
                )
                Text(
                    text = "管理",
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                    color = tokens.accent
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ServerOverviewCard(
    appState: AppState,
    server: ServerConfig,
    serverIndex: Int,
    totalServers: Int,
    onOpenTorrents: () -> Unit,
    onOpenHealth: () -> Unit,
    onOpenQuickSpeed: () -> Unit,
    onOpenSettings: () -> Unit,
    onEdit: () -> Unit,
    onRefresh: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onRequestDelete: () -> Unit
) {
    val tokens = LocalTorrDeckTheme.current
    val stats = appState.transferStateByServer[server.id] ?: ServerTransferState()
    val conn = appState.connectionStates[server.id] ?: ServerConnectionState.Idle
    val counts = appState.serverCountsByServer[server.id] ?: ServerTorrentCounts()
    val torrentCount = counts.total
    val activeCount = counts.activeTransfer
    val errCount = counts.errored
    val activeRoute = appState.activeRouteByServer[server.id]
    var showMenu by remember { mutableStateOf(false) }

    val iconRes = when (server.type) {
        ServerType.QBITTORRENT -> R.drawable.qbittorrent
        ServerType.TRANSMISSION -> R.drawable.transmission
    }

    GlassContentCard(
        cornerRadius = 22.dp,
        contentPadding = PaddingValues(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("overview_server_card_${server.id}")
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .combinedClickable(
                        onClick = onOpenTorrents,
                        onLongClick = { showMenu = true }
                    ),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Image(
                        painter = painterResource(id = iconRes),
                        contentDescription = server.type.displayName,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .size(28.dp)
                            .clip(RoundedCornerShape(7.dp))
                    )

                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = server.name,
                                style = MaterialTheme.typography.titleMedium.copy(
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.SemiBold
                                ),
                                color = tokens.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (stats.useAltSpeedLimits) {
                                Icon(
                                    imageVector = TortoiseIcon,
                                    contentDescription = "备用限速开启",
                                    tint = tokens.orange,
                                    modifier = Modifier.size(15.dp)
                                )
                            }
                        }
                        Text(
                            text = server.displayAddress(
                                route = activeRoute,
                                hideAddress = appState.settings.isHideAddress
                            ),
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                            color = tokens.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    if (conn.isConnected && server.hasLocalURL && activeRoute != null) {
                        val routeColor = if (activeRoute == ServerEndpointRoute.LOCAL) tokens.teal else tokens.indigo
                        Text(
                            text = activeRoute.badgeLabel,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold
                            ),
                            color = routeColor,
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(routeColor.copy(alpha = 0.16f))
                                .padding(horizontal = 7.dp, vertical = 2.dp)
                        )
                    }

                    ConnectionBadge(state = conn)

                    Box {
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .clip(CircleShape)
                                .clickable { showMenu = true }
                                .testTag("overview_server_menu_${server.id}"),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = TorrDeckIcons.KeyboardArrowRight,
                                contentDescription = "更多操作",
                                tint = tokens.textSecondary.copy(alpha = 0.6f),
                                modifier = Modifier.size(18.dp)
                            )
                        }

                        DropdownMenu(
                            expanded = showMenu,
                            onDismissRequest = { showMenu = false }
                        ) {
                            DropdownMenuItem(
                                text = { Text("查看种子") },
                                leadingIcon = {
                                    Icon(TorrDeckIcons.FormatListBulleted, contentDescription = null)
                                },
                                onClick = {
                                    showMenu = false
                                    onOpenTorrents()
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("快捷限速与定时计划") },
                                leadingIcon = {
                                    Icon(TorrDeckIcons.Timer, contentDescription = null)
                                },
                                onClick = {
                                    showMenu = false
                                    onOpenQuickSpeed()
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("节点健康与端口检测") },
                                leadingIcon = {
                                    Icon(TorrDeckIcons.Router, contentDescription = null)
                                },
                                onClick = {
                                    showMenu = false
                                    onOpenHealth()
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("服务器设置") },
                                leadingIcon = {
                                    Icon(TorrDeckIcons.Tune, contentDescription = null)
                                },
                                onClick = {
                                    showMenu = false
                                    onOpenSettings()
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("编辑服务器") },
                                leadingIcon = {
                                    Icon(TorrDeckIcons.Edit, contentDescription = null)
                                },
                                onClick = {
                                    showMenu = false
                                    onEdit()
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("刷新该服务器") },
                                leadingIcon = {
                                    Icon(TorrDeckIcons.Refresh, contentDescription = null)
                                },
                                onClick = {
                                    showMenu = false
                                    onRefresh()
                                }
                            )
                            if (serverIndex > 0) {
                                DropdownMenuItem(
                                    text = { Text("上移一位") },
                                    leadingIcon = { Icon(TorrDeckIcons.ArrowUpward, contentDescription = null) },
                                    onClick = {
                                        showMenu = false
                                        onMoveUp()
                                    }
                                )
                            }
                            if (serverIndex < totalServers - 1) {
                                DropdownMenuItem(
                                    text = { Text("下移一位") },
                                    leadingIcon = { Icon(TorrDeckIcons.ArrowDownward, contentDescription = null) },
                                    onClick = {
                                        showMenu = false
                                        onMoveDown()
                                    }
                                )
                            }
                            HorizontalDivider()
                            DropdownMenuItem(
                                text = { Text("删除服务器", color = tokens.red) },
                                leadingIcon = {
                                    Icon(TorrDeckIcons.DeleteOutline, contentDescription = null, tint = tokens.red)
                                },
                                onClick = {
                                    showMenu = false
                                    onRequestDelete()
                                }
                            )
                        }
                    }
                }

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
                                fontSize = 18.sp,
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
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold
                            ).withTabularDigits(),
                            color = tokens.downloadBlue
                        )
                    }
                }

                HorizontalDivider(
                    thickness = 0.75.dp,
                    color = tokens.textPrimary.copy(alpha = 0.08f)
                )

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OverviewMetricCell(
                            title = "本次上传",
                            value = Formatters.bytes(stats.upInfoData),
                            modifier = Modifier.weight(1f)
                        )
                        OverviewMetricCell(
                            title = "本次下载",
                            value = Formatters.bytes(stats.dlInfoData),
                            modifier = Modifier.weight(1f)
                        )
                        OverviewMetricCell(
                            title = "种子 / 活跃",
                            value = "$torrentCount / $activeCount",
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OverviewMetricCell(
                            title = "累计上传",
                            value = Formatters.bytes(stats.alltimeUl),
                            modifier = Modifier.weight(1f)
                        )
                        OverviewMetricCell(
                            title = "累计下载",
                            value = Formatters.bytes(stats.alltimeDl),
                            modifier = Modifier.weight(1f)
                        )
                        OverviewMetricCell(
                            title = "剩余空间",
                            value = Formatters.bytes(stats.freeSpaceOnDisk),
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "累计分享率: ${formatRatio(stats.alltimeUl, stats.alltimeDl)}",
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp).withTabularDigits(),
                        color = tokens.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (errCount > 0) {
                        Text(
                            text = "异常种子: $errCount",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold
                            ).withTabularDigits(),
                            color = tokens.red,
                            maxLines = 1
                        )
                    }
                }
            }

            HorizontalDivider(
                thickness = 0.75.dp,
                color = tokens.textPrimary.copy(alpha = 0.08f)
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Spacer(modifier = Modifier.weight(1f))

                val hasLimitActive = stats.useAltSpeedLimits || stats.dlRateLimit > 0L || stats.upRateLimit > 0L
                val speedActionTint = when {
                    stats.useAltSpeedLimits -> tokens.orange
                    hasLimitActive -> tokens.accent
                    else -> tokens.textSecondary
                }
                val speedActionLabel = when {
                    stats.useAltSpeedLimits -> "龟速中"
                    hasLimitActive -> "限速中"
                    else -> "快捷限速"
                }
                Row(
                    modifier = Modifier
                        .testTag("overview_server_quick_speed_${server.id}")
                        .background(
                            color = speedActionTint.copy(alpha = 0.14f),
                            shape = CircleShape
                        )
                        .border(
                            width = 0.75.dp,
                            color = speedActionTint.copy(alpha = 0.36f),
                            shape = CircleShape
                        )
                        .clip(CircleShape)
                        .clickable(onClick = onOpenQuickSpeed)
                        .padding(horizontal = 9.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = if (stats.useAltSpeedLimits) TortoiseIcon else TorrDeckIcons.Speed,
                        contentDescription = "快捷限速",
                        tint = speedActionTint,
                        modifier = Modifier.size(12.dp)
                    )
                    Text(
                        text = speedActionLabel,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold
                        ),
                        color = speedActionTint,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Spacer(modifier = Modifier.width(8.dp))

                val effectiveConnectionStatus = if (conn is ServerConnectionState.Error) {
                    "disconnected"
                } else {
                    stats.connectionStatus
                }
                Box(modifier = Modifier.testTag("overview_server_health_${server.id}")) {
                    ServerHealthStatusPill(
                        connectionStatus = effectiveConnectionStatus,
                        portOpen = stats.portOpen,
                        onClick = onOpenHealth
                    )
                }
            }

            if (conn is ServerConnectionState.Error) {
                HorizontalDivider(
                    thickness = 0.75.dp,
                    color = tokens.textPrimary.copy(alpha = 0.08f)
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = TorrDeckIcons.Warning,
                        contentDescription = null,
                        tint = tokens.red,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = conn.message,
                        style = MaterialTheme.typography.labelSmall,
                        color = tokens.red,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    LiquidGlassSurface(
                        shape = CircleShape,
                        modifier = Modifier.clickable(onClick = onRefresh)
                    ) {
                        Text(
                            text = "重试",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = tokens.accent,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ConnectionBadge(state: ServerConnectionState) {
    val tokens = LocalTorrDeckTheme.current
    val dotColor = when (state) {
        is ServerConnectionState.Connected -> tokens.uploadGreen
        ServerConnectionState.Connecting -> tokens.orange
        is ServerConnectionState.Error -> tokens.red
        ServerConnectionState.Idle -> tokens.textSecondary
    }
    val text = when (state) {
        is ServerConnectionState.Connected -> {
            val formatted = Formatters.serverVersion(state.version)
            formatted.ifEmpty { "在线" }
        }
        ServerConnectionState.Connecting -> "连接中"
        is ServerConnectionState.Error -> "离线"
        ServerConnectionState.Idle -> "待连接"
    }

    Row(
        modifier = Modifier
            .clip(CircleShape)
            .background(dotColor.copy(alpha = 0.14f))
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Box(
            modifier = Modifier
                .size(7.dp)
                .clip(CircleShape)
                .background(dotColor)
        )
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall.copy(
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium
            ),
            color = tokens.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 96.dp)
        )
    }
}

@Composable
private fun OverviewMetricCell(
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
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall.copy(
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold
            ).withTabularDigits(),
            color = tokens.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun EmptyServersOverviewCard(onAddServer: () -> Unit) {
    val tokens = LocalTorrDeckTheme.current
    GlassContentCard(
        cornerRadius = 24.dp,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("overview_empty_card")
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
                text = "暂未配置下载服务器",
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = tokens.textPrimary
            )
            Text(
                text = "添加 qBittorrent 或 Transmission 后，这里会显示全部服务器的实时速率和统计数据",
                style = MaterialTheme.typography.bodyMedium,
                color = tokens.textSecondary,
                textAlign = TextAlign.Center
            )
            Button(
                onClick = onAddServer,
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(containerColor = tokens.accent)
            ) {
                Icon(
                    imageVector = TorrDeckIcons.AddCircle,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text("前往添加服务器")
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OverviewServerEditDialog(
    initial: ServerConfig,
    onDismiss: () -> Unit,
    onSave: (ServerConfig) -> Unit
) {
    val tokens = LocalTorrDeckTheme.current
    var name by remember(initial.id) { mutableStateOf(initial.name) }
    var type by remember(initial.id) { mutableStateOf(initial.type) }
    var url by remember(initial.id) { mutableStateOf(initial.url) }
    var localURL by remember(initial.id) { mutableStateOf(initial.localURL) }
    var preferLocalURL by remember(initial.id) { mutableStateOf(initial.preferLocalURL) }
    var username by remember(initial.id) { mutableStateOf(initial.username) }
    var password by remember(initial.id) { mutableStateOf(initial.password) }
    var group by remember(initial.id) { mutableStateOf(initial.group) }
    var isDefault by remember(initial.id) { mutableStateOf(initial.isDefault) }
    var allowInvalidTLS by remember(initial.id) { mutableStateOf(initial.allowInvalidTLS) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        GlassContentCard(
            cornerRadius = 24.dp,
            isModalSheet = true,
            contentPadding = PaddingValues(16.dp),
            modifier = Modifier
                .padding(16.dp)
                .widthIn(max = 520.dp)
                .fillMaxWidth()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(onClick = onDismiss) { Text("取消") }
                    Text(
                        text = "编辑服务器",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = tokens.textPrimary,
                        modifier = Modifier.weight(1f),
                        textAlign = TextAlign.Center
                    )
                    TextButton(
                        enabled = name.isNotBlank() && url.isNotBlank(),
                        onClick = {
                            onSave(
                                initial.copy(
                                    name = name.trim(),
                                    type = type,
                                    url = url.trim(),
                                    localURL = localURL.trim(),
                                    preferLocalURL = preferLocalURL,
                                    username = username.trim(),
                                    password = password,
                                    group = group.trim().ifEmpty { "默认分组" },
                                    isDefault = isDefault,
                                    allowInvalidTLS = allowInvalidTLS
                                )
                            )
                        }
                    ) {
                        Text("保存", fontWeight = FontWeight.SemiBold)
                    }
                }

                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    ServerType.entries.forEachIndexed { idx, entry ->
                        SegmentedButton(
                            selected = type == entry,
                            onClick = { type = entry },
                            shape = SegmentedButtonDefaults.itemShape(idx, ServerType.entries.size)
                        ) {
                            Text(entry.displayName)
                        }
                    }
                }

                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("服务器名称") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it },
                    label = { Text("主地址 / 公网 URL") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = localURL,
                    onValueChange = { localURL = it },
                    label = { Text("内网地址 (可选)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = username,
                    onValueChange = { username = it },
                    label = { Text("用户名") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("密码") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = group,
                    onValueChange = { group = it },
                    label = { Text("分组") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("内网优先", color = tokens.textPrimary)
                    Switch(checked = preferLocalURL, onCheckedChange = { preferLocalURL = it })
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("设为默认服务器", color = tokens.textPrimary)
                    Switch(checked = isDefault, onCheckedChange = { isDefault = it })
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("允许自签名 TLS 证书", color = tokens.textPrimary)
                    Switch(checked = allowInvalidTLS, onCheckedChange = { allowInvalidTLS = it })
                }
            }
        }
    }
}

private fun formatRatio(uploaded: Long, downloaded: Long): String {
    if (downloaded <= 0L) {
        return if (uploaded > 0L) "∞" else "0.00"
    }
    return String.format(Locale.US, "%.2f", uploaded.toDouble() / downloaded.toDouble())
}

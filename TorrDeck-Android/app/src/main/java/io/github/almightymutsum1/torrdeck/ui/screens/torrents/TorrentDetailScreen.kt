package io.github.almightymutsum1.torrdeck.ui.screens.torrents

import io.github.almightymutsum1.torrdeck.ui.theme.TorrDeckIcons
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.almightymutsum1.torrdeck.core.engine.AppLogger
import io.github.almightymutsum1.torrdeck.core.engine.CrossSeedMatch
import io.github.almightymutsum1.torrdeck.core.engine.HRGuardEngine
import io.github.almightymutsum1.torrdeck.core.engine.TorrentEngine
import io.github.almightymutsum1.torrdeck.core.engine.TrackerDiagnosticsEngine
import io.github.almightymutsum1.torrdeck.core.model.FileTreeBuilder
import io.github.almightymutsum1.torrdeck.core.model.Formatters
import io.github.almightymutsum1.torrdeck.core.model.PeerGeoInfo
import io.github.almightymutsum1.torrdeck.core.model.ServerType
import io.github.almightymutsum1.torrdeck.core.model.TorrentFileEntry
import io.github.almightymutsum1.torrdeck.core.model.TorrentFileTreeNode
import io.github.almightymutsum1.torrdeck.core.model.TorrentItem
import io.github.almightymutsum1.torrdeck.core.model.TorrentPeer
import io.github.almightymutsum1.torrdeck.core.model.TorrentTracker
import io.github.almightymutsum1.torrdeck.core.network.IPGeoService
import io.github.almightymutsum1.torrdeck.core.network.QueueAction
import io.github.almightymutsum1.torrdeck.ui.components.GlassTopBackButton
import io.github.almightymutsum1.torrdeck.ui.components.GlassTopBar
import io.github.almightymutsum1.torrdeck.ui.screens.tools.HRDetailProgressCard
import io.github.almightymutsum1.torrdeck.ui.theme.GlassContentCard
import io.github.almightymutsum1.torrdeck.ui.theme.GlassIconButton
import io.github.almightymutsum1.torrdeck.ui.theme.LiquidGlassSurface
import io.github.almightymutsum1.torrdeck.ui.theme.LocalTorrDeckTheme
import io.github.almightymutsum1.torrdeck.ui.theme.icon
import io.github.almightymutsum1.torrdeck.ui.theme.tintColor
import io.github.almightymutsum1.torrdeck.ui.theme.withTabularDigits
import io.github.almightymutsum1.torrdeck.ui.viewmodel.AppState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.min

private enum class ShareLimitMode(val rawValue: Int, val label: String) {
    GLOBAL(0, "跟随全局"),
    UNLIMITED(1, "无限制"),
    CUSTOM(2, "自定义")
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TorrentDetailScreen(
    appState: AppState,
    torrentId: String,
    onBack: () -> Unit
) {
    val tokens = LocalTorrDeckTheme.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val torrent = appState.findTorrentById(torrentId)
    val pagerState = rememberPagerState(initialPage = 0, pageCount = { 4 })

    var trackers by remember(torrentId) { mutableStateOf<List<TorrentTracker>>(emptyList()) }
    var peers by remember(torrentId) { mutableStateOf<List<TorrentPeer>>(emptyList()) }
    var files by remember(torrentId) { mutableStateOf<List<TorrentFileEntry>>(emptyList()) }
    var peerGeoMap by remember(torrentId) { mutableStateOf<Map<String, PeerGeoInfo>>(emptyMap()) }

    var showRenameDialog by remember { mutableStateOf(false) }
    var renameText by remember { mutableStateOf("") }
    var showLocationDialog by remember { mutableStateOf(false) }
    var locationText by remember { mutableStateOf("") }
    var showAddTrackerDialog by remember { mutableStateOf(false) }
    var newTrackerURL by remember { mutableStateOf("") }
    var editingTracker by remember { mutableStateOf<TorrentTracker?>(null) }
    var editTrackerNewURL by remember { mutableStateOf("") }
    var banCandidate by remember { mutableStateOf<TorrentPeer?>(null) }
    var pendingExportBytes by remember { mutableStateOf<ByteArray?>(null) }

    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/x-bittorrent")
    ) { uri: Uri? ->
        val bytes = pendingExportBytes
        pendingExportBytes = null
        if (uri != null && bytes != null) {
            try {
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(bytes)
                }
                appState.showToast("导出种子成功!")
            } catch (e: Exception) {
                appState.showToast("导出失败: ${e.message ?: "未知错误"}", isError = true)
            }
        }
    }

    suspend fun loadDetailsForTab(t: TorrentItem, tabIndex: Int) {
        val cli = appState.client(t.serverID) ?: return
        try {
            when (tabIndex) {
                1 -> trackers = cli.fetchTrackers(t)
                2 -> peers = cli.fetchPeers(t)
                3 -> files = cli.fetchFiles(t)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
        }
    }

    LaunchedEffect(pagerState.currentPage, torrentId) {
        val t = appState.findTorrentById(torrentId) ?: return@LaunchedEffect
        loadDetailsForTab(t, pagerState.currentPage)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .testTag("screen_torrent_detail")
    ) {
        if (torrent == null) {
            GlassTopBar(
                title = "种子详情",
                leadingOverride = { GlassTopBackButton(onClick = onBack) }
            )
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(16.dp),
                contentAlignment = Alignment.Center
            ) {
                GlassContentCard(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = TorrDeckIcons.Warning,
                            contentDescription = null,
                            tint = tokens.orange,
                            modifier = Modifier.size(32.dp)
                        )
                        Text(
                            text = "未找到种子",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            color = tokens.textPrimary
                        )
                    }
                }
            }
            return@Column
        }

        val pct = torrent.progress.coerceIn(0.0, 1.0)
        GlassTopBar(
            title = torrent.name,
            subtitle = "${torrent.state.displayName} · ${String.format(Locale.US, "%.1f%%", pct * 100.0)} · ${Formatters.bytes(torrent.size)}",
            leadingOverride = { GlassTopBackButton(onClick = onBack) },
            actions = {
                GlassIconButton(
                    onClick = {
                        scope.launch {
                            loadDetailsForTab(torrent, pagerState.currentPage)
                            appState.servers.firstOrNull { it.id == torrent.serverID }?.let { srv ->
                                appState.refreshServer(srv, reset = false)
                            }
                        }
                    },
                    contentDescription = "刷新详情",
                    modifier = Modifier.testTag("detail_refresh_button")
                ) {
                    Icon(
                        imageVector = TorrDeckIcons.Refresh,
                        contentDescription = "刷新详情",
                        tint = tokens.accent,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        )

        val tabs = listOf("常规", "Tracker", "Peers", "文件")
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 4.dp)
                .clip(CircleShape)
                .background(tokens.textSecondary.copy(alpha = 0.12f))
                .padding(3.dp)
                .testTag("detail_tab_bar"),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            tabs.forEachIndexed { idx, label ->
                val isSelected = pagerState.currentPage == idx
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(CircleShape)
                        .background(if (isSelected) tokens.accent else Color.Transparent)
                        .clickable {
                            scope.launch {
                                loadDetailsForTab(torrent, idx)
                                pagerState.animateScrollToPage(idx)
                            }
                        }
                        .padding(vertical = 8.dp)
                        .testTag("detail_tab_$idx"),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold
                        ),
                        color = if (isSelected) Color.White else tokens.textPrimary,
                        maxLines = 1
                    )
                }
            }
        }

        HorizontalPager(
            state = pagerState,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) { page ->
            when (page) {
                0 -> GeneralTab(
                    appState = appState,
                    torrent = torrent,
                    onRenameClick = {
                        renameText = torrent.name
                        showRenameDialog = true
                    },
                    onLocationClick = {
                        locationText = torrent.savePath
                        showLocationDialog = true
                    },
                    onExportClick = {
                        scope.launch {
                            val cli = appState.client(torrent.serverID) ?: return@launch
                            try {
                                val bytes = cli.exportTorrent(torrent)
                                pendingExportBytes = bytes
                                exportLauncher.launch("${torrent.name}.torrent")
                            } catch (ce: CancellationException) {
                                throw ce
                            } catch (e: Exception) {
                                appState.showToast(e.message ?: "导出失败", isError = true)
                            }
                        }
                    }
                )
                1 -> TrackersTab(
                    appState = appState,
                    torrent = torrent,
                    trackers = trackers,
                    onOpenAddDialog = {
                        newTrackerURL = ""
                        showAddTrackerDialog = true
                    },
                    onEditTracker = { tr ->
                        editingTracker = tr
                        editTrackerNewURL = tr.url
                    },
                    onReload = {
                        scope.launch { loadDetailsForTab(torrent, 1) }
                    }
                )
                2 -> PeersTab(
                    appState = appState,
                    torrent = torrent,
                    peers = peers,
                    peerGeoMap = peerGeoMap,
                    onGeoResolved = { ip, info ->
                        peerGeoMap = peerGeoMap + (ip to info)
                    },
                    onBanCandidate = { peer -> banCandidate = peer }
                )
                3 -> FilesTab(
                    appState = appState,
                    torrent = torrent,
                    files = files,
                    onReload = {
                        scope.launch { loadDetailsForTab(torrent, 3) }
                    }
                )
            }
        }
    }

    if (torrent != null && showRenameDialog) {
        DetailInputDialog(
            title = "修改种子名称",
            confirmLabel = "确定",
            onDismiss = { showRenameDialog = false },
            onConfirm = {
                val next = renameText.trim()
                showRenameDialog = false
                if (next.isNotEmpty()) {
                    scope.launch {
                        appState.performAction(listOf(torrent), "修改名称") { cli, _ ->
                            cli.renameTorrent(torrent, next)
                        }
                    }
                }
            }
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "此处仅修改种子名称，或随客户端逻辑同步文件名称",
                    style = MaterialTheme.typography.bodySmall,
                    color = tokens.textSecondary
                )
                OutlinedTextField(
                    value = renameText,
                    onValueChange = { renameText = it },
                    label = { Text("新名称") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }

    if (torrent != null && showLocationDialog) {
        DetailInputDialog(
            title = "更改保存路径",
            confirmLabel = "移动文件并更改",
            onDismiss = { showLocationDialog = false },
            onConfirm = {
                val next = locationText.trim()
                showLocationDialog = false
                if (next.isNotEmpty()) {
                    scope.launch {
                        appState.setLocation(listOf(torrent), next, moveFiles = true)
                    }
                }
            }
        ) {
            OutlinedTextField(
                value = locationText,
                onValueChange = { locationText = it },
                label = { Text("路径") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }

    if (torrent != null && showAddTrackerDialog) {
        DetailInputDialog(
            title = "添加 Tracker",
            confirmLabel = "添加",
            onDismiss = { showAddTrackerDialog = false },
            onConfirm = {
                val urls = newTrackerURL.lines().map { it.trim() }.filter { it.isNotEmpty() }
                showAddTrackerDialog = false
                scope.launch {
                    val cli = appState.client(torrent.serverID) ?: return@launch
                    try {
                        cli.addTrackers(torrent, urls)
                        AppLogger.shared.info("Tracker", "已添加 ${urls.size} 条 Tracker 到 ${torrent.name}")
                        trackers = cli.fetchTrackers(torrent)
                        appState.showToast("添加 tracker 成功")
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (e: Exception) {
                        AppLogger.shared.error("Tracker", "添加 Tracker 失败: ${e.message ?: "未知错误"}")
                        appState.showToast("添加 tracker 失败: ${e.message ?: "未知错误"}", isError = true)
                    }
                }
            }
        ) {
            OutlinedTextField(
                value = newTrackerURL,
                onValueChange = { newTrackerURL = it },
                label = { Text("Tracker URL") },
                minLines = 2,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }

    if (torrent != null && editingTracker != null) {
        val orig = editingTracker!!
        DetailInputDialog(
            title = "编辑 Tracker",
            confirmLabel = "保存",
            onDismiss = { editingTracker = null },
            onConfirm = {
                val updatedUrl = editTrackerNewURL.trim()
                editingTracker = null
                scope.launch {
                    val cli = appState.client(torrent.serverID) ?: return@launch
                    try {
                        cli.editTracker(torrent, origUrl = orig.url, newUrl = updatedUrl, trackerId = orig.trId)
                        AppLogger.shared.info(
                            "Tracker",
                            "已修改 Tracker: ${TrackerDiagnosticsEngine.redactTrackerURL(orig.url)} -> ${TrackerDiagnosticsEngine.redactTrackerURL(updatedUrl)}"
                        )
                        trackers = cli.fetchTrackers(torrent)
                        appState.showToast("修改 tracker 成功")
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (e: Exception) {
                        AppLogger.shared.error("Tracker", "修改 Tracker 失败: ${e.message ?: "未知错误"}")
                        appState.showToast("修改 tracker 失败: ${e.message ?: "未知错误"}", isError = true)
                    }
                }
            }
        ) {
            OutlinedTextField(
                value = editTrackerNewURL,
                onValueChange = { editTrackerNewURL = it },
                label = { Text("新 Tracker URL") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }

    if (torrent != null && banCandidate != null) {
        val candidate = banCandidate!!
        val formattedEndpoint = Formatters.peerEndpoint(candidate.ip, candidate.port)
        AlertDialog(
            onDismissRequest = { banCandidate = null },
            title = { Text("确认禁止该IP地址?") },
            text = { Text(formattedEndpoint) },
            confirmButton = {
                TextButton(
                    onClick = {
                        banCandidate = null
                        scope.launch {
                            val cli = appState.client(torrent.serverID) ?: return@launch
                            try {
                                cli.banPeer(formattedEndpoint)
                                appState.showToast("禁用Peers成功, IP: ${candidate.ip}")
                                peers = cli.fetchPeers(torrent)
                            } catch (ce: CancellationException) {
                                throw ce
                            } catch (e: Exception) {
                                appState.showToast("禁用Peers失败: ${e.message ?: "未知错误"}", isError = true)
                            }
                        }
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = tokens.red)
                ) {
                    Text("确认禁止")
                }
            },
            dismissButton = {
                TextButton(onClick = { banCandidate = null }) { Text("取消") }
            }
        )
    }
}

@Composable
private fun DetailInputDialog(
    title: String,
    confirmLabel: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
    content: @Composable () -> Unit
) {
    val tokens = LocalTorrDeckTheme.current
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        GlassContentCard(
            cornerRadius = 24.dp,
            isModalSheet = true,
            contentPadding = PaddingValues(20.dp),
            modifier = Modifier
                .padding(20.dp)
                .widthIn(max = 460.dp)
                .fillMaxWidth()
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = tokens.textPrimary
                )
                content()
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(onClick = onDismiss) {
                        Text("取消")
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    TextButton(onClick = onConfirm) {
                        Text(confirmLabel, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

@Composable
private fun GeneralTab(
    appState: AppState,
    torrent: TorrentItem,
    onRenameClick: () -> Unit,
    onLocationClick: () -> Unit,
    onExportClick: () -> Unit
) {
    val tokens = LocalTorrDeckTheme.current
    val scope = rememberCoroutineScope()
    val stateTint = torrent.state.tintColor(tokens)
    val pct = torrent.progress.coerceIn(0.0, 1.0)
    val hrEvaluation = remember(
        torrent.id,
        torrent.seedingTime,
        torrent.ratio,
        torrent.trackerDomain,
        torrent.downloaded,
        torrent.progress,
        appState.hrRuleIndex
    ) {
        appState.evaluateHR(torrent)
    }
    // Compute cross-seeds and structural fingerprint completely off the main thread,
    // scoped only to the torrent's own server (cross-seeds are same-server only).
    val pool = appState.torrentsByServer[torrent.serverID].orEmpty()
    var lastFingerprint by remember(torrent.id) { mutableStateOf<String?>(null) }
    var crossSeeds by remember(torrent.id) { mutableStateOf<List<CrossSeedMatch>>(emptyList()) }
    LaunchedEffect(torrent.id, torrent.contentPath, torrent.name, torrent.size, pool) {
        val snapshotPool = pool
        val target = torrent
        val prevFp = lastFingerprint
        val (fp, computed) = withContext(appState.computeDispatcher) {
            var h = 17
            h = 31 * h + snapshotPool.size
            for (item in snapshotPool) {
                h = 31 * h + item.id.hashCode()
                h = 31 * h + item.contentPath.hashCode()
                h = 31 * h + item.size.hashCode()
            }
            val nextFp = "${target.id}|${target.contentPath}|${target.name}|${target.size}|$h"
            if (nextFp == prevFp) {
                nextFp to null
            } else {
                nextFp to TorrentEngine.findCrossSeeds(listOf(target), snapshotPool)
            }
        }
        if (computed != null) {
            lastFingerprint = fp
            crossSeeds = computed
        }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.navigationBars)
            .testTag("detail_general_tab"),
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // 1. Hero Status & Speed Card
        item(key = "hero") {
            GlassContentCard(cornerRadius = 22.dp) {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(stateTint.copy(alpha = 0.16f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = torrent.state.icon,
                                contentDescription = null,
                                tint = stateTint,
                                modifier = Modifier.size(20.dp)
                            )
                        }

                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = torrent.state.displayName,
                                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                    color = stateTint
                                )
                                if (torrent.ratioLimit >= 0.0) {
                                    Text(
                                        text = String.format(Locale.US, "限比 %.2f", torrent.ratioLimit),
                                        style = MaterialTheme.typography.labelSmall.copy(
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.SemiBold
                                        ).withTabularDigits(),
                                        color = tokens.orange,
                                        modifier = Modifier
                                            .clip(CircleShape)
                                            .background(tokens.orange.copy(alpha = 0.16f))
                                            .padding(horizontal = 7.dp, vertical = 2.dp)
                                    )
                                }
                            }
                            Text(
                                text = torrent.serverType.displayName +
                                    if (torrent.category.isEmpty()) "" else " · ${torrent.category}",
                                style = MaterialTheme.typography.labelSmall,
                                color = tokens.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        Text(
                            text = String.format(Locale.US, "%.1f%%", pct * 100.0),
                            style = MaterialTheme.typography.headlineSmall.copy(
                                fontSize = 20.sp,
                                fontWeight = FontWeight.Bold
                            ).withTabularDigits(),
                            color = tokens.textPrimary
                        )
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(8.dp)
                            .clip(CircleShape)
                            .background(tokens.textPrimary.copy(alpha = 0.10f))
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxHeight()
                                .fillMaxWidth(pct.toFloat())
                                .clip(CircleShape)
                                .background(
                                    Brush.horizontalGradient(
                                        colors = listOf(stateTint.copy(alpha = 0.75f), stateTint)
                                    )
                                )
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        HeroSpeedTile(
                            title = "上传速度",
                            value = Formatters.speed(torrent.upSpeed),
                            icon = TorrDeckIcons.ArrowUpward,
                            tint = tokens.uploadGreen,
                            modifier = Modifier.weight(1f)
                        )
                        HeroSpeedTile(
                            title = "下载速度",
                            value = Formatters.speed(torrent.dlSpeed),
                            icon = TorrDeckIcons.ArrowDownward,
                            tint = tokens.downloadBlue,
                            modifier = Modifier.weight(1f)
                        )
                        HeroSpeedTile(
                            title = "剩余时间",
                            value = Formatters.duration(torrent.eta),
                            icon = TorrDeckIcons.Schedule,
                            tint = tokens.textSecondary,
                            isNeutralValue = true,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }

        // 2. Quick Controls Card
        item(key = "quick_controls") {
            GlassContentCard(cornerRadius = 22.dp) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val isPaused = torrent.state.isPausedGroup
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(CircleShape)
                                .background(tokens.accent)
                                .clickable {
                                    scope.launch {
                                        if (isPaused) {
                                            appState.startTorrents(listOf(torrent))
                                        } else {
                                            appState.pauseTorrents(listOf(torrent))
                                        }
                                    }
                                }
                                .padding(vertical = 10.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Icon(
                                    imageVector = if (isPaused) TorrDeckIcons.PlayArrow else TorrDeckIcons.Pause,
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = if (isPaused) "继续" else "暂停",
                                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                    color = Color.White
                                )
                            }
                        }

                        LiquidGlassSurface(
                            shape = CircleShape,
                            modifier = Modifier
                                .weight(1f)
                                .clickable {
                                    scope.launch {
                                        appState.performAction(listOf(torrent), "强制开始") { cli, items ->
                                            cli.setForceStart(items, enabled = !torrent.forceStart)
                                        }
                                    }
                                }
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 10.dp),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = TorrDeckIcons.Bolt,
                                    contentDescription = null,
                                    tint = if (torrent.forceStart) tokens.orange else tokens.textPrimary,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = if (torrent.forceStart) "取消强启" else "强制继续",
                                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium),
                                    color = if (torrent.forceStart) tokens.orange else tokens.textPrimary,
                                    maxLines = 1
                                )
                            }
                        }

                        LiquidGlassSurface(
                            shape = CircleShape,
                            modifier = Modifier
                                .weight(1f)
                                .clickable {
                                    scope.launch { appState.reannounceTorrents(listOf(torrent)) }
                                }
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 10.dp),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = TorrDeckIcons.CellTower,
                                    contentDescription = null,
                                    tint = tokens.textPrimary,
                                    modifier = Modifier.size(15.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = "汇报",
                                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium),
                                    color = tokens.textPrimary
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        SecondaryActionTile("校验", TorrDeckIcons.VerifiedUser, Modifier.weight(1f)) {
                            scope.launch { appState.recheckTorrents(listOf(torrent)) }
                        }
                        SecondaryActionTile("改名", TorrDeckIcons.Edit, Modifier.weight(1f), onClick = onRenameClick)
                        SecondaryActionTile("改路径", TorrDeckIcons.Folder, Modifier.weight(1f), onClick = onLocationClick)
                        SecondaryActionTile("导出", TorrDeckIcons.IosShare, Modifier.weight(1f), onClick = onExportClick)
                    }
                }
            }
        }

        // 2.5 H&R Guard Progress Card
        if (hrEvaluation.state != HRGuardEngine.HRStateKind.UNTRACKED) {
            item(key = "hr_guard_progress") {
                val matchedRule = hrEvaluation.matchedRule
                HRDetailProgressCard(
                    evaluation = hrEvaluation,
                    onSyncShareLimits = matchedRule?.let { rule ->
                        { appState.syncShareLimitsForHR(torrent, rule) }
                    }
                )
            }
        }

        // 3. Share Limit Card
        item(key = "share_limit") {
            ShareLimitCard(appState = appState, torrent = torrent)
        }

        // 4. Key Metrics 2x2 Grid
        item(key = "metrics_grid") {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    MetricGridCard(
                        title = "已上传 / 已下载",
                        value = Formatters.bytes(torrent.uploaded),
                        subtitle = "下载 ${Formatters.bytes(torrent.downloaded)}",
                        icon = TorrDeckIcons.SwapVert,
                        tint = tokens.uploadGreen,
                        modifier = Modifier.weight(1f)
                    )
                    MetricGridCard(
                        title = "分享比率",
                        value = String.format(Locale.US, "%.3f", torrent.ratio),
                        subtitle = shareLimitSummaryText(torrent),
                        icon = TorrDeckIcons.Timeline,
                        tint = if (torrent.ratioLimit >= 0 && torrent.ratio >= torrent.ratioLimit) tokens.orange else tokens.purple,
                        modifier = Modifier.weight(1f)
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    MetricGridCard(
                        title = "种子大小",
                        value = Formatters.bytes(torrent.size),
                        subtitle = "总计 ${Formatters.bytes(torrent.totalSize)}",
                        icon = TorrDeckIcons.Storage,
                        tint = tokens.downloadBlue,
                        modifier = Modifier.weight(1f)
                    )
                    MetricGridCard(
                        title = "做种 / 下载人数",
                        value = "${torrent.numSeeds} / ${torrent.numLeechs}",
                        subtitle = "总计 ${torrent.numComplete} / ${torrent.numIncomplete}",
                        icon = TorrDeckIcons.Group,
                        tint = tokens.teal,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        // 5. Detailed Metadata Card
        item(key = "metadata") {
            GlassContentCard(cornerRadius = 22.dp) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = TorrDeckIcons.Info,
                            contentDescription = null,
                            tint = tokens.textSecondary,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "详细信息",
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = tokens.textSecondary
                        )
                    }

                    InfoRow("添加时间", Formatters.timestamp(torrent.addedOn))
                    HorizontalDivider(color = tokens.textPrimary.copy(alpha = 0.07f))
                    InfoRow("完成时间", Formatters.timestamp(torrent.completionOn))
                    HorizontalDivider(color = tokens.textPrimary.copy(alpha = 0.07f))
                    InfoRow(
                        "活跃 / 做种时长",
                        "${Formatters.duration(torrent.timeActive)} / ${Formatters.duration(torrent.seedingTime)}"
                    )
                    HorizontalDivider(color = tokens.textPrimary.copy(alpha = 0.07f))
                    CopyableInfoRow(appState, "保存路径", torrent.savePath)
                    HorizontalDivider(color = tokens.textPrimary.copy(alpha = 0.07f))
                    CopyableInfoRow(appState, "Hash", torrent.hash, monospaced = true)
                    if (torrent.comment.isNotEmpty()) {
                        HorizontalDivider(color = tokens.textPrimary.copy(alpha = 0.07f))
                        CopyableInfoRow(appState, "种子注释", torrent.comment)
                    }
                    if (crossSeeds.isNotEmpty()) {
                        HorizontalDivider(color = tokens.textPrimary.copy(alpha = 0.07f))
                        InfoRow(
                            "同站点辅种",
                            "${crossSeeds.size} 个 (${crossSeeds.joinToString(", ") { it.torrent.trackerDomain }})"
                        )
                    }
                }
            }
        }

        // 6. Advanced Options & Queue Card
        item(key = "advanced_queue") {
            GlassContentCard(cornerRadius = 22.dp) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = TorrDeckIcons.Tune,
                            contentDescription = null,
                            tint = tokens.textSecondary,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "高级选项与队列",
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = tokens.textSecondary
                        )
                    }

                    if (torrent.serverType == ServerType.QBITTORRENT) {
                        DetailToggleRow("自动种子管理 (AutoTMM)", torrent.autoTmm) { enabled ->
                            scope.launch {
                                appState.performAction(listOf(torrent), "自动种子管理") { cli, items ->
                                    cli.setAutoManagement(items, enabled)
                                }
                            }
                        }
                        HorizontalDivider(color = tokens.textPrimary.copy(alpha = 0.06f))
                        DetailToggleRow("超级做种", torrent.superSeeding) { enabled ->
                            scope.launch {
                                appState.performAction(listOf(torrent), "超级做种") { cli, items ->
                                    cli.setSuperSeeding(items, enabled)
                                }
                            }
                        }
                        HorizontalDivider(color = tokens.textPrimary.copy(alpha = 0.06f))
                        DetailToggleRow("按顺序下载", torrent.sequentialDownload) { _ ->
                            scope.launch {
                                appState.performAction(listOf(torrent), "按顺序下载") { cli, items ->
                                    cli.toggleSequentialDownload(items)
                                }
                            }
                        }
                        HorizontalDivider(color = tokens.textPrimary.copy(alpha = 0.06f))
                        DetailToggleRow("先下载首尾文件块", torrent.firstLastPiecePrio) { _ ->
                            scope.launch {
                                appState.performAction(listOf(torrent), "先下载首尾文件块") { cli, items ->
                                    cli.toggleFirstLastPiecePrio(items)
                                }
                            }
                        }
                        HorizontalDivider(color = tokens.textPrimary.copy(alpha = 0.08f))
                    }

                    Text(
                        text = "调整队列位置",
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                        color = tokens.textSecondary
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        QueueButton("置顶", TorrDeckIcons.VerticalAlignTop, Modifier.weight(1f)) {
                            scope.launch {
                                appState.performAction(listOf(torrent), "调整队列") { cli, items ->
                                    cli.adjustQueue(items, QueueAction.TOP)
                                }
                            }
                        }
                        QueueButton("上移", TorrDeckIcons.ArrowUpward, Modifier.weight(1f)) {
                            scope.launch {
                                appState.performAction(listOf(torrent), "调整队列") { cli, items ->
                                    cli.adjustQueue(items, QueueAction.UP)
                                }
                            }
                        }
                        QueueButton("下移", TorrDeckIcons.ArrowDownward, Modifier.weight(1f)) {
                            scope.launch {
                                appState.performAction(listOf(torrent), "调整队列") { cli, items ->
                                    cli.adjustQueue(items, QueueAction.DOWN)
                                }
                            }
                        }
                        QueueButton("置底", TorrDeckIcons.VerticalAlignBottom, Modifier.weight(1f)) {
                            scope.launch {
                                appState.performAction(listOf(torrent), "调整队列") { cli, items ->
                                    cli.adjustQueue(items, QueueAction.BOTTOM)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ShareLimitCard(
    appState: AppState,
    torrent: TorrentItem
) {
    val tokens = LocalTorrDeckTheme.current
    val scope = rememberCoroutineScope()
    val ratioPresets = listOf(0.5, 1.0, 1.5, 2.0, 3.0, 5.0)
    val timePresets = listOf("12h" to 720L, "24h" to 1440L, "72h" to 4320L, "7d" to 10080L)

    val shareKey = "${torrent.id}:${torrent.ratioLimit}:${torrent.seedingTimeLimit}"
    var syncedKey by remember { mutableStateOf("") }
    var ratioMode by remember { mutableStateOf(ShareLimitMode.GLOBAL) }
    var customRatioText by remember { mutableStateOf("2.0") }
    var seedingTimeMode by remember { mutableStateOf(ShareLimitMode.GLOBAL) }
    var customSeedingMinutesText by remember { mutableStateOf("1440") }
    var isSaving by remember { mutableStateOf(false) }

    LaunchedEffect(shareKey) {
        if (syncedKey != shareKey) {
            syncedKey = shareKey
            when {
                torrent.ratioLimit >= 0.0 -> {
                    ratioMode = ShareLimitMode.CUSTOM
                    customRatioText = String.format(Locale.US, "%.2f", torrent.ratioLimit)
                }
                torrent.ratioLimit == -1.0 -> ratioMode = ShareLimitMode.UNLIMITED
                else -> ratioMode = ShareLimitMode.GLOBAL
            }
            when {
                torrent.seedingTimeLimit >= 0L -> {
                    seedingTimeMode = ShareLimitMode.CUSTOM
                    customSeedingMinutesText = torrent.seedingTimeLimit.toString()
                }
                torrent.seedingTimeLimit == -1L -> seedingTimeMode = ShareLimitMode.UNLIMITED
                else -> seedingTimeMode = ShareLimitMode.GLOBAL
            }
        }
    }

    GlassContentCard(cornerRadius = 22.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = TorrDeckIcons.Security,
                        contentDescription = null,
                        tint = tokens.textPrimary,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = "分享率与做种限制",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = tokens.textPrimary
                    )
                }

                val limitActive = torrent.ratioLimit >= 0.0
                Text(
                    text = shareLimitSummaryText(torrent),
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold
                    ).withTabularDigits(),
                    color = if (limitActive) tokens.orange else tokens.textSecondary,
                    modifier = Modifier
                        .clip(CircleShape)
                        .background((if (limitActive) tokens.orange else tokens.textPrimary).copy(alpha = 0.12f))
                        .padding(horizontal = 8.dp, vertical = 3.dp)
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "最大分享比率",
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                    color = tokens.textSecondary
                )
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    ShareLimitMode.entries.forEachIndexed { idx, mode ->
                        SegmentedButton(
                            selected = ratioMode == mode,
                            onClick = { ratioMode = mode },
                            shape = SegmentedButtonDefaults.itemShape(idx, ShareLimitMode.entries.size)
                        ) {
                            Text(mode.label, fontSize = 12.sp)
                        }
                    }
                }
                if (ratioMode == ShareLimitMode.CUSTOM) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(ratioPresets) { preset ->
                            val formatted = String.format(Locale.US, "%.1f", preset)
                            val parsed = customRatioText.toDoubleOrNull()
                            val isSelected = parsed != null && kotlin.math.abs(parsed - preset) < 0.001
                            Text(
                                text = formatted,
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold).withTabularDigits(),
                                color = if (isSelected) Color.White else tokens.textPrimary,
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(if (isSelected) tokens.accent else tokens.textPrimary.copy(alpha = 0.08f))
                                    .clickable { customRatioText = formatted }
                                    .padding(horizontal = 10.dp, vertical = 5.dp)
                            )
                        }
                    }
                    OutlinedTextField(
                        value = customRatioText,
                        onValueChange = { customRatioText = it },
                        label = { Text("分享率上限 (例如 2.0)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            HorizontalDivider(color = tokens.textPrimary.copy(alpha = 0.08f))

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = if (torrent.serverType == ServerType.TRANSMISSION) "最长空闲做种时间" else "最长做种时间",
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                    color = tokens.textSecondary
                )
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    ShareLimitMode.entries.forEachIndexed { idx, mode ->
                        SegmentedButton(
                            selected = seedingTimeMode == mode,
                            onClick = { seedingTimeMode = mode },
                            shape = SegmentedButtonDefaults.itemShape(idx, ShareLimitMode.entries.size)
                        ) {
                            Text(mode.label, fontSize = 12.sp)
                        }
                    }
                }
                if (seedingTimeMode == ShareLimitMode.CUSTOM) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(timePresets) { (title, mins) ->
                            val isSelected = customSeedingMinutesText.toLongOrNull() == mins
                            Text(
                                text = title,
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold).withTabularDigits(),
                                color = if (isSelected) Color.White else tokens.textPrimary,
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(if (isSelected) tokens.accent else tokens.textPrimary.copy(alpha = 0.08f))
                                    .clickable { customSeedingMinutesText = mins.toString() }
                                    .padding(horizontal = 10.dp, vertical = 5.dp)
                            )
                        }
                    }
                    OutlinedTextField(
                        value = customSeedingMinutesText,
                        onValueChange = { customSeedingMinutesText = it },
                        label = { Text("时长上限 (分钟，例如 1440)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            Button(
                enabled = !isSaving,
                onClick = {
                    val resolvedRatio = when (ratioMode) {
                        ShareLimitMode.GLOBAL -> -2.0
                        ShareLimitMode.UNLIMITED -> -1.0
                        ShareLimitMode.CUSTOM -> {
                            val parsed = customRatioText.trim().toDoubleOrNull()
                            if (parsed == null || parsed < 0.0) {
                                appState.showToast("请输入有效的分享率上限（>= 0）", isError = true)
                                return@Button
                            }
                            parsed
                        }
                    }
                    val resolvedMinutes = when (seedingTimeMode) {
                        ShareLimitMode.GLOBAL -> -2L
                        ShareLimitMode.UNLIMITED -> -1L
                        ShareLimitMode.CUSTOM -> {
                            val parsed = customSeedingMinutesText.trim().toLongOrNull()
                            if (parsed == null || parsed < 0L) {
                                appState.showToast("请输入有效的做种时长（>= 0 分钟）", isError = true)
                                return@Button
                            }
                            parsed
                        }
                    }
                    scope.launch {
                        isSaving = true
                        try {
                            appState.performAction(listOf(torrent), "设置分享率限制") { cli, items ->
                                cli.setShareLimits(items, resolvedRatio, resolvedMinutes)
                            }
                        } finally {
                            isSaving = false
                        }
                    }
                },
                shape = CircleShape,
                modifier = Modifier.fillMaxWidth()
            ) {
                if (isSaving) {
                    CircularProgressIndicator(
                        color = Color.White,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(16.dp)
                    )
                } else {
                    Icon(TorrDeckIcons.CheckCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                }
                Spacer(modifier = Modifier.width(6.dp))
                Text("应用分享率限制", fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
private fun TrackersTab(
    appState: AppState,
    torrent: TorrentItem,
    trackers: List<TorrentTracker>,
    onOpenAddDialog: () -> Unit,
    onEditTracker: (TorrentTracker) -> Unit,
    onReload: () -> Unit
) {
    val tokens = LocalTorrDeckTheme.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.navigationBars)
            .testTag("detail_trackers_tab"),
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item(key = "tracker_actions") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Button(
                    onClick = onOpenAddDialog,
                    shape = CircleShape
                ) {
                    Icon(TorrDeckIcons.AddCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("添加 Tracker")
                }

                LiquidGlassSurface(
                    shape = CircleShape,
                    modifier = Modifier.clickable {
                        scope.launch {
                            appState.reannounceTorrents(listOf(torrent))
                            onReload()
                        }
                    }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Icon(
                            imageVector = TorrDeckIcons.CellTower,
                            contentDescription = null,
                            tint = tokens.accent,
                            modifier = Modifier.size(15.dp)
                        )
                        Text(
                            text = "重新汇报",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                            color = tokens.accent
                        )
                    }
                }
            }
        }

        if (trackers.isEmpty()) {
            item(key = "no_trackers") {
                GlassContentCard(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = "暂无 Tracker 数据",
                        style = MaterialTheme.typography.bodyMedium,
                        color = tokens.textSecondary,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        } else {
            itemsIndexed(
                items = trackers,
                key = { index, tr -> "${tr.id}#$index" }
            ) { _, tr ->
                val isWorking = tr.status == 2
                val badgeColor = if (isWorking) tokens.uploadGreen else tokens.orange
                GlassContentCard(cornerRadius = 16.dp, modifier = Modifier.fillMaxWidth()) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = tr.statusText,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                ),
                                color = badgeColor,
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(badgeColor.copy(alpha = 0.18f))
                                    .padding(horizontal = 7.dp, vertical = 3.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Tier ${tr.tier}",
                                style = MaterialTheme.typography.labelSmall,
                                color = tokens.textSecondary
                            )
                            Spacer(modifier = Modifier.weight(1f))
                            Text(
                                text = "做种 ${tr.numSeeds} · 下载 ${tr.numLeeches} · 同伴 ${tr.numPeers}",
                                style = MaterialTheme.typography.labelSmall.withTabularDigits(),
                                color = tokens.textSecondary
                            )
                        }

                        SelectionContainer {
                            Text(
                                text = tr.url,
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                color = tokens.textPrimary
                            )
                        }

                        if (tr.msg.isNotEmpty()) {
                            Text(
                                text = tr.msg,
                                style = MaterialTheme.typography.labelSmall,
                                color = tokens.textSecondary
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            TrackerActionChip("复制", tokens.accent) {
                                clipboard.setText(AnnotatedString(tr.url))
                                appState.showToast("tracker已复制")
                            }
                            TrackerActionChip("编辑", tokens.accent) {
                                onEditTracker(tr)
                            }
                            Spacer(modifier = Modifier.weight(1f))
                            TrackerActionChip("删除", tokens.red) {
                                scope.launch {
                                    val cli = appState.client(torrent.serverID) ?: return@launch
                                    try {
                                        cli.removeTrackers(
                                            torrent,
                                            urls = listOf(tr.url),
                                            trackerIds = tr.trId?.let { listOf(it) } ?: emptyList()
                                        )
                                        AppLogger.shared.info(
                                            "Tracker",
                                            "已删除 Tracker: ${TrackerDiagnosticsEngine.redactTrackerURL(tr.url)}"
                                        )
                                        onReload()
                                        appState.showToast("删除 tracker 成功")
                                    } catch (ce: CancellationException) {
                                        throw ce
                                    } catch (e: Exception) {
                                        AppLogger.shared.error("Tracker", "删除 Tracker 失败: ${e.message ?: "未知错误"}")
                                        appState.showToast("删除 tracker 失败: ${e.message ?: "未知错误"}", isError = true)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TrackerActionChip(
    label: String,
    color: Color,
    onClick: () -> Unit
) {
    LiquidGlassSurface(
        shape = CircleShape,
        modifier = Modifier.clickable(onClick = onClick)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
            color = color,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PeersTab(
    appState: AppState,
    torrent: TorrentItem,
    peers: List<TorrentPeer>,
    peerGeoMap: Map<String, PeerGeoInfo>,
    onGeoResolved: (String, PeerGeoInfo) -> Unit,
    onBanCandidate: (TorrentPeer) -> Unit
) {
    val tokens = LocalTorrDeckTheme.current
    val sortIdx = appState.settings.peerSortIndex
    val reverse = appState.settings.peerReverseOrder

    val sortedPeers = remember(peers, sortIdx, reverse) {
        val comparator = when (sortIdx) {
            1 -> compareBy<TorrentPeer> { it.upSpeed }
            2 -> compareBy<TorrentPeer> { it.progress }
            else -> compareBy<TorrentPeer> { it.dlSpeed }
        }
        if (reverse) peers.sortedWith(comparator) else peers.sortedWith(comparator.reversed())
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.navigationBars)
            .testTag("detail_peers_tab"),
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item(key = "peer_sort_controls") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val options = listOf(1 to "上传速度", 0 to "下载速度", 2 to "进度")
                SingleChoiceSegmentedButtonRow(modifier = Modifier.weight(1f)) {
                    options.forEachIndexed { idx, (tag, title) ->
                        SegmentedButton(
                            selected = sortIdx == tag,
                            onClick = { appState.updateSettings { it.copy(peerSortIndex = tag) } },
                            shape = SegmentedButtonDefaults.itemShape(idx, options.size)
                        ) {
                            Text(title, fontSize = 12.sp)
                        }
                    }
                }
                GlassIconButton(
                    onClick = {
                        appState.updateSettings { it.copy(peerReverseOrder = !it.peerReverseOrder) }
                    },
                    contentDescription = "反转 Peer 排序",
                    size = 36.dp
                ) {
                    Icon(
                        imageVector = TorrDeckIcons.SwapVert,
                        contentDescription = "反转 Peer 排序",
                        tint = tokens.accent,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }

        if (sortedPeers.isEmpty()) {
            item(key = "no_peers") {
                GlassContentCard(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = "当前无活跃 Peer 连接",
                        style = MaterialTheme.typography.bodyMedium,
                        color = tokens.textSecondary,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        } else {
            itemsIndexed(
                items = sortedPeers,
                key = { index, peer -> "${peer.id}#$index" }
            ) { _, peer ->
                val geo = peerGeoMap[peer.ip]
                val geoEnabled = appState.settings.enablePeerGeoLookup
                LaunchedEffect(peer.ip, geoEnabled) {
                    if (geoEnabled && peerGeoMap[peer.ip] == null) {
                        val fetched = appState.geoLookupService?.lookup(peer.ip)
                            ?: IPGeoService.shared.lookup(peer.ip)
                        if (fetched != null) {
                            onGeoResolved(peer.ip, fetched)
                        }
                    }
                }

                GlassContentCard(cornerRadius = 16.dp, modifier = Modifier.fillMaxWidth()) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = Formatters.peerEndpoint(peer.ip, peer.port),
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold).withTabularDigits(),
                                color = tokens.textPrimary,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = "${(peer.progress * 100.0).toInt()}%",
                                style = MaterialTheme.typography.labelSmall.withTabularDigits(),
                                color = tokens.textSecondary
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = peer.client.ifEmpty { "未知客户端" },
                                style = MaterialTheme.typography.labelSmall,
                                color = tokens.textSecondary
                            )
                            if (peer.flags.isNotEmpty()) {
                                Text(
                                    text = "[${peer.flags}]",
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                    color = tokens.textSecondary
                                )
                            }
                            Spacer(modifier = Modifier.weight(1f))
                            Text(
                                text = "↑ ${Formatters.speed(peer.upSpeed)} · ↓ ${Formatters.speed(peer.dlSpeed)}",
                                style = MaterialTheme.typography.labelSmall.withTabularDigits(),
                                color = tokens.textPrimary
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (!geoEnabled) {
                                Text(
                                    text = peer.country.ifEmpty { "归属地查询已关闭" },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = tokens.textSecondary,
                                    modifier = Modifier.weight(1f)
                                )
                            } else if (geo != null) {
                                Text(
                                    text = geo.summaryText.ifEmpty { "地址查询无结果" },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = tokens.downloadBlue,
                                    modifier = Modifier.weight(1f)
                                )
                            } else {
                                Text(
                                    text = peer.country.ifEmpty { "详细地址查询中..." },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = tokens.textSecondary,
                                    modifier = Modifier.weight(1f)
                                )
                            }

                            if (torrent.serverType == ServerType.QBITTORRENT) {
                                LiquidGlassSurface(
                                    shape = CircleShape,
                                    modifier = Modifier
                                        .clickable { onBanCandidate(peer) }
                                        .testTag("ban_peer_button_${peer.ip}")
                                ) {
                                    Text(
                                        text = "禁止 IP",
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                                        color = tokens.red,
                                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FilesTab(
    appState: AppState,
    torrent: TorrentItem,
    files: List<TorrentFileEntry>,
    onReload: () -> Unit
) {
    val tokens = LocalTorrDeckTheme.current
    val scope = rememberCoroutineScope()
    val tree = remember(files) { FileTreeBuilder.buildTree(files) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.navigationBars)
            .testTag("detail_files_tab"),
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (tree.isEmpty()) {
            item(key = "no_files") {
                GlassContentCard(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = "暂无文件列表信息",
                        style = MaterialTheme.typography.bodyMedium,
                        color = tokens.textSecondary,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        } else {
            items(
                items = tree,
                key = { it.id }
            ) { node ->
                FileTreeNodeRow(
                    node = node,
                    depth = 0,
                    onSetPriority = { indices, priority ->
                        scope.launch {
                            val cli = appState.client(torrent.serverID) ?: return@launch
                            try {
                                cli.setFilesPriority(torrent, indices, priority)
                                appState.showToast("更改文件优先级成功")
                                onReload()
                            } catch (ce: CancellationException) {
                                throw ce
                            } catch (e: Exception) {
                                appState.showToast("更改文件优先级失败: ${e.message ?: "未知错误"}", isError = true)
                            }
                        }
                    }
                )
            }
        }
    }
}

@Composable
private fun FileTreeNodeRow(
    node: TorrentFileTreeNode,
    depth: Int,
    onSetPriority: (List<Int>, Int) -> Unit
) {
    val tokens = LocalTorrDeckTheme.current
    var isExpanded by remember(node.id) { mutableStateOf(true) }
    var showPriorityMenu by remember { mutableStateOf(false) }

    val checkboxIcon = when {
        node.isAllSelected -> TorrDeckIcons.CheckBox
        node.isPartiallySelected -> TorrDeckIcons.IndeterminateCheckBox
        else -> TorrDeckIcons.CheckBoxOutlineBlank
    }
    val checkboxTint = if (node.isAllSelected || node.isPartiallySelected) tokens.accent else tokens.textSecondary

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        GlassContentCard(
            cornerRadius = 14.dp,
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("file_tree_node_${node.id}")
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (depth > 0) {
                    Spacer(modifier = Modifier.width((min(depth, 5) * 12).dp))
                }

                Icon(
                    imageVector = checkboxIcon,
                    contentDescription = "切换选中状态",
                    tint = checkboxTint,
                    modifier = Modifier
                        .size(20.dp)
                        .clickable {
                            val nextPrio = if (node.isAllSelected) 0 else 1
                            onSetPriority(node.fileIndicesRecursive, nextPrio)
                        }
                        .testTag("file_checkbox_${node.id}")
                )

                if (node.isFolder) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .clickable { isExpanded = !isExpanded },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = if (isExpanded) TorrDeckIcons.FolderOpen else TorrDeckIcons.Folder,
                            contentDescription = null,
                            tint = tokens.accent,
                            modifier = Modifier.size(18.dp)
                        )
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = node.name,
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                                color = tokens.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "${Formatters.bytes(node.size)} · ${(node.progress * 100.0).toInt()}%",
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp).withTabularDigits(),
                                color = tokens.textSecondary
                            )
                        }
                        Icon(
                            imageVector = if (isExpanded) TorrDeckIcons.KeyboardArrowDown else TorrDeckIcons.KeyboardArrowRight,
                            contentDescription = null,
                            tint = tokens.textSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                } else {
                    Icon(
                        imageVector = TorrDeckIcons.Description,
                        contentDescription = null,
                        tint = tokens.textSecondary,
                        modifier = Modifier.size(16.dp)
                    )
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = node.name,
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                            color = tokens.textPrimary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "${Formatters.bytes(node.size)} · ${(node.progress * 100.0).toInt()}%",
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp).withTabularDigits(),
                            color = tokens.textSecondary
                        )
                    }

                    Box {
                        LiquidGlassSurface(
                            shape = CircleShape,
                            modifier = Modifier
                                .clickable { showPriorityMenu = true }
                                .testTag("file_priority_${node.id}")
                        ) {
                            Text(
                                text = priorityLabel(node.priority),
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                                color = tokens.accent,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }

                        DropdownMenu(
                            expanded = showPriorityMenu,
                            onDismissRequest = { showPriorityMenu = false }
                        ) {
                            listOf(
                                0 to "不下载 (0)",
                                1 to "正常 (1)",
                                6 to "高优先级 (6)",
                                7 to "最高优先级 (7)"
                            ).forEach { (prio, title) ->
                                DropdownMenuItem(
                                    text = { Text(title) },
                                    onClick = {
                                        showPriorityMenu = false
                                        onSetPriority(node.fileIndicesRecursive, prio)
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }

        if (node.isFolder && isExpanded) {
            node.children.forEach { child ->
                FileTreeNodeRow(
                    node = child,
                    depth = depth + 1,
                    onSetPriority = onSetPriority
                )
            }
        }
    }
}

@Composable
private fun HeroSpeedTile(
    title: String,
    value: String,
    icon: ImageVector,
    tint: Color,
    isNeutralValue: Boolean = false,
    modifier: Modifier = Modifier
) {
    val tokens = LocalTorrDeckTheme.current
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(tokens.textPrimary.copy(alpha = 0.06f))
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(12.dp)
            )
            Text(
                text = title,
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                color = tokens.textSecondary
            )
        }
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Bold).withTabularDigits(),
            color = if (isNeutralValue) tokens.textPrimary else tint,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun SecondaryActionTile(
    title: String,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val tokens = LocalTorrDeckTheme.current
    LiquidGlassSurface(
        shape = RoundedCornerShape(13.dp),
        modifier = modifier.clickable(onClick = onClick)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = tokens.textPrimary,
                modifier = Modifier.size(16.dp)
            )
            Text(
                text = title,
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                color = tokens.textPrimary
            )
        }
    }
}

@Composable
private fun MetricGridCard(
    title: String,
    value: String,
    subtitle: String,
    icon: ImageVector,
    tint: Color,
    modifier: Modifier = Modifier
) {
    val tokens = LocalTorrDeckTheme.current
    GlassContentCard(
        cornerRadius = 18.dp,
        modifier = modifier
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(24.dp)
                        .clip(CircleShape)
                        .background(tint.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = tint,
                        modifier = Modifier.size(13.dp)
                    )
                }
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelSmall,
                    color = tokens.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                text = value,
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold).withTabularDigits(),
                color = tokens.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp).withTabularDigits(),
                color = tokens.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun InfoRow(title: String, value: String) {
    val tokens = LocalTorrDeckTheme.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelSmall,
            color = tokens.textSecondary,
            modifier = Modifier.width(92.dp)
        )
        SelectionContainer(modifier = Modifier.weight(1f)) {
            Text(
                text = value,
                style = MaterialTheme.typography.labelSmall.withTabularDigits(),
                color = tokens.textPrimary
            )
        }
    }
}

@Composable
private fun CopyableInfoRow(
    appState: AppState,
    title: String,
    value: String,
    monospaced: Boolean = false
) {
    val tokens = LocalTorrDeckTheme.current
    val clipboard = LocalClipboardManager.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelSmall,
            color = tokens.textSecondary,
            modifier = Modifier.width(92.dp)
        )
        SelectionContainer(modifier = Modifier.weight(1f)) {
            Text(
                text = value,
                style = if (monospaced) {
                    MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace)
                } else {
                    MaterialTheme.typography.labelSmall.withTabularDigits()
                },
                color = tokens.textPrimary
            )
        }
        Box(
            modifier = Modifier
                .size(26.dp)
                .clip(CircleShape)
                .background(tokens.textPrimary.copy(alpha = 0.07f))
                .clickable {
                    clipboard.setText(AnnotatedString(value))
                    appState.showToast("已复制$title")
                },
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = TorrDeckIcons.ContentCopy,
                contentDescription = "复制$title",
                tint = tokens.textSecondary,
                modifier = Modifier.size(13.dp)
            )
        }
    }
}

@Composable
private fun DetailToggleRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    val tokens = LocalTorrDeckTheme.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodyMedium,
            color = tokens.textPrimary
        )
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun QueueButton(
    title: String,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val tokens = LocalTorrDeckTheme.current
    LiquidGlassSurface(
        shape = RoundedCornerShape(12.dp),
        modifier = modifier.clickable(onClick = onClick)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = tokens.textPrimary,
                modifier = Modifier.size(15.dp)
            )
            Text(
                text = title,
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
                color = tokens.textPrimary
            )
        }
    }
}

private fun shareLimitSummaryText(t: TorrentItem): String {
    val ratioPart = when {
        t.ratioLimit >= 0.0 -> String.format(Locale.US, "限比 %.2f", t.ratioLimit)
        t.ratioLimit == -1.0 -> "比率不限"
        else -> "跟随全局"
    }
    return if (t.seedingTimeLimit >= 0L) {
        val mins = t.seedingTimeLimit
        val timePart = if (mins % 60L == 0L && mins >= 60L) "${mins / 60L}h" else "${mins}m"
        "$ratioPart · $timePart"
    } else {
        ratioPart
    }
}

private fun priorityLabel(priority: Int): String = when (priority) {
    0 -> "不下载"
    1 -> "正常"
    6 -> "高"
    7 -> "最高"
    else -> "正常"
}

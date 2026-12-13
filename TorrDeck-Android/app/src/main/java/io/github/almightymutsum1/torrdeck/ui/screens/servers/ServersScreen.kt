package io.github.almightymutsum1.torrdeck.ui.screens.servers

import io.github.almightymutsum1.torrdeck.ui.theme.TorrDeckIcons
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import io.github.almightymutsum1.torrdeck.R
import io.github.almightymutsum1.torrdeck.core.engine.ServerDragLayoutSlot
import io.github.almightymutsum1.torrdeck.core.engine.TorrentEngine
import io.github.almightymutsum1.torrdeck.core.model.ServerConfig
import io.github.almightymutsum1.torrdeck.core.model.ServerConnectionState
import io.github.almightymutsum1.torrdeck.core.model.ServerEndpointRoute
import io.github.almightymutsum1.torrdeck.core.model.ServerType
import io.github.almightymutsum1.torrdeck.ui.components.GlassTopBar
import io.github.almightymutsum1.torrdeck.ui.theme.GlassContentCard
import io.github.almightymutsum1.torrdeck.ui.theme.GlassIconButton
import io.github.almightymutsum1.torrdeck.ui.theme.LocalTorrDeckTheme
import io.github.almightymutsum1.torrdeck.ui.viewmodel.AppState
import io.github.almightymutsum1.torrdeck.ui.viewmodel.RootDestination
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@Composable
fun ServersScreen(
    appState: AppState,
    modifier: Modifier = Modifier
) {
    val tokens = LocalTorrDeckTheme.current
    val coroutineScope = rememberCoroutineScope()

    var editingServer by remember { mutableStateOf<ServerConfig?>(null) }
    var showAddSheet by remember { mutableStateOf(false) }
    var serverToDelete by remember { mutableStateOf<ServerConfig?>(null) }
    var showCatTagManager by remember { mutableStateOf(false) }
    var isReorderingServer by remember { mutableStateOf(false) }

    val orderedGroupNames = remember(appState.servers) {
        val seen = mutableSetOf<String>()
        appState.servers.map { it.group }.filter { seen.add(it) }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .testTag("screen_servers")
    ) {
        GlassTopBar(
            title = "服务器管理",
            actions = {
                if (appState.activeServer?.type == ServerType.QBITTORRENT) {
                    GlassIconButton(
                        onClick = { showCatTagManager = true },
                        contentDescription = "管理分类与标签",
                        modifier = Modifier.testTag("servers_cat_tag_button")
                    ) {
                        Icon(
                            imageVector = TorrDeckIcons.CreateNewFolder,
                            contentDescription = "管理分类与标签",
                            tint = tokens.accent,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
                GlassIconButton(
                    onClick = { showAddSheet = true },
                    contentDescription = "添加服务器",
                    modifier = Modifier.testTag("servers_add_button")
                ) {
                    Icon(
                        imageVector = TorrDeckIcons.Add,
                        contentDescription = "添加服务器",
                        tint = tokens.accent,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.navigationBars)
                .verticalScroll(rememberScrollState(), enabled = !isReorderingServer)
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (appState.servers.isEmpty()) {
                GlassContentCard(
                    cornerRadius = 22.dp,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(
                            imageVector = TorrDeckIcons.Dns,
                            contentDescription = null,
                            tint = tokens.accent,
                            modifier = Modifier.size(40.dp)
                        )
                        Text(
                            text = "点击右上角 + 添加 qBittorrent 或 Transmission 服务器",
                            style = MaterialTheme.typography.bodyMedium,
                            color = tokens.textSecondary,
                            textAlign = TextAlign.Center
                        )
                        Button(
                            onClick = { showAddSheet = true },
                            shape = CircleShape,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = tokens.accent,
                                contentColor = Color.White
                            ),
                            modifier = Modifier.testTag("servers_empty_add_button")
                        ) {
                            Icon(
                                imageVector = TorrDeckIcons.AddCircleOutline,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("添加服务器", fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            } else if (appState.settings.displayGroup) {
                val grouped = remember(appState.servers) { appState.servers.groupBy { it.group } }
                for (groupName in orderedGroupNames) {
                    GroupSectionCard(
                        appState = appState,
                        groupName = groupName,
                        servers = grouped[groupName].orEmpty(),
                        initiallyExpanded = appState.settings.displayGroupExpand,
                        onReorderingChanged = { isReorderingServer = it },
                        onSelect = { srv -> appState.openServerTorrents(srv) },
                        onSetDefault = { srv ->
                            appState.saveServer(srv.copy(isDefault = true))
                        },
                        onEdit = { srv -> editingServer = srv },
                        onSettings = { srv ->
                            appState.openServerSettings(forServer = srv)
                        },
                        onManageCategoriesAndTags = { srv ->
                            appState.selectedServerID = srv.id
                            showCatTagManager = true
                        },
                        onDelete = { srv -> serverToDelete = srv },
                        onMoveStep = { srv, step -> appState.moveServer(srv.id, step) },
                        onMoveToTarget = { fromID, toID ->
                            appState.moveServer(fromID = fromID, toID = toID, persist = false)
                        },
                        onCommitOrder = { appState.commitServerOrder() }
                    )
                }
            } else {
                ReorderableServerStack(
                    appState = appState,
                    servers = appState.servers,
                    spacingDp = 12,
                    onReorderingChanged = { isReorderingServer = it },
                    onSelect = { srv -> appState.openServerTorrents(srv) },
                    onSetDefault = { srv ->
                        appState.saveServer(srv.copy(isDefault = true))
                    },
                    onEdit = { srv -> editingServer = srv },
                    onSettings = { srv ->
                        appState.openServerSettings(forServer = srv)
                    },
                    onManageCategoriesAndTags = { srv ->
                        appState.selectedServerID = srv.id
                        showCatTagManager = true
                    },
                    onMoveStep = { srv, step -> appState.moveServer(srv.id, step) },
                    onMoveToTarget = { fromID, toID ->
                        appState.moveServer(fromID = fromID, toID = toID, persist = false)
                    },
                    onCommitOrder = { appState.commitServerOrder() },
                    onDelete = { srv -> serverToDelete = srv }
                )
            }
        }
    }

    if (showAddSheet) {
        val blankServer = remember { ServerConfig(name = "", url = "") }
        ServerEditorSheet(
            appState = appState,
            initial = blankServer,
            onDismiss = { showAddSheet = false }
        )
    }

    editingServer?.let { srv ->
        ServerEditorSheet(
            appState = appState,
            initial = srv,
            onDismiss = { editingServer = null }
        )
    }

    if (showCatTagManager) {
        CategoryAndTagManagerSheet(
            appState = appState,
            onDismiss = { showCatTagManager = false }
        )
    }

    serverToDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { serverToDelete = null },
            title = { Text("确认删除该服务器？") },
            text = { Text(target.name) },
            confirmButton = {
                TextButton(
                    onClick = {
                        appState.deleteServer(target)
                        serverToDelete = null
                    }
                ) {
                    Text("删除", color = tokens.red, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { serverToDelete = null }) {
                    Text("取消")
                }
            }
        )
    }
}

@Composable
private fun GroupSectionCard(
    appState: AppState,
    groupName: String,
    servers: List<ServerConfig>,
    initiallyExpanded: Boolean,
    onReorderingChanged: (Boolean) -> Unit,
    onSelect: (ServerConfig) -> Unit,
    onSetDefault: (ServerConfig) -> Unit,
    onEdit: (ServerConfig) -> Unit,
    onSettings: (ServerConfig) -> Unit,
    onManageCategoriesAndTags: (ServerConfig) -> Unit,
    onDelete: (ServerConfig) -> Unit,
    onMoveStep: (ServerConfig, Int) -> Unit,
    onMoveToTarget: (String, String) -> Unit,
    onCommitOrder: () -> Unit
) {
    val tokens = LocalTorrDeckTheme.current
    var expanded by remember(groupName) { mutableStateOf(initiallyExpanded) }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .clickable { expanded = !expanded }
                .padding(horizontal = 6.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = groupName,
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                color = tokens.textPrimary
            )
            Spacer(modifier = Modifier.weight(1f))
            Text(
                text = servers.size.toString(),
                style = MaterialTheme.typography.labelMedium,
                color = tokens.textSecondary
            )
            Spacer(modifier = Modifier.width(4.dp))
            Icon(
                imageVector = if (expanded) TorrDeckIcons.ExpandMore else TorrDeckIcons.KeyboardArrowRight,
                contentDescription = null,
                tint = tokens.textSecondary,
                modifier = Modifier.size(18.dp)
            )
        }

        AnimatedVisibility(visible = expanded) {
            ReorderableServerStack(
                appState = appState,
                servers = servers,
                spacingDp = 8,
                onReorderingChanged = onReorderingChanged,
                onSelect = onSelect,
                onSetDefault = onSetDefault,
                onEdit = onEdit,
                onSettings = onSettings,
                onManageCategoriesAndTags = onManageCategoriesAndTags,
                onMoveStep = onMoveStep,
                onMoveToTarget = onMoveToTarget,
                onCommitOrder = onCommitOrder,
                onDelete = onDelete
            )
        }
    }
}

@Composable
private fun ReorderableServerStack(
    appState: AppState,
    servers: List<ServerConfig>,
    spacingDp: Int,
    onReorderingChanged: (Boolean) -> Unit,
    onSelect: (ServerConfig) -> Unit,
    onSetDefault: (ServerConfig) -> Unit,
    onEdit: (ServerConfig) -> Unit,
    onSettings: (ServerConfig) -> Unit,
    onManageCategoriesAndTags: (ServerConfig) -> Unit,
    onMoveStep: (ServerConfig, Int) -> Unit,
    onMoveToTarget: (String, String) -> Unit,
    onCommitOrder: () -> Unit,
    onDelete: (ServerConfig) -> Unit
) {
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val spacingPx = with(density) { spacingDp.dp.toPx().toDouble() }
    val latestServers by rememberUpdatedState(servers)

    var draggingServerID by remember { mutableStateOf<String?>(null) }
    var dragOffsetY by remember { mutableFloatStateOf(0f) }
    var activeLayoutMidY by remember { mutableFloatStateOf(0f) }
    var cumulativeFingerY by remember { mutableFloatStateOf(0f) }
    var grabOffsetFromMidY by remember { mutableFloatStateOf(0f) }
    var activeDragSlots by remember { mutableStateOf<List<ServerDragLayoutSlot>>(emptyList()) }
    var hasReorderedDuringDrag by remember { mutableStateOf(false) }
    val cardFrames = remember { mutableStateMapOf<String, Pair<Float, Float>>() } // id -> (minY, height)

    fun endDrag(serverId: String) {
        if (draggingServerID != serverId) return
        val shouldCommit = hasReorderedDuringDrag
        draggingServerID = null
        dragOffsetY = 0f
        activeDragSlots = emptyList()
        hasReorderedDuringDrag = false
        onReorderingChanged(false)
        if (shouldCommit) {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            onCommitOrder()
        }
    }

    Column(
        verticalArrangement = Arrangement.spacedBy(spacingDp.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        for (srv in servers) {
            val globalIdx = appState.servers.indexOfFirst { it.id == srv.id }.coerceAtLeast(0)
            val isDragging = draggingServerID == srv.id

            ServerItemCard(
                server = srv,
                connection = appState.connectionStates[srv.id] ?: ServerConnectionState.Idle,
                activeRoute = appState.activeRouteByServer[srv.id],
                hideAddress = appState.settings.isHideAddress,
                canDragReorder = servers.size > 1,
                canMoveUp = globalIdx > 0,
                canMoveDown = globalIdx < appState.servers.lastIndex,
                isDragging = isDragging,
                dragOffsetY = if (isDragging) dragOffsetY else 0f,
                onBoundsChanged = { coords ->
                    val minY = coords.positionInParent().y
                    val height = coords.size.height.toFloat()
                    if (height > 0f) {
                        cardFrames[srv.id] = minY to height
                    }
                },
                onDragStart = {
                    if (latestServers.size <= 1) return@ServerItemCard
                    val slots = latestServers.mapNotNull { item ->
                        val bounds = cardFrames[item.id] ?: return@mapNotNull null
                        if (bounds.second <= 0f) return@mapNotNull null
                        ServerDragLayoutSlot(
                            id = item.id,
                            minY = bounds.first.toDouble(),
                            height = bounds.second.toDouble()
                        )
                    }
                    val initial = slots.firstOrNull { it.id == srv.id } ?: return@ServerItemCard
                    draggingServerID = srv.id
                    onReorderingChanged(true)
                    activeDragSlots = slots
                    activeLayoutMidY = initial.midY.toFloat()
                    cumulativeFingerY = activeLayoutMidY
                    grabOffsetFromMidY = 0f
                    dragOffsetY = 0f
                    hasReorderedDuringDrag = false
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                },
                onDragDelta = { deltaY ->
                    if (draggingServerID != srv.id) return@ServerItemCard
                    cumulativeFingerY += deltaY
                    val desiredMidY = cumulativeFingerY - grabOffsetFromMidY
                    val decision = TorrentEngine.evaluateServerDragReorder(
                        orderedSlots = activeDragSlots,
                        draggingID = srv.id,
                        desiredMidY = desiredMidY.toDouble(),
                        spacing = spacingPx
                    )
                    if (decision != null) {
                        activeDragSlots = decision.updatedSlots
                        activeLayoutMidY = decision.predictedMidY.toFloat()
                        hasReorderedDuringDrag = true
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onMoveToTarget(srv.id, decision.targetID)
                        dragOffsetY = desiredMidY - activeLayoutMidY
                    } else {
                        dragOffsetY = desiredMidY - activeLayoutMidY
                    }
                },
                onDragEnd = { endDrag(srv.id) },
                onSelect = { onSelect(srv) },
                onSetDefault = { onSetDefault(srv) },
                onEdit = { onEdit(srv) },
                onSettings = { onSettings(srv) },
                onManageCategoriesAndTags = { onManageCategoriesAndTags(srv) },
                onMoveUp = { onMoveStep(srv, -1) },
                onMoveDown = { onMoveStep(srv, 1) },
                onDelete = { onDelete(srv) }
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ServerItemCard(
    server: ServerConfig,
    connection: ServerConnectionState,
    activeRoute: ServerEndpointRoute?,
    hideAddress: Boolean,
    canDragReorder: Boolean,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    isDragging: Boolean,
    dragOffsetY: Float,
    onBoundsChanged: (LayoutCoordinates) -> Unit,
    onDragStart: () -> Unit,
    onDragDelta: (Float) -> Unit,
    onDragEnd: () -> Unit,
    onSelect: () -> Unit,
    onSetDefault: () -> Unit,
    onEdit: () -> Unit,
    onSettings: () -> Unit,
    onManageCategoriesAndTags: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onDelete: () -> Unit
) {
    val tokens = LocalTorrDeckTheme.current
    var menuExpanded by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(targetValue = if (isDragging) 1.02f else 1f, label = "srv_scale")
    val iconRes = when (server.type) {
        ServerType.QBITTORRENT -> R.drawable.qbittorrent
        ServerType.TRANSMISSION -> R.drawable.transmission
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .zIndex(if (isDragging) 100f else 0f)
            .offset { IntOffset(0, dragOffsetY.roundToInt()) }
            .scale(scale)
            .onGloballyPositioned(onBoundsChanged)
    ) {
        GlassContentCard(
            cornerRadius = 20.dp,
            isSelected = isDragging,
            modifier = Modifier
                .fillMaxWidth()
                .combinedClickable(
                    enabled = !isDragging,
                    onClick = onSelect,
                    onLongClick = { menuExpanded = true }
                )
                .testTag("server_card_${server.id}")
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // Drag handle
                Box(
                    modifier = Modifier
                        .size(width = 34.dp, height = 44.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .background(
                            if (isDragging) tokens.accent.copy(alpha = 0.16f)
                            else tokens.textPrimary.copy(alpha = 0.06f)
                        )
                        .alpha(if (canDragReorder) 1f else 0.35f)
                        .pointerInput(server.id, canDragReorder) {
                            if (!canDragReorder) return@pointerInput
                            detectVerticalDragGestures(
                                onDragStart = { onDragStart() },
                                onVerticalDrag = { change, dragAmount ->
                                    change.consume()
                                    onDragDelta(dragAmount)
                                },
                                onDragEnd = { onDragEnd() },
                                onDragCancel = { onDragEnd() }
                            )
                        }
                        .testTag("server_drag_handle_${server.id}"),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = TorrDeckIcons.DragHandle,
                        contentDescription = "按住上下拖动调整顺序",
                        tint = if (isDragging) tokens.accent else tokens.textSecondary,
                        modifier = Modifier.size(18.dp)
                    )
                }

                Image(
                    painter = painterResource(id = iconRes),
                    contentDescription = server.type.displayName,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(10.dp))
                )

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = server.name,
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = tokens.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (server.isDefault) {
                            Box(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(tokens.accent.copy(alpha = 0.2f))
                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                            ) {
                                Text(
                                    text = "默认",
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold
                                    ),
                                    color = tokens.accent
                                )
                            }
                        }
                        if (connection.isConnected && server.hasLocalURL && activeRoute != null) {
                            val routeColor = if (activeRoute == ServerEndpointRoute.LOCAL) {
                                tokens.teal
                            } else {
                                tokens.indigo
                            }
                            Box(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(routeColor.copy(alpha = 0.16f))
                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                            ) {
                                Text(
                                    text = activeRoute.badgeLabel,
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.SemiBold
                                    ),
                                    color = routeColor
                                )
                            }
                        }
                    }

                    Text(
                        text = server.displayAddress(activeRoute, hideAddress),
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontSize = 12.sp,
                            fontFamily = FontFamily.Monospace
                        ),
                        color = tokens.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = connection.label,
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                            color = if (connection.isConnected) tokens.uploadGreen else tokens.orange,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (server.hasLocalURL) {
                            Text(
                                text = "双线路",
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                                color = tokens.textSecondary
                            )
                        }
                        if (server.customHeaders.isNotEmpty()) {
                            Text(
                                text = "Header ×${server.customHeaders.size}",
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                                color = tokens.textSecondary
                            )
                        }
                        if (server.allowInvalidTLS) {
                            Text(
                                text = "自签TLS",
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                                color = tokens.textSecondary
                            )
                        }
                    }
                }

                Box {
                    Box(
                        modifier = Modifier
                            .size(width = 32.dp, height = 40.dp)
                            .clip(CircleShape)
                            .clickable(enabled = !isDragging) { menuExpanded = true }
                            .testTag("server_menu_${server.id}"),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = TorrDeckIcons.MoreVert,
                            contentDescription = "更多操作",
                            tint = tokens.accent,
                            modifier = Modifier.size(20.dp)
                        )
                    }

                    DropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false }
                    ) {
                        if (!server.isDefault) {
                            DropdownMenuItem(
                                text = { Text("设为默认") },
                                leadingIcon = { Icon(TorrDeckIcons.Star, contentDescription = null) },
                                onClick = {
                                    menuExpanded = false
                                    onSetDefault()
                                }
                            )
                        }
                        DropdownMenuItem(
                            text = { Text("查看种子") },
                            leadingIcon = { Icon(TorrDeckIcons.KeyboardArrowRight, contentDescription = null) },
                            onClick = {
                                menuExpanded = false
                                onSelect()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("服务器设置") },
                            leadingIcon = { Icon(TorrDeckIcons.Tune, contentDescription = null) },
                            onClick = {
                                menuExpanded = false
                                onSettings()
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("编辑") },
                            leadingIcon = { Icon(TorrDeckIcons.Edit, contentDescription = null) },
                            onClick = {
                                menuExpanded = false
                                onEdit()
                            }
                        )
                        if (server.type == ServerType.QBITTORRENT) {
                            DropdownMenuItem(
                                text = { Text("分类/标签管理") },
                                leadingIcon = { Icon(TorrDeckIcons.FolderOpen, contentDescription = null) },
                                onClick = {
                                    menuExpanded = false
                                    onManageCategoriesAndTags()
                                }
                            )
                        }
                        if (canMoveUp || canMoveDown) {
                            HorizontalDivider()
                            if (canMoveUp) {
                                DropdownMenuItem(
                                    text = { Text("上移一位") },
                                    leadingIcon = { Icon(TorrDeckIcons.ArrowUpward, contentDescription = null) },
                                    onClick = {
                                        menuExpanded = false
                                        onMoveUp()
                                    }
                                )
                            }
                            if (canMoveDown) {
                                DropdownMenuItem(
                                    text = { Text("下移一位") },
                                    leadingIcon = { Icon(TorrDeckIcons.ArrowDownward, contentDescription = null) },
                                    onClick = {
                                        menuExpanded = false
                                        onMoveDown()
                                    }
                                )
                            }
                        }
                        HorizontalDivider()
                        DropdownMenuItem(
                            text = { Text("删除", color = tokens.red) },
                            leadingIcon = {
                                Icon(TorrDeckIcons.Delete, contentDescription = null, tint = tokens.red)
                            },
                            onClick = {
                                menuExpanded = false
                                onDelete()
                            }
                        )
                    }
                }
            }
        }
    }
}

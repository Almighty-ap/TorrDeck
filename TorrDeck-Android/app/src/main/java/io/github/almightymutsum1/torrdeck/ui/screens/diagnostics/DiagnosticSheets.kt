package io.github.almightymutsum1.torrdeck.ui.screens.diagnostics

import io.github.almightymutsum1.torrdeck.ui.theme.TorrDeckIcons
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.almightymutsum1.torrdeck.core.engine.CrossSeedIndex
import io.github.almightymutsum1.torrdeck.core.engine.TorrentEngine
import io.github.almightymutsum1.torrdeck.core.engine.TorrentTrackerDiagnostic
import io.github.almightymutsum1.torrdeck.core.engine.TrackerDiagnosticsEngine
import io.github.almightymutsum1.torrdeck.core.engine.TrackerRewriteMode
import io.github.almightymutsum1.torrdeck.core.engine.TrackerRewritePreviewSummary
import io.github.almightymutsum1.torrdeck.core.engine.TrackerRewriteRule
import io.github.almightymutsum1.torrdeck.core.engine.TrackerSchemePreference
import io.github.almightymutsum1.torrdeck.core.model.Formatters
import io.github.almightymutsum1.torrdeck.core.model.TorrentItem
import io.github.almightymutsum1.torrdeck.ui.components.LocalTorrDeckScreenSlots
import io.github.almightymutsum1.torrdeck.ui.theme.AppBackgroundLayer
import io.github.almightymutsum1.torrdeck.ui.theme.GlassContentCard
import io.github.almightymutsum1.torrdeck.ui.theme.LiquidGlassSurface
import io.github.almightymutsum1.torrdeck.ui.theme.LocalTorrDeckTheme
import io.github.almightymutsum1.torrdeck.ui.theme.tintColor
import io.github.almightymutsum1.torrdeck.ui.theme.withTabularDigits
import io.github.almightymutsum1.torrdeck.ui.viewmodel.AppState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.max
import kotlin.math.min

private const val DETAIL_PAGE_SIZE = 50

private fun filterDiagnosticItems(
    source: List<TorrentTrackerDiagnostic>,
    rawQuery: String,
    onlyWithoutCrossSeed: Boolean
): List<TorrentTrackerDiagnostic> {
    val query = rawQuery.trim().lowercase()
    if (query.isEmpty() && !onlyWithoutCrossSeed) return source
    return source.filter { item ->
        if (onlyWithoutCrossSeed && item.hasCrossSeed) return@filter false
        item.matchesQuery(query)
    }
}

@Composable
fun DiagnosticGroupDetailSheet(
    appState: AppState,
    title: String,
    subtitle: String,
    items: List<TorrentTrackerDiagnostic>,
    onDismiss: () -> Unit,
    onReannounce: (List<TorrentTrackerDiagnostic>) -> Unit,
    onOpenRewrite: (List<TorrentTrackerDiagnostic>) -> Unit,
    onOpenSafeDelete: (List<TorrentTrackerDiagnostic>) -> Unit
) {
    val tokens = LocalTorrDeckTheme.current
    val screenSlots = LocalTorrDeckScreenSlots.current

    var searchText by remember { mutableStateOf("") }
    var selectedIDs by remember(items) {
        mutableStateOf<Set<String>>(items.filter { it.isHardRed }.mapTo(mutableSetOf()) { it.id })
    }
    var onlyWithoutCrossSeed by remember { mutableStateOf(false) }
    var cachedFilteredItems by remember(items) { mutableStateOf(items) }
    var displayedCount by remember(items) { mutableIntStateOf(DETAIL_PAGE_SIZE) }
    var detailTorrentId by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(searchText, onlyWithoutCrossSeed, items) {
        val rawQuery = searchText
        val safeOnly = onlyWithoutCrossSeed
        if (rawQuery.isNotEmpty()) {
            delay(80L)
        }
        val filtered = withContext(Dispatchers.Default) {
            filterDiagnosticItems(items, rawQuery = rawQuery, onlyWithoutCrossSeed = safeOnly)
        }
        cachedFilteredItems = filtered
        displayedCount = DETAIL_PAGE_SIZE
    }

    val selectedItems = remember(items, selectedIDs) {
        items.filter { it.id in selectedIDs }
    }
    val selectedBytes = remember(selectedItems) {
        selectedItems.sumOf { max(0L, it.torrent.size) }
    }
    val showServerName = appState.servers.size > 1
    val allVisibleSelected = cachedFilteredItems.isNotEmpty() &&
        cachedFilteredItems.all { it.id in selectedIDs }
    val visibleSlice = cachedFilteredItems.take(displayedCount)

    Dialog(
        onDismissRequest = {
            if (detailTorrentId != null) {
                detailTorrentId = null
            } else {
                onDismiss()
            }
        },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(tokens.groupedBackground)
                .testTag("diag_group_detail_sheet")
        ) {
            AppBackgroundLayer(
                settings = appState.settings,
                forDrawer = false,
                wallpaperRefreshKey = appState.customBackgroundVersion
            )

            val activeDetailId = detailTorrentId
            if (activeDetailId != null) {
                screenSlots.torrentDetail(appState, activeDetailId) {
                    detailTorrentId = null
                }
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .windowInsetsPadding(WindowInsets.statusBars)
                        .windowInsetsPadding(WindowInsets.navigationBars)
                ) {
                    // Header bar
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        LiquidGlassSurface(
                            shape = CircleShape,
                            modifier = Modifier
                                .clickable(onClick = onDismiss)
                                .testTag("diag_detail_close_button")
                        ) {
                            Text(
                                text = "关闭",
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                color = tokens.accent,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = title,
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                color = tokens.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = subtitle,
                                style = MaterialTheme.typography.labelSmall.withTabularDigits(),
                                color = tokens.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    // Search bar + filter header
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = searchText,
                            onValueChange = { searchText = it },
                            singleLine = true,
                            placeholder = { Text("搜索种子名、站点、报错信息") },
                            leadingIcon = {
                                Icon(TorrDeckIcons.Search, contentDescription = null)
                            },
                            trailingIcon = {
                                if (searchText.isNotEmpty()) {
                                    Icon(
                                        imageVector = TorrDeckIcons.Close,
                                        contentDescription = "清除",
                                        modifier = Modifier.clickable { searchText = "" }
                                    )
                                }
                            },
                            shape = CircleShape,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("diag_detail_search_input")
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            LiquidGlassSurface(
                                shape = CircleShape,
                                modifier = Modifier
                                    .clickable {
                                        val ids = cachedFilteredItems.map { it.id }
                                        selectedIDs = if (allVisibleSelected) {
                                            selectedIDs - ids.toSet()
                                        } else {
                                            selectedIDs + ids
                                        }
                                    }
                                    .testTag("diag_detail_select_all")
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        imageVector = if (allVisibleSelected) {
                                            TorrDeckIcons.CheckCircle
                                        } else {
                                            TorrDeckIcons.RadioButtonUnchecked
                                        },
                                        contentDescription = null,
                                        tint = tokens.accent,
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Text(
                                        text = if (allVisibleSelected) "取消全选" else "全选",
                                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                        color = tokens.textPrimary
                                    )
                                }
                            }

                            LiquidGlassSurface(
                                shape = CircleShape,
                                tint = if (onlyWithoutCrossSeed) tokens.accent else null,
                                isSelected = onlyWithoutCrossSeed,
                                modifier = Modifier
                                    .clickable {
                                        val next = !onlyWithoutCrossSeed
                                        onlyWithoutCrossSeed = next
                                        val immediate = filterDiagnosticItems(
                                            items,
                                            rawQuery = searchText,
                                            onlyWithoutCrossSeed = next
                                        )
                                        cachedFilteredItems = immediate
                                        displayedCount = DETAIL_PAGE_SIZE
                                        if (next) {
                                            selectedIDs = immediate.mapTo(mutableSetOf()) { it.id }
                                        }
                                    }
                                    .testTag("diag_detail_no_cross_seed_filter")
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Icon(
                                        imageVector = TorrDeckIcons.Shield,
                                        contentDescription = null,
                                        tint = if (onlyWithoutCrossSeed) Color.White else tokens.textPrimary,
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Text(
                                        text = "仅无辅种",
                                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                        color = if (onlyWithoutCrossSeed) Color.White else tokens.textPrimary
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.weight(1f))

                            Text(
                                text = "已选 ${selectedItems.size} · ${Formatters.bytes(selectedBytes)}",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontWeight = FontWeight.SemiBold
                                ).withTabularDigits(),
                                color = tokens.textSecondary,
                                maxLines = 1
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    LazyColumn(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(
                            items = visibleSlice,
                            key = { "detail_${it.id}" }
                        ) { item ->
                            val isChecked = item.id in selectedIDs
                            DiagnosticDetailRowCard(
                                item = item,
                                isChecked = isChecked,
                                showServerName = showServerName,
                                onToggle = {
                                    selectedIDs = if (isChecked) {
                                        selectedIDs - item.id
                                    } else {
                                        selectedIDs + item.id
                                    }
                                },
                                onOpenDetail = { detailTorrentId = item.torrent.id }
                            )
                        }

                        if (displayedCount < cachedFilteredItems.size) {
                            item(key = "detail_load_more") {
                                LiquidGlassSurface(
                                    shape = RoundedCornerShape(14.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            displayedCount = min(
                                                cachedFilteredItems.size,
                                                displayedCount + DETAIL_PAGE_SIZE
                                            )
                                        }
                                        .testTag("diag_detail_load_more")
                                ) {
                                    Text(
                                        text = "已加载 ${visibleSlice.size} / ${cachedFilteredItems.size} 项 · 点击继续加载",
                                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                        color = tokens.accent,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 12.dp),
                                        textAlign = androidx.compose.ui.text.style.TextAlign.Center
                                    )
                                }
                            }
                        }
                    }

                    // Bottom 3-action bar
                    val isEmpty = selectedItems.isEmpty()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        LiquidGlassSurface(
                            shape = CircleShape,
                            modifier = Modifier
                                .weight(1f)
                                .clickable(enabled = !isEmpty) { onReannounce(selectedItems) }
                                .testTag("diag_detail_reannounce_button")
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 11.dp),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = TorrDeckIcons.CellTower,
                                    contentDescription = null,
                                    tint = if (isEmpty) tokens.textSecondary.copy(alpha = 0.4f) else tokens.textPrimary,
                                    modifier = Modifier.size(15.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = "强制汇报",
                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                    color = if (isEmpty) tokens.textSecondary.copy(alpha = 0.4f) else tokens.textPrimary
                                )
                            }
                        }

                        LiquidGlassSurface(
                            shape = CircleShape,
                            modifier = Modifier
                                .weight(1f)
                                .clickable(enabled = !isEmpty) { onOpenRewrite(selectedItems) }
                                .testTag("diag_detail_rewrite_button")
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 11.dp),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = TorrDeckIcons.Sync,
                                    contentDescription = null,
                                    tint = if (isEmpty) tokens.textSecondary.copy(alpha = 0.4f) else tokens.accent,
                                    modifier = Modifier.size(15.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = "替换 Tracker",
                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                    color = if (isEmpty) tokens.textSecondary.copy(alpha = 0.4f) else tokens.accent
                                )
                            }
                        }

                        Button(
                            onClick = { onOpenSafeDelete(selectedItems) },
                            enabled = !isEmpty,
                            shape = CircleShape,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = tokens.red,
                                contentColor = Color.White
                            ),
                            contentPadding = PaddingValues(vertical = 11.dp),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("diag_detail_safe_delete_button")
                        ) {
                            Icon(
                                imageVector = TorrDeckIcons.DeleteSweep,
                                contentDescription = null,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = "安全清理",
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DiagnosticDetailRowCard(
    item: TorrentTrackerDiagnostic,
    isChecked: Boolean,
    showServerName: Boolean,
    onToggle: () -> Unit,
    onOpenDetail: () -> Unit
) {
    val tokens = LocalTorrDeckTheme.current
    GlassContentCard(
        cornerRadius = 16.dp,
        isSelected = isChecked,
        contentPadding = PaddingValues(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpenDetail)
    ) {
        Row(
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = if (isChecked) {
                    TorrDeckIcons.CheckCircle
                } else {
                    TorrDeckIcons.RadioButtonUnchecked
                },
                contentDescription = if (isChecked) "已选择" else "未选择",
                tint = if (isChecked) tokens.accent else tokens.textSecondary,
                modifier = Modifier
                    .size(22.dp)
                    .clickable(onClick = onToggle)
            )

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = item.torrent.name,
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                    color = tokens.textPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )

                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = item.primaryTrackerDomain,
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                        color = tokens.textSecondary,
                        maxLines = 1
                    )
                    Text("·", color = tokens.textSecondary)
                    Text(
                        text = Formatters.bytes(item.torrent.size),
                        style = MaterialTheme.typography.labelSmall.withTabularDigits(),
                        color = tokens.textSecondary
                    )
                    if (showServerName) {
                        Text(
                            text = "· ${item.serverName}",
                            style = MaterialTheme.typography.labelSmall,
                            color = tokens.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Text(
                    text = item.primaryMessage,
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                    color = item.primaryCategory.tintColor(tokens),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )

                if (item.hasCrossSeed || item.hasWorkingTracker) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (item.hasCrossSeed) {
                            Row(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(tokens.teal.copy(alpha = 0.14f))
                                    .padding(horizontal = 7.dp, vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                Icon(
                                    imageVector = TorrDeckIcons.Shield,
                                    contentDescription = null,
                                    tint = tokens.teal,
                                    modifier = Modifier.size(11.dp)
                                )
                                Text(
                                    text = "含 ${item.crossSeedCount} 个辅种",
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.SemiBold
                                    ),
                                    color = tokens.teal
                                )
                            }
                        }
                        if (item.hasWorkingTracker) {
                            Box(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(tokens.orange.copy(alpha = 0.14f))
                                    .padding(horizontal = 7.dp, vertical = 2.dp)
                            ) {
                                Text(
                                    text = "含备用可用 Tracker",
                                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                                    color = tokens.orange
                                )
                            }
                        }
                    }
                }
            }

            Icon(
                imageVector = TorrDeckIcons.KeyboardArrowRight,
                contentDescription = null,
                tint = tokens.textSecondary,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

@Composable
fun TrackerRewriteRescueSheet(
    appState: AppState,
    title: String,
    items: List<TorrentTrackerDiagnostic>,
    initialMode: TrackerRewriteMode,
    prefillHost: String,
    onDismiss: () -> Unit
) {
    val tokens = LocalTorrDeckTheme.current
    val coroutineScope = rememberCoroutineScope()

    var rule by remember(items, initialMode, prefillHost) {
        val initialHost = when {
            prefillHost.isNotEmpty() && prefillHost != "无 Tracker" -> prefillHost
            else -> items.firstOrNull()?.primaryTrackerDomain?.takeIf { it != "无 Tracker" }.orEmpty()
        }
        val detectedParam = items.firstOrNull()?.primaryTrackerURL?.let {
            TrackerDiagnosticsEngine.detectPasskeyParamName(it)
        }.orEmpty()
        mutableStateOf(
            TrackerRewriteRule(
                mode = initialMode,
                oldHost = initialHost,
                passkeyParamName = detectedParam
            )
        )
    }
    var reannounceAfter by remember { mutableStateOf(true) }
    var redactPreview by remember { mutableStateOf(true) }
    var isRunning by remember { mutableStateOf(false) }
    var previewSummary by remember { mutableStateOf(TrackerRewritePreviewSummary()) }
    var schemeMenuExpanded by remember { mutableStateOf(false) }

    LaunchedEffect(rule, items) {
        val currentRule = rule
        if (!currentRule.isValid) {
            previewSummary = TrackerRewritePreviewSummary()
            return@LaunchedEffect
        }
        delay(120L)
        val summary = withContext(Dispatchers.Default) {
            TrackerDiagnosticsEngine.summarizeRewritePreview(
                items = items,
                rule = currentRule,
                sampleLimit = 3
            )
        }
        previewSummary = summary
    }

    Dialog(
        onDismissRequest = { if (!isRunning) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        GlassContentCard(
            cornerRadius = 24.dp,
            isModalSheet = true,
            contentPadding = PaddingValues(0.dp),
            modifier = Modifier
                .padding(14.dp)
                .widthIn(max = 560.dp)
                .fillMaxWidth()
                .imePadding()
                .testTag("diag_rewrite_sheet")
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    TextButton(onClick = onDismiss, enabled = !isRunning) {
                        Text("取消")
                    }
                    Text(
                        text = "批量替换 Tracker",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = tokens.textPrimary
                    )
                    if (isRunning) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                    } else {
                        TextButton(
                            onClick = {
                                coroutineScope.launch {
                                    isRunning = true
                                    try {
                                        appState.batchRewriteTrackers(
                                            items = items,
                                            rule = rule,
                                            reannounceAfter = reannounceAfter
                                        )
                                        onDismiss()
                                    } finally {
                                        isRunning = false
                                    }
                                }
                            },
                            enabled = rule.isValid && previewSummary.matchedTrackerCount > 0,
                            modifier = Modifier.testTag("diag_rewrite_confirm_button")
                        ) {
                            Text("执行替换", fontWeight = FontWeight.SemiBold)
                        }
                    }
                }

                // Mode segmented selector
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(CircleShape)
                        .background(tokens.textSecondary.copy(alpha = 0.12f))
                        .padding(3.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    for (m in TrackerRewriteMode.entries) {
                        val selected = rule.mode == m
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(CircleShape)
                                .background(if (selected) tokens.accent else Color.Transparent)
                                .clickable { rule = rule.copy(mode = m) }
                                .padding(vertical = 8.dp)
                                .testTag("diag_rewrite_mode_${m.rawValue}"),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = m.title,
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = if (selected) Color.White else tokens.textPrimary
                            )
                        }
                    }
                }

                when (rule.mode) {
                    TrackerRewriteMode.REPLACE_HOST -> {
                        OutlinedTextField(
                            value = rule.oldHost,
                            onValueChange = { rule = rule.copy(oldHost = it) },
                            label = { Text("原域名（留空则匹配所选全部 Tracker）") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = rule.newHost,
                            onValueChange = { rule = rule.copy(newHost = it) },
                            label = { Text("新域名（如 tracker.newsite.org）") },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("diag_rewrite_new_host_input")
                        )
                        Box {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(tokens.textSecondary.copy(alpha = 0.08f))
                                    .clickable { schemeMenuExpanded = true }
                                    .padding(horizontal = 12.dp, vertical = 12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("协议调整", style = MaterialTheme.typography.bodyMedium, color = tokens.textPrimary)
                                Text(
                                    text = rule.schemePreference.title,
                                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                    color = tokens.accent
                                )
                            }
                            DropdownMenu(
                                expanded = schemeMenuExpanded,
                                onDismissRequest = { schemeMenuExpanded = false }
                            ) {
                                for (pref in TrackerSchemePreference.entries) {
                                    DropdownMenuItem(
                                        text = { Text(pref.title) },
                                        onClick = {
                                            rule = rule.copy(schemePreference = pref)
                                            schemeMenuExpanded = false
                                        }
                                    )
                                }
                            }
                        }
                        Text(
                            text = "仅替换主机名（可选附带端口），自动保留原有路径与 Passkey 参数。",
                            style = MaterialTheme.typography.labelSmall,
                            color = tokens.textSecondary
                        )
                    }

                    TrackerRewriteMode.REPLACE_PASSKEY -> {
                        OutlinedTextField(
                            value = rule.newPasskey,
                            onValueChange = { rule = rule.copy(newPasskey = it) },
                            label = { Text("新 Passkey / 密钥") },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("diag_rewrite_new_passkey_input")
                        )
                        OutlinedTextField(
                            value = rule.passkeyParamName,
                            onValueChange = { rule = rule.copy(passkeyParamName = it) },
                            label = { Text("参数名（留空自动识别 passkey/authkey/路径密钥）") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Text(
                            text = "支持 NexusPHP（?passkey=...）、Gazelle/Unit3D（/<key>/announce）等常见 PT 站点格式。新密钥不会写入应用日志。",
                            style = MaterialTheme.typography.labelSmall,
                            color = tokens.textSecondary
                        )
                    }

                    TrackerRewriteMode.REPLACE_SUBSTRING -> {
                        OutlinedTextField(
                            value = rule.findText,
                            onValueChange = { rule = rule.copy(findText = it) },
                            label = { Text("查找原文本") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = rule.replaceText,
                            onValueChange = { rule = rule.copy(replaceText = it) },
                            label = { Text("替换为新文本") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Text(
                            text = "对命中的 Tracker URL 执行精确子串替换，可用于自定义路径或整条 URL 迁移。",
                            style = MaterialTheme.typography.labelSmall,
                            color = tokens.textSecondary
                        )
                    }
                }

                HorizontalDivider(color = tokens.textSecondary.copy(alpha = 0.14f))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("替换完成后自动强制汇报", style = MaterialTheme.typography.bodyMedium, color = tokens.textPrimary)
                    Switch(
                        checked = reannounceAfter,
                        onCheckedChange = { reannounceAfter = it },
                        colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = tokens.accent)
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("预览脱敏隐藏密钥", style = MaterialTheme.typography.bodyMedium, color = tokens.textPrimary)
                    Switch(
                        checked = redactPreview,
                        onCheckedChange = { redactPreview = it },
                        colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = tokens.accent),
                        modifier = Modifier.testTag("diag_rewrite_redact_switch")
                    )
                }

                HorizontalDivider(color = tokens.textSecondary.copy(alpha = 0.14f))

                Text(
                    text = "变更预览",
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                    color = tokens.textPrimary
                )

                when {
                    !rule.isValid -> {
                        Text(
                            text = "请输入替换参数以预览命中结果。",
                            style = MaterialTheme.typography.bodySmall,
                            color = tokens.textSecondary
                        )
                    }
                    previewSummary.matchedTrackerCount == 0 -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(TorrDeckIcons.Info, contentDescription = null, tint = tokens.orange, modifier = Modifier.size(16.dp))
                            Text(
                                text = "当前规则未命中任何 Tracker，请检查域名或参数名。",
                                style = MaterialTheme.typography.bodySmall,
                                color = tokens.orange
                            )
                        }
                    }
                    else -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(TorrDeckIcons.CheckCircle, contentDescription = null, tint = tokens.uploadGreen, modifier = Modifier.size(16.dp))
                            Text(
                                text = "预计更新 ${previewSummary.matchedTrackerCount} 条 Tracker（涉及 ${previewSummary.affectedTorrentCount} / ${items.size} 个任务）",
                                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                                color = tokens.uploadGreen
                            )
                        }
                        for (sample in previewSummary.samples) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(tokens.textSecondary.copy(alpha = 0.08f))
                                    .padding(8.dp),
                                verticalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                Text(
                                    text = sample.torrentName,
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = tokens.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                val origText = if (redactPreview) {
                                    TrackerDiagnosticsEngine.redactTrackerURL(sample.originalURL)
                                } else {
                                    sample.originalURL
                                }
                                val newText = if (redactPreview) {
                                    TrackerDiagnosticsEngine.redactTrackerURL(sample.rewrittenURL)
                                } else {
                                    sample.rewrittenURL
                                }
                                Text(
                                    text = "原：$origText",
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontSize = 11.sp,
                                        fontFamily = FontFamily.Monospace
                                    ),
                                    color = tokens.textSecondary,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "新：$newText",
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontSize = 11.sp,
                                        fontFamily = FontFamily.Monospace
                                    ),
                                    color = tokens.uploadGreen,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private enum class SafeDeleteCrossSeedFilter(val label: String) {
    ALL("全部"),
    SAFE_ONLY("仅无辅种"),
    CROSS_SEED_ONLY("含辅种")
}

@Composable
fun DiagnosticSafeDeleteSheet(
    appState: AppState,
    title: String,
    items: List<TorrentTrackerDiagnostic>,
    onDismiss: () -> Unit
) {
    val tokens = LocalTorrDeckTheme.current
    val coroutineScope = rememberCoroutineScope()
    val candidateTorrents = remember(items) { items.map { it.torrent } }

    var selectedIDs by remember(items) {
        mutableStateOf<Set<String>>(items.filter { it.isHardRed }.mapTo(mutableSetOf()) { it.id })
    }
    var filter by remember { mutableStateOf(SafeDeleteCrossSeedFilter.ALL) }
    var displayedCount by remember(items) { mutableIntStateOf(DETAIL_PAGE_SIZE) }
    var candidatePeerMap by remember { mutableStateOf<Map<String, List<TorrentItem>>>(emptyMap()) }
    var deleteFiles by remember { mutableStateOf(false) }
    var deleteCrossSeed by remember { mutableStateOf(false) }
    var isDeleting by remember { mutableStateOf(false) }

    LaunchedEffect(items, appState.allTorrents) {
        val poolSnapshot = appState.allTorrents
        val peerMap = withContext(Dispatchers.Default) {
            CrossSeedIndex(poolSnapshot).buildCandidatePeerMap(candidateTorrents)
        }
        candidatePeerMap = peerMap
    }

    val visibleItems = remember(items, filter) {
        when (filter) {
            SafeDeleteCrossSeedFilter.ALL -> items
            SafeDeleteCrossSeedFilter.SAFE_ONLY -> items.filter { !it.hasCrossSeed }
            SafeDeleteCrossSeedFilter.CROSS_SEED_ONLY -> items.filter { it.hasCrossSeed }
        }
    }
    val visibleSlice = visibleItems.take(displayedCount)
    val selectedCount = candidateTorrents.count { it.id in selectedIDs }
    val selectedWorkingWarningCount = items.count { it.id in selectedIDs && !it.isHardRed }
    val metrics = remember(candidateTorrents, selectedIDs, candidatePeerMap, deleteCrossSeed, deleteFiles) {
        TorrentEngine.computeSafeDeletePreview(
            candidates = candidateTorrents,
            selectedIDs = selectedIDs,
            peerMap = candidatePeerMap,
            deleteCrossSeed = deleteCrossSeed,
            deleteFiles = deleteFiles
        )
    }

    Dialog(
        onDismissRequest = { if (!isDeleting) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        GlassContentCard(
            cornerRadius = 24.dp,
            isModalSheet = true,
            contentPadding = PaddingValues(0.dp),
            modifier = Modifier
                .padding(14.dp)
                .widthIn(max = 560.dp)
                .fillMaxWidth()
                .fillMaxHeight(0.88f)
                .testTag("diag_safe_delete_sheet")
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    TextButton(onClick = onDismiss, enabled = !isDeleting) {
                        Text("取消")
                    }
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = tokens.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center
                    )
                    if (isDeleting) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                    } else {
                        TextButton(
                            onClick = {
                                val targets = candidateTorrents.filter { it.id in selectedIDs }
                                coroutineScope.launch {
                                    isDeleting = true
                                    try {
                                        appState.deleteDiagnosticTorrentsSafely(
                                            torrents = targets,
                                            deleteFiles = deleteFiles,
                                            deleteCrossSeed = deleteCrossSeed
                                        )
                                        onDismiss()
                                    } finally {
                                        isDeleting = false
                                    }
                                }
                            },
                            enabled = selectedCount > 0,
                            modifier = Modifier.testTag("diag_safe_delete_confirm_button")
                        ) {
                            Text(
                                text = "确认清理 ($selectedCount)",
                                color = if (selectedCount > 0) tokens.red else tokens.textSecondary,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }

                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    item(key = "strategy") {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = "清理策略（联动辅种安全保护）",
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                                color = tokens.textPrimary
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("同时删除本地文件", style = MaterialTheme.typography.bodyMedium, color = tokens.textPrimary)
                                Switch(
                                    checked = deleteFiles,
                                    onCheckedChange = { deleteFiles = it },
                                    colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = tokens.red),
                                    modifier = Modifier.testTag("diag_safe_delete_files_switch")
                                )
                            }
                            if (metrics.crossSeedCount > 0) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = "同时删除关联辅种 (${metrics.crossSeedCount} 个)",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = tokens.textPrimary
                                    )
                                    Switch(
                                        checked = deleteCrossSeed,
                                        onCheckedChange = { deleteCrossSeed = it },
                                        colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = tokens.red)
                                    )
                                }
                            }
                        }
                    }

                    item(key = "impact_preview") {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(tokens.textSecondary.copy(alpha = 0.08f))
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "执行影响预览",
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                                color = tokens.textPrimary
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(
                                        imageVector = TorrDeckIcons.Delete,
                                        contentDescription = null,
                                        tint = if (metrics.withFilesCount == 0) tokens.textSecondary else tokens.red,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = "删除种子 + 本地文件",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (metrics.withFilesCount == 0) tokens.textSecondary else tokens.red
                                    )
                                }
                                Text(
                                    text = "${metrics.withFilesCount} 个 · ${Formatters.bytes(metrics.withFilesBytes)}",
                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold).withTabularDigits(),
                                    color = if (metrics.withFilesCount == 0) tokens.textSecondary else tokens.red
                                )
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Icon(
                                        imageVector = TorrDeckIcons.Shield,
                                        contentDescription = null,
                                        tint = if (metrics.torrentOnlyCount == 0) tokens.textSecondary else tokens.teal,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = "仅删种子（保留本地文件）",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (metrics.torrentOnlyCount == 0) tokens.textSecondary else tokens.teal
                                    )
                                }
                                Text(
                                    text = "${metrics.torrentOnlyCount} 个",
                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold).withTabularDigits(),
                                    color = if (metrics.torrentOnlyCount == 0) tokens.textSecondary else tokens.teal
                                )
                            }

                            if (selectedWorkingWarningCount > 0) {
                                Text(
                                    text = "风险提醒：已选任务中包含 $selectedWorkingWarningCount 个仍有可用 Tracker 在正常工作的种子，请确认是否真的删除。",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = tokens.orange
                                )
                            }
                            if (metrics.crossSeedCount > 0 && deleteFiles && !deleteCrossSeed) {
                                Text(
                                    text = "辅种保护生效：检测到 ${metrics.crossSeedCount} 个关联辅种，命中辅种的 ${metrics.torrentOnlyCount} 个任务将只移除种子记录，不删除硬盘上的共享文件。",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = tokens.teal
                                )
                            } else if (deleteFiles && deleteCrossSeed && metrics.crossSeedCount > 0) {
                                Text(
                                    text = "注意：已勾选同时删除关联辅种，所有选定任务及其 ${metrics.crossSeedCount} 个辅种与本地文件均将被移除。",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = tokens.red
                                )
                            }
                        }
                    }

                    item(key = "filter_controls") {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = "待清理任务 ($selectedCount / ${items.size})",
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                                color = tokens.textPrimary
                            )
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(CircleShape)
                                    .background(tokens.textSecondary.copy(alpha = 0.12f))
                                    .padding(3.dp),
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                for (f in SafeDeleteCrossSeedFilter.entries) {
                                    val selected = filter == f
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .clip(CircleShape)
                                            .background(if (selected) tokens.accent else Color.Transparent)
                                            .clickable {
                                                filter = f
                                                displayedCount = DETAIL_PAGE_SIZE
                                            }
                                            .padding(vertical = 6.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = f.label,
                                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                            color = if (selected) Color.White else tokens.textPrimary
                                        )
                                    }
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                TextButton(onClick = {
                                    selectedIDs = selectedIDs + visibleItems.map { it.id }
                                }) {
                                    Text("全选当前")
                                }
                                TextButton(onClick = {
                                    selectedIDs = selectedIDs - visibleItems.map { it.id }.toSet()
                                }) {
                                    Text("清空选择", color = tokens.red)
                                }
                            }
                        }
                    }

                    items(
                        items = visibleSlice,
                        key = { "safe_del_${it.id}" }
                    ) { item ->
                        val checked = item.id in selectedIDs
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable {
                                    selectedIDs = if (checked) selectedIDs - item.id else selectedIDs + item.id
                                }
                                .padding(vertical = 6.dp, horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = if (checked) TorrDeckIcons.CheckCircle else TorrDeckIcons.RadioButtonUnchecked,
                                contentDescription = null,
                                tint = if (checked) tokens.red else tokens.textSecondary,
                                modifier = Modifier.size(20.dp)
                            )
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Text(
                                    text = item.torrent.name,
                                    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                                    color = tokens.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(
                                        text = item.primaryTrackerDomain,
                                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                        color = tokens.textSecondary
                                    )
                                    Text(
                                        text = "· ${Formatters.bytes(item.torrent.size)}",
                                        style = MaterialTheme.typography.labelSmall.withTabularDigits(),
                                        color = tokens.textSecondary
                                    )
                                    if (item.hasCrossSeed) {
                                        Text(
                                            text = "含 ${item.crossSeedCount} 辅种",
                                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                            color = tokens.teal
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (displayedCount < visibleItems.size) {
                        item(key = "safe_del_load_more") {
                            TextButton(
                                onClick = {
                                    displayedCount = min(visibleItems.size, displayedCount + DETAIL_PAGE_SIZE)
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("已显示 ${visibleSlice.size} / ${visibleItems.size} 项 · 点击加载更多")
                            }
                        }
                    }
                }
            }
        }
    }
}

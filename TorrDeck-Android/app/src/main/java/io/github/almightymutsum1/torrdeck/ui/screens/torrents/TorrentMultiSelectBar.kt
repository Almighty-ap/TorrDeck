package io.github.almightymutsum1.torrdeck.ui.screens.torrents

import io.github.almightymutsum1.torrdeck.ui.theme.TorrDeckIcons
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.almightymutsum1.torrdeck.core.engine.TorrentEngine
import io.github.almightymutsum1.torrdeck.core.model.Formatters
import io.github.almightymutsum1.torrdeck.core.model.TorrentItem
import io.github.almightymutsum1.torrdeck.ui.screens.tools.HRDeleteWarningBanner
import io.github.almightymutsum1.torrdeck.ui.theme.GlassContentCard
import io.github.almightymutsum1.torrdeck.ui.theme.LiquidGlassCard
import io.github.almightymutsum1.torrdeck.ui.theme.LocalTorrDeckTheme
import io.github.almightymutsum1.torrdeck.ui.theme.withTabularDigits
import io.github.almightymutsum1.torrdeck.ui.viewmodel.AppState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class BatchTrackerMode(val label: String) {
    ADD("添加 Tracker"),
    REPLACE("替换 Tracker"),
    REMOVE("删除 Tracker")
}

@Composable
fun TorrentMultiSelectBar(
    appState: AppState,
    modifier: Modifier = Modifier
) {
    val tokens = LocalTorrDeckTheme.current
    val scope = rememberCoroutineScope()
    val selected = appState.selectedTorrents
    val filteredIDs = remember(appState.filteredTorrents) {
        appState.filteredTorrents.mapTo(mutableSetOf()) { it.id }
    }
    val allFilteredSelected = filteredIDs.isNotEmpty() && appState.selectedTorrentIDs.containsAll(filteredIDs)

    var showDeleteConfirm by remember { mutableStateOf(false) }
    var showTrackerSheet by remember { mutableStateOf(false) }
    var showCategorySheet by remember { mutableStateOf(false) }
    var showTagsSheet by remember { mutableStateOf(false) }
    var showLocationSheet by remember { mutableStateOf(false) }
    var showSpeedLimitSheet by remember { mutableStateOf(false) }

    var deleteFiles by remember { mutableStateOf(false) }
    var deleteCrossSeed by remember { mutableStateOf(false) }

    var trackerMode by remember { mutableStateOf(BatchTrackerMode.ADD) }
    var trackerPrimaryInput by remember { mutableStateOf("") }
    var trackerNewInput by remember { mutableStateOf("") }

    var batchCategoryInput by remember { mutableStateOf("") }
    var batchTagsInput by remember { mutableStateOf("") }
    var batchLocationInput by remember { mutableStateOf("") }
    var batchMoveFiles by remember { mutableStateOf(true) }
    var dlLimitKBText by remember { mutableStateOf("0") }
    var ulLimitKBText by remember { mutableStateOf("0") }

    LiquidGlassCard(
        cornerRadius = 26.dp,
        isFloatingOverlay = true,
        contentPadding = PaddingValues(12.dp),
        modifier = modifier
            .fillMaxWidth()
            .testTag("torrent_multi_select_bar")
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(tokens.accent.copy(alpha = 0.14f))
                        .border(0.75.dp, tokens.accent.copy(alpha = 0.35f), CircleShape)
                        .clickable(enabled = filteredIDs.isNotEmpty()) {
                            if (allFilteredSelected) {
                                appState.selectedTorrentIDs = appState.selectedTorrentIDs - filteredIDs
                            } else {
                                appState.selectedTorrentIDs = appState.selectedTorrentIDs + filteredIDs
                            }
                        }
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                        .alpha(if (filteredIDs.isEmpty()) 0.45f else 1f)
                        .testTag("multi_select_all_button"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Icon(
                        imageVector = if (allFilteredSelected) TorrDeckIcons.CheckCircle else TorrDeckIcons.CheckCircleOutline,
                        contentDescription = null,
                        tint = tokens.accent,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = if (allFilteredSelected) "取消全选" else "全选",
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = tokens.accent,
                        maxLines = 1
                    )
                }

                Column(
                    modifier = Modifier.weight(1f),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(1.dp)
                ) {
                    Text(
                        text = "已选 ${selected.size} 个",
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold).withTabularDigits(),
                        color = tokens.textPrimary,
                        maxLines = 1
                    )
                    Text(
                        text = Formatters.bytes(appState.selectedTorrentsTotalSize),
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp).withTabularDigits(),
                        color = tokens.textSecondary,
                        maxLines = 1
                    )
                }

                Row(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(tokens.red.copy(alpha = 0.14f))
                        .border(0.75.dp, tokens.red.copy(alpha = 0.35f), CircleShape)
                        .clickable { appState.exitMultiSelect() }
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                        .testTag("multi_select_exit_button"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Icon(
                        imageVector = TorrDeckIcons.Close,
                        contentDescription = null,
                        tint = tokens.red,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = "退出",
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = tokens.red,
                        maxLines = 1
                    )
                }
            }

            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                item(key = "act_start") {
                    BatchActionPill("开始", TorrDeckIcons.PlayArrow, enabled = selected.isNotEmpty()) {
                        scope.launch { appState.startTorrents(selected) }
                    }
                }
                item(key = "act_pause") {
                    BatchActionPill("暂停", TorrDeckIcons.Pause, enabled = selected.isNotEmpty()) {
                        scope.launch { appState.pauseTorrents(selected) }
                    }
                }
                item(key = "act_reannounce") {
                    BatchActionPill("汇报", TorrDeckIcons.CellTower, enabled = selected.isNotEmpty()) {
                        scope.launch { appState.reannounceTorrents(selected) }
                    }
                }
                item(key = "act_recheck") {
                    BatchActionPill("校验", TorrDeckIcons.CheckCircleOutline, enabled = selected.isNotEmpty()) {
                        scope.launch { appState.recheckTorrents(selected) }
                    }
                }
                item(key = "act_delete") {
                    BatchActionPill("删除", TorrDeckIcons.DeleteOutline, isDestructive = true, enabled = selected.isNotEmpty()) {
                        deleteFiles = appState.settings.deleteDefaultFiles
                        deleteCrossSeed = appState.settings.deleteDefaultCrossSeed
                        showDeleteConfirm = true
                    }
                }
                item(key = "act_tracker") {
                    BatchActionPill("Tracker", TorrDeckIcons.Link, enabled = selected.isNotEmpty()) {
                        showTrackerSheet = true
                    }
                }
                item(key = "act_category") {
                    BatchActionPill("分类", TorrDeckIcons.Folder, enabled = selected.isNotEmpty()) {
                        showCategorySheet = true
                    }
                }
                item(key = "act_tags") {
                    BatchActionPill("标签", TorrDeckIcons.Label, enabled = selected.isNotEmpty()) {
                        showTagsSheet = true
                    }
                }
                item(key = "act_location") {
                    BatchActionPill("路径", TorrDeckIcons.Storage, enabled = selected.isNotEmpty()) {
                        batchLocationInput = selected.firstOrNull()?.savePath.orEmpty()
                        showLocationSheet = true
                    }
                }
                item(key = "act_limit") {
                    BatchActionPill("限速", TorrDeckIcons.Speed, enabled = selected.isNotEmpty()) {
                        showSpeedLimitSheet = true
                    }
                }
            }
        }
    }

    if (showDeleteConfirm) {
        BatchDeleteConfirmSheetDialog(
            appState = appState,
            selected = selected,
            deleteFiles = deleteFiles,
            onDeleteFilesChange = { deleteFiles = it },
            deleteCrossSeed = deleteCrossSeed,
            onDeleteCrossSeedChange = { deleteCrossSeed = it },
            onCancel = { showDeleteConfirm = false },
            onConfirm = {
                showDeleteConfirm = false
                scope.launch {
                    appState.deleteTorrentsSafely(
                        torrents = selected,
                        deleteFiles = deleteFiles,
                        deleteCrossSeed = deleteCrossSeed
                    )
                }
            }
        )
    }

    if (showTrackerSheet) {
        BatchTrackerSheetDialog(
            selectedCount = selected.size,
            mode = trackerMode,
            onModeChange = { trackerMode = it },
            primaryInput = trackerPrimaryInput,
            onPrimaryInputChange = { trackerPrimaryInput = it },
            newInput = trackerNewInput,
            onNewInputChange = { trackerNewInput = it },
            onCancel = { showTrackerSheet = false },
            onConfirm = {
                showTrackerSheet = false
                scope.launch {
                    when (trackerMode) {
                        BatchTrackerMode.ADD -> appState.batchAddTracker(trackerPrimaryInput, selected)
                        BatchTrackerMode.REPLACE -> appState.batchReplaceTracker(trackerPrimaryInput, trackerNewInput, selected)
                        BatchTrackerMode.REMOVE -> appState.batchRemoveTracker(trackerPrimaryInput, selected)
                    }
                }
            }
        )
    }

    if (showCategorySheet) {
        BatchCategorySheetDialog(
            appState = appState,
            categoryInput = batchCategoryInput,
            onCategoryInputChange = { batchCategoryInput = it },
            onCancel = { showCategorySheet = false },
            onConfirm = {
                val valText = batchCategoryInput.trim()
                showCategorySheet = false
                scope.launch { appState.setCategory(selected, valText) }
            }
        )
    }

    if (showTagsSheet) {
        BatchTagsSheetDialog(
            appState = appState,
            tagsInput = batchTagsInput,
            onTagsInputChange = { batchTagsInput = it },
            onCancel = { showTagsSheet = false },
            onAddTags = {
                val tags = batchTagsInput.split(',').map { it.trim() }.filter { it.isNotEmpty() }
                showTagsSheet = false
                scope.launch { appState.addTags(selected, tags) }
            },
            onRemoveTags = {
                val tags = batchTagsInput.split(',').map { it.trim() }.filter { it.isNotEmpty() }
                showTagsSheet = false
                scope.launch { appState.removeTags(selected, tags) }
            }
        )
    }

    if (showLocationSheet) {
        val batchLocationServerId = remember(selected, appState.selectedServerID) {
            selected.map { it.serverID }.distinct().singleOrNull() ?: appState.selectedServerID
        }
        BatchLocationSheetDialog(
            appState = appState,
            serverId = batchLocationServerId,
            locationInput = batchLocationInput,
            onLocationInputChange = { batchLocationInput = it },
            moveFiles = batchMoveFiles,
            onMoveFilesChange = { batchMoveFiles = it },
            onCancel = { showLocationSheet = false },
            onConfirm = {
                val dest = batchLocationInput.trim()
                showLocationSheet = false
                scope.launch { appState.setLocation(selected, dest, batchMoveFiles) }
            }
        )
    }

    if (showSpeedLimitSheet) {
        BatchSpeedLimitSheetDialog(
            dlLimitKBText = dlLimitKBText,
            onDlChange = { dlLimitKBText = it },
            ulLimitKBText = ulLimitKBText,
            onUlChange = { ulLimitKBText = it },
            onCancel = { showSpeedLimitSheet = false },
            onConfirm = {
                val dl = (dlLimitKBText.trim().toLongOrNull() ?: 0L) * 1024L
                val ul = (ulLimitKBText.trim().toLongOrNull() ?: 0L) * 1024L
                showSpeedLimitSheet = false
                scope.launch {
                    appState.performAction(selected, "批量限速") { cli, items ->
                        cli.setDownloadLimit(items, dl)
                        cli.setUploadLimit(items, ul)
                    }
                }
            }
        )
    }
}

@Composable
private fun BatchActionPill(
    title: String,
    icon: ImageVector,
    isDestructive: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    val tokens = LocalTorrDeckTheme.current
    val fg = if (isDestructive) tokens.red else tokens.textPrimary
    val bg = if (isDestructive) tokens.red.copy(alpha = 0.12f) else tokens.textPrimary.copy(alpha = 0.08f)

    Row(
        modifier = Modifier
            .clip(CircleShape)
            .background(bg)
            .clickable(enabled = enabled, onClick = onClick)
            .alpha(if (enabled) 1f else 0.45f)
            .padding(horizontal = 10.dp, vertical = 6.dp)
            .testTag("batch_action_$title"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = fg,
            modifier = Modifier.size(14.dp)
        )
        Text(
            text = title,
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Medium),
            color = fg,
            maxLines = 1
        )
    }
}

@Composable
private fun BatchDeleteConfirmSheetDialog(
    appState: AppState,
    selected: List<TorrentItem>,
    deleteFiles: Boolean,
    onDeleteFilesChange: (Boolean) -> Unit,
    deleteCrossSeed: Boolean,
    onDeleteCrossSeedChange: (Boolean) -> Unit,
    onCancel: () -> Unit,
    onConfirm: () -> Unit
) {
    val tokens = LocalTorrDeckTheme.current
    var crossSeedCount by remember { mutableIntStateOf(0) }
    val totalSize = remember(selected) { selected.sumOf { it.size.coerceAtLeast(0L) } }
    val hrDeleteRisk = remember(selected, appState.hrRuleIndex) {
        appState.summarizeDeleteRisk(selected)
    }

    LaunchedEffect(selected, appState.allTorrents) {
        val poolSnapshot = appState.allTorrents
        crossSeedCount = withContext(Dispatchers.Default) {
            TorrentEngine.findCrossSeeds(selected, poolSnapshot).size
        }
    }

    BatchModalScaffold(
        title = "删除种子",
        confirmLabel = "确认删除",
        isDestructiveConfirm = true,
        onCancel = onCancel,
        onConfirm = onConfirm,
        testTag = "sheet_batch_delete"
    ) {
        Text(
            text = "确认删除 ${selected.size} 个种子（共 ${Formatters.bytes(totalSize)}）",
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold).withTabularDigits(),
            color = tokens.textSecondary
        )
        HRDeleteWarningBanner(summary = hrDeleteRisk)
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text("同时删除本地文件", color = tokens.textPrimary)
            Switch(
                checked = deleteFiles,
                onCheckedChange = onDeleteFilesChange,
                modifier = Modifier.testTag("batch_delete_files_switch")
            )
        }
        if (deleteFiles) {
            Text(
                text = "勾选后会永久删除硬盘上的文件，无法恢复。",
                style = MaterialTheme.typography.labelSmall,
                color = tokens.red
            )
        }
        if (crossSeedCount > 0) {
            HorizontalDivider(color = tokens.textPrimary.copy(alpha = 0.08f))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("同时删除辅种 ($crossSeedCount 个关联种子)", color = tokens.textPrimary)
                Switch(
                    checked = deleteCrossSeed,
                    onCheckedChange = onDeleteCrossSeedChange,
                    modifier = Modifier.testTag("batch_delete_cross_seed_switch")
                )
            }
            Text(
                text = "另有 $crossSeedCount 个辅种；如果只勾了删文件且开了辅种保护，有辅种时不会删掉共享文件。",
                style = MaterialTheme.typography.labelSmall,
                color = tokens.textSecondary
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BatchTrackerSheetDialog(
    selectedCount: Int,
    mode: BatchTrackerMode,
    onModeChange: (BatchTrackerMode) -> Unit,
    primaryInput: String,
    onPrimaryInputChange: (String) -> Unit,
    newInput: String,
    onNewInputChange: (String) -> Unit,
    onCancel: () -> Unit,
    onConfirm: () -> Unit
) {
    BatchModalScaffold(
        title = "批量管理 Tracker ($selectedCount)",
        confirmLabel = "确认执行",
        onCancel = onCancel,
        onConfirm = onConfirm,
        testTag = "sheet_batch_tracker"
    ) {
        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
            BatchTrackerMode.entries.forEachIndexed { index, entry ->
                SegmentedButton(
                    selected = mode == entry,
                    onClick = { onModeChange(entry) },
                    shape = SegmentedButtonDefaults.itemShape(index, BatchTrackerMode.entries.size)
                ) {
                    Text(entry.label, maxLines = 1, fontSize = 12.sp)
                }
            }
        }

        OutlinedTextField(
            value = primaryInput,
            onValueChange = onPrimaryInputChange,
            label = { Text(if (mode == BatchTrackerMode.ADD) "新 Tracker URL" else "原 Tracker URL") },
            placeholder = { Text("https://tracker.example.com/announce") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )

        if (mode == BatchTrackerMode.REPLACE) {
            OutlinedTextField(
                value = newInput,
                onValueChange = onNewInputChange,
                label = { Text("新 Tracker URL") },
                placeholder = { Text("https://new-tracker.example.com/announce") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
private fun BatchCategorySheetDialog(
    appState: AppState,
    categoryInput: String,
    onCategoryInputChange: (String) -> Unit,
    onCancel: () -> Unit,
    onConfirm: () -> Unit
) {
    val tokens = LocalTorrDeckTheme.current
    BatchModalScaffold(
        title = "批量更改分类",
        confirmLabel = "更改",
        onCancel = onCancel,
        onConfirm = onConfirm,
        testTag = "sheet_batch_category"
    ) {
        OutlinedTextField(
            value = categoryInput,
            onValueChange = onCategoryInputChange,
            label = { Text("目标分类 (留空则清除分类)") },
            placeholder = { Text("输入分类名称") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        appState.scopedCategories.forEach { cat ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .clickable { onCategoryInputChange(cat.name) }
                    .padding(vertical = 8.dp, horizontal = 8.dp)
            ) {
                Text(cat.name, color = tokens.accent, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
private fun BatchTagsSheetDialog(
    appState: AppState,
    tagsInput: String,
    onTagsInputChange: (String) -> Unit,
    onCancel: () -> Unit,
    onAddTags: () -> Unit,
    onRemoveTags: () -> Unit
) {
    val tokens = LocalTorrDeckTheme.current
    BatchModalScaffold(
        title = "批量管理标签",
        confirmLabel = null,
        onCancel = onCancel,
        onConfirm = {},
        testTag = "sheet_batch_tags"
    ) {
        OutlinedTextField(
            value = tagsInput,
            onValueChange = onTagsInputChange,
            label = { Text("标签名称 (多个标签用英文逗号 , 分隔)") },
            placeholder = { Text("例如 PT, 4K") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        if (appState.scopedTags.isNotEmpty()) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(appState.scopedTags.size) { idx ->
                    val tag = appState.scopedTags[idx]
                    Text(
                        text = tag,
                        style = MaterialTheme.typography.labelSmall,
                        color = tokens.accent,
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(tokens.accent.copy(alpha = 0.14f))
                            .clickable {
                                onTagsInputChange(if (tagsInput.isBlank()) tag else "$tagsInput, $tag")
                            }
                            .padding(horizontal = 10.dp, vertical = 5.dp)
                    )
                }
            }
        }
        Button(
            onClick = onAddTags,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("添加到已选种子")
        }
        OutlinedButton(
            onClick = onRemoveTags,
            colors = ButtonDefaults.outlinedButtonColors(contentColor = tokens.red),
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("从已选种子移除")
        }
    }
}

@Composable
private fun BatchLocationSheetDialog(
    appState: AppState,
    serverId: String?,
    locationInput: String,
    onLocationInputChange: (String) -> Unit,
    moveFiles: Boolean,
    onMoveFilesChange: (Boolean) -> Unit,
    onCancel: () -> Unit,
    onConfirm: () -> Unit
) {
    val tokens = LocalTorrDeckTheme.current
    val pathSuggestions = remember(
        serverId,
        appState.torrentsByServer,
        appState.categoriesByServer,
        appState.settings.addTorrentPresets
    ) {
        appState.pathSuggestions(serverId)
    }
    BatchModalScaffold(
        title = "批量更改路径",
        confirmLabel = "确定",
        onCancel = onCancel,
        onConfirm = onConfirm,
        testTag = "sheet_batch_location"
    ) {
        OutlinedTextField(
            value = locationInput,
            onValueChange = onLocationInputChange,
            label = { Text("新保存路径") },
            placeholder = { Text("/downloads/...") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        if (pathSuggestions.isNotEmpty()) {
            SmartPathPickerChips(
                suggestions = pathSuggestions,
                currentPath = locationInput,
                onSelectPath = onLocationInputChange
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text("移动现有文件", color = tokens.textPrimary)
            Switch(checked = moveFiles, onCheckedChange = onMoveFilesChange)
        }
        if (appState.scopedSavePaths.isNotEmpty()) {
            Text(
                text = "已有路径快捷填入",
                style = MaterialTheme.typography.labelSmall,
                color = tokens.textSecondary
            )
            appState.scopedSavePaths.forEach { path ->
                Text(
                    text = path,
                    style = MaterialTheme.typography.bodySmall,
                    color = tokens.accent,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { onLocationInputChange(path) }
                        .padding(vertical = 6.dp, horizontal = 6.dp)
                )
            }
        }
    }
}

@Composable
private fun BatchSpeedLimitSheetDialog(
    dlLimitKBText: String,
    onDlChange: (String) -> Unit,
    ulLimitKBText: String,
    onUlChange: (String) -> Unit,
    onCancel: () -> Unit,
    onConfirm: () -> Unit
) {
    val tokens = LocalTorrDeckTheme.current
    BatchModalScaffold(
        title = "批量种子限速",
        confirmLabel = "保存",
        onCancel = onCancel,
        onConfirm = onConfirm,
        testTag = "sheet_batch_speed_limit"
    ) {
        Text(
            text = "单种限速 (KB/s，0 表示不限制)",
            style = MaterialTheme.typography.labelMedium,
            color = tokens.textSecondary
        )
        OutlinedTextField(
            value = dlLimitKBText,
            onValueChange = onDlChange,
            label = { Text("下载限速 (KB/s)") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = ulLimitKBText,
            onValueChange = onUlChange,
            label = { Text("上传限速 (KB/s)") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
private fun BatchModalScaffold(
    title: String,
    confirmLabel: String?,
    isDestructiveConfirm: Boolean = false,
    onCancel: () -> Unit,
    onConfirm: () -> Unit,
    testTag: String,
    content: @Composable () -> Unit
) {
    val tokens = LocalTorrDeckTheme.current
    Dialog(
        onDismissRequest = onCancel,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        GlassContentCard(
            cornerRadius = 24.dp,
            isModalSheet = true,
            contentPadding = PaddingValues(0.dp),
            modifier = Modifier
                .padding(16.dp)
                .widthIn(max = 520.dp)
                .heightIn(max = 640.dp)
                .fillMaxWidth()
                .testTag(testTag)
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(onClick = onCancel) {
                        Text(if (confirmLabel == null) "关闭" else "取消")
                    }
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = tokens.textPrimary,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.weight(1f)
                    )
                    if (confirmLabel != null) {
                        TextButton(
                            onClick = onConfirm,
                            colors = ButtonDefaults.textButtonColors(
                                contentColor = if (isDestructiveConfirm) tokens.red else tokens.accent
                            ),
                            modifier = Modifier.testTag("${testTag}_confirm")
                        ) {
                            Text(confirmLabel, fontWeight = FontWeight.SemiBold)
                        }
                    } else {
                        Spacer(modifier = Modifier.width(56.dp))
                    }
                }
                HorizontalDivider(color = tokens.textPrimary.copy(alpha = 0.08f))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    content()
                }
            }
        }
    }
}

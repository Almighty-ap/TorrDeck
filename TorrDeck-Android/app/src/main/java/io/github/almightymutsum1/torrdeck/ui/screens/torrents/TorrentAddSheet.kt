package io.github.almightymutsum1.torrdeck.ui.screens.torrents

import io.github.almightymutsum1.torrdeck.ui.theme.TorrDeckIcons
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.almightymutsum1.torrdeck.core.engine.AppLogger
import io.github.almightymutsum1.torrdeck.core.model.AddTorrentPreset
import io.github.almightymutsum1.torrdeck.core.model.newUuidString
import io.github.almightymutsum1.torrdeck.core.network.AddTorrentRequest
import io.github.almightymutsum1.torrdeck.core.network.TorrentFileUpload
import io.github.almightymutsum1.torrdeck.ui.theme.LocalGlassCapabilities
import io.github.almightymutsum1.torrdeck.ui.theme.LocalTorrDeckTheme
import io.github.almightymutsum1.torrdeck.ui.viewmodel.AppState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
fun TorrentAddSheet(
    appState: AppState,
    onDismiss: () -> Unit
) {
    val tokens = LocalTorrDeckTheme.current
    val capabilities = LocalGlassCapabilities.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var targetServerId by remember {
        mutableStateOf(appState.activeServer?.id ?: appState.servers.firstOrNull()?.id)
    }
    var urlsText by remember { mutableStateOf("") }
    var torrentFiles by remember { mutableStateOf<List<TorrentFileUpload>>(emptyList()) }
    var savePath by remember { mutableStateOf("") }
    var category by remember { mutableStateOf("") }
    var tagsText by remember { mutableStateOf("") }
    var autoTMM by remember { mutableStateOf(false) }
    var startPaused by remember { mutableStateOf(false) }
    var skipHashCheck by remember { mutableStateOf(false) }
    var sequentialDownload by remember { mutableStateOf(false) }
    var firstLastPiecePrio by remember { mutableStateOf(false) }
    var dlLimitKBText by remember { mutableStateOf("") }
    var upLimitKBText by remember { mutableStateOf("") }

    var showServerMenu by remember { mutableStateOf(false) }
    var showSavePathPicker by remember { mutableStateOf(false) }
    var selectedPresetId by remember { mutableStateOf<String?>(null) }
    var showSavePresetDialog by remember { mutableStateOf(false) }
    var showManagePresetsSheet by remember { mutableStateOf(false) }
    var isSubmitting by remember { mutableStateOf(false) }

    val visiblePresets = remember(appState.settings.addTorrentPresets, targetServerId) {
        appState.settings.addTorrentPresets.filter { preset ->
            preset.serverId.isNullOrBlank() || preset.serverId == targetServerId
        }
    }
    val pathSuggestions = remember(
        targetServerId,
        appState.torrentsByServer,
        appState.categoriesByServer,
        appState.settings.addTorrentPresets
    ) {
        appState.pathSuggestions(targetServerId)
    }

    fun applyAddPreset(preset: AddTorrentPreset) {
        selectedPresetId = preset.id
        savePath = preset.savePath
        category = preset.category
        tagsText = preset.tags.joinToString(", ")
        startPaused = preset.paused
        skipHashCheck = preset.skipHashCheck
        preset.autoTmm?.let { autoTMM = it } ?: run {
            if (preset.savePath.isNotBlank()) autoTMM = false
        }
        sequentialDownload = preset.sequentialDownload
        firstLastPiecePrio = preset.firstLastPiecePrio
        dlLimitKBText = if (preset.downloadLimitBytes > 0L) {
            (preset.downloadLimitBytes / 1024L).toString()
        } else {
            ""
        }
        upLimitKBText = if (preset.uploadLimitBytes > 0L) {
            (preset.uploadLimitBytes / 1024L).toString()
        } else {
            ""
        }
    }

    LaunchedEffect(Unit) {
        targetServerId = appState.activeServer?.id ?: appState.servers.firstOrNull()?.id
        if (appState.pendingMagnetOrURLText.isNotEmpty()) {
            urlsText = appState.pendingMagnetOrURLText
            appState.pendingMagnetOrURLText = ""
        }
        if (appState.pendingTorrentFiles.isNotEmpty()) {
            torrentFiles = appState.pendingTorrentFiles
            appState.pendingTorrentFiles = emptyList()
        }
    }

    val filePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris: List<Uri> ->
        if (uris.isNotEmpty()) {
            val loaded = uris.mapNotNull { uri -> readTorrentFromUri(context, uri) }
            if (loaded.isNotEmpty()) {
                torrentFiles = torrentFiles + loaded
            }
        }
    }

    fun submit() {
        if (urlsText.trim().isEmpty() && torrentFiles.isEmpty()) {
            appState.showToast("未添加种子链接或种子文件", isError = true)
            return
        }
        val sid = targetServerId ?: appState.servers.firstOrNull()?.id
        val cli = sid?.let { appState.client(it) }
        if (sid == null || cli == null) {
            appState.showToast("请先选择服务器以添加种子", isError = true)
            return
        }

        scope.launch {
            isSubmitting = true
            try {
                val tags = tagsText.split(',').map { it.trim() }.filter { it.isNotEmpty() }
                val request = AddTorrentRequest(
                    urlsText = urlsText,
                    torrentFiles = torrentFiles,
                    savePath = savePath.trim(),
                    category = category.trim(),
                    tags = tags,
                    startPaused = startPaused,
                    skipHashCheck = skipHashCheck,
                    autoTMM = autoTMM,
                    sequentialDownload = sequentialDownload,
                    firstLastPiecePrio = firstLastPiecePrio,
                    dlLimitBytesPerSec = (dlLimitKBText.trim().toLongOrNull() ?: 0L) * 1024L,
                    upLimitBytesPerSec = (upLimitKBText.trim().toLongOrNull() ?: 0L) * 1024L
                )
                cli.addTorrents(request)
                appState.servers.firstOrNull { it.id == sid }?.let { srv ->
                    AppLogger.shared.info("AddTorrent", "向 ${srv.name} 提交添加种子请求 (文件 ${torrentFiles.size} 个)")
                    appState.refreshServer(srv, reset = false)
                }
                appState.showToast("添加种子成功")
                onDismiss()
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                val msg = e.message ?: "未知错误"
                AppLogger.shared.error("AddTorrent", msg)
                appState.showToast("添加种子失败: $msg", isError = true)
            } finally {
                isSubmitting = false
            }
        }
    }

    val sheetSurfaceFill = when {
        capabilities.reduceTransparency -> tokens.secondaryGroupedBackground
        tokens.isDark -> Color(0xFF1C1C1E).copy(alpha = 0.95f)
        else -> Color(0xFFFAFAFC).copy(alpha = 0.96f)
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 720.dp)
            .background(sheetSurfaceFill)
            .testTag("sheet_add_torrent")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("add_torrent_cancel_button")
            ) {
                Text("取消")
            }
            Text(
                text = "添加种子",
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = tokens.textPrimary,
                textAlign = TextAlign.Center,
                modifier = Modifier.weight(1f)
            )
            TextButton(
                enabled = !isSubmitting && appState.servers.isNotEmpty(),
                onClick = { submit() },
                modifier = Modifier.testTag("add_torrent_submit_button")
            ) {
                Text("添加", fontWeight = FontWeight.SemiBold)
            }
        }

        HorizontalDivider(color = tokens.textPrimary.copy(alpha = 0.08f))

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            if (appState.servers.isNotEmpty()) {
                AddSectionBlock(title = "目标服务器") {
                    val selectedSrv = appState.servers.firstOrNull { it.id == targetServerId }
                        ?: appState.servers.first()
                    Box(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { showServerMenu = true }
                                .padding(vertical = 8.dp, horizontal = 4.dp)
                                .testTag("add_torrent_server_picker"),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "服务器",
                                style = MaterialTheme.typography.bodyMedium,
                                color = tokens.textPrimary,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = "${selectedSrv.name} (${selectedSrv.type.displayName})",
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                                color = tokens.accent
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Icon(
                                imageVector = TorrDeckIcons.UnfoldMore,
                                contentDescription = null,
                                tint = tokens.accent,
                                modifier = Modifier.size(16.dp)
                            )
                        }

                        DropdownMenu(
                            expanded = showServerMenu,
                            onDismissRequest = { showServerMenu = false }
                        ) {
                            appState.servers.forEach { srv ->
                                DropdownMenuItem(
                                    text = { Text("${srv.name} (${srv.type.displayName})") },
                                    onClick = {
                                        targetServerId = srv.id
                                        showServerMenu = false
                                    }
                                )
                            }
                        }
                    }
                }
            }

            AddPresetSelectorRow(
                presets = visiblePresets,
                selectedPresetId = selectedPresetId,
                onSelectPreset = { preset -> applyAddPreset(preset) },
                onRequestSaveCurrent = { showSavePresetDialog = true },
                onManagePresets = { showManagePresetsSheet = true }
            )

            AddSectionBlock(title = "种子链接 / 文件") {
                OutlinedTextField(
                    value = urlsText,
                    onValueChange = { urlsText = it },
                    placeholder = { Text("输入磁力链接或 HTTP(S) 链接，添加多个时请换行") },
                    minLines = 3,
                    maxLines = 6,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("add_torrent_urls_input")
                )

                OutlinedButton(
                    onClick = {
                        filePickerLauncher.launch(arrayOf("application/x-bittorrent", "*/*"))
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("add_torrent_pick_file_button")
                ) {
                    Icon(
                        imageVector = TorrDeckIcons.NoteAdd,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("选取 .torrent 种子文件")
                }

                torrentFiles.forEachIndexed { idx, file ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(tokens.accent.copy(alpha = 0.08f))
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = TorrDeckIcons.Description,
                            contentDescription = null,
                            tint = tokens.accent,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = file.filename,
                            style = MaterialTheme.typography.bodySmall,
                            color = tokens.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(
                            onClick = {
                                torrentFiles = torrentFiles.filterIndexed { i, _ -> i != idx }
                            },
                            modifier = Modifier.size(24.dp)
                        ) {
                            Icon(
                                imageVector = TorrDeckIcons.Cancel,
                                contentDescription = "移除文件",
                                tint = tokens.red,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }

            AddSectionBlock(title = "保存路径与分类") {
                AddToggleRow(
                    title = "自动种子管理 (AutoTMM)",
                    checked = autoTMM,
                    onCheckedChange = { autoTMM = it },
                    testTag = "add_torrent_autotmm_switch"
                )

                OutlinedTextField(
                    value = savePath,
                    onValueChange = { newValue ->
                        savePath = newValue
                        if (newValue.isNotEmpty() && autoTMM) {
                            autoTMM = false
                        }
                    },
                    label = { Text("保存路径 (留空使用默认路径)") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("add_torrent_save_path_input")
                )

                if (pathSuggestions.isNotEmpty()) {
                    SmartPathPickerChips(
                        suggestions = pathSuggestions,
                        currentPath = savePath,
                        onSelectPath = { path ->
                            autoTMM = false
                            savePath = path
                        }
                    )
                }

                if (appState.scopedSavePaths.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { showSavePathPicker = !showSavePathPicker }
                            .padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "从已有路径快速填入",
                            style = MaterialTheme.typography.labelMedium,
                            color = tokens.accent
                        )
                        Icon(
                            imageVector = if (showSavePathPicker) TorrDeckIcons.KeyboardArrowUp else TorrDeckIcons.KeyboardArrowDown,
                            contentDescription = null,
                            tint = tokens.accent,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    AnimatedVisibility(visible = showSavePathPicker) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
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
                                        .clickable {
                                            autoTMM = false
                                            savePath = path
                                        }
                                        .padding(vertical = 5.dp, horizontal = 6.dp)
                                )
                            }
                        }
                    }
                }

                OutlinedTextField(
                    value = category,
                    onValueChange = { category = it },
                    label = { Text("分类 (仅 qBittorrent)") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("add_torrent_category_input")
                )

                if (appState.scopedCategories.isNotEmpty()) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(appState.scopedCategories.size) { idx ->
                            val cat = appState.scopedCategories[idx]
                            Text(
                                text = cat.name,
                                style = MaterialTheme.typography.labelSmall,
                                color = tokens.accent,
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(tokens.accent.copy(alpha = 0.14f))
                                    .clickable {
                                        category = cat.name
                                        if (autoTMM && cat.savePath.isNotEmpty()) {
                                            savePath = cat.savePath
                                        }
                                    }
                                    .padding(horizontal = 10.dp, vertical = 5.dp)
                            )
                        }
                    }
                }

                OutlinedTextField(
                    value = tagsText,
                    onValueChange = { tagsText = it },
                    label = { Text("标签 (多个使用英文逗号 , 分隔)") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("add_torrent_tags_input")
                )
            }

            AddSectionBlock(title = "下载选项与限速 (KB/s)") {
                AddToggleRow(
                    title = "添加后暂停",
                    checked = startPaused,
                    onCheckedChange = { startPaused = it },
                    testTag = "add_torrent_paused_switch"
                )
                HorizontalDivider(color = tokens.textPrimary.copy(alpha = 0.06f))
                AddToggleRow(
                    title = "跳过哈希校验",
                    checked = skipHashCheck,
                    onCheckedChange = { skipHashCheck = it },
                    testTag = "add_torrent_skip_hash_switch"
                )
                HorizontalDivider(color = tokens.textPrimary.copy(alpha = 0.06f))
                AddToggleRow(
                    title = "按顺序下载",
                    checked = sequentialDownload,
                    onCheckedChange = { sequentialDownload = it },
                    testTag = "add_torrent_sequential_switch"
                )
                HorizontalDivider(color = tokens.textPrimary.copy(alpha = 0.06f))
                AddToggleRow(
                    title = "先下载首尾文件块",
                    checked = firstLastPiecePrio,
                    onCheckedChange = { firstLastPiecePrio = it },
                    testTag = "add_torrent_first_last_switch"
                )
                HorizontalDivider(color = tokens.textPrimary.copy(alpha = 0.06f))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedTextField(
                        value = dlLimitKBText,
                        onValueChange = { dlLimitKBText = it },
                        label = { Text("下载限速 (KB/s)") },
                        placeholder = { Text("0 表示不限制") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = upLimitKBText,
                        onValueChange = { upLimitKBText = it },
                        label = { Text("上传限速 (KB/s)") },
                        placeholder = { Text("0 表示不限制") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }

    if (showSavePresetDialog) {
        val currentServerName = appState.servers.firstOrNull { it.id == targetServerId }?.name
        val defaultPresetName = category.trim().ifBlank {
            savePath.trim().substringAfterLast('/').substringAfterLast('\\')
        }
        SaveAddPresetDialog(
            defaultName = defaultPresetName,
            currentServerName = currentServerName,
            onDismiss = { showSavePresetDialog = false },
            onConfirm = { name, bindCurrentServer ->
                showSavePresetDialog = false
                val tags = tagsText.split(',').map { it.trim() }.filter { it.isNotEmpty() }
                val dlBytes = (dlLimitKBText.trim().toLongOrNull() ?: 0L).coerceAtLeast(0L) * 1024L
                val upBytes = (upLimitKBText.trim().toLongOrNull() ?: 0L).coerceAtLeast(0L) * 1024L
                val newPreset = AddTorrentPreset(
                    id = newUuidString(),
                    name = name,
                    savePath = savePath.trim(),
                    category = category.trim(),
                    tags = tags,
                    paused = startPaused,
                    skipHashCheck = skipHashCheck,
                    autoTmm = autoTMM,
                    sequentialDownload = sequentialDownload,
                    firstLastPiecePrio = firstLastPiecePrio,
                    downloadLimitBytes = dlBytes,
                    uploadLimitBytes = upBytes,
                    serverId = if (bindCurrentServer) targetServerId else null
                )
                appState.saveAddTorrentPreset(newPreset)
                selectedPresetId = newPreset.id
            }
        )
    }

    if (showManagePresetsSheet) {
        val serverNameById = remember(appState.servers) {
            appState.servers.associate { it.id to it.name }
        }
        ManageAddPresetsSheet(
            presets = appState.settings.addTorrentPresets,
            onDelete = { preset ->
                if (selectedPresetId == preset.id) {
                    selectedPresetId = null
                }
                appState.deleteAddTorrentPreset(preset.id)
            },
            onSelect = { preset -> applyAddPreset(preset) },
            serverNameById = serverNameById,
            onDismiss = { showManagePresetsSheet = false }
        )
    }
}

@Composable
private fun AddSectionBlock(
    title: String,
    content: @Composable () -> Unit
) {
    val tokens = LocalTorrDeckTheme.current
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
            color = tokens.textSecondary,
            modifier = Modifier.padding(horizontal = 4.dp)
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(tokens.textPrimary.copy(alpha = 0.045f))
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            content()
        }
    }
}

@Composable
private fun AddToggleRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String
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
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(testTag)
        )
    }
}

private fun readTorrentFromUri(context: Context, uri: Uri): TorrentFileUpload? {
    val bytes = try {
        context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
    } catch (_: Exception) {
        null
    } ?: return null
    if (bytes.isEmpty()) return null

    var name = "upload.torrent"
    try {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) {
                    val col = cursor.getString(idx)
                    if (!col.isNullOrBlank()) name = col
                }
            }
        }
    } catch (_: Exception) {
    }
    return TorrentFileUpload(filename = name, data = bytes)
}

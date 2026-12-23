package io.github.almightymutsum1.torrdeck.ui.screens.torrents

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.almightymutsum1.torrdeck.core.engine.PathSuggestionEngine
import io.github.almightymutsum1.torrdeck.core.model.AddTorrentPreset
import io.github.almightymutsum1.torrdeck.core.model.Formatters
import io.github.almightymutsum1.torrdeck.ui.theme.LocalGlassCapabilities
import io.github.almightymutsum1.torrdeck.ui.theme.LocalTorrDeckTheme
import io.github.almightymutsum1.torrdeck.ui.theme.TorrDeckIcons
import io.github.almightymutsum1.torrdeck.ui.theme.withTabularDigits

/**
 * Compact horizontal preset selector bar for [TorrentAddSheet] so one tap fills
 * savePath, category, tags, paused/autoTmm/sequential flags, and speed limits.
 */
@Composable
fun AddPresetSelectorRow(
    presets: List<AddTorrentPreset>,
    selectedPresetId: String?,
    onSelectPreset: (AddTorrentPreset) -> Unit,
    onRequestSaveCurrent: () -> Unit,
    onManagePresets: () -> Unit,
    modifier: Modifier = Modifier
) {
    val tokens = LocalTorrDeckTheme.current

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("add_preset_selector_section"),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "快速添加预设",
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                color = tokens.textSecondary
            )
            if (presets.isNotEmpty()) {
                Text(
                    text = "管理",
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                    color = tokens.accent,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable(onClick = onManagePresets)
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                        .testTag("add_preset_manage_button")
                )
            }
        }

        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(vertical = 2.dp),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("add_preset_selector_row")
        ) {
            items(
                items = presets,
                key = { it.id }
            ) { preset ->
                val isSelected = selectedPresetId == preset.id
                val fillColor = if (isSelected) tokens.accent else tokens.textPrimary.copy(alpha = 0.06f)
                val borderColor = if (isSelected) tokens.accent else tokens.textPrimary.copy(alpha = 0.10f)
                val contentColor = if (isSelected) Color.White else tokens.textPrimary

                Row(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(fillColor)
                        .border(width = 0.75.dp, color = borderColor, shape = CircleShape)
                        .clickable { onSelectPreset(preset) }
                        .padding(horizontal = 12.dp, vertical = 7.dp)
                        .testTag("add_preset_chip_${preset.id}"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    Icon(
                        imageVector = if (isSelected) TorrDeckIcons.Check else TorrDeckIcons.AutoAwesome,
                        contentDescription = null,
                        tint = if (isSelected) Color.White else tokens.accent,
                        modifier = Modifier.size(14.dp)
                    )
                    Text(
                        text = preset.name,
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontSize = 12.sp,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium
                        ),
                        color = contentColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = 160.dp)
                    )
                }
            }

            item(key = "add_preset_save_current") {
                Row(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(tokens.accent.copy(alpha = 0.12f))
                        .border(width = 0.75.dp, color = tokens.accent.copy(alpha = 0.35f), shape = CircleShape)
                        .clickable(onClick = onRequestSaveCurrent)
                        .padding(horizontal = 12.dp, vertical = 7.dp)
                        .testTag("add_preset_save_current_chip"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = TorrDeckIcons.Add,
                        contentDescription = null,
                        tint = tokens.accent,
                        modifier = Modifier.size(14.dp)
                    )
                    Text(
                        text = "存为预设",
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        ),
                        color = tokens.accent,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

/**
 * Dialog to name and save current [TorrentAddSheet] form options as an [AddTorrentPreset].
 */
@Composable
fun SaveAddPresetDialog(
    defaultName: String,
    onDismiss: () -> Unit,
    onConfirm: (name: String, bindCurrentServer: Boolean) -> Unit,
    currentServerName: String? = null
) {
    val tokens = LocalTorrDeckTheme.current
    var name by remember(defaultName) { mutableStateOf(defaultName) }
    var bindCurrentServer by remember { mutableStateOf(false) }
    val trimmed = name.trim()

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("dialog_save_add_preset"),
        title = {
            Text(
                text = "保存添加预设",
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("预设名称") },
                    placeholder = { Text("例如：4K 电影保种") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("save_add_preset_name_input")
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = "仅当前服务器生效",
                            style = MaterialTheme.typography.bodyMedium,
                            color = tokens.textPrimary
                        )
                        Text(
                            text = if (!currentServerName.isNullOrBlank()) {
                                "绑定至 $currentServerName，其他服务器不展示"
                            } else {
                                "关闭时所有服务器均可一键套用"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = tokens.textSecondary
                        )
                    }
                    Switch(
                        checked = bindCurrentServer,
                        onCheckedChange = { bindCurrentServer = it },
                        modifier = Modifier.testTag("save_add_preset_bind_server_switch")
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = trimmed.isNotEmpty(),
                onClick = { onConfirm(trimmed, bindCurrentServer) },
                modifier = Modifier.testTag("save_add_preset_confirm")
            ) {
                Text("保存", fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("save_add_preset_cancel")
            ) {
                Text("取消")
            }
        }
    )
}

/**
 * Modal bottom sheet for reviewing and deleting saved [AddTorrentPreset] items.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ManageAddPresetsSheet(
    presets: List<AddTorrentPreset>,
    onDelete: (AddTorrentPreset) -> Unit,
    onDismiss: () -> Unit,
    onSelect: ((AddTorrentPreset) -> Unit)? = null,
    serverNameById: Map<String, String> = emptyMap()
) {
    val tokens = LocalTorrDeckTheme.current
    val capabilities = LocalGlassCapabilities.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val sheetContainerColor = when {
        capabilities.reduceTransparency -> tokens.secondaryGroupedBackground
        tokens.isDark -> Color(0xFF1C1C1E)
        else -> Color(0xFFFAFAFC)
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = sheetContainerColor
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp)
                .padding(bottom = 16.dp)
                .testTag("sheet_manage_add_presets"),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = TorrDeckIcons.AutoAwesome,
                        contentDescription = null,
                        tint = tokens.accent,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = "管理添加预设",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = tokens.textPrimary
                    )
                }
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("manage_add_presets_done")
                ) {
                    Text("完成", fontWeight = FontWeight.SemiBold)
                }
            }

            if (presets.isEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(tokens.textPrimary.copy(alpha = 0.045f))
                        .padding(vertical = 28.dp, horizontal = 16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = TorrDeckIcons.Folder,
                        contentDescription = null,
                        tint = tokens.textSecondary,
                        modifier = Modifier.size(28.dp)
                    )
                    Text(
                        text = "暂无添加预设",
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = tokens.textPrimary
                    )
                    Text(
                        text = "在添加种子页配置好路径、分类与限速后点击「+ 存为预设」",
                        style = MaterialTheme.typography.labelSmall,
                        color = tokens.textSecondary
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 420.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(
                        items = presets,
                        key = { it.id }
                    ) { preset ->
                        val summaryTags = remember(preset, serverNameById) {
                            buildAddPresetSummaryTags(preset, serverNameById)
                        }
                        val cardModifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(tokens.textPrimary.copy(alpha = 0.05f))
                            .then(
                                if (onSelect != null) {
                                    Modifier.clickable {
                                        onSelect(preset)
                                        onDismiss()
                                    }
                                } else {
                                    Modifier
                                }
                            )
                            .padding(horizontal = 14.dp, vertical = 12.dp)
                            .testTag("manage_add_preset_item_${preset.id}")

                        Column(
                            modifier = cardModifier,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = TorrDeckIcons.AutoAwesome,
                                    contentDescription = null,
                                    tint = tokens.accent,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = preset.name,
                                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                    color = tokens.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                IconButton(
                                    onClick = { onDelete(preset) },
                                    modifier = Modifier
                                        .size(34.dp)
                                        .testTag("manage_add_preset_delete_${preset.id}")
                                ) {
                                    Icon(
                                        imageVector = TorrDeckIcons.DeleteOutline,
                                        contentDescription = "删除预设",
                                        tint = tokens.red,
                                        modifier = Modifier.size(19.dp)
                                    )
                                }
                            }

                            if (preset.savePath.isNotBlank()) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp)
                                ) {
                                    Icon(
                                        imageVector = TorrDeckIcons.FolderOpen,
                                        contentDescription = null,
                                        tint = tokens.textSecondary,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Text(
                                        text = preset.savePath,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = tokens.textSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }

                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                summaryTags.forEach { tag ->
                                    Box(
                                        modifier = Modifier
                                            .clip(CircleShape)
                                            .background(tokens.accent.copy(alpha = 0.12f))
                                            .padding(horizontal = 8.dp, vertical = 3.dp)
                                    ) {
                                        Text(
                                            text = tag,
                                            style = MaterialTheme.typography.labelSmall.withTabularDigits().copy(fontSize = 11.sp),
                                            color = tokens.accent,
                                            maxLines = 1,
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
    }
}

/**
 * Compact horizontal [LazyRow] of smart path suggestions showing a short tail label,
 * torrent count badge, and source tag (e.g. 分类 / 预设 / 常用).
 * Reusable in both [TorrentAddSheet] and the Batch Set Location dialog.
 */
@Composable
fun SmartPathPickerChips(
    suggestions: List<PathSuggestionEngine.PathSuggestion>,
    currentPath: String,
    onSelectPath: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    if (suggestions.isEmpty()) return
    val tokens = LocalTorrDeckTheme.current
    val normalizedCurrent = remember(currentPath) {
        if (currentPath.isBlank()) "" else PathSuggestionEngine.normalizePath(currentPath)
    }

    LazyRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(vertical = 2.dp),
        modifier = modifier
            .fillMaxWidth()
            .testTag("smart_path_picker_chips")
    ) {
        itemsIndexed(
            items = suggestions,
            key = { _, item -> item.path }
        ) { index, suggestion ->
            val normalizedItem = PathSuggestionEngine.normalizePath(suggestion.path)
            val isSelected = normalizedCurrent.isNotEmpty() && normalizedCurrent == normalizedItem
            val shortLabel = remember(suggestion.path) { formatShortPathLabel(suggestion.path) }

            val fillColor = if (isSelected) {
                tokens.accent.copy(alpha = 0.18f)
            } else {
                tokens.textPrimary.copy(alpha = 0.06f)
            }
            val borderColor = if (isSelected) {
                tokens.accent.copy(alpha = 0.75f)
            } else {
                tokens.textPrimary.copy(alpha = 0.10f)
            }
            val primaryColor = if (isSelected) tokens.accent else tokens.textPrimary

            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .background(fillColor)
                    .border(width = 0.75.dp, color = borderColor, shape = RoundedCornerShape(12.dp))
                    .clickable { onSelectPath(suggestion.path) }
                    .padding(horizontal = 10.dp, vertical = 6.dp)
                    .testTag("smart_path_chip_$index"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Icon(
                    imageVector = if (isSelected) TorrDeckIcons.FolderOpen else TorrDeckIcons.Folder,
                    contentDescription = null,
                    tint = if (isSelected) tokens.accent else tokens.textSecondary,
                    modifier = Modifier.size(14.dp)
                )
                Text(
                    text = shortLabel,
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontSize = 12.sp,
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium
                    ),
                    color = primaryColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 180.dp)
                )
                if (suggestion.torrentCount > 0) {
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(
                                if (isSelected) tokens.accent.copy(alpha = 0.22f)
                                else tokens.textPrimary.copy(alpha = 0.08f)
                            )
                            .padding(horizontal = 5.dp, vertical = 1.dp)
                    ) {
                        Text(
                            text = "${suggestion.torrentCount}",
                            style = MaterialTheme.typography.labelSmall.withTabularDigits().copy(
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold
                            ),
                            color = if (isSelected) tokens.accent else tokens.textSecondary,
                            maxLines = 1
                        )
                    }
                }
                if (suggestion.sourceLabel.isNotBlank()) {
                    val sourceTint = when {
                        suggestion.sourceLabel.contains("预设") -> tokens.purple
                        suggestion.sourceLabel.contains("分类") -> tokens.teal
                        else -> tokens.accent
                    }
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(sourceTint.copy(alpha = 0.14f))
                            .padding(horizontal = 5.dp, vertical = 1.dp)
                    ) {
                        Text(
                            text = suggestion.sourceLabel,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Medium
                            ),
                            color = sourceTint,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}

private fun buildAddPresetSummaryTags(
    preset: AddTorrentPreset,
    serverNameById: Map<String, String>
): List<String> {
    val tags = mutableListOf<String>()
    if (preset.category.isNotBlank()) tags += "分类: ${preset.category}"
    if (preset.tags.isNotEmpty()) tags += "标签: ${preset.tags.joinToString(", ")}"
    when (preset.autoTmm) {
        true -> tags += "AutoTMM"
        false -> tags += "手动路径"
        null -> Unit
    }
    if (preset.paused) tags += "添加后暂停"
    if (preset.skipHashCheck) tags += "跳过校验"
    if (preset.sequentialDownload) tags += "顺序下载"
    if (preset.firstLastPiecePrio) tags += "首尾优先"
    if (preset.downloadLimitBytes > 0L) tags += "下载 ≤ ${Formatters.speed(preset.downloadLimitBytes)}"
    if (preset.uploadLimitBytes > 0L) tags += "上传 ≤ ${Formatters.speed(preset.uploadLimitBytes)}"
    preset.serverId?.takeIf { it.isNotBlank() }?.let { sid ->
        tags += "仅 ${serverNameById[sid] ?: "指定服务器"}"
    }
    if (tags.isEmpty()) {
        tags += "默认选项"
    }
    return tags
}

private fun formatShortPathLabel(rawPath: String): String {
    val trimmed = rawPath.trim()
    if (trimmed.isEmpty() || trimmed == "/") return trimmed.ifEmpty { "/" }
    val sep = if (trimmed.contains('\\') && !trimmed.contains('/')) '\\' else '/'
    val segments = trimmed.split('/', '\\').filter { it.isNotEmpty() }
    if (segments.isEmpty()) return trimmed
    if (segments.size == 1) return trimmed
    if (segments.size == 2) {
        val candidate = if (trimmed.startsWith("/")) "/${segments[0]}/${segments[1]}" else "${segments[0]}$sep${segments[1]}"
        return if (candidate.length <= 24) candidate else "…$sep${segments.last()}"
    }
    val tailTwo = "${segments[segments.size - 2]}$sep${segments.last()}"
    return if (tailTwo.length <= 24) "…$sep$tailTwo" else "…$sep${segments.last()}"
}

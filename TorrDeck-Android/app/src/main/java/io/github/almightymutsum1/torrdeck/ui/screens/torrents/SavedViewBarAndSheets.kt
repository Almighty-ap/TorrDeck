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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.almightymutsum1.torrdeck.core.engine.SavedViewEngine
import io.github.almightymutsum1.torrdeck.core.model.Formatters
import io.github.almightymutsum1.torrdeck.core.model.HRFilterMode
import io.github.almightymutsum1.torrdeck.core.model.NumericFilterCriteria
import io.github.almightymutsum1.torrdeck.core.model.SavedFilterPreset
import io.github.almightymutsum1.torrdeck.core.model.StatusTabKey
import io.github.almightymutsum1.torrdeck.core.model.TorrentSortField
import io.github.almightymutsum1.torrdeck.ui.theme.GlassChip
import io.github.almightymutsum1.torrdeck.ui.theme.LocalGlassCapabilities
import io.github.almightymutsum1.torrdeck.ui.theme.LocalTorrDeckTheme
import io.github.almightymutsum1.torrdeck.ui.theme.TorrDeckIcons
import io.github.almightymutsum1.torrdeck.ui.theme.withTabularDigits
import java.util.Locale
import kotlin.math.abs

private const val GIB_BYTES: Long = 1024L * 1024L * 1024L

/**
 * Compact single-row bar of built-in PT smart views and user-saved filter presets.
 * Tapping an already-active chip clears the active preset via [onClearPreset].
 */
@Composable
fun SavedViewChipBar(
    savedPresets: List<SavedFilterPreset>,
    activePresetId: String?,
    onApplyPreset: (SavedFilterPreset) -> Unit,
    onClearPreset: () -> Unit,
    onRequestSaveCurrent: () -> Unit,
    onOpenManageSheet: () -> Unit,
    modifier: Modifier = Modifier,
    builtInViews: List<SavedViewEngine.BuiltInSavedView> = SavedViewEngine.builtInViews
) {
    val tokens = LocalTorrDeckTheme.current

    LazyRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(vertical = 2.dp),
        modifier = modifier
            .fillMaxWidth()
            .testTag("saved_view_chip_bar")
    ) {
        items(
            items = builtInViews,
            key = { "builtin_${it.id}" }
        ) { view ->
            val isSelected = activePresetId == view.id || activePresetId == view.preset.id
            val accent = when (view.id) {
                "builtin_hr_risk" -> tokens.orange
                else -> tokens.accent
            }
            GlassChip(
                title = view.name,
                icon = builtInViewIcon(view.id),
                isSelected = isSelected,
                accent = accent,
                onClick = {
                    if (isSelected) {
                        onClearPreset()
                    } else {
                        onApplyPreset(view.preset)
                    }
                },
                modifier = Modifier.testTag("saved_view_chip_${view.id}")
            )
        }

        items(
            items = savedPresets,
            key = { "custom_${it.id}" }
        ) { preset ->
            val isSelected = activePresetId == preset.id
            GlassChip(
                title = preset.name,
                icon = TorrDeckIcons.Star,
                isSelected = isSelected,
                onClick = {
                    if (isSelected) {
                        onClearPreset()
                    } else {
                        onApplyPreset(preset)
                    }
                },
                modifier = Modifier.testTag("saved_view_chip_${preset.id}")
            )
        }

        item(key = "action_save_current") {
            GlassChip(
                title = "+ 存当前视图",
                onClick = onRequestSaveCurrent,
                modifier = Modifier.testTag("saved_view_save_current_chip")
            )
        }

        if (savedPresets.isNotEmpty()) {
            item(key = "action_manage_presets") {
                GlassChip(
                    title = "管理 (${savedPresets.size})",
                    icon = TorrDeckIcons.Tune,
                    onClick = onOpenManageSheet,
                    modifier = Modifier.testTag("saved_view_manage_button")
                )
            }
        }
    }
}

/**
 * Clean Material 3 numeric & H&R filter editor designed to embed directly inside
 * [TorrentFilterSheetContent].
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NumericFilterEditorSection(
    criteria: NumericFilterCriteria,
    hasHRRules: Boolean,
    onChange: (NumericFilterCriteria) -> Unit,
    modifier: Modifier = Modifier
) {
    val tokens = LocalTorrDeckTheme.current

    var minRatioText by remember { mutableStateOf(formatDecimalInput(criteria.minRatio)) }
    var maxRatioText by remember { mutableStateOf(formatDecimalInput(criteria.maxRatio)) }
    var inactiveDaysText by remember { mutableStateOf(criteria.inactiveDaysMin?.toString().orEmpty()) }
    var maxSeedersText by remember { mutableStateOf(criteria.maxSeeders?.toString().orEmpty()) }

    LaunchedEffect(criteria.minRatio) {
        if (minRatioText.trim().toDoubleOrNull() != criteria.minRatio) {
            minRatioText = formatDecimalInput(criteria.minRatio)
        }
    }
    LaunchedEffect(criteria.maxRatio) {
        if (maxRatioText.trim().toDoubleOrNull() != criteria.maxRatio) {
            maxRatioText = formatDecimalInput(criteria.maxRatio)
        }
    }
    LaunchedEffect(criteria.inactiveDaysMin) {
        if (inactiveDaysText.trim().toIntOrNull() != criteria.inactiveDaysMin) {
            inactiveDaysText = criteria.inactiveDaysMin?.toString().orEmpty()
        }
    }
    LaunchedEffect(criteria.maxSeeders) {
        if (maxSeedersText.trim().toIntOrNull() != criteria.maxSeeders) {
            maxSeedersText = criteria.maxSeeders?.toString().orEmpty()
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("numeric_filter_editor_section"),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = "数值与 H&R 高级筛选",
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = tokens.textSecondary
                )
                if (criteria.activeCount > 0) {
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(tokens.accent.copy(alpha = 0.16f))
                            .padding(horizontal = 7.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = "${criteria.activeCount} 项",
                            style = MaterialTheme.typography.labelSmall.withTabularDigits().copy(
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold
                            ),
                            color = tokens.accent
                        )
                    }
                }
            }
            if (!criteria.isEmpty) {
                Text(
                    text = "清空",
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                    color = tokens.accent,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { onChange(NumericFilterCriteria()) }
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                        .testTag("numeric_filter_clear_button")
                )
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(tokens.textPrimary.copy(alpha = 0.045f))
                .padding(horizontal = 12.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // 1. Ratio range
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "分享率",
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                    color = tokens.textPrimary
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    val lt05 = criteria.minRatio == null && isApproxEqual(criteria.maxRatio, 0.5)
                    val lt10 = criteria.minRatio == null && isApproxEqual(criteria.maxRatio, 1.0)
                    val ge10 = isApproxEqual(criteria.minRatio, 1.0) && criteria.maxRatio == null
                    val ge20 = isApproxEqual(criteria.minRatio, 2.0) && criteria.maxRatio == null

                    QuickFilterPill(
                        label = "< 0.5",
                        selected = lt05,
                        onClick = {
                            onChange(
                                if (lt05) criteria.copy(minRatio = null, maxRatio = null)
                                else criteria.copy(minRatio = null, maxRatio = 0.5)
                            )
                        },
                        testTag = "numeric_ratio_lt_0_5"
                    )
                    QuickFilterPill(
                        label = "< 1.0",
                        selected = lt10,
                        onClick = {
                            onChange(
                                if (lt10) criteria.copy(minRatio = null, maxRatio = null)
                                else criteria.copy(minRatio = null, maxRatio = 1.0)
                            )
                        },
                        testTag = "numeric_ratio_lt_1_0"
                    )
                    QuickFilterPill(
                        label = "≥ 1.0",
                        selected = ge10,
                        onClick = {
                            onChange(
                                if (ge10) criteria.copy(minRatio = null, maxRatio = null)
                                else criteria.copy(minRatio = 1.0, maxRatio = null)
                            )
                        },
                        testTag = "numeric_ratio_ge_1_0"
                    )
                    QuickFilterPill(
                        label = "≥ 2.0",
                        selected = ge20,
                        onClick = {
                            onChange(
                                if (ge20) criteria.copy(minRatio = null, maxRatio = null)
                                else criteria.copy(minRatio = 2.0, maxRatio = null)
                            )
                        },
                        testTag = "numeric_ratio_ge_2_0"
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = minRatioText,
                        onValueChange = { raw ->
                            val filtered = filterDecimalChars(raw)
                            minRatioText = filtered
                            val parsed = filtered.trim().toDoubleOrNull()?.takeIf { it >= 0.0 }
                            if (parsed != criteria.minRatio) {
                                onChange(criteria.copy(minRatio = parsed))
                            }
                        },
                        label = { Text("最低分享率") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("numeric_min_ratio_input")
                    )
                    Text("~", color = tokens.textSecondary)
                    OutlinedTextField(
                        value = maxRatioText,
                        onValueChange = { raw ->
                            val filtered = filterDecimalChars(raw)
                            maxRatioText = filtered
                            val parsed = filtered.trim().toDoubleOrNull()?.takeIf { it >= 0.0 }
                            if (parsed != criteria.maxRatio) {
                                onChange(criteria.copy(maxRatio = parsed))
                            }
                        },
                        label = { Text("最高分享率") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("numeric_max_ratio_input")
                    )
                }
            }

            HorizontalDivider(color = tokens.textPrimary.copy(alpha = 0.06f))

            // 2. Size quick thresholds
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "体积快捷筛选",
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                    color = tokens.textPrimary
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    val sizePresets = listOf(
                        Triple(10L * GIB_BYTES, "≥ 10G", "numeric_size_ge_10g"),
                        Triple(50L * GIB_BYTES, "≥ 50G", "numeric_size_ge_50g"),
                        Triple(100L * GIB_BYTES, "≥ 100G", "numeric_size_ge_100g")
                    )
                    sizePresets.forEach { (bytes, label, tag) ->
                        val selected = criteria.minSizeBytes == bytes
                        QuickFilterPill(
                            label = label,
                            selected = selected,
                            onClick = {
                                onChange(criteria.copy(minSizeBytes = if (selected) null else bytes))
                            },
                            testTag = tag
                        )
                    }
                    val customMin = criteria.minSizeBytes
                    if (customMin != null &&
                        customMin != 10L * GIB_BYTES &&
                        customMin != 50L * GIB_BYTES &&
                        customMin != 100L * GIB_BYTES
                    ) {
                        QuickFilterPill(
                            label = "≥ ${Formatters.bytes(customMin)} ×",
                            selected = true,
                            onClick = { onChange(criteria.copy(minSizeBytes = null)) },
                            testTag = "numeric_size_custom_chip"
                        )
                    }
                }
            }

            HorizontalDivider(color = tokens.textPrimary.copy(alpha = 0.06f))

            // 3. Inactive days
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "零活跃天数",
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                    color = tokens.textPrimary
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    val dayPresets = listOf(
                        Triple(7, "≥ 7天", "numeric_inactive_7d"),
                        Triple(30, "≥ 30天", "numeric_inactive_30d"),
                        Triple(90, "≥ 90天", "numeric_inactive_90d")
                    )
                    dayPresets.forEach { (days, label, tag) ->
                        val selected = criteria.inactiveDaysMin == days
                        QuickFilterPill(
                            label = label,
                            selected = selected,
                            onClick = {
                                onChange(criteria.copy(inactiveDaysMin = if (selected) null else days))
                            },
                            testTag = tag
                        )
                    }
                }
                OutlinedTextField(
                    value = inactiveDaysText,
                    onValueChange = { raw ->
                        val digits = raw.filter { it.isDigit() }
                        inactiveDaysText = digits
                        val parsed = digits.toIntOrNull()?.takeIf { it > 0 }
                        if (parsed != criteria.inactiveDaysMin) {
                            onChange(criteria.copy(inactiveDaysMin = parsed))
                        }
                    },
                    label = { Text("自定义最少零活跃天数") },
                    placeholder = { Text("例如 14") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("numeric_inactive_days_input")
                )
            }

            HorizontalDivider(color = tokens.textPrimary.copy(alpha = 0.06f))

            // 4. Max seeders
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "做种人数上限",
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                    color = tokens.textPrimary
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    val seederPresets = listOf(
                        Triple(3, "≤ 3", "numeric_seeders_le_3"),
                        Triple(5, "≤ 5", "numeric_seeders_le_5")
                    )
                    seederPresets.forEach { (limit, label, tag) ->
                        val selected = criteria.maxSeeders == limit
                        QuickFilterPill(
                            label = label,
                            selected = selected,
                            onClick = {
                                onChange(criteria.copy(maxSeeders = if (selected) null else limit))
                            },
                            testTag = tag
                        )
                    }
                }
                OutlinedTextField(
                    value = maxSeedersText,
                    onValueChange = { raw ->
                        val digits = raw.filter { it.isDigit() }
                        maxSeedersText = digits
                        val parsed = digits.toIntOrNull()?.takeIf { it >= 0 }
                        if (parsed != criteria.maxSeeders) {
                            onChange(criteria.copy(maxSeeders = parsed))
                        }
                    },
                    label = { Text("自定义做种人数上限") },
                    placeholder = { Text("例如 3（稀缺保种）") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("numeric_max_seeders_input")
                )
            }

            HorizontalDivider(color = tokens.textPrimary.copy(alpha = 0.06f))

            // 5. H&R status segmented selector
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "H&R 状态",
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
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
                    val options = listOf(
                        Triple(HRFilterMode.ALL, "全部", "numeric_hr_mode_all"),
                        Triple(HRFilterMode.AT_RISK, "未达标", "numeric_hr_mode_at_risk"),
                        Triple(HRFilterMode.SATISFIED, "已达标", "numeric_hr_mode_satisfied")
                    )
                    options.forEach { (mode, label, tag) ->
                        val selected = criteria.hrFilterMode == mode
                        val activeFill = when (mode) {
                            HRFilterMode.AT_RISK -> tokens.orange
                            HRFilterMode.SATISFIED -> tokens.uploadGreen
                            HRFilterMode.ALL -> tokens.accent
                        }
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(CircleShape)
                                .background(if (selected) activeFill else Color.Transparent)
                                .clickable { onChange(criteria.copy(hrFilterMode = mode)) }
                                .padding(vertical = 7.dp)
                                .testTag(tag),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                                ),
                                color = if (selected) Color.White else tokens.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
                if (!hasHRRules) {
                    Text(
                        text = "提示：当前尚未配置 H&R 站点规则，可在工具页「H&R 保种卫士」中添加。",
                        style = MaterialTheme.typography.labelSmall,
                        color = tokens.textSecondary
                    )
                }
            }
        }
    }
}

/**
 * Dialog to name and save the active torrent filter state as a reusable [SavedFilterPreset].
 */
@Composable
fun SaveFilterPresetDialog(
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
    defaultName: String = "",
    summaryText: String? = null
) {
    val tokens = LocalTorrDeckTheme.current
    var name by remember(defaultName) { mutableStateOf(defaultName) }
    val trimmed = name.trim()

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("dialog_save_filter_preset"),
        title = {
            Text(
                text = "保存当前视图",
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("视图名称") },
                    placeholder = { Text("例如：大体积低分享率") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("save_filter_preset_name_input")
                )
                if (!summaryText.isNullOrBlank()) {
                    Text(
                        text = summaryText,
                        style = MaterialTheme.typography.labelSmall,
                        color = tokens.textSecondary
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = trimmed.isNotEmpty(),
                onClick = { onConfirm(trimmed) },
                modifier = Modifier.testTag("save_filter_preset_confirm")
            ) {
                Text("保存", fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("save_filter_preset_cancel")
            ) {
                Text("取消")
            }
        }
    )
}

/**
 * Modal bottom sheet listing user-saved filter presets with compact summary chips,
 * one-tap apply, and delete actions.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ManageSavedPresetsSheet(
    presets: List<SavedFilterPreset>,
    onApply: (SavedFilterPreset) -> Unit,
    onDelete: (SavedFilterPreset) -> Unit,
    onDismiss: () -> Unit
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
                .testTag("sheet_manage_saved_presets"),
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
                        imageVector = TorrDeckIcons.Tune,
                        contentDescription = null,
                        tint = tokens.accent,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = "管理自定义视图",
                        style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                        color = tokens.textPrimary
                    )
                }
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("manage_saved_presets_done")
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
                        imageVector = TorrDeckIcons.FilterList,
                        contentDescription = null,
                        tint = tokens.textSecondary,
                        modifier = Modifier.size(28.dp)
                    )
                    Text(
                        text = "暂无自定义视图",
                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = tokens.textPrimary
                    )
                    Text(
                        text = "在列表筛选后点击「+ 存当前视图」即可保存",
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
                        val summaryTags = remember(preset) { buildFilterPresetSummaryTags(preset) }
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(tokens.textPrimary.copy(alpha = 0.05f))
                                .clickable {
                                    onApply(preset)
                                    onDismiss()
                                }
                                .padding(horizontal = 14.dp, vertical = 12.dp)
                                .testTag("manage_saved_preset_item_${preset.id}"),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = TorrDeckIcons.Star,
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
                                TextButton(
                                    onClick = {
                                        onApply(preset)
                                        onDismiss()
                                    },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                    modifier = Modifier.testTag("manage_saved_preset_apply_${preset.id}")
                                ) {
                                    Text("应用", fontWeight = FontWeight.SemiBold)
                                }
                                IconButton(
                                    onClick = { onDelete(preset) },
                                    modifier = Modifier
                                        .size(34.dp)
                                        .testTag("manage_saved_preset_delete_${preset.id}")
                                ) {
                                    Icon(
                                        imageVector = TorrDeckIcons.DeleteOutline,
                                        contentDescription = "删除视图",
                                        tint = tokens.red,
                                        modifier = Modifier.size(19.dp)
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

@Composable
private fun QuickFilterPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    testTag: String
) {
    val tokens = LocalTorrDeckTheme.current
    val fillColor = if (selected) tokens.accent else tokens.textPrimary.copy(alpha = 0.06f)
    val borderColor = if (selected) tokens.accent else tokens.textPrimary.copy(alpha = 0.10f)
    val textColor = if (selected) Color.White else tokens.textPrimary

    Row(
        modifier = Modifier
            .clip(CircleShape)
            .background(fillColor)
            .border(width = 0.75.dp, color = borderColor, shape = CircleShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 6.dp)
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (selected) {
            Icon(
                imageVector = TorrDeckIcons.Check,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(13.dp)
            )
            Spacer(modifier = Modifier.width(4.dp))
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium.withTabularDigits().copy(
                fontSize = 12.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
            ),
            color = textColor,
            maxLines = 1
        )
    }
}

private fun builtInViewIcon(viewId: String): ImageVector = when (viewId) {
    "builtin_hr_risk" -> TorrDeckIcons.Shield
    "builtin_stale_30d" -> TorrDeckIcons.Schedule
    "builtin_low_ratio" -> TorrDeckIcons.SwapVert
    "builtin_large_50g" -> TorrDeckIcons.Storage
    "builtin_rare_seeds" -> TorrDeckIcons.Group
    else -> TorrDeckIcons.AutoAwesome
}

private fun buildFilterPresetSummaryTags(preset: SavedFilterPreset): List<String> {
    val tags = mutableListOf<String>()
    preset.statusKey?.takeIf { it.isNotBlank() && it != StatusTabKey.ALL.rawValue }?.let { raw ->
        tags += StatusTabKey.fromRaw(raw).displayName
    }
    preset.category?.takeIf { it.isNotBlank() }?.let { tags += "分类: $it" }
    preset.tag?.takeIf { it.isNotBlank() }?.let { tags += "标签: $it" }
    preset.trackerDomain?.takeIf { it.isNotBlank() }?.let { tags += "站点: $it" }
    preset.minRatio?.let { tags += "分享率 ≥ ${formatDecimalInput(it)}" }
    preset.maxRatio?.let { tags += "分享率 < ${formatDecimalInput(it)}" }
    preset.minSizeBytes?.let { tags += "体积 ≥ ${Formatters.bytes(it)}" }
    preset.maxSizeBytes?.let { tags += "体积 ≤ ${Formatters.bytes(it)}" }
    preset.inactiveDaysMin?.let { tags += "零活跃 ≥ ${it}天" }
    preset.maxSeeders?.let { tags += "做种 ≤ $it" }
    when (preset.hrFilterMode) {
        HRFilterMode.AT_RISK -> tags += "H&R 未达标"
        HRFilterMode.SATISFIED -> tags += "H&R 已达标"
        HRFilterMode.ALL -> Unit
    }
    preset.sortField?.takeIf { it.isNotBlank() }?.let { raw ->
        val arrow = if (preset.sortAscending == true) "↑" else "↓"
        tags += "排序: ${TorrentSortField.fromRaw(raw).displayName} $arrow"
    }
    if (tags.isEmpty()) {
        tags += "全部种子"
    }
    return tags
}

private fun isApproxEqual(value: Double?, target: Double): Boolean =
    value != null && abs(value - target) < 1e-6

private fun formatDecimalInput(value: Double?): String {
    if (value == null) return ""
    val asLong = value.toLong()
    return if (abs(value - asLong.toDouble()) < 1e-6) {
        asLong.toString()
    } else {
        String.format(Locale.US, "%.2f", value).trimEnd('0').trimEnd('.')
    }
}

private fun filterDecimalChars(raw: String): String {
    var dotSeen = false
    return buildString {
        for (ch in raw) {
            if (ch.isDigit()) {
                append(ch)
            } else if (ch == '.' && !dotSeen) {
                dotSeen = true
                append(ch)
            }
        }
    }
}

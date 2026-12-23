package io.github.almightymutsum1.torrdeck.ui.screens.tools

import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.almightymutsum1.torrdeck.core.model.Formatters
import io.github.almightymutsum1.torrdeck.core.model.ServerPreferences
import io.github.almightymutsum1.torrdeck.core.model.ServerTransferState
import io.github.almightymutsum1.torrdeck.core.model.ServerType
import io.github.almightymutsum1.torrdeck.core.model.SpeedLimitPreset
import io.github.almightymutsum1.torrdeck.ui.theme.GlassContentCard
import io.github.almightymutsum1.torrdeck.ui.theme.HubSectionHeader
import io.github.almightymutsum1.torrdeck.ui.theme.LocalTorrDeckTheme
import io.github.almightymutsum1.torrdeck.ui.theme.TorrDeckIcons
import io.github.almightymutsum1.torrdeck.ui.theme.withTabularDigits
import java.util.Locale
import java.util.UUID
import kotlin.math.abs
import kotlin.math.roundToLong

private const val BYTES_PER_MIB = 1_048_576.0
private const val MASK_EVERYDAY = 127
private const val MASK_WEEKDAYS = 62
private const val MASK_WEEKENDS = 65

private val BuiltInSpeedPresetIds = setOf(
    "preset_unlimited",
    "preset_light",
    "preset_seed_cap",
    "preset_eco"
)

private data class ScheduleDayOption(
    val label: String,
    val bit: Int,
    val testTag: String
)

private val ScheduleDayOptions = listOf(
    ScheduleDayOption(label = "日", bit = 1, testTag = "quick_speed_day_sun"),
    ScheduleDayOption(label = "一", bit = 2, testTag = "quick_speed_day_mon"),
    ScheduleDayOption(label = "二", bit = 4, testTag = "quick_speed_day_tue"),
    ScheduleDayOption(label = "三", bit = 8, testTag = "quick_speed_day_wed"),
    ScheduleDayOption(label = "四", bit = 16, testTag = "quick_speed_day_thu"),
    ScheduleDayOption(label = "五", bit = 32, testTag = "quick_speed_day_fri"),
    ScheduleDayOption(label = "六", bit = 64, testTag = "quick_speed_day_sat")
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QuickSpeedSheet(
    serverName: String,
    serverType: ServerType,
    transferState: ServerTransferState,
    preferences: ServerPreferences?,
    presets: List<SpeedLimitPreset>,
    isLoadingPreferences: Boolean = false,
    isSubmitting: Boolean = false,
    onApplyLimits: (downloadLimitBytes: Long, uploadLimitBytes: Long) -> Unit,
    onToggleAltSpeed: (enabled: Boolean) -> Unit,
    onSaveSchedule: (ServerPreferences) -> Unit,
    onUpdatePresets: (List<SpeedLimitPreset>) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val tokens = LocalTorrDeckTheme.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val sheetContainerColor = if (tokens.isDark) Color(0xFF141417) else Color(0xFFF4F5F9)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = sheetContainerColor,
        contentColor = tokens.textPrimary,
        dragHandle = { BottomSheetDefaults.DragHandle(color = tokens.textSecondary.copy(alpha = 0.4f)) },
        modifier = modifier.testTag("quick_speed_sheet")
    ) {
        QuickSpeedSheetContent(
            serverName = serverName,
            serverType = serverType,
            transferState = transferState,
            preferences = preferences,
            presets = presets,
            isLoadingPreferences = isLoadingPreferences,
            isSubmitting = isSubmitting,
            onApplyLimits = onApplyLimits,
            onToggleAltSpeed = onToggleAltSpeed,
            onSaveSchedule = onSaveSchedule,
            onUpdatePresets = onUpdatePresets,
            onDismiss = onDismiss
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun QuickSpeedSheetContent(
    serverName: String,
    serverType: ServerType,
    transferState: ServerTransferState,
    preferences: ServerPreferences?,
    presets: List<SpeedLimitPreset>,
    isLoadingPreferences: Boolean = false,
    isSubmitting: Boolean = false,
    onApplyLimits: (downloadLimitBytes: Long, uploadLimitBytes: Long) -> Unit,
    onToggleAltSpeed: (enabled: Boolean) -> Unit,
    onSaveSchedule: (ServerPreferences) -> Unit,
    onUpdatePresets: (List<SpeedLimitPreset>) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val tokens = LocalTorrDeckTheme.current
    val basePreferences = preferences ?: ServerPreferences(
        dlLimit = transferState.dlRateLimit,
        upLimit = transferState.upRateLimit,
        altSpeedEnabled = transferState.useAltSpeedLimits
    )

    var dlMbText by remember { mutableStateOf(bytesToMbInput(transferState.dlRateLimit)) }
    var ulMbText by remember { mutableStateOf(bytesToMbInput(transferState.upRateLimit)) }
    var showAddPresetDialog by remember { mutableStateOf(false) }

    var schedulerEnabled by remember { mutableStateOf(basePreferences.schedulerEnabled) }
    var scheduleExpanded by remember { mutableStateOf(basePreferences.schedulerEnabled) }
    var fromHourText by remember { mutableStateOf(basePreferences.scheduleFromHour.coerceIn(0, 23).toString()) }
    var fromMinuteText by remember { mutableStateOf(basePreferences.scheduleFromMinute.coerceIn(0, 59).toString()) }
    var toHourText by remember { mutableStateOf(basePreferences.scheduleToHour.coerceIn(0, 23).toString()) }
    var toMinuteText by remember { mutableStateOf(basePreferences.scheduleToMinute.coerceIn(0, 59).toString()) }
    var scheduleDaysMask by remember { mutableIntStateOf(basePreferences.scheduleDaysMask.coerceIn(0, MASK_EVERYDAY)) }

    LaunchedEffect(transferState.dlRateLimit, transferState.upRateLimit) {
        dlMbText = bytesToMbInput(transferState.dlRateLimit)
        ulMbText = bytesToMbInput(transferState.upRateLimit)
    }

    LaunchedEffect(preferences) {
        if (preferences != null) {
            schedulerEnabled = preferences.schedulerEnabled
            if (preferences.schedulerEnabled) {
                scheduleExpanded = true
            }
            fromHourText = preferences.scheduleFromHour.coerceIn(0, 23).toString()
            fromMinuteText = preferences.scheduleFromMinute.coerceIn(0, 59).toString()
            toHourText = preferences.scheduleToHour.coerceIn(0, 23).toString()
            toMinuteText = preferences.scheduleToMinute.coerceIn(0, 59).toString()
            scheduleDaysMask = preferences.scheduleDaysMask.coerceIn(0, MASK_EVERYDAY)
        }
    }

    val parsedDlBytes = parseMbInputToBytes(dlMbText)
    val parsedUlBytes = parseMbInputToBytes(ulMbText)
    val customLimitsValid = parsedDlBytes != null && parsedUlBytes != null

    val parsedFromHour = parseBoundedInt(fromHourText, 0, 23)
    val parsedFromMinute = parseBoundedInt(fromMinuteText, 0, 59)
    val parsedToHour = parseBoundedInt(toHourText, 0, 23)
    val parsedToMinute = parseBoundedInt(toMinuteText, 0, 59)
    val scheduleTimeValid = parsedFromHour != null &&
        parsedFromMinute != null &&
        parsedToHour != null &&
        parsedToMinute != null
    val scheduleDaysValid = !schedulerEnabled || scheduleDaysMask > 0
    val scheduleCanSave = preferences != null && !isSubmitting && !isLoadingPreferences && scheduleTimeValid && scheduleDaysValid
    val hasScheduleToggleChanged = preferences != null && schedulerEnabled != preferences.schedulerEnabled

    val effectivePresets = remember(presets) { presets }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .navigationBarsPadding()
            .imePadding()
            .padding(horizontal = 16.dp)
            .padding(bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Header
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(tokens.accent.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = TorrDeckIcons.Speed,
                    contentDescription = null,
                    tint = tokens.accent,
                    modifier = Modifier.size(20.dp)
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = "快捷限速",
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold
                    ),
                    color = tokens.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "$serverName · ${serverType.displayName}",
                    style = MaterialTheme.typography.labelMedium,
                    color = tokens.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(tokens.textPrimary.copy(alpha = 0.08f))
                    .clickable(onClick = onDismiss)
                    .testTag("quick_speed_close_button"),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = TorrDeckIcons.Close,
                    contentDescription = "关闭",
                    tint = tokens.textSecondary,
                    modifier = Modifier.size(18.dp)
                )
            }
        }

        // Live Rate & Active Limit Summary
        GlassContentCard(
            cornerRadius = 18.dp,
            contentPadding = PaddingValues(14.dp),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("quick_speed_summary_card")
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    SpeedSummaryColumn(
                        title = "当前下载",
                        speedText = Formatters.speed(transferState.dlInfoSpeed),
                        limitText = "上限 ${formatLimitText(transferState.dlRateLimit)}",
                        icon = TorrDeckIcons.ArrowDownward,
                        tint = tokens.downloadBlue,
                        modifier = Modifier.weight(1f)
                    )
                    SpeedSummaryColumn(
                        title = "当前上传",
                        speedText = Formatters.speed(transferState.upInfoSpeed),
                        limitText = "上限 ${formatLimitText(transferState.upRateLimit)}",
                        icon = TorrDeckIcons.ArrowUpward,
                        tint = tokens.uploadGreen,
                        modifier = Modifier.weight(1f)
                    )
                }

                if (transferState.useAltSpeedLimits) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(tokens.orange.copy(alpha = 0.14f))
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = TorrDeckIcons.Eco,
                            contentDescription = null,
                            tint = tokens.orange,
                            modifier = Modifier.size(15.dp)
                        )
                        Text(
                            text = "备用限速（龟速）当前已生效",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = tokens.orange,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }

        // Section 1: Quick Speed Presets
        Column {
            HubSectionHeader(title = "一键限速档位")
            GlassContentCard(
                cornerRadius = 18.dp,
                contentPadding = PaddingValues(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    effectivePresets.forEach { preset ->
                        val isMatched = !transferState.useAltSpeedLimits &&
                            transferState.dlRateLimit == preset.downloadLimitBytes &&
                            transferState.upRateLimit == preset.uploadLimitBytes
                        val isCustom = preset.id !in BuiltInSpeedPresetIds
                        SpeedPresetChip(
                            preset = preset,
                            isSelected = isMatched,
                            canDelete = isCustom,
                            enabled = !isSubmitting,
                            onClick = {
                                dlMbText = bytesToMbInput(preset.downloadLimitBytes)
                                ulMbText = bytesToMbInput(preset.uploadLimitBytes)
                                onApplyLimits(preset.downloadLimitBytes, preset.uploadLimitBytes)
                            },
                            onDelete = {
                                onUpdatePresets(effectivePresets.filterNot { it.id == preset.id })
                            }
                        )
                    }

                    // + 存为档位
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(14.dp))
                            .background(tokens.accent.copy(alpha = 0.10f))
                            .border(
                                width = 1.dp,
                                color = tokens.accent.copy(alpha = 0.35f),
                                shape = RoundedCornerShape(14.dp)
                            )
                            .clickable(enabled = !isSubmitting) { showAddPresetDialog = true }
                            .padding(horizontal = 12.dp, vertical = 9.dp)
                            .testTag("quick_speed_add_preset_button"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(
                            imageVector = TorrDeckIcons.Add,
                            contentDescription = null,
                            tint = tokens.accent,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "存为档位",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = tokens.accent,
                            maxLines = 1
                        )
                    }
                }
            }
        }

        // Section 2: Custom Global Speed Limits
        Column {
            HubSectionHeader(title = "自定义全局限速")
            GlassContentCard(
                cornerRadius = 18.dp,
                contentPadding = PaddingValues(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedTextField(
                            value = dlMbText,
                            onValueChange = { dlMbText = sanitizeDecimalInput(it) },
                            label = { Text("下载 (MB/s)", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            placeholder = { Text("0 = 不限速") },
                            singleLine = true,
                            isError = parsedDlBytes == null,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            textStyle = MaterialTheme.typography.bodyMedium.withTabularDigits(),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("quick_speed_dl_input")
                        )
                        OutlinedTextField(
                            value = ulMbText,
                            onValueChange = { ulMbText = sanitizeDecimalInput(it) },
                            label = { Text("上传 (MB/s)", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            placeholder = { Text("0 = 不限速") },
                            singleLine = true,
                            isError = parsedUlBytes == null,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            textStyle = MaterialTheme.typography.bodyMedium.withTabularDigits(),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("quick_speed_ul_input")
                        )
                    }

                    Text(
                        text = if (customLimitsValid) {
                            "输入 0 或留空表示不限速（按 1 MB/s = 1024 KiB/s 换算）"
                        } else {
                            "请输入有效的非负数字（支持小数，如 2.5）"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = if (customLimitsValid) tokens.textSecondary else tokens.red
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Button(
                            onClick = {
                                val dl = parsedDlBytes ?: return@Button
                                val ul = parsedUlBytes ?: return@Button
                                onApplyLimits(dl, ul)
                            },
                            enabled = customLimitsValid && !isSubmitting,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = tokens.accent,
                                contentColor = Color.White
                            ),
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("quick_speed_apply_button")
                        ) {
                            if (isSubmitting) {
                                CircularProgressIndicator(
                                    color = Color.White,
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                            }
                            Text(
                                text = "应用限速",
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                maxLines = 1
                            )
                        }

                        OutlinedButton(
                            onClick = {
                                dlMbText = "0"
                                ulMbText = "0"
                                onApplyLimits(0L, 0L)
                            },
                            enabled = !isSubmitting,
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                            modifier = Modifier.testTag("quick_speed_reset_unlimited_button")
                        ) {
                            Text(
                                text = "不限速",
                                style = MaterialTheme.typography.labelLarge,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }

        // Section 3: Alt Speed (Turtle) & Schedule
        Column {
            HubSectionHeader(title = "备用限速（龟速）与定时计划")
            GlassContentCard(
                cornerRadius = 18.dp,
                contentPadding = PaddingValues(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    // Alt speed toggle row
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(tokens.orange.copy(alpha = 0.16f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = TorrDeckIcons.Eco,
                                contentDescription = null,
                                tint = tokens.orange,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = "备用限速（龟速）",
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = tokens.textPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            val altSubtitle = if (preferences != null && (preferences.altDlLimit > 0L || preferences.altUpLimit > 0L)) {
                                "备用档 ↓${formatLimitText(preferences.altDlLimit)} · ↑${formatLimitText(preferences.altUpLimit)}"
                            } else {
                                "开启后立即切换至服务端备用限速配置"
                            }
                            Text(
                                text = altSubtitle,
                                style = MaterialTheme.typography.labelSmall.withTabularDigits(),
                                color = tokens.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Switch(
                            checked = transferState.useAltSpeedLimits,
                            onCheckedChange = onToggleAltSpeed,
                            enabled = !isSubmitting,
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = Color.White,
                                checkedTrackColor = tokens.orange
                            ),
                            modifier = Modifier.testTag("quick_speed_alt_toggle")
                        )
                    }

                    HorizontalDivider(
                        thickness = 0.75.dp,
                        color = tokens.textPrimary.copy(alpha = 0.08f)
                    )

                    // Schedule header row
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { scheduleExpanded = !scheduleExpanded }
                            .padding(vertical = 2.dp)
                            .testTag("quick_speed_schedule_expand_toggle"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(tokens.indigo.copy(alpha = 0.16f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = TorrDeckIcons.Schedule,
                                contentDescription = null,
                                tint = tokens.indigo,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = "定时备用限速计划",
                                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                    color = tokens.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Icon(
                                    imageVector = if (scheduleExpanded) TorrDeckIcons.ExpandLess else TorrDeckIcons.ExpandMore,
                                    contentDescription = if (scheduleExpanded) "收起" else "展开",
                                    tint = tokens.textSecondary,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                            val scheduleSummary = if (isLoadingPreferences && preferences == null) {
                                "正在读取服务器定时配置..."
                            } else if (preferences == null) {
                                "未能读取服务器配置，暂不可保存定时计划"
                            } else if (schedulerEnabled && scheduleTimeValid) {
                                "${formatTimePair(parsedFromHour!!, parsedFromMinute!!)} - ${formatTimePair(parsedToHour!!, parsedToMinute!!)} · ${describeScheduleDays(scheduleDaysMask)}"
                            } else {
                                "未启用（点击展开配置时段与星期）"
                            }
                            Text(
                                text = scheduleSummary,
                                style = MaterialTheme.typography.labelSmall.withTabularDigits(),
                                color = if (!isLoadingPreferences && preferences == null) tokens.orange else tokens.textSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Switch(
                            checked = schedulerEnabled,
                            onCheckedChange = { checked ->
                                schedulerEnabled = checked
                                if (checked) {
                                    scheduleExpanded = true
                                }
                            },
                            enabled = preferences != null && !isSubmitting && !isLoadingPreferences,
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = Color.White,
                                checkedTrackColor = tokens.accent
                            ),
                            modifier = Modifier.testTag("quick_speed_schedule_enabled_toggle")
                        )
                    }

                    AnimatedVisibility(visible = scheduleExpanded || hasScheduleToggleChanged) {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            if (isLoadingPreferences && preferences == null) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    CircularProgressIndicator(
                                        strokeWidth = 2.dp,
                                        color = tokens.accent,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = "正在同步服务器定时设置...",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = tokens.textSecondary
                                    )
                                }
                            } else if (preferences == null) {
                                Text(
                                    text = "未能读取服务器完整配置，为防止覆盖服务端其他设置，已禁用保存定时计划",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = tokens.orange
                                )
                            }

                            // Start & End Time Rows (2-row layout avoids overflow on narrow phones)
                            ScheduleTimeRow(
                                label = "开始时间",
                                hourText = fromHourText,
                                minuteText = fromMinuteText,
                                onHourChange = { fromHourText = sanitizeIntInput(it, maxLen = 2) },
                                onMinuteChange = { fromMinuteText = sanitizeIntInput(it, maxLen = 2) },
                                hourValid = parsedFromHour != null,
                                minuteValid = parsedFromMinute != null,
                                hourTag = "quick_speed_schedule_from_hour",
                                minuteTag = "quick_speed_schedule_from_minute"
                            )

                            ScheduleTimeRow(
                                label = "结束时间",
                                hourText = toHourText,
                                minuteText = toMinuteText,
                                onHourChange = { toHourText = sanitizeIntInput(it, maxLen = 2) },
                                onMinuteChange = { toMinuteText = sanitizeIntInput(it, maxLen = 2) },
                                hourValid = parsedToHour != null,
                                minuteValid = parsedToMinute != null,
                                hourTag = "quick_speed_schedule_to_hour",
                                minuteTag = "quick_speed_schedule_to_minute"
                            )

                            // Quick day chips: 每天(127) / 工作日(62) / 周末(65)
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(
                                    text = "重复日期",
                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                                    color = tokens.textSecondary
                                )

                                FlowRow(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    ScheduleDayPresetChip(
                                        label = "每天",
                                        selected = scheduleDaysMask == MASK_EVERYDAY,
                                        onClick = { scheduleDaysMask = MASK_EVERYDAY },
                                        modifier = Modifier.testTag("quick_speed_days_everyday")
                                    )
                                    ScheduleDayPresetChip(
                                        label = "工作日",
                                        selected = scheduleDaysMask == MASK_WEEKDAYS,
                                        onClick = { scheduleDaysMask = MASK_WEEKDAYS },
                                        modifier = Modifier.testTag("quick_speed_days_weekdays")
                                    )
                                    ScheduleDayPresetChip(
                                        label = "周末",
                                        selected = scheduleDaysMask == MASK_WEEKENDS,
                                        onClick = { scheduleDaysMask = MASK_WEEKENDS },
                                        modifier = Modifier.testTag("quick_speed_days_weekends")
                                    )
                                }

                                // 7-day toggles (Sun..Sat bitmask)
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    ScheduleDayOptions.forEach { day ->
                                        val selected = (scheduleDaysMask and day.bit) != 0
                                        Box(
                                            modifier = Modifier
                                                .weight(1f)
                                                .height(34.dp)
                                                .clip(RoundedCornerShape(10.dp))
                                                .background(
                                                    if (selected) tokens.accent
                                                    else tokens.textPrimary.copy(alpha = 0.06f)
                                                )
                                                .border(
                                                    width = 0.75.dp,
                                                    color = if (selected) tokens.accent else tokens.textPrimary.copy(alpha = 0.12f),
                                                    shape = RoundedCornerShape(10.dp)
                                                )
                                                .clickable {
                                                    scheduleDaysMask = scheduleDaysMask xor day.bit
                                                }
                                                .testTag(day.testTag),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(
                                                text = day.label,
                                                style = MaterialTheme.typography.labelMedium.copy(
                                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                                                ),
                                                color = if (selected) Color.White else tokens.textPrimary,
                                                maxLines = 1
                                            )
                                        }
                                    }
                                }

                                if (!scheduleTimeValid) {
                                    Text(
                                        text = "小时范围 0-23，分钟范围 0-59",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = tokens.red
                                    )
                                } else if (!scheduleDaysValid) {
                                    Text(
                                        text = "请至少选择一天生效日期",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = tokens.red
                                    )
                                } else if (serverType == ServerType.QBITTORRENT && !isQbNativeDayMask(scheduleDaysMask)) {
                                    Text(
                                        text = "提示：qBittorrent 原生支持每天、工作日、周末或单日循环，自定义多日将按最接近模式保存",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = tokens.textSecondary
                                    )
                                }
                            }

                            Button(
                                onClick = {
                                    val currentPreferences = preferences ?: return@Button
                                    val updated = currentPreferences.copy(
                                        schedulerEnabled = schedulerEnabled,
                                        scheduleFromHour = parsedFromHour ?: currentPreferences.scheduleFromHour,
                                        scheduleFromMinute = parsedFromMinute ?: currentPreferences.scheduleFromMinute,
                                        scheduleToHour = parsedToHour ?: currentPreferences.scheduleToHour,
                                        scheduleToMinute = parsedToMinute ?: currentPreferences.scheduleToMinute,
                                        scheduleDaysMask = scheduleDaysMask
                                    )
                                    onSaveSchedule(updated)
                                },
                                enabled = scheduleCanSave,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = tokens.indigo,
                                    contentColor = Color.White
                                ),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("quick_speed_save_schedule_button")
                            ) {
                                Icon(
                                    imageVector = TorrDeckIcons.Schedule,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "保存定时计划",
                                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAddPresetDialog) {
        val candidateDl = parsedDlBytes ?: transferState.dlRateLimit.coerceAtLeast(0L)
        val candidateUl = parsedUlBytes ?: transferState.upRateLimit.coerceAtLeast(0L)
        SaveSpeedPresetDialog(
            downloadLimitBytes = candidateDl,
            uploadLimitBytes = candidateUl,
            onDismiss = { showAddPresetDialog = false },
            onConfirm = { name ->
                val newPreset = SpeedLimitPreset(
                    id = "custom_${UUID.randomUUID()}",
                    name = name,
                    downloadLimitBytes = candidateDl,
                    uploadLimitBytes = candidateUl
                )
                onUpdatePresets(effectivePresets + newPreset)
                showAddPresetDialog = false
            }
        )
    }
}

@Composable
private fun SpeedSummaryColumn(
    title: String,
    speedText: String,
    limitText: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    tint: Color,
    modifier: Modifier = Modifier
) {
    val tokens = LocalTorrDeckTheme.current
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(tint.copy(alpha = 0.08f))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(13.dp)
            )
            Text(
                text = title,
                style = MaterialTheme.typography.labelSmall,
                color = tokens.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Text(
            text = speedText,
            style = MaterialTheme.typography.titleMedium.copy(
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold
            ).withTabularDigits(),
            color = tint,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = limitText,
            style = MaterialTheme.typography.labelSmall.withTabularDigits(),
            color = tokens.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun SpeedPresetChip(
    preset: SpeedLimitPreset,
    isSelected: Boolean,
    canDelete: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    onDelete: () -> Unit
) {
    val tokens = LocalTorrDeckTheme.current
    val backgroundColor = if (isSelected) {
        tokens.accent.copy(alpha = 0.18f)
    } else {
        tokens.textPrimary.copy(alpha = 0.05f)
    }
    val borderColor = if (isSelected) {
        tokens.accent.copy(alpha = 0.8f)
    } else {
        tokens.textPrimary.copy(alpha = 0.12f)
    }
    val titleColor = if (isSelected) tokens.accent else tokens.textPrimary

    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(14.dp))
            .background(backgroundColor)
            .border(
                width = if (isSelected) 1.25.dp else 0.75.dp,
                color = borderColor,
                shape = RoundedCornerShape(14.dp)
            )
            .clickable(enabled = enabled, onClick = onClick)
            .padding(start = 11.dp, end = if (canDelete) 6.dp else 11.dp, top = 7.dp, bottom = 7.dp)
            .testTag("quick_speed_preset_${preset.id}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        if (isSelected) {
            Icon(
                imageVector = TorrDeckIcons.Check,
                contentDescription = "已选中",
                tint = tokens.accent,
                modifier = Modifier.size(14.dp)
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(
                text = preset.name,
                style = MaterialTheme.typography.labelMedium.copy(
                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.SemiBold
                ),
                color = titleColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = formatCompactLimitPair(preset.downloadLimitBytes, preset.uploadLimitBytes),
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp).withTabularDigits(),
                color = tokens.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (canDelete) {
            Box(
                modifier = Modifier
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(tokens.textPrimary.copy(alpha = 0.08f))
                    .clickable(enabled = enabled, onClick = onDelete)
                    .testTag("quick_speed_preset_delete_${preset.id}"),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = TorrDeckIcons.Close,
                    contentDescription = "删除档位 ${preset.name}",
                    tint = tokens.textSecondary,
                    modifier = Modifier.size(13.dp)
                )
            }
        }
    }
}

@Composable
private fun ScheduleTimeRow(
    label: String,
    hourText: String,
    minuteText: String,
    onHourChange: (String) -> Unit,
    onMinuteChange: (String) -> Unit,
    hourValid: Boolean,
    minuteValid: Boolean,
    hourTag: String,
    minuteTag: String
) {
    val tokens = LocalTorrDeckTheme.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
            color = tokens.textPrimary,
            modifier = Modifier.weight(1f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        OutlinedTextField(
            value = hourText,
            onValueChange = onHourChange,
            singleLine = true,
            isError = !hourValid,
            label = { Text("时") },
            placeholder = { Text("08") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            textStyle = MaterialTheme.typography.bodyMedium.copy(textAlign = TextAlign.Center).withTabularDigits(),
            modifier = Modifier
                .width(80.dp)
                .testTag(hourTag)
        )
        Text(
            text = ":",
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
            color = tokens.textSecondary
        )
        OutlinedTextField(
            value = minuteText,
            onValueChange = onMinuteChange,
            singleLine = true,
            isError = !minuteValid,
            label = { Text("分") },
            placeholder = { Text("00") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            textStyle = MaterialTheme.typography.bodyMedium.copy(textAlign = TextAlign.Center).withTabularDigits(),
            modifier = Modifier
                .width(80.dp)
                .testTag(minuteTag)
        )
    }
}

@Composable
private fun ScheduleDayPresetChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val tokens = LocalTorrDeckTheme.current
    Box(
        modifier = modifier
            .clip(CircleShape)
            .background(if (selected) tokens.accent.copy(alpha = 0.18f) else tokens.textPrimary.copy(alpha = 0.05f))
            .border(
                width = if (selected) 1.25.dp else 0.75.dp,
                color = if (selected) tokens.accent else tokens.textPrimary.copy(alpha = 0.14f),
                shape = CircleShape
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium.copy(
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
            ),
            color = if (selected) tokens.accent else tokens.textPrimary,
            maxLines = 1
        )
    }
}

@Composable
private fun SaveSpeedPresetDialog(
    downloadLimitBytes: Long,
    uploadLimitBytes: Long,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    val tokens = LocalTorrDeckTheme.current
    var presetName by remember { mutableStateOf("") }
    val trimmed = presetName.trim()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("保存限速档位") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "将当前限速（${formatCompactLimitPair(downloadLimitBytes, uploadLimitBytes)}）保存为一键档位。",
                    style = MaterialTheme.typography.bodySmall.withTabularDigits(),
                    color = tokens.textSecondary
                )
                OutlinedTextField(
                    value = presetName,
                    onValueChange = { if (it.length <= 20) presetName = it },
                    label = { Text("档位名称") },
                    placeholder = { Text("例如：夜间保种") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("quick_speed_preset_name_input")
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { if (trimmed.isNotEmpty()) onConfirm(trimmed) },
                enabled = trimmed.isNotEmpty(),
                modifier = Modifier.testTag("quick_speed_preset_save_confirm")
            ) {
                Text("保存")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("quick_speed_preset_save_cancel")
            ) {
                Text("取消")
            }
        }
    )
}

private fun bytesToMbInput(bytesPerSec: Long): String {
    if (bytesPerSec <= 0L) return "0"
    val mb = bytesPerSec.toDouble() / BYTES_PER_MIB
    val roundedInt = mb.roundToLong()
    return if (abs(mb - roundedInt.toDouble()) < 0.005) {
        roundedInt.toString()
    } else {
        String.format(Locale.US, "%.2f", mb).trimEnd('0').trimEnd('.')
    }
}

private fun parseMbInputToBytes(raw: String): Long? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return 0L
    val value = trimmed.toDoubleOrNull() ?: return null
    if (!value.isFinite() || value < 0.0) return null
    return (value * BYTES_PER_MIB).roundToLong().coerceAtLeast(0L)
}

private fun sanitizeDecimalInput(raw: String): String {
    val sb = StringBuilder()
    var hasDot = false
    for (c in raw) {
        if (c.isDigit()) {
            sb.append(c)
        } else if (c == '.' && !hasDot) {
            sb.append(c)
            hasDot = true
        }
    }
    return sb.toString()
}

private fun sanitizeIntInput(raw: String, maxLen: Int): String =
    raw.filter { it.isDigit() }.take(maxLen)

private fun parseBoundedInt(raw: String, min: Int, max: Int): Int? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return null
    val value = trimmed.toIntOrNull() ?: return null
    return if (value in min..max) value else null
}

private fun formatLimitText(bytesPerSec: Long): String =
    if (bytesPerSec <= 0L) "不限速" else Formatters.speed(bytesPerSec)

private fun formatCompactLimitPair(dlBytes: Long, ulBytes: Long): String {
    if (dlBytes <= 0L && ulBytes <= 0L) return "不限速"
    val dlPart = if (dlBytes <= 0L) "不限" else formatShortRate(dlBytes)
    val ulPart = if (ulBytes <= 0L) "不限" else formatShortRate(ulBytes)
    return "↓$dlPart · ↑$ulPart"
}

private fun formatShortRate(bytesPerSec: Long): String {
    val mb = bytesPerSec.toDouble() / BYTES_PER_MIB
    return if (mb >= 1.0) {
        val rounded = mb.roundToLong()
        if (abs(mb - rounded.toDouble()) < 0.05) {
            "${rounded}M/s"
        } else {
            String.format(Locale.US, "%.1fM/s", mb)
        }
    } else {
        val kb = (bytesPerSec.toDouble() / 1024.0).roundToLong().coerceAtLeast(1L)
        "${kb}K/s"
    }
}

private fun formatTimePair(hour: Int, minute: Int): String =
    String.format(Locale.US, "%02d:%02d", hour.coerceIn(0, 23), minute.coerceIn(0, 59))

private fun describeScheduleDays(mask: Int): String = when (mask) {
    MASK_EVERYDAY -> "每天"
    MASK_WEEKDAYS -> "工作日"
    MASK_WEEKENDS -> "周末"
    0 -> "未选择"
    else -> ScheduleDayOptions
        .filter { (mask and it.bit) != 0 }
        .joinToString("、") { "周${it.label}" }
}

private fun isQbNativeDayMask(mask: Int): Boolean {
    if (mask == MASK_EVERYDAY || mask == MASK_WEEKDAYS || mask == MASK_WEEKENDS) return true
    return mask > 0 && (mask and (mask - 1)) == 0
}

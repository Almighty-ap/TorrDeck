package io.github.almightymutsum1.torrdeck.ui.screens.torrents

import io.github.almightymutsum1.torrdeck.ui.theme.TorrDeckIcons
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.zIndex
import io.github.almightymutsum1.torrdeck.core.engine.FacetCountItem
import io.github.almightymutsum1.torrdeck.core.engine.FacetKind
import io.github.almightymutsum1.torrdeck.core.engine.TorrentEngine
import io.github.almightymutsum1.torrdeck.core.engine.TrackerDiagnosticsEngine
import io.github.almightymutsum1.torrdeck.core.model.Formatters
import io.github.almightymutsum1.torrdeck.core.model.StatusTabKey
import io.github.almightymutsum1.torrdeck.core.model.TorrentFilterState
import io.github.almightymutsum1.torrdeck.core.model.TorrentSortField
import io.github.almightymutsum1.torrdeck.core.model.TorrentUnifiedState
import io.github.almightymutsum1.torrdeck.ui.theme.GlassContentCard
import io.github.almightymutsum1.torrdeck.ui.theme.LocalTorrDeckTheme
import io.github.almightymutsum1.torrdeck.ui.theme.withTabularDigits
import io.github.almightymutsum1.torrdeck.ui.viewmodel.AppState
import kotlin.math.roundToInt

private const val DEFAULT_VISIBLE_FACET_COUNT = 5

@Composable
fun TorrentFilterSheetDialog(
    appState: AppState,
    onDismiss: () -> Unit
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        GlassContentCard(
            cornerRadius = 24.dp,
            isModalSheet = true,
            contentPadding = PaddingValues(0.dp),
            modifier = Modifier
                .padding(16.dp)
                .widthIn(max = 560.dp)
                .heightIn(max = 720.dp)
                .fillMaxWidth()
        ) {
            TorrentFilterSheetContent(appState = appState, onDismiss = onDismiss)
        }
    }
}

@Composable
fun TorrentFilterSheetContent(
    appState: AppState,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val tokens = LocalTorrDeckTheme.current
    var draft by remember(appState.settings.savedFilter) {
        mutableStateOf(appState.settings.savedFilter)
    }
    var minMBText by remember(appState.settings.savedFilter) {
        val v = appState.settings.savedFilter.minSizeMB
        mutableStateOf(if (v > 0.0) v.toInt().toString() else "")
    }
    var maxMBText by remember(appState.settings.savedFilter) {
        val v = appState.settings.savedFilter.maxSizeMB
        mutableStateOf(if (v > 0.0) v.toInt().toString() else "")
    }
    var expandedSections by remember { mutableStateOf(emptySet<String>()) }

    val issueMatchCount = remember(appState.scopedTorrents, appState.diagnosedIssueIDs) {
        appState.scopedTorrents.count { t ->
            t.id in appState.diagnosedIssueIDs || TrackerDiagnosticsEngine.isSuspectedAnomaly(t)
        }
    }

    val stateFacets = remember(appState.scopedTorrents, draft, appState.settings.crossCalculation, appState.diagnosedIssueIDs) {
        val pool = TorrentEngine.facetPool(
            allTorrents = appState.scopedTorrents,
            excluding = FacetKind.STATUS,
            filterState = draft,
            crossCalculation = appState.settings.crossCalculation,
            diagnosedIssueIDs = appState.diagnosedIssueIDs
        )
        pool.groupBy { it.state }.map { (st, list) ->
            FacetCountItem(st.rawValue, st.displayName, list.size, list.sumOf { it.size })
        }.sortedByDescending { it.count }
    }

    val trackerFacets = remember(appState.scopedTorrents, draft, appState.settings.crossCalculation, appState.diagnosedIssueIDs) {
        val pool = TorrentEngine.facetPool(
            allTorrents = appState.scopedTorrents,
            excluding = FacetKind.TRACKER,
            filterState = draft,
            crossCalculation = appState.settings.crossCalculation,
            diagnosedIssueIDs = appState.diagnosedIssueIDs
        )
        pool.groupBy { it.trackerDomain }.map { (domain, list) ->
            FacetCountItem(domain, domain, list.size, list.sumOf { it.size })
        }.sortedByDescending { it.count }
    }

    val categoryFacets = remember(appState.scopedTorrents, draft, appState.settings.crossCalculation, appState.diagnosedIssueIDs) {
        val pool = TorrentEngine.facetPool(
            allTorrents = appState.scopedTorrents,
            excluding = FacetKind.CATEGORY,
            filterState = draft,
            crossCalculation = appState.settings.crossCalculation,
            diagnosedIssueIDs = appState.diagnosedIssueIDs
        )
        pool.groupBy { it.category.ifEmpty { "未分类" } }.map { (cat, list) ->
            FacetCountItem(cat, cat, list.size, list.sumOf { it.size })
        }.sortedByDescending { it.count }
    }

    val tagFacets = remember(appState.scopedTorrents, draft, appState.settings.crossCalculation, appState.diagnosedIssueIDs) {
        val pool = TorrentEngine.facetPool(
            allTorrents = appState.scopedTorrents,
            excluding = FacetKind.TAG,
            filterState = draft,
            crossCalculation = appState.settings.crossCalculation,
            diagnosedIssueIDs = appState.diagnosedIssueIDs
        )
        val counts = mutableMapOf<String, Pair<Int, Long>>()
        for (t in pool) {
            if (t.tags.isEmpty()) {
                val cur = counts["无标签"] ?: (0 to 0L)
                counts["无标签"] = (cur.first + 1) to (cur.second + t.size)
            } else {
                for (tag in t.tags) {
                    val cur = counts[tag] ?: (0 to 0L)
                    counts[tag] = (cur.first + 1) to (cur.second + t.size)
                }
            }
        }
        counts.map { (key, v) -> FacetCountItem(key, key, v.first, v.second) }
            .sortedByDescending { it.count }
    }

    val savePathFacets = remember(appState.scopedTorrents, draft, appState.settings.crossCalculation, appState.diagnosedIssueIDs) {
        val pool = TorrentEngine.facetPool(
            allTorrents = appState.scopedTorrents,
            excluding = FacetKind.SAVE_PATH,
            filterState = draft,
            crossCalculation = appState.settings.crossCalculation,
            diagnosedIssueIDs = appState.diagnosedIssueIDs
        )
        pool.filter { it.savePath.isNotEmpty() }
            .groupBy { it.savePath }
            .map { (path, list) ->
                FacetCountItem(path, path, list.size, list.sumOf { it.size })
            }.sortedByDescending { it.count }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("sheet_torrent_filter")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TextButton(
                onClick = {
                    draft = TorrentFilterState()
                    minMBText = ""
                    maxMBText = ""
                },
                modifier = Modifier.testTag("filter_reset_button")
            ) {
                Text("重置")
            }
            Text(
                text = "筛选种子",
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = tokens.textPrimary,
                textAlign = TextAlign.Center,
                modifier = Modifier.weight(1f)
            )
            TextButton(
                onClick = {
                    val applied = draft.copy(
                        minSizeMB = minMBText.trim().toDoubleOrNull() ?: 0.0,
                        maxSizeMB = maxMBText.trim().toDoubleOrNull() ?: 0.0
                    )
                    appState.updateSettings { it.copy(savedFilter = applied) }
                    appState.showToast(if (applied.isEmpty) "已清除筛选条件" else "已应用筛选条件")
                    onDismiss()
                },
                modifier = Modifier.testTag("filter_apply_button")
            ) {
                Text("应用", fontWeight = FontWeight.SemiBold)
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
            SectionBlock {
                ToggleRow(
                    title = "筛选项交叉计算数量",
                    checked = appState.settings.crossCalculation,
                    onCheckedChange = { checked ->
                        appState.updateSettings { it.copy(crossCalculation = checked) }
                    }
                )
                HorizontalDivider(color = tokens.textPrimary.copy(alpha = 0.06f))
                ToggleRow(
                    title = "筛选项显示大小",
                    checked = appState.settings.displayFilterSize,
                    onCheckedChange = { checked ->
                        appState.updateSettings { it.copy(displayFilterSize = checked) }
                    }
                )
            }

            SectionBlock(title = "Tracker 异常快捷筛选") {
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
                            text = "仅显示红种 / Tracker 异常",
                            style = MaterialTheme.typography.bodyMedium,
                            color = tokens.textPrimary
                        )
                        Text(
                            text = "当前范围匹配 $issueMatchCount 个（结合已扫描结果与疑似红种预检）",
                            style = MaterialTheme.typography.labelSmall,
                            color = tokens.textSecondary
                        )
                    }
                    Switch(
                        checked = draft.onlyTrackerIssues,
                        onCheckedChange = { checked ->
                            draft = draft.copy(onlyTrackerIssues = checked)
                        },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = androidx.compose.ui.graphics.Color.White,
                            checkedTrackColor = tokens.red
                        ),
                        modifier = Modifier.testTag("filter_only_tracker_issues_switch")
                    )
                }
            }

            SectionBlock(title = "种子大小范围 (MB，0 为不限制)") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = minMBText,
                        onValueChange = { minMBText = it },
                        label = { Text("最小 MB") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("filter_min_mb_input")
                    )
                    Text("~", color = tokens.textSecondary)
                    OutlinedTextField(
                        value = maxMBText,
                        onValueChange = { maxMBText = it },
                        label = { Text("最大 MB") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("filter_max_mb_input")
                    )
                }
            }

            FacetSection(
                title = "状态",
                items = stateFacets,
                selectedKeys = draft.selectedStates.mapTo(mutableSetOf()) { it.rawValue },
                displayFilterSize = appState.settings.displayFilterSize,
                isExpanded = "状态" in expandedSections,
                onToggleExpand = {
                    expandedSections = if ("状态" in expandedSections) expandedSections - "状态" else expandedSections + "状态"
                },
                onToggleKey = { key ->
                    val state = TorrentUnifiedState.fromRaw(key)
                    val next = if (state in draft.selectedStates) draft.selectedStates - state else draft.selectedStates + state
                    draft = draft.copy(selectedStates = next)
                }
            )

            FacetSection(
                title = "Tracker 站点",
                items = trackerFacets,
                selectedKeys = draft.selectedTrackers,
                displayFilterSize = appState.settings.displayFilterSize,
                isExpanded = "Tracker 站点" in expandedSections,
                onToggleExpand = {
                    expandedSections = if ("Tracker 站点" in expandedSections) expandedSections - "Tracker 站点" else expandedSections + "Tracker 站点"
                },
                onToggleKey = { key ->
                    val next = if (key in draft.selectedTrackers) draft.selectedTrackers - key else draft.selectedTrackers + key
                    draft = draft.copy(selectedTrackers = next)
                }
            )

            FacetSection(
                title = "分类",
                items = categoryFacets,
                selectedKeys = draft.selectedCategories,
                displayFilterSize = appState.settings.displayFilterSize,
                isExpanded = "分类" in expandedSections,
                onToggleExpand = {
                    expandedSections = if ("分类" in expandedSections) expandedSections - "分类" else expandedSections + "分类"
                },
                onToggleKey = { key ->
                    val next = if (key in draft.selectedCategories) draft.selectedCategories - key else draft.selectedCategories + key
                    draft = draft.copy(selectedCategories = next)
                }
            )

            FacetSection(
                title = "标签",
                items = tagFacets,
                selectedKeys = draft.selectedTags,
                displayFilterSize = appState.settings.displayFilterSize,
                isExpanded = "标签" in expandedSections,
                onToggleExpand = {
                    expandedSections = if ("标签" in expandedSections) expandedSections - "标签" else expandedSections + "标签"
                },
                onToggleKey = { key ->
                    val next = if (key in draft.selectedTags) draft.selectedTags - key else draft.selectedTags + key
                    draft = draft.copy(selectedTags = next)
                }
            )

            FacetSection(
                title = "保存路径",
                items = savePathFacets,
                selectedKeys = draft.selectedSavePaths,
                displayFilterSize = appState.settings.displayFilterSize,
                isExpanded = "保存路径" in expandedSections,
                onToggleExpand = {
                    expandedSections = if ("保存路径" in expandedSections) expandedSections - "保存路径" else expandedSections + "保存路径"
                },
                onToggleKey = { key ->
                    val next = if (key in draft.selectedSavePaths) draft.selectedSavePaths - key else draft.selectedSavePaths + key
                    draft = draft.copy(selectedSavePaths = next)
                }
            )
        }
    }
}

@Composable
private fun FacetSection(
    title: String,
    items: List<FacetCountItem>,
    selectedKeys: Set<String>,
    displayFilterSize: Boolean,
    isExpanded: Boolean,
    onToggleExpand: () -> Unit,
    onToggleKey: (String) -> Unit
) {
    if (items.isEmpty()) return
    val tokens = LocalTorrDeckTheme.current
    val hasOverflow = items.size > DEFAULT_VISIBLE_FACET_COUNT
    val visibleItems = if (!hasOverflow || isExpanded) items else items.take(DEFAULT_VISIBLE_FACET_COUNT)
    val hiddenSelectedCount = if (hasOverflow && !isExpanded) {
        items.drop(DEFAULT_VISIBLE_FACET_COUNT).count { it.key in selectedKeys }
    } else {
        0
    }

    SectionBlock(title = title) {
        visibleItems.forEachIndexed { idx, item ->
            val isPicked = item.key in selectedKeys
            if (idx > 0) {
                HorizontalDivider(color = tokens.textPrimary.copy(alpha = 0.06f))
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .clickable { onToggleKey(item.key) }
                    .padding(vertical = 8.dp, horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = if (isPicked) TorrDeckIcons.CheckCircle else TorrDeckIcons.RadioButtonUnchecked,
                    contentDescription = null,
                    tint = if (isPicked) tokens.accent else tokens.textSecondary,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = item.label,
                    style = MaterialTheme.typography.bodyMedium,
                    color = tokens.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = if (displayFilterSize) "${item.count} · ${Formatters.bytes(item.totalSize)}" else "${item.count}",
                    style = MaterialTheme.typography.labelSmall.withTabularDigits(),
                    color = tokens.textSecondary
                )
            }
        }

        if (hasOverflow) {
            HorizontalDivider(color = tokens.textPrimary.copy(alpha = 0.06f))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(onClick = onToggleExpand)
                    .padding(vertical = 8.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                val expandText = when {
                    isExpanded -> "收起（仅显示前 $DEFAULT_VISIBLE_FACET_COUNT 项）"
                    hiddenSelectedCount > 0 -> "展开其余 ${items.size - DEFAULT_VISIBLE_FACET_COUNT} 项（含已选 $hiddenSelectedCount 项）"
                    else -> "展开其余 ${items.size - DEFAULT_VISIBLE_FACET_COUNT} 项（共 ${items.size} 项）"
                }
                Text(
                    text = expandText,
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                    color = tokens.accent
                )
                Spacer(modifier = Modifier.width(4.dp))
                Icon(
                    imageVector = if (isExpanded) TorrDeckIcons.KeyboardArrowUp else TorrDeckIcons.KeyboardArrowDown,
                    contentDescription = null,
                    tint = tokens.accent,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}

@Composable
fun TorrentSortSheetDialog(
    appState: AppState,
    onDismiss: () -> Unit
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        GlassContentCard(
            cornerRadius = 24.dp,
            isModalSheet = true,
            contentPadding = PaddingValues(0.dp),
            modifier = Modifier
                .padding(16.dp)
                .widthIn(max = 560.dp)
                .heightIn(max = 720.dp)
                .fillMaxWidth()
        ) {
            TorrentSortSheetContent(appState = appState, onDismiss = onDismiss)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TorrentSortSheetContent(
    appState: AppState,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val tokens = LocalTorrDeckTheme.current
    var showSortFieldMenu by remember { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("sheet_torrent_sort")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Spacer(modifier = Modifier.width(48.dp))
            Text(
                text = "排序与标签布局",
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = tokens.textPrimary,
                textAlign = TextAlign.Center,
                modifier = Modifier.weight(1f)
            )
            TextButton(
                onClick = {
                    appState.saveSettings()
                    onDismiss()
                },
                modifier = Modifier.testTag("sort_done_button")
            ) {
                Text("完成", fontWeight = FontWeight.SemiBold)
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
            SectionBlock(title = "排序方向") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(CircleShape)
                        .background(tokens.textSecondary.copy(alpha = 0.12f))
                        .padding(3.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    val descSelected = appState.settings.sortDescending
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(CircleShape)
                            .background(if (descSelected) tokens.accent else androidx.compose.ui.graphics.Color.Transparent)
                            .clickable {
                                appState.updateSettings { it.copy(sortDescending = true) }
                            }
                            .padding(vertical = 8.dp)
                            .testTag("sort_direction_desc"),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "降序",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = if (descSelected) androidx.compose.ui.graphics.Color.White else tokens.textPrimary
                        )
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(CircleShape)
                            .background(if (!descSelected) tokens.accent else androidx.compose.ui.graphics.Color.Transparent)
                            .clickable {
                                appState.updateSettings { it.copy(sortDescending = false) }
                            }
                            .padding(vertical = 8.dp)
                            .testTag("sort_direction_asc"),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "升序",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = if (!descSelected) androidx.compose.ui.graphics.Color.White else tokens.textPrimary
                        )
                    }
                }
            }

            SectionBlock(title = "排序方式") {
                Box(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { showSortFieldMenu = true }
                            .padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "排序依据",
                            style = MaterialTheme.typography.bodyMedium,
                            color = tokens.textPrimary,
                            modifier = Modifier.weight(1f)
                        )
                        Row(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(tokens.accent.copy(alpha = 0.12f))
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = appState.settings.sortField.displayName,
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                                color = tokens.accent
                            )
                            Icon(
                                imageVector = TorrDeckIcons.UnfoldMore,
                                contentDescription = null,
                                tint = tokens.accent,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }

                    DropdownMenu(
                        expanded = showSortFieldMenu,
                        onDismissRequest = { showSortFieldMenu = false }
                    ) {
                        TorrentSortField.entries.forEach { field ->
                            DropdownMenuItem(
                                text = { Text(field.displayName) },
                                trailingIcon = {
                                    if (appState.settings.sortField == field) {
                                        Icon(TorrDeckIcons.Check, contentDescription = null, tint = tokens.accent)
                                    }
                                },
                                onClick = {
                                    showSortFieldMenu = false
                                    appState.updateSettings { it.copy(sortField = field) }
                                }
                            )
                        }
                    }
                }
            }

            SectionBlock(
                title = "状态标签排序与显隐",
                footer = "点击眼睛图标可切换是否显示，拖拽右侧手柄或点击箭头可调整排序"
            ) {
                val order = appState.settings.customStatusOrder
                var draggingKey by remember { mutableStateOf<StatusTabKey?>(null) }
                var dragOffsetY by remember { mutableFloatStateOf(0f) }
                var rowHeightPx by remember { mutableFloatStateOf(120f) }

                order.forEachIndexed { index, item ->
                    if (index > 0) {
                        HorizontalDivider(color = tokens.textPrimary.copy(alpha = 0.06f))
                    }
                    val isDragging = draggingKey == item.key
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .zIndex(if (isDragging) 1f else 0f)
                            .offset {
                                IntOffset(x = 0, y = if (isDragging) dragOffsetY.roundToInt() else 0)
                            }
                            .onGloballyPositioned { coords ->
                                if (coords.size.height > 0) {
                                    rowHeightPx = coords.size.height.toFloat()
                                }
                            }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        IconButton(
                            onClick = {
                                val updated = order.mapIndexed { i, cfg ->
                                    if (i == index) cfg.copy(isVisible = !cfg.isVisible) else cfg
                                }
                                appState.updateSettings { it.copy(customStatusOrder = updated) }
                            },
                            modifier = Modifier
                                .size(34.dp)
                                .testTag("status_tab_visibility_${item.key.rawValue}")
                        ) {
                            Icon(
                                imageVector = if (item.isVisible) TorrDeckIcons.Visibility else TorrDeckIcons.VisibilityOff,
                                contentDescription = if (item.isVisible) "隐藏 ${item.key.displayName}" else "显示 ${item.key.displayName}",
                                tint = if (item.isVisible) tokens.accent else tokens.textSecondary,
                                modifier = Modifier.size(18.dp)
                            )
                        }

                        Text(
                            text = item.key.displayName,
                            style = MaterialTheme.typography.bodyMedium,
                            color = tokens.textPrimary,
                            modifier = Modifier.weight(1f)
                        )

                        IconButton(
                            enabled = index > 0,
                            onClick = {
                                if (index > 0) {
                                    val mutable = order.toMutableList()
                                    val moved = mutable.removeAt(index)
                                    mutable.add(index - 1, moved)
                                    appState.updateSettings { it.copy(customStatusOrder = mutable) }
                                }
                            },
                            modifier = Modifier
                                .size(30.dp)
                                .testTag("status_tab_move_up_${item.key.rawValue}")
                        ) {
                            Icon(
                                imageVector = TorrDeckIcons.ArrowUpward,
                                contentDescription = "上移",
                                tint = if (index > 0) tokens.textSecondary else tokens.textSecondary.copy(alpha = 0.25f),
                                modifier = Modifier.size(16.dp)
                            )
                        }

                        IconButton(
                            enabled = index < order.lastIndex,
                            onClick = {
                                if (index < order.lastIndex) {
                                    val mutable = order.toMutableList()
                                    val moved = mutable.removeAt(index)
                                    mutable.add(index + 1, moved)
                                    appState.updateSettings { it.copy(customStatusOrder = mutable) }
                                }
                            },
                            modifier = Modifier
                                .size(30.dp)
                                .testTag("status_tab_move_down_${item.key.rawValue}")
                        ) {
                            Icon(
                                imageVector = TorrDeckIcons.ArrowDownward,
                                contentDescription = "下移",
                                tint = if (index < order.lastIndex) tokens.textSecondary else tokens.textSecondary.copy(alpha = 0.25f),
                                modifier = Modifier.size(16.dp)
                            )
                        }

                        Icon(
                            imageVector = TorrDeckIcons.DragHandle,
                            contentDescription = "拖拽排序",
                            tint = tokens.textSecondary,
                            modifier = Modifier
                                .size(24.dp)
                                .pointerInput(item.key) {
                                    detectDragGestures(
                                        onDragStart = {
                                            draggingKey = item.key
                                            dragOffsetY = 0f
                                        },
                                        onDrag = { change, dragAmount ->
                                            change.consume()
                                            dragOffsetY += dragAmount.y
                                            val currentList = appState.settings.customStatusOrder
                                            val curIdx = currentList.indexOfFirst { it.key == item.key }
                                            if (curIdx >= 0 && rowHeightPx > 1f) {
                                                if (dragOffsetY > rowHeightPx * 0.6f && curIdx < currentList.lastIndex) {
                                                    val mutable = currentList.toMutableList()
                                                    val moved = mutable.removeAt(curIdx)
                                                    mutable.add(curIdx + 1, moved)
                                                    appState.updateSettings { it.copy(customStatusOrder = mutable) }
                                                    dragOffsetY -= rowHeightPx
                                                } else if (dragOffsetY < -rowHeightPx * 0.6f && curIdx > 0) {
                                                    val mutable = currentList.toMutableList()
                                                    val moved = mutable.removeAt(curIdx)
                                                    mutable.add(curIdx - 1, moved)
                                                    appState.updateSettings { it.copy(customStatusOrder = mutable) }
                                                    dragOffsetY += rowHeightPx
                                                }
                                            }
                                        },
                                        onDragEnd = {
                                            draggingKey = null
                                            dragOffsetY = 0f
                                        },
                                        onDragCancel = {
                                            draggingKey = null
                                            dragOffsetY = 0f
                                        }
                                    )
                                }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionBlock(
    title: String? = null,
    footer: String? = null,
    content: @Composable () -> Unit
) {
    val tokens = LocalTorrDeckTheme.current
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        if (!title.isNullOrEmpty()) {
            Text(
                text = title,
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                color = tokens.textSecondary,
                modifier = Modifier.padding(horizontal = 4.dp)
            )
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(tokens.textPrimary.copy(alpha = 0.045f))
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            content()
        }
        if (!footer.isNullOrEmpty()) {
            Text(
                text = footer,
                style = MaterialTheme.typography.labelSmall,
                color = tokens.textSecondary,
                modifier = Modifier.padding(horizontal = 4.dp)
            )
        }
    }
}

@Composable
private fun ToggleRow(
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
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange
        )
    }
}

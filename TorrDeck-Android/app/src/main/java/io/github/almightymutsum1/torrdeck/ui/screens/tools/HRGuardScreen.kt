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
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.almightymutsum1.torrdeck.core.engine.HRGuardEngine
import io.github.almightymutsum1.torrdeck.core.model.HRSatisfyMode
import io.github.almightymutsum1.torrdeck.core.model.SiteHRRule
import io.github.almightymutsum1.torrdeck.core.model.TorrentItem
import io.github.almightymutsum1.torrdeck.ui.components.GlassTopBackButton
import io.github.almightymutsum1.torrdeck.ui.components.GlassTopBar
import io.github.almightymutsum1.torrdeck.ui.theme.GlassChip
import io.github.almightymutsum1.torrdeck.ui.theme.GlassContentCard
import io.github.almightymutsum1.torrdeck.ui.theme.LocalTorrDeckTheme
import io.github.almightymutsum1.torrdeck.ui.theme.TorrDeckIcons
import io.github.almightymutsum1.torrdeck.ui.theme.withTabularDigits
import java.util.Locale
import java.util.UUID
import kotlin.math.max

private enum class HRGuardTab(val label: String) {
    AT_RISK("保护中"),
    SATISFIED("已达标"),
    RULES("规则配置")
}

@Immutable
private data class HREvaluatedTorrent(
    val torrent: TorrentItem,
    val evaluation: HRGuardEngine.HREvaluation,
    val normalizedDomain: String
)

private data class HRRuleEditorRequest(
    val initialRule: SiteHRRule? = null,
    val prefillDomain: String = "",
    val prefillTemplate: HRGuardEngine.HRRuleTemplate? = null
)

@Composable
fun HRGuardScreen(
    torrents: List<TorrentItem>,
    rules: List<SiteHRRule>,
    onUpdateRules: (List<SiteHRRule>) -> Unit,
    onSelectTorrent: (TorrentItem) -> Unit,
    onSyncShareLimits: (TorrentItem, SiteHRRule) -> Unit,
    onNavigateBack: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val tokens = LocalTorrDeckTheme.current

    var selectedTab by remember { mutableStateOf(HRGuardTab.AT_RISK) }
    var editorRequest by remember { mutableStateOf<HRRuleEditorRequest?>(null) }
    var showActiveSitesPicker by remember { mutableStateOf(false) }

    val evaluatedData = remember(torrents, rules) {
        val index = HRGuardEngine.buildIndex(rules)
        val atRisk = mutableListOf<HREvaluatedTorrent>()
        val satisfied = mutableListOf<HREvaluatedTorrent>()
        val siteCounts = linkedMapOf<String, Int>()

        for (torrent in torrents) {
            val domain = extractSelectableDomain(torrent.trackerDomain)
            if (domain != null) {
                siteCounts[domain] = (siteCounts[domain] ?: 0) + 1
            }
            val evaluation = HRGuardEngine.evaluate(torrent, index)
            when (evaluation.state) {
                HRGuardEngine.HRStateKind.AT_RISK -> {
                    atRisk.add(
                        HREvaluatedTorrent(
                            torrent = torrent,
                            evaluation = evaluation,
                            normalizedDomain = domain ?: torrent.trackerDomain
                        )
                    )
                }
                HRGuardEngine.HRStateKind.SATISFIED -> {
                    satisfied.add(
                        HREvaluatedTorrent(
                            torrent = torrent,
                            evaluation = evaluation,
                            normalizedDomain = domain ?: torrent.trackerDomain
                        )
                    )
                }
                HRGuardEngine.HRStateKind.UNTRACKED -> Unit
            }
        }

        atRisk.sortWith(
            compareBy<HREvaluatedTorrent> { it.evaluation.remainingSeedingSeconds }
                .thenByDescending { it.evaluation.ratioProgress }
                .thenBy { it.torrent.name.lowercase(Locale.ROOT) }
        )
        satisfied.sortWith(
            compareByDescending<HREvaluatedTorrent> { it.evaluation.seedingSeconds }
                .thenBy { it.torrent.name.lowercase(Locale.ROOT) }
        )

        val sortedSites = siteCounts.entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .map { it.key to it.value }

        Triple(atRisk.toList(), satisfied.toList(), sortedSites)
    }

    val atRiskItems = evaluatedData.first
    val satisfiedItems = evaluatedData.second
    val activeSitesWithCount = evaluatedData.third
    val activeDomains = remember(activeSitesWithCount) { activeSitesWithCount.map { it.first } }
    val enabledRuleCount = remember(rules) { rules.count { it.enabled } }
    val configuredDomains = remember(rules) {
        rules.mapTo(mutableSetOf()) { normalizeRuleDomain(it.trackerDomain) }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .testTag("screen_hr_guard")
    ) {
        GlassTopBar(
            title = "H&R 保种守护",
            leadingOverride = onNavigateBack?.let { callback ->
                { GlassTopBackButton(onClick = callback) }
            },
            actions = {
                GlassChip(
                    title = "添加规则",
                    icon = TorrDeckIcons.Add,
                    isSelected = true,
                    accent = tokens.accent,
                    onClick = { editorRequest = HRRuleEditorRequest() },
                    modifier = Modifier.testTag("hr_add_rule_button")
                )
            }
        )

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.navigationBars)
                .testTag("hr_lazy_column"),
            contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 4.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item(key = "hr_summary_metrics") {
                HRSummaryMetricRow(
                    atRiskCount = atRiskItems.size,
                    satisfiedCount = satisfiedItems.size,
                    ruleCount = rules.size,
                    enabledRuleCount = enabledRuleCount,
                    onSelectTab = { selectedTab = it }
                )
            }

            item(key = "hr_segmented_tabs") {
                HRSegmentedTabBar(
                    selectedTab = selectedTab,
                    atRiskCount = atRiskItems.size,
                    satisfiedCount = satisfiedItems.size,
                    ruleCount = rules.size,
                    onSelectTab = { selectedTab = it }
                )
            }

            when (selectedTab) {
                HRGuardTab.AT_RISK -> {
                    if (atRiskItems.isEmpty()) {
                        item(key = "hr_at_risk_empty") {
                            if (enabledRuleCount == 0) {
                                HREmptyStateCard(
                                    icon = TorrDeckIcons.Shield,
                                    iconTint = tokens.accent,
                                    title = "尚未启用 H&R 站点规则",
                                    subtitle = "添加站点做种时长或分享率要求后，将自动追踪未达标任务并在删种时提前预警。",
                                    actionLabel = "添加首条规则",
                                    actionTag = "hr_empty_add_rule_button",
                                    onAction = { editorRequest = HRRuleEditorRequest() }
                                )
                            } else {
                                HREmptyStateCard(
                                    icon = TorrDeckIcons.VerifiedUser,
                                    iconTint = tokens.uploadGreen,
                                    title = "当前无未达标任务",
                                    subtitle = if (satisfiedItems.isNotEmpty()) {
                                        "所有命中规则的任务（共 ${satisfiedItems.size} 个）均已达标，可放心管理。"
                                    } else {
                                        "当前种子列表中暂无命中启用规则的未达标任务。"
                                    }
                                )
                            }
                        }
                    } else {
                        items(
                            items = atRiskItems,
                            key = { "hr_risk_${it.torrent.id}" }
                        ) { entry ->
                            HRAtRiskTorrentCard(
                                entry = entry,
                                onSelect = { onSelectTorrent(entry.torrent) },
                                onSyncShareLimits = {
                                    entry.evaluation.matchedRule?.let { rule ->
                                        onSyncShareLimits(entry.torrent, rule)
                                    }
                                }
                            )
                        }
                    }
                }

                HRGuardTab.SATISFIED -> {
                    if (satisfiedItems.isEmpty()) {
                        item(key = "hr_satisfied_empty") {
                            HREmptyStateCard(
                                icon = TorrDeckIcons.CheckCircle,
                                iconTint = tokens.textSecondary,
                                title = "暂无已达标任务",
                                subtitle = if (enabledRuleCount == 0) {
                                    "请先在「规则配置」中启用或添加站点 H&R 规则。"
                                } else {
                                    "任务满足做种时长或分享率要求后会归入此处，便于安全清理。"
                                }
                            )
                        }
                    } else {
                        items(
                            items = satisfiedItems,
                            key = { "hr_safe_${it.torrent.id}" }
                        ) { entry ->
                            HRSatisfiedTorrentCard(
                                entry = entry,
                                onSelect = { onSelectTorrent(entry.torrent) }
                            )
                        }
                    }
                }

                HRGuardTab.RULES -> {
                    item(key = "hr_rules_quick_add") {
                        HRRuleQuickAddCard(
                            activeSitesWithCount = activeSitesWithCount,
                            configuredDomains = configuredDomains,
                            expandedSites = showActiveSitesPicker,
                            onToggleSites = { showActiveSitesPicker = !showActiveSitesPicker },
                            onSelectDomain = { domain ->
                                val existing = rules.firstOrNull {
                                    normalizeRuleDomain(it.trackerDomain) == normalizeRuleDomain(domain)
                                }
                                editorRequest = HRRuleEditorRequest(
                                    initialRule = existing,
                                    prefillDomain = domain
                                )
                            },
                            onSelectTemplate = { template ->
                                editorRequest = HRRuleEditorRequest(prefillTemplate = template)
                            }
                        )
                    }

                    if (rules.isEmpty()) {
                        item(key = "hr_rules_empty") {
                            HREmptyStateCard(
                                icon = TorrDeckIcons.Tune,
                                iconTint = tokens.accent,
                                title = "暂无已配置规则",
                                subtitle = "可从上方快速导入当前服务器站点，或使用常见 H&R 模板一键创建。",
                                actionLabel = "手动添加规则",
                                actionTag = "hr_rules_empty_add_button",
                                onAction = { editorRequest = HRRuleEditorRequest() }
                            )
                        }
                    } else {
                        items(
                            items = rules,
                            key = { "hr_rule_${it.id}" }
                        ) { rule ->
                            HRRuleConfigCard(
                                rule = rule,
                                onToggleEnabled = { enabled ->
                                    onUpdateRules(
                                        rules.map { current ->
                                            if (current.id == rule.id) current.copy(enabled = enabled) else current
                                        }
                                    )
                                },
                                onEdit = {
                                    editorRequest = HRRuleEditorRequest(initialRule = rule)
                                },
                                onDelete = {
                                    onUpdateRules(rules.filterNot { it.id == rule.id })
                                }
                            )
                        }
                    }
                }
            }
        }
    }

    editorRequest?.let { req ->
        HRRuleEditorSheet(
            initialRule = req.initialRule,
            prefillDomain = req.prefillDomain,
            prefillTemplate = req.prefillTemplate,
            activeDomains = activeDomains,
            onDismiss = { editorRequest = null },
            onSave = { savedRule ->
                val updated = upsertHRRule(rules, savedRule)
                onUpdateRules(updated)
                editorRequest = null
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun HRRuleEditorSheet(
    initialRule: SiteHRRule? = null,
    prefillDomain: String = "",
    prefillTemplate: HRGuardEngine.HRRuleTemplate? = null,
    activeDomains: List<String> = emptyList(),
    onDismiss: () -> Unit,
    onSave: (SiteHRRule) -> Unit,
    modifier: Modifier = Modifier
) {
    val tokens = LocalTorrDeckTheme.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var domainInput by remember(initialRule?.id, prefillDomain) {
        mutableStateOf(initialRule?.trackerDomain ?: prefillDomain)
    }
    var displayNameInput by remember(initialRule?.id, prefillDomain) {
        mutableStateOf(
            initialRule?.displayName ?: when {
                prefillDomain == "*" -> "全局默认规则"
                prefillDomain.isNotBlank() -> prefillDomain
                else -> ""
            }
        )
    }
    var hoursInput by remember(initialRule?.id, prefillTemplate) {
        val initialHours = initialRule?.minSeedingHours ?: prefillTemplate?.minSeedingHours ?: 72.0
        mutableStateOf(formatEditableNumber(initialHours))
    }
    var ratioInput by remember(initialRule?.id, prefillTemplate) {
        val initialRatio = initialRule?.minRatio ?: prefillTemplate?.minRatio ?: 1.0
        mutableStateOf(formatEditableNumber(initialRatio))
    }
    var satisfyMode by remember(initialRule?.id, prefillTemplate) {
        mutableStateOf(
            initialRule?.satisfyMode ?: prefillTemplate?.satisfyMode ?: HRSatisfyMode.ANY
        )
    }
    var validationError by remember { mutableStateOf<String?>(null) }

    val parsedHours = hoursInput.trim().toDoubleOrNull()
    val parsedRatio = ratioInput.trim().toDoubleOrNull()
    val normalizedPreview = remember(domainInput) { normalizeRuleDomain(domainInput) }
    val sheetBg = if (tokens.isDark) Color(0xFF1C1C1E) else Color(0xFFFDFDFF)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = sheetBg,
        contentColor = tokens.textPrimary,
        dragHandle = { BottomSheetDefaults.DragHandle() },
        modifier = modifier.testTag("hr_rule_editor_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .windowInsetsPadding(WindowInsets.navigationBars)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = if (initialRule == null) "添加 H&R 规则" else "编辑 H&R 规则",
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold
                    ),
                    color = tokens.textPrimary
                )
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("hr_editor_close_button")
                ) {
                    Icon(
                        imageVector = TorrDeckIcons.Close,
                        contentDescription = "关闭",
                        tint = tokens.textSecondary
                    )
                }
            }

            // Quick-fill templates
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = TorrDeckIcons.AutoAwesome,
                        contentDescription = null,
                        tint = tokens.accent,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = "常见模板快填",
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = tokens.textSecondary
                    )
                }
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    items(
                        items = HRGuardEngine.templates,
                        key = { "editor_tpl_${it.name}" }
                    ) { template ->
                        val isMatch = parsedHours == template.minSeedingHours &&
                            parsedRatio == template.minRatio &&
                            satisfyMode == template.satisfyMode
                        GlassChip(
                            title = template.name,
                            isSelected = isMatch,
                            onClick = {
                                hoursInput = formatEditableNumber(template.minSeedingHours)
                                ratioInput = formatEditableNumber(template.minRatio)
                                satisfyMode = template.satisfyMode
                                validationError = null
                            },
                            modifier = Modifier.testTag("hr_editor_template_${template.name}")
                        )
                    }
                }
            }

            // Domain input + wildcard & active-site picker
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = domainInput,
                    onValueChange = {
                        domainInput = it
                        validationError = null
                    },
                    label = { Text("Tracker 域名（支持 * 全局兜底）") },
                    placeholder = { Text("例如 tracker.example.org 或 *") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("hr_editor_domain_input")
                )

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    GlassChip(
                        title = "* 全局兜底",
                        icon = TorrDeckIcons.Language,
                        isSelected = normalizedPreview == "*",
                        onClick = {
                            domainInput = "*"
                            if (displayNameInput.isBlank()) {
                                displayNameInput = "全局默认规则"
                            }
                            validationError = null
                        },
                        modifier = Modifier.testTag("hr_editor_wildcard_chip")
                    )

                    activeDomains.take(12).forEach { domain ->
                        val selected = normalizedPreview == domain
                        GlassChip(
                            title = domain,
                            isSelected = selected,
                            onClick = {
                                domainInput = domain
                                if (displayNameInput.isBlank() || displayNameInput == "全局默认规则") {
                                    displayNameInput = domain
                                }
                                validationError = null
                            },
                            modifier = Modifier.testTag("hr_editor_site_chip_$domain")
                        )
                    }
                }
            }

            OutlinedTextField(
                value = displayNameInput,
                onValueChange = { displayNameInput = it },
                label = { Text("显示名称（选填）") },
                placeholder = { Text("默认使用域名或全局规则") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("hr_editor_name_input")
            )

            // Seeding hours + ratio thresholds
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = hoursInput,
                    onValueChange = {
                        hoursInput = it
                        validationError = null
                    },
                    label = { Text("最短做种 (小时)") },
                    placeholder = { Text("0 = 不限") },
                    supportingText = {
                        val hint = when {
                            parsedHours == null -> "请输入数字"
                            parsedHours <= 0.0 -> "不要求做种时长"
                            else -> "约 ${formatHRDuration((parsedHours * 3600.0).toLong())}"
                        }
                        Text(hint, style = MaterialTheme.typography.labelSmall.withTabularDigits())
                    },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("hr_editor_hours_input")
                )

                OutlinedTextField(
                    value = ratioInput,
                    onValueChange = {
                        ratioInput = it
                        validationError = null
                    },
                    label = { Text("最低分享率") },
                    placeholder = { Text("0 = 不限") },
                    supportingText = {
                        val hint = when {
                            parsedRatio == null -> "请输入数字"
                            parsedRatio <= 0.0 -> "不要求分享率"
                            else -> "达 ${formatRatio(parsedRatio)} 即免责"
                        }
                        Text(hint, style = MaterialTheme.typography.labelSmall.withTabularDigits())
                    },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("hr_editor_ratio_input")
                )
            }

            // Satisfy mode selector
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "达标判定方式",
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = tokens.textSecondary
                )
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    val modes = listOf(
                        HRSatisfyMode.ANY to "任一达标 (或)",
                        HRSatisfyMode.ALL to "同时达标 (且)"
                    )
                    modes.forEachIndexed { index, (mode, label) ->
                        SegmentedButton(
                            selected = satisfyMode == mode,
                            onClick = { satisfyMode = mode },
                            shape = SegmentedButtonDefaults.itemShape(index = index, count = modes.size),
                            modifier = Modifier.testTag(
                                if (mode == HRSatisfyMode.ANY) "hr_editor_mode_any" else "hr_editor_mode_all"
                            )
                        ) {
                            Text(
                                text = label,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.labelMedium
                            )
                        }
                    }
                }
                Text(
                    text = if (satisfyMode == HRSatisfyMode.ANY) {
                        "满足做种时长或分享率任意一项即视为达标（多数 PT 站点规则）。"
                    } else {
                        "必须同时达到做种时长与分享率两项要求才视为达标。"
                    },
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.5.sp),
                    color = tokens.textSecondary
                )
            }

            if (!validationError.isNullOrEmpty()) {
                Text(
                    text = validationError.orEmpty(),
                    style = MaterialTheme.typography.labelMedium,
                    color = tokens.red,
                    modifier = Modifier.testTag("hr_editor_validation_error")
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp, bottom = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("hr_editor_cancel_button")
                ) {
                    Text("取消")
                }
                Button(
                    onClick = {
                        val normalized = normalizeRuleDomain(domainInput)
                        val hours = hoursInput.trim().ifEmpty { "0" }.toDoubleOrNull()
                        val ratio = ratioInput.trim().ifEmpty { "0" }.toDoubleOrNull()
                        when {
                            normalized.isBlank() -> {
                                validationError = "请输入站点 Tracker 域名，或选择 * 全局兜底。"
                            }
                            hours == null || hours < 0.0 || ratio == null || ratio < 0.0 -> {
                                validationError = "做种时长与分享率需为非负数字。"
                            }
                            hours <= 0.0 && ratio <= 0.0 -> {
                                validationError = "做种时长与分享率至少需设置一项大于 0。"
                            }
                            else -> {
                                val resolvedName = displayNameInput.trim().ifBlank {
                                    if (normalized == "*") "全局默认规则" else normalized
                                }
                                onSave(
                                    SiteHRRule(
                                        id = initialRule?.id ?: UUID.randomUUID().toString(),
                                        trackerDomain = normalized,
                                        displayName = resolvedName,
                                        minSeedingHours = hours,
                                        minRatio = ratio,
                                        satisfyMode = satisfyMode,
                                        enabled = initialRule?.enabled ?: true
                                    )
                                )
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = tokens.accent,
                        contentColor = Color.White
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("hr_editor_save_button")
                ) {
                    Text(if (initialRule == null) "保存规则" else "更新规则")
                }
            }
        }
    }
}

/**
 * High-visibility warning card for single & batch delete dialogs when selected torrents
 * have not yet satisfied their site H&R requirements.
 */
@Composable
fun HRDeleteWarningBanner(
    summary: HRGuardEngine.HRDeleteWarningSummary,
    modifier: Modifier = Modifier
) {
    if (!summary.hasRisk || summary.atRiskCount <= 0) return

    val tokens = LocalTorrDeckTheme.current
    val shape = RoundedCornerShape(14.dp)
    val bgColor = tokens.orange.copy(alpha = if (tokens.isDark) 0.18f else 0.13f)
    val borderColor = tokens.red.copy(alpha = if (tokens.isDark) 0.55f else 0.45f)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(bgColor, shape)
            .border(width = 1.dp, color = borderColor, shape = shape)
            .padding(horizontal = 12.dp, vertical = 10.dp)
            .testTag("hr_delete_warning_banner"),
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            Icon(
                imageVector = TorrDeckIcons.Warning,
                contentDescription = null,
                tint = tokens.red,
                modifier = Modifier.size(18.dp)
            )
            Text(
                text = "H&R 风险警告：${summary.atRiskCount} 个种子尚未达标",
                style = MaterialTheme.typography.labelLarge.copy(
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold
                ).withTabularDigits(),
                color = tokens.red,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }

        if (summary.affectedSites.isNotEmpty()) {
            val previewSites = summary.affectedSites.take(3).joinToString("、")
            val suffix = if (summary.affectedSites.size > 3) {
                " 等 ${summary.affectedSites.size} 个站点"
            } else {
                ""
            }
            Text(
                text = "涉及站点：$previewSites$suffix",
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
                color = tokens.textPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }

        if (summary.maxRemainingSeconds > 0L) {
            Text(
                text = "最长还需做种：${formatHRDuration(summary.maxRemainingSeconds)}",
                style = MaterialTheme.typography.labelSmall.copy(
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                ).withTabularDigits(),
                color = tokens.orange
            )
        }

        Text(
            text = "提前删种可能触发站点 H&R 警告或扣分，请确认后再执行删除。",
            style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.5.sp),
            color = tokens.textSecondary
        )
    }
}

/**
 * Compact H&R status pill for torrent list rows and headers.
 * Renders nothing when [evaluation] state is [HRGuardEngine.HRStateKind.UNTRACKED].
 */
@Composable
fun HRStatusChip(
    evaluation: HRGuardEngine.HREvaluation,
    compact: Boolean = true,
    modifier: Modifier = Modifier
) {
    val tokens = LocalTorrDeckTheme.current
    when (evaluation.state) {
        HRGuardEngine.HRStateKind.UNTRACKED -> return

        HRGuardEngine.HRStateKind.AT_RISK -> {
            val label = when {
                evaluation.remainingSeedingSeconds > 0L -> {
                    val timeStr = formatHRDurationCompact(evaluation.remainingSeedingSeconds)
                    if (compact) "H&R 剩 $timeStr" else "H&R 保护中 · 剩 $timeStr"
                }
                evaluation.requiredRatio > 0.0 -> {
                    val ratioStr = formatRatio(evaluation.requiredRatio)
                    if (compact) "H&R 需 ${ratioStr}x" else "H&R 保护中 · 需分享率 $ratioStr"
                }
                else -> if (compact) "H&R 未达标" else "H&R 保护中"
            }
            Row(
                modifier = modifier
                    .clip(CircleShape)
                    .background(tokens.orange.copy(alpha = if (tokens.isDark) 0.22f else 0.16f))
                    .padding(
                        horizontal = if (compact) 7.dp else 9.dp,
                        vertical = if (compact) 2.5.dp else 4.dp
                    )
                    .testTag("hr_status_chip_at_risk"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                if (!compact) {
                    Icon(
                        imageVector = TorrDeckIcons.Shield,
                        contentDescription = null,
                        tint = tokens.orange,
                        modifier = Modifier.size(13.dp)
                    )
                }
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = if (compact) 10.5.sp else 11.5.sp,
                        fontWeight = FontWeight.SemiBold
                    ).withTabularDigits(),
                    color = tokens.orange,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        HRGuardEngine.HRStateKind.SATISFIED -> {
            Row(
                modifier = modifier
                    .clip(CircleShape)
                    .background(tokens.uploadGreen.copy(alpha = if (tokens.isDark) 0.22f else 0.15f))
                    .padding(
                        horizontal = if (compact) 7.dp else 9.dp,
                        vertical = if (compact) 2.5.dp else 4.dp
                    )
                    .testTag("hr_status_chip_satisfied"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                if (!compact) {
                    Icon(
                        imageVector = TorrDeckIcons.CheckCircle,
                        contentDescription = null,
                        tint = tokens.uploadGreen,
                        modifier = Modifier.size(13.dp)
                    )
                }
                Text(
                    text = if (compact) "H&R ✓" else "H&R 已达标",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = if (compact) 10.5.sp else 11.5.sp,
                        fontWeight = FontWeight.SemiBold
                    ).withTabularDigits(),
                    color = tokens.uploadGreen,
                    maxLines = 1
                )
            }
        }
    }
}

/**
 * Dual-progress H&R card for Torrent Detail Overview.
 * Renders nothing when [evaluation] state is [HRGuardEngine.HRStateKind.UNTRACKED].
 */
@Composable
fun HRDetailProgressCard(
    evaluation: HRGuardEngine.HREvaluation,
    onSyncShareLimits: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    if (evaluation.state == HRGuardEngine.HRStateKind.UNTRACKED) return

    val tokens = LocalTorrDeckTheme.current
    val isAtRisk = evaluation.state == HRGuardEngine.HRStateKind.AT_RISK
    val rule = evaluation.matchedRule
    val cardTint = if (isAtRisk) {
        tokens.orange.copy(alpha = if (tokens.isDark) 0.12f else 0.08f)
    } else {
        tokens.uploadGreen.copy(alpha = if (tokens.isDark) 0.12f else 0.07f)
    }

    GlassContentCard(
        cornerRadius = 18.dp,
        tint = cardTint,
        modifier = modifier
            .fillMaxWidth()
            .testTag("hr_detail_progress_card")
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(
                            (if (isAtRisk) tokens.orange else tokens.uploadGreen).copy(alpha = 0.18f)
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (isAtRisk) TorrDeckIcons.Shield else TorrDeckIcons.VerifiedUser,
                        contentDescription = null,
                        tint = if (isAtRisk) tokens.orange else tokens.uploadGreen,
                        modifier = Modifier.size(18.dp)
                    )
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = "H&R 保种守护",
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontSize = 14.5.sp,
                            fontWeight = FontWeight.SemiBold
                        ),
                        color = tokens.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (rule != null) {
                        val modeLabel = if (rule.satisfyMode == HRSatisfyMode.ANY) "任一达标" else "需同时达标"
                        Text(
                            text = "${rule.displayName.ifBlank { rule.trackerDomain }} · $modeLabel",
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.5.sp),
                            color = tokens.textSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                HRStatusChip(evaluation = evaluation, compact = true)
            }

            HRDualProgressBars(evaluation = evaluation)

            if (isAtRisk && onSyncShareLimits != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    HRSyncLimitsPillButton(
                        label = "下发服务端限制",
                        onClick = onSyncShareLimits,
                        modifier = Modifier.testTag("hr_detail_sync_limits_button")
                    )
                }
            } else if (!isAtRisk) {
                Text(
                    text = "${satisfiedBadgeLabel(evaluation)}，可安全停止或清理该任务。",
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
                    color = tokens.uploadGreen
                )
            }
        }
    }
}

@Composable
private fun HRSummaryMetricRow(
    atRiskCount: Int,
    satisfiedCount: Int,
    ruleCount: Int,
    enabledRuleCount: Int,
    onSelectTab: (HRGuardTab) -> Unit
) {
    val tokens = LocalTorrDeckTheme.current

    GlassContentCard(
        cornerRadius = 20.dp,
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("hr_summary_card")
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            HRSummaryMetricItem(
                value = atRiskCount.toString(),
                label = "保护中",
                sublabel = "未达标",
                valueColor = if (atRiskCount > 0) tokens.orange else tokens.textSecondary,
                onClick = { onSelectTab(HRGuardTab.AT_RISK) },
                modifier = Modifier
                    .weight(1f)
                    .testTag("hr_metric_at_risk")
            )

            Box(
                modifier = Modifier
                    .width(0.75.dp)
                    .height(34.dp)
                    .background(tokens.textPrimary.copy(alpha = 0.08f))
            )

            HRSummaryMetricItem(
                value = satisfiedCount.toString(),
                label = "已达标",
                sublabel = "可安全清理",
                valueColor = if (satisfiedCount > 0) tokens.uploadGreen else tokens.textSecondary,
                onClick = { onSelectTab(HRGuardTab.SATISFIED) },
                modifier = Modifier
                    .weight(1f)
                    .testTag("hr_metric_satisfied")
            )

            Box(
                modifier = Modifier
                    .width(0.75.dp)
                    .height(34.dp)
                    .background(tokens.textPrimary.copy(alpha = 0.08f))
            )

            HRSummaryMetricItem(
                value = ruleCount.toString(),
                label = "已配规则",
                sublabel = "$enabledRuleCount 条启用",
                valueColor = tokens.accent,
                onClick = { onSelectTab(HRGuardTab.RULES) },
                modifier = Modifier
                    .weight(1f)
                    .testTag("hr_metric_rules")
            )
        }
    }
}

@Composable
private fun HRSummaryMetricItem(
    value: String,
    label: String,
    sublabel: String,
    valueColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val tokens = LocalTorrDeckTheme.current
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp, horizontal = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Text(
            text = value,
            style = MaterialTheme.typography.titleLarge.copy(
                fontSize = 21.sp,
                fontWeight = FontWeight.Bold
            ).withTabularDigits(),
            color = valueColor,
            maxLines = 1
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium.copy(
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold
            ),
            color = tokens.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = sublabel,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp).withTabularDigits(),
            color = tokens.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun HRSegmentedTabBar(
    selectedTab: HRGuardTab,
    atRiskCount: Int,
    satisfiedCount: Int,
    ruleCount: Int,
    onSelectTab: (HRGuardTab) -> Unit
) {
    val tokens = LocalTorrDeckTheme.current
    val trackColor = if (tokens.isDark) {
        Color.White.copy(alpha = 0.10f)
    } else {
        Color.Black.copy(alpha = 0.06f)
    }
    val thumbColor = if (tokens.isDark) {
        Color.White.copy(alpha = 0.22f)
    } else {
        Color.White
    }

    val tabs = listOf(
        Triple(HRGuardTab.AT_RISK, "保护中 ($atRiskCount)", "hr_tab_at_risk"),
        Triple(HRGuardTab.SATISFIED, "已达标 ($satisfiedCount)", "hr_tab_satisfied"),
        Triple(HRGuardTab.RULES, "规则配置 ($ruleCount)", "hr_tab_rules")
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(CircleShape)
            .background(trackColor)
            .padding(3.dp)
            .testTag("hr_tab_bar"),
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        for ((tab, title, tag) in tabs) {
            val isSelected = tab == selectedTab
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(CircleShape)
                    .background(if (isSelected) thumbColor else Color.Transparent)
                    .clickable { onSelectTab(tab) }
                    .padding(horizontal = 6.dp, vertical = 7.dp)
                    .testTag(tag),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontSize = 12.sp,
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium
                    ).withTabularDigits(),
                    color = if (isSelected) tokens.textPrimary else tokens.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun HRAtRiskTorrentCard(
    entry: HREvaluatedTorrent,
    onSelect: () -> Unit,
    onSyncShareLimits: () -> Unit
) {
    val tokens = LocalTorrDeckTheme.current
    val torrent = entry.torrent
    val evaluation = entry.evaluation
    val rule = evaluation.matchedRule

    GlassContentCard(
        cornerRadius = 18.dp,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onSelect)
            .testTag("hr_at_risk_row_${torrent.id}")
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = torrent.name,
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontSize = 14.5.sp,
                            fontWeight = FontWeight.SemiBold
                        ),
                        color = tokens.textPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        HRDomainTag(domain = entry.normalizedDomain)
                        if (rule != null) {
                            val modeTag = if (rule.satisfyMode == HRSatisfyMode.ANY) "任一达标" else "同时达标"
                            Text(
                                text = modeTag,
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                                color = tokens.textSecondary,
                                maxLines = 1
                            )
                        }
                    }
                }

                Icon(
                    imageVector = TorrDeckIcons.KeyboardArrowRight,
                    contentDescription = null,
                    tint = tokens.textSecondary.copy(alpha = 0.65f),
                    modifier = Modifier
                        .padding(top = 2.dp)
                        .size(18.dp)
                )
            }

            HRDualProgressBars(evaluation = evaluation)

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = TorrDeckIcons.Schedule,
                        contentDescription = null,
                        tint = tokens.orange,
                        modifier = Modifier.size(14.dp)
                    )
                    Text(
                        text = if (evaluation.remainingSeedingSeconds > 0L) {
                            "还需做种 ${formatHRDuration(evaluation.remainingSeedingSeconds)}"
                        } else if (evaluation.requiredRatio > 0.0) {
                            "需达到分享率 ${formatRatio(evaluation.requiredRatio)}"
                        } else {
                            "保护中"
                        },
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        ).withTabularDigits(),
                        color = tokens.orange,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                if (rule != null) {
                    HRSyncLimitsPillButton(
                        label = "下发服务端限制",
                        onClick = onSyncShareLimits,
                        modifier = Modifier.testTag("hr_sync_limits_${torrent.id}")
                    )
                }
            }
        }
    }
}

@Composable
private fun HRSatisfiedTorrentCard(
    entry: HREvaluatedTorrent,
    onSelect: () -> Unit
) {
    val tokens = LocalTorrDeckTheme.current
    val torrent = entry.torrent
    val evaluation = entry.evaluation

    GlassContentCard(
        cornerRadius = 18.dp,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onSelect)
            .testTag("hr_satisfied_row_${torrent.id}")
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = torrent.name,
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.SemiBold
                    ),
                    color = tokens.textPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Icon(
                    imageVector = TorrDeckIcons.KeyboardArrowRight,
                    contentDescription = null,
                    tint = tokens.textSecondary.copy(alpha = 0.65f),
                    modifier = Modifier.size(18.dp)
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.weight(1f, fill = false)
                ) {
                    HRDomainTag(domain = entry.normalizedDomain)
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(tokens.uploadGreen.copy(alpha = 0.16f))
                            .padding(horizontal = 8.dp, vertical = 3.dp)
                    ) {
                        Text(
                            text = satisfiedBadgeLabel(evaluation),
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold
                            ),
                            color = tokens.uploadGreen,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            Text(
                text = "已做种 ${formatHRDuration(evaluation.seedingSeconds)} · 分享率 ${formatRatio(evaluation.currentRatio)}",
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.5.sp).withTabularDigits(),
                color = tokens.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HRRuleQuickAddCard(
    activeSitesWithCount: List<Pair<String, Int>>,
    configuredDomains: Set<String>,
    expandedSites: Boolean,
    onToggleSites: () -> Unit,
    onSelectDomain: (String) -> Unit,
    onSelectTemplate: (HRGuardEngine.HRRuleTemplate) -> Unit
) {
    val tokens = LocalTorrDeckTheme.current

    GlassContentCard(
        cornerRadius = 20.dp,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("hr_quick_add_card")
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = TorrDeckIcons.Dns,
                        contentDescription = null,
                        tint = tokens.accent,
                        modifier = Modifier.size(17.dp)
                    )
                    Text(
                        text = "快捷添加规则",
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontSize = 14.5.sp,
                            fontWeight = FontWeight.SemiBold
                        ),
                        color = tokens.textPrimary
                    )
                }

                GlassChip(
                    title = "从当前服务器站点添加",
                    icon = TorrDeckIcons.Add,
                    isSelected = expandedSites,
                    onClick = onToggleSites,
                    modifier = Modifier.testTag("hr_add_from_sites_button")
                )
            }

            AnimatedVisibility(visible = expandedSites) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 2.dp)
                        .testTag("hr_active_sites_picker")
                ) {
                    if (activeSitesWithCount.isEmpty()) {
                        Text(
                            text = "当前服务器种子列表中未检测到可用 Tracker 域名，可直接使用 * 全局兜底规则。",
                            style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
                            color = tokens.textSecondary
                        )
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        val hasWildcard = "*" in configuredDomains
                        GlassChip(
                            title = if (hasWildcard) "* 全局兜底 (已配)" else "* 全局兜底",
                            icon = TorrDeckIcons.Language,
                            isSelected = hasWildcard,
                            onClick = { onSelectDomain("*") },
                            modifier = Modifier.testTag("hr_quick_site_wildcard")
                        )

                        activeSitesWithCount.forEach { (domain, count) ->
                            val isConfigured = domain in configuredDomains
                            GlassChip(
                                title = if (isConfigured) "$domain ($count · 已配)" else "$domain ($count)",
                                isSelected = isConfigured,
                                onClick = { onSelectDomain(domain) },
                                modifier = Modifier.testTag("hr_quick_site_$domain")
                            )
                        }
                    }
                }
            }

            HorizontalDivider(color = tokens.textPrimary.copy(alpha = 0.08f))

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "常用模板",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold
                    ),
                    color = tokens.textSecondary
                )
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    items(
                        items = HRGuardEngine.templates,
                        key = { "quick_tpl_${it.name}" }
                    ) { template ->
                        GlassChip(
                            title = template.name,
                            icon = TorrDeckIcons.AutoAwesome,
                            onClick = { onSelectTemplate(template) },
                            modifier = Modifier.testTag("hr_template_chip_${template.name}")
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun HRRuleConfigCard(
    rule: SiteHRRule,
    onToggleEnabled: (Boolean) -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    val tokens = LocalTorrDeckTheme.current
    val isWildcard = normalizeRuleDomain(rule.trackerDomain) == "*"
    val title = rule.displayName.ifBlank {
        if (isWildcard) "全局默认规则" else rule.trackerDomain
    }

    GlassContentCard(
        cornerRadius = 18.dp,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("hr_rule_card_${rule.id}")
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(
                            (if (rule.enabled) tokens.accent else tokens.textSecondary).copy(alpha = 0.15f)
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (isWildcard) TorrDeckIcons.Language else TorrDeckIcons.Shield,
                        contentDescription = null,
                        tint = if (rule.enabled) tokens.accent else tokens.textSecondary,
                        modifier = Modifier.size(18.dp)
                    )
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontSize = 14.5.sp,
                            fontWeight = FontWeight.SemiBold
                        ),
                        color = if (rule.enabled) tokens.textPrimary else tokens.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = if (isWildcard) "* 全局兜底（未单独匹配的站点）" else rule.trackerDomain,
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.5.sp),
                        color = tokens.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Switch(
                    checked = rule.enabled,
                    onCheckedChange = onToggleEnabled,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color.White,
                        checkedTrackColor = tokens.accent
                    ),
                    modifier = Modifier.testTag("hr_rule_toggle_${rule.id}")
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = buildRuleRequirementSummary(rule),
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    ).withTabularDigits(),
                    color = tokens.textPrimary.copy(alpha = if (rule.enabled) 0.9f else 0.55f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    IconButton(
                        onClick = onEdit,
                        modifier = Modifier
                            .size(34.dp)
                            .testTag("hr_rule_edit_${rule.id}")
                    ) {
                        Icon(
                            imageVector = TorrDeckIcons.Edit,
                            contentDescription = "编辑规则",
                            tint = tokens.accent,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    IconButton(
                        onClick = onDelete,
                        modifier = Modifier
                            .size(34.dp)
                            .testTag("hr_rule_delete_${rule.id}")
                    ) {
                        Icon(
                            imageVector = TorrDeckIcons.DeleteOutline,
                            contentDescription = "删除规则",
                            tint = tokens.red,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun HRDualProgressBars(
    evaluation: HRGuardEngine.HREvaluation
) {
    val tokens = LocalTorrDeckTheme.current
    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
        if (evaluation.requiredSeedingSeconds > 0L) {
            HRCompactProgressRow(
                label = "做种时长",
                valueText = "${formatHRDuration(evaluation.seedingSeconds)} / ${formatHRDuration(evaluation.requiredSeedingSeconds)}",
                progress = evaluation.timeProgress.toFloat().coerceIn(0f, 1f),
                barColor = if (evaluation.satisfiedByTime) tokens.uploadGreen else tokens.orange
            )
        }
        if (evaluation.requiredRatio > 0.0) {
            HRCompactProgressRow(
                label = "分享率",
                valueText = "${formatRatio(evaluation.currentRatio)} / ${formatRatio(evaluation.requiredRatio)}",
                progress = evaluation.ratioProgress.toFloat().coerceIn(0f, 1f),
                barColor = if (evaluation.satisfiedByRatio) tokens.uploadGreen else tokens.downloadBlue
            )
        }
    }
}

@Composable
private fun HRCompactProgressRow(
    label: String,
    valueText: String,
    progress: Float,
    barColor: Color
) {
    val tokens = LocalTorrDeckTheme.current
    val trackColor = if (tokens.isDark) {
        Color.White.copy(alpha = 0.12f)
    } else {
        Color.Black.copy(alpha = 0.08f)
    }

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.5.sp),
                color = tokens.textSecondary
            )
            Text(
                text = valueText,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold
                ).withTabularDigits(),
                color = tokens.textPrimary,
                maxLines = 1
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(CircleShape)
                .background(trackColor)
        ) {
            val fillFraction = progress.coerceIn(0f, 1f)
            if (fillFraction > 0f) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(fillFraction)
                        .fillMaxHeight()
                        .clip(CircleShape)
                        .background(barColor)
                )
            }
        }
    }
}

@Composable
private fun HRDomainTag(domain: String) {
    val tokens = LocalTorrDeckTheme.current
    Box(
        modifier = Modifier
            .clip(CircleShape)
            .background(tokens.textPrimary.copy(alpha = if (tokens.isDark) 0.12f else 0.07f))
            .padding(horizontal = 8.dp, vertical = 2.5.dp)
    ) {
        Text(
            text = domain.ifBlank { "未知站点" },
            style = MaterialTheme.typography.labelSmall.copy(
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium
            ),
            color = tokens.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun HRSyncLimitsPillButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val tokens = LocalTorrDeckTheme.current
    Row(
        modifier = modifier
            .clip(CircleShape)
            .background(tokens.accent.copy(alpha = if (tokens.isDark) 0.22f else 0.14f))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Icon(
            imageVector = TorrDeckIcons.Sync,
            contentDescription = null,
            tint = tokens.accent,
            modifier = Modifier.size(14.dp)
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold
            ),
            color = tokens.accent,
            maxLines = 1
        )
    }
}

@Composable
private fun HREmptyStateCard(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    iconTint: Color,
    title: String,
    subtitle: String,
    actionLabel: String? = null,
    actionTag: String? = null,
    onAction: (() -> Unit)? = null
) {
    val tokens = LocalTorrDeckTheme.current
    GlassContentCard(
        cornerRadius = 20.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 14.dp, horizontal = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(46.dp)
                    .clip(CircleShape)
                    .background(iconTint.copy(alpha = 0.15f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = iconTint,
                    modifier = Modifier.size(24.dp)
                )
            }
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall.copy(
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold
                ),
                color = tokens.textPrimary,
                textAlign = TextAlign.Center
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.5.sp),
                color = tokens.textSecondary,
                textAlign = TextAlign.Center
            )
            if (actionLabel != null && onAction != null) {
                Spacer(modifier = Modifier.height(2.dp))
                Button(
                    onClick = onAction,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = tokens.accent,
                        contentColor = Color.White
                    ),
                    modifier = if (actionTag != null) Modifier.testTag(actionTag) else Modifier
                ) {
                    Text(actionLabel)
                }
            }
        }
    }
}

private fun normalizeRuleDomain(raw: String): String {
    val trimmed = raw.trim()
    return if (trimmed == "*") "*" else HRGuardEngine.normalizeDomain(trimmed)
}

private fun extractSelectableDomain(raw: String): String? {
    val normalized = HRGuardEngine.normalizeDomain(raw)
    if (normalized.isBlank() || normalized == "*" || !normalized.contains('.')) {
        return null
    }
    return normalized
}

private fun upsertHRRule(
    existing: List<SiteHRRule>,
    saved: SiteHRRule
): List<SiteHRRule> {
    val savedNormalized = normalizeRuleDomain(saved.trackerDomain)
    val byIdIndex = existing.indexOfFirst { it.id == saved.id }
    if (byIdIndex >= 0) {
        return existing.mapIndexed { idx, item ->
            if (idx == byIdIndex) saved else item
        }
    }
    val byDomainIndex = existing.indexOfFirst {
        normalizeRuleDomain(it.trackerDomain) == savedNormalized
    }
    if (byDomainIndex >= 0) {
        return existing.mapIndexed { idx, item ->
            if (idx == byDomainIndex) saved.copy(id = item.id) else item
        }
    }
    return existing + saved
}

private fun buildRuleRequirementSummary(rule: SiteHRRule): String {
    val parts = mutableListOf<String>()
    if (rule.minSeedingHours > 0.0) {
        parts.add("做种 ≥ ${formatHoursShort(rule.minSeedingHours)}")
    }
    if (rule.minRatio > 0.0) {
        parts.add("分享率 ≥ ${formatRatio(rule.minRatio)}")
    }
    if (parts.isEmpty()) return "未设置有效阈值"
    val connector = if (rule.satisfyMode == HRSatisfyMode.ANY) " 或 " else " 且 "
    return parts.joinToString(connector)
}

private fun satisfiedBadgeLabel(evaluation: HRGuardEngine.HREvaluation): String = when {
    evaluation.satisfiedByTime && evaluation.satisfiedByRatio -> "已达标 · 时长 & 分享率"
    evaluation.satisfiedByTime -> "已达标 · 时长"
    evaluation.satisfiedByRatio -> "已达标 · 分享率"
    else -> "已达标"
}

private fun formatHRDuration(seconds: Long): String {
    val safe = max(0L, seconds)
    if (safe == 0L) return "0m"
    val days = safe / 86_400L
    val hours = (safe % 86_400L) / 3_600L
    val mins = (safe % 3_600L) / 60L
    return when {
        days > 0L && hours > 0L -> "${days}d ${hours}h"
        days > 0L -> "${days}d"
        hours > 0L && mins > 0L -> "${hours}h ${mins}m"
        hours > 0L -> "${hours}h"
        mins > 0L -> "${mins}m"
        else -> "${safe}s"
    }
}

private fun formatHRDurationCompact(seconds: Long): String {
    val safe = max(0L, seconds)
    if (safe == 0L) return "0m"
    val days = safe / 86_400L
    val hours = (safe % 86_400L) / 3_600L
    val mins = (safe % 3_600L) / 60L
    return when {
        days > 0L && hours > 0L -> "${days}d${hours}h"
        days > 0L -> "${days}d"
        hours > 0L && mins > 0L -> "${hours}h${mins}m"
        hours > 0L -> "${hours}h"
        mins > 0L -> "${mins}m"
        else -> "${safe}s"
    }
}

private fun formatHoursShort(hours: Double): String {
    val safe = hours.coerceAtLeast(0.0)
    return if (safe >= 24.0 && safe % 24.0 == 0.0) {
        "${safe.toInt()}h (${(safe / 24.0).toInt()}天)"
    } else if (safe % 1.0 == 0.0) {
        "${safe.toInt()}h"
    } else {
        String.format(Locale.US, "%.1fh", safe)
    }
}

private fun formatEditableNumber(value: Double): String {
    if (value <= 0.0) return "0"
    return if (value % 1.0 == 0.0) {
        value.toInt().toString()
    } else {
        String.format(Locale.US, "%.2f", value).trimEnd('0').trimEnd('.')
    }
}

private fun formatRatio(ratio: Double): String =
    String.format(Locale.US, "%.2f", ratio.coerceAtLeast(0.0))

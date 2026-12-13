package io.github.almightymutsum1.torrdeck.ui.screens.diagnostics

import io.github.almightymutsum1.torrdeck.ui.theme.TorrDeckIcons
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import io.github.almightymutsum1.torrdeck.ui.theme.StethoscopeIcon
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.almightymutsum1.torrdeck.R
import io.github.almightymutsum1.torrdeck.core.engine.TorrentTrackerDiagnostic
import io.github.almightymutsum1.torrdeck.core.engine.TrackerDiagnosticSummary
import io.github.almightymutsum1.torrdeck.core.engine.TrackerIssueCategory
import io.github.almightymutsum1.torrdeck.core.engine.TrackerIssueGroup
import io.github.almightymutsum1.torrdeck.core.engine.TrackerRewriteMode
import io.github.almightymutsum1.torrdeck.core.engine.TrackerScanMode
import io.github.almightymutsum1.torrdeck.core.engine.TrackerSiteHealth
import io.github.almightymutsum1.torrdeck.core.model.Formatters
import io.github.almightymutsum1.torrdeck.core.model.ServerType
import io.github.almightymutsum1.torrdeck.ui.components.GlassTopBar
import io.github.almightymutsum1.torrdeck.ui.theme.GlassChip
import io.github.almightymutsum1.torrdeck.ui.theme.GlassContentCard
import io.github.almightymutsum1.torrdeck.ui.theme.GlassIconButton
import io.github.almightymutsum1.torrdeck.ui.theme.LiquidGlassSurface
import io.github.almightymutsum1.torrdeck.ui.theme.LocalTorrDeckTheme
import io.github.almightymutsum1.torrdeck.ui.theme.icon
import io.github.almightymutsum1.torrdeck.ui.theme.tintColor
import io.github.almightymutsum1.torrdeck.ui.theme.withTabularDigits
import io.github.almightymutsum1.torrdeck.ui.viewmodel.AppState
import io.github.almightymutsum1.torrdeck.ui.viewmodel.RootDestination
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

private enum class DiagnosticsGroupingTab(val label: String) {
    BY_CATEGORY("按报错原因"),
    BY_SITE("按 Tracker 站点")
}

private data class DiagnosticDetailPresentation(
    val title: String,
    val subtitle: String,
    val items: List<TorrentTrackerDiagnostic>,
    val defaultRewriteMode: TrackerRewriteMode,
    val prefillHost: String
)

private data class DiagnosticRewritePresentation(
    val title: String,
    val items: List<TorrentTrackerDiagnostic>,
    val initialMode: TrackerRewriteMode,
    val prefillHost: String
)

private data class DiagnosticSafeDeletePresentation(
    val title: String,
    val items: List<TorrentTrackerDiagnostic>
)

private const val SITE_PAGE_SIZE = 25
private val TimeOnlyFormatter: DateTimeFormatter =
    DateTimeFormatter.ofPattern("HH:mm:ss", Locale.US)

@Composable
fun TrackerDiagnosticsScreen(
    appState: AppState,
    modifier: Modifier = Modifier
) {
    val tokens = LocalTorrDeckTheme.current
    val coroutineScope = rememberCoroutineScope()

    var groupingTab by remember { mutableStateOf(DiagnosticsGroupingTab.BY_CATEGORY) }
    var displayedSiteCount by remember { mutableIntStateOf(SITE_PAGE_SIZE) }
    var isExecutingAction by remember { mutableStateOf(false) }

    var detailPresentation by remember { mutableStateOf<DiagnosticDetailPresentation?>(null) }
    var rewritePresentation by remember { mutableStateOf<DiagnosticRewritePresentation?>(null) }
    var safeDeletePresentation by remember { mutableStateOf<DiagnosticSafeDeletePresentation?>(null) }

    LaunchedEffect(Unit) {
        appState.acknowledgeTrackerDiagnostics()
    }

    LaunchedEffect(appState.trackerDiagnosticSummary?.scannedAt) {
        if (appState.trackerDiagnosticSummary != null) {
            appState.acknowledgeTrackerDiagnostics()
        }
    }

    LaunchedEffect(appState.servers.size) {
        if (appState.servers.isNotEmpty() &&
            appState.trackerDiagnosticSummary == null &&
            !appState.isScanningTrackers
        ) {
            appState.startTrackerDiagnosticsScan()
        }
    }

    val summary = appState.trackerDiagnosticSummary

    Column(
        modifier = modifier
            .fillMaxSize()
            .testTag("screen_trackerDiagnostics")
    ) {
        GlassTopBar(
            title = "红种与 Tracker 诊断",
            actions = {
                if (appState.isScanningTrackers) {
                    GlassIconButton(
                        onClick = { appState.cancelTrackerDiagnosticsScan() },
                        contentDescription = "停止扫描",
                        modifier = Modifier.testTag("diag_stop_button")
                    ) {
                        Icon(
                            imageVector = TorrDeckIcons.StopCircle,
                            contentDescription = "停止扫描",
                            tint = tokens.red,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                } else {
                    GlassIconButton(
                        onClick = {
                            if (appState.servers.isNotEmpty() && !isExecutingAction) {
                                appState.startTrackerDiagnosticsScan()
                            }
                        },
                        contentDescription = "重新扫描",
                        modifier = Modifier.testTag("diag_rescan_button")
                    ) {
                        Icon(
                            imageVector = TorrDeckIcons.Refresh,
                            contentDescription = "重新扫描",
                            tint = if (appState.servers.isEmpty() || isExecutingAction) {
                                tokens.textSecondary.copy(alpha = 0.4f)
                            } else {
                                tokens.accent
                            },
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        )

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.navigationBars)
                .testTag("diag_lazy_column"),
            contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 4.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (appState.servers.isEmpty()) {
                item(key = "empty_no_servers") {
                    NoServerDiagnosticsEmptyCard(
                        onGoToServers = { appState.openServersManagement() }
                    )
                }
            } else {
                item(key = "scope_strip") {
                    ServerScopeChipStrip(appState = appState)
                }

                item(key = "health_hero") {
                    HealthHeroCard(
                        appState = appState,
                        summary = summary,
                        isExecutingAction = isExecutingAction,
                        onReannounceAll = { items ->
                            coroutineScope.launch {
                                isExecutingAction = true
                                try {
                                    appState.batchReannounceDiagnosticItems(items)
                                } finally {
                                    isExecutingAction = false
                                }
                            }
                        }
                    )
                }

                val scanError = appState.trackerScanError
                if (!scanError.isNullOrEmpty()) {
                    item(key = "scan_error") {
                        ScanErrorCard(error = scanError)
                    }
                }

                if (summary != null) {
                    val unregistered = summary.unregisteredGroup
                    if (unregistered != null && unregistered.items.isNotEmpty()) {
                        item(key = "unregistered_quick_rescue") {
                            UnregisteredQuickRescueCard(
                                group = unregistered,
                                isExecutingAction = isExecutingAction,
                                onSafeDelete = {
                                    safeDeletePresentation = DiagnosticSafeDeletePresentation(
                                        title = "已删种安全清理",
                                        items = unregistered.items
                                    )
                                },
                                onShowDetail = {
                                    detailPresentation = DiagnosticDetailPresentation(
                                        title = unregistered.category.title,
                                        subtitle = "${unregistered.items.count()} 个任务 · ${Formatters.bytes(unregistered.totalSize)}",
                                        items = unregistered.items,
                                        defaultRewriteMode = TrackerRewriteMode.REPLACE_HOST,
                                        prefillHost = unregistered.distinctDomains.firstOrNull().orEmpty()
                                    )
                                }
                            )
                        }
                    }

                    if (summary.allIssues.isEmpty()) {
                        item(key = "all_healthy") {
                            AllHealthyDiagnosticsCard(
                                summary = summary,
                                onFullDeepScan = {
                                    appState.trackerScanMode = TrackerScanMode.FULL_DEEP
                                    appState.startTrackerDiagnosticsScan(TrackerScanMode.FULL_DEEP)
                                }
                            )
                        }
                    } else {
                        item(key = "grouping_tabs") {
                            DiagnosticsSegmentedBar(
                                options = listOf(
                                    DiagnosticsGroupingTab.BY_CATEGORY to "按报错原因 (${summary.issueGroups.size})",
                                    DiagnosticsGroupingTab.BY_SITE to "按 Tracker 站点 (${summary.siteHealthList.size})"
                                ),
                                selected = groupingTab,
                                onSelect = {
                                    groupingTab = it
                                    displayedSiteCount = SITE_PAGE_SIZE
                                }
                            )
                        }

                        if (groupingTab == DiagnosticsGroupingTab.BY_CATEGORY) {
                            items(
                                items = summary.issueGroups,
                                key = { "group_${it.id}" }
                            ) { group ->
                                IssueGroupCard(
                                    group = group,
                                    isExecutingAction = isExecutingAction,
                                    onSafeDelete = {
                                        safeDeletePresentation = DiagnosticSafeDeletePresentation(
                                            title = group.category.title,
                                            items = group.items
                                        )
                                    },
                                    onRecheck = {
                                        coroutineScope.launch {
                                            isExecutingAction = true
                                            try {
                                                appState.batchRecheckDiagnosticItems(group.items)
                                            } finally {
                                                isExecutingAction = false
                                            }
                                        }
                                    },
                                    onReannounce = {
                                        coroutineScope.launch {
                                            isExecutingAction = true
                                            try {
                                                appState.batchReannounceDiagnosticItems(group.items)
                                            } finally {
                                                isExecutingAction = false
                                            }
                                        }
                                    },
                                    onOpenRewrite = { mode, host ->
                                        rewritePresentation = DiagnosticRewritePresentation(
                                            title = group.category.title,
                                            items = group.items,
                                            initialMode = mode,
                                            prefillHost = host
                                        )
                                    },
                                    onOpenDetail = { mode, host ->
                                        detailPresentation = DiagnosticDetailPresentation(
                                            title = group.category.title,
                                            subtitle = "${group.items.size} 个任务 · ${Formatters.bytes(group.totalSize)}",
                                            items = group.items,
                                            defaultRewriteMode = mode,
                                            prefillHost = host
                                        )
                                    }
                                )
                            }
                        } else {
                            val visibleSites = summary.siteHealthList.take(displayedSiteCount)
                            items(
                                items = visibleSites,
                                key = { "site_${it.id}" }
                            ) { site ->
                                SiteHealthCard(
                                    site = site,
                                    isExecutingAction = isExecutingAction,
                                    onReannounce = {
                                        coroutineScope.launch {
                                            isExecutingAction = true
                                            try {
                                                appState.batchReannounceDiagnosticItems(site.issues)
                                            } finally {
                                                isExecutingAction = false
                                            }
                                        }
                                    },
                                    onOpenRewrite = {
                                        val mode = if (site.topCategory == TrackerIssueCategory.PASSKEY_AUTH) {
                                            TrackerRewriteMode.REPLACE_PASSKEY
                                        } else {
                                            TrackerRewriteMode.REPLACE_HOST
                                        }
                                        rewritePresentation = DiagnosticRewritePresentation(
                                            title = site.domain,
                                            items = site.issues,
                                            initialMode = mode,
                                            prefillHost = site.domain
                                        )
                                    },
                                    onSafeDeleteUnregistered = {
                                        val unregItems = site.issues.filter {
                                            it.primaryCategory == TrackerIssueCategory.UNREGISTERED
                                        }
                                        safeDeletePresentation = DiagnosticSafeDeletePresentation(
                                            title = "${site.domain} 已删种清理",
                                            items = unregItems
                                        )
                                    },
                                    onOpenDetail = {
                                        val mode = if (site.topCategory == TrackerIssueCategory.PASSKEY_AUTH) {
                                            TrackerRewriteMode.REPLACE_PASSKEY
                                        } else {
                                            TrackerRewriteMode.REPLACE_HOST
                                        }
                                        detailPresentation = DiagnosticDetailPresentation(
                                            title = site.domain,
                                            subtitle = "异常 ${site.issueCount} / 总计 ${site.totalCount}",
                                            items = site.issues,
                                            defaultRewriteMode = mode,
                                            prefillHost = site.domain
                                        )
                                    }
                                )
                            }

                            if (displayedSiteCount < summary.siteHealthList.size) {
                                item(key = "load_more_sites") {
                                    LiquidGlassSurface(
                                        shape = RoundedCornerShape(14.dp),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable {
                                                displayedSiteCount = min(
                                                    summary.siteHealthList.size,
                                                    displayedSiteCount + SITE_PAGE_SIZE
                                                )
                                            }
                                            .testTag("diag_load_more_sites")
                                    ) {
                                        Text(
                                            text = "已显示 ${visibleSites.size} / ${summary.siteHealthList.size} 个站点 · 点击加载更多",
                                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                            color = tokens.accent,
                                            textAlign = TextAlign.Center,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(vertical = 12.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                } else if (!appState.isScanningTrackers) {
                    item(key = "not_scanned_yet") {
                        NotScannedYetCard()
                    }
                }
            }
        }
    }

    detailPresentation?.let { payload ->
        DiagnosticGroupDetailSheet(
            appState = appState,
            title = payload.title,
            subtitle = payload.subtitle,
            items = payload.items,
            onDismiss = { detailPresentation = null },
            onReannounce = { selected ->
                detailPresentation = null
                coroutineScope.launch {
                    isExecutingAction = true
                    try {
                        appState.batchReannounceDiagnosticItems(selected)
                    } finally {
                        isExecutingAction = false
                    }
                }
            },
            onOpenRewrite = { selected ->
                detailPresentation = null
                coroutineScope.launch {
                    delay(120L)
                    rewritePresentation = DiagnosticRewritePresentation(
                        title = payload.title,
                        items = selected,
                        initialMode = payload.defaultRewriteMode,
                        prefillHost = payload.prefillHost
                    )
                }
            },
            onOpenSafeDelete = { selected ->
                detailPresentation = null
                coroutineScope.launch {
                    delay(120L)
                    safeDeletePresentation = DiagnosticSafeDeletePresentation(
                        title = payload.title,
                        items = selected
                    )
                }
            }
        )
    }

    rewritePresentation?.let { payload ->
        TrackerRewriteRescueSheet(
            appState = appState,
            title = payload.title,
            items = payload.items,
            initialMode = payload.initialMode,
            prefillHost = payload.prefillHost,
            onDismiss = { rewritePresentation = null }
        )
    }

    safeDeletePresentation?.let { payload ->
        DiagnosticSafeDeleteSheet(
            appState = appState,
            title = payload.title,
            items = payload.items,
            onDismiss = { safeDeletePresentation = null }
        )
    }
}

@Composable
private fun ServerScopeChipStrip(appState: AppState) {
    LazyRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(vertical = 2.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        item(key = "scope_all") {
            GlassChip(
                title = "全部服务器",
                icon = TorrDeckIcons.Layers,
                isSelected = appState.trackerDiagnosticsServerFilterID == null,
                onClick = {
                    if (appState.trackerDiagnosticsServerFilterID != null) {
                        appState.trackerDiagnosticsServerFilterID = null
                        appState.startTrackerDiagnosticsScan()
                    }
                },
                modifier = Modifier.testTag("diag_scope_all")
            )
        }
        items(
            items = appState.servers,
            key = { "scope_${it.id}" }
        ) { srv ->
            val assetRes = when (srv.type) {
                ServerType.QBITTORRENT -> R.drawable.qbittorrent
                ServerType.TRANSMISSION -> R.drawable.transmission
            }
            GlassChip(
                title = srv.name,
                assetResId = assetRes,
                isSelected = appState.trackerDiagnosticsServerFilterID == srv.id,
                onClick = {
                    if (appState.trackerDiagnosticsServerFilterID != srv.id) {
                        appState.trackerDiagnosticsServerFilterID = srv.id
                        appState.startTrackerDiagnosticsScan()
                    }
                },
                modifier = Modifier.testTag("diag_scope_${srv.id}")
            )
        }
    }
}

@Composable
private fun HealthHeroCard(
    appState: AppState,
    summary: TrackerDiagnosticSummary?,
    isExecutingAction: Boolean,
    onReannounceAll: (List<TorrentTrackerDiagnostic>) -> Unit
) {
    val tokens = LocalTorrDeckTheme.current
    val scopeCount = appState.trackerDiagnosticScopeCount
    val suspectedCount = appState.trackerDiagnosticScopedSuspectedCount
    val score = summary?.healthScore ?: if (scopeCount == 0) {
        1.0
    } else {
        max(0.0, (scopeCount - suspectedCount).toDouble() / max(1, scopeCount).toDouble())
    }
    val animatedScore by animateFloatAsState(
        targetValue = score.toFloat().coerceIn(0.02f, 1f),
        animationSpec = tween(durationMillis = 450),
        label = "diag_health_score"
    )
    val ringColor = when {
        score >= 0.95 -> tokens.uploadGreen
        score >= 0.80 -> tokens.orange
        else -> tokens.red
    }

    GlassContentCard(
        cornerRadius = 24.dp,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("diag_health_hero_card")
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Box(
                    modifier = Modifier.size(74.dp),
                    contentAlignment = Alignment.Center
                ) {
                    val trackColor = tokens.textSecondary.copy(alpha = 0.18f)
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val strokePx = 8.dp.toPx()
                        drawArc(
                            color = trackColor,
                            startAngle = 0f,
                            sweepAngle = 360f,
                            useCenter = false,
                            style = Stroke(width = strokePx)
                        )
                        drawArc(
                            color = ringColor,
                            startAngle = -90f,
                            sweepAngle = animatedScore * 360f,
                            useCenter = false,
                            style = Stroke(width = strokePx, cap = StrokeCap.Round)
                        )
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = String.format(Locale.US, "%.0f%%", score * 100.0),
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontWeight = FontWeight.Bold,
                                fontSize = 16.sp
                            ).withTabularDigits(),
                            color = ringColor
                        )
                        Text(
                            text = "健康度",
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                            color = tokens.textSecondary
                        )
                    }
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "Tracker 健康中心",
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontWeight = FontWeight.Bold
                            ),
                            color = tokens.textPrimary
                        )
                        if (isExecutingAction) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(14.dp),
                                strokeWidth = 2.dp,
                                color = tokens.accent
                            )
                        }
                    }

                    val scopeSubtitle = if (summary != null) {
                        if (summary.mode == TrackerScanMode.SMART_FAST && summary.skippedUnscannedCount > 0) {
                            "范围 ${summary.totalTorrentsInScope} 任务 · 实测 ${summary.scannedTorrentsCount} · 快扫跳过 ${summary.skippedUnscannedCount}"
                        } else {
                            "范围 ${summary.totalTorrentsInScope} 任务 · 已检 ${summary.scannedTorrentsCount} · ${summary.mode.title}"
                        }
                    } else {
                        "范围 $scopeCount 任务 · 预检疑似异常 $suspectedCount 个"
                    }
                    Text(
                        text = scopeSubtitle,
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp).withTabularDigits(),
                        color = tokens.textSecondary
                    )

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.horizontalScroll(rememberScrollState())
                    ) {
                        val isEstimatedHealthy = summary?.mode == TrackerScanMode.SMART_FAST &&
                            (summary.skippedUnscannedCount > 0)
                        MetricMiniPill(
                            label = if (isEstimatedHealthy) "预估健康" else "健康",
                            value = summary?.healthyCount?.toString() ?: "-",
                            color = tokens.uploadGreen
                        )
                        MetricMiniPill(
                            label = "红种",
                            value = summary?.redCount?.toString() ?: suspectedCount.toString(),
                            color = tokens.red
                        )
                        MetricMiniPill(
                            label = "警告",
                            value = summary?.warningCount?.toString() ?: "-",
                            color = tokens.orange
                        )
                    }
                }
            }

            HorizontalDivider(color = tokens.textSecondary.copy(alpha = 0.16f))

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                DiagnosticsSegmentedBar(
                    options = TrackerScanMode.entries.map { it to it.title },
                    selected = appState.trackerScanMode,
                    enabled = !appState.isScanningTrackers,
                    onSelect = { newMode -> appState.trackerScanMode = newMode }
                )

                Text(
                    text = appState.trackerScanMode.subtitle,
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                    color = tokens.textSecondary
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = "忽略含可用 Tracker 的警告",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = tokens.textPrimary
                        )
                        if (summary != null && summary.ignoredWarningCount > 0) {
                            Text(
                                text = "已隐藏 ${summary.ignoredWarningCount} 个仍有可用 Tracker 在正常工作的任务",
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                                color = tokens.orange
                            )
                        } else {
                            Text(
                                text = "存在任意工作中 Tracker 时视为正常（对齐 qB WebUI）",
                                style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                                color = tokens.textSecondary
                            )
                        }
                    }

                    Switch(
                        checked = appState.settings.ignoreMultiTrackerWarnings,
                        onCheckedChange = { appState.setIgnoreMultiTrackerWarnings(it) },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.White,
                            checkedTrackColor = tokens.accent
                        ),
                        modifier = Modifier.testTag("diag_ignore_warnings_switch")
                    )
                }
            }

            if (!appState.isScanningTrackers &&
                summary != null &&
                summary.mode == TrackerScanMode.SMART_FAST &&
                summary.skippedUnscannedCount > 0
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(tokens.orange.copy(alpha = 0.12f))
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = TorrDeckIcons.Info,
                        contentDescription = null,
                        tint = tokens.orange,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = "快扫跳过 ${summary.skippedUnscannedCount} 个非疑似任务，排查残留旧 Tracker 或辅报错可切全量深扫",
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                        color = tokens.textSecondary,
                        modifier = Modifier.weight(1f)
                    )
                    LiquidGlassSurface(
                        shape = CircleShape,
                        modifier = Modifier.clickable(enabled = !isExecutingAction) {
                            appState.startTrackerDiagnosticsScan(TrackerScanMode.FULL_DEEP)
                        }
                    ) {
                        Text(
                            text = "全量深扫",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = tokens.accent,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                        )
                    }
                }
            }

            if (appState.isScanningTrackers) {
                val total = max(1, appState.trackerScanProgressTotal)
                val done = min(appState.trackerScanProgressCompleted, total)
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    LinearProgressIndicator(
                        progress = { done.toFloat() / total.toFloat() },
                        color = tokens.accent,
                        trackColor = tokens.textSecondary.copy(alpha = 0.18f),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(CircleShape)
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "正在扫描 Tracker 状态：${appState.trackerScanProgressCompleted} / ${appState.trackerScanProgressTotal}",
                            style = MaterialTheme.typography.bodySmall.withTabularDigits(),
                            color = tokens.textSecondary
                        )
                        LiquidGlassSurface(
                            shape = CircleShape,
                            tint = tokens.red.copy(alpha = 0.16f),
                            modifier = Modifier.clickable { appState.cancelTrackerDiagnosticsScan() }
                        ) {
                            Text(
                                text = "停止",
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = tokens.red,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
                            )
                        }
                    }
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Button(
                        onClick = { appState.startTrackerDiagnosticsScan() },
                        enabled = !isExecutingAction,
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = tokens.accent,
                            contentColor = Color.White
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("diag_start_scan_button")
                    ) {
                        Icon(
                            imageVector = StethoscopeIcon,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = if (summary == null) "开始红种诊断" else "重新诊断",
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                            maxLines = 1
                        )
                    }

                    if (summary != null && summary.allIssues.isNotEmpty()) {
                        LiquidGlassSurface(
                            shape = CircleShape,
                            modifier = Modifier
                                .clickable(enabled = !isExecutingAction) {
                                    onReannounceAll(summary.allIssues)
                                }
                                .testTag("diag_reannounce_all_button")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = TorrDeckIcons.CellTower,
                                    contentDescription = null,
                                    tint = tokens.accent,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = "全部重汇报",
                                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                    color = tokens.accent,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }

                if (summary != null) {
                    val timeText = summary.scannedAt.atZone(ZoneId.systemDefault()).format(TimeOnlyFormatter)
                    Text(
                        text = "最近扫描：$timeText",
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp).withTabularDigits(),
                        color = tokens.textSecondary
                    )
                }
            }
        }
    }
}

@Composable
private fun MetricMiniPill(
    label: String,
    value: String,
    color: Color
) {
    val tokens = LocalTorrDeckTheme.current
    Row(
        modifier = Modifier
            .clip(CircleShape)
            .background(color.copy(alpha = 0.14f))
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(color)
        )
        Text(
            text = "$label $value",
            style = MaterialTheme.typography.labelSmall.copy(
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold
            ).withTabularDigits(),
            color = tokens.textPrimary,
            maxLines = 1
        )
    }
}

@Composable
private fun <T> DiagnosticsSegmentedBar(
    options: List<Pair<T, String>>,
    selected: T,
    enabled: Boolean = true,
    onSelect: (T) -> Unit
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

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(CircleShape)
            .background(trackColor)
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        for ((value, label) in options) {
            val isSelected = value == selected
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(CircleShape)
                    .background(if (isSelected) thumbColor else Color.Transparent)
                    .clickable(enabled = enabled) { onSelect(value) }
                    .padding(horizontal = 8.dp, vertical = 7.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = label,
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
private fun UnregisteredQuickRescueCard(
    group: TrackerIssueGroup,
    isExecutingAction: Boolean,
    onSafeDelete: () -> Unit,
    onShowDetail: () -> Unit
) {
    val tokens = LocalTorrDeckTheme.current
    val crossSeededCount = remember(group) { group.items.count { it.hasCrossSeed } }

    GlassContentCard(
        cornerRadius = 20.dp,
        tint = tokens.red.copy(alpha = 0.11f),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("diag_unregistered_rescue_card")
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(tokens.red.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = TorrDeckIcons.DeleteSweep,
                        contentDescription = null,
                        tint = tokens.red,
                        modifier = Modifier.size(20.dp)
                    )
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Text(
                        text = "发现 ${group.items.size} 个已删种 / 未注册 / 未种审任务",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        color = tokens.textPrimary
                    )
                    Text(
                        text = "总占用 ${Formatters.bytes(group.totalSize)} · 其中 $crossSeededCount 个存在同服辅种，清理时自动触发辅种文件保护",
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp).withTabularDigits(),
                        color = tokens.textSecondary
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Button(
                    onClick = onSafeDelete,
                    enabled = !isExecutingAction,
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = tokens.red,
                        contentColor = Color.White
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("diag_quick_safe_delete_button")
                ) {
                    Icon(
                        imageVector = TorrDeckIcons.Shield,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "一键辅种安全清理",
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        maxLines = 1
                    )
                }

                LiquidGlassSurface(
                    shape = CircleShape,
                    modifier = Modifier
                        .clickable(onClick = onShowDetail)
                        .testTag("diag_quick_filter_detail_button")
                ) {
                    Text(
                        text = "筛选明细",
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                        color = tokens.accent,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun IssueGroupCard(
    group: TrackerIssueGroup,
    isExecutingAction: Boolean,
    onSafeDelete: () -> Unit,
    onRecheck: () -> Unit,
    onReannounce: () -> Unit,
    onOpenRewrite: (TrackerRewriteMode, String) -> Unit,
    onOpenDetail: (TrackerRewriteMode, String) -> Unit
) {
    val tokens = LocalTorrDeckTheme.current
    val cat = group.category
    val catColor = cat.tintColor(tokens)
    val dominantHost = group.distinctDomains.firstOrNull().orEmpty()
    val defaultRewriteMode = if (cat == TrackerIssueCategory.PASSKEY_AUTH) {
        TrackerRewriteMode.REPLACE_PASSKEY
    } else {
        TrackerRewriteMode.REPLACE_HOST
    }

    GlassContentCard(
        cornerRadius = 20.dp,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("diag_issue_group_${cat.rawValue}")
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(catColor.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = cat.icon,
                        contentDescription = null,
                        tint = catColor,
                        modifier = Modifier.size(18.dp)
                    )
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = cat.title,
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                            color = tokens.textPrimary,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(catColor.copy(alpha = 0.14f))
                                .padding(horizontal = 8.dp, vertical = 3.dp)
                        ) {
                            Text(
                                text = "${group.items.size} 个",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontWeight = FontWeight.Bold
                                ).withTabularDigits(),
                                color = catColor
                            )
                        }
                    }

                    Text(
                        text = "${Formatters.bytes(group.totalSize)} · ${cat.recommendedActionHint}",
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                        color = tokens.textSecondary
                    )
                }
            }

            if (group.distinctDomains.isNotEmpty()) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.horizontalScroll(rememberScrollState())
                ) {
                    for (domain in group.distinctDomains.take(5)) {
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(tokens.textSecondary.copy(alpha = 0.12f))
                                .padding(horizontal = 8.dp, vertical = 3.dp)
                        ) {
                            Text(
                                text = domain,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontSize = 11.sp,
                                    fontFamily = FontFamily.Monospace
                                ),
                                color = tokens.textSecondary,
                                maxLines = 1
                            )
                        }
                    }
                    if (group.distinctDomains.size > 5) {
                        Text(
                            text = "+${group.distinctDomains.size - 5} 站",
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                            color = tokens.textSecondary
                        )
                    }
                }
            }

            if (group.topMessages.isNotEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(tokens.textSecondary.copy(alpha = 0.08f))
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    for (entry in group.topMessages.take(3)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.Top,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = "•",
                                style = MaterialTheme.typography.labelSmall,
                                color = catColor
                            )
                            Text(
                                text = entry.message,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontSize = 11.sp,
                                    fontFamily = FontFamily.Monospace
                                ),
                                color = tokens.textPrimary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = "×${entry.count}",
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold
                                ).withTabularDigits(),
                                color = tokens.textSecondary
                            )
                        }
                    }
                }
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.horizontalScroll(rememberScrollState())
            ) {
                if (cat.isDeletableCandidate) {
                    RescueActionPill(
                        title = "辅种安全清理",
                        icon = TorrDeckIcons.DeleteSweep,
                        tint = tokens.red,
                        prominent = true,
                        enabled = !isExecutingAction,
                        onClick = onSafeDelete
                    )
                }

                if (cat == TrackerIssueCategory.LOCAL_ERROR) {
                    RescueActionPill(
                        title = "一键验证种子文件",
                        icon = TorrDeckIcons.CheckCircle,
                        tint = tokens.accent,
                        prominent = true,
                        enabled = !isExecutingAction,
                        onClick = onRecheck
                    )
                }

                if (cat == TrackerIssueCategory.PASSKEY_AUTH) {
                    RescueActionPill(
                        title = "替换 Passkey / 域名",
                        icon = TorrDeckIcons.VpnKey,
                        tint = tokens.accent,
                        prominent = true,
                        enabled = !isExecutingAction,
                        onClick = { onOpenRewrite(TrackerRewriteMode.REPLACE_PASSKEY, dominantHost) }
                    )
                }

                val isReannounceProminent = cat == TrackerIssueCategory.TIMEOUT ||
                    cat == TrackerIssueCategory.CONNECTION_REFUSED
                RescueActionPill(
                    title = "一键强制汇报",
                    icon = TorrDeckIcons.CellTower,
                    tint = if (isReannounceProminent) tokens.accent else null,
                    prominent = isReannounceProminent,
                    enabled = !isExecutingAction,
                    onClick = onReannounce
                )

                if (cat != TrackerIssueCategory.PASSKEY_AUTH && cat != TrackerIssueCategory.LOCAL_ERROR) {
                    RescueActionPill(
                        title = "替换域名 / Passkey",
                        icon = TorrDeckIcons.Sync,
                        enabled = !isExecutingAction,
                        onClick = { onOpenRewrite(defaultRewriteMode, dominantHost) }
                    )
                }

                if (!cat.isDeletableCandidate) {
                    RescueActionPill(
                        title = "安全删除",
                        icon = TorrDeckIcons.DeleteSweep,
                        tint = tokens.red,
                        enabled = !isExecutingAction,
                        onClick = onSafeDelete
                    )
                }

                RescueActionPill(
                    title = "查看明细 (${group.items.size})",
                    icon = TorrDeckIcons.FormatListBulleted,
                    enabled = true,
                    onClick = { onOpenDetail(defaultRewriteMode, dominantHost) }
                )
            }
        }
    }
}

@Composable
private fun SiteHealthCard(
    site: TrackerSiteHealth,
    isExecutingAction: Boolean,
    onReannounce: () -> Unit,
    onOpenRewrite: () -> Unit,
    onSafeDeleteUnregistered: () -> Unit,
    onOpenDetail: () -> Unit
) {
    val tokens = LocalTorrDeckTheme.current
    val ratio = site.healthRatio.toFloat().coerceIn(0f, 1f)
    val statusColor = when {
        site.issueCount == 0 -> tokens.uploadGreen
        site.healthRatio >= 0.8 -> tokens.orange
        else -> tokens.red
    }

    GlassContentCard(
        cornerRadius = 18.dp,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("diag_site_${site.domain}")
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = if (site.issueCount == 0) TorrDeckIcons.CheckCircle else TorrDeckIcons.ErrorOutline,
                    contentDescription = null,
                    tint = statusColor,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = site.domain,
                    style = MaterialTheme.typography.titleSmall.copy(
                        fontWeight = FontWeight.SemiBold,
                        fontFamily = FontFamily.Monospace
                    ),
                    color = tokens.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = String.format(Locale.US, "%.0f%%", ratio * 100f),
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontWeight = FontWeight.Bold
                    ).withTabularDigits(),
                    color = statusColor
                )
            }

            LinearProgressIndicator(
                progress = { ratio },
                color = statusColor,
                trackColor = tokens.textSecondary.copy(alpha = 0.16f),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(5.dp)
                    .clip(CircleShape)
            )

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "异常 ${site.issueCount} / 总计 ${site.totalCount}",
                    style = MaterialTheme.typography.bodySmall.withTabularDigits(),
                    color = tokens.textSecondary
                )
                val topCat = site.topCategory
                if (topCat != null) {
                    val catColor = topCat.tintColor(tokens)
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(catColor.copy(alpha = 0.14f))
                            .padding(horizontal = 8.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = "主因：${topCat.shortTitle}",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium
                            ),
                            color = catColor
                        )
                    }
                }
            }

            if (site.issueCount > 0) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.horizontalScroll(rememberScrollState())
                ) {
                    RescueActionPill(
                        title = "强制汇报",
                        icon = TorrDeckIcons.CellTower,
                        enabled = !isExecutingAction,
                        onClick = onReannounce
                    )
                    RescueActionPill(
                        title = "换域名 / Passkey",
                        icon = TorrDeckIcons.Sync,
                        tint = tokens.accent,
                        enabled = !isExecutingAction,
                        onClick = onOpenRewrite
                    )
                    if (site.unregisteredCount > 0) {
                        RescueActionPill(
                            title = "清理已删种 (${site.unregisteredCount})",
                            icon = TorrDeckIcons.DeleteSweep,
                            tint = tokens.red,
                            enabled = !isExecutingAction,
                            onClick = onSafeDeleteUnregistered
                        )
                    }
                    RescueActionPill(
                        title = "查看明细",
                        icon = TorrDeckIcons.FormatListBulleted,
                        enabled = true,
                        onClick = onOpenDetail
                    )
                }
            }
        }
    }
}

@Composable
private fun RescueActionPill(
    title: String,
    icon: ImageVector,
    tint: Color? = null,
    prominent: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    val tokens = LocalTorrDeckTheme.current
    if (prominent) {
        val bgColor = tint ?: tokens.accent
        Row(
            modifier = Modifier
                .clip(CircleShape)
                .background(if (enabled) bgColor else bgColor.copy(alpha = 0.45f))
                .clickable(enabled = enabled, onClick = onClick)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(14.dp)
            )
            Text(
                text = title,
                style = MaterialTheme.typography.labelMedium.copy(
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                ),
                color = Color.White,
                maxLines = 1
            )
        }
    } else {
        val fgColor = tint ?: tokens.textPrimary
        LiquidGlassSurface(
            shape = CircleShape,
            modifier = Modifier.clickable(enabled = enabled, onClick = onClick)
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = if (enabled) fgColor else fgColor.copy(alpha = 0.45f),
                    modifier = Modifier.size(14.dp)
                )
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    ),
                    color = if (enabled) fgColor else fgColor.copy(alpha = 0.45f),
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun ScanErrorCard(error: String) {
    val tokens = LocalTorrDeckTheme.current
    GlassContentCard(
        cornerRadius = 16.dp,
        tint = tokens.orange.copy(alpha = 0.14f),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = TorrDeckIcons.Warning,
                contentDescription = null,
                tint = tokens.orange,
                modifier = Modifier.size(18.dp)
            )
            Text(
                text = "部分服务器扫描失败：$error",
                style = MaterialTheme.typography.bodySmall,
                color = tokens.textPrimary
            )
        }
    }
}

@Composable
private fun AllHealthyDiagnosticsCard(
    summary: TrackerDiagnosticSummary,
    onFullDeepScan: () -> Unit
) {
    val tokens = LocalTorrDeckTheme.current
    GlassContentCard(
        cornerRadius = 22.dp,
        tint = tokens.uploadGreen.copy(alpha = 0.10f),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("diag_all_healthy_card")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = TorrDeckIcons.VerifiedUser,
                contentDescription = null,
                tint = tokens.uploadGreen,
                modifier = Modifier.size(40.dp)
            )
            Text(
                text = "未发现红种或 Tracker 异常",
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = tokens.textPrimary
            )
            Text(
                text = "本次在 ${summary.totalTorrentsInScope} 个任务中扫描了 ${summary.scannedTorrentsCount} 个目标，所有已检 Tracker 均工作正常。",
                style = MaterialTheme.typography.bodySmall,
                color = tokens.textSecondary,
                textAlign = TextAlign.Center
            )
            if (summary.mode == TrackerScanMode.SMART_FAST &&
                summary.scannedTorrentsCount < summary.totalTorrentsInScope
            ) {
                LiquidGlassSurface(
                    shape = CircleShape,
                    modifier = Modifier.clickable(onClick = onFullDeepScan)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = TorrDeckIcons.Search,
                            contentDescription = null,
                            tint = tokens.accent,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = "切换全量深扫复检",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = tokens.accent
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun NotScannedYetCard() {
    val tokens = LocalTorrDeckTheme.current
    GlassContentCard(
        cornerRadius = 22.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = StethoscopeIcon,
                contentDescription = null,
                tint = tokens.accent,
                modifier = Modifier.size(38.dp)
            )
            Text(
                text = "准备就绪，等待诊断",
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = tokens.textPrimary
            )
            Text(
                text = "点击上方「开始红种诊断」，自动聚合 unregistered、汇报超时、Passkey 异常与连接被拒原因。",
                style = MaterialTheme.typography.bodySmall,
                color = tokens.textSecondary,
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
private fun NoServerDiagnosticsEmptyCard(onGoToServers: () -> Unit) {
    val tokens = LocalTorrDeckTheme.current
    GlassContentCard(
        cornerRadius = 22.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(
                imageVector = TorrDeckIcons.Dns,
                contentDescription = null,
                tint = tokens.textSecondary,
                modifier = Modifier.size(40.dp)
            )
            Text(
                text = "尚未添加下载服务器",
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = tokens.textPrimary
            )
            Text(
                text = "请先添加 qBittorrent 或 Transmission 服务器后再进行红种诊断。",
                style = MaterialTheme.typography.bodySmall,
                color = tokens.textSecondary,
                textAlign = TextAlign.Center
            )
            Button(
                onClick = onGoToServers,
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = tokens.accent,
                    contentColor = Color.White
                )
            ) {
                Icon(
                    imageVector = TorrDeckIcons.AddCircleOutline,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(text = "前往服务器管理", fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

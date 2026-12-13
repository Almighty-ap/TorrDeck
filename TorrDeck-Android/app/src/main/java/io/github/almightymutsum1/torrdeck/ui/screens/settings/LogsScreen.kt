package io.github.almightymutsum1.torrdeck.ui.screens.settings

import io.github.almightymutsum1.torrdeck.ui.theme.TorrDeckIcons
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.almightymutsum1.torrdeck.core.engine.AppLogger
import io.github.almightymutsum1.torrdeck.core.model.Formatters
import io.github.almightymutsum1.torrdeck.core.model.LogSeverity
import io.github.almightymutsum1.torrdeck.core.model.QbLogEntry
import io.github.almightymutsum1.torrdeck.core.model.ServerType
import io.github.almightymutsum1.torrdeck.ui.components.GlassTopBar
import io.github.almightymutsum1.torrdeck.ui.theme.GlassContentCard
import io.github.almightymutsum1.torrdeck.ui.theme.GlassIconButton
import io.github.almightymutsum1.torrdeck.ui.theme.LocalTorrDeckTheme
import io.github.almightymutsum1.torrdeck.ui.theme.withTabularDigits
import io.github.almightymutsum1.torrdeck.ui.viewmodel.AppState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val AppLogTimeFormatter: DateTimeFormatter =
    DateTimeFormatter.ofPattern("HH:mm:ss", Locale.US)

@Composable
fun QbLogsScreen(
    appState: AppState,
    modifier: Modifier = Modifier
) {
    val tokens = LocalTorrDeckTheme.current
    val coroutineScope = rememberCoroutineScope()

    val qbServers = remember(appState.servers) {
        appState.servers.filter { it.type == ServerType.QBITTORRENT }
    }
    var selectedQbServerID by remember { mutableStateOf<String?>(null) }
    var serverMenuExpanded by remember { mutableStateOf(false) }

    val targetServer = remember(selectedQbServerID, appState.selectedServerID, qbServers) {
        qbServers.firstOrNull { it.id == selectedQbServerID }
            ?: appState.activeServer?.takeIf { it.type == ServerType.QBITTORRENT }
            ?: qbServers.firstOrNull()
    }

    var logs by remember { mutableStateOf<List<QbLogEntry>>(emptyList()) }
    var levelFilter by remember { mutableIntStateOf(0) } // 0 = all
    var isLoading by remember { mutableStateOf(false) }

    suspend fun fetchLogs() {
        val srv = targetServer ?: return
        val cli = appState.client(srv.id) ?: return
        isLoading = true
        try {
            logs = cli.fetchServerLogs(lastKnownId = -1)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            appState.showToast("getQbLogs 获取日志失败: ${e.message}", isError = true)
        } finally {
            isLoading = false
        }
    }

    LaunchedEffect(targetServer?.id) {
        logs = emptyList()
        if (targetServer != null) {
            fetchLogs()
        }
    }

    val filtered = remember(logs, levelFilter) {
        logs.filter { levelFilter == 0 || it.type == levelFilter }.reversed()
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .testTag("screen_qbLogs")
    ) {
        GlassTopBar(
            title = "QB 实时日志",
            subtitle = targetServer?.name,
            actions = {
                if (qbServers.size > 1) {
                    Box {
                        GlassIconButton(
                            onClick = { serverMenuExpanded = true },
                            contentDescription = "切换服务器",
                            modifier = Modifier.testTag("qb_logs_server_switcher")
                        ) {
                            Icon(
                                imageVector = TorrDeckIcons.Dns,
                                contentDescription = "切换服务器",
                                tint = tokens.accent,
                                modifier = Modifier.size(19.dp)
                            )
                        }
                        DropdownMenu(
                            expanded = serverMenuExpanded,
                            onDismissRequest = { serverMenuExpanded = false }
                        ) {
                            for (srv in qbServers) {
                                DropdownMenuItem(
                                    text = { Text(srv.name) },
                                    trailingIcon = {
                                        if (srv.id == targetServer?.id) {
                                            Icon(
                                                imageVector = TorrDeckIcons.Check,
                                                contentDescription = null,
                                                tint = tokens.accent,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    },
                                    onClick = {
                                        selectedQbServerID = srv.id
                                        serverMenuExpanded = false
                                    }
                                )
                            }
                        }
                    }
                }
                GlassIconButton(
                    onClick = {
                        if (!isLoading) {
                            coroutineScope.launch { fetchLogs() }
                        }
                    },
                    contentDescription = "刷新日志",
                    modifier = Modifier.testTag("qb_logs_refresh_button")
                ) {
                    Icon(
                        imageVector = TorrDeckIcons.Refresh,
                        contentDescription = "刷新日志",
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
                .padding(horizontal = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            LogSeveritySegmentedRow(
                options = listOf(0 to "全部", 1 to "普通", 2 to "信息", 4 to "警告", 8 to "严重"),
                selected = levelFilter,
                onSelect = { levelFilter = it }
            )

            if (targetServer == null) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    GlassContentCard(cornerRadius = 20.dp, modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(TorrDeckIcons.Terminal, contentDescription = null, tint = tokens.textSecondary, modifier = Modifier.size(36.dp))
                            Text(
                                text = "暂无 qBittorrent 服务器",
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = tokens.textPrimary
                            )
                            Text(
                                text = "实时日志仅支持 qBittorrent 下载器",
                                style = MaterialTheme.typography.bodySmall,
                                color = tokens.textSecondary
                            )
                        }
                    }
                }
            } else if (filtered.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    GlassContentCard(cornerRadius = 20.dp, modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(TorrDeckIcons.Description, contentDescription = null, tint = tokens.textSecondary, modifier = Modifier.size(36.dp))
                            Text(
                                text = "暂无服务器日志",
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = tokens.textPrimary
                            )
                        }
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(items = filtered, key = { "qblog_${it.id}" }) { entry ->
                        val badgeColor = when (entry.type) {
                            2 -> tokens.downloadBlue
                            4 -> tokens.orange
                            8 -> tokens.red
                            else -> tokens.textSecondary
                        }
                        val tsSec = if (entry.timestamp / 1000L > 1_000_000_000L) entry.timestamp / 1000L else entry.timestamp
                        GlassContentCard(cornerRadius = 16.dp, modifier = Modifier.fillMaxWidth()) {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .clip(CircleShape)
                                            .background(badgeColor.copy(alpha = 0.16f))
                                            .padding(horizontal = 8.dp, vertical = 2.dp)
                                    ) {
                                        Text(
                                            text = entry.levelName,
                                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                            color = badgeColor
                                        )
                                    }
                                    Text(
                                        text = Formatters.timestamp(tsSec),
                                        style = MaterialTheme.typography.labelSmall.withTabularDigits(),
                                        color = tokens.textSecondary
                                    )
                                }
                                SelectionContainer {
                                    Text(
                                        text = entry.message,
                                        style = MaterialTheme.typography.bodySmall.copy(
                                            fontSize = 12.sp,
                                            fontFamily = FontFamily.Monospace
                                        ),
                                        color = tokens.textPrimary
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

@Composable
fun AppLogsScreen(
    appState: AppState,
    modifier: Modifier = Modifier
) {
    val tokens = LocalTorrDeckTheme.current
    val clipboardManager = LocalClipboardManager.current

    var selectedSeverity by remember { mutableStateOf<LogSeverity?>(null) }
    var refreshTick by remember { mutableIntStateOf(0) }

    val allEntries = remember(refreshTick) { AppLogger.shared.entries }
    val filtered = remember(allEntries, selectedSeverity) {
        allEntries.filter { selectedSeverity == null || it.severity == selectedSeverity }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .testTag("screen_appLogs")
    ) {
        GlassTopBar(
            title = "应用日志",
            actions = {
                GlassIconButton(
                    onClick = {
                        if (filtered.isNotEmpty()) {
                            clipboardManager.setText(AnnotatedString(AppLogger.shared.formattedText(filtered)))
                            appState.showToast("已复制 ${filtered.size} 条应用日志")
                        }
                    },
                    contentDescription = "复制日志",
                    modifier = Modifier.testTag("app_logs_copy_button")
                ) {
                    Icon(
                        imageVector = TorrDeckIcons.ContentCopy,
                        contentDescription = "复制日志",
                        tint = if (filtered.isEmpty()) tokens.textSecondary.copy(alpha = 0.4f) else tokens.accent,
                        modifier = Modifier.size(18.dp)
                    )
                }

                GlassIconButton(
                    onClick = {
                        AppLogger.shared.clear()
                        refreshTick += 1
                    },
                    contentDescription = "清空",
                    modifier = Modifier.testTag("app_logs_clear_button")
                ) {
                    Icon(
                        imageVector = TorrDeckIcons.DeleteSweep,
                        contentDescription = "清空",
                        tint = if (allEntries.isEmpty()) tokens.textSecondary.copy(alpha = 0.4f) else tokens.red,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.navigationBars)
                .padding(horizontal = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            val sevOptions = listOf<Pair<LogSeverity?, String>>(
                null to "全部",
                LogSeverity.DEBUG to "DEBUG",
                LogSeverity.INFO to "INFO",
                LogSeverity.WARNING to "WARN",
                LogSeverity.ERROR to "ERROR"
            )
            LogSeveritySegmentedRow(
                options = sevOptions,
                selected = selectedSeverity,
                onSelect = { selectedSeverity = it }
            )

            if (filtered.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    GlassContentCard(cornerRadius = 20.dp, modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(TorrDeckIcons.Description, contentDescription = null, tint = tokens.textSecondary, modifier = Modifier.size(36.dp))
                            Text(
                                text = "暂无应用运行日志",
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = tokens.textPrimary
                            )
                        }
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(items = filtered, key = { "applog_${it.id}" }) { entry ->
                        val sevColor = when (entry.severity) {
                            LogSeverity.DEBUG -> tokens.textSecondary
                            LogSeverity.INFO -> tokens.downloadBlue
                            LogSeverity.WARNING -> tokens.orange
                            LogSeverity.ERROR -> tokens.red
                        }
                        val timeText = entry.timestamp.atZone(ZoneId.systemDefault()).format(AppLogTimeFormatter)
                        GlassContentCard(cornerRadius = 16.dp, modifier = Modifier.fillMaxWidth()) {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = entry.severity.rawValue,
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                        color = sevColor
                                    )
                                    Text(
                                        text = entry.source,
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                        color = tokens.textPrimary,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Text(
                                        text = timeText,
                                        style = MaterialTheme.typography.labelSmall.withTabularDigits(),
                                        color = tokens.textSecondary
                                    )
                                }
                                SelectionContainer {
                                    Text(
                                        text = entry.message,
                                        style = MaterialTheme.typography.bodySmall.copy(
                                            fontSize = 12.sp,
                                            fontFamily = FontFamily.Monospace
                                        ),
                                        color = tokens.textPrimary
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

@Composable
private fun <T> LogSeveritySegmentedRow(
    options: List<Pair<T, String>>,
    selected: T,
    onSelect: (T) -> Unit
) {
    val tokens = LocalTorrDeckTheme.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(CircleShape)
            .background(tokens.textSecondary.copy(alpha = 0.12f))
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        for ((value, label) in options) {
            val isSelected = value == selected
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(CircleShape)
                    .background(if (isSelected) tokens.accent else Color.Transparent)
                    .clickable { onSelect(value) }
                    .padding(vertical = 7.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                    ),
                    color = if (isSelected) Color.White else tokens.textPrimary,
                    maxLines = 1
                )
            }
        }
    }
}

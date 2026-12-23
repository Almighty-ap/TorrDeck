package io.github.almightymutsum1.torrdeck.ui.screens.tools

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.almightymutsum1.torrdeck.core.engine.AppLogger
import io.github.almightymutsum1.torrdeck.core.model.ServerConfig
import io.github.almightymutsum1.torrdeck.core.model.ServerPreferences
import io.github.almightymutsum1.torrdeck.core.model.ServerTransferState
import io.github.almightymutsum1.torrdeck.core.model.ServerType
import io.github.almightymutsum1.torrdeck.ui.components.GlassTopBar
import io.github.almightymutsum1.torrdeck.ui.theme.GlassContentCard
import io.github.almightymutsum1.torrdeck.ui.theme.HubRowLabel
import io.github.almightymutsum1.torrdeck.ui.theme.HubSectionHeader
import io.github.almightymutsum1.torrdeck.ui.theme.LocalTorrDeckTheme
import io.github.almightymutsum1.torrdeck.ui.theme.StethoscopeIcon
import io.github.almightymutsum1.torrdeck.ui.theme.TorrDeckIcons
import io.github.almightymutsum1.torrdeck.ui.viewmodel.AppState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
fun ToolsHubScreen(
    appState: AppState
) {
    val tokens = LocalTorrDeckTheme.current
    val scope = rememberCoroutineScope()
    val qbServers = appState.servers.filter { it.type == ServerType.QBITTORRENT }
    val diagnosticCount = appState.trackerDiagnosticBadgeCount
    val summary = appState.trackerDiagnosticSummary
    val enabledHRRuleCount = appState.settings.siteHRRules.count { it.enabled }
    val quickSpeedTargetServer = appState.activeServer
        ?: appState.servers.firstOrNull { it.isDefault }
        ?: appState.servers.firstOrNull()

    var quickSpeedServer by remember { mutableStateOf<ServerConfig?>(null) }
    var quickSpeedPrefs by remember { mutableStateOf<ServerPreferences?>(null) }
    var isLoadingQuickSpeedPrefs by remember { mutableStateOf(false) }

    LaunchedEffect(quickSpeedServer?.id) {
        val srv = quickSpeedServer
        if (srv == null) {
            quickSpeedPrefs = null
            isLoadingQuickSpeedPrefs = false
            return@LaunchedEffect
        }
        val cli = appState.client(srv.id)
        if (cli == null) {
            quickSpeedPrefs = null
            isLoadingQuickSpeedPrefs = false
            return@LaunchedEffect
        }
        isLoadingQuickSpeedPrefs = true
        try {
            quickSpeedPrefs = cli.fetchPreferences()
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            AppLogger.shared.error("QuickSpeed[${srv.name}]", "获取服务器设置失败: ${e.message ?: "未知错误"}")
            quickSpeedPrefs = null
        } finally {
            isLoadingQuickSpeedPrefs = false
        }
    }

    val diagnosticsSubtitle = when {
        appState.isScanningTrackers -> {
            if (appState.trackerScanProgressTotal > 0) {
                "扫描中 ${appState.trackerScanProgressCompleted}/${appState.trackerScanProgressTotal}"
            } else {
                "正在扫描 Tracker 状态"
            }
        }
        summary != null -> {
            if (summary.totalIssueCount == 0) {
                "${summary.scannedTorrentsCount} 个种子全部健康"
            } else {
                "已扫 ${summary.scannedTorrentsCount} 个 · ${summary.totalIssueCount} 异常"
            }
        }
        else -> "扫描红种并批量处理"
    }

    val diagnosticsPillText = when {
        diagnosticCount > 0 -> "$diagnosticCount 异常"
        summary != null -> "健康"
        else -> null
    }
    val diagnosticsPillTint = if (diagnosticCount > 0) tokens.red else tokens.uploadGreen

    val serverCountSummary = if (appState.servers.isEmpty()) {
        "未添加"
    } else {
        "${appState.connectedServerCount}/${appState.servers.size} 在线"
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .testTag("screen_tools_hub")
    ) {
        GlassTopBar(title = "工具")

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item(key = "section_diagnostics") {
                Column(modifier = Modifier.fillMaxWidth()) {
                    HubSectionHeader(title = "诊断与排查")
                    GlassContentCard(
                        cornerRadius = 22.dp,
                        contentPadding = PaddingValues(0.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            HubRowLabel(
                                icon = StethoscopeIcon,
                                iconTint = tokens.red,
                                title = "红种与 Tracker 诊断",
                                subtitle = diagnosticsSubtitle,
                                statusPillText = diagnosticsPillText,
                                statusPillTint = diagnosticsPillTint,
                                onClick = { appState.openTrackerDiagnostics(serverID = null, autoScan = true) },
                                modifier = Modifier.testTag("tools_hub_diagnostics_row")
                            )
                            HorizontalDivider(
                                modifier = Modifier.padding(start = 62.dp),
                                color = tokens.textPrimary.copy(alpha = 0.08f)
                            )
                            HubRowLabel(
                                icon = TorrDeckIcons.Shield,
                                iconTint = tokens.orange,
                                title = "H&R 护航",
                                subtitle = if (enabledHRRuleCount == 0) {
                                    "配置站点保种规则，防止提前删种"
                                } else {
                                    "已启用 $enabledHRRuleCount 条站点保种规则"
                                },
                                trailingText = if (enabledHRRuleCount > 0) "$enabledHRRuleCount 条" else null,
                                onClick = { appState.navigateToHRGuard() },
                                modifier = Modifier.testTag("tools_hub_hr_guard_row")
                            )
                        }
                    }
                }
            }

            item(key = "section_logs") {
                Column(modifier = Modifier.fillMaxWidth()) {
                    HubSectionHeader(title = "日志中心")
                    GlassContentCard(
                        cornerRadius = 22.dp,
                        contentPadding = PaddingValues(0.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            HubRowLabel(
                                icon = TorrDeckIcons.Terminal,
                                iconTint = tokens.indigo,
                                title = "QB 实时日志",
                                subtitle = if (qbServers.isEmpty()) "仅支持 qBittorrent" else "查看下载器实时日志",
                                trailingText = if (qbServers.isEmpty()) null else "${qbServers.size} 台",
                                onClick = { appState.openQbLogs() },
                                modifier = Modifier.testTag("tools_hub_qb_logs_row")
                            )
                            HorizontalDivider(
                                modifier = Modifier.padding(start = 62.dp),
                                color = tokens.textPrimary.copy(alpha = 0.08f)
                            )
                            HubRowLabel(
                                icon = TorrDeckIcons.FindInPage,
                                iconTint = tokens.downloadBlue,
                                title = "应用日志",
                                subtitle = "运行日志与请求记录",
                                trailingText = "${AppLogger.shared.entries.size} 条",
                                onClick = { appState.openAppLogs() },
                                modifier = Modifier.testTag("tools_hub_app_logs_row")
                            )
                        }
                    }
                }
            }

            item(key = "section_ops") {
                Column(modifier = Modifier.fillMaxWidth()) {
                    HubSectionHeader(title = "服务器运维")
                    GlassContentCard(
                        cornerRadius = 22.dp,
                        contentPadding = PaddingValues(0.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            HubRowLabel(
                                icon = TorrDeckIcons.Dns,
                                iconTint = tokens.teal,
                                title = "服务器管理",
                                subtitle = "添加、排序和分组服务器",
                                trailingText = serverCountSummary,
                                onClick = { appState.openServersManagement() },
                                modifier = Modifier.testTag("tools_hub_servers_row")
                            )
                            HorizontalDivider(
                                modifier = Modifier.padding(start = 62.dp),
                                color = tokens.textPrimary.copy(alpha = 0.08f)
                            )
                            HubRowLabel(
                                icon = TorrDeckIcons.Timer,
                                iconTint = tokens.downloadBlue,
                                title = "快捷限速与定时计划",
                                subtitle = if (quickSpeedTargetServer == null) {
                                    "请先添加下载服务器"
                                } else {
                                    "一键切换全局限速档位与定时备用限速"
                                },
                                trailingText = quickSpeedTargetServer?.name,
                                onClick = {
                                    if (quickSpeedTargetServer != null) {
                                        quickSpeedServer = quickSpeedTargetServer
                                    } else {
                                        appState.showToast("请先添加下载服务器", isError = true)
                                    }
                                },
                                modifier = Modifier.testTag("tools_hub_quick_speed_row")
                            )
                            HorizontalDivider(
                                modifier = Modifier.padding(start = 62.dp),
                                color = tokens.textPrimary.copy(alpha = 0.08f)
                            )
                            HubRowLabel(
                                icon = TorrDeckIcons.Tune,
                                iconTint = tokens.orange,
                                title = "服务器设置",
                                subtitle = "全局限速、默认路径与连接数",
                                trailingText = (appState.activeServer ?: appState.servers.firstOrNull())?.name,
                                onClick = { appState.openServerSettings() },
                                modifier = Modifier.testTag("tools_hub_server_settings_row")
                            )
                        }
                    }
                }
            }
        }
    }

    quickSpeedServer?.let { srv ->
        val stats = appState.transferStateByServer[srv.id] ?: ServerTransferState()
        QuickSpeedSheet(
            serverName = srv.name,
            serverType = srv.type,
            transferState = stats,
            preferences = quickSpeedPrefs,
            presets = appState.settings.speedLimitPresets,
            isLoadingPreferences = isLoadingQuickSpeedPrefs,
            onApplyLimits = { dl, ul ->
                appState.applyGlobalSpeedLimits(srv.id, dl, ul)
            },
            onToggleAltSpeed = { enabled ->
                val currentAlt = appState.transferStateByServer[srv.id]?.useAltSpeedLimits == true
                if (enabled != currentAlt) {
                    scope.launch { appState.toggleAltSpeedLimits(srv) }
                }
            },
            onSaveSchedule = { updated ->
                quickSpeedPrefs = updated
                appState.saveSpeedSchedule(srv.id, updated)
            },
            onUpdatePresets = { presets ->
                appState.updateSpeedLimitPresets(presets)
            },
            onDismiss = { quickSpeedServer = null }
        )
    }
}

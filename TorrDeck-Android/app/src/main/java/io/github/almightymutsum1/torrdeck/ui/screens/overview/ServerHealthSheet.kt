package io.github.almightymutsum1.torrdeck.ui.screens.overview

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.almightymutsum1.torrdeck.core.model.Formatters
import io.github.almightymutsum1.torrdeck.core.model.ServerPreferences
import io.github.almightymutsum1.torrdeck.core.model.ServerTransferState
import io.github.almightymutsum1.torrdeck.core.model.ServerType
import io.github.almightymutsum1.torrdeck.ui.theme.GlassContentCard
import io.github.almightymutsum1.torrdeck.ui.theme.HubSectionHeader
import io.github.almightymutsum1.torrdeck.ui.theme.LocalTorrDeckTheme
import io.github.almightymutsum1.torrdeck.ui.theme.TorrDeckIcons
import io.github.almightymutsum1.torrdeck.ui.theme.TorrDeckThemeTokens
import io.github.almightymutsum1.torrdeck.ui.theme.withTabularDigits
import java.util.Locale

private const val HEALTH_MASK_EVERYDAY = 127
private const val HEALTH_MASK_WEEKDAYS = 62
private const val HEALTH_MASK_WEEKENDS = 65

private enum class ServerHealthLevel {
    CONNECTED,
    FIREWALLED,
    DISCONNECTED,
    UNKNOWN
}

private fun resolveServerHealthLevel(
    connectionStatus: String,
    portOpen: Boolean?
): ServerHealthLevel {
    val normalized = connectionStatus.trim().lowercase(Locale.US)
    if (normalized == "disconnected" || normalized == "offline" || normalized == "error") {
        return ServerHealthLevel.DISCONNECTED
    }
    if (portOpen == true) {
        return ServerHealthLevel.CONNECTED
    }
    if (portOpen == false) {
        return ServerHealthLevel.FIREWALLED
    }
    return when (normalized) {
        "connected" -> ServerHealthLevel.CONNECTED
        "firewalled" -> ServerHealthLevel.FIREWALLED
        else -> ServerHealthLevel.UNKNOWN
    }
}

private fun ServerHealthLevel.tintColor(tokens: TorrDeckThemeTokens): Color = when (this) {
    ServerHealthLevel.CONNECTED -> tokens.uploadGreen
    ServerHealthLevel.FIREWALLED -> tokens.orange
    ServerHealthLevel.DISCONNECTED -> tokens.red
    ServerHealthLevel.UNKNOWN -> tokens.textSecondary
}

private fun ServerHealthLevel.pillLabel(): String = when (this) {
    ServerHealthLevel.CONNECTED -> "可连接"
    ServerHealthLevel.FIREWALLED -> "防火墙受限"
    ServerHealthLevel.DISCONNECTED -> "已断开"
    ServerHealthLevel.UNKNOWN -> "状态未知"
}

private fun ServerHealthLevel.heroHeadline(): String = when (this) {
    ServerHealthLevel.CONNECTED -> "可连接 · 入站正常"
    ServerHealthLevel.FIREWALLED -> "防火墙受限 · 入站可能未开放"
    ServerHealthLevel.DISCONNECTED -> "网络已断开"
    ServerHealthLevel.UNKNOWN -> "连接状态未知"
}

private fun ServerHealthLevel.heroDescription(serverType: ServerType): String = when (this) {
    ServerHealthLevel.CONNECTED ->
        "当前入站连接通畅，外部节点可主动连入，有利于提高保种与下载效率。"
    ServerHealthLevel.FIREWALLED ->
        "外部节点可能无法主动连入，建议检查路由器端口转发、防火墙规则或开启 UPnP。"
    ServerHealthLevel.DISCONNECTED ->
        "下载器当前未建立有效网络会话，请检查宿主机网络、端口监听或客户端运行状态。"
    ServerHealthLevel.UNKNOWN ->
        if (serverType == ServerType.TRANSMISSION) {
            "Transmission 未主动上报入站状态，可点击下方按钮发起实时端口测试。"
        } else {
            "暂未获取到完整连通性状态，可点击下方按钮刷新并检测当前入站状态。"
        }
}

private fun ServerHealthLevel.icon(): ImageVector = when (this) {
    ServerHealthLevel.CONNECTED -> TorrDeckIcons.CheckCircle
    ServerHealthLevel.FIREWALLED -> TorrDeckIcons.Warning
    ServerHealthLevel.DISCONNECTED -> TorrDeckIcons.WifiOff
    ServerHealthLevel.UNKNOWN -> TorrDeckIcons.HelpOutline
}

/**
 * Compact clickable health badge intended for `ServerOverviewCard`.
 * Green = 可连接 / Amber = 防火墙受限 / Red = 已断开 / Gray = 状态未知.
 */
@Composable
fun ServerHealthStatusPill(
    connectionStatus: String,
    portOpen: Boolean?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val tokens = LocalTorrDeckTheme.current
    val level = resolveServerHealthLevel(connectionStatus = connectionStatus, portOpen = portOpen)
    val tint = level.tintColor(tokens)

    Row(
        modifier = Modifier
            .testTag("server_health_status_pill")
            .then(modifier)
            .background(tint.copy(alpha = 0.14f), CircleShape)
            .border(
                width = 0.75.dp,
                color = tint.copy(alpha = 0.36f),
                shape = CircleShape
            )
            .clip(CircleShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Icon(
            imageVector = level.icon(),
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(12.dp)
        )
        Text(
            text = level.pillLabel(),
            style = MaterialTheme.typography.labelSmall.copy(
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold
            ),
            color = tint,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ServerHealthSheet(
    serverName: String,
    serverType: ServerType,
    transferState: ServerTransferState,
    preferences: ServerPreferences?,
    hideServerAddress: Boolean,
    isTestingPort: Boolean = false,
    lastPortTestResult: Boolean? = null,
    portTestError: String? = null,
    isLoadingPreferences: Boolean = false,
    onTestPort: () -> Unit,
    onOpenQuickSpeed: () -> Unit,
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
        modifier = modifier.testTag("server_health_sheet")
    ) {
        ServerHealthSheetContent(
            serverName = serverName,
            serverType = serverType,
            transferState = transferState,
            preferences = preferences,
            hideServerAddress = hideServerAddress,
            isTestingPort = isTestingPort,
            lastPortTestResult = lastPortTestResult,
            portTestError = portTestError,
            isLoadingPreferences = isLoadingPreferences,
            onTestPort = onTestPort,
            onOpenQuickSpeed = onOpenQuickSpeed,
            onDismiss = onDismiss
        )
    }
}

@Composable
fun ServerHealthSheetContent(
    serverName: String,
    serverType: ServerType,
    transferState: ServerTransferState,
    preferences: ServerPreferences?,
    hideServerAddress: Boolean,
    isTestingPort: Boolean = false,
    lastPortTestResult: Boolean? = null,
    portTestError: String? = null,
    isLoadingPreferences: Boolean = false,
    onTestPort: () -> Unit,
    onOpenQuickSpeed: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val tokens = LocalTorrDeckTheme.current
    val effectivePortOpen = lastPortTestResult ?: transferState.portOpen
    val healthLevel = resolveServerHealthLevel(
        connectionStatus = transferState.connectionStatus,
        portOpen = effectivePortOpen
    )
    val statusTint = healthLevel.tintColor(tokens)

    val listenPortText = when {
        preferences != null && preferences.listenPort > 0 -> preferences.listenPort.toString()
        isLoadingPreferences && preferences == null -> "读取中..."
        else -> "未上报"
    }
    val upnpText = when {
        preferences == null && isLoadingPreferences -> "读取中..."
        preferences == null -> "未知"
        preferences.upnpEnabled -> "已开启"
        else -> "未开启"
    }
    val externalIpText = when {
        hideServerAddress -> "•••.•••.•••.•••"
        transferState.lastExternalAddressV4.isNotBlank() -> transferState.lastExternalAddressV4
        else -> "未上报"
    }
    val freeSpaceText = if (transferState.freeSpaceOnDisk > 0L) {
        Formatters.bytes(transferState.freeSpaceOnDisk)
    } else {
        "-"
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .navigationBarsPadding()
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
                    .background(statusTint.copy(alpha = 0.16f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = TorrDeckIcons.Shield,
                    contentDescription = null,
                    tint = statusTint,
                    modifier = Modifier.size(20.dp)
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = "端口与健康度",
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
                    .testTag("server_health_close_button"),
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

        // Section 1: Connection Status Hero Card + Port Test Action
        GlassContentCard(
            cornerRadius = 20.dp,
            tint = statusTint.copy(alpha = if (tokens.isDark) 0.10f else 0.07f),
            contentPadding = PaddingValues(14.dp),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("server_health_hero_card")
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(statusTint.copy(alpha = 0.18f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = healthLevel.icon(),
                            contentDescription = null,
                            tint = statusTint,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Text(
                            text = healthLevel.heroHeadline(),
                            style = MaterialTheme.typography.titleSmall.copy(
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold
                            ),
                            color = tokens.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = healthLevel.heroDescription(serverType),
                            style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
                            color = tokens.textSecondary
                        )
                    }
                }

                // Live Port Test Result Banner
                if (portTestError != null || lastPortTestResult != null) {
                    val resultTint = when {
                        portTestError != null -> tokens.red
                        lastPortTestResult == true -> tokens.uploadGreen
                        else -> tokens.orange
                    }
                    val resultIcon = when {
                        portTestError != null -> TorrDeckIcons.ErrorOutline
                        lastPortTestResult == true -> TorrDeckIcons.CheckCircle
                        else -> TorrDeckIcons.Warning
                    }
                    val resultText = when {
                        portTestError != null -> "端口测试失败：$portTestError"
                        lastPortTestResult == true -> if (serverType == ServerType.TRANSMISSION) {
                            "port-test 通过：入站端口已开放"
                        } else {
                            "状态已刷新：当前入站连接正常（connected）"
                        }
                        else -> if (serverType == ServerType.TRANSMISSION) {
                            "port-test 未通过：入站端口关闭或被防火墙拦截"
                        } else {
                            "状态已刷新：当前处于防火墙受限或未直连状态"
                        }
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(resultTint.copy(alpha = 0.14f))
                            .padding(horizontal = 10.dp, vertical = 8.dp)
                            .testTag("server_health_port_test_result"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = resultIcon,
                            contentDescription = null,
                            tint = resultTint,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = resultText,
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                            color = resultTint
                        )
                    }
                }

                Button(
                    onClick = onTestPort,
                    enabled = !isTestingPort,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = tokens.accent,
                        contentColor = Color.White
                    ),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("server_health_test_port_button")
                ) {
                    if (isTestingPort) {
                        CircularProgressIndicator(
                            color = Color.White,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "正在测试入站端口...",
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                            maxLines = 1
                        )
                    } else {
                        Icon(
                            imageVector = TorrDeckIcons.Refresh,
                            contentDescription = null,
                            modifier = Modifier.size(17.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "测试入站端口",
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                            maxLines = 1
                        )
                    }
                }
            }
        }

        // Section 2: Network & Engine Metrics Grid
        Column {
            HubSectionHeader(title = "网络与引擎指标")
            GlassContentCard(
                cornerRadius = 18.dp,
                contentPadding = PaddingValues(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("server_health_metrics_card")
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        HealthMetricTile(
                            label = "监听端口",
                            value = listenPortText,
                            icon = TorrDeckIcons.Dns,
                            tint = tokens.accent,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("server_health_metric_listen_port")
                        )
                        HealthMetricTile(
                            label = "UPnP 映射",
                            value = upnpText,
                            icon = TorrDeckIcons.CellTower,
                            tint = if (preferences?.upnpEnabled == true) tokens.uploadGreen else tokens.textSecondary,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("server_health_metric_upnp")
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        HealthMetricTile(
                            label = if (hideServerAddress) "外网 IPv4（已隐藏）" else "外网 IPv4",
                            value = externalIpText,
                            icon = if (hideServerAddress) TorrDeckIcons.VisibilityOff else TorrDeckIcons.Shield,
                            tint = if (hideServerAddress) tokens.textSecondary else tokens.teal,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("server_health_metric_external_ip")
                        )
                        HealthMetricTile(
                            label = "可用磁盘空间",
                            value = freeSpaceText,
                            icon = TorrDeckIcons.Storage,
                            tint = tokens.indigo,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("server_health_metric_free_space")
                        )
                    }

                    if (serverType == ServerType.QBITTORRENT) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            HealthMetricTile(
                                label = "DHT 节点",
                                value = transferState.dhtNodes.coerceAtLeast(0).toString(),
                                icon = TorrDeckIcons.CellTower,
                                tint = tokens.teal,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("server_health_metric_dht_nodes")
                            )
                            HealthMetricTile(
                                label = "连接 Peers",
                                value = transferState.totalPeerConnections.coerceAtLeast(0).toString(),
                                icon = TorrDeckIcons.Group,
                                tint = tokens.downloadBlue,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("server_health_metric_peer_connections")
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            val ioJobs = transferState.queuedIoJobs.coerceAtLeast(0)
                            HealthMetricTile(
                                label = "IO 排队",
                                value = ioJobs.toString(),
                                icon = TorrDeckIcons.Layers,
                                tint = if (ioJobs >= 50) tokens.orange else tokens.purple,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("server_health_metric_queued_io")
                            )
                            HealthMetricTile(
                                label = "读缓存命中率",
                                value = formatReadCacheHitRate(transferState.readCacheHits),
                                icon = TorrDeckIcons.ShowChart,
                                tint = tokens.mint,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("server_health_metric_read_cache")
                            )
                        }
                    }
                }
            }
        }

        // Section 3: Current Speed Limit & Schedule Summary + Shortcut
        Column {
            HubSectionHeader(title = "限速与定时计划")
            GlassContentCard(
                cornerRadius = 18.dp,
                contentPadding = PaddingValues(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("server_health_speed_summary_card")
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        HealthSummaryInlineItem(
                            label = "下载上限",
                            value = formatHealthLimitText(transferState.dlRateLimit),
                            valueColor = tokens.downloadBlue,
                            modifier = Modifier.weight(1f)
                        )
                        HealthSummaryInlineItem(
                            label = "上传上限",
                            value = formatHealthLimitText(transferState.upRateLimit),
                            valueColor = tokens.uploadGreen,
                            modifier = Modifier.weight(1f)
                        )
                    }

                    HorizontalDivider(
                        thickness = 0.75.dp,
                        color = tokens.textPrimary.copy(alpha = 0.08f)
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "备用限速（龟速）",
                            style = MaterialTheme.typography.bodySmall,
                            color = tokens.textSecondary
                        )
                        Text(
                            text = if (transferState.useAltSpeedLimits) "已开启" else "已关闭",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = if (transferState.useAltSpeedLimits) tokens.orange else tokens.textPrimary
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "定时计划",
                            style = MaterialTheme.typography.bodySmall,
                            color = tokens.textSecondary
                        )
                        val scheduleText = if (preferences?.schedulerEnabled == true) {
                            "${formatHealthTime(preferences.scheduleFromHour, preferences.scheduleFromMinute)} - " +
                                "${formatHealthTime(preferences.scheduleToHour, preferences.scheduleToMinute)} · " +
                                describeHealthDays(preferences.scheduleDaysMask)
                        } else if (isLoadingPreferences && preferences == null) {
                            "读取中..."
                        } else {
                            "未启用"
                        }
                        Text(
                            text = scheduleText,
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium).withTabularDigits(),
                            color = tokens.textPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(start = 12.dp)
                        )
                    }

                    Button(
                        onClick = onOpenQuickSpeed,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = tokens.accent.copy(alpha = 0.14f),
                            contentColor = tokens.accent
                        ),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("server_health_open_quick_speed_button")
                    ) {
                        Icon(
                            imageVector = TorrDeckIcons.Speed,
                            contentDescription = null,
                            modifier = Modifier.size(17.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "打开快捷限速",
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                            maxLines = 1
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Icon(
                            imageVector = TorrDeckIcons.KeyboardArrowRight,
                            contentDescription = null,
                            modifier = Modifier.size(17.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun HealthMetricTile(
    label: String,
    value: String,
    icon: ImageVector,
    tint: Color,
    modifier: Modifier = Modifier
) {
    val tokens = LocalTorrDeckTheme.current
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(tokens.textPrimary.copy(alpha = 0.045f))
            .padding(horizontal = 11.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(14.dp)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = tokens.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Text(
            text = value,
            style = MaterialTheme.typography.titleSmall.copy(
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold
            ).withTabularDigits(),
            color = tokens.textPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun HealthSummaryInlineItem(
    label: String,
    value: String,
    valueColor: Color,
    modifier: Modifier = Modifier
) {
    val tokens = LocalTorrDeckTheme.current
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = tokens.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold).withTabularDigits(),
            color = valueColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

private fun formatHealthLimitText(bytesPerSec: Long): String =
    if (bytesPerSec <= 0L) "不限速" else Formatters.speed(bytesPerSec)

private fun formatReadCacheHitRate(raw: Double): String {
    if (!raw.isFinite() || raw < 0.0) return "0.0%"
    val clamped = raw.coerceIn(0.0, 100.0)
    return String.format(Locale.US, "%.1f%%", clamped)
}

private fun formatHealthTime(hour: Int, minute: Int): String =
    String.format(Locale.US, "%02d:%02d", hour.coerceIn(0, 23), minute.coerceIn(0, 59))

private fun describeHealthDays(mask: Int): String = when (mask) {
    HEALTH_MASK_EVERYDAY -> "每天"
    HEALTH_MASK_WEEKDAYS -> "工作日"
    HEALTH_MASK_WEEKENDS -> "周末"
    0 -> "未选择"
    else -> {
        val names = listOf(1 to "日", 2 to "一", 4 to "二", 8 to "三", 16 to "四", 32 to "五", 64 to "六")
        names.filter { (mask and it.first) != 0 }.joinToString("、") { "周${it.second}" }
    }
}

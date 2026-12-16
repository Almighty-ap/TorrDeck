package io.github.almightymutsum1.torrdeck.widget

import io.github.almightymutsum1.torrdeck.ui.theme.TorrDeckIcons
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.LocalSize
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment as GlanceAlignment
import androidx.glance.layout.Column as GlanceColumn
import androidx.glance.layout.Row as GlanceRow
import androidx.glance.layout.Spacer as GlanceSpacer
import androidx.glance.layout.fillMaxSize as glanceFillMaxSize
import androidx.glance.layout.fillMaxWidth as glanceFillMaxWidth
import androidx.glance.layout.height as glanceHeight
import androidx.glance.layout.padding as glancePadding
import androidx.glance.layout.width as glanceWidth
import androidx.glance.text.FontWeight as GlanceFontWeight
import androidx.glance.text.Text as GlanceText
import androidx.glance.text.TextStyle as GlanceTextStyle
import io.github.almightymutsum1.torrdeck.R
import io.github.almightymutsum1.torrdeck.core.model.GlobalSettings
import io.github.almightymutsum1.torrdeck.core.model.ServerConfig
import io.github.almightymutsum1.torrdeck.core.model.ServerType
import io.github.almightymutsum1.torrdeck.core.model.TorrDeckWidgetConstants
import io.github.almightymutsum1.torrdeck.core.model.WidgetClientKind
import io.github.almightymutsum1.torrdeck.core.model.WidgetDashboardSnapshot
import io.github.almightymutsum1.torrdeck.core.model.WidgetFormatters
import io.github.almightymutsum1.torrdeck.core.model.WidgetServerSnapshot
import io.github.almightymutsum1.torrdeck.core.security.PersistenceService
import io.github.almightymutsum1.torrdeck.core.security.WidgetDataStore
import io.github.almightymutsum1.torrdeck.ui.theme.AppBackgroundLayer
import io.github.almightymutsum1.torrdeck.ui.theme.GlassContentCard
import io.github.almightymutsum1.torrdeck.ui.theme.LocalTorrDeckTheme
import io.github.almightymutsum1.torrdeck.ui.theme.TorrDeckTheme
import kotlinx.coroutines.launch

enum class ServerWidgetLayoutTier {
    COMPACT,
    MEDIUM;

    companion object {
        fun fromSizeDp(widthDp: Float): ServerWidgetLayoutTier =
            if (widthDp < 220f) COMPACT else MEDIUM
    }
}

class TorrDeckServerWidget : GlanceAppWidget() {
    override val sizeMode: SizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val snapshot = WidgetDataStore.loadSnapshot(context) ?: WidgetDashboardSnapshot.EMPTY
        val appWidgetId = try {
            GlanceAppWidgetManager(context).getAppWidgetId(id)
        } catch (_: Throwable) {
            0
        }
        val selectedServerId = WidgetServerPrefs.getServerId(context, appWidgetId)
        provideContent {
            val size = LocalSize.current
            ServerWidgetContent(
                context = context,
                snapshot = snapshot,
                selectedServerId = selectedServerId,
                tier = ServerWidgetLayoutTier.fromSizeDp(size.width.value)
            )
        }
    }
}

class TorrDeckServerWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = TorrDeckServerWidget()

    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        try {
            WidgetRefreshWorker.schedulePeriodic(context)
            WidgetRefreshWorker.enqueueNow(context)
        } catch (_: Throwable) {
        }
    }

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        super.onUpdate(context, appWidgetManager, appWidgetIds)
        try {
            WidgetRefreshWorker.schedulePeriodic(context)
            WidgetRefreshWorker.enqueueNow(context)
        } catch (_: Throwable) {
        }
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        super.onDeleted(context, appWidgetIds)
        for (id in appWidgetIds) {
            WidgetServerPrefs.clearServerId(context, id)
        }
    }

    override fun onDisabled(context: Context) {
        super.onDisabled(context)
        try {
            WidgetRefreshWorker.cancelPeriodicIfNoWidgets(context)
        } catch (_: Throwable) {
        }
    }
}

@Composable
internal fun ServerWidgetContent(
    context: Context,
    snapshot: WidgetDashboardSnapshot,
    selectedServerId: String?,
    tier: ServerWidgetLayoutTier
) {
    val palette = buildWidgetPalette(snapshot.accentHex)
    val server = snapshot.resolvedServer(selectedServerId)
    if (server == null) {
        WidgetEmptyStateBox(
            context = context,
            palette = palette,
            compact = (tier == ServerWidgetLayoutTier.COMPACT)
        )
        return
    }

    when (tier) {
        ServerWidgetLayoutTier.COMPACT -> ServerCompactLayout(context, server, palette)
        ServerWidgetLayoutTier.MEDIUM -> ServerMediumLayout(context, server, snapshot, palette)
    }
}

@Composable
private fun ServerCompactLayout(
    context: Context,
    server: WidgetServerSnapshot,
    palette: WidgetPalette
) {
    GlanceColumn(
        modifier = GlanceModifier
            .glanceFillMaxSize()
            .background(palette.backdrop)
            .cornerRadius(20.dp)
            .clickable(widgetDeepLinkAction(context, TorrDeckWidgetConstants.serverURL(server.id)))
            .glancePadding(12.dp)
    ) {
        GlanceRow(
            modifier = GlanceModifier.glanceFillMaxWidth(),
            verticalAlignment = GlanceAlignment.CenterVertically
        ) {
            WidgetClientIcon(kind = server.clientKind, size = 18.dp)
            GlanceSpacer(modifier = GlanceModifier.glanceWidth(6.dp))
            GlanceColumn(modifier = GlanceModifier.defaultWeight()) {
                GlanceText(
                    text = if (server.useAltSpeedLimits) "${server.name} 🐢" else server.name,
                    style = GlanceTextStyle(
                        color = palette.textPrimary,
                        fontSize = 12.sp,
                        fontWeight = GlanceFontWeight.Bold
                    ),
                    maxLines = 1
                )
                WidgetConnectionBadge(
                    isConnected = server.isConnected,
                    isConnecting = server.isConnecting,
                    palette = palette
                )
            }
            WidgetSwitchServerButton(palette)
            GlanceSpacer(modifier = GlanceModifier.glanceWidth(4.dp))
            WidgetRefreshIconButton(palette)
        }

        GlanceSpacer(modifier = GlanceModifier.defaultWeight())

        if (server.isConnected) {
            GlanceColumn {
                WidgetSpeedLine(isDownload = false, bytesPerSec = server.upSpeed, palette = palette, fontSizeSp = 15)
                GlanceSpacer(modifier = GlanceModifier.glanceHeight(4.dp))
                WidgetSpeedLine(isDownload = true, bytesPerSec = server.dlSpeed, palette = palette, fontSizeSp = 15)
            }
        } else {
            GlanceColumn {
                GlanceText(
                    text = "⚠ 服务器未连接",
                    style = GlanceTextStyle(
                        color = palette.alertRed,
                        fontSize = 12.sp,
                        fontWeight = GlanceFontWeight.Bold
                    ),
                    maxLines = 1
                )
                GlanceSpacer(modifier = GlanceModifier.glanceHeight(2.dp))
                GlanceText(
                    text = server.statusText.ifEmpty { "请打开应用检查网络" },
                    style = GlanceTextStyle(color = palette.textSecondary, fontSize = 10.sp),
                    maxLines = 2
                )
            }
        }

        GlanceSpacer(modifier = GlanceModifier.defaultWeight())

        GlanceRow(
            modifier = GlanceModifier
                .glanceFillMaxWidth()
                .background(palette.surface)
                .cornerRadius(10.dp)
                .glancePadding(horizontal = 8.dp, vertical = 5.dp),
            verticalAlignment = GlanceAlignment.CenterVertically
        ) {
            GlanceText(
                text = "活跃 ${server.activeTorrentCount}/${server.totalTorrentCount}",
                style = GlanceTextStyle(
                    color = palette.textPrimary,
                    fontSize = 10.sp,
                    fontWeight = GlanceFontWeight.Bold
                ),
                maxLines = 1
            )
            GlanceSpacer(modifier = GlanceModifier.defaultWeight())
            GlanceText(
                text = "余 ${WidgetFormatters.compactBytes(server.freeSpaceOnDisk)}",
                style = GlanceTextStyle(color = palette.textSecondary, fontSize = 10.sp),
                maxLines = 1
            )
        }
    }
}

@Composable
private fun ServerMediumLayout(
    context: Context,
    server: WidgetServerSnapshot,
    snapshot: WidgetDashboardSnapshot,
    palette: WidgetPalette
) {
    GlanceColumn(
        modifier = GlanceModifier
            .glanceFillMaxSize()
            .background(palette.backdrop)
            .cornerRadius(20.dp)
            .clickable(widgetDeepLinkAction(context, TorrDeckWidgetConstants.serverURL(server.id)))
            .glancePadding(12.dp)
    ) {
        GlanceRow(
            modifier = GlanceModifier.glanceFillMaxWidth(),
            verticalAlignment = GlanceAlignment.CenterVertically
        ) {
            WidgetClientIcon(kind = server.clientKind, size = 24.dp)
            GlanceSpacer(modifier = GlanceModifier.glanceWidth(8.dp))
            GlanceColumn(modifier = GlanceModifier.defaultWeight()) {
                GlanceText(
                    text = if (server.useAltSpeedLimits) "${server.name} · 限速" else server.name,
                    style = GlanceTextStyle(
                        color = palette.textPrimary,
                        fontSize = 13.sp,
                        fontWeight = GlanceFontWeight.Bold
                    ),
                    maxLines = 1
                )
                val verPart = if (server.version.isEmpty()) "" else " ${server.version}"
                GlanceText(
                    text = "${server.clientKind.displayName}$verPart · ${WidgetFormatters.timeShort(snapshot.updatedAt)}",
                    style = GlanceTextStyle(color = palette.textSecondary, fontSize = 10.sp),
                    maxLines = 1
                )
            }
            WidgetConnectionBadge(
                isConnected = server.isConnected,
                isConnecting = server.isConnecting,
                palette = palette
            )
            GlanceSpacer(modifier = GlanceModifier.glanceWidth(6.dp))
            WidgetSwitchServerButton(palette)
            GlanceSpacer(modifier = GlanceModifier.glanceWidth(4.dp))
            WidgetRefreshIconButton(palette)
        }

        GlanceSpacer(modifier = GlanceModifier.glanceHeight(8.dp))

        GlanceRow(modifier = GlanceModifier.glanceFillMaxWidth()) {
            GlanceColumn(
                modifier = GlanceModifier
                    .defaultWeight()
                    .background(palette.surface)
                    .cornerRadius(12.dp)
                    .glancePadding(horizontal = 10.dp, vertical = 7.dp)
            ) {
                GlanceText(
                    text = "上传速度",
                    style = GlanceTextStyle(color = palette.textSecondary, fontSize = 10.sp),
                    maxLines = 1
                )
                GlanceSpacer(modifier = GlanceModifier.glanceHeight(2.dp))
                WidgetSpeedLine(isDownload = false, bytesPerSec = server.upSpeed, palette = palette, fontSizeSp = 14)
            }

            GlanceSpacer(modifier = GlanceModifier.glanceWidth(8.dp))

            GlanceColumn(
                modifier = GlanceModifier
                    .defaultWeight()
                    .background(palette.surface)
                    .cornerRadius(12.dp)
                    .glancePadding(horizontal = 10.dp, vertical = 7.dp)
            ) {
                GlanceText(
                    text = "下载速度",
                    style = GlanceTextStyle(color = palette.textSecondary, fontSize = 10.sp),
                    maxLines = 1
                )
                GlanceSpacer(modifier = GlanceModifier.glanceHeight(2.dp))
                WidgetSpeedLine(isDownload = true, bytesPerSec = server.dlSpeed, palette = palette, fontSizeSp = 14)
            }
        }

        GlanceSpacer(modifier = GlanceModifier.defaultWeight())

        GlanceRow(
            modifier = GlanceModifier.glanceFillMaxWidth(),
            verticalAlignment = GlanceAlignment.CenterVertically
        ) {
            ServerMetricLabel(label = "活跃", value = "${server.activeTorrentCount}", palette = palette, modifier = GlanceModifier.defaultWeight())
            ServerMetricLabel(label = "做种", value = "${server.seedingCount}", palette = palette, modifier = GlanceModifier.defaultWeight())
            ServerMetricLabel(label = "下载", value = "${server.downloadingCount}", palette = palette, modifier = GlanceModifier.defaultWeight())
            if (server.erroredCount > 0) {
                ServerMetricLabel(label = "错误", value = "${server.erroredCount}", palette = palette, isAlert = true, modifier = GlanceModifier.defaultWeight())
            } else {
                ServerMetricLabel(label = "剩余", value = WidgetFormatters.compactBytes(server.freeSpaceOnDisk), palette = palette, modifier = GlanceModifier.defaultWeight())
            }
        }
    }
}

@Composable
private fun ServerMetricLabel(
    label: String,
    value: String,
    palette: WidgetPalette,
    isAlert: Boolean = false,
    modifier: GlanceModifier = GlanceModifier
) {
    GlanceRow(modifier = modifier, verticalAlignment = GlanceAlignment.CenterVertically) {
        GlanceText(
            text = "$label ",
            style = GlanceTextStyle(color = palette.textSecondary, fontSize = 10.sp),
            maxLines = 1
        )
        GlanceText(
            text = value,
            style = GlanceTextStyle(
                color = if (isAlert) palette.alertRed else palette.textPrimary,
                fontSize = 10.sp,
                fontWeight = GlanceFontWeight.Bold
            ),
            maxLines = 1
        )
    }
}

class ServerWidgetConfigActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val appWidgetId = intent?.extras?.getInt(
            AppWidgetManager.EXTRA_APPWIDGET_ID,
            AppWidgetManager.INVALID_APPWIDGET_ID
        ) ?: AppWidgetManager.INVALID_APPWIDGET_ID

        setResult(
            RESULT_CANCELED,
            Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
        )

        if (appWidgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            finish()
            return
        }

        val storage = PersistenceService.defaultStorage(this)
        val settings = PersistenceService.loadGlobalSettings(storage)
        val configuredServers = PersistenceService.loadServerMetadataOnly(storage)
        val snapshot = WidgetDataStore.loadSnapshot(this)
        val currentServerId = WidgetServerPrefs.getServerId(this, appWidgetId)

        setContent {
            TorrDeckTheme(
                themeMode = settings.themeMode,
                accentHex = settings.themeAccentHex
            ) {
                ServerWidgetConfigScreen(
                    settings = settings,
                    servers = configuredServers,
                    snapshot = snapshot,
                    selectedServerId = currentServerId,
                    onSelect = { chosenId ->
                        WidgetServerPrefs.setServerId(this, appWidgetId, chosenId)
                    },
                    onApplyFinished = {
                        setResult(
                            RESULT_OK,
                            Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
                        )
                        finish()
                    },
                    onCancel = { finish() },
                    appWidgetId = appWidgetId,
                    context = this
                )
            }
        }
    }
}

@Composable
private fun ServerWidgetConfigScreen(
    settings: GlobalSettings,
    servers: List<ServerConfig>,
    snapshot: WidgetDashboardSnapshot?,
    selectedServerId: String?,
    appWidgetId: Int,
    context: Context,
    onSelect: (String?) -> Unit,
    onApplyFinished: () -> Unit,
    onCancel: () -> Unit
) {
    val tokens = LocalTorrDeckTheme.current
    val coroutineScope = rememberCoroutineScope()

    data class ChoiceItem(
        val id: String,
        val name: String,
        val subtitle: String,
        val clientKind: WidgetClientKind
    )

    val choices: List<ChoiceItem> = if (servers.isNotEmpty()) {
        servers.map { srv ->
            val snap = snapshot?.servers?.firstOrNull { it.id == srv.id }
            val sub = if (snap != null) {
                "${srv.type.displayName} · ${snap.statusShortLabel}"
            } else {
                "${srv.type.displayName} · ${srv.maskedDisplayAddress}"
            }
            ChoiceItem(
                id = srv.id,
                name = srv.name,
                subtitle = sub,
                clientKind = if (srv.type == ServerType.QBITTORRENT) WidgetClientKind.QBITTORRENT else WidgetClientKind.TRANSMISSION
            )
        }
    } else {
        snapshot?.servers?.map { snap ->
            ChoiceItem(
                id = snap.id,
                name = snap.name,
                subtitle = "${snap.clientKind.displayName} · ${snap.statusShortLabel}",
                clientKind = snap.clientKind
            )
        }.orEmpty()
    }

    fun selectAndFinish(chosenId: String?) {
        onSelect(chosenId)
        coroutineScope.launch {
            try {
                val manager = GlanceAppWidgetManager(context)
                val glanceIds = manager.getGlanceIds(TorrDeckServerWidget::class.java)
                val target = glanceIds.firstOrNull { manager.getAppWidgetId(it) == appWidgetId }
                if (target != null) {
                    TorrDeckServerWidget().update(context, target)
                }
            } catch (_: Throwable) {
            }
            onApplyFinished()
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        AppBackgroundLayer(settings = settings, forDrawer = false)

        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.statusBars)
                .windowInsetsPadding(WindowInsets.navigationBars)
                .padding(16.dp)
                .testTag("server_widget_config_screen"),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "选择监控服务器",
                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
                    color = tokens.textPrimary
                )
                IconButton(onClick = onCancel) {
                    Icon(TorrDeckIcons.Close, contentDescription = "关闭", tint = tokens.textPrimary)
                }
            }

            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                item(key = "auto_default") {
                    val isSelected = selectedServerId == null
                    GlassContentCard(
                        cornerRadius = 18.dp,
                        isSelected = isSelected,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { selectAndFinish(null) }
                            .testTag("widget_config_auto_default")
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Icon(
                                imageVector = TorrDeckIcons.AutoMode,
                                contentDescription = null,
                                tint = tokens.accent,
                                modifier = Modifier.size(28.dp)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "自动跟随默认服务器",
                                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                    color = tokens.textPrimary
                                )
                                Text(
                                    text = "优先展示当前设为默认的服务器",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = tokens.textSecondary
                                )
                            }
                            if (isSelected) {
                                Icon(TorrDeckIcons.CheckCircle, contentDescription = null, tint = tokens.accent)
                            }
                        }
                    }
                }

                if (choices.isEmpty()) {
                    item(key = "empty") {
                        GlassContentCard(cornerRadius = 18.dp, modifier = Modifier.fillMaxWidth()) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Icon(TorrDeckIcons.Dns, contentDescription = null, tint = tokens.textSecondary)
                                Text(
                                    text = "暂未配置服务器，请先在 TorrDeck 中添加。",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = tokens.textSecondary
                                )
                            }
                        }
                    }
                } else {
                    items(items = choices, key = { it.id }) { item ->
                        val isSelected = selectedServerId.equals(item.id, ignoreCase = true)
                        val iconRes = when (item.clientKind) {
                            WidgetClientKind.QBITTORRENT -> R.drawable.qbittorrent
                            WidgetClientKind.TRANSMISSION -> R.drawable.transmission
                        }
                        GlassContentCard(
                            cornerRadius = 18.dp,
                            isSelected = isSelected,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { selectAndFinish(item.id) }
                                .testTag("widget_config_server_${item.id}")
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Image(
                                    painter = painterResource(id = iconRes),
                                    contentDescription = item.clientKind.displayName,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .size(34.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = item.name,
                                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                        color = tokens.textPrimary
                                    )
                                    Text(
                                        text = item.subtitle,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = tokens.textSecondary
                                    )
                                }
                                if (isSelected) {
                                    Icon(TorrDeckIcons.CheckCircle, contentDescription = null, tint = tokens.accent)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

package io.github.almightymutsum1.torrdeck.widget

import android.appwidget.AppWidgetManager
import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalSize
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.LinearProgressIndicator
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxHeight
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import io.github.almightymutsum1.torrdeck.R
import io.github.almightymutsum1.torrdeck.core.model.TorrDeckWidgetConstants
import io.github.almightymutsum1.torrdeck.core.model.WidgetActiveTorrentSnapshot
import io.github.almightymutsum1.torrdeck.core.model.WidgetDashboardSnapshot
import io.github.almightymutsum1.torrdeck.core.model.WidgetFormatters
import io.github.almightymutsum1.torrdeck.core.model.WidgetServerSnapshot
import io.github.almightymutsum1.torrdeck.core.security.WidgetDataStore

enum class OverviewWidgetLayoutTier {
    COMPACT,
    MEDIUM,
    LARGE;

    companion object {
        fun fromSizeDp(widthDp: Float, heightDp: Float): OverviewWidgetLayoutTier = when {
            widthDp < 220f -> COMPACT
            heightDp < 200f -> MEDIUM
            else -> LARGE
        }
    }
}

class TorrDeckOverviewWidget : GlanceAppWidget() {
    override val sizeMode: SizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val snapshot = WidgetDataStore.loadSnapshot(context) ?: WidgetDashboardSnapshot.EMPTY
        provideContent {
            val size = LocalSize.current
            OverviewWidgetContent(
                context = context,
                snapshot = snapshot,
                tier = OverviewWidgetLayoutTier.fromSizeDp(size.width.value, size.height.value)
            )
        }
    }
}

class TorrDeckOverviewWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = TorrDeckOverviewWidget()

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

    override fun onDisabled(context: Context) {
        super.onDisabled(context)
        try {
            WidgetRefreshWorker.cancelPeriodicIfNoWidgets(context)
        } catch (_: Throwable) {
        }
    }
}

@Composable
internal fun OverviewWidgetContent(
    context: Context,
    snapshot: WidgetDashboardSnapshot,
    tier: OverviewWidgetLayoutTier
) {
    val palette = buildWidgetPalette(snapshot.accentHex)
    if (!snapshot.hasServers) {
        WidgetEmptyStateBox(
            context = context,
            palette = palette,
            compact = (tier == OverviewWidgetLayoutTier.COMPACT)
        )
        return
    }

    when (tier) {
        OverviewWidgetLayoutTier.COMPACT -> OverviewCompactLayout(context, snapshot, palette)
        OverviewWidgetLayoutTier.MEDIUM -> OverviewMediumLayout(context, snapshot, palette)
        OverviewWidgetLayoutTier.LARGE -> OverviewLargeLayout(context, snapshot, palette)
    }
}

@Composable
private fun OverviewCompactLayout(
    context: Context,
    snapshot: WidgetDashboardSnapshot,
    palette: WidgetPalette
) {
    Column(
        modifier = GlanceModifier
            .fillMaxSize()
            .background(palette.backdrop)
            .cornerRadius(20.dp)
            .clickable(widgetDeepLinkAction(context, TorrDeckWidgetConstants.OVERVIEW_URL))
            .padding(12.dp)
    ) {
        Row(
            modifier = GlanceModifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            WidgetAppBrandBadge(size = 18.dp)
            Spacer(modifier = GlanceModifier.width(6.dp))
            Column(modifier = GlanceModifier.defaultWeight()) {
                Text(
                    text = "全服总览",
                    style = TextStyle(color = palette.textPrimary, fontSize = 12.sp, fontWeight = FontWeight.Bold),
                    maxLines = 1
                )
                Text(
                    text = "${snapshot.onlineServerCount}/${snapshot.totalServerCount} 在线",
                    style = TextStyle(color = palette.textSecondary, fontSize = 10.sp),
                    maxLines = 1
                )
            }
            WidgetRefreshIconButton(palette)
        }

        Spacer(modifier = GlanceModifier.defaultWeight())

        Column(verticalAlignment = Alignment.Vertical.CenterVertically) {
            WidgetSpeedLine(isDownload = false, bytesPerSec = snapshot.totalUploadSpeed, palette = palette, fontSizeSp = 15)
            Spacer(modifier = GlanceModifier.height(4.dp))
            WidgetSpeedLine(isDownload = true, bytesPerSec = snapshot.totalDownloadSpeed, palette = palette, fontSizeSp = 15)
        }

        Spacer(modifier = GlanceModifier.defaultWeight())

        Row(
            modifier = GlanceModifier
                .fillMaxWidth()
                .background(palette.surface)
                .cornerRadius(10.dp)
                .padding(horizontal = 8.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "⚡ 活跃 ${snapshot.activeTorrentCount}",
                style = TextStyle(color = palette.textPrimary, fontSize = 10.sp, fontWeight = FontWeight.Bold),
                maxLines = 1
            )
            Spacer(modifier = GlanceModifier.defaultWeight())
            if (snapshot.erroredCount > 0) {
                Text(
                    text = "⚠ ${snapshot.erroredCount}",
                    style = TextStyle(color = palette.alertRed, fontSize = 10.sp, fontWeight = FontWeight.Bold),
                    maxLines = 1
                )
            } else {
                Text(
                    text = "共 ${snapshot.totalTorrentCount}",
                    style = TextStyle(color = palette.textSecondary, fontSize = 10.sp),
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun OverviewMediumLayout(
    context: Context,
    snapshot: WidgetDashboardSnapshot,
    palette: WidgetPalette
) {
    Row(
        modifier = GlanceModifier
            .fillMaxSize()
            .background(palette.backdrop)
            .cornerRadius(20.dp)
            .clickable(widgetDeepLinkAction(context, TorrDeckWidgetConstants.OVERVIEW_URL))
            .padding(12.dp)
    ) {
        // Left column: aggregate speeds
        Column(
            modifier = GlanceModifier
                .defaultWeight()
                .fillMaxHeight()
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                WidgetAppBrandBadge(size = 18.dp)
                Spacer(modifier = GlanceModifier.width(6.dp))
                Text(
                    text = "全服速率",
                    style = TextStyle(color = palette.textPrimary, fontSize = 12.sp, fontWeight = FontWeight.Bold),
                    maxLines = 1
                )
            }
            Spacer(modifier = GlanceModifier.height(2.dp))
            Text(
                text = "${snapshot.onlineServerCount}/${snapshot.totalServerCount} 台在线 · ${WidgetFormatters.timeShort(snapshot.updatedAt)}",
                style = TextStyle(color = palette.textSecondary, fontSize = 10.sp),
                maxLines = 1
            )

            Spacer(modifier = GlanceModifier.defaultWeight())

            WidgetSpeedLine(isDownload = false, bytesPerSec = snapshot.totalUploadSpeed, palette = palette, fontSizeSp = 14)
            Spacer(modifier = GlanceModifier.height(3.dp))
            WidgetSpeedLine(isDownload = true, bytesPerSec = snapshot.totalDownloadSpeed, palette = palette, fontSizeSp = 14)

            Spacer(modifier = GlanceModifier.defaultWeight())

            Text(
                text = "活跃 ${snapshot.activeTorrentCount} · ↑${snapshot.seedingCount} ↓${snapshot.downloadingCount}",
                style = TextStyle(color = palette.textSecondary, fontSize = 10.sp),
                maxLines = 1
            )
        }

        Spacer(modifier = GlanceModifier.width(10.dp))

        // Right column: up to 3 servers
        Column(
            modifier = GlanceModifier
                .defaultWeight()
                .fillMaxHeight()
        ) {
            Row(
                modifier = GlanceModifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "服务器状态",
                    style = TextStyle(color = palette.textSecondary, fontSize = 11.sp, fontWeight = FontWeight.Medium),
                    maxLines = 1
                )
                Spacer(modifier = GlanceModifier.defaultWeight())
                WidgetRefreshIconButton(palette)
            }

            Spacer(modifier = GlanceModifier.height(5.dp))

            val visibleServers = snapshot.servers.take(3)
            for (srv in visibleServers) {
                OverviewServerCompactRow(context = context, server = srv, palette = palette)
                Spacer(modifier = GlanceModifier.height(4.dp))
            }

            if (snapshot.servers.size > 3) {
                Text(
                    text = "还有 ${snapshot.servers.size - 3} 台服务器",
                    style = TextStyle(color = palette.textSecondary, fontSize = 9.sp),
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun OverviewServerCompactRow(
    context: Context,
    server: WidgetServerSnapshot,
    palette: WidgetPalette
) {
    Row(
        modifier = GlanceModifier
            .fillMaxWidth()
            .background(palette.surface)
            .cornerRadius(10.dp)
            .clickable(widgetDeepLinkAction(context, TorrDeckWidgetConstants.serverURL(server.id)))
            .padding(horizontal = 7.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        WidgetClientIcon(kind = server.clientKind, size = 15.dp)
        Spacer(modifier = GlanceModifier.width(5.dp))
        Text(
            text = server.name,
            style = TextStyle(color = palette.textPrimary, fontSize = 11.sp, fontWeight = FontWeight.Medium),
            maxLines = 1,
            modifier = GlanceModifier.defaultWeight()
        )
        if (server.useAltSpeedLimits) {
            Spacer(modifier = GlanceModifier.width(3.dp))
            Image(
                provider = ImageProvider(R.drawable.ic_tortoise),
                contentDescription = "备用限速",
                colorFilter = ColorFilter.tint(palette.warningOrange),
                modifier = GlanceModifier.size(11.dp)
            )
        }
        Spacer(modifier = GlanceModifier.width(4.dp))
        if (server.isConnected) {
            Text(
                text = "↑${WidgetFormatters.compactBytes(server.upSpeed)} ↓${WidgetFormatters.compactBytes(server.dlSpeed)}",
                style = TextStyle(color = palette.textPrimary, fontSize = 9.sp, fontWeight = FontWeight.Bold),
                maxLines = 1
            )
        } else {
            WidgetConnectionBadge(isConnected = server.isConnected, isConnecting = server.isConnecting, palette = palette)
        }
    }
}

@Composable
private fun OverviewLargeLayout(
    context: Context,
    snapshot: WidgetDashboardSnapshot,
    palette: WidgetPalette
) {
    Column(
        modifier = GlanceModifier
            .fillMaxSize()
            .background(palette.backdrop)
            .cornerRadius(22.dp)
            .clickable(widgetDeepLinkAction(context, TorrDeckWidgetConstants.OVERVIEW_URL))
            .padding(14.dp)
    ) {
        // Header
        Row(
            modifier = GlanceModifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            WidgetAppBrandBadge(size = 22.dp)
            Spacer(modifier = GlanceModifier.width(8.dp))
            Column(modifier = GlanceModifier.defaultWeight()) {
                Text(
                    text = "TorrDeck 全服总览",
                    style = TextStyle(color = palette.textPrimary, fontSize = 14.sp, fontWeight = FontWeight.Bold),
                    maxLines = 1
                )
                Text(
                    text = "${snapshot.onlineServerCount}/${snapshot.totalServerCount} 台在线 · 活跃 ${snapshot.activeTorrentCount}/${snapshot.totalTorrentCount} · ${WidgetFormatters.timeShort(snapshot.updatedAt)}",
                    style = TextStyle(color = palette.textSecondary, fontSize = 10.sp),
                    maxLines = 1
                )
            }
            WidgetRefreshIconButton(palette)
        }

        Spacer(modifier = GlanceModifier.height(10.dp))

        // Dual speed cards
        Row(modifier = GlanceModifier.fillMaxWidth()) {
            Column(
                modifier = GlanceModifier
                    .defaultWeight()
                    .background(palette.surface)
                    .cornerRadius(14.dp)
                    .padding(horizontal = 10.dp, vertical = 8.dp)
            ) {
                Text(
                    text = "↑ 总上传速度",
                    style = TextStyle(color = palette.textSecondary, fontSize = 10.sp),
                    maxLines = 1
                )
                Spacer(modifier = GlanceModifier.height(2.dp))
                Text(
                    text = WidgetFormatters.speed(snapshot.totalUploadSpeed),
                    style = TextStyle(color = palette.uploadGreen, fontSize = 15.sp, fontWeight = FontWeight.Bold),
                    maxLines = 1
                )
                Spacer(modifier = GlanceModifier.height(2.dp))
                Text(
                    text = "做种 ${snapshot.seedingCount} · 本次 ${WidgetFormatters.compactBytes(snapshot.totalSessionUploaded)}",
                    style = TextStyle(color = palette.textSecondary, fontSize = 9.sp),
                    maxLines = 1
                )
            }

            Spacer(modifier = GlanceModifier.width(8.dp))

            Column(
                modifier = GlanceModifier
                    .defaultWeight()
                    .background(palette.surface)
                    .cornerRadius(14.dp)
                    .padding(horizontal = 10.dp, vertical = 8.dp)
            ) {
                Text(
                    text = "↓ 总下载速度",
                    style = TextStyle(color = palette.textSecondary, fontSize = 10.sp),
                    maxLines = 1
                )
                Spacer(modifier = GlanceModifier.height(2.dp))
                Text(
                    text = WidgetFormatters.speed(snapshot.totalDownloadSpeed),
                    style = TextStyle(color = palette.downloadBlue, fontSize = 15.sp, fontWeight = FontWeight.Bold),
                    maxLines = 1
                )
                Spacer(modifier = GlanceModifier.height(2.dp))
                Text(
                    text = "下载 ${snapshot.downloadingCount} · 剩余 ${WidgetFormatters.compactBytes(snapshot.totalFreeSpaceOnDisk)}",
                    style = TextStyle(color = palette.textSecondary, fontSize = 9.sp),
                    maxLines = 1
                )
            }
        }

        Spacer(modifier = GlanceModifier.height(10.dp))

        Text(
            text = "各服务器实时状态",
            style = TextStyle(color = palette.textSecondary, fontSize = 11.sp, fontWeight = FontWeight.Medium),
            maxLines = 1
        )
        Spacer(modifier = GlanceModifier.height(5.dp))

        val maxServerRows = if (snapshot.topActiveTorrents.isEmpty()) 4 else minOf(3, maxOf(1, snapshot.servers.size))
        for (srv in snapshot.servers.take(maxServerRows)) {
            OverviewServerExpandedRow(context = context, server = srv, palette = palette)
            Spacer(modifier = GlanceModifier.height(5.dp))
        }

        if (snapshot.topActiveTorrents.isNotEmpty() && snapshot.servers.size <= 2) {
            Spacer(modifier = GlanceModifier.height(4.dp))
            Text(
                text = "活跃传输",
                style = TextStyle(color = palette.textSecondary, fontSize = 11.sp, fontWeight = FontWeight.Medium),
                maxLines = 1
            )
            Spacer(modifier = GlanceModifier.height(4.dp))
            for (item in snapshot.topActiveTorrents.take(2)) {
                OverviewActiveTorrentRow(item = item, palette = palette)
                Spacer(modifier = GlanceModifier.height(4.dp))
            }
        }
    }
}

@Composable
private fun OverviewServerExpandedRow(
    context: Context,
    server: WidgetServerSnapshot,
    palette: WidgetPalette
) {
    Row(
        modifier = GlanceModifier
            .fillMaxWidth()
            .background(palette.surface)
            .cornerRadius(12.dp)
            .clickable(widgetDeepLinkAction(context, TorrDeckWidgetConstants.serverURL(server.id)))
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        WidgetClientIcon(kind = server.clientKind, size = 20.dp)
        Spacer(modifier = GlanceModifier.width(8.dp))
        Column(modifier = GlanceModifier.defaultWeight()) {
            Text(
                text = if (server.useAltSpeedLimits) "${server.name} · 限速" else server.name,
                style = TextStyle(color = palette.textPrimary, fontSize = 12.sp, fontWeight = FontWeight.Bold),
                maxLines = 1
            )
            Text(
                text = "活跃 ${server.activeTorrentCount}/${server.totalTorrentCount} · 余 ${WidgetFormatters.compactBytes(server.freeSpaceOnDisk)}",
                style = TextStyle(color = palette.textSecondary, fontSize = 9.sp),
                maxLines = 1
            )
        }
        Spacer(modifier = GlanceModifier.width(4.dp))
        if (server.isConnected) {
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    text = "↑ ${WidgetFormatters.speed(server.upSpeed)}",
                    style = TextStyle(color = palette.uploadGreen, fontSize = 10.sp, fontWeight = FontWeight.Bold),
                    maxLines = 1
                )
                Text(
                    text = "↓ ${WidgetFormatters.speed(server.dlSpeed)}",
                    style = TextStyle(color = palette.downloadBlue, fontSize = 10.sp, fontWeight = FontWeight.Bold),
                    maxLines = 1
                )
            }
        } else {
            WidgetConnectionBadge(isConnected = server.isConnected, isConnecting = server.isConnecting, palette = palette)
        }
    }
}

@Composable
private fun OverviewActiveTorrentRow(
    item: WidgetActiveTorrentSnapshot,
    palette: WidgetPalette
) {
    val speedLabel = when {
        item.upSpeed > 0 && item.dlSpeed > 0 ->
            "↑${WidgetFormatters.compactBytes(item.upSpeed)} ↓${WidgetFormatters.compactBytes(item.dlSpeed)}"
        item.upSpeed > 0 -> "↑${WidgetFormatters.compactSpeed(item.upSpeed)}"
        else -> "↓${WidgetFormatters.compactSpeed(item.dlSpeed)}"
    }
    val speedColor = if (item.upSpeed >= item.dlSpeed && item.upSpeed > 0) {
        palette.uploadGreen
    } else {
        palette.downloadBlue
    }
    Column(
        modifier = GlanceModifier
            .fillMaxWidth()
            .background(palette.surface)
            .cornerRadius(10.dp)
            .padding(horizontal = 9.dp, vertical = 5.dp)
    ) {
        Row(
            modifier = GlanceModifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = item.name,
                style = TextStyle(color = palette.textPrimary, fontSize = 10.sp, fontWeight = FontWeight.Medium),
                maxLines = 1,
                modifier = GlanceModifier.defaultWeight()
            )
            Spacer(modifier = GlanceModifier.width(4.dp))
            Text(
                text = speedLabel,
                style = TextStyle(color = speedColor, fontSize = 10.sp, fontWeight = FontWeight.Bold),
                maxLines = 1
            )
        }
        Spacer(modifier = GlanceModifier.height(3.dp))
        LinearProgressIndicator(
            progress = item.progress.toFloat().coerceIn(0f, 1f),
            color = palette.downloadBlue,
            backgroundColor = palette.subtleSurface,
            modifier = GlanceModifier
                .fillMaxWidth()
                .height(4.dp)
        )
    }
}

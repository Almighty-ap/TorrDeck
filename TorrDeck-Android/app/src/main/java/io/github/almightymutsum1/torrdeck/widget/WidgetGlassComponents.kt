package io.github.almightymutsum1.torrdeck.widget

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.action.Action
import androidx.glance.action.clickable
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.background
import androidx.glance.color.ColorProvider
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextAlign
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider as UnitColorProvider
import io.github.almightymutsum1.torrdeck.MainActivity
import io.github.almightymutsum1.torrdeck.R
import io.github.almightymutsum1.torrdeck.core.model.HexColorUtils
import io.github.almightymutsum1.torrdeck.core.model.TorrDeckWidgetConstants
import io.github.almightymutsum1.torrdeck.core.model.WidgetClientKind
import io.github.almightymutsum1.torrdeck.core.model.WidgetFormatters

internal data class WidgetPalette(
    val accent: UnitColorProvider,
    val backdrop: UnitColorProvider,
    val surface: UnitColorProvider,
    val subtleSurface: UnitColorProvider,
    val textPrimary: UnitColorProvider,
    val textSecondary: UnitColorProvider,
    val uploadGreen: UnitColorProvider,
    val downloadBlue: UnitColorProvider,
    val alertRed: UnitColorProvider,
    val warningOrange: UnitColorProvider
)

internal fun buildWidgetPalette(accentHex: String): WidgetPalette {
    val parsedAccent = HexColorUtils.parseRgbInt(accentHex)?.let { Color(it) } ?: Color(0xFF0A84FF)
    val dayBackdrop = blendColors(Color(0xFFF5F7FB), parsedAccent, 0.14f)
    val nightBackdrop = blendColors(Color(0xFF13151A), parsedAccent, 0.18f)

    return WidgetPalette(
        accent = ColorProvider(day = parsedAccent, night = parsedAccent),
        backdrop = ColorProvider(day = dayBackdrop, night = nightBackdrop),
        surface = ColorProvider(
            day = Color.White.copy(alpha = 0.78f),
            night = Color(0xFF23262E).copy(alpha = 0.82f)
        ),
        subtleSurface = ColorProvider(
            day = Color.Black.copy(alpha = 0.055f),
            night = Color.White.copy(alpha = 0.09f)
        ),
        textPrimary = ColorProvider(day = Color(0xFF111114), night = Color(0xFFF5F5F7)),
        textSecondary = ColorProvider(day = Color(0xFF6C6C70), night = Color(0xFFA0A0A8)),
        uploadGreen = ColorProvider(day = Color(0xFF249A41), night = Color(0xFF30D158)),
        downloadBlue = ColorProvider(day = Color(0xFF007AFF), night = Color(0xFF3A9BFF)),
        alertRed = ColorProvider(day = Color(0xFFFF3B30), night = Color(0xFFFF453A)),
        warningOrange = ColorProvider(day = Color(0xFFFF9500), night = Color(0xFFFF9F0A))
    )
}

private fun blendColors(base: Color, tint: Color, alpha: Float): Color {
    val inv = 1f - alpha
    return Color(
        red = base.red * inv + tint.red * alpha,
        green = base.green * inv + tint.green * alpha,
        blue = base.blue * inv + tint.blue * alpha,
        alpha = 1f
    )
}

internal fun widgetDeepLinkAction(context: Context, url: String): Action {
    val intent = Intent(context, MainActivity::class.java).apply {
        action = Intent.ACTION_VIEW
        data = Uri.parse(url)
        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
    }
    return actionStartActivity(intent)
}

@Composable
internal fun WidgetAppBrandBadge(size: Dp = 18.dp) {
    Image(
        provider = ImageProvider(R.drawable.app_logo),
        contentDescription = "TorrDeck",
        modifier = GlanceModifier
            .size(size)
            .cornerRadius(4.dp)
    )
}

@Composable
internal fun WidgetClientIcon(kind: WidgetClientKind, size: Dp = 18.dp) {
    val resId = when (kind) {
        WidgetClientKind.QBITTORRENT -> R.drawable.qbittorrent
        WidgetClientKind.TRANSMISSION -> R.drawable.transmission
    }
    Image(
        provider = ImageProvider(resId),
        contentDescription = kind.displayName,
        modifier = GlanceModifier
            .size(size)
            .cornerRadius(4.dp)
    )
}

@Composable
internal fun WidgetRefreshIconButton(palette: WidgetPalette) {
    Box(
        modifier = GlanceModifier
            .size(24.dp)
            .cornerRadius(12.dp)
            .background(palette.subtleSurface)
            .clickable(actionRunCallback<WidgetRefreshActionCallback>()),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = "↻",
            style = TextStyle(
                color = palette.accent,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold
            )
        )
    }
}

@Composable
internal fun WidgetSwitchServerButton(palette: WidgetPalette) {
    Box(
        modifier = GlanceModifier
            .size(24.dp)
            .cornerRadius(12.dp)
            .background(palette.subtleSurface)
            .clickable(actionRunCallback<WidgetCycleServerActionCallback>()),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = "⇄",
            style = TextStyle(
                color = palette.accent,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold
            )
        )
    }
}

@Composable
internal fun WidgetSpeedLine(
    isDownload: Boolean,
    bytesPerSec: Long,
    palette: WidgetPalette,
    fontSizeSp: Int = 14
) {
    val color = if (isDownload) palette.downloadBlue else palette.uploadGreen
    val arrow = if (isDownload) "↓" else "↑"
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = "$arrow ${WidgetFormatters.speed(bytesPerSec)}",
            style = TextStyle(
                color = color,
                fontSize = fontSizeSp.sp,
                fontWeight = FontWeight.Bold
            ),
            maxLines = 1
        )
    }
}

@Composable
internal fun WidgetConnectionBadge(
    isConnected: Boolean,
    isConnecting: Boolean,
    palette: WidgetPalette,
    compact: Boolean = false
) {
    val color = when {
        isConnected -> palette.uploadGreen
        isConnecting -> palette.warningOrange
        else -> palette.alertRed
    }
    val label = when {
        isConnected -> "在线"
        isConnecting -> "连接中"
        else -> "离线"
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = if (compact) "●" else "● $label",
            style = TextStyle(
                color = color,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold
            ),
            maxLines = 1
        )
    }
}

@Composable
internal fun WidgetEmptyStateBox(
    context: Context,
    palette: WidgetPalette,
    compact: Boolean = false
) {
    Column(
        modifier = GlanceModifier
            .fillMaxSize()
            .background(palette.backdrop)
            .cornerRadius(20.dp)
            .clickable(widgetDeepLinkAction(context, TorrDeckWidgetConstants.OVERVIEW_URL))
            .padding(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalAlignment = Alignment.CenterVertically
    ) {
        WidgetAppBrandBadge(size = if (compact) 24.dp else 30.dp)
        Spacer(modifier = GlanceModifier.height(6.dp))
        Text(
            text = "暂未配置服务器",
            style = TextStyle(
                color = palette.textPrimary,
                fontSize = if (compact) 12.sp else 14.sp,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center
            ),
            maxLines = 1
        )
        if (!compact) {
            Spacer(modifier = GlanceModifier.height(4.dp))
            Text(
                text = "轻触打开 TorrDeck 添加下载服务器",
                style = TextStyle(
                    color = palette.textSecondary,
                    fontSize = 11.sp,
                    textAlign = TextAlign.Center
                ),
                maxLines = 2
            )
        }
    }
}

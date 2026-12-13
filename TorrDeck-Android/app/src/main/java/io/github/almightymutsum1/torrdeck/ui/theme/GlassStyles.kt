package io.github.almightymutsum1.torrdeck.ui.theme

import android.graphics.Bitmap
import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.almightymutsum1.torrdeck.core.engine.TrackerIssueCategory
import io.github.almightymutsum1.torrdeck.core.model.BackgroundImageLayout
import io.github.almightymutsum1.torrdeck.core.model.BackgroundMode
import io.github.almightymutsum1.torrdeck.core.model.GlobalSettings
import io.github.almightymutsum1.torrdeck.core.model.LayoutSize
import io.github.almightymutsum1.torrdeck.core.model.TorrentUnifiedState
import io.github.almightymutsum1.torrdeck.core.security.PersistenceService
import kotlin.math.roundToInt

val GlassSurfaceModeKey = SemanticsPropertyKey<GlassSurfaceMode>("GlassSurfaceMode")
var SemanticsPropertyReceiver.glassSurfaceMode by GlassSurfaceModeKey

fun resolveGlassSurfaceMode(capabilities: GlassRenderCapabilities): GlassSurfaceMode = when {
    capabilities.reduceTransparency -> GlassSurfaceMode.REDUCED_TRANSPARENCY
    capabilities.supportsRealTimeBlur -> GlassSurfaceMode.REALTIME_BLUR_API31
    else -> GlassSurfaceMode.FROSTED_FALLBACK_PRE_API31
}

/**
 * Tier 0: Ambient backdrop with system grouped background, diagonal accent wash,
 * and optional deterministic cropped custom wallpaper.
 */
@Composable
fun AppBackgroundLayer(
    settings: GlobalSettings,
    modifier: Modifier = Modifier,
    forDrawer: Boolean = false,
    customBitmap: Bitmap? = null,
    wallpaperRefreshKey: Int = 0
) {
    val tokens = LocalTorrDeckTheme.current
    val context = LocalContext.current
    val accent = remember(settings.themeAccentHex) { parseAccentColor(settings.themeAccentHex) }

    val resolvedBitmap = remember(
        settings.backgroundMode,
        settings.hasCustomBackgroundImage,
        settings.hasCustomDrawerBackgroundImage,
        forDrawer,
        customBitmap,
        wallpaperRefreshKey
    ) {
        if (settings.backgroundMode != BackgroundMode.CUSTOM_IMAGE) {
            null
        } else {
            customBitmap ?: PersistenceService.loadCustomBitmap(context.filesDir, forDrawer)
        }
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(tokens.groupedBackground)
    ) {
        val density = LocalDensity.current
        val containerWidthPx = with(density) { maxWidth.toPx().toDouble() }
        val containerHeightPx = with(density) { maxHeight.toPx().toDouble() }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.linearGradient(
                        colors = listOf(
                            accent.copy(alpha = 0.18f),
                            Color.Transparent,
                            accent.copy(alpha = 0.08f)
                        )
                    )
                )
        )

        if (settings.backgroundMode == BackgroundMode.CUSTOM_IMAGE && resolvedBitmap != null) {
            val crop = if (forDrawer) settings.drawerBackgroundCrop else settings.backgroundCrop
            val imgLayout = remember(
                containerWidthPx,
                containerHeightPx,
                resolvedBitmap.width,
                resolvedBitmap.height,
                crop
            ) {
                BackgroundImageLayout(
                    containerSize = LayoutSize(containerWidthPx, containerHeightPx),
                    imageSize = LayoutSize(
                        resolvedBitmap.width.toDouble(),
                        resolvedBitmap.height.toDouble()
                    ),
                    crop = crop
                )
            }
            val scaledWidthDp = with(density) { imgLayout.scaledSize.width.toFloat().toDp() }
            val scaledHeightDp = with(density) { imgLayout.scaledSize.height.toFloat().toDp() }
            val imageAlpha = (if (forDrawer) settings.drawerBackgroundAlpha else settings.backgroundAlpha)
                .toFloat()
                .coerceIn(0f, 1f)

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(RoundedCornerShape(0.dp))
                    .alpha(imageAlpha),
                contentAlignment = Alignment.Center
            ) {
                Image(
                    bitmap = resolvedBitmap.asImageBitmap(),
                    contentDescription = null,
                    contentScale = ContentScale.FillBounds,
                    modifier = Modifier
                        .size(width = scaledWidthDp, height = scaledHeightDp)
                        .offset {
                            IntOffset(
                                x = imgLayout.appliedOffset.width.roundToInt(),
                                y = imgLayout.appliedOffset.height.roundToInt()
                            )
                        }
                )
            }
        }
    }
}

/**
 * Tier 1: Frosted content card avoiding glass-on-glass stacking for scrollable rows and info cards.
 */
@Composable
fun GlassContentCard(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 20.dp,
    tint: Color? = null,
    isSelected: Boolean = false,
    isModalSheet: Boolean = false,
    contentPadding: PaddingValues = PaddingValues(14.dp),
    content: @Composable ColumnScope.() -> Unit
) {
    val tokens = LocalTorrDeckTheme.current
    val capabilities = LocalGlassCapabilities.current
    val isHardwareAccelerated = LocalView.current.isHardwareAccelerated
    val shape = RoundedCornerShape(cornerRadius)
    val surfaceMode = resolveGlassSurfaceMode(capabilities)
    val hasLiveBlur = surfaceMode == GlassSurfaceMode.REALTIME_BLUR_API31 &&
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
        isHardwareAccelerated

    val fillColor = when {
        capabilities.reduceTransparency -> tokens.secondaryGroupedBackground
        isModalSheet -> if (tokens.isDark) {
            Color(0xFF1C1C1E).copy(alpha = 0.97f)
        } else {
            Color.White.copy(alpha = 0.98f)
        }
        !hasLiveBlur -> if (tokens.isDark) {
            Color(0xFF1C1C1E).copy(alpha = 0.92f)
        } else {
            Color.White.copy(alpha = 0.92f)
        }
        tokens.isDark -> Color(0xFF1C1C1E).copy(alpha = 0.74f)
        else -> Color.White.copy(alpha = 0.78f)
    }

    val borderColor = when {
        isSelected -> tokens.accent.copy(alpha = 0.75f)
        tokens.isDark -> Color.White.copy(alpha = 0.14f)
        else -> Color.White.copy(alpha = 0.88f)
    }
    val borderWidth = if (isSelected) 1.25.dp else 0.75.dp

    val shadowModifier = if (!tokens.isDark) {
        val shadowAlpha = if (capabilities.reduceTransparency) 0.05f else 0.07f
        Modifier.shadow(
            elevation = 6.dp,
            shape = shape,
            clip = false,
            ambientColor = Color.Black.copy(alpha = shadowAlpha),
            spotColor = Color.Black.copy(alpha = shadowAlpha)
        )
    } else {
        Modifier
    }

    Column(
        modifier = modifier
            .then(shadowModifier)
            .clip(shape)
            .background(fillColor, shape)
            .then(if (tint != null) Modifier.background(tint, shape) else Modifier)
            .border(width = borderWidth, color = borderColor, shape = shape)
            .padding(contentPadding)
            .semantics { glassSurfaceMode = surfaceMode },
        content = content
    )
}

/**
 * Tier 2: Floating interactive Liquid Glass platter with API 31+ RenderEffect backdrop blur,
 * API 29-30 frosted fallback, and accessibility reduced-transparency fallback.
 */
@Composable
fun LiquidGlassSurface(
    shape: Shape,
    modifier: Modifier = Modifier,
    tint: Color? = null,
    isSelected: Boolean = false,
    isFloatingOverlay: Boolean = false,
    blurRadiusPx: Float = 26f,
    content: @Composable BoxScope.() -> Unit
) {
    val tokens = LocalTorrDeckTheme.current
    val capabilities = LocalGlassCapabilities.current
    val isHardwareAccelerated = LocalView.current.isHardwareAccelerated
    val mode = resolveGlassSurfaceMode(capabilities)
    val hasLiveBlur = mode == GlassSurfaceMode.REALTIME_BLUR_API31 &&
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
        isHardwareAccelerated

    val baseFill = when {
        mode == GlassSurfaceMode.REDUCED_TRANSPARENCY -> {
            if (isSelected) {
                tokens.accent
            } else if (tokens.isDark) {
                Color(0xFF2C2C2E)
            } else {
                Color(0xFFF5F5F7)
            }
        }
        isFloatingOverlay -> {
            if (isSelected) {
                tokens.accent.copy(alpha = 0.96f)
            } else if (tokens.isDark) {
                Color(0xFF1E1E24).copy(alpha = 0.98f)
            } else {
                Color(0xFFFAFBFD).copy(alpha = 0.98f)
            }
        }
        hasLiveBlur -> {
            if (isSelected) {
                tokens.accent.copy(alpha = 0.88f)
            } else if (tokens.isDark) {
                Color(0xFF242428).copy(alpha = 0.62f)
            } else {
                Color.White.copy(alpha = 0.68f)
            }
        }
        else -> {
            if (isSelected) {
                tokens.accent.copy(alpha = 0.94f)
            } else if (tokens.isDark) {
                Color(0xFF242428).copy(alpha = 0.93f)
            } else {
                Color.White.copy(alpha = 0.93f)
            }
        }
    }

    val borderColor = when {
        mode == GlassSurfaceMode.REDUCED_TRANSPARENCY -> {
            if (isSelected) tokens.accent else tokens.textPrimary.copy(alpha = 0.14f)
        }
        isSelected -> tokens.accent.copy(alpha = 0.65f)
        tokens.isDark -> Color.White.copy(alpha = if (isFloatingOverlay) 0.18f else 0.18f)
        isFloatingOverlay -> Color.White.copy(alpha = 0.95f)
        else -> Color.White.copy(alpha = 0.92f)
    }

    val shadowModifier = when {
        mode == GlassSurfaceMode.REDUCED_TRANSPARENCY -> Modifier
        !tokens.isDark -> Modifier.shadow(
            elevation = if (isFloatingOverlay) 10.dp else 8.dp,
            shape = shape,
            clip = false,
            ambientColor = Color.Black.copy(alpha = if (isFloatingOverlay) 0.10f else 0.08f),
            spotColor = Color.Black.copy(alpha = if (isFloatingOverlay) 0.10f else 0.08f)
        )
        isFloatingOverlay -> Modifier.shadow(
            elevation = 10.dp,
            shape = shape,
            clip = false,
            ambientColor = Color.Black.copy(alpha = 0.35f),
            spotColor = Color.Black.copy(alpha = 0.35f)
        )
        else -> Modifier
    }

    Box(
        modifier = modifier
            .then(shadowModifier)
            .clip(shape)
            .semantics { glassSurfaceMode = mode }
    ) {
        // Separated backdrop layer. Avoid applying self-box RenderEffect blur on floating overlays
        // because RenderEffect on a bounded fill feathers capsule alpha inward without blurring
        // underlying sibling views, causing sharp text bleed-through.
        Box(
            modifier = Modifier
                .matchParentSize()
                .then(
                    if (hasLiveBlur && !isFloatingOverlay) {
                        Modifier.graphicsLayer {
                            renderEffect = RenderEffect
                                .createBlurEffect(blurRadiusPx, blurRadiusPx, Shader.TileMode.CLAMP)
                                .asComposeRenderEffect()
                        }
                    } else {
                        Modifier
                    }
                )
                .background(baseFill, shape)
                .then(
                    if (tint != null && !isSelected) {
                        val tintAlpha = if (mode == GlassSurfaceMode.REDUCED_TRANSPARENCY) 0.22f else 0.18f
                        Modifier.background(tint.copy(alpha = tintAlpha), shape)
                    } else {
                        Modifier
                    }
                )
                .then(
                    if (mode != GlassSurfaceMode.REDUCED_TRANSPARENCY) {
                        Modifier.background(
                            Brush.verticalGradient(
                                colors = listOf(
                                    Color.White.copy(alpha = if (tokens.isDark) 0.10f else 0.34f),
                                    Color.Transparent
                                )
                            ),
                            shape
                        )
                    } else {
                        Modifier
                    }
                )
        )

        Box(
            modifier = Modifier
                .matchParentSize()
                .border(width = 0.75.dp, color = borderColor, shape = shape)
        )

        content()
    }
}

@Composable
fun LiquidGlassCard(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 20.dp,
    tint: Color? = null,
    isFloatingOverlay: Boolean = false,
    contentPadding: PaddingValues = PaddingValues(14.dp),
    content: @Composable ColumnScope.() -> Unit
) {
    LiquidGlassSurface(
        shape = RoundedCornerShape(cornerRadius),
        tint = tint,
        isFloatingOverlay = isFloatingOverlay,
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(contentPadding),
            content = content
        )
    }
}

@Composable
fun HubSectionHeader(
    title: String,
    modifier: Modifier = Modifier
) {
    val tokens = LocalTorrDeckTheme.current
    Text(
        text = title,
        style = MaterialTheme.typography.labelLarge.copy(
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold
        ),
        color = tokens.textSecondary,
        modifier = modifier.padding(start = 6.dp, bottom = 6.dp)
    )
}

@Composable
fun HubRowLabel(
    icon: ImageVector,
    iconTint: Color,
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    trailingText: String? = null,
    statusPillText: String? = null,
    statusPillTint: Color = LocalTorrDeckTheme.current.accent
) {
    val tokens = LocalTorrDeckTheme.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(iconTint.copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(19.dp)
            )
        }

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold
                ),
                color = tokens.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp),
                color = tokens.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        if (!statusPillText.isNullOrEmpty()) {
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(statusPillTint.copy(alpha = 0.16f))
                    .padding(horizontal = 8.dp, vertical = 3.dp)
            ) {
                Text(
                    text = statusPillText,
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold
                    ),
                    color = statusPillTint,
                    maxLines = 1
                )
            }
        } else if (!trailingText.isNullOrEmpty()) {
            Text(
                text = trailingText,
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 12.sp),
                color = tokens.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Icon(
            imageVector = TorrDeckIcons.KeyboardArrowRight,
            contentDescription = null,
            tint = tokens.textSecondary.copy(alpha = 0.65f),
            modifier = Modifier.size(18.dp)
        )
    }
}

@Composable
fun GlassChip(
    title: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    assetResId: Int? = null,
    isSelected: Boolean = false,
    accent: Color = LocalTorrDeckTheme.current.accent
) {
    val tokens = LocalTorrDeckTheme.current
    val shape = CircleShape
    val contentColor = if (isSelected) Color.White else tokens.textPrimary

    LiquidGlassSurface(
        shape = shape,
        tint = if (isSelected) accent else null,
        isSelected = isSelected,
        modifier = modifier.clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (assetResId != null) {
                Image(
                    painter = painterResource(id = assetResId),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(18.dp)
                        .clip(RoundedCornerShape(5.dp))
                )
            } else if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = contentColor,
                    modifier = Modifier.size(15.dp)
                )
            }
            Text(
                text = title,
                color = contentColor,
                style = MaterialTheme.typography.labelMedium.copy(
                    fontSize = 12.sp,
                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
fun GlassIconButton(
    onClick: () -> Unit,
    contentDescription: String,
    modifier: Modifier = Modifier,
    size: Dp = 40.dp,
    tint: Color? = null,
    iconTint: Color = LocalTorrDeckTheme.current.accent,
    icon: @Composable () -> Unit
) {
    LiquidGlassSurface(
        shape = CircleShape,
        tint = tint,
        modifier = modifier
            .size(size)
            .clickable(onClickLabel = contentDescription, onClick = onClick)
    ) {
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.Center
        ) {
            icon()
        }
    }
}

@Composable
fun GlassPillGroup(
    modifier: Modifier = Modifier,
    content: @Composable RowScope.() -> Unit
) {
    LiquidGlassSurface(
        shape = CircleShape,
        modifier = modifier
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            content = content
        )
    }
}

fun TorrentUnifiedState.tintColor(tokens: TorrDeckThemeTokens): Color = when (this) {
    TorrentUnifiedState.DOWNLOADING,
    TorrentUnifiedState.FORCED_DL,
    TorrentUnifiedState.META_DL -> tokens.downloadBlue
    TorrentUnifiedState.UPLOADING,
    TorrentUnifiedState.FORCED_UP -> tokens.uploadGreen
    TorrentUnifiedState.STALLED_DL,
    TorrentUnifiedState.QUEUED_DL,
    TorrentUnifiedState.ALLOCATING -> tokens.teal
    TorrentUnifiedState.STALLED_UP,
    TorrentUnifiedState.QUEUED_UP -> tokens.mint
    TorrentUnifiedState.PAUSED_DL,
    TorrentUnifiedState.PAUSED_UP -> tokens.textSecondary
    TorrentUnifiedState.CHECKING_DL,
    TorrentUnifiedState.CHECKING_UP,
    TorrentUnifiedState.CHECKING_RESUME_DATA,
    TorrentUnifiedState.MOVING -> tokens.orange
    TorrentUnifiedState.MISSING_FILES,
    TorrentUnifiedState.ERROR -> tokens.red
    TorrentUnifiedState.UNKNOWN -> Color.Gray
}

val TorrentUnifiedState.icon: ImageVector
    get() = when (this) {
        TorrentUnifiedState.DOWNLOADING,
        TorrentUnifiedState.FORCED_DL,
        TorrentUnifiedState.META_DL -> TorrDeckIcons.ArrowCircleDown
        TorrentUnifiedState.UPLOADING,
        TorrentUnifiedState.FORCED_UP -> TorrDeckIcons.ArrowCircleUp
        TorrentUnifiedState.STALLED_DL,
        TorrentUnifiedState.QUEUED_DL,
        TorrentUnifiedState.ALLOCATING -> TorrDeckIcons.Schedule
        TorrentUnifiedState.STALLED_UP,
        TorrentUnifiedState.QUEUED_UP -> TorrDeckIcons.Eco
        TorrentUnifiedState.PAUSED_DL,
        TorrentUnifiedState.PAUSED_UP -> TorrDeckIcons.PauseCircle
        TorrentUnifiedState.CHECKING_DL,
        TorrentUnifiedState.CHECKING_UP,
        TorrentUnifiedState.CHECKING_RESUME_DATA,
        TorrentUnifiedState.MOVING -> TorrDeckIcons.Sync
        TorrentUnifiedState.MISSING_FILES,
        TorrentUnifiedState.ERROR -> TorrDeckIcons.Warning
        TorrentUnifiedState.UNKNOWN -> TorrDeckIcons.HelpOutline
    }

fun TrackerIssueCategory.tintColor(tokens: TorrDeckThemeTokens): Color = when (this) {
    TrackerIssueCategory.UNREGISTERED -> tokens.red
    TrackerIssueCategory.PASSKEY_AUTH -> tokens.purple
    TrackerIssueCategory.TIMEOUT -> tokens.orange
    TrackerIssueCategory.CONNECTION_REFUSED -> tokens.pink
    TrackerIssueCategory.CLIENT_OR_LIMIT -> tokens.yellow
    TrackerIssueCategory.LOCAL_ERROR -> tokens.red
    TrackerIssueCategory.OTHER_ERROR -> tokens.textSecondary
}

val TrackerIssueCategory.icon: ImageVector
    get() = when (this) {
        TrackerIssueCategory.UNREGISTERED -> TorrDeckIcons.DeleteOutline
        TrackerIssueCategory.PASSKEY_AUTH -> TorrDeckIcons.VpnKey
        TrackerIssueCategory.TIMEOUT -> TorrDeckIcons.Schedule
        TrackerIssueCategory.CONNECTION_REFUSED -> TorrDeckIcons.WifiOff
        TrackerIssueCategory.CLIENT_OR_LIMIT -> TorrDeckIcons.Speed
        TrackerIssueCategory.LOCAL_ERROR -> TorrDeckIcons.Warning
        TrackerIssueCategory.OTHER_ERROR -> TorrDeckIcons.ErrorOutline
    }

val StethoscopeIcon: ImageVector by lazy {
    ImageVector.Builder(
        name = "Stethoscope",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f
    ).apply {
        // Ear-pieces and U-tube
        path(
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.9f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        ) {
            moveTo(6.3f, 3.5f)
            lineTo(5f, 3.5f)
            lineTo(5f, 8.5f)
            curveTo(5f, 11.4f, 6.8f, 13.2f, 9f, 13.2f)
            curveTo(11.2f, 13.2f, 13f, 11.4f, 13f, 8.5f)
            lineTo(13f, 3.5f)
            lineTo(11.7f, 3.5f)
        }
        // Flexible stem to chest-piece
        path(
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.9f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        ) {
            moveTo(9f, 13.2f)
            lineTo(9f, 15.8f)
            curveTo(9f, 19.1f, 11.2f, 20.8f, 14f, 20.8f)
            curveTo(16.8f, 20.8f, 19f, 19.1f, 19f, 15.8f)
            lineTo(19f, 12.5f)
        }
        // Chest-piece ring
        path(
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.9f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round
        ) {
            moveTo(17f, 10.5f)
            arcTo(2f, 2f, 0f, isMoreThanHalf = false, isPositiveArc = true, 21f, 10.5f)
            arcTo(2f, 2f, 0f, isMoreThanHalf = false, isPositiveArc = true, 17f, 10.5f)
            close()
        }
    }.build()
}

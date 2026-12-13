package io.github.almightymutsum1.torrdeck.ui.screens.settings

import io.github.almightymutsum1.torrdeck.ui.theme.TorrDeckIcons
import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.almightymutsum1.torrdeck.core.engine.AppLogger
import io.github.almightymutsum1.torrdeck.core.model.AppThemeMode
import io.github.almightymutsum1.torrdeck.core.model.BackgroundCropSettings
import io.github.almightymutsum1.torrdeck.core.model.BackgroundImageLayout
import io.github.almightymutsum1.torrdeck.core.model.BackgroundMode
import io.github.almightymutsum1.torrdeck.core.model.HexColorUtils
import io.github.almightymutsum1.torrdeck.core.model.LayoutSize
import io.github.almightymutsum1.torrdeck.core.security.PersistenceService
import io.github.almightymutsum1.torrdeck.ui.components.GlassTopBar
import io.github.almightymutsum1.torrdeck.ui.theme.GlassContentCard
import io.github.almightymutsum1.torrdeck.ui.theme.LiquidGlassSurface
import io.github.almightymutsum1.torrdeck.ui.theme.LocalTorrDeckTheme
import io.github.almightymutsum1.torrdeck.ui.theme.PresetAccentColors
import io.github.almightymutsum1.torrdeck.ui.theme.parseAccentColor
import io.github.almightymutsum1.torrdeck.ui.theme.withTabularDigits
import io.github.almightymutsum1.torrdeck.ui.viewmodel.AppState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private enum class BackgroundCropTarget(val title: String) {
    MAIN("选择主背景区域")
}

@Composable
fun ThemeSettingsScreen(
    appState: AppState,
    modifier: Modifier = Modifier
) {
    val tokens = LocalTorrDeckTheme.current
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val imagesDir = appState.customImagesDir ?: context.filesDir
    val settings = appState.settings

    var hexInput by remember(settings.themeAccentHex) { mutableStateOf(settings.themeAccentHex) }
    var showCustomColorPanel by remember { mutableStateOf(false) }
    var cropTarget by remember { mutableStateOf<BackgroundCropTarget?>(null) }

    fun handlePickedUri(uri: Uri?) {
        if (uri == null) return
        coroutineScope.launch {
            try {
                val bytes = withContext(Dispatchers.IO) {
                    context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                }
                if (bytes == null || bytes.isEmpty()) {
                    appState.showToast("读取图片失败", isError = true)
                    return@launch
                }
                withContext(Dispatchers.IO) {
                    PersistenceService.saveCustomImageData(imagesDir, bytes, forDrawer = false)
                }
                appState.updateSettings { current ->
                    current.copy(
                        backgroundMode = BackgroundMode.CUSTOM_IMAGE,
                        hasCustomBackgroundImage = true,
                        backgroundCrop = BackgroundCropSettings()
                    )
                }
                appState.notifyCustomBackgroundChanged()
                AppLogger.shared.info("Theme", "已导入主界面自定义背景图片")
                cropTarget = BackgroundCropTarget.MAIN
            } catch (e: Exception) {
                AppLogger.shared.error("Theme", "保存主界面背景失败: ${e.message}")
                appState.showToast("保存背景错误: ${e.message}", isError = true)
            }
        }
    }

    val mainImagePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri -> handlePickedUri(uri) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .testTag("screen_theme")
    ) {
        GlassTopBar(title = "主题与背景")

        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.navigationBars)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 14.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // 1. Appearance Mode
            GlassContentCard(cornerRadius = 20.dp, modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "外观模式",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        color = tokens.textPrimary
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(CircleShape)
                            .background(tokens.textSecondary.copy(alpha = 0.12f))
                            .padding(3.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        for (mode in AppThemeMode.entries) {
                            val selected = settings.themeMode == mode
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(CircleShape)
                                    .background(if (selected) tokens.accent else Color.Transparent)
                                    .clickable {
                                        appState.updateSettings { it.copy(customThemeModeIndex = mode.rawValue) }
                                    }
                                    .padding(vertical = 8.dp)
                                    .testTag("theme_mode_${mode.rawValue}"),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = mode.displayName,
                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                    color = if (selected) Color.White else tokens.textPrimary
                                )
                            }
                        }
                    }
                }
            }

            // 2. Accent Color Presets + Custom Picker
            GlassContentCard(cornerRadius = 20.dp, modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        text = "主题强调色",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        color = tokens.textPrimary
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                    ) {
                        for (preset in PresetAccentColors) {
                            val presetColor = parseAccentColor(preset.hex)
                            val isSelected = settings.themeAccentHex.equals(preset.hex, ignoreCase = true)
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable {
                                        hexInput = preset.hex
                                        appState.updateSettings { it.copy(themeAccentHex = preset.hex) }
                                    }
                                    .padding(4.dp)
                                    .testTag("theme_accent_${preset.hex}")
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(32.dp)
                                        .clip(CircleShape)
                                        .background(presetColor),
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (isSelected) {
                                        Icon(
                                            imageVector = TorrDeckIcons.Check,
                                            contentDescription = "已选中",
                                            tint = Color.White,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                                Text(
                                    text = preset.name,
                                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                                    color = tokens.textPrimary
                                )
                            }
                        }
                    }

                    HorizontalDivider(color = tokens.textSecondary.copy(alpha = 0.14f))

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { showCustomColorPanel = !showCustomColorPanel }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "自定义主题颜色",
                            style = MaterialTheme.typography.bodyMedium,
                            color = tokens.textPrimary
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = settings.themeAccentHex.uppercase(),
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                color = tokens.textSecondary
                            )
                            Box(
                                modifier = Modifier
                                    .size(24.dp)
                                    .clip(CircleShape)
                                    .background(parseAccentColor(settings.themeAccentHex))
                                    .border(1.dp, tokens.textSecondary.copy(alpha = 0.3f), CircleShape)
                            )
                        }
                    }

                    if (showCustomColorPanel) {
                        val currentColor = parseAccentColor(settings.themeAccentHex)
                        val rInt = (currentColor.red * 255f).roundToInt().coerceIn(0, 255)
                        val gInt = (currentColor.green * 255f).roundToInt().coerceIn(0, 255)
                        val bInt = (currentColor.blue * 255f).roundToInt().coerceIn(0, 255)

                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedTextField(
                                    value = hexInput,
                                    onValueChange = { raw ->
                                        hexInput = raw
                                        val parsed = HexColorUtils.parseRgbInt(raw)
                                        if (parsed != null) {
                                            val normalized = HexColorUtils.toHex(parsed)
                                            appState.updateSettings { it.copy(themeAccentHex = normalized) }
                                        }
                                    },
                                    label = { Text("Hex 色值 (#RRGGBB)") },
                                    singleLine = true,
                                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                                    modifier = Modifier.weight(1f)
                                )
                            }

                            RgbChannelSlider("R", rInt, Color(0xFFFF3B30)) { newR ->
                                val hex = HexColorUtils.toHex(Color(newR / 255f, gInt / 255f, bInt / 255f).toArgb())
                                hexInput = hex
                                appState.updateSettings { it.copy(themeAccentHex = hex) }
                            }
                            RgbChannelSlider("G", gInt, Color(0xFF34C759)) { newG ->
                                val hex = HexColorUtils.toHex(Color(rInt / 255f, newG / 255f, bInt / 255f).toArgb())
                                hexInput = hex
                                appState.updateSettings { it.copy(themeAccentHex = hex) }
                            }
                            RgbChannelSlider("B", bInt, Color(0xFF0A84FF)) { newB ->
                                val hex = HexColorUtils.toHex(Color(rInt / 255f, gInt / 255f, newB / 255f).toArgb())
                                hexInput = hex
                                appState.updateSettings { it.copy(themeAccentHex = hex) }
                            }
                        }
                    }
                }
            }

            // 3. Background & Liquid Glass Alpha
            GlassContentCard(cornerRadius = 20.dp, modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "背景与透明效果 (Liquid Glass)",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        color = tokens.textPrimary
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(CircleShape)
                            .background(tokens.textSecondary.copy(alpha = 0.12f))
                            .padding(3.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        for (mode in BackgroundMode.entries) {
                            val selected = settings.backgroundMode == mode
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(CircleShape)
                                    .background(if (selected) tokens.accent else Color.Transparent)
                                    .clickable {
                                        appState.updateSettings { it.copy(backgroundMode = mode) }
                                    }
                                    .padding(vertical = 8.dp)
                                    .testTag("theme_bg_mode_${mode.rawValue}"),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = mode.displayName,
                                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                    color = if (selected) Color.White else tokens.textPrimary
                                )
                            }
                        }
                    }

                    if (settings.backgroundMode == BackgroundMode.CUSTOM_IMAGE) {
                        Column {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text("背景图片不透明度", style = MaterialTheme.typography.bodyMedium, color = tokens.textPrimary)
                                Text(
                                    text = "${(settings.backgroundAlpha * 100).roundToInt()}%",
                                    style = MaterialTheme.typography.bodyMedium.withTabularDigits(),
                                    color = tokens.textSecondary
                                )
                            }
                            Slider(
                                value = settings.backgroundAlpha.toFloat().coerceIn(0f, 1f),
                                onValueChange = { v ->
                                    val snapped = ((v * 20f).roundToInt() / 20.0).coerceIn(0.0, 1.0)
                                    appState.updateSettings { it.copy(backgroundAlpha = snapped) }
                                },
                                valueRange = 0f..1f,
                                steps = 19,
                                colors = SliderDefaults.colors(thumbColor = tokens.accent, activeTrackColor = tokens.accent),
                                modifier = Modifier.testTag("theme_main_alpha_slider")
                            )
                        }
                    }
                }
            }

            // 4. Custom Wallpaper Image + Cropper + Reset
            val hasMainCustom = settings.hasCustomBackgroundImage ||
                PersistenceService.hasCustomImage(imagesDir, forDrawer = false)

            GlassContentCard(cornerRadius = 20.dp, modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "自定义壁纸图片",
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        color = tokens.textPrimary
                    )

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { mainImagePicker.launch("image/*") }
                            .padding(vertical = 8.dp, horizontal = 4.dp)
                            .testTag("theme_pick_main_bg"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(TorrDeckIcons.PhotoLibrary, contentDescription = null, tint = tokens.accent)
                            Text("选取主背景图片", style = MaterialTheme.typography.bodyMedium, color = tokens.textPrimary)
                        }
                        if (hasMainCustom) {
                            BackgroundThumbnailPreview(
                                imagesDir = imagesDir,
                                aspectRatio = appState.mainBackgroundAspectRatio,
                                crop = settings.backgroundCrop,
                                refreshKey = appState.customBackgroundVersion
                            )
                        }
                    }

                    if (hasMainCustom) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable { cropTarget = BackgroundCropTarget.MAIN }
                                .padding(vertical = 8.dp, horizontal = 4.dp)
                                .testTag("theme_crop_main_bg"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(TorrDeckIcons.Crop, contentDescription = null, tint = tokens.accent)
                            Text("调整主背景显示区域", style = MaterialTheme.typography.bodyMedium, color = tokens.accent)
                        }
                    }

                    HorizontalDivider(color = tokens.textSecondary.copy(alpha = 0.12f))

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable {
                                PersistenceService.removeCustomImage(imagesDir, forDrawer = false)
                                PersistenceService.removeCustomImage(imagesDir, forDrawer = true)
                                hexInput = "#0A84FF"
                                appState.updateSettings {
                                    it.copy(
                                        customThemeModeIndex = 0,
                                        themeAccentHex = "#0A84FF",
                                        backgroundMode = BackgroundMode.DEFAULT_GLASS,
                                        backgroundAlpha = 0.25,
                                        drawerBackgroundAlpha = 0.85,
                                        hasCustomBackgroundImage = false,
                                        hasCustomDrawerBackgroundImage = false,
                                        backgroundCrop = BackgroundCropSettings(),
                                        drawerBackgroundCrop = BackgroundCropSettings()
                                    )
                                }
                                appState.notifyCustomBackgroundChanged()
                                AppLogger.shared.info("Theme", "已恢复默认主题与背景设置")
                                appState.showToast("已恢复默认主题设置")
                            }
                            .padding(vertical = 8.dp, horizontal = 4.dp)
                            .testTag("theme_reset_defaults"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(TorrDeckIcons.Restore, contentDescription = null, tint = tokens.red)
                        Text(
                            text = "恢复默认主题与背景",
                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                            color = tokens.red
                        )
                    }

                    Text(
                        text = "导入图片后可自由拖动和缩放，选取最合适的画面区域作为应用主背景。",
                        style = MaterialTheme.typography.labelSmall,
                        color = tokens.textSecondary
                    )
                }
            }
        }
    }

    cropTarget?.let { target ->
        BackgroundCropperSheet(
            appState = appState,
            imagesDir = imagesDir,
            target = target,
            onDismiss = { cropTarget = null }
        )
    }
}

@Composable
private fun RgbChannelSlider(
    label: String,
    value: Int,
    trackColor: Color,
    onValueChange: (Int) -> Unit
) {
    val tokens = LocalTorrDeckTheme.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = "$label $value",
            style = MaterialTheme.typography.labelSmall.withTabularDigits(),
            color = tokens.textSecondary,
            modifier = Modifier.width(44.dp)
        )
        Slider(
            value = value.toFloat(),
            onValueChange = { onValueChange(it.roundToInt().coerceIn(0, 255)) },
            valueRange = 0f..255f,
            colors = SliderDefaults.colors(thumbColor = trackColor, activeTrackColor = trackColor),
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun BackgroundThumbnailPreview(
    imagesDir: File,
    aspectRatio: Float,
    crop: BackgroundCropSettings,
    refreshKey: Int
) {
    val tokens = LocalTorrDeckTheme.current
    val density = LocalDensity.current
    val bitmap = remember(imagesDir, refreshKey) {
        PersistenceService.loadCustomBitmap(imagesDir, forDrawer = false)
    } ?: return

    val thumbHeight = 44.dp
    val thumbWidth = max(22f, min(48f, 44f * aspectRatio)).dp
    val widthPx = with(density) { thumbWidth.toPx().toDouble() }
    val heightPx = with(density) { thumbHeight.toPx().toDouble() }
    val layout = remember(widthPx, heightPx, bitmap.width, bitmap.height, crop) {
        BackgroundImageLayout(
            containerSize = LayoutSize(widthPx, heightPx),
            imageSize = LayoutSize(bitmap.width.toDouble(), bitmap.height.toDouble()),
            crop = crop
        )
    }

    Box(
        modifier = Modifier
            .size(width = thumbWidth, height = thumbHeight)
            .clip(RoundedCornerShape(6.dp))
            .border(0.75.dp, tokens.textSecondary.copy(alpha = 0.35f), RoundedCornerShape(6.dp)),
        contentAlignment = Alignment.Center
    ) {
        Image(
            bitmap = bitmap.asImageBitmap(),
            contentDescription = null,
            contentScale = ContentScale.FillBounds,
            modifier = Modifier
                .size(
                    width = with(density) { layout.scaledSize.width.toFloat().toDp() },
                    height = with(density) { layout.scaledSize.height.toFloat().toDp() }
                )
                .offset {
                    IntOffset(
                        x = layout.appliedOffset.width.roundToInt(),
                        y = layout.appliedOffset.height.roundToInt()
                    )
                }
        )
    }
}

@Composable
private fun BackgroundCropperSheet(
    appState: AppState,
    imagesDir: File,
    target: BackgroundCropTarget,
    onDismiss: () -> Unit
) {
    val density = LocalDensity.current
    val bitmap: Bitmap? = remember(imagesDir, appState.customBackgroundVersion) {
        PersistenceService.loadCustomBitmap(imagesDir, forDrawer = false)
    }
    var draftCrop by remember(target) { mutableStateOf(appState.settings.backgroundCrop) }
    var isInteracting by remember { mutableStateOf(false) }

    val targetAspectRatio = appState.mainBackgroundAspectRatio

    val isWider = if (bitmap != null && bitmap.height > 0) {
        (bitmap.width.toFloat() / bitmap.height.toFloat()) >= targetAspectRatio
    } else {
        true
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.92f))
                .windowInsetsPadding(WindowInsets.statusBars)
                .windowInsetsPadding(WindowInsets.navigationBars)
                .testTag("background_cropper_sheet")
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                TextButton(onClick = onDismiss) {
                    Text("取消", color = Color.White)
                }
                Text(
                    text = target.title,
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = Color.White
                )
                TextButton(
                    onClick = {
                        appState.updateSettings { current ->
                            current.copy(
                                backgroundMode = BackgroundMode.CUSTOM_IMAGE,
                                backgroundCrop = draftCrop
                            )
                        }
                        appState.notifyCustomBackgroundChanged()
                        AppLogger.shared.info(
                            "Theme",
                            "更新主界面背景裁切区域 (缩放 ${String.format(Locale.US, "%.1fx", draftCrop.scale)})"
                        )
                        appState.showToast("已应用背景显示区域")
                        onDismiss()
                    },
                    modifier = Modifier.testTag("cropper_apply_button")
                ) {
                    Text("应用", color = Color.White, fontWeight = FontWeight.SemiBold)
                }
            }

            BoxWithConstraints(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                if (bitmap == null) {
                    Text("未找到自定义图片", color = Color.White)
                } else {
                    val maxW = max(120f, maxWidth.value - 48f)
                    val maxH = max(160f, maxHeight.value - 32f)
                    val ratio = max(0.25f, targetAspectRatio)
                    val widthByHeight = maxH * ratio
                    val frameW = if (widthByHeight <= maxW) widthByHeight else maxW
                    val frameH = if (widthByHeight <= maxW) maxH else maxW / ratio
                    val frameWDp = frameW.dp
                    val frameHDp = frameH.dp
                    val frameWPx = with(density) { frameWDp.toPx().toDouble() }
                    val frameHPx = with(density) { frameHDp.toPx().toDouble() }

                    val layout = BackgroundImageLayout(
                        containerSize = LayoutSize(frameWPx, frameHPx),
                        imageSize = LayoutSize(bitmap.width.toDouble(), bitmap.height.toDouble()),
                        crop = draftCrop
                    )
                    val cornerRadius = 16.dp
                    val frameShape = RoundedCornerShape(cornerRadius)

                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(RoundedCornerShape(0.dp))
                            .pointerInput(layout.maxOffset.width, layout.maxOffset.height) {
                                detectTransformGestures { _, pan, zoom, _ ->
                                    isInteracting = true
                                    val nextScale = (draftCrop.scale * zoom).coerceIn(1.0, 4.0)
                                    var nextX = draftCrop.offsetX
                                    var nextY = draftCrop.offsetY
                                    if (layout.maxOffset.width > 0.5) {
                                        nextX = (nextX + pan.x / layout.maxOffset.width).coerceIn(-1.0, 1.0)
                                    }
                                    if (layout.maxOffset.height > 0.5) {
                                        nextY = (nextY + pan.y / layout.maxOffset.height).coerceIn(-1.0, 1.0)
                                    }
                                    draftCrop = BackgroundCropSettings(
                                        scale = nextScale,
                                        offsetX = nextX,
                                        offsetY = nextY
                                    )
                                }
                            },
                        contentAlignment = Alignment.Center
                    ) {
                        val scaledW = with(density) { layout.scaledSize.width.toFloat().toDp() }
                        val scaledH = with(density) { layout.scaledSize.height.toFloat().toDp() }
                        val offsetInt = IntOffset(
                            x = layout.appliedOffset.width.roundToInt(),
                            y = layout.appliedOffset.height.roundToInt()
                        )

                        // Dimmed outer image
                        Image(
                            bitmap = bitmap.asImageBitmap(),
                            contentDescription = null,
                            contentScale = ContentScale.FillBounds,
                            modifier = Modifier
                                .size(width = scaledW, height = scaledH)
                                .offset { offsetInt }
                                .alpha(0.32f)
                        )

                        // Active cropped region
                        Box(
                            modifier = Modifier
                                .size(width = frameWDp, height = frameHDp)
                                .clip(frameShape)
                                .border(1.5.dp, Color.White.copy(alpha = 0.85f), frameShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Image(
                                bitmap = bitmap.asImageBitmap(),
                                contentDescription = null,
                                contentScale = ContentScale.FillBounds,
                                modifier = Modifier
                                    .size(width = scaledW, height = scaledH)
                                    .offset { offsetInt }
                            )

                            // 3x3 rule-of-thirds grid overlay
                            if (isInteracting) {
                                Canvas(modifier = Modifier.fillMaxSize()) {
                                    val w = size.width
                                    val h = size.height
                                    val gridColor = Color.White.copy(alpha = 0.35f)
                                    val strokeW = 0.75.dp.toPx()
                                    drawLine(gridColor, Offset(w / 3f, 0f), Offset(w / 3f, h), strokeW)
                                    drawLine(gridColor, Offset(2f * w / 3f, 0f), Offset(2f * w / 3f, h), strokeW)
                                    drawLine(gridColor, Offset(0f, h / 3f), Offset(w, h / 3f), strokeW)
                                    drawLine(gridColor, Offset(0f, 2f * h / 3f), Offset(w, 2f * h / 3f), strokeW)
                                }
                            }
                        }
                    }
                }
            }

            // Controls panel
            LiquidGlassSurface(
                shape = RoundedCornerShape(24.dp),
                modifier = Modifier
                    .padding(horizontal = 14.dp, vertical = 10.dp)
                    .fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "拖动图片选择显示区域 · 双指或滑块缩放",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White.copy(alpha = 0.75f),
                        modifier = Modifier.align(Alignment.CenterHorizontally)
                    )

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(TorrDeckIcons.ZoomOut, contentDescription = null, tint = Color.White.copy(alpha = 0.7f))
                        Slider(
                            value = draftCrop.scale.toFloat().coerceIn(1f, 4f),
                            onValueChange = { v ->
                                isInteracting = true
                                draftCrop = draftCrop.copy(scale = v.toDouble().coerceIn(1.0, 4.0))
                            },
                            onValueChangeFinished = { isInteracting = false },
                            valueRange = 1f..4f,
                            colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = Color.White),
                            modifier = Modifier.weight(1f)
                        )
                        Icon(TorrDeckIcons.ZoomIn, contentDescription = null, tint = Color.White.copy(alpha = 0.7f))
                        Text(
                            text = String.format(Locale.US, "%.1fx", draftCrop.scale),
                            style = MaterialTheme.typography.labelMedium.withTabularDigits(),
                            color = Color.White,
                            modifier = Modifier.width(38.dp)
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (isWider) {
                            CropSnapButton("靠左") { draftCrop = draftCrop.copy(offsetX = 1.0) }
                            CropSnapButton("居中") { draftCrop = draftCrop.copy(offsetX = 0.0, offsetY = 0.0) }
                            CropSnapButton("靠右") { draftCrop = draftCrop.copy(offsetX = -1.0) }
                        } else {
                            CropSnapButton("靠上") { draftCrop = draftCrop.copy(offsetY = 1.0) }
                            CropSnapButton("居中") { draftCrop = draftCrop.copy(offsetX = 0.0, offsetY = 0.0) }
                            CropSnapButton("靠下") { draftCrop = draftCrop.copy(offsetY = -1.0) }
                        }
                        Spacer(modifier = Modifier.weight(1f))
                        CropSnapButton("重置全部") { draftCrop = BackgroundCropSettings() }
                    }
                }
            }
        }
    }
}

@Composable
private fun CropSnapButton(label: String, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        shape = CircleShape,
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
    ) {
        Text(text = label, fontSize = 11.sp, color = Color.White)
    }
}

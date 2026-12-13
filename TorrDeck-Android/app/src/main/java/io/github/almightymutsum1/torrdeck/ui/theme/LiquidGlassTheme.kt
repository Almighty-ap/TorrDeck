package io.github.almightymutsum1.torrdeck.ui.theme

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.core.view.WindowCompat
import io.github.almightymutsum1.torrdeck.core.model.AppThemeMode
import io.github.almightymutsum1.torrdeck.core.model.HexColorUtils

@Immutable
data class AccentPreset(
    val name: String,
    val hex: String
)

val PresetAccentColors: List<AccentPreset> = listOf(
    AccentPreset("液态蓝", "#0A84FF"),
    AccentPreset("翡翠绿", "#30D158"),
    AccentPreset("靛青紫", "#5E5CE6"),
    AccentPreset("琥珀橙", "#FF9F0A"),
    AccentPreset("珊瑚红", "#FF375F"),
    AccentPreset("青碧色", "#64D2FF")
)

object TorrDeckColors {
    val LiquidBlue = Color(0xFF0A84FF)

    val UploadGreenLight = Color(0xFF34C759)
    val UploadGreenDark = Color(0xFF30D158)

    val DownloadBlueLight = Color(0xFF007AFF)
    val DownloadBlueDark = Color(0xFF0A84FF)

    val TealLight = Color(0xFF30B0C7)
    val TealDark = Color(0xFF64D2FF)

    val MintLight = Color(0xFF00C7BE)
    val MintDark = Color(0xFF63E6E2)

    val IndigoLight = Color(0xFF5856D6)
    val IndigoDark = Color(0xFF5E5CE6)

    val OrangeLight = Color(0xFFFF9500)
    val OrangeDark = Color(0xFFFF9F0A)

    val RedLight = Color(0xFFFF3B30)
    val RedDark = Color(0xFFFF453A)

    val PurpleLight = Color(0xFFAF52DE)
    val PurpleDark = Color(0xFFBF5AF2)

    val PinkLight = Color(0xFFFF2D55)
    val PinkDark = Color(0xFFFF375F)

    val YellowLight = Color(0xFFFFCC00)
    val YellowDark = Color(0xFFFFD60A)

    val SystemGroupedLight = Color(0xFFF2F2F7)
    val SecondaryGroupedLight = Color(0xFFFFFFFF)

    val SystemGroupedDark = Color(0xFF000000)
    val SecondaryGroupedDark = Color(0xFF1C1C1E)
}

@Immutable
data class GlassRenderCapabilities(
    val apiLevel: Int,
    val supportsRealTimeBlur: Boolean,
    val reduceTransparency: Boolean,
    val highContrast: Boolean,
    val reduceMotion: Boolean
) {
    val effectiveBlurEnabled: Boolean
        get() = supportsRealTimeBlur && !reduceTransparency
}

enum class GlassSurfaceMode {
    REALTIME_BLUR_API31,
    FROSTED_FALLBACK_PRE_API31,
    REDUCED_TRANSPARENCY
}

@Immutable
data class TorrDeckThemeTokens(
    val isDark: Boolean,
    val accent: Color,
    val groupedBackground: Color,
    val secondaryGroupedBackground: Color,
    val uploadGreen: Color,
    val downloadBlue: Color,
    val teal: Color,
    val mint: Color,
    val indigo: Color,
    val orange: Color,
    val red: Color,
    val purple: Color,
    val pink: Color,
    val yellow: Color,
    val textPrimary: Color,
    val textSecondary: Color
)

val LocalTorrDeckTheme = staticCompositionLocalOf {
    TorrDeckThemeTokens(
        isDark = false,
        accent = TorrDeckColors.LiquidBlue,
        groupedBackground = TorrDeckColors.SystemGroupedLight,
        secondaryGroupedBackground = TorrDeckColors.SecondaryGroupedLight,
        uploadGreen = TorrDeckColors.UploadGreenLight,
        downloadBlue = TorrDeckColors.DownloadBlueLight,
        teal = TorrDeckColors.TealLight,
        mint = TorrDeckColors.MintLight,
        indigo = TorrDeckColors.IndigoLight,
        orange = TorrDeckColors.OrangeLight,
        red = TorrDeckColors.RedLight,
        purple = TorrDeckColors.PurpleLight,
        pink = TorrDeckColors.PinkLight,
        yellow = TorrDeckColors.YellowLight,
        textPrimary = Color(0xFF111114),
        textSecondary = Color(0xFF6C6C70)
    )
}

val LocalGlassCapabilities = staticCompositionLocalOf {
    GlassRenderCapabilities(
        apiLevel = Build.VERSION.SDK_INT,
        supportsRealTimeBlur = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S,
        reduceTransparency = false,
        highContrast = false,
        reduceMotion = false
    )
}

val LocalAccentColor = staticCompositionLocalOf { TorrDeckColors.LiquidBlue }

fun parseAccentColor(hex: String): Color {
    val argb = HexColorUtils.parseRgbInt(hex) ?: return TorrDeckColors.LiquidBlue
    return Color(argb)
}

fun TextStyle.withTabularDigits(): TextStyle = copy(fontFeatureSettings = "tnum")

fun detectGlassCapabilities(
    context: Context,
    apiLevelOverride: Int? = null,
    reduceTransparencyOverride: Boolean? = null,
    reduceMotionOverride: Boolean? = null
): GlassRenderCapabilities {
    val effectiveApi = apiLevelOverride ?: Build.VERSION.SDK_INT
    val resolver = context.contentResolver
    val highContrast = try {
        Settings.Secure.getInt(resolver, "high_text_contrast_enabled", 0) == 1
    } catch (_: Exception) {
        false
    }
    val systemReduceTransparency = try {
        val reduceTrans = Settings.Secure.getInt(resolver, "accessibility_reduce_transparency", 0) == 1
        val disableWindowBlurs = Settings.Global.getInt(resolver, "disable_window_blurs", 0) == 1
        reduceTrans || disableWindowBlurs || highContrast
    } catch (_: Exception) {
        highContrast
    }
    val systemReduceMotion = try {
        Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    } catch (_: Exception) {
        false
    }
    return GlassRenderCapabilities(
        apiLevel = effectiveApi,
        supportsRealTimeBlur = effectiveApi >= Build.VERSION_CODES.S,
        reduceTransparency = reduceTransparencyOverride ?: systemReduceTransparency,
        highContrast = highContrast,
        reduceMotion = reduceMotionOverride ?: systemReduceMotion
    )
}

val TorrDeckTypography = Typography()

@Composable
fun TorrDeckTheme(
    themeMode: AppThemeMode = AppThemeMode.SYSTEM,
    accentHex: String = "#0A84FF",
    apiLevelOverride: Int? = null,
    reduceTransparencyOverride: Boolean? = null,
    reduceMotionOverride: Boolean? = null,
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val systemDark = isSystemInDarkTheme()
    val isDark = when (themeMode) {
        AppThemeMode.SYSTEM -> systemDark
        AppThemeMode.LIGHT -> false
        AppThemeMode.DARK -> true
    }
    val accent = remember(accentHex) { parseAccentColor(accentHex) }
    val capabilities = remember(
        context,
        apiLevelOverride,
        reduceTransparencyOverride,
        reduceMotionOverride
    ) {
        detectGlassCapabilities(
            context = context,
            apiLevelOverride = apiLevelOverride,
            reduceTransparencyOverride = reduceTransparencyOverride,
            reduceMotionOverride = reduceMotionOverride
        )
    }

    val tokens = remember(isDark, accent) {
        if (isDark) {
            TorrDeckThemeTokens(
                isDark = true,
                accent = accent,
                groupedBackground = TorrDeckColors.SystemGroupedDark,
                secondaryGroupedBackground = TorrDeckColors.SecondaryGroupedDark,
                uploadGreen = TorrDeckColors.UploadGreenDark,
                downloadBlue = TorrDeckColors.DownloadBlueDark,
                teal = TorrDeckColors.TealDark,
                mint = TorrDeckColors.MintDark,
                indigo = TorrDeckColors.IndigoDark,
                orange = TorrDeckColors.OrangeDark,
                red = TorrDeckColors.RedDark,
                purple = TorrDeckColors.PurpleDark,
                pink = TorrDeckColors.PinkDark,
                yellow = TorrDeckColors.YellowDark,
                textPrimary = Color(0xFFF5F5F7),
                textSecondary = Color(0xFF98989F)
            )
        } else {
            TorrDeckThemeTokens(
                isDark = false,
                accent = accent,
                groupedBackground = TorrDeckColors.SystemGroupedLight,
                secondaryGroupedBackground = TorrDeckColors.SecondaryGroupedLight,
                uploadGreen = TorrDeckColors.UploadGreenLight,
                downloadBlue = TorrDeckColors.DownloadBlueLight,
                teal = TorrDeckColors.TealLight,
                mint = TorrDeckColors.MintLight,
                indigo = TorrDeckColors.IndigoLight,
                orange = TorrDeckColors.OrangeLight,
                red = TorrDeckColors.RedLight,
                purple = TorrDeckColors.PurpleLight,
                pink = TorrDeckColors.PinkLight,
                yellow = TorrDeckColors.YellowLight,
                textPrimary = Color(0xFF111114),
                textSecondary = Color(0xFF6C6C70)
            )
        }
    }

    val colorScheme = remember(isDark, accent, tokens) {
        if (isDark) {
            darkColorScheme(
                primary = accent,
                onPrimary = Color.White,
                secondary = tokens.teal,
                background = tokens.groupedBackground,
                onBackground = tokens.textPrimary,
                surface = tokens.secondaryGroupedBackground,
                onSurface = tokens.textPrimary,
                surfaceVariant = Color(0xFF2C2C2E),
                onSurfaceVariant = tokens.textSecondary,
                error = tokens.red,
                onError = Color.White
            )
        } else {
            lightColorScheme(
                primary = accent,
                onPrimary = Color.White,
                secondary = tokens.teal,
                background = tokens.groupedBackground,
                onBackground = tokens.textPrimary,
                surface = tokens.secondaryGroupedBackground,
                onSurface = tokens.textPrimary,
                surfaceVariant = Color(0xFFE5E5EA),
                onSurfaceVariant = tokens.textSecondary,
                error = tokens.red,
                onError = Color.White
            )
        }
    }

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = context.findActivity()?.window
            if (window != null) {
                val controller = WindowCompat.getInsetsController(window, view)
                controller.isAppearanceLightStatusBars = !isDark
                controller.isAppearanceLightNavigationBars = !isDark
            }
        }
    }

    CompositionLocalProvider(
        LocalTorrDeckTheme provides tokens,
        LocalGlassCapabilities provides capabilities,
        LocalAccentColor provides accent
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = TorrDeckTypography,
            content = content
        )
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

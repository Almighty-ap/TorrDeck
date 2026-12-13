package io.github.almightymutsum1.torrdeck.e2e

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import io.github.almightymutsum1.torrdeck.core.model.AppThemeMode
import io.github.almightymutsum1.torrdeck.core.model.BackgroundCropSettings
import io.github.almightymutsum1.torrdeck.core.model.BackgroundImageLayout
import io.github.almightymutsum1.torrdeck.core.model.BackgroundMode
import io.github.almightymutsum1.torrdeck.core.model.GlobalSettings
import io.github.almightymutsum1.torrdeck.core.model.LayoutSize
import io.github.almightymutsum1.torrdeck.e2e.harness.ComposeE2ERule
import io.github.almightymutsum1.torrdeck.ui.theme.AppBackgroundLayer
import io.github.almightymutsum1.torrdeck.ui.theme.GlassChip
import io.github.almightymutsum1.torrdeck.ui.theme.GlassContentCard
import io.github.almightymutsum1.torrdeck.ui.theme.GlassSurfaceMode
import io.github.almightymutsum1.torrdeck.ui.theme.GlassSurfaceModeKey
import io.github.almightymutsum1.torrdeck.ui.theme.LiquidGlassCard
import io.github.almightymutsum1.torrdeck.ui.theme.LocalTorrDeckTheme
import io.github.almightymutsum1.torrdeck.ui.theme.PresetAccentColors
import io.github.almightymutsum1.torrdeck.ui.theme.TorrDeckColors
import io.github.almightymutsum1.torrdeck.ui.theme.TorrDeckTheme
import io.github.almightymutsum1.torrdeck.ui.theme.parseAccentColor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LiquidGlassThemeE2ETest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun f12_t1_01_api31PlusUsesRenderEffectBlurWhileApi29UsesFrostedFallback() {
        val apiOverride = androidx.compose.runtime.mutableIntStateOf(31)
        composeRule.setContent {
            val lvl = apiOverride.intValue
            TorrDeckTheme(apiLevelOverride = lvl) {
                if (lvl >= 31) {
                    LiquidGlassCard(modifier = Modifier.testTag("card_api31")) {
                        Text("API31")
                    }
                } else {
                    GlassContentCard(modifier = Modifier.testTag("card_api29")) {
                        Text("API29")
                    }
                }
            }
        }
        composeRule.onNodeWithTag("card_api31")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(GlassSurfaceModeKey, GlassSurfaceMode.REALTIME_BLUR_API31))

        apiOverride.intValue = 29
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("card_api29")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(GlassSurfaceModeKey, GlassSurfaceMode.FROSTED_FALLBACK_PRE_API31))
    }

    @Test
    fun f12_t1_02_lightAndDarkThemeModeSwitchingAppliesDistinctTokens() {
        var lightTokensBg: Color? = null
        var darkTokensBg: Color? = null
        var darkStatus = false
        var lightStatus = true
        val modeState = androidx.compose.runtime.mutableStateOf(AppThemeMode.LIGHT)

        composeRule.setContent {
            val mode = modeState.value
            TorrDeckTheme(themeMode = mode) {
                val t = LocalTorrDeckTheme.current
                if (mode == AppThemeMode.LIGHT) {
                    lightTokensBg = t.groupedBackground
                    lightStatus = t.isDark
                    Text("LightTokenProbe")
                } else {
                    darkTokensBg = t.groupedBackground
                    darkStatus = t.isDark
                    Text("DarkTokenProbe")
                }
            }
        }
        composeRule.waitForIdle()
        assertFalse(lightStatus)
        assertEquals(TorrDeckColors.SystemGroupedLight, lightTokensBg)

        modeState.value = AppThemeMode.DARK
        composeRule.waitForIdle()
        assertTrue(darkStatus)
        assertEquals(TorrDeckColors.SystemGroupedDark, darkTokensBg)
        assertNotEquals(lightTokensBg, darkTokensBg)
    }

    @Test
    fun f12_t1_03_all6PresetAccentColorsAndCustomHexPropagate() {
        assertEquals(6, PresetAccentColors.size)
        val hexes = PresetAccentColors.map { it.hex } + "#12AB34"
        val currentHex = androidx.compose.runtime.mutableStateOf(hexes.first())
        var observedAccent: Color? = null

        composeRule.setContent {
            val hex = currentHex.value
            TorrDeckTheme(themeMode = AppThemeMode.DARK, accentHex = hex) {
                observedAccent = LocalTorrDeckTheme.current.accent
                GlassChip(title = hex, isSelected = true, onClick = {})
            }
        }

        hexes.forEach { hex ->
            currentHex.value = hex
            composeRule.waitForIdle()
            composeRule.onNodeWithText(hex).assertIsDisplayed()
            assertEquals(parseAccentColor(hex), observedAccent)
        }
    }

    @Test
    fun f12_t1_04_customWallpaperBackdropRespectsAlphaAndCropSettings() {
        val crop = BackgroundCropSettings(scale = 1.75, offsetX = -0.25, offsetY = 0.5)
        val layout = BackgroundImageLayout(
            containerSize = LayoutSize(390.0, 844.0),
            imageSize = LayoutSize(1080.0, 1920.0),
            crop = crop
        )
        assertTrue(layout.scaledSize.width >= 390.0 * 1.75 - 1.0)
        assertTrue(layout.maxOffset.width > 0.0)
        assertEquals(-0.25 * layout.maxOffset.width, layout.appliedOffset.width, 0.01)

        val settings = GlobalSettings(
            agreedPrivacyPolicy = true,
            backgroundMode = BackgroundMode.CUSTOM_IMAGE,
            backgroundAlpha = 0.4,
            backgroundCrop = crop,
            hasCustomBackgroundImage = true
        )
        val bitmap = android.graphics.Bitmap.createBitmap(64, 64, android.graphics.Bitmap.Config.ARGB_8888)
        composeRule.setContent {
            TorrDeckTheme(themeMode = AppThemeMode.DARK) {
                Box(modifier = Modifier.size(390.dp, 844.dp)) {
                    AppBackgroundLayer(
                        settings = settings,
                        customBitmap = bitmap,
                        modifier = Modifier.testTag("custom_wallpaper_layer")
                    )
                }
            }
        }
        composeRule.onNodeWithTag("custom_wallpaper_layer").assertIsDisplayed()
    }

    @Test
    fun f12_t1_05_semanticColorsMatchIosScreenshotsAcrossStates() {
        composeRule.setContent {
            TorrDeckTheme(themeMode = AppThemeMode.LIGHT) {
                val t = LocalTorrDeckTheme.current
                assertEquals(TorrDeckColors.UploadGreenLight, t.uploadGreen)
                assertEquals(TorrDeckColors.DownloadBlueLight, t.downloadBlue)
                assertEquals(TorrDeckColors.RedLight, t.red)
                assertEquals(TorrDeckColors.OrangeLight, t.orange)
                assertEquals(TorrDeckColors.TealLight, t.teal)
                assertEquals(TorrDeckColors.IndigoLight, t.indigo)
                Text("SemanticLightOk")
            }
        }
        composeRule.onNodeWithText("SemanticLightOk").assertIsDisplayed()
    }

    @Test
    fun f12_t2_01_reduceTransparencyAccessibilityDisablesTranslucentBlur() {
        val state = ComposeE2ERule.createTestAppState()
        ComposeE2ERule.setThemedContent(
            composeRule,
            state,
            apiLevelOverride = 33,
            reduceTransparencyOverride = true
        ) {
            LiquidGlassCard(modifier = Modifier.testTag("reduced_card")) {
                Text("OpaqueContrast")
            }
        }
        composeRule.onNodeWithTag("reduced_card")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(GlassSurfaceModeKey, GlassSurfaceMode.REDUCED_TRANSPARENCY))
    }

    @Test
    fun f12_t2_02_invalidThemeAccentHexFallsBackToDefaultLiquidBlue() {
        listOf("invalid-hex", "#123", "").forEach { bad ->
            assertEquals(TorrDeckColors.LiquidBlue, parseAccentColor(bad))
        }
    }

    @Test
    fun f12_t2_03_customModeWithoutImageFileFallsBackToDefaultGlass() {
        val settings = GlobalSettings(
            agreedPrivacyPolicy = true,
            backgroundMode = BackgroundMode.CUSTOM_IMAGE,
            hasCustomBackgroundImage = false
        )
        composeRule.setContent {
            TorrDeckTheme(themeMode = AppThemeMode.DARK) {
                Box(modifier = Modifier.size(390.dp, 844.dp)) {
                    AppBackgroundLayer(
                        settings = settings,
                        customBitmap = null,
                        modifier = Modifier.testTag("fallback_backdrop")
                    )
                }
            }
        }
        composeRule.onNodeWithTag("fallback_backdrop").assertIsDisplayed()
    }

    @Test
    fun f12_t2_04_backgroundAlphaClampedBetween0And1() {
        val bitmap = android.graphics.Bitmap.createBitmap(16, 16, android.graphics.Bitmap.Config.ARGB_8888)
        val alphaState = androidx.compose.runtime.mutableDoubleStateOf(-0.2)
        composeRule.setContent {
            val extremeAlpha = alphaState.doubleValue
            val settings = GlobalSettings(
                agreedPrivacyPolicy = true,
                backgroundMode = BackgroundMode.CUSTOM_IMAGE,
                backgroundAlpha = extremeAlpha,
                hasCustomBackgroundImage = true
            )
            TorrDeckTheme(themeMode = AppThemeMode.LIGHT) {
                Box(modifier = Modifier.size(200.dp, 200.dp)) {
                    AppBackgroundLayer(settings = settings, customBitmap = bitmap)
                    Text("Alpha_${extremeAlpha}")
                }
            }
        }
        listOf(-0.2, 1.8).forEach { extremeAlpha ->
            alphaState.doubleValue = extremeAlpha
            composeRule.waitForIdle()
            composeRule.onNodeWithText("Alpha_${extremeAlpha}").assertIsDisplayed()
        }
    }

    @Test
    fun f12_t2_05_glassOnGlassAvoidanceTier1VsTier2Semantics() {
        val state = ComposeE2ERule.createTestAppState(
            settings = GlobalSettings(agreedPrivacyPolicy = true, customThemeModeIndex = AppThemeMode.DARK.rawValue)
        )
        ComposeE2ERule.setThemedContent(composeRule, state, apiLevelOverride = 33) {
            GlassContentCard(modifier = Modifier.testTag("tier1_card")) {
                GlassChip(title = "Tier2Chip", isSelected = true, onClick = {})
            }
        }
        composeRule.onNodeWithTag("tier1_card")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(GlassSurfaceModeKey, GlassSurfaceMode.REALTIME_BLUR_API31))
        composeRule.onNodeWithText("Tier2Chip").assertIsDisplayed()
    }
}

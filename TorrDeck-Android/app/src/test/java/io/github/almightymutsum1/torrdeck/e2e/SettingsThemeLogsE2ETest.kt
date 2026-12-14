package io.github.almightymutsum1.torrdeck.e2e

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import io.github.almightymutsum1.torrdeck.core.engine.AppLogger
import io.github.almightymutsum1.torrdeck.core.model.AppThemeMode
import io.github.almightymutsum1.torrdeck.core.model.BackgroundCropSettings
import io.github.almightymutsum1.torrdeck.core.model.BackgroundMode
import io.github.almightymutsum1.torrdeck.core.model.ClipboardSniffMode
import io.github.almightymutsum1.torrdeck.core.model.GlobalSettings
import io.github.almightymutsum1.torrdeck.core.model.LogSeverity
import io.github.almightymutsum1.torrdeck.core.model.QbLogEntry
import io.github.almightymutsum1.torrdeck.core.model.ServerConfig
import io.github.almightymutsum1.torrdeck.core.model.ServerPreferences
import io.github.almightymutsum1.torrdeck.core.model.ServerType
import io.github.almightymutsum1.torrdeck.core.security.PersistenceService
import io.github.almightymutsum1.torrdeck.e2e.harness.ComposeE2ERule
import io.github.almightymutsum1.torrdeck.e2e.harness.RecordingClientFactory
import io.github.almightymutsum1.torrdeck.ui.screens.settings.AboutScreen
import io.github.almightymutsum1.torrdeck.ui.screens.settings.AppLogsScreen
import io.github.almightymutsum1.torrdeck.ui.screens.settings.QbLogsScreen
import io.github.almightymutsum1.torrdeck.ui.screens.settings.ServerSettingScreen
import io.github.almightymutsum1.torrdeck.ui.screens.settings.SettingsScreen
import io.github.almightymutsum1.torrdeck.ui.screens.settings.ThemeSettingsScreen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SettingsThemeLogsE2ETest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    @Config(sdk = [35], qualifiers = ComposeE2ERule.PHONE_QUALIFIER)
    fun f19_t1_01_serverSettingsLoadsAndUpdatesPreferencesOnQbAndTr() {
        val qb = ServerConfig.create(name = "HomeQB", url = "https://qb.example.com", type = ServerType.QBITTORRENT, isDefault = true)
        val tr = ServerConfig.create(name = "SeedTR", url = "https://tr.example.com", type = ServerType.TRANSMISSION)
        val factory = RecordingClientFactory()
        factory.getOrCreate(qb).preferences = ServerPreferences(savePath = "/dl/qb", dlLimit = 1024L * 1024L, preallocateAll = true)
        factory.getOrCreate(tr).preferences = ServerPreferences(savePath = "/dl/tr", dlLimit = 2048L * 1024L)
        val state = ComposeE2ERule.createTestAppState(servers = listOf(qb, tr), clientFactory = factory)

        ComposeE2ERule.setThemedContent(composeRule, state) {
            ServerSettingScreen(appState = state)
        }

        composeRule.onNodeWithTag("screen_serverSettings").assertIsDisplayed()
        composeRule.onNodeWithText("为文件预分配磁盘空间").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("server_setting_save_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(1, factory.getOrCreate(qb).updatedPreferences.size)

        // Switch to TR -> qB-only fields hidden
        state.selectedServerID = tr.id
        composeRule.waitForIdle()
        composeRule.onNodeWithText("为文件预分配磁盘空间").assertDoesNotExist()
    }

    @Test
    @Config(sdk = [35], qualifiers = ComposeE2ERule.PHONE_QUALIFIER)
    fun f19_t1_02_themeSettingsChangesModeAccentAlphaCropperAndResets() {
        val state = ComposeE2ERule.createTestAppState(
            settings = GlobalSettings(agreedPrivacyPolicy = true, backgroundAlpha = 0.5, drawerBackgroundAlpha = 0.9)
        )
        ComposeE2ERule.setThemedContent(composeRule, state) {
            ThemeSettingsScreen(appState = state)
        }

        composeRule.onNodeWithTag("screen_theme").assertIsDisplayed()
        composeRule.onNodeWithTag("theme_mode_2").performClick()
        composeRule.onNodeWithTag("theme_accent_#FF375F").performClick()
        composeRule.waitForIdle()
        assertEquals(AppThemeMode.DARK, state.settings.themeMode)
        assertEquals("#FF375F", state.settings.themeAccentHex)

        composeRule.onNodeWithTag("theme_reset_defaults").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals("#0A84FF", state.settings.themeAccentHex)
        assertEquals(BackgroundMode.DEFAULT_GLASS, state.settings.backgroundMode)
        assertEquals(0.25, state.settings.backgroundAlpha, 0.001)
        assertEquals(0.85, state.settings.drawerBackgroundAlpha, 0.001)
    }

    @Test
    @Config(sdk = [35], qualifiers = ComposeE2ERule.PHONE_QUALIFIER)
    fun f19_t1_03_appSettingsPollingTogglesAndBackupExportImportUi() {
        val srv = ServerConfig.create(name = "S1", url = "https://s1.example.com", password = "pw", isDefault = true)
        val state = ComposeE2ERule.createTestAppState(servers = listOf(srv))

        ComposeE2ERule.setThemedContent(composeRule, state) {
            SettingsScreen(appState = state)
        }

        composeRule.onNodeWithTag("screen_settings").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_polling_plus").performScrollTo().performClick()
        composeRule.onNodeWithTag("settings_toggle_hide_address").performScrollTo().performClick()
        composeRule.onNodeWithTag("settings_clipboard_mode_picker").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText(ClipboardSniffMode.AUTO_DETECT.displayName).performClick()
        composeRule.waitForIdle()

        assertEquals(4.0, state.settings.pollingIntervalSeconds, 0.01)
        assertTrue(state.settings.isHideAddress)
        assertEquals(ClipboardSniffMode.AUTO_DETECT, state.settings.clipboardSniffMode)

        val fullJson = state.exportBackupJson(includeSecrets = true)
        val sanitizedJson = state.exportBackupJson(includeSecrets = false)
        assertTrue(fullJson.contains("\"password\": \"pw\"") || fullJson.contains("\"password\":\"pw\""))
        assertFalse(sanitizedJson.contains("pw"))
        assertTrue(state.importBackupJson(fullJson).isSuccess)
    }

    @Test
    @Config(sdk = [35], qualifiers = ComposeE2ERule.PHONE_QUALIFIER)
    fun f19_t1_04_aboutScreenDisplaysVersionLocalFirstNoticeAndPrivacySheet() {
        val state = ComposeE2ERule.createTestAppState()
        ComposeE2ERule.setThemedContent(composeRule, state) {
            AboutScreen(appState = state)
        }

        composeRule.onNodeWithTag("screen_about").assertIsDisplayed()
        composeRule.onNodeWithText("当前版本 v1.0.1").assertIsDisplayed()
        composeRule.onNodeWithText("只保存在本地设备", substring = true).assertIsDisplayed()
        composeRule.onNodeWithTag("about_privacy_button").performClick()
        assertTrue(state.showPrivacySheet)
    }

    @Test
    @Config(sdk = [35], qualifiers = ComposeE2ERule.PHONE_QUALIFIER)
    fun f19_t1_05_logsScreenFiltersQbLogsAndAppLogsAndCopiesFormattedText() {
        AppLogger.shared.clear()
        AppLogger.shared.info("Net", "Info line")
        AppLogger.shared.error("Net", "Critical failure")

        val qb = ServerConfig.create(name = "HomeQB", url = "https://qb.example.com", isDefault = true)
        val factory = RecordingClientFactory()
        factory.getOrCreate(qb).qbLogs = listOf(
            QbLogEntry(id = 1, message = "Started ok", timestamp = 1700000000L, type = 1),
            QbLogEntry(id = 2, message = "Disk warning", timestamp = 1700000001L, type = 2)
        )
        val state = ComposeE2ERule.createTestAppState(servers = listOf(qb), clientFactory = factory)
        val showAppLogs = androidx.compose.runtime.mutableStateOf(false)

        ComposeE2ERule.setThemedContent(composeRule, state) {
            if (showAppLogs.value) {
                AppLogsScreen(appState = state)
            } else {
                QbLogsScreen(appState = state)
            }
        }
        composeRule.onNodeWithTag("screen_qbLogs").assertIsDisplayed()
        composeRule.onNodeWithText("Disk warning").assertIsDisplayed()

        showAppLogs.value = true
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("screen_appLogs").assertIsDisplayed()
        composeRule.onNodeWithText("Critical failure").assertIsDisplayed()
        composeRule.onNodeWithTag("app_logs_copy_button").performClick()
        composeRule.onNodeWithTag("app_logs_clear_button").performClick()
        composeRule.onNodeWithText("暂无应用运行日志").assertIsDisplayed()
    }

    @Test
    @Config(sdk = [35], qualifiers = ComposeE2ERule.PHONE_QUALIFIER)
    fun f19_t2_01_qbLogsViewShowsGuardMessageWhenActiveServerIsTransmission() {
        val tr = ServerConfig.create(name = "Seedbox-TR", url = "https://tr.example.com:9091", type = ServerType.TRANSMISSION, isDefault = true)
        val state = ComposeE2ERule.createTestAppState(servers = listOf(tr))

        ComposeE2ERule.setThemedContent(composeRule, state) {
            QbLogsScreen(appState = state)
        }
        composeRule.onNodeWithTag("screen_qbLogs").assertIsDisplayed()
        composeRule.onNodeWithText("暂无 qBittorrent 服务器").assertIsDisplayed()
    }

    @Test
    @Config(sdk = [35], qualifiers = ComposeE2ERule.PHONE_QUALIFIER)
    fun f19_t2_02_serverSettingsHandlesNoActiveServerGracefully() {
        val state = ComposeE2ERule.createTestAppState(servers = emptyList())
        ComposeE2ERule.setThemedContent(composeRule, state) {
            ServerSettingScreen(appState = state)
        }
        composeRule.onNodeWithTag("screen_serverSettings").assertIsDisplayed()
    }

    @Test
    @Config(sdk = [35], qualifiers = ComposeE2ERule.PHONE_QUALIFIER)
    fun f19_t2_03_pollingIntervalStepperClamped1To60Seconds() {
        val state = ComposeE2ERule.createTestAppState(
            settings = GlobalSettings(agreedPrivacyPolicy = true, pollingIntervalSeconds = 1.0)
        )
        ComposeE2ERule.setThemedContent(composeRule, state) {
            SettingsScreen(appState = state)
        }
        composeRule.onNodeWithTag("settings_polling_minus").performClick()
        assertEquals(1.0, state.settings.pollingIntervalSeconds, 0.01)

        state.updateSettings { it.copy(pollingIntervalSeconds = 60.0) }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("settings_polling_plus").performClick()
        assertEquals(60.0, state.settings.pollingIntervalSeconds, 0.01)
    }

    @Test
    @Config(sdk = [35], qualifiers = ComposeE2ERule.PHONE_QUALIFIER)
    fun f19_t2_04_cropperSheetClampsZoom1xTo4xAndOffsetMinus1To1() {
        val tempDir = java.io.File.createTempFile("crop_dir", "").apply { delete(); mkdirs() }
        try {
            val imgFile = PersistenceService.customImageFile(tempDir, forDrawer = false)
            val bmp = android.graphics.Bitmap.createBitmap(100, 100, android.graphics.Bitmap.Config.ARGB_8888)
            imgFile.outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 80, it) }

            val extreme = BackgroundCropSettings(scale = 4.5, offsetX = 1.5, offsetY = -1.5)
            val layout = io.github.almightymutsum1.torrdeck.core.model.BackgroundImageLayout(
                containerSize = io.github.almightymutsum1.torrdeck.core.model.LayoutSize(390.0, 844.0),
                imageSize = io.github.almightymutsum1.torrdeck.core.model.LayoutSize(100.0, 100.0),
                crop = extreme
            )
            // Layout clamps scale to [1.0, 4.0] and normalized offsets to [-1.0, 1.0]
            assertEquals(layout.maxOffset.width, layout.appliedOffset.width, 0.01)
            assertEquals(-layout.maxOffset.height, layout.appliedOffset.height, 0.01)

            val state = ComposeE2ERule.createTestAppState(
                customImagesDir = tempDir,
                settings = GlobalSettings(
                    agreedPrivacyPolicy = true,
                    backgroundMode = BackgroundMode.CUSTOM_IMAGE,
                    hasCustomBackgroundImage = true,
                    backgroundCrop = BackgroundCropSettings(scale = 2.0, offsetX = 0.0, offsetY = 0.0)
                )
            )
            ComposeE2ERule.setThemedContent(composeRule, state) {
                ThemeSettingsScreen(appState = state)
            }
            composeRule.onNodeWithTag("theme_crop_main_bg").performScrollTo().performClick()
            composeRule.onNodeWithTag("background_cropper_sheet").assertIsDisplayed()
            composeRule.onNodeWithTag("cropper_apply_button").performClick()
            composeRule.waitForIdle()
            assertTrue(state.settings.backgroundCrop.scale in 1.0..4.0)
            assertTrue(state.settings.backgroundCrop.offsetX in -1.0..1.0)
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    @Config(sdk = [35], qualifiers = ComposeE2ERule.PHONE_QUALIFIER)
    fun f19_t2_05_appLogsScreenRedactsSecretsInUiListAndCopiedExport() {
        val state = ComposeE2ERule.createTestAppState()
        AppLogger.shared.clear()
        AppLogger.shared.error("Sync", "Failed at https://pt.org/ann?passkey=secret123456")

        ComposeE2ERule.setThemedContent(composeRule, state) {
            AppLogsScreen(appState = state)
        }

        composeRule.onNodeWithText("passkey=sec***56", substring = true).assertIsDisplayed()
        assertEquals(LogSeverity.ERROR, AppLogger.shared.entries.first().severity)
        assertFalse(AppLogger.shared.formattedText().contains("secret123456"))
    }
}

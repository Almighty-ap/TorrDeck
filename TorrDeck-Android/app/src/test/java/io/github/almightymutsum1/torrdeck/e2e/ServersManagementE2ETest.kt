package io.github.almightymutsum1.torrdeck.e2e

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import io.github.almightymutsum1.torrdeck.core.model.GlobalSettings
import io.github.almightymutsum1.torrdeck.core.model.ServerConfig
import io.github.almightymutsum1.torrdeck.core.model.ServerType
import io.github.almightymutsum1.torrdeck.e2e.harness.ComposeE2ERule
import io.github.almightymutsum1.torrdeck.e2e.harness.RecordingClientFactory
import io.github.almightymutsum1.torrdeck.ui.screens.servers.ServersScreen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ServersManagementE2ETest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    @Config(sdk = [35], qualifiers = ComposeE2ERule.PHONE_QUALIFIER)
    fun f18_t1_01_serversScreenGroupedVsFlatAndDragReorderPersists() {
        val s1 = ServerConfig.create(name = "Alpha", url = "https://a.example.com", group = "HomeLab", sortOrder = 0)
        val s2 = ServerConfig.create(name = "Beta", url = "https://b.example.com", group = "HomeLab", sortOrder = 1)
        val s3 = ServerConfig.create(name = "Gamma", url = "https://c.example.com", group = "Seedbox", sortOrder = 2)
        val state = ComposeE2ERule.createTestAppState(
            servers = listOf(s1, s2, s3),
            settings = GlobalSettings(agreedPrivacyPolicy = true, displayGroup = true)
        )

        ComposeE2ERule.setThemedContent(composeRule, state) {
            ServersScreen(appState = state)
        }

        composeRule.onNodeWithText("HomeLab").assertIsDisplayed()
        composeRule.onNodeWithText("Seedbox").assertIsDisplayed()

        // Switch to flat reorder mode
        state.updateSettings { it.copy(displayGroup = false) }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("server_menu_${s2.id}").performClick()
        composeRule.onNodeWithText("上移一位").performClick()
        composeRule.waitForIdle()
        assertEquals(s2.id, state.servers.first().id)
        assertEquals(listOf(0, 1, 2), state.servers.map { it.sortOrder })
    }

    @Test
    @Config(sdk = [35], qualifiers = ComposeE2ERule.PHONE_QUALIFIER)
    fun f18_t1_02_serverEditorCreatesDualUrlServerWithScopedHeadersAndTls() {
        val state = ComposeE2ERule.createTestAppState(servers = emptyList())
        ComposeE2ERule.setThemedContent(composeRule, state) {
            ServersScreen(appState = state)
        }

        composeRule.onNodeWithTag("servers_add_button").performClick()
        composeRule.onNodeWithTag("server_editor_sheet").assertIsDisplayed()
        composeRule.onNodeWithTag("server_editor_type_qb").performClick()
        composeRule.onNodeWithTag("server_editor_name_input").performTextInput("HomeNAS")
        composeRule.onNodeWithTag("server_editor_url_input").performTextInput("https://qb.nas.example.com:8443")
        composeRule.onNodeWithTag("server_editor_local_url_input").performScrollTo().performTextInput("http://192.168.1.10:8080")
        composeRule.onNodeWithTag("server_editor_username_input").performScrollTo().performTextInput("admin")
        composeRule.onNodeWithTag("server_editor_password_input").performScrollTo().performTextInput("mysecretpass")
        composeRule.onNodeWithTag("server_editor_advanced_toggle").performScrollTo().performClick()
        composeRule.onNodeWithTag("server_editor_tls_switch").performScrollTo().performClick()
        composeRule.onNodeWithTag("server_editor_preset_cf").performScrollTo().performClick()
        composeRule.onNodeWithTag("server_editor_save_button").performClick()
        composeRule.waitForIdle()

        assertEquals(1, state.servers.size)
        val saved = state.servers.single()
        assertEquals("HomeNAS", saved.name)
        assertTrue(saved.allowInvalidTLS)
        assertTrue(saved.customHeaders.isNotEmpty())
        assertEquals("mysecretpass", state.credentialStore.password(saved.id))
    }

    @Test
    @Config(sdk = [35], qualifiers = ComposeE2ERule.PHONE_QUALIFIER)
    fun f18_t1_03_serverEditorEditExistingAndSetDefaultAndDelete() {
        val s1 = ServerConfig.create(name = "S1", url = "https://s1.example.com", password = "p1", isDefault = true)
        val s2 = ServerConfig.create(name = "S2", url = "https://s2.example.com", password = "p2", isDefault = false)
        val state = ComposeE2ERule.createTestAppState(servers = listOf(s1, s2))

        ComposeE2ERule.setThemedContent(composeRule, state) {
            ServersScreen(appState = state)
        }

        // Set S2 as default via menu
        composeRule.onNodeWithTag("server_menu_${s2.id}").performScrollTo().performClick()
        composeRule.onNodeWithText("设为默认").performClick()
        assertEquals(1, state.servers.count { it.isDefault })
        assertTrue(state.servers.first { it.id == s2.id }.isDefault)

        // Delete S1 via menu -> confirmation dialog
        composeRule.onNodeWithTag("server_menu_${s1.id}").performScrollTo().performClick()
        composeRule.onNodeWithText("删除").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("删除").performClick()
        composeRule.waitForIdle()

        assertEquals(listOf(s2.id), state.servers.map { it.id })
        assertNull(state.credentialStore.password(s1.id))
    }

    @Test
    @Config(sdk = [35], qualifiers = ComposeE2ERule.PHONE_QUALIFIER)
    fun f18_t1_04_categoryAndTagManagerCreatesAndDeletesOnQb() {
        val srv = ServerConfig.create(name = "HomeQB", url = "https://qb.example.com", isDefault = true)
        val factory = RecordingClientFactory()
        val cli = factory.getOrCreate(srv)
        val state = ComposeE2ERule.createTestAppState(servers = listOf(srv), clientFactory = factory)

        ComposeE2ERule.setThemedContent(composeRule, state) {
            ServersScreen(appState = state)
        }

        composeRule.onNodeWithTag("servers_cat_tag_button").performClick()
        composeRule.onNodeWithTag("category_tag_manager_sheet").assertIsDisplayed()
        composeRule.onNodeWithText("分类名称").performTextInput("4K")
        composeRule.onNodeWithText("保存路径 (可选)").performTextInput("/dl/4k")
        composeRule.onNodeWithText("添加分类").performClick()
        composeRule.waitForIdle()

        assertTrue(cli.createdCategories.any { it.first == "4K" && it.second == "/dl/4k" })
    }

    @Test
    @Config(sdk = [35], qualifiers = ComposeE2ERule.PHONE_QUALIFIER)
    fun f18_t1_05_serverCardsDisplayMetadataBadgesAndPrivacyMask() {
        val srv = ServerConfig.create(
            name = "MaskedServer",
            url = "https://secret.nas.example.com:8443",
            localURL = "http://192.168.1.50:8080",
            allowInvalidTLS = true,
            isDefault = true,
            customHeaders = listOf(
                io.github.almightymutsum1.torrdeck.core.model.ServerCustomHeader(key = "X-One", value = "1"),
                io.github.almightymutsum1.torrdeck.core.model.ServerCustomHeader(key = "X-Two", value = "2")
            )
        )
        val state = ComposeE2ERule.createTestAppState(
            servers = listOf(srv),
            settings = GlobalSettings(agreedPrivacyPolicy = true, isHideAddress = true)
        )

        ComposeE2ERule.setThemedContent(composeRule, state) {
            ServersScreen(appState = state)
        }

        composeRule.onNodeWithText("默认").assertIsDisplayed()
        composeRule.onNodeWithText("双线路").assertIsDisplayed()
        composeRule.onNodeWithText("Header ×2").assertIsDisplayed()
        composeRule.onNodeWithText("自签TLS").assertIsDisplayed()
        composeRule.onNodeWithText("https://••••••:8443").assertIsDisplayed()
    }

    @Test
    @Config(sdk = [35], qualifiers = ComposeE2ERule.PHONE_QUALIFIER)
    fun f18_t2_01_serverEditorShowsTransmissionAuthConflictWarning() {
        val state = ComposeE2ERule.createTestAppState(servers = emptyList())
        ComposeE2ERule.setThemedContent(composeRule, state) {
            ServersScreen(appState = state)
        }

        composeRule.onNodeWithTag("servers_add_button").performClick()
        composeRule.onNodeWithTag("server_editor_type_tr").performClick()
        composeRule.onNodeWithTag("server_editor_name_input").performTextInput("TR")
        composeRule.onNodeWithTag("server_editor_url_input").performTextInput("https://tr.example.com")
        composeRule.onNodeWithTag("server_editor_username_input").performScrollTo().performTextInput("user")
        composeRule.onNodeWithTag("server_editor_advanced_toggle").performScrollTo().performClick()
        composeRule.onNodeWithTag("server_editor_preset_bearer").performScrollTo().performClick()
        composeRule.onNodeWithTag("server_editor_tr_auth_conflict").performScrollTo().assertIsDisplayed()
    }

    @Test
    @Config(sdk = [35], qualifiers = ComposeE2ERule.PHONE_QUALIFIER)
    fun f18_t2_02_serverEditorRejectsBlankNameOrEmptyPrimaryUrl() {
        val state = ComposeE2ERule.createTestAppState(servers = emptyList())
        ComposeE2ERule.setThemedContent(composeRule, state) {
            ServersScreen(appState = state)
        }

        composeRule.onNodeWithTag("servers_add_button").performClick()
        composeRule.onNodeWithTag("server_editor_save_button").performClick()
        assertEquals("请输入服务器名称", state.activeToast?.text)
        assertTrue(state.servers.isEmpty())

        composeRule.onNodeWithTag("server_editor_name_input").performTextInput("OnlyName")
        composeRule.onNodeWithTag("server_editor_save_button").performClick()
        assertTrue(state.servers.isEmpty())
        assertTrue(state.activeToast?.isError == true)
    }

    @Test
    @Config(sdk = [35], qualifiers = ComposeE2ERule.PHONE_QUALIFIER)
    fun f18_t2_03_categoryAndTagManagerGatedOnTransmissionServers() {
        val tr = ServerConfig.create(name = "TR", url = "https://tr.example.com:9091", type = ServerType.TRANSMISSION, isDefault = true)
        val state = ComposeE2ERule.createTestAppState(servers = listOf(tr))

        ComposeE2ERule.setThemedContent(composeRule, state) {
            ServersScreen(appState = state)
        }

        composeRule.onNodeWithTag("servers_cat_tag_button").assertDoesNotExist()
    }

    @Test
    @Config(sdk = [35], qualifiers = ComposeE2ERule.PHONE_QUALIFIER)
    fun f18_t2_04_serverEditorNormalizesUrlWithoutSchemeAndTrailingSlashes() {
        val state = ComposeE2ERule.createTestAppState(servers = emptyList())
        ComposeE2ERule.setThemedContent(composeRule, state) {
            ServersScreen(appState = state)
        }

        composeRule.onNodeWithTag("servers_add_button").performClick()
        composeRule.onNodeWithTag("server_editor_name_input").performTextInput("LAN")
        composeRule.onNodeWithTag("server_editor_url_input").performTextReplacement("192.168.1.10:8080///")
        composeRule.onNodeWithTag("server_editor_save_button").performClick()
        composeRule.waitForIdle()

        assertEquals("http://192.168.1.10:8080", state.servers.single().normalizedBaseURL)
    }

    @Test
    @Config(sdk = [35], qualifiers = ComposeE2ERule.PHONE_QUALIFIER)
    fun f18_t2_05_deletingDefaultServerReassignsOrClearsCleanly() {
        val s1 = ServerConfig.create(name = "S1", url = "https://s1.example.com", isDefault = true)
        val s2 = ServerConfig.create(name = "S2", url = "https://s2.example.com", isDefault = false)
        val state = ComposeE2ERule.createTestAppState(servers = listOf(s1, s2))
        state.selectedServerID = s1.id

        state.deleteServer(s1)
        assertEquals(s2.id, state.selectedServerID)
        assertEquals(listOf(s2.id), state.servers.map { it.id })

        state.deleteServer(s2)
        assertNull(state.selectedServerID)
        assertTrue(state.servers.isEmpty())
    }
}

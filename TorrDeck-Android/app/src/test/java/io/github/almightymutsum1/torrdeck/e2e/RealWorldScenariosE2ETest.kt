package io.github.almightymutsum1.torrdeck.e2e

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.longClick
import io.github.almightymutsum1.torrdeck.core.engine.AppLogger
import io.github.almightymutsum1.torrdeck.core.engine.TorrentRowGestureStateMachine
import io.github.almightymutsum1.torrdeck.core.engine.TrackerIssueCategory
import io.github.almightymutsum1.torrdeck.core.engine.TrackerScanMode
import io.github.almightymutsum1.torrdeck.core.engine.WidgetSnapshotBuilder
import io.github.almightymutsum1.torrdeck.core.model.AppThemeMode
import io.github.almightymutsum1.torrdeck.core.model.BackgroundCropSettings
import io.github.almightymutsum1.torrdeck.core.model.BackgroundImageLayout
import io.github.almightymutsum1.torrdeck.core.model.BackgroundMode
import io.github.almightymutsum1.torrdeck.core.model.ClipboardSniffMode
import io.github.almightymutsum1.torrdeck.core.model.GlobalSettings
import io.github.almightymutsum1.torrdeck.core.model.HeaderScope
import io.github.almightymutsum1.torrdeck.core.model.LayoutSize
import io.github.almightymutsum1.torrdeck.core.model.ServerConfig
import io.github.almightymutsum1.torrdeck.core.model.ServerConnectionState
import io.github.almightymutsum1.torrdeck.core.model.ServerCustomHeader
import io.github.almightymutsum1.torrdeck.core.model.ServerEndpointRoute
import io.github.almightymutsum1.torrdeck.core.model.ServerTransferState
import io.github.almightymutsum1.torrdeck.core.model.ServerType
import io.github.almightymutsum1.torrdeck.core.model.TorrentFileEntry
import io.github.almightymutsum1.torrdeck.core.model.TorrentPeer
import io.github.almightymutsum1.torrdeck.core.model.TorrentTracker
import io.github.almightymutsum1.torrdeck.core.model.TorrentUnifiedState
import io.github.almightymutsum1.torrdeck.core.network.IPGeoService
import io.github.almightymutsum1.torrdeck.core.network.QBittorrentClient
import io.github.almightymutsum1.torrdeck.core.network.TorrentClientError
import io.github.almightymutsum1.torrdeck.core.security.InMemoryCredentialStore
import io.github.almightymutsum1.torrdeck.core.security.InMemoryKeyValueStorage
import io.github.almightymutsum1.torrdeck.core.security.PersistenceService
import io.github.almightymutsum1.torrdeck.core.security.WidgetDataStore
import io.github.almightymutsum1.torrdeck.e2e.harness.ComposeE2ERule
import io.github.almightymutsum1.torrdeck.e2e.harness.DualRouteTestServerPair
import io.github.almightymutsum1.torrdeck.e2e.harness.FakeClock
import io.github.almightymutsum1.torrdeck.e2e.harness.FakeNetworkPathProvider
import io.github.almightymutsum1.torrdeck.e2e.harness.MockIPGeoDispatcher
import io.github.almightymutsum1.torrdeck.e2e.harness.MockQBittorrentDispatcher
import io.github.almightymutsum1.torrdeck.e2e.harness.RecordingClientFactory
import io.github.almightymutsum1.torrdeck.ui.screens.diagnostics.TrackerDiagnosticsScreen
import io.github.almightymutsum1.torrdeck.ui.screens.settings.AppLogsScreen
import io.github.almightymutsum1.torrdeck.ui.screens.settings.QbLogsScreen
import io.github.almightymutsum1.torrdeck.ui.screens.settings.ThemeSettingsScreen
import io.github.almightymutsum1.torrdeck.ui.screens.torrents.TorrentDetailScreen
import io.github.almightymutsum1.torrdeck.ui.screens.torrents.TorrentsDashboardScreen
import io.github.almightymutsum1.torrdeck.ui.viewmodel.ClipboardPromptState
import io.github.almightymutsum1.torrdeck.ui.viewmodel.GeoLookupService
import io.github.almightymutsum1.torrdeck.ui.viewmodel.RootDestination
import io.github.almightymutsum1.torrdeck.widget.WidgetRefreshRunner
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.net.InetAddress
import java.net.SocketTimeoutException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RealWorldScenariosE2ETest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    @Config(sdk = [35], qualifiers = ComposeE2ERule.PHONE_QUALIFIER)
    fun s01_firstLaunchOnboardingPrivacyGateAndLegacyIosMigration() {
        val state = ComposeE2ERule.createTestAppState(
            settings = GlobalSettings(agreedPrivacyPolicy = false)
        )
        ComposeE2ERule.setShellContent(composeRule, state, widthDp = 390, heightDp = 844)

        composeRule.onNodeWithTag("privacy_policy_sheet").assertIsDisplayed()
        composeRule.onNodeWithTag("privacy_agree_button").performClick()
        assertTrue(state.settings.agreedPrivacyPolicy)

        val legacyJson = ComposeE2ERule.loadFixtureText("ios_backup_legacy_v0.json")
        assertTrue(state.importBackupJson(legacyJson).isSuccess)
        assertEquals(0.85, state.settings.drawerBackgroundAlpha, 0.001)
        assertEquals(BackgroundMode.DEFAULT_GLASS, state.settings.backgroundMode)
        val migrated = state.servers.single()
        assertEquals("默认分组", migrated.group)
        assertEquals("legacy-plaintext-password", state.credentialStore.password(migrated.id))
        assertFalse(state.storage.getString("torrdeck.saved_servers_v1").orEmpty().contains("legacy-plaintext-password"))

        composeRule.onNodeWithTag("nav_tab_settings").performClick()
        composeRule.onNodeWithTag("settings_hub_servers_row").performClick()
        composeRule.onNodeWithText("Legacy-qB").assertIsDisplayed()
    }

    @Test
    fun s02_dualEndpointLanToWanFailoverScopedHeadersAnd403Guard() = runTest {
        val pair = DualRouteTestServerPair()
        val remoteDisp = MockQBittorrentDispatcher(issuedSid = "wanSid")
        pair.remoteServer.dispatcher = remoteDisp
        pair.localServer.dispatcher = MockQBittorrentDispatcher().apply {
            loginBehavior = MockQBittorrentDispatcher.LoginBehavior.FORBIDDEN_403
        }
        pair.start()
        try {
            val srv = ServerConfig.create(
                name = "DualNAS",
                url = "https://qb.nas.example.com:8443",
                localURL = "http://192.168.1.10:8080",
                preferLocalURL = true,
                username = "admin",
                password = "secret",
                customHeaders = listOf(
                    ServerCustomHeader(key = "Cookie", value = "proxy_auth=ok", isSensitive = true, scope = HeaderScope.REMOTE_ONLY),
                    ServerCustomHeader(key = "X-Lan-Only", value = "lan", scope = HeaderScope.LOCAL_ONLY)
                )
            )
            // Fail LAN with timeout -> failover to WAN + merge Cookie
            val failClient = QBittorrentClient(
                srv,
                FakeNetworkPathProvider(pathGeneration = 1L),
                pair.buildOfflineHttpClient(failingHosts = mapOf("192.168.1.10" to { SocketTimeoutException("timeout") }))
            )
            val sync = failClient.syncMaindata(reset = true)
            assertEquals(ServerEndpointRoute.REMOTE, sync.activeRoute)
            assertEquals("proxy_auth=ok; SID=wanSid-1", remoteDisp.recordedHeadersByPath["/api/v2/sync/maindata"]?.get("Cookie"))

            // 403 on LAN never touches remoteServer
            val beforeRemote = pair.remoteServer.requestCount
            val guardClient = QBittorrentClient(srv, FakeNetworkPathProvider(), pair.buildOfflineHttpClient())
            try {
                guardClient.testConnection()
                fail("Expected AuthenticationFailed on 403")
            } catch (_: TorrentClientError.AuthenticationFailed) {
                assertEquals(beforeRemote, pair.remoteServer.requestCount)
            }
        } finally {
            pair.close()
        }
    }

    @Test
    @Config(sdk = [35], qualifiers = ComposeE2ERule.PHONE_QUALIFIER)
    fun s03_torrentLifecycleDetail4TabInspectionFileTreePriorityAndExport() {
        val ip9 = MockWebServer()
        val vv = MockWebServer()
        val loopback = InetAddress.getByAddress("127.0.0.1", byteArrayOf(127, 0, 0, 1))
        ip9.start(loopback, 0)
        vv.start(loopback, 0)
        try {
            ip9.dispatcher = MockIPGeoDispatcher()
            val geoSvc = IPGeoService(
                httpClient = DualRouteTestServerPair.offlineRoutingClient(
                    routes = mapOf("ip9.com.cn" to ip9, "ipwho.is" to vv)
                )
            )
            val srv = ServerConfig.create(name = "HomeQB", url = "https://qb.example.com", isDefault = true)
            val t1 = ComposeE2ERule.makeTorrent(serverID = srv.id, hash = "h1", name = "Ubuntu.24.04.iso")
            val factory = RecordingClientFactory()
            val cli = factory.getOrCreate(srv).apply {
                torrents = listOf(t1)
                peersByHash[t1.hash] = listOf(
                    TorrentPeer("127.0.0.1", 6881, "qB", "D", 1.0, 0L, 0L, 0L, 0L, 1.0, "", "", "BT"),
                    TorrentPeer("114.114.114.114", 51413, "TR", "U", 0.5, 0L, 100L, 0L, 100L, 0.5, "", "", "BT")
                )
                filesByHash[t1.hash] = listOf(
                    TorrentFileEntry(0, "Folder/fileA.mkv", 500_000L, 1.0, 1, true, 1.0),
                    TorrentFileEntry(1, "Folder/fileB.mkv", 500_000L, 0.0, 0, false, 1.0)
                )
            }
            val state = ComposeE2ERule.createTestAppState(
                servers = listOf(srv),
                clientFactory = factory,
                geoLookupService = GeoLookupService { geoSvc.lookup(it) }
            )
            state.torrentsByServer = mapOf(srv.id to listOf(t1))

            ComposeE2ERule.setThemedContent(composeRule, state) {
                TorrentDetailScreen(appState = state, torrentId = t1.id, onBack = {})
            }
            composeRule.onNodeWithTag("detail_general_tab").performScrollTo()
            composeRule.onNodeWithTag("detail_tab_2").performClick()
            composeRule.waitUntil(timeoutMillis = 5_000L) {
                runCatching {
                    composeRule.onNodeWithText("南京市", substring = true).assertIsDisplayed()
                    true
                }.getOrDefault(false)
            }
            composeRule.onNodeWithText("内网节点", substring = true).assertIsDisplayed()
            composeRule.onNodeWithText("南京市", substring = true).assertIsDisplayed()
            composeRule.onNodeWithTag("ban_peer_button_114.114.114.114").performClick()
            composeRule.onNodeWithText("确认禁止").performClick()
            assertEquals(listOf("114.114.114.114:51413"), cli.bannedPeers)

            composeRule.onNodeWithTag("detail_tab_3").performClick()
            composeRule.onNodeWithTag("file_checkbox_dir:Folder").performClick()
            assertEquals(listOf(0, 1), cli.filePriorityCalls.single().first.sorted())
        } finally {
            runCatching { ip9.shutdown() }
            runCatching { vv.shutdown() }
        }
    }

    @Test
    @Config(sdk = [35], qualifiers = ComposeE2ERule.PHONE_QUALIFIER)
    fun s04_gestureStateMachineMultiSelectAndCrossSeedSafeDelete() {
        val gsm = TorrentRowGestureStateMachine()
        gsm.begin(at = 0.0, isRowOpened = false, hasAnyOpenSwipe = false, isListScrolling = false, isMultiSelectMode = false)
        assertTrue(gsm.update(dx = -84.0, dy = 0.0, at = 0.1).isHorizontalSwipe)
        gsm.begin(at = 0.2, isRowOpened = true, hasAnyOpenSwipe = true, isListScrolling = false, isMultiSelectMode = true)
        assertFalse(gsm.update(dx = -84.0, dy = 0.0, at = 0.3).isHorizontalSwipe)

        val srv = ServerConfig.create(name = "HomeQB", url = "https://qb.example.com", isDefault = true)
        val movieA = ComposeE2ERule.makeTorrent(serverID = srv.id, hash = "m1", name = "Movie.mkv", contentPath = "/dl/Movie.mkv")
        val moviePeer = ComposeE2ERule.makeTorrent(serverID = srv.id, hash = "m2", name = "Movie.mkv", contentPath = "/dl/Movie.mkv", tracker = "https://b.org/ann")
        val unique = ComposeE2ERule.makeTorrent(serverID = srv.id, hash = "u1", name = "Other.iso", contentPath = "/dl/Other.iso")
        val factory = RecordingClientFactory()
        val cli = factory.getOrCreate(srv).apply { torrents = listOf(movieA, moviePeer, unique) }

        val state = ComposeE2ERule.createTestAppState(
            servers = listOf(srv),
            settings = GlobalSettings(agreedPrivacyPolicy = true, deleteDataIfNotCrossSeed = true, deleteDefaultCrossSeed = false, reannounceBeforeDelete = true),
            clientFactory = factory
        )
        state.torrentsByServer = mapOf(srv.id to listOf(movieA, moviePeer, unique))

        ComposeE2ERule.setThemedContent(composeRule, state) {
            TorrentsDashboardScreen(appState = state)
        }
        composeRule.onNodeWithTag("torrents_lazy_column").performScrollToNode(
            androidx.compose.ui.test.hasTestTag("torrent_swipe_row_${movieA.id}")
        )
        composeRule.onNodeWithTag("torrent_swipe_row_${movieA.id}").performTouchInput { longClick() }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("torrents_lazy_column").performScrollToNode(
            androidx.compose.ui.test.hasTestTag("torrent_swipe_row_${unique.id}")
        )
        composeRule.onNodeWithTag("torrent_swipe_row_${unique.id}").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("batch_action_删除").performClick()
        composeRule.waitUntil(timeoutMillis = 3000L) {
            composeRule.onAllNodes(androidx.compose.ui.test.hasTestTag("sheet_batch_delete_confirm")).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("batch_delete_files_switch").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("sheet_batch_delete_confirm").performClick()
        composeRule.waitUntil(timeoutMillis = 3000L) {
            cli.deletedWithFilesHashes.isNotEmpty() || cli.deletedTorrentOnlyHashes.isNotEmpty()
        }

        assertEquals(setOf("m1", "u1"), cli.reannouncedHashes.toSet())
        assertEquals(listOf("u1"), cli.deletedWithFilesHashes)
        assertEquals(listOf("m1"), cli.deletedTorrentOnlyHashes)
    }

    @Test
    @Config(sdk = [35], qualifiers = ComposeE2ERule.PHONE_QUALIFIER)
    fun s05_transmissionDiagnosticsUnregisteredRescueAndPasskeyRewrite() = runTest {
        val tr = ServerConfig.create(name = "Seedbox-TR", url = "https://tr.example.com:9091", type = ServerType.TRANSMISSION, isDefault = true)
        val tLocal = ComposeE2ERule.makeTorrent(serverID = tr.id, serverType = ServerType.TRANSMISSION, trNumericID = 1, hash = "loc1", state = TorrentUnifiedState.ERROR, rawState = "tr_local_error_0", errorString = "No space")
        val tUnreg = ComposeE2ERule.makeTorrent(serverID = tr.id, serverType = ServerType.TRANSMISSION, trNumericID = 2, hash = "unreg1", name = "Dead.Release.mkv", state = TorrentUnifiedState.ERROR, rawState = "tr_tracker_error_6", errorString = "Unregistered torrent")
        val factory = RecordingClientFactory()
        val cli = factory.getOrCreate(tr).apply {
            torrents = listOf(tLocal, tUnreg)
            trackersByHash["loc1"] = emptyList()
            trackersByHash["unreg1"] = listOf(
                TorrentTracker(trId = 0, url = "https://old.org/announce?passkey=1234567890abcdef", status = 4, tier = 0, numPeers = 0, numSeeds = 0, numLeeches = 0, numDownloaded = 0, msg = "Unregistered")
            )
        }
        val state = ComposeE2ERule.createTestAppState(servers = listOf(tr), clientFactory = factory)
        state.refreshAllServers(reset = true)
        state.startTrackerDiagnosticsScan(TrackerScanMode.FULL_DEEP)

        assertEquals(TrackerIssueCategory.LOCAL_ERROR, state.diagnosedIssueByTorrentID[tLocal.id]?.primaryCategory)
        assertEquals(TrackerIssueCategory.UNREGISTERED, state.diagnosedIssueByTorrentID[tUnreg.id]?.primaryCategory)

        ComposeE2ERule.setThemedContent(composeRule, state) {
            TrackerDiagnosticsScreen(appState = state)
        }
        composeRule.onNodeWithTag("diag_quick_filter_detail_button").performClick()
        composeRule.waitUntil(timeoutMillis = 3000L) {
            composeRule.onAllNodes(androidx.compose.ui.test.hasTestTag("diag_detail_rewrite_button")).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("diag_detail_rewrite_button").performClick()
        composeRule.waitUntil(timeoutMillis = 3000L) {
            composeRule.onAllNodes(androidx.compose.ui.test.hasTestTag("diag_rewrite_mode_replacePasskey")).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("diag_rewrite_mode_replacePasskey").performClick()
        composeRule.onNodeWithTag("diag_rewrite_new_passkey_input").performTextInput("freshkey99999999")
        composeRule.waitUntil(timeoutMillis = 3000L) {
            composeRule.onAllNodes(hasTestTag("diag_rewrite_confirm_button") and isEnabled()).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("diag_rewrite_confirm_button").performClick()
        composeRule.waitUntil(timeoutMillis = 3000L) {
            cli.editedTrackers.any { it.third.contains("freshkey99999999") }
        }
        assertTrue(cli.editedTrackers.any { it.third.contains("freshkey99999999") })
    }

    @Test
    fun s06_largeScaleFastScanAndCrossSeedCleanup() = runTest {
        val srv = ServerConfig.create(name = "BigNAS", url = "https://qb.example.com", isDefault = true)
        val factory = RecordingClientFactory()
        val cli = factory.getOrCreate(srv)
        val pool = mutableListOf<io.github.almightymutsum1.torrdeck.core.model.TorrentItem>()
        for (i in 1..150) {
            val t = ComposeE2ERule.makeTorrent(serverID = srv.id, hash = "iso$i", name = "Iso.$i", state = TorrentUnifiedState.ERROR, contentPath = "/dl/iso/$i", errorString = "Unregistered")
            pool.add(t)
            cli.trackersByHash[t.hash] = listOf(TorrentTracker(url = "https://bad.org/ann", status = 4, tier = 0, numPeers = 0, numSeeds = 0, numLeeches = 0, numDownloaded = 0, msg = "Unregistered"))
        }
        for (i in 1..250) {
            val bad = ComposeE2ERule.makeTorrent(serverID = srv.id, hash = "bad_cs$i", name = "CS.$i", state = TorrentUnifiedState.ERROR, contentPath = "/dl/cs/$i", errorString = "Unregistered")
            val k1 = ComposeE2ERule.makeTorrent(serverID = srv.id, hash = "keep1_$i", name = "CS.$i", state = TorrentUnifiedState.UPLOADING, contentPath = "/dl/cs/$i")
            val k2 = ComposeE2ERule.makeTorrent(serverID = srv.id, hash = "keep2_$i", name = "CS.$i", state = TorrentUnifiedState.UPLOADING, contentPath = "/dl/cs/$i")
            pool.addAll(listOf(bad, k1, k2))
            cli.trackersByHash[bad.hash] = listOf(TorrentTracker(url = "https://bad.org/ann", status = 4, tier = 0, numPeers = 0, numSeeds = 0, numLeeches = 0, numDownloaded = 0, msg = "Unregistered"))
            cli.trackersByHash[k1.hash] = listOf(TorrentTracker(url = "https://ok.org/ann", status = 2, tier = 0, numPeers = 1, numSeeds = 1, numLeeches = 0, numDownloaded = 0, msg = "Working"))
            cli.trackersByHash[k2.hash] = cli.trackersByHash[k1.hash]!!
        }
        for (i in 1..300) {
            val h = ComposeE2ERule.makeTorrent(serverID = srv.id, hash = "ok$i", name = "Ok.$i", state = TorrentUnifiedState.UPLOADING, contentPath = "/dl/ok/$i")
            pool.add(h)
        }
        assertEquals(1200, pool.size)
        cli.torrents = pool

        val state = ComposeE2ERule.createTestAppState(servers = listOf(srv), clientFactory = factory)
        state.refreshAllServers(reset = true)
        state.startTrackerDiagnosticsScan(TrackerScanMode.SMART_FAST)

        val unregItems = state.trackerDiagnosticSummary?.issueGroups?.firstOrNull { it.category == TrackerIssueCategory.UNREGISTERED }?.items.orEmpty()
        assertEquals(400, unregItems.size)
        state.deleteDiagnosticTorrentsSafely(unregItems.map { it.torrent }, deleteFiles = true, deleteCrossSeed = false)
        assertEquals(150, cli.deletedWithFilesHashes.size)
        assertEquals(250, cli.deletedTorrentOnlyHashes.size)
        assertEquals(800, cli.torrents.size)
    }

    @Test
    fun s07_clipboardSniffingModesAndExternalMagnetAndTorrentIntents() {
        val srv = ServerConfig.create(name = "qB", url = "https://qb.example.com", isDefault = true)
        val state = ComposeE2ERule.createTestAppState(
            servers = listOf(srv),
            settings = GlobalSettings(agreedPrivacyPolicy = true, clipboardSniffMode = ClipboardSniffMode.SILENT_BANNER)
        )
        var readCalled = false
        state.checkClipboardOnForeground(changeToken = 1, hasPotentialContent = true, readText = { readCalled = true; "" })
        assertFalse(readCalled)
        assertTrue(state.pendingClipboardPrompt is ClipboardPromptState.SilentChange)
        state.handleClipboardPastedText("0123456789abcdef0123456789abcdef01234567")
        assertTrue(state.showAddTorrentSheet)

        state.showAddTorrentSheet = false
        val sample = ComposeE2ERule.loadFixtureBytes("sample_ubuntu.torrent")
        state.handleIncomingUri("content://media/sample_ubuntu.torrent") { "sample_ubuntu.torrent" to sample }
        assertTrue(state.showAddTorrentSheet)
        assertEquals("sample_ubuntu.torrent", state.pendingTorrentFiles.single().filename)
    }

    @Test
    @Config(sdk = [35], qualifiers = ComposeE2ERule.PHONE_QUALIFIER)
    fun s08_liquidGlassThemeCustomizationWallpaperCropAndAdaptiveLayout() {
        val crop = BackgroundCropSettings(scale = 2.0, offsetX = -0.5, offsetY = 0.0)
        val layout = BackgroundImageLayout(LayoutSize(390.0, 844.0), LayoutSize(1080.0, 1920.0), crop)
        assertEquals(-0.5 * layout.maxOffset.width, layout.appliedOffset.width, 0.01)

        val state = ComposeE2ERule.createTestAppState(
            settings = GlobalSettings(
                agreedPrivacyPolicy = true,
                customThemeModeIndex = AppThemeMode.DARK.rawValue,
                themeAccentHex = "#30D158",
                backgroundMode = BackgroundMode.CUSTOM_IMAGE,
                backgroundCrop = crop
            )
        )
        ComposeE2ERule.setThemedContent(composeRule, state, widthDp = 390, heightDp = 844) {
            ThemeSettingsScreen(appState = state)
        }
        composeRule.onNodeWithTag("screen_theme").assertIsDisplayed()
        composeRule.onNodeWithTag("theme_accent_#30D158").assertIsDisplayed()
    }

    @Test
    fun s09_crossPlatformIosBackupSanitizedExportAndLosslessReImport() {
        val fullJson = ComposeE2ERule.loadFixtureText("ios_backup_full_with_secrets.json")
        val stateA = ComposeE2ERule.createTestAppState()
        assertTrue(stateA.importBackupJson(fullJson).isSuccess)
        val firstPass = stateA.credentialStore.password(stateA.servers.first().id)
        assertFalse(firstPass.isNullOrEmpty())

        val sanitized = stateA.exportBackupJson(includeSecrets = false)
        assertFalse(sanitized.contains(firstPass!!))

        val stateB = ComposeE2ERule.createTestAppState()
        assertTrue(stateB.importBackupJson(ComposeE2ERule.loadFixtureText("ios_backup_sanitized.json")).isSuccess)
        assertEquals(stateA.servers.size, stateB.servers.size)
        assertEquals(stateA.settings.pollingIntervalSeconds, stateB.settings.pollingIntervalSeconds, 0.01)
    }

    @Test
    fun s10_homeScreenWidgetsSyncOfflineClampingSwitchAndDeepLinks() = runTest {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val s1 = ServerConfig.create(id = "11111111-1111-1111-1111-111111111111", name = "Online1", url = "https://o1.example.com", isDefault = true)
        val s2 = ServerConfig.create(id = "22222222-2222-2222-2222-222222222222", name = "Online2", url = "https://o2.example.com")
        val s3 = ServerConfig.create(id = "33333333-3333-3333-3333-333333333333", name = "Offline3", url = "https://o3.example.com")

        val snap = WidgetSnapshotBuilder.buildSnapshot(
            servers = listOf(s1, s2, s3),
            torrentsByServer = emptyMap(),
            transferStateByServer = mapOf(
                s1.id to ServerTransferState(dlInfoSpeed = 10_000L),
                s2.id to ServerTransferState(dlInfoSpeed = 20_000L),
                s3.id to ServerTransferState(dlInfoSpeed = 99_999_999L, upInfoSpeed = 99_999_999L)
            ),
            connectionStates = mapOf(
                s1.id to ServerConnectionState.Connected("v5"),
                s2.id to ServerConnectionState.Connected("4.0"),
                s3.id to ServerConnectionState.Error("Offline")
            ),
            accentHex = "#0A84FF"
        )
        assertEquals(30_000L, snap.totalDownloadSpeed)
        assertEquals(0L, snap.servers.first { it.id == s3.id }.dlSpeed)

        val storage = InMemoryKeyValueStorage()
        val creds = InMemoryCredentialStore()
        PersistenceService.saveServers(listOf(s1), storage, creds)
        val snapDir = File(context.cacheDir, "s10_snap_${System.nanoTime()}").apply { mkdirs() }
        val snapStorage = InMemoryKeyValueStorage()
        WidgetRefreshRunner.refreshHeadless(
            storage = storage,
            credentialStore = creds,
            clientFactory = RecordingClientFactory(),
            networkPathProvider = FakeNetworkPathProvider(),
            snapshotDirectory = snapDir,
            snapshotStorage = snapStorage
        )
        assertNotNull(WidgetDataStore.loadSnapshot(overrideDirectory = snapDir, overrideStorage = snapStorage))
        snapDir.deleteRecursively()

        val state = ComposeE2ERule.createTestAppState(servers = listOf(s1, s2, s3))
        state.handleIncomingUri("torrdeck://server/${s2.id}")
        assertEquals(RootDestination.TORRENTS, state.activeDestination)
        assertEquals(s2.id, state.selectedServerID)
    }

    @Test
    @Config(sdk = [35], qualifiers = ComposeE2ERule.PHONE_QUALIFIER)
    fun s11_inAppLoggingCredentialRedactionPollingAndReleaseAuditReadiness() {
        AppLogger.shared.clear()
        for (i in 1..549) {
            AppLogger.shared.info("Loop", "event-$i")
        }
        AppLogger.shared.error("Net", "Fail https://pt.org/ann?passkey=secret999999 Authorization: Bearer abcdefghij")
        assertEquals(500, AppLogger.shared.entries.size)
        val export = AppLogger.shared.formattedText()
        assertFalse(export.contains("secret999999"))
        assertFalse(export.contains("abcdefghij"))

        val tr = ServerConfig.create(name = "SeedTR", url = "https://tr.example.com", type = ServerType.TRANSMISSION, isDefault = true)
        val state = ComposeE2ERule.createTestAppState(servers = listOf(tr))
        val showAppLogs = androidx.compose.runtime.mutableStateOf(false)
        ComposeE2ERule.setThemedContent(composeRule, state) {
            if (showAppLogs.value) {
                AppLogsScreen(appState = state)
            } else {
                QbLogsScreen(appState = state)
            }
        }
        composeRule.onNodeWithText("暂无 qBittorrent 服务器").assertIsDisplayed()

        showAppLogs.value = true
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("screen_appLogs").assertIsDisplayed()
    }
}

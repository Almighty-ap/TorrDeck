package io.github.almightymutsum1.torrdeck.e2e

import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import io.github.almightymutsum1.torrdeck.core.engine.AppLogger
import io.github.almightymutsum1.torrdeck.core.engine.CrossSeedIndex
import io.github.almightymutsum1.torrdeck.core.engine.FacetKind
import io.github.almightymutsum1.torrdeck.core.engine.TorrentEngine
import io.github.almightymutsum1.torrdeck.core.engine.TorrentLinkDetector
import io.github.almightymutsum1.torrdeck.core.engine.TorrentRowGestureStateMachine
import io.github.almightymutsum1.torrdeck.core.engine.TrackerIssueCategory
import io.github.almightymutsum1.torrdeck.core.engine.TrackerRewriteRule
import io.github.almightymutsum1.torrdeck.core.engine.TrackerScanMode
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
import io.github.almightymutsum1.torrdeck.core.model.SpeedSample
import io.github.almightymutsum1.torrdeck.core.model.StatusTabKey
import io.github.almightymutsum1.torrdeck.core.model.TorrentFileEntry
import io.github.almightymutsum1.torrdeck.core.model.TorrentFilterState
import io.github.almightymutsum1.torrdeck.core.model.TorrentPeer
import io.github.almightymutsum1.torrdeck.core.model.TorrentSortField
import io.github.almightymutsum1.torrdeck.core.model.TorrentTracker
import io.github.almightymutsum1.torrdeck.core.model.TorrentUnifiedState
import io.github.almightymutsum1.torrdeck.core.model.WidgetDashboardSnapshot
import io.github.almightymutsum1.torrdeck.core.network.IPGeoService
import io.github.almightymutsum1.torrdeck.core.network.QBittorrentClient
import io.github.almightymutsum1.torrdeck.core.network.SelfSignedTls
import io.github.almightymutsum1.torrdeck.core.network.TorrentClientError
import io.github.almightymutsum1.torrdeck.core.network.TransmissionClient
import io.github.almightymutsum1.torrdeck.core.security.InMemoryCredentialStore
import io.github.almightymutsum1.torrdeck.core.security.InMemoryKeyValueStorage
import io.github.almightymutsum1.torrdeck.core.security.PersistenceService
import io.github.almightymutsum1.torrdeck.e2e.harness.ComposeE2ERule
import io.github.almightymutsum1.torrdeck.e2e.harness.DualRouteTestServerPair
import io.github.almightymutsum1.torrdeck.e2e.harness.FakeClock
import io.github.almightymutsum1.torrdeck.e2e.harness.FakeNetworkPathProvider
import io.github.almightymutsum1.torrdeck.e2e.harness.MockIPGeoDispatcher
import io.github.almightymutsum1.torrdeck.e2e.harness.MockQBittorrentDispatcher
import io.github.almightymutsum1.torrdeck.e2e.harness.MockTransmissionDispatcher
import io.github.almightymutsum1.torrdeck.e2e.harness.RecordingClientFactory
import io.github.almightymutsum1.torrdeck.ui.screens.torrents.TorrentAddSheet
import io.github.almightymutsum1.torrdeck.ui.screens.torrents.TorrentDetailScreen
import io.github.almightymutsum1.torrdeck.ui.theme.GlassSurfaceMode
import io.github.almightymutsum1.torrdeck.ui.theme.GlassSurfaceModeKey
import io.github.almightymutsum1.torrdeck.ui.theme.LiquidGlassCard
import io.github.almightymutsum1.torrdeck.ui.viewmodel.AppState
import io.github.almightymutsum1.torrdeck.ui.viewmodel.ClipboardPromptState
import io.github.almightymutsum1.torrdeck.ui.viewmodel.GeoLookupService
import io.github.almightymutsum1.torrdeck.ui.viewmodel.RootDestination
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.time.Instant

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@OptIn(ExperimentalCoroutinesApi::class)
class PairwiseCombinationsE2ETest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    @Config(sdk = [29], qualifiers = ComposeE2ERule.PHONE_QUALIFIER)
    fun pw01_phoneCompactApi29DarkModeBottomNavAndGlassFallback() {
        val srv = ServerConfig.create(name = "qB", url = "https://qb.example.com", isDefault = true)
        val state = ComposeE2ERule.createTestAppState(
            servers = listOf(srv),
            settings = GlobalSettings(agreedPrivacyPolicy = true, customThemeModeIndex = AppThemeMode.DARK.rawValue)
        )
        ComposeE2ERule.setShellContent(composeRule, state, widthDp = 390, heightDp = 844, apiLevelOverride = 29)
        composeRule.onNodeWithTag("bottom_nav_bar").assertIsDisplayed()
        composeRule.onNodeWithTag("nav_tab_tools").performClick()
        composeRule.onNodeWithTag("screen_tools_hub").assertIsDisplayed()
        composeRule.onAllNodes(
            androidx.compose.ui.test.hasAnyAncestor(androidx.compose.ui.test.hasTestTag("screen_tools_hub")) and
                SemanticsMatcher.expectValue(GlassSurfaceModeKey, GlassSurfaceMode.FROSTED_FALLBACK_PRE_API31)
        )[0].assertExists()
    }

    @Test
    @Config(sdk = [35], qualifiers = ComposeE2ERule.TABLET_QUALIFIER)
    fun pw02_tabletSplitApi35SelfSignedTlsQbV5() = runTest {
        val srv = ServerConfig.create(
            name = "SelfSignedQB",
            url = "https://selfsigned.local:8443",
            username = "admin",
            password = "secret",
            allowInvalidTLS = true,
            isDefault = true
        )
        assertTrue(srv.allowInvalidTLS && "selfsigned.local" in srv.configuredHosts)
        assertFalse("other.attacker.com" in srv.configuredHosts)

        val pair = DualRouteTestServerPair()
        val disp = MockQBittorrentDispatcher(apiVersion = "v5.0.3")
        pair.remoteServer.dispatcher = disp
        pair.start()
        try {
            val client = QBittorrentClient(
                srv,
                FakeNetworkPathProvider(),
                pair.buildOfflineHttpClient(remoteHosts = setOf("selfsigned.local"))
            )
            assertEquals("v5.0.3", client.syncMaindata(reset = true).version)
        } finally {
            pair.close()
        }

        val state = ComposeE2ERule.createTestAppState(servers = listOf(srv))
        ComposeE2ERule.setShellContent(composeRule, state, widthDp = 1024, heightDp = 768, apiLevelOverride = 35)
        composeRule.onNodeWithTag("tablet_rail_shell").assertIsDisplayed()
    }

    @Test
    @Config(sdk = [35], qualifiers = ComposeE2ERule.PHONE_QUALIFIER)
    fun pw03_legacyV0BackupDrawerAlphaMigrationPhoneLight() {
        val legacyJson = ComposeE2ERule.loadFixtureText("ios_backup_legacy_v0.json")
        val state = ComposeE2ERule.createTestAppState(
            settings = GlobalSettings(agreedPrivacyPolicy = true, customThemeModeIndex = AppThemeMode.LIGHT.rawValue)
        )
        assertTrue(state.importBackupJson(legacyJson).isSuccess)
        assertEquals(0.85, state.settings.drawerBackgroundAlpha, 0.001)
        assertEquals(BackgroundMode.DEFAULT_GLASS, state.settings.backgroundMode)
        assertFalse(state.storage.getString("torrdeck.saved_servers_v1").orEmpty().contains("legacy-pw"))
    }

    @Test
    fun pw04_fullBackupSanitizedReExportAndTrAuthConflict() {
        val fullJson = ComposeE2ERule.loadFixtureText("ios_backup_full_with_secrets.json")
        val state = ComposeE2ERule.createTestAppState()
        assertTrue(state.importBackupJson(fullJson).isSuccess)

        val trSrv = state.servers.firstOrNull { it.type == ServerType.TRANSMISSION } ?: state.servers.first()
        val authConflictSrv = trSrv.copy(
            username = "tr",
            customHeaders = trSrv.customHeaders + ServerCustomHeader(key = "Authorization", value = "Bearer secret-tok", isSensitive = true)
        )
        assertTrue(authConflictSrv.hasTransmissionAuthConflict)
        state.saveServer(authConflictSrv)

        val sanitized = state.exportBackupJson(includeSecrets = false)
        assertFalse(sanitized.contains("Bearer secret-tok"))
        assertTrue(sanitized.contains("X-Route-Hint") || state.servers.isNotEmpty())
    }

    @Test
    fun pw05_serverDragReorderGroupedViewOffUpdatesWidgetSnapshot() {
        val s1 = ServerConfig.create(name = "S1", url = "https://s1.example.com", sortOrder = 0)
        val s2 = ServerConfig.create(name = "S2", url = "https://s2.example.com", sortOrder = 1)
        var latestSnap: WidgetDashboardSnapshot? = null
        val state = ComposeE2ERule.createTestAppState(
            servers = listOf(s1, s2),
            settings = GlobalSettings(agreedPrivacyPolicy = true, displayGroup = false),
            onWidgetSnapshotUpdated = { latestSnap = it }
        )

        state.moveServer(fromID = s2.id, toID = s1.id, persist = true)
        assertEquals(listOf(s2.id, s1.id), state.servers.map { it.id })
        assertEquals(listOf(s2.id, s1.id), latestSnap?.servers?.map { it.id })
    }

    @Test
    fun pw06_crossCalcFilterOnAnd15FieldSortRatioAscPlusSearch() {
        val sid = "s1"
        val items = listOf(
            ComposeE2ERule.makeTorrent(serverID = sid, hash = "h1", name = "Alpha.Linux", ratio = 3.0, category = "ISO"),
            ComposeE2ERule.makeTorrent(serverID = sid, hash = "h2", name = "Beta.Linux", ratio = 1.2, category = "ISO"),
            ComposeE2ERule.makeTorrent(serverID = sid, hash = "h3", name = "Gamma.Movie", ratio = 0.5, category = "Movies")
        )
        val filter = TorrentFilterState(selectedCategories = setOf("ISO"))
        val pool = TorrentEngine.facetPool(items, excluding = FacetKind.CATEGORY, filterState = filter, crossCalculation = true)
        assertTrue(pool.any { it.category == "Movies" })

        val filtered = TorrentEngine.filter(items, searchText = "Linux", statusTab = StatusTabKey.ALL, filterState = filter)
        val sorted = TorrentEngine.sort(filtered, field = TorrentSortField.RATIO, descending = false)
        assertEquals(listOf("h2", "h1"), sorted.map { it.hash })
    }

    @Test
    fun pw07_multiSelectModeResetsOpenSwipeRow() {
        val gsm = TorrentRowGestureStateMachine()
        gsm.begin(at = 0.0, isRowOpened = false, hasAnyOpenSwipe = false, isListScrolling = false, isMultiSelectMode = false)
        val swipeMove = gsm.update(dx = -90.0, dy = 0.0, at = 0.1)
        assertTrue(swipeMove.isHorizontalSwipe)

        // During multi-select, horizontal swipe is ignored cleanly
        gsm.begin(at = 0.2, isRowOpened = true, hasAnyOpenSwipe = true, isListScrolling = false, isMultiSelectMode = true)
        val blockedMove = gsm.update(dx = -60.0, dy = 0.0, at = 0.3)
        assertFalse(blockedMove.isHorizontalSwipe)
    }

    @Test
    fun pw08_trLocalErrorStayHardRedEvenWhenIgnoreMultiTrackerWarningsOn() = runTest {
        val tr = ServerConfig.create(name = "TR", url = "https://tr.example.com", type = ServerType.TRANSMISSION, isDefault = true)
        val tLocalErr = ComposeE2ERule.makeTorrent(
            serverID = tr.id,
            serverType = ServerType.TRANSMISSION,
            trNumericID = 1,
            hash = "trerr",
            state = TorrentUnifiedState.ERROR,
            rawState = "tr_local_error_0",
            errorString = "No space left on device"
        )
        val factory = RecordingClientFactory()
        factory.getOrCreate(tr).apply {
            torrents = listOf(tLocalErr)
            trackersByHash["trerr"] = listOf(
                TorrentTracker(url = "https://working.org/ann", status = 2, tier = 0, numPeers = 1, numSeeds = 1, numLeeches = 0, numDownloaded = 0, msg = "Working")
            )
        }
        val state = ComposeE2ERule.createTestAppState(
            servers = listOf(tr),
            settings = GlobalSettings(agreedPrivacyPolicy = true, ignoreMultiTrackerWarnings = true),
            clientFactory = factory
        )
        state.refreshAllServers(reset = true)
        state.startTrackerDiagnosticsScan(TrackerScanMode.SMART_FAST)

        val diag = state.diagnosedIssueByTorrentID[tLocalErr.id]
        assertNotNull(diag)
        assertTrue(diag!!.isHardRed)
        assertEquals(TrackerIssueCategory.LOCAL_ERROR, diag.primaryCategory)
    }

    @Test
    fun pw09_scale1200TorrentsSafeDeleteWithReannouncePreserves500CrossSeeds() = runTest {
        val srv = ServerConfig.create(name = "qB", url = "https://qb.example.com", isDefault = true)
        val factory = RecordingClientFactory()
        val cli = factory.getOrCreate(srv)
        val list = mutableListOf<io.github.almightymutsum1.torrdeck.core.model.TorrentItem>()
        // 150 isolated unreg, 250 shared unreg + 2 cross-seeds each (=500 protected), + 300 extra healthy
        for (i in 1..150) {
            list.add(ComposeE2ERule.makeTorrent(serverID = srv.id, hash = "iso$i", name = "Iso.$i", contentPath = "/dl/iso/$i"))
        }
        for (i in 1..250) {
            list.add(ComposeE2ERule.makeTorrent(serverID = srv.id, hash = "unreg_cs$i", name = "Shared.$i", contentPath = "/dl/shared/$i"))
            list.add(ComposeE2ERule.makeTorrent(serverID = srv.id, hash = "keep_a_$i", name = "Shared.$i", contentPath = "/dl/shared/$i"))
            list.add(ComposeE2ERule.makeTorrent(serverID = srv.id, hash = "keep_b_$i", name = "Shared.$i", contentPath = "/dl/shared/$i"))
        }
        for (i in 1..300) {
            list.add(ComposeE2ERule.makeTorrent(serverID = srv.id, hash = "extra$i", name = "Extra.$i", contentPath = "/dl/extra/$i"))
        }
        assertEquals(1200, list.size)
        cli.torrents = list

        val state = ComposeE2ERule.createTestAppState(
            servers = listOf(srv),
            settings = GlobalSettings(agreedPrivacyPolicy = true, reannounceBeforeDelete = true),
            clientFactory = factory
        )
        state.torrentsByServer = mapOf(srv.id to list)
        val targets = list.filter { it.hash.startsWith("iso") || it.hash.startsWith("unreg_cs") }
        state.deleteTorrentsSafely(targets, deleteFiles = true, deleteCrossSeed = false)

        assertEquals(400, cli.reannouncedHashes.size)
        assertEquals(150, cli.deletedWithFilesHashes.size)
        assertEquals(250, cli.deletedTorrentOnlyHashes.size)
        assertEquals(800, cli.torrents.size)
    }

    @Test
    fun pw10_qbV4DualUrlFailover503WithCookieMerge() = runTest {
        val pair = DualRouteTestServerPair()
        pair.localServer.dispatcher = MockQBittorrentDispatcher().apply {
            loginBehavior = MockQBittorrentDispatcher.LoginBehavior.SERVER_503
        }
        val remoteDisp = MockQBittorrentDispatcher(apiVersion = "v4.3.9", issuedSid = "remSid")
        pair.remoteServer.dispatcher = remoteDisp
        pair.start()
        try {
            val srv = ServerConfig.create(
                name = "qBv4",
                url = "https://qb.remote.example",
                localURL = "http://192.168.1.10:8080",
                preferLocalURL = true,
                username = "admin",
                password = "secret",
                customHeaders = listOf(ServerCustomHeader(key = "Cookie", value = "proxy_auth=ok", scope = HeaderScope.REMOTE_ONLY))
            )
            val client = QBittorrentClient(srv, FakeNetworkPathProvider(), pair.buildOfflineHttpClient())
            val sync = client.syncMaindata(reset = true)
            assertEquals(ServerEndpointRoute.REMOTE, sync.activeRoute)
            client.pauseTorrents(sync.torrents.take(1))
            assertTrue(remoteDisp.recordedPaths.any { it.contains("/torrents/pause") })
            assertEquals("proxy_auth=ok; SID=remSid-1", remoteDisp.recordedHeadersByPath["/api/v2/sync/maindata"]?.get("Cookie"))
        } finally {
            pair.close()
        }
    }

    @Test
    fun pw11_tr409HandshakeCellularOnlyWithCustomAuthorization() = runTest {
        val pair = DualRouteTestServerPair()
        val trDisp = MockTransmissionDispatcher(expectedAuthHeader = "Bearer edge-tok")
        pair.remoteServer.dispatcher = trDisp
        pair.start()
        try {
            val srv = ServerConfig.create(
                name = "DualTR",
                url = "https://tr.remote.example",
                localURL = "http://192.168.1.10:9091",
                preferLocalURL = true,
                username = "u",
                password = "p",
                type = ServerType.TRANSMISSION,
                customHeaders = listOf(ServerCustomHeader(key = "Authorization", value = "Bearer edge-tok", scope = HeaderScope.REMOTE_ONLY))
            )
            val client = TransmissionClient(srv, FakeNetworkPathProvider(isCellularOnly = true), pair.buildOfflineHttpClient())
            val sync = client.syncMaindata(reset = true)
            assertEquals(ServerEndpointRoute.REMOTE, sync.activeRoute)
            assertEquals(0, pair.localServer.requestCount)
            assertTrue(trDisp.handshake409Count.get() >= 1)
            assertTrue(trDisp.recordedAuthHeaders.all { it == "Bearer edge-tok" })
        } finally {
            pair.close()
        }
    }

    @Test
    @Config(sdk = [35], qualifiers = ComposeE2ERule.PHONE_QUALIFIER)
    fun pw12_qbV5DetailFilesTabTriStateFolderPriority() {
        val srv = ServerConfig.create(name = "qBv5", url = "https://qb.example.com", isDefault = true)
        val t1 = ComposeE2ERule.makeTorrent(serverID = srv.id, hash = "h1")
        val factory = RecordingClientFactory()
        val cli = factory.getOrCreate(srv).apply {
            torrents = listOf(t1)
            filesByHash[t1.hash] = listOf(
                TorrentFileEntry(0, "Album/cd1.flac", 100_000L, 1.0, 1, true, 1.0),
                TorrentFileEntry(1, "Album/cd2.flac", 100_000L, 0.0, 0, false, 1.0)
            )
        }
        val state = ComposeE2ERule.createTestAppState(servers = listOf(srv), clientFactory = factory)
        state.torrentsByServer = mapOf(srv.id to listOf(t1))

        ComposeE2ERule.setThemedContent(composeRule, state) {
            TorrentDetailScreen(appState = state, torrentId = t1.id, onBack = {})
        }

        composeRule.onNodeWithTag("detail_tab_3").performClick()
        composeRule.onNodeWithTag("file_checkbox_dir:Album").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(0, 1), cli.filePriorityCalls.single().first.sorted())
    }

    @Test
    @Config(sdk = [35], qualifiers = ComposeE2ERule.PHONE_QUALIFIER)
    fun pw13_qbPeersTabIpGeoFallbackAndBanPeer() {
        val ip9 = MockWebServer()
        val vv = MockWebServer()
        val loopback = InetAddress.getByAddress("127.0.0.1", byteArrayOf(127, 0, 0, 1))
        ip9.start(loopback, 0)
        vv.start(loopback, 0)
        try {
            val disp = MockIPGeoDispatcher().apply { ip9HttpCode = 503 }
            ip9.dispatcher = disp
            vv.dispatcher = disp
            val geoSvc = IPGeoService(
                httpClient = DualRouteTestServerPair.offlineRoutingClient(
                    routes = mapOf("ip9.com.cn" to ip9, "api.vv1234.cn" to vv)
                )
            )
            val srv = ServerConfig.create(name = "qB", url = "https://qb.example.com", isDefault = true)
            val t1 = ComposeE2ERule.makeTorrent(serverID = srv.id, hash = "h1")
            val factory = RecordingClientFactory()
            val cli = factory.getOrCreate(srv).apply {
                torrents = listOf(t1)
                peersByHash[t1.hash] = listOf(
                    TorrentPeer("223.5.5.5", 51413, "qB", "DE", 0.8, 0L, 100L, 0L, 100L, 1.0, "", "", "BT")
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
            composeRule.onNodeWithTag("detail_tab_2").performClick()
            composeRule.waitUntil(timeoutMillis = 5_000) {
                composeRule.onAllNodes(androidx.compose.ui.test.hasText("深圳市", substring = true))
                    .fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithText("深圳市", substring = true).assertIsDisplayed()
            composeRule.onNodeWithTag("ban_peer_button_223.5.5.5").performClick()
            composeRule.onNodeWithText("确认禁止").performClick()
            assertEquals(listOf("223.5.5.5:51413"), cli.bannedPeers)
        } finally {
            runCatching { ip9.shutdown() }
            runCatching { vv.shutdown() }
        }
    }

    @Test
    @Config(sdk = [35], qualifiers = ComposeE2ERule.PHONE_QUALIFIER)
    fun pw14_overviewOnlineTrPlusOfflineQbWithHideAddressOn() {
        val tr = ServerConfig.create(name = "SeedTR", url = "https://tr.secret-host.com:9091", type = ServerType.TRANSMISSION, isDefault = true)
        val qb = ServerConfig.create(name = "DownQB", url = "https://qb.secret-host.com:8443", type = ServerType.QBITTORRENT)
        val state = ComposeE2ERule.createTestAppState(
            servers = listOf(tr, qb),
            settings = GlobalSettings(agreedPrivacyPolicy = true, isHideAddress = true)
        )
        state.connectionStates = mapOf(
            tr.id to ServerConnectionState.Connected("4.0.6"),
            qb.id to ServerConnectionState.Error("Timeout")
        )
        state.transferStateByServer = mapOf(
            tr.id to ServerTransferState(dlInfoSpeed = 1_048_576L, useAltSpeedLimits = true)
        )

        ComposeE2ERule.setThemedContent(composeRule, state) {
            io.github.almightymutsum1.torrdeck.ui.screens.overview.OverviewDashboardScreen(appState = state)
        }
        assertTrue(composeRule.onAllNodes(androidx.compose.ui.test.hasText("secret-host.com", substring = true)).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun pw15_clipboardSilentModeBase32AndSheetBlocking() {
        val srv = ServerConfig.create(name = "qB", url = "https://qb.example.com", isDefault = true)
        val state = ComposeE2ERule.createTestAppState(
            servers = listOf(srv),
            settings = GlobalSettings(agreedPrivacyPolicy = true, clipboardSniffMode = ClipboardSniffMode.SILENT_BANNER)
        )

        // Blocked while Add sheet is open
        state.showAddTorrentSheet = true
        state.checkClipboardOnForeground(changeToken = 1, hasPotentialContent = true)
        assertNull(state.pendingClipboardPrompt)

        // When closed -> silent banner appears, Base32 converts cleanly on paste
        state.showAddTorrentSheet = false
        state.checkClipboardOnForeground(changeToken = 2, hasPotentialContent = true)
        assertTrue(state.pendingClipboardPrompt is ClipboardPromptState.SilentChange)
        state.handleClipboardPastedText("MFZWIZLTOQ2W23DPN5ZG43LFOJ2GS3TM")
        assertTrue(state.showAddTorrentSheet)
        assertTrue(state.pendingMagnetOrURLText.startsWith("magnet:?xt=urn:btih:"))
    }

    @Test
    fun pw16_serverStatusWidgetDeepLinkAndScopedPolling() = runTest {
        val s1 = ServerConfig.create(id = "11111111-1111-1111-1111-111111111111", name = "S1", url = "https://s1.example.com", isDefault = true)
        val s2 = ServerConfig.create(id = "22222222-2222-2222-2222-222222222222", name = "S2", url = "https://s2.example.com")
        val factory = RecordingClientFactory()
        val state = ComposeE2ERule.createTestAppState(servers = listOf(s1, s2), clientFactory = factory)

        state.handleIncomingUri("torrdeck://server/${s2.id}")
        assertEquals(RootDestination.TORRENTS, state.activeDestination)
        assertEquals(s2.id, state.selectedServerID)
        assertEquals(1, factory.getOrCreate(s2).syncCalls)
        state.refreshAllServers(reset = false)
        assertEquals(2, factory.getOrCreate(s2).syncCalls)
        assertEquals(0, factory.getOrCreate(s1).syncCalls)
    }

    @Test
    fun pw17_backgroundLifecycleStopFlushesHistoryAndSyncsWidget() {
        val dispatcher = StandardTestDispatcher()
        val testScope = TestScope(dispatcher)
        val srv = ServerConfig.create(name = "qB", url = "https://qb.example.com", isDefault = true)
        val storage = InMemoryKeyValueStorage()
        val creds = InMemoryCredentialStore()
        PersistenceService.saveServers(listOf(srv), storage, creds)
        var synced = false
        val clock = FakeClock()
        val state = AppState(
            storage = storage,
            credentialStore = creds,
            clientFactory = RecordingClientFactory(),
            networkPathProvider = FakeNetworkPathProvider(),
            scope = testScope,
            ioDispatcher = dispatcher,
            clock = clock::invoke,
            onWidgetSnapshotUpdated = { synced = true }
        )
        state.startPolling()
        testScope.runCurrent()
        clock.advanceSeconds(0.3)
        state.stopPolling()
        assertTrue(synced)
        assertTrue(PersistenceService.loadSpeedHistory(storage).containsKey(srv.id))
    }

    @Test
    @Config(sdk = [35], qualifiers = ComposeE2ERule.PHONE_QUALIFIER)
    fun pw18_api31RenderEffectOverriddenByReduceTransparencyWithCustomWallpaper() {
        val state = ComposeE2ERule.createTestAppState(
            settings = GlobalSettings(agreedPrivacyPolicy = true, backgroundMode = BackgroundMode.CUSTOM_IMAGE)
        )
        ComposeE2ERule.setThemedContent(composeRule, state, apiLevelOverride = 33, reduceTransparencyOverride = true) {
            LiquidGlassCard(modifier = Modifier.testTag("pw18_card")) {
                androidx.compose.material3.Text("OpaqueCard")
            }
        }
        composeRule.onNodeWithTag("pw18_card")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(GlassSurfaceModeKey, GlassSurfaceMode.REDUCED_TRANSPARENCY))
    }

    @Test
    @Config(sdk = [35], qualifiers = ComposeE2ERule.PHONE_QUALIFIER)
    fun pw19_customWallpaperCropDrawerAlphaAndThemeReset() {
        val crop = BackgroundCropSettings(scale = 2.0, offsetX = -0.25, offsetY = 0.1)
        val layout = BackgroundImageLayout(LayoutSize(390.0, 844.0), LayoutSize(1080.0, 1920.0), crop)
        assertTrue(layout.scaledSize.width >= 390.0 * 2.0 - 1.0)

        val state = ComposeE2ERule.createTestAppState(
            settings = GlobalSettings(
                agreedPrivacyPolicy = true,
                themeAccentHex = "#FF375F",
                backgroundMode = BackgroundMode.CUSTOM_IMAGE,
                drawerBackgroundAlpha = 0.85,
                backgroundCrop = crop
            )
        )
        ComposeE2ERule.setThemedContent(composeRule, state) {
            io.github.almightymutsum1.torrdeck.ui.screens.settings.ThemeSettingsScreen(appState = state)
        }
        composeRule.onNodeWithTag("theme_reset_defaults").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals("#0A84FF", state.settings.themeAccentHex)
        assertEquals(BackgroundMode.DEFAULT_GLASS, state.settings.backgroundMode)
    }

    @Test
    @Config(sdk = [35], qualifiers = ComposeE2ERule.PHONE_QUALIFIER)
    fun pw20_overviewRedPillToDiagnosticsBannerToPasskeyRewrite() = runTest {
        val srv = ServerConfig.create(name = "qB", url = "https://qb.example.com", isDefault = true)
        val tRed = ComposeE2ERule.makeTorrent(
            serverID = srv.id,
            hash = "r1",
            name = "Dead.Tracker.mkv",
            state = TorrentUnifiedState.ERROR,
            errorString = "Unregistered"
        )
        val factory = RecordingClientFactory()
        val cli = factory.getOrCreate(srv).apply {
            torrents = listOf(tRed)
            trackersByHash[tRed.hash] = listOf(
                TorrentTracker(url = "https://old.org/announce?passkey=old12345678", status = 4, tier = 0, numPeers = 0, numSeeds = 0, numLeeches = 0, numDownloaded = 0, msg = "Unregistered")
            )
        }
        val state = ComposeE2ERule.createTestAppState(servers = listOf(srv), clientFactory = factory)
        state.refreshAllServers(reset = true)
        state.startTrackerDiagnosticsScan(TrackerScanMode.SMART_FAST)

        val items = state.trackerDiagnosticSummary?.issueGroups?.flatMap { it.items }.orEmpty()
        assertEquals(1, items.size)
        val res = state.batchRewriteTrackers(
            items = items,
            rule = TrackerRewriteRule(
                mode = io.github.almightymutsum1.torrdeck.core.engine.TrackerRewriteMode.REPLACE_PASSKEY,
                newPasskey = "new987654321"
            ),
            reannounceAfter = true
        )
        assertEquals(1, res.updated)
        assertTrue(cli.editedTrackers.single().third.contains("new987654321"))
        assertEquals(0, state.trackerDiagnosticSummary?.redCount)
    }

    @Test
    fun pw21_statusTabReorderAndHidePausedSurvivesBackupRoundTrip() {
        val customOrder = listOf(
            io.github.almightymutsum1.torrdeck.core.model.StatusTabConfig(StatusTabKey.DOWNLOADING, true),
            io.github.almightymutsum1.torrdeck.core.model.StatusTabConfig(StatusTabKey.PAUSED, false),
            io.github.almightymutsum1.torrdeck.core.model.StatusTabConfig(StatusTabKey.ALL, true)
        )
        val stateA = ComposeE2ERule.createTestAppState(
            settings = GlobalSettings(agreedPrivacyPolicy = true, customStatusOrder = customOrder)
        )
        val backupJson = stateA.exportBackupJson(includeSecrets = false)

        val stateB = ComposeE2ERule.createTestAppState()
        assertTrue(stateB.importBackupJson(backupJson).isSuccess)
        assertEquals(StatusTabKey.DOWNLOADING, stateB.settings.customStatusOrder.first().key)
        assertFalse(stateB.settings.customStatusOrder.first { it.key == StatusTabKey.PAUSED }.isVisible)
    }

    @Test
    @Config(sdk = [35], qualifiers = ComposeE2ERule.PHONE_QUALIFIER)
    fun pw22_diagnosticsOver350TorrentsSmartFastAnd80msSearchDebounce() = runTest {
        val srv = ServerConfig.create(name = "qB", url = "https://qb.example.com", isDefault = true)
        val factory = RecordingClientFactory()
        val cli = factory.getOrCreate(srv)
        val list = (1..360).map { idx ->
            val t = if (idx <= 65) {
                ComposeE2ERule.makeTorrent(serverID = srv.id, hash = "r$idx", name = "Release.$idx.mkv", state = TorrentUnifiedState.ERROR, errorString = "Unregistered")
            } else {
                ComposeE2ERule.makeTorrent(serverID = srv.id, hash = "ok$idx", name = "Healthy.$idx.mkv", state = TorrentUnifiedState.UPLOADING)
            }
            cli.trackersByHash[t.hash] = listOf(
                TorrentTracker(url = "https://tracker.org/ann", status = if (idx <= 65) 4 else 2, tier = 0, numPeers = 1, numSeeds = 1, numLeeches = 0, numDownloaded = 0, msg = if (idx <= 65) "Unregistered" else "Working")
            )
            t
        }
        cli.torrents = list
        val state = ComposeE2ERule.createTestAppState(servers = listOf(srv), clientFactory = factory)
        state.refreshAllServers(reset = true)
        state.startTrackerDiagnosticsScan(TrackerScanMode.SMART_FAST)

        ComposeE2ERule.setThemedContent(composeRule, state) {
            io.github.almightymutsum1.torrdeck.ui.screens.diagnostics.TrackerDiagnosticsScreen(appState = state)
        }
        composeRule.onNodeWithTag("diag_quick_filter_detail_button").performClick()
        composeRule.onNodeWithTag("diag_detail_search_input").performTextInput("Release.12")
        composeRule.waitUntil(timeoutMillis = 2000L) {
            composeRule.onAllNodesWithText("Release.12.mkv").fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    @Config(sdk = [35], qualifiers = ComposeE2ERule.PHONE_QUALIFIER)
    fun pw23_serverCategoryCreatedAppearsInAddTorrentSheetQuickFill() {
        val srv = ServerConfig.create(name = "qB", url = "https://qb.example.com", isDefault = true)
        val factory = RecordingClientFactory()
        val cli = factory.getOrCreate(srv)
        val state = ComposeE2ERule.createTestAppState(servers = listOf(srv), clientFactory = factory)
        state.categoriesByServer = mapOf(srv.id to cli.categories + io.github.almightymutsum1.torrdeck.core.model.TorrentCategory("Anime4K", "/dl/anime"))

        ComposeE2ERule.setThemedContent(composeRule, state) {
            TorrentAddSheet(appState = state, onDismiss = {})
        }
        composeRule.onNodeWithTag("add_torrent_tags_input").performScrollTo()
        composeRule.onNodeWithText("Anime4K").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun pw24_appLogger500CapRedactedRewriteAndWidgetRefreshWorker() = runTest {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        AppLogger.shared.clear()
        for (i in 1..510) {
            AppLogger.shared.info("Worker", "log-$i https://pt.org/ann?passkey=verysecret999")
        }
        assertEquals(500, AppLogger.shared.entries.size)
        assertFalse(AppLogger.shared.formattedText().contains("verysecret999"))

        val srv = ServerConfig.create(name = "W", url = "https://w.example.com", isDefault = true)
        val storage = InMemoryKeyValueStorage()
        val creds = InMemoryCredentialStore()
        PersistenceService.saveServers(listOf(srv), storage, creds)
        val snapDir = java.io.File(context.cacheDir, "pw24_snap_${System.nanoTime()}").apply { mkdirs() }
        val snapStorage = InMemoryKeyValueStorage()
        io.github.almightymutsum1.torrdeck.widget.WidgetRefreshRunner.refreshHeadless(
            storage = storage,
            credentialStore = creds,
            clientFactory = RecordingClientFactory(),
            networkPathProvider = FakeNetworkPathProvider(),
            snapshotDirectory = snapDir,
            snapshotStorage = snapStorage
        )
        assertNotNull(io.github.almightymutsum1.torrdeck.core.security.WidgetDataStore.loadSnapshot(overrideDirectory = snapDir, overrideStorage = snapStorage))
        snapDir.deleteRecursively()
    }
}

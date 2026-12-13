package io.github.almightymutsum1.torrdeck.e2e

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
import io.github.almightymutsum1.torrdeck.core.engine.AppLogger
import io.github.almightymutsum1.torrdeck.core.engine.CrossSeedIndex
import io.github.almightymutsum1.torrdeck.core.engine.ServerDragLayoutSlot
import io.github.almightymutsum1.torrdeck.core.engine.TorrentEngine
import io.github.almightymutsum1.torrdeck.core.engine.TorrentLinkDetector
import io.github.almightymutsum1.torrdeck.core.engine.TorrentRowGesturePolicy
import io.github.almightymutsum1.torrdeck.core.engine.TorrentRowGestureStateMachine
import io.github.almightymutsum1.torrdeck.core.engine.TrackerDiagnosticsEngine
import io.github.almightymutsum1.torrdeck.core.engine.TrackerIssueCategory
import io.github.almightymutsum1.torrdeck.core.engine.TrackerScanMode
import io.github.almightymutsum1.torrdeck.core.engine.WidgetSnapshotBuilder
import io.github.almightymutsum1.torrdeck.core.model.BackgroundCropSettings
import io.github.almightymutsum1.torrdeck.core.model.BackgroundImageLayout
import io.github.almightymutsum1.torrdeck.core.model.BarChartSortField
import io.github.almightymutsum1.torrdeck.core.model.FileTreeBuilder
import io.github.almightymutsum1.torrdeck.core.model.Formatters
import io.github.almightymutsum1.torrdeck.core.model.GlobalSettings
import io.github.almightymutsum1.torrdeck.core.model.HeaderScope
import io.github.almightymutsum1.torrdeck.core.model.LayoutSize
import io.github.almightymutsum1.torrdeck.core.model.PeerGeoInfo
import io.github.almightymutsum1.torrdeck.core.model.ServerConfig
import io.github.almightymutsum1.torrdeck.core.model.ServerConnectionState
import io.github.almightymutsum1.torrdeck.core.model.ServerCustomHeader
import io.github.almightymutsum1.torrdeck.core.model.ServerEndpointRoute
import io.github.almightymutsum1.torrdeck.core.model.ServerTransferState
import io.github.almightymutsum1.torrdeck.core.model.ServerType
import io.github.almightymutsum1.torrdeck.core.model.StatusTabKey
import io.github.almightymutsum1.torrdeck.core.model.TorrDeckWidgetConstants
import io.github.almightymutsum1.torrdeck.core.model.TorrentCategory
import io.github.almightymutsum1.torrdeck.core.model.TorrentFileEntry
import io.github.almightymutsum1.torrdeck.core.model.TorrentFilterState
import io.github.almightymutsum1.torrdeck.core.model.TorrentPeer
import io.github.almightymutsum1.torrdeck.core.model.TorrentSortField
import io.github.almightymutsum1.torrdeck.core.model.TorrentTracker
import io.github.almightymutsum1.torrdeck.core.model.TorrentUnifiedState
import io.github.almightymutsum1.torrdeck.core.model.WidgetDeepLinkTarget
import io.github.almightymutsum1.torrdeck.core.network.DefaultTorrentClientFactory
import io.github.almightymutsum1.torrdeck.core.network.EndpointRouter
import io.github.almightymutsum1.torrdeck.core.network.FixedNetworkPathProvider
import io.github.almightymutsum1.torrdeck.core.network.NetworkPathProviding
import io.github.almightymutsum1.torrdeck.core.network.QBittorrentClient
import io.github.almightymutsum1.torrdeck.core.network.TorrentClientError
import io.github.almightymutsum1.torrdeck.core.network.TorrentClientFactory
import io.github.almightymutsum1.torrdeck.core.network.TorrentClientProtocol
import io.github.almightymutsum1.torrdeck.core.network.TransmissionClient
import io.github.almightymutsum1.torrdeck.core.security.InMemoryCredentialStore
import io.github.almightymutsum1.torrdeck.core.security.InMemoryKeyValueStorage
import io.github.almightymutsum1.torrdeck.core.security.PersistenceService
import io.github.almightymutsum1.torrdeck.core.security.WidgetDataStore
import io.github.almightymutsum1.torrdeck.e2e.harness.ComposeE2ERule
import io.github.almightymutsum1.torrdeck.e2e.harness.ComposeE2ERule.makeTorrent
import io.github.almightymutsum1.torrdeck.e2e.harness.FakeClock
import io.github.almightymutsum1.torrdeck.e2e.harness.MockQBittorrentDispatcher
import io.github.almightymutsum1.torrdeck.e2e.harness.MockTransmissionDispatcher
import io.github.almightymutsum1.torrdeck.e2e.harness.RecordingClientFactory
import io.github.almightymutsum1.torrdeck.ui.screens.servers.ServersScreen
import io.github.almightymutsum1.torrdeck.ui.screens.torrents.TorrentDetailScreen
import io.github.almightymutsum1.torrdeck.ui.viewmodel.GeoLookupService
import io.github.almightymutsum1.torrdeck.widget.WidgetRefreshRunner
import io.github.almightymutsum1.torrdeck.widget.WidgetServerPrefs
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.net.InetAddress
import java.time.Instant
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * Tier 5 Adversarial White-Box Hardening & Stress Suite (100% Offline).
 * Probes untested branches, concurrency races, Compose dialog layout loops,
 * credential lifecycle scrubbing, protocol corner cases, and high-volume performance.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class Tier5AdversarialHardeningTest {

    @get:Rule
    val composeRule = createComposeRule()

    // =========================================================================
    // Category A: White-Box Bug Reproductions
    // =========================================================================

    @Test
    @Config(sdk = [35], qualifiers = ComposeE2ERule.PHONE_QUALIFIER)
    fun t5_01_categoryEditDialogDoesNotHangComposeMeasureLayoutLoop() {
        val srv = ServerConfig.create(name = "HomeQB", url = "https://qb.example.com", isDefault = true)
        val factory = RecordingClientFactory()
        val cli = factory.getOrCreate(srv)
        cli.categories = mutableListOf(TorrentCategory("Movies", "/dl/movies"))
        val state = ComposeE2ERule.createTestAppState(servers = listOf(srv), clientFactory = factory)
        state.categoriesByServer = mapOf(srv.id to listOf(TorrentCategory("Movies", "/dl/movies")))

        ComposeE2ERule.setThemedContent(composeRule, state) {
            ServersScreen(appState = state)
        }

        composeRule.onNodeWithTag("servers_cat_tag_button").performClick()
        composeRule.onNodeWithTag("category_tag_manager_sheet").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("编辑分类").performClick()

        // Must render edit dialog without triggering Material3 AlertDialog + fillMaxWidth() measure loop
        composeRule.onNodeWithText("编辑分类: Movies").assertIsDisplayed()
        composeRule.onNodeWithText("保存路径").performTextReplacement("/dl/movies_v2")
        composeRule.onNodeWithText("保存").performClick()
        composeRule.waitForIdle()

        assertEquals("/dl/movies_v2", cli.categories.first { it.name == "Movies" }.savePath)
    }

    @Test
    fun t5_02_qbConcurrentBatch403SessionRotationDoesNotCauseAuthFailure() = runTest {
        // Simulates real qBittorrent single-active-SID rotation:
        // Each /api/v2/auth/login invalidates the previous SID.
        // When N concurrent batch workers hit 403 simultaneously, QBittorrentClient must
        // serialize re-login cleanly without overwriting the freshly issued SID and failing retries.
        val activeSid = AtomicReference<String?>(null)
        val loginCounter = AtomicInteger(0)
        val trackerCallCounter = AtomicInteger(0)
        val expireOnWave = AtomicBoolean(false)
        val concurrent403Barrier = CountDownLatch(4)

        val rotatingDispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.requestUrl?.encodedPath ?: return MockResponse().setResponseCode(404)
                return when (path) {
                    "/api/v2/auth/login" -> {
                        val n = loginCounter.incrementAndGet()
                        val newSid = "rotating-sid-$n"
                        activeSid.set(newSid) // Invalidates previous SID, matching real qBittorrent
                        MockResponse()
                            .setResponseCode(200)
                            .addHeader("Set-Cookie", "SID=$newSid; path=/; HttpOnly")
                            .setBody("Ok.")
                    }
                    "/api/v2/app/version" -> MockResponse().setResponseCode(200).setBody("v5.0.3")
                    "/api/v2/sync/maindata" -> {
                        val cookie = request.getHeader("Cookie") ?: ""
                        val cur = activeSid.get()
                        if (cur == null || !cookie.contains("SID=$cur")) {
                            MockResponse().setResponseCode(403).setBody("Forbidden")
                        } else {
                            MockResponse().setResponseCode(200).setBody(
                                """{"rid":1,"full_update":true,"torrents":{},"categories":{},"tags":[],"server_state":{"dl_info_speed":0,"up_info_speed":0}}"""
                            )
                        }
                    }
                    "/api/v2/torrents/trackers" -> {
                        val callNum = trackerCallCounter.incrementAndGet()
                        if (expireOnWave.get() && callNum <= 6) {
                            // Force concurrent workers to observe 403 on stale SID simultaneously
                            concurrent403Barrier.countDown()
                            concurrent403Barrier.await(500, TimeUnit.MILLISECONDS)
                            return MockResponse().setResponseCode(403).setBody("Forbidden")
                        }
                        val cookie = request.getHeader("Cookie") ?: ""
                        val cur = activeSid.get()
                        if (cur == null || !cookie.contains("SID=$cur")) {
                            MockResponse().setResponseCode(403).setBody("Forbidden")
                        } else {
                            MockResponse().setResponseCode(200).setBody(
                                """[{"url":"https://tracker.org/ann","status":2,"tier":0,"msg":"Working"}]"""
                            )
                        }
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }

        val mock = MockWebServer().apply {
            dispatcher = rotatingDispatcher
            start(InetAddress.getByAddress("127.0.0.1", byteArrayOf(127, 0, 0, 1)), 0)
        }
        try {
            val srv = ServerConfig.create(
                name = "RotatingQB",
                url = "http://127.0.0.1:${mock.port}",
                username = "admin",
                password = "secret",
                type = ServerType.QBITTORRENT
            )
            val client = QBittorrentClient(
                server = srv,
                networkPath = FixedNetworkPathProvider(),
                baseHttpClient = DefaultTorrentClientFactory.defaultTorrDeckHttpClient()
            )
            // Initial login establishes rotating-sid-1
            client.syncMaindata(reset = true)
            assertEquals(1, loginCounter.get())

            // Expire session simultaneously across 6 concurrent workers
            expireOnWave.set(true)
            val items = (1..6).map { i -> makeTorrent(serverID = srv.id, hash = "h$i", name = "T$i") }
            val result = client.fetchTrackersBatch(items, maxConcurrency = 6)
            assertEquals(6, result.size)
            assertTrue("Should re-login once for shared expired SID, got ${loginCounter.get()}", loginCounter.get() <= 3)
        } finally {
            runCatching { mock.shutdown() }
        }
    }

    @Test
    fun t5_03_backupImportPurgesOrphanedServerCredentialsFromCredentialStore() {
        val oldServer = ServerConfig.create(
            id = "11111111-1111-1111-1111-111111111111",
            name = "OldServer",
            url = "https://old.example.com",
            password = "old-secret-password",
            customHeaders = listOf(
                ServerCustomHeader(id = "hdr-old", key = "CF-Access-Client-Secret", value = "old-hdr-secret", isSensitive = true)
            )
        )
        val state = ComposeE2ERule.createTestAppState(servers = listOf(oldServer))
        assertEquals("old-secret-password", state.credentialStore.password(oldServer.id))
        assertEquals("old-hdr-secret", state.credentialStore.headerSecrets(oldServer.id)["hdr-old"])

        val newServer = ServerConfig.create(
            id = "22222222-2222-2222-2222-222222222222",
            name = "NewServer",
            url = "https://new.example.com",
            password = "new-secret-password"
        )
        val backupJson = PersistenceService.exportBackupJson(
            servers = listOf(newServer),
            settings = GlobalSettings(agreedPrivacyPolicy = true),
            includeSecrets = true
        )

        val result = state.importBackupJson(backupJson)
        assertTrue(result.isSuccess)
        assertEquals(listOf(newServer.id), state.servers.map { it.id })
        assertEquals("new-secret-password", state.credentialStore.password(newServer.id))

        // Orphaned credentials of replaced server MUST be purged from credentialStore
        assertNull("Orphaned password must be purged after backup import", state.credentialStore.password(oldServer.id))
        assertTrue(
            "Orphaned header secrets must be purged after backup import",
            state.credentialStore.headerSecrets(oldServer.id).isEmpty()
        )
    }

    @Test
    @Config(sdk = [35], qualifiers = ComposeE2ERule.PHONE_QUALIFIER)
    fun t5_04_torrentDetailDuplicatePeerAndTrackerIdsDoNotCrashLazyColumn() {
        val srv = ServerConfig.create(name = "TR", url = "https://tr.example.com", type = ServerType.TRANSMISSION, isDefault = true)
        val torrent = makeTorrent(serverID = srv.id, serverType = ServerType.TRANSMISSION, hash = "dup1", name = "DupTest.iso")
        val factory = RecordingClientFactory()
        val cli = factory.getOrCreate(srv)
        cli.torrents = listOf(torrent)
        // Duplicate tier+url trackers (e.g. IPv4/IPv6 dual trackerStats) & duplicate ip:port peers
        cli.trackersByHash[torrent.hash] = listOf(
            TorrentTracker(trId = 0, url = "https://dup.tracker.org/announce", status = 2, tier = 0, numPeers = 5, numSeeds = 2, numLeeches = 1, numDownloaded = 10, msg = "OK"),
            TorrentTracker(trId = 1, url = "https://dup.tracker.org/announce", status = 4, tier = 0, numPeers = 0, numSeeds = 0, numLeeches = 0, numDownloaded = 0, msg = "Timeout")
        )
        cli.peersByHash[torrent.hash] = listOf(
            TorrentPeer(ip = "203.0.113.10", port = 51413, client = "qB 5.0", flags = "D", progress = 0.5, dlSpeed = 1000L, upSpeed = 0L, downloaded = 100L, uploaded = 0L, relevance = 1.0, country = "", countryCode = "", connection = "BT"),
            TorrentPeer(ip = "203.0.113.10", port = 51413, client = "qB 5.0 uTP", flags = "u", progress = 0.5, dlSpeed = 500L, upSpeed = 0L, downloaded = 50L, uploaded = 0L, relevance = 1.0, country = "", countryCode = "", connection = "uTP")
        )

        val state = ComposeE2ERule.createTestAppState(
            servers = listOf(srv),
            clientFactory = factory,
            geoLookupService = GeoLookupService { ip ->
                PeerGeoInfo(ip = ip, country = "日本", province = "东京", city = "", isp = "NTT", source = "mock")
            }
        )
        state.torrentsByServer = mapOf(srv.id to listOf(torrent))

        ComposeE2ERule.setThemedContent(composeRule, state) {
            TorrentDetailScreen(appState = state, torrentId = torrent.id, onBack = {})
        }

        // Navigate to Tracker tab and Peers tab — must NOT crash LazyColumn with duplicate key
        composeRule.onNodeWithTag("detail_tab_1").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("detail_trackers_tab").assertIsDisplayed()

        composeRule.onNodeWithTag("detail_tab_2").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("detail_peers_tab").assertIsDisplayed()
    }

    @Test
    fun t5_05_appLoggerRedactsUdpAndWssTrackerPathPasskeys() {
        val udpPasskey = "0123456789abcdef0123456789abcdef"
        val wssPasskey = "wss99887766554433221100aabbccdd"
        val raw = "Failed udp://tracker.example.org:6969/$udpPasskey/announce and wss://ws.example.org/$wssPasskey/announce"
        val redacted = AppLogger.redactCredentials(raw)

        assertFalse("UDP path passkey leaked in AppLogger: $redacted", redacted.contains(udpPasskey))
        assertFalse("WSS path passkey leaked in AppLogger: $redacted", redacted.contains(wssPasskey))
        assertTrue(redacted.contains("012***ef"))
        assertTrue(redacted.contains("wss***dd"))
    }

    @Test
    fun t5_06_fileTreeBuilderMixedFileAndFolderPrefixPreservesChildFiles() {
        val files = listOf(
            TorrentFileEntry(id = 0, name = "dir", size = 100L, progress = 1.0, priority = 1, isSeed = true, availability = 1.0),
            TorrentFileEntry(id = 1, name = "dir/sub.mkv", size = 200L, progress = 0.5, priority = 6, isSeed = false, availability = 1.0)
        )
        val tree = FileTreeBuilder.buildTree(files)
        val allFileIndices = tree.flatMap { it.fileIndicesRecursive }
        assertTrue("Child file index 1 was silently dropped by FileTreeBuilder", 1 in allFileIndices)
    }

    // =========================================================================
    // Category B: Stress Benchmarks, Concurrency & Corner Cases
    // =========================================================================

    @Test
    fun t5_07_largeScale2500TorrentsCrossSeedAndDiagnosticsScanBenchmark() {
        val t0 = System.nanoTime()
        val srvId = "srv-bench"
        val pool = ArrayList<io.github.almightymutsum1.torrdeck.core.model.TorrentItem>(2500)
        val trackerMap = HashMap<String, List<TorrentTracker>>(2500)

        for (i in 0 until 2500) {
            val pairGroup = i / 2
            val isCrossSeed = i < 2000 // 1,000 pairs sharing contentPath
            val contentPath = if (isCrossSeed) "/data/media/Movie_$pairGroup.mkv" else "/data/unique/Item_$i.iso"
            val isUnreg = i in 0 until 500
            val isTimeout = i in 500 until 750
            val errStr = when {
                isUnreg -> "Unregistered torrent"
                isTimeout -> "Connection timed out"
                else -> ""
            }
            val state = when {
                isUnreg -> TorrentUnifiedState.ERROR
                i % 5 == 0 -> TorrentUnifiedState.PAUSED_UP
                else -> TorrentUnifiedState.UPLOADING
            }
            val item = makeTorrent(
                serverID = srvId,
                hash = "h_$i",
                name = "Release.${2500 - i}.1080p",
                size = (100L + (i % 50)) * 1024L * 1024L,
                state = state,
                savePath = "/data/media",
                contentPath = contentPath,
                tracker = "https://site${i % 10}.org/announce?passkey=secretkey123456",
                errorString = errStr
            )
            pool.add(item)
            trackerMap[item.id] = when {
                isUnreg -> listOf(TorrentTracker(null, item.tracker, 4, 0, 0, 0, 0, 0, "Unregistered torrent"))
                isTimeout -> listOf(TorrentTracker(null, item.tracker, 4, 0, 0, 0, 0, 0, "Connection timed out"))
                else -> listOf(TorrentTracker(null, item.tracker, 2, 0, 10, 5, 1, 20, "Working"))
            }
        }

        // CrossSeedIndex O(N) performance & safe-delete split
        val index = CrossSeedIndex(pool)
        val first200 = pool.take(200) // all have cross-seeds in 200..1999? Wait: pairs (0,1)..(198,199) are ALL selected!
        val split = index.batchSafeDeleteSplit(first200, deleteCrossSeed = false, deleteDataIfNotCrossSeed = true)
        assertEquals(200, split.withFiles.size)
        assertEquals(0, split.torrentOnly.size)

        // Pairs where only even index is selected -> protected by odd sibling
        val evens = (0 until 500 step 2).map { pool[it] }
        val splitProtected = index.batchSafeDeleteSplit(evens, deleteCrossSeed = false, deleteDataIfNotCrossSeed = true)
        assertEquals(0, splitProtected.withFiles.size)
        assertEquals(250, splitProtected.torrentOnly.size)

        // Diagnostics SMART_FAST (>350 cutoff) selects anomalous items only
        val fastCandidates = TrackerDiagnosticsEngine.selectScanCandidates(pool, TrackerScanMode.SMART_FAST)
        assertEquals(750, fastCandidates.size)

        // Full diagnostics summary
        val summary = TrackerDiagnosticsEngine.buildSummary(
            mode = TrackerScanMode.FULL_DEEP,
            allTorrentsInScope = pool,
            scannedTorrentIDs = pool.mapTo(mutableSetOf()) { it.id },
            trackersByTorrentID = trackerMap,
            serverNamesByID = mapOf(srvId to "BenchNAS"),
            allTorrentsPool = pool
        )
        assertEquals(750, summary.totalIssueCount)
        assertEquals(500, summary.unregisteredGroup?.items?.size)
        assertEquals(10, summary.siteHealthList.size)

        // Filter + Natural Sort + Chart Buckets
        val filtered = TorrentEngine.filter(
            pool,
            searchText = "Release",
            statusTab = StatusTabKey.ALL,
            filterState = TorrentFilterState(onlyTrackerIssues = true),
            diagnosedIssueIDs = summary.allIssues.mapTo(mutableSetOf()) { it.id }
        )
        assertEquals(750, filtered.size)
        val sorted = TorrentEngine.sort(filtered, TorrentSortField.NAME, descending = false)
        assertEquals("Release.1751.1080p", sorted.first().name)
        val buckets = TorrentEngine.computeChartBuckets(pool, byTrackers = true, sortField = BarChartSortField.TORRENT_COUNT, reverseOrder = false, limit = 8)
        assertEquals(8, buckets.size)

        val elapsedMs = (System.nanoTime() - t0) / 1_000_000L
        assertTrue("2,500-torrent benchmark took ${elapsedMs}ms (> 5000ms budget)", elapsedMs < 5000L)
    }

    @Test
    fun t5_08_appLoggerConcurrent16ThreadStressAnd500CapRedaction() {
        val logger = AppLogger(maxEntries = 500)
        val exec = Executors.newFixedThreadPool(20)
        val writersDone = CountDownLatch(16)
        val stopReaders = AtomicBoolean(false)

        try {
            val writerFutures = (0 until 16).map { tid ->
                exec.submit(Callable {
                    try {
                        for (i in 0 until 100) {
                            logger.info(
                                "T$tid",
                                "req=$i https://pt.org/announce?passkey=mysecretpasskey$tid Authorization: Bearer tok_secret_$tid SID=sid_val_$tid password=pw_$tid"
                            )
                            if (tid == 0 && i == 50) {
                                logger.clear()
                            }
                        }
                    } finally {
                        writersDone.countDown()
                    }
                })
            }

            val readerFutures = (0 until 4).map {
                exec.submit(Callable {
                    while (!stopReaders.get()) {
                        val snap = logger.entries
                        assertTrue(snap.size <= 500)
                        val text = logger.formattedText(snap.take(20))
                        assertFalse(text.contains("mysecretpasskey"))
                        assertFalse(text.contains("tok_secret_"))
                        assertFalse(text.contains("sid_val_"))
                    }
                })
            }

            assertTrue("Writers timed out", writersDone.await(10, TimeUnit.SECONDS))
            stopReaders.set(true)
            writerFutures.forEach { it.get() }
            readerFutures.forEach { it.get() }

            // Post-clear burst of 600 items verifies strict 500-entry ring cap
            for (k in 1..600) {
                logger.warn("Post", "post-$k https://site.org/announce?token=tokensecret999")
            }
            assertEquals(500, logger.entries.size)
            assertEquals("post-600", logger.entries.first().message.substringBefore(" "))
            assertFalse(logger.formattedText().contains("tokensecret999"))
        } finally {
            exec.shutdownNow()
        }
    }

    @Test
    fun t5_09_endpointRouterConcurrentCooldownAndPathGenerationSwitchStress() {
        val clock = FakeClock()
        val srv = ServerConfig.create(
            name = "Dual",
            url = "https://wan.example.com",
            localURL = "http://192.168.1.10:8080",
            preferLocalURL = true
        )
        val router = EndpointRouter(server = srv, clock = clock::invoke)

        // Exact 60.0s cooldown boundary check
        assertEquals(ServerEndpointRoute.LOCAL, router.currentCandidate(isCellularOnly = false, pathGeneration = 1L).route)
        assertTrue(router.recordLocalFailure(now = clock.now))

        clock.advanceMillis(59_999L) // 59.999s < 60.0s -> still REMOTE
        assertEquals(ServerEndpointRoute.REMOTE, router.currentCandidate(isCellularOnly = false, pathGeneration = 1L).route)

        clock.advanceMillis(1L) // 60.000s >= 60.0s -> re-probes LOCAL with 2.5s timeout
        val reprobe = router.currentCandidate(isCellularOnly = false, pathGeneration = 1L)
        assertEquals(ServerEndpointRoute.LOCAL, reprobe.route)
        assertEquals(2.5, reprobe.timeout, 0.001)

        // Concurrent stress across 12 threads mixing currentCandidate / markSuccess / recordLocalFailure
        val exec = Executors.newFixedThreadPool(12)
        try {
            val tasks = (0 until 12).map { idx ->
                exec.submit(Callable {
                    for (step in 0 until 200) {
                        val gen = (step / 20).toLong() + 1L
                        val c = router.currentCandidate(
                            isCellularOnly = (idx % 4 == 0 && step % 5 == 0),
                            pathGeneration = gen,
                            forceReprobe = (step % 17 == 0)
                        )
                        assertTrue(c.baseURL.isNotEmpty())
                        assertTrue(c.timeout > 0.0)
                        if (step % 3 == 0) {
                            router.markSuccess(c.route)
                        } else if (step % 7 == 0) {
                            router.recordLocalFailure(now = clock.now)
                        }
                    }
                })
            }
            tasks.forEach { it.get(10, TimeUnit.SECONDS) }
        } finally {
            exec.shutdownNow()
        }
    }

    @Test
    fun t5_10_transmission409ExhaustedRetriesAndMalformedJsonCornerCases() = runTest {
        // 1. Always returning 409 exhausts retriesLeft=2 and throws ServerError(409)
        val always409Dispatcher = object : Dispatcher() {
            val attempts = AtomicInteger(0)
            override fun dispatch(request: RecordedRequest): MockResponse {
                attempts.incrementAndGet()
                return MockResponse()
                    .setResponseCode(409)
                    .addHeader("X-Transmission-Session-Id", "always-new-${attempts.get()}")
            }
        }
        val mock409 = MockWebServer().apply {
            dispatcher = always409Dispatcher
            start(InetAddress.getByAddress("127.0.0.1", byteArrayOf(127, 0, 0, 1)), 0)
        }
        try {
            val srv = ServerConfig.create(name = "TR409", url = "http://127.0.0.1:${mock409.port}", type = ServerType.TRANSMISSION)
            val client = TransmissionClient(srv, FixedNetworkPathProvider(), DefaultTorrentClientFactory.defaultTorrDeckHttpClient())
            try {
                client.testConnection()
                fail("Expected ServerError(409) after exhausted retries")
            } catch (e: TorrentClientError.ServerError) {
                assertEquals(409, e.code)
                assertEquals(3, always409Dispatcher.attempts.get()) // initial + 2 retries
            }
        } finally {
            runCatching { mock409.shutdown() }
        }

        // 2. Malformed JSON, negative speeds, huge sizes, fileStats shorter than files
        val trDisp = MockTransmissionDispatcher()
        val mockTr = MockWebServer().apply {
            dispatcher = trDisp
            start(InetAddress.getByAddress("127.0.0.1", byteArrayOf(127, 0, 0, 1)), 0)
        }
        try {
            val srv = ServerConfig.create(name = "TRCorner", url = "http://127.0.0.1:${mockTr.port}", type = ServerType.TRANSMISSION)
            val client = TransmissionClient(srv, FixedNetworkPathProvider(), DefaultTorrentClientFactory.defaultTorrDeckHttpClient())

            trDisp.returnMalformedJson = true
            try {
                client.testConnection()
                fail("Expected InvalidResponse on malformed JSON")
            } catch (_: TorrentClientError.InvalidResponse) {
            }

            trDisp.returnMalformedJson = false
            trDisp.torrentsJson = """
                [
                  {
                    "id": 99,
                    "hashString": "corner99",
                    "name": "HugeZeroLen.iso",
                    "totalSize": 4611686018427387904,
                    "percentDone": 0.5,
                    "status": 4,
                    "isFinished": false,
                    "isStalled": false,
                    "rateDownload": -500,
                    "rateUpload": -100,
                    "uploadRatio": -1.0,
                    "files": [
                      {"name": "empty.txt", "length": 0, "bytesCompleted": 0},
                      {"name": "big.bin", "length": 4611686018427387904, "bytesCompleted": 2305843009213693952}
                    ],
                    "fileStats": [
                      {"wanted": false, "priority": 0}
                    ]
                  }
                ]
            """.trimIndent()
            val sync = client.syncMaindata(reset = true)
            val item = sync.torrents.single()
            assertEquals(0.0, item.ratio, 1e-6)
            assertEquals(2, item.inlineFiles.size)
            assertEquals(0.0, item.inlineFiles[0].progress, 1e-6) // length=0 guard
            assertEquals(0, item.inlineFiles[0].priority)
            assertEquals(1, item.inlineFiles[1].priority) // missing fileStats[1] defaults to wanted=true, normal=1
        } finally {
            runCatching { mockTr.shutdown() }
        }
    }

    @Test
    fun t5_11_qbDeltaSyncMergeEdgeCasesAnd200HashChunkBoundaries() = runTest {
        val disp = MockQBittorrentDispatcher(apiVersion = "v5.0.3").apply {
            categoriesJson = """
                {"movies": {"name": "movies", "savePath": "/dl/movies"}, "tv": {"name": "tv", "savePath": "/dl/tv"}}
            """.trimIndent()
            tagsJson = """["4k", "hdr", "remux"]"""
        }
        val mock = MockWebServer().apply {
            dispatcher = disp
            start(InetAddress.getByAddress("127.0.0.1", byteArrayOf(127, 0, 0, 1)), 0)
        }
        try {
            val srv = ServerConfig.create(
                name = "QBDelta",
                url = "http://127.0.0.1:${mock.port}",
                username = "admin",
                password = "secret",
                type = ServerType.QBITTORRENT
            )
            val client = QBittorrentClient(srv, FixedNetworkPathProvider(), DefaultTorrentClientFactory.defaultTorrDeckHttpClient())
            val full = client.syncMaindata(reset = true)
            assertEquals(2, full.categories.size)
            assertEquals(listOf("4k", "hdr", "remux"), full.tags)

            // Delta sync preserves untouched fields on hash1 and removes hash2
            val delta = client.syncMaindata(reset = false)
            assertEquals(1, delta.torrents.size)
            val h1 = delta.updatedTorrents["hash1"]!!
            assertEquals("Ubuntu 24.04", h1.name)
            assertEquals("/downloads", h1.savePath)
            assertEquals(204800L, h1.dlSpeed)
            assertEquals(0.75, h1.progress, 1e-6)
            assertNull(delta.updatedTorrents["hash2"])

            // Chunk boundaries: 199, 200, 201
            disp.recordedFormBodies.clear()
            client.deleteTorrents((1..200).map { makeTorrent(serverID = srv.id, hash = "c$it") }, deleteFiles = false)
            assertEquals(1, disp.recordedFormBodies["/api/v2/torrents/delete"]?.size)

            disp.recordedFormBodies.clear()
            client.deleteTorrents((1..201).map { makeTorrent(serverID = srv.id, hash = "c$it") }, deleteFiles = true)
            val chunks201 = disp.recordedFormBodies["/api/v2/torrents/delete"]!!
            assertEquals(2, chunks201.size)
            assertEquals(200, MockQBittorrentDispatcher.parseForm(chunks201[0])["hashes"]!!.split('|').size)
            assertEquals(1, MockQBittorrentDispatcher.parseForm(chunks201[1])["hashes"]!!.split('|').size)
        } finally {
            runCatching { mock.shutdown() }
        }
    }

    @Test
    fun t5_12_gestureStateMachineAndDragReorderBoundaryEdgeCases() {
        val m = TorrentRowGestureStateMachine()

        // 0.349s < 0.35s -> OpenDetail; 0.350s >= 0.35s -> EnterMultiSelect
        m.begin(at = 10.0, isRowOpened = false, hasAnyOpenSwipe = false, isListScrolling = false)
        assertFalse(m.armLongPressIfEligible(at = 10.349))
        assertEquals(TorrentRowGestureStateMachine.EndAction.OpenDetail, m.end(dx = 0.0, dy = 0.0, predictedDx = 0.0, at = 10.349))

        // Reproduces TorrentRowCard.kt:309,329 at 10s device uptime (uptimeMillis=10_000):
        // startTimeSec + longPressThreshold (10.0 + 0.35) suffers IEEE-754 precision loss -> (at - startTime) < 0.35!
        m.begin(at = 10.0, isRowOpened = false, hasAnyOpenSwipe = false, isListScrolling = false)
        assertTrue(
            "armLongPressIfEligible failed at 10s uptime due to IEEE-754 precision loss: (10.0 + 0.35) - 10.0 < 0.35",
            m.armLongPressIfEligible(at = 10.0 + TorrentRowGesturePolicy.longPressThreshold)
        )
        assertEquals(TorrentRowGestureStateMachine.EndAction.EnterMultiSelect, m.end(dx = 0.0, dy = 0.0, predictedDx = 0.0, at = 10.0 + TorrentRowGesturePolicy.longPressThreshold))

        // tapMovementSlop = 8.0 boundary
        m.begin(at = 0.0, isRowOpened = false, hasAnyOpenSwipe = false, isListScrolling = false)
        assertEquals(TorrentRowGestureStateMachine.EndAction.OpenDetail, m.end(dx = 7.9, dy = 0.0, predictedDx = 0.0, at = 0.1))

        m.begin(at = 0.0, isRowOpened = false, hasAnyOpenSwipe = false, isListScrolling = false)
        assertEquals(TorrentRowGestureStateMachine.EndAction.None, m.end(dx = 8.1, dy = 0.0, predictedDx = 0.0, at = 0.1))

        // Armed long-press disarmed by horizontal swipe
        m.begin(at = 0.0, isRowOpened = false, hasAnyOpenSwipe = false, isListScrolling = false)
        assertTrue(m.armLongPressIfEligible(at = 0.4))
        val swipeFromArmed = m.update(dx = -15.0, dy = 10.0, at = 0.45) // armedHorizontalBias = 1.0, 15 > 10 * 1.0
        assertTrue(swipeFromArmed.disarmedLongPress)
        assertTrue(swipeFromArmed.beganHorizontalSwipe)
        assertEquals(TorrentRowGestureStateMachine.Phase.HORIZONTAL_SWIPE, m.phase)

        // Cancel mid-swipe restores wasOpened state
        assertEquals(TorrentRowGestureStateMachine.EndAction.SettleSwipe(shouldOpen = false), m.cancel())

        // Velocity flick open (dx = -20 < -18, predictedDx = -75 < -84*0.85=-71.4)
        m.begin(at = 0.0, isRowOpened = false, hasAnyOpenSwipe = false, isListScrolling = false)
        m.update(dx = -20.0, dy = 0.0, at = 0.05)
        assertEquals(
            TorrentRowGestureStateMachine.EndAction.SettleSwipe(shouldOpen = true),
            m.end(dx = -20.0, dy = 0.0, predictedDx = -75.0, at = 0.06)
        )

        // Opened row flick close (dx = +40, finalOffset = -44 > -84*0.65=-54.6)
        m.begin(at = 0.0, isRowOpened = true, hasAnyOpenSwipe = true, isListScrolling = false)
        m.update(dx = 40.0, dy = 0.0, at = 0.05)
        assertEquals(
            TorrentRowGestureStateMachine.EndAction.SettleSwipe(shouldOpen = false),
            m.end(dx = 40.0, dy = 0.0, predictedDx = 60.0, at = 0.08)
        )

        // ServerDragReorder boundaries: 1 item, unknown id, uneven heights
        val single = listOf(ServerDragLayoutSlot("A", 0.0, 80.0))
        assertNull(TorrentEngine.evaluateServerDragReorder(single, "A", 100.0))
        val uneven = listOf(
            ServerDragLayoutSlot("A", 0.0, 50.0),
            ServerDragLayoutSlot("B", 62.0, 180.0),
            ServerDragLayoutSlot("C", 254.0, 60.0)
        )
        assertNull(TorrentEngine.evaluateServerDragReorder(uneven, "MISSING", 100.0))
        val jump = TorrentEngine.evaluateServerDragReorder(uneven, "A", 300.0, spacing = 12.0)!!
        assertEquals(listOf("B", "C", "A"), jump.updatedSlots.map { it.id })
    }

    @Test
    fun t5_13_formattersBackupAndDeepLinkBoundaryEdgeCases() {
        assertEquals("0 B", Formatters.bytes(-100L))
        assertEquals("0 B", Formatters.bytes(0L))
        assertEquals("1023 B", Formatters.bytes(1023L))
        assertEquals("1.0 KB", Formatters.bytes(1024L))
        assertTrue(Formatters.bytes(Long.MAX_VALUE).endsWith("PB"))
        assertEquals("∞", Formatters.duration(-1L))
        assertEquals("0s", Formatters.duration(0L))
        assertEquals("99d 23h", Formatters.duration(8_639_999L))
        assertEquals("∞", Formatters.duration(8_640_000L))
        assertEquals("-", Formatters.timestamp(-10L))
        assertEquals("-", Formatters.timestamp(0L))

        // BackgroundImageLayout clamping
        val layout = BackgroundImageLayout(
            containerSize = LayoutSize(0.0, -50.0),
            imageSize = LayoutSize(10000.0, 1.0),
            crop = BackgroundCropSettings(scale = 99.0, offsetX = -5.0, offsetY = 5.0)
        )
        assertTrue(layout.scaledSize.width > 0.0)
        assertEquals(-layout.maxOffset.width, layout.appliedOffset.width, 1e-6)
        assertEquals(layout.maxOffset.height, layout.appliedOffset.height, 1e-6)

        // Deep link uppercase & query params & btmh v2 magnet
        val uuid = "11111111-2222-3333-4444-555555555555"
        assertEquals(WidgetDeepLinkTarget.Server(uuid), TorrDeckWidgetConstants.parseDeepLink("TORRDECK://SERVER/$uuid?tab=torrents"))
        assertEquals(WidgetDeepLinkTarget.Overview, TorrDeckWidgetConstants.parseDeepLink("torrdeck:/"))
        assertNull(TorrDeckWidgetConstants.parseDeepLink("http://overview"))

        val btmh = "magnet:?xt=urn:btmh:1220" + "a".repeat(64)
        assertNotNull(TorrentLinkDetector.detect(btmh))
        val exact65536 = btmh + " ".repeat(65_536 - btmh.length)
        assertNotNull(TorrentLinkDetector.detect(exact65536))
        val over65536 = btmh + "x".repeat(65_537 - btmh.length)
        assertNull(TorrentLinkDetector.detect(over65536))
    }

    @Test
    fun t5_14_widgetConcurrentRefreshPartialFailureAndCorruptFileFallback() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val s1 = ServerConfig.create(name = "OnlineQB", url = "https://s1.example.com", isDefault = false)
        val s2 = ServerConfig.create(name = "BrokenTR", url = "https://s2.example.com", type = ServerType.TRANSMISSION, isDefault = true)

        val storage = InMemoryKeyValueStorage()
        val creds = InMemoryCredentialStore()
        PersistenceService.saveServers(listOf(s1, s2), storage, creds)

        val factory = RecordingClientFactory().apply {
            getOrCreate(s1).apply {
                torrents = listOf(makeTorrent(serverID = s1.id, hash = "h1", state = TorrentUnifiedState.DOWNLOADING, dlSpeed = 5_000_000L))
                transferState = ServerTransferState(dlInfoSpeed = 5_000_000L, upInfoSpeed = 1_000_000L, freeSpaceOnDisk = 100_000_000L)
            }
            getOrCreate(s2).apply {
                shouldFailSync = "Timeout"
                transferState = ServerTransferState(dlInfoSpeed = 88_000_000L, freeSpaceOnDisk = 999_000_000L)
            }
        }

        val snapDir = File(context.cacheDir, "t5_widget_${System.nanoTime()}").apply { mkdirs() }
        val snapStorage = InMemoryKeyValueStorage()
        try {
            val snapshot = WidgetRefreshRunner.refreshHeadless(
                storage = storage,
                credentialStore = creds,
                clientFactory = factory,
                networkPathProvider = FixedNetworkPathProvider(),
                snapshotDirectory = snapDir,
                snapshotStorage = snapStorage,
                now = Instant.ofEpochSecond(1_760_000_000L)
            )
            assertEquals(1, snapshot.onlineServerCount)
            assertEquals(2, snapshot.totalServerCount)
            assertEquals(5_000_000L, snapshot.totalDownloadSpeed)
            assertEquals(100_000_000L, snapshot.totalFreeSpaceOnDisk)
            assertEquals(0L, snapshot.servers.first { it.id == s2.id }.dlSpeed)

            // Corrupt primary file -> must fall back cleanly to snapshotStorage copy
            WidgetDataStore.snapshotFile(snapDir).writeText("{corrupt-json")
            val fallbackLoaded = WidgetDataStore.loadSnapshot(overrideDirectory = snapDir, overrideStorage = snapStorage)
            assertNotNull(fallbackLoaded)
            assertEquals(1, fallbackLoaded!!.onlineServerCount)

            // WidgetServerPrefs cycling wraps around cleanly
            val widgetId = 8899
            WidgetDataStore.saveSnapshot(context, snapshot)
            WidgetServerPrefs.setServerId(context, widgetId, s2.id)
            assertEquals(s1.id, WidgetServerPrefs.cycleToNextServer(context, widgetId))
            assertEquals(s2.id, WidgetServerPrefs.cycleToNextServer(context, widgetId))
            WidgetServerPrefs.clearServerId(context, widgetId)
            assertNull(WidgetServerPrefs.getServerId(context, widgetId))
        } finally {
            snapDir.deleteRecursively()
        }
    }
}

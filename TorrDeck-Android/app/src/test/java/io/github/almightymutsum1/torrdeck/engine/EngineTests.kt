package io.github.almightymutsum1.torrdeck.engine

import io.github.almightymutsum1.torrdeck.core.engine.AppLogger
import io.github.almightymutsum1.torrdeck.core.engine.CrossSeedIndex
import io.github.almightymutsum1.torrdeck.core.engine.TorrentEngine
import io.github.almightymutsum1.torrdeck.core.engine.TorrentLinkDetector
import io.github.almightymutsum1.torrdeck.core.engine.TorrentRowGestureStateMachine
import io.github.almightymutsum1.torrdeck.core.engine.TrackerDiagnosticsEngine
import io.github.almightymutsum1.torrdeck.core.engine.TrackerIssueCategory
import io.github.almightymutsum1.torrdeck.core.engine.TrackerRewriteMode
import io.github.almightymutsum1.torrdeck.core.engine.TrackerRewriteRule
import io.github.almightymutsum1.torrdeck.core.engine.TrackerScanMode
import io.github.almightymutsum1.torrdeck.core.engine.TrackerSchemePreference
import io.github.almightymutsum1.torrdeck.core.engine.TorrentTrackerDiagnostic
import io.github.almightymutsum1.torrdeck.core.engine.ServerDragLayoutSlot
import io.github.almightymutsum1.torrdeck.core.engine.WidgetSnapshotBuilder
import io.github.almightymutsum1.torrdeck.core.model.BackgroundCropSettings
import io.github.almightymutsum1.torrdeck.core.model.BackgroundImageLayout
import io.github.almightymutsum1.torrdeck.core.model.FileTreeBuilder
import io.github.almightymutsum1.torrdeck.core.model.Formatters
import io.github.almightymutsum1.torrdeck.core.model.GlobalSettings
import io.github.almightymutsum1.torrdeck.core.model.HeaderScope
import io.github.almightymutsum1.torrdeck.core.model.LayoutSize
import io.github.almightymutsum1.torrdeck.core.model.LogSeverity
import io.github.almightymutsum1.torrdeck.core.model.ServerConfig
import io.github.almightymutsum1.torrdeck.core.model.ServerConnectionState
import io.github.almightymutsum1.torrdeck.core.model.ServerCustomHeader
import io.github.almightymutsum1.torrdeck.core.model.ServerTransferState
import io.github.almightymutsum1.torrdeck.core.model.ServerType
import io.github.almightymutsum1.torrdeck.core.model.SpeedSample
import io.github.almightymutsum1.torrdeck.core.model.StatusTabKey
import io.github.almightymutsum1.torrdeck.core.model.TorrDeckJson
import io.github.almightymutsum1.torrdeck.core.model.TorrDeckWidgetConstants
import io.github.almightymutsum1.torrdeck.core.model.TorrentFileEntry
import io.github.almightymutsum1.torrdeck.core.model.TorrentFilterState
import io.github.almightymutsum1.torrdeck.core.model.TorrentItem
import io.github.almightymutsum1.torrdeck.core.model.TorrentTracker
import io.github.almightymutsum1.torrdeck.core.model.TorrentUnifiedState
import io.github.almightymutsum1.torrdeck.core.model.WidgetDeepLinkTarget
import io.github.almightymutsum1.torrdeck.core.model.WidgetFormatters
import io.github.almightymutsum1.torrdeck.core.model.newUuidString
import io.github.almightymutsum1.torrdeck.core.security.InMemoryCredentialStore
import io.github.almightymutsum1.torrdeck.core.security.InMemoryKeyValueStorage
import io.github.almightymutsum1.torrdeck.core.security.PersistenceService
import io.github.almightymutsum1.torrdeck.core.security.WidgetDataStore
import io.github.almightymutsum1.torrdeck.ui.screens.torrents.formatRatioLabel
import kotlinx.serialization.encodeToString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.Instant
import java.util.UUID

class EngineTests {

    private fun makeTorrent(
        serverID: String = newUuidString(),
        hash: String,
        name: String,
        size: Long = 1000L,
        state: TorrentUnifiedState = TorrentUnifiedState.DOWNLOADING,
        category: String = "",
        tags: List<String> = emptyList(),
        tracker: String = "https://tracker.one/announce",
        savePath: String = "/downloads"
    ): TorrentItem = TorrentItem(
        id = "$serverID::$hash",
        serverID = serverID,
        serverType = ServerType.QBITTORRENT,
        trNumericID = null,
        hash = hash,
        name = name,
        size = size,
        totalSize = size,
        progress = 0.5,
        state = state,
        rawState = state.rawValue,
        dlSpeed = 100L,
        upSpeed = 50L,
        eta = 60L,
        ratio = 1.2,
        category = category,
        tags = tags,
        savePath = savePath,
        contentPath = "$savePath/$name",
        tracker = tracker,
        trackersCount = 1,
        numSeeds = 10,
        numComplete = 20,
        numLeechs = 2,
        numIncomplete = 5,
        downloaded = 500L,
        uploaded = 600L,
        amountLeft = 500L,
        addedOn = 1_700_000_000L,
        completionOn = 0L,
        lastActivity = 1_700_000_100L,
        timeActive = 100L,
        seedingTime = 50L,
        availability = 1.0,
        priority = 1,
        autoTmm = false,
        forceStart = false,
        superSeeding = false,
        sequentialDownload = false,
        firstLastPiecePrio = false,
        dlLimit = 0L,
        upLimit = 0L,
        ratioLimit = -2.0,
        seedingTimeLimit = -2L,
        magnetUri = "",
        comment = "",
        errorString = "",
        trackerDomain = TorrentItem.extractTrackerDomain(tracker)
    )

    @Test
    fun testCrossSeedDetectionAndSafeDeleteSplit() {
        val sid = newUuidString()
        val t1 = makeTorrent(serverID = sid, hash = "h1", name = "Movie.mkv", size = 5_000_000L, tracker = "https://site-a.org/ann")
        val t2 = makeTorrent(serverID = sid, hash = "h2", name = "Movie.mkv", size = 5_000_000L, tracker = "https://site-b.org/ann")
        val t3 = makeTorrent(serverID = sid, hash = "h3", name = "Other.iso", size = 2_000_000L, tracker = "https://site-a.org/ann")

        val pool = listOf(t1, t2, t3)
        val matches = TorrentEngine.findCrossSeeds(targets = listOf(t1), pool = pool)
        assertEquals(listOf("h2"), matches.map { it.torrent.hash })

        val safeSplit = TorrentEngine.batchSafeDeleteSplit(
            selected = listOf(t1, t3),
            allTorrents = pool,
            deleteCrossSeed = false,
            deleteDataIfNotCrossSeed = true
        )
        assertEquals(listOf("h3"), safeSplit.withFiles.map { it.hash })
        assertEquals(listOf("h1"), safeSplit.torrentOnly.map { it.hash })

        val allDeleteSplit = TorrentEngine.batchSafeDeleteSplit(
            selected = listOf(t1),
            allTorrents = pool,
            deleteCrossSeed = true,
            deleteDataIfNotCrossSeed = true
        )
        assertEquals(setOf("h1", "h2"), allDeleteSplit.withFiles.map { it.hash }.toSet())
        assertTrue(allDeleteSplit.torrentOnly.isEmpty())
    }

    @Test
    fun testFileTreeBuilderHierarchy() {
        val entries = listOf(
            TorrentFileEntry(id = 0, name = "Show/Season1/ep01.mkv", size = 1000L, progress = 1.0, priority = 1, isSeed = true, availability = 1.0),
            TorrentFileEntry(id = 1, name = "Show/Season1/ep02.mkv", size = 2000L, progress = 0.5, priority = 0, isSeed = false, availability = 1.0),
            TorrentFileEntry(id = 2, name = "Show/poster.jpg", size = 500L, progress = 1.0, priority = 6, isSeed = true, availability = 1.0)
        )
        val roots = FileTreeBuilder.buildTree(entries)
        assertEquals(1, roots.size)
        val showNode = roots[0]
        assertTrue(showNode.isFolder)
        assertEquals(3500L, showNode.size)
        assertTrue(showNode.isPartiallySelected)
        assertEquals(setOf(0, 1, 2), showNode.fileIndicesRecursive.toSet())
    }

    @Test
    fun testBackupArchiveRoundtripAndFormatters() {
        val srv = ServerConfig(
            name = "NAS",
            url = "http://192.168.1.10:8080",
            username = "admin",
            password = "pw",
            type = ServerType.QBITTORRENT,
            group = "Home",
            isDefault = true
        )
        val settings = GlobalSettings(
            pollingIntervalSeconds = 5.0,
            backgroundAlpha = 0.4
        )

        val data = PersistenceService.exportBackupData(servers = listOf(srv), settings = settings)
        val restored = PersistenceService.importBackupData(data)
        assertEquals(1, restored.savedServers.size)
        assertEquals("NAS", restored.savedServers.firstOrNull()?.name)
        assertEquals(5.0, restored.savedGlobalData.pollingIntervalSeconds, 0.0001)
        assertEquals(0.4, restored.savedGlobalData.backgroundAlpha, 0.001)

        assertEquals("1h 1m", Formatters.duration(3665))
        assertEquals("0 B/s", Formatters.speed(0))
        assertEquals("v4.3.9", Formatters.serverVersion("v4.3.9"))
        assertEquals("V5.0.3", Formatters.serverVersion("V5.0.3"))
        assertEquals("v4.0.6", Formatters.serverVersion("4.0.6"))
        assertEquals("v4.6.5", Formatters.serverVersion("  v4.6.5 \n"))
        assertEquals("", Formatters.serverVersion(""))
        assertEquals("", Formatters.serverVersion("   "))
    }

    @Test
    fun testBackgroundImageLayoutAndLegacySettingsDecoding() {
        val drawerSize = LayoutSize(width = 300.0, height = 800.0)
        val landscapePhoto = LayoutSize(width = 1920.0, height = 1080.0)

        val centered = BackgroundImageLayout(
            containerSize = drawerSize,
            imageSize = landscapePhoto,
            crop = BackgroundCropSettings()
        )
        assertEquals(800.0, centered.scaledSize.height, 0.5)
        assertTrue(centered.scaledSize.width > 1400.0)
        assertEquals(0.0, centered.appliedOffset.width, 0.001)
        assertEquals(0.0, centered.maxOffset.height, 0.001)

        val panRightEdge = BackgroundImageLayout(
            containerSize = drawerSize,
            imageSize = landscapePhoto,
            crop = BackgroundCropSettings(scale = 1.5, offsetX = -3.0, offsetY = 2.0)
        )
        assertEquals(-panRightEdge.maxOffset.width, panRightEdge.appliedOffset.width, 0.001)
        assertEquals(panRightEdge.maxOffset.height, panRightEdge.appliedOffset.height, 0.001)

        val legacyJSON = """{"pollingIntervalSeconds":7,"themeAccentHex":"#30D158"}"""
        val decoded = TorrDeckJson.compact.decodeFromString<GlobalSettings>(legacyJSON)
        assertEquals(7.0, decoded.pollingIntervalSeconds, 0.0001)
        assertEquals("#30D158", decoded.themeAccentHex)
        assertEquals(BackgroundCropSettings(), decoded.backgroundCrop)
        assertEquals(BackgroundCropSettings(), decoded.drawerBackgroundCrop)
    }

    @Test
    fun testAppLoggerRecordsDebugInfoWarnErrorAndClears() {
        val logger = AppLogger.shared
        logger.clear()

        logger.debug("Test", "debug msg")
        logger.info("Test", "info msg")
        logger.warn("Test", "warn msg")
        logger.error("Test", "error msg")

        assertEquals(4, logger.entries.size)
        assertEquals(LogSeverity.ERROR, logger.entries.first().severity)
        assertEquals(LogSeverity.DEBUG, logger.entries.last().severity)
        assertTrue(logger.formattedText().contains("[INFO] [Test] info msg"))

        logger.clear()
        assertTrue(logger.entries.isEmpty())
    }

    @Test
    fun testAppLoggerRingBufferCapAndCredentialRedaction() {
        val logger = AppLogger(maxEntries = 500)
        for (i in 1..520) {
            logger.info("Loop", "msg-$i")
        }
        assertEquals(500, logger.entries.size)
        assertEquals("msg-520", logger.entries.first().message)
        assertEquals("msg-21", logger.entries.last().message)

        logger.clear()
        logger.warn(
            "Network",
            "Failed announce https://site.org/announce?passkey=abcdef1234567890abcdef1234567890 with Authorization: Bearer secretTokenXYZ and SID=cookieVal123"
        )
        val logged = logger.entries.first().message
        assertFalse(logged.contains("abcdef1234567890abcdef1234567890"))
        assertFalse(logged.contains("secretTokenXYZ"))
        assertFalse(logged.contains("cookieVal123"))
        assertTrue(logged.contains("passkey=abc***90"))
    }

    @Test
    fun testAggregateTransferStatesAcrossServers() {
        val s1 = ServerTransferState(
            dlInfoSpeed = 1_000_000L,
            upInfoSpeed = 500_000L,
            dlInfoData = 2_000_000_000L,
            upInfoData = 1_500_000_000L,
            alltimeDl = 100_000_000_000L,
            alltimeUl = 250_000_000_000L,
            freeSpaceOnDisk = 500_000_000_000L,
            dlRateLimit = 0L,
            upRateLimit = 100_000L,
            useAltSpeedLimits = false
        )
        val s2 = ServerTransferState(
            dlInfoSpeed = 2_500_000L,
            upInfoSpeed = 3_000_000L,
            dlInfoData = 500_000_000L,
            upInfoData = 4_000_000_000L,
            alltimeDl = 50_000_000_000L,
            alltimeUl = 300_000_000_000L,
            freeSpaceOnDisk = 1_200_000_000_000L,
            dlRateLimit = 200_000L,
            upRateLimit = 0L,
            useAltSpeedLimits = true
        )

        val total = TorrentEngine.aggregateTransferStates(listOf(s1, s2))
        assertEquals(3_500_000L, total.dlInfoSpeed)
        assertEquals(3_500_000L, total.upInfoSpeed)
        assertEquals(2_500_000_000L, total.dlInfoData)
        assertEquals(5_500_000_000L, total.upInfoData)
        assertEquals(150_000_000_000L, total.alltimeDl)
        assertEquals(550_000_000_000L, total.alltimeUl)
        assertEquals(1_700_000_000_000L, total.freeSpaceOnDisk)
        assertEquals(200_000L, total.dlRateLimit)
        assertEquals(100_000L, total.upRateLimit)
        assertTrue(total.useAltSpeedLimits)

        val empty = TorrentEngine.aggregateTransferStates(emptyList())
        assertEquals(ServerTransferState(), empty)
    }

    @Test
    fun testServerReorderingUpdatesOrderAndSortIndices() {
        val s1 = ServerConfig(name = "A", url = "http://10.0.0.1:8080", sortOrder = 0)
        val s2 = ServerConfig(name = "B", url = "http://10.0.0.2:8080", sortOrder = 1)
        val s3 = ServerConfig(name = "C", url = "http://10.0.0.3:8080", sortOrder = 2)

        val movedDown = TorrentEngine.reorderServers(listOf(s1, s2, s3), movingID = s1.id, toTargetID = s3.id)
        assertEquals(listOf("B", "C", "A"), movedDown.map { it.name })
        assertEquals(listOf(0, 1, 2), movedDown.map { it.sortOrder })

        val movedUp = TorrentEngine.reorderServers(movedDown, movingID = s1.id, toTargetID = s2.id)
        assertEquals(listOf("A", "B", "C"), movedUp.map { it.name })
        assertEquals(listOf(0, 1, 2), movedUp.map { it.sortOrder })
    }

    @Test
    fun testServerDragReorderEvaluatorHandlesUpDownMultiStepAndUnequalHeights() {
        val idA = newUuidString()
        val idB = newUuidString()
        val idC = newUuidString()
        val slots = listOf(
            ServerDragLayoutSlot(id = idA, minY = 0.0, height = 80.0),
            ServerDragLayoutSlot(id = idB, minY = 92.0, height = 100.0),
            ServerDragLayoutSlot(id = idC, minY = 204.0, height = 90.0)
        )

        assertNull(
            TorrentEngine.evaluateServerDragReorder(
                orderedSlots = slots,
                draggingID = idA,
                desiredMidY = 141.0,
                spacing = 12.0
            )
        )

        val step1 = TorrentEngine.evaluateServerDragReorder(
            orderedSlots = slots,
            draggingID = idA,
            desiredMidY = 145.0,
            spacing = 12.0
        )
        assertNotNull(step1)
        step1!!
        assertEquals(idB, step1.targetID)
        assertEquals(152.0, step1.predictedMidY, 0.001)
        assertEquals(listOf(idB, idA, idC), step1.updatedSlots.map { it.id })
        assertEquals(listOf(0.0, 112.0, 204.0), step1.updatedSlots.map { it.minY })

        assertNull(
            TorrentEngine.evaluateServerDragReorder(
                orderedSlots = step1.updatedSlots,
                draggingID = idA,
                desiredMidY = 145.0,
                spacing = 12.0
            )
        )

        val jumpDown = TorrentEngine.evaluateServerDragReorder(
            orderedSlots = slots,
            draggingID = idA,
            desiredMidY = 260.0,
            spacing = 12.0
        )!!
        assertEquals(idC, jumpDown.targetID)
        assertEquals(listOf(idB, idC, idA), jumpDown.updatedSlots.map { it.id })
        assertEquals(254.0, jumpDown.predictedMidY, 0.001)

        val jumpUp = TorrentEngine.evaluateServerDragReorder(
            orderedSlots = jumpDown.updatedSlots,
            draggingID = idA,
            desiredMidY = 45.0,
            spacing = 12.0
        )!!
        assertEquals(idB, jumpUp.targetID)
        assertEquals(listOf(idA, idB, idC), jumpUp.updatedSlots.map { it.id })
        assertEquals(40.0, jumpUp.predictedMidY, 0.001)
    }

    @Test
    fun testKeychainPasswordMigrationAndScrubbingFromUserDefaults() {
        val storage = InMemoryKeyValueStorage()
        val store = InMemoryCredentialStore()
        val s1 = ServerConfig(name = "LegacyQB", url = "http://10.0.0.1:8080", username = "admin", password = "legacySecret123")
        val s2 = ServerConfig(name = "LegacyTR", url = "http://10.0.0.2:9091", username = "root", password = "trPassword456", type = ServerType.TRANSMISSION)

        val legacyData = TorrDeckJson.compact.encodeToString(listOf(s1, s2))
        storage.putString(PersistenceService.SAVED_SERVERS_KEY, legacyData)

        val migrated = PersistenceService.loadServers(storage = storage, credentialStore = store)
        assertEquals(2, migrated.size)
        assertEquals("legacySecret123", migrated[0].password)
        assertEquals("trPassword456", migrated[1].password)
        assertEquals("legacySecret123", store.password(s1.id))
        assertEquals("trPassword456", store.password(s2.id))

        val scrubbedRaw = storage.getString(PersistenceService.SAVED_SERVERS_KEY)!!
        val onDiskConfigs = TorrDeckJson.compact.decodeFromString<List<ServerConfig>>(scrubbedRaw)
        assertEquals("", onDiskConfigs[0].password)
        assertEquals("", onDiskConfigs[1].password)

        val reloaded = PersistenceService.loadServers(storage = storage, credentialStore = store)
        assertEquals("legacySecret123", reloaded[0].password)
        assertEquals("trPassword456", reloaded[1].password)

        val edited = reloaded.mapIndexed { idx, srv ->
            if (idx == 0) srv.copy(password = "updatedSecret789") else srv
        }
        PersistenceService.saveServers(edited, storage = storage, credentialStore = store)
        assertEquals("updatedSecret789", store.password(s1.id))

        val afterSaveRaw = storage.getString(PersistenceService.SAVED_SERVERS_KEY)!!
        val afterSaveDiskConfigs = TorrDeckJson.compact.decodeFromString<List<ServerConfig>>(afterSaveRaw)
        assertEquals("", afterSaveDiskConfigs[0].password)

        PersistenceService.deleteServerCredentials(s1.id, credentialStore = store)
        assertNull(store.password(s1.id))
    }

    @Test
    fun testWidgetSnapshotBuilderStoreAndDeepLinks() {
        val s1 = ServerConfig(name = "HomeNAS", url = "http://10.0.0.10:8080", type = ServerType.QBITTORRENT, isDefault = false, sortOrder = 0)
        val s2 = ServerConfig(name = "Seedbox", url = "http://10.0.0.20:9091", type = ServerType.TRANSMISSION, isDefault = true, sortOrder = 1)
        val s3 = ServerConfig(name = "OfflineBox", url = "http://10.0.0.30:8080", type = ServerType.QBITTORRENT, isDefault = false, sortOrder = 2)

        val activeDL = makeTorrent(serverID = s1.id, hash = "a1", name = "Linux.iso", state = TorrentUnifiedState.DOWNLOADING)
            .copy(dlSpeed = 20_971_520L, upSpeed = 1_048_576L, progress = 0.65)
        val activeUP = makeTorrent(serverID = s2.id, hash = "a2", name = "Archive.tar", state = TorrentUnifiedState.UPLOADING)
            .copy(dlSpeed = 0L, upSpeed = 10_485_760L, progress = 1.0)
        val paused = makeTorrent(serverID = s1.id, hash = "p1", name = "Paused.mkv", state = TorrentUnifiedState.PAUSED_DL)
        val errored = makeTorrent(serverID = s2.id, hash = "e1", name = "Broken.zip", state = TorrentUnifiedState.ERROR)

        val fixedNow = Instant.ofEpochSecond(1_760_000_000L)
        val snapshot = WidgetSnapshotBuilder.buildSnapshot(
            servers = listOf(s1, s2, s3),
            torrentsByServer = mapOf(
                s1.id to listOf(activeDL, paused),
                s2.id to listOf(activeUP, errored),
                s3.id to emptyList()
            ),
            transferStateByServer = mapOf(
                s1.id to ServerTransferState(
                    dlInfoSpeed = 20_971_520L,
                    upInfoSpeed = 1_048_576L,
                    dlInfoData = 500_000L,
                    upInfoData = 200_000L,
                    freeSpaceOnDisk = 1_099_511_627_776L
                ),
                s2.id to ServerTransferState(
                    dlInfoSpeed = 0L,
                    upInfoSpeed = 10_485_760L,
                    dlInfoData = 100_000L,
                    upInfoData = 800_000L,
                    freeSpaceOnDisk = 2_199_023_255_552L,
                    useAltSpeedLimits = true
                ),
                s3.id to ServerTransferState(
                    dlInfoSpeed = 99_999_999L,
                    upInfoSpeed = 99_999_999L,
                    freeSpaceOnDisk = 500_000_000_000L
                )
            ),
            connectionStates = mapOf(
                s1.id to ServerConnectionState.Connected("v5.0.4"),
                s2.id to ServerConnectionState.Connected("4.0.6"),
                s3.id to ServerConnectionState.Error("Timed out")
            ),
            accentHex = "#0A84FF",
            now = fixedNow
        )

        assertEquals(2, snapshot.onlineServerCount)
        assertEquals(3, snapshot.totalServerCount)
        assertEquals(20_971_520L, snapshot.totalDownloadSpeed)
        assertEquals(11_534_336L, snapshot.totalUploadSpeed)
        assertEquals(3_298_534_883_328L, snapshot.totalFreeSpaceOnDisk)
        assertEquals(4, snapshot.totalTorrentCount)
        assertEquals(2, snapshot.activeTorrentCount)
        assertEquals(1, snapshot.downloadingCount)
        assertEquals(1, snapshot.seedingCount)
        assertEquals(1, snapshot.pausedCount)
        assertEquals(1, snapshot.erroredCount)
        assertEquals(listOf("Linux.iso", "Archive.tar"), snapshot.topActiveTorrents.map { it.name })

        assertEquals(s2.id, snapshot.resolvedServer(null)?.id)
        assertEquals("HomeNAS", snapshot.resolvedServer(s1.id)?.name)
        assertEquals(false, snapshot.resolvedServer(s3.id)?.isConnected)
        assertEquals(0L, snapshot.resolvedServer(s3.id)?.dlSpeed)

        val tempDir = File(System.getProperty("java.io.tmpdir"), "TorrDeckWidgetTests-${UUID.randomUUID()}")
        val storage = InMemoryKeyValueStorage()
        try {
            WidgetDataStore.saveSnapshot(snapshot, overrideDirectory = tempDir, overrideStorage = storage)
            val loadedFromDir = WidgetDataStore.loadSnapshot(overrideDirectory = tempDir)
            assertNotNull(loadedFromDir)
            assertEquals(20_971_520L, loadedFromDir!!.totalDownloadSpeed)
            assertEquals(3, loadedFromDir.servers.size)

            val loadedFromStorage = WidgetDataStore.loadSnapshot(overrideStorage = storage)
            assertNotNull(loadedFromStorage)
            assertEquals(2, loadedFromStorage!!.onlineServerCount)
        } finally {
            tempDir.deleteRecursively()
        }

        assertEquals(WidgetDeepLinkTarget.Overview, TorrDeckWidgetConstants.parseDeepLink(TorrDeckWidgetConstants.OVERVIEW_URL))
        assertEquals(WidgetDeepLinkTarget.Torrents, TorrDeckWidgetConstants.parseDeepLink(TorrDeckWidgetConstants.TORRENTS_URL))
        assertEquals(WidgetDeepLinkTarget.Server(s2.id), TorrDeckWidgetConstants.parseDeepLink(TorrDeckWidgetConstants.serverURL(s2.id)))
        assertNull(TorrDeckWidgetConstants.parseDeepLink("magnet:?xt=urn:btih:123"))

        assertEquals("0 B/s", WidgetFormatters.speed(0))
        assertEquals("20.0 MB/s", WidgetFormatters.speed(20_971_520L))
        assertEquals("20.0M/s", WidgetFormatters.compactSpeed(20_971_520L))
    }

    @Test
    fun testSpeedHistoryResetsAcrossLongGapsAndCoalescesRapidSamples() {
        val base = Instant.ofEpochSecond(1_760_000_000L)

        val staleSession = listOf(
            SpeedSample(timestamp = base, downloadSpeed = 100L, uploadSpeed = 5_000_000L),
            SpeedSample(timestamp = base.plusSeconds(3), downloadSpeed = 200L, uploadSpeed = 5_100_000L),
            SpeedSample(timestamp = base.plusSeconds(900), downloadSpeed = 0L, uploadSpeed = 5_300_000L),
            SpeedSample(timestamp = base.plusSeconds(903), downloadSpeed = 0L, uploadSpeed = 5_400_000L)
        )

        val prunedRecent = TorrentEngine.pruneSpeedHistory(
            samples = staleSession,
            now = base.plusSeconds(905),
            pollingInterval = 3.0,
            maxSamples = 60
        )
        assertEquals(2, prunedRecent.size)
        assertEquals(base.plusSeconds(900), prunedRecent.first().timestamp)
        assertEquals(base.plusSeconds(903), prunedRecent.last().timestamp)

        val prunedExpired = TorrentEngine.pruneSpeedHistory(
            samples = staleSession,
            now = base.plusSeconds(1_200),
            pollingInterval = 3.0,
            maxSamples = 60
        )
        assertTrue(prunedExpired.isEmpty())

        val first = SpeedSample(timestamp = base, downloadSpeed = 1_000L, uploadSpeed = 2_000L)
        var history = TorrentEngine.recordSpeedSample(first, history = emptyList(), pollingInterval = 3.0)
        val burst = SpeedSample(timestamp = base.plusMillis(300), downloadSpeed = 1_500L, uploadSpeed = 2_500L)
        history = TorrentEngine.recordSpeedSample(burst, history = history, pollingInterval = 3.0)
        assertEquals(1, history.size)
        assertEquals(first.id, history[0].id)
        assertEquals(1_500L, history[0].downloadSpeed)
        assertEquals(2_500L, history[0].uploadSpeed)

        val next = SpeedSample(timestamp = base.plusMillis(3300), downloadSpeed = -50L, uploadSpeed = 3_000L)
        history = TorrentEngine.recordSpeedSample(next, history = history, pollingInterval = 3.0)
        assertEquals(2, history.size)
        assertEquals(0L, history[1].downloadSpeed)

        val outOfOrder = SpeedSample(timestamp = base.plusSeconds(2), downloadSpeed = 999L, uploadSpeed = 999L)
        history = TorrentEngine.recordSpeedSample(outOfOrder, history = history, pollingInterval = 3.0)
        assertEquals(2, history.size)
        assertEquals(3_000L, history[1].uploadSpeed)

        val afterGap = SpeedSample(timestamp = base.plusSeconds(600), downloadSpeed = 500L, uploadSpeed = 6_000L)
        history = TorrentEngine.recordSpeedSample(afterGap, history = history, pollingInterval = 3.0)
        assertEquals(1, history.size)
        assertEquals(6_000L, history[0].uploadSpeed)
    }

    @Test
    fun testSensitiveHeaderKeychainPersistenceAndSanitizedBackup() {
        val storage = InMemoryKeyValueStorage()
        val store = InMemoryCredentialStore()
        val cfIdHeader = ServerCustomHeader(key = "CF-Access-Client-Id", value = "id-secret-123", isSensitive = true, scope = HeaderScope.REMOTE_ONLY)
        val tagHeader = ServerCustomHeader(key = "X-Client-Tag", value = "torrdeck", isSensitive = false, scope = HeaderScope.ALL)

        val server = ServerConfig(
            name = "NAS",
            url = "https://qb.example.com",
            localURL = "http://192.168.1.50:8080",
            preferLocalURL = true,
            username = "admin",
            password = "pw-secret",
            type = ServerType.QBITTORRENT,
            allowInvalidTLS = true,
            customHeaders = listOf(cfIdHeader, tagHeader)
        )

        PersistenceService.saveServers(listOf(server), storage = storage, credentialStore = store)

        val rawText = storage.getString(PersistenceService.SAVED_SERVERS_KEY)!!
        assertFalse(rawText.contains("pw-secret"))
        assertFalse(rawText.contains("id-secret-123"))
        assertTrue(rawText.contains("torrdeck"))

        val loaded = PersistenceService.loadServers(storage = storage, credentialStore = store)
        assertEquals(1, loaded.size)
        assertEquals("pw-secret", loaded[0].password)
        assertEquals("http://192.168.1.50:8080", loaded[0].localURL)
        assertTrue(loaded[0].allowInvalidTLS)
        assertEquals("id-secret-123", loaded[0].customHeaders.firstOrNull { it.id == cfIdHeader.id }?.value)
        assertEquals("torrdeck", loaded[0].customHeaders.firstOrNull { it.id == tagHeader.id }?.value)

        val sanitizedData = PersistenceService.exportBackupData(servers = loaded, settings = GlobalSettings(), includeSecrets = false)
        val sanitizedArchive = PersistenceService.importBackupData(sanitizedData)
        assertEquals("", sanitizedArchive.savedServers[0].password)
        assertEquals("", sanitizedArchive.savedServers[0].customHeaders.firstOrNull { it.id == cfIdHeader.id }?.value)
        assertEquals("torrdeck", sanitizedArchive.savedServers[0].customHeaders.firstOrNull { it.id == tagHeader.id }?.value)

        val legacyJSON = """[{"id":"00000000-0000-0000-0000-000000000001","name":"Old","url":"http://10.0.0.2:8080","username":"u","password":"","type":"qb","group":"默认分组","isDefault":true,"sortOrder":0}]"""
        val decodedLegacy = TorrDeckJson.compact.decodeFromString<List<ServerConfig>>(legacyJSON)
        assertEquals(1, decodedLegacy.size)
        assertEquals("", decodedLegacy[0].localURL)
        assertTrue(decodedLegacy[0].preferLocalURL)
        assertFalse(decodedLegacy[0].allowInvalidTLS)
        assertTrue(decodedLegacy[0].customHeaders.isEmpty())

        PersistenceService.deleteServerCredentials(server.id, credentialStore = store)
        assertNull(store.password(server.id))
        assertTrue(store.headerSecrets(server.id).isEmpty())
    }

    @Test
    fun testTorrentLinkDetectorParsingAndFalsePositiveGuards() {
        val hex40 = "0123456789abcdef0123456789abcdef01234567"
        val base32 = "MFZWIZLTOQ2W23DPN5ZG43LFOJ2GS3TM"
        val input = """
            Check this magnet:?xt=urn:btih:aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa&dn=Ubuntu
            And bare hash: $hex40
            And base32 hash: $base32
            And direct file: https://tracker.example.org/files/ubuntu.torrent?passkey=xyz
            Duplicate magnet:?xt=urn:btih:aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa&dn=Ubuntu
        """.trimIndent()

        val detected = TorrentLinkDetector.detect(input)
        assertNotNull(detected)
        detected!!
        assertEquals(1, detected.magnetCount)
        assertEquals(2, detected.infoHashCount)
        assertEquals(1, detected.torrentURLCount)
        assertEquals(4, detected.normalizedLinks.size)
        assertTrue(detected.normalizedLinks.contains("magnet:?xt=urn:btih:$hex40"))
        assertTrue(detected.normalizedLinks.contains("magnet:?xt=urn:btih:${base32.lowercase()}"))
        assertEquals(detected.digest, TorrentLinkDetector.detect(input)?.digest)

        assertNull(TorrentLinkDetector.detect("550e8400-e29b-41d4-a716-446655440000"))
        assertNull(TorrentLinkDetector.detect("1234567890123456789012345678901234567890"))
        assertNull(TorrentLinkDetector.detect("a".repeat(40)))
        assertNull(TorrentLinkDetector.detect("https://example.com/normal-page"))
    }

    @Test
    fun testTrackerDiagnosticsClassificationAndFiltering() {
        val dht = TorrentTracker(null, "** [DHT] **", 0, -1, 0, 0, 0, 0, "This torrent is private")
        val pex = TorrentTracker(null, "** [PeX] **", 0, -1, 0, 0, 0, 0, "This torrent is private")
        val real = TorrentTracker(null, "https://tracker.alpha.org/announce?passkey=abcdef1234567890", 4, 0, 0, 0, 0, 0, "Unregistered torrent")

        assertFalse(TrackerDiagnosticsEngine.isRealTracker(dht))
        assertFalse(TrackerDiagnosticsEngine.isRealTracker(pex))
        assertTrue(TrackerDiagnosticsEngine.isRealTracker(real))

        assertEquals(TrackerIssueCategory.UNREGISTERED, TrackerDiagnosticsEngine.classifyMessage("Unregistered torrent", TorrentUnifiedState.STALLED_UP))
        assertEquals(TrackerIssueCategory.UNREGISTERED, TrackerDiagnosticsEngine.classifyMessage("种子已被删除或不存在", TorrentUnifiedState.STALLED_UP))
        assertEquals(TrackerIssueCategory.PASSKEY_AUTH, TrackerDiagnosticsEngine.classifyMessage("Invalid passkey (403 Forbidden)", TorrentUnifiedState.STALLED_UP))
        assertEquals(TrackerIssueCategory.TIMEOUT, TrackerDiagnosticsEngine.classifyMessage("Operation timed out after 30000ms", TorrentUnifiedState.STALLED_UP))
        assertEquals(TrackerIssueCategory.CONNECTION_REFUSED, TrackerDiagnosticsEngine.classifyMessage("Connection refused by host", TorrentUnifiedState.STALLED_UP))
        assertEquals(TrackerIssueCategory.CONNECTION_REFUSED, TrackerDiagnosticsEngine.classifyMessage("HTTP 502 Bad Gateway", TorrentUnifiedState.STALLED_UP))
        assertEquals(TrackerIssueCategory.CONNECTION_REFUSED, TrackerDiagnosticsEngine.classifyMessage("Tracker HTTP response 404 (Not Found)", TorrentUnifiedState.ERROR, isTrackerContext = true))

        val backupTierTorrent = makeTorrent(hash = "bak1", name = "BackupTier", state = TorrentUnifiedState.ERROR, tracker = "https://site.org/announce")
            .copy(errorString = "Working on another tracker: site.org/announce.php")
        val backupDiag = TrackerDiagnosticsEngine.buildDiagnostic(
            torrent = backupTierTorrent,
            serverName = "TR",
            trackers = listOf(
                TorrentTracker(0, "https://backup.site.org/announce", 4, 1, 0, 0, 0, 0, "Working on another tracker: site.org/announce.php")
            ),
            crossSeedCount = 0
        )
        assertNull(backupDiag)
        assertEquals(TrackerIssueCategory.CLIENT_OR_LIMIT, TrackerDiagnosticsEngine.classifyMessage("Too many requests (429)", TorrentUnifiedState.STALLED_UP))
        assertEquals(TrackerIssueCategory.LOCAL_ERROR, TrackerDiagnosticsEngine.classifyMessage("", TorrentUnifiedState.MISSING_FILES))

        val sid = newUuidString()
        val largePool = (0 until 360).map { i ->
            makeTorrent(serverID = sid, hash = "ok$i", name = "Healthy_$i", state = TorrentUnifiedState.STALLED_UP, tracker = "https://site.org/announce")
        }.toMutableList()
        val redSuspect = makeTorrent(serverID = sid, hash = "red1", name = "RedSeed", state = TorrentUnifiedState.STALLED_UP, tracker = "")
            .copy(trackersCount = 1)
        val pausedNoTracker = makeTorrent(serverID = sid, hash = "p1", name = "PausedSeed", state = TorrentUnifiedState.PAUSED_UP, tracker = "")
        largePool.add(redSuspect)
        largePool.add(pausedNoTracker)

        val fastCandidates = TrackerDiagnosticsEngine.selectScanCandidates(largePool, mode = TrackerScanMode.SMART_FAST)
        assertEquals(listOf("red1"), fastCandidates.map { it.hash })

        val deepCandidates = TrackerDiagnosticsEngine.selectScanCandidates(largePool, mode = TrackerScanMode.FULL_DEEP)
        assertEquals(largePool.size, deepCandidates.size)
    }

    @Test
    fun testTrackerDiagnosticsSummaryAggregationAndCrossSeed() {
        val sid = newUuidString()
        val tUnreg = makeTorrent(serverID = sid, hash = "h1", name = "Shared.Movie.mkv", size = 10_000L, state = TorrentUnifiedState.STALLED_UP, tracker = "")
            .copy(trackersCount = 1)
        val tCrossHealthy = makeTorrent(serverID = sid, hash = "h2", name = "Shared.Movie.mkv", size = 10_000L, state = TorrentUnifiedState.UPLOADING, tracker = "https://site-b.org/announce")
        val tPasskey = makeTorrent(serverID = sid, hash = "h3", name = "Pack.iso", size = 5_000L, state = TorrentUnifiedState.STALLED_UP, tracker = "")
            .copy(trackersCount = 1)
        val tPartialWarn = makeTorrent(serverID = sid, hash = "h4", name = "MultiTracker.mkv", size = 3_000L, state = TorrentUnifiedState.UPLOADING, tracker = "https://site-b.org/announce")

        val all = listOf(tUnreg, tCrossHealthy, tPasskey, tPartialWarn)
        val trackersMap = mapOf(
            tUnreg.id to listOf(
                TorrentTracker(null, "** [DHT] **", 0, -1, 0, 0, 0, 0, "This torrent is private"),
                TorrentTracker(null, "https://site-a.org/announce?passkey=aaa111222333444555", 4, 0, 0, 0, 0, 0, "Unregistered torrent")
            ),
            tCrossHealthy.id to listOf(
                TorrentTracker(null, "https://site-b.org/announce?passkey=bbb111222333444555", 2, 0, 3, 10, 1, 5, "")
            ),
            tPasskey.id to listOf(
                TorrentTracker(null, "https://site-a.org/announce?passkey=old111222333444555", 4, 0, 0, 0, 0, 0, "Invalid passkey")
            ),
            tPartialWarn.id to listOf(
                TorrentTracker(null, "https://site-b.org/announce?passkey=bbb111222333444555", 2, 0, 5, 8, 2, 4, ""),
                TorrentTracker(null, "https://backup.site-b.org/announce", 4, 1, 0, 0, 0, 0, "Connection timed out")
            )
        )

        val summary = TrackerDiagnosticsEngine.buildSummary(
            mode = TrackerScanMode.FULL_DEEP,
            allTorrentsInScope = all,
            scannedTorrentIDs = all.map { it.id }.toSet(),
            trackersByTorrentID = trackersMap,
            serverNamesByID = mapOf(sid to "NAS-QB"),
            allTorrentsPool = all
        )

        assertEquals(4, summary.totalTorrentsInScope)
        assertEquals(2, summary.redCount)
        assertEquals(1, summary.warningCount)
        assertEquals(1, summary.healthyCount)
        assertEquals(1, summary.unregisteredGroup?.items?.size)
        assertEquals(true, summary.unregisteredGroup?.items?.firstOrNull()?.hasCrossSeed)
        assertEquals(1, summary.unregisteredGroup?.items?.firstOrNull()?.crossSeedCount)
        assertEquals("site-a.org", summary.unregisteredGroup?.items?.firstOrNull()?.primaryTrackerDomain)
        assertEquals(
            listOf(TrackerIssueCategory.UNREGISTERED, TrackerIssueCategory.PASSKEY_AUTH, TrackerIssueCategory.TIMEOUT),
            summary.issueGroups.map { it.category }
        )

        val siteA = summary.siteHealthList.firstOrNull { it.domain == "site-a.org" }
        assertEquals(2, siteA?.issueCount)
        assertEquals(0, siteA?.healthyCount)
    }

    @Test
    fun testTrackerURLRewriteAndRedaction() {
        val queryURL = "http://old.tracker.org:8080/announce.php?passkey=1234567890abcdef1234567890abcdef&https=1"

        val hostRule = TrackerRewriteRule(
            mode = TrackerRewriteMode.REPLACE_HOST,
            oldHost = "old.tracker.org",
            newHost = "new.tracker.org",
            schemePreference = TrackerSchemePreference.HTTPS
        )
        val rewrittenHost = TrackerDiagnosticsEngine.rewriteTrackerURL(queryURL, hostRule)
        assertEquals("https://new.tracker.org:8080/announce.php?passkey=1234567890abcdef1234567890abcdef&https=1", rewrittenHost)

        val passkeyRule = TrackerRewriteRule(
            mode = TrackerRewriteMode.REPLACE_PASSKEY,
            newPasskey = "NEWKEY99998888777766665555444433"
        )
        val rewrittenKey = TrackerDiagnosticsEngine.rewriteTrackerURL(queryURL, passkeyRule)
        assertEquals("http://old.tracker.org:8080/announce.php?passkey=NEWKEY99998888777766665555444433&https=1", rewrittenKey)

        val pathURL = "https://tracker.gazelle.org/a1b2c3d4e5f60718293a4b5c6d7e8f90/announce"
        val rewrittenPath = TrackerDiagnosticsEngine.rewriteTrackerURL(pathURL, passkeyRule)
        assertEquals("https://tracker.gazelle.org/NEWKEY99998888777766665555444433/announce", rewrittenPath)

        val redactedQuery = TrackerDiagnosticsEngine.redactTrackerURL(queryURL)
        assertFalse(redactedQuery.contains("1234567890abcdef1234567890abcdef"))
        assertTrue(redactedQuery.contains("passkey=123***ef"))
        assertTrue(redactedQuery.contains("https=1"))

        val redactedPath = TrackerDiagnosticsEngine.redactTrackerURL(pathURL)
        assertFalse(redactedPath.contains("a1b2c3d4e5f60718293a4b5c6d7e8f90"))
        assertTrue(redactedPath.contains("/a1b***90/announce"))
    }

    @Test
    fun testLargeScaleCrossSeedIndexSafeDeletePreviewAndRewriteSummary() {
        val sid = newUuidString()
        val pool = ArrayList<TorrentItem>(1_200)
        val candidates = mutableListOf<TorrentItem>()
        val diagnostics = mutableListOf<TorrentTrackerDiagnostic>()

        for (i in 0 until 400) {
            val size = 1_000_000L + i * 1024L
            val name = "Batch.Release.$i.1080p.mkv"
            val unreg = makeTorrent(
                serverID = sid,
                hash = "unreg-$i",
                name = name,
                size = size,
                state = TorrentUnifiedState.STALLED_UP,
                tracker = ""
            ).copy(trackersCount = 1)
            pool.add(unreg)
            candidates.add(unreg)

            val tr = TorrentTracker(
                trId = i,
                url = "https://old.site.org/announce?passkey=abcdef1234567890abcdef1234567890",
                status = 4,
                tier = 0,
                numPeers = 0,
                numSeeds = 0,
                numLeeches = 0,
                numDownloaded = 0,
                msg = "Unregistered torrent"
            )
            val crossCount = if (i < 250) 2 else 0
            diagnostics.add(
                TorrentTrackerDiagnostic(
                    torrent = unreg,
                    serverName = "NAS",
                    trackers = listOf(tr),
                    failingTrackers = listOf(tr),
                    primaryCategory = TrackerIssueCategory.UNREGISTERED,
                    primaryMessage = "Unregistered torrent",
                    primaryTrackerURL = tr.url,
                    primaryTrackerDomain = "old.site.org",
                    hasWorkingTracker = false,
                    crossSeedCount = crossCount
                )
            )

            if (i < 250) {
                pool.add(makeTorrent(serverID = sid, hash = "peerA-$i", name = name, size = size, state = TorrentUnifiedState.UPLOADING, tracker = "https://healthy1.org/announce"))
                pool.add(makeTorrent(serverID = sid, hash = "peerB-$i", name = name, size = size, state = TorrentUnifiedState.UPLOADING, tracker = "https://healthy2.org/announce"))
            }
        }

        for (j in 0 until 300) {
            pool.add(makeTorrent(serverID = sid, hash = "other-$j", name = "Other.$j.iso", size = 5_000_000L))
        }

        val index = CrossSeedIndex(pool)
        val peerMap = index.buildCandidatePeerMap(candidates)
        val allCandidateIDs = candidates.map { it.id }.toSet()

        val previewProtected = TorrentEngine.computeSafeDeletePreview(
            candidates = candidates,
            selectedIDs = allCandidateIDs,
            peerMap = peerMap,
            deleteCrossSeed = false,
            deleteFiles = true
        )
        assertEquals(500, previewProtected.crossSeedCount)
        assertEquals(150, previewProtected.withFilesCount)
        assertEquals(250, previewProtected.torrentOnlyCount)

        val splitProtected = index.batchSafeDeleteSplit(
            selected = candidates,
            deleteCrossSeed = false,
            deleteDataIfNotCrossSeed = true
        )
        assertEquals(150, splitProtected.withFiles.size)
        assertEquals(250, splitProtected.torrentOnly.size)

        val previewDeleteAll = TorrentEngine.computeSafeDeletePreview(
            candidates = candidates,
            selectedIDs = allCandidateIDs,
            peerMap = peerMap,
            deleteCrossSeed = true,
            deleteFiles = true
        )
        assertEquals(900, previewDeleteAll.withFilesCount)
        assertEquals(0, previewDeleteAll.torrentOnlyCount)

        val rule = TrackerRewriteRule(mode = TrackerRewriteMode.REPLACE_HOST, oldHost = "old.site.org", newHost = "new.site.org", schemePreference = TrackerSchemePreference.KEEP_ORIGINAL)
        val rewriteSummary = TrackerDiagnosticsEngine.summarizeRewritePreview(items = diagnostics, rule = rule, sampleLimit = 3)
        assertEquals(400, rewriteSummary.matchedTrackerCount)
        assertEquals(400, rewriteSummary.affectedTorrentCount)
        assertEquals(3, rewriteSummary.samples.size)
        assertTrue(diagnostics[0].matchesQuery("batch.release.0"))
    }

    @Test
    fun testTrackerDiagnosticsEnhancedRulesIgnoreWarningsAndFilter() {
        assertEquals(
            TrackerIssueCategory.CONNECTION_REFUSED,
            TrackerDiagnosticsEngine.classifyMessage("Not Found", TorrentUnifiedState.STALLED_UP, isTrackerContext = true)
        )
        assertEquals(
            TrackerIssueCategory.LOCAL_ERROR,
            TrackerDiagnosticsEngine.classifyMessage("File not found", TorrentUnifiedState.ERROR, isTrackerContext = true)
        )
        assertEquals(
            TrackerIssueCategory.UNREGISTERED,
            TrackerDiagnosticsEngine.classifyMessage("torrent review not approved", TorrentUnifiedState.STALLED_UP, isTrackerContext = true)
        )
        assertEquals(
            TrackerIssueCategory.UNREGISTERED,
            TrackerDiagnosticsEngine.classifyMessage("种子待审核中", TorrentUnifiedState.STALLED_UP, isTrackerContext = true)
        )
        assertEquals(
            TrackerIssueCategory.UNREGISTERED,
            TrackerDiagnosticsEngine.classifyMessage("Torrent not exists", TorrentUnifiedState.STALLED_UP, isTrackerContext = true)
        )
        assertEquals(
            TrackerIssueCategory.UNREGISTERED,
            TrackerDiagnosticsEngine.classifyMessage("该种子没有在我们的 Tracker 上注册.", TorrentUnifiedState.STALLED_UP, isTrackerContext = true)
        )
        assertEquals(
            TrackerIssueCategory.CLIENT_OR_LIMIT,
            TrackerDiagnosticsEngine.classifyMessage("Port is blacklisted", TorrentUnifiedState.STALLED_UP, isTrackerContext = true)
        )
        assertEquals(
            TrackerIssueCategory.CLIENT_OR_LIMIT,
            TrackerDiagnosticsEngine.classifyMessage("Request too frequent(h)", TorrentUnifiedState.ERROR, isTrackerContext = false)
        )
        assertTrue(TrackerIssueCategory.UNREGISTERED.isDeletableCandidate)
        assertFalse(TrackerIssueCategory.CLIENT_OR_LIMIT.isDeletableCandidate)

        val trSid = newUuidString()
        val trTrackerErr = makeTorrent(serverID = trSid, hash = "tr1", name = "TRTrackerErr", state = TorrentUnifiedState.ERROR, tracker = "https://tracker.luckpt.de/announce")
            .copy(serverType = ServerType.TRANSMISSION, rawState = "tr_tracker_error_6", errorString = "Custom unrecognized tracker notice")
        val trTrackerDiag = TrackerDiagnosticsEngine.buildDiagnostic(trTrackerErr, serverName = "TR", trackers = emptyList(), crossSeedCount = 0)
        assertEquals(TrackerIssueCategory.OTHER_ERROR, trTrackerDiag?.primaryCategory)

        val trLocalErr = makeTorrent(serverID = trSid, hash = "tr2", name = "TRLocalErr", state = TorrentUnifiedState.ERROR, tracker = "https://tracker.luckpt.de/announce")
            .copy(serverType = ServerType.TRANSMISSION, rawState = "tr_local_error_0", errorString = "")
        val trLocalDiag = TrackerDiagnosticsEngine.buildDiagnostic(trLocalErr, serverName = "TR", trackers = emptyList(), crossSeedCount = 0)
        assertEquals(TrackerIssueCategory.LOCAL_ERROR, trLocalDiag?.primaryCategory)

        val sid = newUuidString()
        val otherServerID = newUuidString()
        val tRed = makeTorrent(serverID = sid, hash = "r1", name = "Red.mkv", state = TorrentUnifiedState.STALLED_UP, tracker = "").copy(trackersCount = 1)
        val tWarn = makeTorrent(serverID = sid, hash = "w1", name = "Multi.mkv", state = TorrentUnifiedState.UPLOADING, tracker = "https://ok.site.org/announce")
        val tHealthy = makeTorrent(serverID = sid, hash = "h1", name = "Healthy.mkv", state = TorrentUnifiedState.UPLOADING, tracker = "https://ok.site.org/announce")
        val tUnscanned = makeTorrent(serverID = sid, hash = "u1", name = "Skipped.mkv", state = TorrentUnifiedState.STALLED_UP, tracker = "https://ok.site.org/announce")
        val scope = listOf(tRed, tWarn, tHealthy, tUnscanned)

        val trackersMap = mapOf(
            tRed.id to listOf(
                TorrentTracker(null, "https://bad.site.org/announce", 4, 0, 0, 0, 0, 0, "Not Found")
            ),
            tWarn.id to listOf(
                TorrentTracker(null, "https://ok.site.org/announce", 2, 0, 4, 10, 1, 5, ""),
                TorrentTracker(null, "https://backup.site.org/announce", 4, 1, 0, 0, 0, 0, "torrent review not approved")
            ),
            tHealthy.id to listOf(
                TorrentTracker(null, "https://ok.site.org/announce", 2, 0, 2, 5, 0, 2, "")
            )
        )
        val scannedIDs = setOf(tRed.id, tWarn.id, tHealthy.id, "$otherServerID::extra")

        val ignoredSummary = TrackerDiagnosticsEngine.buildSummary(
            mode = TrackerScanMode.SMART_FAST,
            allTorrentsInScope = scope,
            scannedTorrentIDs = scannedIDs,
            trackersByTorrentID = trackersMap,
            serverNamesByID = mapOf(sid to "QB"),
            allTorrentsPool = scope,
            ignoreMultiTrackerWarnings = true
        )
        assertEquals(4, ignoredSummary.totalTorrentsInScope)
        assertEquals(3, ignoredSummary.scannedTorrentsCount)
        assertEquals(1, ignoredSummary.skippedUnscannedCount)
        assertEquals(1, ignoredSummary.redCount)
        assertEquals(0, ignoredSummary.warningCount)
        assertEquals(1, ignoredSummary.ignoredWarningCount)
        assertEquals(3, ignoredSummary.healthyCount)
        assertEquals(listOf("r1"), ignoredSummary.allIssues.map { it.torrent.hash })
        assertEquals(TrackerIssueCategory.CONNECTION_REFUSED, ignoredSummary.allIssues.firstOrNull()?.primaryCategory)

        val fullWarningSummary = TrackerDiagnosticsEngine.buildSummary(
            mode = TrackerScanMode.SMART_FAST,
            allTorrentsInScope = scope,
            scannedTorrentIDs = scannedIDs,
            trackersByTorrentID = trackersMap,
            serverNamesByID = mapOf(sid to "QB"),
            allTorrentsPool = scope,
            ignoreMultiTrackerWarnings = false
        )
        assertEquals(1, fullWarningSummary.redCount)
        assertEquals(1, fullWarningSummary.warningCount)
        assertEquals(0, fullWarningSummary.ignoredWarningCount)
        assertEquals(2, fullWarningSummary.healthyCount)

        val mediumPool = (0 until 200).map { i ->
            makeTorrent(serverID = sid, hash = "m$i", name = "Med_$i", state = TorrentUnifiedState.STALLED_UP, tracker = "https://site.org/announce")
        } + makeTorrent(serverID = sid, hash = "mpaused", name = "Paused", state = TorrentUnifiedState.PAUSED_UP, tracker = "https://site.org/announce")
        val mediumFast = TrackerDiagnosticsEngine.selectScanCandidates(mediumPool, mode = TrackerScanMode.SMART_FAST)
        assertEquals(200, mediumFast.size)

        val staleRed = makeTorrent(serverID = sid, hash = "stale", name = "StaleTrackerRed", state = TorrentUnifiedState.STALLED_UP, tracker = "https://stale.org/announce")
        val hugePool = (0 until 360).map { i ->
            makeTorrent(serverID = sid, hash = "h$i", name = "Huge_$i", state = TorrentUnifiedState.STALLED_UP, tracker = "https://site.org/announce")
        } + staleRed
        val hugeFastWithMemory = TrackerDiagnosticsEngine.selectScanCandidates(
            torrents = hugePool,
            mode = TrackerScanMode.SMART_FAST,
            previouslyAnomalousIDs = setOf(staleRed.id)
        )
        assertEquals(listOf("stale"), hugeFastWithMemory.map { it.hash })

        val hugePoolWithPaused = hugePool + makeTorrent(serverID = sid, hash = "hpaused", name = "PausedHuge", state = TorrentUnifiedState.PAUSED_UP, tracker = "https://site.org/announce")
        val hugeFastBatchCapable = TrackerDiagnosticsEngine.selectScanCandidates(
            torrents = hugePoolWithPaused,
            mode = TrackerScanMode.SMART_FAST,
            batchSupportedServerIDs = setOf(sid)
        )
        assertEquals(361, hugeFastBatchCapable.size)
        assertFalse(hugeFastBatchCapable.any { it.hash == "hpaused" })

        val filterState = TorrentFilterState(onlyTrackerIssues = true)
        assertFalse(filterState.isEmpty)
        val filtered = TorrentEngine.filter(
            torrents = listOf(tRed, tHealthy, staleRed),
            searchText = "",
            statusTab = StatusTabKey.ALL,
            filterState = filterState,
            diagnosedIssueIDs = setOf(staleRed.id)
        )
        assertEquals(setOf("r1", "stale"), filtered.map { it.hash }.toSet())

        val legacyFilter = TorrDeckJson.compact.decodeFromString<TorrentFilterState>("{}")
        assertFalse(legacyFilter.onlyTrackerIssues)
        val legacySettings = TorrDeckJson.compact.decodeFromString<GlobalSettings>("{}")
        assertTrue(legacySettings.ignoreMultiTrackerWarnings)
    }

    @Test
    fun testTorrentRowGestureStateMachineDistinguishesTapLongPressAndSwipe() {
        val sm = TorrentRowGestureStateMachine()

        // 1. Short tap -> OpenDetail
        sm.begin(at = 10.0, isRowOpened = false, hasAnyOpenSwipe = false, isListScrolling = false)
        sm.update(dx = -3.0, dy = 4.0, at = 10.08)
        assertEquals(TorrentRowGestureStateMachine.Phase.PRESSING, sm.phase)
        assertEquals(TorrentRowGestureStateMachine.EndAction.OpenDetail, sm.end(dx = -3.0, dy = 4.0, predictedDx = -3.0, at = 10.16))

        // 2. Long press armed -> EnterMultiSelect
        sm.begin(at = 20.0, isRowOpened = false, hasAnyOpenSwipe = false, isListScrolling = false)
        assertTrue(sm.armLongPressIfEligible(at = 20.35))
        assertEquals(TorrentRowGestureStateMachine.Phase.LONG_PRESS_ARMED, sm.phase)
        assertEquals(TorrentRowGestureStateMachine.EndAction.EnterMultiSelect, sm.end(dx = 2.0, dy = -2.0, predictedDx = 2.0, at = 20.52))

        // 3. Long press >= 0.35s without timer arming -> EnterMultiSelect
        sm.begin(at = 30.0, isRowOpened = false, hasAnyOpenSwipe = false, isListScrolling = false)
        assertEquals(TorrentRowGestureStateMachine.EndAction.EnterMultiSelect, sm.end(dx = 0.0, dy = 0.0, predictedDx = 0.0, at = 30.38))

        // 4. Hold >= 0.35s then swipe left -> disarms long press & opens delete
        sm.begin(at = 40.0, isRowOpened = false, hasAnyOpenSwipe = false, isListScrolling = false)
        assertTrue(sm.armLongPressIfEligible(at = 40.35))
        val holdSwipeStart = sm.update(dx = -12.0, dy = 4.0, at = 40.42)
        assertTrue(holdSwipeStart.disarmedLongPress)
        assertTrue(holdSwipeStart.beganHorizontalSwipe)
        assertEquals(TorrentRowGestureStateMachine.Phase.HORIZONTAL_SWIPE, sm.phase)
        val holdSwipeMid = sm.update(dx = -60.0, dy = 6.0, at = 40.50)
        assertEquals(-60.0, holdSwipeMid.liveOffset)
        assertEquals(TorrentRowGestureStateMachine.EndAction.SettleSwipe(shouldOpen = true), sm.end(dx = -60.0, dy = 6.0, predictedDx = -72.0, at = 40.55))

        // 5. Hold >= 0.35s then short swipe left -> settles closed
        sm.begin(at = 50.0, isRowOpened = false, hasAnyOpenSwipe = false, isListScrolling = false)
        assertTrue(sm.armLongPressIfEligible(at = 50.36))
        sm.update(dx = -18.0, dy = 2.0, at = 50.45)
        assertEquals(TorrentRowGestureStateMachine.EndAction.SettleSwipe(shouldOpen = false), sm.end(dx = -18.0, dy = 2.0, predictedDx = -20.0, at = 50.52))

        // 6. Immediate quick left swipe -> settles open
        sm.begin(at = 60.0, isRowOpened = false, hasAnyOpenSwipe = false, isListScrolling = false)
        val quickMove = sm.update(dx = -14.0, dy = 2.0, at = 60.04)
        assertTrue(quickMove.beganHorizontalSwipe)
        assertTrue(quickMove.didInvalidateStationary)
        assertEquals(TorrentRowGestureStateMachine.EndAction.SettleSwipe(shouldOpen = true), sm.end(dx = -48.0, dy = 4.0, predictedDx = -90.0, at = 60.12))

        // 7. Diagonal swipe -> VerticalOrIgnored, None
        sm.begin(at = 70.0, isRowOpened = false, hasAnyOpenSwipe = false, isListScrolling = false)
        val diagMove = sm.update(dx = -11.0, dy = 11.0, at = 70.06)
        assertFalse(diagMove.isHorizontalSwipe)
        assertTrue(diagMove.didInvalidateStationary)
        assertEquals(TorrentRowGestureStateMachine.Phase.VERTICAL_OR_IGNORED, sm.phase)
        assertEquals(TorrentRowGestureStateMachine.EndAction.None, sm.end(dx = -11.0, dy = 11.0, predictedDx = -12.0, at = 70.12))

        // 8. Swipe left then return to 0 -> SettleSwipe(false)
        sm.begin(at = 80.0, isRowOpened = false, hasAnyOpenSwipe = false, isListScrolling = false)
        sm.update(dx = -24.0, dy = 1.0, at = 80.08)
        sm.update(dx = 0.0, dy = 0.0, at = 80.16)
        assertEquals(TorrentRowGestureStateMachine.EndAction.SettleSwipe(shouldOpen = false), sm.end(dx = 0.0, dy = 0.0, predictedDx = 0.0, at = 80.20))

        // 9. Vertical scroll & rightward swipe on closed row -> ignored
        sm.begin(at = 90.0, isRowOpened = false, hasAnyOpenSwipe = false, isListScrolling = false)
        sm.update(dx = 2.0, dy = -28.0, at = 90.06)
        assertEquals(TorrentRowGestureStateMachine.Phase.VERTICAL_OR_IGNORED, sm.phase)
        assertEquals(TorrentRowGestureStateMachine.EndAction.None, sm.end(dx = 2.0, dy = -28.0, predictedDx = 2.0, at = 90.15))

        sm.begin(at = 95.0, isRowOpened = false, hasAnyOpenSwipe = false, isListScrolling = false)
        sm.update(dx = 24.0, dy = 0.0, at = 95.06)
        assertEquals(TorrentRowGestureStateMachine.Phase.VERTICAL_OR_IGNORED, sm.phase)
        assertEquals(TorrentRowGestureStateMachine.EndAction.None, sm.end(dx = 24.0, dy = 0.0, predictedDx = 30.0, at = 95.12))

        // 10. Any open swipe: tap closes; drag open row right closes
        sm.begin(at = 100.0, isRowOpened = false, hasAnyOpenSwipe = true, isListScrolling = false)
        assertFalse(sm.armLongPressIfEligible(at = 100.40))
        assertEquals(TorrentRowGestureStateMachine.EndAction.CloseOpenedSwipe, sm.end(dx = 0.0, dy = 0.0, predictedDx = 0.0, at = 100.12))

        sm.begin(at = 110.0, isRowOpened = true, hasAnyOpenSwipe = true, isListScrolling = false)
        val closeSwipe = sm.update(dx = 45.0, dy = 2.0, at = 110.08)
        assertTrue(closeSwipe.beganHorizontalSwipe)
        assertEquals(TorrentRowGestureStateMachine.EndAction.SettleSwipe(shouldOpen = false), sm.end(dx = 45.0, dy = 2.0, predictedDx = 65.0, at = 110.15))

        // 11. Tap while scrolling -> None
        sm.begin(at = 120.0, isRowOpened = false, hasAnyOpenSwipe = false, isListScrolling = true)
        assertFalse(sm.armLongPressIfEligible(at = 120.40))
        assertEquals(TorrentRowGestureStateMachine.EndAction.None, sm.end(dx = 0.0, dy = 0.0, predictedDx = 0.0, at = 120.10))

        // 12. Cancel mid-swipe -> SettleSwipe(false)
        sm.begin(at = 130.0, isRowOpened = false, hasAnyOpenSwipe = false, isListScrolling = false)
        sm.update(dx = -30.0, dy = 0.0, at = 130.05)
        assertEquals(TorrentRowGestureStateMachine.EndAction.SettleSwipe(shouldOpen = false), sm.cancel())

        // 13. Multi-select mode
        sm.begin(at = 140.0, isRowOpened = false, hasAnyOpenSwipe = false, isListScrolling = false, isMultiSelectMode = true)
        assertFalse(sm.armLongPressIfEligible(at = 140.40))
        assertEquals(TorrentRowGestureStateMachine.EndAction.ToggleSelection, sm.end(dx = 1.0, dy = -2.0, predictedDx = 1.0, at = 140.12))

        sm.begin(at = 150.0, isRowOpened = false, hasAnyOpenSwipe = false, isListScrolling = false, isMultiSelectMode = true)
        val multiSwipe = sm.update(dx = -24.0, dy = 2.0, at = 150.05)
        assertFalse(multiSwipe.isHorizontalSwipe)
        assertEquals(TorrentRowGestureStateMachine.Phase.VERTICAL_OR_IGNORED, sm.phase)
        assertEquals(TorrentRowGestureStateMachine.EndAction.None, sm.end(dx = -24.0, dy = 2.0, predictedDx = -30.0, at = 150.10))

        // 14. Exiting multi-select
        sm.begin(at = 160.0, isRowOpened = false, hasAnyOpenSwipe = false, isListScrolling = false, isMultiSelectMode = false)
        val postExitScroll = sm.update(dx = 0.0, dy = -20.0, at = 160.05)
        assertFalse(postExitScroll.isHorizontalSwipe)
        assertEquals(TorrentRowGestureStateMachine.Phase.VERTICAL_OR_IGNORED, sm.phase)
        assertEquals(TorrentRowGestureStateMachine.EndAction.None, sm.end(dx = 0.0, dy = -20.0, predictedDx = 0.0, at = 160.12))

        sm.begin(at = 170.0, isRowOpened = false, hasAnyOpenSwipe = false, isListScrolling = false, isMultiSelectMode = false)
        assertEquals(TorrentRowGestureStateMachine.EndAction.OpenDetail, sm.end(dx = 0.0, dy = 0.0, predictedDx = 0.0, at = 170.08))
    }

    @Test
    fun testComputeFilterFacetsMatchesFacetPoolAcrossAllDimensions() {
        val sid = newUuidString()
        val pool = listOf(
            makeTorrent(serverID = sid, hash = "h1", name = "A.mkv", size = 500L * 1024 * 1024, state = TorrentUnifiedState.DOWNLOADING, category = "Movies", tags = listOf("4K", "HDR"), tracker = "https://a.org/ann", savePath = "/dl/movies"),
            makeTorrent(serverID = sid, hash = "h2", name = "B.mkv", size = 200L * 1024 * 1024, state = TorrentUnifiedState.UPLOADING, category = "", tags = emptyList(), tracker = "https://b.org/ann", savePath = "/dl/other"),
            makeTorrent(serverID = sid, hash = "h3", name = "C.mkv", size = 900L * 1024 * 1024, state = TorrentUnifiedState.ERROR, category = "Movies", tags = listOf("4K"), tracker = "https://a.org/ann", savePath = "/dl/movies")
        )
        val filter = TorrentFilterState(
            selectedCategories = setOf("Movies"),
            selectedTags = setOf("4K"),
            minSizeMB = 100.0
        )

        val crossFacets = TorrentEngine.computeFilterFacets(pool, filter, crossCalculation = true)
        assertEquals(1, crossFacets.issueMatchCount)
        assertEquals(mapOf("downloading" to 1, "error" to 1), crossFacets.stateFacets.associate { it.key to it.count })
        assertEquals(mapOf("a.org" to 2), crossFacets.trackerFacets.associate { it.key to it.count })
        assertEquals(mapOf("Movies" to 2), crossFacets.categoryFacets.associate { it.key to it.count })
        assertEquals(mapOf("4K" to 2, "HDR" to 1), crossFacets.tagFacets.associate { it.key to it.count })
        assertEquals(mapOf("/dl/movies" to 2), crossFacets.savePathFacets.associate { it.key to it.count })

        val nonCross = TorrentEngine.computeFilterFacets(pool, filter, crossCalculation = false)
        assertEquals(3, nonCross.stateFacets.sumOf { it.count })
        assertTrue(nonCross.categoryFacets.any { it.key == "未分类" && it.count == 1 })
        assertTrue(nonCross.tagFacets.any { it.key == "无标签" && it.count == 1 })
    }

    @Test
    fun testTrackerDiagnosticsSuspectedAnomalyHandlesSanitizedSwrAndInlineIssueFlags() {
        val sid = newUuidString()
        // Sanitized SWR snapshot: tracker="" (stripped to protect passkey) but trackerDomain preserved!
        val healthySwr = makeTorrent(
            serverID = sid,
            hash = "swr_ok",
            name = "HealthySwr",
            state = TorrentUnifiedState.UPLOADING,
            tracker = ""
        ).copy(trackerDomain = "tracker1.example.org", trackersCount = 2)
        assertFalse(
            "Sanitized SWR torrent with preserved trackerDomain must NOT be flagged as red",
            TrackerDiagnosticsEngine.isSuspectedAnomaly(healthySwr)
        )

        // Live/SWR qB red torrent: tracker="" AND trackerDomain="无 Tracker" with trackersCount > 0
        val redNoDomain = makeTorrent(
            serverID = sid,
            hash = "qb_red",
            name = "RedSeed",
            state = TorrentUnifiedState.STALLED_UP,
            tracker = ""
        ).copy(trackerDomain = "无 Tracker", trackersCount = 2)
        assertTrue(TrackerDiagnosticsEngine.isSuspectedAnomaly(redNoDomain))

        // qB 5.2+ inline tracker issue flag catches active torrent even when trackerDomain is preserved
        val inlineErr = healthySwr.copy(hash = "inline_err", id = "$sid::inline_err", hasTrackerError = true)
        assertTrue(TrackerDiagnosticsEngine.isSuspectedAnomaly(inlineErr))

        // Paused torrent with stale inline warning should not trigger red count
        val pausedWarn = healthySwr.copy(
            hash = "paused_warn",
            id = "$sid::paused_warn",
            state = TorrentUnifiedState.PAUSED_UP,
            hasTrackerWarning = true
        )
        assertFalse(TrackerDiagnosticsEngine.isSuspectedAnomaly(pausedWarn))
    }

    @Test
    fun testComputeFilterFacetsPreservesDeterministicInsertionOrderOnTie() {
        val sid = newUuidString()
        val categories = listOf("Zebra", "Alpha", "Middle", "Beta", "Gamma", "Delta")
        val pool = categories.mapIndexed { idx, cat ->
            makeTorrent(
                serverID = sid,
                hash = "tie_$idx",
                name = "Item_$idx",
                state = TorrentUnifiedState.UPLOADING,
                category = cat,
                tracker = "https://site$idx.example.org/announce",
                savePath = "/dl/p$idx"
            )
        }
        val facets = TorrentEngine.computeFilterFacets(pool, TorrentFilterState(), crossCalculation = false)
        assertEquals(categories, facets.categoryFacets.map { it.key })
        assertEquals(
            categories.indices.map { "site$it.example.org" },
            facets.trackerFacets.map { it.key }
        )
        assertEquals(
            categories.indices.map { "/dl/p$it" },
            facets.savePathFacets.map { it.key }
        )
    }

    @Test
    fun testWidgetSnapshotBuilderPreservesPreviousFreeSpaceOnZeroReport() {
        val srv1 = ServerConfig.create(id = "s1", name = "QB1", url = "https://s1.example.com")
        val srv2 = ServerConfig.create(id = "s2", name = "QB2", url = "https://s2.example.com")
        val prev = WidgetSnapshotBuilder.buildSnapshot(
            servers = listOf(srv1, srv2),
            torrentsByServer = emptyMap(),
            transferStateByServer = mapOf(
                srv1.id to ServerTransferState(freeSpaceOnDisk = 500_000_000_000L),
                srv2.id to ServerTransferState(freeSpaceOnDisk = 300_000_000_000L)
            ),
            connectionStates = mapOf(
                srv1.id to ServerConnectionState.Connected("v5.2.0"),
                srv2.id to ServerConnectionState.Connected("v5.2.0")
            ),
            accentHex = "#0A84FF"
        )

        // Headless widget refresh reports freeSpaceOnDisk=0L for connected srv1 and offline for srv2
        val updated = WidgetSnapshotBuilder.buildSnapshot(
            servers = listOf(srv1, srv2),
            torrentsByServer = emptyMap(),
            transferStateByServer = mapOf(
                srv1.id to ServerTransferState(dlInfoSpeed = 1024L, freeSpaceOnDisk = 0L),
                srv2.id to ServerTransferState(freeSpaceOnDisk = 0L)
            ),
            connectionStates = mapOf(
                srv1.id to ServerConnectionState.Connected("v5.2.0"),
                srv2.id to ServerConnectionState.Error("Offline")
            ),
            accentHex = "#0A84FF",
            previousSnapshot = prev
        )

        assertEquals(500_000_000_000L, updated.servers.first { it.id == srv1.id }.freeSpaceOnDisk)
        assertEquals(0L, updated.servers.first { it.id == srv2.id }.freeSpaceOnDisk)
        assertEquals(500_000_000_000L, updated.totalFreeSpaceOnDisk)
    }

    @Test
    fun testFormatRatioLabelHandlesLongMinValueAndExtremeBoundaries() {
        assertEquals("R: 0.00", formatRatioLabel(0.0))
        assertEquals("R: 1.75", formatRatioLabel(1.75))
        assertEquals("R: -0.05", formatRatioLabel(-0.05))
        assertEquals("R: 0.05", formatRatioLabel(0.05))

        val hugeNeg = formatRatioLabel(-9.223372036854776e16)
        assertFalse("Must not produce double negative sign: $hugeNeg", hugeNeg.contains("--"))
        assertFalse("Must not produce negative fractional digits: $hugeNeg", hugeNeg.contains(".-"))
        assertTrue(hugeNeg.startsWith("R: -"))

        val extremeNeg = formatRatioLabel(-1e20)
        assertFalse("Must not overflow on -1e20: $extremeNeg", extremeNeg.contains("--"))
        val extremePos = formatRatioLabel(1e20)
        assertTrue("Must format +1e20 without Long.MAX_VALUE clamp: $extremePos", extremePos.startsWith("R: 100000000000000000000"))

        assertEquals("R: NaN", formatRatioLabel(Double.NaN))
    }
}

import CoreGraphics
import Foundation
import XCTest
@testable import TorrDeck

final class EngineTests: XCTestCase {
    private func makeTorrent(
        serverID: UUID = UUID(),
        hash: String,
        name: String,
        size: Int64 = 1000,
        state: TorrentUnifiedState = .downloading,
        category: String = "",
        tags: [String] = [],
        tracker: String = "https://tracker.one/announce",
        savePath: String = "/downloads"
    ) -> TorrentItem {
        TorrentItem(
            id: "\(serverID.uuidString)::\(hash)",
            serverID: serverID,
            serverType: .qbittorrent,
            trNumericID: nil,
            hash: hash,
            name: name,
            size: size,
            totalSize: size,
            progress: 0.5,
            state: state,
            rawState: state.rawValue,
            dlSpeed: 100,
            upSpeed: 50,
            eta: 60,
            ratio: 1.2,
            category: category,
            tags: tags,
            savePath: savePath,
            contentPath: "\(savePath)/\(name)",
            tracker: tracker,
            trackersCount: 1,
            numSeeds: 10,
            numComplete: 20,
            numLeechs: 2,
            numIncomplete: 5,
            downloaded: 500,
            uploaded: 600,
            amountLeft: 500,
            addedOn: 1_700_000_000,
            completionOn: 0,
            lastActivity: 1_700_000_100,
            timeActive: 100,
            seedingTime: 50,
            availability: 1.0,
            priority: 1,
            autoTmm: false,
            forceStart: false,
            superSeeding: false,
            sequentialDownload: false,
            firstLastPiecePrio: false,
            dlLimit: 0,
            upLimit: 0,
            ratioLimit: -2,
            seedingTimeLimit: -2,
            magnetUri: "",
            comment: "",
            errorString: "",
            trackerDomain: TorrentItem.extractTrackerDomain(from: tracker)
        )
    }

    func testCrossSeedDetectionAndSafeDeleteSplit() {
        let sid = UUID()
        let t1 = makeTorrent(serverID: sid, hash: "h1", name: "Movie.mkv", size: 5_000_000, tracker: "https://site-a.org/ann")
        let t2 = makeTorrent(serverID: sid, hash: "h2", name: "Movie.mkv", size: 5_000_000, tracker: "https://site-b.org/ann")
        let t3 = makeTorrent(serverID: sid, hash: "h3", name: "Other.iso", size: 2_000_000, tracker: "https://site-a.org/ann")

        let pool = [t1, t2, t3]
        let matches = TorrentEngine.findCrossSeeds(for: [t1], within: pool)
        XCTAssertEqual(matches.map(\.torrent.hash), ["h2"])

        let safeSplit = TorrentEngine.batchSafeDeleteSplit(
            selected: [t1, t3],
            allTorrents: pool,
            deleteCrossSeed: false,
            deleteDataIfNotCrossSeed: true
        )
        XCTAssertEqual(safeSplit.withFiles.map(\.hash), ["h3"])
        XCTAssertEqual(safeSplit.torrentOnly.map(\.hash), ["h1"])

        let allDeleteSplit = TorrentEngine.batchSafeDeleteSplit(
            selected: [t1],
            allTorrents: pool,
            deleteCrossSeed: true,
            deleteDataIfNotCrossSeed: true
        )
        XCTAssertEqual(Set(allDeleteSplit.withFiles.map(\.hash)), Set(["h1", "h2"]))
        XCTAssertTrue(allDeleteSplit.torrentOnly.isEmpty)
    }

    func testFileTreeBuilderHierarchy() {
        let entries = [
            TorrentFileEntry(id: 0, name: "Show/Season1/ep01.mkv", size: 1000, progress: 1.0, priority: 1, isSeed: true, availability: 1),
            TorrentFileEntry(id: 1, name: "Show/Season1/ep02.mkv", size: 2000, progress: 0.5, priority: 0, isSeed: false, availability: 1),
            TorrentFileEntry(id: 2, name: "Show/poster.jpg", size: 500, progress: 1.0, priority: 6, isSeed: true, availability: 1)
        ]
        let roots = FileTreeBuilder.buildTree(from: entries)
        XCTAssertEqual(roots.count, 1)
        let showNode = roots[0]
        XCTAssertTrue(showNode.isFolder)
        XCTAssertEqual(showNode.size, 3500)
        XCTAssertTrue(showNode.isPartiallySelected)
        XCTAssertEqual(Set(showNode.fileIndicesRecursive), Set([0, 1, 2]))
    }

    func testBackupArchiveRoundtripAndFormatters() throws {
        let srv = ServerConfig(name: "NAS", url: "http://192.168.1.10:8080", username: "admin", password: "pw", type: .qbittorrent, group: "Home", isDefault: true)
        var settings = GlobalSettings()
        settings.pollingIntervalSeconds = 5
        settings.backgroundAlpha = 0.4

        let data = try PersistenceService.exportBackupData(servers: [srv], settings: settings)
        let restored = try PersistenceService.importBackupData(data)
        XCTAssertEqual(restored.savedServers.count, 1)
        XCTAssertEqual(restored.savedServers.first?.name, "NAS")
        XCTAssertEqual(restored.savedGlobalData.pollingIntervalSeconds, 5)
        XCTAssertEqual(restored.savedGlobalData.backgroundAlpha, 0.4, accuracy: 0.001)

        XCTAssertEqual(Formatters.duration(3665), "1h 1m")
        XCTAssertEqual(Formatters.speed(0), "0 B/s")
        XCTAssertEqual(Formatters.serverVersion("v4.3.9"), "v4.3.9")
        XCTAssertEqual(Formatters.serverVersion("V5.0.3"), "V5.0.3")
        XCTAssertEqual(Formatters.serverVersion("4.0.6"), "v4.0.6")
        XCTAssertEqual(Formatters.serverVersion("  v4.6.5 \n"), "v4.6.5")
        XCTAssertEqual(Formatters.serverVersion(""), "")
        XCTAssertEqual(Formatters.serverVersion("   "), "")
    }

    func testBackgroundImageLayoutAndLegacySettingsDecoding() throws {
        let drawerSize = CGSize(width: 300, height: 800)
        let landscapePhoto = CGSize(width: 1920, height: 1080)

        let centered = BackgroundImageLayout(
            containerSize: drawerSize,
            imageSize: landscapePhoto,
            crop: BackgroundCropSettings()
        )
        XCTAssertEqual(centered.scaledSize.height, 800, accuracy: 0.5)
        XCTAssertGreaterThan(centered.scaledSize.width, 1400)
        XCTAssertEqual(centered.appliedOffset.width, 0, accuracy: 0.001)
        XCTAssertEqual(centered.maxOffset.height, 0, accuracy: 0.001)

        // Clamping beyond [-1, 1] keeps image covering the frame
        let panRightEdge = BackgroundImageLayout(
            containerSize: drawerSize,
            imageSize: landscapePhoto,
            crop: BackgroundCropSettings(scale: 1.5, offsetX: -3.0, offsetY: 2.0)
        )
        XCTAssertEqual(panRightEdge.appliedOffset.width, -panRightEdge.maxOffset.width, accuracy: 0.001)
        XCTAssertEqual(panRightEdge.appliedOffset.height, panRightEdge.maxOffset.height, accuracy: 0.001)

        // Legacy JSON missing backgroundCrop & drawerBackgroundCrop still decodes
        let legacyJSON = """
        {"pollingIntervalSeconds":7,"themeAccentHex":"#30D158"}
        """.data(using: .utf8)!
        let decoded = try JSONDecoder().decode(GlobalSettings.self, from: legacyJSON)
        XCTAssertEqual(decoded.pollingIntervalSeconds, 7)
        XCTAssertEqual(decoded.themeAccentHex, "#30D158")
        XCTAssertEqual(decoded.backgroundCrop, BackgroundCropSettings())
        XCTAssertEqual(decoded.drawerBackgroundCrop, BackgroundCropSettings())
    }

    @MainActor
    func testAppLoggerRecordsDebugInfoWarnErrorAndClears() {
        let logger = AppLogger.shared
        logger.clear()

        logger.debug("Test", "debug msg")
        logger.info("Test", "info msg")
        logger.warn("Test", "warn msg")
        logger.error("Test", "error msg")

        XCTAssertEqual(logger.entries.count, 4)
        XCTAssertEqual(logger.entries.first?.severity, .error)
        XCTAssertEqual(logger.entries.last?.severity, .debug)
        XCTAssertTrue(logger.formattedText().contains("[INFO] [Test] info msg"))

        logger.clear()
        XCTAssertTrue(logger.entries.isEmpty)
    }

    func testAggregateTransferStatesAcrossServers() {
        let s1 = ServerTransferState(
            dlInfoSpeed: 1_000_000,
            upInfoSpeed: 500_000,
            dlInfoData: 2_000_000_000,
            upInfoData: 1_500_000_000,
            alltimeDl: 100_000_000_000,
            alltimeUl: 250_000_000_000,
            freeSpaceOnDisk: 500_000_000_000,
            dlRateLimit: 0,
            upRateLimit: 100_000,
            useAltSpeedLimits: false
        )
        let s2 = ServerTransferState(
            dlInfoSpeed: 2_500_000,
            upInfoSpeed: 3_000_000,
            dlInfoData: 500_000_000,
            upInfoData: 4_000_000_000,
            alltimeDl: 50_000_000_000,
            alltimeUl: 300_000_000_000,
            freeSpaceOnDisk: 1_200_000_000_000,
            dlRateLimit: 200_000,
            upRateLimit: 0,
            useAltSpeedLimits: true
        )

        let total = TorrentEngine.aggregateTransferStates([s1, s2])
        XCTAssertEqual(total.dlInfoSpeed, 3_500_000)
        XCTAssertEqual(total.upInfoSpeed, 3_500_000)
        XCTAssertEqual(total.dlInfoData, 2_500_000_000)
        XCTAssertEqual(total.upInfoData, 5_500_000_000)
        XCTAssertEqual(total.alltimeDl, 150_000_000_000)
        XCTAssertEqual(total.alltimeUl, 550_000_000_000)
        XCTAssertEqual(total.freeSpaceOnDisk, 1_700_000_000_000)
        XCTAssertEqual(total.dlRateLimit, 200_000)
        XCTAssertEqual(total.upRateLimit, 100_000)
        XCTAssertTrue(total.useAltSpeedLimits)

        let empty = TorrentEngine.aggregateTransferStates([])
        XCTAssertEqual(empty, ServerTransferState())
    }

    func testServerReorderingUpdatesOrderAndSortIndices() {
        let s1 = ServerConfig(name: "A", url: "http://10.0.0.1:8080", sortOrder: 0)
        let s2 = ServerConfig(name: "B", url: "http://10.0.0.2:8080", sortOrder: 1)
        let s3 = ServerConfig(name: "C", url: "http://10.0.0.3:8080", sortOrder: 2)

        let movedDown = TorrentEngine.reorderServers([s1, s2, s3], movingID: s1.id, toTargetID: s3.id)
        XCTAssertEqual(movedDown.map(\.name), ["B", "C", "A"])
        XCTAssertEqual(movedDown.map(\.sortOrder), [0, 1, 2])

        let movedUp = TorrentEngine.reorderServers(movedDown, movingID: s1.id, toTargetID: s2.id)
        XCTAssertEqual(movedUp.map(\.name), ["A", "B", "C"])
        XCTAssertEqual(movedUp.map(\.sortOrder), [0, 1, 2])
    }

    func testServerDragReorderEvaluatorHandlesUpDownMultiStepAndUnequalHeights() throws {
        let idA = UUID()
        let idB = UUID()
        let idC = UUID()
        // A: 0..80 (mid 40), B: 92..192 (mid 142), C: 204..294 (mid 249), spacing = 12
        let slots = [
            ServerDragLayoutSlot(id: idA, minY: 0, height: 80),
            ServerDragLayoutSlot(id: idB, minY: 92, height: 100),
            ServerDragLayoutSlot(id: idC, minY: 204, height: 90)
        ]

        // Moving slightly below A's midY without crossing B's midY (142) should not reorder
        XCTAssertNil(TorrentEngine.evaluateServerDragReorder(
            orderedSlots: slots,
            draggingID: idA,
            desiredMidY: 141,
            spacing: 12
        ))

        // Crossing B's midY (142) moves A after B with exact predicted midY = 100 + 12 + 40 = 152
        let step1 = try XCTUnwrap(TorrentEngine.evaluateServerDragReorder(
            orderedSlots: slots,
            draggingID: idA,
            desiredMidY: 145,
            spacing: 12
        ))
        XCTAssertEqual(step1.targetID, idB)
        XCTAssertEqual(step1.predictedMidY, 152, accuracy: 0.001)
        XCTAssertEqual(step1.updatedSlots.map(\.id), [idB, idA, idC])
        XCTAssertEqual(step1.updatedSlots.map(\.minY), [0, 112, 204])

        // Holding finger at the same position (145) immediately after swap must NOT bounce back to B (mid 50)
        XCTAssertNil(TorrentEngine.evaluateServerDragReorder(
            orderedSlots: step1.updatedSlots,
            draggingID: idA,
            desiredMidY: 145,
            spacing: 12
        ))

        // Fast downward drag from A directly past C's midY (249) jumps to end in one decision
        let jumpDown = try XCTUnwrap(TorrentEngine.evaluateServerDragReorder(
            orderedSlots: slots,
            draggingID: idA,
            desiredMidY: 260,
            spacing: 12
        ))
        XCTAssertEqual(jumpDown.targetID, idC)
        XCTAssertEqual(jumpDown.updatedSlots.map(\.id), [idB, idC, idA])
        XCTAssertEqual(jumpDown.predictedMidY, 254, accuracy: 0.001)

        // Dragging A back up past B's midY (50) returns A to index 0 with predicted midY = 40
        let jumpUp = try XCTUnwrap(TorrentEngine.evaluateServerDragReorder(
            orderedSlots: jumpDown.updatedSlots,
            draggingID: idA,
            desiredMidY: 45,
            spacing: 12
        ))
        XCTAssertEqual(jumpUp.targetID, idB)
        XCTAssertEqual(jumpUp.updatedSlots.map(\.id), [idA, idB, idC])
        XCTAssertEqual(jumpUp.predictedMidY, 40, accuracy: 0.001)
    }

    func testKeychainPasswordMigrationAndScrubbingFromUserDefaults() throws {
        let suiteName = "io.github.almightymutsum1.torrdeck.tests.\(UUID().uuidString)"
        let defaults = try XCTUnwrap(UserDefaults(suiteName: suiteName))
        defer { defaults.removePersistentDomain(forName: suiteName) }

        let store = InMemoryCredentialStore()
        let s1 = ServerConfig(name: "LegacyQB", url: "http://10.0.0.1:8080", username: "admin", password: "legacySecret123")
        let s2 = ServerConfig(name: "LegacyTR", url: "http://10.0.0.2:9091", username: "root", password: "trPassword456", type: .transmission)

        // Simulate legacy version storing plaintext passwords directly in UserDefaults
        let legacyData = try JSONEncoder().encode([s1, s2])
        defaults.set(legacyData, forKey: "savedServers")

        // First load on upgraded version: should migrate to Keychain store, return hydrated servers, and scrub UserDefaults
        let migrated = PersistenceService.loadServers(defaults: defaults, credentialStore: store)
        XCTAssertEqual(migrated.count, 2)
        XCTAssertEqual(migrated[0].password, "legacySecret123")
        XCTAssertEqual(migrated[1].password, "trPassword456")
        XCTAssertEqual(store.loadPassword(for: s1.id), "legacySecret123")
        XCTAssertEqual(store.loadPassword(for: s2.id), "trPassword456")

        // Verify UserDefaults on disk no longer contains plaintext passwords
        let scrubbedRawData = try XCTUnwrap(defaults.data(forKey: "savedServers"))
        let onDiskConfigs = try JSONDecoder().decode([ServerConfig].self, from: scrubbedRawData)
        XCTAssertEqual(onDiskConfigs[0].password, "")
        XCTAssertEqual(onDiskConfigs[1].password, "")

        // Subsequent load: should hydrate passwords from credential store
        let reloaded = PersistenceService.loadServers(defaults: defaults, credentialStore: store)
        XCTAssertEqual(reloaded[0].password, "legacySecret123")
        XCTAssertEqual(reloaded[1].password, "trPassword456")

        // Updating password via saveServers: updates store and keeps UserDefaults scrubbed
        var edited = reloaded
        edited[0].password = "updatedSecret789"
        PersistenceService.saveServers(edited, defaults: defaults, credentialStore: store)
        XCTAssertEqual(store.loadPassword(for: s1.id), "updatedSecret789")

        let afterSaveRawData = try XCTUnwrap(defaults.data(forKey: "savedServers"))
        let afterSaveDiskConfigs = try JSONDecoder().decode([ServerConfig].self, from: afterSaveRawData)
        XCTAssertEqual(afterSaveDiskConfigs[0].password, "")

        // Deleting server credentials removes password from store
        PersistenceService.deleteServerCredentials(for: s1.id, credentialStore: store)
        XCTAssertNil(store.loadPassword(for: s1.id))
    }

    func testWidgetSnapshotBuilderStoreAndDeepLinks() throws {
        let s1 = ServerConfig(name: "HomeNAS", url: "http://10.0.0.10:8080", type: .qbittorrent, isDefault: false, sortOrder: 0)
        let s2 = ServerConfig(name: "Seedbox", url: "http://10.0.0.20:9091", type: .transmission, isDefault: true, sortOrder: 1)
        let s3 = ServerConfig(name: "OfflineBox", url: "http://10.0.0.30:8080", type: .qbittorrent, isDefault: false, sortOrder: 2)

        var activeDL = makeTorrent(serverID: s1.id, hash: "a1", name: "Linux.iso", state: .downloading)
        activeDL.dlSpeed = 20_971_520
        activeDL.upSpeed = 1_048_576
        activeDL.progress = 0.65

        var activeUP = makeTorrent(serverID: s2.id, hash: "a2", name: "Archive.tar", state: .uploading)
        activeUP.dlSpeed = 0
        activeUP.upSpeed = 10_485_760
        activeUP.progress = 1.0

        let paused = makeTorrent(serverID: s1.id, hash: "p1", name: "Paused.mkv", state: .pausedDL)
        let errored = makeTorrent(serverID: s2.id, hash: "e1", name: "Broken.zip", state: .error)

        let fixedNow = Date(timeIntervalSince1970: 1_760_000_000)
        let snapshot = WidgetSnapshotBuilder.buildSnapshot(
            servers: [s1, s2, s3],
            torrentsByServer: [
                s1.id: [activeDL, paused],
                s2.id: [activeUP, errored],
                s3.id: []
            ],
            transferStateByServer: [
                s1.id: ServerTransferState(dlInfoSpeed: 20_971_520, upInfoSpeed: 1_048_576, dlInfoData: 500_000, upInfoData: 200_000, freeSpaceOnDisk: 1_099_511_627_776),
                s2.id: ServerTransferState(dlInfoSpeed: 0, upInfoSpeed: 10_485_760, dlInfoData: 100_000, upInfoData: 800_000, freeSpaceOnDisk: 2_199_023_255_552, useAltSpeedLimits: true),
                // Disconnected server speeds must not pollute online totals
                s3.id: ServerTransferState(dlInfoSpeed: 99_999_999, upInfoSpeed: 99_999_999, freeSpaceOnDisk: 500_000_000_000)
            ],
            connectionStates: [
                s1.id: .connected(version: "v5.0.4"),
                s2.id: .connected(version: "4.0.6"),
                s3.id: .error("Timed out")
            ],
            accentHex: "#0A84FF",
            now: fixedNow
        )

        XCTAssertEqual(snapshot.onlineServerCount, 2)
        XCTAssertEqual(snapshot.totalServerCount, 3)
        XCTAssertEqual(snapshot.totalDownloadSpeed, 20_971_520)
        XCTAssertEqual(snapshot.totalUploadSpeed, 11_534_336)
        XCTAssertEqual(snapshot.totalFreeSpaceOnDisk, 3_298_534_883_328)
        XCTAssertEqual(snapshot.totalTorrentCount, 4)
        XCTAssertEqual(snapshot.activeTorrentCount, 2)
        XCTAssertEqual(snapshot.downloadingCount, 1)
        XCTAssertEqual(snapshot.seedingCount, 1)
        XCTAssertEqual(snapshot.pausedCount, 1)
        XCTAssertEqual(snapshot.erroredCount, 1)
        XCTAssertEqual(snapshot.topActiveTorrents.map(\.name), ["Linux.iso", "Archive.tar"])

        // Default server resolution and explicit server ID lookup
        XCTAssertEqual(snapshot.resolvedServer(matching: nil)?.id, s2.id)
        XCTAssertEqual(snapshot.resolvedServer(matching: s1.id)?.name, "HomeNAS")
        XCTAssertEqual(snapshot.resolvedServer(matching: s3.id)?.isConnected, false)
        XCTAssertEqual(snapshot.resolvedServer(matching: s3.id)?.dlSpeed, 0)

        // Isolated file & UserDefaults persistence roundtrip
        let tempDir = FileManager.default.temporaryDirectory.appendingPathComponent("TorrDeckWidgetTests-\(UUID().uuidString)", isDirectory: true)
        let suiteName = "io.github.almightymutsum1.torrdeck.widgettests.\(UUID().uuidString)"
        let defaults = try XCTUnwrap(UserDefaults(suiteName: suiteName))
        defer {
            try? FileManager.default.removeItem(at: tempDir)
            defaults.removePersistentDomain(forName: suiteName)
        }

        WidgetDataStore.saveSnapshot(snapshot, overrideDirectoryURL: tempDir, overrideDefaults: defaults)
        let loadedFromDir = try XCTUnwrap(WidgetDataStore.loadSnapshot(overrideDirectoryURL: tempDir))
        XCTAssertEqual(loadedFromDir.totalDownloadSpeed, 20_971_520)
        XCTAssertEqual(loadedFromDir.servers.count, 3)

        let loadedFromDefaults = try XCTUnwrap(WidgetDataStore.loadSnapshot(overrideDefaults: defaults))
        XCTAssertEqual(loadedFromDefaults.onlineServerCount, 2)

        // Dynamic App Group ID derivation for standard and sideloaded bundle IDs
        let standardCandidates = WidgetDataStore.candidateAppGroupIDs(for: "io.github.almightymutsum1.torrdeck.widget")
        XCTAssertEqual(standardCandidates.first, "group.io.github.almightymutsum1.torrdeck")

        let sideloadedCandidates = WidgetDataStore.candidateAppGroupIDs(for: "io.github.almightymutsum1.torrdeck.ABC123XYZ.widget")
        XCTAssertEqual(sideloadedCandidates.first, "group.io.github.almightymutsum1.torrdeck.ABC123XYZ")
        XCTAssertTrue(sideloadedCandidates.contains("group.io.github.almightymutsum1.torrdeck"))

        // Deep link parsing & compact formatters
        XCTAssertEqual(TorrDeckWidgetConstants.parseDeepLink(TorrDeckWidgetConstants.overviewURL), .overview)
        XCTAssertEqual(TorrDeckWidgetConstants.parseDeepLink(TorrDeckWidgetConstants.torrentsURL), .torrents)
        XCTAssertEqual(TorrDeckWidgetConstants.parseDeepLink(TorrDeckWidgetConstants.serverURL(id: s2.id)), .server(s2.id))
        XCTAssertNil(TorrDeckWidgetConstants.parseDeepLink(URL(string: "magnet:?xt=urn:btih:123")!))

        XCTAssertEqual(WidgetFormatters.speed(0), "0 B/s")
        XCTAssertEqual(WidgetFormatters.speed(20_971_520), "20.0 MB/s")
        XCTAssertEqual(WidgetFormatters.compactSpeed(20_971_520), "20.0M/s")
    }

    func testSpeedHistoryResetsAcrossLongGapsAndCoalescesRapidSamples() {
        let base = Date(timeIntervalSince1970: 1_760_000_000)

        // Old session 15 minutes ago followed by a long gap -> should reset to only the latest contiguous session
        let staleSession = [
            SpeedSample(timestamp: base, downloadSpeed: 100, uploadSpeed: 5_000_000),
            SpeedSample(timestamp: base.addingTimeInterval(3), downloadSpeed: 200, uploadSpeed: 5_100_000),
            SpeedSample(timestamp: base.addingTimeInterval(900), downloadSpeed: 0, uploadSpeed: 5_300_000),
            SpeedSample(timestamp: base.addingTimeInterval(903), downloadSpeed: 0, uploadSpeed: 5_400_000)
        ]

        let prunedRecent = TorrentEngine.pruneSpeedHistory(
            staleSession,
            now: base.addingTimeInterval(905),
            pollingInterval: 3.0,
            maxSamples: 60
        )
        XCTAssertEqual(prunedRecent.count, 2)
        XCTAssertEqual(prunedRecent.first?.timestamp, base.addingTimeInterval(900))
        XCTAssertEqual(prunedRecent.last?.timestamp, base.addingTimeInterval(903))

        // If the latest sample itself is older than maxGap from now, discard completely
        let prunedExpired = TorrentEngine.pruneSpeedHistory(
            staleSession,
            now: base.addingTimeInterval(1_200),
            pollingInterval: 3.0,
            maxSamples: 60
        )
        XCTAssertTrue(prunedExpired.isEmpty)

        // Rapid concurrent refresh within minSampleInterval coalesces into the latest point while preserving ID
        let first = SpeedSample(timestamp: base, downloadSpeed: 1_000, uploadSpeed: 2_000)
        var history = TorrentEngine.recordSpeedSample(first, into: [], pollingInterval: 3.0)
        let burst = SpeedSample(timestamp: base.addingTimeInterval(0.3), downloadSpeed: 1_500, uploadSpeed: 2_500)
        history = TorrentEngine.recordSpeedSample(burst, into: history, pollingInterval: 3.0)
        XCTAssertEqual(history.count, 1)
        XCTAssertEqual(history[0].id, first.id)
        XCTAssertEqual(history[0].downloadSpeed, 1_500)
        XCTAssertEqual(history[0].uploadSpeed, 2_500)

        // Normal polling interval appends a distinct sample; out-of-order sample is ignored; negative speeds clamped
        let next = SpeedSample(timestamp: base.addingTimeInterval(3.3), downloadSpeed: -50, uploadSpeed: 3_000)
        history = TorrentEngine.recordSpeedSample(next, into: history, pollingInterval: 3.0)
        XCTAssertEqual(history.count, 2)
        XCTAssertEqual(history[1].downloadSpeed, 0)

        let outOfOrder = SpeedSample(timestamp: base.addingTimeInterval(2.0), downloadSpeed: 999, uploadSpeed: 999)
        history = TorrentEngine.recordSpeedSample(outOfOrder, into: history, pollingInterval: 3.0)
        XCTAssertEqual(history.count, 2)
        XCTAssertEqual(history[1].uploadSpeed, 3_000)

        // Long background gap on next sample drops pre-gap points and starts fresh
        let afterGap = SpeedSample(timestamp: base.addingTimeInterval(600), downloadSpeed: 500, uploadSpeed: 6_000)
        history = TorrentEngine.recordSpeedSample(afterGap, into: history, pollingInterval: 3.0)
        XCTAssertEqual(history.count, 1)
        XCTAssertEqual(history[0].uploadSpeed, 6_000)
    }

    func testSensitiveHeaderKeychainPersistenceAndSanitizedBackup() throws {
        let suiteName = "io.github.almightymutsum1.torrdeck.tests.headers.\(UUID().uuidString)"
        let defaults = UserDefaults(suiteName: suiteName)!
        defer { defaults.removePersistentDomain(forName: suiteName) }

        let store = InMemoryCredentialStore()
        let cfIdHeader = ServerCustomHeader(key: "CF-Access-Client-Id", value: "id-secret-123", isSensitive: true, scope: .remoteOnly)
        let tagHeader = ServerCustomHeader(key: "X-Client-Tag", value: "torrdeck", isSensitive: false, scope: .all)

        let server = ServerConfig(
            name: "NAS",
            url: "https://qb.example.com",
            localURL: "http://192.168.1.50:8080",
            preferLocalURL: true,
            username: "admin",
            password: "pw-secret",
            type: .qbittorrent,
            allowInvalidTLS: true,
            customHeaders: [cfIdHeader, tagHeader]
        )

        PersistenceService.saveServers([server], defaults: defaults, credentialStore: store)

        // Disk JSON must not contain plaintext password or sensitive header value
        let rawData = try XCTUnwrap(defaults.data(forKey: "savedServers"))
        let rawText = try XCTUnwrap(String(data: rawData, encoding: .utf8))
        XCTAssertFalse(rawText.contains("pw-secret"))
        XCTAssertFalse(rawText.contains("id-secret-123"))
        XCTAssertTrue(rawText.contains("torrdeck"))

        // Loading restores both password and sensitive header from credential store
        let loaded = PersistenceService.loadServers(defaults: defaults, credentialStore: store)
        XCTAssertEqual(loaded.count, 1)
        XCTAssertEqual(loaded[0].password, "pw-secret")
        XCTAssertEqual(loaded[0].localURL, "http://192.168.1.50:8080")
        XCTAssertTrue(loaded[0].allowInvalidTLS)
        XCTAssertEqual(loaded[0].customHeaders.first(where: { $0.id == cfIdHeader.id })?.value, "id-secret-123")
        XCTAssertEqual(loaded[0].customHeaders.first(where: { $0.id == tagHeader.id })?.value, "torrdeck")

        // Sanitized backup strips password and sensitive headers while preserving non-sensitive ones
        let sanitizedData = try PersistenceService.exportBackupData(servers: loaded, settings: GlobalSettings(), includeSecrets: false)
        let sanitizedArchive = try PersistenceService.importBackupData(sanitizedData)
        XCTAssertEqual(sanitizedArchive.savedServers[0].password, "")
        XCTAssertEqual(sanitizedArchive.savedServers[0].customHeaders.first(where: { $0.id == cfIdHeader.id })?.value, "")
        XCTAssertEqual(sanitizedArchive.savedServers[0].customHeaders.first(where: { $0.id == tagHeader.id })?.value, "torrdeck")

        // Legacy ServerConfig JSON without new fields decodes cleanly with defaults
        let legacyJSON = #"[{"id":"00000000-0000-0000-0000-000000000001","name":"Old","url":"http://10.0.0.2:8080","username":"u","password":"","type":"qb","group":"默认分组","isDefault":true,"sortOrder":0}]"#
        let decodedLegacy = try JSONDecoder().decode([ServerConfig].self, from: Data(legacyJSON.utf8))
        XCTAssertEqual(decodedLegacy.count, 1)
        XCTAssertEqual(decodedLegacy[0].localURL, "")
        XCTAssertTrue(decodedLegacy[0].preferLocalURL)
        XCTAssertFalse(decodedLegacy[0].allowInvalidTLS)
        XCTAssertTrue(decodedLegacy[0].customHeaders.isEmpty)

        // Deleting server credentials wipes both password and header secrets
        PersistenceService.deleteServerCredentials(for: server.id, credentialStore: store)
        XCTAssertNil(store.loadPassword(for: server.id))
        XCTAssertTrue(store.loadHeaderSecrets(for: server.id).isEmpty)
    }

    func testTorrentLinkDetectorParsingAndFalsePositiveGuards() {
        let hex40 = "0123456789abcdef0123456789abcdef01234567"
        let base32 = "MFZWIZLTOQ2W23DPN5ZG43LFOJ2GS3TM"
        let input = """
        Check this magnet:?xt=urn:btih:aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa&dn=Ubuntu
        And bare hash: \(hex40)
        And base32 hash: \(base32)
        And direct file: https://tracker.example.org/files/ubuntu.torrent?passkey=xyz
        Duplicate magnet:?xt=urn:btih:aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa&dn=Ubuntu
        """

        let detected = TorrentLinkDetector.detect(in: input)
        XCTAssertNotNil(detected)
        XCTAssertEqual(detected?.magnetCount, 1)
        XCTAssertEqual(detected?.infoHashCount, 2)
        XCTAssertEqual(detected?.torrentURLCount, 1)
        XCTAssertEqual(detected?.normalizedLinks.count, 4)
        XCTAssertTrue(detected?.normalizedLinks.contains("magnet:?xt=urn:btih:\(hex40)") == true)
        XCTAssertTrue(detected?.normalizedLinks.contains("magnet:?xt=urn:btih:\(base32.lowercased())") == true)
        XCTAssertEqual(detected?.digest, TorrentLinkDetector.detect(in: input)?.digest)

        // False positive guards: UUID, pure digits, repeated chars, normal text
        XCTAssertNil(TorrentLinkDetector.detect(in: "550e8400-e29b-41d4-a716-446655440000"))
        XCTAssertNil(TorrentLinkDetector.detect(in: "1234567890123456789012345678901234567890"))
        XCTAssertNil(TorrentLinkDetector.detect(in: String(repeating: "a", count: 40)))
        XCTAssertNil(TorrentLinkDetector.detect(in: "https://example.com/normal-page"))
    }

    func testEndpointRouterCooldownNetworkSwitchAndFallbackEligibility() {
        let server = ServerConfig(
            name: "HomeNAS",
            url: "https://nas.example.com",
            localURL: "http://192.168.1.20:8080",
            preferLocalURL: true
        )
        var router = EndpointRouter(server: server, localProbeTimeout: 2.5, normalTimeout: 15.0, cooldownSeconds: 60.0)
        let t0 = Date(timeIntervalSince1970: 1_760_000_000)

        // Cellular-only skips local URL immediately
        let cellular = router.currentCandidate(isCellularOnly: true, pathGeneration: 1, now: t0)
        XCTAssertEqual(cellular.route, .remote)
        XCTAssertEqual(cellular.baseURL, "https://nas.example.com")

        // Wi-Fi probes local with short probe timeout
        let wifiProbe = router.currentCandidate(isCellularOnly: false, pathGeneration: 2, now: t0)
        XCTAssertEqual(wifiProbe.route, .local)
        XCTAssertEqual(wifiProbe.baseURL, "http://192.168.1.20:8080")
        XCTAssertEqual(wifiProbe.timeout, 2.5)

        // Local failure puts local in cooldown and routes to remote
        XCTAssertTrue(router.recordLocalFailure(now: t0))
        let duringCooldown = router.currentCandidate(isCellularOnly: false, pathGeneration: 2, now: t0.addingTimeInterval(15))
        XCTAssertEqual(duringCooldown.route, .remote)

        // Network generation change clears cooldown immediately
        let afterNetSwitch = router.currentCandidate(isCellularOnly: false, pathGeneration: 3, now: t0.addingTimeInterval(20))
        XCTAssertEqual(afterNetSwitch.route, .local)

        // After local succeeds, timeout promotes to normalTimeout
        router.markSuccess(route: .local)
        let confirmedLocal = router.currentCandidate(isCellularOnly: false, pathGeneration: 3, now: t0.addingTimeInterval(25))
        XCTAssertEqual(confirmedLocal.route, .local)
        XCTAssertEqual(confirmedLocal.timeout, 15.0)

        // Auth errors must never trigger fallback; network/503 errors must
        XCTAssertFalse(EndpointRouter.isFallbackEligible(TorrentClientError.authenticationFailed("403")))
        XCTAssertFalse(EndpointRouter.isFallbackEligible(TorrentClientError.ipBanned))
        XCTAssertTrue(EndpointRouter.isFallbackEligible(TorrentClientError.networkError("timeout")))
        XCTAssertTrue(EndpointRouter.isFallbackEligible(TorrentClientError.serverError(503, "Unavailable")))
    }

    func testTrackerDiagnosticsClassificationAndFiltering() {
        let dht = TorrentTracker(trId: nil, url: "** [DHT] **", status: 0, tier: -1, numPeers: 0, numSeeds: 0, numLeeches: 0, numDownloaded: 0, msg: "This torrent is private")
        let pex = TorrentTracker(trId: nil, url: "** [PeX] **", status: 0, tier: -1, numPeers: 0, numSeeds: 0, numLeeches: 0, numDownloaded: 0, msg: "This torrent is private")
        let real = TorrentTracker(trId: nil, url: "https://tracker.alpha.org/announce?passkey=abcdef1234567890", status: 4, tier: 0, numPeers: 0, numSeeds: 0, numLeeches: 0, numDownloaded: 0, msg: "Unregistered torrent")

        XCTAssertFalse(TrackerDiagnosticsEngine.isRealTracker(dht))
        XCTAssertFalse(TrackerDiagnosticsEngine.isRealTracker(pex))
        XCTAssertTrue(TrackerDiagnosticsEngine.isRealTracker(real))

        XCTAssertEqual(TrackerDiagnosticsEngine.classifyMessage("Unregistered torrent", torrentState: .stalledUP), .unregistered)
        XCTAssertEqual(TrackerDiagnosticsEngine.classifyMessage("种子已被删除或不存在", torrentState: .stalledUP), .unregistered)
        XCTAssertEqual(TrackerDiagnosticsEngine.classifyMessage("Invalid passkey (403 Forbidden)", torrentState: .stalledUP), .passkeyAuth)
        XCTAssertEqual(TrackerDiagnosticsEngine.classifyMessage("Operation timed out after 30000ms", torrentState: .stalledUP), .timeout)
        XCTAssertEqual(TrackerDiagnosticsEngine.classifyMessage("Connection refused by host", torrentState: .stalledUP), .connectionRefused)
        XCTAssertEqual(TrackerDiagnosticsEngine.classifyMessage("HTTP 502 Bad Gateway", torrentState: .stalledUP), .connectionRefused)
        XCTAssertEqual(TrackerDiagnosticsEngine.classifyMessage("Tracker HTTP response 404 (Not Found)", torrentState: .error, isTrackerContext: true), .connectionRefused)
        var backupTierTorrent = makeTorrent(hash: "bak1", name: "BackupTier", state: .error, tracker: "https://site.org/announce")
        backupTierTorrent.errorString = "Working on another tracker: site.org/announce.php"
        let backupDiag = TrackerDiagnosticsEngine.buildDiagnostic(
            for: backupTierTorrent,
            serverName: "TR",
            trackers: [
                TorrentTracker(trId: 0, url: "https://backup.site.org/announce", status: 4, tier: 1, numPeers: 0, numSeeds: 0, numLeeches: 0, numDownloaded: 0, msg: "Working on another tracker: site.org/announce.php")
            ],
            crossSeedCount: 0
        )
        XCTAssertNil(backupDiag)
        XCTAssertEqual(TrackerDiagnosticsEngine.classifyMessage("Too many requests (429)", torrentState: .stalledUP), .clientOrLimit)
        XCTAssertEqual(TrackerDiagnosticsEngine.classifyMessage("", torrentState: .missingFiles), .localError)

        // Smart fast scan on large qBittorrent pool (> 350) only selects suspected anomalies + previously anomalous items
        let sid = UUID()
        var largePool: [TorrentItem] = (0..<360).map { i in
            makeTorrent(serverID: sid, hash: "ok\(i)", name: "Healthy_\(i)", state: .stalledUP, tracker: "https://site.org/announce")
        }
        var redSuspect = makeTorrent(serverID: sid, hash: "red1", name: "RedSeed", state: .stalledUP, tracker: "")
        redSuspect.trackersCount = 1
        let pausedNoTracker = makeTorrent(serverID: sid, hash: "p1", name: "PausedSeed", state: .pausedUP, tracker: "")
        largePool.append(contentsOf: [redSuspect, pausedNoTracker])

        let fastCandidates = TrackerDiagnosticsEngine.selectScanCandidates(from: largePool, mode: .smartFast)
        XCTAssertEqual(fastCandidates.map(\.hash), ["red1"])

        let deepCandidates = TrackerDiagnosticsEngine.selectScanCandidates(from: largePool, mode: .fullDeep)
        XCTAssertEqual(deepCandidates.count, largePool.count)
    }

    func testTrackerDiagnosticsSummaryAggregationAndCrossSeed() {
        let sid = UUID()
        var tUnreg = makeTorrent(serverID: sid, hash: "h1", name: "Shared.Movie.mkv", size: 10_000, state: .stalledUP, tracker: "")
        tUnreg.trackersCount = 1
        let tCrossHealthy = makeTorrent(serverID: sid, hash: "h2", name: "Shared.Movie.mkv", size: 10_000, state: .uploading, tracker: "https://site-b.org/announce")
        var tPasskey = makeTorrent(serverID: sid, hash: "h3", name: "Pack.iso", size: 5_000, state: .stalledUP, tracker: "")
        tPasskey.trackersCount = 1
        let tPartialWarn = makeTorrent(serverID: sid, hash: "h4", name: "MultiTracker.mkv", size: 3_000, state: .uploading, tracker: "https://site-b.org/announce")

        let all = [tUnreg, tCrossHealthy, tPasskey, tPartialWarn]
        let trackersMap: [String: [TorrentTracker]] = [
            tUnreg.id: [
                TorrentTracker(trId: nil, url: "** [DHT] **", status: 0, tier: -1, numPeers: 0, numSeeds: 0, numLeeches: 0, numDownloaded: 0, msg: "This torrent is private"),
                TorrentTracker(trId: nil, url: "https://site-a.org/announce?passkey=aaa111222333444555", status: 4, tier: 0, numPeers: 0, numSeeds: 0, numLeeches: 0, numDownloaded: 0, msg: "Unregistered torrent")
            ],
            tCrossHealthy.id: [
                TorrentTracker(trId: nil, url: "https://site-b.org/announce?passkey=bbb111222333444555", status: 2, tier: 0, numPeers: 3, numSeeds: 10, numLeeches: 1, numDownloaded: 5, msg: "")
            ],
            tPasskey.id: [
                TorrentTracker(trId: nil, url: "https://site-a.org/announce?passkey=old111222333444555", status: 4, tier: 0, numPeers: 0, numSeeds: 0, numLeeches: 0, numDownloaded: 0, msg: "Invalid passkey")
            ],
            tPartialWarn.id: [
                TorrentTracker(trId: nil, url: "https://site-b.org/announce?passkey=bbb111222333444555", status: 2, tier: 0, numPeers: 5, numSeeds: 8, numLeeches: 2, numDownloaded: 4, msg: ""),
                TorrentTracker(trId: nil, url: "https://backup.site-b.org/announce", status: 4, tier: 1, numPeers: 0, numSeeds: 0, numLeeches: 0, numDownloaded: 0, msg: "Connection timed out")
            ]
        ]

        let summary = TrackerDiagnosticsEngine.buildSummary(
            mode: .fullDeep,
            allTorrentsInScope: all,
            scannedTorrentIDs: Set(all.map(\.id)),
            trackersByTorrentID: trackersMap,
            serverNamesByID: [sid: "NAS-QB"],
            allTorrentsPool: all
        )

        XCTAssertEqual(summary.totalTorrentsInScope, 4)
        XCTAssertEqual(summary.redCount, 2)
        XCTAssertEqual(summary.warningCount, 1)
        XCTAssertEqual(summary.healthyCount, 1)
        XCTAssertEqual(summary.unregisteredGroup?.items.count, 1)
        XCTAssertEqual(summary.unregisteredGroup?.items.first?.hasCrossSeed, true)
        XCTAssertEqual(summary.unregisteredGroup?.items.first?.crossSeedCount, 1)
        XCTAssertEqual(summary.unregisteredGroup?.items.first?.primaryTrackerDomain, "site-a.org")
        XCTAssertEqual(summary.issueGroups.map(\.category), [.unregistered, .passkeyAuth, .timeout])

        let siteA = summary.siteHealthList.first { $0.domain == "site-a.org" }
        XCTAssertEqual(siteA?.issueCount, 2)
        XCTAssertEqual(siteA?.healthyCount, 0)
    }

    func testTrackerURLRewriteAndRedaction() {
        let queryURL = "http://old.tracker.org:8080/announce.php?passkey=1234567890abcdef1234567890abcdef&https=1"

        // Replace host + upgrade to HTTPS
        let hostRule = TrackerRewriteRule(
            mode: .replaceHost,
            oldHost: "old.tracker.org",
            newHost: "new.tracker.org",
            schemePreference: .https
        )
        let rewrittenHost = TrackerDiagnosticsEngine.rewriteTrackerURL(queryURL, rule: hostRule)
        XCTAssertEqual(rewrittenHost, "https://new.tracker.org:8080/announce.php?passkey=1234567890abcdef1234567890abcdef&https=1")

        // Replace query passkey preserving other query params
        let passkeyRule = TrackerRewriteRule(
            mode: .replacePasskey,
            newPasskey: "NEWKEY99998888777766665555444433"
        )
        let rewrittenKey = TrackerDiagnosticsEngine.rewriteTrackerURL(queryURL, rule: passkeyRule)
        XCTAssertEqual(rewrittenKey, "http://old.tracker.org:8080/announce.php?passkey=NEWKEY99998888777766665555444433&https=1")

        // Replace path-based passkey (Gazelle / Unit3D)
        let pathURL = "https://tracker.gazelle.org/a1b2c3d4e5f60718293a4b5c6d7e8f90/announce"
        let rewrittenPath = TrackerDiagnosticsEngine.rewriteTrackerURL(pathURL, rule: passkeyRule)
        XCTAssertEqual(rewrittenPath, "https://tracker.gazelle.org/NEWKEY99998888777766665555444433/announce")

        // Redaction masks secrets in both query and path formats
        let redactedQuery = TrackerDiagnosticsEngine.redactTrackerURL(queryURL)
        XCTAssertFalse(redactedQuery.contains("1234567890abcdef1234567890abcdef"))
        XCTAssertTrue(redactedQuery.contains("passkey=123***ef"))
        XCTAssertTrue(redactedQuery.contains("https=1"))

        let redactedPath = TrackerDiagnosticsEngine.redactTrackerURL(pathURL)
        XCTAssertFalse(redactedPath.contains("a1b2c3d4e5f60718293a4b5c6d7e8f90"))
        XCTAssertTrue(redactedPath.contains("/a1b***90/announce"))
    }

    func testLargeScaleCrossSeedIndexSafeDeletePreviewAndRewriteSummary() {
        let sid = UUID()
        var pool: [TorrentItem] = []
        pool.reserveCapacity(1_200)
        var candidates: [TorrentItem] = []
        var diagnostics: [TorrentTrackerDiagnostic] = []

        // 400 unregistered torrents: first 250 have 2 healthy cross-seeds each (500 total), remaining 150 are isolated
        for i in 0..<400 {
            let size = Int64(1_000_000 + i * 1024)
            let name = "Batch.Release.\(i).1080p.mkv"
            var unreg = makeTorrent(
                serverID: sid,
                hash: "unreg-\(i)",
                name: name,
                size: size,
                state: .stalledUP,
                tracker: ""
            )
            unreg.trackersCount = 1
            pool.append(unreg)
            candidates.append(unreg)

            let tr = TorrentTracker(
                trId: i,
                url: "https://old.site.org/announce?passkey=abcdef1234567890abcdef1234567890",
                status: 4,
                tier: 0,
                numPeers: 0,
                numSeeds: 0,
                numLeeches: 0,
                numDownloaded: 0,
                msg: "Unregistered torrent"
            )
            let crossCount = i < 250 ? 2 : 0
            diagnostics.append(
                TorrentTrackerDiagnostic(
                    torrent: unreg,
                    serverName: "NAS",
                    trackers: [tr],
                    failingTrackers: [tr],
                    primaryCategory: .unregistered,
                    primaryMessage: "Unregistered torrent",
                    primaryTrackerURL: tr.url,
                    primaryTrackerDomain: "old.site.org",
                    hasWorkingTracker: false,
                    crossSeedCount: crossCount
                )
            )

            if i < 250 {
                let peerA = makeTorrent(serverID: sid, hash: "peerA-\(i)", name: name, size: size, state: .uploading, tracker: "https://healthy1.org/announce")
                let peerB = makeTorrent(serverID: sid, hash: "peerB-\(i)", name: name, size: size, state: .uploading, tracker: "https://healthy2.org/announce")
                pool.append(peerA)
                pool.append(peerB)
            }
        }

        // Extra 300 unrelated torrents
        for j in 0..<300 {
            pool.append(makeTorrent(serverID: sid, hash: "other-\(j)", name: "Other.\(j).iso", size: 5_000_000))
        }

        let index = CrossSeedIndex(pool: pool)
        let peerMap = index.buildCandidatePeerMap(for: candidates)
        let allCandidateIDs = Set(candidates.map(\.id))

        // Preview with deleteFiles = true, deleteCrossSeed = false -> 150 isolated deleted with files, 250 protected torrentOnly, 500 cross-seeds detected
        let previewProtected = TorrentEngine.computeSafeDeletePreview(
            candidates: candidates,
            selectedIDs: allCandidateIDs,
            peerMap: peerMap,
            deleteCrossSeed: false,
            deleteFiles: true
        )
        XCTAssertEqual(previewProtected.crossSeedCount, 500)
        XCTAssertEqual(previewProtected.withFilesCount, 150)
        XCTAssertEqual(previewProtected.torrentOnlyCount, 250)

        let splitProtected = index.batchSafeDeleteSplit(
            selected: candidates,
            deleteCrossSeed: false,
            deleteDataIfNotCrossSeed: true
        )
        XCTAssertEqual(splitProtected.withFiles.count, 150)
        XCTAssertEqual(splitProtected.torrentOnly.count, 250)

        // Preview with deleteCrossSeed = true -> 400 + 500 = 900 deleted with files
        let previewDeleteAll = TorrentEngine.computeSafeDeletePreview(
            candidates: candidates,
            selectedIDs: allCandidateIDs,
            peerMap: peerMap,
            deleteCrossSeed: true,
            deleteFiles: true
        )
        XCTAssertEqual(previewDeleteAll.withFilesCount, 900)
        XCTAssertEqual(previewDeleteAll.torrentOnlyCount, 0)

        // Rewrite summary caps samples at 3 while accurately counting all 400 hits
        let rule = TrackerRewriteRule(mode: .replaceHost, oldHost: "old.site.org", newHost: "new.site.org", schemePreference: .keepOriginal)
        let rewriteSummary = TrackerDiagnosticsEngine.summarizeRewritePreview(items: diagnostics, rule: rule, sampleLimit: 3)
        XCTAssertEqual(rewriteSummary.matchedTrackerCount, 400)
        XCTAssertEqual(rewriteSummary.affectedTorrentCount, 400)
        XCTAssertEqual(rewriteSummary.samples.count, 3)
        XCTAssertTrue(diagnostics[0].matchesQuery("batch.release.0"))
    }

    func testTrackerDiagnosticsEnhancedRulesIgnoreWarningsAndFilter() throws {
        // 1. Enhanced classification rules from real-world qBittorrent messages
        XCTAssertEqual(
            TrackerDiagnosticsEngine.classifyMessage("Not Found", torrentState: .stalledUP, isTrackerContext: true),
            .connectionRefused
        )
        XCTAssertEqual(
            TrackerDiagnosticsEngine.classifyMessage("File not found", torrentState: .error, isTrackerContext: true),
            .localError
        )
        XCTAssertEqual(
            TrackerDiagnosticsEngine.classifyMessage("torrent review not approved", torrentState: .stalledUP, isTrackerContext: true),
            .unregistered
        )
        XCTAssertEqual(
            TrackerDiagnosticsEngine.classifyMessage("种子待审核中", torrentState: .stalledUP, isTrackerContext: true),
            .unregistered
        )
        XCTAssertEqual(
            TrackerDiagnosticsEngine.classifyMessage("Torrent not exists", torrentState: .stalledUP, isTrackerContext: true),
            .unregistered
        )
        XCTAssertEqual(
            TrackerDiagnosticsEngine.classifyMessage("该种子没有在我们的 Tracker 上注册.", torrentState: .stalledUP, isTrackerContext: true),
            .unregistered
        )
        XCTAssertEqual(
            TrackerDiagnosticsEngine.classifyMessage("Port is blacklisted", torrentState: .stalledUP, isTrackerContext: true),
            .clientOrLimit
        )
        XCTAssertEqual(
            TrackerDiagnosticsEngine.classifyMessage("Request too frequent(h)", torrentState: .error, isTrackerContext: false),
            .clientOrLimit
        )
        XCTAssertTrue(TrackerIssueCategory.unregistered.isDeletableCandidate)
        XCTAssertFalse(TrackerIssueCategory.clientOrLimit.isDeletableCandidate)

        // Transmission tracker error (error=1/2 -> tr_tracker_error_*) must not misclassify as localError
        let trSid = UUID()
        var trTrackerErr = makeTorrent(serverID: trSid, hash: "tr1", name: "TRTrackerErr", state: .error, tracker: "https://tracker.luckpt.de/announce")
        trTrackerErr.serverType = .transmission
        trTrackerErr.rawState = "tr_tracker_error_6"
        trTrackerErr.errorString = "Custom unrecognized tracker notice"
        let trTrackerDiag = TrackerDiagnosticsEngine.buildDiagnostic(for: trTrackerErr, serverName: "TR", trackers: [], crossSeedCount: 0)
        XCTAssertEqual(trTrackerDiag?.primaryCategory, .otherError)

        var trLocalErr = makeTorrent(serverID: trSid, hash: "tr2", name: "TRLocalErr", state: .error, tracker: "https://tracker.luckpt.de/announce")
        trLocalErr.serverType = .transmission
        trLocalErr.rawState = "tr_local_error_0"
        trLocalErr.errorString = ""
        let trLocalDiag = TrackerDiagnosticsEngine.buildDiagnostic(for: trLocalErr, serverName: "TR", trackers: [], crossSeedCount: 0)
        XCTAssertEqual(trLocalDiag?.primaryCategory, .localError)

        // 2. Ignore multi-tracker warnings & scoped skippedUnscannedCount calculation
        let sid = UUID()
        let otherServerID = UUID()
        var tRed = makeTorrent(serverID: sid, hash: "r1", name: "Red.mkv", state: .stalledUP, tracker: "")
        tRed.trackersCount = 1
        let tWarn = makeTorrent(serverID: sid, hash: "w1", name: "Multi.mkv", state: .uploading, tracker: "https://ok.site.org/announce")
        let tHealthy = makeTorrent(serverID: sid, hash: "h1", name: "Healthy.mkv", state: .uploading, tracker: "https://ok.site.org/announce")
        let tUnscanned = makeTorrent(serverID: sid, hash: "u1", name: "Skipped.mkv", state: .stalledUP, tracker: "https://ok.site.org/announce")
        let scope = [tRed, tWarn, tHealthy, tUnscanned]

        let trackersMap: [String: [TorrentTracker]] = [
            tRed.id: [
                TorrentTracker(trId: nil, url: "https://bad.site.org/announce", status: 4, tier: 0, numPeers: 0, numSeeds: 0, numLeeches: 0, numDownloaded: 0, msg: "Not Found")
            ],
            tWarn.id: [
                TorrentTracker(trId: nil, url: "https://ok.site.org/announce", status: 2, tier: 0, numPeers: 4, numSeeds: 10, numLeeches: 1, numDownloaded: 5, msg: ""),
                TorrentTracker(trId: nil, url: "https://backup.site.org/announce", status: 4, tier: 1, numPeers: 0, numSeeds: 0, numLeeches: 0, numDownloaded: 0, msg: "torrent review not approved")
            ],
            tHealthy.id: [
                TorrentTracker(trId: nil, url: "https://ok.site.org/announce", status: 2, tier: 0, numPeers: 2, numSeeds: 5, numLeeches: 0, numDownloaded: 2, msg: "")
            ]
        ]
        // Include an extra scanned ID from another server to verify scopedScannedCount clamps to current scope
        let scannedIDs: Set<String> = [tRed.id, tWarn.id, tHealthy.id, "\(otherServerID.uuidString)::extra"]

        let ignoredSummary = TrackerDiagnosticsEngine.buildSummary(
            mode: .smartFast,
            allTorrentsInScope: scope,
            scannedTorrentIDs: scannedIDs,
            trackersByTorrentID: trackersMap,
            serverNamesByID: [sid: "QB"],
            allTorrentsPool: scope,
            ignoreMultiTrackerWarnings: true
        )
        XCTAssertEqual(ignoredSummary.totalTorrentsInScope, 4)
        XCTAssertEqual(ignoredSummary.scannedTorrentsCount, 3)
        XCTAssertEqual(ignoredSummary.skippedUnscannedCount, 1)
        XCTAssertEqual(ignoredSummary.redCount, 1)
        XCTAssertEqual(ignoredSummary.warningCount, 0)
        XCTAssertEqual(ignoredSummary.ignoredWarningCount, 1)
        XCTAssertEqual(ignoredSummary.healthyCount, 3)
        XCTAssertEqual(ignoredSummary.allIssues.map(\.torrent.hash), ["r1"])
        XCTAssertEqual(ignoredSummary.allIssues.first?.primaryCategory, .connectionRefused)

        let fullWarningSummary = TrackerDiagnosticsEngine.buildSummary(
            mode: .smartFast,
            allTorrentsInScope: scope,
            scannedTorrentIDs: scannedIDs,
            trackersByTorrentID: trackersMap,
            serverNamesByID: [sid: "QB"],
            allTorrentsPool: scope,
            ignoreMultiTrackerWarnings: false
        )
        XCTAssertEqual(fullWarningSummary.redCount, 1)
        XCTAssertEqual(fullWarningSummary.warningCount, 1)
        XCTAssertEqual(fullWarningSummary.ignoredWarningCount, 0)
        XCTAssertEqual(fullWarningSummary.healthyCount, 2)

        // 3. Smart fast scan threshold (<= 350 direct scan) & incremental memory of previously anomalous torrents (> 350)
        var mediumPool = (0..<200).map { i in
            makeTorrent(serverID: sid, hash: "m\(i)", name: "Med_\(i)", state: .stalledUP, tracker: "https://site.org/announce")
        }
        mediumPool.append(makeTorrent(serverID: sid, hash: "mpaused", name: "Paused", state: .pausedUP, tracker: "https://site.org/announce"))
        let mediumFast = TrackerDiagnosticsEngine.selectScanCandidates(from: mediumPool, mode: .smartFast)
        XCTAssertEqual(mediumFast.count, 200)

        var hugePool = (0..<360).map { i in
            makeTorrent(serverID: sid, hash: "h\(i)", name: "Huge_\(i)", state: .stalledUP, tracker: "https://site.org/announce")
        }
        let staleRed = makeTorrent(serverID: sid, hash: "stale", name: "StaleTrackerRed", state: .stalledUP, tracker: "https://stale.org/announce")
        hugePool.append(staleRed)
        let hugeFastWithMemory = TrackerDiagnosticsEngine.selectScanCandidates(
            from: hugePool,
            mode: .smartFast,
            previouslyAnomalousIDs: [staleRed.id]
        )
        XCTAssertEqual(hugeFastWithMemory.map(\.hash), ["stale"])

        var hugePoolWithPaused = hugePool
        hugePoolWithPaused.append(makeTorrent(serverID: sid, hash: "hpaused", name: "PausedHuge", state: .pausedUP, tracker: "https://site.org/announce"))
        let hugeFastBatchCapable = TrackerDiagnosticsEngine.selectScanCandidates(
            from: hugePoolWithPaused,
            mode: .smartFast,
            batchSupportedServerIDs: [sid]
        )
        XCTAssertEqual(hugeFastBatchCapable.count, 361)
        XCTAssertFalse(hugeFastBatchCapable.contains(where: { $0.hash == "hpaused" }))

        // 4. Main list quick filter for onlyTrackerIssues (combining diagnosedIssueIDs + suspected anomalies)
        var filterState = TorrentFilterState()
        filterState.onlyTrackerIssues = true
        XCTAssertFalse(filterState.isEmpty)
        let filtered = TorrentEngine.filter(
            [tRed, tHealthy, staleRed],
            searchText: "",
            statusTab: .all,
            filterState: filterState,
            diagnosedIssueIDs: [staleRed.id]
        )
        XCTAssertEqual(Set(filtered.map(\.hash)), Set(["r1", "stale"]))

        // 5. Backwards-compatible Codable decoding for legacy GlobalSettings & TorrentFilterState JSON
        let legacyFilter = try JSONDecoder().decode(TorrentFilterState.self, from: Data("{}".utf8))
        XCTAssertFalse(legacyFilter.onlyTrackerIssues)
        let legacySettings = try JSONDecoder().decode(GlobalSettings.self, from: Data("{}".utf8))
        XCTAssertTrue(legacySettings.ignoreMultiTrackerWarnings)
    }

    func testTorrentRowGestureStateMachineDistinguishesTapLongPressAndSwipe() {
        // 1. Short tap (< 0.35s, small jitter <= 8pt) -> openDetail
        var sm = TorrentRowGestureStateMachine()
        sm.begin(at: 10.0, isRowOpened: false, hasAnyOpenSwipe: false, isListScrolling: false)
        _ = sm.update(dx: -3, dy: 4, at: 10.08)
        XCTAssertEqual(sm.phase, .pressing)
        XCTAssertEqual(sm.end(dx: -3, dy: 4, predictedDx: -3, at: 10.16), .openDetail)

        // 2. Long press (>= 0.35s, stationary) -> enterMultiSelect
        sm.begin(at: 20.0, isRowOpened: false, hasAnyOpenSwipe: false, isListScrolling: false)
        XCTAssertTrue(sm.armLongPressIfEligible(at: 20.35))
        XCTAssertEqual(sm.phase, .longPressArmed)
        XCTAssertEqual(sm.end(dx: 2, dy: -2, predictedDx: 2, at: 20.52), .enterMultiSelect)

        // 3. Long press >= 0.35s even if timer hasn't armed yet before release -> still enterMultiSelect
        sm.begin(at: 30.0, isRowOpened: false, hasAnyOpenSwipe: false, isListScrolling: false)
        XCTAssertEqual(sm.end(dx: 0, dy: 0, predictedDx: 0, at: 30.38), .enterMultiSelect)

        // 4. Hold >= 0.35s then swipe left -> disarms long press & reveals delete (never detail or multi-select)
        sm.begin(at: 40.0, isRowOpened: false, hasAnyOpenSwipe: false, isListScrolling: false)
        XCTAssertTrue(sm.armLongPressIfEligible(at: 40.35))
        let holdSwipeStart = sm.update(dx: -12, dy: 4, at: 40.42)
        XCTAssertTrue(holdSwipeStart.disarmedLongPress)
        XCTAssertTrue(holdSwipeStart.beganHorizontalSwipe)
        XCTAssertEqual(sm.phase, .horizontalSwipe)
        let holdSwipeMid = sm.update(dx: -60, dy: 6, at: 40.50)
        XCTAssertEqual(holdSwipeMid.liveOffset, -60)
        XCTAssertEqual(sm.end(dx: -60, dy: 6, predictedDx: -72, at: 40.55), .settleSwipe(shouldOpen: true))

        // 5. Hold >= 0.35s then short swipe left (below open threshold) -> snaps closed, never opens detail or multi-select
        sm.begin(at: 50.0, isRowOpened: false, hasAnyOpenSwipe: false, isListScrolling: false)
        XCTAssertTrue(sm.armLongPressIfEligible(at: 50.36))
        _ = sm.update(dx: -18, dy: 2, at: 50.45)
        XCTAssertEqual(sm.end(dx: -18, dy: 2, predictedDx: -20, at: 50.52), .settleSwipe(shouldOpen: false))

        // 6. Immediate quick left swipe (< 0.35s) -> opens delete, never enters detail
        sm.begin(at: 60.0, isRowOpened: false, hasAnyOpenSwipe: false, isListScrolling: false)
        let quickMove = sm.update(dx: -14, dy: 2, at: 60.04)
        XCTAssertTrue(quickMove.beganHorizontalSwipe)
        XCTAssertTrue(quickMove.didInvalidateStationary)
        XCTAssertEqual(sm.end(dx: -48, dy: 4, predictedDx: -90, at: 60.12), .settleSwipe(shouldOpen: true))

        // 7. Diagonal/sloppy left swipe -> verticalOrIgnored, never enters detail
        sm.begin(at: 70.0, isRowOpened: false, hasAnyOpenSwipe: false, isListScrolling: false)
        let diagMove = sm.update(dx: -11, dy: 11, at: 70.06)
        XCTAssertFalse(diagMove.isHorizontalSwipe)
        XCTAssertTrue(diagMove.didInvalidateStationary)
        XCTAssertEqual(sm.phase, .verticalOrIgnored)
        XCTAssertEqual(sm.end(dx: -11, dy: 11, predictedDx: -12, at: 70.12), .none)

        // 8. Swipe left past slop then return to 0 before lifting -> settles closed, never enters detail
        sm.begin(at: 80.0, isRowOpened: false, hasAnyOpenSwipe: false, isListScrolling: false)
        _ = sm.update(dx: -24, dy: 1, at: 80.08)
        _ = sm.update(dx: 0, dy: 0, at: 80.16)
        XCTAssertEqual(sm.end(dx: 0, dy: 0, predictedDx: 0, at: 80.20), .settleSwipe(shouldOpen: false))

        // 9. Vertical scroll & rightward swipe on closed row -> ignored (no detail / no swipe)
        sm.begin(at: 90.0, isRowOpened: false, hasAnyOpenSwipe: false, isListScrolling: false)
        _ = sm.update(dx: 2, dy: -28, at: 90.06)
        XCTAssertEqual(sm.phase, .verticalOrIgnored)
        XCTAssertEqual(sm.end(dx: 2, dy: -28, predictedDx: 2, at: 90.15), .none)

        sm.begin(at: 95.0, isRowOpened: false, hasAnyOpenSwipe: false, isListScrolling: false)
        _ = sm.update(dx: 24, dy: 0, at: 95.06)
        XCTAssertEqual(sm.phase, .verticalOrIgnored)
        XCTAssertEqual(sm.end(dx: 24, dy: 0, predictedDx: 30, at: 95.12), .none)

        // 10. Any open swipe: tap closes it; dragging open row right closes it
        sm.begin(at: 100.0, isRowOpened: false, hasAnyOpenSwipe: true, isListScrolling: false)
        XCTAssertFalse(sm.armLongPressIfEligible(at: 100.40))
        XCTAssertEqual(sm.end(dx: 0, dy: 0, predictedDx: 0, at: 100.12), .closeOpenedSwipe)

        sm.begin(at: 110.0, isRowOpened: true, hasAnyOpenSwipe: true, isListScrolling: false)
        let closeSwipe = sm.update(dx: 45, dy: 2, at: 110.08)
        XCTAssertTrue(closeSwipe.beganHorizontalSwipe)
        XCTAssertEqual(sm.end(dx: 45, dy: 2, predictedDx: 65, at: 110.15), .settleSwipe(shouldOpen: false))

        // 11. Tap while list is actively scrolling/decelerating -> ignored
        sm.begin(at: 120.0, isRowOpened: false, hasAnyOpenSwipe: false, isListScrolling: true)
        XCTAssertFalse(sm.armLongPressIfEligible(at: 120.40))
        XCTAssertEqual(sm.end(dx: 0, dy: 0, predictedDx: 0, at: 120.10), .none)

        // 12. System cancel mid-swipe -> snaps back to prior resting state without navigating
        sm.begin(at: 130.0, isRowOpened: false, hasAnyOpenSwipe: false, isListScrolling: false)
        _ = sm.update(dx: -30, dy: 0, at: 130.05)
        XCTAssertEqual(sm.cancel(), .settleSwipe(shouldOpen: false))

        // 13. Multi-select mode: stationary tap toggles selection; drag/left-swipe is immediately ignored for scrolling
        sm.begin(at: 140.0, isRowOpened: false, hasAnyOpenSwipe: false, isListScrolling: false, isMultiSelectMode: true)
        XCTAssertFalse(sm.armLongPressIfEligible(at: 140.40))
        XCTAssertEqual(sm.end(dx: 1, dy: -2, predictedDx: 1, at: 140.12), .toggleSelection)

        sm.begin(at: 150.0, isRowOpened: false, hasAnyOpenSwipe: false, isListScrolling: false, isMultiSelectMode: true)
        let multiSwipe = sm.update(dx: -24, dy: 2, at: 150.05)
        XCTAssertFalse(multiSwipe.isHorizontalSwipe)
        XCTAssertEqual(sm.phase, .verticalOrIgnored)
        XCTAssertEqual(sm.end(dx: -24, dy: 2, predictedDx: -30, at: 150.10), .none)

        // 14. Exiting multi-select back to normal mode: vertical scroll yields immediately & tap opens detail
        sm.begin(at: 160.0, isRowOpened: false, hasAnyOpenSwipe: false, isListScrolling: false, isMultiSelectMode: false)
        let postExitScroll = sm.update(dx: 0, dy: -20, at: 160.05)
        XCTAssertFalse(postExitScroll.isHorizontalSwipe)
        XCTAssertEqual(sm.phase, .verticalOrIgnored)
        XCTAssertEqual(sm.end(dx: 0, dy: -20, predictedDx: 0, at: 160.12), .none)

        sm.begin(at: 170.0, isRowOpened: false, hasAnyOpenSwipe: false, isListScrolling: false, isMultiSelectMode: false)
        XCTAssertEqual(sm.end(dx: 0, dy: 0, predictedDx: 0, at: 170.08), .openDetail)
    }

    func testAppNavigationStateTabAndRouteTransitions() {
        var nav = AppNavigationState()

        // Default landing tab is Data overview; search tab hidden on overview
        XCTAssertEqual(nav.selectedTab, .data)
        XCTAssertTrue(nav.isViewingOverview)
        XCTAssertFalse(nav.isViewingTorrents)
        XCTAssertFalse(nav.showsSearchTab)

        // Opening torrents pushes onto Data tab and exposes inline search tab
        nav.openTorrents()
        XCTAssertEqual(nav.selectedTab, .data)
        XCTAssertEqual(nav.dataPath, [.torrents])
        XCTAssertFalse(nav.isViewingOverview)
        XCTAssertTrue(nav.isViewingTorrents)
        XCTAssertTrue(nav.showsSearchTab)

        // Selecting search tab keeps search tab visible and pushes details onto searchPath
        nav.selectTab(.search)
        XCTAssertTrue(nav.showsSearchTab)
        XCTAssertTrue(nav.isViewingTorrents)
        nav.openTorrentDetail("srv::search1")
        XCTAssertEqual(nav.searchPath, [.torrentDetail("srv::search1")])
        XCTAssertFalse(nav.isViewingTorrents)

        // Switching servers clears detail routes on both dataPath and searchPath
        nav.clearTorrentDetails()
        XCTAssertTrue(nav.searchPath.isEmpty)
        XCTAssertEqual(nav.dataPath, [.torrents])

        // Leaving search tab returns to Data torrents and clears searchPath
        nav.openTorrentDetail("srv::search2")
        nav.selectTab(.data)
        XCTAssertTrue(nav.searchPath.isEmpty)
        XCTAssertTrue(nav.showsSearchTab)

        // Opening torrent detail from Data stacks atop torrents without duplicating .torrents
        nav.openTorrentDetail("srv::hash1")
        XCTAssertEqual(nav.dataPath, [.torrents, .torrentDetail("srv::hash1")])
        XCTAssertFalse(nav.isViewingTorrents)
        XCTAssertFalse(nav.showsSearchTab)

        // Switching servers clears only detail routes while keeping torrents view open
        nav.clearTorrentDetails()
        XCTAssertEqual(nav.dataPath, [.torrents])
        XCTAssertTrue(nav.isViewingTorrents)
        XCTAssertTrue(nav.showsSearchTab)

        // Opening tracker diagnostics switches to Tools tab while preserving Data stack
        nav.openTrackerDiagnostics()
        XCTAssertEqual(nav.selectedTab, .tools)
        XCTAssertEqual(nav.toolsPath, [.trackerDiagnostics])
        XCTAssertEqual(nav.dataPath, [.torrents])
        XCTAssertFalse(nav.showsSearchTab)

        // Context-aware server management & settings push onto active tab
        nav.openServersManagement()
        XCTAssertEqual(nav.toolsPath, [.trackerDiagnostics, .servers])
        nav.selectTab(.settings)
        nav.openServersManagement()
        nav.openServerSettings()
        XCTAssertEqual(nav.settingsPath, [.servers, .serverSettings])

        // Re-tapping active tab pops only that tab back to root
        nav.popTabToRoot(.settings)
        XCTAssertEqual(nav.selectedTab, .settings)
        XCTAssertTrue(nav.settingsPath.isEmpty)
        XCTAssertEqual(nav.dataPath, [.torrents])

        // Deep link to overview returns cleanly to Data root
        nav.openOverview()
        XCTAssertEqual(nav.selectedTab, .data)
        XCTAssertTrue(nav.isViewingOverview)
        XCTAssertTrue(nav.dataPath.isEmpty)
        XCTAssertFalse(nav.showsSearchTab)
    }

    func testRedTorrentBadgeModeCalculationAndLegacyDecoding() throws {
        let legacy = try JSONDecoder().decode(GlobalSettings.self, from: Data("{}".utf8))
        XCTAssertEqual(legacy.redTorrentBadgeMode, .off)
        XCTAssertEqual(legacy.acknowledgedRedTorrentCount, 0)

        let diagnosed: Set<String> = ["s::a", "s::b", "s::c"]
        let acked: Set<String> = ["s::a", "s::b"]

        // .off always suppresses tab bar badge
        XCTAssertEqual(
            TrackerBadgeCalculator.tabBadgeCount(
                mode: .off,
                totalIssueCount: 1398,
                diagnosedIssueIDs: diagnosed,
                acknowledgedIssueIDs: acked,
                hasAcknowledgedInSession: false,
                persistedAcknowledgedCount: 0
            ),
            0
        )

        // .always shows total count
        XCTAssertEqual(
            TrackerBadgeCalculator.tabBadgeCount(
                mode: .always,
                totalIssueCount: 1398,
                diagnosedIssueIDs: diagnosed,
                acknowledgedIssueIDs: acked,
                hasAcknowledgedInSession: true,
                persistedAcknowledgedCount: 1398
            ),
            1398
        )

        // .newOnly uses persisted baseline before opening diagnostics in session
        XCTAssertEqual(
            TrackerBadgeCalculator.tabBadgeCount(
                mode: .newOnly,
                totalIssueCount: 1398,
                diagnosedIssueIDs: [],
                acknowledgedIssueIDs: [],
                hasAcknowledgedInSession: false,
                persistedAcknowledgedCount: 1398
            ),
            0
        )
        XCTAssertEqual(
            TrackerBadgeCalculator.tabBadgeCount(
                mode: .newOnly,
                totalIssueCount: 1403,
                diagnosedIssueIDs: [],
                acknowledgedIssueIDs: [],
                hasAcknowledgedInSession: false,
                persistedAcknowledgedCount: 1398
            ),
            5
        )

        // .newOnly counts only newly appeared IDs after acknowledging in session
        XCTAssertEqual(
            TrackerBadgeCalculator.tabBadgeCount(
                mode: .newOnly,
                totalIssueCount: 3,
                diagnosedIssueIDs: diagnosed,
                acknowledgedIssueIDs: acked,
                hasAcknowledgedInSession: true,
                persistedAcknowledgedCount: 2
            ),
            1
        )
    }

    func testAppUpdateServiceVersionComparisonAndReleaseParsing() throws {
        XCTAssertEqual(AppUpdateService.compareVersions("v1.0.0", "1.0.0"), .orderedSame)
        XCTAssertEqual(AppUpdateService.compareVersions("v1.2", "1.2.0"), .orderedSame)
        XCTAssertEqual(AppUpdateService.compareVersions("v1.0.10", "v1.0.2"), .orderedDescending)
        XCTAssertEqual(AppUpdateService.compareVersions("v1.1.0", "v1.0.9"), .orderedDescending)
        XCTAssertEqual(AppUpdateService.compareVersions("v1.0.0", "v1.0.0-beta.1"), .orderedDescending)
        XCTAssertEqual(AppUpdateService.compareVersions("v1.0.0-beta.1", "v1.0.0"), .orderedAscending)
        XCTAssertEqual(AppUpdateService.compareVersions("v0.9.9", "1.0.0"), .orderedAscending)

        let payload = """
        {
          "tag_name": "v1.2.0",
          "name": "TorrDeck v1.2.0",
          "body": "- 原生底部栏与同排搜索按钮\\n- 新增版本检查更新",
          "html_url": "https://github.com/Almighty-ap/TorrDeck/releases/tag/v1.2.0",
          "published_at": "2026-12-12T10:00:00Z",
          "assets": [
            {
              "name": "TorrDeck-v1.2.0-unsigned.ipa",
              "browser_download_url": "https://github.com/Almighty-ap/TorrDeck/releases/download/v1.2.0/TorrDeck-v1.2.0-unsigned.ipa"
            }
          ]
        }
        """.data(using: .utf8)!

        let release = try AppUpdateService.parseLatestReleaseJSON(payload)
        XCTAssertEqual(release.tagName, "v1.2.0")
        XCTAssertEqual(release.displayTitle, "TorrDeck v1.2.0")
        XCTAssertEqual(
            release.ipaDownloadURL?.absoluteString,
            "https://github.com/Almighty-ap/TorrDeck/releases/download/v1.2.0/TorrDeck-v1.2.0-unsigned.ipa"
        )

        XCTAssertEqual(
            AppUpdateService.evaluate(release: release, currentVersion: "1.0.0"),
            .updateAvailable(currentVersion: "1.0.0", release: release)
        )
        XCTAssertEqual(
            AppUpdateService.evaluate(release: release, currentVersion: "1.2.0"),
            .upToDate(currentVersion: "1.2.0", latestTag: "v1.2.0")
        )
    }

    func testDocumentCopyImportHelperReadsAndCleansTemporaryCopy() throws {
        let fm = FileManager.default
        let sandboxRoot = fm.temporaryDirectory.appendingPathComponent("TorrDeckImportTest-\(UUID().uuidString)", isDirectory: true)
        let fakeTempDir = sandboxRoot.appendingPathComponent("tmp", isDirectory: true)
        let fakeTempInbox = fakeTempDir.appendingPathComponent("io.github.almightymutsum1.torrdeck-Inbox", isDirectory: true)
        let siblingExternalDir = sandboxRoot.appendingPathComponent("tmp-external", isDirectory: true)

        try fm.createDirectory(at: fakeTempInbox, withIntermediateDirectories: true)
        try fm.createDirectory(at: siblingExternalDir, withIntermediateDirectories: true)
        defer { try? fm.removeItem(at: sandboxRoot) }

        // 1. Copy inside temporary inbox is read and cleaned up immediately
        let tempCopyURL = fakeTempInbox.appendingPathComponent("TorrDeck-serversBackup.json")
        let expectedBackup = Data("{\"version\":\"1.0.0\"}".utf8)
        try expectedBackup.write(to: tempCopyURL)

        XCTAssertTrue(DocumentCopyImportHelper.isInsideTemporaryDirectory(tempCopyURL, temporaryDirectory: fakeTempDir))
        XCTAssertFalse(DocumentCopyImportHelper.isInsideTemporaryDirectory(fakeTempDir, temporaryDirectory: fakeTempDir))

        let loadedTemp = try DocumentCopyImportHelper.readDataAndCleanupTemporaryCopy(
            from: tempCopyURL,
            temporaryDirectory: fakeTempDir,
            fileManager: fm
        )
        XCTAssertEqual(loadedTemp, expectedBackup)
        XCTAssertFalse(fm.fileExists(atPath: tempCopyURL.path))

        // 2. Sibling directory sharing the same string prefix must NOT be treated as temporary or deleted
        let externalFileURL = siblingExternalDir.appendingPathComponent("sample.torrent")
        let expectedTorrent = Data("d8:announce10:http://a.be".utf8)
        try expectedTorrent.write(to: externalFileURL)

        XCTAssertFalse(DocumentCopyImportHelper.isInsideTemporaryDirectory(externalFileURL, temporaryDirectory: fakeTempDir))

        let loadedExternal = try DocumentCopyImportHelper.readDataAndCleanupTemporaryCopy(
            from: externalFileURL,
            temporaryDirectory: fakeTempDir,
            fileManager: fm
        )
        XCTAssertEqual(loadedExternal, expectedTorrent)
        XCTAssertTrue(fm.fileExists(atPath: externalFileURL.path))
    }

    func testStrictWeakOrderingSortAndChartBucketsWithEqualKeysAndNaN() {
        let sid = UUID()
        var identicalItems: [TorrentItem] = (0..<60).map { idx in
            var item = makeTorrent(
                serverID: sid,
                hash: String(format: "hash-%03d", idx),
                name: "SameName.mkv",
                size: 1_000_000,
                state: .stalledUP,
                tracker: "https://tracker.example.org/announce"
            )
            item.ratio = (idx % 5 == 0) ? Double.nan : 1.0
            item.progress = (idx % 7 == 0) ? Double.nan : 1.0
            item.dlSpeed = 0
            item.upSpeed = 0
            item.addedOn = 1_700_000_000
            item.seedingTime = 3600
            item.eta = 8640000
            item.priority = 0
            return item
        }

        // Verify all sort fields in both ascending and descending directions satisfy strict weak ordering
        for field in TorrentSortField.allCases {
            let asc = TorrentEngine.sort(identicalItems, by: field, descending: false)
            let desc = TorrentEngine.sort(identicalItems, by: field, descending: true)
            XCTAssertEqual(asc.count, identicalItems.count)
            XCTAssertEqual(desc.count, identicalItems.count)
            // Re-sorting shuffled input produces identical deterministic order
            let ascAgain = TorrentEngine.sort(identicalItems.reversed(), by: field, descending: false)
            XCTAssertEqual(asc.map(\.id), ascAgain.map(\.id))
        }

        // Verify chart bucket sorting handles equal totals & NaN ratios without violating strict weak ordering
        identicalItems.append(makeTorrent(serverID: sid, hash: "other", name: "Other.mkv", size: 1_000_000, tracker: "https://b.example.org/announce"))
        for sortField in BarChartSortField.allCases {
            let buckets = TorrentEngine.computeChartBuckets(
                from: identicalItems,
                byTrackers: true,
                sortField: sortField,
                reverseOrder: false
            )
            XCTAssertFalse(buckets.isEmpty)
        }
    }

    func testFailClosedCredentialStoreNeverWritesPlaintextOrWipesLegacyHeaders() throws {
        let suiteName = "io.github.almightymutsum1.torrdeck.tests.failclosed.\(UUID().uuidString)"
        let defaults = try XCTUnwrap(UserDefaults(suiteName: suiteName))
        defer { defaults.removePersistentDomain(forName: suiteName) }

        let failingStore = FailingCredentialStore()
        let hdr = ServerCustomHeader(key: "CF-Access-Client-Secret", value: "top-secret-hdr", isSensitive: true)
        let server = ServerConfig(
            name: "ProtectedNAS",
            url: "https://nas.example.com",
            username: "admin",
            password: "plain-password-123",
            type: .qbittorrent,
            customHeaders: [hdr]
        )

        // 1. saveServersOrThrow must fail and NEVER write plaintext password/headers to UserDefaults
        XCTAssertThrowsError(try PersistenceService.saveServersOrThrow([server], defaults: defaults, credentialStore: failingStore))
        XCTAssertNil(defaults.data(forKey: "savedServers"))
        XCTAssertFalse(PersistenceService.saveServers([server], defaults: defaults, credentialStore: failingStore))
        XCTAssertNil(defaults.data(forKey: "savedServers"))

        // 2. Legacy disk migration must NOT scrub disk sensitive header when Keychain write fails
        let legacyData = try JSONEncoder().encode([server])
        defaults.set(legacyData, forKey: "savedServers")
        let loaded = PersistenceService.loadServers(defaults: defaults, credentialStore: failingStore)
        XCTAssertEqual(loaded.first?.password, "plain-password-123")
        XCTAssertEqual(loaded.first?.customHeaders.first?.value, "top-secret-hdr")
        let diskAfter = try XCTUnwrap(defaults.data(forKey: "savedServers"))
        let diskText = try XCTUnwrap(String(data: diskAfter, encoding: .utf8))
        XCTAssertTrue(diskText.contains("top-secret-hdr"))
    }

    func testEncryptedBackupRoundtripAndWrongPassphrase() throws {
        let hdr = ServerCustomHeader(key: "X-Auth", value: "hdr-secret-42", isSensitive: true, scope: .remoteOnly)
        let server = ServerConfig(
            name: "EncNAS",
            url: "https://nas.example.com",
            username: "admin",
            password: "pw+with&special=chars",
            type: .qbittorrent,
            customHeaders: [hdr]
        )
        var settings = GlobalSettings()
        settings.enablePeerGeoLookup = false

        let encrypted = try PersistenceService.exportEncryptedBackupData(
            servers: [server],
            settings: settings,
            passphrase: "strong-backup-password"
        )
        XCTAssertTrue(PersistenceService.isEncryptedBackup(encrypted))
        let encryptedText = try XCTUnwrap(String(data: encrypted, encoding: .utf8))
        XCTAssertFalse(encryptedText.contains("pw+with&special=chars"))
        XCTAssertFalse(encryptedText.contains("hdr-secret-42"))

        // Missing passphrase -> passphraseRequired
        XCTAssertThrowsError(try PersistenceService.importBackupData(encrypted, passphrase: nil)) { error in
            XCTAssertEqual(error as? BackupCryptoError, .passphraseRequired)
        }

        // Wrong passphrase -> decryptionFailed
        XCTAssertThrowsError(try PersistenceService.importBackupData(encrypted, passphrase: "wrong-password")) { error in
            XCTAssertEqual(error as? BackupCryptoError, .decryptionFailed)
        }

        // Correct passphrase -> full restore
        let restored = try PersistenceService.importBackupData(encrypted, passphrase: "strong-backup-password")
        XCTAssertEqual(restored.savedServers.count, 1)
        XCTAssertEqual(restored.savedServers[0].password, "pw+with&special=chars")
        XCTAssertEqual(restored.savedServers[0].customHeaders[0].value, "hdr-secret-42")
        XCTAssertFalse(restored.savedGlobalData.enablePeerGeoLookup)
    }

    func testAppLoggerRedactionIPv6PeerEndpointCancellationAndIPGeoPrivateRanges() {
        let rawLog = "添加 Tracker: https://pt.example.org/announce.php?passkey=0123456789abcdef0123456789abcdef&id=1"
        let redacted = AppLogger.redactCredentials(rawLog)
        XCTAssertFalse(redacted.contains("0123456789abcdef0123456789abcdef"))
        XCTAssertTrue(redacted.contains("passkey=012***ef"))

        XCTAssertEqual(Formatters.peerEndpoint(ip: "2001:db8::1", port: 51413), "[2001:db8::1]:51413")
        XCTAssertEqual(Formatters.peerEndpoint(ip: "[2001:db8::1]", port: 51413), "[2001:db8::1]:51413")
        XCTAssertEqual(Formatters.peerEndpoint(ip: "198.51.100.1", port: 6881), "198.51.100.1:6881")

        // Task cancellation must never trigger local->remote fallback cooldown
        XCTAssertFalse(EndpointRouter.isFallbackEligible(CancellationError()))
        XCTAssertFalse(EndpointRouter.isFallbackEligible(URLError(.cancelled)))

        // IPGeo private/CGNAT/IPv4-mapped ranges
        for priv in ["172.16.0.1", "172.31.255.1", "100.64.0.1", "100.127.255.254", "::ffff:192.168.1.1", "::ffff:10.0.0.1", "fc00::1", "fe80::1%en0"] {
            XCTAssertTrue(IPGeoService.isPrivateOrNonRoutable(priv), "Expected \(priv) to be private")
        }
        for pub in ["172.15.0.1", "172.32.0.1", "100.128.0.1", "1.1.1.1", "2001:4860:4860::8888"] {
            XCTAssertFalse(IPGeoService.isPrivateOrNonRoutable(pub), "Expected \(pub) to be public")
        }
    }

    func testProvisioningProfileParsingAndWidgetSharedChannelCandidates() throws {
        // 1. Parse embedded.mobileprovision CMS-wrapped plist with custom signer App Group & wildcard Keychain group
        let plistXML = """
        <?xml version="1.0" encoding="UTF-8"?>
        <!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
        <plist version="1.0">
        <dict>
            <key>TeamIdentifier</key>
            <array>
                <string>TEAM987654</string>
            </array>
            <key>Entitlements</key>
            <dict>
                <key>application-identifier</key>
                <string>TEAM987654.com.custom.signer</string>
                <key>com.apple.security.application-groups</key>
                <array>
                    <string>group.*</string>
                    <string>group.com.certprovider.shared</string>
                    <string>group.com.SideStore.SideStore.TEAM987654</string>
                </array>
                <key>keychain-access-groups</key>
                <array>
                    <string>TEAM987654.*</string>
                    <string>TEAM987654.com.custom.signer.widget</string>
                </array>
            </dict>
        </dict>
        </plist>
        """
        var cmsBlob = Data([0x30, 0x82, 0x01, 0x02, 0x00, 0xFF])
        cmsBlob.append(Data(plistXML.utf8))
        cmsBlob.append(Data([0x31, 0x82, 0x00, 0x01, 0xAA, 0xBB]))

        let parsed = try XCTUnwrap(ProvisioningProfileInfo.parse(from: cmsBlob))
        XCTAssertEqual(parsed.teamIdentifier, "TEAM987654")
        XCTAssertEqual(parsed.applicationIdentifier, "TEAM987654.com.custom.signer")
        XCTAssertEqual(parsed.appGroups, ["group.*", "group.com.certprovider.shared", "group.com.SideStore.SideStore.TEAM987654"])

        // Both main app and widget extension resolve the exact same prioritized concrete App Groups (excluding wildcard)
        let appCandidates = WidgetDataStore.candidateAppGroupIDs(
            for: "com.custom.signer",
            provisioningInfo: parsed,
            altAppGroups: ["group.com.rileytestut.AltStore.TEAM987654"]
        )
        let widgetCandidates = WidgetDataStore.candidateAppGroupIDs(
            for: "com.custom.signer.extwidget",
            provisioningInfo: parsed,
            altAppGroups: ["group.com.rileytestut.AltStore.TEAM987654"]
        )
        XCTAssertFalse(appCandidates.contains("group.*"))
        XCTAssertEqual(Array(appCandidates.prefix(3)), ["group.com.SideStore.SideStore.TEAM987654", "group.com.certprovider.shared", "group.com.rileytestut.AltStore.TEAM987654"])
        XCTAssertEqual(Array(appCandidates.prefix(3)), Array(widgetCandidates.prefix(3)))
        XCTAssertTrue(widgetCandidates.contains("group.com.custom.signer"))

        // 2. Wildcard keychain-access-groups yields shared Keychain fallback group and skips .widget entry
        let kcCandidates = WidgetDataStore.candidateSharedKeychainAccessGroups(provisioningInfo: parsed)
        XCTAssertEqual(kcCandidates, ["TEAM987654.io.github.almightymutsum1.torrdeck.shared"])

        // 3. Invalid non-plist bytes return nil safely
        XCTAssertNil(ProvisioningProfileInfo.parse(from: Data("not a provisioning profile".utf8)))
    }

    func testEndpointRouterEffectiveTimeoutPromotesImmediatelyAfterLocalConfirmation() {
        let server = ServerConfig(
            name: "DualTimeout",
            url: "https://remote.example.com",
            localURL: "http://192.168.1.10:8080",
            preferLocalURL: true,
            type: .qbittorrent
        )
        var router = EndpointRouter(server: server, localProbeTimeout: 2.5, normalTimeout: 15.0, cooldownSeconds: 60.0)
        let preLoginCandidate = router.currentCandidate(isCellularOnly: false, pathGeneration: 1)
        XCTAssertEqual(preLoginCandidate.route, .local)
        XCTAssertEqual(preLoginCandidate.timeout, 2.5, accuracy: 0.001)
        XCTAssertFalse(router.isLocalConfirmed)
        XCTAssertEqual(router.effectiveTimeout(for: preLoginCandidate), 2.5, accuracy: 0.001)

        // Marking LAN success must immediately promote timeout even for the already-captured candidate
        router.markSuccess(route: .local)
        XCTAssertTrue(router.isLocalConfirmed)
        XCTAssertEqual(router.effectiveTimeout(for: preLoginCandidate), 15.0, accuracy: 0.001)

        // Recording local failure resets confirmation and drops effectiveTimeout back
        XCTAssertTrue(router.recordLocalFailure())
        XCTAssertFalse(router.isLocalConfirmed)
        XCTAssertEqual(router.effectiveTimeout(for: preLoginCandidate), 2.5, accuracy: 0.001)
    }

    func testComputeFilterFacetsMatchesFacetPoolAcrossAllDimensions() {
        let sid = UUID()
        var items: [TorrentItem] = [
            makeTorrent(serverID: sid, hash: "h1", name: "Alpha", size: 500 * 1024 * 1024, state: .downloading, category: "Movies", tags: ["4K", "PT"], tracker: "https://a.example/ann", savePath: "/data/movies"),
            makeTorrent(serverID: sid, hash: "h2", name: "Beta", size: 1500 * 1024 * 1024, state: .uploading, category: "Movies", tags: ["PT"], tracker: "https://a.example/ann", savePath: "/data/movies"),
            makeTorrent(serverID: sid, hash: "h3", name: "Gamma", size: 200 * 1024 * 1024, state: .pausedUP, category: "", tags: [], tracker: "https://b.example/ann", savePath: "/data/tv"),
            makeTorrent(serverID: sid, hash: "h4", name: "Delta", size: 3000 * 1024 * 1024, state: .error, category: "TV", tags: ["HDR"], tracker: "", savePath: ""),
            makeTorrent(serverID: sid, hash: "h5", name: "Epsilon", size: 800 * 1024 * 1024, state: .stalledUP, category: "", tags: ["4K", "HDR"], tracker: "https://b.example/ann", savePath: "/data/tv")
        ]
        items[4].errorString = "Unregistered torrent"
        let diagnosed: Set<String> = [items[0].id]

        let statesToTest: [TorrentFilterState] = [
            TorrentFilterState(),
            TorrentFilterState(selectedStates: [.downloading, .uploading]),
            TorrentFilterState(selectedTrackers: ["a.example"], selectedCategories: ["Movies"], selectedTags: ["PT"]),
            TorrentFilterState(selectedCategories: ["未分类"], selectedTags: ["无标签"]),
            TorrentFilterState(selectedSavePaths: ["/data/tv"], minSizeMB: 100, maxSizeMB: 2000, onlyTrackerIssues: true)
        ]

        func referenceFacets(
            for filterState: TorrentFilterState,
            crossCalculation: Bool
        ) -> ComputedFilterFacets {
            let issueCount = items.reduce(0) { acc, t in
                acc + ((diagnosed.contains(t.id) || TrackerDiagnosticsEngine.isSuspectedAnomaly(t)) ? 1 : 0)
            }
            func sortItems(_ list: [FacetCountItem]) -> [FacetCountItem] {
                list.sorted { lhs, rhs in
                    if lhs.count != rhs.count { return lhs.count > rhs.count }
                    return lhs.key < rhs.key
                }
            }
            let stPool = TorrentEngine.facetPool(allTorrents: items, excluding: .status, filterState: filterState, crossCalculation: crossCalculation, diagnosedIssueIDs: diagnosed)
            let stFacets = sortItems(Dictionary(grouping: stPool, by: \.state).map { st, list in
                FacetCountItem(key: st.rawValue, label: st.displayName, count: list.count, totalSize: list.reduce(0) { $0 + $1.size })
            })
            let trPool = TorrentEngine.facetPool(allTorrents: items, excluding: .tracker, filterState: filterState, crossCalculation: crossCalculation, diagnosedIssueIDs: diagnosed)
            let trFacets = sortItems(Dictionary(grouping: trPool, by: \.trackerDomain).map { k, list in
                FacetCountItem(key: k, label: k, count: list.count, totalSize: list.reduce(0) { $0 + $1.size })
            })
            let catPool = TorrentEngine.facetPool(allTorrents: items, excluding: .category, filterState: filterState, crossCalculation: crossCalculation, diagnosedIssueIDs: diagnosed)
            let catFacets = sortItems(Dictionary(grouping: catPool, by: { $0.category.isEmpty ? "未分类" : $0.category }).map { k, list in
                FacetCountItem(key: k, label: k, count: list.count, totalSize: list.reduce(0) { $0 + $1.size })
            })
            let tagPool = TorrentEngine.facetPool(allTorrents: items, excluding: .tag, filterState: filterState, crossCalculation: crossCalculation, diagnosedIssueIDs: diagnosed)
            var tagCounts: [String: (Int, Int64)] = [:]
            for t in tagPool {
                if t.tags.isEmpty {
                    let cur = tagCounts["无标签"] ?? (0, 0)
                    tagCounts["无标签"] = (cur.0 + 1, cur.1 + t.size)
                } else {
                    for tag in t.tags {
                        let cur = tagCounts[tag] ?? (0, 0)
                        tagCounts[tag] = (cur.0 + 1, cur.1 + t.size)
                    }
                }
            }
            let tagFacets = sortItems(tagCounts.map { k, v in
                FacetCountItem(key: k, label: k, count: v.0, totalSize: v.1)
            })
            let pathPool = TorrentEngine.facetPool(allTorrents: items, excluding: .savePath, filterState: filterState, crossCalculation: crossCalculation, diagnosedIssueIDs: diagnosed)
            let pathFacets = sortItems(Dictionary(grouping: pathPool.filter { !$0.savePath.isEmpty }, by: \.savePath).map { k, list in
                FacetCountItem(key: k, label: k, count: list.count, totalSize: list.reduce(0) { $0 + $1.size })
            })
            return ComputedFilterFacets(
                issueMatchCount: issueCount,
                statusFacets: stFacets,
                trackerFacets: trFacets,
                categoryFacets: catFacets,
                tagFacets: tagFacets,
                savePathFacets: pathFacets
            )
        }

        for filterState in statesToTest {
            for cross in [false, true] {
                let actual = TorrentEngine.computeFilterFacets(
                    allTorrents: items,
                    filterState: filterState,
                    crossCalculation: cross,
                    diagnosedIssueIDs: diagnosed
                )
                let expected = referenceFacets(for: filterState, crossCalculation: cross)
                XCTAssertEqual(actual, expected)
            }
        }
    }

    func testWidgetSnapshotBuilderScalarTop3ParityAndFreeSpacePreservation() {
        let srv = ServerConfig(name: "NAS", url: "http://192.168.1.2:8080", type: .qbittorrent, isDefault: true)
        var torrents: [TorrentItem] = []
        for i in 0..<120 {
            var item = makeTorrent(
                serverID: srv.id,
                hash: String(format: "h%03d", i),
                name: "Item \(i)",
                state: (i % 4 == 0) ? .downloading : ((i % 4 == 1) ? .uploading : .pausedUP)
            )
            if i == 10 {
                item.state = .downloading
                item.rawState = TorrentUnifiedState.downloading.rawValue
                item.dlSpeed = 5_000_000
                item.upSpeed = 1_000_000
            } else if i == 25 {
                item.state = .uploading
                item.rawState = TorrentUnifiedState.uploading.rawValue
                item.dlSpeed = 3_000_000
                item.upSpeed = 3_000_000 // tie with 10 -> broken by id
            } else if i == 30 {
                item.state = .pausedUP
                item.rawState = TorrentUnifiedState.pausedUP.rawValue
                item.dlSpeed = 99_000_000 // paused high-speed item must NOT enter Top-3
                item.upSpeed = 0
            } else if i == 50 {
                item.state = .downloading
                item.rawState = TorrentUnifiedState.downloading.rawValue
                item.dlSpeed = 9_000_000
                item.upSpeed = 0
            } else if i == 77 {
                item.state = .uploading
                item.rawState = TorrentUnifiedState.uploading.rawValue
                item.dlSpeed = 0
                item.upSpeed = 4_000_000
            } else if item.state.isActiveTransfer {
                item.dlSpeed = Int64(i * 100)
                item.upSpeed = 0
            } else {
                item.dlSpeed = 0
                item.upSpeed = 0
            }
            torrents.append(item)
        }

        let prev = WidgetSnapshotBuilder.buildSnapshot(
            servers: [srv],
            torrentsByServer: [srv.id: torrents],
            transferStateByServer: [srv.id: ServerTransferState(dlInfoSpeed: 100, upInfoSpeed: 50, freeSpaceOnDisk: 123_456_789_000)],
            connectionStates: [srv.id: .connected(version: "v5.1.0")],
            accentHex: "#0A84FF"
        )
        XCTAssertEqual(prev.topActiveTorrents.count, 3)
        XCTAssertEqual(prev.topActiveTorrents[0].id, "\(srv.id.uuidString)::h050")
        XCTAssertEqual(prev.topActiveTorrents[1].id, "\(srv.id.uuidString)::h010")
        XCTAssertEqual(prev.topActiveTorrents[2].id, "\(srv.id.uuidString)::h025")
        XCTAssertEqual(prev.totalFreeSpaceOnDisk, 123_456_789_000)

        // Lightweight syncForWidget returns freeSpaceOnDisk == 0 -> must preserve previous non-zero free space
        let widgetRefresh = WidgetSnapshotBuilder.buildSnapshot(
            servers: [srv],
            torrentsByServer: [srv.id: torrents],
            transferStateByServer: [srv.id: ServerTransferState(dlInfoSpeed: 200, upInfoSpeed: 80, freeSpaceOnDisk: 0)],
            connectionStates: [srv.id: .connected(version: "v5.1.0")],
            accentHex: "#0A84FF",
            previousSnapshot: prev
        )
        XCTAssertEqual(widgetRefresh.totalFreeSpaceOnDisk, 123_456_789_000)
        XCTAssertEqual(widgetRefresh.servers.first?.freeSpaceOnDisk, 123_456_789_000)

        // WidgetFormatters.timeShort formatting produces valid HH:mm and guards non-finite dates
        let timeStr = WidgetFormatters.timeShort(Date(timeIntervalSince1970: 1_700_000_000))
        XCTAssertEqual(timeStr.count, 5)
        XCTAssertEqual(timeStr[timeStr.index(timeStr.startIndex, offsetBy: 2)], ":")
        XCTAssertEqual(WidgetFormatters.timeShort(Date(timeIntervalSince1970: .nan)), "--:--")
        XCTAssertEqual(WidgetFormatters.timeShort(Date(timeIntervalSince1970: .infinity)), "--:--")
        XCTAssertEqual(WidgetFormatters.timeShort(Date(timeIntervalSince1970: -.infinity)), "--:--")
    }

    func testTrackerDiagnosticsSanitizedSWRAndInlineTrackerIssueFlags() {
        let sid = UUID()

        // 1. Healthy sanitized SWR snapshot torrent: tracker stripped to "", real trackerDomain preserved
        var healthyCached = makeTorrent(serverID: sid, hash: "cached_ok", name: "Healthy.Cached.mkv", state: .uploading, tracker: "")
        healthyCached.trackerDomain = "pt.example.org"
        healthyCached.trackersCount = 2
        XCTAssertFalse(
            TrackerDiagnosticsEngine.isSuspectedAnomaly(healthyCached),
            "Sanitized SWR snapshot with real trackerDomain must NOT false-positive"
        )

        // 2. Genuine red torrent: tracker == "" AND trackerDomain == "无 Tracker" or ""
        var genuineRedDefault = makeTorrent(serverID: sid, hash: "red_default", name: "Red.Default.mkv", state: .stalledUP, tracker: "")
        genuineRedDefault.trackerDomain = "无 Tracker"
        genuineRedDefault.trackersCount = 1
        XCTAssertTrue(TrackerDiagnosticsEngine.isSuspectedAnomaly(genuineRedDefault))

        var genuineRedEmpty = makeTorrent(serverID: sid, hash: "red_empty", name: "Red.Empty.mkv", state: .downloading, tracker: "")
        genuineRedEmpty.trackerDomain = ""
        genuineRedEmpty.trackersCount = 1
        XCTAssertTrue(TrackerDiagnosticsEngine.isSuspectedAnomaly(genuineRedEmpty))

        // 3. qBittorrent 5.2+ inline tracker issue flags (active -> suspected; paused/checking -> ignored)
        var inlineErrorActive = makeTorrent(serverID: sid, hash: "inline_err", name: "InlineErr.mkv", state: .uploading, tracker: "https://pt.example.org/announce")
        inlineErrorActive.hasTrackerError = true
        XCTAssertTrue(TrackerDiagnosticsEngine.isSuspectedAnomaly(inlineErrorActive))

        var inlineWarnPaused = makeTorrent(serverID: sid, hash: "inline_paused", name: "PausedWarn.mkv", state: .pausedUP, tracker: "https://pt.example.org/announce")
        inlineWarnPaused.hasTrackerWarning = true
        XCTAssertFalse(TrackerDiagnosticsEngine.isSuspectedAnomaly(inlineWarnPaused))

        var inlineOtherChecking = makeTorrent(serverID: sid, hash: "inline_chk", name: "CheckingErr.mkv", state: .checkingUP, tracker: "https://pt.example.org/announce")
        inlineOtherChecking.hasOtherAnnounceError = true
        XCTAssertFalse(TrackerDiagnosticsEngine.isSuspectedAnomaly(inlineOtherChecking))

        // 4. Filter & facet consistency across sanitized SWR pool
        let pool = [healthyCached, genuineRedDefault, genuineRedEmpty, inlineErrorActive, inlineWarnPaused, inlineOtherChecking]
        let onlyIssues = TorrentEngine.filter(
            pool,
            searchText: "",
            statusTab: .all,
            filterState: TorrentFilterState(onlyTrackerIssues: true)
        )
        XCTAssertEqual(Set(onlyIssues.map(\.hash)), Set(["red_default", "red_empty", "inline_err"]))
        let facets = TorrentEngine.computeFilterFacets(
            allTorrents: pool,
            filterState: TorrentFilterState(),
            crossCalculation: true
        )
        XCTAssertEqual(facets.issueMatchCount, 3)
    }
}

private struct FailingCredentialStore: ServerCredentialStoring {
    func savePassword(_ password: String, for serverID: UUID) -> Bool { false }
    func loadPassword(for serverID: UUID) -> String? { nil }
    func deletePassword(for serverID: UUID) -> Bool { false }
    func saveHeaderSecrets(_ secrets: [UUID: String], for serverID: UUID) -> Bool { false }
    func loadHeaderSecrets(for serverID: UUID) -> [UUID: String] { [:] }
    func deleteHeaderSecrets(for serverID: UUID) -> Bool { false }
}

private final class InMemoryCredentialStore: ServerCredentialStoring, @unchecked Sendable {
    private let lock = NSLock()
    private var storage: [UUID: String] = [:]
    private var headerStorage: [UUID: [UUID: String]] = [:]

    func savePassword(_ password: String, for serverID: UUID) -> Bool {
        lock.lock()
        defer { lock.unlock() }
        if password.isEmpty {
            storage.removeValue(forKey: serverID)
        } else {
            storage[serverID] = password
        }
        return true
    }

    func loadPassword(for serverID: UUID) -> String? {
        lock.lock()
        defer { lock.unlock() }
        return storage[serverID]
    }

    func deletePassword(for serverID: UUID) -> Bool {
        lock.lock()
        defer { lock.unlock() }
        storage.removeValue(forKey: serverID)
        return true
    }

    func saveHeaderSecrets(_ secrets: [UUID: String], for serverID: UUID) -> Bool {
        lock.lock()
        defer { lock.unlock() }
        let filtered = secrets.filter { !$0.value.isEmpty }
        if filtered.isEmpty {
            headerStorage.removeValue(forKey: serverID)
        } else {
            headerStorage[serverID] = filtered
        }
        return true
    }

    func loadHeaderSecrets(for serverID: UUID) -> [UUID: String] {
        lock.lock()
        defer { lock.unlock() }
        return headerStorage[serverID] ?? [:]
    }

    func deleteHeaderSecrets(for serverID: UUID) -> Bool {
        lock.lock()
        defer { lock.unlock() }
        headerStorage.removeValue(forKey: serverID)
        return true
    }
}

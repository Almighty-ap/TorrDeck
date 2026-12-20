import Foundation
import os
import XCTest
@testable import TorrDeck

@MainActor
final class AppStatePerformanceTests: XCTestCase {

    // MARK: - Isolated Test Doubles

    private final class TestCredentialStore: ServerCredentialStoring {
        private struct Storage: Sendable {
            var passwords: [UUID: String] = [:]
            var headers: [UUID: [UUID: String]] = [:]
        }

        private let storage = OSAllocatedUnfairLock(initialState: Storage())

        func savePassword(_ password: String, for serverID: UUID) -> Bool {
            storage.withLock { state in
                if password.isEmpty {
                    state.passwords.removeValue(forKey: serverID)
                } else {
                    state.passwords[serverID] = password
                }
            }
            return true
        }

        func loadPassword(for serverID: UUID) -> String? {
            storage.withLock { $0.passwords[serverID] }
        }

        func deletePassword(for serverID: UUID) -> Bool {
            storage.withLock { _ = $0.passwords.removeValue(forKey: serverID) }
            return true
        }

        func saveHeaderSecrets(_ secrets: [UUID: String], for serverID: UUID) -> Bool {
            storage.withLock { state in
                let filtered = secrets.filter { !$0.value.isEmpty }
                if filtered.isEmpty {
                    state.headers.removeValue(forKey: serverID)
                } else {
                    state.headers[serverID] = filtered
                }
            }
            return true
        }

        func loadHeaderSecrets(for serverID: UUID) -> [UUID: String] {
            storage.withLock { $0.headers[serverID] ?? [:] }
        }

        func deleteHeaderSecrets(for serverID: UUID) -> Bool {
            storage.withLock { _ = $0.headers.removeValue(forKey: serverID) }
            return true
        }
    }

    private final class VirtualClock: Sendable {
        private let epochMs: OSAllocatedUnfairLock<Int64>

        init(initialEpochMs: Int64 = 1_760_000_000_000) {
            self.epochMs = OSAllocatedUnfairLock(initialState: initialEpochMs)
        }

        func nowEpochMs() -> Int64 {
            epochMs.withLock { $0 }
        }

        func advance(seconds: Int64) {
            epochMs.withLock { $0 += seconds * 1_000 }
        }
    }

    private actor AsyncGate {
        private var isOpen: Bool = false
        private var waiters: [UUID: CheckedContinuation<Void, Error>] = [:]

        func wait() async throws {
            if isOpen { return }
            try Task.checkCancellation()
            let id = UUID()
            try await withTaskCancellationHandler {
                try await withCheckedThrowingContinuation { (cont: CheckedContinuation<Void, Error>) in
                    if isOpen {
                        cont.resume()
                    } else if Task.isCancelled {
                        cont.resume(throwing: CancellationError())
                    } else {
                        waiters[id] = cont
                    }
                }
            } onCancel: {
                Task { await self.cancelWaiter(id: id) }
            }
        }

        func open() {
            guard !isOpen else { return }
            isOpen = true
            let pending = Array(waiters.values)
            waiters.removeAll()
            for cont in pending {
                cont.resume()
            }
        }

        private func cancelWaiter(id: UUID) {
            guard let cont = waiters.removeValue(forKey: id) else { return }
            cont.resume(throwing: CancellationError())
        }
    }

    private actor PollingSleepController {
        private var recordedDurations: [Duration] = []
        private var pendingWaiters: [(id: UUID, cont: CheckedContinuation<Void, Error>)] = []
        private var countWaiters: [(target: Int, cont: CheckedContinuation<Void, Never>)] = []

        func sleep(_ duration: Duration) async throws {
            try Task.checkCancellation()
            recordedDurations.append(duration)
            notifyCountWaiters()
            let id = UUID()
            try await withTaskCancellationHandler {
                try await withCheckedThrowingContinuation { (cont: CheckedContinuation<Void, Error>) in
                    if Task.isCancelled {
                        cont.resume(throwing: CancellationError())
                    } else {
                        pendingWaiters.append((id: id, cont: cont))
                    }
                }
            } onCancel: {
                Task { await self.cancelWaiter(id: id) }
            }
        }

        func waitForSleepCount(_ target: Int) async {
            if recordedDurations.count >= target { return }
            await withCheckedContinuation { (cont: CheckedContinuation<Void, Never>) in
                if recordedDurations.count >= target {
                    cont.resume()
                } else {
                    countWaiters.append((target: target, cont: cont))
                }
            }
        }

        func durations() -> [Duration] {
            recordedDurations
        }

        func releaseNext() {
            guard !pendingWaiters.isEmpty else { return }
            let next = pendingWaiters.removeFirst()
            next.cont.resume()
        }

        func releaseAll() {
            let all = pendingWaiters
            pendingWaiters.removeAll()
            for item in all {
                item.cont.resume()
            }
        }

        private func cancelWaiter(id: UUID) {
            guard let idx = pendingWaiters.firstIndex(where: { $0.id == id }) else { return }
            let item = pendingWaiters.remove(at: idx)
            item.cont.resume(throwing: CancellationError())
        }

        private func notifyCountWaiters() {
            let current = recordedDurations.count
            var remaining: [(target: Int, cont: CheckedContinuation<Void, Never>)] = []
            for waiter in countWaiters {
                if current >= waiter.target {
                    waiter.cont.resume()
                } else {
                    remaining.append(waiter)
                }
            }
            countWaiters = remaining
        }
    }

    private actor ControlledSyncClient: TorrentClientProtocol {
        typealias SyncProvider = @Sendable (_ reset: Bool, _ callIndex: Int) async throws -> SyncDeltaResult

        private var provider: SyncProvider
        private var startedCount: Int = 0
        private var cancelledCount: Int = 0
        private var recordedResets: [Bool] = []
        private var syncCountWaiters: [(target: Int, cont: CheckedContinuation<Void, Never>)] = []

        init(provider: SyncProvider? = nil) {
            self.provider = provider ?? { reset, idx in
                SyncDeltaResult(
                    fullUpdate: reset || idx == 1,
                    rid: idx,
                    version: "v5.2.0",
                    torrents: [],
                    removedHashes: [],
                    updatedTorrents: [:],
                    categories: [],
                    categoriesRemoved: [],
                    tags: [],
                    tagsRemoved: [],
                    transferState: ServerTransferState(),
                    activeRoute: .local,
                    torrentsChanged: reset || idx == 1,
                    perfMetrics: SyncPerfMetrics(httpMs: 10, parseMs: 4, mergeMs: 1, fullUpdate: reset || idx == 1, rid: idx)
                )
            }
        }

        func setProvider(_ newProvider: @escaping SyncProvider) {
            provider = newProvider
        }

        func startedSyncCalls() -> Int { startedCount }
        func cancelledSyncCalls() -> Int { cancelledCount }
        func resetFlags() -> [Bool] { recordedResets }

        func waitForSyncCount(_ target: Int) async {
            if startedCount >= target { return }
            await withCheckedContinuation { (cont: CheckedContinuation<Void, Never>) in
                if startedCount >= target {
                    cont.resume()
                } else {
                    syncCountWaiters.append((target: target, cont: cont))
                }
            }
        }

        private func notifySyncCountWaiters() {
            let current = startedCount
            var remaining: [(target: Int, cont: CheckedContinuation<Void, Never>)] = []
            for waiter in syncCountWaiters {
                if current >= waiter.target {
                    waiter.cont.resume()
                } else {
                    remaining.append(waiter)
                }
            }
            syncCountWaiters = remaining
        }

        func testConnection() async throws -> String { "v5.2.0" }

        func syncMaindata(reset: Bool) async throws -> SyncDeltaResult {
            startedCount += 1
            let idx = startedCount
            recordedResets.append(reset)
            notifySyncCountWaiters()
            let activeProvider = provider
            do {
                return try await activeProvider(reset, idx)
            } catch {
                if error.isTaskCancellation || Task.isCancelled {
                    cancelledCount += 1
                }
                throw error
            }
        }

        func addTorrents(_ request: AddTorrentRequest) async throws {}
        func startTorrents(_ torrents: [TorrentItem]) async throws {}
        func pauseTorrents(_ torrents: [TorrentItem]) async throws {}
        func recheckTorrents(_ torrents: [TorrentItem]) async throws {}
        func reannounceTorrents(_ torrents: [TorrentItem]) async throws {}
        func deleteTorrents(_ torrents: [TorrentItem], deleteFiles: Bool) async throws {}
        func renameTorrent(_ torrent: TorrentItem, newName: String) async throws {}
        func setLocation(_ torrents: [TorrentItem], location: String, moveFiles: Bool) async throws {}
        func setCategory(_ torrents: [TorrentItem], category: String) async throws {}
        func createCategory(name: String, savePath: String) async throws {}
        func editCategory(name: String, savePath: String) async throws {}
        func removeCategories(_ names: [String]) async throws {}
        func addTags(_ torrents: [TorrentItem], tags: [String]) async throws {}
        func removeTags(_ torrents: [TorrentItem], tags: [String]) async throws {}
        func createTags(_ tags: [String]) async throws {}
        func deleteTags(_ tags: [String]) async throws {}
        func setDownloadLimit(_ torrents: [TorrentItem], bytesPerSec: Int64) async throws {}
        func setUploadLimit(_ torrents: [TorrentItem], bytesPerSec: Int64) async throws {}
        func setShareLimits(_ torrents: [TorrentItem], ratioLimit: Double, seedingTimeMinutes: Int64) async throws {}
        func setAutoManagement(_ torrents: [TorrentItem], enabled: Bool) async throws {}
        func setForceStart(_ torrents: [TorrentItem], enabled: Bool) async throws {}
        func setSuperSeeding(_ torrents: [TorrentItem], enabled: Bool) async throws {}
        func toggleSequentialDownload(_ torrents: [TorrentItem]) async throws {}
        func toggleFirstLastPiecePrio(_ torrents: [TorrentItem]) async throws {}
        func adjustQueue(_ torrents: [TorrentItem], action: QueueAction) async throws {}
        func fetchTrackers(for torrent: TorrentItem) async throws -> [TorrentTracker] { [] }
        func fetchTrackersBatch(
            for torrents: [TorrentItem],
            maxConcurrency: Int,
            onProgress: (@Sendable (Int, Int) -> Void)?
        ) async throws -> [String: [TorrentTracker]] { [:] }
        func addTrackers(to torrent: TorrentItem, urls: [String]) async throws {}
        func editTracker(on torrent: TorrentItem, origUrl: String, newUrl: String, trackerId: Int?) async throws {}
        func removeTrackers(from torrent: TorrentItem, urls: [String], trackerIds: [Int]) async throws {}
        func fetchPeers(for torrent: TorrentItem) async throws -> [TorrentPeer] { [] }
        func banPeer(ipPort: String) async throws {}
        func fetchFiles(for torrent: TorrentItem) async throws -> [TorrentFileEntry] { [] }
        func setFilesPriority(on torrent: TorrentItem, fileIndices: [Int], priority: Int) async throws {}
        func exportTorrent(_ torrent: TorrentItem) async throws -> Data { Data() }
        func toggleAltSpeedLimits() async throws {}
        func fetchPreferences() async throws -> ServerPreferences { ServerPreferences() }
        func updatePreferences(_ prefs: ServerPreferences) async throws {}
        func fetchServerLogs(lastKnownId: Int) async throws -> [QbLogEntry] { [] }
    }

    // MARK: - Test Environment Helpers

    private struct TestEnv {
        let suiteName: String
        let defaults: UserDefaults
        let creds: TestCredentialStore
        let tempDir: URL
        let snapshotCache: TorrentSnapshotCache

        func cleanup() {
            defaults.removePersistentDomain(forName: suiteName)
            try? FileManager.default.removeItem(at: tempDir)
        }
    }

    private func makeTestEnv(servers: [ServerConfig], pollingIntervalSeconds: Double = 3.0) throws -> TestEnv {
        let suiteName = "com.torrdeck.tests.appstate.\(UUID().uuidString)"
        let defaults = UserDefaults(suiteName: suiteName)!
        let creds = TestCredentialStore()
        let tempDir = FileManager.default.temporaryDirectory
            .appendingPathComponent("torrdeck-appstate-tests-\(UUID().uuidString)", isDirectory: true)
        try FileManager.default.createDirectory(at: tempDir, withIntermediateDirectories: true)

        try PersistenceService.saveServersOrThrow(servers, defaults: defaults, credentialStore: creds)
        var settings = GlobalSettings()
        settings.agreedPrivacyPolicy = true
        settings.pollingIntervalSeconds = pollingIntervalSeconds
        PersistenceService.saveGlobalSettings(settings, defaults: defaults)

        return TestEnv(
            suiteName: suiteName,
            defaults: defaults,
            creds: creds,
            tempDir: tempDir,
            snapshotCache: TorrentSnapshotCache(directoryURL: tempDir)
        )
    }

    private func makeTorrent(
        serverID: UUID,
        index: Int,
        state: TorrentUnifiedState = .uploading,
        name: String? = nil,
        category: String = "",
        tags: [String] = [],
        tracker: String = "https://tracker.example.org/announce?passkey=SECRET_KEY",
        size: Int64? = nil,
        progress: Double? = nil,
        dlSpeed: Int64? = nil,
        upSpeed: Int64? = nil
    ) -> TorrentItem {
        let hash = String(format: "h%08d", index)
        let resolvedName = name ?? "Release.S01E\(index).2160p.mkv"
        let resolvedSize = size ?? Int64(index + 1) * 100_000_000
        let resolvedProgress = progress ?? (state.isDownloadingGroup ? 0.5 : 1.0)
        let resolvedDl = dlSpeed ?? (state.isDownloadingGroup ? 250_000 : 0)
        let resolvedUp = upSpeed ?? (state.isSeedingGroup ? 120_000 : 0)
        return TorrentItem(
            id: "\(serverID.uuidString)::\(hash)",
            serverID: serverID,
            serverType: .qbittorrent,
            trNumericID: nil,
            hash: hash,
            name: resolvedName,
            size: resolvedSize,
            totalSize: resolvedSize,
            progress: resolvedProgress,
            state: state,
            rawState: state.rawValue,
            dlSpeed: resolvedDl,
            upSpeed: resolvedUp,
            eta: state.isDownloadingGroup ? 300 : 0,
            ratio: 1.5,
            category: category,
            tags: tags,
            savePath: "/downloads/\(index % 5)",
            contentPath: "/downloads/\(index % 5)/\(resolvedName)",
            tracker: tracker,
            trackersCount: 1,
            numSeeds: 5,
            numComplete: 10,
            numLeechs: 2,
            numIncomplete: 4,
            downloaded: resolvedSize,
            uploaded: resolvedSize * 2,
            amountLeft: state.isDownloadingGroup ? resolvedSize / 2 : 0,
            addedOn: 1_700_000_000 + Int64(index),
            completionOn: 1_700_001_000 + Int64(index),
            lastActivity: 1_700_002_000 + Int64(index),
            timeActive: 3600,
            seedingTime: 1800,
            availability: 1.0,
            priority: index,
            autoTmm: true,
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

    // MARK: - 1. Idempotent startPolling

    func testStartPollingIsIdempotentAndDoesNotCancelInFlightFirstSync() async throws {
        let srv = ServerConfig(name: "NAS", url: "http://10.0.0.1:8080", isDefault: true)
        let env = try makeTestEnv(servers: [srv], pollingIntervalSeconds: 3.0)
        defer { env.cleanup() }

        let firstGate = AsyncGate()
        let t1 = makeTorrent(serverID: srv.id, index: 1)
        let client = ControlledSyncClient { _, idx in
            if idx == 1 {
                try await firstGate.wait()
            }
            return SyncDeltaResult(
                fullUpdate: idx == 1,
                rid: idx,
                version: "v5.2.0",
                torrents: [t1],
                removedHashes: [],
                categories: [],
                categoriesRemoved: [],
                tags: [],
                tagsRemoved: [],
                transferState: ServerTransferState(),
                torrentsChanged: idx == 1
            )
        }
        let sleepCtrl = PollingSleepController()

        let state = AppState(
            defaults: env.defaults,
            credentialStore: env.creds,
            snapshotCache: env.snapshotCache,
            clientFactory: { _ in client },
            pollingSleep: { try await sleepCtrl.sleep($0) },
            autoLoadCachedSnapshots: false
        )

        // Back-to-back startPolling() with identical interval must NOT cancel first in-flight sync
        state.startPolling()
        await client.waitForSyncCount(1)
        state.startPolling()
        await Task.yield()

        let callsBeforeOpen = await client.startedSyncCalls()
        let cancelledBeforeOpen = await client.cancelledSyncCalls()
        XCTAssertEqual(callsBeforeOpen, 1, "Second startPolling() with same interval must be idempotent")
        XCTAssertEqual(cancelledBeforeOpen, 0, "In-flight first sync must NOT be cancelled")

        await firstGate.open()
        await sleepCtrl.waitForSleepCount(1)
        XCTAssertEqual(state.torrentsByServer[srv.id]?.count, 1)

        // Changing polling interval cleanly restarts polling and issues a new sync
        state.settings.pollingIntervalSeconds = 5.0
        state.startPolling()
        await client.waitForSyncCount(2)
        let callsAfterIntervalChange = await client.startedSyncCalls()
        XCTAssertEqual(callsAfterIntervalChange, 2)

        state.stopPolling()
        await state.awaitPendingSnapshotSaves()
    }

    // MARK: - 2. Tab-Aware Polling Pause & Immediate Wakeup

    func testPollingPausesOnNonDataTabsAndResumesImmediatelyOnDataTab() async throws {
        let srv = ServerConfig(name: "NAS", url: "http://10.0.0.1:8080", isDefault: true)
        let env = try makeTestEnv(servers: [srv], pollingIntervalSeconds: 3.0)
        defer { env.cleanup() }

        let client = ControlledSyncClient()
        let sleepCtrl = PollingSleepController()

        let state = AppState(
            defaults: env.defaults,
            credentialStore: env.creds,
            snapshotCache: env.snapshotCache,
            clientFactory: { _ in client },
            pollingSleep: { try await sleepCtrl.sleep($0) },
            autoLoadCachedSnapshots: false
        )

        state.startPolling()
        await client.waitForSyncCount(1)
        await sleepCtrl.waitForSleepCount(1)

        // Switch to Settings tab -> polling destination becomes inactive and suspends loop
        state.selectTab(.settings)
        XCTAssertFalse(state.navigation.shouldPollCurrentDestination)
        XCTAssertFalse(state.isPollingDestinationActive)

        // Release sleep; next loop iteration must suspend instead of issuing a sync request
        await sleepCtrl.releaseNext()
        try await Task.sleep(for: .milliseconds(30))
        let callsOnSettings = await client.startedSyncCalls()
        XCTAssertEqual(callsOnSettings, 1, "Polling must pause while on Settings tab")

        // Switching to Tools tab must remain paused
        state.selectTab(.tools)
        XCTAssertFalse(state.navigation.shouldPollCurrentDestination)
        XCTAssertFalse(state.isPollingDestinationActive)
        try await Task.sleep(for: .milliseconds(30))
        let callsOnTools = await client.startedSyncCalls()
        XCTAssertEqual(callsOnTools, 1, "Polling must remain paused while on Tools tab")

        // Returning to Data/Overview tab wakes loop immediately and runs incremental sync (reset: false)
        state.openOverview()
        XCTAssertTrue(state.navigation.shouldPollCurrentDestination)
        XCTAssertTrue(state.isPollingDestinationActive)
        await client.waitForSyncCount(2)
        let resets = await client.resetFlags()
        XCTAssertEqual(resets.last, false, "Wakeup sync must use incremental reset: false")

        state.stopPolling()
        await state.awaitPendingSnapshotSaves()
    }

    // MARK: - 3. Server Switch Default reset: false

    func testOpenServerTorrentsAndSelectServerAndRefreshUseResetFalse() async throws {
        let srv1 = ServerConfig(name: "A", url: "http://10.0.0.1:8080", isDefault: true)
        let srv2 = ServerConfig(name: "B", url: "http://10.0.0.2:8080")
        let env = try makeTestEnv(servers: [srv1, srv2])
        defer { env.cleanup() }

        let client1 = ControlledSyncClient()
        let client2 = ControlledSyncClient()
        let srv1ID = srv1.id

        let state = AppState(
            defaults: env.defaults,
            credentialStore: env.creds,
            snapshotCache: env.snapshotCache,
            clientFactory: { server in server.id == srv1ID ? client1 : client2 },
            autoLoadCachedSnapshots: false
        )

        state.openServerTorrents(srv1)
        await state.awaitPendingServerSwitchRefresh()
        let r1AfterOpen = await client1.resetFlags()
        XCTAssertEqual(r1AfterOpen, [false])

        state.selectServerAndRefresh(srv2)
        await state.awaitPendingServerSwitchRefresh()
        let r2AfterSelect = await client2.resetFlags()
        XCTAssertEqual(r2AfterSelect, [false])

        state.selectServerAndRefresh(nil)
        await state.awaitPendingServerSwitchRefresh()
        let r1AfterAll = await client1.resetFlags()
        let r2AfterAll = await client2.resetFlags()
        XCTAssertEqual(r1AfterAll, [false, false])
        XCTAssertEqual(r2AfterAll, [false, false])

        // Default refreshAllServers() also uses reset: false
        await state.refreshAllServers(includeAllServers: true)
        let r1Final = await client1.resetFlags()
        let r2Final = await client2.resetFlags()
        XCTAssertEqual(r1Final, [false, false, false])
        XCTAssertEqual(r2Final, [false, false, false])
        await state.awaitPendingSnapshotSaves()
    }

    // MARK: - 4. Zero-Change Delta Skips torrentsRevision & Recompute

    func testNoChangeDeltaSkipsRevisionIncrementAndFilterSort() async throws {
        let srv = ServerConfig(name: "NAS", url: "http://10.0.0.1:8080", isDefault: true)
        let env = try makeTestEnv(servers: [srv])
        defer { env.cleanup() }

        let initial = [
            makeTorrent(serverID: srv.id, index: 1),
            makeTorrent(serverID: srv.id, index: 2)
        ]
        let sentinelReplacement = [
            makeTorrent(serverID: srv.id, index: 99, name: "ShouldNotBeApplied.mkv")
        ]
        let client = ControlledSyncClient { _, idx in
            SyncDeltaResult(
                fullUpdate: idx == 1,
                rid: idx,
                version: "v5.2.0",
                torrents: idx == 1 ? initial : sentinelReplacement,
                removedHashes: [],
                categories: [TorrentCategory(name: "Movies", savePath: "/dl/movies")],
                categoriesRemoved: [],
                tags: ["pt"],
                tagsRemoved: [],
                transferState: ServerTransferState(dlInfoSpeed: 100),
                activeRoute: .local,
                torrentsChanged: idx == 1
            )
        }

        let state = AppState(
            defaults: env.defaults,
            credentialStore: env.creds,
            snapshotCache: env.snapshotCache,
            clientFactory: { _ in client },
            autoLoadCachedSnapshots: false
        )

        await state.refreshServer(srv, reset: false)
        await state.awaitPendingFilterSort()

        let revAfterFirst = state.torrentsRevision
        let serverRevAfterFirst = state.serverTorrentsRevision[srv.id]
        let filterGenAfterFirst = state.filteredTorrentsGeneration
        let filterCountAfterFirst = state.filterSortCompletedCount
        XCTAssertEqual(state.torrentsByServer[srv.id]?.count, 2)
        XCTAssertEqual(state.filteredTorrents.count, 2)

        // Second sync returns torrentsChanged == false -> MUST NOT write torrents, bump revision, or re-run filter_sort
        await state.refreshServer(srv, reset: false)
        await state.awaitPendingFilterSort()

        XCTAssertEqual(state.torrentsRevision, revAfterFirst, "torrentsChanged == false must not increment torrentsRevision")
        XCTAssertEqual(state.serverTorrentsRevision[srv.id], serverRevAfterFirst)
        XCTAssertEqual(state.filteredTorrentsGeneration, filterGenAfterFirst, "torrentsChanged == false must not re-emit filteredTorrents")
        XCTAssertEqual(state.filterSortCompletedCount, filterCountAfterFirst, "torrentsChanged == false must skip filter_sort")
        XCTAssertEqual(state.torrentsByServer[srv.id]?.count, 2)
        await state.awaitPendingSnapshotSaves()
    }

    // MARK: - 5. DynamicSync Formula Boundaries & Live Polling Loop Backoff

    func testDynamicSyncAdaptiveBackoffFormulaAndLoop() async throws {
        // Pure formula boundary tests
        XCTAssertEqual(AppState.computeNextPollingDelaySeconds(configSeconds: 3.0, lastMaxSyncMs: 0), 3.0, accuracy: 0.001)
        XCTAssertEqual(AppState.computeNextPollingDelaySeconds(configSeconds: 3.0, lastMaxSyncMs: -50), 3.0, accuracy: 0.001)
        XCTAssertEqual(AppState.computeNextPollingDelaySeconds(configSeconds: 0.2, lastMaxSyncMs: 0), 1.0, accuracy: 0.001)
        XCTAssertEqual(AppState.computeNextPollingDelaySeconds(configSeconds: 3.0, lastMaxSyncMs: 80), 3.0, accuracy: 0.001)
        XCTAssertEqual(AppState.computeNextPollingDelaySeconds(configSeconds: 3.0, lastMaxSyncMs: 1_500), 3.0, accuracy: 0.001)
        XCTAssertEqual(AppState.computeNextPollingDelaySeconds(configSeconds: 3.0, lastMaxSyncMs: 4_000), 8.0, accuracy: 0.001)
        XCTAssertEqual(AppState.computeNextPollingDelaySeconds(configSeconds: 3.0, lastMaxSyncMs: 20_000), 30.0, accuracy: 0.001)
        XCTAssertEqual(AppState.computeNextPollingDelaySeconds(configSeconds: 45.0, lastMaxSyncMs: 20_000), 45.0, accuracy: 0.001)

        // Live polling loop integration: 4000ms sync duration backs off 3s configured interval to 8s
        let srv = ServerConfig(name: "SlowNAS", url: "http://10.0.0.1:8080", isDefault: true)
        let env = try makeTestEnv(servers: [srv], pollingIntervalSeconds: 3.0)
        defer { env.cleanup() }

        let client = ControlledSyncClient { _, idx in
            SyncDeltaResult(
                fullUpdate: idx == 1,
                rid: idx,
                version: "v5.2.0",
                torrents: [],
                removedHashes: [],
                categories: [],
                categoriesRemoved: [],
                tags: [],
                tagsRemoved: [],
                transferState: ServerTransferState(),
                torrentsChanged: false,
                perfMetrics: SyncPerfMetrics(httpMs: 3_500, parseMs: 400, mergeMs: 100, fullUpdate: idx == 1, rid: idx)
            )
        }
        let sleepCtrl = PollingSleepController()

        let state = AppState(
            defaults: env.defaults,
            credentialStore: env.creds,
            snapshotCache: env.snapshotCache,
            clientFactory: { _ in client },
            pollingSleep: { try await sleepCtrl.sleep($0) },
            autoLoadCachedSnapshots: false
        )

        state.startPolling()
        await sleepCtrl.waitForSleepCount(1)
        let durations = await sleepCtrl.durations()
        XCTAssertEqual(durations.first, .seconds(8), "Polling loop must apply DynamicSync 8s backoff for 4000ms sync")

        state.stopPolling()
        await state.awaitPendingSnapshotSaves()
    }

    // MARK: - 6. Optimistic UI Updates Across All 6 Actions

    func testOptimisticUpdatesForStartPauseCategoryTagsAndDelete() async throws {
        let srv = ServerConfig(name: "NAS", url: "http://10.0.0.1:8080", isDefault: true)
        let env = try makeTestEnv(servers: [srv])
        defer { env.cleanup() }

        let t1 = makeTorrent(
            serverID: srv.id,
            index: 1,
            state: .downloading,
            category: "OldCat",
            tags: ["tA"],
            progress: 0.4,
            dlSpeed: 500_000,
            upSpeed: 100_000
        )
        let t2 = makeTorrent(
            serverID: srv.id,
            index: 2,
            state: .pausedUP,
            category: "Movies",
            tags: ["tB"],
            progress: 1.0,
            dlSpeed: 0,
            upSpeed: 0
        )

        let client = ControlledSyncClient { _, idx in
            SyncDeltaResult(
                fullUpdate: idx == 1,
                rid: idx,
                version: "v5.2.0",
                torrents: [t1, t2],
                removedHashes: [],
                categories: [],
                categoriesRemoved: [],
                tags: [],
                tagsRemoved: [],
                transferState: ServerTransferState(),
                torrentsChanged: idx == 1
            )
        }

        let state = AppState(
            defaults: env.defaults,
            credentialStore: env.creds,
            snapshotCache: env.snapshotCache,
            clientFactory: { _ in client },
            autoLoadCachedSnapshots: false
        )
        state.reannounceBeforeDeleteDelay = .zero

        await state.refreshServer(srv, reset: false)
        XCTAssertEqual(state.torrentsByServer[srv.id]?.count, 2)

        func makeDelta(_ idx: Int, torrents: [TorrentItem], changed: Bool = true) -> SyncDeltaResult {
            SyncDeltaResult(
                fullUpdate: false,
                rid: idx,
                version: "v5.2.0",
                torrents: torrents,
                removedHashes: [],
                categories: [],
                categoriesRemoved: [],
                tags: [],
                tagsRemoved: [],
                transferState: ServerTransferState(),
                torrentsChanged: changed
            )
        }

        // 1. Optimistic pause (visible BEFORE follow-up refresh finishes)
        var serverT1 = t1
        serverT1.state = .pausedDL
        serverT1.rawState = TorrentUnifiedState.pausedDL.rawValue
        serverT1.dlSpeed = 0
        serverT1.upSpeed = 0
        let pauseGate = AsyncGate()
        let serverAfterPause = [serverT1, t2]
        await client.setProvider { _, idx in
            try await pauseGate.wait()
            return makeDelta(idx, torrents: serverAfterPause)
        }
        let pauseTask = Task { await state.pauseTorrents([t1]) }
        await client.waitForSyncCount(2)
        let pausedT1 = try XCTUnwrap(state.findTorrentById(t1.id))
        XCTAssertEqual(pausedT1.state, .pausedDL)
        XCTAssertEqual(pausedT1.dlSpeed, 0)
        XCTAssertEqual(pausedT1.upSpeed, 0)
        await pauseGate.open()
        await pauseTask.value

        // 2. Optimistic resume (incomplete -> downloading, completed -> stalledUP)
        var resumedT1 = serverT1
        resumedT1.state = .downloading
        resumedT1.rawState = TorrentUnifiedState.downloading.rawValue
        var resumedT2 = t2
        resumedT2.state = .stalledUP
        resumedT2.rawState = TorrentUnifiedState.stalledUP.rawValue
        let startGate = AsyncGate()
        let serverAfterStart = [resumedT1, resumedT2]
        await client.setProvider { _, idx in
            try await startGate.wait()
            return makeDelta(idx, torrents: serverAfterStart)
        }
        let startTask = Task { await state.startTorrents([pausedT1, t2]) }
        await client.waitForSyncCount(3)
        XCTAssertEqual(state.findTorrentById(t1.id)?.state, .downloading)
        XCTAssertEqual(state.findTorrentById(t2.id)?.state, .stalledUP)
        await startGate.open()
        await startTask.value

        // 3. Optimistic category
        var catT1 = resumedT1
        catT1.category = "Anime"
        let catGate = AsyncGate()
        let serverAfterCat = [catT1, resumedT2]
        await client.setProvider { _, idx in
            try await catGate.wait()
            return makeDelta(idx, torrents: serverAfterCat)
        }
        let catTask = Task { await state.setCategory([resumedT1], category: "Anime") }
        await client.waitForSyncCount(4)
        XCTAssertEqual(state.findTorrentById(t1.id)?.category, "Anime")
        await catGate.open()
        await catTask.value

        // 4. Optimistic addTags (deduplicates existing)
        var taggedT1 = catT1
        taggedT1.tags = ["tA", "HDR", "4K"]
        let addTagGate = AsyncGate()
        let serverAfterAddTags = [taggedT1, resumedT2]
        await client.setProvider { _, idx in
            try await addTagGate.wait()
            return makeDelta(idx, torrents: serverAfterAddTags)
        }
        let addTagTask = Task { await state.addTags([catT1], tags: ["HDR", "4K", "tA"]) }
        await client.waitForSyncCount(5)
        XCTAssertEqual(state.findTorrentById(t1.id)?.tags, ["tA", "HDR", "4K"])
        await addTagGate.open()
        await addTagTask.value

        // 5. Optimistic removeTags
        var untaggedT1 = taggedT1
        untaggedT1.tags = ["HDR", "4K"]
        let remTagGate = AsyncGate()
        let serverAfterRemTags = [untaggedT1, resumedT2]
        await client.setProvider { _, idx in
            try await remTagGate.wait()
            return makeDelta(idx, torrents: serverAfterRemTags)
        }
        let remTagTask = Task { await state.removeTags([taggedT1], tags: ["tA"]) }
        await client.waitForSyncCount(6)
        XCTAssertEqual(state.findTorrentById(t1.id)?.tags, ["HDR", "4K"])
        await remTagGate.open()
        await remTagTask.value

        // 6. Optimistic deleteTorrentsSafely
        let delGate = AsyncGate()
        let serverAfterDel = [resumedT2]
        await client.setProvider { _, idx in
            try await delGate.wait()
            return makeDelta(idx, torrents: serverAfterDel)
        }
        let latestT1 = try XCTUnwrap(state.findTorrentById(t1.id))
        let delTask = Task { await state.deleteTorrentsSafely([latestT1], deleteFiles: false, deleteCrossSeed: false) }
        await client.waitForSyncCount(7)
        XCTAssertNil(state.findTorrentById(t1.id))
        XCTAssertEqual(state.torrentsByServer[srv.id]?.count, 1)
        XCTAssertEqual(state.serverCountsByServer[srv.id]?.total, 1)
        await delGate.open()
        await delTask.value
        await state.awaitPendingSnapshotSaves()
    }

    // MARK: - 7. SWR Cold-Start Parallel Load & networkSyncedServerIDs Race Protection

    func testColdStartSWRParallelLoadAndNetworkSyncedRaceProtection() async throws {
        let srv1 = ServerConfig(name: "NAS-1", url: "http://10.0.0.1:8080", isDefault: true)
        let srv2 = ServerConfig(name: "NAS-2", url: "http://10.0.0.2:8080")
        let env = try makeTestEnv(servers: [srv1, srv2])
        defer { env.cleanup() }

        let cached1 = (1...20).map { makeTorrent(serverID: srv1.id, index: $0, name: "Cached1.\($0).mkv") }
        let cached2 = (1...10).map { makeTorrent(serverID: srv2.id, index: $0, name: "Cached2.\($0).mkv") }

        XCTAssertTrue(env.snapshotCache.saveSnapshot(CachedServerSnapshot(
            serverID: srv1.id,
            savedAtEpochMs: 1_760_000_000_000,
            torrents: cached1,
            transferState: ServerTransferState(dlInfoSpeed: 12_345, upInfoSpeed: 6_789),
            categories: [TorrentCategory(name: "Movies", savePath: "/dl/movies")],
            tags: ["pt"]
        )))
        XCTAssertTrue(env.snapshotCache.saveSnapshot(CachedServerSnapshot(
            serverID: srv2.id,
            savedAtEpochMs: 1_760_000_000_000,
            torrents: cached2,
            transferState: ServerTransferState(dlInfoSpeed: 54_321),
            categories: [],
            tags: ["4k"]
        )))

        // Case A: Cold start loads both servers in parallel before network arrives, then live sync atomically replaces cache
        let live1 = [makeTorrent(serverID: srv1.id, index: 999, name: "Live.Fresh.mkv")]
        let client1 = ControlledSyncClient { _, _ in
            SyncDeltaResult(
                fullUpdate: true,
                rid: 1,
                version: "v5.2.0",
                torrents: live1,
                removedHashes: [],
                categories: [],
                categoriesRemoved: [],
                tags: [],
                tagsRemoved: [],
                transferState: ServerTransferState(dlInfoSpeed: 99_999),
                torrentsChanged: true
            )
        }
        let client2 = ControlledSyncClient()
        let srv1ID = srv1.id

        let coldState = AppState(
            defaults: env.defaults,
            credentialStore: env.creds,
            snapshotCache: env.snapshotCache,
            clientFactory: { srv in srv.id == srv1ID ? client1 : client2 },
            autoLoadCachedSnapshots: true
        )
        await coldState.awaitPendingSnapshotLoad()
        await coldState.awaitPendingFilterSort()

        XCTAssertEqual(coldState.torrentsByServer[srv1.id]?.count, 20)
        XCTAssertEqual(coldState.torrentsByServer[srv2.id]?.count, 10)
        XCTAssertEqual(coldState.totalTorrentCount, 30)
        XCTAssertTrue(coldState.isShowingCachedSnapshot(for: srv1.id))
        XCTAssertTrue(coldState.isShowingCachedSnapshot(for: srv2.id))
        XCTAssertEqual(
            coldState.suspectedRedTorrentCount,
            0,
            "Sanitized SWR snapshots without raw tracker URLs must not trigger false suspected red torrents"
        )
        XCTAssertEqual(coldState.filteredTorrents.count, 20) // selectedServerID defaults to srv1

        await coldState.refreshServer(srv1, reset: false)
        await coldState.awaitPendingFilterSort()
        await coldState.awaitPendingSnapshotSaves()
        XCTAssertFalse(coldState.isShowingCachedSnapshot(for: srv1.id))
        XCTAssertEqual(coldState.torrentsByServer[srv1.id]?.map(\.name), ["Live.Fresh.mkv"])
        XCTAssertEqual(coldState.filteredTorrents.map(\.name), ["Live.Fresh.mkv"])

        // Case B: If live network sync finishes BEFORE disk snapshot load, disk snapshot MUST NOT overwrite live data
        // Restore stale cache for srv1 on disk first
        XCTAssertTrue(env.snapshotCache.saveSnapshot(CachedServerSnapshot(
            serverID: srv1.id,
            savedAtEpochMs: 1_760_000_000_000,
            torrents: cached1,
            transferState: ServerTransferState(dlInfoSpeed: 12_345),
            categories: [],
            tags: []
        )))

        let raceState = AppState(
            defaults: env.defaults,
            credentialStore: env.creds,
            snapshotCache: env.snapshotCache,
            clientFactory: { srv in srv.id == srv1ID ? client1 : client2 },
            autoLoadCachedSnapshots: false
        )
        // Live sync completes for srv1 FIRST
        await raceState.refreshServer(srv1, reset: false)
        await raceState.awaitPendingSnapshotSaves()
        XCTAssertEqual(raceState.torrentsByServer[srv1.id]?.map(\.name), ["Live.Fresh.mkv"])

        // Now late disk snapshot load runs: srv1 must stay untouched ("Live.Fresh.mkv"), while unsynced srv2 loads from cache
        await raceState.loadCachedSnapshotsAsync().value
        await raceState.awaitPendingFilterSort()
        XCTAssertEqual(
            raceState.torrentsByServer[srv1.id]?.map(\.name),
            ["Live.Fresh.mkv"],
            "Disk cache must NEVER overwrite already network-synced server data"
        )
        XCTAssertFalse(raceState.isShowingCachedSnapshot(for: srv1.id))
        XCTAssertEqual(raceState.torrentsByServer[srv2.id]?.count, 10)
        XCTAssertTrue(raceState.isShowingCachedSnapshot(for: srv2.id))
        await raceState.awaitPendingSnapshotSaves()
    }

    // MARK: - 8. 60s Snapshot Save Throttle + No-Change Skip + Dirty Flush on stopPolling

    func testSnapshotSave60sThrottleNoChangeSkipAndDirtyFlushOnStopPolling() async throws {
        XCTAssertEqual(AppState.snapshotSaveThrottleMs, 60_000)

        let srv = ServerConfig(name: "NAS", url: "http://10.0.0.1:8080", isDefault: true)
        let env = try makeTestEnv(servers: [srv])
        defer { env.cleanup() }

        let clock = VirtualClock(initialEpochMs: 1_760_000_000_000)
        let t1 = makeTorrent(serverID: srv.id, index: 1, name: "Initial.mkv")
        let t2 = makeTorrent(serverID: srv.id, index: 2, name: "Updated15s.mkv")
        let t3 = makeTorrent(serverID: srv.id, index: 3, name: "Updated80s.mkv")

        let client = ControlledSyncClient { _, idx in
            SyncDeltaResult(
                fullUpdate: true,
                rid: idx,
                version: "v5.2.0",
                torrents: [t1],
                removedHashes: [],
                categories: [],
                categoriesRemoved: [],
                tags: [],
                tagsRemoved: [],
                transferState: ServerTransferState(),
                torrentsChanged: true
            )
        }

        let state = AppState(
            defaults: env.defaults,
            credentialStore: env.creds,
            snapshotCache: env.snapshotCache,
            clientFactory: { _ in client },
            nowEpochMsProvider: { clock.nowEpochMs() },
            autoLoadCachedSnapshots: false
        )

        // 1. First sync saves snapshot immediately
        await state.refreshServer(srv, reset: false)
        await state.awaitPendingSnapshotSaves()
        let firstDisk = try XCTUnwrap(env.snapshotCache.loadSnapshot(serverID: srv.id))
        XCTAssertEqual(firstDisk.torrents.map(\.name), ["Initial.mkv"])
        XCTAssertEqual(firstDisk.savedAtEpochMs, 1_760_000_000_000)

        // 2. +15s incremental change (< 60s throttle) must NOT write disk yet, only mark dirty
        clock.advance(seconds: 15)
        await client.setProvider { _, idx in
            SyncDeltaResult(
                fullUpdate: false,
                rid: idx,
                version: "v5.2.0",
                torrents: [t1, t2],
                removedHashes: [],
                categories: [],
                categoriesRemoved: [],
                tags: [],
                tagsRemoved: [],
                transferState: ServerTransferState(),
                torrentsChanged: true
            )
        }
        await state.refreshServer(srv, reset: false)
        await state.awaitPendingSnapshotSaves()
        let after15sDisk = try XCTUnwrap(env.snapshotCache.loadSnapshot(serverID: srv.id))
        XCTAssertEqual(after15sDisk.torrents.count, 1, "Snapshot write must be throttled inside 60s window")
        XCTAssertEqual(after15sDisk.savedAtEpochMs, 1_760_000_000_000)

        // 3. stopPolling() flushes dirty snapshot immediately
        state.stopPolling()
        await state.awaitPendingSnapshotSaves()
        let afterStopDisk = try XCTUnwrap(env.snapshotCache.loadSnapshot(serverID: srv.id))
        XCTAssertEqual(afterStopDisk.torrents.count, 2, "stopPolling() must flush dirty snapshot immediately")
        XCTAssertEqual(afterStopDisk.savedAtEpochMs, clock.nowEpochMs())
        let tsAfterStop = afterStopDisk.savedAtEpochMs

        // 4. +65s with torrentsChanged == false must NEITHER write disk NOR mark dirty
        clock.advance(seconds: 65)
        await client.setProvider { _, idx in
            SyncDeltaResult(
                fullUpdate: false,
                rid: idx,
                version: "v5.2.0",
                torrents: [t1, t2],
                removedHashes: [],
                categories: [],
                categoriesRemoved: [],
                tags: [],
                tagsRemoved: [],
                transferState: ServerTransferState(),
                torrentsChanged: false
            )
        }
        await state.refreshServer(srv, reset: false)
        await state.awaitPendingSnapshotSaves()
        let afterNoChangeDisk = try XCTUnwrap(env.snapshotCache.loadSnapshot(serverID: srv.id))
        XCTAssertEqual(afterNoChangeDisk.savedAtEpochMs, tsAfterStop, "torrentsChanged == false must not write snapshot")

        // Calling stopPolling() again also must not write because torrentsChanged == false did not mark dirty
        state.stopPolling()
        await state.awaitPendingSnapshotSaves()
        let afterSecondStopDisk = try XCTUnwrap(env.snapshotCache.loadSnapshot(serverID: srv.id))
        XCTAssertEqual(afterSecondStopDisk.savedAtEpochMs, tsAfterStop, "torrentsChanged == false must not mark server dirty")

        // 5. +65s (past 60s window) with torrentsChanged == true DOES write disk immediately
        await client.setProvider { _, idx in
            SyncDeltaResult(
                fullUpdate: false,
                rid: idx,
                version: "v5.2.0",
                torrents: [t1, t2, t3],
                removedHashes: [],
                categories: [],
                categoriesRemoved: [],
                tags: [],
                tagsRemoved: [],
                transferState: ServerTransferState(),
                torrentsChanged: true
            )
        }
        await state.refreshServer(srv, reset: false)
        await state.awaitPendingSnapshotSaves()
        let afterChangedDisk = try XCTUnwrap(env.snapshotCache.loadSnapshot(serverID: srv.id))
        XCTAssertEqual(afterChangedDisk.torrents.count, 3)
        XCTAssertEqual(afterChangedDisk.savedAtEpochMs, clock.nowEpochMs())
    }

    // MARK: - 9. Background Filter/Sort + 100ms Search Debounce + Widget 15s Throttle

    func testBackgroundFilterSortSearchDebounceAndWidget15sThrottle() async throws {
        let srv = ServerConfig(name: "BigNAS", url: "http://10.0.0.1:8080", isDefault: true)
        let env = try makeTestEnv(servers: [srv])
        defer { env.cleanup() }

        let clock = VirtualClock(initialEpochMs: 1_760_000_000_000)
        let widgetRecords = OSAllocatedUnfairLock(initialState: [(count: Int, wasMainThread: Bool)]())

        let state = AppState(
            defaults: env.defaults,
            credentialStore: env.creds,
            snapshotCache: env.snapshotCache,
            clientFactory: { _ in ControlledSyncClient() },
            nowEpochMsProvider: { clock.nowEpochMs() },
            searchDebounceDuration: .milliseconds(100),
            onWidgetSnapshotBuilt: { snap, _ in
                let onMain = Thread.isMainThread
                widgetRecords.withLock { $0.append((count: snap.servers.count, wasMainThread: onMain)) }
            },
            autoLoadCachedSnapshots: false
        )

        // 1. Widget snapshot builds off main thread and enforces 15s throttle gate
        state.syncWidgetSnapshot(forceReload: false)
        await state.awaitPendingWidgetSnapshot()
        let rec1 = widgetRecords.withLock { $0 }
        XCTAssertEqual(rec1.count, 1)
        XCTAssertEqual(rec1.first?.wasMainThread, false, "Widget snapshot must build off @MainActor")

        // +5s (< 15s): MUST be throttled without launching build
        clock.advance(seconds: 5)
        state.syncWidgetSnapshot(forceReload: false)
        await state.awaitPendingWidgetSnapshot()
        XCTAssertEqual(widgetRecords.withLock { $0.count }, 1, "Widget snapshot within 15s must be throttled")

        // +11s (total +16s >= 15s): fires again
        clock.advance(seconds: 11)
        state.syncWidgetSnapshot(forceReload: false)
        await state.awaitPendingWidgetSnapshot()
        XCTAssertEqual(widgetRecords.withLock { $0.count }, 2)

        // +1s with forceReload: true bypasses 15s throttle
        clock.advance(seconds: 1)
        state.syncWidgetSnapshot(forceReload: true)
        await state.awaitPendingWidgetSnapshot()
        XCTAssertEqual(widgetRecords.withLock { $0.count }, 3)

        // 2. Background filter/sort + O(1) counts & lookup on 1,000 torrents
        let bigList: [TorrentItem] = (1...1_000).map { i in
            let st: TorrentUnifiedState = switch i % 4 {
            case 0: .downloading
            case 1: .uploading
            case 2: .pausedUP
            default: .error
            }
            return makeTorrent(serverID: srv.id, index: i, state: st)
        }
        state.torrentsByServer = [srv.id: bigList]
        await state.awaitPendingFilterSort()

        XCTAssertEqual(state.filteredTorrents.count, 1_000)
        XCTAssertEqual(state.totalTorrentCount, 1_000)
        XCTAssertEqual(state.scopedTorrentCount, 1_000)
        XCTAssertEqual(state.statusTabCounts[.errored], 250)
        XCTAssertEqual(state.statusTabCounts[.downloading], 250)
        XCTAssertEqual(state.findTorrentById(bigList[500].id), bigList[500])

        // 3. Rapid search keystrokes coalesce via 100ms debounce
        let completedBeforeSearch = state.filterSortCompletedCount
        state.searchText = "S01E7"
        state.searchText = "S01E75"
        state.searchText = "S01E750"
        // Still inside 100ms debounce window -> has not executed intermediate queries
        XCTAssertTrue(state.isFilterSortPending)
        await state.awaitPendingFilterSort()

        XCTAssertEqual(state.filteredTorrents.count, 1)
        XCTAssertEqual(state.filteredTorrents.first?.name, "Release.S01E750.2160p.mkv")
        XCTAssertEqual(
            state.filterSortCompletedCount,
            completedBeforeSearch + 1,
            "Rapid search keystrokes should coalesce into a single background filter_sort execution"
        )

        // Clearing search text runs immediately without debounce delay and restores full list
        state.searchText = ""
        await state.awaitPendingFilterSort()
        XCTAssertEqual(state.filteredTorrents.count, 1_000)
    }

    // MARK: - 10. Regression Tests for Optimistic Reconciliation, Cache Invalidation, SWR Filter, Widget ForceReload & Races

    func testOptimisticPatchReconcilesWhenServerReturnsTorrentsChangedFalse() async throws {
        let srv = ServerConfig(name: "NAS", url: "http://10.0.0.1:8080", isDefault: true)
        let env = try makeTestEnv(servers: [srv])
        defer { env.cleanup() }

        let t1 = makeTorrent(serverID: srv.id, index: 1, state: .downloading, dlSpeed: 400_000)
        let gate = AsyncGate()

        let client = ControlledSyncClient { _, idx in
            if idx == 2 {
                try await gate.wait()
            }
            // Server ignores/rejects pause and continues returning `.downloading` with torrentsChanged == false
            return SyncDeltaResult(
                fullUpdate: idx == 1,
                rid: idx,
                version: "v5.2.0",
                torrents: [t1],
                removedHashes: [],
                categories: [],
                categoriesRemoved: [],
                tags: [],
                tagsRemoved: [],
                transferState: ServerTransferState(),
                torrentsChanged: idx == 1
            )
        }

        let state = AppState(
            defaults: env.defaults,
            credentialStore: env.creds,
            snapshotCache: env.snapshotCache,
            clientFactory: { _ in client },
            autoLoadCachedSnapshots: false
        )

        await state.refreshServer(srv, reset: false)
        await state.awaitPendingFilterSort()
        XCTAssertEqual(state.findTorrentById(t1.id)?.state, .downloading)

        // Start pause: optimistic patch applies immediately while follow-up sync is blocked
        let pauseTask = Task { await state.pauseTorrents([t1]) }
        await client.waitForSyncCount(2)
        XCTAssertEqual(state.findTorrentById(t1.id)?.state, .pausedDL)

        // Release follow-up sync returning torrentsChanged == false with authoritative `.downloading`
        await gate.open()
        await pauseTask.value
        await state.awaitPendingFilterSort()

        XCTAssertEqual(
            state.findTorrentById(t1.id)?.state,
            .downloading,
            "Authoritative sync must reconcile divergent optimistic patch even when torrentsChanged == false"
        )

        // Subsequent normal unchanged poll (no optimistic dirty flag) must still skip revision & filter_sort
        let revAfterReconcile = state.torrentsRevision
        let filterCountAfterReconcile = state.filterSortCompletedCount
        await state.refreshServer(srv, reset: false)
        await state.awaitPendingFilterSort()
        XCTAssertEqual(state.torrentsRevision, revAfterReconcile)
        XCTAssertEqual(state.filterSortCompletedCount, filterCountAfterReconcile)
        await state.awaitPendingSnapshotSaves()
    }

    func testSaveServerInvalidatesSnapshotCacheAndRejectsServerTypeMismatch() async throws {
        let srv = ServerConfig(name: "OldQB", url: "http://10.0.0.1:8080", type: .qbittorrent, isDefault: true)
        let env = try makeTestEnv(servers: [srv])
        defer { env.cleanup() }

        let clock = VirtualClock(initialEpochMs: 1_760_000_000_000)
        let oldItem = makeTorrent(serverID: srv.id, index: 1, name: "OldQBItem.mkv")
        let gate = AsyncGate()

        let qbClient = ControlledSyncClient { _, idx in
            SyncDeltaResult(
                fullUpdate: true,
                rid: idx,
                version: "v5.2.0",
                torrents: [oldItem],
                removedHashes: [],
                categories: [],
                categoriesRemoved: [],
                tags: [],
                tagsRemoved: [],
                transferState: ServerTransferState(),
                torrentsChanged: true
            )
        }
        let trItem = TorrentItem(
            id: "\(srv.id.uuidString)::tr_h1",
            serverID: srv.id,
            serverType: .transmission,
            trNumericID: 7,
            hash: "tr_h1",
            name: "NewTRItem.mkv",
            size: 1_000,
            totalSize: 1_000,
            progress: 1.0,
            state: .uploading,
            rawState: "tr_6",
            dlSpeed: 0,
            upSpeed: 500,
            eta: 0,
            ratio: 1.0,
            category: "",
            tags: [],
            savePath: "/dl",
            contentPath: "/dl/NewTRItem.mkv",
            tracker: "https://tr.example.org/announce",
            trackersCount: 1,
            numSeeds: 1,
            numComplete: 1,
            numLeechs: 0,
            numIncomplete: 0,
            downloaded: 1_000,
            uploaded: 1_000,
            amountLeft: 0,
            addedOn: 1_700_000_000,
            completionOn: 1_700_000_100,
            lastActivity: 1_700_000_200,
            timeActive: 100,
            seedingTime: 100,
            availability: 1.0,
            priority: 0,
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
            trackerDomain: "tr.example.org"
        )
        let trClient = ControlledSyncClient { _, idx in
            try await gate.wait()
            return SyncDeltaResult(
                fullUpdate: true,
                rid: idx,
                version: "4.0.6",
                torrents: [trItem],
                removedHashes: [],
                categories: [],
                categoriesRemoved: [],
                tags: [],
                tagsRemoved: [],
                transferState: ServerTransferState(),
                torrentsChanged: true
            )
        }

        let state = AppState(
            defaults: env.defaults,
            credentialStore: env.creds,
            snapshotCache: env.snapshotCache,
            clientFactory: { cfg in cfg.type == .transmission ? trClient : qbClient },
            nowEpochMsProvider: { clock.nowEpochMs() },
            autoLoadCachedSnapshots: false
        )

        // 1. Initial qB sync persists snapshot
        await state.refreshServer(srv, reset: false)
        await state.awaitPendingSnapshotSaves()
        XCTAssertNotNil(env.snapshotCache.loadSnapshot(serverID: srv.id))
        XCTAssertEqual(state.torrentsByServer[srv.id]?.map(\.name), ["OldQBItem.mkv"])

        // 2. Edit server URL & type within 60s throttle window
        clock.advance(seconds: 5)
        var edited = srv
        edited.name = "NewTR"
        edited.url = "http://10.0.0.99:9091"
        edited.type = .transmission
        state.saveServer(edited)

        // Stale torrents & disk snapshot must be cleared immediately before new sync lands
        XCTAssertNil(state.torrentsByServer[srv.id])
        XCTAssertEqual(state.serverCountsByServer[srv.id]?.total ?? 0, 0)
        await state.awaitPendingSnapshotSaves()
        XCTAssertNil(env.snapshotCache.loadSnapshot(serverID: srv.id))

        // 3. Complete TR sync -> new snapshot MUST NOT be throttled by pre-edit timestamp
        await trClient.waitForSyncCount(1)
        await gate.open()
        try await Task.sleep(for: .milliseconds(30))
        await state.awaitPendingSnapshotSaves()
        let savedAfterEdit = try XCTUnwrap(env.snapshotCache.loadSnapshot(serverID: srv.id))
        XCTAssertEqual(savedAfterEdit.serverType, .transmission)
        XCTAssertEqual(savedAfterEdit.torrents.map(\.name), ["NewTRItem.mkv"])

        // 4. Cold-start loadCachedSnapshotsAsync MUST reject and delete a serverType-mismatched snapshot
        XCTAssertTrue(env.snapshotCache.saveSnapshot(CachedServerSnapshot(
            serverID: edited.id,
            serverType: .qbittorrent,
            savedAtEpochMs: clock.nowEpochMs(),
            torrents: [oldItem],
            transferState: ServerTransferState(),
            categories: [],
            tags: []
        )))

        let mismatchState = AppState(
            defaults: env.defaults,
            credentialStore: env.creds,
            snapshotCache: env.snapshotCache,
            clientFactory: { _ in trClient },
            autoLoadCachedSnapshots: true
        )
        await mismatchState.awaitPendingSnapshotLoad()
        await mismatchState.awaitPendingSnapshotSaves()
        XCTAssertNil(mismatchState.torrentsByServer[edited.id], "Mismatched serverType snapshot must never be installed")
        XCTAssertFalse(mismatchState.isShowingCachedSnapshot(for: edited.id))
        XCTAssertNil(env.snapshotCache.loadSnapshot(serverID: edited.id), "Mismatched snapshot must be deleted from disk")
    }

    func testSanitizedSWRSnapshotDoesNotFalsePositiveInOnlyTrackerIssuesAndFilterFacets() async throws {
        let srv = ServerConfig(name: "PTBox", url: "http://10.0.0.1:8080", type: .qbittorrent, isDefault: true)
        let env = try makeTestEnv(servers: [srv])
        defer { env.cleanup() }

        var torrents: [TorrentItem] = (1...10).map {
            makeTorrent(serverID: srv.id, index: $0, state: .uploading, tracker: "https://pt.example.org/announce?passkey=SECRET_\($0)")
        }
        // Genuine red torrent: active seeding, trackersCount > 0, empty tracker & "无 Tracker" domain
        var realRed = makeTorrent(serverID: srv.id, index: 11, state: .stalledUP, tracker: "")
        realRed.trackersCount = 1
        torrents.append(realRed)

        // Genuine qB 5.2+ inline tracker error on active torrent (keeps healthy domain)
        var inlineErr = makeTorrent(serverID: srv.id, index: 12, state: .uploading, tracker: "https://pt.example.org/announce?passkey=SECRET_12")
        inlineErr.hasTrackerError = true
        torrents.append(inlineErr)

        // Paused torrent with inline tracker warning must NOT count as suspected anomaly
        var pausedWarn = makeTorrent(serverID: srv.id, index: 13, state: .pausedUP, tracker: "https://pt.example.org/announce?passkey=SECRET_13")
        pausedWarn.hasTrackerWarning = true
        torrents.append(pausedWarn)

        XCTAssertTrue(env.snapshotCache.saveSnapshot(CachedServerSnapshot(
            serverID: srv.id,
            serverType: .qbittorrent,
            savedAtEpochMs: 1_760_000_000_000,
            torrents: torrents,
            transferState: ServerTransferState(),
            categories: [],
            tags: []
        )))

        let coldState = AppState(
            defaults: env.defaults,
            credentialStore: env.creds,
            snapshotCache: env.snapshotCache,
            clientFactory: { _ in ControlledSyncClient() },
            autoLoadCachedSnapshots: true
        )
        await coldState.awaitPendingSnapshotLoad()
        await coldState.awaitPendingFilterSort()

        let cachedList = try XCTUnwrap(coldState.torrentsByServer[srv.id])
        XCTAssertEqual(cachedList.count, 13)
        XCTAssertTrue(cachedList.allSatisfy { $0.tracker.isEmpty }, "SWR snapshot must strip raw tracker URLs")
        XCTAssertEqual(coldState.suspectedRedTorrentCount, 2)

        let issueFilter = TorrentFilterState(onlyTrackerIssues: true)
        let filteredIssues = TorrentEngine.filter(
            cachedList,
            searchText: "",
            statusTab: .all,
            filterState: issueFilter
        )
        XCTAssertEqual(Set(filteredIssues.map(\.hash)), Set([realRed.hash, inlineErr.hash]))

        let facets = TorrentEngine.computeFilterFacets(
            allTorrents: cachedList,
            filterState: TorrentFilterState(),
            crossCalculation: true
        )
        XCTAssertEqual(facets.issueMatchCount, 2)
    }

    func testSyncWidgetSnapshotPreservesStickyForceReloadAcrossNonForceCalls() async throws {
        let srv = ServerConfig(name: "NAS", url: "http://10.0.0.1:8080", isDefault: true)
        let env = try makeTestEnv(servers: [srv])
        defer { env.cleanup() }

        let clock = VirtualClock(initialEpochMs: 1_760_000_000_000)
        let recordedCalls = OSAllocatedUnfairLock(initialState: [(call: Int, forceReload: Bool)]())
        let firstEnteredGate = AsyncGate()
        let firstRelease = DispatchSemaphore(value: 0)
        let callCounter = OSAllocatedUnfairLock(initialState: 0)

        let state = AppState(
            defaults: env.defaults,
            credentialStore: env.creds,
            snapshotCache: env.snapshotCache,
            clientFactory: { _ in ControlledSyncClient() },
            nowEpochMsProvider: { clock.nowEpochMs() },
            onWidgetSnapshotBuilt: { _, forceReload in
                let n = callCounter.withLock { v -> Int in v += 1; return v }
                if n == 1 {
                    Task { await firstEnteredGate.open() }
                    _ = firstRelease.wait(timeout: .now() + 2)
                }
                recordedCalls.withLock { $0.append((call: n, forceReload: forceReload)) }
            },
            autoLoadCachedSnapshots: false
        )

        // 1. Call 1 starts with forceReload: true and blocks before completing
        state.syncWidgetSnapshot(forceReload: true)
        try await firstEnteredGate.wait()

        // 2. Advance past 15s throttle and issue forceReload: false while Call 1 has not cleared pendingWidgetForceReload
        clock.advance(seconds: 20)
        state.syncWidgetSnapshot(forceReload: false)
        firstRelease.signal()
        await state.awaitPendingWidgetSnapshot()

        // Call 2 MUST inherit effectiveForceReload == true so Keychain fallback is never dropped
        let callsAfterSecond = recordedCalls.withLock { $0 }
        XCTAssertEqual(callsAfterSecond.first(where: { $0.call == 2 })?.forceReload, true)

        // 3. Once forceReload completes, a subsequent +20s forceReload: false call MUST deliver false
        clock.advance(seconds: 20)
        state.syncWidgetSnapshot(forceReload: false)
        await state.awaitPendingWidgetSnapshot()
        let callsAfterThird = recordedCalls.withLock { $0 }
        XCTAssertEqual(callsAfterThird.first(where: { $0.call == 3 })?.forceReload, false)
    }

    func testConcurrentRefreshServerDiscardsStaleWriteback() async throws {
        let srv = ServerConfig(name: "NAS", url: "http://10.0.0.1:8080", isDefault: true)
        let env = try makeTestEnv(servers: [srv])
        defer { env.cleanup() }

        let staleItem = makeTorrent(serverID: srv.id, index: 1, name: "Stale.mkv")
        let freshItem = makeTorrent(serverID: srv.id, index: 2, name: "Fresh.mkv")
        let slowFirstGate = AsyncGate()

        let client = ControlledSyncClient { _, idx in
            if idx == 1 {
                try await slowFirstGate.wait()
                return SyncDeltaResult(
                    fullUpdate: true,
                    rid: 1,
                    version: "v5.2.0",
                    torrents: [staleItem],
                    removedHashes: [],
                    categories: [],
                    categoriesRemoved: [],
                    tags: [],
                    tagsRemoved: [],
                    transferState: ServerTransferState(dlInfoSpeed: 111),
                    torrentsChanged: true
                )
            }
            return SyncDeltaResult(
                fullUpdate: true,
                rid: 2,
                version: "v5.2.0",
                torrents: [freshItem],
                removedHashes: [],
                categories: [],
                categoriesRemoved: [],
                tags: [],
                tagsRemoved: [],
                transferState: ServerTransferState(dlInfoSpeed: 999),
                torrentsChanged: true
            )
        }

        let state = AppState(
            defaults: env.defaults,
            credentialStore: env.creds,
            snapshotCache: env.snapshotCache,
            clientFactory: { _ in client },
            autoLoadCachedSnapshots: false
        )

        let slowTask = Task { await state.refreshServer(srv, reset: false) }
        await client.waitForSyncCount(1)

        // Newer refresh finishes first with "Fresh.mkv"
        await state.refreshServer(srv, reset: true)
        await state.awaitPendingFilterSort()
        XCTAssertEqual(state.torrentsByServer[srv.id]?.map(\.name), ["Fresh.mkv"])
        XCTAssertEqual(state.transferStateByServer[srv.id]?.dlInfoSpeed, 999)

        // Release older slower refresh -> MUST NOT overwrite newer state
        await slowFirstGate.open()
        await slowTask.value
        await state.awaitPendingFilterSort()
        XCTAssertEqual(state.torrentsByServer[srv.id]?.map(\.name), ["Fresh.mkv"])
        XCTAssertEqual(state.transferStateByServer[srv.id]?.dlInfoSpeed, 999)
        await state.awaitPendingSnapshotSaves()
    }

    func testSnapshotPrunePreservesActiveTmpFilesAndStaleTokenCannotResurrectDeletedSnapshot() throws {
        let srvValid = UUID()
        let srvStale = UUID()
        let srvDeleted = UUID()
        let env = try makeTestEnv(servers: [])
        defer { env.cleanup() }

        let snapValid = CachedServerSnapshot(
            serverID: srvValid,
            serverType: .qbittorrent,
            savedAtEpochMs: 1_760_000_000_000,
            torrents: [makeTorrent(serverID: srvValid, index: 1)],
            transferState: ServerTransferState(),
            categories: [],
            tags: []
        )
        let snapStale = CachedServerSnapshot(
            serverID: srvStale,
            serverType: .qbittorrent,
            savedAtEpochMs: 1_760_000_000_000,
            torrents: [],
            transferState: ServerTransferState(),
            categories: [],
            tags: []
        )
        XCTAssertTrue(env.snapshotCache.saveSnapshot(snapValid))
        XCTAssertTrue(env.snapshotCache.saveSnapshot(snapStale))

        // Active `.tmp` file from a concurrent write must NEVER be removed by pruneSnapshots
        let activeTmp = env.tempDir.appendingPathComponent("\(srvValid.uuidString).active.tmp")
        try Data("in-flight-write".utf8).write(to: activeTmp)

        env.snapshotCache.pruneSnapshots(validServerIDs: [srvValid])
        XCTAssertTrue(FileManager.default.fileExists(atPath: env.snapshotCache.snapshotFileURL(for: srvValid).path))
        XCTAssertFalse(FileManager.default.fileExists(atPath: env.snapshotCache.snapshotFileURL(for: srvStale).path))
        XCTAssertTrue(FileManager.default.fileExists(atPath: activeTmp.path), "pruneSnapshots must preserve active .tmp files")

        // Stale write token captured before deleteSnapshot must NEVER resurrect the deleted server's `.bin`
        let staleToken = env.snapshotCache.captureWriteToken(for: srvDeleted)
        env.snapshotCache.deleteSnapshot(serverID: srvDeleted)
        let resurrected = env.snapshotCache.saveSnapshot(
            CachedServerSnapshot(
                serverID: srvDeleted,
                serverType: .qbittorrent,
                savedAtEpochMs: 1_760_000_000_000,
                torrents: [makeTorrent(serverID: srvDeleted, index: 2)],
                transferState: ServerTransferState(),
                categories: [],
                tags: []
            ),
            token: staleToken
        )
        XCTAssertFalse(resurrected, "Stale write token must abort instead of resurrecting deleted snapshot")
        XCTAssertFalse(FileManager.default.fileExists(atPath: env.snapshotCache.snapshotFileURL(for: srvDeleted).path))
    }
}

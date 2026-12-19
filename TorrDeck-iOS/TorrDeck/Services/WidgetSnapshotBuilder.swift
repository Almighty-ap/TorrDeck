import Foundation
import WidgetKit

enum WidgetSnapshotBuilder {
    static func buildSnapshot(
        servers: [ServerConfig],
        torrentsByServer: [UUID: [TorrentItem]],
        transferStateByServer: [UUID: ServerTransferState],
        connectionStates: [UUID: ServerConnectionState],
        accentHex: String,
        now: Date = Date()
    ) -> WidgetDashboardSnapshot {
        guard !servers.isEmpty else {
            var empty = WidgetDashboardSnapshot.empty
            empty.updatedAt = now
            empty.accentHex = accentHex
            return empty
        }

        var serverSnapshots: [WidgetServerSnapshot] = []
        serverSnapshots.reserveCapacity(servers.count)

        var totalDL: Int64 = 0
        var totalUL: Int64 = 0
        var totalSessionDL: Int64 = 0
        var totalSessionUL: Int64 = 0
        var totalFreeDisk: Int64 = 0
        var totalTorrents = 0
        var totalActive = 0
        var totalDownloading = 0
        var totalSeeding = 0
        var totalPaused = 0
        var totalErrored = 0
        var onlineServers = 0
        var activeCandidates: [TorrentItem] = []

        for (idx, srv) in servers.enumerated() {
            let conn = connectionStates[srv.id] ?? .idle
            let transfer = transferStateByServer[srv.id] ?? ServerTransferState()
            let torrents = torrentsByServer[srv.id] ?? []

            let isConnected = conn.isConnected
            let isConnecting: Bool = if case .connecting = conn { true } else { false }
            let version: String = if case .connected(let ver) = conn { ver } else { "" }

            var srvActive = 0
            var srvDownloading = 0
            var srvSeeding = 0
            var srvPaused = 0
            var srvErrored = 0

            for t in torrents {
                if t.state.isActiveTransfer {
                    srvActive += 1
                    if t.dlSpeed > 0 || t.upSpeed > 0 {
                        activeCandidates.append(t)
                    }
                }
                if t.state.isDownloadingGroup { srvDownloading += 1 }
                if t.state.isSeedingGroup { srvSeeding += 1 }
                if t.state.isPausedGroup { srvPaused += 1 }
                if t.state.isErroredGroup { srvErrored += 1 }
            }

            if isConnected {
                onlineServers += 1
                totalDL += max(0, transfer.dlInfoSpeed)
                totalUL += max(0, transfer.upInfoSpeed)
                totalSessionDL += max(0, transfer.dlInfoData)
                totalSessionUL += max(0, transfer.upInfoData)
                totalFreeDisk += max(0, transfer.freeSpaceOnDisk)
            }

            totalTorrents += torrents.count
            totalActive += srvActive
            totalDownloading += srvDownloading
            totalSeeding += srvSeeding
            totalPaused += srvPaused
            totalErrored += srvErrored

            let clientKind: WidgetClientKind = switch srv.type {
            case .qbittorrent: .qbittorrent
            case .transmission: .transmission
            }

            serverSnapshots.append(
                WidgetServerSnapshot(
                    id: srv.id,
                    name: srv.name,
                    clientKind: clientKind,
                    isDefault: srv.isDefault,
                    sortOrder: idx,
                    isConnected: isConnected,
                    isConnecting: isConnecting,
                    statusText: conn.label,
                    version: version,
                    dlSpeed: isConnected ? max(0, transfer.dlInfoSpeed) : 0,
                    upSpeed: isConnected ? max(0, transfer.upInfoSpeed) : 0,
                    dlSessionBytes: max(0, transfer.dlInfoData),
                    upSessionBytes: max(0, transfer.upInfoData),
                    freeSpaceOnDisk: max(0, transfer.freeSpaceOnDisk),
                    useAltSpeedLimits: transfer.useAltSpeedLimits,
                    totalTorrentCount: torrents.count,
                    activeTorrentCount: srvActive,
                    downloadingCount: srvDownloading,
                    seedingCount: srvSeeding,
                    pausedCount: srvPaused,
                    erroredCount: srvErrored
                )
            )
        }

        activeCandidates.sort { lhs, rhs in
            let lhsSpeed = lhs.dlSpeed + lhs.upSpeed
            let rhsSpeed = rhs.dlSpeed + rhs.upSpeed
            if lhsSpeed != rhsSpeed { return lhsSpeed > rhsSpeed }
            return lhs.id < rhs.id
        }
        let topActive = activeCandidates.prefix(3).map { item in
            WidgetActiveTorrentSnapshot(
                id: item.id,
                name: item.name,
                progress: item.progress,
                dlSpeed: max(0, item.dlSpeed),
                upSpeed: max(0, item.upSpeed),
                isDownloading: item.state.isDownloadingGroup
            )
        }

        return WidgetDashboardSnapshot(
            updatedAt: now,
            accentHex: accentHex,
            totalDownloadSpeed: totalDL,
            totalUploadSpeed: totalUL,
            totalSessionDownloaded: totalSessionDL,
            totalSessionUploaded: totalSessionUL,
            totalFreeSpaceOnDisk: totalFreeDisk,
            totalTorrentCount: totalTorrents,
            activeTorrentCount: totalActive,
            downloadingCount: totalDownloading,
            seedingCount: totalSeeding,
            pausedCount: totalPaused,
            erroredCount: totalErrored,
            onlineServerCount: onlineServers,
            totalServerCount: servers.count,
            servers: serverSnapshots,
            topActiveTorrents: topActive
        )
    }
}

private actor WidgetLiveSyncCoordinator {
    static let shared = WidgetLiveSyncCoordinator()
    private var inFlightTask: Task<WidgetDashboardSnapshot, Never>?

    func coalesce(
        operation: @escaping @Sendable () async -> WidgetDashboardSnapshot
    ) async -> WidgetDashboardSnapshot {
        if let existing = inFlightTask {
            return await existing.value
        }
        let task = Task {
            await operation()
        }
        inFlightTask = task
        let result = await task.value
        inFlightTask = nil
        return result
    }
}

enum WidgetMainAppSyncBridge {
    private struct SingleServerFetchOutcome: Sendable {
        let serverID: UUID
        let torrents: [TorrentItem]
        let transferState: ServerTransferState
        let connectionState: ServerConnectionState
    }

    /// Reuses a recently-updated snapshot when multiple widgets reload together
    /// (e.g. immediately after RefreshTorrDeckWidgetIntent or main-app sync),
    /// otherwise performs a live low-memory network sync.
    @discardableResult
    static func refreshSnapshotIfStale(
        maxAge: TimeInterval = 25,
        credentialStore: any ServerCredentialStoring = KeychainCredentialStore.shared
    ) async -> WidgetDashboardSnapshot {
        if let cached = WidgetDataStore.loadSnapshot(),
           cached.hasServers,
           Date().timeIntervalSince(cached.updatedAt) < maxAge {
            return cached
        }
        return await refreshSnapshotHeadless(credentialStore: credentialStore)
    }

    @discardableResult
    static func refreshSnapshotHeadless(
        credentialStore: any ServerCredentialStoring = KeychainCredentialStore.shared
    ) async -> WidgetDashboardSnapshot {
        await WidgetLiveSyncCoordinator.shared.coalesce {
            await performLiveRefresh(credentialStore: credentialStore)
        }
    }

    private static func performLiveRefresh(
        credentialStore: any ServerCredentialStoring
    ) async -> WidgetDashboardSnapshot {
        let previousSnapshot = WidgetDataStore.loadSnapshot()
        let loaded = loadServersAndAccent(
            credentialStore: credentialStore,
            fallbackAccent: previousSnapshot?.accentHex
        )
        let servers = loaded.servers
        let missingCredentialIDs = loaded.missingCredentialIDs
        let accentHex = loaded.accentHex

        guard !servers.isEmpty else {
            if let previousSnapshot, previousSnapshot.hasServers {
                return previousSnapshot
            }
            let empty = WidgetSnapshotBuilder.buildSnapshot(
                servers: [],
                torrentsByServer: [:],
                transferStateByServer: [:],
                connectionStates: [:],
                accentHex: accentHex
            )
            #if TORRDECK_MAIN_APP
            WidgetDataStore.saveSnapshot(empty, mirrorToKeychainFallback: true)
            #endif
            return empty
        }

        var torrentsByServer: [UUID: [TorrentItem]] = [:]
        var transferByServer: [UUID: ServerTransferState] = [:]
        var connByServer: [UUID: ServerConnectionState] = [:]

        await withTaskGroup(of: SingleServerFetchOutcome.self) { group in
            for srv in servers {
                if missingCredentialIDs.contains(srv.id) {
                    // Fail closed: never send blank passwords when Keychain is locked or inaccessible
                    torrentsByServer[srv.id] = []
                    transferByServer[srv.id] = ServerTransferState()
                    connByServer[srv.id] = .error("钥匙串未就绪，请打开主应用")
                    continue
                }
                group.addTask {
                    let client: any TorrentClientProtocol = switch srv.type {
                    case .qbittorrent: QBittorrentClient(server: srv)
                    case .transmission: TransmissionClient(server: srv)
                    }
                    do {
                        let res = try await client.syncForWidget()
                        return SingleServerFetchOutcome(
                            serverID: srv.id,
                            torrents: res.torrents,
                            transferState: res.transferState,
                            connectionState: .connected(version: res.version)
                        )
                    } catch {
                        return SingleServerFetchOutcome(
                            serverID: srv.id,
                            torrents: [],
                            transferState: ServerTransferState(),
                            connectionState: .error(error.localizedDescription)
                        )
                    }
                }
            }

            for await outcome in group {
                torrentsByServer[outcome.serverID] = outcome.torrents
                transferByServer[outcome.serverID] = outcome.transferState
                connByServer[outcome.serverID] = outcome.connectionState
            }
        }

        let snapshot = WidgetSnapshotBuilder.buildSnapshot(
            servers: servers,
            torrentsByServer: torrentsByServer,
            transferStateByServer: transferByServer,
            connectionStates: connByServer,
            accentHex: accentHex
        )
        WidgetDataStore.saveSnapshot(snapshot)
        return snapshot
    }

    private static func loadServersAndAccent(
        credentialStore: any ServerCredentialStoring,
        fallbackAccent: String?
    ) -> (servers: [ServerConfig], missingCredentialIDs: Set<UUID>, accentHex: String) {
        #if TORRDECK_MAIN_APP
        let servers = PersistenceService.loadServers(credentialStore: credentialStore)
        let settings = PersistenceService.loadGlobalSettings()
        return (servers, [], settings.themeAccentHex)
        #else
        let accent = WidgetDataStore.loadSharedAccentHex() ?? fallbackAccent ?? "#0A84FF"
        guard let rawData = WidgetDataStore.loadSharedServersMetadata(),
              var servers = try? JSONDecoder().decode([ServerConfig].self, from: rawData) else {
            return ([], [], accent)
        }
        let protectedIDs = WidgetDataStore.loadSharedPasswordProtectedServerIDs()
        var missingIDs: Set<UUID> = []
        for idx in servers.indices {
            let serverID = servers[idx].id
            if let pwd = credentialStore.loadPassword(for: serverID), !pwd.isEmpty {
                servers[idx].password = pwd
            } else if protectedIDs.contains(serverID) {
                missingIDs.insert(serverID)
            }
            let headerSecrets = credentialStore.loadHeaderSecrets(for: serverID)
            for hIdx in servers[idx].customHeaders.indices {
                let header = servers[idx].customHeaders[hIdx]
                guard header.isSensitive else { continue }
                if let val = headerSecrets[header.id], !val.isEmpty {
                    servers[idx].customHeaders[hIdx].value = val
                }
            }
        }
        return (servers, missingIDs, accent)
        #endif
    }
}

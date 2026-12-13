package io.github.almightymutsum1.torrdeck.core.engine

import io.github.almightymutsum1.torrdeck.core.model.ServerConfig
import io.github.almightymutsum1.torrdeck.core.model.ServerConnectionState
import io.github.almightymutsum1.torrdeck.core.model.ServerTransferState
import io.github.almightymutsum1.torrdeck.core.model.ServerType
import io.github.almightymutsum1.torrdeck.core.model.TorrentItem
import io.github.almightymutsum1.torrdeck.core.model.WidgetActiveTorrentSnapshot
import io.github.almightymutsum1.torrdeck.core.model.WidgetClientKind
import io.github.almightymutsum1.torrdeck.core.model.WidgetDashboardSnapshot
import io.github.almightymutsum1.torrdeck.core.model.WidgetServerSnapshot
import java.time.Instant
import kotlin.math.max

object WidgetSnapshotBuilder {
    fun buildSnapshot(
        servers: List<ServerConfig>,
        torrentsByServer: Map<String, List<TorrentItem>>,
        transferStateByServer: Map<String, ServerTransferState>,
        connectionStates: Map<String, ServerConnectionState>,
        accentHex: String,
        now: Instant = Instant.now()
    ): WidgetDashboardSnapshot {
        if (servers.isEmpty()) {
            return WidgetDashboardSnapshot.EMPTY.copy(
                updatedAt = now,
                accentHex = accentHex
            )
        }

        val serverSnapshots = mutableListOf<WidgetServerSnapshot>()
        var totalDL = 0L
        var totalUL = 0L
        var totalSessionDL = 0L
        var totalSessionUL = 0L
        var totalFreeDisk = 0L
        var totalTorrents = 0
        var totalActive = 0
        var totalDownloading = 0
        var totalSeeding = 0
        var totalPaused = 0
        var totalErrored = 0
        var onlineServers = 0
        val activeCandidates = mutableListOf<TorrentItem>()

        for ((idx, srv) in servers.withIndex()) {
            val conn = connectionStates[srv.id] ?: ServerConnectionState.Idle
            val transfer = transferStateByServer[srv.id] ?: ServerTransferState()
            val torrents = torrentsByServer[srv.id].orEmpty()

            val isConnected = conn.isConnected
            val isConnecting = conn is ServerConnectionState.Connecting
            val version = (conn as? ServerConnectionState.Connected)?.version.orEmpty()

            var srvActive = 0
            var srvDownloading = 0
            var srvSeeding = 0
            var srvPaused = 0
            var srvErrored = 0

            for (t in torrents) {
                if (t.state.isActiveTransfer) {
                    srvActive += 1
                    if (t.dlSpeed > 0L || t.upSpeed > 0L) {
                        activeCandidates.add(t)
                    }
                }
                if (t.state.isDownloadingGroup) srvDownloading += 1
                if (t.state.isSeedingGroup) srvSeeding += 1
                if (t.state.isPausedGroup) srvPaused += 1
                if (t.state.isErroredGroup) srvErrored += 1
            }

            if (isConnected) {
                onlineServers += 1
                totalDL += max(0L, transfer.dlInfoSpeed)
                totalUL += max(0L, transfer.upInfoSpeed)
                totalSessionDL += max(0L, transfer.dlInfoData)
                totalSessionUL += max(0L, transfer.upInfoData)
                totalFreeDisk += max(0L, transfer.freeSpaceOnDisk)
            }

            totalTorrents += torrents.size
            totalActive += srvActive
            totalDownloading += srvDownloading
            totalSeeding += srvSeeding
            totalPaused += srvPaused
            totalErrored += srvErrored

            val clientKind = when (srv.type) {
                ServerType.QBITTORRENT -> WidgetClientKind.QBITTORRENT
                ServerType.TRANSMISSION -> WidgetClientKind.TRANSMISSION
            }

            serverSnapshots.add(
                WidgetServerSnapshot(
                    id = srv.id,
                    name = srv.name,
                    clientKind = clientKind,
                    isDefault = srv.isDefault,
                    sortOrder = idx,
                    isConnected = isConnected,
                    isConnecting = isConnecting,
                    statusText = conn.label,
                    version = version,
                    dlSpeed = if (isConnected) max(0L, transfer.dlInfoSpeed) else 0L,
                    upSpeed = if (isConnected) max(0L, transfer.upInfoSpeed) else 0L,
                    dlSessionBytes = max(0L, transfer.dlInfoData),
                    upSessionBytes = max(0L, transfer.upInfoData),
                    freeSpaceOnDisk = max(0L, transfer.freeSpaceOnDisk),
                    useAltSpeedLimits = transfer.useAltSpeedLimits,
                    totalTorrentCount = torrents.size,
                    activeTorrentCount = srvActive,
                    downloadingCount = srvDownloading,
                    seedingCount = srvSeeding,
                    pausedCount = srvPaused,
                    erroredCount = srvErrored
                )
            )
        }

        activeCandidates.sortByDescending { it.dlSpeed + it.upSpeed }
        val topActive = activeCandidates.take(3).map { item ->
            WidgetActiveTorrentSnapshot(
                id = item.id,
                name = item.name,
                progress = item.progress,
                dlSpeed = max(0L, item.dlSpeed),
                upSpeed = max(0L, item.upSpeed),
                isDownloading = item.state.isDownloadingGroup
            )
        }

        return WidgetDashboardSnapshot(
            updatedAt = now,
            accentHex = accentHex,
            totalDownloadSpeed = totalDL,
            totalUploadSpeed = totalUL,
            totalSessionDownloaded = totalSessionDL,
            totalSessionUploaded = totalSessionUL,
            totalFreeSpaceOnDisk = totalFreeDisk,
            totalTorrentCount = totalTorrents,
            activeTorrentCount = totalActive,
            downloadingCount = totalDownloading,
            seedingCount = totalSeeding,
            pausedCount = totalPaused,
            erroredCount = totalErrored,
            onlineServerCount = onlineServers,
            totalServerCount = servers.size,
            servers = serverSnapshots,
            topActiveTorrents = topActive
        )
    }
}

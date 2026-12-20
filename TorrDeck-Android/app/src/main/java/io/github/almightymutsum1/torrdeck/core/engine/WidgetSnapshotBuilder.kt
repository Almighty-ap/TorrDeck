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
        now: Instant = Instant.now(),
        previousSnapshot: WidgetDashboardSnapshot? = null
    ): WidgetDashboardSnapshot {
        if (servers.isEmpty()) {
            return WidgetDashboardSnapshot.EMPTY.copy(
                updatedAt = now,
                accentHex = accentHex
            )
        }

        val prevFreeSpaceByServer: Map<String, Long> = if (previousSnapshot != null) {
            HashMap<String, Long>(previousSnapshot.servers.size).apply {
                for (prev in previousSnapshot.servers) {
                    if (prev.freeSpaceOnDisk > 0L) {
                        put(prev.id, prev.freeSpaceOnDisk)
                    }
                }
            }
        } else {
            emptyMap()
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
        // Track top-3 fastest active torrents in O(N) time and O(1) space (avoiding O(N log N) full sort).
        var top1: TorrentItem? = null
        var top1Speed = -1L
        var top2: TorrentItem? = null
        var top2Speed = -1L
        var top3: TorrentItem? = null
        var top3Speed = -1L

        for ((idx, srv) in servers.withIndex()) {
            val conn = connectionStates[srv.id] ?: ServerConnectionState.Idle
            val transfer = transferStateByServer[srv.id] ?: ServerTransferState()
            val torrents = torrentsByServer[srv.id].orEmpty()

            val isConnected = conn.isConnected
            val isConnecting = conn is ServerConnectionState.Connecting
            val version = (conn as? ServerConnectionState.Connected)?.version.orEmpty()

            var resolvedFreeSpace = max(0L, transfer.freeSpaceOnDisk)
            if (isConnected && resolvedFreeSpace == 0L) {
                val prevFree = prevFreeSpaceByServer[srv.id]
                if (prevFree != null && prevFree > 0L) {
                    resolvedFreeSpace = prevFree
                }
            }

            var srvActive = 0
            var srvDownloading = 0
            var srvSeeding = 0
            var srvPaused = 0
            var srvErrored = 0

            for (t in torrents) {
                if (t.state.isActiveTransfer) {
                    srvActive += 1
                    if (t.dlSpeed > 0L || t.upSpeed > 0L) {
                        val speed = t.dlSpeed + t.upSpeed
                        if (speed > top1Speed) {
                            top3 = top2; top3Speed = top2Speed
                            top2 = top1; top2Speed = top1Speed
                            top1 = t; top1Speed = speed
                        } else if (speed > top2Speed) {
                            top3 = top2; top3Speed = top2Speed
                            top2 = t; top2Speed = speed
                        } else if (speed > top3Speed) {
                            top3 = t; top3Speed = speed
                        }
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
                totalFreeDisk += resolvedFreeSpace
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
                    freeSpaceOnDisk = resolvedFreeSpace,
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

        val topActive = ArrayList<WidgetActiveTorrentSnapshot>(3).apply {
            fun addIfPresent(item: TorrentItem?) {
                if (item == null) return
                add(
                    WidgetActiveTorrentSnapshot(
                        id = item.id,
                        name = item.name,
                        progress = item.progress,
                        dlSpeed = max(0L, item.dlSpeed),
                        upSpeed = max(0L, item.upSpeed),
                        isDownloading = item.state.isDownloadingGroup
                    )
                )
            }
            addIfPresent(top1)
            addIfPresent(top2)
            addIfPresent(top3)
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

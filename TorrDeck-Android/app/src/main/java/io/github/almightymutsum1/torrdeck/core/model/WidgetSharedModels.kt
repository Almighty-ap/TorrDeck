package io.github.almightymutsum1.torrdeck.core.model

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import java.net.URI
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID
import kotlin.math.max

sealed class WidgetDeepLinkTarget {
    data object Overview : WidgetDeepLinkTarget()
    data object Torrents : WidgetDeepLinkTarget()
    data class Server(val serverId: String) : WidgetDeepLinkTarget()
}

object TorrDeckWidgetConstants {
    const val DEFAULT_APP_GROUP_ID = "group.io.github.almightymutsum1.torrdeck"
    const val OVERVIEW_WIDGET_KIND = "TorrDeckOverviewWidget"
    const val SERVER_WIDGET_KIND = "TorrDeckServerWidget"
    const val SNAPSHOT_STORAGE_KEY = "torrdeck.widget.dashboardSnapshot.v1"
    const val SNAPSHOT_FILE_NAME = "widget_dashboard_snapshot_v1.json"
    const val URL_SCHEME = "torrdeck"

    const val OVERVIEW_URL = "$URL_SCHEME://overview"
    const val TORRENTS_URL = "$URL_SCHEME://torrents"

    fun serverURL(id: String): String = "$URL_SCHEME://server/$id"

    fun parseDeepLink(rawUrl: String): WidgetDeepLinkTarget? {
        val uri = try {
            URI(rawUrl)
        } catch (_: Exception) {
            return null
        }
        val scheme = uri.scheme?.lowercase() ?: return null
        if (scheme != URL_SCHEME) return null

        val host = uri.host?.lowercase() ?: ""
        return when (host) {
            "overview", "" -> WidgetDeepLinkTarget.Overview
            "torrents" -> WidgetDeepLinkTarget.Torrents
            "server" -> {
                val rawID = uri.path
                    ?.split('/')
                    ?.firstOrNull { it.isNotEmpty() }
                    .orEmpty()
                if (rawID.isNotEmpty() && isValidUuidString(rawID)) {
                    WidgetDeepLinkTarget.Server(rawID)
                } else {
                    WidgetDeepLinkTarget.Overview
                }
            }
            else -> null
        }
    }
}

@Serializable(with = WidgetClientKindSerializer::class)
enum class WidgetClientKind(val rawValue: String) {
    QBITTORRENT("qb"),
    TRANSMISSION("tr");

    val displayName: String
        get() = when (this) {
            QBITTORRENT -> "qBittorrent"
            TRANSMISSION -> "Transmission"
        }

    val shortBadge: String
        get() = when (this) {
            QBITTORRENT -> "qB"
            TRANSMISSION -> "TR"
        }

    val assetImageName: String
        get() = when (this) {
            QBITTORRENT -> "qbittorrent"
            TRANSMISSION -> "transmission"
        }

    companion object {
        fun fromRaw(raw: String): WidgetClientKind =
            entries.firstOrNull { it.rawValue == raw } ?: QBITTORRENT
    }
}

object WidgetClientKindSerializer : KSerializer<WidgetClientKind> {
    override val descriptor: SerialDescriptor =
        PrimitiveSerialDescriptor("WidgetClientKind", PrimitiveKind.STRING)

    override fun serialize(encoder: Encoder, value: WidgetClientKind) {
        encoder.encodeString(value.rawValue)
    }

    override fun deserialize(decoder: Decoder): WidgetClientKind =
        WidgetClientKind.fromRaw(decoder.decodeString())
}

@Serializable
data class WidgetActiveTorrentSnapshot(
    val id: String,
    val name: String,
    val progress: Double,
    val dlSpeed: Long,
    val upSpeed: Long,
    val isDownloading: Boolean
)

@Serializable
data class WidgetServerSnapshot(
    val id: String,
    val name: String,
    val clientKind: WidgetClientKind,
    val isDefault: Boolean,
    val sortOrder: Int,
    val isConnected: Boolean,
    val isConnecting: Boolean,
    val statusText: String,
    val version: String,
    val dlSpeed: Long,
    val upSpeed: Long,
    val dlSessionBytes: Long,
    val upSessionBytes: Long,
    val freeSpaceOnDisk: Long,
    val useAltSpeedLimits: Boolean,
    val totalTorrentCount: Int,
    val activeTorrentCount: Int,
    val downloadingCount: Int,
    val seedingCount: Int,
    val pausedCount: Int,
    val erroredCount: Int
) {
    val statusShortLabel: String
        get() = when {
            isConnected -> "在线"
            isConnecting -> "连接中"
            else -> "离线"
        }
}

@Serializable
data class WidgetDashboardSnapshot(
    @Serializable(with = Iso8601InstantSerializer::class)
    val updatedAt: Instant,
    val accentHex: String,
    val totalDownloadSpeed: Long,
    val totalUploadSpeed: Long,
    val totalSessionDownloaded: Long,
    val totalSessionUploaded: Long,
    val totalFreeSpaceOnDisk: Long,
    val totalTorrentCount: Int,
    val activeTorrentCount: Int,
    val downloadingCount: Int,
    val seedingCount: Int,
    val pausedCount: Int,
    val erroredCount: Int,
    val onlineServerCount: Int,
    val totalServerCount: Int,
    val servers: List<WidgetServerSnapshot>,
    val topActiveTorrents: List<WidgetActiveTorrentSnapshot>
) {
    val hasServers: Boolean
        get() = totalServerCount > 0 && servers.isNotEmpty()

    fun resolvedServer(matchingId: String?): WidgetServerSnapshot? {
        if (!matchingId.isNullOrEmpty()) {
            servers.firstOrNull { it.id.equals(matchingId, ignoreCase = true) }?.let { return it }
        }
        return servers.firstOrNull { it.isDefault } ?: servers.firstOrNull()
    }

    companion object {
        val EMPTY = WidgetDashboardSnapshot(
            updatedAt = Instant.now(),
            accentHex = "#0A84FF",
            totalDownloadSpeed = 0L,
            totalUploadSpeed = 0L,
            totalSessionDownloaded = 0L,
            totalSessionUploaded = 0L,
            totalFreeSpaceOnDisk = 0L,
            totalTorrentCount = 0,
            activeTorrentCount = 0,
            downloadingCount = 0,
            seedingCount = 0,
            pausedCount = 0,
            erroredCount = 0,
            onlineServerCount = 0,
            totalServerCount = 0,
            servers = emptyList(),
            topActiveTorrents = emptyList()
        )

        val PLACEHOLDER: WidgetDashboardSnapshot by lazy {
            val nasID = "11111111-2222-3333-4444-555555555555"
            val boxID = "66666666-7777-8888-9999-AAAAAAAAAAAA"
            WidgetDashboardSnapshot(
                updatedAt = Instant.now(),
                accentHex = "#0A84FF",
                totalDownloadSpeed = 50_960_793L,
                totalUploadSpeed = 20_132_659L,
                totalSessionDownloaded = 38_654_705_664L,
                totalSessionUploaded = 92_341_796_864L,
                totalFreeSpaceOnDisk = 4_617_948_836_659L,
                totalTorrentCount = 128,
                activeTorrentCount = 6,
                downloadingCount = 2,
                seedingCount = 94,
                pausedCount = 32,
                erroredCount = 0,
                onlineServerCount = 2,
                totalServerCount = 2,
                servers = listOf(
                    WidgetServerSnapshot(
                        id = nasID,
                        name = "家庭 NAS",
                        clientKind = WidgetClientKind.QBITTORRENT,
                        isDefault = true,
                        sortOrder = 0,
                        isConnected = true,
                        isConnecting = false,
                        statusText = "已连接 (v5.0.4)",
                        version = "v5.0.4",
                        dlSpeed = 38_377_881L,
                        upSpeed = 6_815_744L,
                        dlSessionBytes = 24_696_061_952L,
                        upSessionBytes = 31_138_512_896L,
                        freeSpaceOnDisk = 3_518_437_208_883L,
                        useAltSpeedLimits = false,
                        totalTorrentCount = 86,
                        activeTorrentCount = 4,
                        downloadingCount = 2,
                        seedingCount = 62,
                        pausedCount = 22,
                        erroredCount = 0
                    ),
                    WidgetServerSnapshot(
                        id = boxID,
                        name = "保种服务器",
                        clientKind = WidgetClientKind.TRANSMISSION,
                        isDefault = false,
                        sortOrder = 1,
                        isConnected = true,
                        isConnecting = false,
                        statusText = "已连接 (4.0.6)",
                        version = "4.0.6",
                        dlSpeed = 12_582_912L,
                        upSpeed = 13_316_915L,
                        dlSessionBytes = 13_958_643_712L,
                        upSessionBytes = 61_203_283_968L,
                        freeSpaceOnDisk = 1_099_511_627_776L,
                        useAltSpeedLimits = false,
                        totalTorrentCount = 42,
                        activeTorrentCount = 2,
                        downloadingCount = 0,
                        seedingCount = 32,
                        pausedCount = 10,
                        erroredCount = 0
                    )
                ),
                topActiveTorrents = listOf(
                    WidgetActiveTorrentSnapshot(
                        id = "sample-1",
                        name = "Ubuntu-26.04-Desktop-arm64.iso",
                        progress = 0.74,
                        dlSpeed = 38_377_881L,
                        upSpeed = 2_097_152L,
                        isDownloading = true
                    ),
                    WidgetActiveTorrentSnapshot(
                        id = "sample-2",
                        name = "Debian-13.2-amd64-dvd-1.iso",
                        progress = 1.0,
                        dlSpeed = 0L,
                        upSpeed = 13_316_915L,
                        isDownloading = false
                    )
                )
            )
        }
    }
}

object WidgetFormatters {
    private val units = listOf("B", "KB", "MB", "GB", "TB", "PB")
    private val compactUnits = listOf("B", "K", "M", "G", "T", "P")
    private val shortTimeFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.US)

    fun bytes(value: Long): String =
        formatBinary(value, unitLabels = units, spaceBeforeUnit = true)

    fun compactBytes(value: Long): String =
        formatBinary(value, unitLabels = compactUnits, spaceBeforeUnit = false)

    fun speed(bytesPerSec: Long): String {
        if (bytesPerSec <= 0L) return "0 B/s"
        return "${bytes(bytesPerSec)}/s"
    }

    fun compactSpeed(bytesPerSec: Long): String {
        if (bytesPerSec <= 0L) return "0B/s"
        return "${compactBytes(bytesPerSec)}/s"
    }

    private fun formatBinary(value: Long, unitLabels: List<String>, spaceBeforeUnit: Boolean): String {
        val clamped = max(0L, value)
        val sep = if (spaceBeforeUnit) " " else ""
        if (clamped < 1024L) {
            return "$clamped$sep${unitLabels[0]}"
        }
        var scaled = clamped.toDouble()
        var unitIndex = 0
        while (scaled >= 1024.0 && unitIndex < unitLabels.lastIndex) {
            scaled /= 1024.0
            unitIndex += 1
        }
        val numberText = when {
            scaled >= 100.0 -> String.format(Locale.US, "%.0f", scaled)
            scaled >= 10.0 -> String.format(Locale.US, "%.1f", scaled)
            else -> String.format(Locale.US, "%.2f", scaled)
        }
        return "$numberText$sep${unitLabels[unitIndex]}"
    }

    fun timeShort(instant: Instant): String =
        instant.atZone(ZoneId.systemDefault()).format(shortTimeFormatter)
}

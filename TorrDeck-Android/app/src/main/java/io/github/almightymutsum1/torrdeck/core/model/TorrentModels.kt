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
import java.util.concurrent.ConcurrentHashMap

@Serializable(with = TorrentUnifiedStateSerializer::class)
enum class TorrentUnifiedState(val rawValue: String) {
    DOWNLOADING("downloading"),
    STALLED_DL("stalledDL"),
    META_DL("metaDL"),
    FORCED_DL("forcedDL"),
    QUEUED_DL("queuedDL"),
    PAUSED_DL("pausedDL"),
    UPLOADING("uploading"),
    STALLED_UP("stalledUP"),
    FORCED_UP("forcedUP"),
    QUEUED_UP("queuedUP"),
    PAUSED_UP("pausedUP"),
    CHECKING_DL("checkingDL"),
    CHECKING_UP("checkingUP"),
    CHECKING_RESUME_DATA("checkingResumeData"),
    ALLOCATING("allocating"),
    MOVING("moving"),
    MISSING_FILES("missingFiles"),
    ERROR("error"),
    UNKNOWN("unknown");

    val id: String get() = rawValue

    val displayName: String
        get() = when (this) {
            DOWNLOADING -> "正在下载"
            STALLED_DL -> "等待下载"
            META_DL -> "下载元数据"
            FORCED_DL -> "强制下载"
            QUEUED_DL -> "排队下载"
            PAUSED_DL -> "暂停下载"
            UPLOADING -> "正在做种"
            STALLED_UP -> "做种等待"
            FORCED_UP -> "强制做种"
            QUEUED_UP -> "排队做种"
            PAUSED_UP -> "暂停上传"
            CHECKING_DL, CHECKING_UP, CHECKING_RESUME_DATA -> "校验中"
            ALLOCATING -> "分配空间"
            MOVING -> "正在移动"
            MISSING_FILES -> "文件丢失"
            ERROR -> "错误"
            UNKNOWN -> "未知"
        }

    val isDownloadingGroup: Boolean
        get() = when (this) {
            DOWNLOADING, STALLED_DL, META_DL, FORCED_DL, QUEUED_DL, ALLOCATING -> true
            else -> false
        }

    val isSeedingGroup: Boolean
        get() = when (this) {
            UPLOADING, STALLED_UP, FORCED_UP, QUEUED_UP -> true
            else -> false
        }

    val isPausedGroup: Boolean
        get() = this == PAUSED_DL || this == PAUSED_UP

    val isCheckingGroup: Boolean
        get() = this == CHECKING_DL || this == CHECKING_UP || this == CHECKING_RESUME_DATA

    val isActiveTransfer: Boolean
        get() = this == DOWNLOADING || this == FORCED_DL || this == UPLOADING || this == FORCED_UP || this == META_DL

    val isErroredGroup: Boolean
        get() = this == ERROR || this == MISSING_FILES

    companion object {
        fun fromRaw(raw: String): TorrentUnifiedState =
            entries.firstOrNull { it.rawValue == raw } ?: UNKNOWN

        fun fromQbState(raw: String): TorrentUnifiedState = when (raw) {
            "downloading" -> DOWNLOADING
            "stalledDL" -> STALLED_DL
            "metaDL" -> META_DL
            "forcedDL" -> FORCED_DL
            "queuedDL" -> QUEUED_DL
            "pausedDL", "stoppedDL" -> PAUSED_DL
            "uploading" -> UPLOADING
            "stalledUP" -> STALLED_UP
            "forcedUP" -> FORCED_UP
            "queuedUP" -> QUEUED_UP
            "pausedUP", "stoppedUP" -> PAUSED_UP
            "checkingDL" -> CHECKING_DL
            "checkingUP" -> CHECKING_UP
            "checkingResumeData" -> CHECKING_RESUME_DATA
            "allocating" -> ALLOCATING
            "moving" -> MOVING
            "missingFiles" -> MISSING_FILES
            "error" -> ERROR
            else -> UNKNOWN
        }

        /**
         * Transmission RPC `status` integers:
         * 0: stopped, 1: check wait, 2: checking, 3: download wait, 4: downloading, 5: seed wait, 6: seeding
         */
        fun fromTrStatus(
            status: Int,
            isFinished: Boolean,
            error: Int,
            isStalled: Boolean,
            rateDownload: Long,
            rateUpload: Long
        ): TorrentUnifiedState {
            if (error > 0) return ERROR
            return when (status) {
                0 -> if (isFinished) PAUSED_UP else PAUSED_DL
                1, 2 -> if (isFinished) CHECKING_UP else CHECKING_DL
                3 -> QUEUED_DL
                4 -> if (isStalled && rateDownload == 0L) STALLED_DL else DOWNLOADING
                5 -> QUEUED_UP
                6 -> if (isStalled && rateUpload == 0L) STALLED_UP else UPLOADING
                else -> UNKNOWN
            }
        }
    }
}

object TorrentUnifiedStateSerializer : KSerializer<TorrentUnifiedState> {
    override val descriptor: SerialDescriptor =
        PrimitiveSerialDescriptor("TorrentUnifiedState", PrimitiveKind.STRING)

    override fun serialize(encoder: Encoder, value: TorrentUnifiedState) {
        encoder.encodeString(value.rawValue)
    }

    override fun deserialize(decoder: Decoder): TorrentUnifiedState =
        TorrentUnifiedState.fromRaw(decoder.decodeString())
}

data class TorrentItem(
    val id: String,
    val serverID: String,
    val serverType: ServerType,
    val trNumericID: Int? = null,
    val hash: String,
    val name: String,
    val size: Long,
    val totalSize: Long,
    val progress: Double,
    val state: TorrentUnifiedState,
    val rawState: String,
    val dlSpeed: Long,
    val upSpeed: Long,
    val eta: Long,
    val ratio: Double,
    val category: String,
    val tags: List<String>,
    val savePath: String,
    val contentPath: String,
    val tracker: String,
    val trackersCount: Int,
    val numSeeds: Int,
    val numComplete: Int,
    val numLeechs: Int,
    val numIncomplete: Int,
    val downloaded: Long,
    val uploaded: Long,
    val amountLeft: Long,
    val addedOn: Long,
    val completionOn: Long,
    val lastActivity: Long,
    val timeActive: Long,
    val seedingTime: Long,
    val availability: Double,
    val priority: Int,
    val autoTmm: Boolean,
    val forceStart: Boolean,
    val superSeeding: Boolean,
    val sequentialDownload: Boolean,
    val firstLastPiecePrio: Boolean,
    val dlLimit: Long,
    val upLimit: Long,
    val ratioLimit: Double,
    val seedingTimeLimit: Long,
    val magnetUri: String,
    val comment: String,
    val errorString: String,
    val inlineTrackers: List<TorrentTracker> = emptyList(),
    val inlinePeers: List<TorrentPeer> = emptyList(),
    val inlineFiles: List<TorrentFileEntry> = emptyList(),
    val trackerDomain: String = extractTrackerDomain(tracker),
    val hasTrackerWarning: Boolean = false,
    val hasTrackerError: Boolean = false,
    val hasOtherAnnounceError: Boolean = false,
    val isPrivate: Boolean? = null
) {
    /**
     * Pre-lowercased concatenated search key computed lazily once per immutable instance.
     * Structural sharing keeps unchanged [TorrentItem] instances across incremental polls,
     * eliminating repeated per-field `.lowercase()` allocations during filtering.
     */
    val searchKeyLower: String by lazy(LazyThreadSafetyMode.PUBLICATION) {
        buildString(
            name.length + hash.length + trackerDomain.length +
                category.length + savePath.length + 16
        ) {
            append(name.lowercase())
            append('\u0000')
            append(hash.lowercase())
            append('\u0000')
            append(trackerDomain.lowercase())
            append('\u0000')
            append(category.lowercase())
            append('\u0000')
            append(savePath.lowercase())
            if (tags.isNotEmpty()) {
                for (tag in tags) {
                    append('\u0000')
                    append(tag.lowercase())
                }
            }
        }
    }

    /** Convenience signal for qBittorrent 5.2+ (WebAPI >= 2.11.7) inline tracker announce flags. */
    val hasInlineTrackerIssue: Boolean
        get() = hasTrackerError || hasTrackerWarning || hasOtherAnnounceError

    companion object {
        private const val NO_TRACKER_LABEL = "无 Tracker"
        private const val MAX_TRACKER_DOMAIN_CACHE_SIZE = 4096
        private val trackerDomainCache = ConcurrentHashMap<String, String>()
        private val fallbackDomainRegex = Regex("""^[a-zA-Z0-9+.\-]+://([^/:?#]+)""")

        private fun extractHostFast(tracker: String): String? {
            val schemeEnd = tracker.indexOf("://")
            if (schemeEnd <= 0) return null
            for (idx in 0 until schemeEnd) {
                val c = tracker[idx]
                val valid = (c in 'a'..'z') || (c in 'A'..'Z') || (c in '0'..'9') ||
                    c == '+' || c == '.' || c == '-'
                if (!valid) return null
            }
            val hostStart = schemeEnd + 3
            val len = tracker.length
            if (hostStart >= len) return null
            var hostEnd = len
            var seenColon = false
            for (idx in hostStart until len) {
                val c = tracker[idx]
                if (c == '/' || c == '?' || c == '#') {
                    if (!seenColon) hostEnd = idx
                    break
                }
                // Userinfo, IPv6 brackets, whitespace, or non-ASCII: defer to URI/regex fallback
                if (c == '@' || c == '[' || c == ']' || c <= ' ' || c.code > 127) {
                    return null
                }
                if (c == ':' && !seenColon) {
                    hostEnd = idx
                    seenColon = true
                }
            }
            if (hostEnd <= hostStart) return null
            return tracker.substring(hostStart, hostEnd)
        }

        fun extractTrackerDomain(tracker: String): String {
            if (tracker.isEmpty()) return NO_TRACKER_LABEL
            trackerDomainCache[tracker]?.let { return it }

            val resolved = extractHostFast(tracker) ?: run {
                val host = try {
                    URI(tracker).host
                } catch (_: Exception) {
                    null
                }
                if (!host.isNullOrEmpty()) {
                    host
                } else {
                    val match = fallbackDomainRegex.find(tracker)
                    val captured = match?.groupValues?.getOrNull(1)
                    if (!captured.isNullOrEmpty()) captured else NO_TRACKER_LABEL
                }
            }

            if (trackerDomainCache.size < MAX_TRACKER_DOMAIN_CACHE_SIZE) {
                trackerDomainCache.putIfAbsent(tracker, resolved)
            }
            return resolved
        }
    }
}

data class ServerTransferState(
    val dlInfoSpeed: Long = 0,
    val upInfoSpeed: Long = 0,
    val dlInfoData: Long = 0,
    val upInfoData: Long = 0,
    val alltimeDl: Long = 0,
    val alltimeUl: Long = 0,
    val freeSpaceOnDisk: Long = 0,
    val dlRateLimit: Long = 0,
    val upRateLimit: Long = 0,
    val useAltSpeedLimits: Boolean = false,
    val connectionStatus: String = "connected",
    val dhtNodes: Int = 0,
    val totalPeerConnections: Int = 0,
    val queuedIoJobs: Int = 0,
    val readCacheHits: Double = 0.0,
    val lastExternalAddressV4: String = "",
    val portOpen: Boolean? = null
)

@Serializable
data class SpeedSample(
    val id: String = newUuidString(),
    @Serializable(with = Iso8601InstantSerializer::class)
    val timestamp: Instant,
    val downloadSpeed: Long,
    val uploadSpeed: Long
)

@Serializable
data class TorrentCategory(
    val name: String,
    val savePath: String
) {
    val id: String get() = name
}

data class TorrentTracker(
    val trId: Int? = null,
    val url: String,
    val status: Int,
    val tier: Int,
    val numPeers: Int,
    val numSeeds: Int,
    val numLeeches: Int,
    val numDownloaded: Int,
    val msg: String
) {
    val id: String get() = "$tier::$url"

    val statusText: String
        get() = when (status) {
            0 -> "已禁用"
            1 -> "未联系"
            2 -> "工作中"
            3 -> "更新中"
            4 -> "未工作"
            else -> "状态 $status"
        }
}

data class TorrentPeer(
    val ip: String,
    val port: Int,
    val client: String,
    val flags: String,
    val progress: Double,
    val dlSpeed: Long,
    val upSpeed: Long,
    val downloaded: Long,
    val uploaded: Long,
    val relevance: Double,
    val country: String,
    val countryCode: String,
    val connection: String
) {
    val id: String get() = "$ip:$port"
}

@Serializable
data class PeerGeoInfo(
    val ip: String,
    val country: String,
    val province: String,
    val city: String,
    val isp: String,
    val source: String
) {
    val summaryText: String
        get() = listOf(country, province, city, isp)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .joinToString(" · ")
}

data class TorrentFileEntry(
    val id: Int,
    val name: String,
    val size: Long,
    val progress: Double,
    val priority: Int, // 0 = Do Not Download, 1 = Normal, 6 = High, 7 = Maximal
    val isSeed: Boolean,
    val availability: Double
) {
    val priorityLabel: String
        get() = when (priority) {
            0 -> "不下载"
            1 -> "正常"
            6 -> "高"
            7 -> "最高"
            else -> "正常"
        }
}

data class TorrentFileTreeNode(
    val id: String,
    val name: String,
    val fullPath: String,
    val isFolder: Boolean,
    val fileIndex: Int?,
    val size: Long,
    val progress: Double,
    val priority: Int,
    val children: List<TorrentFileTreeNode>
) {
    val fileIndicesRecursive: List<Int>
        get() = if (fileIndex != null && !isFolder) {
            listOf(fileIndex)
        } else {
            children.flatMap { it.fileIndicesRecursive }
        }

    val isAllSelected: Boolean
        get() {
            if (!isFolder) return priority > 0
            if (children.isEmpty()) return false
            return children.all { it.isAllSelected }
        }

    val isPartiallySelected: Boolean
        get() {
            if (!isFolder) return priority > 0
            val anySelected = children.any { it.isAllSelected || it.isPartiallySelected }
            return anySelected && !isAllSelected
        }
}

object FileTreeBuilder {
    private class MutableNode(
        val id: String,
        val name: String,
        val fullPath: String,
        val isFolder: Boolean
    ) {
        var file: TorrentFileEntry? = null
        val childMap = mutableMapOf<String, MutableNode>()
        val orderedChildNames = mutableListOf<String>()

        fun toImmutable(): TorrentFileTreeNode {
            val f = file
            if (!isFolder && f != null) {
                return TorrentFileTreeNode(
                    id = id,
                    name = name,
                    fullPath = fullPath,
                    isFolder = false,
                    fileIndex = f.id,
                    size = f.size,
                    progress = f.progress,
                    priority = f.priority,
                    children = emptyList()
                )
            }
            val builtChildren = orderedChildNames.mapNotNull { childMap[it]?.toImmutable() }
                .sortedWith { lhs, rhs ->
                    if (lhs.isFolder != rhs.isFolder) {
                        if (lhs.isFolder) -1 else 1
                    } else {
                        compareStandardNatural(lhs.name, rhs.name)
                    }
                }
            val totalSize = builtChildren.fold(0L) { acc, node -> acc + node.size }
            val weightedDone = builtChildren.fold(0.0) { acc, node -> acc + node.size.toDouble() * node.progress }
            val avgProgress = if (totalSize > 0L) weightedDone / totalSize.toDouble() else 0.0
            return TorrentFileTreeNode(
                id = id,
                name = name,
                fullPath = fullPath,
                isFolder = true,
                fileIndex = null,
                size = totalSize,
                progress = avgProgress,
                priority = 1,
                children = builtChildren
            )
        }
    }

    fun buildTree(files: List<TorrentFileEntry>): List<TorrentFileTreeNode> {
        val root = MutableNode(id = "root", name = "", fullPath = "", isFolder = true)
        for (file in files) {
            val parts = file.name.split('/').filter { it.isNotEmpty() }
            if (parts.isEmpty()) continue
            var current = root
            var accumPath = ""
            for ((i, part) in parts.withIndex()) {
                accumPath = if (accumPath.isEmpty()) part else "$accumPath/$part"
                val isLeaf = (i == parts.lastIndex)
                val childKey = if (isLeaf) "file:$part" else "dir:$part"
                val existing = current.childMap[childKey]
                if (existing != null) {
                    if (isLeaf) {
                        existing.file = file
                    }
                    current = existing
                } else {
                    val node = MutableNode(
                        id = if (isLeaf) "file:${file.id}:$accumPath" else "dir:$accumPath",
                        name = part,
                        fullPath = accumPath,
                        isFolder = !isLeaf
                    )
                    if (isLeaf) {
                        node.file = file
                    }
                    current.childMap[childKey] = node
                    current.orderedChildNames.add(childKey)
                    current = node
                }
            }
        }
        return root.toImmutable().children
    }
}

internal fun compareStandardNatural(a: String, b: String): Int {
    var i = 0
    var j = 0
    val lenA = a.length
    val lenB = b.length
    while (i < lenA && j < lenB) {
        val ca = a[i]
        val cb = b[j]
        if (ca.isDigit() && cb.isDigit()) {
            var endA = i
            while (endA < lenA && a[endA].isDigit()) endA++
            var endB = j
            while (endB < lenB && b[endB].isDigit()) endB++

            var nzA = i
            while (nzA < endA && a[nzA] == '0') nzA++
            var nzB = j
            while (nzB < endB && b[nzB] == '0') nzB++

            val sigLenA = endA - nzA
            val sigLenB = endB - nzB
            if (sigLenA != sigLenB) {
                return sigLenA.compareTo(sigLenB)
            }
            var k = 0
            while (k < sigLenA) {
                val da = a[nzA + k]
                val db = b[nzB + k]
                if (da != db) return da.compareTo(db)
                k++
            }
            val lenDiff = (endA - i).compareTo(endB - j)
            if (lenDiff != 0) return lenDiff
            i = endA
            j = endB
        } else {
            val la = ca.lowercaseChar()
            val lb = cb.lowercaseChar()
            if (la != lb) return la.compareTo(lb)
            i++
            j++
        }
    }
    return lenA.compareTo(lenB)
}

/**
 * Safe sanitized performance logger for Android logcat (`TorrDeckPerf` tag).
 * No-ops cleanly in pure JVM unit tests where `android.util.Log` is unmocked.
 * Callers MUST NOT include IPs, URLs, credentials, or torrent names.
 */
object TorrDeckPerfLog {
    const val TAG = "TorrDeckPerf"

    fun i(message: String) {
        try {
            android.util.Log.i(TAG, message)
        } catch (_: Throwable) {
            // Pure JVM unit tests without Robolectric stub android.util.Log to throw RuntimeException
        }
    }
}

@Serializable
data class ServerPreferences(
    val dlLimit: Long = 0,
    val upLimit: Long = 0,
    val altDlLimit: Long = 0,
    val altUpLimit: Long = 0,
    val altSpeedEnabled: Boolean = false,
    val savePath: String = "",
    val tempPath: String = "",
    val tempPathEnabled: Boolean = false,
    val incompleteFilesExt: Boolean = false,
    val preallocateAll: Boolean = false,
    val maxConnec: Int = 500,
    val maxConnecPerTorrent: Int = 100,
    val maxUploads: Int = 20,
    val maxUploadsPerTorrent: Int = 4,
    val queueingEnabled: Boolean = false,
    val maxActiveDownloads: Int = 3,
    val maxActiveUploads: Int = 3,
    val maxActiveTorrents: Int = 5,
    val maxRatioEnabled: Boolean = false,
    val maxRatio: Double = -1.0,
    val maxSeedingTimeEnabled: Boolean = false,
    val maxSeedingTime: Int = -1,
    val schedulerEnabled: Boolean = false,
    val scheduleFromHour: Int = 8,
    val scheduleFromMinute: Int = 0,
    val scheduleToHour: Int = 20,
    val scheduleToMinute: Int = 0,
    val scheduleDaysMask: Int = 127,
    val listenPort: Int = 0,
    val upnpEnabled: Boolean = false
)

@Serializable
data class QbLogEntry(
    val id: Int,
    val message: String,
    val timestamp: Long,
    val type: Int // 1=Normal, 2=Info, 4=Warning, 8=Critical
) {
    val levelName: String
        get() = when (type) {
            1 -> "普通"
            2 -> "信息"
            4 -> "警告"
            8 -> "严重"
            else -> "日志"
        }
}

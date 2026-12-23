package io.github.almightymutsum1.torrdeck.core.model

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

@Serializable(with = TorrentSortFieldSerializer::class)
enum class TorrentSortField(val rawValue: String) {
    ADDED_ON("addedOn"),
    NAME("name"),
    SIZE("size"),
    UP_SPEED("upSpeed"),
    DL_SPEED("dlSpeed"),
    PROGRESS("progress"),
    RATIO("ratio"),
    ETA("eta"),
    STATE("state"),
    CATEGORY("category"),
    NUM_SEEDS("numSeeds"),
    NUM_LEECHS("numLeechs"),
    UPLOADED("uploaded"),
    DOWNLOADED("downloaded"),
    LAST_ACTIVITY("lastActivity");

    val id: String get() = rawValue

    val displayName: String
        get() = when (this) {
            ADDED_ON -> "添加时间"
            NAME -> "种子名称"
            SIZE -> "种子大小"
            DL_SPEED -> "下载速度"
            UP_SPEED -> "上传速度"
            PROGRESS -> "种子进度"
            RATIO -> "分享率"
            ETA -> "剩余时间"
            STATE -> "种子状态"
            CATEGORY -> "种子分类"
            NUM_SEEDS -> "做种人数"
            NUM_LEECHS -> "下载人数"
            UPLOADED -> "总计上传"
            DOWNLOADED -> "总计下载"
            LAST_ACTIVITY -> "最后活动"
        }

    companion object {
        fun fromRaw(raw: String): TorrentSortField =
            entries.firstOrNull { it.rawValue == raw } ?: ADDED_ON
    }
}

object TorrentSortFieldSerializer : KSerializer<TorrentSortField> {
    override val descriptor: SerialDescriptor =
        PrimitiveSerialDescriptor("TorrentSortField", PrimitiveKind.STRING)

    override fun serialize(encoder: Encoder, value: TorrentSortField) {
        encoder.encodeString(value.rawValue)
    }

    override fun deserialize(decoder: Decoder): TorrentSortField =
        TorrentSortField.fromRaw(decoder.decodeString())
}

@Serializable(with = StatusTabKeySerializer::class)
enum class StatusTabKey(val rawValue: String) {
    ALL("all"),
    DOWNLOADING("downloading"),
    SEEDING("seeding"),
    PAUSED("paused"),
    ACTIVE("active"),
    CHECKING("checking"),
    ERRORED("errored");

    val id: String get() = rawValue

    val displayName: String
        get() = when (this) {
            ALL -> "全部"
            DOWNLOADING -> "下载中"
            SEEDING -> "做种中"
            PAUSED -> "已暂停"
            ACTIVE -> "活跃中"
            CHECKING -> "校验中"
            ERRORED -> "错误"
        }

    fun matches(torrent: TorrentItem): Boolean = when (this) {
        ALL -> true
        DOWNLOADING -> torrent.state.isDownloadingGroup
        SEEDING -> torrent.state.isSeedingGroup
        PAUSED -> torrent.state.isPausedGroup
        ACTIVE -> torrent.state.isActiveTransfer || torrent.dlSpeed > 0 || torrent.upSpeed > 0
        CHECKING -> torrent.state.isCheckingGroup
        ERRORED -> torrent.state.isErroredGroup
    }

    companion object {
        fun fromRaw(raw: String): StatusTabKey =
            entries.firstOrNull { it.rawValue == raw } ?: ALL
    }
}

object StatusTabKeySerializer : KSerializer<StatusTabKey> {
    override val descriptor: SerialDescriptor =
        PrimitiveSerialDescriptor("StatusTabKey", PrimitiveKind.STRING)

    override fun serialize(encoder: Encoder, value: StatusTabKey) {
        encoder.encodeString(value.rawValue)
    }

    override fun deserialize(decoder: Decoder): StatusTabKey =
        StatusTabKey.fromRaw(decoder.decodeString())
}

@Serializable
data class StatusTabConfig(
    val key: StatusTabKey,
    val isVisible: Boolean = true
) {
    val id: String get() = key.rawValue

    companion object {
        val defaultOrder: List<StatusTabConfig> =
            StatusTabKey.entries.map { StatusTabConfig(key = it, isVisible = true) }
    }
}

@Serializable(with = BarChartSortFieldSerializer::class)
enum class BarChartSortField(val rawValue: Int) {
    TORRENT_COUNT(0),
    TOTAL_SIZE(1),
    ACTIVE_SPEED(2);

    val id: Int get() = rawValue

    val displayName: String
        get() = when (this) {
            TORRENT_COUNT -> "种子数量"
            TOTAL_SIZE -> "总大小"
            ACTIVE_SPEED -> "当前速率"
        }

    companion object {
        fun fromRaw(raw: Int): BarChartSortField =
            entries.firstOrNull { it.rawValue == raw } ?: TORRENT_COUNT
    }
}

object BarChartSortFieldSerializer : KSerializer<BarChartSortField> {
    override val descriptor: SerialDescriptor =
        PrimitiveSerialDescriptor("BarChartSortField", PrimitiveKind.INT)

    override fun serialize(encoder: Encoder, value: BarChartSortField) {
        encoder.encodeInt(value.rawValue)
    }

    override fun deserialize(decoder: Decoder): BarChartSortField =
        BarChartSortField.fromRaw(decoder.decodeInt())
}

@Serializable(with = AppThemeModeSerializer::class)
enum class AppThemeMode(val rawValue: Int) {
    SYSTEM(0),
    LIGHT(1),
    DARK(2);

    val id: Int get() = rawValue

    val displayName: String
        get() = when (this) {
            SYSTEM -> "跟随系统"
            LIGHT -> "浅色"
            DARK -> "深色"
        }

    companion object {
        fun fromRaw(raw: Int): AppThemeMode =
            entries.firstOrNull { it.rawValue == raw } ?: SYSTEM
    }
}

object AppThemeModeSerializer : KSerializer<AppThemeMode> {
    override val descriptor: SerialDescriptor =
        PrimitiveSerialDescriptor("AppThemeMode", PrimitiveKind.INT)

    override fun serialize(encoder: Encoder, value: AppThemeMode) {
        encoder.encodeInt(value.rawValue)
    }

    override fun deserialize(decoder: Decoder): AppThemeMode =
        AppThemeMode.fromRaw(decoder.decodeInt())
}

@Serializable(with = BackgroundModeSerializer::class)
enum class BackgroundMode(val rawValue: String) {
    DEFAULT_GLASS("glass"),
    CUSTOM_IMAGE("custom");

    val id: String get() = rawValue

    val displayName: String
        get() = when (this) {
            DEFAULT_GLASS -> "默认背景"
            CUSTOM_IMAGE -> "自定义图片"
        }

    companion object {
        fun fromRaw(raw: String): BackgroundMode = when (raw) {
            "glass" -> DEFAULT_GLASS
            "custom" -> CUSTOM_IMAGE
            // Legacy compatibility: "default" / "solid" -> DEFAULT_GLASS
            "default", "solid" -> DEFAULT_GLASS
            else -> DEFAULT_GLASS
        }
    }
}

object BackgroundModeSerializer : KSerializer<BackgroundMode> {
    override val descriptor: SerialDescriptor =
        PrimitiveSerialDescriptor("BackgroundMode", PrimitiveKind.STRING)

    override fun serialize(encoder: Encoder, value: BackgroundMode) {
        encoder.encodeString(value.rawValue)
    }

    override fun deserialize(decoder: Decoder): BackgroundMode =
        BackgroundMode.fromRaw(decoder.decodeString())
}

@Serializable
data class TorrentFilterState(
    val selectedStates: Set<TorrentUnifiedState> = emptySet(),
    val selectedTrackers: Set<String> = emptySet(),
    val selectedCategories: Set<String> = emptySet(),
    val selectedTags: Set<String> = emptySet(),
    val selectedSavePaths: Set<String> = emptySet(),
    val minSizeMB: Double = 0.0,
    val maxSizeMB: Double = 0.0,
    val onlyTrackerIssues: Boolean = false,
    val numeric: NumericFilterCriteria = NumericFilterCriteria(),
    val activePresetId: String? = null
) {
    val isEmpty: Boolean
        get() = selectedStates.isEmpty() &&
            selectedTrackers.isEmpty() &&
            selectedCategories.isEmpty() &&
            selectedTags.isEmpty() &&
            selectedSavePaths.isEmpty() &&
            minSizeMB <= 0.0 &&
            maxSizeMB <= 0.0 &&
            !onlyTrackerIssues &&
            numeric.isEmpty
}

@Serializable
data class BackgroundCropSettings(
    val scale: Double = 1.0,
    val offsetX: Double = 0.0,
    val offsetY: Double = 0.0
)

data class LayoutSize(
    val width: Double,
    val height: Double
)

/**
 * Computes deterministic aspect-fill dimensions and clamped pixel offsets
 * so background crop preview and final rendering match exactly.
 */
class BackgroundImageLayout(
    containerSize: LayoutSize,
    imageSize: LayoutSize,
    crop: BackgroundCropSettings
) {
    val scaledSize: LayoutSize
    val maxOffset: LayoutSize
    val appliedOffset: LayoutSize

    init {
        val safeW = max(1.0, containerSize.width)
        val safeH = max(1.0, containerSize.height)
        val imgW = max(1.0, imageSize.width)
        val imgH = max(1.0, imageSize.height)

        val containerRatio = safeW / safeH
        val imageRatio = imgW / imgH

        val baseSize = if (imageRatio > containerRatio) {
            LayoutSize(width = safeH * imageRatio, height = safeH)
        } else {
            LayoutSize(width = safeW, height = safeW / imageRatio)
        }

        val clampedScale = max(1.0, min(4.0, crop.scale))
        val scaled = LayoutSize(
            width = baseSize.width * clampedScale,
            height = baseSize.height * clampedScale
        )
        val maxX = max(0.0, (scaled.width - safeW) / 2.0)
        val maxY = max(0.0, (scaled.height - safeH) / 2.0)

        val normX = max(-1.0, min(1.0, crop.offsetX))
        val normY = max(-1.0, min(1.0, crop.offsetY))

        scaledSize = scaled
        maxOffset = LayoutSize(width = maxX, height = maxY)
        appliedOffset = LayoutSize(width = normX * maxX, height = normY * maxY)
    }
}

@Serializable(with = ClipboardSniffModeSerializer::class)
enum class ClipboardSniffMode(val rawValue: String) {
    SILENT_BANNER("silent"),
    AUTO_DETECT("auto"),
    DISABLED("disabled");

    val id: String get() = rawValue

    val displayName: String
        get() = when (this) {
            SILENT_BANNER -> "静默胶囊（无系统弹窗）"
            AUTO_DETECT -> "自动解析"
            DISABLED -> "关闭"
        }

    companion object {
        fun fromRaw(raw: String): ClipboardSniffMode =
            entries.firstOrNull { it.rawValue == raw } ?: SILENT_BANNER
    }
}

object ClipboardSniffModeSerializer : KSerializer<ClipboardSniffMode> {
    override val descriptor: SerialDescriptor =
        PrimitiveSerialDescriptor("ClipboardSniffMode", PrimitiveKind.STRING)

    override fun serialize(encoder: Encoder, value: ClipboardSniffMode) {
        encoder.encodeString(value.rawValue)
    }

    override fun deserialize(decoder: Decoder): ClipboardSniffMode =
        ClipboardSniffMode.fromRaw(decoder.decodeString())
}

@Serializable(with = RedTorrentBadgeModeSerializer::class)
enum class RedTorrentBadgeMode(val rawValue: String) {
    OFF("off"),
    NEW_ONLY("new_only"),
    ALWAYS("always");

    val id: String get() = rawValue

    val displayName: String
        get() = when (this) {
            OFF -> "关闭（推荐）"
            NEW_ONLY -> "仅新增异常"
            ALWAYS -> "始终显示总数"
        }

    companion object {
        fun fromRaw(raw: String): RedTorrentBadgeMode =
            entries.firstOrNull { it.rawValue == raw } ?: OFF
    }
}

object RedTorrentBadgeModeSerializer : KSerializer<RedTorrentBadgeMode> {
    override val descriptor: SerialDescriptor =
        PrimitiveSerialDescriptor("RedTorrentBadgeMode", PrimitiveKind.STRING)

    override fun serialize(encoder: Encoder, value: RedTorrentBadgeMode) {
        encoder.encodeString(value.rawValue)
    }

    override fun deserialize(decoder: Decoder): RedTorrentBadgeMode =
        RedTorrentBadgeMode.fromRaw(decoder.decodeString())
}

object TrackerBadgeCalculator {
    fun tabBadgeCount(
        mode: RedTorrentBadgeMode,
        totalIssueCount: Int,
        diagnosedIssueIDs: Set<String>,
        acknowledgedIssueIDs: Set<String>,
        hasAcknowledgedInSession: Boolean,
        persistedAcknowledgedCount: Int
    ): Int {
        if (totalIssueCount <= 0) return 0
        return when (mode) {
            RedTorrentBadgeMode.OFF -> 0
            RedTorrentBadgeMode.ALWAYS -> totalIssueCount
            RedTorrentBadgeMode.NEW_ONLY -> {
                if (hasAcknowledgedInSession && diagnosedIssueIDs.isNotEmpty()) {
                    (diagnosedIssueIDs - acknowledgedIssueIDs).size
                } else {
                    max(0, totalIssueCount - max(0, persistedAcknowledgedCount))
                }
            }
        }
    }
}

@Serializable
data class GlobalSettings(
    val pollingIntervalSeconds: Double = 3.0,
    val isHideAddress: Boolean = false,
    val displayGroup: Boolean = false,
    val displayGroupExpand: Boolean = true,
    val displayGroupMode: Int = 0,
    val displayStatistical: Boolean = true,
    val displayTotalSpeed: Boolean = true,
    val displayBarChartTrackers: Boolean = true,
    val barChartSortFieldsIndex: Int = 0,
    val barChartReverseOrder: Boolean = false,
    val displayFilterSize: Boolean = true,
    val crossCalculation: Boolean = true,

    val deleteDefaultFiles: Boolean = false,
    val deleteDefaultCrossSeed: Boolean = false,
    val deleteDataIfNotCrossSeed: Boolean = true,
    val reannounceBeforeDelete: Boolean = false,

    val peerSortIndex: Int = 0,
    val peerReverseOrder: Boolean = false,

    val sortField: TorrentSortField = TorrentSortField.ADDED_ON,
    val sortDescending: Boolean = true,
    val customStatusOrder: List<StatusTabConfig> = StatusTabConfig.defaultOrder,

    val customThemeModeIndex: Int = 0,
    val themeAccentHex: String = "#0A84FF",
    val backgroundMode: BackgroundMode = BackgroundMode.DEFAULT_GLASS,
    val backgroundAlpha: Double = 0.25,
    val drawerBackgroundAlpha: Double = 0.85,
    val hasCustomBackgroundImage: Boolean = false,
    val hasCustomDrawerBackgroundImage: Boolean = false,
    val backgroundCrop: BackgroundCropSettings = BackgroundCropSettings(),
    val drawerBackgroundCrop: BackgroundCropSettings = BackgroundCropSettings(),

    val agreedPrivacyPolicy: Boolean = false,
    val savedFilter: TorrentFilterState = TorrentFilterState(),
    val clipboardSniffMode: ClipboardSniffMode = ClipboardSniffMode.SILENT_BANNER,
    val ignoreMultiTrackerWarnings: Boolean = true,
    val redTorrentBadgeMode: RedTorrentBadgeMode = RedTorrentBadgeMode.OFF,
    val acknowledgedRedTorrentCount: Int = 0,
    val enablePeerGeoLookup: Boolean = true,

    val savedFilterPresets: List<SavedFilterPreset> = emptyList(),
    val speedLimitPresets: List<SpeedLimitPreset> = SpeedLimitPreset.defaultPresets,
    val addTorrentPresets: List<AddTorrentPreset> = emptyList(),
    val siteHRRules: List<SiteHRRule> = emptyList(),
    val showHRBadgesInList: Boolean = true,
    val showSavedViewBar: Boolean = true
) {
    val themeMode: AppThemeMode
        get() = AppThemeMode.fromRaw(customThemeModeIndex)
}

@Serializable
data class BackupArchive(
    val version: String,
    @Serializable(with = Iso8601InstantSerializer::class)
    val exportedAt: Instant,
    val savedServers: List<ServerConfig>,
    val savedGlobalData: GlobalSettings
)

object Formatters {
    private val byteUnits = listOf("B", "KB", "MB", "GB", "TB", "PB")
    private val timestampFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.US)

    fun bytes(value: Long): String {
        val clamped = max(0L, value)
        if (clamped == 0L) return "0 B"
        var num = clamped.toDouble()
        var idx = 0
        while (num >= 1024.0 && idx < byteUnits.lastIndex) {
            num /= 1024.0
            idx += 1
        }
        return when (idx) {
            0 -> "$clamped B"
            1 -> String.format(Locale.US, "%.1f %s", num, byteUnits[idx])
            else -> String.format(Locale.US, "%.2f %s", num, byteUnits[idx])
        }
    }

    fun speed(bytesPerSec: Long): String {
        if (bytesPerSec <= 0L) return "0 B/s"
        return "${bytes(bytesPerSec)}/s"
    }

    fun duration(seconds: Long): String {
        if (seconds < 0L || seconds >= 8_640_000L) return "∞"
        if (seconds == 0L) return "0s"
        val d = seconds / 86400L
        val h = (seconds % 86400L) / 3600L
        val m = (seconds % 3600L) / 60L
        val s = seconds % 60L
        if (d > 0L) return "${d}d ${h}h"
        if (h > 0L) return "${h}h ${m}m"
        if (m > 0L) return "${m}m ${s}s"
        return "${s}s"
    }

    fun timestamp(unixSeconds: Long): String {
        if (unixSeconds <= 0L) return "-"
        return try {
            Instant.ofEpochSecond(unixSeconds)
                .atZone(ZoneId.systemDefault())
                .format(timestampFormatter)
        } catch (_: Exception) {
            "-"
        }
    }

    fun serverVersion(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        return if (trimmed.lowercase().startsWith("v")) trimmed else "v$trimmed"
    }

    /** Formats IPv4 as `ip:port` and IPv6 as `[ipv6]:port` for qBittorrent banPeers / display. */
    fun peerEndpoint(ip: String, port: Int): String {
        val trimmed = ip.trim()
        if (trimmed.isEmpty()) return ":$port"
        val isIPv6 = trimmed.contains(':')
        return if (isIPv6 && !(trimmed.startsWith("[") && trimmed.endsWith("]"))) {
            "[$trimmed]:$port"
        } else {
            "$trimmed:$port"
        }
    }
}

object HexColorUtils {
    fun parseRgbInt(hex: String): Int? {
        var cleaned = hex.trim()
        if (cleaned.startsWith("#")) cleaned = cleaned.drop(1)
        if (cleaned.length != 6) return null
        val rgb = cleaned.toIntOrNull(16) ?: return null
        return (0xFF shl 24) or rgb
    }

    fun toHex(argb: Int): String {
        val r = (argb ushr 16) and 0xFF
        val g = (argb ushr 8) and 0xFF
        val b = argb and 0xFF
        return String.format(Locale.US, "#%02X%02X%02X", r, g, b)
    }
}

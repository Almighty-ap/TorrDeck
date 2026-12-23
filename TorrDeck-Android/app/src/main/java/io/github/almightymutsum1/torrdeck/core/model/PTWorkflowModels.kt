package io.github.almightymutsum1.torrdeck.core.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
enum class HRFilterMode {
    @SerialName("all")
    ALL,

    @SerialName("atRisk")
    AT_RISK,

    @SerialName("satisfied")
    SATISFIED;

    val rawValue: String
        get() = when (this) {
            ALL -> "all"
            AT_RISK -> "atRisk"
            SATISFIED -> "satisfied"
        }

    val displayName: String
        get() = when (this) {
            ALL -> "全部"
            AT_RISK -> "未过 H&R"
            SATISFIED -> "已过 H&R"
        }

    companion object {
        fun fromRaw(raw: String): HRFilterMode = when (raw) {
            "atRisk" -> AT_RISK
            "satisfied" -> SATISFIED
            else -> ALL
        }
    }
}

@Serializable
enum class HRSatisfyMode {
    @SerialName("any")
    ANY,

    @SerialName("all")
    ALL;

    val rawValue: String
        get() = when (this) {
            ANY -> "any"
            ALL -> "all"
        }

    val displayName: String
        get() = when (this) {
            ANY -> "满足时长或分享率之一"
            ALL -> "时长与分享率皆需满足"
        }

    companion object {
        fun fromRaw(raw: String): HRSatisfyMode = when (raw) {
            "all" -> ALL
            else -> ANY
        }
    }
}

@Serializable
data class NumericFilterCriteria(
    val minRatio: Double? = null,
    val maxRatio: Double? = null,
    val minSizeBytes: Long? = null,
    val maxSizeBytes: Long? = null,
    val inactiveDaysMin: Int? = null,
    val maxSeeders: Int? = null,
    val hrFilterMode: HRFilterMode = HRFilterMode.ALL
) {
    val isEmpty: Boolean
        get() = minRatio == null &&
            maxRatio == null &&
            minSizeBytes == null &&
            maxSizeBytes == null &&
            inactiveDaysMin == null &&
            maxSeeders == null &&
            hrFilterMode == HRFilterMode.ALL

    val activeCount: Int
        get() {
            var count = 0
            if (minRatio != null) count++
            if (maxRatio != null) count++
            if (minSizeBytes != null) count++
            if (maxSizeBytes != null) count++
            if (inactiveDaysMin != null) count++
            if (maxSeeders != null) count++
            if (hrFilterMode != HRFilterMode.ALL) count++
            return count
        }
}

@Serializable
data class SavedFilterPreset(
    val id: String = newUuidString(),
    val name: String,
    val statusKey: String? = null,
    val category: String? = null,
    val tag: String? = null,
    val trackerDomain: String? = null,
    val sortField: String? = null,
    val sortAscending: Boolean? = null,
    val minRatio: Double? = null,
    val maxRatio: Double? = null,
    val minSizeBytes: Long? = null,
    val maxSizeBytes: Long? = null,
    val inactiveDaysMin: Int? = null,
    val maxSeeders: Int? = null,
    val hrFilterMode: HRFilterMode = HRFilterMode.ALL
) {
    fun toNumericCriteria(): NumericFilterCriteria = NumericFilterCriteria(
        minRatio = minRatio,
        maxRatio = maxRatio,
        minSizeBytes = minSizeBytes,
        maxSizeBytes = maxSizeBytes,
        inactiveDaysMin = inactiveDaysMin,
        maxSeeders = maxSeeders,
        hrFilterMode = hrFilterMode
    )
}

@Serializable
data class SpeedLimitPreset(
    val id: String = newUuidString(),
    val name: String,
    val downloadLimitBytes: Long,
    val uploadLimitBytes: Long
) {
    companion object {
        val defaultPresets: List<SpeedLimitPreset> = listOf(
            SpeedLimitPreset(
                id = "preset_unlimited",
                name = "不限速",
                downloadLimitBytes = 0L,
                uploadLimitBytes = 0L
            ),
            SpeedLimitPreset(
                id = "preset_light",
                name = "日常轻限",
                downloadLimitBytes = 10_485_760L,
                uploadLimitBytes = 5_242_880L
            ),
            SpeedLimitPreset(
                id = "preset_seed_cap",
                name = "保种控上",
                downloadLimitBytes = 0L,
                uploadLimitBytes = 10_485_760L
            ),
            SpeedLimitPreset(
                id = "preset_eco",
                name = "观影低占",
                downloadLimitBytes = 2_097_152L,
                uploadLimitBytes = 1_048_576L
            )
        )
    }
}

@Serializable
data class AddTorrentPreset(
    val id: String = newUuidString(),
    val name: String,
    val savePath: String = "",
    val category: String = "",
    val tags: List<String> = emptyList(),
    val paused: Boolean = false,
    val skipHashCheck: Boolean = false,
    val autoTmm: Boolean? = null,
    val sequentialDownload: Boolean = false,
    val firstLastPiecePrio: Boolean = false,
    val downloadLimitBytes: Long = 0L,
    val uploadLimitBytes: Long = 0L,
    val serverId: String? = null
)

@Serializable
data class SiteHRRule(
    val id: String = newUuidString(),
    val trackerDomain: String,
    val displayName: String,
    val minSeedingHours: Double,
    val minRatio: Double,
    val satisfyMode: HRSatisfyMode = HRSatisfyMode.ANY,
    val enabled: Boolean = true
)

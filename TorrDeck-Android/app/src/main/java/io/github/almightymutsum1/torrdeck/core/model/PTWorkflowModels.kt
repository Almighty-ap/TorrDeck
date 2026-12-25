package io.github.almightymutsum1.torrdeck.core.model

import kotlinx.serialization.Serializable

@Serializable
data class NumericFilterCriteria(
    val minRatio: Double? = null,
    val maxRatio: Double? = null,
    val minSizeBytes: Long? = null,
    val maxSizeBytes: Long? = null,
    val inactiveDaysMin: Int? = null,
    val maxSeeders: Int? = null
) {
    val isEmpty: Boolean
        get() = minRatio == null &&
            maxRatio == null &&
            minSizeBytes == null &&
            maxSizeBytes == null &&
            inactiveDaysMin == null &&
            maxSeeders == null

    val activeCount: Int
        get() {
            var count = 0
            if (minRatio != null) count++
            if (maxRatio != null) count++
            if (minSizeBytes != null) count++
            if (maxSizeBytes != null) count++
            if (inactiveDaysMin != null) count++
            if (maxSeeders != null) count++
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
    val maxSeeders: Int? = null
) {
    fun toNumericCriteria(): NumericFilterCriteria = NumericFilterCriteria(
        minRatio = minRatio,
        maxRatio = maxRatio,
        minSizeBytes = minSizeBytes,
        maxSizeBytes = maxSizeBytes,
        inactiveDaysMin = inactiveDaysMin,
        maxSeeders = maxSeeders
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
                id = "preset_anti_ban",
                name = "防封上传",
                downloadLimitBytes = 0L,
                uploadLimitBytes = 1_572_864L
            ),
            SpeedLimitPreset(
                id = "preset_daily_seed",
                name = "日常保种",
                downloadLimitBytes = 0L,
                uploadLimitBytes = 3_145_728L
            )
        )

        val builtInIds: Set<String> = setOf(
            "preset_unlimited",
            "preset_anti_ban",
            "preset_daily_seed"
        )

        private val legacyDefaultSignatures: List<Triple<String, Long, Long>> = listOf(
            Triple("preset_unlimited", 0L, 0L),
            Triple("preset_light", 10_485_760L, 5_242_880L),
            Triple("preset_seed_cap", 0L, 10_485_760L),
            Triple("preset_eco", 2_097_152L, 1_048_576L)
        )

        fun migrateLegacyDefaultsIfUntouched(presets: List<SpeedLimitPreset>): List<SpeedLimitPreset> {
            if (presets.size != legacyDefaultSignatures.size) return presets
            val matchesLegacy = presets.indices.all { idx ->
                val preset = presets[idx]
                val signature = legacyDefaultSignatures[idx]
                preset.id == signature.first &&
                    preset.downloadLimitBytes == signature.second &&
                    preset.uploadLimitBytes == signature.third
            }
            return if (matchesLegacy) defaultPresets else presets
        }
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

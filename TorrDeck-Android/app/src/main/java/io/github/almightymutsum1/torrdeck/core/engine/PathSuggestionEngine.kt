package io.github.almightymutsum1.torrdeck.core.engine

import io.github.almightymutsum1.torrdeck.core.model.AddTorrentPreset
import io.github.almightymutsum1.torrdeck.core.model.TorrentCategory
import io.github.almightymutsum1.torrdeck.core.model.TorrentItem

object PathSuggestionEngine {

    data class PathSuggestion(
        val path: String,
        val torrentCount: Int,
        val sourceLabel: String
    )

    private class PathAccumulator(
        var displayPath: String,
        var torrentCount: Int = 0,
        var hasPreset: Boolean = false,
        var hasCategory: Boolean = false
    ) {
        val isConfigured: Boolean
            get() = hasPreset || hasCategory

        fun buildSourceLabel(): String = when {
            hasPreset && hasCategory -> "预设 · 分类"
            hasPreset -> "预设"
            hasCategory -> "分类"
            else -> "常用"
        }
    }

    fun normalizePath(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""

        // Windows drive path (e.g. D:\, D:/, D:\Downloads\)
        if (trimmed.length >= 2 && trimmed[0].isLetter() && trimmed[1] == ':') {
            if (trimmed.length == 2) return trimmed
            val rest = trimmed.substring(2)
            if (rest.all { it == '/' || it == '\\' }) {
                val sep = if (rest[0] == '\\') '\\' else '/'
                return "${trimmed[0]}:$sep"
            }
            var end = trimmed.length
            while (end > 2 && (trimmed[end - 1] == '/' || trimmed[end - 1] == '\\')) {
                end--
            }
            return trimmed.substring(0, end)
        }

        // UNC path (e.g. \\server\share\)
        if (trimmed.startsWith("\\\\")) {
            var end = trimmed.length
            while (end > 2 && (trimmed[end - 1] == '/' || trimmed[end - 1] == '\\')) {
                end--
            }
            return if (end <= 2) "\\\\" else trimmed.substring(0, end)
        }

        // POSIX root ("/" or "///")
        if (trimmed.all { it == '/' }) {
            return "/"
        }

        var end = trimmed.length
        while (end > 1 && (trimmed[end - 1] == '/' || trimmed[end - 1] == '\\')) {
            end--
        }
        return trimmed.substring(0, end)
    }

    private fun dedupKey(normalizedPath: String): String {
        if (normalizedPath.length >= 2 && normalizedPath[0].isLetter() && normalizedPath[1] == ':') {
            return "${normalizedPath[0].uppercaseChar()}${normalizedPath.substring(1).replace('\\', '/')}"
        }
        if (normalizedPath.startsWith("\\\\")) {
            return normalizedPath.replace('/', '\\')
        }
        return normalizedPath
    }

    fun computeSuggestions(
        torrents: List<TorrentItem>,
        categories: List<TorrentCategory>,
        presets: List<AddTorrentPreset>,
        serverId: String? = null,
        limit: Int = 12
    ): List<PathSuggestion> {
        if (limit <= 0) return emptyList()

        val targetServerId = serverId?.trim()?.takeIf { it.isNotEmpty() }
        val entries = LinkedHashMap<String, PathAccumulator>()

        fun getOrCreate(normalized: String, preferDisplayPath: Boolean): PathAccumulator {
            val key = dedupKey(normalized)
            val existing = entries[key]
            if (existing != null) {
                if (preferDisplayPath) {
                    existing.displayPath = normalized
                }
                return existing
            }
            return PathAccumulator(displayPath = normalized).also { entries[key] = it }
        }

        // 1. Applicable add-torrent presets (server-specific or global)
        for (preset in presets) {
            val boundServer = preset.serverId?.trim()?.takeIf { it.isNotEmpty() }
            if (targetServerId != null && boundServer != null && boundServer != targetServerId) {
                continue
            }
            val normalized = normalizePath(preset.savePath)
            if (normalized.isEmpty()) continue
            getOrCreate(normalized, preferDisplayPath = false).hasPreset = true
        }

        // 2. Server categories
        for (category in categories) {
            val normalized = normalizePath(category.savePath)
            if (normalized.isEmpty()) continue
            getOrCreate(normalized, preferDisplayPath = false).hasCategory = true
        }

        // 3. Existing torrent save paths (count frequency)
        for (torrent in torrents) {
            if (targetServerId != null && torrent.serverID != targetServerId) {
                continue
            }
            val normalized = normalizePath(torrent.savePath)
            if (normalized.isEmpty()) continue
            getOrCreate(normalized, preferDisplayPath = false).torrentCount += 1
        }

        if (entries.isEmpty()) return emptyList()

        return entries.values
            .sortedWith(
                Comparator { a, b ->
                    // Configured (preset / category) paths rank ahead of plain history paths
                    if (a.isConfigured != b.isConfigured) {
                        return@Comparator if (a.isConfigured) -1 else 1
                    }
                    // Higher torrent count ranks first
                    val countCmp = b.torrentCount.compareTo(a.torrentCount)
                    if (countCmp != 0) return@Comparator countCmp
                    // Tie-breaker: presets ahead of categories, then lexicographic path
                    if (a.hasPreset != b.hasPreset) {
                        return@Comparator if (a.hasPreset) -1 else 1
                    }
                    if (a.hasCategory != b.hasCategory) {
                        return@Comparator if (a.hasCategory) -1 else 1
                    }
                    a.displayPath.compareTo(b.displayPath)
                }
            )
            .take(limit)
            .map { acc ->
                PathSuggestion(
                    path = acc.displayPath,
                    torrentCount = acc.torrentCount,
                    sourceLabel = acc.buildSourceLabel()
                )
            }
    }
}

typealias PathSuggestion = PathSuggestionEngine.PathSuggestion

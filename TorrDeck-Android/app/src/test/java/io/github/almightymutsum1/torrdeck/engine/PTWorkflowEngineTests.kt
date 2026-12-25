package io.github.almightymutsum1.torrdeck.engine

import io.github.almightymutsum1.torrdeck.core.engine.PathSuggestionEngine
import io.github.almightymutsum1.torrdeck.core.engine.SavedViewEngine
import io.github.almightymutsum1.torrdeck.core.model.AddTorrentPreset
import io.github.almightymutsum1.torrdeck.core.model.NumericFilterCriteria
import io.github.almightymutsum1.torrdeck.core.model.ServerType
import io.github.almightymutsum1.torrdeck.core.model.StatusTabKey
import io.github.almightymutsum1.torrdeck.core.model.TorrentCategory
import io.github.almightymutsum1.torrdeck.core.model.TorrentFilterState
import io.github.almightymutsum1.torrdeck.core.model.TorrentItem
import io.github.almightymutsum1.torrdeck.core.model.TorrentSortField
import io.github.almightymutsum1.torrdeck.core.model.TorrentUnifiedState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PTWorkflowEngineTests {

    private fun makeTorrent(
        serverID: String = "srv-1",
        serverType: ServerType = ServerType.QBITTORRENT,
        hash: String = "hash-1",
        name: String = "Sample.Release.2026",
        size: Long = 10L * 1024L * 1024L * 1024L,
        totalSize: Long = size,
        progress: Double = 1.0,
        state: TorrentUnifiedState = TorrentUnifiedState.UPLOADING,
        ratio: Double = 0.5,
        category: String = "",
        tags: List<String> = emptyList(),
        savePath: String = "/downloads",
        tracker: String = "https://tracker.site-a.example/announce?passkey=abc",
        numSeeds: Int = 5,
        numComplete: Int = 10,
        downloaded: Long = size,
        uploaded: Long = (size * ratio).toLong(),
        addedOn: Long = 1_700_000_000L,
        lastActivity: Long = 1_700_000_000L,
        seedingTime: Long = 3600L * 24L
    ): TorrentItem = TorrentItem(
        id = "$serverID::$hash",
        serverID = serverID,
        serverType = serverType,
        trNumericID = null,
        hash = hash,
        name = name,
        size = size,
        totalSize = totalSize,
        progress = progress,
        state = state,
        rawState = state.rawValue,
        dlSpeed = 0L,
        upSpeed = 0L,
        eta = 8_640_000L,
        ratio = ratio,
        category = category,
        tags = tags,
        savePath = savePath,
        contentPath = "$savePath/$name",
        tracker = tracker,
        trackersCount = 1,
        numSeeds = numSeeds,
        numComplete = numComplete,
        numLeechs = 1,
        numIncomplete = 2,
        downloaded = downloaded,
        uploaded = uploaded,
        amountLeft = 0L,
        addedOn = addedOn,
        completionOn = addedOn,
        lastActivity = lastActivity,
        timeActive = seedingTime,
        seedingTime = seedingTime,
        availability = 1.0,
        priority = 1,
        autoTmm = false,
        forceStart = false,
        superSeeding = false,
        sequentialDownload = false,
        firstLastPiecePrio = false,
        dlLimit = 0L,
        upLimit = 0L,
        ratioLimit = -2.0,
        seedingTimeLimit = -2L,
        magnetUri = "",
        comment = "",
        errorString = "",
        trackerDomain = TorrentItem.extractTrackerDomain(tracker)
    )

    // -------------------------------------------------------------------------
    // SavedViewEngine tests
    // -------------------------------------------------------------------------

    @Test
    fun testBuiltInViewsContract() {
        val ids = SavedViewEngine.builtInViews.map { it.id }
        assertEquals(
            listOf(
                "builtin_stale_30d",
                "builtin_low_ratio",
                "builtin_large_50g",
                "builtin_rare_seeds"
            ),
            ids
        )
        assertEquals(30, SavedViewEngine.builtInViews[0].preset.inactiveDaysMin)
        assertEquals(1.0, SavedViewEngine.builtInViews[1].preset.maxRatio!!, 1e-6)
        assertEquals(50L * 1024L * 1024L * 1024L, SavedViewEngine.builtInViews[2].preset.minSizeBytes)
        assertEquals(3, SavedViewEngine.builtInViews[3].preset.maxSeeders)
        assertEquals(StatusTabKey.SEEDING.rawValue, SavedViewEngine.builtInViews[3].preset.statusKey)
    }

    @Test
    fun testMatchesNumericCriteriaInactiveDaysFallbackToAddedOn() {
        val now = 1_710_000_000L
        val thirtyDays = 30L * 86_400L
        val criteria = NumericFilterCriteria(inactiveDaysMin = 30)

        // Active recently via lastActivity -> should NOT match
        val recent = makeTorrent(addedOn = now - 60L * 86_400L, lastActivity = now - 5L * 86_400L)
        assertFalse(SavedViewEngine.matchesNumericCriteria(recent, criteria, nowEpochSeconds = now))

        // Inactive >= 30 days via lastActivity -> matches
        val staleByActivity = makeTorrent(addedOn = now - 60L * 86_400L, lastActivity = now - thirtyDays)
        assertTrue(SavedViewEngine.matchesNumericCriteria(staleByActivity, criteria, nowEpochSeconds = now))

        // lastActivity == 0 -> falls back to addedOn
        val staleByAddedOn = makeTorrent(addedOn = now - 45L * 86_400L, lastActivity = 0L)
        assertTrue(SavedViewEngine.matchesNumericCriteria(staleByAddedOn, criteria, nowEpochSeconds = now))

        val recentByAddedOn = makeTorrent(addedOn = now - 10L * 86_400L, lastActivity = 0L)
        assertFalse(SavedViewEngine.matchesNumericCriteria(recentByAddedOn, criteria, nowEpochSeconds = now))

        // Both lastActivity and addedOn <= 0 -> does not falsely match
        val unknownEpoch = makeTorrent(addedOn = 0L, lastActivity = 0L)
        assertFalse(SavedViewEngine.matchesNumericCriteria(unknownEpoch, criteria, nowEpochSeconds = now))
    }

    @Test
    fun testMatchesNumericCriteriaRatioSizeAndSeeders() {
        val gib = 1024L * 1024L * 1024L

        val t = makeTorrent(
            tracker = "https://site-a.example/ann",
            size = 40L * gib,
            totalSize = 60L * gib,
            ratio = 0.8,
            numComplete = 2,
            seedingTime = 12L * 3600L
        )

        // Ratio bounds: minRatio inclusive (>=), maxRatio exclusive (<)
        assertTrue(SavedViewEngine.matchesNumericCriteria(t, NumericFilterCriteria(minRatio = 0.8, maxRatio = 1.0)))
        assertFalse(SavedViewEngine.matchesNumericCriteria(t.copy(ratio = 1.0), NumericFilterCriteria(maxRatio = 1.0)))
        assertFalse(SavedViewEngine.matchesNumericCriteria(t.copy(ratio = 0.79), NumericFilterCriteria(minRatio = 0.8)))

        // Size bounds use totalSize (60 GiB) when > 0, falling back to size
        assertTrue(SavedViewEngine.matchesNumericCriteria(t, NumericFilterCriteria(minSizeBytes = 50L * gib, maxSizeBytes = 70L * gib)))
        assertFalse(SavedViewEngine.matchesNumericCriteria(t, NumericFilterCriteria(minSizeBytes = 61L * gib)))
        val zeroTotal = t.copy(totalSize = 0L, size = 55L * gib)
        assertTrue(SavedViewEngine.matchesNumericCriteria(zeroTotal, NumericFilterCriteria(minSizeBytes = 50L * gib)))

        // maxSeeders on qBittorrent vs Transmission
        assertTrue(SavedViewEngine.matchesNumericCriteria(t, NumericFilterCriteria(maxSeeders = 3), isTransmission = false))
        assertFalse(SavedViewEngine.matchesNumericCriteria(t.copy(numComplete = 4), NumericFilterCriteria(maxSeeders = 3), isTransmission = false))
        assertFalse(SavedViewEngine.matchesNumericCriteria(t.copy(numComplete = -1), NumericFilterCriteria(maxSeeders = 3), isTransmission = false))
        // On Transmission, maxSeeders is skipped to avoid false rejections/matches
        assertTrue(SavedViewEngine.matchesNumericCriteria(t.copy(numComplete = 99), NumericFilterCriteria(maxSeeders = 3), isTransmission = true))
    }

    @Test
    fun testPresetRoundTripApplyAndCreate() {
        val originalFilter = TorrentFilterState(
            selectedTrackers = setOf("site-a.example"),
            selectedCategories = setOf("movies"),
            selectedTags = setOf("4K"),
            numeric = NumericFilterCriteria(
                minRatio = 0.2,
                maxRatio = 1.0,
                minSizeBytes = 10L * 1024L * 1024L * 1024L,
                inactiveDaysMin = 14,
                maxSeeders = 5
            )
        )

        val preset = SavedViewEngine.createPresetFromFilter(
            name = "  清理候选  ",
            filter = originalFilter,
            statusTab = StatusTabKey.SEEDING,
            sortField = TorrentSortField.RATIO,
            sortDescending = false,
            id = "custom-1"
        )
        assertEquals("custom-1", preset.id)
        assertEquals("清理候选", preset.name)
        assertEquals("seeding", preset.statusKey)
        assertEquals("movies", preset.category)
        assertEquals("4K", preset.tag)
        assertEquals("site-a.example", preset.trackerDomain)
        assertEquals("ratio", preset.sortField)
        assertEquals(true, preset.sortAscending)

        val applied = SavedViewEngine.applyPresetFull(preset, TorrentFilterState(selectedCategories = setOf("stale")))
        assertEquals(StatusTabKey.SEEDING, applied.statusTab)
        assertEquals(TorrentSortField.RATIO, applied.sortField)
        assertEquals(false, applied.sortDescending)
        assertEquals("custom-1", applied.filter.activePresetId)
        assertEquals(setOf("movies"), applied.filter.selectedCategories)
        assertEquals(setOf("4K"), applied.filter.selectedTags)
        assertEquals(setOf("site-a.example"), applied.filter.selectedTrackers)
        assertEquals(originalFilter.numeric, applied.filter.numeric)

        // findPresetById locates both built-in and custom presets, and excludes removed builtin_hr_risk
        assertNotNull(SavedViewEngine.findPresetById("builtin_stale_30d", listOf(preset)))
        assertNull(SavedViewEngine.findPresetById("builtin_hr_risk", listOf(preset)))
        assertEquals(preset, SavedViewEngine.findPresetById("custom-1", listOf(preset)))
        assertNull(SavedViewEngine.findPresetById("missing", listOf(preset)))

        // Legacy minSizeMB fallback when numeric.minSizeBytes is null
        val legacyFilter = TorrentFilterState(minSizeMB = 100.0)
        val legacyPreset = SavedViewEngine.createPresetFromFilter("大种", legacyFilter)
        assertEquals(100L * 1024L * 1024L, legacyPreset.minSizeBytes)
    }

    // -------------------------------------------------------------------------
    // PathSuggestionEngine tests
    // -------------------------------------------------------------------------

    @Test
    fun testPathNormalizationPosixRootAndWindowsSeparators() {
        assertEquals("/", PathSuggestionEngine.normalizePath("/"))
        assertEquals("/", PathSuggestionEngine.normalizePath("///"))
        assertEquals("/downloads", PathSuggestionEngine.normalizePath("/downloads/"))
        assertEquals("/data/pt/movies", PathSuggestionEngine.normalizePath("  /data/pt/movies///  "))

        assertEquals("D:\\", PathSuggestionEngine.normalizePath("D:\\"))
        assertEquals("D:\\", PathSuggestionEngine.normalizePath("D:\\\\\\"))
        assertEquals("D:/", PathSuggestionEngine.normalizePath("D:/"))
        assertEquals("D:\\Downloads", PathSuggestionEngine.normalizePath("D:\\Downloads\\"))
        assertEquals("D:/Downloads", PathSuggestionEngine.normalizePath("D:/Downloads/"))
        assertEquals("\\\\nas\\media", PathSuggestionEngine.normalizePath("\\\\nas\\media\\"))
        assertEquals("", PathSuggestionEngine.normalizePath("   "))
    }

    @Test
    fun testComputeSuggestionsMergingRankingServerScopingAndLimit() {
        val torrents = listOf(
            // Trailing slash variants should merge into /data/movies (count=3)
            makeTorrent(serverID = "srv-1", hash = "1", savePath = "/data/movies/"),
            makeTorrent(serverID = "srv-1", hash = "2", savePath = "/data/movies"),
            makeTorrent(serverID = "srv-1", hash = "3", savePath = "/data/movies///"),
            // Plain high-frequency history path (count=5)
            makeTorrent(serverID = "srv-1", hash = "4", savePath = "/downloads/"),
            makeTorrent(serverID = "srv-1", hash = "5", savePath = "/downloads"),
            makeTorrent(serverID = "srv-1", hash = "6", savePath = "/downloads"),
            makeTorrent(serverID = "srv-1", hash = "7", savePath = "/downloads"),
            makeTorrent(serverID = "srv-1", hash = "8", savePath = "/downloads"),
            // Root path preserved
            makeTorrent(serverID = "srv-1", hash = "9", savePath = "/"),
            // Windows separator variants should merge (count=2)
            makeTorrent(serverID = "srv-1", hash = "10", savePath = "D:\\PT\\Anime\\"),
            makeTorrent(serverID = "srv-1", hash = "11", savePath = "d:/PT/Anime/"),
            // Other server torrent must be excluded when serverId="srv-1"
            makeTorrent(serverID = "srv-2", hash = "12", savePath = "/other-server/path")
        )

        val categories = listOf(
            TorrentCategory(name = "Movies", savePath = "/data/movies/"),
            TorrentCategory(name = "TV", savePath = "/data/tv/")
        )

        val presets = listOf(
            AddTorrentPreset(id = "p1", name = "电影预设", savePath = "/data/movies", serverId = "srv-1"),
            AddTorrentPreset(id = "p2", name = "全局4K", savePath = "/data/4k/", serverId = null),
            AddTorrentPreset(id = "p3", name = "另一台服务器", savePath = "/srv2-only", serverId = "srv-2")
        )

        val suggestions = PathSuggestionEngine.computeSuggestions(
            torrents = torrents,
            categories = categories,
            presets = presets,
            serverId = "srv-1",
            limit = 12
        )

        // Configured paths rank ahead of plain history paths:
        // 1. /data/movies (preset + category, count=3)
        // 2. /data/4k (preset, count=0)
        // 3. /data/tv (category, count=0)
        // Then history paths by descending count:
        // 4. /downloads (count=5)
        // 5. D:\PT\Anime (count=2)
        // 6. / (count=1)
        assertEquals(6, suggestions.size)

        assertEquals("/data/movies", suggestions[0].path)
        assertEquals(3, suggestions[0].torrentCount)
        assertEquals("预设 · 分类", suggestions[0].sourceLabel)

        assertEquals("/data/4k", suggestions[1].path)
        assertEquals(0, suggestions[1].torrentCount)
        assertEquals("预设", suggestions[1].sourceLabel)

        assertEquals("/data/tv", suggestions[2].path)
        assertEquals(0, suggestions[2].torrentCount)
        assertEquals("分类", suggestions[2].sourceLabel)

        assertEquals("/downloads", suggestions[3].path)
        assertEquals(5, suggestions[3].torrentCount)
        assertEquals("常用", suggestions[3].sourceLabel)

        assertEquals("D:\\PT\\Anime", suggestions[4].path)
        assertEquals(2, suggestions[4].torrentCount)
        assertEquals("常用", suggestions[4].sourceLabel)

        assertEquals("/", suggestions[5].path)
        assertEquals(1, suggestions[5].torrentCount)
        assertEquals("常用", suggestions[5].sourceLabel)

        // Verify other server paths were excluded
        assertTrue(suggestions.none { it.path == "/other-server/path" || it.path == "/srv2-only" })

        // Verify limit cap
        val limited = PathSuggestionEngine.computeSuggestions(torrents, categories, presets, serverId = "srv-1", limit = 3)
        assertEquals(3, limited.size)
        assertEquals(emptyList<PathSuggestionEngine.PathSuggestion>(), PathSuggestionEngine.computeSuggestions(torrents, categories, presets, limit = 0))
    }
}

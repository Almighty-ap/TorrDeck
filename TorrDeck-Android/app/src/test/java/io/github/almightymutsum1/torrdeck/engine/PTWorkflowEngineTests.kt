package io.github.almightymutsum1.torrdeck.engine

import io.github.almightymutsum1.torrdeck.core.engine.HRGuardEngine
import io.github.almightymutsum1.torrdeck.core.engine.PathSuggestionEngine
import io.github.almightymutsum1.torrdeck.core.engine.SavedViewEngine
import io.github.almightymutsum1.torrdeck.core.model.AddTorrentPreset
import io.github.almightymutsum1.torrdeck.core.model.HRFilterMode
import io.github.almightymutsum1.torrdeck.core.model.HRSatisfyMode
import io.github.almightymutsum1.torrdeck.core.model.NumericFilterCriteria
import io.github.almightymutsum1.torrdeck.core.model.ServerType
import io.github.almightymutsum1.torrdeck.core.model.SiteHRRule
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
    // HRGuardEngine tests
    // -------------------------------------------------------------------------

    @Test
    fun testNormalizeDomainVariants() {
        assertEquals("tracker.site-a.example", HRGuardEngine.normalizeDomain("HTTPS://WWW.Tracker.Site-A.Example:8443/announce?key=1#frag"))
        assertEquals("site-b.example", HRGuardEngine.normalizeDomain("http://user:pass@www.site-b.example:443/path"))
        assertEquals("site-c.example", HRGuardEngine.normalizeDomain("  Site-C.Example.  "))
        assertEquals("udp.example.org", HRGuardEngine.normalizeDomain("udp://udp.example.org:6969/announce"))
        assertEquals("[::1]", HRGuardEngine.normalizeDomain("http://[::1]:8080/announce"))
        assertEquals("*", HRGuardEngine.normalizeDomain("  *  "))
        assertEquals("", HRGuardEngine.normalizeDomain("   "))
    }

    @Test
    fun testHRWildcardAndSpecificRulePrecedenceAndDisabledSkipped() {
        val disabledSpecific = SiteHRRule(
            id = "r-disabled",
            trackerDomain = "tracker.site-a.example",
            displayName = "Disabled A",
            minSeedingHours = 24.0,
            minRatio = 0.5,
            enabled = false
        )
        val wildcard = SiteHRRule(
            id = "r-wild",
            trackerDomain = "*",
            displayName = "全局保种",
            minSeedingHours = 72.0,
            minRatio = 1.0,
            satisfyMode = HRSatisfyMode.ANY,
            enabled = true
        )
        val specificB = SiteHRRule(
            id = "r-b",
            trackerDomain = "https://www.Tracker.Site-B.Example:8443/ann",
            displayName = "Site B",
            minSeedingHours = 120.0,
            minRatio = 2.0,
            satisfyMode = HRSatisfyMode.ALL,
            enabled = true
        )

        val index = HRGuardEngine.buildIndex(listOf(disabledSpecific, wildcard, specificB))
        assertTrue(index.hasRules)

        // Disabled specific rule should be skipped, falling back to wildcard
        val torrentA = makeTorrent(hash = "a", tracker = "https://tracker.site-a.example/ann", seedingTime = 10 * 3600L, ratio = 0.2)
        val evalA = HRGuardEngine.evaluate(torrentA, index)
        assertEquals(HRGuardEngine.HRStateKind.AT_RISK, evalA.state)
        assertEquals("r-wild", evalA.matchedRule?.id)
        assertEquals(72L * 3600L, evalA.requiredSeedingSeconds)
        assertEquals(62L * 3600L, evalA.remainingSeedingSeconds)

        // Specific enabled rule takes precedence over wildcard
        val torrentB = makeTorrent(hash = "b", tracker = "https://tracker.site-b.example/ann", seedingTime = 120 * 3600L, ratio = 1.5)
        val evalB = HRGuardEngine.evaluate(torrentB, index)
        assertEquals("r-b", evalB.matchedRule?.id)
        assertEquals(HRGuardEngine.HRStateKind.AT_RISK, evalB.state)
        assertTrue(evalB.satisfiedByTime)
        assertFalse(evalB.satisfiedByRatio)
    }

    @Test
    fun testHRUntrackedWhenZeroDownloadProgressAndSeedingTime() {
        val rule = SiteHRRule(
            id = "r1",
            trackerDomain = "*",
            displayName = "全局",
            minSeedingHours = 72.0,
            minRatio = 1.0
        )
        val index = HRGuardEngine.buildIndex(listOf(rule))

        val untouched = makeTorrent(downloaded = 0L, progress = 0.0, seedingTime = 0L, ratio = 0.0)
        assertEquals(HRGuardEngine.HRStateKind.UNTRACKED, HRGuardEngine.evaluate(untouched, index).state)

        // Any positive signal makes it trackable
        val onlyProgress = makeTorrent(downloaded = 0L, progress = 0.05, seedingTime = 0L, ratio = 0.0)
        assertEquals(HRGuardEngine.HRStateKind.AT_RISK, HRGuardEngine.evaluate(onlyProgress, index).state)

        val onlySeeding = makeTorrent(downloaded = 0L, progress = 0.0, seedingTime = 60L, ratio = 0.0)
        assertEquals(HRGuardEngine.HRStateKind.AT_RISK, HRGuardEngine.evaluate(onlySeeding, index).state)
    }

    @Test
    fun testHRAnyVsAllModeAndProgressClamping() {
        val anyRule = SiteHRRule(
            id = "any",
            trackerDomain = "site-a.example",
            displayName = "Site A",
            minSeedingHours = 72.0,
            minRatio = 1.0,
            satisfyMode = HRSatisfyMode.ANY
        )
        val allRule = anyRule.copy(id = "all", satisfyMode = HRSatisfyMode.ALL)

        val timeOnlyTorrent = makeTorrent(
            tracker = "https://site-a.example/ann",
            seedingTime = 100L * 3600L, // > 72h
            ratio = 0.4 // < 1.0
        )
        val evalAnyTime = HRGuardEngine.evaluate(timeOnlyTorrent, HRGuardEngine.buildIndex(listOf(anyRule)))
        assertEquals(HRGuardEngine.HRStateKind.SATISFIED, evalAnyTime.state)
        assertTrue(evalAnyTime.satisfiedByTime)
        assertFalse(evalAnyTime.satisfiedByRatio)
        assertEquals(1.0, evalAnyTime.timeProgress, 1e-6) // clamped to 1.0
        assertEquals(0.4, evalAnyTime.ratioProgress, 1e-6)
        assertEquals(0L, evalAnyTime.remainingSeedingSeconds)

        val evalAllTime = HRGuardEngine.evaluate(timeOnlyTorrent, HRGuardEngine.buildIndex(listOf(allRule)))
        assertEquals(HRGuardEngine.HRStateKind.AT_RISK, evalAllTime.state)

        val ratioOnlyTorrent = makeTorrent(
            tracker = "https://site-a.example/ann",
            seedingTime = 36L * 3600L, // 50% of 72h
            ratio = 2.5 // > 1.0
        )
        val evalAnyRatio = HRGuardEngine.evaluate(ratioOnlyTorrent, HRGuardEngine.buildIndex(listOf(anyRule)))
        assertEquals(HRGuardEngine.HRStateKind.SATISFIED, evalAnyRatio.state)
        assertFalse(evalAnyRatio.satisfiedByTime)
        assertTrue(evalAnyRatio.satisfiedByRatio)
        assertEquals(0.5, evalAnyRatio.timeProgress, 1e-6)
        assertEquals(1.0, evalAnyRatio.ratioProgress, 1e-6) // clamped to 1.0

        val evalAllRatio = HRGuardEngine.evaluate(ratioOnlyTorrent, HRGuardEngine.buildIndex(listOf(allRule)))
        assertEquals(HRGuardEngine.HRStateKind.AT_RISK, evalAllRatio.state)

        val bothMetTorrent = makeTorrent(
            tracker = "https://site-a.example/ann",
            seedingTime = 72L * 3600L,
            ratio = 1.0
        )
        val evalAllBoth = HRGuardEngine.evaluate(bothMetTorrent, HRGuardEngine.buildIndex(listOf(allRule)))
        assertEquals(HRGuardEngine.HRStateKind.SATISFIED, evalAllBoth.state)
        assertTrue(evalAllBoth.satisfiedByTime)
        assertTrue(evalAllBoth.satisfiedByRatio)
    }

    @Test
    fun testHRZeroOrNegativeThresholdsHandledCleanly() {
        // Pure time rule (minRatio = 0): must NOT falsely satisfy in ANY mode, and MUST satisfy in ALL mode once time met
        val timeOnlyAny = SiteHRRule(
            id = "t-any",
            trackerDomain = "site-a.example",
            displayName = "Time Only",
            minSeedingHours = 48.0,
            minRatio = 0.0,
            satisfyMode = HRSatisfyMode.ANY
        )
        val timeOnlyAll = timeOnlyAny.copy(id = "t-all", satisfyMode = HRSatisfyMode.ALL)

        val shortHighRatio = makeTorrent(tracker = "https://site-a.example/ann", seedingTime = 10L * 3600L, ratio = 5.0)
        assertEquals(HRGuardEngine.HRStateKind.AT_RISK, HRGuardEngine.evaluate(shortHighRatio, HRGuardEngine.buildIndex(listOf(timeOnlyAny))).state)

        val longZeroRatio = makeTorrent(tracker = "https://site-a.example/ann", seedingTime = 48L * 3600L, ratio = 0.0)
        val evalTimeAll = HRGuardEngine.evaluate(longZeroRatio, HRGuardEngine.buildIndex(listOf(timeOnlyAll)))
        assertEquals(HRGuardEngine.HRStateKind.SATISFIED, evalTimeAll.state)
        assertTrue(evalTimeAll.satisfiedByTime)
        assertFalse(evalTimeAll.satisfiedByRatio)
        assertEquals(1.0, evalTimeAll.ratioProgress, 1e-6)

        // Pure ratio rule (minSeedingHours = 0)
        val ratioOnlyAll = SiteHRRule(
            id = "r-all",
            trackerDomain = "site-a.example",
            displayName = "Ratio Only",
            minSeedingHours = 0.0,
            minRatio = 1.0,
            satisfyMode = HRSatisfyMode.ALL
        )
        val lowRatioLongTime = makeTorrent(tracker = "https://site-a.example/ann", seedingTime = 500L * 3600L, ratio = 0.5)
        assertEquals(HRGuardEngine.HRStateKind.AT_RISK, HRGuardEngine.evaluate(lowRatioLongTime, HRGuardEngine.buildIndex(listOf(ratioOnlyAll))).state)

        val highRatioShortTime = makeTorrent(tracker = "https://site-a.example/ann", seedingTime = 60L, ratio = 1.2)
        val evalRatioAll = HRGuardEngine.evaluate(highRatioShortTime, HRGuardEngine.buildIndex(listOf(ratioOnlyAll)))
        assertEquals(HRGuardEngine.HRStateKind.SATISFIED, evalRatioAll.state)
        assertTrue(evalRatioAll.satisfiedByRatio)
        assertFalse(evalRatioAll.satisfiedByTime)

        // Negative values + both <= 0
        val emptyReq = SiteHRRule(
            id = "zero",
            trackerDomain = "site-a.example",
            displayName = "None",
            minSeedingHours = -10.0,
            minRatio = -1.0
        )
        val negTorrent = makeTorrent(tracker = "https://site-a.example/ann", seedingTime = -50L, ratio = -1.0, downloaded = 100L)
        val evalZero = HRGuardEngine.evaluate(negTorrent, HRGuardEngine.buildIndex(listOf(emptyReq)))
        assertEquals(HRGuardEngine.HRStateKind.SATISFIED, evalZero.state)
        assertEquals(0L, evalZero.seedingSeconds)
        assertEquals(0.0, evalZero.currentRatio, 1e-6)
    }

    @Test
    fun testHRDeleteRiskSummaryAndTemplates() {
        val rules = listOf(
            SiteHRRule(
                id = "r1",
                trackerDomain = "site-a.example",
                displayName = "Alpha PT",
                minSeedingHours = 72.0,
                minRatio = 1.0
            ),
            SiteHRRule(
                id = "r2",
                trackerDomain = "*",
                displayName = "全局保种",
                minSeedingHours = 48.0,
                minRatio = 1.0
            )
        )

        val risk1 = makeTorrent(hash = "1", tracker = "https://site-a.example/ann", seedingTime = 12L * 3600L, ratio = 0.2) // 60h left
        val risk2 = makeTorrent(hash = "2", tracker = "https://site-b.example/ann", seedingTime = 24L * 3600L, ratio = 0.3) // 24h left (wildcard)
        val safe = makeTorrent(hash = "3", tracker = "https://site-a.example/ann", seedingTime = 80L * 3600L, ratio = 0.1) // satisfied
        val untracked = makeTorrent(hash = "4", tracker = "https://site-a.example/ann", downloaded = 0L, progress = 0.0, seedingTime = 0L)

        val summary = HRGuardEngine.summarizeDeleteRisk(listOf(risk1, risk2, safe, untracked), rules)
        assertTrue(summary.hasRisk)
        assertEquals(2, summary.atRiskCount)
        assertEquals(listOf("1", "2"), summary.atRiskTorrents.map { it.hash })
        assertEquals(60L * 3600L, summary.maxRemainingSeconds)
        assertEquals(listOf("Alpha PT", "site-b.example"), summary.affectedSites)

        val safeOnly = HRGuardEngine.summarizeDeleteRisk(listOf(safe, untracked), rules)
        assertFalse(safeOnly.hasRisk)
        assertEquals(0, safeOnly.atRiskCount)

        // Templates: 5 neutral templates, no hardcoded real site domains
        assertEquals(5, HRGuardEngine.templates.size)
        assertTrue(HRGuardEngine.templates.all { it.minSeedingHours > 0.0 && it.minRatio > 0.0 })
        assertTrue(HRGuardEngine.templates.any { it.satisfyMode == HRSatisfyMode.ALL })
    }

    // -------------------------------------------------------------------------
    // SavedViewEngine tests
    // -------------------------------------------------------------------------

    @Test
    fun testBuiltInViewsContract() {
        val ids = SavedViewEngine.builtInViews.map { it.id }
        assertEquals(
            listOf(
                "builtin_hr_risk",
                "builtin_stale_30d",
                "builtin_low_ratio",
                "builtin_large_50g",
                "builtin_rare_seeds"
            ),
            ids
        )
        assertEquals(HRFilterMode.AT_RISK, SavedViewEngine.builtInViews[0].preset.hrFilterMode)
        assertEquals(30, SavedViewEngine.builtInViews[1].preset.inactiveDaysMin)
        assertEquals(1.0, SavedViewEngine.builtInViews[2].preset.maxRatio!!, 1e-6)
        assertEquals(50L * 1024L * 1024L * 1024L, SavedViewEngine.builtInViews[3].preset.minSizeBytes)
        assertEquals(3, SavedViewEngine.builtInViews[4].preset.maxSeeders)
        assertEquals(StatusTabKey.SEEDING.rawValue, SavedViewEngine.builtInViews[4].preset.statusKey)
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
    fun testMatchesNumericCriteriaRatioSizeSeedersAndHR() {
        val gib = 1024L * 1024L * 1024L
        val hrIndex = HRGuardEngine.buildIndex(
            listOf(
                SiteHRRule(
                    id = "r1",
                    trackerDomain = "site-a.example",
                    displayName = "Site A",
                    minSeedingHours = 72.0,
                    minRatio = 1.0
                )
            )
        )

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

        // HR filter mode
        assertTrue(SavedViewEngine.matchesNumericCriteria(t, NumericFilterCriteria(hrFilterMode = HRFilterMode.AT_RISK), hrIndex = hrIndex))
        assertFalse(SavedViewEngine.matchesNumericCriteria(t, NumericFilterCriteria(hrFilterMode = HRFilterMode.SATISFIED), hrIndex = hrIndex))
        val satisfiedT = t.copy(seedingTime = 80L * 3600L)
        assertTrue(SavedViewEngine.matchesNumericCriteria(satisfiedT, NumericFilterCriteria(hrFilterMode = HRFilterMode.SATISFIED), hrIndex = hrIndex))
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
                maxSeeders = 5,
                hrFilterMode = HRFilterMode.AT_RISK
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

        // findPresetById locates both built-in and custom presets
        assertNotNull(SavedViewEngine.findPresetById("builtin_hr_risk", listOf(preset)))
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

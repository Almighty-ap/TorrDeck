package io.github.almightymutsum1.torrdeck.e2e

import io.github.almightymutsum1.torrdeck.core.engine.AppLogger
import io.github.almightymutsum1.torrdeck.core.engine.CrossSeedIndex
import io.github.almightymutsum1.torrdeck.core.engine.FacetKind
import io.github.almightymutsum1.torrdeck.core.engine.ServerDragLayoutSlot
import io.github.almightymutsum1.torrdeck.core.engine.TorrentEngine
import io.github.almightymutsum1.torrdeck.core.engine.TorrentLinkDetector
import io.github.almightymutsum1.torrdeck.core.engine.TorrentRowGesturePolicy
import io.github.almightymutsum1.torrdeck.core.engine.TorrentRowGestureStateMachine
import io.github.almightymutsum1.torrdeck.core.engine.TrackerDiagnosticsEngine
import io.github.almightymutsum1.torrdeck.core.engine.TrackerIssueCategory
import io.github.almightymutsum1.torrdeck.core.engine.TrackerRewriteMode
import io.github.almightymutsum1.torrdeck.core.engine.TrackerRewriteRule
import io.github.almightymutsum1.torrdeck.core.engine.TrackerScanMode
import io.github.almightymutsum1.torrdeck.core.engine.TrackerSchemePreference
import io.github.almightymutsum1.torrdeck.core.model.SpeedSample
import io.github.almightymutsum1.torrdeck.core.model.StatusTabKey
import io.github.almightymutsum1.torrdeck.core.model.TorrentFilterState
import io.github.almightymutsum1.torrdeck.core.model.TorrentSortField
import io.github.almightymutsum1.torrdeck.core.model.TorrentTracker
import io.github.almightymutsum1.torrdeck.core.model.TorrentUnifiedState
import io.github.almightymutsum1.torrdeck.e2e.harness.ComposeE2ERule.makeTorrent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class CoreEnginesParityE2ETest {

    @Test
    fun f04_t1_01_crossSeedIndexMatchesByContentPathNameSizeAndSavePathName() {
        val srvA = "srv-a"
        val srvB = "srv-b"

        val base = makeTorrent(serverID = srvA, hash = "h1", name = "Movie.mkv", size = 5000L, savePath = "/dl1", contentPath = "/dl1/Movie.mkv")
        val sameContent = makeTorrent(serverID = srvA, hash = "h2", name = "Alias.mkv", size = 9999L, savePath = "/dl2", contentPath = "/dl1/Movie.mkv")
        val sameNameSize = makeTorrent(serverID = srvA, hash = "h3", name = "Movie.mkv", size = 5000L, savePath = "/dl3", contentPath = "/dl3/Movie.mkv")
        val sameSaveName = makeTorrent(serverID = srvA, hash = "h4", name = "Movie.mkv", size = 0L, savePath = "/dl1", contentPath = "")
        val otherServer = makeTorrent(serverID = srvB, hash = "h5", name = "Movie.mkv", size = 5000L, savePath = "/dl1", contentPath = "/dl1/Movie.mkv")

        val index = CrossSeedIndex(listOf(base, sameContent, sameNameSize, sameSaveName, otherServer))
        val matches = index.findCrossSeeds(listOf(base))
        val matchMap = matches.associate { it.torrent.hash to it.matchReason }

        assertEquals(setOf("h2", "h3", "h4"), matchMap.keys)
        assertEquals("相同内容路径", matchMap["h2"])
        assertEquals("相同名称与体积", matchMap["h3"])
        assertEquals("相同名称与体积", matchMap["h4"])
        assertFalse(matchMap.containsKey("h5"))
    }

    @Test
    fun f04_t1_02_torrentFilterAndSort15FieldsWithCrossCalc() {
        val t1 = makeTorrent(
            serverID = "s1", hash = "h1", name = "Alpha.1080p",
            size = 200L * 1024 * 1024, state = TorrentUnifiedState.DOWNLOADING,
            category = "Movies", tags = listOf("4K"), tracker = "https://site-a.org/announce",
            dlSpeed = 500L, upSpeed = 100L, ratio = 0.5, eta = 300L, addedOn = 100L, lastActivity = 500L,
            numSeeds = 5, numLeechs = 2, downloaded = 100L, uploaded = 50L
        )
        val t2 = makeTorrent(
            serverID = "s1", hash = "h2", name = "Beta.720p",
            size = 800L * 1024 * 1024, state = TorrentUnifiedState.UPLOADING,
            category = "TV", tags = listOf("HDR"), tracker = "https://site-b.org/announce",
            dlSpeed = 0L, upSpeed = 900L, ratio = 3.2, eta = 0L, addedOn = 200L, lastActivity = 900L,
            numSeeds = 20, numLeechs = 1, downloaded = 800L, uploaded = 2560L
        )
        val t3 = makeTorrent(
            serverID = "s1", hash = "h3", name = "Gamma.Error",
            size = 500L * 1024 * 1024, state = TorrentUnifiedState.ERROR,
            category = "Movies", tags = listOf("4K"), tracker = "https://site-a.org/announce",
            errorString = "Unregistered torrent", addedOn = 150L, lastActivity = 200L
        )
        val pool = listOf(t1, t2, t3)

        val filter = TorrentFilterState(
            selectedCategories = setOf("Movies"),
            selectedTags = setOf("4K"),
            minSizeMB = 150.0,
            maxSizeMB = 600.0,
            onlyTrackerIssues = true
        )
        val filtered = TorrentEngine.filter(pool, searchText = "Gamma", statusTab = StatusTabKey.ALL, filterState = filter)
        assertEquals(listOf("h3"), filtered.map { it.hash })

        val crossOnPool = TorrentEngine.facetPool(pool, FacetKind.STATUS, filter, crossCalculation = true)
        val crossOffPool = TorrentEngine.facetPool(pool, FacetKind.STATUS, filter, crossCalculation = false)
        assertEquals(1, crossOnPool.size)
        assertEquals(3, crossOffPool.size)

        for (field in TorrentSortField.entries) {
            val asc = TorrentEngine.sort(pool, field, descending = false)
            val desc = TorrentEngine.sort(pool, field, descending = true)
            assertEquals(3, asc.size)
            assertEquals(3, desc.size)
        }
    }

    @Test
    fun f04_t1_03_trackerDiagnosticsClassifiesAll7CategoriesAndRewritesUrls() {
        assertEquals(TrackerIssueCategory.UNREGISTERED, TrackerDiagnosticsEngine.classifyMessage("Unregistered torrent", TorrentUnifiedState.STALLED_UP))
        assertEquals(TrackerIssueCategory.PASSKEY_AUTH, TrackerDiagnosticsEngine.classifyMessage("Invalid passkey", TorrentUnifiedState.STALLED_UP))
        assertEquals(TrackerIssueCategory.TIMEOUT, TrackerDiagnosticsEngine.classifyMessage("Operation timed out", TorrentUnifiedState.STALLED_UP))
        assertEquals(TrackerIssueCategory.CONNECTION_REFUSED, TrackerDiagnosticsEngine.classifyMessage("Connection refused", TorrentUnifiedState.STALLED_UP))
        assertEquals(TrackerIssueCategory.CLIENT_OR_LIMIT, TrackerDiagnosticsEngine.classifyMessage("Rate limit 429", TorrentUnifiedState.STALLED_UP))
        assertEquals(TrackerIssueCategory.LOCAL_ERROR, TrackerDiagnosticsEngine.classifyMessage("No space left on device", TorrentUnifiedState.ERROR))
        assertEquals(TrackerIssueCategory.OTHER_ERROR, TrackerDiagnosticsEngine.classifyMessage("Something unusual", TorrentUnifiedState.STALLED_UP))

        assertEquals(listOf(0, 1, 2, 3, 4, 5, 6), listOf(
            TrackerIssueCategory.UNREGISTERED.severityRank,
            TrackerIssueCategory.PASSKEY_AUTH.severityRank,
            TrackerIssueCategory.LOCAL_ERROR.severityRank,
            TrackerIssueCategory.CONNECTION_REFUSED.severityRank,
            TrackerIssueCategory.TIMEOUT.severityRank,
            TrackerIssueCategory.CLIENT_OR_LIMIT.severityRank,
            TrackerIssueCategory.OTHER_ERROR.severityRank
        ))

        val queryUrl = "http://old.pt.org:8080/announce?passkey=1234567890abcdef&https=1"
        val hostRewritten = TrackerDiagnosticsEngine.rewriteTrackerURL(
            queryUrl,
            TrackerRewriteRule(mode = TrackerRewriteMode.REPLACE_HOST, oldHost = "old.pt.org", newHost = "new.pt.org", schemePreference = TrackerSchemePreference.HTTPS)
        )
        assertEquals("https://new.pt.org:8080/announce?passkey=1234567890abcdef&https=1", hostRewritten)

        val keyRewritten = TrackerDiagnosticsEngine.rewriteTrackerURL(
            queryUrl,
            TrackerRewriteRule(mode = TrackerRewriteMode.REPLACE_PASSKEY, newPasskey = "NEWKEY1234567890")
        )
        assertEquals("http://old.pt.org:8080/announce?passkey=NEWKEY1234567890&https=1", keyRewritten)

        val subRewritten = TrackerDiagnosticsEngine.rewriteTrackerURL(
            queryUrl,
            TrackerRewriteRule(mode = TrackerRewriteMode.REPLACE_SUBSTRING, findText = "announce", replaceText = "announce_v2")
        )
        assertEquals("http://old.pt.org:8080/announce_v2?passkey=1234567890abcdef&https=1", subRewritten)

        val redacted = TrackerDiagnosticsEngine.redactTrackerURL(queryUrl)
        assertTrue(redacted.contains("passkey=123***ef"))
        assertTrue(redacted.contains("https=1"))
        assertFalse(redacted.contains("1234567890abcdef"))
    }

    @Test
    fun f04_t1_04_torrentRowGestureStateMachineTapLongPressSwipeFlows() {
        val m = TorrentRowGestureStateMachine()

        // Short tap -> OpenDetail
        m.begin(at = 0.0, isRowOpened = false, hasAnyOpenSwipe = false, isListScrolling = false)
        assertEquals(TorrentRowGestureStateMachine.EndAction.OpenDetail, m.end(dx = 1.0, dy = 1.0, predictedDx = 0.0, at = 0.1))

        // Hold >= 0.35s -> EnterMultiSelect
        m.begin(at = 0.0, isRowOpened = false, hasAnyOpenSwipe = false, isListScrolling = false)
        assertTrue(m.armLongPressIfEligible(at = 0.40))
        assertEquals(TorrentRowGestureStateMachine.EndAction.EnterMultiSelect, m.end(dx = 0.0, dy = 0.0, predictedDx = 0.0, at = 0.45))

        // Left swipe -> SettleSwipe(shouldOpen=true)
        m.begin(at = 0.0, isRowOpened = false, hasAnyOpenSwipe = false, isListScrolling = false)
        val move = m.update(dx = -60.0, dy = 2.0, at = 0.12)
        assertTrue(move.isHorizontalSwipe)
        assertEquals(TorrentRowGestureStateMachine.EndAction.SettleSwipe(shouldOpen = true), m.end(dx = -60.0, dy = 2.0, predictedDx = -70.0, at = 0.15))

        // Multi-select tap -> ToggleSelection
        m.begin(at = 0.0, isRowOpened = false, hasAnyOpenSwipe = false, isListScrolling = false, isMultiSelectMode = true)
        assertEquals(TorrentRowGestureStateMachine.EndAction.ToggleSelection, m.end(dx = 0.0, dy = 0.0, predictedDx = 0.0, at = 0.08))
    }

    @Test
    fun f04_t1_05_serverDragReorderEvaluatorUnequalHeightsAndMultiStep() {
        val slots = listOf(
            ServerDragLayoutSlot("A", 0.0, 80.0),
            ServerDragLayoutSlot("B", 92.0, 100.0),
            ServerDragLayoutSlot("C", 204.0, 90.0)
        )
        val step1 = TorrentEngine.evaluateServerDragReorder(slots, draggingID = "A", desiredMidY = 145.0, spacing = 12.0)!!
        assertEquals(listOf("B", "A", "C"), step1.updatedSlots.map { it.id })
        assertEquals(152.0, step1.predictedMidY, 0.001)
        assertNull(TorrentEngine.evaluateServerDragReorder(step1.updatedSlots, draggingID = "A", desiredMidY = 145.0, spacing = 12.0))

        val jumpDown = TorrentEngine.evaluateServerDragReorder(slots, draggingID = "A", desiredMidY = 260.0, spacing = 12.0)!!
        assertEquals(listOf("B", "C", "A"), jumpDown.updatedSlots.map { it.id })
        assertEquals(254.0, jumpDown.predictedMidY, 0.001)

        val jumpBack = TorrentEngine.evaluateServerDragReorder(jumpDown.updatedSlots, draggingID = "A", desiredMidY = 45.0, spacing = 12.0)!!
        assertEquals(listOf("A", "B", "C"), jumpBack.updatedSlots.map { it.id })
        assertEquals(40.0, jumpBack.predictedMidY, 0.001)
    }

    @Test
    fun f04_t2_01_linkDetectorBoundary65536CharsAndFalsePositiveGuards() {
        assertNull(TorrentLinkDetector.detect(""))
        assertNull(TorrentLinkDetector.detect("   "))
        assertNull(TorrentLinkDetector.detect("x".repeat(65_537)))
        assertNull(TorrentLinkDetector.detect("550e8400-e29b-41d4-a716-446655440000"))
        assertNull(TorrentLinkDetector.detect("1234567890123456789012345678901234567890"))
        assertNull(TorrentLinkDetector.detect("a".repeat(40)))
        assertNull(TorrentLinkDetector.detect("ABCDEFGHIJKLMNOPQRSTUVWXYZABCDEF")) // all-letter 32-char Base32

        val valid = """
            magnet:?xt=urn:btih:aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa
            0123456789abcdef0123456789abcdef01234567
            MFZWIZLTOQ2W23DPN5ZG43LFOJ2GS3TM
            https://tracker.org/sample.torrent
        """.trimIndent()
        val parsed = TorrentLinkDetector.detect(valid)
        assertNotNull(parsed)
        assertEquals(4, parsed!!.normalizedLinks.size)
        assertEquals(parsed.digest, TorrentLinkDetector.detect(valid)!!.digest)
    }

    @Test
    fun f04_t2_02_speedHistoryCoalesceGapResetAnd60SampleCap() {
        val base = Instant.ofEpochSecond(1_760_000_000L)
        var history = emptyList<SpeedSample>()
        for (i in 0 until 65) {
            history = TorrentEngine.recordSpeedSample(
                SpeedSample(id = "s$i", timestamp = base.plusSeconds(i * 3L), downloadSpeed = i * 100L, uploadSpeed = i * 50L),
                history = history,
                pollingInterval = 3.0,
                maxSamples = 60
            )
        }
        assertEquals(60, history.size)

        // Negative speed clamped to 0
        val latestTs = history.last().timestamp
        val negSample = SpeedSample(id = "neg", timestamp = latestTs.plusSeconds(3), downloadSpeed = -50L, uploadSpeed = 100L)
        history = TorrentEngine.recordSpeedSample(negSample, history, pollingInterval = 3.0, maxSamples = 60)
        assertEquals(0L, history.last().downloadSpeed)

        // Out-of-order ignored (within 5s skew window of negSample so negSample is not pruned as future)
        val outOfOrder = SpeedSample(id = "old", timestamp = negSample.timestamp.minusSeconds(2), downloadSpeed = 999L, uploadSpeed = 999L)
        history = TorrentEngine.recordSpeedSample(outOfOrder, history, pollingInterval = 3.0, maxSamples = 60)
        assertEquals("neg", history.last().id)

        // Rapid sample (< 0.8s) coalesces while preserving earlier id
        val rapid = SpeedSample(id = "rapid", timestamp = negSample.timestamp.plusMillis(300), downloadSpeed = 777L, uploadSpeed = 888L)
        history = TorrentEngine.recordSpeedSample(rapid, history, pollingInterval = 3.0, maxSamples = 60)
        assertEquals("neg", history.last().id)
        assertEquals(777L, history.last().downloadSpeed)

        // > 90s gap resets pre-gap history
        val postGap = SpeedSample(id = "postGap", timestamp = rapid.timestamp.plusSeconds(120), downloadSpeed = 500L, uploadSpeed = 600L)
        history = TorrentEngine.recordSpeedSample(postGap, history, pollingInterval = 3.0, maxSamples = 60)
        assertEquals(1, history.size)
        assertEquals("postGap", history.single().id)
    }

    @Test
    fun f04_t2_03_appLoggerCapsAt500NewestFirstAndRedactsSecrets() {
        val logger = AppLogger(maxEntries = 500)
        for (i in 1..550) {
            logger.info("Loop", "entry-$i")
        }
        assertEquals(500, logger.entries.size)
        assertEquals("entry-550", logger.entries.first().message)
        assertEquals("entry-51", logger.entries.last().message)

        logger.clear()
        logger.error("Net", "Fail https://tr.org/announce?passkey=secret123456789 Authorization: Bearer tok999999")
        val msg = logger.entries.first().message
        assertFalse(msg.contains("secret123456789"))
        assertFalse(msg.contains("tok999999"))
        assertTrue(msg.contains("passkey=sec***89"))
        val text = logger.formattedText()
        assertFalse(text.contains("secret123456789"))
        assertFalse(text.contains("tok999999"))
    }

    @Test
    fun f04_t2_04_gestureStateMachineBoundaryRightSwipeDiagonalAndScrolling() {
        val m = TorrentRowGestureStateMachine()

        // Right swipe on closed row -> VERTICAL_OR_IGNORED
        m.begin(at = 0.0, isRowOpened = false, hasAnyOpenSwipe = false, isListScrolling = false)
        val rightMove = m.update(dx = 20.0, dy = 0.0, at = 0.1)
        assertFalse(rightMove.isHorizontalSwipe)
        assertEquals(TorrentRowGestureStateMachine.Phase.VERTICAL_OR_IGNORED, m.phase)

        // Diagonal (-11, 11) -> VERTICAL_OR_IGNORED (since 11 <= 11 * 1.15)
        m.begin(at = 0.0, isRowOpened = false, hasAnyOpenSwipe = false, isListScrolling = false)
        val diagMove = m.update(dx = -11.0, dy = 11.0, at = 0.1)
        assertFalse(diagMove.isHorizontalSwipe)
        assertEquals(TorrentRowGestureStateMachine.Phase.VERTICAL_OR_IGNORED, m.phase)

        // Touch down while scrolling -> EndAction.None
        m.begin(at = 0.0, isRowOpened = false, hasAnyOpenSwipe = false, isListScrolling = true)
        assertEquals(TorrentRowGestureStateMachine.EndAction.None, m.end(dx = 0.0, dy = 0.0, predictedDx = 0.0, at = 0.1))

        // Over-drag -200 damped by 0.25 and clamped at -105dp (-84 * 1.25)
        m.begin(at = 0.0, isRowOpened = false, hasAnyOpenSwipe = false, isListScrolling = false)
        val overMove = m.update(dx = -200.0, dy = 0.0, at = 0.1)
        assertTrue(overMove.isHorizontalSwipe)
        val expectedClamp = -TorrentRowGesturePolicy.actionWidth * (1.0 + TorrentRowGesturePolicy.overshootFactor)
        assertEquals(-105.0, expectedClamp, 0.001)
        assertEquals(-105.0, overMove.liveOffset!!, 0.001)
    }

    @Test
    fun f04_t2_05_diagnosticsFastScan350CutoffAndIgnoreMultiTrackerWarnings() {
        val smallPool = (1..201).map { i ->
            makeTorrent(
                serverID = "s1", hash = "h$i", name = "T$i",
                state = if (i == 1) TorrentUnifiedState.PAUSED_UP else TorrentUnifiedState.UPLOADING,
                tracker = "https://site.org/announce"
            )
        }
        val smallSelected = TrackerDiagnosticsEngine.selectScanCandidates(smallPool, TrackerScanMode.SMART_FAST)
        assertEquals(200, smallSelected.size) // non-paused only

        val largePool = (1..360).map { i ->
            makeTorrent(serverID = "s1", hash = "ok$i", name = "OK$i", state = TorrentUnifiedState.UPLOADING, tracker = "https://site.org/announce")
        } + makeTorrent(serverID = "s1", hash = "sus1", name = "Sus1", state = TorrentUnifiedState.STALLED_UP, tracker = "").copy(trackersCount = 1)
        val largeSelected = TrackerDiagnosticsEngine.selectScanCandidates(largePool, TrackerScanMode.SMART_FAST, previouslyAnomalousIDs = setOf("s1::ok5"))
        assertEquals(setOf("ok5", "sus1"), largeSelected.map { it.hash }.toSet())

        val multi = makeTorrent(serverID = "s1", hash = "m1", name = "Multi", state = TorrentUnifiedState.UPLOADING)
        val trackers = listOf(
            TorrentTracker(null, "https://ok.org/ann", 2, 0, 2, 5, 0, 2, ""),
            TorrentTracker(null, "https://bad.org/ann", 4, 1, 0, 0, 0, 0, "Connection timed out")
        )
        val summaryIgnored = TrackerDiagnosticsEngine.buildSummary(
            mode = TrackerScanMode.FULL_DEEP,
            allTorrentsInScope = listOf(multi),
            scannedTorrentIDs = setOf(multi.id),
            trackersByTorrentID = mapOf(multi.id to trackers),
            serverNamesByID = mapOf("s1" to "QB"),
            allTorrentsPool = listOf(multi),
            ignoreMultiTrackerWarnings = true
        )
        assertEquals(0, summaryIgnored.warningCount)
        assertEquals(1, summaryIgnored.ignoredWarningCount)
    }
}

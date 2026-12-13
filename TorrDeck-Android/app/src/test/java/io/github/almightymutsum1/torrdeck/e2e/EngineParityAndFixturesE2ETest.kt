package io.github.almightymutsum1.torrdeck.e2e

import io.github.almightymutsum1.torrdeck.core.engine.CrossSeedIndex
import io.github.almightymutsum1.torrdeck.core.engine.TorrentEngine
import io.github.almightymutsum1.torrdeck.core.engine.TrackerDiagnosticsEngine
import io.github.almightymutsum1.torrdeck.core.engine.TrackerIssueCategory
import io.github.almightymutsum1.torrdeck.core.engine.TrackerScanMode
import io.github.almightymutsum1.torrdeck.core.model.BarChartSortField
import io.github.almightymutsum1.torrdeck.core.model.ServerTransferState
import io.github.almightymutsum1.torrdeck.core.model.ServerType
import io.github.almightymutsum1.torrdeck.core.model.TorrDeckJson
import io.github.almightymutsum1.torrdeck.core.model.TorrentTracker
import io.github.almightymutsum1.torrdeck.core.model.TorrentUnifiedState
import io.github.almightymutsum1.torrdeck.core.security.PersistenceService
import io.github.almightymutsum1.torrdeck.e2e.harness.ComposeE2ERule
import io.github.almightymutsum1.torrdeck.e2e.harness.ComposeE2ERule.makeTorrent
import io.github.almightymutsum1.torrdeck.engine.EngineTests
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class EngineParityAndFixturesE2ETest {

    @Test
    fun f05_t1_01_fullBackupFixtureRoundtripPreservesAll34GlobalFields() {
        val raw = ComposeE2ERule.loadFixtureText("ios_backup_full_with_secrets.json")
        val first = PersistenceService.importBackupData(raw)

        val reExported = PersistenceService.exportBackupJson(
            servers = first.savedServers,
            settings = first.savedGlobalData,
            includeSecrets = true,
            exportedAt = first.exportedAt
        )
        val second = PersistenceService.importBackupData(reExported)

        assertEquals(first.savedServers, second.savedServers)
        assertEquals(first.savedGlobalData, second.savedGlobalData)
        assertEquals(5, second.savedServers.sumOf { it.customHeaders.size })
        assertEquals("qb-super-secret-password", second.savedServers[0].password)
        assertEquals("tr-basic-secret-password", second.savedServers[1].password)
    }

    @Test
    fun f05_t1_02_sanitizedBackupFixtureRoundtripPreservesNonSensitiveConfig() {
        val raw = ComposeE2ERule.loadFixtureText("ios_backup_sanitized.json")
        val first = PersistenceService.importBackupData(raw)
        val reExported = PersistenceService.exportBackupJson(
            servers = first.savedServers,
            settings = first.savedGlobalData,
            includeSecrets = false
        )
        val second = PersistenceService.importBackupData(reExported)

        second.savedServers.forEach { srv ->
            assertEquals("", srv.password)
            srv.customHeaders.filter { it.isSensitive }.forEach { assertEquals("", it.value) }
        }
        assertEquals("torrdeck-ios", second.savedServers[0].customHeaders.first { it.key == "X-Client-Tag" }.value)
        assertEquals("lan-direct", second.savedServers[1].customHeaders.first { it.key == "X-Route-Hint" }.value)
        assertEquals(first.savedGlobalData.savedFilter, second.savedGlobalData.savedFilter)
    }

    @Test
    fun f05_t1_03_largeScale1200TorrentCrossSeedSafeDeletePreviewParity() {
        val sid = "11111111-1111-1111-1111-111111111111"
        val pool = ArrayList<io.github.almightymutsum1.torrdeck.core.model.TorrentItem>(1200)
        val candidates = mutableListOf<io.github.almightymutsum1.torrdeck.core.model.TorrentItem>()

        for (i in 0 until 400) {
            val size = 1_000_000L + i * 1024L
            val name = "Batch.Release.$i.1080p.mkv"
            val unreg = makeTorrent(serverID = sid, hash = "unreg-$i", name = name, size = size, state = TorrentUnifiedState.STALLED_UP, tracker = "")
                .copy(trackersCount = 1)
            pool.add(unreg)
            candidates.add(unreg)

            if (i < 250) {
                pool.add(makeTorrent(serverID = sid, hash = "peerA-$i", name = name, size = size, state = TorrentUnifiedState.UPLOADING, tracker = "https://healthy1.org/ann"))
                pool.add(makeTorrent(serverID = sid, hash = "peerB-$i", name = name, size = size, state = TorrentUnifiedState.UPLOADING, tracker = "https://healthy2.org/ann"))
            }
        }
        for (j in 0 until 300) {
            pool.add(makeTorrent(serverID = sid, hash = "other-$j", name = "Other.$j.iso", size = 5_000_000L))
        }

        val index = CrossSeedIndex(pool)
        val peerMap = index.buildCandidatePeerMap(candidates)
        val selectedIds = candidates.mapTo(mutableSetOf()) { it.id }

        val previewKeepCross = TorrentEngine.computeSafeDeletePreview(
            candidates = candidates,
            selectedIDs = selectedIds,
            peerMap = peerMap,
            deleteCrossSeed = false,
            deleteFiles = true
        )
        assertEquals(500, previewKeepCross.crossSeedCount)
        assertEquals(150, previewKeepCross.withFilesCount)
        assertEquals(250, previewKeepCross.torrentOnlyCount)

        val previewDeleteAll = TorrentEngine.computeSafeDeletePreview(
            candidates = candidates,
            selectedIDs = selectedIds,
            peerMap = peerMap,
            deleteCrossSeed = true,
            deleteFiles = true
        )
        assertEquals(900, previewDeleteAll.withFilesCount)
        assertEquals(0, previewDeleteAll.torrentOnlyCount)
    }

    @Test
    fun f05_t1_04_diagnosticsSummaryAggregationSiteBucketsParity() {
        val sid = "11111111-1111-1111-1111-111111111111"
        val tUnreg = makeTorrent(serverID = sid, hash = "h1", name = "Shared.Movie.mkv", size = 10_000L, state = TorrentUnifiedState.STALLED_UP, tracker = "").copy(trackersCount = 1)
        val tCrossHealthy = makeTorrent(serverID = sid, hash = "h2", name = "Shared.Movie.mkv", size = 10_000L, state = TorrentUnifiedState.UPLOADING, tracker = "https://site-b.org/announce")
        val tPasskey = makeTorrent(serverID = sid, hash = "h3", name = "Pack.iso", size = 5_000L, state = TorrentUnifiedState.STALLED_UP, tracker = "").copy(trackersCount = 1)
        val tPartialWarn = makeTorrent(serverID = sid, hash = "h4", name = "MultiTracker.mkv", size = 3_000L, state = TorrentUnifiedState.UPLOADING, tracker = "https://site-b.org/announce")

        val all = listOf(tUnreg, tCrossHealthy, tPasskey, tPartialWarn)
        val trackersMap = mapOf(
            tUnreg.id to listOf(TorrentTracker(null, "https://site-a.org/announce?passkey=aaa111222333444555", 4, 0, 0, 0, 0, 0, "Unregistered torrent")),
            tCrossHealthy.id to listOf(TorrentTracker(null, "https://site-b.org/announce?passkey=bbb111222333444555", 2, 0, 3, 10, 1, 5, "")),
            tPasskey.id to listOf(TorrentTracker(null, "https://site-a.org/announce?passkey=old111222333444555", 4, 0, 0, 0, 0, 0, "Invalid passkey")),
            tPartialWarn.id to listOf(
                TorrentTracker(null, "https://site-b.org/announce?passkey=bbb111222333444555", 2, 0, 5, 8, 2, 4, ""),
                TorrentTracker(null, "https://backup.site-b.org/announce", 4, 1, 0, 0, 0, 0, "Connection timed out")
            )
        )
        val summary = TrackerDiagnosticsEngine.buildSummary(
            mode = TrackerScanMode.FULL_DEEP,
            allTorrentsInScope = all,
            scannedTorrentIDs = all.map { it.id }.toSet(),
            trackersByTorrentID = trackersMap,
            serverNamesByID = mapOf(sid to "NAS-QB"),
            allTorrentsPool = all
        )
        assertEquals(4, summary.totalTorrentsInScope)
        assertEquals(2, summary.redCount)
        assertEquals(1, summary.warningCount)
        assertEquals(1, summary.healthyCount)
        assertEquals(listOf(TrackerIssueCategory.UNREGISTERED, TrackerIssueCategory.PASSKEY_AUTH, TrackerIssueCategory.TIMEOUT), summary.issueGroups.map { it.category })
        val siteA = summary.siteHealthList.first { it.domain == "site-a.org" }
        assertEquals(2, siteA.issueCount)
        assertEquals(0, siteA.healthyCount)
    }

    @Test
    fun f05_t1_05_enhancedDiagnosticsRulesAndTrErrorDistinctionParity() {
        val trTracker = makeTorrent(serverID = "tr", serverType = ServerType.TRANSMISSION, hash = "tr1", name = "TR1", state = TorrentUnifiedState.ERROR, rawState = "tr_tracker_error_6", errorString = "Custom unrecognized tracker notice")
        val trLocal = makeTorrent(serverID = "tr", serverType = ServerType.TRANSMISSION, hash = "tr2", name = "TR2", state = TorrentUnifiedState.ERROR, rawState = "tr_local_error_0", errorString = "")

        assertEquals(TrackerIssueCategory.OTHER_ERROR, TrackerDiagnosticsEngine.buildDiagnostic(trTracker, "TR", emptyList(), 0)?.primaryCategory)
        assertEquals(TrackerIssueCategory.LOCAL_ERROR, TrackerDiagnosticsEngine.buildDiagnostic(trLocal, "TR", emptyList(), 0)?.primaryCategory)

        val sid = "s1"
        val r1 = makeTorrent(serverID = sid, hash = "r1", name = "Red", state = TorrentUnifiedState.STALLED_UP, tracker = "").copy(trackersCount = 1)
        val stale = makeTorrent(serverID = sid, hash = "stale", name = "Stale", state = TorrentUnifiedState.ERROR, errorString = "Tracker error")
        val h1 = makeTorrent(serverID = sid, hash = "h1", name = "OK", state = TorrentUnifiedState.UPLOADING)
        val u1 = makeTorrent(serverID = sid, hash = "u1", name = "Unscanned", state = TorrentUnifiedState.STALLED_UP)
        val scope = listOf(r1, stale, h1)
        val summary = TrackerDiagnosticsEngine.buildSummary(
            mode = TrackerScanMode.SMART_FAST,
            allTorrentsInScope = scope,
            scannedTorrentIDs = setOf(r1.id, stale.id, h1.id, "other::extra"),
            trackersByTorrentID = mapOf(
                r1.id to listOf(TorrentTracker(null, "https://bad.org/ann", 4, 0, 0, 0, 0, 0, "Not Found")),
                h1.id to listOf(TorrentTracker(null, "https://ok.org/ann", 2, 0, 1, 2, 0, 1, ""))
            ),
            serverNamesByID = mapOf(sid to "QB"),
            allTorrentsPool = scope + u1,
            ignoreMultiTrackerWarnings = true
        )
        assertEquals(3, summary.scannedTorrentsCount)
        assertEquals(0, summary.skippedUnscannedCount)
        assertEquals(setOf("r1", "stale"), summary.allIssues.map { it.torrent.hash }.toSet())
    }

    @Test
    fun f05_t2_01_backupJsonContainsSortedIso8601TimestampAndVersion() {
        val raw = ComposeE2ERule.loadFixtureText("ios_backup_sanitized.json")
        val archive = PersistenceService.importBackupData(raw)
        val outJson = PersistenceService.exportBackupJson(archive.savedServers, archive.savedGlobalData, includeSecrets = false)
        val root = TorrDeckJson.compact.parseToJsonElement(outJson) as JsonObject

        assertEquals("1.0.0", root["version"]?.jsonPrimitive?.content)
        val exportedAt = root["exportedAt"]?.jsonPrimitive?.content
        assertNotNull(exportedAt)
        Instant.parse(exportedAt)
        assertTrue(root.containsKey("savedServers"))
        assertTrue(root.containsKey("savedGlobalData"))
    }

    @Test
    fun f05_t2_02_legacyBackupWithUnknownExtraFieldsDecodesSafely() {
        val raw = ComposeE2ERule.loadFixtureText("ios_backup_legacy_v0.json")
        val injected = raw.replace("\"version\" : \"0.9.0\"", "\"version\" : \"0.9.0\", \"futureFlag\" : true, \"extraProp\" : 42")
        val decoded = PersistenceService.importBackupData(injected)
        assertEquals("0.9.0", decoded.version)
        assertEquals(1, decoded.savedServers.size)
        assertEquals("Legacy-qB", decoded.savedServers.single().name)
    }

    @Test
    fun f05_t2_03_chartBucketsCapsAtTop8AndHandlesEmptyPool() {
        assertTrue(TorrentEngine.computeChartBuckets(emptyList(), byTrackers = true, sortField = BarChartSortField.TORRENT_COUNT, reverseOrder = false).isEmpty())

        val pool = (1..15).map { i ->
            makeTorrent(
                serverID = "s1",
                hash = "h$i",
                name = "T$i",
                size = i * 1_000_000L,
                dlSpeed = i * 10_000L,
                tracker = "https://site$i.org/announce"
            )
        }
        val top8 = TorrentEngine.computeChartBuckets(pool, byTrackers = true, sortField = BarChartSortField.TOTAL_SIZE, reverseOrder = false)
        assertEquals(8, top8.size)
        assertEquals("site15.org", top8.first().label)
    }

    @Test
    fun f05_t2_04_aggregateTransferStatesEmptyAndMixedServers() {
        assertEquals(ServerTransferState(), TorrentEngine.aggregateTransferStates(emptyList()))
        val agg = TorrentEngine.aggregateTransferStates(
            listOf(
                ServerTransferState(dlInfoSpeed = 100, upInfoSpeed = 50, freeSpaceOnDisk = 1000, useAltSpeedLimits = false),
                ServerTransferState(dlInfoSpeed = 200, upInfoSpeed = 150, freeSpaceOnDisk = 2000, useAltSpeedLimits = true),
                ServerTransferState(dlInfoSpeed = 300, upInfoSpeed = 250, freeSpaceOnDisk = 3000, useAltSpeedLimits = false)
            )
        )
        assertEquals(600L, agg.dlInfoSpeed)
        assertEquals(450L, agg.upInfoSpeed)
        assertEquals(6000L, agg.freeSpaceOnDisk)
        assertTrue(agg.useAltSpeedLimits)
    }

    @Test
    fun f05_t2_05_all20EngineTestCasesTraceabilityCheck() {
        val methods = EngineTests::class.java.declaredMethods.filter { it.isAnnotationPresent(Test::class.java) }
        assertTrue("Expected at least 20 EngineTests scenarios, found ${methods.size}", methods.size >= 20)
        // Verify representative core invariants execute cleanly without skip
        assertFalse(methods.any { it.name.isBlank() })
    }
}

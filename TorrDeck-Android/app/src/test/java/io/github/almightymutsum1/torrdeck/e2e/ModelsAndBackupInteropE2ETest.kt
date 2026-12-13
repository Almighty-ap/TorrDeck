package io.github.almightymutsum1.torrdeck.e2e

import io.github.almightymutsum1.torrdeck.core.model.BackgroundCropSettings
import io.github.almightymutsum1.torrdeck.core.model.BackgroundImageLayout
import io.github.almightymutsum1.torrdeck.core.model.BackgroundMode
import io.github.almightymutsum1.torrdeck.core.model.FileTreeBuilder
import io.github.almightymutsum1.torrdeck.core.model.Formatters
import io.github.almightymutsum1.torrdeck.core.model.GlobalSettings
import io.github.almightymutsum1.torrdeck.core.model.HeaderScope
import io.github.almightymutsum1.torrdeck.core.model.LayoutSize
import io.github.almightymutsum1.torrdeck.core.model.ServerConfig
import io.github.almightymutsum1.torrdeck.core.model.ServerCustomHeader
import io.github.almightymutsum1.torrdeck.core.model.ServerType
import io.github.almightymutsum1.torrdeck.core.model.TorrDeckJson
import io.github.almightymutsum1.torrdeck.core.model.TorrentFileEntry
import io.github.almightymutsum1.torrdeck.core.model.TorrentItem
import io.github.almightymutsum1.torrdeck.core.model.TorrentUnifiedState
import io.github.almightymutsum1.torrdeck.core.security.PersistenceService
import io.github.almightymutsum1.torrdeck.e2e.harness.ComposeE2ERule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelsAndBackupInteropE2ETest {

    @Test
    fun f02_t1_01_decodeIosFullBackupFixtureLosslessly() {
        val raw = ComposeE2ERule.loadFixtureText("ios_backup_full_with_secrets.json")
        val archive = PersistenceService.importBackupData(raw)

        assertEquals("1.0.0", archive.version)
        assertEquals(2, archive.savedServers.size)
        val srv0 = archive.savedServers[0]
        assertEquals(ServerType.QBITTORRENT, srv0.type)
        assertEquals("qb", srv0.type.rawValue)
        assertTrue(srv0.isDefault)
        assertEquals(3, srv0.customHeaders.size)

        val settings = archive.savedGlobalData
        assertEquals("#30D158", settings.themeAccentHex)
        assertEquals(100.0, settings.savedFilter.minSizeMB, 0.001)
        assertEquals(7, settings.customStatusOrder.size)
    }

    @Test
    fun f02_t1_02_serverConfigNormalizeAndMaskUrlParity() {
        assertEquals("http://192.168.1.10:8080", ServerConfig.normalizeURL(" 192.168.1.10:8080// "))
        assertEquals("https://nas.io:8443", ServerConfig.normalizeURL("https://nas.io:8443/"))
        assertEquals("", ServerConfig.normalizeURL(""))

        assertEquals("https://••••••:8443", ServerConfig.maskedAddress("https://qb.nas.example.com:8443"))
        assertEquals("•••.•••.•••", ServerConfig.maskedAddress("not a valid url :::"))
        assertEquals("•••.•••.•••", ServerConfig.maskedAddress(""))
    }

    @Test
    fun f02_t1_03_torrentUnifiedStateQbV4V5AndTrMapping() {
        assertEquals(TorrentUnifiedState.PAUSED_DL, TorrentUnifiedState.fromQbState("pausedDL"))
        assertEquals(TorrentUnifiedState.PAUSED_DL, TorrentUnifiedState.fromQbState("stoppedDL"))
        assertEquals(TorrentUnifiedState.PAUSED_UP, TorrentUnifiedState.fromQbState("stoppedUP"))
        assertEquals(TorrentUnifiedState.FORCED_UP, TorrentUnifiedState.fromQbState("forcedUP"))
        assertEquals(TorrentUnifiedState.UNKNOWN, TorrentUnifiedState.fromQbState("unknown_xyz"))

        assertEquals(
            TorrentUnifiedState.ERROR,
            TorrentUnifiedState.fromTrStatus(status = 6, isFinished = true, error = 2, isStalled = false, rateDownload = 0, rateUpload = 100)
        )
        assertEquals(
            TorrentUnifiedState.STALLED_DL,
            TorrentUnifiedState.fromTrStatus(status = 4, isFinished = false, error = 0, isStalled = true, rateDownload = 0, rateUpload = 0)
        )
        assertEquals(
            TorrentUnifiedState.UPLOADING,
            TorrentUnifiedState.fromTrStatus(status = 6, isFinished = true, error = 0, isStalled = false, rateDownload = 0, rateUpload = 1024)
        )
        assertEquals(
            TorrentUnifiedState.PAUSED_UP,
            TorrentUnifiedState.fromTrStatus(status = 0, isFinished = true, error = 0, isStalled = false, rateDownload = 0, rateUpload = 0)
        )
    }

    @Test
    fun f02_t1_04_formattersBytesSpeedDurationTimestampVersionParity() {
        assertEquals("0 B", Formatters.bytes(0))
        assertEquals("1.5 KB", Formatters.bytes(1536))
        assertEquals("1.00 MB", Formatters.bytes(1048576))
        assertEquals("0 B/s", Formatters.speed(0))
        assertEquals("1h 1m", Formatters.duration(3665))
        assertEquals("V5.0.3", Formatters.serverVersion("V5.0.3"))
        assertEquals("v4.0.6", Formatters.serverVersion(" 4.0.6\n"))
        assertEquals("", Formatters.serverVersion(""))
        assertTrue(Formatters.timestamp(1_700_000_000L).contains("-"))
    }

    @Test
    fun f02_t1_05_fileTreeBuilderBuildsSortedTreeAndAggregates() {
        val entries = listOf(
            TorrentFileEntry(id = 0, name = "Show/Season1/ep01.mkv", size = 1000L, progress = 1.0, priority = 1, isSeed = true, availability = 1.0),
            TorrentFileEntry(id = 1, name = "Show/Season1/ep02.mkv", size = 2000L, progress = 0.5, priority = 0, isSeed = false, availability = 1.0),
            TorrentFileEntry(id = 2, name = "Show/poster.jpg", size = 500L, progress = 1.0, priority = 6, isSeed = true, availability = 1.0)
        )
        val roots = FileTreeBuilder.buildTree(entries)
        assertEquals(1, roots.size)
        val show = roots[0]
        assertEquals("Show", show.name)
        assertTrue(show.isFolder)
        assertEquals(3500L, show.size)
        assertTrue(show.isPartiallySelected)
        assertFalse(show.isAllSelected)
        assertTrue(show.children[0].isFolder)
        assertFalse(show.children[1].isFolder)
        assertEquals(setOf(0, 1, 2), show.fileIndicesRecursive.toSet())
    }

    @Test
    fun f02_t2_01_legacyV0BackupDecodesMissingKeysAndLegacyEnums() {
        val raw = ComposeE2ERule.loadFixtureText("ios_backup_legacy_v0.json")
        val archive = PersistenceService.importBackupData(raw)

        assertEquals("0.9.0", archive.version)
        assertEquals(BackgroundMode.DEFAULT_GLASS, archive.savedGlobalData.backgroundMode)
        assertEquals(BackgroundCropSettings(1.0, 0.0, 0.0), archive.savedGlobalData.backgroundCrop)

        val srv = archive.savedServers.single()
        assertEquals("默认分组", srv.group)
        assertEquals("", srv.localURL)
        assertTrue(srv.preferLocalURL)
        assertFalse(srv.allowInvalidTLS)
        assertTrue(srv.customHeaders.isEmpty())
    }

    @Test
    fun f02_t2_02_backgroundModeUnknownRawValueFallsBackToGlass() {
        for (mode in listOf("solid", "future_mode", "default", "")) {
            val json = """{"backgroundMode":"$mode"}"""
            val decoded = TorrDeckJson.compact.decodeFromString<GlobalSettings>(json)
            assertEquals(BackgroundMode.DEFAULT_GLASS, decoded.backgroundMode)
            assertEquals("glass", decoded.backgroundMode.rawValue)
        }
    }

    @Test
    fun f02_t2_03_formattersDurationAndBytesBoundaryValues() {
        assertEquals("∞", Formatters.duration(-1))
        assertEquals("0s", Formatters.duration(0))
        assertFalse(Formatters.duration(8_599_999).equals("∞"))
        assertEquals("∞", Formatters.duration(8_640_000))
        assertEquals("0 B", Formatters.bytes(-500))
        assertEquals("-", Formatters.timestamp(0))
    }

    @Test
    fun f02_t2_04_backgroundImageLayoutClampsScaleAndOffsets() {
        val container = LayoutSize(300.0, 800.0)
        val image = LayoutSize(1920.0, 1080.0)

        val belowMin = BackgroundImageLayout(container, image, BackgroundCropSettings(scale = 0.2, offsetX = 0.0, offsetY = 0.0))
        assertEquals(800.0, belowMin.scaledSize.height, 0.01)
        assertEquals(0.0, belowMin.maxOffset.height, 0.01)

        val aboveMax = BackgroundImageLayout(container, image, BackgroundCropSettings(scale = 9.0, offsetX = -3.0, offsetY = 2.0))
        val maxExpectedH = 800.0 * 4.0
        assertEquals(maxExpectedH, aboveMax.scaledSize.height, 0.01)
        assertEquals(-aboveMax.maxOffset.width, aboveMax.appliedOffset.width, 0.01)
        assertEquals(aboveMax.maxOffset.height, aboveMax.appliedOffset.height, 0.01)
    }

    @Test
    fun f02_t2_05_transmissionAuthConflictAndEmptyExtractTrackerDomain() {
        val srv = ServerConfig.create(
            name = "TR",
            url = "https://tr.example.com",
            username = "truser",
            password = "pw",
            type = ServerType.TRANSMISSION,
            customHeaders = listOf(
                ServerCustomHeader(key = "Authorization", value = "Bearer custom", isSensitive = true, scope = HeaderScope.ALL)
            )
        )
        assertTrue(srv.hasTransmissionAuthConflict)
        assertEquals("无 Tracker", TorrentItem.extractTrackerDomain(""))
        assertEquals("无 Tracker", TorrentItem.extractTrackerDomain("not a url"))
    }
}

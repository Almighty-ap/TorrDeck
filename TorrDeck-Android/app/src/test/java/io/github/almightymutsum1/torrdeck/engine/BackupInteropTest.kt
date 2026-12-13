package io.github.almightymutsum1.torrdeck.engine

import io.github.almightymutsum1.torrdeck.core.model.AppThemeMode
import io.github.almightymutsum1.torrdeck.core.model.BackgroundMode
import io.github.almightymutsum1.torrdeck.core.model.BarChartSortField
import io.github.almightymutsum1.torrdeck.core.model.ClipboardSniffMode
import io.github.almightymutsum1.torrdeck.core.model.HeaderScope
import io.github.almightymutsum1.torrdeck.core.model.ServerConfig
import io.github.almightymutsum1.torrdeck.core.model.ServerType
import io.github.almightymutsum1.torrdeck.core.model.StatusTabKey
import io.github.almightymutsum1.torrdeck.core.model.TorrentSortField
import io.github.almightymutsum1.torrdeck.core.model.TorrentUnifiedState
import io.github.almightymutsum1.torrdeck.core.security.InMemoryCredentialStore
import io.github.almightymutsum1.torrdeck.core.security.InMemoryKeyValueStorage
import io.github.almightymutsum1.torrdeck.core.security.PersistenceService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class BackupInteropTest {

    private fun readResourceText(name: String): String {
        val stream = javaClass.classLoader!!.getResourceAsStream(name)
        assertNotNull("Missing test resource: $name", stream)
        return stream!!.bufferedReader(Charsets.UTF_8).use { it.readText() }
    }

    @Test
    fun testImportAndReExportFullIosBackupArchive() {
        val rawJson = readResourceText("ios_backup_full.json")
        val imported = PersistenceService.importBackupData(rawJson)

        assertEquals("1.0.0", imported.version)
        assertEquals(Instant.parse("2026-12-06T17:55:00Z"), imported.exportedAt)
        assertEquals(2, imported.savedServers.size)

        val qb = imported.savedServers[0]
        assertEquals("AAAAAAAA-BBBB-CCCC-DDDD-EEEEEEEEEEEE", qb.id)
        assertEquals("Home-qB", qb.name)
        assertEquals(ServerType.QBITTORRENT, qb.type)
        assertEquals("家用 NAS", qb.group)
        assertEquals("https://qb.example.com", qb.url)
        assertEquals("http://192.168.1.10:8080", qb.localURL)
        assertTrue(qb.preferLocalURL)
        assertTrue(qb.allowInvalidTLS)
        assertEquals("qb-ios-password", qb.password)
        assertEquals(2, qb.customHeaders.size)
        assertEquals("ios-secret-cf-id", qb.customHeaders[0].value)
        assertEquals(HeaderScope.REMOTE_ONLY, qb.customHeaders[0].scope)
        assertFalse(qb.customHeaders[1].isSensitive)
        assertEquals("torrdeck-ios", qb.customHeaders[1].value)

        val tr = imported.savedServers[1]
        assertEquals(ServerType.TRANSMISSION, tr.type)
        assertEquals("tr-ios-password", tr.password)

        val settings = imported.savedGlobalData
        assertEquals(AppThemeMode.DARK, settings.themeMode)
        assertEquals("#30D158", settings.themeAccentHex)
        assertEquals(BackgroundMode.DEFAULT_GLASS, settings.backgroundMode)
        assertEquals(ClipboardSniffMode.AUTO_DETECT, settings.clipboardSniffMode)
        assertEquals(TorrentSortField.SIZE, settings.sortField)
        assertFalse(settings.sortDescending)
        assertEquals(BarChartSortField.TOTAL_SIZE.rawValue, settings.barChartSortFieldsIndex)
        assertEquals(7, settings.customStatusOrder.size)
        assertFalse(settings.customStatusOrder.first { it.key == StatusTabKey.PAUSED }.isVisible)
        assertEquals(1.4, settings.backgroundCrop.scale, 0.0001)
        assertEquals(0.15, settings.backgroundCrop.offsetX, 0.0001)
        assertEquals(-0.2, settings.backgroundCrop.offsetY, 0.0001)
        assertEquals(setOf(TorrentUnifiedState.DOWNLOADING, TorrentUnifiedState.UPLOADING), settings.savedFilter.selectedStates)
        assertEquals(100.0, settings.savedFilter.minSizeMB, 0.0001)
        assertEquals(5000.0, settings.savedFilter.maxSizeMB, 0.0001)
        assertFalse(settings.ignoreMultiTrackerWarnings)

        // Saving imported servers must scrub secrets from disk and hydrate via credential store
        val storage = InMemoryKeyValueStorage()
        val credStore = InMemoryCredentialStore()
        PersistenceService.saveServers(imported.savedServers, storage, credStore)
        val diskJson = storage.getString(PersistenceService.SAVED_SERVERS_KEY)!!
        assertFalse(diskJson.contains("qb-ios-password"))
        assertFalse(diskJson.contains("tr-ios-password"))
        assertFalse(diskJson.contains("ios-secret-cf-id"))
        assertTrue(diskJson.contains("torrdeck-ios"))

        val hydrated = PersistenceService.loadServers(storage, credStore)
        assertEquals("qb-ios-password", hydrated[0].password)
        assertEquals("ios-secret-cf-id", hydrated[0].customHeaders[0].value)

        // Re-export full and sanitized modes
        val reExportedFull = PersistenceService.exportBackupJson(
            servers = hydrated,
            settings = settings,
            includeSecrets = true,
            exportedAt = imported.exportedAt
        )
        val roundtrippedFull = PersistenceService.importBackupData(reExportedFull)
        assertEquals(imported.savedServers, roundtrippedFull.savedServers)
        assertEquals(imported.savedGlobalData, roundtrippedFull.savedGlobalData)

        val reExportedSanitized = PersistenceService.exportBackupJson(
            servers = hydrated,
            settings = settings,
            includeSecrets = false,
            exportedAt = imported.exportedAt
        )
        assertFalse(reExportedSanitized.contains("qb-ios-password"))
        assertFalse(reExportedSanitized.contains("ios-secret-cf-id"))
        assertTrue(reExportedSanitized.contains("torrdeck-ios"))
    }

    @Test
    fun testImportSanitizedAndLegacyIosBackupArchive() {
        val rawJson = readResourceText("ios_backup_sanitized.json")
        val imported = PersistenceService.importBackupData(rawJson)

        assertEquals(1, imported.savedServers.size)
        val srv = imported.savedServers[0]
        assertEquals("Sanitized-NAS", srv.name)
        assertEquals("默认分组", srv.group) // empty string coerced to default group
        assertEquals("", srv.password)
        assertEquals("", srv.customHeaders[0].value)
        assertEquals("lan-client", srv.customHeaders[1].value)
        assertEquals(HeaderScope.LOCAL_ONLY, srv.customHeaders[1].scope)

        // Legacy "solid" backgroundMode maps to DEFAULT_GLASS
        assertEquals(BackgroundMode.DEFAULT_GLASS, imported.savedGlobalData.backgroundMode)
        assertEquals(ClipboardSniffMode.SILENT_BANNER, imported.savedGlobalData.clipboardSniffMode)

        // Legacy 0.35 drawerBackgroundAlpha migrates to 0.85 when loaded via PersistenceService
        val storage = InMemoryKeyValueStorage()
        PersistenceService.saveGlobalSettings(imported.savedGlobalData, storage)
        val migratedSettings = PersistenceService.loadGlobalSettings(storage)
        assertEquals(0.85, migratedSettings.drawerBackgroundAlpha, 0.0001)
    }
}

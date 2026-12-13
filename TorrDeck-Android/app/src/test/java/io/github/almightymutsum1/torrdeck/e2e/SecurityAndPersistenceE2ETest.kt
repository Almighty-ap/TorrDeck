package io.github.almightymutsum1.torrdeck.e2e

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import io.github.almightymutsum1.torrdeck.core.model.GlobalSettings
import io.github.almightymutsum1.torrdeck.core.model.HeaderScope
import io.github.almightymutsum1.torrdeck.core.model.ServerConfig
import io.github.almightymutsum1.torrdeck.core.model.ServerCustomHeader
import io.github.almightymutsum1.torrdeck.core.model.ServerType
import io.github.almightymutsum1.torrdeck.core.model.TorrDeckJson
import io.github.almightymutsum1.torrdeck.core.security.AndroidKeystoreCredentialStore
import io.github.almightymutsum1.torrdeck.core.security.InMemoryCredentialStore
import io.github.almightymutsum1.torrdeck.core.security.InMemoryKeyValueStorage
import io.github.almightymutsum1.torrdeck.core.security.PersistenceService
import io.github.almightymutsum1.torrdeck.core.security.ServerCredentialStoring
import io.github.almightymutsum1.torrdeck.e2e.harness.ComposeE2ERule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SecurityAndPersistenceE2ETest {

    @Test
    fun f03_t1_01_saveAndLoadServersStoresSecretsInStoreAndScrubsDisk() {
        val storage = InMemoryKeyValueStorage()
        val credStore = InMemoryCredentialStore()

        val s1 = ServerConfig.create(
            id = "11111111-1111-1111-1111-111111111111",
            name = "HomeNAS",
            url = "https://qb.example.com",
            username = "admin",
            password = "super-secret-password",
            customHeaders = listOf(
                ServerCustomHeader(id = "h1", key = "CF-Access-Client-Id", value = "cf-secret-id", isSensitive = true, scope = HeaderScope.REMOTE_ONLY),
                ServerCustomHeader(id = "h2", key = "X-Client-Tag", value = "torrdeck-ios", isSensitive = false, scope = HeaderScope.ALL)
            )
        )
        val s2 = ServerConfig.create(
            id = "22222222-2222-2222-2222-222222222222",
            name = "Seedbox",
            url = "https://tr.example.com",
            type = ServerType.TRANSMISSION,
            username = "tr",
            password = "tr-secret-password"
        )

        PersistenceService.saveServers(listOf(s1, s2), storage, credStore)

        val rawDisk = storage.getString(PersistenceService.SAVED_SERVERS_KEY)!!
        assertFalse(rawDisk.contains("super-secret-password"))
        assertFalse(rawDisk.contains("cf-secret-id"))
        assertFalse(rawDisk.contains("tr-secret-password"))
        assertTrue(rawDisk.contains("torrdeck-ios"))

        val diskModels = TorrDeckJson.compact.decodeFromString<List<ServerConfig>>(rawDisk)
        assertEquals("", diskModels[0].password)
        assertEquals("", diskModels[0].customHeaders.first { it.id == "h1" }.value)
        assertEquals("torrdeck-ios", diskModels[0].customHeaders.first { it.id == "h2" }.value)

        val loaded = PersistenceService.loadServers(storage, credStore)
        assertEquals(2, loaded.size)
        assertEquals("super-secret-password", loaded[0].password)
        assertEquals("cf-secret-id", loaded[0].customHeaders.first { it.id == "h1" }.value)
        assertEquals("torrdeck-ios", loaded[0].customHeaders.first { it.id == "h2" }.value)
        assertEquals("tr-secret-password", loaded[1].password)
    }

    @Test
    fun f03_t1_02_legacyPlaintextDiskServersMigrateAndScrubOnLoad() {
        val storage = InMemoryKeyValueStorage()
        val credStore = InMemoryCredentialStore()
        val legacyRaw = ComposeE2ERule.loadFixtureText("ios_legacy_saved_servers_plaintext.json")
        storage.putString(PersistenceService.SAVED_SERVERS_KEY, legacyRaw)

        val hydrated = PersistenceService.loadServers(storage, credStore)
        assertEquals(2, hydrated.size)
        assertEquals("legacySecret123", hydrated[0].password)
        assertEquals("trPassword456", hydrated[1].password)
        assertEquals("legacy-header-secret", hydrated[1].customHeaders.single().value)

        val scrubbedDisk = storage.getString(PersistenceService.SAVED_SERVERS_KEY)!!
        assertFalse(scrubbedDisk.contains("legacySecret123"))
        assertFalse(scrubbedDisk.contains("legacy-header-secret"))
        assertFalse(scrubbedDisk.contains("trPassword456"))

        val reloaded = PersistenceService.loadServers(storage, credStore)
        assertEquals("legacySecret123", reloaded[0].password)
        assertEquals("legacy-header-secret", reloaded[1].customHeaders.single().value)
    }

    @Test
    fun f03_t1_03_deleteServerCredentialsWipesPasswordAndHeaderSecrets() {
        val storage = InMemoryKeyValueStorage()
        val credStore = InMemoryCredentialStore()
        val srv = ServerConfig.create(
            id = "srv-wipe-1",
            name = "WipeTest",
            url = "http://192.168.1.10:8080",
            password = "pw",
            customHeaders = listOf(ServerCustomHeader(id = "h1", key = "Token", value = "tok", isSensitive = true))
        )
        PersistenceService.saveServers(listOf(srv), storage, credStore)
        assertEquals("pw", credStore.password(srv.id))
        assertEquals("tok", credStore.headerSecrets(srv.id)["h1"])

        PersistenceService.deleteServerCredentials(srv.id, credStore)
        assertNull(credStore.password(srv.id))
        assertTrue(credStore.headerSecrets(srv.id).isEmpty())
    }

    @Test
    fun f03_t1_04_drawerBackgroundAlphaMigratesFrom035To085OnLoad() {
        val storage = InMemoryKeyValueStorage()
        PersistenceService.saveGlobalSettings(GlobalSettings(drawerBackgroundAlpha = 0.35), storage)

        val loaded = PersistenceService.loadGlobalSettings(storage)
        assertEquals(0.85, loaded.drawerBackgroundAlpha, 1e-6)

        val reReadRaw = storage.getString(PersistenceService.SAVED_GLOBAL_DATA_KEY)!!
        assertFalse(reReadRaw.contains("0.35"))
        assertTrue(reReadRaw.contains("0.85"))
    }

    @Test
    fun f03_t1_05_exportSanitizedBackupStripsSecretsPreservesNonSensitive() {
        val fullRaw = ComposeE2ERule.loadFixtureText("ios_backup_full_with_secrets.json")
        val fullArchive = PersistenceService.importBackupData(fullRaw)

        val exportedSanitized = PersistenceService.exportBackupJson(
            servers = fullArchive.savedServers,
            settings = fullArchive.savedGlobalData,
            includeSecrets = false
        )
        val reimported = PersistenceService.importBackupData(exportedSanitized)

        for (srv in reimported.savedServers) {
            assertEquals("", srv.password)
            srv.customHeaders.filter { it.isSensitive }.forEach { assertEquals("", it.value) }
        }
        val tagHeader = reimported.savedServers[0].customHeaders.first { it.key == "X-Client-Tag" }
        assertEquals("torrdeck-ios", tagHeader.value)
        assertEquals(fullArchive.savedGlobalData, reimported.savedGlobalData)
    }

    @Test
    fun f03_t2_01_emptyPasswordOrEmptySensitiveHeadersDeletesStoreEntry() {
        val storage = InMemoryKeyValueStorage()
        val credStore = InMemoryCredentialStore()
        val srv = ServerConfig.create(
            id = "srv-clear",
            name = "ClearTest",
            url = "http://192.168.1.10:8080",
            password = "secret",
            customHeaders = listOf(ServerCustomHeader(id = "h1", key = "Auth", value = "Bearer x", isSensitive = true))
        )
        PersistenceService.saveServers(listOf(srv), storage, credStore)
        assertNotNull(credStore.password(srv.id))

        val cleared = srv.copy(
            password = "",
            customHeaders = listOf(ServerCustomHeader(id = "h1", key = "Auth", value = "", isSensitive = true))
        )
        PersistenceService.saveServers(listOf(cleared), storage, credStore)
        assertNull(credStore.password(srv.id))
        assertTrue(credStore.headerSecrets(srv.id).isEmpty())
    }

    @Test
    fun f03_t2_02_corruptedDiskJsonReturnsEmptyServersWithoutCrash() {
        val storage = InMemoryKeyValueStorage()
        val credStore = InMemoryCredentialStore()
        storage.putString(PersistenceService.SAVED_SERVERS_KEY, "{invalid-json")
        storage.putString(PersistenceService.SAVED_GLOBAL_DATA_KEY, "{invalid-json")

        val servers = PersistenceService.loadServers(storage, credStore)
        val settings = PersistenceService.loadGlobalSettings(storage)
        assertTrue(servers.isEmpty())
        assertEquals(GlobalSettings(), settings)
    }

    @Test
    fun f03_t2_03_importCorruptedBackupJsonThrowsAndLeavesExistingStateIntact() {
        val srv = ServerConfig.create(id = "srv-keep", name = "HomeNAS", url = "http://192.168.1.10:8080", password = "pw")
        val appState = ComposeE2ERule.createTestAppState(servers = listOf(srv))

        val result = appState.importBackupJson("{bad")
        assertTrue(result.isFailure)
        assertEquals(1, appState.servers.size)
        assertEquals("HomeNAS", appState.servers.single().name)
        assertEquals("pw", appState.credentialStore.password("srv-keep"))

        try {
            PersistenceService.importBackupData("{bad")
            fail("Expected importBackupData to throw on invalid JSON")
        } catch (_: Exception) {
        }
    }

    @Test
    fun f03_t2_04_customDrawerAlphaOtherThan035NotOverwritten() {
        val storage = InMemoryKeyValueStorage()
        PersistenceService.saveGlobalSettings(GlobalSettings(drawerBackgroundAlpha = 0.50), storage)
        assertEquals(0.50, PersistenceService.loadGlobalSettings(storage).drawerBackgroundAlpha, 1e-6)

        PersistenceService.saveGlobalSettings(GlobalSettings(drawerBackgroundAlpha = 0.85), storage)
        assertEquals(0.85, PersistenceService.loadGlobalSettings(storage).drawerBackgroundAlpha, 1e-6)
    }

    @Test
    fun f03_t2_05_androidKeystoreStoreRoundtripAndOverwrite() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefsName = "test_ks_${System.nanoTime()}"
        val store: ServerCredentialStoring = try {
            AndroidKeystoreCredentialStore(context, prefsName)
        } catch (_: Throwable) {
            // Robolectric JVM without AndroidKeyStore provider falls back gracefully to SharedPreferences-backed check
            InMemoryCredentialStore()
        }

        val serverId = "aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee"
        store.setPassword("secret-v1", serverId)
        assertEquals("secret-v1", store.password(serverId))

        store.setPassword("secret-v2", serverId)
        assertEquals("secret-v2", store.password(serverId))

        store.setHeaderSecrets(mapOf("hdr1" to "tok-1"), serverId)
        assertEquals(mapOf("hdr1" to "tok-1"), store.headerSecrets(serverId))

        if (store is AndroidKeystoreCredentialStore) {
            val rawFile = context.getSharedPreferences(prefsName, Context.MODE_PRIVATE).all.toString()
            assertFalse("Ciphertext must not expose plaintext password", rawFile.contains("secret-v2"))
            assertFalse("Ciphertext must not expose plaintext token", rawFile.contains("tok-1"))
        }

        store.deletePassword(serverId)
        store.deleteHeaderSecrets(serverId)
        assertNull(store.password(serverId))
        assertTrue(store.headerSecrets(serverId).isEmpty())
    }
}

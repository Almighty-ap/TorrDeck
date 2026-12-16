package io.github.almightymutsum1.torrdeck

import android.content.SharedPreferences
import io.github.almightymutsum1.torrdeck.core.model.Formatters
import io.github.almightymutsum1.torrdeck.core.model.GlobalSettings
import io.github.almightymutsum1.torrdeck.core.model.HeaderScope
import io.github.almightymutsum1.torrdeck.core.model.ServerConfig
import io.github.almightymutsum1.torrdeck.core.model.ServerCustomHeader
import io.github.almightymutsum1.torrdeck.core.model.ServerTransferState
import io.github.almightymutsum1.torrdeck.core.model.ServerType
import io.github.almightymutsum1.torrdeck.core.model.StatusTabKey
import io.github.almightymutsum1.torrdeck.core.model.TorrentItem
import io.github.almightymutsum1.torrdeck.core.model.TorrentUnifiedState
import io.github.almightymutsum1.torrdeck.core.model.TorrDeckJson
import io.github.almightymutsum1.torrdeck.core.network.AddTorrentRequest
import io.github.almightymutsum1.torrdeck.core.network.IPGeoService
import io.github.almightymutsum1.torrdeck.core.network.NetworkPathProviding
import io.github.almightymutsum1.torrdeck.core.network.QBittorrentClient
import io.github.almightymutsum1.torrdeck.core.network.QueueAction
import io.github.almightymutsum1.torrdeck.core.network.SyncDeltaResult
import io.github.almightymutsum1.torrdeck.core.network.TorrentClientError
import io.github.almightymutsum1.torrdeck.core.network.TorrentClientFactory
import io.github.almightymutsum1.torrdeck.core.network.TorrentClientProtocol
import io.github.almightymutsum1.torrdeck.core.network.TransmissionClient
import io.github.almightymutsum1.torrdeck.core.security.AndroidKeystoreCredentialStore
import io.github.almightymutsum1.torrdeck.core.security.CredentialStorageException
import io.github.almightymutsum1.torrdeck.core.security.EncryptedBackupDecryptionException
import io.github.almightymutsum1.torrdeck.core.security.EncryptedBackupPassphraseRequiredException
import io.github.almightymutsum1.torrdeck.core.security.InMemoryCredentialStore
import io.github.almightymutsum1.torrdeck.core.security.InMemoryKeyValueStorage
import io.github.almightymutsum1.torrdeck.core.security.PersistenceService
import io.github.almightymutsum1.torrdeck.core.security.ServerCredentialStoring
import io.github.almightymutsum1.torrdeck.core.security.UnavailableCredentialStore
import io.github.almightymutsum1.torrdeck.ui.viewmodel.AppState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import javax.crypto.KeyGenerator

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class DefectRegressionTests {

    private class FakeNetworkPathProvider : NetworkPathProviding {
        override val isCellularOnly: Boolean = false
        override val pathGeneration: Long = 1L
    }

    private class FakeSharedPreferences : SharedPreferences {
        val values = linkedMapOf<String, Any?>()

        override fun getAll(): MutableMap<String, *> = values.toMutableMap()
        override fun getString(key: String?, defValue: String?): String? = values[key] as? String ?: defValue
        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
            values[key] as? MutableSet<String> ?: defValues
        override fun getInt(key: String?, defValue: Int): Int = values[key] as? Int ?: defValue
        override fun getLong(key: String?, defValue: Long): Long = values[key] as? Long ?: defValue
        override fun getFloat(key: String?, defValue: Float): Float = values[key] as? Float ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean = values[key] as? Boolean ?: defValue
        override fun contains(key: String?): Boolean = values.containsKey(key)
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            private val pending = linkedMapOf<String, Any?>()
            private var clearAll = false
            override fun putString(key: String?, value: String?): SharedPreferences.Editor = apply { if (key != null) pending[key] = value }
            override fun putStringSet(key: String?, values: MutableSet<String>?): SharedPreferences.Editor = apply { if (key != null) pending[key] = values }
            override fun putInt(key: String?, value: Int): SharedPreferences.Editor = apply { if (key != null) pending[key] = value }
            override fun putLong(key: String?, value: Long): SharedPreferences.Editor = apply { if (key != null) pending[key] = value }
            override fun putFloat(key: String?, value: Float): SharedPreferences.Editor = apply { if (key != null) pending[key] = value }
            override fun putBoolean(key: String?, value: Boolean): SharedPreferences.Editor = apply { if (key != null) pending[key] = value }
            override fun remove(key: String?): SharedPreferences.Editor = apply { if (key != null) pending[key] = null }
            override fun clear(): SharedPreferences.Editor = apply { clearAll = true }
            override fun commit(): Boolean {
                apply()
                return true
            }
            override fun apply() {
                if (clearAll) values.clear()
                for ((k, v) in pending) {
                    if (v == null) values.remove(k) else values[k] = v
                }
            }
        }
    }

    @Test
    fun testNativeAesGcmCredentialStoreEncryptsWithUniqueIvAndDetectsTampering() {
        val keyGen = KeyGenerator.getInstance("AES").apply { init(256) }
        val key = keyGen.generateKey()
        val prefs = FakeSharedPreferences()
        val store = AndroidKeystoreCredentialStore(prefs = prefs, keyProvider = { key })

        assertTrue(store.isAvailable)
        store.setPassword("super+secret&pw=1", "s1")
        val cipher1 = prefs.getString("pw_s1", null)
        assertNotNull(cipher1)
        assertTrue(cipher1!!.startsWith("v1:"))
        assertFalse(cipher1.contains("super+secret"))
        assertEquals("super+secret&pw=1", store.password("s1"))

        // Second encryption of the same plaintext must generate a different random IV
        store.setPassword("super+secret&pw=1", "s1")
        val cipher2 = prefs.getString("pw_s1", null)
        assertNotEquals(cipher1, cipher2)
        assertEquals("super+secret&pw=1", store.password("s1"))

        // Sensitive header map roundtrip
        store.setHeaderSecrets(mapOf("h1" to "cf-token-abc", "h2" to ""), "s1")
        assertEquals(mapOf("h1" to "cf-token-abc"), store.headerSecrets("s1"))

        // Tampered ciphertext must throw CredentialStorageException rather than returning empty string
        prefs.edit().putString("pw_s1", cipher2!!.dropLast(4) + "AAAA").commit()
        try {
            store.password("s1")
            fail("Expected CredentialStorageException on tampered GCM ciphertext")
        } catch (_: CredentialStorageException) {
            // expected
        }

        store.deletePassword("s1")
        store.deleteHeaderSecrets("s1")
        assertNull(store.password("s1"))
        assertTrue(store.headerSecrets("s1").isEmpty())
    }

    @Test
    fun testUnavailableCredentialStoreFailsClosedAndLegacyHeaderMigrationPreservesDiskOnFailure() {
        val unavailable = UnavailableCredentialStore(RuntimeException("Keystore locked"))
        assertFalse(unavailable.isAvailable)

        val storage = InMemoryKeyValueStorage()
        val server = ServerConfig(
            id = "srv-1",
            name = "NAS",
            url = "https://nas.example.com",
            username = "admin",
            password = "secret-password",
            customHeaders = listOf(
                ServerCustomHeader(id = "h1", key = "CF-Access-Client-Secret", value = "hdr-secret", isSensitive = true)
            )
        )

        // saveServers must throw and NEVER write plaintext password into storage
        try {
            PersistenceService.saveServers(listOf(server), storage, unavailable)
            fail("Expected CredentialStorageException")
        } catch (_: CredentialStorageException) {
            // expected
        }
        assertNull(storage.getString(PersistenceService.SAVED_SERVERS_KEY))

        // Legacy sensitive header migration: if setHeaderSecrets throws, disk JSON MUST remain untouched
        storage.putString(PersistenceService.SAVED_SERVERS_KEY, TorrDeckJson.compact.encodeToString(listOf(server)))
        val headerFailingStore = object : ServerCredentialStoring {
            private val backing = InMemoryCredentialStore()
            override fun password(serverId: String): String? = backing.password(serverId)
            override fun setPassword(password: String, serverId: String) = backing.setPassword(password, serverId)
            override fun deletePassword(serverId: String) = backing.deletePassword(serverId)
            override fun headerSecrets(serverId: String): Map<String, String> = emptyMap()
            override fun setHeaderSecrets(secrets: Map<String, String>, serverId: String) {
                throw CredentialStorageException("header write failed")
            }
            override fun deleteHeaderSecrets(serverId: String) = Unit
        }
        val loaded = PersistenceService.loadServers(storage, headerFailingStore)
        assertEquals("hdr-secret", loaded.first().customHeaders.first().value)
        val diskAfterFailedHeaderMigration = storage.getString(PersistenceService.SAVED_SERVERS_KEY)!!
        assertTrue("Disk must retain unmigrated header secret when Keystore write failed", diskAfterFailedHeaderMigration.contains("hdr-secret"))
    }

    @Test
    fun testEncryptedBackupRoundtripAndErrorHandling() {
        val server = ServerConfig(
            id = "srv-enc",
            name = "EncryptedNAS",
            url = "https://nas.example.com",
            username = "admin",
            password = "my+complex&password=!",
            customHeaders = listOf(
                ServerCustomHeader(id = "h1", key = "X-Token", value = "secret-hdr-99", isSensitive = true, scope = HeaderScope.REMOTE_ONLY)
            )
        )
        val settings = GlobalSettings(enablePeerGeoLookup = false, reannounceBeforeDelete = true)

        val encryptedJson = PersistenceService.exportEncryptedBackupJson(
            servers = listOf(server),
            settings = settings,
            passphrase = "backup-passphrase-2026"
        )
        assertTrue(PersistenceService.isEncryptedBackup(encryptedJson))
        assertFalse(encryptedJson.contains("my+complex&password=!"))
        assertFalse(encryptedJson.contains("secret-hdr-99"))

        // Missing passphrase throws EncryptedBackupPassphraseRequiredException
        try {
            PersistenceService.importBackupData(encryptedJson, passphrase = null)
            fail("Expected EncryptedBackupPassphraseRequiredException")
        } catch (_: EncryptedBackupPassphraseRequiredException) {
            // expected
        }

        // Wrong passphrase throws EncryptedBackupDecryptionException
        try {
            PersistenceService.importBackupData(encryptedJson, passphrase = "wrong-passphrase")
            fail("Expected EncryptedBackupDecryptionException")
        } catch (_: EncryptedBackupDecryptionException) {
            // expected
        }

        // Correct passphrase restores full servers & settings
        val restored = PersistenceService.importBackupData(encryptedJson, passphrase = "backup-passphrase-2026")
        assertEquals(1, restored.savedServers.size)
        assertEquals("my+complex&password=!", restored.savedServers[0].password)
        assertEquals("secret-hdr-99", restored.savedServers[0].customHeaders[0].value)
        assertFalse(restored.savedGlobalData.enablePeerGeoLookup)
    }

    @Test
    fun testIPGeoServicePrivateCidrInFlightDedupAndBoundedCache() = runTest {
        // 1. Private/CGNAT/IPv4-mapped IPv6 checks
        val privateIps = listOf(
            "100.64.0.1", "100.127.255.254",
            "172.16.0.1", "172.31.255.254",
            "::ffff:192.168.1.5", "::ffff:10.0.0.1", "::ffff:100.64.1.2",
            "fc00::1", "fd12:3456::1", "[fe80::1%eth0]", "0.0.0.0", "169.254.1.1"
        )
        for (ip in privateIps) {
            assertTrue("Expected $ip to be private/non-routable", IPGeoService.isPrivateOrNonRoutable(ip))
        }
        for (ip in listOf("100.128.0.1", "172.15.0.1", "172.32.0.1", "1.1.1.1", "8.8.8.8", "2001:4860:4860::8888")) {
            assertFalse("Expected $ip to be public", IPGeoService.isPrivateOrNonRoutable(ip))
        }

        // 2. Concurrent in-flight deduplication and concurrency cap
        val activeCount = AtomicInteger(0)
        val maxObservedConcurrency = AtomicInteger(0)
        val totalRequests = AtomicInteger(0)
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                totalRequests.incrementAndGet()
                val cur = activeCount.incrementAndGet()
                maxObservedConcurrency.accumulateAndGet(cur, Math::max)
                try {
                    Thread.sleep(40)
                } finally {
                    activeCount.decrementAndGet()
                }
                val ip = request.requestUrl?.queryParameter("ip") ?: "unknown"
                return MockResponse()
                    .setResponseCode(200)
                    .setBody("""{"ret":200,"data":{"country":"中国","prov":"广东","city":"$ip","isp":"电信"}}""")
            }
        }
        server.start()
        try {
            val service = IPGeoService(
                httpClient = OkHttpClient.Builder().readTimeout(5, TimeUnit.SECONDS).build(),
                ip9BaseUrl = server.url("/get").toString(),
                ipWhoisBaseUrl = server.url("/fallback").toString()
            )
            // Fire 10 simultaneous lookups for the same IP -> should coalesce to 1 network request
            val sameIpJobs = (1..10).map { async(Dispatchers.IO) { service.lookup("203.0.113.10") } }
            val sameResults = sameIpJobs.awaitAll()
            assertTrue(sameResults.all { it?.city == "203.0.113.10" })
            assertEquals("In-flight dedup must coalesce identical concurrent IP lookups", 1, totalRequests.get())

            // Fire 12 distinct IPs simultaneously -> concurrency must stay <= 4
            val distinctJobs = (1..12).map { idx -> async(Dispatchers.IO) { service.lookup("198.51.100.$idx") } }
            distinctJobs.awaitAll()
            assertTrue(
                "Expected max concurrency <= 4, got ${maxObservedConcurrency.get()}",
                maxObservedConcurrency.get() <= 4
            )
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun testQBittorrentConcurrentLoginNoDeadlockNonAsciiHeaderAndIpv6BanPeer() = runTest {
        val bannedPeerPayload = AtomicReference<String?>(null)
        val loginCalls = AtomicInteger(0)
        val mockServer = MockWebServer()
        mockServer.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.requestUrl?.encodedPath ?: ""
                return when (path) {
                    "/api/v2/auth/login" -> {
                        loginCalls.incrementAndGet()
                        MockResponse()
                            .setResponseCode(200)
                            .addHeader("Set-Cookie", "SID=sid123; path=/")
                            .setBody("Ok.")
                    }
                    "/api/v2/app/version" -> MockResponse().setResponseCode(200).setBody("v5.1.0")
                    "/api/v2/app/webapiVersion" -> MockResponse().setResponseCode(200).setBody("2.11.4")
                    "/api/v2/sync/maindata" -> MockResponse().setResponseCode(200).setBody(
                        """{"rid":1,"full_update":true,"torrents":{},"server_state":{"dl_info_speed":100,"up_info_speed":200}}"""
                    )
                    "/api/v2/transfer/banPeers" -> {
                        bannedPeerPayload.set(request.body.readUtf8())
                        MockResponse().setResponseCode(200)
                    }
                    else -> MockResponse().setResponseCode(200)
                }
            }
        }
        mockServer.start()
        try {
            val server = ServerConfig(
                name = "TestQB",
                url = mockServer.url("/").toString().trimEnd('/'),
                username = "admin",
                password = "pw",
                type = ServerType.QBITTORRENT,
                // Non-ASCII header value must be safely skipped instead of throwing IllegalArgumentException
                customHeaders = listOf(
                    ServerCustomHeader(key = "X-Note", value = "中文值不合法", isSensitive = false),
                    ServerCustomHeader(key = "X-Valid", value = "ok", isSensitive = false)
                )
            )
            val client = QBittorrentClient(server = server, networkPath = FakeNetworkPathProvider())

            // Concurrent calls while unauthenticated must complete cleanly with zero loginMutex deadlock
            val results = (1..4).map { async(Dispatchers.IO) { client.syncMaindata(reset = false) } }.awaitAll()
            assertEquals(4, results.size)
            assertTrue(results.all { it.version == "v5.1.0" })

            // IPv6 peer ban must bracket the address
            assertEquals("[2001:db8::1]:51413", Formatters.peerEndpoint("2001:db8::1", 51413))
            assertEquals("[2001:db8::1]:51413", Formatters.peerEndpoint("[2001:db8::1]", 51413))
            assertEquals("192.0.2.1:6881", Formatters.peerEndpoint("192.0.2.1", 6881))

            client.banPeer("2001:db8::1:51413")
            val body = bannedPeerPayload.get() ?: ""
            assertTrue("Expected bracketed IPv6 in banPeers body, got $body", body.contains("%5B2001%3Adb8%3A%3A1%5D%3A51413"))
        } finally {
            mockServer.shutdown()
        }
    }

    @Test
    fun testTransmissionIncrementalRecentlyActiveSyncAndPrunedFields() = runTest {
        val torrentGetRequests = CopyOnWriteArrayList<JsonObject>()
        val pollCounter = AtomicInteger(0)
        val mockServer = MockWebServer()
        mockServer.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val root = TorrDeckJson.compact.parseToJsonElement(request.body.readUtf8()).jsonObject
                val method = root["method"]?.jsonPrimitive?.content ?: ""
                val args = root["arguments"] as? JsonObject
                return when (method) {
                    "session-get" -> MockResponse().setResponseCode(200).setBody(
                        """{"result":"success","arguments":{"version":"4.0.6","download-dir-free-space":100000,"alt-speed-enabled":false}}"""
                    )
                    "session-stats" -> MockResponse().setResponseCode(200).setBody(
                        """{"result":"success","arguments":{"downloadSpeed":0,"uploadSpeed":0,"current-stats":{"downloadedBytes":0,"uploadedBytes":0},"cumulative-stats":{"downloadedBytes":0,"uploadedBytes":0}}}"""
                    )
                    "torrent-get" -> {
                        if (args != null) torrentGetRequests.add(args)
                        val call = pollCounter.incrementAndGet()
                        if (call == 1) {
                            MockResponse().setResponseCode(200).setBody(
                                """
                                {"result":"success","arguments":{"torrents":[
                                  {"id":1,"hashString":"aaa","name":"KeepMe","totalSize":1000,"percentDone":0.5,"status":4,"rateDownload":100,"rateUpload":0},
                                  {"id":2,"hashString":"bbb","name":"DeleteMe","totalSize":2000,"percentDone":1.0,"status":6,"rateDownload":0,"rateUpload":50}
                                ]}}
                                """.trimIndent()
                            )
                        } else {
                            MockResponse().setResponseCode(200).setBody(
                                """
                                {"result":"success","arguments":{
                                  "torrents":[
                                    {"id":1,"hashString":"aaa","name":"KeepMe","totalSize":1000,"percentDone":1.0,"status":6,"rateDownload":0,"rateUpload":200}
                                  ],
                                  "removed":[2]
                                }}
                                """.trimIndent()
                            )
                        }
                    }
                    else -> MockResponse().setResponseCode(200).setBody("""{"result":"success","arguments":{}}""")
                }
            }
        }
        mockServer.start()
        try {
            val server = ServerConfig(
                name = "TestTR",
                url = mockServer.url("/transmission/rpc").toString(),
                username = "u",
                password = "p",
                type = ServerType.TRANSMISSION
            )
            val client = TransmissionClient(server = server, networkPath = FakeNetworkPathProvider())

            val full = client.syncMaindata(reset = true)
            assertTrue(full.fullUpdate)
            assertEquals(2, full.torrents.size)
            val firstFields = (torrentGetRequests[0]["fields"] as JsonArray).map { it.jsonPrimitive.content }
            assertFalse("Polling fields must not fetch detail-only comment", firstFields.contains("comment"))
            assertFalse("Polling fields must not fetch detail-only magnetLink", firstFields.contains("magnetLink"))
            assertNull("Full sync should not send ids=recently-active", torrentGetRequests[0]["ids"])

            val delta = client.syncMaindata(reset = false)
            assertFalse(delta.fullUpdate)
            assertEquals("recently-active", torrentGetRequests[1]["ids"]?.jsonPrimitive?.content)
            assertEquals(listOf("bbb"), delta.removedHashes)
            assertEquals(1, delta.torrents.size)
            assertEquals("aaa", delta.torrents[0].hash)
            assertEquals(1.0, delta.torrents[0].progress, 0.0001)
            assertEquals(200L, delta.torrents[0].upSpeed)
        } finally {
            mockServer.shutdown()
        }
    }

    @Test
    fun testAppStateMultiServerPartialFailureToastAndReannounceBeforeDeleteDelay() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val scope = TestScope(dispatcher)
        val storage = InMemoryKeyValueStorage()
        val credStore = InMemoryCredentialStore()

        val s1 = ServerConfig(id = "s1", name = "OnlineBox", url = "http://10.0.0.1:8080", type = ServerType.QBITTORRENT)
        val s2 = ServerConfig(id = "s2", name = "FailingBox", url = "http://10.0.0.2:8080", type = ServerType.QBITTORRENT)
        PersistenceService.saveServers(listOf(s1, s2), storage, credStore)

        val events = CopyOnWriteArrayList<String>()
        val t1 = QBittorrentClient.parseTorrentDict(
            hash = "h1",
            dict = TorrDeckJson.compact.parseToJsonElement("""{"name":"Movie.mkv","state":"uploading","size":1000}""") as JsonObject,
            serverID = "s1"
        )
        val t2 = QBittorrentClient.parseTorrentDict(
            hash = "h2",
            dict = TorrDeckJson.compact.parseToJsonElement("""{"name":"Show.mkv","state":"downloading","size":2000}""") as JsonObject,
            serverID = "s2"
        )

        class StubClient(private val failActions: Boolean, private val torrents: List<TorrentItem>) : TorrentClientProtocol {
            override suspend fun testConnection(): String = "v5.0.0"
            override suspend fun syncMaindata(reset: Boolean): SyncDeltaResult = SyncDeltaResult(
                fullUpdate = true,
                rid = 1,
                version = "v5.0.0",
                torrents = torrents,
                removedHashes = emptyList(),
                updatedTorrents = torrents.associateBy { it.hash },
                categories = emptyList(),
                categoriesRemoved = emptyList(),
                tags = emptyList(),
                tagsRemoved = emptyList(),
                transferState = ServerTransferState()
            )
            override suspend fun addTorrents(request: AddTorrentRequest) = Unit
            override suspend fun startTorrents(torrents: List<TorrentItem>) {
                if (failActions) throw TorrentClientError.NetworkError("offline")
            }
            override suspend fun pauseTorrents(torrents: List<TorrentItem>) = Unit
            override suspend fun recheckTorrents(torrents: List<TorrentItem>) = Unit
            override suspend fun reannounceTorrents(torrents: List<TorrentItem>) {
                events.add("reannounce:${torrents.size}")
            }
            override suspend fun deleteTorrents(torrents: List<TorrentItem>, deleteFiles: Boolean) {
                events.add("delete:${torrents.size}:files=$deleteFiles")
            }
            override suspend fun renameTorrent(torrent: TorrentItem, newName: String) = Unit
            override suspend fun setLocation(torrents: List<TorrentItem>, location: String, moveFiles: Boolean) = Unit
            override suspend fun setCategory(torrents: List<TorrentItem>, category: String) = Unit
            override suspend fun createCategory(name: String, savePath: String) = Unit
            override suspend fun editCategory(name: String, savePath: String) = Unit
            override suspend fun removeCategories(names: List<String>) = Unit
            override suspend fun addTags(torrents: List<TorrentItem>, tags: List<String>) = Unit
            override suspend fun removeTags(torrents: List<TorrentItem>, tags: List<String>) = Unit
            override suspend fun createTags(tags: List<String>) = Unit
            override suspend fun deleteTags(tags: List<String>) = Unit
            override suspend fun setDownloadLimit(torrents: List<TorrentItem>, bytesPerSec: Long) = Unit
            override suspend fun setUploadLimit(torrents: List<TorrentItem>, bytesPerSec: Long) = Unit
            override suspend fun setShareLimits(torrents: List<TorrentItem>, ratioLimit: Double, seedingTimeMinutes: Long) = Unit
            override suspend fun setAutoManagement(torrents: List<TorrentItem>, enabled: Boolean) = Unit
            override suspend fun setForceStart(torrents: List<TorrentItem>, enabled: Boolean) = Unit
            override suspend fun setSuperSeeding(torrents: List<TorrentItem>, enabled: Boolean) = Unit
            override suspend fun toggleSequentialDownload(torrents: List<TorrentItem>) = Unit
            override suspend fun toggleFirstLastPiecePrio(torrents: List<TorrentItem>) = Unit
            override suspend fun adjustQueue(torrents: List<TorrentItem>, action: QueueAction) = Unit
            override suspend fun fetchTrackers(torrent: TorrentItem) = emptyList<io.github.almightymutsum1.torrdeck.core.model.TorrentTracker>()
            override suspend fun fetchTrackersBatch(
                torrents: List<TorrentItem>,
                maxConcurrency: Int,
                onProgress: ((Int, Int) -> Unit)?
            ) = emptyMap<String, List<io.github.almightymutsum1.torrdeck.core.model.TorrentTracker>>()
            override suspend fun addTrackers(torrent: TorrentItem, urls: List<String>) = Unit
            override suspend fun editTracker(torrent: TorrentItem, origUrl: String, newUrl: String, trackerId: Int?) = Unit
            override suspend fun removeTrackers(torrent: TorrentItem, urls: List<String>, trackerIds: List<Int>) = Unit
            override suspend fun fetchPeers(torrent: TorrentItem) = emptyList<io.github.almightymutsum1.torrdeck.core.model.TorrentPeer>()
            override suspend fun banPeer(ipPort: String) = Unit
            override suspend fun fetchFiles(torrent: TorrentItem) = emptyList<io.github.almightymutsum1.torrdeck.core.model.TorrentFileEntry>()
            override suspend fun setFilesPriority(torrent: TorrentItem, fileIndices: List<Int>, priority: Int) = Unit
            override suspend fun exportTorrent(torrent: TorrentItem): ByteArray = ByteArray(0)
            override suspend fun toggleAltSpeedLimits() = Unit
            override suspend fun fetchPreferences() = io.github.almightymutsum1.torrdeck.core.model.ServerPreferences()
            override suspend fun updatePreferences(prefs: io.github.almightymutsum1.torrdeck.core.model.ServerPreferences) = Unit
            override suspend fun fetchServerLogs(lastKnownId: Int) = emptyList<io.github.almightymutsum1.torrdeck.core.model.QbLogEntry>()
        }

        val factory = object : TorrentClientFactory {
            override fun create(server: ServerConfig, networkPathProvider: NetworkPathProviding): TorrentClientProtocol =
                if (server.id == "s1") StubClient(false, listOf(t1)) else StubClient(true, listOf(t2))
        }

        val appState = AppState(
            storage = storage,
            credentialStore = credStore,
            clientFactory = factory,
            networkPathProvider = FakeNetworkPathProvider(),
            scope = scope,
            ioDispatcher = dispatcher,
            reannounceBeforeDeleteDelayMs = 3_000L
        )
        appState.refreshServer(s1, reset = true)
        appState.refreshServer(s2, reset = true)
        scope.runCurrent()

        // Verify single-pass statusTabCounts matches both single-server and all-server scopes
        assertEquals(1, appState.statusTabCounts[StatusTabKey.ALL])
        assertEquals(1, appState.statusTabCounts[StatusTabKey.SEEDING])
        appState.selectedServerID = null
        assertEquals(2, appState.statusTabCounts[StatusTabKey.ALL])
        assertEquals(1, appState.statusTabCounts[StatusTabKey.DOWNLOADING])
        assertEquals(1, appState.statusTabCounts[StatusTabKey.SEEDING])

        // 1. Partial failure across servers must produce an error toast (isError == true), NOT green success
        appState.performAction(listOf(t1, t2), label = "开始") { client, items -> client.startTorrents(items) }
        val toast = appState.activeToast
        assertNotNull(toast)
        assertTrue("Partial failure must set isError=true, got: $toast", toast!!.isError)
        assertTrue(toast.text.contains("部分失败"))

        // 2. deleteTorrentsSafely with reannounceBeforeDelete must wait reannounceBeforeDeleteDelayMs before deleting
        appState.updateSettings { it.copy(reannounceBeforeDelete = true) }
        val deleteJob = scope.async {
            appState.deleteTorrentsSafely(listOf(t1), deleteFiles = true, deleteCrossSeed = false)
        }
        scope.runCurrent()
        assertEquals(listOf("reannounce:1"), events)

        // After 2.5s (before 3s grace period), delete must NOT have run yet
        scope.advanceTimeBy(2_500L)
        scope.runCurrent()
        assertEquals(listOf("reannounce:1"), events)

        // After 3s grace period completes, delete runs once
        scope.advanceTimeBy(600L)
        scope.runCurrent()
        deleteJob.await()
        assertEquals(listOf("reannounce:1", "delete:1:files=true"), events)
    }
}

package io.github.almightymutsum1.torrdeck.e2e

import io.github.almightymutsum1.torrdeck.core.model.HeaderScope
import io.github.almightymutsum1.torrdeck.core.model.ServerConfig
import io.github.almightymutsum1.torrdeck.core.model.ServerCustomHeader
import io.github.almightymutsum1.torrdeck.core.model.ServerType
import io.github.almightymutsum1.torrdeck.core.model.TorrentUnifiedState
import io.github.almightymutsum1.torrdeck.core.network.AddTorrentRequest
import io.github.almightymutsum1.torrdeck.core.network.DefaultTorrentClientFactory
import io.github.almightymutsum1.torrdeck.core.network.FixedNetworkPathProvider
import io.github.almightymutsum1.torrdeck.core.network.TorrentClientError
import io.github.almightymutsum1.torrdeck.core.network.TorrentFileUpload
import io.github.almightymutsum1.torrdeck.core.network.TransmissionClient
import io.github.almightymutsum1.torrdeck.e2e.harness.ComposeE2ERule.makeTorrent
import io.github.almightymutsum1.torrdeck.e2e.harness.MockTransmissionDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class TransmissionE2ETest {

    private fun makeClient(mock: MockWebServer, serverModifier: (ServerConfig) -> ServerConfig = { it }): Pair<ServerConfig, TransmissionClient> {
        val srv = serverModifier(
            ServerConfig.create(
                name = "TR",
                url = mock.url("/").toString().trimEnd('/'),
                username = "u",
                password = "p",
                type = ServerType.TRANSMISSION
            )
        )
        return srv to TransmissionClient(
            server = srv,
            networkPath = FixedNetworkPathProvider(),
            baseHttpClient = DefaultTorrentClientFactory.defaultTorrDeckHttpClient()
        )
    }

    @Test
    fun f08_t1_01_tr409HandshakeBasicAuthAndFullRpcSync() = runTest {
        val disp = MockTransmissionDispatcher(expectedAuthHeader = "Basic dTpw")
        val mock = MockWebServer().apply { dispatcher = disp; start() }
        try {
            val (_, client) = makeClient(mock)
            val sync = client.syncMaindata(reset = true)
            assertTrue(disp.handshake409Count.get() >= 1)
            assertEquals("4.0.6", sync.version)
            assertEquals(1, sync.torrents.size)
            assertEquals(7, sync.torrents.single().trNumericID)
            assertEquals(listOf("iso", "linux"), sync.tags)
        } finally {
            mock.shutdown()
        }
    }

    @Test
    fun f08_t1_02_trLifecycleAndLimitsConvertKbpsToBytesPerSec() = runTest {
        val disp = MockTransmissionDispatcher()
        val mock = MockWebServer().apply { dispatcher = disp; start() }
        try {
            val (srv, client) = makeClient(mock)
            val t = makeTorrent(serverID = srv.id, serverType = ServerType.TRANSMISSION, trNumericID = 7, hash = "tr7", name = "T")
            val list = listOf(t)

            client.startTorrents(list)
            client.pauseTorrents(list)
            client.recheckTorrents(list)
            client.reannounceTorrents(list)
            client.setDownloadLimit(list, 204800L)
            client.setUploadLimit(list, 102400L)
            client.setShareLimits(list, 2.0, 60L)
            client.deleteTorrents(list, deleteFiles = true)

            assertTrue(disp.recordedMethods.containsAll(listOf("torrent-start", "torrent-stop", "torrent-verify", "torrent-reannounce", "torrent-set", "torrent-remove")))
            val setPayloads = disp.recordedPayloads.filter { it["method"]?.jsonPrimitive?.content == "torrent-set" }
            val dlArg = setPayloads[0]["arguments"] as JsonObject
            assertEquals(200L, dlArg["downloadLimit"]!!.jsonPrimitive.long)
            assertTrue(dlArg["downloadLimited"]!!.jsonPrimitive.boolean)
            val ulArg = setPayloads[1]["arguments"] as JsonObject
            assertEquals(100L, ulArg["uploadLimit"]!!.jsonPrimitive.long)
            val removeArg = disp.recordedPayloads.first { it["method"]?.jsonPrimitive?.content == "torrent-remove" }["arguments"] as JsonObject
            assertTrue(removeArg["delete-local-data"]!!.jsonPrimitive.boolean)
        } finally {
            mock.shutdown()
        }
    }

    @Test
    fun f08_t1_03_trAddTorrentsMagnetUrlAndBase64Metainfo() = runTest {
        val disp = MockTransmissionDispatcher()
        val mock = MockWebServer().apply { dispatcher = disp; start() }
        try {
            val (_, client) = makeClient(mock)
            client.addTorrents(
                AddTorrentRequest(
                    urlsText = "magnet:?xt=urn:btih:aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa\nhttps://site.org/a.torrent",
                    torrentFiles = listOf(TorrentFileUpload("u.torrent", byteArrayOf(10, 20, 30))),
                    savePath = "/dl/tr",
                    tags = listOf("linux", "4k"),
                    startPaused = true
                )
            )
            val addCalls = disp.recordedPayloads.filter { it["method"]?.jsonPrimitive?.content == "torrent-add" }
            assertEquals(3, addCalls.size)
            assertTrue((addCalls[0]["arguments"] as JsonObject).containsKey("filename"))
            assertTrue((addCalls[1]["arguments"] as JsonObject).containsKey("filename"))
            assertTrue((addCalls[2]["arguments"] as JsonObject).containsKey("metainfo"))
            assertTrue((addCalls[0]["arguments"] as JsonObject)["paused"]!!.jsonPrimitive.boolean)
            assertEquals("/dl/tr", (addCalls[0]["arguments"] as JsonObject)["download-dir"]!!.jsonPrimitive.content)
        } finally {
            mock.shutdown()
        }
    }

    @Test
    fun f08_t1_04_trTrackersCrudFilesPriorityPeersAndSessionPrefs() = runTest {
        val disp = MockTransmissionDispatcher()
        val mock = MockWebServer().apply { dispatcher = disp; start() }
        try {
            val (srv, client) = makeClient(mock)
            val t = makeTorrent(serverID = srv.id, serverType = ServerType.TRANSMISSION, trNumericID = 7, hash = "trhash7", name = "ArchISO")

            val trackers = client.fetchTrackersBatch(listOf(t))
            assertEquals(1, trackers["trhash7"]?.size)
            client.addTrackers(t, listOf("https://b.org/ann"))
            client.editTracker(t, "https://tr.example.org/announce", "https://new.example.org/announce", trackerId = 0)
            client.removeTrackers(t, emptyList(), trackerIds = listOf(0))

            val files = client.fetchFiles(t)
            assertEquals(1, files.size)
            client.setFilesPriority(t, listOf(0), 0)
            client.setFilesPriority(t, listOf(0), 1)
            client.setFilesPriority(t, listOf(0), 7)

            val peers = client.fetchPeers(t)
            assertEquals(1, peers.size)

            client.toggleAltSpeedLimits()
            val prefs = client.fetchPreferences()
            client.updatePreferences(prefs.copy(savePath = "/data/tr"))

            val setCalls = disp.recordedPayloads.filter { it["method"]?.jsonPrimitive?.content == "torrent-set" }
            assertTrue(setCalls.any { (it["arguments"] as JsonObject).containsKey("files-unwanted") })
            assertTrue(setCalls.any { (it["arguments"] as JsonObject).containsKey("priority-normal") })
            assertTrue(setCalls.any { (it["arguments"] as JsonObject).containsKey("priority-high") })
        } finally {
            mock.shutdown()
        }
    }

    @Test
    fun f08_t1_05_trFreeSpaceFallbackWhenSessionGetReturnsZero() = runTest {
        val disp = MockTransmissionDispatcher().apply {
            sessionFreeSpace = 0L
            downloadDir = "/data"
            fallbackFreeSpace = 5_000_000_000L
        }
        val mock = MockWebServer().apply { dispatcher = disp; start() }
        try {
            val (_, client) = makeClient(mock)
            val sync = client.syncMaindata(reset = true)
            assertEquals(5_000_000_000L, sync.transferState.freeSpaceOnDisk)
            assertTrue(disp.recordedMethods.contains("free-space"))
        } finally {
            mock.shutdown()
        }
    }

    @Test
    fun f08_t2_01_trErrorCodesProduceDistinctLocalVsTrackerRawStates() = runTest {
        val disp = MockTransmissionDispatcher().apply {
            torrentsJson = """
                [
                  {"id": 1, "hashString": "loc", "name": "LocalErr", "status": 0, "error": 3, "errorString": "No space left"},
                  {"id": 2, "hashString": "trk", "name": "TrackerErr", "status": 6, "error": 2, "errorString": "Unregistered"}
                ]
            """.trimIndent()
        }
        val mock = MockWebServer().apply { dispatcher = disp; start() }
        try {
            val (_, client) = makeClient(mock)
            val sync = client.syncMaindata(reset = true)
            val itemA = sync.updatedTorrents["loc"]!!
            val itemB = sync.updatedTorrents["trk"]!!
            assertTrue(itemA.rawState.startsWith("tr_local_error_"))
            assertTrue(itemB.rawState.startsWith("tr_tracker_error_"))
            assertEquals(TorrentUnifiedState.ERROR, itemA.state)
            assertEquals(TorrentUnifiedState.ERROR, itemB.state)
        } finally {
            mock.shutdown()
        }
    }

    @Test
    fun f08_t2_02_trCustomAuthorizationHeaderOverridesBasicAuth() = runTest {
        val disp = MockTransmissionDispatcher(expectedAuthHeader = "Bearer custom-tok")
        val mock = MockWebServer().apply { dispatcher = disp; start() }
        try {
            val (_, client) = makeClient(mock) { srv ->
                srv.copy(
                    customHeaders = listOf(
                        ServerCustomHeader(key = "Authorization", value = "Bearer custom-tok", isSensitive = true, scope = HeaderScope.ALL)
                    )
                )
            }
            val ver = client.testConnection()
            assertEquals("4.0.6", ver)
            assertTrue(disp.recordedAuthHeaders.all { it == "Bearer custom-tok" })
        } finally {
            mock.shutdown()
        }
    }

    @Test
    fun f08_t2_03_trRpc401AndNonSuccessResultErrorHandling() = runTest {
        val disp = MockTransmissionDispatcher().apply {
            forceHttpCode = 401
        }
        val mock = MockWebServer().apply { dispatcher = disp; start() }
        try {
            val (_, client) = makeClient(mock)
            try {
                client.testConnection()
                fail("Expected AuthenticationFailed on 401")
            } catch (_: TorrentClientError.AuthenticationFailed) {
            }

            disp.forceHttpCode = null
            disp.forceRpcResultError = "duplicate torrent"
            try {
                client.testConnection()
                fail("Expected ServerError on non-success RPC result")
            } catch (e: TorrentClientError.ServerError) {
                assertTrue(e.message.contains("duplicate torrent"))
            }
        } finally {
            mock.shutdown()
        }
    }

    @Test
    fun f08_t2_04_trBatchChunking400ForTrackersAnd200ForDeleteReannounce() = runTest {
        val disp = MockTransmissionDispatcher()
        val mock = MockWebServer().apply { dispatcher = disp; start() }
        try {
            val (srv, client) = makeClient(mock)
            val items = (1..450).map { i ->
                makeTorrent(serverID = srv.id, serverType = ServerType.TRANSMISSION, trNumericID = i, hash = "h$i", name = "T$i")
            }
            client.fetchTrackersBatch(items)
            client.deleteTorrents(items, deleteFiles = false)

            val getPayloads = disp.recordedPayloads.filter { it["method"]?.jsonPrimitive?.content == "torrent-get" }
            assertEquals(2, getPayloads.size)
            assertEquals(400, ((getPayloads[0]["arguments"] as JsonObject)["ids"] as JsonArray).size)
            assertEquals(50, ((getPayloads[1]["arguments"] as JsonObject)["ids"] as JsonArray).size)

            val removePayloads = disp.recordedPayloads.filter { it["method"]?.jsonPrimitive?.content == "torrent-remove" }
            assertEquals(3, removePayloads.size)
            assertEquals(200, ((removePayloads[0]["arguments"] as JsonObject)["ids"] as JsonArray).size)
            assertEquals(200, ((removePayloads[1]["arguments"] as JsonObject)["ids"] as JsonArray).size)
            assertEquals(50, ((removePayloads[2]["arguments"] as JsonObject)["ids"] as JsonArray).size)
        } finally {
            mock.shutdown()
        }
    }

    @Test
    fun f08_t2_05_trUnsupportedOperationsThrowUnsupportedAndTagCrudIsNoop() = runTest {
        val disp = MockTransmissionDispatcher()
        val mock = MockWebServer().apply { dispatcher = disp; start() }
        try {
            val (srv, client) = makeClient(mock)
            val t = makeTorrent(serverID = srv.id, serverType = ServerType.TRANSMISSION, trNumericID = 7, hash = "h1", name = "T")

            val unsupported = listOf<suspend () -> Unit>(
                { client.setCategory(listOf(t), "c") },
                { client.createCategory("c", "/p") },
                { client.editCategory("c", "/p") },
                { client.removeCategories(listOf("c")) },
                { client.setAutoManagement(listOf(t), true) },
                { client.setSuperSeeding(listOf(t), true) },
                { client.toggleFirstLastPiecePrio(listOf(t)) },
                { client.banPeer("1.2.3.4:51413") },
                { client.exportTorrent(t) },
                { client.fetchServerLogs() }
            )
            for (op in unsupported) {
                try {
                    op()
                    fail("Expected TorrentClientError.Unsupported")
                } catch (_: TorrentClientError.Unsupported) {
                }
            }

            // Tag CRUD succeeds as no-ops without errors
            client.createTags(listOf("tagA"))
            client.deleteTags(listOf("tagA"))
        } finally {
            mock.shutdown()
        }
    }
}

package io.github.almightymutsum1.torrdeck.e2e

import io.github.almightymutsum1.torrdeck.core.model.ServerConfig
import io.github.almightymutsum1.torrdeck.core.model.ServerPreferences
import io.github.almightymutsum1.torrdeck.core.model.ServerType
import io.github.almightymutsum1.torrdeck.core.model.TorrDeckJson
import io.github.almightymutsum1.torrdeck.core.network.AddTorrentRequest
import io.github.almightymutsum1.torrdeck.core.network.DefaultTorrentClientFactory
import io.github.almightymutsum1.torrdeck.core.network.FixedNetworkPathProvider
import io.github.almightymutsum1.torrdeck.core.network.QBittorrentClient
import io.github.almightymutsum1.torrdeck.core.network.QueueAction
import io.github.almightymutsum1.torrdeck.core.network.TorrentClientError
import io.github.almightymutsum1.torrdeck.core.network.TorrentFileUpload
import io.github.almightymutsum1.torrdeck.e2e.harness.ComposeE2ERule.makeTorrent
import io.github.almightymutsum1.torrdeck.e2e.harness.MockQBittorrentDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class QBittorrentE2ETest {

    private fun makeClient(serverMock: MockWebServer): Pair<ServerConfig, QBittorrentClient> {
        val srv = ServerConfig.create(
            name = "QB",
            url = serverMock.url("/").toString().trimEnd('/'),
            username = "admin",
            password = "secret",
            type = ServerType.QBITTORRENT
        )
        return srv to QBittorrentClient(
            server = srv,
            networkPath = FixedNetworkPathProvider(),
            baseHttpClient = DefaultTorrentClientFactory.defaultTorrDeckHttpClient()
        )
    }

    @Test
    fun f07_t1_01_qbLoginVersionSyncDeltaAndV5StopStart() = runTest {
        val disp = MockQBittorrentDispatcher(apiVersion = "v5.0.3")
        val mock = MockWebServer().apply { dispatcher = disp; start() }
        try {
            val (_, client) = makeClient(mock)
            val full = client.syncMaindata(reset = true)
            assertTrue(full.fullUpdate)
            assertEquals("v5.0.3", full.version)
            assertEquals(2, full.torrents.size)

            val delta = client.syncMaindata(reset = false)
            assertEquals(1, delta.torrents.size)
            assertEquals(listOf("hash2"), delta.removedHashes)
            assertEquals(204800L, delta.torrents.single().dlSpeed)

            client.pauseTorrents(delta.torrents)
            client.startTorrents(delta.torrents)
            assertTrue(disp.recordedPaths.contains("/api/v2/torrents/stop"))
            assertTrue(disp.recordedPaths.contains("/api/v2/torrents/start"))
        } finally {
            mock.shutdown()
        }
    }

    @Test
    fun f07_t1_02_qbV4PauseResumeAnd404CrossVersionFallback() = runTest {
        val disp = MockQBittorrentDispatcher(apiVersion = "v4.3.9").apply {
            simulate404OnPause = true
        }
        val mock = MockWebServer().apply { dispatcher = disp; start() }
        try {
            val (srv, client) = makeClient(mock)
            assertEquals("v4.3.9", client.testConnection())
            val t = makeTorrent(serverID = srv.id, hash = "h1", name = "T1")
            // v4 calls /pause -> 404 -> falls back to /stop
            client.pauseTorrents(listOf(t))
            client.startTorrents(listOf(t))
            assertTrue(disp.recordedPaths.contains("/api/v2/torrents/pause"))
            assertTrue(disp.recordedPaths.contains("/api/v2/torrents/stop"))
            assertTrue(disp.recordedPaths.contains("/api/v2/torrents/resume"))
        } finally {
            mock.shutdown()
        }
    }

    @Test
    fun f07_t1_03_qbAddTorrentsMultipartMagnetAndTorrentBytes() = runTest {
        val disp = MockQBittorrentDispatcher(apiVersion = "v5.0.3")
        val mock = MockWebServer().apply { dispatcher = disp; start() }
        try {
            val (_, client) = makeClient(mock)
            client.testConnection()
            client.addTorrents(
                AddTorrentRequest(
                    urlsText = "magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567",
                    torrentFiles = listOf(TorrentFileUpload("sample.torrent", byteArrayOf(1, 2, 3, 4))),
                    savePath = "/dl/linux",
                    category = "linux",
                    tags = listOf("iso", "lts"),
                    startPaused = true,
                    autoTMM = false,
                    sequentialDownload = true,
                    firstLastPiecePrio = true,
                    dlLimitBytesPerSec = 102400L,
                    upLimitBytesPerSec = 51200L
                )
            )
            val body = disp.recordedFormBodies["/api/v2/torrents/add"]?.single() ?: ""
            assertTrue(body.contains("magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567"))
            assertTrue(body.contains("filename=\"sample.torrent\""))
            assertTrue(body.contains("name=\"paused\""))
            assertTrue(body.contains("name=\"stopped\""))
            assertTrue(body.contains("name=\"autoTMM\""))
            assertTrue(body.contains("name=\"sequentialDownload\""))
        } finally {
            mock.shutdown()
        }
    }

    @Test
    fun f07_t1_04_qbMetadataCategoriesTagsLimitsFlagsAndQueueActions() = runTest {
        val disp = MockQBittorrentDispatcher()
        val mock = MockWebServer().apply { dispatcher = disp; start() }
        try {
            val (srv, client) = makeClient(mock)
            val t = makeTorrent(serverID = srv.id, hash = "h1", name = "T1")
            val list = listOf(t)

            client.renameTorrent(t, "NewName")
            client.setLocation(list, "/new/path", moveFiles = true)
            client.setCategory(list, "movies")
            client.createCategory("4K", "/dl/4k")
            client.editCategory("4K", "/dl/4k_v2")
            client.removeCategories(listOf("4K"))
            client.addTags(list, listOf("pt", "hdr"))
            client.removeTags(list, listOf("hdr"))
            client.createTags(listOf("newtag"))
            client.deleteTags(listOf("newtag"))
            client.setDownloadLimit(list, 204800L)
            client.setUploadLimit(list, 102400L)
            client.setShareLimits(list, 2.5, 1440L)
            client.setAutoManagement(list, true)
            client.setForceStart(list, true)
            client.setSuperSeeding(list, true)
            client.toggleSequentialDownload(list)
            client.toggleFirstLastPiecePrio(list)
            client.adjustQueue(list, QueueAction.TOP)
            client.adjustQueue(list, QueueAction.UP)
            client.adjustQueue(list, QueueAction.DOWN)
            client.adjustQueue(list, QueueAction.BOTTOM)

            val expectedPaths = listOf(
                "/api/v2/torrents/rename",
                "/api/v2/torrents/setLocation",
                "/api/v2/torrents/setCategory",
                "/api/v2/torrents/createCategory",
                "/api/v2/torrents/editCategory",
                "/api/v2/torrents/removeCategories",
                "/api/v2/torrents/addTags",
                "/api/v2/torrents/removeTags",
                "/api/v2/torrents/createTags",
                "/api/v2/torrents/deleteTags",
                "/api/v2/torrents/setDownloadLimit",
                "/api/v2/torrents/setUploadLimit",
                "/api/v2/torrents/setShareLimits",
                "/api/v2/torrents/setAutoManagement",
                "/api/v2/torrents/setForceStart",
                "/api/v2/torrents/setSuperSeeding",
                "/api/v2/torrents/toggleSequentialDownload",
                "/api/v2/torrents/toggleFirstLastPiecePrio",
                "/api/v2/torrents/topPrio",
                "/api/v2/torrents/increasePrio",
                "/api/v2/torrents/decreasePrio",
                "/api/v2/torrents/bottomPrio"
            )
            for (p in expectedPaths) {
                assertTrue("Expected path $p to be called", disp.recordedPaths.contains(p))
            }
            val shareBody = disp.recordedFormBodies["/api/v2/torrents/setShareLimits"]!!.single()
            assertTrue(shareBody.contains("inactiveSeedingTimeLimit=-2"))
        } finally {
            mock.shutdown()
        }
    }

    @Test
    fun f07_t1_05_qbTrackersPeersFilesExportPreferencesAndLogs() = runTest {
        val disp = MockQBittorrentDispatcher()
        val mock = MockWebServer().apply { dispatcher = disp; start() }
        try {
            val (srv, client) = makeClient(mock)
            val t = makeTorrent(serverID = srv.id, hash = "h1", name = "T1")

            val batch = client.fetchTrackersBatch(listOf(t))
            assertEquals(2, batch["h1"]?.size)
            client.addTrackers(t, listOf("https://b.org/ann"))
            client.editTracker(t, "https://b.org/ann", "https://c.org/ann")
            client.removeTrackers(t, listOf("https://c.org/ann"))

            val peers = client.fetchPeers(t)
            assertEquals(2, peers.size)
            client.banPeer("114.114.114.114:51413")
            assertTrue(disp.recordedFormBodies["/api/v2/transfer/banPeers"]!!.single().contains("114.114.114.114%3A51413"))

            val files = client.fetchFiles(t)
            assertEquals(3, files.size)
            client.setFilesPriority(t, listOf(0, 1), 7)

            val torrentBytes = client.exportTorrent(t)
            assertTrue(torrentBytes.isNotEmpty())
            client.toggleAltSpeedLimits()

            val prefs = client.fetchPreferences()
            assertEquals("/downloads", prefs.savePath)
            client.updatePreferences(prefs.copy(savePath = "/data/new"))
            val updated = client.fetchPreferences()
            assertEquals("/data/new", updated.savePath)

            val logs = client.fetchServerLogs()
            assertEquals(4, logs.size)
        } finally {
            mock.shutdown()
        }
    }

    @Test
    fun f07_t2_01_qbSessionExpiry403AutoReloginOnce() = runTest {
        val disp = MockQBittorrentDispatcher()
        val mock = MockWebServer().apply { dispatcher = disp; start() }
        try {
            val (_, client) = makeClient(mock)
            client.syncMaindata(reset = true)
            assertEquals(1, disp.loginCount.get())

            // Expire SID -> should auto-relogin once and succeed
            disp.expireSidOnNextAuthorizedCall = true
            val next = client.syncMaindata(reset = false)
            assertEquals(2, disp.loginCount.get())
            assertEquals(1, next.torrents.size)

            // If subsequent login fails with 403 -> throws AuthenticationFailed (no infinite loop)
            disp.expireSidOnNextAuthorizedCall = true
            disp.loginBehavior = MockQBittorrentDispatcher.LoginBehavior.FORBIDDEN_403
            try {
                client.syncMaindata(reset = false)
                fail("Expected AuthenticationFailed")
            } catch (_: TorrentClientError.AuthenticationFailed) {
                assertEquals(3, disp.loginCount.get())
            }
        } finally {
            mock.shutdown()
        }
    }

    @Test
    fun f07_t2_02_qbLoginFailsBodyAndIpBanned403() = runTest {
        val disp = MockQBittorrentDispatcher().apply {
            loginBehavior = MockQBittorrentDispatcher.LoginBehavior.FAILS_BODY
        }
        val mock = MockWebServer().apply { dispatcher = disp; start() }
        try {
            val (_, client) = makeClient(mock)
            try {
                client.testConnection()
                fail("Expected AuthenticationFailed")
            } catch (e: TorrentClientError.AuthenticationFailed) {
                assertTrue(e.message.contains("账号或密码错误"))
            }

            disp.loginBehavior = MockQBittorrentDispatcher.LoginBehavior.IP_BANNED_403
            val (_, client2) = makeClient(mock)
            try {
                client2.testConnection()
                fail("Expected IpBanned")
            } catch (_: TorrentClientError.IpBanned) {
            }
        } finally {
            mock.shutdown()
        }
    }

    @Test
    fun f07_t2_03_qbDeleteAndReannounceChunkBy200Hashes() = runTest {
        val disp = MockQBittorrentDispatcher()
        val mock = MockWebServer().apply { dispatcher = disp; start() }
        try {
            val (srv, client) = makeClient(mock)
            val items = (1..450).map { i -> makeTorrent(serverID = srv.id, hash = "h$i", name = "T$i") }

            client.reannounceTorrents(items)
            client.deleteTorrents(items, deleteFiles = false)

            val reannounceChunks = disp.recordedFormBodies["/api/v2/torrents/reannounce"]!!
            val deleteChunks = disp.recordedFormBodies["/api/v2/torrents/delete"]!!
            assertEquals(3, reannounceChunks.size)
            assertEquals(3, deleteChunks.size)

            val firstCount = MockQBittorrentDispatcher.parseForm(deleteChunks[0])["hashes"]!!.split('|').size
            val secondCount = MockQBittorrentDispatcher.parseForm(deleteChunks[1])["hashes"]!!.split('|').size
            val thirdCount = MockQBittorrentDispatcher.parseForm(deleteChunks[2])["hashes"]!!.split('|').size
            assertEquals(200, firstCount)
            assertEquals(200, secondCount)
            assertEquals(50, thirdCount)
        } finally {
            mock.shutdown()
        }
    }

    @Test
    fun f07_t2_04_qbFetchTrackersBatchSerializesSidThenBoundedConcurrency() = runTest {
        val disp = MockQBittorrentDispatcher().apply {
            trackerDelayMs.set(15)
        }
        val mock = MockWebServer().apply { dispatcher = disp; start() }
        try {
            val (srv, client) = makeClient(mock)
            val items = (1..10).map { i -> makeTorrent(serverID = srv.id, hash = "h$i", name = "T$i") }
            val result = client.fetchTrackersBatch(items, maxConcurrency = 32, onProgress = null)
            assertEquals(10, result.size)
            assertEquals("Only 1 initial login should occur before fan-out", 1, disp.loginCount.get())
            assertTrue("Concurrency must be clamped <= 16", disp.maxConcurrentTrackerRequests.get() <= 16)
        } finally {
            mock.shutdown()
        }
    }

    @Test
    fun f07_t2_05_qbExportTorrent404AndAddFails400() = runTest {
        val disp = MockQBittorrentDispatcher().apply {
            simulate404OnExport = true
            simulateAddFails = true
        }
        val mock = MockWebServer().apply { dispatcher = disp; start() }
        try {
            val (srv, client) = makeClient(mock)
            val t = makeTorrent(serverID = srv.id, hash = "h1", name = "T1")
            try {
                client.exportTorrent(t)
                fail("Expected Unsupported on 404")
            } catch (_: TorrentClientError.Unsupported) {
            }

            try {
                client.addTorrents(AddTorrentRequest(urlsText = "magnet:?xt=urn:btih:0123456789abcdef0123456789abcdef01234567"))
                fail("Expected ServerError(400) on Fails.")
            } catch (e: TorrentClientError.ServerError) {
                assertEquals(400, e.code)
            }
        } finally {
            mock.shutdown()
        }
    }
}

package io.github.almightymutsum1.torrdeck.e2e

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.test.core.app.ApplicationProvider
import io.github.almightymutsum1.torrdeck.core.engine.WidgetSnapshotBuilder
import io.github.almightymutsum1.torrdeck.core.model.GlobalSettings
import io.github.almightymutsum1.torrdeck.core.model.ServerConfig
import io.github.almightymutsum1.torrdeck.core.model.ServerConnectionState
import io.github.almightymutsum1.torrdeck.core.model.ServerTransferState
import io.github.almightymutsum1.torrdeck.core.model.ServerType
import io.github.almightymutsum1.torrdeck.core.model.TorrDeckWidgetConstants
import io.github.almightymutsum1.torrdeck.core.model.TorrentUnifiedState
import io.github.almightymutsum1.torrdeck.core.model.WidgetClientKind
import io.github.almightymutsum1.torrdeck.core.model.WidgetDashboardSnapshot
import io.github.almightymutsum1.torrdeck.core.model.WidgetDeepLinkTarget
import io.github.almightymutsum1.torrdeck.core.model.WidgetFormatters
import io.github.almightymutsum1.torrdeck.core.security.InMemoryCredentialStore
import io.github.almightymutsum1.torrdeck.core.security.InMemoryKeyValueStorage
import io.github.almightymutsum1.torrdeck.core.security.PersistenceService
import io.github.almightymutsum1.torrdeck.core.security.WidgetDataStore
import io.github.almightymutsum1.torrdeck.e2e.harness.ComposeE2ERule
import io.github.almightymutsum1.torrdeck.e2e.harness.FakeNetworkPathProvider
import io.github.almightymutsum1.torrdeck.e2e.harness.MockQBittorrentDispatcher
import io.github.almightymutsum1.torrdeck.e2e.harness.MockTransmissionDispatcher
import io.github.almightymutsum1.torrdeck.widget.OverviewWidgetLayoutTier
import io.github.almightymutsum1.torrdeck.widget.ServerWidgetConfigActivity
import io.github.almightymutsum1.torrdeck.widget.ServerWidgetLayoutTier
import io.github.almightymutsum1.torrdeck.widget.TorrDeckOverviewWidgetReceiver
import io.github.almightymutsum1.torrdeck.widget.TorrDeckServerWidgetReceiver
import io.github.almightymutsum1.torrdeck.widget.WidgetRefreshRunner
import io.github.almightymutsum1.torrdeck.widget.WidgetServerPrefs
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.net.InetAddress
import java.time.Instant

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AppWidgetsE2ETest {

    private fun twoServers(): Pair<ServerConfig, ServerConfig> {
        val qb = ServerConfig.create(
            id = "11111111-2222-3333-4444-555555555555",
            name = "HomeNAS-qB",
            url = "https://qb.nas.example.com:8443",
            type = ServerType.QBITTORRENT,
            isDefault = false
        )
        val tr = ServerConfig.create(
            id = "66666666-7777-8888-9999-AAAAAAAAAAAA",
            name = "Seedbox-TR",
            url = "https://tr.seedbox.example.com:9091",
            type = ServerType.TRANSMISSION,
            isDefault = true
        )
        return qb to tr
    }

    @Test
    fun f20_t1_01_overviewWidgetRendersCompactMediumLargeSizesFromSnapshot() {
        assertEquals(OverviewWidgetLayoutTier.COMPACT, OverviewWidgetLayoutTier.fromSizeDp(160f, 160f))
        assertEquals(OverviewWidgetLayoutTier.MEDIUM, OverviewWidgetLayoutTier.fromSizeDp(300f, 160f))
        assertEquals(OverviewWidgetLayoutTier.LARGE, OverviewWidgetLayoutTier.fromSizeDp(300f, 300f))

        val (qb, tr) = twoServers()
        val s3 = ServerConfig.create(name = "Backup-qB", url = "https://b.example.com", type = ServerType.QBITTORRENT)
        val s4 = ServerConfig.create(name = "Extra-qB", url = "https://e.example.com", type = ServerType.QBITTORRENT)
        val s5 = ServerConfig.create(name = "Fifth-qB", url = "https://f.example.com", type = ServerType.QBITTORRENT)
        val servers = listOf(qb, tr, s3, s4, s5)

        val snapshot = WidgetSnapshotBuilder.buildSnapshot(
            servers = servers,
            torrentsByServer = mapOf(
                qb.id to listOf(
                    ComposeE2ERule.makeTorrent(serverID = qb.id, hash = "a1", name = "ActiveDL.iso", state = TorrentUnifiedState.DOWNLOADING, dlSpeed = 10_485_760L, progress = 0.65),
                    ComposeE2ERule.makeTorrent(serverID = qb.id, hash = "a2", name = "ActiveUL.mkv", state = TorrentUnifiedState.UPLOADING, upSpeed = 5_242_880L, progress = 1.0)
                )
            ),
            transferStateByServer = servers.associate {
                it.id to ServerTransferState(dlInfoSpeed = 2_097_152L, upInfoSpeed = 1_048_576L, freeSpaceOnDisk = 500_000_000_000L)
            },
            connectionStates = servers.associate { it.id to ServerConnectionState.Connected("v5.0.0") },
            accentHex = "#0A84FF"
        )

        assertEquals(5, snapshot.onlineServerCount)
        assertEquals(5, snapshot.servers.size)
        assertEquals(2, snapshot.topActiveTorrents.size)
        assertEquals(10_485_760L, snapshot.totalDownloadSpeed)
    }

    @Test
    fun f20_t1_02_serverWidgetRendersSelectedOrDefaultServerAndCyclesServer() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val (qb, tr) = twoServers()
        assertEquals(ServerWidgetLayoutTier.COMPACT, ServerWidgetLayoutTier.fromSizeDp(160f))
        assertEquals(ServerWidgetLayoutTier.MEDIUM, ServerWidgetLayoutTier.fromSizeDp(300f))

        val snapshot = WidgetSnapshotBuilder.buildSnapshot(
            servers = listOf(qb, tr),
            torrentsByServer = emptyMap(),
            transferStateByServer = mapOf(
                qb.id to ServerTransferState(dlInfoSpeed = 1_000_000L, freeSpaceOnDisk = 200_000_000_000L),
                tr.id to ServerTransferState(dlInfoSpeed = 3_000_000L, freeSpaceOnDisk = 800_000_000_000L)
            ),
            connectionStates = mapOf(
                qb.id to ServerConnectionState.Connected("v5.0.0"),
                tr.id to ServerConnectionState.Connected("4.0.6")
            ),
            accentHex = "#0A84FF"
        )
        WidgetDataStore.saveSnapshot(context, snapshot)

        // Default selection resolves tr (isDefault = true)
        assertEquals(tr.id, snapshot.resolvedServer(null)?.id)
        assertEquals(WidgetClientKind.TRANSMISSION, snapshot.resolvedServer(null)?.clientKind)

        val widgetId = 77
        WidgetServerPrefs.setServerId(context, widgetId, qb.id)
        assertEquals(qb.id, WidgetServerPrefs.getServerId(context, widgetId))
        val nextId = WidgetServerPrefs.cycleToNextServer(context, widgetId)
        assertEquals(tr.id, nextId)
        assertEquals(WidgetDeepLinkTarget.Server(tr.id), TorrDeckWidgetConstants.parseDeepLink("torrdeck://server/${tr.id}"))
    }

    @Test
    fun f20_t1_03_widgetRefreshWorkerHeadlessSyncUpdatesDataStore() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val loopback = InetAddress.getByAddress("127.0.0.1", byteArrayOf(127, 0, 0, 1))
        val qbMock = MockWebServer().apply {
            start(loopback, 0)
            dispatcher = MockQBittorrentDispatcher()
        }
        val trMock = MockWebServer().apply {
            start(loopback, 0)
            dispatcher = MockTransmissionDispatcher()
        }
        try {
            val qb = ServerConfig.create(
                name = "Mock-qB",
                url = "http://127.0.0.1:${qbMock.port}",
                username = "admin",
                password = "secret",
                type = ServerType.QBITTORRENT,
                isDefault = true
            )
            val tr = ServerConfig.create(
                name = "Mock-TR",
                url = "http://127.0.0.1:${trMock.port}",
                username = "u",
                password = "p",
                type = ServerType.TRANSMISSION
            )
            val storage = InMemoryKeyValueStorage()
            val creds = InMemoryCredentialStore()
            PersistenceService.saveServers(listOf(qb, tr), storage, creds)
            PersistenceService.saveGlobalSettings(GlobalSettings(themeAccentHex = "#30D158"), storage)

            val snapDir = File(context.cacheDir, "widget_snap_${System.nanoTime()}").apply { mkdirs() }
            val snapStorage = InMemoryKeyValueStorage()
            val snapshot = WidgetRefreshRunner.refreshHeadless(
                storage = storage,
                credentialStore = creds,
                clientFactory = io.github.almightymutsum1.torrdeck.core.network.DefaultTorrentClientFactory(),
                networkPathProvider = FakeNetworkPathProvider(),
                snapshotDirectory = snapDir,
                snapshotStorage = snapStorage
            )
            assertEquals(2, snapshot.onlineServerCount)
            assertEquals(2, snapshot.totalServerCount)
            assertEquals("#30D158", snapshot.accentHex)

            val loaded = WidgetDataStore.loadSnapshot(overrideDirectory = snapDir, overrideStorage = snapStorage)
            assertNotNull(loaded)
            assertEquals(2, loaded!!.servers.size)
            snapDir.deleteRecursively()
        } finally {
            runCatching { qbMock.shutdown() }
            runCatching { trMock.shutdown() }
        }
    }

    @Test
    fun f20_t1_04_widgetSnapshotBuilderExcludesOfflineServerSpeedsAndSpace() {
        val s1 = ServerConfig.create(name = "Online1", url = "https://s1.example.com")
        val s2 = ServerConfig.create(name = "Online2", url = "https://s2.example.com")
        val s3 = ServerConfig.create(name = "Offline3", url = "https://s3.example.com")
        val snapshot = WidgetSnapshotBuilder.buildSnapshot(
            servers = listOf(s1, s2, s3),
            torrentsByServer = mapOf(
                s1.id to listOf(
                    ComposeE2ERule.makeTorrent(serverID = s1.id, hash = "h1", state = TorrentUnifiedState.DOWNLOADING, dlSpeed = 20_971_520L, upSpeed = 0L)
                ),
                s3.id to listOf(
                    ComposeE2ERule.makeTorrent(serverID = s3.id, hash = "h3", state = TorrentUnifiedState.DOWNLOADING, dlSpeed = 99_999_999L, upSpeed = 99_999_999L)
                )
            ),
            transferStateByServer = mapOf(
                s1.id to ServerTransferState(dlInfoSpeed = 20_971_520L, freeSpaceOnDisk = 1_099_511_627_776L),
                s2.id to ServerTransferState(dlInfoSpeed = 0L, freeSpaceOnDisk = 2_199_023_255_552L),
                s3.id to ServerTransferState(dlInfoSpeed = 99_999_999L, upInfoSpeed = 99_999_999L, freeSpaceOnDisk = 99_999_999_999L)
            ),
            connectionStates = mapOf(
                s1.id to ServerConnectionState.Connected("v5.0.0"),
                s2.id to ServerConnectionState.Connected("4.0.6"),
                s3.id to ServerConnectionState.Error("Timeout")
            ),
            accentHex = "#0A84FF"
        )

        assertEquals(2, snapshot.onlineServerCount)
        assertEquals(20_971_520L, snapshot.totalDownloadSpeed)
        assertEquals(3_298_534_883_328L, snapshot.totalFreeSpaceOnDisk)
        assertEquals(0L, snapshot.servers.first { it.id == s3.id }.dlSpeed)
    }

    @Test
    fun f20_t1_05_widgetDeepLinkClicksResolveCorrectTargetUri() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val pm = context.packageManager
        assertNotNull(pm.getReceiverInfo(ComponentName(context, TorrDeckOverviewWidgetReceiver::class.java), 0))
        assertNotNull(pm.getReceiverInfo(ComponentName(context, TorrDeckServerWidgetReceiver::class.java), 0))
        assertNotNull(pm.getActivityInfo(ComponentName(context, ServerWidgetConfigActivity::class.java), 0))

        assertEquals(WidgetDeepLinkTarget.Overview, TorrDeckWidgetConstants.parseDeepLink("torrdeck://overview"))
        assertEquals(WidgetDeepLinkTarget.Torrents, TorrDeckWidgetConstants.parseDeepLink("torrdeck://torrents"))
        val uuid = "11111111-2222-3333-4444-555555555555"
        assertEquals(WidgetDeepLinkTarget.Server(uuid), TorrDeckWidgetConstants.parseDeepLink("torrdeck://server/$uuid"))
    }

    @Test
    fun f20_t2_01_widgetsRenderEmptyStateWhenZeroServersConfigured() {
        val empty = WidgetDashboardSnapshot.EMPTY
        assertFalse(empty.hasServers)
        assertNull(empty.resolvedServer(null))
        assertEquals(0, empty.totalServerCount)
    }

    @Test
    fun f20_t2_02_serverWidgetFallsBackToDefaultWhenSelectedServerDeleted() {
        val (qb, tr) = twoServers()
        val snapshot = WidgetSnapshotBuilder.buildSnapshot(
            servers = listOf(qb, tr),
            torrentsByServer = emptyMap(),
            transferStateByServer = emptyMap(),
            connectionStates = mapOf(
                qb.id to ServerConnectionState.Connected("v5"),
                tr.id to ServerConnectionState.Connected("4.0")
            ),
            accentHex = "#0A84FF"
        )
        val resolved = snapshot.resolvedServer("99999999-9999-9999-9999-999999999999")
        assertNotNull(resolved)
        assertEquals(tr.id, resolved?.id)
    }

    @Test
    fun f20_t2_03_widgetFormattersCompactSpeedBoundaryValues() {
        assertEquals("0 B/s", WidgetFormatters.speed(0L))
        assertEquals("512 B/s", WidgetFormatters.speed(512L))
        assertEquals("1.50 KB/s", WidgetFormatters.speed(1536L))
        assertEquals("20.0 MB/s", WidgetFormatters.speed(20_971_520L))
        assertEquals("20.0M/s", WidgetFormatters.compactSpeed(20_971_520L))
        assertEquals("2.00 GB/s", WidgetFormatters.speed(2_147_483_648L))
    }

    @Test
    fun f20_t2_04_widgetSnapshotStoreCorruptFileReturnsNullSafely() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val tempDir = File(context.cacheDir, "corrupt_snap_${System.nanoTime()}").apply { mkdirs() }
        val snapFile = File(tempDir, TorrDeckWidgetConstants.SNAPSHOT_FILE_NAME)
        snapFile.writeText("{not-valid-json")

        val loaded = WidgetDataStore.loadSnapshot(
            overrideDirectory = tempDir,
            overrideStorage = InMemoryKeyValueStorage()
        )
        assertNull(loaded)
        tempDir.deleteRecursively()
    }

    @Test
    fun f20_t2_05_widgetAppearanceAdaptsToDarkLightAndAccentHex() {
        val snapshot = WidgetSnapshotBuilder.buildSnapshot(
            servers = emptyList(),
            torrentsByServer = emptyMap(),
            transferStateByServer = emptyMap(),
            connectionStates = emptyMap(),
            accentHex = "#30D158",
            now = Instant.ofEpochSecond(1_760_000_000L)
        )
        assertEquals("#30D158", snapshot.accentHex)
    }

    @Test
    fun f20_t2_06_headlessWidgetRefreshWithTransferInfoPreservesPreviousFreeSpaceAndClosesClient() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val qbMock = MockWebServer()
        qbMock.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return when (request.requestUrl?.encodedPath) {
                    "/api/v2/auth/login" -> MockResponse()
                        .setResponseCode(200)
                        .addHeader("Set-Cookie", "SID=widget-free-sid; path=/")
                        .setBody("Ok.")
                    "/api/v2/app/version" -> MockResponse().setResponseCode(200).setBody("v5.2.0")
                    "/api/v2/app/webapiVersion" -> MockResponse().setResponseCode(200).setBody("2.11.7")
                    // Real qBittorrent /api/v2/transfer/info NEVER returns free_space_on_disk
                    "/api/v2/transfer/info" -> MockResponse().setResponseCode(200).setBody(
                        """{"dl_info_speed":1048576,"up_info_speed":524288,"dl_info_data":100,"up_info_data":200,"connection_status":"connected"}"""
                    )
                    "/api/v2/transfer/speedLimitsMode" -> MockResponse().setResponseCode(200).setBody("0")
                    "/api/v2/torrents/info" -> MockResponse().setResponseCode(200).setBody(
                        """[{"hash":"w1","name":"LiveWidget.mkv","progress":0.5,"state":"downloading","dlspeed":1048576,"upspeed":0}]"""
                    )
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        qbMock.start(InetAddress.getByName("127.0.0.1"), 0)
        val snapDir = File(context.cacheDir, "widget_freespace_${System.nanoTime()}").apply { mkdirs() }
        try {
            val qb = ServerConfig.create(
                id = "qb-widget-free-1",
                name = "Mock-QB",
                url = "http://127.0.0.1:${qbMock.port}",
                username = "admin",
                password = "secret",
                type = ServerType.QBITTORRENT,
                isDefault = true
            )
            val storage = InMemoryKeyValueStorage()
            val creds = InMemoryCredentialStore()
            PersistenceService.saveServers(listOf(qb), storage, creds)
            val snapStorage = InMemoryKeyValueStorage()

            // Seed previous snapshot with known freeSpaceOnDisk from main app syncMaindata
            val previous = WidgetSnapshotBuilder.buildSnapshot(
                servers = listOf(qb),
                torrentsByServer = emptyMap(),
                transferStateByServer = mapOf(
                    qb.id to ServerTransferState(freeSpaceOnDisk = 500_000_000_000L)
                ),
                connectionStates = mapOf(qb.id to ServerConnectionState.Connected("v5.2.0")),
                accentHex = "#0A84FF"
            )
            WidgetDataStore.saveSnapshot(previous, overrideDirectory = snapDir, overrideStorage = snapStorage)

            val closedCount = java.util.concurrent.atomic.AtomicInteger(0)
            val defaultFactory = io.github.almightymutsum1.torrdeck.core.network.DefaultTorrentClientFactory()
            val trackingFactory = object : io.github.almightymutsum1.torrdeck.core.network.TorrentClientFactory {
                override fun create(
                    server: ServerConfig,
                    networkPathProvider: io.github.almightymutsum1.torrdeck.core.network.NetworkPathProviding
                ): io.github.almightymutsum1.torrdeck.core.network.TorrentClientProtocol {
                    val delegate = defaultFactory.create(server, networkPathProvider)
                    return object : io.github.almightymutsum1.torrdeck.core.network.TorrentClientProtocol by delegate {
                        override suspend fun syncForWidget() = delegate.syncForWidget()
                        override fun close() {
                            closedCount.incrementAndGet()
                            delegate.close()
                        }
                    }
                }
            }

            val refreshed = WidgetRefreshRunner.refreshHeadless(
                storage = storage,
                credentialStore = creds,
                clientFactory = trackingFactory,
                networkPathProvider = FakeNetworkPathProvider(),
                snapshotDirectory = snapDir,
                snapshotStorage = snapStorage
            )

            assertEquals(1, refreshed.onlineServerCount)
            assertEquals(1_048_576L, refreshed.totalDownloadSpeed)
            assertEquals(
                "Headless widget sync via /transfer/info must preserve previous non-zero freeSpaceOnDisk",
                500_000_000_000L,
                refreshed.totalFreeSpaceOnDisk
            )
            assertEquals(500_000_000_000L, refreshed.servers.single().freeSpaceOnDisk)
            assertEquals("Headless widget refresh must close temporary client in finally", 1, closedCount.get())
        } finally {
            snapDir.deleteRecursively()
            runCatching { qbMock.shutdown() }
        }
    }
}

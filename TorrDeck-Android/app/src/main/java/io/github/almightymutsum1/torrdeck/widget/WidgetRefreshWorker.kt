package io.github.almightymutsum1.torrdeck.widget

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import androidx.glance.GlanceId
import androidx.glance.action.ActionParameters
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.updateAll
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import io.github.almightymutsum1.torrdeck.core.engine.AppLogger
import io.github.almightymutsum1.torrdeck.core.engine.WidgetSnapshotBuilder
import io.github.almightymutsum1.torrdeck.core.model.ServerConnectionState
import io.github.almightymutsum1.torrdeck.core.model.ServerTransferState
import io.github.almightymutsum1.torrdeck.core.model.TorrentItem
import io.github.almightymutsum1.torrdeck.core.model.WidgetDashboardSnapshot
import io.github.almightymutsum1.torrdeck.core.network.AndroidNetworkPathMonitor
import io.github.almightymutsum1.torrdeck.core.network.DefaultTorrentClientFactory
import io.github.almightymutsum1.torrdeck.core.network.NetworkPathProviding
import io.github.almightymutsum1.torrdeck.core.network.TorrentClientFactory
import io.github.almightymutsum1.torrdeck.core.security.AndroidKeystoreCredentialStore
import io.github.almightymutsum1.torrdeck.core.security.CredentialStorageException
import io.github.almightymutsum1.torrdeck.core.security.KeyValueStorage
import io.github.almightymutsum1.torrdeck.core.security.PersistenceService
import io.github.almightymutsum1.torrdeck.core.security.ServerCredentialStoring
import io.github.almightymutsum1.torrdeck.core.security.WidgetDataStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import java.io.File
import java.time.Instant
import java.util.concurrent.TimeUnit

object WidgetRefreshRunner {
    suspend fun refreshHeadless(
        storage: KeyValueStorage,
        credentialStore: ServerCredentialStoring,
        clientFactory: TorrentClientFactory,
        networkPathProvider: NetworkPathProviding,
        snapshotDirectory: File? = null,
        snapshotStorage: KeyValueStorage? = null,
        now: Instant = Instant.now(),
        previousSnapshot: WidgetDashboardSnapshot? = null
    ): WidgetDashboardSnapshot {
        val servers = PersistenceService.loadServers(storage, credentialStore)
        val settings = PersistenceService.loadGlobalSettings(storage)
        if (servers.isEmpty()) {
            val empty = WidgetSnapshotBuilder.buildSnapshot(
                servers = emptyList(),
                torrentsByServer = emptyMap(),
                transferStateByServer = emptyMap(),
                connectionStates = emptyMap(),
                accentHex = settings.themeAccentHex,
                now = now
            )
            WidgetDataStore.saveSnapshot(
                snapshot = empty,
                overrideDirectory = snapshotDirectory,
                overrideStorage = snapshotStorage
            )
            return empty
        }

        val existingSnapshot = previousSnapshot ?: WidgetDataStore.loadSnapshot(
            overrideDirectory = snapshotDirectory,
            overrideStorage = snapshotStorage
        )

        val results = coroutineScope {
            servers.map { srv ->
                async {
                    val client = clientFactory.create(srv, networkPathProvider)
                    try {
                        val res = client.syncForWidget()
                        Triple(
                            srv.id,
                            res.torrents to res.transferState,
                            ServerConnectionState.Connected(res.version) as ServerConnectionState
                        )
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (e: Exception) {
                        Triple(
                            srv.id,
                            emptyList<TorrentItem>() to ServerTransferState(),
                            ServerConnectionState.Error(e.message ?: "同步失败") as ServerConnectionState
                        )
                    } finally {
                        client.close()
                    }
                }
            }.awaitAll()
        }

        val torrentsByServer = mutableMapOf<String, List<TorrentItem>>()
        val transferByServer = mutableMapOf<String, ServerTransferState>()
        val connByServer = mutableMapOf<String, ServerConnectionState>()
        for ((id, pair, conn) in results) {
            torrentsByServer[id] = pair.first
            transferByServer[id] = pair.second
            connByServer[id] = conn
        }

        val snapshot = WidgetSnapshotBuilder.buildSnapshot(
            servers = servers,
            torrentsByServer = torrentsByServer,
            transferStateByServer = transferByServer,
            connectionStates = connByServer,
            accentHex = settings.themeAccentHex,
            now = now,
            previousSnapshot = existingSnapshot
        )
        WidgetDataStore.saveSnapshot(
            snapshot = snapshot,
            overrideDirectory = snapshotDirectory,
            overrideStorage = snapshotStorage
        )
        return snapshot
    }
}

class WidgetRefreshWorker(
    context: Context,
    params: WorkerParameters
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val appContext = applicationContext
        val storage = PersistenceService.defaultStorage(appContext)
        // Never fall back to an empty in-memory credential store on Keystore errors,
        // otherwise headless refresh would hit qBittorrent/Transmission with blank passwords
        // and risk triggering IP bans.
        val creds: ServerCredentialStoring = try {
            AndroidKeystoreCredentialStore(appContext)
        } catch (e: Throwable) {
            AppLogger.shared.error(
                "Widget",
                "安全凭证库不可用，已中止小组件后台刷新以防触发鉴权封禁: ${e.message ?: e.javaClass.simpleName}"
            )
            return Result.failure()
        }
        val networkMonitor = AndroidNetworkPathMonitor(appContext)
        return try {
            val previousSnapshot = WidgetDataStore.loadSnapshot(appContext)
            val snapshot = WidgetRefreshRunner.refreshHeadless(
                storage = storage,
                credentialStore = creds,
                clientFactory = DefaultTorrentClientFactory(),
                networkPathProvider = networkMonitor,
                previousSnapshot = previousSnapshot
            )
            WidgetDataStore.saveSnapshot(appContext, snapshot)
            TorrDeckOverviewWidget().updateAll(appContext)
            TorrDeckServerWidget().updateAll(appContext)
            AppLogger.shared.info("Widget", "后台刷新小组件成功 (${snapshot.onlineServerCount}/${snapshot.totalServerCount} 在线)")
            Result.success()
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: CredentialStorageException) {
            AppLogger.shared.error("Widget", "读取服务器凭证失败，已中止小组件刷新: ${e.message}")
            Result.failure()
        } catch (e: Exception) {
            AppLogger.shared.error("Widget", "后台刷新小组件失败: ${e.message}")
            Result.retry()
        } finally {
            networkMonitor.unregister()
        }
    }

    companion object {
        const val UNIQUE_WORK_NAME = "torrdeck_widget_refresh_work"
        const val PERIODIC_WORK_NAME = "torrdeck_widget_periodic_refresh_work"
        const val PERIODIC_INTERVAL_MINUTES = 15L

        private fun networkConstraints(): Constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()

        fun enqueueNow(context: Context) {
            val request = OneTimeWorkRequestBuilder<WidgetRefreshWorker>()
                .setConstraints(networkConstraints())
                .build()
            WorkManager.getInstance(context.applicationContext)
                .enqueueUniqueWork(UNIQUE_WORK_NAME, ExistingWorkPolicy.REPLACE, request)
        }

        fun schedulePeriodic(context: Context) {
            val request = PeriodicWorkRequestBuilder<WidgetRefreshWorker>(
                PERIODIC_INTERVAL_MINUTES,
                TimeUnit.MINUTES
            )
                .setConstraints(networkConstraints())
                .build()
            WorkManager.getInstance(context.applicationContext)
                .enqueueUniquePeriodicWork(
                    PERIODIC_WORK_NAME,
                    ExistingPeriodicWorkPolicy.KEEP,
                    request
                )
        }

        fun hasActiveWidgets(context: Context): Boolean {
            val appContext = context.applicationContext
            val manager = AppWidgetManager.getInstance(appContext) ?: return false
            val overviewIds = manager.getAppWidgetIds(
                ComponentName(appContext, TorrDeckOverviewWidgetReceiver::class.java)
            )
            val serverIds = manager.getAppWidgetIds(
                ComponentName(appContext, TorrDeckServerWidgetReceiver::class.java)
            )
            return overviewIds.isNotEmpty() || serverIds.isNotEmpty()
        }

        fun cancelPeriodicIfNoWidgets(context: Context) {
            if (!hasActiveWidgets(context)) {
                WorkManager.getInstance(context.applicationContext)
                    .cancelUniqueWork(PERIODIC_WORK_NAME)
            }
        }
    }
}

class WidgetRefreshActionCallback : ActionCallback {
    override suspend fun onAction(
        context: Context,
        glanceId: GlanceId,
        parameters: ActionParameters
    ) {
        try {
            WidgetRefreshWorker.enqueueNow(context)
        } catch (_: Throwable) {
        }
        try {
            TorrDeckOverviewWidget().updateAll(context)
            TorrDeckServerWidget().updateAll(context)
        } catch (_: Throwable) {
        }
    }
}

class WidgetCycleServerActionCallback : ActionCallback {
    override suspend fun onAction(
        context: Context,
        glanceId: GlanceId,
        parameters: ActionParameters
    ) {
        val appWidgetId = try {
            GlanceAppWidgetManager(context).getAppWidgetId(glanceId)
        } catch (_: Throwable) {
            0
        }
        if (appWidgetId > 0) {
            WidgetServerPrefs.cycleToNextServer(context, appWidgetId)
        }
        try {
            TorrDeckServerWidget().update(context, glanceId)
        } catch (_: Throwable) {
        }
    }
}

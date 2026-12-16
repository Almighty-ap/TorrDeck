package io.github.almightymutsum1.torrdeck

import android.app.Application
import androidx.glance.appwidget.updateAll
import io.github.almightymutsum1.torrdeck.core.engine.AppLogger
import io.github.almightymutsum1.torrdeck.core.network.AndroidNetworkPathMonitor
import io.github.almightymutsum1.torrdeck.core.network.DefaultTorrentClientFactory
import io.github.almightymutsum1.torrdeck.core.network.IPGeoService
import io.github.almightymutsum1.torrdeck.core.network.TorrentClientFactory
import io.github.almightymutsum1.torrdeck.core.security.AndroidKeystoreCredentialStore
import io.github.almightymutsum1.torrdeck.core.security.KeyValueStorage
import io.github.almightymutsum1.torrdeck.core.security.PersistenceService
import io.github.almightymutsum1.torrdeck.core.security.ServerCredentialStoring
import io.github.almightymutsum1.torrdeck.core.security.UnavailableCredentialStore
import io.github.almightymutsum1.torrdeck.core.security.WidgetDataStore
import io.github.almightymutsum1.torrdeck.ui.viewmodel.AppState
import io.github.almightymutsum1.torrdeck.ui.viewmodel.GeoLookupService
import io.github.almightymutsum1.torrdeck.widget.TorrDeckOverviewWidget
import io.github.almightymutsum1.torrdeck.widget.TorrDeckServerWidget
import io.github.almightymutsum1.torrdeck.widget.WidgetRefreshWorker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class TorrDeckApplication : Application() {

    val storage: KeyValueStorage by lazy {
        PersistenceService.defaultStorage(this)
    }

    val credentialStore: ServerCredentialStoring by lazy {
        try {
            AndroidKeystoreCredentialStore(this)
        } catch (e: Throwable) {
            AppLogger.shared.error(
                "Security",
                "Android Keystore 初始化失败，已禁用凭证静默降级: ${e.message ?: e.javaClass.simpleName}"
            )
            UnavailableCredentialStore(e)
        }
    }

    val networkPathMonitor: AndroidNetworkPathMonitor by lazy {
        AndroidNetworkPathMonitor(this)
    }

    val clientFactory: TorrentClientFactory by lazy {
        DefaultTorrentClientFactory()
    }

    val ipGeoService: IPGeoService by lazy {
        IPGeoService.shared
    }

    private val widgetSyncScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        try {
            if (WidgetRefreshWorker.hasActiveWidgets(this)) {
                WidgetRefreshWorker.schedulePeriodic(this)
            }
        } catch (_: Throwable) {
        }
    }

    val appState: AppState by lazy {
        AppState(
            storage = storage,
            credentialStore = credentialStore,
            clientFactory = clientFactory,
            networkPathProvider = networkPathMonitor,
            geoLookupService = GeoLookupService { ip -> ipGeoService.lookup(ip) },
            customImagesDir = filesDir,
            onWidgetSnapshotUpdated = { snapshot ->
                widgetSyncScope.launch {
                    WidgetDataStore.saveSnapshot(this@TorrDeckApplication, snapshot)
                    try {
                        TorrDeckOverviewWidget().updateAll(this@TorrDeckApplication)
                        TorrDeckServerWidget().updateAll(this@TorrDeckApplication)
                    } catch (_: Throwable) {
                    }
                }
            }
        )
    }

    override fun onTerminate() {
        super.onTerminate()
        networkPathMonitor.unregister()
    }
}

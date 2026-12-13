package io.github.almightymutsum1.torrdeck.widget

import android.content.Context
import io.github.almightymutsum1.torrdeck.core.security.AndroidKeystoreCredentialStore
import io.github.almightymutsum1.torrdeck.core.security.InMemoryCredentialStore
import io.github.almightymutsum1.torrdeck.core.security.PersistenceService
import io.github.almightymutsum1.torrdeck.core.security.WidgetDataStore

object WidgetServerPrefs {
    private const val KEY_PREFIX = "server_widget_id_"

    fun getServerId(context: Context, appWidgetId: Int): String? {
        if (appWidgetId <= 0) return null
        val prefs = context.applicationContext.getSharedPreferences(
            WidgetDataStore.WIDGET_PREFS_NAME,
            Context.MODE_PRIVATE
        )
        return prefs.getString("$KEY_PREFIX$appWidgetId", null)?.takeIf { it.isNotBlank() }
    }

    fun setServerId(context: Context, appWidgetId: Int, serverId: String?) {
        if (appWidgetId <= 0) return
        val prefs = context.applicationContext.getSharedPreferences(
            WidgetDataStore.WIDGET_PREFS_NAME,
            Context.MODE_PRIVATE
        )
        val editor = prefs.edit()
        if (serverId.isNullOrBlank()) {
            editor.remove("$KEY_PREFIX$appWidgetId")
        } else {
            editor.putString("$KEY_PREFIX$appWidgetId", serverId)
        }
        editor.apply()
    }

    fun clearServerId(context: Context, appWidgetId: Int) {
        if (appWidgetId <= 0) return
        val prefs = context.applicationContext.getSharedPreferences(
            WidgetDataStore.WIDGET_PREFS_NAME,
            Context.MODE_PRIVATE
        )
        prefs.edit().remove("$KEY_PREFIX$appWidgetId").apply()
    }

    fun cycleToNextServer(context: Context, appWidgetId: Int): String? {
        val snapshot = WidgetDataStore.loadSnapshot(context)
        val serverIds: List<String> = if (snapshot != null && snapshot.servers.isNotEmpty()) {
            snapshot.servers.map { it.id }
        } else {
            val storage = PersistenceService.defaultStorage(context)
            val creds = try {
                AndroidKeystoreCredentialStore(context)
            } catch (_: Throwable) {
                InMemoryCredentialStore()
            }
            PersistenceService.loadServers(storage, creds).map { it.id }
        }
        if (serverIds.isEmpty()) return null
        val currentId = getServerId(context, appWidgetId)
            ?: snapshot?.resolvedServer(null)?.id
        val currentIdx = serverIds.indexOfFirst { it.equals(currentId, ignoreCase = true) }
        val nextIdx = if (currentIdx < 0) 0 else (currentIdx + 1) % serverIds.size
        val nextId = serverIds[nextIdx]
        setServerId(context, appWidgetId, nextId)
        return nextId
    }
}

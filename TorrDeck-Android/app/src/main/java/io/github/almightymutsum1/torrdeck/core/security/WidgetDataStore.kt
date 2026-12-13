package io.github.almightymutsum1.torrdeck.core.security

import android.content.Context
import io.github.almightymutsum1.torrdeck.core.model.TorrDeckJson
import io.github.almightymutsum1.torrdeck.core.model.TorrDeckWidgetConstants
import io.github.almightymutsum1.torrdeck.core.model.WidgetDashboardSnapshot
import kotlinx.serialization.encodeToString
import java.io.File

object WidgetDataStore {
    const val WIDGET_PREFS_NAME = "torrdeck_widget_prefs"

    fun snapshotFile(directory: File): File =
        File(directory, TorrDeckWidgetConstants.SNAPSHOT_FILE_NAME)

    fun saveSnapshot(
        snapshot: WidgetDashboardSnapshot,
        overrideDirectory: File? = null,
        overrideStorage: KeyValueStorage? = null
    ) {
        val json = TorrDeckJson.compact.encodeToString(snapshot)
        if (overrideDirectory != null) {
            overrideDirectory.mkdirs()
            val target = snapshotFile(overrideDirectory)
            val tmp = File(overrideDirectory, "${TorrDeckWidgetConstants.SNAPSHOT_FILE_NAME}.tmp")
            tmp.writeText(json, Charsets.UTF_8)
            if (!tmp.renameTo(target)) {
                target.writeText(json, Charsets.UTF_8)
                tmp.delete()
            }
        }
        overrideStorage?.putString(TorrDeckWidgetConstants.SNAPSHOT_STORAGE_KEY, json)
    }

    fun loadSnapshot(
        overrideDirectory: File? = null,
        overrideStorage: KeyValueStorage? = null
    ): WidgetDashboardSnapshot? {
        if (overrideDirectory != null) {
            val target = snapshotFile(overrideDirectory)
            if (target.exists()) {
                try {
                    return TorrDeckJson.compact.decodeFromString<WidgetDashboardSnapshot>(
                        target.readText(Charsets.UTF_8)
                    )
                } catch (_: Exception) {
                }
            }
        }
        val stored = overrideStorage?.getString(TorrDeckWidgetConstants.SNAPSHOT_STORAGE_KEY)
        if (!stored.isNullOrEmpty()) {
            try {
                return TorrDeckJson.compact.decodeFromString<WidgetDashboardSnapshot>(stored)
            } catch (_: Exception) {
            }
        }
        return null
    }

    fun saveSnapshot(context: Context, snapshot: WidgetDashboardSnapshot) {
        val widgetDir = File(context.applicationContext.filesDir, "widget")
        val storage = SharedPreferencesKeyValueStorage(
            context.applicationContext.getSharedPreferences(WIDGET_PREFS_NAME, Context.MODE_PRIVATE)
        )
        saveSnapshot(snapshot, overrideDirectory = widgetDir, overrideStorage = storage)
    }

    fun loadSnapshot(context: Context): WidgetDashboardSnapshot? {
        val widgetDir = File(context.applicationContext.filesDir, "widget")
        val storage = SharedPreferencesKeyValueStorage(
            context.applicationContext.getSharedPreferences(WIDGET_PREFS_NAME, Context.MODE_PRIVATE)
        )
        return loadSnapshot(overrideDirectory = widgetDir, overrideStorage = storage)
    }
}

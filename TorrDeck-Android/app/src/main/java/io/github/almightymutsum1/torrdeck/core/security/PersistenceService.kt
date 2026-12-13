package io.github.almightymutsum1.torrdeck.core.security

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import io.github.almightymutsum1.torrdeck.core.engine.AppLogger
import io.github.almightymutsum1.torrdeck.core.model.BackupArchive
import io.github.almightymutsum1.torrdeck.core.model.GlobalSettings
import io.github.almightymutsum1.torrdeck.core.model.ServerConfig
import io.github.almightymutsum1.torrdeck.core.model.SpeedSample
import io.github.almightymutsum1.torrdeck.core.model.TorrDeckJson
import kotlinx.serialization.encodeToString
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.time.Instant

interface KeyValueStorage {
    fun getString(key: String): String?
    fun putString(key: String, value: String)
    fun remove(key: String)
}

class InMemoryKeyValueStorage : KeyValueStorage {
    private val map = mutableMapOf<String, String>()

    override fun getString(key: String): String? = synchronized(map) { map[key] }

    override fun putString(key: String, value: String) = synchronized(map) {
        map[key] = value
    }

    override fun remove(key: String) = synchronized(map) {
        map.remove(key)
        Unit
    }
}

class SharedPreferencesKeyValueStorage(
    private val prefs: SharedPreferences
) : KeyValueStorage {
    override fun getString(key: String): String? = prefs.getString(key, null)

    override fun putString(key: String, value: String) {
        prefs.edit().putString(key, value).apply()
    }

    override fun remove(key: String) {
        prefs.edit().remove(key).apply()
    }
}

object PersistenceService {
    const val PREFS_NAME = "torrdeck_preferences"
    const val SAVED_SERVERS_KEY = "savedServers"
    const val SAVED_GLOBAL_DATA_KEY = "savedGlobalData"
    const val SPEED_HISTORY_KEY = "speedHistoryByServer"
    const val CUSTOM_BACKGROUND_FILE = "custom_background.jpg"
    const val CUSTOM_DRAWER_BACKGROUND_FILE = "custom_drawer_background.jpg"

    private val imageCacheLock = Any()
    private val imageCache = mutableMapOf<Boolean, Bitmap>()

    fun defaultStorage(context: Context): KeyValueStorage =
        SharedPreferencesKeyValueStorage(
            context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        )

    fun loadServers(
        storage: KeyValueStorage,
        credentialStore: ServerCredentialStoring
    ): List<ServerConfig> {
        val raw = storage.getString(SAVED_SERVERS_KEY) ?: return emptyList()
        val decoded = try {
            TorrDeckJson.compact.decodeFromString<List<ServerConfig>>(raw).toMutableList()
        } catch (_: Exception) {
            return emptyList()
        }

        var migratedCount = 0
        val sanitizedForDisk = decoded.toMutableList()
        var needsDiskScrub = false

        for (idx in decoded.indices) {
            var server = decoded[idx]
            var diskServer = sanitizedForDisk[idx]
            val serverID = server.id
            val legacyPlaintextPassword = server.password

            if (legacyPlaintextPassword.isNotEmpty()) {
                credentialStore.setPassword(legacyPlaintextPassword, serverID)
                diskServer = diskServer.copy(password = "")
                migratedCount += 1
                needsDiskScrub = true
            } else {
                val storedPassword = credentialStore.password(serverID)
                if (!storedPassword.isNullOrEmpty()) {
                    server = server.copy(password = storedPassword)
                }
            }

            val headerSecrets = credentialStore.headerSecrets(serverID).toMutableMap()
            var headerSecretsDirty = false
            val hydratedHeaders = server.customHeaders.toMutableList()
            val diskHeaders = diskServer.customHeaders.toMutableList()

            for (hIdx in hydratedHeaders.indices) {
                val header = hydratedHeaders[hIdx]
                if (!header.isSensitive) continue
                if (header.value.isNotEmpty()) {
                    headerSecrets[header.id] = header.value
                    headerSecretsDirty = true
                    diskHeaders[hIdx] = diskHeaders[hIdx].copy(value = "")
                    needsDiskScrub = true
                } else {
                    val secret = headerSecrets[header.id]
                    if (!secret.isNullOrEmpty()) {
                        hydratedHeaders[hIdx] = header.copy(value = secret)
                    }
                }
            }

            if (headerSecretsDirty) {
                credentialStore.setHeaderSecrets(headerSecrets, serverID)
            }

            decoded[idx] = server.copy(customHeaders = hydratedHeaders)
            sanitizedForDisk[idx] = diskServer.copy(customHeaders = diskHeaders)
        }

        if (needsDiskScrub) {
            val scrubbedJson = TorrDeckJson.compact.encodeToString(sanitizedForDisk)
            storage.putString(SAVED_SERVERS_KEY, scrubbedJson)
            if (migratedCount > 0) {
                AppLogger.shared.info(
                    "Security",
                    "已将 $migratedCount 台服务器密码从本地配置无缝迁移至 Keystore"
                )
            }
        }

        return decoded
    }

    fun saveServers(
        servers: List<ServerConfig>,
        storage: KeyValueStorage,
        credentialStore: ServerCredentialStoring
    ) {
        val sanitizedForDisk = servers.map { srv ->
            if (srv.password.isEmpty()) {
                credentialStore.deletePassword(srv.id)
            } else {
                credentialStore.setPassword(srv.password, srv.id)
            }

            val headerSecrets = mutableMapOf<String, String>()
            for (header in srv.customHeaders) {
                if (header.isSensitive && header.value.isNotEmpty()) {
                    headerSecrets[header.id] = header.value
                }
            }
            if (headerSecrets.isEmpty()) {
                credentialStore.deleteHeaderSecrets(srv.id)
            } else {
                credentialStore.setHeaderSecrets(headerSecrets, srv.id)
            }

            srv.copy(
                password = "",
                customHeaders = srv.customHeaders.map { header ->
                    if (header.isSensitive) header.copy(value = "") else header
                }
            )
        }

        val json = TorrDeckJson.compact.encodeToString(sanitizedForDisk)
        storage.putString(SAVED_SERVERS_KEY, json)
    }

    fun deleteServerCredentials(
        serverId: String,
        credentialStore: ServerCredentialStoring
    ) {
        credentialStore.deletePassword(serverId)
        credentialStore.deleteHeaderSecrets(serverId)
    }

    fun loadGlobalSettings(storage: KeyValueStorage): GlobalSettings {
        val raw = storage.getString(SAVED_GLOBAL_DATA_KEY) ?: return GlobalSettings()
        var settings = try {
            TorrDeckJson.compact.decodeFromString<GlobalSettings>(raw)
        } catch (_: Exception) {
            GlobalSettings()
        }
        // Legacy 0.35 alpha migration -> 0.85
        if (settings.drawerBackgroundAlpha == 0.35) {
            settings = settings.copy(drawerBackgroundAlpha = 0.85)
            saveGlobalSettings(settings, storage)
        }
        return settings
    }

    fun saveGlobalSettings(settings: GlobalSettings, storage: KeyValueStorage) {
        storage.putString(SAVED_GLOBAL_DATA_KEY, TorrDeckJson.compact.encodeToString(settings))
    }

    fun loadSpeedHistory(storage: KeyValueStorage): Map<String, List<SpeedSample>> {
        val raw = storage.getString(SPEED_HISTORY_KEY) ?: return emptyMap()
        return try {
            TorrDeckJson.compact.decodeFromString<Map<String, List<SpeedSample>>>(raw)
        } catch (_: Exception) {
            emptyMap()
        }
    }

    fun saveSpeedHistory(history: Map<String, List<SpeedSample>>, storage: KeyValueStorage) {
        storage.putString(SPEED_HISTORY_KEY, TorrDeckJson.compact.encodeToString(history))
    }

    fun exportBackupJson(
        servers: List<ServerConfig>,
        settings: GlobalSettings,
        includeSecrets: Boolean = true,
        exportedAt: Instant = Instant.now()
    ): String {
        val exportedServers = if (includeSecrets) {
            servers
        } else {
            servers.map { srv ->
                srv.copy(
                    password = "",
                    customHeaders = srv.customHeaders.map { header ->
                        if (header.isSensitive) header.copy(value = "") else header
                    }
                )
            }
        }
        val archive = BackupArchive(
            version = "1.0.0",
            exportedAt = exportedAt,
            savedServers = exportedServers,
            savedGlobalData = settings
        )
        return TorrDeckJson.pretty.encodeToString(archive)
    }

    fun exportBackupData(
        servers: List<ServerConfig>,
        settings: GlobalSettings,
        includeSecrets: Boolean = true,
        exportedAt: Instant = Instant.now()
    ): ByteArray = exportBackupJson(servers, settings, includeSecrets, exportedAt).toByteArray(Charsets.UTF_8)

    fun importBackupData(json: String): BackupArchive =
        TorrDeckJson.compact.decodeFromString(json)

    fun importBackupData(bytes: ByteArray): BackupArchive =
        importBackupData(bytes.toString(Charsets.UTF_8))

    fun customImageFile(filesDir: File, forDrawer: Boolean): File =
        File(filesDir, if (forDrawer) CUSTOM_DRAWER_BACKGROUND_FILE else CUSTOM_BACKGROUND_FILE)

    fun hasCustomImage(filesDir: File, forDrawer: Boolean): Boolean =
        customImageFile(filesDir, forDrawer).exists()

    fun removeCustomImage(filesDir: File, forDrawer: Boolean) {
        customImageFile(filesDir, forDrawer).delete()
        synchronized(imageCacheLock) {
            imageCache.remove(forDrawer)
        }
    }

    fun saveCustomImageData(filesDir: File, data: ByteArray, forDrawer: Boolean) {
        val target = customImageFile(filesDir, forDrawer)
        target.parentFile?.mkdirs()
        val decoded = BitmapFactory.decodeByteArray(data, 0, data.size)
        if (decoded != null) {
            val normalized = normalizeBitmapOrientation(decoded, data)
            val tmpFile = File(filesDir, "${target.name}.tmp")
            FileOutputStream(tmpFile).use { fos ->
                normalized.compress(Bitmap.CompressFormat.JPEG, 90, fos)
                fos.flush()
            }
            if (!tmpFile.renameTo(target)) {
                val out = ByteArrayOutputStream()
                normalized.compress(Bitmap.CompressFormat.JPEG, 90, out)
                target.writeBytes(out.toByteArray())
                tmpFile.delete()
            }
            synchronized(imageCacheLock) {
                imageCache[forDrawer] = normalized
            }
        } else {
            synchronized(imageCacheLock) {
                imageCache.remove(forDrawer)
            }
            target.writeBytes(data)
        }
    }

    fun loadCustomBitmap(filesDir: File, forDrawer: Boolean): Bitmap? {
        synchronized(imageCacheLock) {
            imageCache[forDrawer]?.let { return it }
        }
        val target = customImageFile(filesDir, forDrawer)
        if (!target.exists()) return null
        val loaded = BitmapFactory.decodeFile(target.absolutePath) ?: return null
        synchronized(imageCacheLock) {
            imageCache[forDrawer] = loaded
        }
        return loaded
    }

    private fun normalizeBitmapOrientation(bitmap: Bitmap, rawBytes: ByteArray): Bitmap {
        val orientation = try {
            ExifInterface(ByteArrayInputStream(rawBytes))
                .getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        } catch (_: Exception) {
            ExifInterface.ORIENTATION_NORMAL
        }
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.preScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.preScale(1f, -1f)
            else -> return bitmap
        }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    }
}

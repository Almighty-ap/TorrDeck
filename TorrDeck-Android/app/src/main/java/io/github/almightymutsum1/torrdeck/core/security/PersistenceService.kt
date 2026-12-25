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
import io.github.almightymutsum1.torrdeck.core.model.SpeedLimitPreset
import io.github.almightymutsum1.torrdeck.core.model.SpeedSample
import io.github.almightymutsum1.torrdeck.core.model.TorrDeckJson
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.security.SecureRandom
import java.time.Instant
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

class EncryptedBackupPassphraseRequiredException(
    message: String = "该备份文件已加密，请输入备份密码"
) : IllegalStateException(message)

class EncryptedBackupDecryptionException(
    message: String = "备份密码错误或文件已损坏",
    cause: Throwable? = null
) : IllegalArgumentException(message, cause)

@Serializable
data class EncryptedBackupEnvelope(
    val format: String = FORMAT_ID,
    val version: Int = CURRENT_VERSION,
    val kdf: String = KDF_PBKDF2_HMAC_SHA256,
    val iterations: Int = DEFAULT_ITERATIONS,
    val salt: String,
    val nonce: String,
    val ciphertext: String,
    val tag: String
) {
    companion object {
        const val FORMAT_ID = "torrdeck-encrypted-backup"
        const val CURRENT_VERSION = 1
        const val KDF_PBKDF2_HMAC_SHA256 = "PBKDF2-HMAC-SHA256"
        const val DEFAULT_ITERATIONS = 200_000
    }
}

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

    /**
     * Reads only non-secret server metadata (IDs, names, URLs, sort order) from disk without
     * touching Android KeyStore. Safe for widget configuration screens and server ID cycling.
     */
    fun loadServerMetadataOnly(storage: KeyValueStorage): List<ServerConfig> {
        val raw = storage.getString(SAVED_SERVERS_KEY) ?: return emptyList()
        return try {
            TorrDeckJson.compact.decodeFromString<List<ServerConfig>>(raw)
        } catch (_: Exception) {
            emptyList()
        }
    }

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

        if (!credentialStore.isAvailable) {
            throw CredentialStorageException(
                "系统安全凭证库不可用，无法读取服务器凭证: ${credentialStore.unavailableReason ?: "未知原因"}"
            )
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
                try {
                    credentialStore.setPassword(legacyPlaintextPassword, serverID)
                    diskServer = diskServer.copy(password = "")
                    migratedCount += 1
                    needsDiskScrub = true
                } catch (e: Throwable) {
                    AppLogger.shared.error(
                        "Security",
                        "迁移服务器「${server.name}」密码至 Keystore 失败，暂保留原配置以防丢失: ${e.message ?: e.javaClass.simpleName}"
                    )
                }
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
            val pendingScrubHeaderIndices = mutableListOf<Int>()

            for (hIdx in hydratedHeaders.indices) {
                val header = hydratedHeaders[hIdx]
                if (!header.isSensitive) continue
                if (header.value.isNotEmpty()) {
                    headerSecrets[header.id] = header.value
                    headerSecretsDirty = true
                    pendingScrubHeaderIndices.add(hIdx)
                } else {
                    val secret = headerSecrets[header.id]
                    if (!secret.isNullOrEmpty()) {
                        hydratedHeaders[hIdx] = header.copy(value = secret)
                    }
                }
            }

            if (headerSecretsDirty) {
                try {
                    credentialStore.setHeaderSecrets(headerSecrets, serverID)
                    // Only scrub disk headers AFTER Keystore write succeeds
                    for (hIdx in pendingScrubHeaderIndices) {
                        diskHeaders[hIdx] = diskHeaders[hIdx].copy(value = "")
                    }
                    needsDiskScrub = true
                } catch (e: Throwable) {
                    AppLogger.shared.error(
                        "Security",
                        "迁移服务器「${server.name}」敏感请求头至 Keystore 失败，暂保留原配置以防丢失: ${e.message ?: e.javaClass.simpleName}"
                    )
                }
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
        if (!credentialStore.isAvailable) {
            throw CredentialStorageException(
                "系统安全凭证库不可用，拒绝保存服务器凭证: ${credentialStore.unavailableReason ?: "未知原因"}"
            )
        }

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
        var migrated = false
        // Legacy 0.35 alpha migration -> 0.85
        if (settings.drawerBackgroundAlpha == 0.35) {
            settings = settings.copy(drawerBackgroundAlpha = 0.85)
            migrated = true
        }
        // Legacy untouched 4-preset speed limits migration -> new 3-preset defaults
        val migratedSpeedPresets = SpeedLimitPreset.migrateLegacyDefaultsIfUntouched(settings.speedLimitPresets)
        if (migratedSpeedPresets != settings.speedLimitPresets) {
            settings = settings.copy(speedLimitPresets = migratedSpeedPresets)
            migrated = true
        }
        if (migrated) {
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

    fun exportEncryptedBackupJson(
        servers: List<ServerConfig>,
        settings: GlobalSettings,
        passphrase: String,
        exportedAt: Instant = Instant.now(),
        iterations: Int = EncryptedBackupEnvelope.DEFAULT_ITERATIONS
    ): String {
        require(passphrase.isNotEmpty()) { "加密备份密码不能为空" }
        val plainJsonBytes = exportBackupData(
            servers = servers,
            settings = settings,
            includeSecrets = true,
            exportedAt = exportedAt
        )
        val rng = SecureRandom()
        val salt = ByteArray(16).also { rng.nextBytes(it) }
        val nonce = ByteArray(12).also { rng.nextBytes(it) }
        val key = deriveBackupKey(passphrase, salt, iterations)

        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, nonce))
        val sealed = cipher.doFinal(plainJsonBytes)
        val tagLen = 16
        val ciphertext = sealed.copyOfRange(0, sealed.size - tagLen)
        val tag = sealed.copyOfRange(sealed.size - tagLen, sealed.size)

        val encoder = Base64.getEncoder()
        val envelope = EncryptedBackupEnvelope(
            format = EncryptedBackupEnvelope.FORMAT_ID,
            version = EncryptedBackupEnvelope.CURRENT_VERSION,
            kdf = EncryptedBackupEnvelope.KDF_PBKDF2_HMAC_SHA256,
            iterations = iterations,
            salt = encoder.encodeToString(salt),
            nonce = encoder.encodeToString(nonce),
            ciphertext = encoder.encodeToString(ciphertext),
            tag = encoder.encodeToString(tag)
        )
        return TorrDeckJson.pretty.encodeToString(envelope)
    }

    fun exportEncryptedBackupData(
        servers: List<ServerConfig>,
        settings: GlobalSettings,
        passphrase: String,
        exportedAt: Instant = Instant.now(),
        iterations: Int = EncryptedBackupEnvelope.DEFAULT_ITERATIONS
    ): ByteArray = exportEncryptedBackupJson(servers, settings, passphrase, exportedAt, iterations)
        .toByteArray(Charsets.UTF_8)

    fun isEncryptedBackup(json: String): Boolean {
        val trimmed = json.trim()
        if (!trimmed.startsWith("{")) return false
        return try {
            val env = TorrDeckJson.compact.decodeFromString<EncryptedBackupEnvelope>(trimmed)
            env.format == EncryptedBackupEnvelope.FORMAT_ID
        } catch (_: Exception) {
            false
        }
    }

    fun importBackupData(json: String, passphrase: String? = null): BackupArchive {
        if (isEncryptedBackup(json)) {
            if (passphrase.isNullOrEmpty()) {
                throw EncryptedBackupPassphraseRequiredException()
            }
            val envelope = try {
                TorrDeckJson.compact.decodeFromString<EncryptedBackupEnvelope>(json)
            } catch (e: Exception) {
                throw EncryptedBackupDecryptionException("加密备份文件格式无效", e)
            }
            if (envelope.version != EncryptedBackupEnvelope.CURRENT_VERSION ||
                envelope.kdf != EncryptedBackupEnvelope.KDF_PBKDF2_HMAC_SHA256 ||
                envelope.iterations !in 10_000..2_000_000
            ) {
                throw EncryptedBackupDecryptionException("不支持的加密备份版本或算法参数")
            }
            val plaintextBytes = try {
                val decoder = Base64.getDecoder()
                val salt = decoder.decode(envelope.salt)
                val nonce = decoder.decode(envelope.nonce)
                val ciphertext = decoder.decode(envelope.ciphertext)
                val tag = decoder.decode(envelope.tag)
                if (nonce.size != 12 || tag.size != 16) {
                    throw EncryptedBackupDecryptionException("加密备份参数长度无效")
                }
                val combined = ByteArray(ciphertext.size + tag.size)
                System.arraycopy(ciphertext, 0, combined, 0, ciphertext.size)
                System.arraycopy(tag, 0, combined, ciphertext.size, tag.size)

                val key = deriveBackupKey(passphrase, salt, envelope.iterations)
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, nonce))
                cipher.doFinal(combined)
            } catch (e: EncryptedBackupDecryptionException) {
                throw e
            } catch (e: Exception) {
                throw EncryptedBackupDecryptionException("备份密码错误或文件已损坏", e)
            }
            return normalizeImportedBackup(
                TorrDeckJson.compact.decodeFromString(plaintextBytes.toString(Charsets.UTF_8))
            )
        }
        return normalizeImportedBackup(TorrDeckJson.compact.decodeFromString(json))
    }

    private fun normalizeImportedBackup(archive: BackupArchive): BackupArchive {
        val migratedSpeedPresets = SpeedLimitPreset.migrateLegacyDefaultsIfUntouched(
            archive.savedGlobalData.speedLimitPresets
        )
        return if (migratedSpeedPresets != archive.savedGlobalData.speedLimitPresets) {
            archive.copy(
                savedGlobalData = archive.savedGlobalData.copy(
                    speedLimitPresets = migratedSpeedPresets
                )
            )
        } else {
            archive
        }
    }

    fun importBackupData(bytes: ByteArray, passphrase: String? = null): BackupArchive =
        importBackupData(bytes.toString(Charsets.UTF_8), passphrase)

    private fun deriveBackupKey(passphrase: String, salt: ByteArray, iterations: Int): SecretKeySpec {
        val spec = PBEKeySpec(passphrase.toCharArray(), salt, iterations, 256)
        val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val derived = factory.generateSecret(spec).encoded
        spec.clearPassword()
        return SecretKeySpec(derived, "AES")
    }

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

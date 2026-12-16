package io.github.almightymutsum1.torrdeck.core.security

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import io.github.almightymutsum1.torrdeck.core.model.TorrDeckJson
import kotlinx.serialization.encodeToString
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Hardware-backed credential store using the standard Android KeyStore API (AES-256-GCM)
 * directly on API 29+, avoiding the deprecated androidx.security:security-crypto library.
 */
class AndroidKeystoreCredentialStore internal constructor(
    private val prefs: SharedPreferences,
    private val keyAlias: String = DEFAULT_KEY_ALIAS,
    private val keyProvider: (() -> SecretKey)? = null
) : ServerCredentialStoring {
    constructor(
        context: Context,
        prefsFileName: String = DEFAULT_PREFS_NAME,
        keyAlias: String = DEFAULT_KEY_ALIAS,
        keyProvider: (() -> SecretKey)? = null
    ) : this(
        prefs = context.applicationContext.getSharedPreferences(prefsFileName, Context.MODE_PRIVATE),
        keyAlias = keyAlias,
        keyProvider = keyProvider
    )

    private val lock = Any()

    init {
        // Eagerly verify the KeyStore / SecretKey is accessible so initialization fails fast
        // instead of silently degrading later.
        try {
            resolveSecretKey()
        } catch (e: CredentialStorageException) {
            throw e
        } catch (e: Throwable) {
            throw CredentialStorageException("初始化 Android Keystore 密钥失败: ${e.message ?: e.javaClass.simpleName}", e)
        }
    }

    private fun resolveSecretKey(): SecretKey {
        keyProvider?.let { return it() }
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = keyStore.getKey(keyAlias, null) as? SecretKey
        if (existing != null) return existing

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            keyAlias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    private fun encrypt(plaintext: String): String {
        return try {
            val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, resolveSecretKey())
            val iv = cipher.iv
            val ciphertext = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
            val combined = ByteArray(iv.size + ciphertext.size)
            System.arraycopy(iv, 0, combined, 0, iv.size)
            System.arraycopy(ciphertext, 0, combined, iv.size, ciphertext.size)
            CIPHERTEXT_PREFIX + Base64.getEncoder().encodeToString(combined)
        } catch (e: CredentialStorageException) {
            throw e
        } catch (e: Throwable) {
            throw CredentialStorageException("加密凭证失败: ${e.message ?: e.javaClass.simpleName}", e)
        }
    }

    private fun decrypt(encoded: String): String {
        if (!encoded.startsWith(CIPHERTEXT_PREFIX)) {
            throw CredentialStorageException("凭证存储格式已损坏或版本不兼容")
        }
        return try {
            val raw = Base64.getDecoder().decode(encoded.removePrefix(CIPHERTEXT_PREFIX))
            if (raw.size <= GCM_IV_BYTES) {
                throw CredentialStorageException("加密凭证数据长度无效")
            }
            val iv = raw.copyOfRange(0, GCM_IV_BYTES)
            val ciphertext = raw.copyOfRange(GCM_IV_BYTES, raw.size)
            val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, resolveSecretKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
            String(cipher.doFinal(ciphertext), Charsets.UTF_8)
        } catch (e: CredentialStorageException) {
            throw e
        } catch (e: Throwable) {
            throw CredentialStorageException("解密凭证失败: ${e.message ?: e.javaClass.simpleName}", e)
        }
    }

    override fun password(serverId: String): String? = synchronized(lock) {
        val raw = prefs.getString(passwordKey(serverId), null) ?: return@synchronized null
        decrypt(raw)
    }

    override fun setPassword(password: String, serverId: String) = synchronized(lock) {
        val editor = prefs.edit()
        if (password.isEmpty()) {
            editor.remove(passwordKey(serverId))
        } else {
            editor.putString(passwordKey(serverId), encrypt(password))
        }
        if (!editor.commit()) {
            throw CredentialStorageException("写入安全凭证存储失败 (SharedPreferences commit 返回 false)")
        }
    }

    override fun deletePassword(serverId: String) = synchronized(lock) {
        if (!prefs.edit().remove(passwordKey(serverId)).commit()) {
            throw CredentialStorageException("删除服务器密码凭证失败")
        }
    }

    override fun headerSecrets(serverId: String): Map<String, String> = synchronized(lock) {
        val raw = prefs.getString(headerSecretsKey(serverId), null) ?: return@synchronized emptyMap()
        val decrypted = decrypt(raw)
        return@synchronized try {
            TorrDeckJson.compact.decodeFromString<Map<String, String>>(decrypted)
                .filterValues { it.isNotEmpty() }
        } catch (e: Exception) {
            throw CredentialStorageException("解析敏感请求头凭证失败: ${e.message ?: e.javaClass.simpleName}", e)
        }
    }

    override fun setHeaderSecrets(secrets: Map<String, String>, serverId: String) = synchronized(lock) {
        val filtered = secrets.filterValues { it.isNotEmpty() }
        val editor = prefs.edit()
        if (filtered.isEmpty()) {
            editor.remove(headerSecretsKey(serverId))
        } else {
            val encodedJson = TorrDeckJson.compact.encodeToString(filtered)
            editor.putString(headerSecretsKey(serverId), encrypt(encodedJson))
        }
        if (!editor.commit()) {
            throw CredentialStorageException("写入敏感请求头凭证失败 (SharedPreferences commit 返回 false)")
        }
    }

    override fun deleteHeaderSecrets(serverId: String) = synchronized(lock) {
        if (!prefs.edit().remove(headerSecretsKey(serverId)).commit()) {
            throw CredentialStorageException("删除敏感请求头凭证失败")
        }
    }

    private fun passwordKey(serverId: String): String = "pw_$serverId"
    private fun headerSecretsKey(serverId: String): String = "hdr_$serverId"

    companion object {
        const val DEFAULT_PREFS_NAME = "torrdeck_keystore_credentials_v2"
        const val DEFAULT_KEY_ALIAS = "io.github.almightymutsum1.torrdeck.credentials.aes256gcm"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val AES_GCM_TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_IV_BYTES = 12
        private const val GCM_TAG_BITS = 128
        private const val CIPHERTEXT_PREFIX = "v1:"
    }
}

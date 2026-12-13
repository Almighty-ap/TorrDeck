package io.github.almightymutsum1.torrdeck.core.security

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import io.github.almightymutsum1.torrdeck.core.model.TorrDeckJson
import kotlinx.serialization.encodeToString

class AndroidKeystoreCredentialStore(
    context: Context,
    prefsFileName: String = DEFAULT_PREFS_NAME
) : ServerCredentialStoring {
    private val lock = Any()
    private val prefs: SharedPreferences

    init {
        val appContext = context.applicationContext
        val masterKey = MasterKey.Builder(appContext)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        prefs = EncryptedSharedPreferences.create(
            appContext,
            prefsFileName,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    }

    override fun password(serverId: String): String? = synchronized(lock) {
        prefs.getString(passwordKey(serverId), null)
    }

    override fun setPassword(password: String, serverId: String) = synchronized(lock) {
        val editor = prefs.edit()
        if (password.isEmpty()) {
            editor.remove(passwordKey(serverId))
        } else {
            editor.putString(passwordKey(serverId), password)
        }
        editor.commit()
        Unit
    }

    override fun deletePassword(serverId: String) = synchronized(lock) {
        prefs.edit().remove(passwordKey(serverId)).commit()
        Unit
    }

    override fun headerSecrets(serverId: String): Map<String, String> = synchronized(lock) {
        val raw = prefs.getString(headerSecretsKey(serverId), null) ?: return emptyMap()
        return try {
            TorrDeckJson.compact.decodeFromString<Map<String, String>>(raw)
                .filterValues { it.isNotEmpty() }
        } catch (_: Exception) {
            emptyMap()
        }
    }

    override fun setHeaderSecrets(secrets: Map<String, String>, serverId: String) = synchronized(lock) {
        val filtered = secrets.filterValues { it.isNotEmpty() }
        val editor = prefs.edit()
        if (filtered.isEmpty()) {
            editor.remove(headerSecretsKey(serverId))
        } else {
            editor.putString(headerSecretsKey(serverId), TorrDeckJson.compact.encodeToString(filtered))
        }
        editor.commit()
        Unit
    }

    override fun deleteHeaderSecrets(serverId: String) = synchronized(lock) {
        prefs.edit().remove(headerSecretsKey(serverId)).commit()
        Unit
    }

    private fun passwordKey(serverId: String): String = "pw_$serverId"
    private fun headerSecretsKey(serverId: String): String = "hdr_$serverId"

    companion object {
        const val DEFAULT_PREFS_NAME = "torrdeck_keystore_credentials"
    }
}

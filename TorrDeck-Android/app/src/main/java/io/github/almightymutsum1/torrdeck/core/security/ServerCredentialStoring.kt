package io.github.almightymutsum1.torrdeck.core.security

class CredentialStorageException(
    message: String,
    cause: Throwable? = null
) : RuntimeException(message, cause)

interface ServerCredentialStoring {
    val isAvailable: Boolean get() = true
    val unavailableReason: String? get() = null

    fun password(serverId: String): String?
    fun setPassword(password: String, serverId: String)
    fun deletePassword(serverId: String)
    fun headerSecrets(serverId: String): Map<String, String>
    fun setHeaderSecrets(secrets: Map<String, String>, serverId: String)
    fun deleteHeaderSecrets(serverId: String)
}

/**
 * Explicit fail-closed store used when Android Keystore cannot be initialized.
 * Never silently falls back to volatile in-memory storage or blank credentials.
 */
class UnavailableCredentialStore(
    val cause: Throwable
) : ServerCredentialStoring {
    override val isAvailable: Boolean = false
    override val unavailableReason: String =
        cause.message?.takeIf { it.isNotBlank() } ?: cause.javaClass.simpleName

    private fun fail(): Nothing =
        throw CredentialStorageException("系统安全凭证库不可用: $unavailableReason", cause)

    override fun password(serverId: String): String? = fail()
    override fun setPassword(password: String, serverId: String): Unit = fail()
    override fun deletePassword(serverId: String): Unit = fail()
    override fun headerSecrets(serverId: String): Map<String, String> = fail()
    override fun setHeaderSecrets(secrets: Map<String, String>, serverId: String): Unit = fail()
    override fun deleteHeaderSecrets(serverId: String): Unit = fail()
}

class InMemoryCredentialStore : ServerCredentialStoring {
    private val lock = Any()
    private val passwords = mutableMapOf<String, String>()
    private val headers = mutableMapOf<String, Map<String, String>>()

    override fun password(serverId: String): String? = synchronized(lock) {
        passwords[serverId]
    }

    override fun setPassword(password: String, serverId: String) {
        synchronized(lock) {
            if (password.isEmpty()) {
                passwords.remove(serverId)
            } else {
                passwords[serverId] = password
            }
        }
    }

    override fun deletePassword(serverId: String) {
        synchronized(lock) {
            passwords.remove(serverId)
        }
    }

    override fun headerSecrets(serverId: String): Map<String, String> = synchronized(lock) {
        headers[serverId].orEmpty()
    }

    override fun setHeaderSecrets(secrets: Map<String, String>, serverId: String) {
        synchronized(lock) {
            val filtered = secrets.filterValues { it.isNotEmpty() }
            if (filtered.isEmpty()) {
                headers.remove(serverId)
            } else {
                headers[serverId] = filtered
            }
        }
    }

    override fun deleteHeaderSecrets(serverId: String) = synchronized(lock) {
        headers.remove(serverId)
        Unit
    }
}

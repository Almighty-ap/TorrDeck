package io.github.almightymutsum1.torrdeck.core.security

interface ServerCredentialStoring {
    fun password(serverId: String): String?
    fun setPassword(password: String, serverId: String)
    fun deletePassword(serverId: String)
    fun headerSecrets(serverId: String): Map<String, String>
    fun setHeaderSecrets(secrets: Map<String, String>, serverId: String)
    fun deleteHeaderSecrets(serverId: String)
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

package io.github.almightymutsum1.torrdeck.core.model

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import java.net.URI

@Serializable(with = ServerTypeSerializer::class)
enum class ServerType(val rawValue: String) {
    QBITTORRENT("qb"),
    TRANSMISSION("tr");

    val id: String get() = rawValue

    val displayName: String
        get() = when (this) {
            QBITTORRENT -> "qBittorrent"
            TRANSMISSION -> "Transmission"
        }

    val assetImageName: String
        get() = when (this) {
            QBITTORRENT -> "qbittorrent"
            TRANSMISSION -> "transmission"
        }

    companion object {
        fun fromRaw(raw: String): ServerType =
            entries.firstOrNull { it.rawValue == raw } ?: QBITTORRENT
    }
}

object ServerTypeSerializer : KSerializer<ServerType> {
    override val descriptor: SerialDescriptor =
        PrimitiveSerialDescriptor("ServerType", PrimitiveKind.STRING)

    override fun serialize(encoder: Encoder, value: ServerType) {
        encoder.encodeString(value.rawValue)
    }

    override fun deserialize(decoder: Decoder): ServerType =
        ServerType.fromRaw(decoder.decodeString())
}

@Serializable(with = ServerEndpointRouteSerializer::class)
enum class ServerEndpointRoute(val rawValue: String) {
    LOCAL("local"),
    REMOTE("remote");

    val badgeLabel: String
        get() = when (this) {
            LOCAL -> "内网"
            REMOTE -> "公网"
        }

    companion object {
        fun fromRaw(raw: String): ServerEndpointRoute =
            entries.firstOrNull { it.rawValue == raw } ?: REMOTE
    }
}

object ServerEndpointRouteSerializer : KSerializer<ServerEndpointRoute> {
    override val descriptor: SerialDescriptor =
        PrimitiveSerialDescriptor("ServerEndpointRoute", PrimitiveKind.STRING)

    override fun serialize(encoder: Encoder, value: ServerEndpointRoute) {
        encoder.encodeString(value.rawValue)
    }

    override fun deserialize(decoder: Decoder): ServerEndpointRoute =
        ServerEndpointRoute.fromRaw(decoder.decodeString())
}

@Serializable(with = HeaderScopeSerializer::class)
enum class HeaderScope(val rawValue: String) {
    ALL("all"),
    REMOTE_ONLY("remoteOnly"),
    LOCAL_ONLY("localOnly");

    val id: String get() = rawValue

    val displayName: String
        get() = when (this) {
            ALL -> "全部线路"
            REMOTE_ONLY -> "仅公网/主地址"
            LOCAL_ONLY -> "仅内网地址"
        }

    fun matches(route: ServerEndpointRoute): Boolean = when (this) {
        ALL -> true
        REMOTE_ONLY -> route == ServerEndpointRoute.REMOTE
        LOCAL_ONLY -> route == ServerEndpointRoute.LOCAL
    }

    companion object {
        fun fromRaw(raw: String): HeaderScope =
            entries.firstOrNull { it.rawValue == raw } ?: REMOTE_ONLY
    }
}

object HeaderScopeSerializer : KSerializer<HeaderScope> {
    override val descriptor: SerialDescriptor =
        PrimitiveSerialDescriptor("HeaderScope", PrimitiveKind.STRING)

    override fun serialize(encoder: Encoder, value: HeaderScope) {
        encoder.encodeString(value.rawValue)
    }

    override fun deserialize(decoder: Decoder): HeaderScope =
        HeaderScope.fromRaw(decoder.decodeString())
}

@Serializable
data class ServerCustomHeader(
    val id: String = newUuidString(),
    val key: String = "",
    val value: String = "",
    val isSensitive: Boolean = true,
    val scope: HeaderScope = HeaderScope.REMOTE_ONLY
)

@Serializable
private data class ServerConfigSurrogate(
    val id: String = newUuidString(),
    val name: String = "",
    val url: String = "",
    val localURL: String = "",
    val preferLocalURL: Boolean = true,
    val username: String = "",
    val password: String = "",
    val type: ServerType = ServerType.QBITTORRENT,
    val group: String = "默认分组",
    val isDefault: Boolean = false,
    val sortOrder: Int = 0,
    val allowInvalidTLS: Boolean = false,
    val customHeaders: List<ServerCustomHeader> = emptyList()
)

object ServerConfigSerializer : KSerializer<ServerConfig> {
    private val delegate = ServerConfigSurrogate.serializer()
    override val descriptor: SerialDescriptor = delegate.descriptor

    override fun serialize(encoder: Encoder, value: ServerConfig) {
        delegate.serialize(
            encoder,
            ServerConfigSurrogate(
                id = value.id,
                name = value.name,
                url = value.url,
                localURL = value.localURL,
                preferLocalURL = value.preferLocalURL,
                username = value.username,
                password = value.password,
                type = value.type,
                group = value.group,
                isDefault = value.isDefault,
                sortOrder = value.sortOrder,
                allowInvalidTLS = value.allowInvalidTLS,
                customHeaders = value.customHeaders
            )
        )
    }

    override fun deserialize(decoder: Decoder): ServerConfig {
        val raw = delegate.deserialize(decoder)
        return ServerConfig(
            id = raw.id.ifBlank { newUuidString() },
            name = raw.name,
            url = raw.url.trim(),
            localURL = raw.localURL.trim(),
            preferLocalURL = raw.preferLocalURL,
            username = raw.username,
            password = raw.password,
            type = raw.type,
            group = raw.group.ifEmpty { "默认分组" },
            isDefault = raw.isDefault,
            sortOrder = raw.sortOrder,
            allowInvalidTLS = raw.allowInvalidTLS,
            customHeaders = raw.customHeaders
        )
    }
}

@Serializable(with = ServerConfigSerializer::class)
data class ServerConfig(
    val id: String = newUuidString(),
    val name: String,
    val url: String,
    val localURL: String = "",
    val preferLocalURL: Boolean = true,
    val username: String = "",
    val password: String = "",
    val type: ServerType = ServerType.QBITTORRENT,
    val group: String = "默认分组",
    val isDefault: Boolean = false,
    val sortOrder: Int = 0,
    val allowInvalidTLS: Boolean = false,
    val customHeaders: List<ServerCustomHeader> = emptyList()
) {
    val normalizedBaseURL: String
        get() = normalizeURL(url)

    val normalizedLocalBaseURL: String
        get() = normalizeURL(localURL)

    val hasLocalURL: Boolean
        get() = normalizedLocalBaseURL.isNotEmpty()

    val configuredHosts: Set<String>
        get() {
            val hosts = mutableSetOf<String>()
            for (candidate in listOf(normalizedBaseURL, normalizedLocalBaseURL)) {
                if (candidate.isEmpty()) continue
                val host = parseUriHost(candidate)?.lowercase()
                if (!host.isNullOrEmpty()) {
                    hosts.add(host)
                }
            }
            return hosts
        }

    fun activeHeaders(forRoute: ServerEndpointRoute): List<ServerCustomHeader> =
        customHeaders.filter { header ->
            header.key.trim().isNotEmpty() && header.scope.matches(forRoute)
        }

    val hasTransmissionAuthConflict: Boolean
        get() {
            if (type != ServerType.TRANSMISSION || (username.isEmpty() && password.isEmpty())) {
                return false
            }
            return customHeaders.any { header ->
                header.key.trim().equals("authorization", ignoreCase = true) &&
                    header.value.trim().isNotEmpty()
            }
        }

    fun probeConfig(forRoute: ServerEndpointRoute): ServerConfig? {
        val targetURL = if (forRoute == ServerEndpointRoute.LOCAL) normalizedLocalBaseURL else normalizedBaseURL
        if (targetURL.isEmpty()) return null
        val filteredHeaders = activeHeaders(forRoute).map { header ->
            header.copy(scope = HeaderScope.ALL)
        }
        return ServerConfig(
            id = id,
            name = name,
            url = targetURL,
            localURL = "",
            preferLocalURL = false,
            username = username,
            password = password,
            type = type,
            group = group,
            isDefault = isDefault,
            sortOrder = sortOrder,
            allowInvalidTLS = allowInvalidTLS,
            customHeaders = filteredHeaders
        )
    }

    val maskedDisplayAddress: String
        get() = maskedAddress(normalizedBaseURL)

    fun displayAddress(route: ServerEndpointRoute?, hideAddress: Boolean): String {
        val activeBase = if (route == ServerEndpointRoute.LOCAL && hasLocalURL) {
            normalizedLocalBaseURL
        } else {
            normalizedBaseURL
        }
        return if (hideAddress) maskedAddress(activeBase) else activeBase
    }

    companion object {
        fun create(
            id: String = newUuidString(),
            name: String,
            url: String,
            localURL: String = "",
            preferLocalURL: Boolean = true,
            username: String = "",
            password: String = "",
            type: ServerType = ServerType.QBITTORRENT,
            group: String = "默认分组",
            isDefault: Boolean = false,
            sortOrder: Int = 0,
            allowInvalidTLS: Boolean = false,
            customHeaders: List<ServerCustomHeader> = emptyList()
        ): ServerConfig = ServerConfig(
            id = id,
            name = name,
            url = url.trim(),
            localURL = localURL.trim(),
            preferLocalURL = preferLocalURL,
            username = username,
            password = password,
            type = type,
            group = group.ifEmpty { "默认分组" },
            isDefault = isDefault,
            sortOrder = sortOrder,
            allowInvalidTLS = allowInvalidTLS,
            customHeaders = customHeaders
        )

        fun normalizeURL(raw: String): String {
            var trimmed = raw.trim()
            if (trimmed.isEmpty()) return ""
            while (trimmed.endsWith("/")) {
                trimmed = trimmed.dropLast(1)
            }
            val lower = trimmed.lowercase()
            if (!lower.startsWith("http://") && !lower.startsWith("https://")) {
                trimmed = "http://$trimmed"
            }
            return trimmed
        }

        fun maskedAddress(baseURL: String): String {
            if (baseURL.isBlank()) return "•••.•••.•••"
            val parsed = try {
                URI(baseURL)
            } catch (_: Exception) {
                null
            }
            val host = parsed?.host
            if (parsed == null || host.isNullOrEmpty()) {
                return "•••.•••.•••"
            }
            val scheme = parsed.scheme ?: "http"
            val portSuffix = if (parsed.port > 0) ":${parsed.port}" else ""
            return "$scheme://••••••$portSuffix"
        }

        private fun parseUriHost(raw: String): String? =
            try {
                URI(raw).host
            } catch (_: Exception) {
                null
            }
    }
}

sealed class ServerConnectionState {
    data object Idle : ServerConnectionState()
    data object Connecting : ServerConnectionState()
    data class Connected(val version: String) : ServerConnectionState()
    data class Error(val message: String) : ServerConnectionState()

    val label: String
        get() = when (this) {
            Idle -> "未连接"
            Connecting -> "连接中..."
            is Connected -> if (version.isEmpty()) "已连接" else "已连接 ($version)"
            is Error -> message
        }

    val isConnected: Boolean
        get() = this is Connected
}

package io.github.almightymutsum1.torrdeck.core.network

import io.github.almightymutsum1.torrdeck.core.model.ServerConfig
import io.github.almightymutsum1.torrdeck.core.model.ServerEndpointRoute
import okhttp3.Request

object ServerRequestHeaderInjector {
    fun applyHeaders(
        server: ServerConfig,
        route: ServerEndpointRoute,
        builder: Request.Builder,
        defaultCookie: String? = null,
        defaultReferer: String? = null
    ) {
        val active = server.activeHeaders(route)
        val customCookieParts = mutableListOf<String>()
        var hasCustomReferer = false

        for (header in active) {
            val key = header.key.trim()
            if (key.isEmpty()) continue
            val lower = key.lowercase()
            if (lower == "cookie") {
                val value = header.value.trim()
                if (value.isNotEmpty()) {
                    customCookieParts.add(value)
                }
            } else {
                if (lower == "referer") {
                    hasCustomReferer = true
                }
                builder.header(key, header.value)
            }
        }

        if (!defaultCookie.isNullOrEmpty()) {
            customCookieParts.add(defaultCookie)
        }
        if (customCookieParts.isNotEmpty()) {
            builder.header("Cookie", customCookieParts.joinToString("; "))
        }

        if (!hasCustomReferer && !defaultReferer.isNullOrEmpty()) {
            builder.header("Referer", defaultReferer)
        }
    }

    fun hasCustomAuthorization(server: ServerConfig, route: ServerEndpointRoute): Boolean =
        server.activeHeaders(route).any { header ->
            header.key.trim().equals("authorization", ignoreCase = true) &&
                header.value.trim().isNotEmpty()
        }
}

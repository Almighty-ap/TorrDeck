package io.github.almightymutsum1.torrdeck.core.network

import io.github.almightymutsum1.torrdeck.core.engine.AppLogger
import io.github.almightymutsum1.torrdeck.core.model.ServerConfig
import io.github.almightymutsum1.torrdeck.core.model.ServerEndpointRoute
import okhttp3.Request

object ServerRequestHeaderInjector {
    private fun setHeaderSafely(
        builder: Request.Builder,
        key: String,
        value: String,
        labelForLog: String = key
    ) {
        if (key.any { it == '\r' || it == '\n' } || value.any { it == '\r' || it == '\n' }) {
            AppLogger.shared.warn("Headers", "已忽略包含换行控制字符的请求头「$labelForLog」")
            return
        }
        try {
            builder.header(key, value)
        } catch (_: IllegalArgumentException) {
            AppLogger.shared.warn("Headers", "已忽略不合法或包含非 ASCII 字符的请求头「$labelForLog」")
        }
    }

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
                setHeaderSafely(builder, key, header.value)
            }
        }

        if (!defaultCookie.isNullOrEmpty()) {
            customCookieParts.add(defaultCookie)
        }
        if (customCookieParts.isNotEmpty()) {
            setHeaderSafely(builder, "Cookie", customCookieParts.joinToString("; "), labelForLog = "Cookie")
        }

        if (!hasCustomReferer && !defaultReferer.isNullOrEmpty()) {
            setHeaderSafely(builder, "Referer", defaultReferer, labelForLog = "Referer")
        }
    }

    fun hasCustomAuthorization(server: ServerConfig, route: ServerEndpointRoute): Boolean =
        server.activeHeaders(route).any { header ->
            header.key.trim().equals("authorization", ignoreCase = true) &&
                header.value.trim().isNotEmpty()
        }
}

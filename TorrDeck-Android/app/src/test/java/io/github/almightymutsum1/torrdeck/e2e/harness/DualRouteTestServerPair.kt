package io.github.almightymutsum1.torrdeck.e2e.harness

import io.github.almightymutsum1.torrdeck.core.network.DefaultTorrentClientFactory
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockWebServer
import java.io.IOException
import java.net.InetAddress
import java.net.UnknownHostException

/**
 * Offline HTTP routing harness binding distinct local and remote MockWebServers
 * via an OkHttp interceptor and offline Dns guard so zero external network sockets are ever opened.
 */
class DualRouteTestServerPair : AutoCloseable {
    val localServer = MockWebServer()
    val remoteServer = MockWebServer()

    fun start() {
        val loopback = InetAddress.getByAddress("127.0.0.1", byteArrayOf(127, 0, 0, 1))
        localServer.start(loopback, 0)
        remoteServer.start(loopback, 0)
    }

    override fun close() {
        runCatching { localServer.shutdown() }
        runCatching { remoteServer.shutdown() }
    }

    fun buildOfflineHttpClient(
        localHosts: Set<String> = setOf("192.168.1.10", "192.168.1.99", "10.0.0.20", "nas.local"),
        remoteHosts: Set<String> = setOf(
            "qb.nas.example.com",
            "tr.seedbox.example.com",
            "qb.remote.example",
            "tr.remote.example",
            "example.com"
        ),
        failingHosts: Map<String, () -> IOException> = emptyMap(),
        onRequestSeen: ((host: String, request: Request) -> Unit)? = null
    ): OkHttpClient {
        val routes = buildMap<String, MockWebServer> {
            localHosts.forEach { put(it.lowercase(), localServer) }
            remoteHosts.forEach { put(it.lowercase(), remoteServer) }
        }
        return offlineRoutingClient(
            routes = routes,
            failingHosts = failingHosts,
            onRequestSeen = onRequestSeen
        )
    }

    companion object {
        fun offlineRoutingClient(
            routes: Map<String, MockWebServer> = emptyMap(),
            failingHosts: Map<String, () -> IOException> = emptyMap(),
            onRequestSeen: ((host: String, request: Request) -> Unit)? = null
        ): OkHttpClient {
            val normalizedRoutes = routes.mapKeys { it.key.lowercase() }
            val normalizedFailures = failingHosts.mapKeys { it.key.lowercase() }
            return DefaultTorrentClientFactory.defaultTorrDeckHttpClient().newBuilder()
                .proxy(java.net.Proxy.NO_PROXY)
                .dns(object : okhttp3.Dns {
                    override fun lookup(hostname: String): List<InetAddress> {
                        val lower = hostname.lowercase()
                        return if (lower == "localhost" || lower == "127.0.0.1" || lower == "::1" ||
                            lower in normalizedRoutes || lower in normalizedFailures
                        ) {
                            listOf(InetAddress.getByAddress(hostname, byteArrayOf(127, 0, 0, 1)))
                        } else {
                            throw UnknownHostException("Offline test harness blocked external DNS lookup: $hostname")
                        }
                    }
                })
                .addInterceptor { chain ->
                    val original = chain.request()
                    val host = original.url.host.lowercase()
                    onRequestSeen?.invoke(host, original)

                    normalizedFailures[host]?.let { throw it() }

                    val targetServer = normalizedRoutes[host]
                    if (targetServer != null) {
                        val targetBase = targetServer.url("/")
                        val rewrittenUrl = original.url.newBuilder()
                            .scheme(targetBase.scheme)
                            .host("127.0.0.1")
                            .port(targetBase.port)
                            .build()
                        val rewritten = original.newBuilder().url(rewrittenUrl).build()
                        chain.proceed(rewritten)
                    } else if (host == "localhost" || host == "127.0.0.1" || host == "::1") {
                        chain.proceed(original)
                    } else {
                        throw UnknownHostException("Offline test harness blocked unmocked HTTP host: $host")
                    }
                }
                .build()
        }
    }
}

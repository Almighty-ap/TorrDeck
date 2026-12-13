package io.github.almightymutsum1.torrdeck.core.network

import io.github.almightymutsum1.torrdeck.core.model.ServerConfig
import okhttp3.OkHttpClient
import java.net.InetAddress
import java.net.Socket
import java.security.KeyStore
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.Collections
import java.util.WeakHashMap
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.SSLSession
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509ExtendedTrustManager
import javax.net.ssl.X509TrustManager

object SelfSignedTls {
    private val defaultHostnameVerifier: HostnameVerifier by lazy {
        OkHttpClient().hostnameVerifier
    }

    fun configure(builder: OkHttpClient.Builder, server: ServerConfig): OkHttpClient.Builder {
        if (!server.allowInvalidTLS || server.configuredHosts.isEmpty()) {
            return builder
        }
        return configureForHosts(builder, server.configuredHosts)
    }

    fun configureForHosts(
        builder: OkHttpClient.Builder,
        allowedHosts: Set<String>
    ): OkHttpClient.Builder {
        val normalizedHosts = allowedHosts
            .map { it.trim().lowercase() }
            .filter { it.isNotEmpty() }
            .toSet()
        if (normalizedHosts.isEmpty()) return builder

        val defaultTrustManager = loadDefaultTrustManager()
        val socketHosts = Collections.synchronizedMap(WeakHashMap<Socket, String>())
        val trustManager = HostScopedX509TrustManager(
            allowedHosts = normalizedHosts,
            defaultTrustManager = defaultTrustManager,
            socketHosts = socketHosts
        )
        val sslContext = SSLContext.getInstance("TLS").apply {
            init(null, arrayOf(trustManager), SecureRandom())
        }
        val socketFactory = HostCapturingSSLSocketFactory(
            delegate = sslContext.socketFactory,
            socketHosts = socketHosts
        )
        val hostnameVerifier = HostnameVerifier { hostname, session ->
            if (!hostname.isNullOrBlank() && hostname.lowercase() in normalizedHosts) {
                true
            } else {
                defaultHostnameVerifier.verify(hostname, session)
            }
        }
        return builder
            .sslSocketFactory(socketFactory, trustManager)
            .hostnameVerifier(hostnameVerifier)
    }

    private fun loadDefaultTrustManager(): X509TrustManager {
        val tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
        tmf.init(null as KeyStore?)
        return tmf.trustManagers.filterIsInstance<X509TrustManager>().first()
    }

    private class HostScopedX509TrustManager(
        private val allowedHosts: Set<String>,
        private val defaultTrustManager: X509TrustManager,
        private val socketHosts: MutableMap<Socket, String>
    ) : X509ExtendedTrustManager() {

        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {
            defaultTrustManager.checkClientTrusted(chain, authType)
        }

        override fun checkClientTrusted(
            chain: Array<out X509Certificate>?,
            authType: String?,
            socket: Socket?
        ) {
            val extended = defaultTrustManager as? X509ExtendedTrustManager
            if (extended != null) {
                extended.checkClientTrusted(chain, authType, socket)
            } else {
                defaultTrustManager.checkClientTrusted(chain, authType)
            }
        }

        override fun checkClientTrusted(
            chain: Array<out X509Certificate>?,
            authType: String?,
            engine: SSLEngine?
        ) {
            val extended = defaultTrustManager as? X509ExtendedTrustManager
            if (extended != null) {
                extended.checkClientTrusted(chain, authType, engine)
            } else {
                defaultTrustManager.checkClientTrusted(chain, authType)
            }
        }

        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
            defaultTrustManager.checkServerTrusted(chain, authType)
        }

        override fun checkServerTrusted(
            chain: Array<out X509Certificate>?,
            authType: String?,
            socket: Socket?
        ) {
            val peerHost = extractHost(socket)
            if (peerHost != null && peerHost in allowedHosts) {
                return
            }
            val extended = defaultTrustManager as? X509ExtendedTrustManager
            if (extended != null) {
                extended.checkServerTrusted(chain, authType, socket)
            } else {
                defaultTrustManager.checkServerTrusted(chain, authType)
            }
        }

        override fun checkServerTrusted(
            chain: Array<out X509Certificate>?,
            authType: String?,
            engine: SSLEngine?
        ) {
            val peerHost = engine?.peerHost?.lowercase()
            if (peerHost != null && peerHost in allowedHosts) {
                return
            }
            val extended = defaultTrustManager as? X509ExtendedTrustManager
            if (extended != null) {
                extended.checkServerTrusted(chain, authType, engine)
            } else {
                defaultTrustManager.checkServerTrusted(chain, authType)
            }
        }

        override fun getAcceptedIssuers(): Array<X509Certificate> =
            defaultTrustManager.acceptedIssuers

        private fun extractHost(socket: Socket?): String? {
            if (socket == null) return null
            socketHosts[socket]?.let { return it }
            val sslSocket = socket as? SSLSocket
            val handshakeHost = try {
                sslSocket?.handshakeSession?.peerHost
            } catch (_: Throwable) {
                null
            }
            if (!handshakeHost.isNullOrBlank()) {
                return handshakeHost.lowercase()
            }
            return (socket.inetAddress?.hostName ?: socket.inetAddress?.hostAddress)?.lowercase()
        }
    }

    private class HostCapturingSSLSocketFactory(
        private val delegate: SSLSocketFactory,
        private val socketHosts: MutableMap<Socket, String>
    ) : SSLSocketFactory() {

        override fun getDefaultCipherSuites(): Array<String> = delegate.defaultCipherSuites

        override fun getSupportedCipherSuites(): Array<String> = delegate.supportedCipherSuites

        override fun createSocket(): Socket = delegate.createSocket()

        override fun createSocket(s: Socket?, host: String?, port: Int, autoClose: Boolean): Socket {
            val socket = delegate.createSocket(s, host, port, autoClose)
            recordHost(socket, host)
            return socket
        }

        override fun createSocket(host: String?, port: Int): Socket {
            val socket = delegate.createSocket(host, port)
            recordHost(socket, host)
            return socket
        }

        override fun createSocket(
            host: String?,
            port: Int,
            localHost: InetAddress?,
            localPort: Int
        ): Socket {
            val socket = delegate.createSocket(host, port, localHost, localPort)
            recordHost(socket, host)
            return socket
        }

        override fun createSocket(host: InetAddress?, port: Int): Socket {
            val socket = delegate.createSocket(host, port)
            recordHost(socket, host?.hostName ?: host?.hostAddress)
            return socket
        }

        override fun createSocket(
            address: InetAddress?,
            port: Int,
            localAddress: InetAddress?,
            localPort: Int
        ): Socket {
            val socket = delegate.createSocket(address, port, localAddress, localPort)
            recordHost(socket, address?.hostName ?: address?.hostAddress)
            return socket
        }

        private fun recordHost(socket: Socket, host: String?) {
            if (!host.isNullOrBlank()) {
                socketHosts[socket] = host.lowercase()
            }
        }
    }
}

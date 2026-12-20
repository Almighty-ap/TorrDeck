package io.github.almightymutsum1.torrdeck.core.network

import io.github.almightymutsum1.torrdeck.core.model.ServerConfig
import io.github.almightymutsum1.torrdeck.core.model.ServerEndpointRoute
import java.io.IOException
import java.time.Instant

data class EndpointCandidate(
    val route: ServerEndpointRoute,
    val baseURL: String,
    val timeout: Double
)

class EndpointRouter(
    server: ServerConfig,
    val localProbeTimeout: Double = 2.5,
    val normalTimeout: Double = 15.0,
    val cooldownSeconds: Double = 60.0,
    private val clock: () -> Instant = { Instant.now() }
) {
    val remoteBaseURL: String = server.normalizedBaseURL
    val localBaseURL: String = server.normalizedLocalBaseURL
    val preferLocal: Boolean = server.preferLocalURL

    private val lock = Any()

    @Volatile
    var activeRoute: ServerEndpointRoute =
        if (localBaseURL.isNotEmpty() && preferLocal) ServerEndpointRoute.LOCAL else ServerEndpointRoute.REMOTE
        private set

    private var localConfirmed: Boolean = false
    private var lastLocalFailureAt: Instant? = null
    private var lastObservedPathGeneration: Long = -1L

    val canFallbackToRemote: Boolean
        get() = localBaseURL.isNotEmpty() && remoteBaseURL.isNotEmpty()

    val isLocalConfirmed: Boolean
        get() = synchronized(lock) { localConfirmed }

    /**
     * Resolves the effective timeout for [candidate] accounting for any [markSuccess]
     * confirmation that occurred since [candidate] was initially created (e.g., right
     * after `auth/login` confirms LAN reachability so the following `sync/maindata`
     * immediately upgrades from `localProbeTimeout` to `normalTimeout`).
     */
    fun effectiveTimeout(candidate: EndpointCandidate): Double = synchronized(lock) {
        if (candidate.route == ServerEndpointRoute.LOCAL && localConfirmed) {
            normalTimeout
        } else {
            candidate.timeout
        }
    }

    fun currentCandidate(
        isCellularOnly: Boolean,
        pathGeneration: Long,
        forceReprobe: Boolean = false,
        now: Instant = clock()
    ): EndpointCandidate = synchronized(lock) {
        if (localBaseURL.isEmpty() || !preferLocal || isCellularOnly) {
            activeRoute = ServerEndpointRoute.REMOTE
            return@synchronized EndpointCandidate(
                route = ServerEndpointRoute.REMOTE,
                baseURL = remoteBaseURL,
                timeout = normalTimeout
            )
        }

        if (pathGeneration != lastObservedPathGeneration) {
            lastObservedPathGeneration = pathGeneration
            lastLocalFailureAt = null
            localConfirmed = false
        }

        if (forceReprobe) {
            lastLocalFailureAt = null
        }

        val failedAt = lastLocalFailureAt
        if (failedAt != null) {
            val elapsedSeconds = (now.epochSecond - failedAt.epochSecond).toDouble() +
                (now.nano - failedAt.nano).toDouble() / 1_000_000_000.0
            if (elapsedSeconds < cooldownSeconds) {
                activeRoute = ServerEndpointRoute.REMOTE
                return@synchronized EndpointCandidate(
                    route = ServerEndpointRoute.REMOTE,
                    baseURL = remoteBaseURL,
                    timeout = normalTimeout
                )
            }
        }

        activeRoute = ServerEndpointRoute.LOCAL
        val timeout = if (localConfirmed) normalTimeout else localProbeTimeout
        EndpointCandidate(
            route = ServerEndpointRoute.LOCAL,
            baseURL = localBaseURL,
            timeout = timeout
        )
    }

    fun markSuccess(route: ServerEndpointRoute) {
        synchronized(lock) {
            activeRoute = route
            if (route == ServerEndpointRoute.LOCAL) {
                localConfirmed = true
                lastLocalFailureAt = null
            }
        }
    }

    /**
     * Returns `true` when the caller should clear auth session and retry against the remote endpoint.
     */
    fun recordLocalFailure(now: Instant = clock()): Boolean = synchronized(lock) {
        if (!canFallbackToRemote) return@synchronized false
        localConfirmed = false
        lastLocalFailureAt = now
        activeRoute = ServerEndpointRoute.REMOTE
        true
    }

    companion object {
        fun isFallbackEligible(error: Throwable): Boolean {
            if (error is TorrentClientError) {
                return when (error) {
                    is TorrentClientError.NetworkError -> true
                    is TorrentClientError.ServerError -> error.code == 502 || error.code == 503 || error.code == 504
                    is TorrentClientError.AuthenticationFailed,
                    is TorrentClientError.IpBanned,
                    is TorrentClientError.InvalidURL,
                    is TorrentClientError.InvalidResponse,
                    is TorrentClientError.Unsupported -> false
                }
            }
            return error is IOException
        }
    }
}

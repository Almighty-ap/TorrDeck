package io.github.almightymutsum1.torrdeck.core.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities

class FixedNetworkPathProvider(
    override val isCellularOnly: Boolean = false,
    override val pathGeneration: Long = 0L
) : NetworkPathProviding

class AndroidNetworkPathMonitor(context: Context) : NetworkPathProviding {
    private val lock = Any()
    private val connectivityManager: ConnectivityManager? = try {
        context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
    } catch (_: Throwable) {
        null
    }

    @Volatile
    private var _isCellularOnly: Boolean = false

    @Volatile
    private var _pathGeneration: Long = 0L

    private var lastSignature: String = ""
    private var registeredCallback: ConnectivityManager.NetworkCallback? = null

    override val isCellularOnly: Boolean
        get() = _isCellularOnly

    override val pathGeneration: Long
        get() = _pathGeneration

    init {
        refreshFromActiveNetwork()
        registerCallback()
    }

    private fun refreshFromActiveNetwork() {
        val cm = connectivityManager ?: return
        try {
            val active = cm.activeNetwork
            val caps = if (active != null) cm.getNetworkCapabilities(active) else null
            updateFromCapabilities(caps)
        } catch (_: Throwable) {
            // Safe fallback in Robolectric / restricted headless environments
        }
    }

    private fun registerCallback() {
        val cm = connectivityManager ?: return
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                evaluateNetwork(network)
            }

            override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                updateFromCapabilities(networkCapabilities)
            }

            override fun onLost(network: Network) {
                refreshFromActiveNetwork()
            }

            override fun onUnavailable() {
                updateFromCapabilities(null)
            }
        }
        try {
            cm.registerDefaultNetworkCallback(callback)
            registeredCallback = callback
        } catch (_: Throwable) {
            // Safe fallback if permission or ConnectivityManager is unavailable in test host
        }
    }

    private fun evaluateNetwork(network: Network) {
        val cm = connectivityManager ?: return
        try {
            val caps = cm.getNetworkCapabilities(network)
            updateFromCapabilities(caps)
        } catch (_: Throwable) {
            // Ignore transient callback errors
        }
    }

    private fun updateFromCapabilities(caps: NetworkCapabilities?) {
        val hasNetwork = caps != null
        val usesCellular = caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true
        val usesWifi = caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        val usesWired = caps?.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) == true
        val usesOther = caps != null && (
            caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_BLUETOOTH) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_USB) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_LOWPAN)
            )
        val cellularOnly = hasNetwork && usesCellular && !usesWifi && !usesWired && !usesOther
        val signature = "$hasNetwork-$usesCellular-$usesWifi-$usesWired-$usesOther"

        synchronized(lock) {
            _isCellularOnly = cellularOnly
            if (signature != lastSignature) {
                lastSignature = signature
                _pathGeneration += 1L
            }
        }
    }

    fun unregister() {
        val cm = connectivityManager ?: return
        val cb = registeredCallback ?: return
        registeredCallback = null
        try {
            cm.unregisterNetworkCallback(cb)
        } catch (_: Throwable) {
            // Already unregistered or unavailable
        }
    }
}

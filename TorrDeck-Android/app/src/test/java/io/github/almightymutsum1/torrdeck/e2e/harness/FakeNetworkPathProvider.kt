package io.github.almightymutsum1.torrdeck.e2e.harness

import io.github.almightymutsum1.torrdeck.core.network.NetworkPathProviding

/**
 * Controllable NetworkPathProviding fake for testing Wi-Fi / LAN / Cellular transitions
 * and endpoint router cooldown resets.
 */
class FakeNetworkPathProvider(
    @Volatile override var isCellularOnly: Boolean = false,
    @Volatile override var pathGeneration: Long = 1L
) : NetworkPathProviding {

    fun switchNetwork(cellularOnly: Boolean = isCellularOnly): Long {
        isCellularOnly = cellularOnly
        pathGeneration += 1L
        return pathGeneration
    }

    fun bumpGeneration(): Long {
        pathGeneration += 1L
        return pathGeneration
    }
}

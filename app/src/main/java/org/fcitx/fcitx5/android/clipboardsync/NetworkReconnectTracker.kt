/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.clipboardsync

/**
 * Decides whether a [android.net.ConnectivityManager.NetworkCallback] event represents a real
 * connectivity change that warrants rebuilding the sync runtime, rather than routine Wi-Fi RSSI
 * or link-bandwidth fluctuations on an already-healthy network.
 */
internal class NetworkReconnectTracker(
    private val debounceMs: Long = 2_000L,
) {
    private var activeNetworkId: Long? = null
    private var activeNetworkValidated: Boolean = false
    private var lastReconnectScheduledAtMs: Long = Long.MIN_VALUE

    @Synchronized
    fun seed(networkId: Long?, validated: Boolean) {
        activeNetworkId = networkId
        activeNetworkValidated = networkId != null && validated
        lastReconnectScheduledAtMs = Long.MIN_VALUE
    }

    @Synchronized
    fun onAvailable(networkId: Long, nowMs: Long, syncHealthyOrConnecting: Boolean): Boolean {
        val previous = activeNetworkId
        activeNetworkId = networkId
        if (previous != networkId) {
            activeNetworkValidated = false
        }
        val shouldReconnect = when {
            previous == null -> !syncHealthyOrConnecting
            previous != networkId -> true
            else -> !syncHealthyOrConnecting
        }
        if (!shouldReconnect) return false
        lastReconnectScheduledAtMs = nowMs
        return true
    }

    @Synchronized
    fun onCapabilitiesChanged(
        networkId: Long,
        hasInternet: Boolean,
        validated: Boolean,
        nowMs: Long,
        syncHealthyOrConnecting: Boolean,
    ): Boolean {
        if (!hasInternet) {
            if (activeNetworkId == networkId) {
                activeNetworkValidated = false
            }
            return false
        }
        val previousId = activeNetworkId
        val previousValidated = activeNetworkValidated
        activeNetworkId = networkId
        activeNetworkValidated = validated

        val networkChanged = previousId != null && previousId != networkId
        val becameValidatedWhileDown = validated && !previousValidated && !syncHealthyOrConnecting
        if (!networkChanged && !becameValidatedWhileDown) {
            return false
        }
        if (!networkChanged &&
            lastReconnectScheduledAtMs != Long.MIN_VALUE &&
            nowMs - lastReconnectScheduledAtMs < debounceMs
        ) {
            return false
        }
        lastReconnectScheduledAtMs = nowMs
        return true
    }

    @Synchronized
    fun onLost(networkId: Long) {
        if (activeNetworkId == networkId) {
            activeNetworkId = null
            activeNetworkValidated = false
        }
    }

    @Synchronized
    fun reset() {
        activeNetworkId = null
        activeNetworkValidated = false
        lastReconnectScheduledAtMs = Long.MIN_VALUE
    }
}

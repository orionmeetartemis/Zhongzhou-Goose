/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.clipboardsync

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkReconnectTrackerTest {

    @Test
    fun ignoresRssiAndBandwidthCapabilitiesChurnOnSameHealthyNetwork() {
        val tracker = NetworkReconnectTracker(debounceMs = 2_000L)
        tracker.seed(networkId = 100L, validated = true)

        // Initial callback burst right after registerDefaultNetworkCallback
        assertFalse(tracker.onAvailable(networkId = 100L, nowMs = 1_000L, syncHealthyOrConnecting = true))
        assertFalse(
            tracker.onCapabilitiesChanged(
                networkId = 100L,
                hasInternet = true,
                validated = true,
                nowMs = 1_050L,
                syncHealthyOrConnecting = true,
            )
        )

        // Repeated Wi-Fi RSSI / link-speed updates every 3 seconds must not tear down SignalR
        for (tick in 1..10) {
            assertFalse(
                tracker.onCapabilitiesChanged(
                    networkId = 100L,
                    hasInternet = true,
                    validated = true,
                    nowMs = 1_050L + tick * 3_000L,
                    syncHealthyOrConnecting = true,
                )
            )
        }
    }

    @Test
    fun reconnectsWhenSwitchingToDifferentNetwork() {
        val tracker = NetworkReconnectTracker(debounceMs = 2_000L)
        tracker.seed(networkId = 100L, validated = true)

        // Wi-Fi (100) -> Cellular (200)
        assertTrue(tracker.onAvailable(networkId = 200L, nowMs = 5_000L, syncHealthyOrConnecting = true))
        // Immediately following capabilities callback on the same new network should not double-trigger
        assertFalse(
            tracker.onCapabilitiesChanged(
                networkId = 200L,
                hasInternet = true,
                validated = true,
                nowMs = 5_100L,
                syncHealthyOrConnecting = true,
            )
        )
    }

    @Test
    fun reconnectsAfterNetworkLostAndRestored() {
        val tracker = NetworkReconnectTracker(debounceMs = 2_000L)
        tracker.seed(networkId = 100L, validated = true)

        tracker.onLost(networkId = 100L)
        assertTrue(tracker.onAvailable(networkId = 300L, nowMs = 20_000L, syncHealthyOrConnecting = false))
    }

    @Test
    fun reconnectsWhenCaptivePortalBecomesValidatedWhileSyncIsDown() {
        val tracker = NetworkReconnectTracker(debounceMs = 2_000L)
        tracker.seed(networkId = 400L, validated = false)

        // Still not validated: ignore
        assertFalse(
            tracker.onCapabilitiesChanged(
                networkId = 400L,
                hasInternet = true,
                validated = false,
                nowMs = 5_000L,
                syncHealthyOrConnecting = false,
            )
        )
        // Captive portal login completes -> validated transitions false -> true while stream is down
        assertTrue(
            tracker.onCapabilitiesChanged(
                networkId = 400L,
                hasInternet = true,
                validated = true,
                nowMs = 8_000L,
                syncHealthyOrConnecting = false,
            )
        )
        // Subsequent capabilities updates while still down (e.g. server unreachable) do not spam reconnects
        assertFalse(
            tracker.onCapabilitiesChanged(
                networkId = 400L,
                hasInternet = true,
                validated = true,
                nowMs = 12_000L,
                syncHealthyOrConnecting = false,
            )
        )
    }

    @Test
    fun doesNotTearDownHealthyConnectionWhenValidationCompletes() {
        val tracker = NetworkReconnectTracker(debounceMs = 2_000L)
        tracker.seed(networkId = 500L, validated = false)

        // Connection is already healthy (e.g. LAN SyncClipboard server without public internet validation)
        assertFalse(
            tracker.onCapabilitiesChanged(
                networkId = 500L,
                hasInternet = true,
                validated = true,
                nowMs = 5_000L,
                syncHealthyOrConnecting = true,
            )
        )
    }
}

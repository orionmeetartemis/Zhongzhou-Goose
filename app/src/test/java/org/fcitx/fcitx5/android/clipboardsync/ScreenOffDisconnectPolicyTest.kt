/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.clipboardsync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenOffDisconnectPolicyTest {

    @Test
    fun parseDelaySecondsSupportsAllPresetsAndDefaultsToFiveMinutes() {
        assertEquals(0, ScreenOffDisconnectPolicy.parseDelaySeconds("0"))
        assertEquals(60, ScreenOffDisconnectPolicy.parseDelaySeconds("60"))
        assertEquals(300, ScreenOffDisconnectPolicy.parseDelaySeconds("300"))
        assertEquals(900, ScreenOffDisconnectPolicy.parseDelaySeconds("900"))
        assertEquals(1_800, ScreenOffDisconnectPolicy.parseDelaySeconds("1800"))
        assertEquals(-1, ScreenOffDisconnectPolicy.parseDelaySeconds("-1"))

        assertEquals(300, ScreenOffDisconnectPolicy.parseDelaySeconds(null))
        assertEquals(300, ScreenOffDisconnectPolicy.parseDelaySeconds(""))
        assertEquals(300, ScreenOffDisconnectPolicy.parseDelaySeconds("invalid"))
        assertEquals(300, ScreenOffDisconnectPolicy.parseDelaySeconds("123"))
    }

    @Test
    fun shouldKeepAliveWhileScreenOffRespectsImmediateTimedAndNeverModes() {
        // Immediate disconnect (0s)
        assertFalse(ScreenOffDisconnectPolicy.shouldKeepAliveWhileScreenOff(0, 1_000L, 1_000L))
        assertFalse(ScreenOffDisconnectPolicy.shouldKeepAliveWhileScreenOff(0, null, 1_000L))

        // Never auto-disconnect (-1)
        assertTrue(ScreenOffDisconnectPolicy.shouldKeepAliveWhileScreenOff(-1, null, 1_000L))
        assertTrue(ScreenOffDisconnectPolicy.shouldKeepAliveWhileScreenOff(-1, 1_000L, 999_999_999L))

        // Timed grace period (5 min = 300_000 ms)
        // Before ACTION_SCREEN_OFF arrives (screenOffAtElapsedMs == null, pauseActive == false): keep alive!
        assertTrue(ScreenOffDisconnectPolicy.shouldKeepAliveWhileScreenOff(300, null, 10_000L, pauseActive = false))
        // After grace timer expires (pauseActive == true): stay paused!
        assertFalse(ScreenOffDisconnectPolicy.shouldKeepAliveWhileScreenOff(300, null, 10_000L, pauseActive = true))
        assertTrue(ScreenOffDisconnectPolicy.shouldKeepAliveWhileScreenOff(300, 10_000L, 10_000L))
        assertTrue(ScreenOffDisconnectPolicy.shouldKeepAliveWhileScreenOff(300, 10_000L, 309_999L))
        assertFalse(ScreenOffDisconnectPolicy.shouldKeepAliveWhileScreenOff(300, 10_000L, 310_000L))
        assertFalse(ScreenOffDisconnectPolicy.shouldKeepAliveWhileScreenOff(300, 10_000L, 500_000L))
    }

    @Test
    fun remainingDelayMsClampsAtZero() {
        assertEquals(0L, ScreenOffDisconnectPolicy.remainingDelayMs(0, 1_000L, 1_000L))
        assertEquals(0L, ScreenOffDisconnectPolicy.remainingDelayMs(-1, 1_000L, 1_000L))
        assertEquals(240_000L, ScreenOffDisconnectPolicy.remainingDelayMs(300, 10_000L, 70_000L))
        assertEquals(0L, ScreenOffDisconnectPolicy.remainingDelayMs(300, 10_000L, 400_000L))
    }
}

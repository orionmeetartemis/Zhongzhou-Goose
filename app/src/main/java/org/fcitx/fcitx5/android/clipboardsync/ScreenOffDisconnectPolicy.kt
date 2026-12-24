/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.clipboardsync

/**
 * Pure policy for keeping cloud clipboard sync alive for a configurable grace period
 * after the screen turns off before disconnecting and releasing the foreground service.
 */
internal object ScreenOffDisconnectPolicy {
    const val PREF_KEY = "screen_off_disconnect_delay"

    const val DELAY_IMMEDIATE_SEC = 0
    const val DELAY_1_MIN_SEC = 60
    const val DELAY_5_MIN_SEC = 300
    const val DELAY_15_MIN_SEC = 900
    const val DELAY_30_MIN_SEC = 1_800
    const val DELAY_NEVER_SEC = -1

    const val DEFAULT_DELAY_SEC = DELAY_5_MIN_SEC
    const val DEFAULT_DELAY_VALUE = "300"

    val PRESET_DELAY_SECONDS: IntArray = intArrayOf(
        DELAY_IMMEDIATE_SEC,
        DELAY_1_MIN_SEC,
        DELAY_5_MIN_SEC,
        DELAY_15_MIN_SEC,
        DELAY_30_MIN_SEC,
        DELAY_NEVER_SEC,
    )

    fun parseDelaySeconds(raw: String?): Int {
        val parsed = raw?.trim()?.toIntOrNull() ?: return DEFAULT_DELAY_SEC
        return if (parsed in PRESET_DELAY_SECONDS) parsed else DEFAULT_DELAY_SEC
    }

    fun shouldKeepAliveWhileScreenOff(
        delaySeconds: Int,
        screenOffAtElapsedMs: Long?,
        nowElapsedMs: Long,
        pauseActive: Boolean = false,
    ): Boolean {
        if (delaySeconds < 0) return true
        if (delaySeconds == 0 || pauseActive) return false
        // When powerManager.isInteractive flips false slightly before ACTION_SCREEN_OFF arrives,
        // screenOffAtElapsedMs is still null; stay alive until the grace timer expires.
        val offAt = screenOffAtElapsedMs ?: return true
        val elapsedMs = (nowElapsedMs - offAt).coerceAtLeast(0L)
        return elapsedMs < delaySeconds * 1_000L
    }

    fun remainingDelayMs(
        delaySeconds: Int,
        screenOffAtElapsedMs: Long,
        nowElapsedMs: Long,
    ): Long {
        if (delaySeconds <= 0) return 0L
        val elapsedMs = (nowElapsedMs - screenOffAtElapsedMs).coerceAtLeast(0L)
        return (delaySeconds * 1_000L - elapsedMs).coerceAtLeast(0L)
    }
}

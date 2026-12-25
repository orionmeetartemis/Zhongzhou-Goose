/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.webdav

import kotlinx.serialization.Serializable
import java.util.Calendar
import java.util.TimeZone

/** When the background WebDAV sync should run. */
@Serializable
data class WebDavSchedule(
    val enabled: Boolean = false,
    val mode: Mode = Mode.INTERVAL,
    val intervalMinutes: Int = DEFAULT_INTERVAL_MINUTES,
    val hour: Int = DEFAULT_HOUR,
    val minute: Int = 0
) {
    enum class Mode { INTERVAL, DAILY }

    /** WorkManager refuses periodic work shorter than 15 minutes. */
    val normalizedIntervalMinutes: Int
        get() = intervalMinutes.coerceAtLeast(MIN_INTERVAL_MINUTES)

    companion object {
        const val MIN_INTERVAL_MINUTES = 15
        const val DEFAULT_INTERVAL_MINUTES = 240
        const val DEFAULT_HOUR = 3

        /** Milliseconds until the next occurrence of [hour]:[minute] in [zone]. */
        fun dailyInitialDelayMillis(nowMillis: Long, hour: Int, minute: Int, zone: TimeZone): Long {
            val now = Calendar.getInstance(zone).apply { timeInMillis = nowMillis }
            val target = Calendar.getInstance(zone).apply {
                timeInMillis = nowMillis
                set(Calendar.HOUR_OF_DAY, hour.coerceIn(0, 23))
                set(Calendar.MINUTE, minute.coerceIn(0, 59))
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }
            if (target.timeInMillis <= now.timeInMillis) {
                target.add(Calendar.DAY_OF_YEAR, 1)
            }
            return target.timeInMillis - now.timeInMillis
        }
    }
}

/** Keep an existing periodic request and next-run time when editing a usable destination. */
internal fun scheduleAfterConfigChange(
    schedule: WebDavSchedule,
    previous: WebDavConfig?,
    updated: WebDavConfig
): WebDavSchedule? {
    if (!schedule.enabled) return null
    val wasUsable = previous?.isValid() == true
    val isUsable = updated.isValid()
    return if (wasUsable == isUsable) null else schedule.copy(enabled = isUsable)
}

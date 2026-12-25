/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.data.webdav

import java.util.Calendar
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WebDavScheduleTest {
    private val zone = TimeZone.getTimeZone("GMT+08:00")

    private fun at(hour: Int, minute: Int): Long = Calendar.getInstance(zone).apply {
        clear()
        set(2026, Calendar.MARCH, 1, hour, minute, 0)
    }.timeInMillis

    @Test
    fun dailyDelayPointsAtTheNextOccurrence() {
        assertEquals(90 * 60_000L, WebDavSchedule.dailyInitialDelayMillis(at(8, 0), 9, 30, zone))
    }

    @Test
    fun dailyDelayRollsOverToTomorrowWhenTheTimeAlreadyPassed() {
        val expected = (23 * 60 + 30) * 60_000L
        assertEquals(expected, WebDavSchedule.dailyInitialDelayMillis(at(10, 0), 9, 30, zone))
    }

    @Test
    fun dailyDelayUsesTomorrowWhenNowEqualsTheTarget() {
        assertEquals(24 * 60 * 60_000L, WebDavSchedule.dailyInitialDelayMillis(at(9, 30), 9, 30, zone))
    }

    @Test
    fun intervalIsClampedToWorkManagersMinimum() {
        assertEquals(15, WebDavSchedule(intervalMinutes = 5).normalizedIntervalMinutes)
        assertEquals(15, WebDavSchedule(intervalMinutes = 0).normalizedIntervalMinutes)
        assertEquals(240, WebDavSchedule(intervalMinutes = 240).normalizedIntervalMinutes)
    }

    @Test
    fun defaultsAreSane() {
        val schedule = WebDavSchedule()
        assertEquals(false, schedule.enabled)
        assertEquals(WebDavSchedule.Mode.INTERVAL, schedule.mode)
        assertEquals(WebDavSchedule.DEFAULT_INTERVAL_MINUTES, schedule.normalizedIntervalMinutes)
    }

    @Test
    fun changingAUsableTargetDoesNotRecreateThePeriodicRequest() {
        val schedule = WebDavSchedule(enabled = true, intervalMinutes = 90)
        val previous = WebDavConfig("https://old.example/dav/", "rime", "a", "secret")
        val updated = WebDavConfig("https://new.example/dav/", "rime", "b", "secret")
        assertNull(scheduleAfterConfigChange(schedule, previous, updated))
    }

    @Test
    fun addingOrRemovingAUsableTargetOnlyTogglesAnExistingSchedule() {
        val schedule = WebDavSchedule(enabled = true, intervalMinutes = 90)
        val valid = WebDavConfig("https://example.com/dav/", "rime", "", "")
        val invalid = WebDavConfig("", "rime", "", "")
        assertEquals(schedule.copy(enabled = true), scheduleAfterConfigChange(schedule, null, valid))
        assertEquals(schedule.copy(enabled = false), scheduleAfterConfigChange(schedule, valid, invalid))
        assertNull(scheduleAfterConfigChange(schedule.copy(enabled = false), null, valid))
    }
}

/* SPDX-License-Identifier: LGPL-2.1-or-later */
package org.fcitx.fcitx5.android.ui.main.stats

import org.fcitx.fcitx5.android.data.stats.StatsDay
import org.fcitx.fcitx5.android.data.stats.StatsLimits

/** Aggregate long ranges before the distribution view applies its category limit. */
internal object StatsDailySeries {
    fun build(days: List<StatsDay>, period: Int): Map<String, Long> {
        val labelLength = when (period) {
            3 -> 7 // A calendar year is shown by month.
            4 -> if (days.map { it.day.take(7) }.distinct().size <= 24) 7 else 4
            else -> 10 // Today, this week and this month keep their daily labels.
        }
        val totals = sortedMapOf<String, Long>()
        days.forEach { day ->
            val label = day.day.take(labelLength)
            totals[label] = StatsLimits.sum(totals[label] ?: 0L, day.totals.characters)
        }
        if (period == 4 && totals.size > 64) {
            // Imported archives may cover more than 64 years. Keep every year in
            // chronological ranges rather than letting the chart discard the tail.
            val yearsPerBar = (totals.size + 63) / 64
            return totals.entries.chunked(yearsPerBar).associate { years ->
                val first = years.first().key
                val last = years.last().key
                (if (first == last) first else "$first–$last") to
                    years.fold(0L) { total, year -> StatsLimits.sum(total, year.value) }
            }
        }
        return totals
    }
}
internal data class StatsCorrectionPoint(val day: String, val schemaId: String, val rate: Double?, val deletions: Long)
internal data class StatsCalendarCell(val day: String?, val characters: Long, val today: Boolean = false)

internal object StatsCorrectionSeries {
    fun build(days: List<org.fcitx.fcitx5.android.data.stats.StatsSchemaDay>): List<StatsCorrectionPoint> = days
        .groupBy { it.schemaId to it.day }.map { (key, rows) ->
            val totals = org.fcitx.fcitx5.android.data.stats.combineTotals(rows.map { it.totals })
            StatsCorrectionPoint(key.second, key.first, totals.correctionRatio, totals.composingDeletions)
        }.sortedWith(compareBy<StatsCorrectionPoint> { it.day }.thenBy { it.schemaId })
}

internal object StatsCalendarSeries {
    fun month(days: List<org.fcitx.fcitx5.android.data.stats.StatsDay>, year: Int, month: Int, today: String): List<StatsCalendarCell> {
        val first = java.time.LocalDate.of(year, month, 1)
        val start = first.minusDays((first.dayOfWeek.value - 1).toLong())
        val end = first.withDayOfMonth(first.lengthOfMonth())
        val count = ((end.toEpochDay() - start.toEpochDay() + 1 + 6) / 7) * 7
        val values = days.associate { it.day to it.totals.characters }
        return (0 until count.toInt()).map { offset -> start.plusDays(offset.toLong()).let { date ->
            val key = date.toString()
            if (date.monthValue != month) StatsCalendarCell(null, 0)
            else StatsCalendarCell(key, values[key] ?: 0, key == today)
        } }
    }
}

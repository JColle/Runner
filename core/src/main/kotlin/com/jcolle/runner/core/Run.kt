package com.jcolle.runner.core

import kotlinx.serialization.Serializable
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters

@Serializable
enum class RunSource { GPS, IMPORT }

@Serializable
data class RunSummary(
    val id: String,
    val title: String,
    val startMs: Long,
    val distanceM: Double,
    val durationMs: Long,
    val ascentM: Double,
    val source: RunSource,
    val averageHeartRate: Int? = null,
)

data class Run(val summary: RunSummary, val points: List<TrackPoint>) {
    companion object {
        /** The start time is the id, so importing the same run twice cannot create a duplicate. */
        fun from(
            points: List<TrackPoint>,
            source: RunSource,
            title: String,
            durationMs: Long = RunStats.durationMs(points),
        ): Run {
            require(points.size >= 2) { "A run needs at least two points" }
            val startMs = points.first().timeMs
            return Run(
                RunSummary(
                    id = "run-$startMs",
                    title = title,
                    startMs = startMs,
                    distanceM = RunStats.distanceM(points),
                    durationMs = durationMs,
                    ascentM = RunStats.ascentM(points),
                    source = source,
                    averageHeartRate = RunStats.averageHeartRate(points),
                ),
                points,
            )
        }

        fun defaultTitle(startMs: Long, zone: ZoneId = ZoneId.systemDefault()): String =
            when (Instant.ofEpochMilli(startMs).atZone(zone).hour) {
                in 5..11 -> "Morning run"
                in 12..16 -> "Afternoon run"
                in 17..21 -> "Evening run"
                else -> "Night run"
            }
    }
}

/** The Monday of the week that [date] is in. */
internal fun weekOf(date: LocalDate): LocalDate = date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))

data class WeekTotal(val weekStart: LocalDate, val distanceM: Double, val durationMs: Long, val runs: Int)

/** Totals for the last [weeks] weeks, oldest first. Weeks start on Monday and empty weeks stay in. */
fun weeklyTotals(runs: List<RunSummary>, today: LocalDate, zone: ZoneId, weeks: Int = 8): List<WeekTotal> {
    val byWeek = runs.groupBy { weekOf(Instant.ofEpochMilli(it.startMs).atZone(zone).toLocalDate()) }
    return (weeks - 1 downTo 0).map { back ->
        val start = weekOf(today).minusWeeks(back.toLong())
        val inWeek = byWeek[start].orEmpty()
        WeekTotal(start, inWeek.sumOf { it.distanceM }, inWeek.sumOf { it.durationMs }, inWeek.size)
    }
}

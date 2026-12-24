package com.jcolle.runner.core

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.math.roundToInt

enum class Effort(val label: String, val distanceM: Double) {
    K1("1 km", 1000.0),
    MILE("1 mile", 1609.344),
    K5("5 km", 5000.0),
    K10("10 km", 10_000.0),
    HALF("Half marathon", 21_097.5),
}

data class ChartPoint(val distanceM: Double, val value: Double)

object Analysis {
    /** The fastest stretch of each standard distance inside a run. */
    fun bestEfforts(points: List<TrackPoint>): Map<Effort, Long> {
        val (distance, time) = cumulative(points)
        return Effort.entries.mapNotNull { effort ->
            fastest(distance, time, effort.distanceM)?.let { effort to it }
        }.toMap()
    }

    private fun fastest(distance: DoubleArray, time: DoubleArray, target: Double): Long? {
        var best: Double? = null
        var start = 0
        for (end in distance.indices) {
            while (start + 1 < end && distance[end] - distance[start + 1] >= target) start++
            val covered = distance[end] - distance[start]
            // Points don't land exactly on the target, so scale the stretch down to it.
            if (covered >= target) {
                val elapsed = (time[end] - time[start]) * target / covered
                if (elapsed > 0 && (best == null || elapsed < best)) best = elapsed
            }
        }
        return best?.toLong()
    }

    /** Pace in milliseconds per metre along the run, averaged over [windowM] to calm GPS noise. */
    fun paceChart(points: List<TrackPoint>, windowM: Double = 200.0, count: Int = 80): List<ChartPoint> {
        val (distance, time) = cumulative(points)
        val total = distance.lastOrNull() ?: return emptyList()
        if (total < windowM * 2) return emptyList()
        return (0..count).mapNotNull { i ->
            val at = total * i / count
            val from = (at - windowM / 2).coerceIn(0.0, total - windowM)
            val pace = (interpolate(distance, time, from + windowM) - interpolate(distance, time, from)) / windowM
            if (pace > 0) ChartPoint(at, pace) else null
        }
    }

    fun elevationChart(points: List<TrackPoint>, count: Int = 80): List<ChartPoint> {
        if (points.size < 2 || points.any { it.ele == null }) return emptyList()
        val (distance, _) = cumulative(points)
        val total = distance.last()
        if (total <= 0) return emptyList()
        val elevation = DoubleArray(points.size) { points[it].ele!! }
        return (0..count).map { i -> ChartPoint(total * i / count, interpolate(distance, elevation, total * i / count)) }
    }

    /**
     * Time in each of five heart rate zones: under 60%, 60s, 70s, 80s and 90s of the maximum.
     * Null if the run has no heart rate.
     */
    fun zoneTimes(points: List<TrackPoint>, maxHeartRate: Int): List<Long>? {
        if (points.none { it.heartRate != null }) return null
        val zones = LongArray(5)
        for (i in 1 until points.size) {
            val rate = points[i].heartRate ?: continue
            if (points[i].segment != points[i - 1].segment) continue
            zones[(rate * 10 / maxHeartRate - 5).coerceIn(0, 4)] += (points[i].timeMs - points[i - 1].timeMs).coerceAtLeast(0)
        }
        return zones.toList()
    }

    /** Distance and time so far at each point, both standing still across pauses. */
    private fun cumulative(points: List<TrackPoint>): Pair<DoubleArray, DoubleArray> {
        val distance = DoubleArray(points.size)
        val time = DoubleArray(points.size)
        for (i in 1 until points.size) {
            val joined = points[i].segment == points[i - 1].segment
            distance[i] = distance[i - 1] + if (joined) distanceM(points[i - 1], points[i]) else 0.0
            time[i] = time[i - 1] + if (joined) (points[i].timeMs - points[i - 1].timeMs).coerceAtLeast(0).toDouble() else 0.0
        }
        return distance to time
    }

    private fun interpolate(xs: DoubleArray, ys: DoubleArray, x: Double): Double {
        val found = xs.binarySearch(x)
        if (found >= 0) return ys[found]
        val next = -found - 1
        if (next == 0) return ys.first()
        if (next >= xs.size) return ys.last()
        val t = (x - xs[next - 1]) / (xs[next] - xs[next - 1])
        return ys[next - 1] + (ys[next] - ys[next - 1]) * t
    }
}

/** How the last seven days compare with a normal week, taken from the four weeks before them. */
data class TrainingLoad(val last7DaysM: Double, val usualWeekM: Double, val daysSinceLastRun: Long?, val message: String)

fun trainingLoad(runs: List<RunSummary>, today: LocalDate, zone: ZoneId): TrainingLoad {
    fun daysAgo(run: RunSummary) =
        ChronoUnit.DAYS.between(Instant.ofEpochMilli(run.startMs).atZone(zone).toLocalDate(), today)

    val recent = runs.filter { daysAgo(it) in 0..6 }.sumOf { it.distanceM }
    val before = runs.filter { daysAgo(it) in 7..34 }
    val usual = before.sumOf { it.distanceM } / 4
    val since = runs.map(::daysAgo).filter { it >= 0 }.minOrNull()
    // Two runs say too little about what's normal.
    val change = if (before.size >= 3 && usual > 0) recent / usual - 1 else null
    val message = when {
        since == null -> "Record a run to start tracking your training."
        since >= 10 -> "It's been $since days since your last run. Start back with something short and easy."
        change == null -> "Keep logging runs. After a few weeks this shows how your training is changing."
        change > 0.3 -> "You've run ${(change * 100).roundToInt()}% more than usual in the last 7 days. An easier few days would help you absorb it."
        change < -0.3 -> "The last 7 days were lighter than usual, so you should be fresh for a longer run."
        else -> "Your running is steady. That's a good base to build on."
    }
    return TrainingLoad(recent, usual, since, message)
}

/** The shortest distance from [position] to any part of [route]. */
fun distanceToRouteM(position: LatLon, route: List<LatLon>): Double {
    if (route.isEmpty()) return Double.MAX_VALUE
    // Flat map around the runner. Fine over the few kilometres that matter here.
    val metersPerLat = 111_195.0
    val metersPerLon = metersPerLat * kotlin.math.cos(Math.toRadians(position.lat))
    fun x(p: LatLon) = (p.lon - position.lon) * metersPerLon
    fun y(p: LatLon) = (p.lat - position.lat) * metersPerLat
    var best = kotlin.math.hypot(x(route[0]), y(route[0]))
    for (i in 1 until route.size) {
        val ax = x(route[i - 1])
        val ay = y(route[i - 1])
        val dx = x(route[i]) - ax
        val dy = y(route[i]) - ay
        val length = dx * dx + dy * dy
        val t = if (length == 0.0) 0.0 else (-(ax * dx + ay * dy) / length).coerceIn(0.0, 1.0)
        best = minOf(best, kotlin.math.hypot(ax + t * dx, ay + t * dy))
    }
    return best
}

/** Watches how far the runner is from a planned route, and says when they leave it. */
class RouteTracker(private val route: List<LatLon>) {
    data class Status(val awayM: Double, val offRoute: Boolean, val justLeft: Boolean)

    private var reached = false
    private var off = false

    fun onPosition(position: LatLon): Status {
        val away = distanceToRouteM(position, route)
        val wasOff = off
        // Coming back needs a smaller distance than leaving, so GPS noise at the edge doesn't flip it.
        off = if (off) away > BACK_M else away > LEFT_M
        val justLeft = off && !wasOff && reached
        if (!off) reached = true
        return Status(away, off, justLeft)
    }

    private companion object {
        const val LEFT_M = 50.0
        const val BACK_M = 30.0
    }
}

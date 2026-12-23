package com.jcolle.runner.core

import kotlin.math.abs

/** One kilometre or mile of a run. The last split of a run is usually shorter than the rest. */
data class Split(val index: Int, val distanceM: Double, val durationMs: Long) {
    val paceMsPerM: Double get() = durationMs / distanceM
}

object RunStats {
    /** Elevation has to change by this much before it counts, or GPS noise adds up to a hill. */
    private const val CLIMB_THRESHOLD_M = 3.0
    private const val MIN_LAST_SPLIT_M = 10.0

    private inline fun forEachLeg(points: List<TrackPoint>, action: (TrackPoint, TrackPoint) -> Unit) {
        for (i in 1 until points.size) {
            if (points[i].segment == points[i - 1].segment) action(points[i - 1], points[i])
        }
    }

    fun distanceM(points: List<TrackPoint>): Double {
        var total = 0.0
        forEachLeg(points) { a, b -> total += distanceM(a, b) }
        return total
    }

    /** Time spent recording, without pauses. */
    fun durationMs(points: List<TrackPoint>): Long {
        var total = 0L
        forEachLeg(points) { a, b -> total += (b.timeMs - a.timeMs).coerceAtLeast(0) }
        return total
    }

    fun ascentM(points: List<TrackPoint>): Double {
        var reference: Double? = null
        var total = 0.0
        for (point in points) {
            val ele = point.ele ?: continue
            val from = reference
            if (from == null) {
                reference = ele
            } else if (abs(ele - from) >= CLIMB_THRESHOLD_M) {
                if (ele > from) total += ele - from
                reference = ele
            }
        }
        return total
    }

    fun averageHeartRate(points: List<TrackPoint>): Int? =
        points.mapNotNull { it.heartRate }.takeIf { it.isNotEmpty() }?.average()?.toInt()

    fun splits(points: List<TrackPoint>, unitM: Double): List<Split> {
        val splits = mutableListOf<Split>()
        var distance = 0.0
        var duration = 0.0
        forEachLeg(points) { a, b ->
            var legDistance = distanceM(a, b)
            var legDuration = (b.timeMs - a.timeMs).coerceAtLeast(0).toDouble()
            // One leg can finish a split, or several if the points are far apart.
            while (distance + legDistance >= unitM) {
                val part = (unitM - distance) / legDistance
                splits += Split(splits.size + 1, unitM, (duration + legDuration * part).toLong())
                legDistance *= 1 - part
                legDuration *= 1 - part
                distance = 0.0
                duration = 0.0
            }
            distance += legDistance
            duration += legDuration
        }
        if (distance >= MIN_LAST_SPLIT_M) splits += Split(splits.size + 1, distance, duration.toLong())
        return splits
    }
}

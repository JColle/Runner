package com.jcolle.runner.core

/** A raw position from the phone, before any filtering. */
data class GpsFix(
    val lat: Double,
    val lon: Double,
    val timeMs: Long,
    val accuracyM: Float,
    val ele: Double? = null,
)

enum class RecorderState { IDLE, RECORDING, PAUSED }

/**
 * Turns GPS fixes into a run. [clock] must only move forward and is used for the timer; the time
 * on each point comes from the fix. Not thread safe.
 */
class RunRecorder(private val clock: () -> Long) {
    var state = RecorderState.IDLE
        private set
    var distanceM = 0.0
        private set

    private val recorded = mutableListOf<TrackPoint>()
    private var segment = 0
    private var finishedMs = 0L
    private var resumedAt = 0L

    val points: List<TrackPoint> get() = recorded.toList()

    val durationMs: Long
        get() = finishedMs + if (state == RecorderState.RECORDING) clock() - resumedAt else 0

    fun start() {
        check(state == RecorderState.IDLE)
        resumedAt = clock()
        state = RecorderState.RECORDING
    }

    fun pause() {
        if (state != RecorderState.RECORDING) return
        finishedMs = durationMs
        state = RecorderState.PAUSED
    }

    fun resume() {
        if (state != RecorderState.PAUSED) return
        segment++
        resumedAt = clock()
        state = RecorderState.RECORDING
    }

    /** Returns the point that was added, or null if the fix was ignored. */
    fun onFix(fix: GpsFix): TrackPoint? {
        if (state != RecorderState.RECORDING || fix.accuracyM > MAX_ACCURACY_M) return null
        val point = TrackPoint(fix.lat, fix.lon, fix.timeMs, fix.ele, segment)
        val last = recorded.lastOrNull()
        if (last != null && last.segment == segment) {
            val elapsedMs = fix.timeMs - last.timeMs
            if (elapsedMs <= 0) return null
            val moved = distanceM(last, point)
            // Standing still makes the position wander, which would add distance.
            if (moved < MIN_MOVE_M) return null
            if (moved / (elapsedMs / 1000.0) > MAX_SPEED_M_PER_S) return null
            distanceM += moved
        }
        recorded += point
        return point
    }

    /** Milliseconds per metre over the last half minute, or null when there is too little to go on. */
    fun currentPaceMsPerM(nowMs: Long): Double? {
        val recent = recorded.takeLastWhile { it.segment == segment && nowMs - it.timeMs <= PACE_WINDOW_MS }
        if (recent.size < 2) return null
        val distance = RunStats.distanceM(recent)
        return if (distance < MIN_PACE_DISTANCE_M) null else (nowMs - recent.first().timeMs) / distance
    }

    /** Ends the run. Returns null if there are too few points to save. */
    fun finish(title: (startMs: Long) -> String): Run? {
        pause()
        state = RecorderState.IDLE
        if (recorded.size < 2) return null
        return Run.from(recorded.toList(), RunSource.GPS, title(recorded.first().timeMs), finishedMs)
    }

    private companion object {
        const val MAX_ACCURACY_M = 30f
        const val MIN_MOVE_M = 3.0
        const val MAX_SPEED_M_PER_S = 12.0
        const val PACE_WINDOW_MS = 30_000L
        const val MIN_PACE_DISTANCE_M = 15.0
    }
}

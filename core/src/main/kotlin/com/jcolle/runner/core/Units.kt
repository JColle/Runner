package com.jcolle.runner.core

import java.util.Locale
import kotlin.math.roundToInt
import kotlin.math.roundToLong

enum class DistanceUnit(val meters: Double, val label: String) {
    KM(1000.0, "km"),
    MILE(1609.344, "mi");

    fun distance(meters: Double): String = String.format(Locale.US, "%.2f %s", meters / this.meters, label)

    /** Pace such as "5:30 /km", or a dash when there is none. */
    fun pace(msPerM: Double?): String {
        if (msPerM == null || !msPerM.isFinite() || msPerM <= 0) return "–"
        val seconds = (msPerM * meters / 1000).roundToLong()
        return if (seconds >= 3600) "–" else String.format(Locale.US, "%d:%02d /%s", seconds / 60, seconds % 60, label)
    }

    fun elevation(meters: Double): String =
        if (this == MILE) "${(meters * 3.28084).roundToInt()} ft" else "${meters.roundToInt()} m"
}

enum class WeightUnit(val kg: Double, val label: String) {
    KG(1.0, "kg"),
    LB(0.45359237, "lb");

    /** At most one decimal, so 62.5 kg stays exact and 60.0 kg shows as 60 kg. */
    fun weight(kg: Double): String {
        val tenths = (kg / this.kg * 10).roundToLong()
        val number = if (tenths % 10 == 0L) "${tenths / 10}" else "${tenths / 10}.${tenths % 10}"
        return "$number $label"
    }

    fun total(kg: Double): String = String.format(Locale.US, "%,d %s", (kg / this.kg).roundToLong(), label)
}

fun formatDuration(ms: Long): String {
    val seconds = ms / 1000
    val h = seconds / 3600
    val m = seconds / 60 % 60
    val s = seconds % 60
    return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s) else String.format(Locale.US, "%d:%02d", m, s)
}

fun paceMsPerM(distanceM: Double, durationMs: Long): Double? = if (distanceM < 1) null else durationMs / distanceM

package com.jcolle.runner.core

import kotlinx.serialization.Serializable
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * One recorded position. [segment] goes up each time the runner pauses, so the gap between two
 * segments is never counted as distance or time.
 */
@Serializable
data class TrackPoint(
    val lat: Double,
    val lon: Double,
    val timeMs: Long,
    val ele: Double? = null,
    val segment: Int = 0,
    val heartRate: Int? = null,
)

@Serializable
data class LatLon(val lat: Double, val lon: Double)

fun TrackPoint.toLatLon() = LatLon(lat, lon)

private const val EARTH_RADIUS_M = 6_371_008.8

/** Great-circle distance in metres. */
fun distanceM(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
    val dLat = Math.toRadians(lat2 - lat1)
    val dLon = Math.toRadians(lon2 - lon1)
    val h = sin(dLat / 2).let { it * it } +
        cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2).let { it * it }
    return 2 * EARTH_RADIUS_M * asin(min(1.0, sqrt(h)))
}

fun distanceM(a: TrackPoint, b: TrackPoint) = distanceM(a.lat, a.lon, b.lat, b.lon)
fun distanceM(a: LatLon, b: LatLon) = distanceM(a.lat, a.lon, b.lat, b.lon)

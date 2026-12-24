package com.jcolle.runner.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.double
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import kotlin.math.cos
import kotlin.math.floor

data class SuggestedRoute(
    val points: List<LatLon>,
    val distanceM: Double,
    val ascentM: Double?,
    /** How much of the route, from 0 to 1, is on ground no saved run has covered. */
    val newShare: Double,
)

class RouteException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** Asks openrouteservice (run by HeiGIT, free key) for routes on foot. Calls block. */
class RouteService(
    private val http: OkHttpClient,
    private val apiKey: String,
    private val baseUrl: HttpUrl = "https://api.heigit.org/openrouteservice/".toHttpUrl(),
) {
    /**
     * Loops that start and end at one place, with the most new ground first. [seed] picks which
     * loops come back, so a new seed gives new suggestions.
     */
    fun suggest(start: LatLon, distanceM: Double, seed: Int, visited: VisitedGround, count: Int = 3): List<SuggestedRoute> {
        val routes = mutableListOf<SuggestedRoute>()
        var failure: RouteException? = null
        for (i in 0 until count) {
            try {
                routes += roundTrip(start, distanceM, seed + i, visited)
            } catch (e: RouteException) {
                failure = e
            }
        }
        // Some seeds find no loop. That only matters when none of them did.
        if (routes.isEmpty()) throw failure ?: RouteException("No routes found.")
        return routes.sortedByDescending { it.newShare }
    }

    private fun roundTrip(start: LatLon, distanceM: Double, seed: Int, visited: VisitedGround): SuggestedRoute {
        val body = buildJsonObject {
            putJsonArray("coordinates") {
                addJsonArray {
                    add(start.lon)
                    add(start.lat)
                }
            }
            put("elevation", true)
            putJsonObject("options") {
                putJsonObject("round_trip") {
                    put("length", distanceM.toInt())
                    put("points", 5)
                    put("seed", seed)
                }
            }
        }
        val path = ask(body, notFound = "The route service couldn't find a loop here")
        return SuggestedRoute(path.points, path.distanceM, path.ascentM, visited.newShareOf(path.points))
    }

    /** The way on foot from one place to another. */
    fun between(from: LatLon, to: LatLon): RouteLeg {
        val body = buildJsonObject {
            putJsonArray("coordinates") {
                for (place in listOf(from, to)) addJsonArray {
                    add(place.lon)
                    add(place.lat)
                }
            }
            put("elevation", true)
        }
        return ask(body, notFound = "There's no path to that spot. Try closer to a street or path")
    }

    private fun ask(body: JsonObject, notFound: String): RouteLeg {
        val request = Request.Builder()
            .url(baseUrl.newBuilder().addPathSegments("v2/directions/foot-walking/geojson").build())
            .header("Authorization", apiKey)
            .post(body.toString().toRequestBody("application/json".toMediaType()))
            .build()
        val (code, text) = try {
            http.newCall(request).execute().use { it.code to it.body?.string().orEmpty() }
        } catch (e: IOException) {
            throw RouteException("Couldn't reach the route service. Check your connection.", e)
        }
        when (code) {
            200 -> Unit
            401, 403 -> throw RouteException("The route service didn't accept your key. Check it in Settings.")
            429 -> throw RouteException("You've reached the route service's limit for now. Try again later.")
            else -> throw RouteException("$notFound (error $code).")
        }
        return try {
            parse(Json.parseToJsonElement(text).jsonObject)
        } catch (e: Exception) {
            throw RouteException("The route service sent an answer the app can't read.", e)
        }
    }

    private fun parse(json: JsonObject): RouteLeg {
        val feature = json.getValue("features").jsonArray.first().jsonObject
        val points = feature.getValue("geometry").jsonObject.getValue("coordinates").jsonArray.map {
            LatLon(lat = it.jsonArray[1].jsonPrimitive.double, lon = it.jsonArray[0].jsonPrimitive.double)
        }
        require(points.size >= 2)
        return RouteLeg(points, feature["properties"]?.jsonObject?.get("ascent")?.jsonPrimitive?.doubleOrNull)
    }
}

/** Remembers roughly where past runs went, as a grid of squares about 30 metres wide. */
class VisitedGround(runs: List<List<LatLon>> = emptyList()) {
    private val cells = HashSet<Pair<Long, Long>>()

    init {
        runs.forEach { run -> walk(run) { cells += cellOf(it) } }
    }

    fun newShareOf(route: List<LatLon>): Double {
        var total = 0
        var fresh = 0
        walk(route) { point ->
            total++
            val (x, y) = cellOf(point)
            // Neighbours count too: GPS drifts, and the other pavement is the same street.
            val seen = (-1L..1L).any { dx -> (-1L..1L).any { dy -> (x + dx to y + dy) in cells } }
            if (!seen) fresh++
        }
        return if (total == 0) 0.0 else fresh.toDouble() / total
    }

    private fun cellOf(point: LatLon): Pair<Long, Long> {
        val y = floor(point.lat * METERS_PER_DEGREE / CELL_M).toLong()
        // Use the row's latitude, not the point's, so that every point in a row shares one scale.
        val rowLat = y * CELL_M / METERS_PER_DEGREE
        val x = floor(point.lon * METERS_PER_DEGREE * cos(Math.toRadians(rowLat)) / CELL_M).toLong()
        return x to y
    }

    /** Visits points at most [STEP_M] apart, because routes have long straight legs. */
    private fun walk(points: List<LatLon>, visit: (LatLon) -> Unit) {
        points.firstOrNull()?.let(visit)
        for (i in 1 until points.size) {
            val a = points[i - 1]
            val b = points[i]
            val steps = (distanceM(a, b) / STEP_M).toInt() + 1
            for (step in 1..steps) {
                val t = step.toDouble() / steps
                visit(LatLon(a.lat + (b.lat - a.lat) * t, a.lon + (b.lon - a.lon) * t))
            }
        }
    }

    private companion object {
        const val METERS_PER_DEGREE = 111_195.0
        const val CELL_M = 30.0
        const val STEP_M = 15.0
    }
}

package com.jcolle.runner.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/** One stretch of a route. [ascentM] is null when the climb isn't known. */
data class RouteLeg(val points: List<LatLon>, val ascentM: Double?) {
    val distanceM: Double = points.zipWithNext { a, b -> distanceM(a, b) }.sum()

    companion object {
        fun straight(from: LatLon, to: LatLon) = RouteLeg(listOf(from, to), ascentM = null)
    }
}

/** A route being drawn, one tap at a time. [stops] are the taps and [legs] connect them. */
data class RouteDraft(val stops: List<LatLon> = emptyList(), val legs: List<RouteLeg> = emptyList()) {
    val distanceM: Double get() = legs.sumOf { it.distanceM }

    /** Null as soon as one leg's climb isn't known, because the rest would be too low a number. */
    val ascentM: Double? get() = if (legs.isEmpty() || legs.any { it.ascentM == null }) null else legs.sumOf { it.ascentM!! }

    val points: List<LatLon>
        get() = legs.flatMapIndexed { i, leg -> if (i == 0) leg.points else leg.points.drop(if (leg.points.first() == legs[i - 1].points.last()) 1 else 0) }

    fun start(at: LatLon) = RouteDraft(listOf(at))

    /** Paths rarely pass through the exact spot that was tapped, so the stop moves to where the leg ends. */
    fun plus(leg: RouteLeg): RouteDraft {
        val moved = if (legs.isEmpty()) listOf(leg.points.first()) else stops
        return RouteDraft(moved + leg.points.last(), legs + leg)
    }

    fun undo() = if (legs.isEmpty()) RouteDraft() else RouteDraft(stops.dropLast(1), legs.dropLast(1))
}

@Serializable
data class SavedRoute(
    val id: String,
    val name: String,
    val createdMs: Long,
    val points: List<LatLon>,
    val distanceM: Double,
    val ascentM: Double? = null,
)

/** Keeps saved routes, one file each. */
class RouteStore(private val dir: File) {
    private val json = Json { ignoreUnknownKeys = true }

    private fun file(id: String) = File(dir, "$id.json")

    @Synchronized
    fun list(): List<SavedRoute> = dir.listFiles { file -> file.name.endsWith(".json") }.orEmpty()
        .mapNotNull { runCatching { json.decodeFromString(SavedRoute.serializer(), it.readText()) }.getOrNull() }
        .sortedByDescending { it.createdMs }

    @Synchronized
    fun save(route: SavedRoute) {
        dir.mkdirs()
        // Written aside first, so a crash halfway can't damage a route.
        val part = File(dir, "${route.id}.part")
        part.writeText(json.encodeToString(SavedRoute.serializer(), route))
        if (!part.renameTo(file(route.id))) throw java.io.IOException("Could not save the route")
    }

    @Synchronized
    fun delete(id: String) {
        file(id).delete()
    }
}

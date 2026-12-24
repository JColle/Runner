package com.jcolle.runner.core

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class RouteDraftTest {
    private val a = LatLon(51.0, 0.0)
    private val b = LatLon(51.01, 0.0)
    private val c = LatLon(51.01, 0.01)

    @Test fun `grows with each leg and can be undone`() {
        val one = RouteDraft().start(a).plus(RouteLeg(listOf(a, b), 10.0))
        val two = one.plus(RouteLeg(listOf(b, c), 5.0))
        assertEquals(listOf(a, b, c), two.points)
        assertEquals(listOf(a, b, c), two.stops)
        assertEquals(15.0, two.ascentM)
        assertEquals(1112.0 + 699.8, two.distanceM, 1.0)
        assertEquals(one, two.undo())
        assertEquals(RouteDraft(listOf(a)), one.undo())
        assertEquals(RouteDraft(), one.undo().undo())
    }

    @Test fun `doesn't claim a climb it can't know`() {
        assertNull(RouteDraft().start(a).plus(RouteLeg(listOf(a, b), 10.0)).plus(RouteLeg.straight(b, c)).ascentM)
    }

    @Test fun `stops move onto the path`() {
        val onPath = LatLon(51.0001, 0.0)
        assertEquals(listOf(onPath, b), RouteDraft().start(a).plus(RouteLeg(listOf(onPath, b), 1.0)).stops)
    }

    @Test fun `keeps routes`() {
        val store = RouteStore(Files.createTempDirectory("routes").toFile())
        val route = SavedRoute("route-1", "River loop", 1, listOf(a, b), 1112.0, 10.0)
        store.save(route)
        store.save(route.copy(id = "route-2", createdMs = 2))
        assertEquals(listOf("route-2", "route-1"), store.list().map { it.id })
        store.delete("route-2")
        assertEquals(listOf(route), store.list())
    }
}

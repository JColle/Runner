package com.jcolle.runner.core

import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AnalysisTest {
    /** 1 km at 4 m/s in the middle of slower running at 2.5 m/s. */
    private val fartlek = buildList {
        var meters = 0.0
        for (s in 0..1400 step 5) {
            add(TrackPoint(51.5 + meters / 111_195.08, -0.1, s * 1000L, ele = 10.0, heartRate = if (s < 700) 120 else 165))
            meters += 5 * if (s in 400 until 650) 4.0 else 2.5
        }
    }

    @Test fun `finds the fastest kilometre inside a run`() {
        val best = Analysis.bestEfforts(fartlek)
        assertEquals(250_000.0, best.getValue(Effort.K1).toDouble(), 1500.0)
        assertTrue(Effort.MILE in best)
        assertTrue(Effort.K5 !in best)
    }

    @Test fun `pace chart shows the fast part`() {
        val chart = Analysis.paceChart(fartlek)
        assertEquals(250.0, chart.minOf { it.value }, 3.0)
        assertEquals(400.0, chart.first().value, 3.0)
        assertEquals(emptyList(), Analysis.paceChart(northward(3)))
    }

    @Test fun `elevation chart needs elevation`() {
        assertEquals(81, Analysis.elevationChart(fartlek).size)
        assertEquals(emptyList(), Analysis.elevationChart(northward(50)))
    }

    @Test fun `heart rate zones add up`() {
        val zones = Analysis.zoneTimes(fartlek, 190)!!
        assertEquals(1_400_000, zones.sum())
        assertEquals(695_000, zones[1])
        assertEquals(705_000, zones[3])
        assertNull(Analysis.zoneTimes(northward(5), 190))
    }

    @Test fun `profile estimates`() {
        val profile = Profile(birthYear = 1986, weightKg = 80.0)
        assertEquals(40, profile.age(2026))
        assertEquals(180, profile.maxHeartRate(2026))
        assertEquals(400, profile.kcalFor(5000.0))
        assertNull(Profile().maxHeartRate(2026))
    }

    @Test fun `training load compares with the weeks before`() {
        val today = LocalDate.of(2026, 3, 31)
        fun run(daysAgo: Long, points: Int) = Run.from(
            northward(points, startMs = today.minusDays(daysAgo).atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli() + daysAgo),
            RunSource.GPS, "r",
        ).summary
        fun load(vararg runs: RunSummary) = trainingLoad(runs.toList(), today, ZoneOffset.UTC)

        val steady = listOf(run(8, 101), run(15, 101), run(22, 101), run(29, 101))
        assertTrue("steady" in load(run(1, 101), *steady.toTypedArray()).message)
        assertTrue("100% more" in load(run(1, 201), *steady.toTypedArray()).message)
        assertTrue("lighter" in load(run(1, 21), *steady.toTypedArray()).message)
        assertTrue("15 days" in load(run(15, 101)).message)
        assertTrue("Keep logging" in load(run(1, 101)).message)
        assertTrue("Record a run" in load().message)
    }

    @Test fun `distance to a route uses its lines, not just its corners`() {
        val route = listOf(LatLon(51.5, -0.1), LatLon(51.51, -0.1))
        assertEquals(0.0, distanceToRouteM(LatLon(51.505, -0.1), route), 0.5)
        assertEquals(69.2, distanceToRouteM(LatLon(51.505, -0.099), route), 1.0)
        assertEquals(111.2, distanceToRouteM(LatLon(51.511, -0.1), route), 0.5)
    }

    @Test fun `says once when the runner leaves the route`() {
        val tracker = RouteTracker(listOf(LatLon(51.0, 0.0), LatLon(51.1, 0.0)))
        fun at(metersEast: Double) =
            tracker.onPosition(LatLon(51.05, metersEast / (111_195.0 * kotlin.math.cos(Math.toRadians(51.05)))))

        // Still walking to the route, so there's nothing to have left.
        assertEquals(true to false, at(200.0).let { it.offRoute to it.justLeft })
        assertEquals(false to false, at(5.0).let { it.offRoute to it.justLeft })
        assertEquals(true to true, at(60.0).let { it.offRoute to it.justLeft })
        assertEquals(true to false, at(40.0).let { it.offRoute to it.justLeft })
        assertEquals(false to false, at(20.0).let { it.offRoute to it.justLeft })
        assertEquals(true to true, at(60.0).let { it.offRoute to it.justLeft })
    }
}

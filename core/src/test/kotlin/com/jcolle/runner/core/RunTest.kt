package com.jcolle.runner.core

import java.io.File
import java.nio.file.Files
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Points going north at a steady [speed] in metres per second, one every [everyS] seconds. */
fun northward(count: Int, speed: Double = 3.0, everyS: Int = 5, startMs: Long = 1_000_000, lat0: Double = 51.5, segment: Int = 0) =
    List(count) { i ->
        TrackPoint(lat0 + i * speed * everyS / 111_195.08, -0.1, startMs + i * everyS * 1000L, segment = segment)
    }

class RunStatsTest {
    @Test fun `distance and duration add up`() {
        val points = northward(201)
        assertEquals(3000.0, RunStats.distanceM(points), 1.0)
        assertEquals(1_000_000, RunStats.durationMs(points))
    }

    @Test fun `a pause adds no distance or time`() {
        val before = northward(11)
        val after = northward(11, startMs = 9_000_000, lat0 = 51.6, segment = 1)
        assertEquals(300.0, RunStats.distanceM(before + after), 0.5)
        assertEquals(100_000, RunStats.durationMs(before + after))
    }

    @Test fun `splits are interpolated and keep the remainder`() {
        val splits = RunStats.splits(northward(168, speed = 3.0), 1000.0)
        assertEquals(listOf(1, 2, 3), splits.map { it.index })
        assertEquals(333_333.0, splits[0].durationMs.toDouble(), 100.0)
        assertEquals(505.0, splits[2].distanceM, 1.0)
    }

    @Test fun `one long leg can finish several splits`() {
        val points = listOf(TrackPoint(51.0, 0.0, 0), TrackPoint(51.0 + 2500 / 111_195.08, 0.0, 750_000))
        assertEquals(listOf(300_000L, 300_000L, 150_000L), RunStats.splits(points, 1000.0).map { (it.durationMs + 50) / 100 * 100 })
    }

    @Test fun `small elevation noise is not climbing`() {
        val noisy = northward(50).mapIndexed { i, p -> p.copy(ele = 20.0 + i % 2) }
        assertEquals(0.0, RunStats.ascentM(noisy))
        val hill = northward(21).mapIndexed { i, p -> p.copy(ele = if (i <= 10) i * 5.0 else (20 - i) * 5.0) }
        assertEquals(50.0, RunStats.ascentM(hill))
    }
}

class RunRecorderTest {
    private var now = 0L
    private val recorder = RunRecorder { now }

    private fun fix(meters: Double, atS: Int, accuracy: Float = 5f) =
        recorder.onFix(GpsFix(51.5 + meters / 111_195.08, -0.1, atS * 1000L, accuracy))

    @Test fun `ignores vague, tiny and impossible moves`() {
        recorder.start()
        assertNotNull(fix(0.0, 0))
        assertNull(fix(10.0, 3, accuracy = 80f))
        assertNull(fix(1.0, 4))
        assertNull(fix(500.0, 5))
        assertNotNull(fix(15.0, 6))
        assertEquals(15.0, recorder.distanceM, 0.1)
    }

    @Test fun `slow walking still counts`() {
        recorder.start()
        for (s in 0..100) fix(s * 0.8, s)
        assertEquals(80.0, recorder.distanceM, 4.0)
    }

    @Test fun `pausing stops the clock and drops the gap`() {
        recorder.start()
        fix(0.0, 0); fix(30.0, 10)
        now = 10_000
        recorder.pause()
        now = 60_000
        assertNull(fix(500.0, 40))
        assertEquals(10_000, recorder.durationMs)
        recorder.resume()
        fix(900.0, 60); fix(930.0, 70)
        now = 70_000
        val run = assertNotNull(recorder.finish { "Test" })
        assertEquals(20_000, run.summary.durationMs)
        assertEquals(60.0, run.summary.distanceM, 0.5)
    }

    @Test fun `current pace uses recent points and disappears when standing`() {
        recorder.start()
        for (s in 0..60 step 5) fix(s * 3.0, s)
        assertEquals(1000 / 3.0, recorder.currentPaceMsPerM(60_000)!!, 5.0)
        assertNull(recorder.currentPaceMsPerM(120_000))
    }

    @Test fun `a run with no movement is not saved`() {
        recorder.start()
        fix(0.0, 0)
        assertNull(recorder.finish { "Test" })
    }
}

class RunStoreTest {
    private val dir: File = Files.createTempDirectory("runs").toFile()
    private val store = RunStore(dir)

    @Test fun `saves, lists newest first, loads and deletes`() {
        val old = Run.from(northward(20), RunSource.GPS, "Old")
        val new = Run.from(northward(20, startMs = 5_000_000), RunSource.IMPORT, "New")
        store.save(old); store.save(new)
        assertEquals(listOf("New", "Old"), store.list().map { it.title })
        assertEquals(old, RunStore(dir).load(old.summary.id))
        store.delete(old.summary.id)
        assertEquals(listOf("New"), store.list().map { it.title })
        assertNull(store.load(old.summary.id))
    }

    @Test fun `recovers a run that was cut off mid-line`() {
        val points = northward(10)
        points.forEach(store::appendToJournal)
        File(dir, "recording.jsonl").appendText("""{"lat":51.5,"lo""")
        val recovered = assertNotNull(RunStore(dir).recoverUnfinished())
        assertEquals(points, recovered.points)
        assertEquals(1, store.list().size)
        assertNull(store.recoverUnfinished())
    }

    @Test fun `weekly totals include empty weeks`() {
        // 5 January 2026 is a Monday.
        val monday = LocalDate.of(2026, 1, 5).atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli()
        val runs = listOf(monday - 1000, monday, monday + 86_400_000).map {
            Run.from(northward(11, startMs = it), RunSource.GPS, "r").summary
        }
        val weeks = weeklyTotals(runs, LocalDate.of(2026, 1, 14), ZoneOffset.UTC, weeks = 3)
        assertEquals(listOf(1, 2, 0), weeks.map { it.runs })
        assertEquals(300.0, weeks[1].distanceM, 1.0)
    }

    @Test fun `formats distance, pace and time`() {
        assertEquals("5.00 km", DistanceUnit.KM.distance(5000.0))
        assertEquals("5:00 /km", DistanceUnit.KM.pace(0.3 * 1000))
        assertEquals("8:03 /mi", DistanceUnit.MILE.pace(300.0))
        assertEquals("–", DistanceUnit.KM.pace(null))
        assertEquals("1:01:05", formatDuration(3_665_000))
        assertTrue(formatDuration(65_000) == "1:05")
    }
}

package com.jcolle.runner.core

import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import java.io.File
import java.nio.file.Files
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class HevyTest {
    private val server = MockWebServer().apply { start() }
    private val client = HevyClient(OkHttpClient(), "secret", server.url("/"))
    private val store = GymStore(File(Files.createTempDirectory("gym").toFile(), "sub/hevy.json"))
    private val now = Instant.parse("2026-01-10T12:00:00Z")

    @AfterTest fun stop() = server.shutdown()

    private fun workout(id: String, day: Int, title: String = id) =
        """{"id":"$id","title":"$title","routine_id":null,"start_time":"2026-01-0${day}T10:00:00+00:00","end_time":"2026-01-0${day}T11:00:00Z",
        "exercises":[{"index":0,"title":"Bench Press (Barbell)","notes":null,"exercise_template_id":"79D0BB3A","superset_id":null,"sets":[
          {"index":0,"type":"warmup","weight_kg":40,"reps":10,"distance_meters":null,"duration_seconds":null,"rpe":null},
          {"index":1,"type":"normal","weight_kg":62.5,"reps":8,"rpe":8.5},
          {"index":2,"type":"normal","weight_kg":null,"reps":12}]}]}"""

    private fun page(count: Int, vararg workouts: String) =
        MockResponse().setBody("""{"page":1,"page_count":$count,"workouts":[${workouts.joinToString()}]}""")

    @Test fun `first sync reads every page, later ones only changes`() {
        server.enqueue(page(2, workout("a", 5), workout("b", 6)))
        server.enqueue(page(2, workout("c", 7)))
        assertEquals(listOf("c", "b", "a"), store.sync(client, now).map { it.id })
        assertEquals("/v1/workouts?page=1&pageSize=10", server.takeRequest().run { assertEquals("secret", getHeader("api-key")); path })
        assertEquals("/v1/workouts?page=2&pageSize=10", server.takeRequest().path)

        server.enqueue(
            MockResponse().setBody(
                """{"page":1,"page_count":1,"events":[{"type":"deleted","id":"a","deleted_at":"2026-01-10T12:05:00Z"},
                {"type":"updated","workout":${workout("b", 6, "Renamed")}},{"type":"updated","workout":${workout("a", 5)}},
                {"type":"updated","workout":${workout("d", 9)}}]}""",
            ),
        )
        store.sync(client, now.plusSeconds(3600))
        assertEquals(listOf("d", "c", "Renamed"), store.workouts().map { it.title })
        assertEquals("2026-01-10T11:50:00Z", server.takeRequest().requestUrl!!.queryParameter("since"))
    }

    @Test fun `a failed sync keeps the saved workouts`() {
        server.enqueue(page(1, workout("a", 5)))
        store.sync(client, now)
        server.enqueue(MockResponse().setResponseCode(401))
        val error = assertFailsWith<HevyException> { store.sync(client, now) }
        assertTrue("key" in error.message!!)
        assertEquals(1, store.workouts().size)
    }

    @Test fun `an empty account is not an error`() {
        server.enqueue(MockResponse().setResponseCode(404))
        assertEquals(emptyList(), store.sync(client, now))
    }

    @Test fun `volume skips warm-ups and bodyweight sets`() {
        server.enqueue(page(1, workout("a", 5)))
        val workout = client.allWorkouts().single()
        assertEquals(500.0, workout.volumeKg)
        assertEquals(2, workout.workingSets)
        assertEquals(3_600_000, workout.durationMs)
        val weeks = gymWeeks(listOf(workout), LocalDate.of(2026, 1, 14), ZoneOffset.UTC, weeks = 2)
        assertEquals(listOf(500.0, 0.0), weeks.map { it.volumeKg })
    }

    @Test fun `formats weights`() {
        assertEquals("62.5 kg", WeightUnit.KG.weight(62.5))
        assertEquals("60 kg", WeightUnit.KG.weight(60.0))
        assertEquals("135 lb", WeightUnit.LB.weight(61.235))
        assertEquals("12,345 kg", WeightUnit.KG.total(12345.2))
    }
}

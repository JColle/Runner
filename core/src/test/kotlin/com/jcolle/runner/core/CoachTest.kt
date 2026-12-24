package com.jcolle.runner.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import java.nio.file.Files
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CoachTest {
    private val server = MockWebServer().apply { start() }
    private val coach = Coach("secret", server.url("/").toString().trimEnd('/'))
    private val run = Run.from(northward(401), RunSource.GPS, "Test")
    private val context = CoachContext(
        Profile(1990, 180.0, 75.0, Experience.ONE_TO_THREE, "Run a 10k"),
        listOf(run.summary), emptyList(), DistanceUnit.KM, LocalDate.of(2026, 1, 14), ZoneOffset.UTC,
    )

    @AfterTest fun stop() {
        coach.close()
        server.shutdown()
    }

    private fun answer(text: String, stop: String = "end_turn") = MockResponse()
        .setHeader("Content-Type", "application/json")
        .setBody(
            """{"id":"msg_1","type":"message","role":"assistant","model":"claude-opus-5-6","stop_sequence":null,"stop_reason":"$stop",
            "content":[{"type":"thinking","thinking":"","signature":"x"},{"type":"text","text":${JsonPrimitive(text)},"citations":null}],
            "usage":{"input_tokens":1,"output_tokens":1}}""",
        )

    @Test fun `reviews a run without sending where it was`() {
        server.enqueue(answer("""{"headline":"Good pacing.","went_well":["Even splits"],"to_improve":["Run longer"],"next_run":"5 km easy"}"""))
        assertEquals(RunReview("Good pacing.", listOf("Even splits"), listOf("Run longer"), "5 km easy"), coach.review(context, run))

        val request = server.takeRequest()
        assertEquals("/v1/messages", request.requestUrl!!.encodedPath)
        assertEquals("Bearer secret", request.getHeader("Authorization"))
        val text = request.body.readUtf8()
        val body = Json.parseToJsonElement(text).jsonObject
        assertEquals("claude-opus-5-6", body["model"]!!.jsonPrimitive.content)
        val output = body["output_config"]!!.jsonObject
        assertEquals("medium", output["effort"]!!.jsonPrimitive.content)
        assertFalse(output["format"]!!.jsonObject["schema"]!!.jsonObject["additionalProperties"]!!.jsonPrimitive.boolean)
        assertTrue("6.00 km" in text && "Run a 10k" in text && "Age: 36" in text)
        assertFalse("51.5" in text, "positions must stay on the phone")
        // The run itself isn't part of its own history.
        assertTrue("None recorded" in text)
    }

    @Test fun `plans a week`() {
        server.enqueue(answer("""{"summary":"Fine.","recommendations":["Rest"],"sessions":[{"day":"Monday","title":"Rest","details":"Nothing"}]}"""))
        assertEquals("Monday", coach.plan(context).sessions.single().day)
    }

    @Test fun `explains failures`() {
        server.enqueue(MockResponse().setResponseCode(401).setBody("""{"type":"error","error":{"type":"authentication_error","message":"no"}}"""))
        assertTrue("key" in assertFailsWith<CoachException> { coach.plan(context) }.message!!)
        for (stop in listOf("refusal", "max_tokens", "schema_enforcement_failed")) {
            server.enqueue(answer("""{"summary":""", stop))
            assertFailsWith<CoachException> { coach.plan(context) }
        }
        server.enqueue(answer("not json"))
        assertFailsWith<CoachException> { coach.plan(context) }
    }

    @Test fun `keeps answers`() {
        val store = CoachStore(Files.createTempDirectory("coach").toFile())
        val review = RunReview("a", listOf("b"), listOf("c"), "d")
        store.saveReview("run-1", review)
        assertEquals(review, store.review("run-1"))
        store.deleteReview("run-1")
        assertEquals(null, store.review("run-1"))
        assertEquals(null, store.plan())
    }
}

package com.jcolle.runner.core

import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class RouteServiceTest {
    private val server = MockWebServer().apply { start() }
    private val service = RouteService(OkHttpClient(), "secret", server.url("/ors/"))
    private val home = LatLon(51.5, -0.1)

    @AfterTest fun stop() = server.shutdown()

    private fun loop(vararg lonLat: Pair<Double, Double>) = MockResponse().setBody(
        """{"type":"FeatureCollection","features":[{"properties":{"ascent":42.5,"summary":{"distance":1}},
        "geometry":{"type":"LineString","coordinates":[${lonLat.joinToString { "[${it.first},${it.second},10.0]" }}]}}]}""",
    )

    @Test fun `asks for loops and puts new ground first`() {
        val known = arrayOf(-0.1 to 51.5, -0.1 to 51.51, -0.1 to 51.5)
        val fresh = arrayOf(-0.1 to 51.5, -0.08 to 51.5, -0.1 to 51.5)
        server.enqueue(loop(*known))
        server.enqueue(MockResponse().setResponseCode(404))
        server.enqueue(loop(*fresh))
        val visited = VisitedGround(listOf(known.map { LatLon(it.second, it.first) }))

        val routes = service.suggest(home, 5000.0, seed = 7, visited)

        assertEquals(2, routes.size)
        assertEquals(51.5, routes[0].points[1].lat)
        assertTrue(routes[0].newShare > 0.9, "was ${routes[0].newShare}")
        assertEquals(0.0, routes[1].newShare)
        assertEquals(42.5, routes[0].ascentM)

        val request = server.takeRequest()
        assertEquals("/ors/v2/directions/foot-walking/geojson", request.path)
        assertEquals("secret", request.getHeader("Authorization"))
        assertEquals(
            """{"coordinates":[[-0.1,51.5]],"elevation":true,"options":{"round_trip":{"length":5000,"points":5,"seed":7}}}""",
            request.body.readUtf8(),
        )
    }

    @Test fun `says when the key is wrong`() {
        repeat(3) { server.enqueue(MockResponse().setResponseCode(403)) }
        val error = assertFailsWith<RouteException> { service.suggest(home, 5000.0, 1, VisitedGround()) }
        assertTrue("key" in error.message!!)
    }

    @Test fun `finds the way between two places`() {
        server.enqueue(loop(-0.1 to 51.5, -0.1 to 51.51))
        val leg = service.between(home, LatLon(51.51, -0.1))
        assertEquals(1112.0, leg.distanceM, 1.0)
        assertEquals(42.5, leg.ascentM)
        assertEquals("""{"coordinates":[[-0.1,51.5],[-0.1,51.51]],"elevation":true}""", server.takeRequest().body.readUtf8())
    }
}

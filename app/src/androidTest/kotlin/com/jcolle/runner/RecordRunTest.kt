package com.jcolle.runner

import android.Manifest
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.RectF
import android.location.Location
import android.location.LocationManager
import android.location.provider.ProviderProperties
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import com.jcolle.runner.core.RunSource
import com.jcolle.runner.ui.RouteImages
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.maplibre.android.maps.MapView
import java.io.File
import kotlin.math.abs

/** Records a run from start to finish on a real Android system, with made-up GPS positions. */
@RunWith(AndroidJUnit4::class)
class RecordRunTest {
    @get:Rule(order = 0)
    val permissions: GrantPermissionRule = GrantPermissionRule.grant(
        Manifest.permission.ACCESS_FINE_LOCATION,
        Manifest.permission.ACCESS_COARSE_LOCATION,
        Manifest.permission.POST_NOTIFICATIONS,
    )

    @get:Rule(order = 1)
    val compose = createAndroidComposeRule<MainActivity>()

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext as RunnerApp
    private val locations = app.getSystemService(LocationManager::class.java)

    @Before fun fakeGps() {
        instrumentation.uiAutomation
            .executeShellCommand("appops set ${app.packageName} android:mock_location allow").close()
        for (permission in HealthData.PERMISSIONS) {
            instrumentation.uiAutomation.executeShellCommand("pm grant ${app.packageName} $permission").close()
        }
        SystemClock.sleep(1000)
        locations.addTestProvider(
            LocationManager.GPS_PROVIDER, false, true, false, false, true, true, true,
            ProviderProperties.POWER_USAGE_LOW, ProviderProperties.ACCURACY_FINE,
        )
        locations.setTestProviderEnabled(LocationManager.GPS_PROVIDER, true)
        app.store.list().forEach { app.store.delete(it.id) }
        app.routes.list().forEach { app.routes.delete(it.id) }
    }

    @After fun realGps() {
        locations.removeTestProvider(LocationManager.GPS_PROVIDER)
    }

    private fun moveTo(metersNorth: Double) {
        locations.setTestProviderLocation(
            LocationManager.GPS_PROVIDER,
            Location(LocationManager.GPS_PROVIDER).apply {
                latitude = 51.5074 + metersNorth / 111_195.0
                longitude = -0.1657
                altitude = 20.0
                accuracy = 5f
                time = System.currentTimeMillis()
                elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
            },
        )
        letAppRun(1000)
    }

    /** A plain sleep would freeze the screen, because Compose tests hold the frame clock. */
    private fun letAppRun(ms: Long) {
        val end = SystemClock.elapsedRealtime() + ms
        while (SystemClock.elapsedRealtime() < end) {
            compose.waitForIdle()
            SystemClock.sleep(50)
        }
    }

    private fun waitFor(text: String) =
        compose.waitUntil(15_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }

    /** Fails unless a map is zoomed in on the run and has its line on screen. */
    private fun assertMapShowsTheRun() {
        var seen = "no map"
        val deadline = SystemClock.elapsedRealtime() + 60_000
        while (SystemClock.elapsedRealtime() < deadline) {
            letAppRun(1000)
            var shown = false
            instrumentation.runOnMainSync {
                findMap(compose.activity.window.decorView)?.getMapAsync { map ->
                    val camera = map.cameraPosition
                    val lines = map.queryRenderedFeatures(RectF(0f, 0f, map.width, map.height), "track-line")
                    seen = "zoom ${camera.zoom} at ${camera.target}, ${lines.size} lines"
                    shown = camera.zoom > 13 && lines.isNotEmpty() &&
                        abs(camera.target!!.latitude - 51.5074) < 0.01 && abs(camera.target!!.longitude + 0.1657) < 0.01
                }
            }
            if (shown) return
        }
        fail("The map doesn't show the run: $seen")
    }

    private fun findMap(view: View): MapView? = when (view) {
        is MapView -> view
        is ViewGroup -> (0 until view.childCount).firstNotNullOfOrNull { findMap(view.getChildAt(it)) }
        else -> null
    }

    private fun screenshot(name: String) {
        val dir = InstrumentationRegistry.getArguments().getString("additionalTestOutputDir") ?: return
        val bitmap = instrumentation.uiAutomation.takeScreenshot() ?: return
        File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun recordsPausesAndSavesARun() {
        compose.onNodeWithText("Record").performClick()
        waitFor("Start")
        compose.onNodeWithText("Start").performClick()
        waitFor("Pause")
        for (i in 0..20) moveTo(i * 4.0)
        assertMapShowsTheRun()
        screenshot("1-recording")

        compose.onNodeWithText("Pause").performClick()
        waitFor("Finish")
        // Moving while paused must not count.
        for (i in 1..3) moveTo(80.0 + i * 8.0)
        compose.onNodeWithText("Resume").performClick()
        waitFor("Pause")
        for (i in 0..5) moveTo(110.0 + i * 4.0)
        compose.onNodeWithText("Pause").performClick()
        waitFor("Finish")
        compose.onNodeWithText("Finish").performClick()
        compose.onNodeWithText("Save run").performClick()

        waitFor("Splits")
        assertMapShowsTheRun()
        screenshot("2-finished-run")
        val run = app.store.list().single()
        assertEquals(RunSource.GPS, run.source)
        assertEquals(100.0, run.distanceM, 6.0)

        askTheCoach(run.id)

        compose.onNodeWithText("Home").performClick()
        waitFor("This week")
        compose.onNodeWithText("Last 8 weeks").assertIsDisplayed()
        assertMapPictureWasMade(run.id)
        screenshot("4-home")

        compose.onNodeWithText("Training").performClick()
        waitFor("Your gym workouts")
        compose.onNodeWithText("Open Settings").assertIsDisplayed()

        // Android 14 has Health Connect built in, so this reads the real thing, which is empty here.
        compose.onNodeWithText("Health").performClick()
        waitFor("Steps today")
        waitFor("Eaten today")
        compose.onNodeWithText("Allow access").assertDoesNotExist()

        compose.onNodeWithText("Coach").performClick()
        waitFor("About you")
        screenshot("5-coach")

        compose.onNodeWithText("Routes").performClick()
        waitFor("Find new routes")
        drawARoute()
        compose.onNodeWithText("Find").performClick()
        compose.onNodeWithText("Open Settings").performClick()
        waitFor("Kilometres")
        screenshot("7-settings")
    }

    /** Without a route key, so the lines are straight and no server is involved. */
    private fun drawARoute() {
        compose.onNodeWithText("Draw").performClick()
        letAppRun(8000)
        val map = compose.onNodeWithTag("draw-map")
        for (across in listOf(0.3f, 0.7f)) {
            map.performTouchInput { click(percentOffset(across, 0.4f)) }
            letAppRun(1500)
        }
        screenshot("6-draw")
        // The buttons only work once there's a route.
        compose.onNodeWithText("Save").performClick()
        compose.onNodeWithText("Route name").performTextInput("Test loop")
        compose.onNodeWithText("Save route").performClick()
        compose.waitUntil(15_000) { app.routes.list().isNotEmpty() }
        val route = app.routes.list().single()
        assertEquals("Test loop", route.name)
        assertEquals(2, route.points.size)
        assertTrue("The route is ${route.distanceM} m long", route.distanceM in 50.0..2000.0)

        compose.onNodeWithText("Saved").performClick()
        waitFor("Test loop")
        compose.onNodeWithText("Run").performClick()
        compose.waitUntil(15_000) { compose.onAllNodesWithText("Following a", substring = true).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Clear").performClick()
        compose.onNodeWithText("Routes").performClick()
    }

    /** With a stand-in for Anthropic's server, so this costs nothing but still runs its library on Android. */
    private fun askTheCoach(runId: String) {
        MockWebServer().use { server ->
            server.enqueue(
                MockResponse().setHeader("Content-Type", "application/json").setBody(
                    """
                    {"id":"msg_1","type":"message","role":"assistant","model":"claude-opus-5-6","stop_reason":"end_turn",
                     "stop_sequence":null,"usage":{"input_tokens":1,"output_tokens":1},
                     "content":[{"type":"text","text":"{\"headline\":\"A steady run.\",\"went_well\":[\"Even pace\"],\"to_improve\":[\"Go longer\"],\"next_run\":\"Easy 3 km\"}"}]}
                    """.trimIndent(),
                ),
            )
            app.coachUrl = server.url("/").toString()
            instrumentation.runOnMainSync { app.settings.setCoachKey("test-key") }
            waitFor("Get feedback")
            compose.onNodeWithText("Get feedback").performScrollTo().performClick()
            waitFor("A steady run.")
            screenshot("3-feedback")
            assertEquals("Even pace", app.coach.review(runId)?.wentWell?.single())
            val sent = server.takeRequest().body.readUtf8()
            assertFalse("The coach was sent a position", "51.50" in sent)
        }
    }

    /** The picture is only saved once the map's own data has loaded, so this also shows that its style works. */
    private fun assertMapPictureWasMade(runId: String) {
        val file = RouteImages.file(app, runId)
        val deadline = SystemClock.elapsedRealtime() + 60_000
        while (!file.exists() && SystemClock.elapsedRealtime() < deadline) letAppRun(500)
        assertTrue("There's no map picture for the run", file.exists())
        val picture = BitmapFactory.decodeFile(file.path)
        val colours = (0 until picture.width step 5).flatMap { x -> (0 until picture.height step 5).map { y -> picture.getPixel(x, y) } }.toSet()
        assertTrue("The map picture is almost blank: ${colours.size} colours", colours.size > 20)
        assertTrue("The run isn't on the map picture", colours.any { Color.red(it) > 230 && Color.green(it) in 80..130 && Color.blue(it) < 90 })
    }
}

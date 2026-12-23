package com.jcolle.runner

import android.Manifest
import android.graphics.Bitmap
import android.graphics.RectF
import android.location.Location
import android.location.LocationManager
import android.location.provider.ProviderProperties
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import com.jcolle.runner.core.RunSource
import org.junit.After
import org.junit.Assert.assertEquals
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
        compose.onNodeWithText("Start run").performClick()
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

        compose.onNodeWithText("Runs").performClick()
        waitFor("Your runs")
        compose.onNode(hasText("Last 8 weeks")).assertIsDisplayed()
        screenshot("3-runs")

        compose.onNodeWithText("Gym").performClick()
        waitFor("Your gym workouts")
        compose.onNodeWithText("Open Settings").assertIsDisplayed()

        // Android 14 has Health Connect built in, so this reads the real thing, which is empty here.
        compose.onNodeWithText("Health").performClick()
        waitFor("Steps today")
        waitFor("Eaten today")
        compose.onNodeWithText("Allow access").assertDoesNotExist()

        compose.onNodeWithText("Routes").performClick()
        waitFor("New routes")
        compose.onNodeWithText("Open Settings").performClick()
        waitFor("Kilometres")
        screenshot("4-settings")
    }
}

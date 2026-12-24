package com.jcolle.runner

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.jcolle.runner.core.GpsFix
import com.jcolle.runner.core.LatLon
import com.jcolle.runner.core.RecorderState
import com.jcolle.runner.core.RouteTracker
import com.jcolle.runner.core.Run
import com.jcolle.runner.core.RunRecorder
import com.jcolle.runner.core.SuggestedRoute
import com.jcolle.runner.core.formatDuration
import com.jcolle.runner.core.toLatLon
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

data class LiveRun(
    val state: RecorderState = RecorderState.IDLE,
    val durationMs: Long = 0,
    val distanceM: Double = 0.0,
    val currentPaceMsPerM: Double? = null,
    val segments: List<List<LatLon>> = emptyList(),
    /** False until the phone has a position good enough to record. */
    val hasFix: Boolean = false,
    /** How far away the planned route is, once that's far enough to matter. */
    val offRouteM: Double? = null,
)

/** What happened when the last run ended. [run] is null when it was too short to save. */
data class FinishedRun(val run: Run?, val error: String? = null)

/**
 * Records a run. It is a foreground service so that Android keeps the GPS on while the screen is
 * off. All state changes happen on the main thread.
 */
class RecordingService : Service(), LocationListener {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val recorder = RunRecorder(SystemClock::elapsedRealtime)
    private val locationManager by lazy { getSystemService(LocationManager::class.java) }
    private val store by lazy { (application as RunnerApp).store }
    private var wakeLock: PowerManager.WakeLock? = null
    private var segments = listOf<List<LatLon>>()
    private var hasFix = false
    private var followed: SuggestedRoute? = null
    private var tracker: RouteTracker? = null
    private var offRouteM: Double? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> if (recorder.state == RecorderState.IDLE) begin()
            ACTION_PAUSE -> recorder.pause()
            ACTION_RESUME -> if (recorder.state == RecorderState.PAUSED) {
                recorder.resume()
                segments = segments + listOf(emptyList())
            }
            ACTION_FINISH -> end()
        }
        if (recorder.state != RecorderState.IDLE) publish()
        // If Android kills the app, it can't restart GPS from the background. The journal keeps
        // the run so far, and the app saves it the next time it opens.
        return START_NOT_STICKY
    }

    @SuppressLint("MissingPermission", "WakelockTimeout")
    private fun begin() {
        try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
            locationManager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, this)
        } catch (e: Exception) {
            // Location permission was taken away, or this device has no GPS.
            Log.e(TAG, "Could not start recording", e)
            _finished.value = FinishedRun(null, "Recording couldn't start. Check that location is allowed.")
            stopEverything()
            return
        }
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "runner:recording")
            .apply { acquire() }
        store.clearJournal()
        segments = listOf(emptyList())
        recorder.start()
        scope.launch {
            while (true) {
                publish()
                delay(1000)
            }
        }
    }

    private fun end() {
        if (recorder.state == RecorderState.IDLE) return
        val run = recorder.finish { Run.defaultTitle(it) }
        _finished.value = try {
            run?.let(store::save)
            store.clearJournal()
            FinishedRun(run)
        } catch (e: Exception) {
            // The journal is still there, so opening the app again gets the run back.
            Log.e(TAG, "Could not save the run", e)
            FinishedRun(null, "The run couldn't be saved yet. Free up some space and reopen the app to recover it.")
        }
        stopEverything()
    }

    private fun stopEverything() {
        locationManager.removeUpdates(this)
        getSystemService(NotificationManager::class.java).cancel(OFF_ROUTE_ID)
        _live.value = LiveRun()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onLocationChanged(location: Location) {
        val fix = GpsFix(
            lat = location.latitude,
            lon = location.longitude,
            timeMs = location.time,
            accuracyM = if (location.hasAccuracy()) location.accuracy else Float.MAX_VALUE,
            ele = if (location.hasAltitude()) location.altitude else null,
        )
        hasFix = fix.accuracyM <= GOOD_ACCURACY_M
        val point = recorder.onFix(fix) ?: return
        checkRoute(point.toLatLon())
        segments = segments.dropLast(1) + listOf(segments.last() + point.toLatLon())
        try {
            store.appendToJournal(point)
        } catch (e: Exception) {
            Log.w(TAG, "Could not write to the journal", e)
        }
        publish()
    }

    private fun checkRoute(position: LatLon) {
        val planned = (application as RunnerApp).plannedRoute.value
        if (planned !== followed) {
            followed = planned
            tracker = planned?.let { RouteTracker(it.points) }
        }
        val status = tracker?.onPosition(position)
        offRouteM = status?.takeIf { it.offRoute }?.awayM
        val manager = getSystemService(NotificationManager::class.java)
        if (offRouteM == null) {
            manager.cancel(OFF_ROUTE_ID)
        } else if (status?.justLeft == true) {
            // A notification of its own, so the phone buzzes in a pocket with the screen off.
            manager.createNotificationChannel(
                NotificationChannel(OFF_ROUTE_CHANNEL, "Leaving a route", NotificationManager.IMPORTANCE_HIGH)
                    .apply { enableVibration(true) },
            )
            manager.notify(
                OFF_ROUTE_ID,
                NotificationCompat.Builder(this, OFF_ROUTE_CHANNEL)
                    .setSmallIcon(R.drawable.ic_run)
                    .setContentTitle("You've left the route")
                    .setContentText("Open the map to find your way back.")
                    .setContentIntent(openApp())
                    .setAutoCancel(true)
                    .build(),
            )
        }
    }

    private fun openApp() = PendingIntent.getActivity(
        this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
    )

    override fun onProviderDisabled(provider: String) {
        hasFix = false
    }

    override fun onProviderEnabled(provider: String) = Unit

    @Deprecated("Never called on Android 10 and later, but older versions crash without it.")
    override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) = Unit

    private fun publish() {
        _live.value = LiveRun(
            state = recorder.state,
            durationMs = recorder.durationMs,
            distanceM = recorder.distanceM,
            currentPaceMsPerM = recorder.currentPaceMsPerM(System.currentTimeMillis()),
            segments = segments,
            hasFix = hasFix,
            offRouteM = offRouteM.takeIf { (application as RunnerApp).plannedRoute.value != null },
        )
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification())
    }

    private fun notification(): Notification {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Recording a run", NotificationManager.IMPORTANCE_LOW),
        )
        val unit = (application as RunnerApp).settings.unit.value
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_run)
            .setContentTitle(if (recorder.state == RecorderState.PAUSED) "Run paused" else "Recording your run")
            .setContentText("${unit.distance(recorder.distanceM)} · ${formatDuration(recorder.durationMs)}")
            .setContentIntent(openApp())
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    override fun onDestroy() {
        locationManager.removeUpdates(this)
        wakeLock?.takeIf { it.isHeld }?.release()
        scope.cancel()
        _live.value = LiveRun()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "RecordingService"
        private const val CHANNEL = "recording"
        private const val NOTIFICATION_ID = 1
        private const val OFF_ROUTE_CHANNEL = "off_route"
        private const val OFF_ROUTE_ID = 2
        private const val GOOD_ACCURACY_M = 30f
        private const val ACTION_START = "start"
        private const val ACTION_PAUSE = "pause"
        private const val ACTION_RESUME = "resume"
        private const val ACTION_FINISH = "finish"

        private val _live = MutableStateFlow(LiveRun())
        val live: StateFlow<LiveRun> = _live

        private val _finished = MutableStateFlow<FinishedRun?>(null)
        val finished: StateFlow<FinishedRun?> = _finished

        fun start(context: Context) =
            ContextCompat.startForegroundService(context, intent(context, ACTION_START))

        fun pause(context: Context) = send(context, ACTION_PAUSE)
        fun resume(context: Context) = send(context, ACTION_RESUME)
        fun finish(context: Context) = send(context, ACTION_FINISH)

        fun clearFinished() {
            _finished.value = null
        }

        private fun send(context: Context, action: String) {
            context.startService(intent(context, action))
        }

        private fun intent(context: Context, action: String) =
            Intent(context, RecordingService::class.java).setAction(action)
    }
}

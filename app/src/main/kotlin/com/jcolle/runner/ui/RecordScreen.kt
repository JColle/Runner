package com.jcolle.runner.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jcolle.runner.AppViewModel
import com.jcolle.runner.LiveRun
import com.jcolle.runner.RecordingService
import com.jcolle.runner.core.DistanceUnit
import com.jcolle.runner.core.RecorderState
import com.jcolle.runner.core.formatDuration
import com.jcolle.runner.core.paceMsPerM

fun hasPreciseLocation(context: Context) = ContextCompat.checkSelfPermission(
    context, Manifest.permission.ACCESS_FINE_LOCATION,
) == PackageManager.PERMISSION_GRANTED

@Composable
fun RecordScreen(model: AppViewModel) {
    val context = LocalContext.current
    val live by RecordingService.live.collectAsStateWithLifecycle()
    val unit by model.settings.unit.collectAsStateWithLifecycle()
    val planned by model.plannedRoute.collectAsStateWithLifecycle()
    var allowed by remember { mutableStateOf(hasPreciseLocation(context)) }
    var recentre by remember { mutableIntStateOf(0) }
    var confirmFinish by remember { mutableStateOf(false) }

    val askPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        allowed = hasPreciseLocation(context)
        if (allowed) {
            RecordingService.start(context)
        } else {
            model.show("Runner needs precise location to record a run. You can allow it in Android's settings.")
        }
    }

    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            TrackMap(
                track = live.segments,
                planned = planned?.points.orEmpty(),
                followMe = allowed,
                recentre = recentre,
                modifier = Modifier.fillMaxSize(),
            )
            if (allowed) {
                FilledTonalButton(
                    onClick = { recentre++ },
                    modifier = Modifier.align(Alignment.BottomEnd).padding(12.dp),
                ) { Text("Centre on me") }
            }
            planned?.let { route ->
                Card(Modifier.align(Alignment.TopCenter).padding(12.dp)) {
                    Row(Modifier.padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                        val away = live.offRouteM
                        if (away == null) {
                            Text("Following a ${unit.distance(route.distanceM)} route", Modifier.weight(1f, fill = false))
                        } else {
                            Text(
                                "Off the route. It's ${if (away < 1000) unit.elevation(away) else unit.distance(away)} away.",
                                Modifier.weight(1f, fill = false),
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                        TextButton(onClick = { model.plan(null) }) { Text("Clear") }
                    }
                }
            }
        }
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            if (live.state != RecorderState.IDLE) LiveStats(live, unit)
            Row(horizontalArrangement = Arrangement.spacedBy(32.dp)) {
                when (live.state) {
                    RecorderState.IDLE -> RoundButton("Start") {
                        if (hasPreciseLocation(context)) RecordingService.start(context)
                        else askPermission.launch(wantedPermissions())
                    }
                    RecorderState.RECORDING -> RoundButton("Pause") { RecordingService.pause(context) }
                    RecorderState.PAUSED -> {
                        RoundButton("Finish", main = false) { confirmFinish = true }
                        RoundButton("Resume") { RecordingService.resume(context) }
                    }
                }
            }
        }
    }

    if (confirmFinish) {
        AlertDialog(
            onDismissRequest = { confirmFinish = false },
            title = { Text("Finish this run?") },
            text = { Text("${unit.distance(live.distanceM)} in ${formatDuration(live.durationMs)}") },
            confirmButton = {
                TextButton(onClick = {
                    confirmFinish = false
                    RecordingService.finish(context)
                }) { Text("Save run") }
            },
            dismissButton = { TextButton(onClick = { confirmFinish = false }) { Text("Keep going") } },
        )
    }
}

private fun wantedPermissions() = buildList {
    add(Manifest.permission.ACCESS_FINE_LOCATION)
    add(Manifest.permission.ACCESS_COARSE_LOCATION)
    // Only for the "recording" notification. Recording works without it.
    if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
}.toTypedArray()

@Composable
private fun RoundButton(label: String, main: Boolean = true, onClick: () -> Unit) {
    val modifier = Modifier.size(96.dp)
    val text = @Composable { Text(label, style = MaterialTheme.typography.titleMedium, maxLines = 1, softWrap = false) }
    if (main) Button(onClick, modifier, shape = CircleShape, contentPadding = PaddingValues(0.dp)) { text() }
    else OutlinedButton(onClick, modifier, shape = CircleShape, contentPadding = PaddingValues(0.dp)) { text() }
}

@Composable
private fun LiveStats(live: LiveRun, unit: DistanceUnit) {
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (live.state == RecorderState.PAUSED) {
            Text("Paused", color = MaterialTheme.colorScheme.primary)
        } else if (!live.hasFix) {
            Text("Waiting for GPS. This is quicker outside.", color = MaterialTheme.colorScheme.primary)
        }
        Text(formatDuration(live.durationMs), fontSize = 64.sp, fontWeight = FontWeight.Bold)
        Row(Modifier.fillMaxWidth()) {
            val now = live.currentPaceMsPerM.takeIf { live.state == RecorderState.RECORDING }
            Stat("Distance", unit.distance(live.distanceM), Modifier.weight(1f))
            Stat("Pace now", unit.pace(now), Modifier.weight(1f))
            Stat("Average pace", unit.pace(paceMsPerM(live.distanceM, live.durationMs)), Modifier.weight(1f))
        }
    }
}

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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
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
                        Text("Following a ${unit.distance(route.distanceM)} route")
                        TextButton(onClick = { model.plan(null) }) { Text("Clear") }
                    }
                }
            }
        }
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            if (live.state != RecorderState.IDLE) LiveStats(live, unit)
            when (live.state) {
                RecorderState.IDLE -> Button(
                    onClick = {
                        if (hasPreciseLocation(context)) RecordingService.start(context)
                        else askPermission.launch(wantedPermissions())
                    },
                    modifier = Modifier.fillMaxWidth().height(56.dp),
                ) { Text("Start run") }

                RecorderState.RECORDING -> Button(
                    onClick = { RecordingService.pause(context) },
                    modifier = Modifier.fillMaxWidth().height(56.dp),
                ) { Text("Pause") }

                RecorderState.PAUSED -> Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedButton(
                        onClick = { confirmFinish = true },
                        modifier = Modifier.weight(1f).height(56.dp),
                    ) { Text("Finish") }
                    Button(
                        onClick = { RecordingService.resume(context) },
                        modifier = Modifier.weight(1f).height(56.dp),
                    ) { Text("Resume") }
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
private fun LiveStats(live: LiveRun, unit: DistanceUnit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (live.state == RecorderState.PAUSED) {
            Text("Paused", color = MaterialTheme.colorScheme.primary)
        } else if (!live.hasFix) {
            Text("Waiting for GPS. This is quicker outside.", color = MaterialTheme.colorScheme.primary)
        }
        Row(Modifier.fillMaxWidth()) {
            Stat("Distance", unit.distance(live.distanceM), Modifier.weight(1f))
            Stat("Time", formatDuration(live.durationMs), Modifier.weight(1f))
        }
        Row(Modifier.fillMaxWidth()) {
            val now = live.currentPaceMsPerM.takeIf { live.state == RecorderState.RECORDING }
            Stat("Pace now", unit.pace(now), Modifier.weight(1f))
            Stat("Average pace", unit.pace(paceMsPerM(live.distanceM, live.durationMs)), Modifier.weight(1f))
        }
    }
}

@Composable
fun Stat(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(value, style = MaterialTheme.typography.headlineSmall)
        Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

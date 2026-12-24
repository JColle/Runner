package com.jcolle.runner.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jcolle.runner.AppViewModel
import com.jcolle.runner.core.DistanceUnit
import com.jcolle.runner.core.LatLon
import com.jcolle.runner.core.RunSummary
import com.jcolle.runner.core.formatDuration
import com.jcolle.runner.core.paceMsPerM
import com.jcolle.runner.core.trainingLoad
import com.jcolle.runner.core.weeklyTotals
import java.time.LocalDate
import java.time.ZoneId

@Composable
fun HomeScreen(model: AppViewModel, onOpenSettings: () -> Unit, onRecord: () -> Unit) {
    val runs by model.runs.collectAsStateWithLifecycle()
    val unit by model.settings.unit.collectAsStateWithLifecycle()
    // Huawei and others give GPX and TCX files all sorts of types, so allow any file.
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris ->
        if (uris.isNotEmpty()) model.import(uris)
    }

    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            ScreenHeader("Your runs", onOpenSettings) {
                TextButton(onClick = { picker.launch("*/*") }) { Text("Import") }
            }
        }
        if (runs.isEmpty()) {
            item {
                Panel("Ready for your first run?") {
                    Text("Runs you record show up here with their map. You can also import GPX or TCX files, such as the ones Huawei Health exports.")
                    Button(onClick = onRecord) { Text("Record a run") }
                }
            }
        } else {
            item { ThisWeek(runs, unit) }
        }
        items(runs, key = { it.id }) { run -> RunCard(run, unit, model::track) { model.open(run.id) } }
    }
}

@Composable
private fun ThisWeek(runs: List<RunSummary>, unit: DistanceUnit) {
    val today = LocalDate.now()
    val zone = ZoneId.systemDefault()
    val weeks = weeklyTotals(runs, today, zone)
    val thisWeek = weeks.last()
    Panel("This week") {
        Row {
            Stat("Distance", unit.distance(thisWeek.distanceM), Modifier.weight(1f))
            Stat("Time", formatDuration(thisWeek.durationMs), Modifier.weight(1f))
            Stat("Runs", thisWeek.runs.toString(), Modifier.weight(0.6f))
        }
        Bars(
            weeks.map { it.distanceM },
            "Last ${weeks.size} weeks",
            "Distance in the last ${weeks.size} weeks: " + weeks.joinToString { unit.distance(it.distanceM) },
        )
        Text(trainingLoad(runs, today, zone).message)
    }
}

@Composable
private fun RunCard(run: RunSummary, unit: DistanceUnit, loadTrack: suspend (String) -> List<List<LatLon>>, onClick: () -> Unit) {
    Card(onClick = onClick, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Column {
                Text(run.title, style = MaterialTheme.typography.titleLarge)
                Text(formatDate(run.startMs), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Row {
                Stat("Distance", unit.distance(run.distanceM), Modifier.weight(1f))
                Stat("Pace", unit.pace(paceMsPerM(run.distanceM, run.durationMs)), Modifier.weight(1f))
                Stat("Time", formatDuration(run.durationMs), Modifier.weight(0.8f))
            }
        }
        RouteImage(run.id, loadTrack, Modifier.fillMaxWidth().aspectRatio(2f))
    }
}

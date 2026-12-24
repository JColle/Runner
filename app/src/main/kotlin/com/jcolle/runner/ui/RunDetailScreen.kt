package com.jcolle.runner.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jcolle.runner.AppViewModel
import com.jcolle.runner.core.Analysis
import com.jcolle.runner.core.ChartPoint
import com.jcolle.runner.core.DistanceUnit
import com.jcolle.runner.core.Run
import com.jcolle.runner.core.RunStats
import com.jcolle.runner.core.Split
import com.jcolle.runner.core.formatDuration
import com.jcolle.runner.core.paceMsPerM
import com.jcolle.runner.parts
import java.time.LocalDate

@Composable
fun RunDetailScreen(model: AppViewModel, run: Run, onOpenSettings: () -> Unit, onRunRoute: () -> Unit) {
    val unit by model.settings.unit.collectAsStateWithLifecycle()
    val profile by model.settings.profile.collectAsStateWithLifecycle()
    var confirmDelete by remember { mutableStateOf(false) }
    val summary = run.summary
    val track = remember(run) { run.parts() }
    val splits = remember(run, unit) { RunStats.splits(run.points, unit.meters) }
    val pace = remember(run) { Analysis.paceChart(run.points) }
    val elevation = remember(run) { Analysis.elevationChart(run.points) }
    val efforts = remember(run) { Analysis.bestEfforts(run.points) }
    val maxHeartRate = profile.maxHeartRate(LocalDate.now().year)
    val zones = remember(run, maxHeartRate) { maxHeartRate?.let { Analysis.zoneTimes(run.points, it) } }
    BackHandler { model.closeRun() }

    Column(Modifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = model::closeRun) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
            Column(Modifier.weight(1f)) {
                Text(summary.title, style = MaterialTheme.typography.titleLarge)
                Text(formatDate(summary.startMs), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Filled.Delete, "Delete run") }
        }
        TrackMap(track, Modifier.fillMaxWidth().weight(0.38f))
        Column(
            Modifier.weight(0.62f).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Panel {
                val stats = listOfNotNull(
                    "Distance" to unit.distance(summary.distanceM),
                    "Average pace" to unit.pace(paceMsPerM(summary.distanceM, summary.durationMs)),
                    "Time" to formatDuration(summary.durationMs),
                    "Climb" to unit.elevation(summary.ascentM),
                    summary.averageHeartRate?.let { "Average heart rate" to "$it bpm" },
                    profile.kcalFor(summary.distanceM)?.let { "Calories (estimate)" to "$it kcal" },
                )
                stats.chunked(2).forEach { pair ->
                    Row {
                        pair.forEach { (label, value) -> Stat(label, value, Modifier.weight(1f)) }
                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }
            Feedback(model, run, onOpenSettings)
            if (pace.size > 1) PaceChart(pace, summary.durationMs / summary.distanceM, unit)
            if (elevation.size > 1) LineChart("Elevation", elevation, unit, minRange = 20.0, format = unit::elevation)
            if (splits.isNotEmpty()) Splits(splits, unit)
            if (zones != null && maxHeartRate != null) Zones(zones, maxHeartRate)
            if (efforts.isNotEmpty()) {
                Panel("Fastest stretches") { efforts.forEach { (effort, ms) -> LabelledValue(effort.label, formatDuration(ms)) } }
            }
            OutlinedButton(
                onClick = {
                    model.runAgain(run)
                    model.closeRun()
                    onRunRoute()
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Run this route again") }
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete this run?") },
            text = { Text("This can't be undone.") },
            confirmButton = { TextButton(onClick = { model.delete(summary.id) }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
}

/** Waiting at a crossing would squash the rest of the chart, so everything over twice the [average] looks the same. */
@Composable
private fun PaceChart(points: List<ChartPoint>, average: Double, unit: DistanceUnit) {
    val slowest = average * 2
    LineChart(
        "Pace",
        points.map { it.copy(value = it.value.coerceAtMost(slowest)) },
        unit,
        minRange = 60.0, // A minute per kilometre.
        lowOnTop = true,
    ) { unit.pace(it) + if (it >= slowest) " or slower" else "" }
}

@Composable
private fun Feedback(model: AppViewModel, run: Run, onOpenSettings: () -> Unit) {
    val state by model.review.collectAsStateWithLifecycle()
    val key by model.settings.coachKey.collectAsStateWithLifecycle()
    Panel("Coach") {
        val review = state.review
        when {
            review != null -> {
                Text(review.headline, style = MaterialTheme.typography.bodyLarge)
                Text("What went well", style = MaterialTheme.typography.titleSmall)
                Bullets(review.wentWell)
                Text("What to work on", style = MaterialTheme.typography.titleSmall)
                Bullets(review.toImprove)
                Text("Next run", style = MaterialTheme.typography.titleSmall)
                Text(review.nextRun)
            }
            state.loading -> Loading("Looking at your run…")
            key.isBlank() -> {
                Text("Get feedback on this run that takes your age, build and experience into account. Add an Anthropic key in Settings to start.")
                OutlinedButton(onClick = onOpenSettings) { Text("Open Settings") }
            }
            else -> {
                state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                Button(onClick = { model.askForReview(run) }) { Text("Get feedback") }
            }
        }
    }
}

@Composable
internal fun Loading(text: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        CircularProgressIndicator(Modifier.width(24.dp).height(24.dp), strokeWidth = 3.dp)
        Text(text)
    }
}

@Composable
internal fun LabelledValue(label: String, value: String) {
    Row(Modifier.fillMaxWidth()) {
        Text(label, Modifier.weight(1f))
        Text(value)
    }
}

@Composable
private fun Splits(splits: List<Split>, unit: DistanceUnit) {
    val fastest = splits.minOf { it.paceMsPerM }
    Panel("Splits") {
        splits.forEach { split ->
            val partial = split.distanceM < unit.meters - 1
            // Longer bar means faster.
            BarRow(
                label = if (partial) unit.distance(split.distanceM) else "${split.index} ${unit.label}",
                share = (fastest / split.paceMsPerM).toFloat(),
                value = unit.pace(split.paceMsPerM),
            )
        }
    }
}

@Composable
private fun Zones(times: List<Long>, maxHeartRate: Int) {
    val names = listOf("1 Very easy", "2 Easy", "3 Steady", "4 Hard", "5 All out")
    val longest = times.max().coerceAtLeast(1)
    Panel("Heart rate zones") {
        times.forEachIndexed { i, ms -> BarRow(names[i], ms.toFloat() / longest, formatDuration(ms)) }
        Text(
            "Based on a maximum of $maxHeartRate bpm, estimated from your age.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun BarRow(label: String, share: Float, value: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, Modifier.width(88.dp), maxLines = 1)
        Box(Modifier.weight(1f)) {
            Spacer(
                Modifier.fillMaxWidth(share.coerceIn(0f, 1f)).height(12.dp)
                    .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(topEnd = 4.dp, bottomEnd = 4.dp)),
            )
        }
        // The same width in every row, or the bars couldn't be compared.
        Text(value, Modifier.width(88.dp), textAlign = TextAlign.End, maxLines = 1)
    }
}

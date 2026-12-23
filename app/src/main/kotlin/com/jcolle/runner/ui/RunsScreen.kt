package com.jcolle.runner.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jcolle.runner.AppViewModel
import com.jcolle.runner.core.DistanceUnit
import com.jcolle.runner.core.Run
import com.jcolle.runner.core.RunStats
import com.jcolle.runner.core.RunSummary
import com.jcolle.runner.core.WeekTotal
import com.jcolle.runner.core.formatDuration
import com.jcolle.runner.core.paceMsPerM
import com.jcolle.runner.core.toLatLon
import com.jcolle.runner.core.weeklyTotals
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

internal fun formatDate(ms: Long): String =
    DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
        .format(Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()))

@Composable
fun RunsScreen(model: AppViewModel) {
    val runs by model.runs.collectAsStateWithLifecycle()
    val unit by model.settings.unit.collectAsStateWithLifecycle()
    // Huawei and others give GPX and TCX files all sorts of types, so allow any file.
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris ->
        if (uris.isNotEmpty()) model.import(uris)
    }

    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Your runs", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.weight(1f))
                OutlinedButton(onClick = { picker.launch("*/*") }) { Text("Import") }
            }
        }
        if (runs.isEmpty()) {
            item { Text("Runs you record show up here. You can also import GPX or TCX files, such as the ones Huawei Health exports.") }
        } else {
            item { Weeks(weeklyTotals(runs, LocalDate.now(), ZoneId.systemDefault()), unit) }
        }
        items(runs, key = { it.id }) { run -> RunRow(run, unit) { model.open(run.id) } }
    }
}

@Composable
private fun Weeks(weeks: List<WeekTotal>, unit: DistanceUnit) {
    val thisWeek = weeks.last()
    Card {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row {
                Stat("This week", unit.distance(thisWeek.distanceM), Modifier.weight(1f))
                Stat("Time", formatDuration(thisWeek.durationMs), Modifier.weight(1f))
                Stat("Runs", thisWeek.runs.toString(), Modifier.weight(0.6f))
            }
            WeekBars(
                weeks.map { it.distanceM },
                "Distance in the last ${weeks.size} weeks: " + weeks.joinToString { unit.distance(it.distanceM) },
            )
        }
    }
}

/** One bar for each week, with this week last and highlighted. */
@Composable
internal fun WeekBars(values: List<Double>, description: String) {
    val longest = values.max().coerceAtLeast(1.0)
    Row(
        Modifier.fillMaxWidth().height(64.dp).clearAndSetSemantics { contentDescription = description },
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        values.forEachIndexed { i, value ->
            Box(
                Modifier.weight(1f)
                    .fillMaxHeight((value / longest).toFloat().coerceAtLeast(0.03f))
                    .background(
                        if (i == values.lastIndex) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.outlineVariant,
                        RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp),
                    ),
            )
        }
    }
    Text("Last ${values.size} weeks", style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun RunRow(run: RunSummary, unit: DistanceUnit, onClick: () -> Unit) {
    Card(Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(run.title, style = MaterialTheme.typography.titleMedium)
            Text(formatDate(run.startMs), style = MaterialTheme.typography.bodySmall)
            Text(
                listOf(
                    unit.distance(run.distanceM),
                    formatDuration(run.durationMs),
                    unit.pace(paceMsPerM(run.distanceM, run.durationMs)),
                ).joinToString(" · "),
            )
        }
    }
}

@Composable
fun RunDetailScreen(model: AppViewModel, run: Run) {
    val unit by model.settings.unit.collectAsStateWithLifecycle()
    var confirmDelete by remember { mutableStateOf(false) }
    val summary = run.summary
    val track = remember(run) { run.points.groupBy { it.segment }.values.map { part -> part.map { it.toLatLon() } } }
    val splits = remember(run, unit) { RunStats.splits(run.points, unit.meters) }
    BackHandler { model.closeRun() }

    Column(Modifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = model::closeRun) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
            Text(summary.title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Filled.Delete, "Delete run") }
        }
        TrackMap(track, Modifier.fillMaxWidth().weight(1f))
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(formatDate(summary.startMs))
            Row {
                Stat("Distance", unit.distance(summary.distanceM), Modifier.weight(1f))
                Stat("Time", formatDuration(summary.durationMs), Modifier.weight(1f))
            }
            Row {
                Stat("Average pace", unit.pace(paceMsPerM(summary.distanceM, summary.durationMs)), Modifier.weight(1f))
                Stat("Climb", unit.elevation(summary.ascentM), Modifier.weight(1f))
            }
            summary.averageHeartRate?.let { Stat("Average heart rate", "$it bpm") }
            if (splits.isNotEmpty()) {
                HorizontalDivider()
                Text("Splits", style = MaterialTheme.typography.titleMedium)
                val slowest = splits.maxOf { it.paceMsPerM }
                splits.forEach { split ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val partial = split.distanceM < unit.meters - 1
                        Text(
                            if (partial) unit.distance(split.distanceM) else "${split.index} ${unit.label}",
                            Modifier.width(84.dp),
                        )
                        Box(Modifier.weight(1f)) {
                            // Longer bar means faster.
                            Spacer(
                                Modifier.fillMaxWidth((slowest / split.paceMsPerM).toFloat().coerceIn(0.05f, 2f) / 2f)
                                    .height(12.dp)
                                    .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(4.dp)),
                            )
                        }
                        Text(unit.pace(split.paceMsPerM))
                    }
                }
            }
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

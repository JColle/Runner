package com.jcolle.runner.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jcolle.runner.AppViewModel
import com.jcolle.runner.core.DistanceUnit
import com.jcolle.runner.core.GymSet
import com.jcolle.runner.core.GymWorkout
import com.jcolle.runner.core.WeightUnit
import com.jcolle.runner.core.formatDuration
import com.jcolle.runner.core.gymWeeks
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.roundToInt

@Composable
fun GymScreen(model: AppViewModel, onOpenSettings: () -> Unit, header: @Composable () -> Unit) {
    val gym by model.gym.collectAsStateWithLifecycle()
    val key by model.settings.hevyKey.collectAsStateWithLifecycle()
    val weightUnit by model.settings.weightUnit.collectAsStateWithLifecycle()
    val distanceUnit by model.settings.unit.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { model.syncGym() }

    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item(key = "header") { header() }
        if (key.isBlank()) {
            item {
                Panel("Your gym workouts") {
                    Text("Add your Hevy key in Settings to bring in your workouts.")
                    Button(onClick = onOpenSettings) { Text("Open Settings") }
                }
            }
        }
        gym.error?.let { item { Text(it, color = MaterialTheme.colorScheme.error) } }
        if (gym.workouts.isNotEmpty()) {
            item {
                val weeks = gymWeeks(gym.workouts, LocalDate.now(), ZoneId.systemDefault())
                Panel {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("This week", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                        TextButton(onClick = model::syncGym, enabled = !gym.syncing) {
                            Text(if (gym.syncing) "Syncing…" else "Sync")
                        }
                    }
                    Row {
                        Stat("Lifted", weightUnit.total(weeks.last().volumeKg), Modifier.weight(1f))
                        Stat("Workouts", weeks.last().workouts.toString(), Modifier.weight(1f))
                    }
                    Bars(
                        weeks.map { it.volumeKg },
                        "Last ${weeks.size} weeks",
                        "Weight lifted in the last ${weeks.size} weeks: " + weeks.joinToString { weightUnit.total(it.volumeKg) },
                    )
                }
            }
        } else if (key.isNotBlank()) {
            item {
                Column {
                    if (gym.syncing) Text("Syncing with Hevy…")
                    else {
                        if (gym.error == null) Text("No workouts in Hevy yet.")
                        TextButton(onClick = model::syncGym) { Text("Sync again") }
                    }
                }
            }
        }
        items(gym.workouts, key = { it.id }) { WorkoutCard(it, weightUnit, distanceUnit) }
    }
}

@Composable
private fun WorkoutCard(workout: GymWorkout, weightUnit: WeightUnit, distanceUnit: DistanceUnit) {
    var open by rememberSaveable(workout.id) { mutableStateOf(false) }
    Card(onClick = { open = !open }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(workout.title, style = MaterialTheme.typography.titleMedium)
            Text(formatDate(workout.startMs), style = MaterialTheme.typography.bodySmall)
            Text("${formatDuration(workout.durationMs)} · ${workout.workingSets} sets · ${weightUnit.total(workout.volumeKg)}")
            if (open) {
                workout.exercises.forEach { exercise ->
                    Text(exercise.title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp))
                    Text(exercise.sets.joinToString("\n") { describe(it, weightUnit, distanceUnit) })
                }
            }
        }
    }
}

private fun describe(set: GymSet, weightUnit: WeightUnit, distanceUnit: DistanceUnit): String {
    val parts = listOfNotNull(
        set.weightKg?.let(weightUnit::weight),
        set.reps?.let { "${it.roundToInt()} reps" },
        set.distanceM?.let(distanceUnit::distance),
        set.durationS?.let { formatDuration((it * 1000).toLong()) },
    )
    val kind = when (set.type) {
        "warmup" -> " (warm-up)"
        "dropset" -> " (drop set)"
        "failure" -> " (to failure)"
        else -> ""
    }
    return parts.joinToString(" × ").ifEmpty { "Done" } + kind
}

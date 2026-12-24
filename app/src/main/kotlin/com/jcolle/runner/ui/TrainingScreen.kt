package com.jcolle.runner.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.jcolle.runner.AppViewModel

/** Everything besides running: gym workouts from Hevy, and steps and meals from Health Connect. */
@Composable
fun TrainingScreen(model: AppViewModel, onOpenSettings: () -> Unit) {
    var half by rememberSaveable { mutableIntStateOf(0) }
    val header = @Composable {
        Column(Modifier.padding(bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            ScreenHeader("Training", onOpenSettings)
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                listOf("Gym", "Health").forEachIndexed { i, label ->
                    SegmentedButton(half == i, { half = i }, SegmentedButtonDefaults.itemShape(i, 2)) { Text(label) }
                }
            }
        }
    }
    if (half == 0) GymScreen(model, onOpenSettings, header) else HealthScreen(model, header)
}

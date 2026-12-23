package com.jcolle.runner.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.health.connect.client.PermissionController
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jcolle.runner.AppViewModel
import com.jcolle.runner.HealthData
import com.jcolle.runner.HealthState
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun HealthScreen(model: AppViewModel, onOpenSettings: () -> Unit) {
    val health by model.health.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val askPermission = rememberLauncherForActivityResult(PermissionController.createRequestPermissionResultContract()) {
        model.loadHealth()
    }
    // Also after coming back from Health Connect's own settings.
    LifecycleResumeEffect(Unit) {
        model.loadHealth()
        onPauseOrDispose { }
    }

    fun openIntent(intent: Intent) {
        runCatching { context.startActivity(intent) }.onFailure { model.show("That couldn't be opened on this phone.") }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ScreenHeader("Your health", onOpenSettings)
        when (health.availability) {
            null -> Unit
            HealthData.Availability.MISSING -> Text("This phone doesn't support Health Connect, which is where steps and meals come from.")
            HealthData.Availability.NEEDS_UPDATE -> {
                Text("Steps and meals come from Health Connect. Install or update it first.")
                Button(onClick = {
                    openIntent(Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=com.google.android.apps.healthdata")))
                }) { Text("Get Health Connect") }
            }
            HealthData.Availability.READY -> {
                if (!health.canReadSteps || !health.canReadMeals) {
                    Text("Allow Runner to read your steps and meals from Health Connect. It only reads them, and they stay on this phone.")
                    Button(onClick = { askPermission.launch(HealthData.PERMISSIONS) }) { Text("Allow access") }
                }
                health.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (health.canReadSteps) Steps(health)
                if (health.canReadMeals) Food(health)
                TextButton(onClick = { openIntent(model.healthData.manageIntent()) }) { Text("Open Health Connect") }
            }
        }
    }
}

@Composable
private fun Steps(health: HealthState) {
    val today = health.days.lastOrNull() ?: return
    fun count(steps: Long?) = String.format(Locale.US, "%,d", steps ?: 0)
    Card {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Stat("Steps today", count(today.steps))
            Bars(
                health.days.map { (it.steps ?: 0).toDouble() },
                "Last ${health.days.size} days",
                "Steps in the last ${health.days.size} days: " + health.days.joinToString { count(it.steps) },
            )
            if (health.days.all { it.steps == null }) {
                Text("No steps in Health Connect yet. Turn on step sharing in the app that counts them. For a Huawei watch, the Health Sync app can copy them over.")
            }
        }
    }
}

@Composable
private fun Food(health: HealthState) {
    val today = health.days.lastOrNull() ?: return
    fun grams(value: Double?) = value?.let { "${it.roundToInt()} g" } ?: "–"
    fun kcal(value: Double?) = value?.let { "${it.roundToInt()} kcal" } ?: "–"
    Card {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Stat("Eaten today", kcal(today.kcal))
            Row {
                Stat("Protein", grams(today.proteinG), Modifier.weight(1f))
                Stat("Carbs", grams(today.carbsG), Modifier.weight(1f))
                Stat("Fat", grams(today.fatG), Modifier.weight(1f))
            }
            health.meals.forEach { meal ->
                Row {
                    Text(meal.label, Modifier.weight(1f))
                    Text(kcal(meal.kcal))
                }
            }
            Bars(
                health.days.map { it.kcal ?: 0.0 },
                "Last ${health.days.size} days",
                "Calories in the last ${health.days.size} days: " + health.days.joinToString { kcal(it.kcal) },
            )
            if (health.days.all { it.kcal == null }) {
                Text("No meals in Health Connect yet. In MyFitnessPal, connect Health Connect under its apps and devices. Meals show up from the day you connect it.")
            }
        }
    }
}

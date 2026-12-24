package com.jcolle.runner.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jcolle.runner.AppViewModel
import com.jcolle.runner.Look
import com.jcolle.runner.core.DistanceUnit
import com.jcolle.runner.core.WeightUnit

@Composable
fun SettingsScreen(model: AppViewModel, onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    val unit by model.settings.unit.collectAsStateWithLifecycle()
    val key by model.settings.routeKey.collectAsStateWithLifecycle()
    val weightUnit by model.settings.weightUnit.collectAsStateWithLifecycle()
    val hevyKey by model.settings.hevyKey.collectAsStateWithLifecycle()
    val coachKey by model.settings.coachKey.collectAsStateWithLifecycle()
    val look by model.settings.look.collectAsStateWithLifecycle()
    val links = LocalUriHandler.current

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
            Text("Settings", style = MaterialTheme.typography.headlineSmall)
        }
        Text("Look", style = MaterialTheme.typography.titleMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Look.entries.forEach { option -> FilterChip(look == option, { model.settings.setLook(option) }, { Text(option.label) }) }
        }
        Text("Distance", style = MaterialTheme.typography.titleMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(unit == DistanceUnit.KM, { model.settings.setUnit(DistanceUnit.KM) }, { Text("Kilometres") })
            FilterChip(unit == DistanceUnit.MILE, { model.settings.setUnit(DistanceUnit.MILE) }, { Text("Miles") })
        }
        Text("Weight", style = MaterialTheme.typography.titleMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(weightUnit == WeightUnit.KG, { model.settings.setWeightUnit(WeightUnit.KG) }, { Text("Kilograms") })
            FilterChip(weightUnit == WeightUnit.LB, { model.settings.setWeightUnit(WeightUnit.LB) }, { Text("Pounds") })
        }
        Text("Coach", style = MaterialTheme.typography.titleMedium)
        Text("The coach is Claude. It needs an API key from Anthropic's Console, which is billed by use and is separate from a Claude subscription. When you ask for feedback or a plan, the app sends your profile, your run times, distances and heart rate, and your recent gym workouts. It never sends where you ran.")
        TextButton(onClick = { links.openUri("https://platform.claude.com/settings/keys") }) { Text("Get an Anthropic key") }
        OutlinedTextField(
            value = coachKey,
            onValueChange = model.settings::setCoachKey,
            label = { Text("Anthropic API key") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth(),
        )
        Text("Hevy", style = MaterialTheme.typography.titleMedium)
        Text("With Hevy Pro you can create an API key on Hevy's website. Paste it here, then open the Training tab to sync.")
        TextButton(onClick = { links.openUri("https://hevy.com/settings?developer") }) { Text("Get your Hevy key") }
        OutlinedTextField(
            value = hevyKey,
            onValueChange = model.settings::setHevyKey,
            label = { Text("Hevy API key") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth(),
        )
        Text("Routes", style = MaterialTheme.typography.titleMedium)
        Text("Create a free HeiGIT account, copy the key from its dashboard, and paste it here. When you ask for routes, your current position is sent to openrouteservice, and so are the points you tap when you draw one along paths. Your runs and saved routes are kept on this phone, and in its Android backup if you have that on.")
        TextButton(onClick = { links.openUri("https://account.heigit.org/signup") }) { Text("Get a free key") }
        OutlinedTextField(
            value = key,
            onValueChange = model.settings::setRouteKey,
            label = { Text("openrouteservice key") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth(),
        )
        Text("Maps: OpenFreeMap © OpenMapTiles, data from OpenStreetMap", style = MaterialTheme.typography.bodySmall)
    }
}

package com.jcolle.runner.ui

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jcolle.runner.AppViewModel
import kotlin.math.roundToInt

@Composable
fun RoutesScreen(model: AppViewModel, onOpenSettings: () -> Unit, onRunRoute: () -> Unit) {
    val context = LocalContext.current
    val key by model.settings.routeKey.collectAsStateWithLifecycle()
    val unit by model.settings.unit.collectAsStateWithLifecycle()
    val search by model.search.collectAsStateWithLifecycle()
    var length by rememberSaveable { mutableFloatStateOf(5f) }
    var selected by remember(search.routes) { mutableIntStateOf(0) }

    fun suggest() = model.suggestRoutes(length.roundToInt() * unit.meters)
    val askPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (hasPreciseLocation(context)) suggest() else model.show("Runner needs your location to find routes near you.")
    }

    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ScreenHeader("Routes", onOpenSettings)
        if (key.isBlank()) {
            Panel("Find new routes") {
                Text("Suggestions come from openrouteservice, which is free but needs its own key. Add yours in Settings to start.")
                Button(onClick = onOpenSettings) { Text("Open Settings") }
            }
            Text("You can also open any run on Home and tap \"Run this route again\".", color = MaterialTheme.colorScheme.onSurfaceVariant)
            return@Column
        }
        Text("${length.roundToInt()} ${unit.label} loop", style = MaterialTheme.typography.titleLarge)
        Text("Starts from where you are now. Ground you haven't run before comes first.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        Slider(value = length, onValueChange = { length = it }, valueRange = 1f..30f, steps = 28)
        Button(
            onClick = {
                if (hasPreciseLocation(context)) suggest()
                else askPermission.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
            },
            enabled = !search.loading,
            modifier = Modifier.fillMaxWidth(),
        ) { Text(if (search.routes.isEmpty()) "Suggest routes" else "Suggest different routes") }

        if (search.loading) CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally))
        search.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }

        search.routes.getOrNull(selected)?.let { route ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                search.routes.forEachIndexed { i, option ->
                    FilterChip(selected = i == selected, onClick = { selected = i }, label = { Text(unit.distance(option.distanceM)) })
                }
            }
            val climb = route.ascentM?.let { " · ${unit.elevation(it)} climb" }.orEmpty()
            Text("${(route.newShare * 100).roundToInt()}% new to you$climb")
            TrackMap(track = emptyList(), planned = route.points, modifier = Modifier.fillMaxWidth().weight(1f).clip(RoundedCornerShape(16.dp)))
            Button(
                onClick = {
                    model.plan(route)
                    onRunRoute()
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Run this route") }
        }
    }
}

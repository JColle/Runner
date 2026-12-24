package com.jcolle.runner.ui

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jcolle.runner.AppViewModel
import com.jcolle.runner.core.DistanceUnit
import com.jcolle.runner.core.SavedRoute
import com.jcolle.runner.core.SuggestedRoute
import kotlin.math.roundToInt

@Composable
fun RoutesScreen(model: AppViewModel, onOpenSettings: () -> Unit, onRunRoute: () -> Unit) {
    var part by rememberSaveable { mutableIntStateOf(0) }
    val unit by model.settings.unit.collectAsStateWithLifecycle()
    val saved by model.savedRoutes.collectAsStateWithLifecycle()

    Column(Modifier.fillMaxSize().padding(start = 16.dp, top = 16.dp, end = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        ScreenHeader("Routes", onOpenSettings)
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            listOf("Find", "Draw", "Saved").forEachIndexed { i, label ->
                SegmentedButton(part == i, { part = i }, SegmentedButtonDefaults.itemShape(i, 3)) { Text(label) }
            }
        }
        when (part) {
            0 -> FindRoute(model, onOpenSettings, onRunRoute)
            1 -> DrawRoute(model, onRunRoute)
            else -> SavedRoutes(saved, unit, onDelete = { model.deleteRoute(it) }) {
                model.planSaved(it)
                onRunRoute()
            }
        }
    }
}

@Composable
private fun ColumnScope.FindRoute(model: AppViewModel, onOpenSettings: () -> Unit, onRunRoute: () -> Unit) {
    val context = LocalContext.current
    val key by model.settings.routeKey.collectAsStateWithLifecycle()
    val unit by model.settings.unit.collectAsStateWithLifecycle()
    val search by model.search.collectAsStateWithLifecycle()
    var naming by rememberSaveable { mutableStateOf(false) }
    var length by rememberSaveable { mutableFloatStateOf(5f) }
    var selected by remember(search.routes) { mutableIntStateOf(0) }

    fun suggest() = model.suggestRoutes(length.roundToInt() * unit.meters)
    val askPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (hasPreciseLocation(context)) suggest() else model.show("Runner needs your location to find routes near you.")
    }

    if (key.isBlank()) {
        Panel("Find new routes") {
            Text("Suggestions come from openrouteservice, which is free but needs its own key. Add yours in Settings to start.")
            Button(onClick = onOpenSettings) { Text("Open Settings") }
        }
        Text("You can also draw your own, or open any run on Home and tap \"Run this route again\".", color = MaterialTheme.colorScheme.onSurfaceVariant)
        return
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
        Row(Modifier.padding(bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton(onClick = { naming = true }, modifier = Modifier.weight(1f)) { Text("Save") }
            Button(
                onClick = {
                    model.plan(route)
                    onRunRoute()
                },
                modifier = Modifier.weight(1f),
            ) { Text("Run this route") }
        }
        if (naming) {
            NameDialog(onDismiss = { naming = false }) {
                naming = false
                model.saveRoute(it, route.points, route.distanceM, route.ascentM)
            }
        }
    }
}

@Composable
private fun ColumnScope.DrawRoute(model: AppViewModel, onRunRoute: () -> Unit) {
    val context = LocalContext.current
    val state by model.draw.collectAsStateWithLifecycle()
    val unit by model.settings.unit.collectAsStateWithLifecycle()
    val key by model.settings.routeKey.collectAsStateWithLifecycle()
    var allowed by remember { mutableStateOf(hasPreciseLocation(context)) }
    var recentre by remember { mutableIntStateOf(0) }
    var wantsPaths by rememberSaveable { mutableStateOf(true) }
    var naming by rememberSaveable { mutableStateOf(false) }
    val askPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        allowed = hasPreciseLocation(context)
    }
    val draft = state.draft
    val followPaths = wantsPaths && key.isNotBlank()

    Row(verticalAlignment = Alignment.CenterVertically) {
        Stat("Distance", unit.distance(draft.distanceM), Modifier.weight(1f))
        Stat("Climb", draft.ascentM?.let(unit::elevation) ?: "–", Modifier.weight(1f))
        if (state.loading) CircularProgressIndicator(Modifier.padding(end = 8.dp).size(24.dp), strokeWidth = 3.dp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DistanceUnit.entries.forEach { FilterChip(unit == it, { model.settings.setUnit(it) }, { Text(it.label) }) }
        }
    }
    Box(Modifier.fillMaxWidth().weight(1f).clip(RoundedCornerShape(16.dp))) {
        TrackMap(
            track = emptyList(),
            planned = draft.points,
            stops = draft.stops,
            followMe = allowed,
            recentre = recentre,
            onTap = { model.drawTo(it, followPaths) },
            modifier = Modifier.fillMaxSize().testTag("draw-map"),
        )
        FilledTonalButton(
            onClick = {
                if (allowed) recentre++
                else askPermission.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
            },
            modifier = Modifier.align(Alignment.BottomEnd).padding(12.dp),
        ) { Text("Centre on me") }
    }
    Text(
        when {
            draft.stops.isEmpty() -> "Tap the map where your route starts, then keep tapping to draw it."
            key.isBlank() -> "Lines are straight. Add the free route key in Settings to follow streets and paths."
            else -> "Tap to add the next point."
        },
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (key.isNotBlank()) FilterChip(wantsPaths, { wantsPaths = !wantsPaths }, { Text("Follow paths") })
        AssistChip({ model.undoDrawing() }, { Text("Undo") }, enabled = draft.stops.isNotEmpty())
        AssistChip(
            onClick = { model.drawTo(draft.stops.first(), followPaths) },
            label = { Text("Back to start") },
            enabled = draft.stops.size > 1 && draft.stops.first() != draft.stops.last(),
        )
    }
    Row(Modifier.padding(bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        val ready = draft.legs.isNotEmpty() && !state.loading
        OutlinedButton(onClick = { naming = true }, enabled = ready, modifier = Modifier.weight(1f)) { Text("Save") }
        Button(
            onClick = {
                model.plan(SuggestedRoute(draft.points, draft.distanceM, draft.ascentM, newShare = 0.0))
                onRunRoute()
            },
            enabled = ready,
            modifier = Modifier.weight(1f),
        ) { Text("Run this route") }
    }
    if (naming) {
        NameDialog(onDismiss = { naming = false }) {
            naming = false
            model.saveRoute(it, draft.points, draft.distanceM, draft.ascentM)
            model.clearDrawing()
        }
    }
}

@Composable
private fun NameDialog(onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var name by rememberSaveable { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Name this route") },
        text = { OutlinedTextField(name, { name = it.take(60) }, label = { Text("Route name") }, singleLine = true) },
        confirmButton = { TextButton(onClick = { onSave(name) }) { Text("Save route") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun SavedRoutes(routes: List<SavedRoute>, unit: DistanceUnit, onDelete: (String) -> Unit, onRun: (SavedRoute) -> Unit) {
    var deleting by remember { mutableStateOf<SavedRoute?>(null) }
    LazyColumn(contentPadding = PaddingValues(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (routes.isEmpty()) {
            item { Panel("No saved routes yet") { Text("Routes you find or draw show up here once you save them.") } }
        }
        items(routes, key = { it.id }) { route ->
            Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
                Row(Modifier.padding(start = 16.dp, top = 8.dp, end = 4.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(route.name, style = MaterialTheme.typography.titleMedium)
                        Text(
                            listOfNotNull(unit.distance(route.distanceM), route.ascentM?.let { "${unit.elevation(it)} climb" }).joinToString(" · "),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(onClick = { deleting = route }) { Icon(Icons.Filled.Delete, "Delete ${route.name}") }
                    Button(onClick = { onRun(route) }, Modifier.padding(end = 12.dp)) { Text("Run") }
                }
                RouteImage(route.id, { listOf(route.points) }, Modifier.fillMaxWidth().aspectRatio(2f))
            }
        }
    }
    deleting?.let { route ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Delete ${route.name}?") },
            text = { Text("This can't be undone.") },
            confirmButton = {
                TextButton(onClick = {
                    deleting = null
                    onDelete(route.id)
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } },
        )
    }
}

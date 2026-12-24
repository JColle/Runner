package com.jcolle.runner.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jcolle.runner.AppViewModel
import com.jcolle.runner.Best
import com.jcolle.runner.PlanState
import com.jcolle.runner.core.DistanceUnit
import com.jcolle.runner.core.Experience
import com.jcolle.runner.core.Profile
import com.jcolle.runner.core.WeightUnit
import com.jcolle.runner.core.formatDuration
import com.jcolle.runner.core.trainingLoad
import java.time.LocalDate
import java.time.ZoneId

@Composable
fun CoachScreen(model: AppViewModel, onOpenSettings: () -> Unit) {
    val runs by model.runs.collectAsStateWithLifecycle()
    val profile by model.settings.profile.collectAsStateWithLifecycle()
    val unit by model.settings.unit.collectAsStateWithLifecycle()
    val weightUnit by model.settings.weightUnit.collectAsStateWithLifecycle()
    val key by model.settings.coachKey.collectAsStateWithLifecycle()
    val plan by model.plan.collectAsStateWithLifecycle()
    val bests by model.bests.collectAsStateWithLifecycle()
    var editing by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(runs) { model.loadCoach() }

    if (editing) {
        ProfileEditor(profile, weightUnit, onClose = { editing = false }) {
            model.settings.setProfile(it)
            editing = false
        }
        return
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ScreenHeader("Coach", onOpenSettings)
        AboutYou(profile, weightUnit) { editing = true }
        Plan(plan, key.isBlank(), onOpenSettings, model::askForPlan)
        if (runs.isNotEmpty()) {
            val load = trainingLoad(runs, LocalDate.now(), ZoneId.systemDefault())
            Panel("Training load") {
                Row {
                    Stat("Last 7 days", unit.distance(load.last7DaysM), Modifier.weight(1f))
                    Stat("Usual week", unit.distance(load.usualWeekM), Modifier.weight(1f))
                }
                Text(load.message)
            }
        }
        if (bests.isNotEmpty()) BestTimes(bests, model::open)
    }
}

@Composable
private fun AboutYou(profile: Profile, weightUnit: WeightUnit, onEdit: () -> Unit) {
    Panel {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("About you", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            if (!profile.isEmpty) TextButton(onClick = onEdit) { Text("Edit") }
        }
        if (profile.isEmpty) {
            Text("Tell the coach your age, height, weight and how long you've been running, so its advice fits you. This stays on your phone until you ask the coach something.")
            Button(onClick = onEdit) { Text("Add your details") }
        } else {
            val facts = listOfNotNull(
                profile.age(LocalDate.now().year)?.let { "Age" to "$it" },
                profile.heightCm?.let { "Height" to "${plain(it)} cm" },
                profile.weightKg?.let { "Weight" to weightUnit.weight(it) },
            )
            if (facts.isNotEmpty()) Row { facts.forEach { (label, value) -> Stat(label, value, Modifier.weight(1f)) } }
            profile.experience?.let { LabelledValue("Running for", it.label) }
            if (profile.goal.isNotBlank()) Text("Goal: ${profile.goal}")
        }
    }
}

@Composable
private fun Plan(state: PlanState, needsKey: Boolean, onOpenSettings: () -> Unit, onAsk: () -> Unit) {
    Panel("Your next 7 days") {
        state.saved?.let { saved ->
            Text("Made ${formatDate(saved.createdMs)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(saved.plan.summary)
            Bullets(saved.plan.recommendations)
            saved.plan.sessions.forEach { session ->
                HorizontalDivider()
                Column {
                    Text(session.day, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(session.title, style = MaterialTheme.typography.titleMedium)
                    Text(session.details)
                }
            }
        }
        state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        when {
            state.loading -> Loading("Planning your week…")
            needsKey -> {
                Text("Get recommendations and a plan built from your runs, gym work and details. Add an Anthropic key in Settings to start.")
                OutlinedButton(onClick = onOpenSettings) { Text("Open Settings") }
            }
            state.saved == null -> {
                Text("Get recommendations and a plan built from your runs, gym work and details.")
                Button(onClick = onAsk) { Text("Plan my week") }
            }
            else -> OutlinedButton(onClick = onAsk) { Text("Make a new plan") }
        }
    }
}

@Composable
private fun BestTimes(bests: List<Best>, onOpen: (String) -> Unit) {
    Panel("Best times") {
        bests.forEach { best ->
            Column(Modifier.fillMaxWidth().clickable { onOpen(best.run.id) }) {
                LabelledValue(best.effort.label, formatDuration(best.timeMs))
                Text(formatDate(best.run.startMs), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** Without the ".0" that whole numbers would otherwise get. */
private fun plain(value: Double): String = "%.1f".format(java.util.Locale.US, value).removeSuffix(".0")

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ProfileEditor(profile: Profile, weightUnit: WeightUnit, onClose: () -> Unit, onSave: (Profile) -> Unit) {
    BackHandler(onBack = onClose)
    var birthYear by rememberSaveable { mutableStateOf(profile.birthYear?.toString().orEmpty()) }
    var height by rememberSaveable { mutableStateOf(profile.heightCm?.let(::plain).orEmpty()) }
    var weight by rememberSaveable { mutableStateOf(profile.weightKg?.let { plain(it / weightUnit.kg) }.orEmpty()) }
    var experience by rememberSaveable { mutableStateOf(profile.experience) }
    var goal by rememberSaveable { mutableStateOf(profile.goal) }

    fun number(text: String) = text.trim().replace(',', '.').toDoubleOrNull()
    val thisYear = LocalDate.now().year
    val birthYearOk = birthYear.isBlank() || birthYear.trim().toIntOrNull()?.let { it in thisYear - 110..thisYear - 5 } == true
    val heightOk = height.isBlank() || number(height)?.let { it in 100.0..250.0 } == true
    val weightOk = weight.isBlank() || number(weight)?.let { it * weightUnit.kg in 25.0..350.0 } == true

    Column(
        Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
            Text("About you", style = MaterialTheme.typography.headlineSmall)
        }
        Text("Fill in what you like. The more the coach knows, the better its advice fits.")
        NumberField("Year you were born", birthYear, birthYearOk, "Enter a year such as 1990") { birthYear = it }
        NumberField("Height (cm)", height, heightOk, "Enter your height in centimetres") { height = it }
        NumberField("Weight (${weightUnit.label})", weight, weightOk, "Check this number") { weight = it }
        Text("How long have you been running?", style = MaterialTheme.typography.titleMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Experience.entries.forEach { option ->
                FilterChip(experience == option, { experience = option }, { Text(option.label) })
            }
        }
        OutlinedTextField(
            value = goal,
            onValueChange = { goal = it.take(200) },
            label = { Text("Goal, such as a 10 km race in May") },
            modifier = Modifier.fillMaxWidth(),
        )
        Button(
            onClick = {
                onSave(
                    Profile(
                        birthYear = birthYear.trim().toIntOrNull(),
                        heightCm = number(height),
                        weightKg = number(weight)?.let { it * weightUnit.kg },
                        experience = experience,
                        goal = goal.trim(),
                    ),
                )
            },
            enabled = birthYearOk && heightOk && weightOk,
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Save") }
    }
}

@Composable
private fun NumberField(label: String, value: String, ok: Boolean, hint: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        singleLine = true,
        isError = !ok,
        supportingText = if (ok) null else ({ Text(hint) }),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        modifier = Modifier.fillMaxWidth(),
    )
}

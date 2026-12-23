package com.jcolle.runner

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.jcolle.runner.ui.GymScreen
import com.jcolle.runner.ui.HealthScreen
import com.jcolle.runner.ui.RecordScreen
import com.jcolle.runner.ui.RoutesScreen
import com.jcolle.runner.ui.RunDetailScreen
import com.jcolle.runner.ui.RunsScreen
import com.jcolle.runner.ui.SettingsScreen

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            RunnerTheme { RunnerScreen() }
        }
    }
}

@Composable
fun RunnerTheme(content: @Composable () -> Unit) {
    val colors = if (isSystemInDarkTheme()) {
        darkColorScheme(primary = Color(0xFFFF8A65), onPrimary = Color(0xFF3B0A00), secondaryContainer = Color(0xFF5D2A1B))
    } else {
        lightColorScheme(primary = Color(0xFFB93A14), onPrimary = Color.White, secondaryContainer = Color(0xFFFFDBCF))
    }
    MaterialTheme(colorScheme = colors, content = content)
}

private enum class Tab(val label: String, val icon: ImageVector) {
    RECORD("Record", Icons.Filled.PlayArrow),
    RUNS("Runs", Icons.AutoMirrored.Filled.List),
    GYM("Gym", Icons.Filled.Favorite),
    HEALTH("Health", Icons.Filled.DateRange),
    ROUTES("Routes", Icons.Filled.Place),
}

@Composable
private fun RunnerScreen(model: AppViewModel = viewModel()) {
    var tab by rememberSaveable { mutableStateOf(Tab.RECORD) }
    var showSettings by rememberSaveable { mutableStateOf(false) }
    val openSettings = { showSettings = true }
    val openRun by model.openRun.collectAsStateWithLifecycle()
    val message by model.message.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }

    LaunchedEffect(message) {
        message?.let {
            snackbar.showSnackbar(it)
            model.messageShown()
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            NavigationBar {
                Tab.entries.forEach { item ->
                    NavigationBarItem(
                        selected = item == tab,
                        onClick = {
                            model.closeRun()
                            showSettings = false
                            tab = item
                        },
                        icon = { Icon(item.icon, contentDescription = null) },
                        label = { Text(item.label) },
                    )
                }
            }
        },
    ) { padding ->
        Box(Modifier.padding(padding)) {
            val run = openRun
            when {
                showSettings -> SettingsScreen(model) { showSettings = false }
                run != null -> RunDetailScreen(model, run)
                tab == Tab.RECORD -> RecordScreen(model)
                tab == Tab.RUNS -> RunsScreen(model, openSettings)
                tab == Tab.GYM -> GymScreen(model, openSettings)
                tab == Tab.HEALTH -> HealthScreen(model, openSettings)
                else -> RoutesScreen(model, openSettings) { tab = Tab.RECORD }
            }
        }
    }
}

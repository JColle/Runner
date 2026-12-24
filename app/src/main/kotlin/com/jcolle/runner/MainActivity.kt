package com.jcolle.runner

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.jcolle.runner.core.RecorderState
import com.jcolle.runner.ui.CoachScreen
import com.jcolle.runner.ui.HomeScreen
import com.jcolle.runner.ui.RecordScreen
import com.jcolle.runner.ui.RoutesScreen
import com.jcolle.runner.ui.RunDetailScreen
import com.jcolle.runner.ui.RunnerTheme
import com.jcolle.runner.ui.SettingsScreen
import com.jcolle.runner.ui.TrainingScreen
import com.jcolle.runner.ui.isDark

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val model: AppViewModel = viewModel()
            val dark = model.settings.look.collectAsStateWithLifecycle().value.isDark()
            // The icons in the phone's own bars have to stand out against the app, not the phone's theme.
            LaunchedEffect(dark) {
                val bars = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark }
                enableEdgeToEdge(bars, bars)
            }
            RunnerTheme(dark) { RunnerScreen(model) }
        }
    }
}

private enum class Tab(val label: String, val icon: ImageVector? = null, val drawable: Int = 0) {
    HOME("Home", Icons.Filled.Home),
    ROUTES("Routes", Icons.Filled.Place),
    RECORD("Record", drawable = R.drawable.ic_run),
    TRAINING("Training", drawable = R.drawable.ic_gym),
    COACH("Coach", Icons.Filled.Star),
}

@Composable
private fun RunnerScreen(model: AppViewModel) {
    // Opening the app in the middle of a run goes straight to it.
    var tab by rememberSaveable {
        mutableStateOf(if (RecordingService.live.value.state == RecorderState.IDLE) Tab.HOME else Tab.RECORD)
    }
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
                        icon = {
                            item.icon?.let { Icon(it, contentDescription = null) }
                                ?: Icon(painterResource(item.drawable), contentDescription = null)
                        },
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
                run != null -> RunDetailScreen(model, run, openSettings) { tab = Tab.RECORD }
                tab == Tab.HOME -> HomeScreen(model, openSettings) { tab = Tab.RECORD }
                tab == Tab.ROUTES -> RoutesScreen(model, openSettings) { tab = Tab.RECORD }
                tab == Tab.RECORD -> RecordScreen(model)
                tab == Tab.TRAINING -> TrainingScreen(model, openSettings)
                else -> CoachScreen(model, openSettings)
            }
        }
    }
}

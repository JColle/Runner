package com.jcolle.runner

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** Health Connect opens this when someone asks why the app wants health data. */
class HealthPrivacyActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            RunnerTheme {
                Surface(Modifier.fillMaxSize()) {
                    Text(
                        "Runner reads your steps and meals to show them in the Health tab. It never changes them, and they don't leave this phone.",
                        Modifier.safeDrawingPadding().padding(24.dp),
                    )
                }
            }
        }
    }
}

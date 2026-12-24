package com.jcolle.runner.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import com.jcolle.runner.Look

private val Dark = darkColorScheme(
    primary = Color(0xFFFF7A4D),
    onPrimary = Color(0xFF2B0900),
    primaryContainer = Color(0xFF5D2A1B),
    onPrimaryContainer = Color(0xFFFFDBCF),
    secondaryContainer = Color(0xFF4A271C),
    onSecondaryContainer = Color(0xFFFFDBCF),
    background = Color(0xFF111113),
    onBackground = Color(0xFFF2F0EF),
    surface = Color(0xFF111113),
    onSurface = Color(0xFFF2F0EF),
    onSurfaceVariant = Color(0xFFA9A5A3),
    surfaceContainer = Color(0xFF18181B),
    surfaceContainerHigh = Color(0xFF26262A),
    surfaceContainerHighest = Color(0xFF1E1E22),
    outline = Color(0xFF5C5A5E),
    outlineVariant = Color(0xFF3A3A3F),
)

private val Light = lightColorScheme(
    primary = Color(0xFFB93A14),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFFFDBCF),
    onPrimaryContainer = Color(0xFF3B0A00),
    secondaryContainer = Color(0xFFFFDBCF),
    onSecondaryContainer = Color(0xFF3B0A00),
    background = Color(0xFFF5F3F2),
    onBackground = Color(0xFF1B1A1A),
    surface = Color(0xFFF5F3F2),
    onSurface = Color(0xFF1B1A1A),
    onSurfaceVariant = Color(0xFF625D5B),
    surfaceContainer = Color.White,
    surfaceContainerHigh = Color(0xFFEDEAE8),
    surfaceContainerHighest = Color.White,
    outline = Color(0xFF8A8482),
    outlineVariant = Color(0xFFD6D1CE),
)

private val Type = Typography().run {
    copy(
        headlineMedium = headlineMedium.copy(fontWeight = FontWeight.Bold),
        headlineSmall = headlineSmall.copy(fontWeight = FontWeight.Bold),
        titleLarge = titleLarge.copy(fontWeight = FontWeight.Bold),
        titleMedium = titleMedium.copy(fontWeight = FontWeight.SemiBold),
    )
}

@Composable
fun Look.isDark(): Boolean = this == Look.DARK || (this == Look.PHONE && isSystemInDarkTheme())

@Composable
fun RunnerTheme(dark: Boolean, content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (dark) Dark else Light, typography = Type, content = content)
}

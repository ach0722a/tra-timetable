package dev.railpal.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import dev.railpal.domain.FareClass

private val Light = lightColorScheme(
    primary = Color(0xFF0F6D6A),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFB9ECE6),
    onPrimaryContainer = Color(0xFF00201F),
    secondary = Color(0xFF9A5B00),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFFFDDB3),
    onSecondaryContainer = Color(0xFF2E1800),
    tertiary = Color(0xFF3F5F90),
    background = Color(0xFFF6FAF8),
    surface = Color(0xFFF6FAF8),
    surfaceContainer = Color(0xFFEAF1EE),
    surfaceContainerHigh = Color(0xFFE2EBE8),
    error = Color(0xFFB3261E),
)

private val Dark = darkColorScheme(
    primary = Color(0xFF8CD5CE),
    onPrimary = Color(0xFF003735),
    primaryContainer = Color(0xFF00504D),
    onPrimaryContainer = Color(0xFFB9ECE6),
    secondary = Color(0xFFFFB95C),
    onSecondary = Color(0xFF4B2800),
    secondaryContainer = Color(0xFF6B3D00),
    onSecondaryContainer = Color(0xFFFFDDB3),
    tertiary = Color(0xFFA9C7FF),
    background = Color(0xFF0E1514),
    surface = Color(0xFF0E1514),
    surfaceContainer = Color(0xFF1A2221),
    surfaceContainerHigh = Color(0xFF242D2B),
)

@Composable
fun RailPalTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Dark else Light, content = content)
}

object RailColors {
    val onTime = Color(0xFF1E8E5A)
    val late = Color(0xFFD1453B)
    val slightlyLate = Color(0xFFCC7A00)

    fun fareClass(c: FareClass): Color = when (c) {
        FareClass.EXPRESS -> Color(0xFFC0392B)
        FareClass.CHUKUANG -> Color(0xFFB7791F)
        FareClass.LOCAL -> Color(0xFF2F6DB5)
    }

    fun delay(min: Int): Color = when {
        min <= 0 -> onTime
        min <= 5 -> slightlyLate
        else -> late
    }
}

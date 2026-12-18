package dev.railpal.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import dev.railpal.domain.FareClass

private val Light = lightColorScheme(
    primary = Color(0xFF34479E),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDDE1FF),
    onPrimaryContainer = Color(0xFF00105C),
    secondary = Color(0xFF9A5B00),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFFFDDB3),
    onSecondaryContainer = Color(0xFF2E1800),
    tertiary = Color(0xFF00696E),
    background = Color(0xFFF8F8FC),
    surface = Color(0xFFF8F8FC),
    surfaceContainer = Color(0xFFEEEFF6),
    surfaceContainerHigh = Color(0xFFE6E7F1),
    error = Color(0xFFB3261E),
)

private val Dark = darkColorScheme(
    primary = Color(0xFFB9C3FF),
    onPrimary = Color(0xFF0E2178),
    primaryContainer = Color(0xFF283C8F),
    onPrimaryContainer = Color(0xFFDDE1FF),
    secondary = Color(0xFFFFB95C),
    onSecondary = Color(0xFF4B2800),
    secondaryContainer = Color(0xFF6B3D00),
    onSecondaryContainer = Color(0xFFFFDDB3),
    tertiary = Color(0xFF80D4DA),
    background = Color(0xFF121318),
    surface = Color(0xFF121318),
    surfaceContainer = Color(0xFF1E1F26),
    surfaceContainerHigh = Color(0xFF292A31),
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

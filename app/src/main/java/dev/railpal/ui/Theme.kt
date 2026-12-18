package dev.railpal.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import dev.railpal.data.ThemeMode
import dev.railpal.domain.FareClass

/** 淺色青綠配色（預設）。顏色對比度由 ThemeContrastTest 檢查。 */
object Palette {
    /** 標題列、主按鈕底色（白字對比 ≥ 3:1，標題與按鈕字為大字粗體）。接近 #26B0C4，略深以提高對比。 */
    val teal = Color(0xFF1A97AA)
    /** 青綠色文字與外框（白底／淺灰底對比 ≥ 4.5:1）。 */
    val tealText = Color(0xFF0B7285)
    val background = Color(0xFFF5F7F8)
    val card = Color(0xFFECEFF1)
    val text = Color(0xFF1F2933)
    val subText = Color(0xFF4A5560)
    /** 已過站、已開出的灰色。 */
    val gray = Color(0xFF5F6B76)
}

private val Light = lightColorScheme(
    primary = Palette.teal,
    onPrimary = Color.White,
    primaryContainer = Palette.card,
    onPrimaryContainer = Palette.text,
    secondary = Palette.tealText,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFD7EEF2),
    onSecondaryContainer = Color(0xFF0B3F49),
    tertiary = Palette.tealText,
    onTertiary = Color.White,
    background = Palette.background,
    onBackground = Palette.text,
    surface = Palette.background,
    onSurface = Palette.text,
    onSurfaceVariant = Palette.subText,
    surfaceContainer = Palette.card,
    surfaceContainerLow = Color.White,
    surfaceContainerHigh = Color(0xFFE4E8EB),
    surfaceContainerHighest = Color(0xFFDDE2E5),
    outline = Palette.gray,
    outlineVariant = Color(0xFFCBD2D6),
    error = Color(0xFFB3261E),
)

private val Dark = darkColorScheme(
    primary = Color(0xFF5FD0E0),
    onPrimary = Color(0xFF00363F),
    primaryContainer = Color(0xFF263238),
    onPrimaryContainer = Color(0xFFE3E8EB),
    secondary = Color(0xFF7FD6E3),
    onSecondary = Color(0xFF00363F),
    secondaryContainer = Color(0xFF0B4F5B),
    onSecondaryContainer = Color(0xFFCDEFF5),
    tertiary = Color(0xFF7FD6E3),
    background = Color(0xFF121517),
    surface = Color(0xFF121517),
    surfaceContainerLow = Color(0xFF1A2023),
    surfaceContainer = Color(0xFF1C2124),
    surfaceContainerHigh = Color(0xFF262C30),
    outline = Color(0xFF8C979F),
)

/** 預設淺色：系統深色模式下也維持淺色，只有選「深色」或「跟隨系統」時才會變深。 */
fun useDarkTheme(mode: ThemeMode, systemDark: Boolean): Boolean = when (mode) {
    ThemeMode.LIGHT -> false
    ThemeMode.DARK -> true
    ThemeMode.SYSTEM -> systemDark
}

/** 主題：預設固定淺色，不跟隨系統深色模式；設定頁可改深色或跟隨系統。 */
@Composable
fun RailPalTheme(mode: ThemeMode = ThemeMode.LIGHT, content: @Composable () -> Unit) {
    val dark = useDarkTheme(mode, isSystemInDarkTheme())
    MaterialTheme(colorScheme = if (dark) Dark else Light, content = content)
}

object RailColors {
    // 淺色背景上對比度皆 ≥ 4.5:1（ThemeContrastTest）
    val onTime = Color(0xFF1A7A4A)
    val late = Color(0xFFC62828)
    val slightlyLate = Color(0xFF9A5800)

    fun fareClass(c: FareClass): Color = when (c) {
        FareClass.EXPRESS -> Color(0xFFB3261E)
        FareClass.CHUKUANG -> Color(0xFF8A5A00)
        FareClass.LOCAL -> Color(0xFF2B63A6)
    }

    fun delay(min: Int): Color = when {
        min <= 0 -> onTime
        min <= 5 -> slightlyLate
        else -> late
    }
}

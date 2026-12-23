package dev.railpal.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import dev.railpal.data.ThemeMode
import dev.railpal.domain.FareClass
import dev.railpal.domain.TrainClass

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
    RailColors.dark = dark
    MaterialTheme(colorScheme = if (dark) Dark else Light, content = content)
}

object RailColors {
    /** 目前是否為深色主題（由 [RailPalTheme] 設定）：準點／誤點字色在深底上要換亮一點（審查 I9）。 */
    @Volatile var dark: Boolean = false

    // 淺色背景上對比度皆 ≥ 4.5:1；車種膠囊底色與白字對比度皆 ≥ 4.5:1（ThemeTest 檢查）
    val onTimeLight = Color(0xFF1A7A4A)
    val lateLight = Color(0xFFC62828)
    val slightlyLateLight = Color(0xFF9A5800)

    // 深色背景（#121517）上對比度皆 ≥ 4.5:1
    val onTimeDark = Color(0xFF6FD39A)
    val lateDark = Color(0xFFFF8A80)
    val slightlyLateDark = Color(0xFFF0B45A)

    val onTime: Color get() = if (dark) onTimeDark else onTimeLight
    val late: Color get() = if (dark) lateDark else lateLight
    val slightlyLate: Color get() = if (dark) slightlyLateDark else slightlyLateLight
    /** 「記得付款」醒目琥珀橘紅配色（對比度 > 6:1）。 */
    val unpaidBg = Color(0xFFFFEDD5)
    val unpaidText = Color(0xFF9A3412)

    /** 自強3000（EMU3000）專屬靛紫色，與白字對比 7.10:1，與一般自強紅／區間藍／莒光橘一眼區分。 */
    val trainEmu3000 = Color(0xFF6D28D9)
    val trainTzeChiang = Color(0xFFC62828)
    val trainPuyuma = Color(0xFFAD1457)
    val trainTaroko = Color(0xFFB83B1D)
    val trainChukuang = Color(0xFFB45309)
    val trainFastLocal = Color(0xFF1557B0)
    val trainLocal = Color(0xFF1D6FD6)
    val trainOther = Color(0xFF475569)

    fun trainClass(c: TrainClass): Color = when (c) {
        TrainClass.TZE_CHIANG_3000 -> trainEmu3000
        TrainClass.TZE_CHIANG -> trainTzeChiang
        TrainClass.PUYUMA -> trainPuyuma
        TrainClass.TAROKO -> trainTaroko
        TrainClass.CHUKUANG -> trainChukuang
        TrainClass.FAST_LOCAL -> trainFastLocal
        TrainClass.LOCAL -> trainLocal
        TrainClass.OTHER -> trainOther
    }

    fun fareClass(c: FareClass): Color = when (c) {
        FareClass.EXPRESS -> trainTzeChiang
        FareClass.CHUKUANG -> trainChukuang
        FareClass.LOCAL -> trainLocal
    }

    fun delay(min: Int): Color = when {
        min <= 0 -> onTime
        min <= 5 -> slightlyLate
        else -> late
    }
}

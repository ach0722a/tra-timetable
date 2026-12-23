package dev.railpal

import androidx.compose.ui.graphics.Color
import dev.railpal.ui.RailColors
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 審查 I9：深色模式的準點／誤點字色要看得清楚（對比 ≥ 4.5:1）。 */
class DarkColorsTest {
    private fun lum(c: Color): Double {
        fun ch(v: Float) = if (v <= 0.03928) v / 12.92 else Math.pow((v + 0.055) / 1.055, 2.4)
        return 0.2126 * ch(c.red) + 0.7152 * ch(c.green) + 0.0722 * ch(c.blue)
    }

    private fun contrast(a: Color, b: Color): Double {
        val (x, y) = lum(a) to lum(b)
        return (maxOf(x, y) + 0.05) / (minOf(x, y) + 0.05)
    }

    @After fun reset() { RailColors.dark = false }

    @Test fun darkStatusColorsReadOnDarkSurfaces() {
        val darkBgs = listOf(Color(0xFF121517), Color(0xFF1A2023), Color(0xFF1C2124), Color(0xFF262C30))
        // 修改前：深色模式也用淺色主題的深綠 #1A7A4A，在 #121517 上只有約 3.4:1
        assertTrue(contrast(RailColors.onTimeLight, Color(0xFF121517)) < 4.5)
        RailColors.dark = true
        for (c in listOf(RailColors.onTime, RailColors.late, RailColors.slightlyLate)) {
            for (bg in darkBgs) assertTrue("contrast ${contrast(c, bg)}", contrast(c, bg) >= 4.5)
        }
    }

    @Test fun lightThemeKeepsOriginalColors() {
        assertEquals(Color(0xFF1A7A4A), RailColors.onTime)
        assertEquals(Color(0xFFC62828), RailColors.late)
    }
}

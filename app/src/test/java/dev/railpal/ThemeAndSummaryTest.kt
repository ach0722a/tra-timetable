package dev.railpal

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import dev.railpal.data.AppSettings
import dev.railpal.data.LoadState
import dev.railpal.data.RouteRef
import dev.railpal.data.ThemeMode
import dev.railpal.data.TimetableKind
import dev.railpal.data.Upcoming
import dev.railpal.ui.Palette
import dev.railpal.ui.PinnedSummary
import dev.railpal.ui.RailColors
import dev.railpal.ui.useDarkTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeTest {
    @Test fun defaultIsLightEvenWhenSystemIsDark() {
        assertEquals(ThemeMode.LIGHT, AppSettings().theme)
        assertEquals(ThemeMode.LIGHT, ThemeMode.parse(null))
        assertEquals(ThemeMode.LIGHT, ThemeMode.parse("???"))
        assertEquals(ThemeMode.DARK, ThemeMode.parse("DARK"))
        assertFalse(useDarkTheme(ThemeMode.LIGHT, systemDark = true))
        assertTrue(useDarkTheme(ThemeMode.DARK, systemDark = false))
        assertTrue(useDarkTheme(ThemeMode.SYSTEM, systemDark = true))
        assertFalse(useDarkTheme(ThemeMode.SYSTEM, systemDark = false))
    }

    private fun contrast(a: Color, b: Color): Double {
        val (hi, lo) = listOf(a.luminance(), b.luminance()).sortedDescending()
        return (hi + 0.05) / (lo + 0.05)
    }

    @Test fun statusColorsReadableOnLightCards() {
        for (bg in listOf(Color.White, Palette.background, Palette.card)) {
            for (c in listOf(RailColors.onTime, RailColors.late, RailColors.slightlyLate, Palette.gray, Palette.tealText, Palette.text, Palette.subText)) {
                assertTrue("contrast ${contrast(c, bg)}", contrast(c, bg) >= 4.5)
            }
        }
        // 標題列與主按鈕：白色粗體大字，≥ 3:1
        assertTrue(contrast(Color.White, Palette.teal) >= 3.0)
    }
}

class PinnedSummaryTest {
    private val route = RouteRef("1210", "新竹", "3370", "花壇", 1)

    @Test fun neverSaysNoTrainsUnlessDailyTimetableConfirms() {
        assertEquals("載入中…", PinnedSummary(route, null).emptyText)
        assertEquals("稍後重試", PinnedSummary(route, null, failed = true).emptyText)
        // 只有定期時刻表（當日時刻表還在抓或被限流）→ 不能說今天沒車
        val general = Upcoming(emptyList(), TimetableKind.GENERAL, LoadState.LOADING)
        assertFalse(general.confirmedNone)
        assertEquals("載入中…", PinnedSummary(route, general).emptyText)
        assertTrue(PinnedSummary(route, general).general)
        assertEquals("稍後重試", PinnedSummary(route, general.copy(dailyState = LoadState.FAILED)).emptyText)
        // 當日時刻表確定沒車
        val daily = Upcoming(emptyList(), TimetableKind.DAILY, LoadState.READY)
        assertTrue(daily.confirmedNone)
        assertEquals("今日已無班次", PinnedSummary(route, daily).emptyText)
    }

    @Test fun routeTitle() {
        assertEquals("新竹 → 花壇", route.title)
    }
}

package dev.railpal

import dev.railpal.domain.DayType
import dev.railpal.domain.TaiwanCalendar
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate

class TaiwanCalendarTest {
    private fun loadBundled(): TaiwanCalendar {
        val f = File("src/main/assets/calendar/tw_calendar.json")
        assertTrue("bundled calendar missing: ${f.absolutePath}", f.exists())
        return TaiwanCalendar.parse(f.readText())
    }

    @Test fun bundledCalendarHas2026And2027OfficialHolidayCounts() {
        val cal = loadBundled()
        assertEquals(setOf(2026, 2027), cal.years)

        fun countHolidays(year: Int): Int {
            var d = LocalDate.of(year, 1, 1)
            var count = 0
            while (d.year == year) {
                if (cal.isHoliday(d)) count++
                d = d.plusDays(1)
            }
            return count
        }

        // 行政院人事行政總處 115 年（2026）120 日、116 年（2027）121 日
        assertEquals(120, countHolidays(2026))
        assertEquals(121, countHolidays(2027))
    }

    @Test fun normalWeekAndLongWeekendClassification() {
        val cal = loadBundled()
        // 一般週（2026-12-14 Mon ~ 2026-12-20 Sun）
        assertEquals(DayType.WORKDAY, cal.classify(LocalDate.of(2026, 12, 14)))
        assertEquals(DayType.WORKDAY, cal.classify(LocalDate.of(2026, 12, 17)))
        assertEquals(DayType.EVE_OF_HOLIDAY, cal.classify(LocalDate.of(2026, 12, 18))) // 週五
        assertEquals(DayType.HOLIDAY, cal.classify(LocalDate.of(2026, 12, 19))) // 週六
        assertEquals(DayType.LAST_DAY_OF_HOLIDAY, cal.classify(LocalDate.of(2026, 12, 20))) // 週日

        // 2026 清明四天連假（4/3 五 ~ 4/6 一）
        assertEquals(DayType.EVE_OF_HOLIDAY, cal.classify(LocalDate.of(2026, 4, 2))) // 連假前一日（週四）
        assertEquals(DayType.HOLIDAY, cal.classify(LocalDate.of(2026, 4, 3)))
        assertEquals(DayType.HOLIDAY, cal.classify(LocalDate.of(2026, 4, 4)))
        assertEquals(DayType.HOLIDAY, cal.classify(LocalDate.of(2026, 4, 5)))
        assertEquals(DayType.LAST_DAY_OF_HOLIDAY, cal.classify(LocalDate.of(2026, 4, 6))) // 收假日（週一）
        assertEquals(DayType.WORKDAY, cal.classify(LocalDate.of(2026, 4, 7)))

        // 2027 端午單日週三放假（6/9）
        assertEquals(DayType.EVE_OF_HOLIDAY, cal.classify(LocalDate.of(2027, 6, 8)))
        assertEquals(DayType.LAST_DAY_OF_HOLIDAY, cal.classify(LocalDate.of(2027, 6, 9)))
    }

    @Test fun makeupWorkdayOnSaturdayOverridesWeekendAndFridayEve() {
        // 模擬 2025-02-08（週六）為補班日
        val cal = TaiwanCalendar(
            years = setOf(2025),
            holidays = setOf(LocalDate.of(2025, 1, 29)),
            makeupWorkdays = setOf(LocalDate.of(2025, 2, 8)),
        )
        assertFalse(cal.isHoliday(LocalDate.of(2025, 2, 8))) // 補班週六要上班
        // 週五（2/7）隔天要補班 → 不是放假前一天，而是上班日！
        assertEquals(DayType.WORKDAY, cal.classify(LocalDate.of(2025, 2, 7)))
        // 週六補班日（2/8）隔天週日放假 → 週六才是放假前一天！
        assertEquals(DayType.EVE_OF_HOLIDAY, cal.classify(LocalDate.of(2025, 2, 8)))
        // 週日（2/9）隔天週一上班 → 放假最後一天
        assertEquals(DayType.LAST_DAY_OF_HOLIDAY, cal.classify(LocalDate.of(2025, 2, 9)))
    }

    @Test fun crossYearBoundaryClassification() {
        val cal = loadBundled()
        // 2026-12-31（週四上班）→ 2027-01-01（元旦放假）
        assertEquals(DayType.EVE_OF_HOLIDAY, cal.classify(LocalDate.of(2026, 12, 31)))
        assertEquals(DayType.HOLIDAY, cal.classify(LocalDate.of(2027, 1, 1)))
        assertEquals(DayType.LAST_DAY_OF_HOLIDAY, cal.classify(LocalDate.of(2027, 1, 3)))

        // 2027-12-30（週四上班）→ 2027-12-31（117 元旦補假）→ 2028-01-01（週六，退回週末放假）
        assertEquals(DayType.EVE_OF_HOLIDAY, cal.classify(LocalDate.of(2027, 12, 30)))
        assertEquals(DayType.HOLIDAY, cal.classify(LocalDate.of(2027, 12, 31)))
    }

    @Test fun outOfRangeAndInvalidJsonFallbackToWeekends() {
        val cal = loadBundled()
        // 2030 年超出 2026–2027 範圍：退回週末判斷
        assertEquals(DayType.EVE_OF_HOLIDAY, cal.classify(LocalDate.of(2030, 6, 7))) // Fri
        assertEquals(DayType.HOLIDAY, cal.classify(LocalDate.of(2030, 6, 8))) // Sat
        assertEquals(DayType.LAST_DAY_OF_HOLIDAY, cal.classify(LocalDate.of(2030, 6, 9))) // Sun
        assertEquals(DayType.WORKDAY, cal.classify(LocalDate.of(2030, 6, 10))) // Mon

        // 損毀或空白 JSON 不崩潰，退回週末
        val broken = TaiwanCalendar.parse("{bad json")
        assertTrue(broken.isHoliday(LocalDate.of(2026, 12, 19)))
        assertFalse(broken.isHoliday(LocalDate.of(2026, 12, 18)))
    }

    @Test fun parseGovCalendarAndMergeForYearlyUpdates() {
        val govJson = """
            [
              {"西元日期": "20280101", "是否放假": "2"},
              {"西元日期": "20280126", "是否放假": "2"},
              {"date": "20280205", "isHoliday": false}
            ]
        """.trimIndent()
        val parsed = TaiwanCalendar.parseGovCalendar(govJson)
        assertTrue(2028 in parsed.years)
        assertTrue(parsed.isHoliday(LocalDate.of(2028, 1, 26))) // 週三假日
        assertFalse(parsed.isHoliday(LocalDate.of(2028, 2, 5))) // 週六補班

        val merged = loadBundled().merge(parsed)
        val roundTrip = TaiwanCalendar.parse(merged.toJson())
        assertEquals(setOf(2026, 2027, 2028), roundTrip.years)
        assertTrue(roundTrip.isHoliday(LocalDate.of(2028, 1, 26)))
        assertFalse(roundTrip.isHoliday(LocalDate.of(2028, 2, 5)))
    }
}

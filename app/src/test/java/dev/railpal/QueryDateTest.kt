package dev.railpal

import dev.railpal.domain.QueryDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** 審查 S3：App 過了一夜沒關，早上打開不能還停在昨天。 */
class QueryDateTest {
    private val d23 = LocalDate.of(2026, 12, 23)
    private val d24 = d23.plusDays(1)
    private val d26 = d23.plusDays(3)

    @Test fun todayFollowsTheCalendarOvernight() {
        // 12/23 22:00 用過，隔天 07:30 叫回來
        val q = QueryDate.today(d23).roll(d24)
        assertEquals(d24, q.date)
        assertTrue(q.followsToday)
    }

    @Test fun pickedFutureDateStaysUntilItPasses() {
        val q = QueryDate.today(d23).pick(d26, d23)
        assertEquals(d26, q.roll(d24).date)
        assertEquals(d26, q.roll(d26).date)
        // 指定的日子過了就回到今天
        val after = q.roll(d26.plusDays(1))
        assertEquals(d26.plusDays(1), after.date)
        assertNull(after.pinned)
    }

    @Test fun pickingTodayMeansToday() {
        val q = QueryDate.today(d23).pick(d26, d23).pick(d23, d23)
        assertTrue(q.followsToday)
        assertEquals(d24, q.roll(d24).date)
    }

    @Test fun pickedTimeIsClearedWhenTheDayRolls() {
        val q = QueryDate(d23, null, 22 * 60)
        assertEquals(22 * 60, q.roll(d23).timeMinutes)
        assertNull(q.roll(d24).timeMinutes)
    }

    @Test fun pickedTomorrowBecomesTodayNaturally() {
        val q = QueryDate.today(d23).pick(d24, d23).roll(d24)
        assertEquals(d24, q.date)
    }
}

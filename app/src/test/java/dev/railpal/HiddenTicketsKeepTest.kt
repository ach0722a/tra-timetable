package dev.railpal

import dev.railpal.domain.HiddenTickets
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

/** 審查 I4：行事曆有一次讀不到內容，「不搭了」不能就此失效。 */
class HiddenTicketsKeepTest {
    private val today = LocalDate.of(2026, 12, 23)

    @Test fun emptyCalendarScanDoesNotForgetHiddenTickets() {
        val hidden = setOf(HiddenTickets.key("2222222", today.plusDays(1)))
        // 修改前：用「這次掃描讀到的票」去交集，讀到空的就全部清掉
        assertEquals(emptySet<String>(), HiddenTickets.prune(hidden, emptySet()))
        // 修改後：只看乘車日
        assertEquals(hidden, HiddenTickets.pruneExpired(hidden, today))
    }

    @Test fun onlyLongPastRidesAreCleared() {
        val recent = HiddenTickets.key("4444444", today.minusDays(10))
        val edge = HiddenTickets.key("4444444", today.minusDays(30))
        val old = HiddenTickets.key("4444444", today.minusDays(31))
        val odd = "not-a-key"
        assertEquals(setOf(recent, edge, odd), HiddenTickets.pruneExpired(setOf(recent, edge, old, odd), today))
    }
}

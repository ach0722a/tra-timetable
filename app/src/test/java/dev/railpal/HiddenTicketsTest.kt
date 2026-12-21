package dev.railpal

import dev.railpal.domain.HiddenTickets
import dev.railpal.domain.ParsedCalendarBooking
import dev.railpal.domain.RowLabels
import dev.railpal.domain.Station
import dev.railpal.domain.TraBookingV1Parser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

/** 已付款車票「不搭了」隱藏：只用假訂票代碼。 */
class HiddenTicketsTest {
    private val changhua = Station("3360", "彰化", "Changhua", 24.08164, 120.53854, "彰化縣")
    private val hsinchu = Station("1210", "新竹", "Hsinchu", 24.80157, 120.97157, "新竹市")

    private fun desc(code: String, date: String, depart: String = "08:30", arrive: String = "09:46") = """
        TRA_BOOKING_V1
        {"version":1,"status":"paid","booking_code":"$code","date":"$date","legs":[{"train_type":"自強","train_no":"114","from":"彰化","to":"新竹","depart":"$depart","arrive":"$arrive","reserved":true,"seat":"3車18號"}]}
    """.trimIndent()

    private val now = LocalDateTime.of(2027, 1, 2, 12, 0)
    private val a = TraBookingV1Parser.parse(desc("1111111", "2027-01-03"))!!
    private val b = TraBookingV1Parser.parse(desc("2222222", "2027-01-04"))!!

    @Test
    fun keyCombinesCodeAndDateAndRoundTrips() {
        val key = HiddenTickets.key(a)
        assertEquals("1111111@2027-01-03", key)
        assertEquals("1111111" to LocalDate.of(2027, 1, 3), HiddenTickets.parseKey(key))
        assertNull(HiddenTickets.parseKey("garbage"))
        assertNull(HiddenTickets.parseKey("1111111@notadate"))
    }

    @Test
    fun hiddenTicketIsRemovedFromVisibleList() {
        val all = TraBookingV1Parser.parseUpcoming(listOf(desc("1111111", "2027-01-03"), desc("2222222", "2027-01-04")), now)
        assertEquals(2, all.size)
        val visible = HiddenTickets.filterVisible(all, setOf(HiddenTickets.key(a)))
        assertEquals(listOf("2222222"), visible.map { it.bookingCode })
        assertEquals(all, HiddenTickets.filterVisible(all, emptySet()))
    }

    @Test
    fun sameCodeOnDifferentDateStaysVisible() {
        val sameCodeOtherDay = TraBookingV1Parser.parse(desc("1111111", "2027-01-05"))!!
        val visible = HiddenTickets.filterVisible(listOf(a, sameCodeOtherDay), setOf(HiddenTickets.key(a)))
        assertEquals(listOf(LocalDate.of(2027, 1, 5)), visible.map { it.date })
    }

    @Test
    fun hiddenTicketIsNotUsedForWidgetOrRidingCandidates() {
        val hidden = setOf(HiddenTickets.key(a))
        val visible = HiddenTickets.filterVisible(listOf(a, b), hidden)
        val widgetNow = LocalDateTime.of(2027, 1, 3, 8, 0)
        assertEquals("1111111", TraBookingV1Parser.selectActiveBooking(listOf(a, b), widgetNow)?.bookingCode)
        assertFalse(TraBookingV1Parser.selectActiveBooking(visible, widgetNow)?.bookingCode == "1111111")
        // 自動偵測上車候選只從可見清單產生：當天已沒有任何可用車票
        assertTrue(visible.none { it.date == LocalDate.of(2027, 1, 3) })
    }

    @Test
    fun legacyReminderForHiddenTicketIsAlsoFiltered() {
        val legacy = listOf(
            ParsedCalendarBooking("1111111", LocalDate.of(2027, 1, 3), changhua, hsinchu, unpaid = false, eventStartMillis = 0L),
            ParsedCalendarBooking("3333333", LocalDate.of(2027, 1, 3), changhua, hsinchu, unpaid = false, eventStartMillis = 0L),
        )
        val out = HiddenTickets.filterLegacy(legacy, setOf(HiddenTickets.key(a)))
        assertEquals(listOf("3333333"), out.map { it.bookingCode })
    }

    @Test
    fun pruneDropsRecordsWhoseCalendarEventWasDeleted() {
        val hidden = setOf(HiddenTickets.key(a), HiddenTickets.key(b))
        // 行事曆裡只剩 b（a 的事件被刪掉）
        val present = listOf(desc("2222222", "2027-01-04")).mapNotNull { TraBookingV1Parser.parse(it) }
            .map { HiddenTickets.key(it) }.toSet()
        assertEquals(setOf(HiddenTickets.key(b)), HiddenTickets.prune(hidden, present))
        assertTrue(HiddenTickets.prune(hidden, emptySet()).isEmpty())
    }

    @Test
    fun undoRestoresTicket() {
        var hidden = setOf(HiddenTickets.key(a))
        assertEquals(1, HiddenTickets.filterVisible(listOf(a, b), hidden).size)
        hidden = hidden - HiddenTickets.key(a)
        assertEquals(2, HiddenTickets.filterVisible(listOf(a, b), hidden).size)
    }

    @Test
    fun settingsLabelHiddenWhenZero() {
        assertNull(RowLabels.hiddenTicketsLabel(0))
        assertEquals("已隱藏 1 張票", RowLabels.hiddenTicketsLabel(1))
        assertEquals("已隱藏 3 張票", RowLabels.hiddenTicketsLabel(3))
    }
}

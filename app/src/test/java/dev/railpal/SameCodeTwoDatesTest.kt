package dev.railpal

import dev.railpal.domain.TraBookingV1Parser
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

/** 審查 I10：同一訂票代碼、不同乘車日的票都要顯示（假代碼）。 */
class SameCodeTwoDatesTest {
    private fun desc(date: String, no: String) = "TRA_BOOKING_V1\n" +
        """{"version":1,"status":"paid","booking_code":"1111111","date":"$date","legs":[{"train_type":"自強","train_no":"$no","from":"新竹","to":"彰化","depart":"08:00","arrive":"09:20","reserved":true,"seat":"5車12號"}]}"""

    @Test fun bothDatesAreListed() {
        val list = TraBookingV1Parser.parseUpcoming(
            listOf(desc("2026-12-24", "123"), desc("2026-12-26", "150"), desc("2026-12-24", "123")),
            LocalDateTime.of(2026, 12, 23, 12, 0),
        )
        assertEquals(listOf(LocalDate.of(2026, 12, 24), LocalDate.of(2026, 12, 26)), list.map { it.date })
    }
}

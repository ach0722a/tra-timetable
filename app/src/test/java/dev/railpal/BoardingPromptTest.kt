package dev.railpal

import dev.railpal.domain.BoardingPrompt
import dev.railpal.domain.CandidateSource
import dev.railpal.domain.CandidateTrip
import dev.railpal.domain.StopTime
import dev.railpal.domain.Trip
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 審查 I8：改成開車前後用通知問「你在這班車上嗎？」，不靠位置。 */
class BoardingPromptTest {
    private fun cand(no: String, dep: Int, src: CandidateSource) = CandidateTrip(
        trip = Trip(no, "自強", 0, listOf(StopTime("1210", dep, dep), StopTime("3360", dep + 70, dep + 71), StopTime("3370", dep + 78, dep + 78))),
        originStationId = "1210",
        searchDestId = "3370",
        source = src,
    )

    private val ticket = cand("123", 8 * 60, CandidateSource.CALENDAR_BOOKING)
    private val fav = cand("125", 8 * 60 + 5, CandidateSource.FAVORITE_TRAIN)
    private val history = cand("2203", 8 * 60, CandidateSource.SEARCH_HISTORY)

    @Test fun asksAroundDepartureOnly() {
        val list = listOf(ticket)
        assertNull(BoardingPrompt.pick(list, emptyMap(), 8 * 60 - 16) { false })
        assertEquals(ticket, BoardingPrompt.pick(list, emptyMap(), 8 * 60 - 15) { false })
        assertEquals(ticket, BoardingPrompt.pick(list, emptyMap(), 8 * 60 + 10) { false })
        assertNull(BoardingPrompt.pick(list, emptyMap(), 8 * 60 + 11) { false })
        // 晚 20 分：開車時間跟著延後
        assertEquals(ticket, BoardingPrompt.pick(list, mapOf("123" to 20), 8 * 60 + 25) { false })
    }

    @Test fun ticketsFirstAndHistoryNeverAsked() {
        assertEquals(ticket, BoardingPrompt.pick(listOf(fav, history, ticket), emptyMap(), 8 * 60 + 4) { false })
        assertEquals(fav, BoardingPrompt.pick(listOf(fav, history), emptyMap(), 8 * 60) { false })
        assertNull(BoardingPrompt.pick(listOf(history), emptyMap(), 8 * 60) { false })
    }

    @Test fun eachTrainAskedOnce() {
        assertEquals(fav, BoardingPrompt.pick(listOf(ticket, fav), emptyMap(), 8 * 60) { it.trip.trainNo == "123" })
        assertNull(BoardingPrompt.pick(listOf(ticket, fav), emptyMap(), 8 * 60) { true })
    }
}

package dev.railpal

import dev.railpal.data.db.TripRecordEntity
import dev.railpal.domain.Station
import dev.railpal.domain.TraBookingV1Parser
import dev.railpal.domain.TripRules
import dev.railpal.domain.TripSource
import dev.railpal.domain.TripStats
import dev.railpal.domain.TripStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 審查 I3：有車票但沒搭，不能直接記成「搭過」。 */
class TicketPendingTest {
    private val booking = TraBookingV1Parser.parse(
        "TRA_BOOKING_V1\n" + """{"version":1,"status":"paid","booking_code":"1111111","date":"2026-12-21","legs":[
        {"train_type":"自強","train_no":"123","from":"新竹","to":"彰化","depart":"08:00","arrive":"09:20","reserved":true,"seat":"5 車 12 號"}]}""".replace("\n", ""),
    )!!
    private val stations = listOf(Station("1210", "新竹"), Station("3360", "彰化"))

    private fun riding(no: String, dep: Int, arr: Int) = TripRecordEntity(
        date = "2026-12-21", trainNo = no, typeName = "區間", originId = "1210", originName = "新竹", destId = "3360",
        destName = "彰化", departMin = dep, arriveMin = arr, source = TripSource.RIDING.name, status = TripStatus.DONE.name,
        createdAt = 1, updatedAt = 1,
    )

    @Test fun ticketOnlyRecordIsPendingAndNotCounted() {
        val legs = TripRules.fromTicket(booking, stations, "k", 5)
        assertTrue(legs.all { it.isPending })
        // 修改前：直接算「搭了 1 趟、80 分」
        assertEquals(0, TripStats.summarize(TripStats.group(legs)).tripCount)
        // 按「有搭」之後才算
        val confirmed = legs.map { it.copy(status = TripStatus.DONE.name) }
        assertEquals(1, TripStats.summarize(TripStats.group(confirmed)).tripCount)
    }

    @Test fun ridingAnotherTrainAtTheSameTimeSkipsTheTicket() {
        val leg = TripRules.fromTicket(booking, stations, "k", 5).single()
        // 改搭 08:10–09:40 的區間車
        assertTrue(TripRules.overlapsOtherTrain(listOf(riding("2203", 490, 580)), leg))
        // 同一班車（搭乘中紀錄）或不同時段的車不算
        assertFalse(TripRules.overlapsOtherTrain(listOf(riding("123", 480, 560)), leg))
        assertFalse(TripRules.overlapsOtherTrain(listOf(riding("2203", 600, 640)), leg))
        // 已刪除的不算
        assertFalse(TripRules.overlapsOtherTrain(listOf(riding("2203", 490, 580).copy(deletedAt = 9)), leg))
    }

    @Test fun existingConfirmedTicketRecordsAreKept() {
        // 0.3.x 已經記成「搭過」的舊紀錄：重新掃描不會改成待確認，也不會刪掉
        val old = TripRules.fromTicket(booking, stations, "old", 5).single()
            .copy(id = 7, status = TripStatus.DONE.name)
        val rescanned = TripRules.fromTicket(booking, stations, "new", 9).single()
        assertNull(TripRules.mergeTicket(old, rescanned))
    }

    @Test fun ridingRecordReplacesPendingTicket() {
        val pending = TripRules.fromTicket(booking, stations, "k", 5).single().copy(id = 3)
        val merged = TripRules.mergeRiding(pending, riding("123", 480, 560))!!
        assertFalse(merged.isPending)
        assertEquals(3, merged.id)
        assertEquals("5 車 12 號", merged.seat)
    }
}

package dev.railpal

import dev.railpal.data.TripRecordStore
import dev.railpal.data.TripRecords
import dev.railpal.data.db.TripRecordEntity
import dev.railpal.domain.RidingEnd
import dev.railpal.domain.RidingOutcome
import dev.railpal.domain.RidingSession
import dev.railpal.domain.Station
import dev.railpal.domain.StopTime
import dev.railpal.domain.TraBookingV1Parser
import dev.railpal.domain.Trip
import dev.railpal.domain.TripBackup
import dev.railpal.domain.TripPeriod
import dev.railpal.domain.TripRules
import dev.railpal.domain.TripSource
import dev.railpal.domain.TripStats
import dev.railpal.domain.TripStatus
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

private class FakeTripStore : TripRecordStore {
    val rows = LinkedHashMap<Long, TripRecordEntity>()
    private var next = 1L

    override suspend fun find(date: String, trainNo: String) = rows.values.firstOrNull { it.date == date && it.trainNo == trainNo }
    override suspend fun byId(id: Long) = rows[id]
    override suspend fun all() = rows.values.toList()
    override suspend fun insert(r: TripRecordEntity): Long {
        check(find(r.date, r.trainNo) == null) { "UNIQUE(date, trainNo)" }
        val id = next++
        rows[id] = r.copy(id = id)
        return id
    }
    override suspend fun update(r: TripRecordEntity) {
        check(rows.values.none { it.id != r.id && it.date == r.date && it.trainNo == r.trainNo }) { "UNIQUE(date, trainNo)" }
        rows[r.id] = r
    }
    override suspend fun remove(id: Long) { rows.remove(id) }
    override suspend fun purgeDeletedBefore(ms: Long) { rows.values.removeAll { (it.deletedAt ?: Long.MAX_VALUE) < ms } }
}

class TripHistoryTest {
    private val store = FakeTripStore()
    private var clock = 1_000L
    private val trips = TripRecords(store) { clock }

    private fun rec(
        no: String,
        date: String = "2026-12-21",
        from: String = "新竹",
        to: String = "臺中",
        dep: Int = 480,
        arr: Int = 560,
        delay: Int? = null,
        source: TripSource = TripSource.RIDING,
        status: TripStatus = TripStatus.DONE,
        seat: String? = null,
        key: String? = null,
        type: String = "自強",
    ) = TripRecordEntity(
        date = date, trainNo = no, typeName = type, originId = "1", originName = from, destId = "2", destName = to,
        departMin = dep, arriveMin = arr, delayMin = delay, seat = seat, source = source.name, status = status.name,
        groupKey = key, createdAt = 1, updatedAt = 1,
    )

    // ---- 結束搭乘時的判斷 ----
    private val dep = LocalDateTime.of(2026, 12, 21, 8, 0)
    private val arr = dep.plusMinutes(80)
    private fun decide(end: RidingEnd, now: LocalDateTime, tracked: Boolean = true, delay: Int? = null, started: LocalDateTime = dep.minusMinutes(5)) =
        TripRules.decide(end, tracked, started, now, dep, arr, delay)

    @Test fun arrivedIsRecorded() {
        assertEquals(RidingOutcome.DONE, decide(RidingEnd.ARRIVED, arr))
        assertEquals(RidingOutcome.DONE, decide(RidingEnd.PAST_ETA, arr.plusMinutes(15), delay = 0))
        // 整趟沒有即時資料就超時：問主人，不直接記（審查 I11）
        assertEquals(RidingOutcome.ASK, decide(RidingEnd.PAST_ETA, arr.plusMinutes(60)))
    }

    @Test fun manualStopNearArrivalCountsButEarlyStopAsks() {
        assertEquals(RidingOutcome.DONE, decide(RidingEnd.STOPPED, arr.minusMinutes(3)))
        assertEquals(RidingOutcome.ASK, decide(RidingEnd.STOPPED, arr.minusMinutes(30)))
        // 晚 20 分：表定抵達時間到了，車其實還沒到
        assertEquals(RidingOutcome.ASK, decide(RidingEnd.STOPPED, arr, delay = 20))
        assertEquals(RidingOutcome.DONE, decide(RidingEnd.STOPPED, arr.plusMinutes(20), delay = 20))
    }

    @Test fun stoppedBeforeDepartureOrMistapIsNotRecorded() {
        assertEquals(RidingOutcome.DROP, decide(RidingEnd.STOPPED, dep.minusMinutes(1)))
        assertEquals(RidingOutcome.DROP, decide(RidingEnd.STOPPED, dep.plusMinutes(5), delay = 10))
        val started = dep.plusMinutes(10)
        assertEquals(RidingOutcome.DROP, decide(RidingEnd.STOPPED, started.plusSeconds(20), started = started))
    }

    @Test fun offRouteMidwayAsks() = assertEquals(RidingOutcome.ASK, decide(RidingEnd.OFF_ROUTE, dep.plusMinutes(40)))

    @Test fun appKilledMidwayAsksInsteadOfGuessing() {
        assertEquals(RidingOutcome.ASK, decide(RidingEnd.FOUND_LATER, arr.plusHours(3), tracked = false))
        assertEquals(RidingOutcome.ASK, decide(RidingEnd.PAST_ETA, arr.plusMinutes(20), tracked = false))
        assertEquals(RidingOutcome.ASK, decide(RidingEnd.ARRIVED, arr, tracked = false))
    }

    @Test fun locateHandlesTrainThatCrossesMidnight() {
        val trip = Trip("283", "自強", 0, listOf(StopTime("A", 1380, 1380), StopTime("B", 1470, 1472), StopTime("C", 1530, 1530)))
        val day = LocalDate.of(2026, 12, 21)
        val session = RidingSession("283", "自強", "B", "C", 0)
        val r = TripRules.locate(session, LocalDateTime.of(2026, 12, 22, 0, 30), listOf(day.plusDays(1) to trip, day to trip))!!
        assertEquals(LocalDateTime.of(2026, 12, 22, 0, 32), r.departAt)
        assertEquals(LocalDateTime.of(2026, 12, 22, 1, 30), r.arriveAt)
    }

    // ---- 同一天同一班車只有一筆 ----
    @Test fun ridingWinsOverTicketAndKeepsSeat() = runTest {
        trips.recordTicket(listOf(rec("123", source = TripSource.TICKET, seat = "5 車 12 號", key = "k")))
        trips.recordRiding(rec("123", delay = 7))
        val r = store.rows.values.single()
        assertEquals(TripSource.RIDING, r.sourceType)
        assertEquals(7, r.delayMin)
        assertEquals("5 車 12 號", r.seat)
    }

    @Test fun ticketAfterRidingOnlyFillsSeatOnce() = runTest {
        trips.recordRiding(rec("123", delay = 7))
        val ticket = rec("123", source = TripSource.TICKET, seat = "5 車 12 號", key = "k")
        trips.recordTicket(listOf(ticket))
        val r = store.rows.values.single()
        assertEquals(TripSource.RIDING, r.sourceType)
        assertEquals("5 車 12 號", r.seat)
        // 主人把座位清掉後，重新掃描不會再填回來
        trips.save(r.copy(seat = null))
        trips.recordTicket(listOf(ticket.copy(groupKey = "k2")))
        assertNull(store.rows.values.single().seat)
    }

    @Test fun deletedTicketIsNotReaddedButUndoWorks() = runTest {
        val ticket = rec("123", source = TripSource.TICKET, key = "k")
        trips.recordTicket(listOf(ticket))
        val id = store.rows.keys.single()
        trips.delete(id)
        trips.recordTicket(listOf(ticket))
        assertTrue(trips.active().isEmpty())
        trips.restore(id)
        assertEquals(1, trips.active().size)
        // 改掉車次後，原本那張票也不會又冒出來
        assertTrue(trips.save(trips.active().single().copy(trainNo = "125")))
        trips.recordTicket(listOf(ticket))
        assertEquals(listOf("125"), trips.active().map { it.trainNo })
    }

    @Test fun ridingAgainAfterDeleteIsRecorded() = runTest {
        trips.recordRiding(rec("123", status = TripStatus.PENDING))
        trips.delete(store.rows.keys.single())
        trips.recordRiding(rec("123"))
        assertEquals(1, trips.active().size)
    }

    @Test fun pendingNeverDowngradesDoneAndManualIsKept() = runTest {
        trips.recordRiding(rec("123"))
        assertNull(trips.recordRiding(rec("123", status = TripStatus.PENDING)))
        trips.save(rec("125", source = TripSource.MANUAL, to = "彰化"))
        trips.recordRiding(rec("125", delay = 4))
        val m = trips.active().single { it.trainNo == "125" }
        assertEquals("彰化", m.destName)
        assertEquals(4, m.delayMin)
    }

    @Test fun manualDuplicateIsRejected() = runTest {
        assertTrue(trips.save(rec("123", source = TripSource.MANUAL)))
        assertFalse(trips.save(rec("123", source = TripSource.MANUAL)))
    }

    @Test fun hidingTicketRemovesOnlyTicketRecords() = runTest {
        trips.recordTicket(listOf(rec("123", source = TripSource.TICKET, key = "k"), rec("125", source = TripSource.TICKET, key = "k")))
        trips.recordRiding(rec("125"))
        trips.removeTicketRecords(listOf("2026-12-21" to "0123", "2026-12-21" to "125"))
        assertEquals(listOf("125"), trips.active().map { it.trainNo })
    }

    @Test fun purgeRemovesOnlyOldDeleted() = runTest {
        trips.save(rec("1")); trips.save(rec("2"))
        trips.delete(1)
        clock += TripRecords.KEEP_DELETED_MS + 1
        trips.purge()
        assertEquals(listOf("2"), store.rows.values.map { it.trainNo })
    }

    @Test fun ticketLegsHaveNoBookingCodeAndUseOfficialStationNames() {
        val b = TraBookingV1Parser.parse(
            "TRA_BOOKING_V1\n" + """{"version":1,"status":"paid","booking_code":"0000001","date":"2026-12-21","legs":[
            {"train_type":"自強","train_no":"0123","from":"新竹","to":"台中","depart":"23:10","arrive":"00:20","reserved":true,"seat":"5 車 12 號"},
            {"train_type":"區間","train_no":"2213","from":"台中","to":"花壇","depart":"00:40","arrive":"01:10"}]}""".replace("\n", ""),
        )!!
        val legs = TripRules.fromTicket(b, listOf(Station("3300", "臺中"), Station("1210", "新竹")), "k", 5)
        assertEquals("臺中", legs[0].destName)
        assertEquals("123", legs[0].trainNo)
        assertEquals(1460, legs[0].arriveMin)
        assertEquals("2026-12-22", legs[1].date)
        assertEquals("花壇", legs[1].destName)
        assertTrue(legs.all { it.delayMin == null && it.sourceType == TripSource.TICKET })
        assertFalse(legs.toString().contains("0000001"))
        assertTrue(legs.all { it.isPending })
        assertEquals(1, TripStats.group(legs.map { it.copy(status = TripStatus.DONE.name) }).size)
    }

    // ---- 統計 ----
    @Test fun transferIsOneTripButReturnIsNot() {
        val go = rec("123", from = "新竹", to = "彰化", dep = 480, arr = 560)
        val transfer = rec("2213", from = "彰化", to = "花壇", dep = 575, arr = 582)
        val back = rec("2300", from = "花壇", to = "彰化", dep = 640, arr = 647)
        val groups = TripStats.group(listOf(back, go, transfer))
        assertEquals(listOf("花壇 → 彰化", "新竹 → 花壇"), groups.map { it.route })
        assertEquals(2, groups[1].legs.size)
    }

    @Test fun summaryIgnoresPendingAndUnknownDelay() {
        val list = listOf(
            rec("123", "2026-12-01", delay = 8), rec("123", "2026-12-02", delay = null), rec("123", "2026-12-03", delay = 0),
            rec("125", "2026-12-04", delay = 30), rec("127", "2026-12-05", status = TripStatus.PENDING, delay = 99),
        )
        val s = TripStats.summarize(TripStats.group(list))
        assertEquals(4, s.tripCount)
        assertEquals(320, s.rideMinutes)
        assertEquals(3, s.delayKnownLegs)
        assertEquals(38, s.delayMinutes)
        assertEquals(1, s.onTimeLegs)
        assertEquals("123" to 3, s.topTrain!!.let { it.trainNo to it.count })
        assertEquals("125", s.topDelayed!!.trainNo)
        assertTrue(s.canRecap)
        assertFalse(TripStats.summarize(TripStats.group(list.take(2))).canRecap)
    }

    @Test fun periodFilter() {
        val today = LocalDate.of(2026, 12, 22)
        assertTrue(TripPeriod.MONTH.contains(LocalDate.of(2026, 12, 1), today))
        assertFalse(TripPeriod.MONTH.contains(LocalDate.of(2025, 12, 1), today))
        assertTrue(TripPeriod.YEAR.contains(LocalDate.of(2026, 1, 1), today))
    }

    // ---- 備份 ----
    @Test fun backupRoundTripAndMergeWithoutDuplicates() = runTest {
        trips.save(rec("123", delay = 0, seat = "1 車 2 號", key = "g"))
        trips.save(rec("283", dep = 1420, arr = 1500, delay = null))
        val text = TripBackup.encode(trips.active(), LocalDate.of(2026, 12, 22))
        val parsed = TripBackup.decode(text, 9)
        assertEquals(0, parsed.skipped)

        val other = FakeTripStore()
        val target = TripRecords(other) { clock }
        assertEquals(2, target.importAll(parsed.records).added)
        val strip = { r: TripRecordEntity -> r.copy(id = 0, createdAt = 0, updatedAt = 0) }
        assertEquals(trips.active().map(strip).toSet(), target.active().map(strip).toSet())
        // 再匯入一次：不重複
        target.importAll(parsed.records).let { assertEquals(0 to 2, it.added to it.unchanged) }
        assertEquals(2, target.active().size)
    }

    @Test fun badBackupIsRejectedOrSkipped() {
        for (bad in listOf("", "hello", "[]", """{"trips":[]}""", """{"format":"tra-trip-history","version":99}""")) {
            assertNotNull(bad, runCatching { TripBackup.decode(bad, 0) }.exceptionOrNull() as? TripBackup.InvalidBackup)
        }
        val good = """{"date":"2026-12-21","train_type":"自強","train_no":"123","from":"新竹","to":"臺中","depart":"08:00","arrive":"09:20"}"""
        val p = TripBackup.decode("""{"format":"tra-trip-history","version":1,"trips":[$good,${good.replace("08:00", "99:00")},{}]}""", 0)
        assertEquals(1 to 2, p.records.size to p.skipped)
        assertNull(p.records.single().delayMin)
    }
}

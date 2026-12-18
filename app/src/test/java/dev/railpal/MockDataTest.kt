package dev.railpal

import dev.railpal.data.mock.MockDataSource
import dev.railpal.domain.JourneyPlanner
import dev.railpal.domain.TrainStationStatus
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

class MockDataTest {
    private val date = LocalDate.of(2026, 12, 18)
    private val src = MockDataSource { ZonedDateTime.of(date.atTime(9, 0), ZoneId.of("Asia/Taipei")) }

    @Test fun timetableIsMonotonicAndUsesKnownStations() = runTest {
        val ids = src.stations().map { it.id }.toSet()
        val trips = src.timetable(date)
        assertTrue(trips.size > 300)
        assertEquals(trips.size, trips.map { it.trainNo }.toSet().size)
        trips.forEach { t ->
            assertTrue(t.stops.all { it.stationId in ids })
            t.stops.zipWithNext().forEach { (a, b) -> assertTrue(b.arrival > a.departure) }
        }
    }

    @Test fun directAndTransferScenarios() = runTest {
        val p = JourneyPlanner(src.timetable(date))
        assertTrue(p.plan("1000", "1210", 8 * 60).any { it.isDirect })
        // 臺北 → 十分：需在瑞芳轉平溪線
        val shifen = p.plan("1000", "7332", 8 * 60)
        assertTrue(shifen.isNotEmpty() && shifen.all { it.transfers >= 1 })
        assertTrue(shifen.first().transferStationIds.contains("7360"))
        // 臺北 → 集集：至少兩次轉乘（員林/彰化 → 二水 → 集集線），或莒光直達二水再轉一次
        val jiji = p.plan("1000", "3434", 7 * 60)
        assertTrue(jiji.isNotEmpty())
        assertTrue(jiji.all { it.transferStationIds.last() == "3450" })
    }

    @Test fun liveBoardHasPlausiblePositions() = runTest {
        val live = src.liveBoard()
        assertTrue(live.isNotEmpty())
        assertTrue(live.all { it.delayMinutes in 0..30 })
        assertTrue(live.any { it.status == TrainStationStatus.AT_STATION } || live.any { it.status == TrainStationStatus.DEPARTED })
    }

    @Test fun faresIncreaseWithClassAndDistance() = runTest {
        val near = src.fares("1000", "1020")
        val far = src.fares("1000", "4400")
        assertTrue(far.values.min() > near.values.max())
        assertTrue(far.getValue(dev.railpal.domain.FareClass.EXPRESS) > far.getValue(dev.railpal.domain.FareClass.LOCAL))
    }
}

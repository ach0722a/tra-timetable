package dev.railpal

import dev.railpal.domain.JourneyPlanner
import dev.railpal.domain.ServiceDay
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/**
 * 審查 S2：查跨午夜列車時，前一天發車的那班和當天發車、過午夜的那班會同時出現，
 * 結果頁用同一個 key 而閃退（Key "452:1000-6000" was already used）。
 */
class MidnightDuplicateTest {
    private val b = BundledDataTest.bundled
    private val day = LocalDate.of(2026, 12, 23)
    private val today = b.generalTimetable.forDate(day)
    private val carried = ServiceDay.carriedFromPreviousDay(b.generalTimetable.forDate(day.minusDays(1)))
    private val planner = JourneyPlanner(today + carried, 5, emptyMap())

    /** 所有跨午夜列車、午夜後的起訖站組合。 */
    private fun postMidnightPairs() = carried.flatMap { t ->
        val post = t.stops.indices.filter { t.stops[it].departure >= 0 }
        post.flatMap { i -> post.filter { it > i }.map { j -> t.stops[i].stationId to t.stops[j].stationId } }
    }.distinct()

    @Test fun carriedTripsAreMarkedAsPreviousDay() {
        assertTrue(carried.isNotEmpty())
        assertTrue(carried.all { it.dayOffset == -1 })
    }

    @Test fun beforeFix_rawPlanHasDuplicateKeysWhenTripsAreNotMarked() {
        // 修改前：前一天的車次沒有標記，key 只有車次＋起訖站
        val unmarked = carried.map { it.copy(dayOffset = 0) }
        val p = JourneyPlanner(today + unmarked, 5, emptyMap())
        val dup = postMidnightPairs().count { (o, d) ->
            val keys = p.direct(o, d, 0).map { it.key }
            keys.size != keys.toSet().size
        }
        assertTrue("修改前應該有重複（審查時 155 組）", dup > 100)
    }

    @Test fun everyPostMidnightPairHasUniqueKeysAndEachTrainOnce() {
        val pairs = postMidnightPairs()
        assertTrue(pairs.size > 100)
        for ((o, d) in pairs) {
            val list = ServiceDay.boardingOnDay(planner.plan(o, d, 0, maxTransferOptions = 80))
            val keys = list.map { it.key }
            assertEquals("$o→$d 有重複 key", keys.size, keys.toSet().size)
            // 同一車次只列一次：當天發車、過午夜才上車的那段屬於隔天
            val directNos = list.filter { it.isDirect }.map { it.legs[0].trip.trainNo }
            assertEquals("$o→$d 同一班列了兩次", directNos.size, directNos.toSet().size)
            assertTrue(list.all { it.departure in 0 until 1440 })
        }
    }

    @Test fun earlyMorningCarriedTripStillListed() {
        // 前一天發車、凌晨在當天上車的那班仍然要出現
        val t = carried.first { tr -> tr.stops.count { it.departure >= 0 } >= 2 }
        val i = t.stops.indexOfFirst { it.departure >= 0 }
        val o = t.stops[i].stationId
        val d = t.stops[i + 1].stationId
        val list = ServiceDay.boardingOnDay(planner.plan(o, d, 0, maxTransferOptions = 80))
        assertTrue(list.any { j -> j.legs[0].trip.trainNo == t.trainNo && j.legs[0].trip.dayOffset == -1 })
    }
}

package dev.railpal

import dev.railpal.domain.JourneyPlanner
import dev.railpal.domain.StopTime
import dev.railpal.domain.Trip
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class JourneyPlannerTest {
    private fun trip(no: String, type: String, vararg stops: Pair<String, Int>, dwell: Int = 1) =
        Trip(no, type, 0, stops.mapIndexed { i, (s, t) ->
            val d = if (i == 0 || i == stops.lastIndex) 0 else dwell
            StopTime(s, t, t + d)
        })

    // A — B — C 幹線，C — X 支線，X — Y 再一條支線
    private val local1 = trip("1101", "區間", "A" to 480, "B" to 510, "C" to 540)
    private val express = trip("101", "自強", "A" to 500, "C" to 530)
    private val slowDirect = trip("1103", "區間", "A" to 505, "B" to 540, "C" to 580)
    private val branch1 = trip("2701", "區間", "C" to 538, "X" to 560)
    private val branch2 = trip("2703", "區間", "C" to 545, "X" to 567)
    private val branch3 = trip("2705", "區間", "C" to 600, "X" to 622)
    private val spur = trip("4701", "區間", "X" to 575, "Y" to 590)

    @Test fun directFindsTrainsStoppingAtBothInOrder() {
        val p = JourneyPlanner(listOf(local1, express, slowDirect, branch1))
        val d = p.direct("A", "C", 0)
        assertEquals(listOf("1101", "101", "1103"), d.map { it.legs.single().trip.trainNo })
        assertTrue(p.direct("C", "A", 0).isEmpty()) // 方向相反不算
    }

    @Test fun directRespectsDepartureTime() {
        val p = JourneyPlanner(listOf(local1, express))
        assertEquals(listOf("101"), p.direct("A", "C", 490).map { it.legs[0].trip.trainNo })
    }

    @Test fun oneTransferHonoursMinimumTransferTime() {
        val p = JourneyPlanner(listOf(express, branch1, branch2, branch3), minTransfer = 5)
        val j = p.earliestArrival("A", "X", 495).last()
        assertEquals(2, j.legs.size)
        // 自強 530 抵 C；2701 538 開（等 8 分 ≥ 5）
        assertEquals("2701", j.legs[1].trip.trainNo)
        assertEquals(listOf(8), j.waits)
        assertEquals(listOf("C"), j.transferStationIds)
    }

    @Test fun stationOverrideCanMakeTransferMissed() {
        val p = JourneyPlanner(listOf(express, branch1, branch2), minTransfer = 5, transferOverrides = mapOf("C" to 10))
        val j = p.earliestArrival("A", "X", 495).last()
        assertEquals("2703", j.legs[1].trip.trainNo) // 538 只差 8 分，大站需 10 分 → 改搭 545
        assertEquals(15, j.waits.single())
    }

    @Test fun userSettingLongerThanStationMinimumWins() {
        // 小問題 6：大站最低 10 分，使用者設 15 分 → 要用 15 分，不能反而更趕。
        val p = JourneyPlanner(listOf(express), minTransfer = 15, transferOverrides = mapOf("C" to 10))
        assertEquals(15, p.transferTime("C"))
        assertEquals(15, p.transferTime("B"))
        val q = JourneyPlanner(listOf(express), minTransfer = 5, transferOverrides = mapOf("C" to 10))
        assertEquals(10, q.transferTime("C"))
    }

    @Test fun twoTransfers() {
        val p = JourneyPlanner(listOf(local1, express, branch1, branch2, branch3, spur))
        val j = p.plan("A", "Y", 470).first()
        assertEquals(2, j.transfers)
        assertEquals(listOf("C", "X"), j.transferStationIds)
        assertEquals(590, j.arrival)
    }

    @Test fun maxTransfersLimitsSearch() {
        val p = JourneyPlanner(listOf(local1, express, branch1, branch2, spur))
        assertTrue(p.plan("A", "Y", 470, maxTransfers = 1).isEmpty())
    }

    @Test fun transferHiddenWhenDirectIsAsGood() {
        // 區間 A→B，自強 B→C 只比直達早 3 分（< 10 分門檻）→ 不列轉乘
        val ab = trip("1201", "區間", "A" to 600, "B" to 610)
        val bc = trip("111", "自強", "B" to 616, "C" to 640)
        val direct = trip("113", "自強", "A" to 600, "C" to 643)
        val res = JourneyPlanner(listOf(ab, bc, direct)).plan("A", "C", 590)
        assertEquals(1, res.size)
        assertTrue(res.single().isDirect)
    }

    @Test fun transferShownWhenItSavesTime() {
        val ab = trip("1201", "區間", "A" to 600, "B" to 610)
        val bc = trip("111", "自強", "B" to 616, "C" to 640)
        val slow = trip("1203", "區間", "A" to 601, "B" to 615, "C" to 690)
        val res = JourneyPlanner(listOf(ab, bc, slow)).plan("A", "C", 590)
        assertEquals(2, res.size)
        val transfer = res.first { !it.isDirect }
        assertEquals(640, transfer.arrival)
        assertEquals(listOf(6), transfer.waits)
    }

    @Test fun transferOfferedWhenNoDirectExists() {
        val p = JourneyPlanner(listOf(express, branch1, branch2, branch3))
        val res = p.plan("A", "X", 0)
        assertTrue(res.isNotEmpty())
        assertTrue(res.all { it.transfers == 1 })
        // 被支配的方案（同時出發、較晚抵達）不應出現
        assertEquals(1, res.size)
        assertEquals(560, res.single().arrival)
    }

    @Test fun noRouteReturnsEmpty() {
        val p = JourneyPlanner(listOf(local1))
        assertTrue(p.plan("C", "A", 0).isEmpty())
        assertTrue(p.plan("A", "A", 0).isEmpty())
    }

    @Test fun resultsSortedByDeparture() {
        val p = JourneyPlanner(listOf(local1, express, slowDirect, branch1, branch2, branch3))
        val res = p.plan("A", "C", 0)
        assertEquals(res.sortedBy { it.departure }, res)
    }
}

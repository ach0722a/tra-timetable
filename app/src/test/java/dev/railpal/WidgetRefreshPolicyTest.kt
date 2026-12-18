package dev.railpal

import dev.railpal.domain.TimeParser
import dev.railpal.domain.WidgetRefreshMode
import dev.railpal.domain.WidgetRefreshPolicy
import dev.railpal.widget.RouteWidget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WidgetRefreshPolicyTest {

    @Test fun entersFast2MinModeWhenNextTrainWithin25MinutesIncludingDelayed() {
        // 下一班表定 21:55，現在 21:35（距發車 20 分鐘 ≤ 25）→ 快速模式每 120 秒
        val fast = WidgetRefreshPolicy.decide(
            hasActiveWidgets = true,
            isRiding = false,
            upcomingEffectiveDeparturesMin = listOf(TimeParser.parseHm("21:55")),
            nowMin = TimeParser.parseHm("21:35"),
        )
        assertEquals(WidgetRefreshMode.FAST_UPCOMING, fast.mode)
        assertEquals(120, fast.intervalSeconds)
        assertEquals(20, fast.nextTrainMinutesAway)
        assertTrue(fast.scheduleFastWakeup)

        // 跨午夜：下一班 00:10，現在 23:55（距發車 15 分鐘 ≤ 25）→ 快速模式
        val midnightFast = WidgetRefreshPolicy.decide(
            hasActiveWidgets = true,
            isRiding = false,
            upcomingEffectiveDeparturesMin = listOf(TimeParser.parseHm("00:10")),
            nowMin = TimeParser.parseHm("23:55"),
        )
        assertEquals(WidgetRefreshMode.FAST_UPCOMING, midnightFast.mode)
        assertEquals(15, midnightFast.nextTrainMinutesAway)
        assertTrue(midnightFast.scheduleFastWakeup)
    }

    @Test fun fallsBackTo15MinPowerSaveWhenNoTrainWithin25MinutesOrNoWidgets() {
        // 下一班還有 40 分鐘 → 平常 15 分鐘省電模式
        val normal = WidgetRefreshPolicy.decide(
            hasActiveWidgets = true,
            isRiding = false,
            upcomingEffectiveDeparturesMin = listOf(TimeParser.parseHm("22:15")),
            nowMin = TimeParser.parseHm("21:35"),
        )
        assertEquals(WidgetRefreshMode.NORMAL_POWER_SAVE, normal.mode)
        assertEquals(900, normal.intervalSeconds)
        assertFalse(normal.scheduleFastWakeup)

        // 桌面沒放 Widget → 不排快刷、0 呼叫
        val noWidgets = WidgetRefreshPolicy.decide(
            hasActiveWidgets = false,
            isRiding = false,
            upcomingEffectiveDeparturesMin = listOf(TimeParser.parseHm("21:40")),
            nowMin = TimeParser.parseHm("21:35"),
        )
        assertFalse(noWidgets.scheduleFastWakeup)
        assertEquals(0.0, WidgetRefreshPolicy.maxCallsPerMinute(noWidgets.mode, hasActiveWidgets = false, isRiding = false), 0.001)
    }

    @Test fun ridingModeSyncsWidgetFromLocalCacheWithoutDuplicateFastSchedule() {
        val riding = WidgetRefreshPolicy.decide(
            hasActiveWidgets = true,
            isRiding = true,
            upcomingEffectiveDeparturesMin = listOf(TimeParser.parseHm("21:40")),
            nowMin = TimeParser.parseHm("21:35"),
        )
        assertEquals(WidgetRefreshMode.RIDING_SYNC, riding.mode)
        assertEquals(90, riding.intervalSeconds)
        // 由前景服務順帶用本機快取更新 Widget，不額外啟動快刷排程
        assertFalse(riding.scheduleFastWakeup)
    }

    @Test fun combinedCallRateStrictlyBelowTdx5PerMinuteLimit() {
        val rateRiding = WidgetRefreshPolicy.maxCallsPerMinute(WidgetRefreshMode.RIDING_SYNC, hasActiveWidgets = true, isRiding = true)
        val rateFast = WidgetRefreshPolicy.maxCallsPerMinute(WidgetRefreshMode.FAST_UPCOMING, hasActiveWidgets = true, isRiding = false)
        val rateNormal = WidgetRefreshPolicy.maxCallsPerMinute(WidgetRefreshMode.NORMAL_POWER_SAVE, hasActiveWidgets = true, isRiding = false)

        assertTrue("搭乘中模式合計每分鐘呼叫率應 ≤ 1.0，實際 $rateRiding", rateRiding <= 1.0)
        assertTrue("快開車模式每分鐘呼叫率應 ≤ 1.0，實際 $rateFast", rateFast <= 1.0)
        assertTrue("省電模式每分鐘呼叫率應 ≤ 0.1，實際 $rateNormal", rateNormal <= 0.1)
        assertTrue(rateRiding < WidgetRefreshPolicy.TDX_RATE_LIMIT_PER_MIN)
        assertTrue(rateFast < WidgetRefreshPolicy.TDX_RATE_LIMIT_PER_MIN)
    }

    @Test fun routeWidgetFormatsDelayed2349Plus20As0009() {
        val delayedRow = RouteWidget.buildRow(
            scheduledDepMin = TimeParser.parseHm("21:55"),
            scheduledArrMin = TimeParser.parseHm("23:49"),
            rawTypeName = "自強(3000)(EMU3000 型電車)",
            trainNo = "285",
            delayMinutes = 20,
            transfer = false,
            isFavoriteTrain = true,
        )
        assertEquals("21:55", delayedRow.dep)
        assertEquals("23:49", delayedRow.scheduledArr)
        assertEquals("00:09", delayedRow.arr)
        assertTrue(delayedRow.isDelayed)
        assertEquals("→ 預計 00:09", delayedRow.heroArrText)
        assertEquals("→00:09", delayedRow.compactArrText)
        assertEquals("→預計00:09", delayedRow.wideSecondaryArrText)
        assertEquals("自強3000", delayedRow.trainType)

        // 準點時維持清爽格式
        val onTimeRow = RouteWidget.buildRow(
            scheduledDepMin = TimeParser.parseHm("20:00"),
            scheduledArrMin = TimeParser.parseHm("21:08"),
            rawTypeName = "自強(3000)",
            trainNo = "283",
            delayMinutes = 0,
            transfer = false,
        )
        assertEquals("21:08", onTimeRow.arr)
        assertFalse(onTimeRow.isDelayed)
        assertEquals("→ 21:08", onTimeRow.heroArrText)
        assertEquals("→21:08", onTimeRow.compactArrText)
    }
}

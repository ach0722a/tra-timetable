package dev.railpal

import dev.railpal.data.JourneyOption
import dev.railpal.data.LiveSnapshot
import dev.railpal.domain.Journey
import dev.railpal.domain.Leg
import dev.railpal.domain.LiveRules
import dev.railpal.domain.LiveState
import dev.railpal.domain.StopTime
import dev.railpal.domain.TrainLive
import dev.railpal.domain.TrainStationStatus
import dev.railpal.domain.Trip
import dev.railpal.ui.rowStatus
import dev.railpal.widget.WidgetThemeColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** 審查 I1（別天不能套今天的即時資料）與 I2（準點／晚 N 分／尚無即時資料要分清楚，舊資料有期限）。 */
class LiveRulesTest {
    private val today = LocalDate.of(2026, 12, 23)
    private val tomorrow = today.plusDays(1)
    private val trip = Trip("2233", "區間", 0, listOf(StopTime("A", 960, 960), StopTime("B", 1000, 1001), StopTime("C", 1040, 1040)))
    private val o = JourneyOption(Journey(listOf(Leg(trip, 0, 2))), 100)
    private fun live(d: Int, st: String = "A", s: TrainStationStatus = TrainStationStatus.APPROACHING) =
        TrainLive("2233", d, st, st, s, null)

    @Test fun tomorrowsQueryIgnoresTodaysLive() {
        // 修改前：查 12/24 時 2233 次顯示「準點」、其他班「已過站」
        val applies = LiveRules.appliesTo(tomorrow, trip, today, 15 * 60)
        assertFalse(applies)
        val st = rowStatus(o, live(0, "C", TrainStationStatus.DEPARTED), isToday = false, nowMin = 900, liveApplies = applies)
        assertEquals("", st.text)
        assertFalse(st.gone)
    }

    @Test fun todaysQueryUsesLive() {
        assertTrue(LiveRules.appliesTo(today, trip, today, 900))
        assertEquals("晚3分", rowStatus(o, live(3), true, 900).text)
    }

    @Test fun previousDayTrainStillRunningAfterMidnightUsesLive() {
        // 12/22 23:30 發車、12/23 01:10 到；12/23 00:40 查 12/23（這班被帶進來，dayOffset = -1）
        val night = Trip("452", "自強", 0, listOf(StopTime("A", 1410 - 1440, 1410 - 1440), StopTime("B", 1510 - 1440, 1510 - 1440)), dayOffset = -1)
        assertTrue(LiveRules.appliesTo(today, night, today, 40))
        // 早上 8 點早就跑完了，同車次的即時資料是別班的
        assertFalse(LiveRules.appliesTo(today, night, today, 8 * 60))
        // 12/23 晚上查 12/24：12/23 23:30 發車那班過午夜時算今天的車
        assertTrue(LiveRules.appliesTo(tomorrow, night, today, 23 * 60 + 50))
    }

    @Test fun missingLiveIsNotOnTime() {
        assertEquals(LiveRules.NO_DATA, LiveState.of(null).text)
        assertEquals("準點", LiveState.of(live(0)).text)
        assertEquals("晚 5 分", LiveState.of(live(5)).text)
        assertEquals("晚5分", LiveState.of(live(5)).shortText)
        assertEquals("尚無資料", WidgetThemeColors.statusText(null))
        assertEquals("準點", WidgetThemeColors.statusText(0))
        val st = rowStatus(o, null, true, 900)
        assertEquals("尚無資料", st.text)
        assertNull(st.color)
    }

    @Test fun oldLiveExpiresAndIsLabelled() {
        val now = 10_000_000L
        val trains = mapOf("2233" to live(4))
        // 沒抓過
        assertTrue(LiveSnapshot(trains, 0, null).usableTrains(now).isEmpty())
        // 3 分鐘前：直接用、不用標時間
        assertEquals(trains, LiveSnapshot(trains, now - 3 * 60_000, null).usableTrains(now))
        assertNull(LiveSnapshot(trains, now - 3 * 60_000, null).ageNote(now))
        // 8 分鐘前：還能用，但要標「8 分鐘前的資料」
        assertEquals(trains, LiveSnapshot(trains, now - 8 * 60_000, null).usableTrains(now))
        assertEquals("8 分鐘前的資料", LiveSnapshot(trains, now - 8 * 60_000, null).ageNote(now))
        // 20 分鐘前（抓取失敗一直沿用）：不再顯示誤點
        assertTrue(LiveSnapshot(trains, now - 20 * 60_000, "即時資料稍後更新").usableTrains(now).isEmpty())
    }
}

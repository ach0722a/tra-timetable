package dev.railpal

import dev.railpal.domain.AutoEndReason
import dev.railpal.domain.LocationSample
import dev.railpal.domain.RidingDetector
import dev.railpal.domain.RidingSession
import dev.railpal.domain.RidingTracker
import dev.railpal.domain.Station
import dev.railpal.domain.StopTime
import dev.railpal.domain.TimeParser
import dev.railpal.domain.TrainEta
import dev.railpal.domain.TrainLive
import dev.railpal.domain.TrainStationStatus
import dev.railpal.domain.Trip
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class TrainEtaAndRidingTrackerTest {
    private val hsinchu = Station("1210", "新竹", "Hsinchu", 24.80161, 120.97165, "新竹市")
    private val zhunan = Station("1250", "竹南", "Zhunan", 24.68652, 120.88069, "苗栗縣")
    private val miaoli = Station("3160", "苗栗", "Miaoli", 24.57002, 120.82257, "苗栗縣")
    private val fengyuan = Station("3230", "豐原", "Fengyuan", 24.25412, 120.72295, "臺中市")
    private val taichung = Station("3300", "臺中", "Taichung", 24.13678, 120.68501, "臺中市")
    private val changhua = Station("3360", "彰化", "Changhua", 24.08164, 120.53854, "彰化縣")
    private val huatan = Station("3370", "花壇", "Huatan", 24.02517, 120.53761, "彰化縣")

    private val stationsById = listOf(hsinchu, zhunan, miaoli, fengyuan, taichung, changhua, huatan).associateBy { it.id }

    private fun lateNightTrip(): Trip = Trip(
        trainNo = "285",
        typeName = "自強(3000)(EMU3000 型電車)",
        direction = 1,
        stops = listOf(
            StopTime("1210", TimeParser.parseHm("21:52"), TimeParser.parseHm("21:55")),
            StopTime("1250", TimeParser.parseHm("22:10"), TimeParser.parseHm("22:12")),
            StopTime("3160", TimeParser.parseHm("22:28"), TimeParser.parseHm("22:30")),
            StopTime("3230", TimeParser.parseHm("23:10"), TimeParser.parseHm("23:12")),
            StopTime("3300", TimeParser.parseHm("23:28"), TimeParser.parseHm("23:30")),
            StopTime("3360", TimeParser.parseHm("23:49"), TimeParser.parseHm("23:51")),
            StopTime("3370", TimeParser.parseHm("23:58"), TimeParser.parseHm("23:58")),
        ),
    )

    @Test fun etaAddsDelayAndHandlesMidnightRollover() {
        // 跨午夜：23:49 + 20 分 = 00:09
        assertEquals("00:09", TrainEta.addMinutes("23:49", 20))
        assertEquals("00:09", TrainEta.formatEstimatedTime(TimeParser.parseHm("23:49"), 20))

        // 一般誤點：17:43 + 20 分 = 18:03
        assertEquals("18:03", TrainEta.addMinutes("17:43", 20))

        // 準點／null／負值：維持表定時間不變
        assertEquals("21:08", TrainEta.addMinutes("21:08", 0))
        assertEquals("21:08", TrainEta.addMinutes("21:08", null))
        assertEquals("21:08", TrainEta.addMinutes("21:08", -5))

        // Widget 抵達文字格式
        val delayedDisplay = TrainEta.widgetArrivalDisplay(TimeParser.parseHm("23:49"), 20)
        assertTrue(delayedDisplay.delayed)
        assertEquals("00:09", delayedDisplay.estimatedTime)
        assertEquals("23:49", delayedDisplay.scheduledTime)
        assertEquals("→ 預計 00:09", delayedDisplay.heroText)
        assertEquals("→00:09", delayedDisplay.compactText)

        val onTimeDisplay = TrainEta.widgetArrivalDisplay(TimeParser.parseHm("21:08"), 0)
        assertFalse(onTimeDisplay.delayed)
        assertEquals("→ 21:08", onTimeDisplay.heroText)
        assertEquals("→21:08", onTimeDisplay.compactText)
    }

    @Test fun defaultAlightingStationPriorityOrder() {
        val trip = lateNightTrip()
        // 1. 優先採用查詢目的地（彰化）
        assertEquals(
            "3360",
            RidingDetector.resolveDefaultAlightingStation(trip, "1210", searchDestId = "3360", favoriteRouteDestId = "3300"),
        )
        // 2. 無查詢目的地 → 採用最愛路線終點（臺中）
        assertEquals(
            "3300",
            RidingDetector.resolveDefaultAlightingStation(trip, "1210", searchDestId = null, favoriteRouteDestId = "3300"),
        )
        // 3. 都沒有 → 採用列車終點站（花壇）
        assertEquals(
            "3370",
            RidingDetector.resolveDefaultAlightingStation(trip, "1210", searchDestId = null, favoriteRouteDestId = null),
        )
        // 4. 若查詢目的地不在出發站之後，降級到下一個有效來源
        assertEquals(
            "3300",
            RidingDetector.resolveDefaultAlightingStation(trip, "3160", searchDestId = "1210", favoriteRouteDestId = "3300"),
        )
    }

    @Test fun remainingStopsEtaAndChangingAlightingStationRecalculateImmediately() {
        val trip = lateNightTrip()
        val session = RidingSession(
            trainNo = "285",
            typeName = trip.displayTypeName,
            originStationId = "1210",
            alightingStationId = "3360", // 彰化（表定 23:49）
            startedAtMs = 1_000L,
        )
        val live = TrainLive("285", delayMinutes = 20, stationId = "1250", stationName = "竹南", status = TrainStationStatus.DEPARTED, updatedAt = Instant.now())
        val progress = RidingTracker.evaluate(session, trip, stationsById, live, nowMin = TimeParser.parseHm("22:35"))

        // 離開竹南(idx=1) 往彰化(idx=5)：剩苗栗、豐原、臺中、彰化 = 4 站，下一站苗栗
        assertEquals(4, progress.remainingStops)
        assertEquals("苗栗", progress.nextStopName)
        assertEquals("00:09", progress.estimatedArrivalText)
        assertEquals("自強3000 285 次 · 晚 20 分", progress.notificationTitle)
        assertTrue(progress.notificationBody.contains("預計 00:09 抵彰化"))
        assertTrue(progress.notificationBody.contains("剩 4 站"))
        assertTrue(progress.notificationBody.contains("下一站：苗栗"))
        assertFalse(progress.shouldAlertAlighting)
        assertFalse(progress.shouldAutoEnd)

        // 動態改下車站為臺中（3300，表定 23:28 + 20 = 23:48）→ 立刻重算剩 3 站與新 ETA
        val changed = RidingTracker.changeAlightingStation(session, "3300")
        val updated = RidingTracker.evaluate(changed, trip, stationsById, live, nowMin = TimeParser.parseHm("22:35"))
        assertEquals(3, updated.remainingStops)
        assertEquals("23:48", updated.estimatedArrivalText)
        assertEquals("臺中", updated.alightingStationName)
    }

    @Test fun alightingAlertTriggersAtOneStopOrFiveMinutesAndNeverDuplicates() {
        val trip = lateNightTrip()
        val session = RidingSession("285", trip.displayTypeName, "1210", "3360", 1_000L, alightingAlertSent = false)

        // 情境 A：離開臺中(idx=4)，下一站就是彰化(idx=5) → 剩 1 站，即使還有 19 分鐘也要觸發提醒！
        val liveOneStop = TrainLive("285", 20, "3300", "臺中", TrainStationStatus.DEPARTED, Instant.now())
        val p1 = RidingTracker.evaluate(session, trip, stationsById, liveOneStop, nowMin = TimeParser.parseHm("23:50"))
        assertEquals(1, p1.remainingStops)
        assertEquals("彰化", p1.nextStopName)
        assertTrue("剩 1 站必須觸發下車提醒", p1.shouldAlertAlighting)

        // 同一趟標記 alightingAlertSent = true 後不再重複洗版
        val p1Again = RidingTracker.evaluate(session.copy(alightingAlertSent = true), trip, stationsById, liveOneStop, nowMin = TimeParser.parseHm("23:52"))
        assertFalse("同趟不得重複觸發下車提醒", p1Again.shouldAlertAlighting)

        // 情境 B：跨午夜 00:05，距離預計 00:09 抵彰化剩 4 分鐘（≤ 5 分鐘）→ 即使仍有 2 站（模擬進站前）也觸發提醒！
        val liveTwoStops = TrainLive("285", 20, "3300", "臺中", TrainStationStatus.APPROACHING, Instant.now())
        val p2 = RidingTracker.evaluate(session, trip, stationsById, liveTwoStops, nowMin = TimeParser.parseHm("00:05"))
        assertEquals(2, p2.remainingStops)
        assertEquals(4, p2.minutesUntilAlighting)
        assertTrue("距預計抵達 ≤ 5 分鐘必須觸發下車提醒", p2.shouldAlertAlighting)
    }

    @Test fun autoEndsOnArrivalPassedOffRouteOrPastEtaBuffer() {
        val trip = lateNightTrip()
        val session = RidingSession("285", trip.displayTypeName, "1210", "3360", 1_000L, alightingAlertSent = true)

        // 1. 已停靠下車站彰化 → 自動結束
        val arrived = RidingTracker.evaluate(
            session, trip, stationsById,
            live = TrainLive("285", 20, "3360", "彰化", TrainStationStatus.AT_STATION, Instant.now()),
            nowMin = TimeParser.parseHm("00:09"),
        )
        assertTrue(arrived.shouldAutoEnd)
        assertEquals(AutoEndReason.ARRIVED_AT_ALIGHTING, arrived.autoEndReason)

        // 2. 已過下車站 → 自動結束
        val passed = RidingTracker.evaluate(
            session, trip, stationsById,
            live = TrainLive("285", 20, "3360", "彰化", TrainStationStatus.DEPARTED, Instant.now()),
            nowMin = TimeParser.parseHm("00:11"),
        )
        assertTrue(passed.shouldAutoEnd)
        assertEquals(AutoEndReason.PASSED_ALIGHTING, passed.autoEndReason)

        // 3. 持續偏離鐵道路線 → 自動結束
        val offRoute = RidingTracker.evaluate(
            session, trip, stationsById,
            live = TrainLive("285", 20, "3160", "苗栗", TrainStationStatus.DEPARTED, Instant.now()),
            nowMin = TimeParser.parseHm("22:55"),
            recentSamples = listOf(
                LocationSample(24.0, 121.0, 1_000L),
                LocationSample(24.0, 121.01, 61_000L),
                LocationSample(24.0, 121.02, 121_000L),
            ),
        )
        assertTrue(offRoute.shouldAutoEnd)
        assertEquals(AutoEndReason.OFF_ROUTE, offRoute.autoEndReason)

        // 4. 整趟沒有即時資料：誤點可能超過 15 分，多等 45 分（23:49 + 60 分 = 00:49 之後）才自動結束（審查 I11）
        val noData = RidingTracker.evaluate(
            session, trip, stationsById,
            live = null,
            nowMin = TimeParser.parseHm("00:10"),
        )
        assertFalse(noData.shouldAutoEnd)
        val expired = RidingTracker.evaluate(
            session, trip, stationsById,
            live = null,
            nowMin = TimeParser.parseHm("00:50"),
        )
        assertTrue(expired.shouldAutoEnd)
        assertEquals(AutoEndReason.PAST_ETA_BUFFER, expired.autoEndReason)
        // 即時清單暫時沒有這班車：沿用最後一次已知的晚 20 分（23:49 + 20 + 15 = 00:24）
        val known = RidingTracker.evaluate(session, trip, stationsById, live = null, nowMin = TimeParser.parseHm("00:10"), knownDelay = 20)
        assertFalse(known.shouldAutoEnd)
        assertEquals(20, known.delayMinutes)
        assertTrue(RidingTracker.evaluate(session, trip, stationsById, live = null, nowMin = TimeParser.parseHm("00:25"), knownDelay = 20).shouldAutoEnd)

        // 正常行駛中不應結束
        val normal = RidingTracker.evaluate(
            session, trip, stationsById,
            live = TrainLive("285", 20, "3160", "苗栗", TrainStationStatus.DEPARTED, Instant.now()),
            nowMin = TimeParser.parseHm("22:55"),
        )
        assertFalse(normal.shouldAutoEnd)
        assertNull(normal.autoEndReason)
    }
}

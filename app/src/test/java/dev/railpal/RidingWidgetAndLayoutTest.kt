package dev.railpal

import dev.railpal.domain.RidingSession
import dev.railpal.domain.RidingTracker
import dev.railpal.domain.Station
import dev.railpal.domain.StopTime
import dev.railpal.domain.TimeParser
import dev.railpal.domain.TrainLive
import dev.railpal.domain.TrainStationStatus
import dev.railpal.domain.Trip
import dev.railpal.ui.MainActivity
import dev.railpal.ui.ResultRowMetrics
import dev.railpal.widget.RouteWidget
import dev.railpal.widget.WidgetRoute
import dev.railpal.widget.WidgetThemeColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class RidingWidgetAndLayoutTest {
    private val hsinchu = Station("1210", "新竹", "Hsinchu", 24.80161, 120.97165, "新竹市")
    private val zhunan = Station("1250", "竹南", "Zhunan", 24.68652, 120.88069, "苗栗縣")
    private val miaoli = Station("3160", "苗栗", "Miaoli", 24.57002, 120.82257, "苗栗縣")
    private val taichung = Station("3300", "臺中", "Taichung", 24.13678, 120.68501, "臺中市")
    private val changhua = Station("3360", "彰化", "Changhua", 24.08164, 120.53854, "彰化縣")
    private val huatan = Station("3370", "花壇", "Huatan", 24.02517, 120.53761, "彰化縣")

    private val stationsById = listOf(hsinchu, zhunan, miaoli, taichung, changhua, huatan).associateBy { it.id }

    private fun lateNightEmu3000(): Trip = Trip(
        trainNo = "285",
        typeName = "自強(3000)(EMU3000 型電車)",
        direction = 1,
        stops = listOf(
            StopTime("1210", TimeParser.parseHm("21:52"), TimeParser.parseHm("21:55")),
            StopTime("1250", TimeParser.parseHm("22:10"), TimeParser.parseHm("22:12")),
            StopTime("3160", TimeParser.parseHm("22:28"), TimeParser.parseHm("22:30")),
            StopTime("3300", TimeParser.parseHm("23:20"), TimeParser.parseHm("23:22")),
            StopTime("3360", TimeParser.parseHm("23:40"), TimeParser.parseHm("23:42")),
            StopTime("3370", TimeParser.parseHm("23:49"), TimeParser.parseHm("23:49")),
        ),
    )

    @Test fun ridingWidgetCardCalculatesMidnightRolloverDelayAndStops() {
        val trip = lateNightEmu3000()
        val session = RidingSession(
            trainNo = "285",
            typeName = trip.typeName,
            originStationId = "1210",
            alightingStationId = "3370", // 花壇 表定 23:49
            startedAtMs = 1_000L,
        )
        val live = TrainLive(
            trainNo = "285",
            delayMinutes = 20,
            stationId = "1250",
            stationName = "竹南",
            status = TrainStationStatus.DEPARTED,
            updatedAt = Instant.now(),
        )

        val card = RouteWidget.buildRidingCard(
            session = session,
            trip = trip,
            stationsById = stationsById,
            live = live,
            nowMin = TimeParser.parseHm("22:35"),
        )

        assertEquals("285", card.trainNo)
        assertEquals("自強3000", card.trainType)
        assertEquals(WidgetThemeColors.trainEmu3000, WidgetThemeColors.trainTypeColor(card.trainType))
        assertEquals("花壇", card.alightingStationName)
        assertEquals("23:49", card.scheduledArrival)
        assertEquals("00:09", card.estimatedArrival)
        assertTrue(card.isDelayed)
        assertEquals(20, card.delayMinutes)
        assertEquals("預計 00:09 抵 花壇", card.etaHeadline)
        assertEquals("預計 00:09", card.etaTimeLabel)
        assertEquals("抵 花壇", card.destLabel)
        assertEquals(4, card.remainingStops)
        assertEquals("苗栗", card.nextStopName)
        assertEquals("剩 4 站 · 下一站：苗栗", card.stopsSummary)
        assertEquals("剩 4 站", card.remainingStopsLabel)
        assertEquals("下一站：苗栗", card.nextStopLabel)
        assertEquals("目前：已離開 竹南 · 原表定 23:49", card.wideDetailText)

        // 改下車站為彰化（表定 23:40 + 20 分 = 00:00 跨午夜）→ 剩 3 站
        val changedSession = RidingTracker.changeAlightingStation(session, "3360")
        val updatedCard = RouteWidget.buildRidingCard(
            session = changedSession,
            trip = trip,
            stationsById = stationsById,
            live = live,
            nowMin = TimeParser.parseHm("22:35"),
        )
        assertEquals("彰化", updatedCard.alightingStationName)
        assertEquals("00:00", updatedCard.estimatedArrival)
        assertEquals("預計 00:00 抵 彰化", updatedCard.etaHeadline)
        assertEquals(3, updatedCard.remainingStops)
    }

    @Test fun ridingWidgetOnTimeAndEndsRestoringFavoriteRoutes() {
        val trip = lateNightEmu3000()
        val session = RidingSession("285", trip.displayTypeName, "1210", "3360", 1_000L)
        val onTimeLive = TrainLive("285", 0, "3300", "臺中", TrainStationStatus.DEPARTED, Instant.now())

        val card = RouteWidget.buildRidingCard(session, trip, stationsById, onTimeLive, TimeParser.parseHm("23:25"))
        assertFalse(card.isDelayed)
        assertEquals("23:40", card.estimatedArrival)
        assertEquals("預計 23:40 抵 彰化", card.etaHeadline)
        assertEquals("剩 1 站 · 下一站：彰化", card.stopsSummary)
        assertEquals("目前：已離開 臺中", card.wideDetailText)

        val favRoutes = listOf(
            WidgetRoute("1210", "3370", "新竹 → 花壇", "放假前一天", emptyList(), "今日已無班次"),
        )

        // 搭乘中：顯示搭乘卡片
        val ridingState = RouteWidget.resolveWidgetState(
            dayTypeLabel = "放假前一天",
            updated = "23:25",
            mock = false,
            error = null,
            routes = favRoutes,
            riding = card,
        )
        assertTrue(ridingState.isRiding)
        assertNotNull(ridingState.riding)
        assertTrue(ridingState.routes.isEmpty())

        // 結束搭乘（手動結束或到站自動結束後 riding = null）：立即恢復原本的最愛路線
        val restoredState = RouteWidget.resolveWidgetState(
            dayTypeLabel = "放假前一天",
            updated = "23:41",
            mock = false,
            error = null,
            routes = favRoutes,
            riding = null,
        )
        assertFalse(restoredState.isRiding)
        assertNull(restoredState.riding)
        assertEquals(1, restoredState.routes.size)
        assertEquals("新竹 → 花壇", restoredState.routes.first().title)
    }

    @Test fun ridingWidgetClickIntentOpensDetailScreenForTrain() {
        val target = RouteWidget.ridingDetailTarget("285")
        assertEquals("dev.railpal", target.packageName)
        assertEquals(MainActivity::class.java.name, target.className)
        assertEquals("285", target.extras[MainActivity.EXTRA_OPEN_RIDING_TRAIN])
        assertEquals(1, target.extras.size)
    }

    @Test fun resultRowMetricsPreventTimeWrappingAcrossFoldedAndTwoPaneWidths() {
        // Fold7 展開雙欄左欄常見寬度（360dp / 400dp）與極窄寬度（330dp）都保留足夠空間給「07:05 → 07:49」
        val ultraNarrow = ResultRowMetrics.forWidth(330f)
        assertTrue("330dp 剩餘時間欄寬應 ≥ 120dp", 330 - ultraNarrow.fixedColumnsWidthDp >= 120)
        assertTrue(ultraNarrow.timeSp <= 18)
        assertTrue(ultraNarrow.compactHeader)

        val foldLeftPane = ResultRowMetrics.forWidth(380f)
        assertTrue("380dp 剩餘時間欄寬應 ≥ 140dp", 380 - foldLeftPane.fixedColumnsWidthDp >= 140)
        assertTrue(foldLeftPane.timeSp <= 20)
        assertTrue(foldLeftPane.compactHeader)

        val regularPhone = ResultRowMetrics.forWidth(412f)
        assertTrue("412dp 剩餘時間欄寬應 ≥ 155dp", 412 - regularPhone.fixedColumnsWidthDp >= 155)
        assertFalse(regularPhone.compactHeader)
    }
}

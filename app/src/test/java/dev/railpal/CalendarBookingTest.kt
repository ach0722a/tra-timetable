package dev.railpal

import dev.railpal.data.db.FavoriteTrainEntity
import dev.railpal.domain.BoardingDetectionResult
import dev.railpal.domain.CalendarBookingParser
import dev.railpal.domain.CalendarTripResolution
import dev.railpal.domain.CalendarTripResolver
import dev.railpal.domain.CandidateSource
import dev.railpal.domain.FareClass
import dev.railpal.domain.LocationSample
import dev.railpal.domain.PendingBooking
import dev.railpal.domain.RawCalendarEvent
import dev.railpal.domain.RidingDetector
import dev.railpal.domain.Station
import dev.railpal.domain.StopTime
import dev.railpal.domain.TimeParser
import dev.railpal.domain.TrainLive
import dev.railpal.domain.TrainStationStatus
import dev.railpal.domain.Trip
import dev.railpal.ui.MainActivity
import dev.railpal.widget.RouteWidget
import dev.railpal.widget.WidgetRidingCard
import dev.railpal.widget.WidgetRoute
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

class CalendarBookingTest {
    private val taipei = Station("1000", "臺北", "Taipei", 25.04775, 121.51711, "臺北市")
    private val hsinchu = Station("1210", "新竹", "Hsinchu", 24.80157, 120.97157, "新竹市")
    private val zhunan = Station("1250", "竹南", "Zhunan", 24.68652, 120.88069, "苗栗縣")
    private val miaoli = Station("3160", "苗栗", "Miaoli", 24.57002, 120.82257, "苗栗縣")
    private val taichung = Station("3300", "臺中", "Taichung", 24.13678, 120.68501, "臺中市")
    private val changhua = Station("3360", "彰化", "Changhua", 24.08164, 120.53854, "彰化縣")
    private val huatan = Station("3370", "花壇", "Huatan", 24.02517, 120.53761, "彰化縣")
    private val stations = listOf(taipei, hsinchu, zhunan, miaoli, taichung, changhua, huatan)
    private val stationsById = stations.associateBy { it.id }
    private val zone = ZoneId.of("Asia/Taipei")

    private fun tripNorth(trainNo: String, typeName: String, depChanghua: String, arrHsinchu: String): Trip = Trip(
        trainNo = trainNo,
        typeName = typeName,
        direction = 0,
        stops = listOf(
            StopTime("3360", TimeParser.parseHm(depChanghua), TimeParser.parseHm(depChanghua)),
            StopTime("3300", TimeParser.parseHm(depChanghua) + 15, TimeParser.parseHm(depChanghua) + 17),
            StopTime("3160", TimeParser.parseHm(depChanghua) + 52, TimeParser.parseHm(depChanghua) + 54),
            StopTime("1250", TimeParser.parseHm(depChanghua) + 66, TimeParser.parseHm(depChanghua) + 68),
            StopTime("1210", TimeParser.parseHm(arrHsinchu), TimeParser.parseHm(arrHsinchu)),
        ),
    )

    @Test fun parsesStandardUnpaidPaidAndVariantTitles() {
        val today = LocalDate.of(2026, 12, 20)

        // 標準未付款範例（使用假訂票代碼）
        val unpaid = CalendarBookingParser.parseEvent(
            RawCalendarEvent("台鐵付款提醒：訂票代碼 1234567 未付款，01/03 彰化 - 新竹", 1_000L),
            stations,
            today,
        )
        assertNotNull(unpaid)
        assertEquals("1234567", unpaid!!.bookingCode)
        assertEquals(LocalDate.of(2027, 1, 3), unpaid.rideDate)
        assertEquals("3360", unpaid.origin.id)
        assertEquals("1210", unpaid.dest.id)
        assertTrue(unpaid.unpaid)

        // 已付款（無「未付款」字樣）
        val paidNoTag = CalendarBookingParser.parseEvent(
            RawCalendarEvent("台鐵付款提醒：訂票代碼 7654321，01/03 彰化 - 新竹", 2_000L),
            stations,
            today,
        )
        assertNotNull(paidNoTag)
        assertEquals("7654321", paidNoTag!!.bookingCode)
        assertFalse(paidNoTag.unpaid)

        // 明確標示已付款＋單數月日＋半形冒號逗號＋箭頭分隔＋臺字前綴
        val paidVariant = CalendarBookingParser.parseEvent(
            RawCalendarEvent("臺鐵付款提醒: 訂票代碼 2468101 已付款, 1/3 彰化 → 新竹", 3_000L),
            stations,
            today,
        )
        assertNotNull(paidVariant)
        assertEquals("2468101", paidVariant!!.bookingCode)
        assertEquals(LocalDate.of(2027, 1, 3), paidVariant.rideDate)
        assertFalse(paidVariant.unpaid)
    }

    @Test fun matchesTaiAndTaiVariantStationNames() {
        val today = LocalDate.of(2026, 12, 20)
        val e1 = CalendarBookingParser.parseEvent(
            RawCalendarEvent("台鐵付款提醒：訂票代碼 1112223 未付款，12/25 台北 - 台中", 1_000L),
            stations,
            today,
        )
        assertNotNull(e1)
        assertEquals("1000", e1!!.origin.id)
        assertEquals("臺北", e1.origin.name)
        assertEquals("3300", e1.dest.id)
        assertEquals("臺中", e1.dest.name)

        val e2 = CalendarBookingParser.parseEvent(
            RawCalendarEvent("台鐵付款提醒：訂票代碼 1112224 未付款，12/25 臺北 — 臺中", 1_000L),
            stations,
            today,
        )
        assertNotNull(e2)
        assertEquals("1000", e2!!.origin.id)
        assertEquals("3300", e2.dest.id)
    }

    @Test fun infersCrossYearDatesAndFiltersExpired() {
        // 12/20 掃 01/03 → 隔年 2027-01-03
        assertEquals(LocalDate.of(2027, 1, 3), CalendarBookingParser.inferRideDate(1, 3, LocalDate.of(2026, 12, 20)))
        // 12/31 掃 01/01 → 隔年 2027-01-01
        assertEquals(LocalDate.of(2027, 1, 1), CalendarBookingParser.inferRideDate(1, 1, LocalDate.of(2026, 12, 31)))
        // 01/02 掃 01/03 → 同年 2027-01-03
        assertEquals(LocalDate.of(2027, 1, 3), CalendarBookingParser.inferRideDate(1, 3, LocalDate.of(2027, 1, 2)))
        // 12/20 掃 12/25 → 同年 2026-12-25
        assertEquals(LocalDate.of(2026, 12, 25), CalendarBookingParser.inferRideDate(12, 25, LocalDate.of(2026, 12, 20)))
        // 12/20 掃 12/20（當天）→ 保留
        assertEquals(LocalDate.of(2026, 12, 20), CalendarBookingParser.inferRideDate(12, 20, LocalDate.of(2026, 12, 20)))

        // 過期乘車日自動濾除
        assertNull(CalendarBookingParser.inferRideDate(12, 19, LocalDate.of(2026, 12, 20)))
        assertNull(CalendarBookingParser.inferRideDate(12, 31, LocalDate.of(2027, 1, 2)))
        assertNull(CalendarBookingParser.inferRideDate(1, 1, LocalDate.of(2027, 1, 2)))
    }

    @Test fun ignoresNonTraEventsAndDeduplicatesSameBookingCode() {
        val today = LocalDate.of(2026, 12, 20)
        val events = listOf(
            RawCalendarEvent("牙醫回診 01/03 彰化 - 新竹", 100L),
            RawCalendarEvent("台鐵付款提醒：格式壞掉沒有日期", 200L),
            RawCalendarEvent("台鐵付款提醒：訂票代碼 5555555 未付款，01/03 不存在站 - 新竹", 300L),
            RawCalendarEvent("台鐵付款提醒：訂票代碼 6666666 未付款，12/18 彰化 - 新竹", 400L), // 已過期
            RawCalendarEvent("台鐵付款提醒：訂票代碼 1234567 未付款，01/03 彰化 - 新竹", 500L),
            RawCalendarEvent("台鐵付款提醒：訂票代碼 1234567 已付款，01/03 彰化 - 新竹", 600L), // 同代碼改為已付款
            RawCalendarEvent("台鐵付款提醒：訂票代碼 7654321 未付款，12/21 彰化 - 新竹", 700L),
        )
        val parsed = CalendarBookingParser.parseAll(events, stations, today)
        assertEquals(2, parsed.size)
        // 依乘車日由近到遠排序：12/21 在前，1/3 在後
        assertEquals("7654321", parsed[0].bookingCode)
        assertEquals(LocalDate.of(2026, 12, 21), parsed[0].rideDate)
        assertTrue(parsed[0].unpaid)

        assertEquals("1234567", parsed[1].bookingCode)
        assertEquals(LocalDate.of(2027, 1, 3), parsed[1].rideDate)
        assertFalse("同訂票代碼應優先反映已付款狀態", parsed[1].unpaid)
    }

    @Test fun resolvesThreeTierOrderStrictly() {
        val today = LocalDate.of(2026, 12, 20)
        val booking = CalendarBookingParser.parseEvent(
            RawCalendarEvent("台鐵付款提醒：訂票代碼 1234567 未付款，01/03 彰化 - 新竹", 1_000L),
            stations,
            today,
        )!!
        val t114 = tripNorth("114", "自強(3000)", "08:30", "09:46")
        val t122 = tripNorth("122", "自強", "11:10", "12:30")
        val dayTrips = listOf(t114, t122)
        val fares = mapOf(FareClass.EXPRESS to 260, FareClass.LOCAL to 167)

        val fav114 = FavoriteTrainEntity(1, "114", "自強3000", "3360", "彰化", "1210", "新竹", 0)
        val fav122 = FavoriteTrainEntity(2, "122", "自強", "3360", "彰化", "1210", "新竹", 1)
        val favNotRunning = FavoriteTrainEntity(3, "999", "普悠瑪", "3360", "彰化", "1210", "新竹", 2)

        // (a) 主人曾選過車次 → 最優先，即使有最愛車次也不覆蓋
        val tierA = CalendarTripResolver.resolve(booking, savedTrainNo = "122", favoriteTrains = listOf(fav114), tripsForDate = dayTrips, fareTable = fares)
        assertEquals(CalendarTripResolution.USER_SELECTED, tierA.resolution)
        assertEquals("122", tierA.trainNo)
        assertEquals(260, tierA.option?.fare)

        // (a 退回 b) 曾選過已停駛車次 → 優雅退回唯一符合的最愛車次
        val fallbackToB = CalendarTripResolver.resolve(booking, savedTrainNo = "888", favoriteTrains = listOf(fav114), tripsForDate = dayTrips, fareTable = fares)
        assertEquals(CalendarTripResolution.FAVORITE_AUTO, fallbackToB.resolution)
        assertEquals("114", fallbackToB.trainNo)

        // (b) 我的最愛車次剛好唯一 1 班在乘車日有行駛 → 自動採用
        val tierB = CalendarTripResolver.resolve(booking, savedTrainNo = null, favoriteTrains = listOf(fav114, favNotRunning), tripsForDate = dayTrips, fareTable = fares)
        assertEquals(CalendarTripResolution.FAVORITE_AUTO, tierB.resolution)
        assertEquals("114", tierB.trainNo)

        // (b 負例 1) 最愛車次當日未行駛 → 不誤選，落回待選車次
        val favNotRunningToday = CalendarTripResolver.resolve(booking, savedTrainNo = null, favoriteTrains = listOf(favNotRunning), tripsForDate = dayTrips, fareTable = fares)
        assertEquals(CalendarTripResolution.NEEDS_SELECTION, favNotRunningToday.resolution)
        assertNull(favNotRunningToday.option)

        // (b 負例 2) 多班最愛車次皆在當日行駛 → 不亂猜，落回待選車次
        val multipleFavs = CalendarTripResolver.resolve(booking, savedTrainNo = null, favoriteTrains = listOf(fav114, fav122), tripsForDate = dayTrips, fareTable = fares)
        assertEquals(CalendarTripResolution.NEEDS_SELECTION, multipleFavs.resolution)
        assertNull(multipleFavs.option)

        // (c) 無紀錄且無最愛 → 待選車次
        val tierC = CalendarTripResolver.resolve(booking, savedTrainNo = null, favoriteTrains = emptyList(), tripsForDate = dayTrips, fareTable = fares)
        assertEquals(CalendarTripResolution.NEEDS_SELECTION, tierC.resolution)
        assertNull(tierC.option)
    }

    @Test fun matchesPendingBookingsWithSevenDayExpiryAndPriorityOrder() {
        val today = LocalDate.of(2026, 12, 20)
        val booking = CalendarBookingParser.parseEvent(
            RawCalendarEvent("台鐵付款提醒：訂票代碼 1234567 未付款，01/03 彰化 - 新竹", 1_000L),
            stations,
            today,
        )!!
        val rideDate = booking.rideDate // 2027-01-03
        val t108 = tripNorth("108", "自強(3000)", "08:18", "09:29")
        val t116 = tripNorth("116", "自強(3000)", "11:36", "12:47")
        val t134 = tripNorth("134", "自強", "17:06", "18:29")
        val dayTrips = listOf(t108, t116, t134)
        val fav134 = FavoriteTrainEntity(1, "134", "自強", "3360", "彰化", "1210", "新竹", 0)
        val nowMs = 1_800_000_000_000L
        val oneDayMs = 24L * 60L * 60L * 1000L

        // 1. 單筆 7 天內有效待訂票 → 自動配對成功，不需詢問主人
        val singlePending = listOf(
            PendingBooking.of(rideDate, "3360", "1210", "108", nowMs - 2 * oneDayMs),
        )
        val resSingle = CalendarTripResolver.resolve(
            booking = booking,
            savedTrainNo = null,
            favoriteTrains = listOf(fav134),
            tripsForDate = dayTrips,
            pendingBookings = singlePending,
            nowMs = nowMs,
        )
        assertEquals(CalendarTripResolution.PENDING_SINGLE, resSingle.resolution)
        assertEquals("108", resSingle.trainNo)
        assertFalse(resSingle.inferredFromMultiplePending)

        // 2. 同天同起訖按過多班 → 取最後按（tappedAtMs 最新）的那班，並標記 inferredFromMultiplePending = true
        val multiPending = listOf(
            PendingBooking.of(rideDate, "3360", "1210", "108", nowMs - 3 * oneDayMs),
            PendingBooking.of(rideDate, "3360", "1210", "116", nowMs - 1 * oneDayMs),
        )
        val resMulti = CalendarTripResolver.resolve(
            booking = booking,
            savedTrainNo = null,
            favoriteTrains = listOf(fav134),
            tripsForDate = dayTrips,
            pendingBookings = multiPending,
            nowMs = nowMs,
        )
        assertEquals(CalendarTripResolution.PENDING_MULTIPLE, resMulti.resolution)
        assertEquals("116", resMulti.trainNo)
        assertTrue("多筆待訂票應標記需提示「認定 XXX 次，點此更改」", resMulti.inferredFromMultiplePending)

        // 同日期＋起訖＋車次重複按「訂票」時更新 tappedAtMs（反超 116 成為最後按的班次）
        val updatedPending = CalendarTripResolver.upsertPending(
            existing = multiPending,
            incoming = PendingBooking.of(rideDate, "3360", "1210", "108", nowMs - 1_000L),
            nowMs = nowMs,
        )
        assertEquals(2, updatedPending.size)
        val resAfterRetap = CalendarTripResolver.resolve(
            booking = booking,
            savedTrainNo = null,
            favoriteTrains = listOf(fav134),
            tripsForDate = dayTrips,
            pendingBookings = updatedPending,
            nowMs = nowMs,
        )
        assertEquals(CalendarTripResolution.PENDING_MULTIPLE, resAfterRetap.resolution)
        assertEquals("108", resAfterRetap.trainNo)

        // 3. 超過 7 天（7 × 24 小時）未對上的待訂票自動丟掉、不再參與配對
        val expiredPending = listOf(
            PendingBooking.of(rideDate, "3360", "1210", "108", nowMs - CalendarTripResolver.PENDING_BOOKING_TTL_MS - 1L),
        )
        assertTrue(CalendarTripResolver.pruneExpiredPending(expiredPending, nowMs).isEmpty())
        val resExpiredWithFav = CalendarTripResolver.resolve(
            booking = booking,
            savedTrainNo = null,
            favoriteTrains = listOf(fav134),
            tripsForDate = dayTrips,
            pendingBookings = expiredPending,
            nowMs = nowMs,
        )
        assertEquals("逾期待訂票應被丟棄並退回最愛車次", CalendarTripResolution.FAVORITE_AUTO, resExpiredWithFav.resolution)
        assertEquals("134", resExpiredWithFav.trainNo)

        val resExpiredNoFav = CalendarTripResolver.resolve(
            booking = booking,
            savedTrainNo = null,
            favoriteTrains = emptyList(),
            tripsForDate = dayTrips,
            pendingBookings = expiredPending,
            nowMs = nowMs,
        )
        assertEquals(CalendarTripResolution.NEEDS_SELECTION, resExpiredNoFav.resolution)

        // 4. 完整優先順序驗證：手動對訂票代碼選過車次 > 待訂票 > 我的最愛 > 待選車次
        val resManualWins = CalendarTripResolver.resolve(
            booking = booking,
            savedTrainNo = "134",
            favoriteTrains = listOf(fav134),
            tripsForDate = dayTrips,
            pendingBookings = multiPending,
            nowMs = nowMs,
        )
        assertEquals(CalendarTripResolution.USER_SELECTED, resManualWins.resolution)
        assertEquals("134", resManualWins.trainNo)
        assertFalse(resManualWins.inferredFromMultiplePending)
    }

    @Test fun widgetTimingPriorityMidnightEtaAndRidingCandidates() {
        val rideDate = LocalDate.of(2026, 12, 21)
        val booking = CalendarBookingParser.parseEvent(
            RawCalendarEvent("台鐵付款提醒：訂票代碼 1234567 未付款，12/21 彰化 - 新竹", 1_000L),
            stations,
            LocalDate.of(2026, 12, 16),
        )!!
        val lateNight = tripNorth("285", "自強(3000)", "22:30", "23:49")
        val resolved = CalendarTripResolver.resolve(booking, savedTrainNo = "285", favoriteTrains = emptyList(), tripsForDate = listOf(lateNight))
        assertTrue(resolved.isResolved)

        // 5 天前：不搶佔 Widget
        val fiveDaysBefore = ZonedDateTime.of(2026, 12, 16, 20, 0, 0, 0, zone)
        assertNull(CalendarTripResolver.selectForWidget(listOf(resolved), fiveDaysBefore))

        // 前一天 17:59：尚未到 18:00，不搶佔 Widget
        val eveBefore18 = ZonedDateTime.of(2026, 12, 20, 17, 59, 0, 0, zone)
        assertNull(CalendarTripResolver.selectForWidget(listOf(resolved), eveBefore18))

        // 前一天 18:00 起：優先顯示，標示「即將搭乘 · 明晚」
        val eveAt18 = ZonedDateTime.of(2026, 12, 20, 18, 0, 0, 0, zone)
        val eveSel = CalendarTripResolver.selectForWidget(listOf(resolved), eveAt18)
        assertNotNull(eveSel)
        assertEquals("即將搭乘 · 明晚", eveSel!!.badgeLabel)
        assertFalse(eveSel.isToday)

        // 乘車當天發車前：優先顯示，標示「即將搭乘 · 今日」
        val dayMorning = ZonedDateTime.of(2026, 12, 21, 9, 0, 0, 0, zone)
        val daySel = CalendarTripResolver.selectForWidget(listOf(resolved), dayMorning)
        assertNotNull(daySel)
        assertEquals("即將搭乘 · 今日", daySel!!.badgeLabel)
        assertTrue(daySel.isToday)

        // 加誤點 20 分後跨午夜預計抵達 00:09（原表定 23:49），23:55 仍在行駛中 → 仍顯示
        val dayLateRunning = ZonedDateTime.of(2026, 12, 21, 23, 55, 0, 0, zone)
        val delayedSel = CalendarTripResolver.selectForWidget(listOf(resolved), dayLateRunning, mapOf("285" to 20))
        assertNotNull(delayedSel)

        val live20 = TrainLive("285", 20, "3300", "臺中", TrainStationStatus.DEPARTED, Instant.now())
        val card = RouteWidget.buildBookingCard(delayedSel!!, live20)!!
        assertEquals("285", card.trainNo)
        assertEquals("自強3000", card.trainType)
        assertEquals("23:49", card.scheduledArr)
        assertEquals("00:09", card.estimatedArr)
        assertEquals("→ 預計 00:09", card.etaArrText)
        assertTrue(card.isDelayed)
        assertTrue(card.unpaid)

        // 點擊 Widget Intent 參數
        val target = RouteWidget.bookingDetailTarget(card)
        assertEquals("285", target.extras[MainActivity.EXTRA_OPEN_BOOKING_TRAIN])
        assertEquals("3360", target.extras[MainActivity.EXTRA_OPEN_BOOKING_ORIGIN])
        assertEquals("1210", target.extras[MainActivity.EXTRA_OPEN_BOOKING_DEST])
        assertEquals("2026-12-21", target.extras[MainActivity.EXTRA_OPEN_BOOKING_DATE])

        // Widget 優先序：搭乘中 > 預訂即將搭乘 > 最愛路線
        val favRoutes = listOf(WidgetRoute("1210", "3370", "新竹 → 花壇", "上班日", emptyList()))
        val ridingCard = WidgetRidingCard("285", "自強3000", "1210", "新竹", "23:49", "00:09", 20, 3, "苗栗", "臺中")

        val stateRiding = RouteWidget.resolveWidgetState("上班日", "22:40", false, null, favRoutes, riding = ridingCard, upcomingBooking = card)
        assertTrue(stateRiding.isRiding)
        assertFalse(stateRiding.hasUpcomingBooking)

        val stateBooking = RouteWidget.resolveWidgetState("上班日", "22:00", false, null, favRoutes, riding = null, upcomingBooking = card)
        assertFalse(stateBooking.isRiding)
        assertTrue(stateBooking.hasUpcomingBooking)
        assertEquals("1234567", stateBooking.upcomingBooking?.bookingCode)

        val stateRoutes = RouteWidget.resolveWidgetState("上班日", "10:00", false, null, favRoutes, riding = null, upcomingBooking = null)
        assertFalse(stateRoutes.isRiding)
        assertFalse(stateRoutes.hasUpcomingBooking)
        assertEquals(1, stateRoutes.routes.size)

        // 乘車當天納入上車偵測最高優先候選；非乘車日不納入
        assertTrue(CalendarTripResolver.ridingCandidatesForDate(listOf(resolved), LocalDate.of(2026, 12, 20)).isEmpty())
        val ridingCands = CalendarTripResolver.ridingCandidatesForDate(listOf(resolved), rideDate)
        assertEquals(1, ridingCands.size)
        assertEquals(CandidateSource.CALENDAR_BOOKING, ridingCands.first().source)
        assertEquals("3360", ridingCands.first().originStationId)
        assertEquals("1210", ridingCands.first().searchDestId)

        // 驗證 RidingDetector 能以預訂候選車次自動確認上車並帶出正確下車站（新竹 1210）
        val samples = listOf(
            LocationSample(24.08164, 120.53854, 0L),
            LocationSample(24.13678, 120.68501, 10 * 60_000L), // 彰化 → 臺中，約 96 km/h
        )
        val liveAtOrigin = mapOf(
            "285" to TrainLive("285", 0, "3360", "彰化", TrainStationStatus.DEPARTED, Instant.now()),
        )
        val detected = RidingDetector.detectBoarding(
            candidates = ridingCands,
            samples = samples,
            stationsById = stationsById,
            live = liveAtOrigin,
            nowMin = TimeParser.parseHm("22:35"),
        )
        assertTrue("預期預訂班次自動偵測上車成功，實際=$detected", detected is BoardingDetectionResult.Confirmed)
        assertEquals("1210", (detected as BoardingDetectionResult.Confirmed).alightingStationId)
    }

    @Test fun manifestDeclaresReadCalendarPermission() {
        val candidates = listOf(
            File("src/main/AndroidManifest.xml"),
            File("app/src/main/AndroidManifest.xml"),
        )
        val manifest = candidates.firstOrNull { it.exists() }
            ?: error("找不到 AndroidManifest.xml")
        val xml = manifest.readText(Charsets.UTF_8)
        assertTrue(
            "Manifest 必須宣告 READ_CALENDAR 權限",
            xml.contains("""<uses-permission android:name="android.permission.READ_CALENDAR" />"""),
        )
    }
}

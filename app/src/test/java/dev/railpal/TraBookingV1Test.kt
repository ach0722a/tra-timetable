package dev.railpal

import dev.railpal.data.AppSettings
import dev.railpal.data.LiveSnapshot
import dev.railpal.data.tdx.TdxCallCounter
import dev.railpal.domain.CalendarBookingParser
import dev.railpal.domain.CandidateSource
import dev.railpal.domain.RawCalendarEvent
import dev.railpal.domain.Station
import dev.railpal.domain.StopTime
import dev.railpal.domain.TimeParser
import dev.railpal.domain.TraBookingV1Parser
import dev.railpal.domain.TrainLive
import dev.railpal.domain.TrainStationStatus
import dev.railpal.domain.Trip
import dev.railpal.ui.MainActivity
import dev.railpal.widget.RouteWidget
import dev.railpal.widget.WidgetBookingCard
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
import java.time.LocalDateTime

class TraBookingV1Test {
    private val taipei = Station("1000", "臺北", "Taipei", 25.04775, 121.51711, "臺北市")
    private val hsinchu = Station("1210", "新竹", "Hsinchu", 24.80157, 120.97157, "新竹市")
    private val taichung = Station("3300", "臺中", "Taichung", 24.13678, 120.68501, "臺中市")
    private val changhua = Station("3360", "彰化", "Changhua", 24.08164, 120.53854, "彰化縣")
    private val huatan = Station("3370", "花壇", "Huatan", 24.02517, 120.53761, "彰化縣")
    private val stations = listOf(taipei, hsinchu, taichung, changhua, huatan)

    private val sampleTransferDesc = """
        TRA_BOOKING_V1
        {"version":1,"status":"paid","booking_code":"1234567","date":"2027-01-03","legs":[{"train_type":"區間","train_no":"2224","from":"花壇","to":"彰化","depart":"15:50","arrive":"15:58","reserved":false,"seat":null},{"train_type":"自強","train_no":"126","from":"彰化","to":"新竹","depart":"16:07","arrive":"17:37","reserved":true,"seat":"4車42號"}]}
    """.trimIndent()

    @Test
    fun parsesNormalSingleLegWithSeat() {
        val desc = """
            TRA_BOOKING_V1
            {"version":1,"status":"paid","booking_code":"7654321","date":"2027-01-03","legs":[{"train_type":"自強(3000)","train_no":"114","from":"彰化","to":"新竹","depart":"08:30","arrive":"09:46","reserved":true,"seat":"3車18號"}]}
        """.trimIndent()

        val parsed = TraBookingV1Parser.parse(desc)
        assertNotNull(parsed)
        parsed!!
        assertEquals(1, parsed.version)
        assertEquals("paid", parsed.status)
        assertEquals("7654321", parsed.bookingCode)
        assertEquals(LocalDate.of(2027, 1, 3), parsed.date)
        assertFalse(parsed.isTransfer)
        assertEquals(1, parsed.legs.size)
        assertTrue(parsed.transfers.isEmpty())
        assertEquals("彰化 → 新竹", parsed.routeTitle)

        val leg = parsed.legs.first()
        assertEquals("自強3000", leg.trainType)
        assertEquals("114", leg.trainNo)
        assertEquals("08:30", leg.departTimeText)
        assertEquals("09:46", leg.arriveTimeText)
        assertEquals(LocalDateTime.of(2027, 1, 3, 8, 30), parsed.departDateTime)
        assertEquals(LocalDateTime.of(2027, 1, 3, 9, 46), parsed.arriveDateTime)
        assertTrue(leg.reserved)
        assertEquals("3車18號", leg.seat)
    }

    @Test
    fun parsesMultiLegTransferAndComputesWaitMinutes() {
        val parsed = TraBookingV1Parser.parse(sampleTransferDesc)
        assertNotNull(parsed)
        parsed!!
        assertEquals("1234567", parsed.bookingCode)
        assertEquals(LocalDate.of(2027, 1, 3), parsed.date)
        assertTrue(parsed.isTransfer)
        assertEquals(2, parsed.legs.size)
        assertEquals("花壇 → 新竹", parsed.routeTitle)
        assertEquals(LocalDateTime.of(2027, 1, 3, 15, 50), parsed.departDateTime)
        assertEquals(LocalDateTime.of(2027, 1, 3, 17, 37), parsed.arriveDateTime)

        // 第一段：花壇→彰化 區間2224（非對號、無座位）
        val leg1 = parsed.legs[0]
        assertEquals("區間", leg1.trainType)
        assertEquals("2224", leg1.trainNo)
        assertEquals("花壇", leg1.from)
        assertEquals("彰化", leg1.to)
        assertFalse(leg1.reserved)
        assertNull("seat 為 null 時不得產生座位文字", leg1.seat)

        // 第二段：彰化→新竹 自強126（對號、4車42號）
        val leg2 = parsed.legs[1]
        assertEquals("自強", leg2.trainType)
        assertEquals("126", leg2.trainNo)
        assertEquals("彰化", leg2.from)
        assertEquals("新竹", leg2.to)
        assertTrue(leg2.reserved)
        assertEquals("4車42號", leg2.seat)

        // 轉乘等待：15:58 -> 16:07 = 9 分鐘，轉乘站彰化
        assertEquals(1, parsed.transfers.size)
        assertEquals("彰化", parsed.transfers[0].stationName)
        assertEquals(9, parsed.transfers[0].waitMinutes)
        assertEquals("彰化轉乘 · 等 9 分", parsed.transfers[0].summaryText)

        // 點擊卡片預設開啟主要對號段（自強 126）
        assertEquals("126", parsed.primaryDetailLeg.trainNo)
    }

    @Test
    fun omitsSeatWhenNullOrBlankInParsedAndWidgetCard() {
        val desc = """
            TRA_BOOKING_V1
            {"version":1,"status":"paid","booking_code":"1234567","date":"2027-01-03","legs":[{"train_type":"區間","train_no":"2224","from":"花壇","to":"彰化","depart":"15:50","arrive":"15:58","reserved":false,"seat":null},{"train_type":"區間快","train_no":"2022","from":"彰化","to":"新竹","depart":"16:07","arrive":"17:30","reserved":false,"seat":"   "}]}
        """.trimIndent()
        val parsed = TraBookingV1Parser.parse(desc)!!
        assertNull(parsed.legs[0].seat)
        assertNull(parsed.legs[1].seat)

        val card = RouteWidget.buildPaidBookingCard(
            booking = parsed,
            now = LocalDateTime.of(2027, 1, 3, 14, 0),
            live = null,
            stations = stations,
        )
        assertNull(card.legs[0].seat)
        assertNull(card.legs[1].seat)
        assertEquals("2224", card.detailTrainNo) // 無對號段時開啟第一段
    }

    @Test
    fun handlesCrossMidnightSingleAndTransferTrips() {
        // 單段跨午夜：23:40 -> 00:25
        val singleNight = """
            TRA_BOOKING_V1
            {"version":1,"status":"paid","booking_code":"1234567","date":"2027-01-03","legs":[{"train_type":"區間","train_no":"2298","from":"花壇","to":"臺中","depart":"23:40","arrive":"00:25","reserved":false,"seat":null}]}
        """.trimIndent()
        val parsedSingle = TraBookingV1Parser.parse(singleNight)!!
        assertEquals(LocalDateTime.of(2027, 1, 3, 23, 40), parsedSingle.departDateTime)
        assertEquals(LocalDateTime.of(2027, 1, 4, 0, 25), parsedSingle.arriveDateTime)

        // 轉乘跨午夜：第一段 23:40->23:55，第二段 00:08->01:15（轉乘等 13 分）
        val transferNight = """
            TRA_BOOKING_V1
            {"version":1,"status":"paid","booking_code":"7654321","date":"2027-01-03","legs":[{"train_type":"區間","train_no":"2298","from":"花壇","to":"彰化","depart":"23:40","arrive":"23:55","reserved":false,"seat":null},{"train_type":"自強","train_no":"168","from":"彰化","to":"新竹","depart":"00:08","arrive":"01:15","reserved":true,"seat":"2車10號"}]}
        """.trimIndent()
        val parsedTransfer = TraBookingV1Parser.parse(transferNight)!!
        assertEquals(LocalDateTime.of(2027, 1, 3, 23, 40), parsedTransfer.departDateTime)
        assertEquals(LocalDateTime.of(2027, 1, 3, 23, 55), parsedTransfer.legs[0].arriveDateTime)
        assertEquals(LocalDateTime.of(2027, 1, 4, 0, 8), parsedTransfer.legs[1].departDateTime)
        assertEquals(LocalDateTime.of(2027, 1, 4, 1, 15), parsedTransfer.arriveDateTime)
        assertEquals(13, parsedTransfer.transfers.first().waitMinutes)
    }

    @Test
    fun toleratesCrLfBlankLinesAndGoogleCalendarHtmlTags() {
        val htmlWrapped =
            "<p>TRA_BOOKING_V1</p><br><br>\r\n" +
                "<div>{&quot;version&quot;:1,&quot;status&quot;:&quot;paid&quot;,&quot;booking_code&quot;:&quot;1234567&quot;,&quot;date&quot;:&quot;2027-01-03&quot;,&quot;legs&quot;:[{&quot;train_type&quot;:&quot;自強&quot;,&quot;train_no&quot;:&quot;126&quot;,&quot;from&quot;:&quot;彰化&quot;,&quot;to&quot;:&quot;新竹&quot;,&quot;depart&quot;:&quot;16:07&quot;,&quot;arrive&quot;:&quot;17:37&quot;,&quot;reserved&quot;:true,&quot;seat&quot;:&quot;4車42號&quot;}]}</div>" +
                "<br>備註：提早 10 分鐘到站"
        val parsed = TraBookingV1Parser.parse(htmlWrapped)
        assertNotNull("應容錯 HTML tag、HTML entities、CRLF 與多餘空行", parsed)
        assertEquals("1234567", parsed!!.bookingCode)
        assertEquals("4車42號", parsed.legs.first().seat)
    }

    @Test
    fun safelyReturnsNullOnBrokenJsonMissingFieldsOrNoMarker() {
        // 沒有 TRA_BOOKING_V1 標記
        assertNull(TraBookingV1Parser.parse(null))
        assertNull(TraBookingV1Parser.parse(""))
        assertNull(TraBookingV1Parser.parse("牙醫回診 15:50 彰化診所"))
        assertNull(
            TraBookingV1Parser.parse(
                """{"version":1,"status":"paid","booking_code":"1234567","date":"2027-01-03","legs":[{"train_type":"自強","train_no":"126","from":"彰化","to":"新竹","depart":"16:07","arrive":"17:37","reserved":true,"seat":"4車42號"}]}""",
            ),
        )

        // JSON 損壞
        assertNull(TraBookingV1Parser.parse("TRA_BOOKING_V1\n{not valid json"))
        assertNull(TraBookingV1Parser.parse("TRA_BOOKING_V1\n"))

        // version != 1
        assertNull(
            TraBookingV1Parser.parse(
                """TRA_BOOKING_V1
                {"version":2,"status":"paid","booking_code":"1234567","date":"2027-01-03","legs":[{"train_type":"自強","train_no":"126","from":"彰化","to":"新竹","depart":"16:07","arrive":"17:37","reserved":true,"seat":null}]}""",
            ),
        )

        // legs 為空
        assertNull(
            TraBookingV1Parser.parse(
                """TRA_BOOKING_V1
                {"version":1,"status":"paid","booking_code":"1234567","date":"2027-01-03","legs":[]}""",
            ),
        )

        // 缺少必要欄位（缺 booking_code / date / train_no / arrive）
        assertNull(
            TraBookingV1Parser.parse(
                """TRA_BOOKING_V1
                {"version":1,"status":"paid","date":"2027-01-03","legs":[{"train_type":"自強","train_no":"126","from":"彰化","to":"新竹","depart":"16:07","arrive":"17:37"}]}""",
            ),
        )
        assertNull(
            TraBookingV1Parser.parse(
                """TRA_BOOKING_V1
                {"version":1,"status":"paid","booking_code":"1234567","legs":[{"train_type":"自強","train_no":"126","from":"彰化","to":"新竹","depart":"16:07","arrive":"17:37"}]}""",
            ),
        )
        assertNull(
            TraBookingV1Parser.parse(
                """TRA_BOOKING_V1
                {"version":1,"status":"paid","booking_code":"1234567","date":"2027-01-03","legs":[{"train_type":"自強","from":"彰化","to":"新竹","depart":"16:07","arrive":"17:37"}]}""",
            ),
        )
        assertNull(
            TraBookingV1Parser.parse(
                """TRA_BOOKING_V1
                {"version":1,"status":"paid","booking_code":"1234567","date":"2027-01-03","legs":[{"train_type":"自強","train_no":"126","from":"彰化","to":"新竹","depart":"16:07"}]}""",
            ),
        )

        // 非 paid 狀態
        assertNull(
            TraBookingV1Parser.parse(
                """TRA_BOOKING_V1
                {"version":1,"status":"cancelled","booking_code":"1234567","date":"2027-01-03","legs":[{"train_type":"自強","train_no":"126","from":"彰化","to":"新竹","depart":"16:07","arrive":"17:37"}]}""",
            ),
        )
    }

    @Test
    fun enforcesWidgetWindowAndFormatsCountdown() {
        val booking = TraBookingV1Parser.parse(sampleTransferDesc)!! // 2027-01-03 15:50 ~ 17:37

        // 出發前 24 小時又 1 分鐘：尚未進入視窗 → null
        assertNull(
            TraBookingV1Parser.selectActiveBooking(
                listOf(booking),
                LocalDateTime.of(2027, 1, 2, 15, 49),
            ),
        )

        // 出發前剛好 24 小時：進入視窗 → 顯示「明天 15:50」
        val atMinus24h = LocalDateTime.of(2027, 1, 2, 15, 50)
        assertEquals(booking, TraBookingV1Parser.selectActiveBooking(listOf(booking), atMinus24h))
        assertEquals("明天 15:50", TraBookingV1Parser.formatCountdown(booking, atMinus24h))

        // 出發前 3 小時 20 分
        assertEquals(
            "3 小時 20 分後出發",
            TraBookingV1Parser.formatCountdown(booking, LocalDateTime.of(2027, 1, 3, 12, 30)),
        )

        // 出發前 45 分鐘
        assertEquals(
            "45 分鐘後出發",
            TraBookingV1Parser.formatCountdown(booking, LocalDateTime.of(2027, 1, 3, 15, 5)),
        )

        // 出發前 3 分鐘
        assertEquals(
            "即將發車",
            TraBookingV1Parser.formatCountdown(booking, LocalDateTime.of(2027, 1, 3, 15, 47)),
        )

        // 行駛中
        assertEquals(
            "行駛中",
            TraBookingV1Parser.formatCountdown(booking, LocalDateTime.of(2027, 1, 3, 16, 20)),
        )

        // 抵達後 30 分鐘內：仍在視窗內，顯示「已抵達」
        val atPlus30m = LocalDateTime.of(2027, 1, 3, 18, 7)
        assertEquals(booking, TraBookingV1Parser.selectActiveBooking(listOf(booking), atPlus30m))
        assertEquals("已抵達", TraBookingV1Parser.formatCountdown(booking, atPlus30m))

        // 抵達後 31 分鐘：已過期 → null，自動退回最愛路線
        assertNull(
            TraBookingV1Parser.selectActiveBooking(
                listOf(booking),
                LocalDateTime.of(2027, 1, 3, 18, 8),
            ),
        )
    }

    @Test
    fun selectsClosestDepartureWhenMultipleBookingsAreActive() {
        val bookingMorning = TraBookingV1Parser.parse(
            """TRA_BOOKING_V1
            {"version":1,"status":"paid","booking_code":"1111111","date":"2027-01-03","legs":[{"train_type":"自強","train_no":"114","from":"彰化","to":"新竹","depart":"09:00","arrive":"10:15","reserved":true,"seat":"1車1號"}]}""",
        )!!
        val bookingAfternoon = TraBookingV1Parser.parse(sampleTransferDesc)!! // 15:50 ~ 17:37
        val bookingEvening = TraBookingV1Parser.parse(
            """TRA_BOOKING_V1
            {"version":1,"status":"paid","booking_code":"7654321","date":"2027-01-03","legs":[{"train_type":"自強3000","train_no":"146","from":"新竹","to":"花壇","depart":"20:00","arrive":"21:25","reserved":true,"seat":"5車12號"}]}""",
        )!!

        val all = listOf(bookingEvening, bookingAfternoon, bookingMorning)

        // 08:00：兩筆皆尚未出發，選最接近出發的 09:00
        assertEquals(
            "1111111",
            TraBookingV1Parser.selectActiveBooking(all, LocalDateTime.of(2027, 1, 3, 8, 0))?.bookingCode,
        )

        // 09:30：09:00 班次已出發未抵達（行駛中），優先於 15:50 尚未出發班次
        assertEquals(
            "1111111",
            TraBookingV1Parser.selectActiveBooking(all, LocalDateTime.of(2027, 1, 3, 9, 30))?.bookingCode,
        )

        // 10:25：09:00 班次已抵達（30m 緩衝內），15:50 尚未出發在 24h 內 → 尚未出發優先於已抵達
        assertEquals(
            "1234567",
            TraBookingV1Parser.selectActiveBooking(all, LocalDateTime.of(2027, 1, 3, 10, 25))?.bookingCode,
        )

        // 16:10：15:50 班次行駛中，優先於 20:00 班次
        assertEquals(
            "1234567",
            TraBookingV1Parser.selectActiveBooking(all, LocalDateTime.of(2027, 1, 3, 16, 10))?.bookingCode,
        )

        // 18:10：15:50 班次已過期（> 18:07），自動切到 20:00 班次
        assertEquals(
            "7654321",
            TraBookingV1Parser.selectActiveBooking(all, LocalDateTime.of(2027, 1, 3, 18, 10))?.bookingCode,
        )
    }

    @Test
    fun deduplicatesLegacyRemindersWithPaidBookingPriority() {
        val today = LocalDate.of(2026, 12, 20)
        val paidTransfer = TraBookingV1Parser.parse(sampleTransferDesc)!! // 1234567, 2027-01-03, 花壇->新竹
        val paidTaipei = TraBookingV1Parser.parse(
            """TRA_BOOKING_V1
            {"version":1,"status":"paid","booking_code":"2222222","date":"2027-01-05","legs":[{"train_type":"自強","train_no":"118","from":"台北站","to":"台中站","depart":"10:00","arrive":"12:00","reserved":true,"seat":"2車5號"}]}""",
        )!!

        val legacySameCode = CalendarBookingParser.parseEvent(
            RawCalendarEvent("台鐵付款提醒：訂票代碼 1234567 未付款，01/03 彰化 - 新竹", 1_000L),
            stations,
            today,
        )!!
        val legacySameDateRouteTaiNorm = CalendarBookingParser.parseEvent(
            RawCalendarEvent("台鐵付款提醒：訂票代碼 9999999 已付款，01/05 臺北 - 臺中", 2_000L),
            stations,
            today,
        )!!
        val legacyDistinctFallback = CalendarBookingParser.parseEvent(
            RawCalendarEvent("台鐵付款提醒：訂票代碼 8888888 未付款，01/08 彰化 - 新竹", 3_000L),
            stations,
            today,
        )!!

        val remaining = TraBookingV1Parser.deduplicateLegacyReminders(
            paidBookings = listOf(paidTransfer, paidTaipei),
            legacyReminders = listOf(legacySameCode, legacySameDateRouteTaiNorm, legacyDistinctFallback),
        )
        assertEquals(1, remaining.size)
        assertEquals("8888888", remaining.first().bookingCode)
    }

    @Test
    fun integratesDelayWidgetPriorityAutoBoardingAndZeroExtraTdxCalls() {
        // 1. 設定開關預設關閉
        assertFalse("顯示行事曆訂票開關預設必須關閉", AppSettings().calendarSyncEnabled)

        // 2. 合併現有 LiveSnapshot 誤點，不增加任何 TDX 呼叫
        TdxCallCounter.reset()
        val parsed = TraBookingV1Parser.parse(sampleTransferDesc)!!
        val live = LiveSnapshot(
            trains = mapOf(
                "126" to TrainLive("126", 8, "3360", "彰化", TrainStationStatus.DEPARTED, Instant.now()),
            ),
            fetchedAt = System.currentTimeMillis(),
            error = null,
        )
        val paidCard = RouteWidget.buildPaidBookingCard(
            booking = parsed,
            now = LocalDateTime.of(2027, 1, 3, 14, 30),
            live = live,
            stations = stations,
        )
        assertEquals("建立已付款訂票 Widget 卡片絕不可增加 TDX API 呼叫", 0, TdxCallCounter.total())
        assertEquals("1 小時 20 分後出發", paidCard.countdownText)
        assertEquals("1/3（週日）", paidCard.dateLabel)
        assertFalse(paidCard.legs[0].isDelayed)
        assertNull(paidCard.legs[0].seat)
        assertTrue(paidCard.legs[1].isDelayed)
        assertEquals(8, paidCard.legs[1].delayMinutes)
        assertEquals("17:45", paidCard.legs[1].estimatedArr)
        assertEquals("4車42號", paidCard.legs[1].seat)
        assertEquals(listOf("彰化轉乘 · 等 9 分"), paidCard.transferSummaries)

        // 點擊卡片開啟對應班次詳情（主要對號段 自強 126）
        val target = RouteWidget.paidBookingDetailTarget(paidCard)
        assertEquals("126", target.extras[MainActivity.EXTRA_OPEN_BOOKING_TRAIN])
        assertEquals("3360", target.extras[MainActivity.EXTRA_OPEN_BOOKING_ORIGIN])
        assertEquals("1210", target.extras[MainActivity.EXTRA_OPEN_BOOKING_DEST])
        assertEquals("2027-01-03", target.extras[MainActivity.EXTRA_OPEN_BOOKING_DATE])

        // 3. Widget 嚴格優先序：搭乘中 > 已付款訂票 > 付款提醒備援 > 最愛路線
        val ridingCard = WidgetRidingCard("126", "自強", "1210", "新竹", "17:37", "17:45", 8, 3, "苗栗", "彰化")
        val legacyCard = WidgetBookingCard(
            "8888888", LocalDate.of(2027, 1, 3), "即將搭乘 · 今日",
            "3360", "彰化", "1210", "新竹", "126", "自強", "16:07", "17:37", "17:45", 8, unpaid = true,
        )
        val favRoutes = listOf(WidgetRoute("1210", "3370", "新竹 → 花壇", "上班日", emptyList()))

        val s1 = RouteWidget.resolveWidgetState("假日", "15:00", false, null, favRoutes, riding = ridingCard, upcomingBooking = legacyCard, paidBooking = paidCard)
        assertTrue(s1.isRiding)
        assertFalse(s1.hasPaidBooking)
        assertFalse(s1.hasUpcomingBooking)

        val s2 = RouteWidget.resolveWidgetState("假日", "15:00", false, null, favRoutes, riding = null, upcomingBooking = legacyCard, paidBooking = paidCard)
        assertFalse(s2.isRiding)
        assertTrue(s2.hasPaidBooking)
        assertFalse(s2.hasUpcomingBooking)
        assertEquals("1234567", s2.paidBooking?.bookingCode)

        val s3 = RouteWidget.resolveWidgetState("假日", "15:00", false, null, favRoutes, riding = null, upcomingBooking = legacyCard, paidBooking = null)
        assertFalse(s3.hasPaidBooking)
        assertTrue(s3.hasUpcomingBooking)

        val s4 = RouteWidget.resolveWidgetState("假日", "15:00", false, null, favRoutes, riding = null, upcomingBooking = null, paidBooking = null)
        assertEquals(1, s4.routes.size)

        // 4. 當日自動將 TRA_BOOKING_V1 第一段車次納入上車偵測候選清單
        val trip2224 = Trip(
            trainNo = "2224",
            typeName = "區間",
            direction = 0,
            stops = listOf(
                StopTime("3370", TimeParser.parseHm("15:50"), TimeParser.parseHm("15:50")),
                StopTime("3360", TimeParser.parseHm("15:58"), TimeParser.parseHm("15:58")),
            ),
        )
        assertTrue(
            TraBookingV1Parser.ridingCandidatesForDate(listOf(parsed), LocalDate.of(2027, 1, 2), stations, listOf(trip2224)).isEmpty(),
        )
        val cands = TraBookingV1Parser.ridingCandidatesForDate(listOf(parsed), LocalDate.of(2027, 1, 3), stations, listOf(trip2224))
        assertEquals(1, cands.size)
        assertEquals("2224", cands.first().trip.trainNo)
        assertEquals("3370", cands.first().originStationId)
        assertEquals("3360", cands.first().searchDestId)
        assertEquals(CandidateSource.CALENDAR_BOOKING, cands.first().source)
    }

    @Test
    fun calendarParserAndScannerNeverWriteLogcat() {
        val roots = listOf(File("src/main/java/dev/railpal"), File("app/src/main/java/dev/railpal"))
        val base = roots.firstOrNull { it.exists() } ?: error("找不到主程式目錄")
        val sensitiveFiles = listOf(
            File(base, "domain/TraBookingV1Parser.kt"),
            File(base, "data/CalendarBookingScanner.kt"),
            File(base, "data/CalendarChangeObserver.kt"),
        )
        for (f in sensitiveFiles) {
            assertTrue("找不到 ${f.path}", f.exists())
            val src = f.readText(Charsets.UTF_8)
            assertFalse("${f.name} 絕不可使用 android.util.Log 輸出行事曆內容", src.contains("android.util.Log"))
            assertFalse("${f.name} 絕不可呼叫 Log.*", Regex("""\bLog\.[vdiwe]\s*\(""").containsMatchIn(src))
        }
    }
}

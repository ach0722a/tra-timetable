package dev.railpal.domain

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit
import kotlin.math.abs

/**
 * `TRA_BOOKING_V1` 單段乘車資訊（純記憶體模型，絕不上傳或寫 log）。
 */
data class PaidCalendarLeg(
    val trainType: String,
    val rawTrainType: String,
    val trainNo: String,
    val from: String,
    val to: String,
    val departTimeText: String,
    val arriveTimeText: String,
    val departDateTime: LocalDateTime,
    val arriveDateTime: LocalDateTime,
    val reserved: Boolean,
    val seat: String?,
)

/**
 * 多段轉乘中相鄰兩段之間的轉乘站與等待時間。
 */
data class TransferWait(
    val stationName: String,
    val waitMinutes: Int,
) {
    val summaryText: String get() = "${stationName}轉乘 · 等 $waitMinutes 分"
}

/**
 * 由行事曆事件說明（`TRA_BOOKING_V1`）解析出的已付款台鐵訂票（純記憶體模型）。
 */
data class PaidCalendarBooking(
    val version: Int,
    val status: String,
    val bookingCode: String,
    val date: LocalDate,
    val legs: List<PaidCalendarLeg>,
    val departDateTime: LocalDateTime,
    val arriveDateTime: LocalDateTime,
    val transfers: List<TransferWait>,
) {
    val originName: String get() = legs.first().from
    val destName: String get() = legs.last().to
    val routeTitle: String get() = "$originName → $destName"
    val isTransfer: Boolean get() = legs.size > 1

    /** 點擊卡片開啟班次詳情時對應的主要段（優先對號段，否則第一段）。 */
    val primaryDetailLeg: PaidCalendarLeg
        get() = legs.firstOrNull { it.reserved } ?: legs.first()
}

@Serializable
private data class TraBookingV1Payload(
    val version: Int? = null,
    val status: String? = null,
    @SerialName("booking_code") val bookingCode: String? = null,
    val date: String? = null,
    val legs: List<TraBookingV1LegPayload>? = null,
)

@Serializable
private data class TraBookingV1LegPayload(
    @SerialName("train_type") val trainType: String? = null,
    @SerialName("train_no") val trainNo: String? = null,
    val from: String? = null,
    val to: String? = null,
    val depart: String? = null,
    val arrive: String? = null,
    val reserved: Boolean = false,
    val seat: String? = null,
)

/**
 * `TRA_BOOKING_V1` 行事曆已付款訂票純 Kotlin 解析器與選取引擎（無 Android 依賴、絕不輸出任何 log）。
 *
 * 格式：
 * 第一行固定 `TRA_BOOKING_V1`，後續為一行 JSON（自動容錯 `\r\n`、多餘空行、與 Google Calendar 偶爾包入的 HTML tag）。
 * JSON 損壞、缺少必要欄位、`legs` 為空、`version != 1`、非已付款或不含標記時一律安全回傳 `null`。
 */
object TraBookingV1Parser {
    const val MARKER = "TRA_BOOKING_V1"
    const val SUPPORTED_VERSION = 1
    const val WIDGET_LEAD_HOURS = 24L
    const val WIDGET_TRAIL_MINUTES = 30L

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = false
    }

    private val hmRegex = Regex("""^\s*(\d{1,2}):(\d{2})\s*$""")
    private val lineBreakTagRegex = Regex("""(?i)<\s*(?:br\s*/?|/p|/div|/li|/tr)\s*>""")
    private val htmlTagRegex = Regex("""<[^>]+>""")

    /**
     * 解析單筆行事曆事件的 `DESCRIPTION`；格式不符、JSON 損壞或缺少必要欄位時安全回傳 `null`。
     */
    fun parse(description: String?): PaidCalendarBooking? {
        if (description.isNullOrBlank()) return null
        return runCatching { parseInternal(description) }.getOrNull()
    }

    /**
     * 批次解析多筆行事曆說明，濾除已過期（超過抵達後 30 分鐘）與重複（同代碼同乘車日），依出發時間由近到遠排序。
     */
    fun parseUpcoming(
        descriptions: List<String?>,
        now: LocalDateTime,
    ): List<PaidCalendarBooking> {
        if (descriptions.isEmpty()) return emptyList()
        // 同一訂票代碼、不同乘車日（例如來回票）是不同的票：用「代碼＋乘車日」判斷重複（審查 I10）
        val byCode = LinkedHashMap<String, PaidCalendarBooking>()
        for (desc in descriptions) {
            val parsed = parse(desc) ?: continue
            if (isExpired(parsed, now)) continue
            val key = HiddenTickets.key(parsed)
            if (key !in byCode) {
                byCode[key] = parsed
            }
        }
        return byCode.values.sortedWith(
            compareBy<PaidCalendarBooking> { it.departDateTime }
                .thenBy { it.arriveDateTime }
                .thenBy { it.bookingCode },
        )
    }

    /** 判斷訂票是否已過顯示期限（`now > arriveDateTime + 30m`）。 */
    fun isExpired(booking: PaidCalendarBooking, now: LocalDateTime): Boolean =
        now.isAfter(booking.arriveDateTime.plusMinutes(WIDGET_TRAIL_MINUTES))

    /** 判斷訂票是否位於 Widget 顯示視窗內（出發前 24 小時至抵達後 30 分鐘）。 */
    fun isWithinWidgetWindow(booking: PaidCalendarBooking, now: LocalDateTime): Boolean {
        val windowStart = booking.departDateTime.minusHours(WIDGET_LEAD_HOURS)
        val windowEnd = booking.arriveDateTime.plusMinutes(WIDGET_TRAIL_MINUTES)
        return !now.isBefore(windowStart) && !now.isAfter(windowEnd)
    }

    /**
     * 從已解析的訂票清單中選出桌面 Widget 此刻應顯示的那一筆：
     * - 顯示視窗：`depart - 24h <= now <= arrive + 30m`
     * - 多筆同時符合時的清晰優先序：
     *   1. 已出發且尚未抵達（行駛中）最優先，多筆時取最接近出發時間（`abs(depart - now)` 最小）
     *   2. 尚未出發（出發前 24h 內）次之，取最接近出發時間（最早出發）
     *   3. 已抵達但在 30 分鐘緩衝內最後，取最近剛抵達者
     * - 若無任何符合（已過期或已被刪除）回傳 `null`，讓 Widget 自動退回備援／最愛路線。
     */
    fun selectActiveBooking(
        bookings: List<PaidCalendarBooking>,
        now: LocalDateTime,
    ): PaidCalendarBooking? {
        val active = bookings
            .filter { isWithinWidgetWindow(it, now) }
            .distinctBy { HiddenTickets.key(it) }
        if (active.isEmpty()) return null

        return active.minWithOrNull(
            compareBy<PaidCalendarBooking> { bookingPriorityTier(it, now) }
                .thenBy { abs(ChronoUnit.SECONDS.between(now, it.departDateTime)) }
                .thenBy { it.departDateTime }
                .thenBy { it.bookingCode },
        )
    }

    fun selectActiveBooking(
        bookings: List<PaidCalendarBooking>,
        now: ZonedDateTime,
    ): PaidCalendarBooking? = selectActiveBooking(bookings, now.toLocalDateTime())

    /**
     * 格式化出發倒數與行駛狀態文案：
     * - 抵達後：`已抵達`
     * - 行駛中：`行駛中`
     * - 出發前 ≤ 5 分鐘：`即將發車`
     * - 出發前 < 60 分鐘：`45 分鐘後出發`
     * - 同日出發或距發車 < 6 小時：`3 小時 20 分後出發` / `2 小時後出發`
     * - 隔日且距發車 ≥ 6 小時：`明天 15:50`
     */
    fun formatCountdown(booking: PaidCalendarBooking, now: LocalDateTime): String {
        if (now.isAfter(booking.arriveDateTime)) return "已抵達"
        if (!now.isBefore(booking.departDateTime)) return "行駛中"

        val minutesUntil = ChronoUnit.MINUTES.between(now, booking.departDateTime).coerceAtLeast(0L)
        if (minutesUntil <= 5L) return "即將發車"
        if (minutesUntil < 60L) return "$minutesUntil 分鐘後出發"

        val isTomorrow = booking.departDateTime.toLocalDate() == now.toLocalDate().plusDays(1)
        if (isTomorrow && minutesUntil >= 6L * 60L) {
            return "明天 ${booking.legs.first().departTimeText}"
        }

        val hours = minutesUntil / 60L
        val mins = minutesUntil % 60L
        return if (mins == 0L) {
            "$hours 小時後出發"
        } else {
            "$hours 小時 $mins 分後出發"
        }
    }

    /** 格式化簡短日期含星期（例如 `1/3（週日）`）。 */
    fun formatDateWithWeekday(date: LocalDate): String {
        val weekday = when (date.dayOfWeek) {
            DayOfWeek.MONDAY -> "週一"
            DayOfWeek.TUESDAY -> "週二"
            DayOfWeek.WEDNESDAY -> "週三"
            DayOfWeek.THURSDAY -> "週四"
            DayOfWeek.FRIDAY -> "週五"
            DayOfWeek.SATURDAY -> "週六"
            DayOfWeek.SUNDAY -> "週日"
        }
        return "${date.monthValue}/${date.dayOfMonth}（$weekday）"
    }

    /** 格式化窄版精簡日期（例如 `1/3（日）`）。 */
    fun formatCompactDateWithWeekday(date: LocalDate): String {
        val weekday = when (date.dayOfWeek) {
            DayOfWeek.MONDAY -> "一"
            DayOfWeek.TUESDAY -> "二"
            DayOfWeek.WEDNESDAY -> "三"
            DayOfWeek.THURSDAY -> "四"
            DayOfWeek.FRIDAY -> "五"
            DayOfWeek.SATURDAY -> "六"
            DayOfWeek.SUNDAY -> "日"
        }
        return "${date.monthValue}/${date.dayOfMonth}（$weekday）"
    }

    /**
     * 去重：當 `TRA_BOOKING_V1` 與舊版「e訂通付款提醒」存在相同 `booking_code`，
     * 或「同一日期＋同一全程起訖站（`台`/`臺`與尾端「站」字正規化比對）」時，
     * `TRA_BOOKING_V1` 優先，濾除重複的舊版付款提醒。
     */
    fun deduplicateLegacyReminders(
        paidBookings: List<PaidCalendarBooking>,
        legacyReminders: List<ParsedCalendarBooking>,
    ): List<ParsedCalendarBooking> {
        if (paidBookings.isEmpty() || legacyReminders.isEmpty()) return legacyReminders
        val paidCodes = paidBookings.map { it.bookingCode.trim() }.toSet()
        val paidRouteKeys = paidBookings.map {
            Triple(it.date, normalizeStationName(it.originName), normalizeStationName(it.destName))
        }.toSet()

        return legacyReminders.filterNot { rem ->
            val codeMatch = rem.bookingCode.trim() in paidCodes
            val routeMatch = Triple(
                rem.rideDate,
                normalizeStationName(rem.origin.name),
                normalizeStationName(rem.dest.name),
            ) in paidRouteKeys
            codeMatch || routeMatch
        }
    }

    /**
     * 取出乘車日為 [date] 的 `TRA_BOOKING_V1` 訂票，將其**第一段車次**轉為上車自動偵測候選清單。
     */
    fun ridingCandidatesForDate(
        bookings: List<PaidCalendarBooking>,
        date: LocalDate,
        stations: List<Station>,
        tripsForDate: List<Trip>,
    ): List<CandidateTrip> {
        if (bookings.isEmpty() || stations.isEmpty() || tripsForDate.isEmpty()) return emptyList()
        val stationIndex = buildStationIndex(stations)
        val tripsByNo = tripsForDate.associateBy { normalizeTrainNo(it.trainNo) }

        return bookings
            .filter { it.date == date || it.legs.first().departDateTime.toLocalDate() == date }
            .mapNotNull { booking ->
                val firstLeg = booking.legs.first()
                val trip = tripsByNo[normalizeTrainNo(firstLeg.trainNo)] ?: return@mapNotNull null
                val fromStation = CalendarBookingParser.matchStation(firstLeg.from, stationIndex) ?: return@mapNotNull null
                val toStation = CalendarBookingParser.matchStation(firstLeg.to, stationIndex) ?: return@mapNotNull null
                val fromIdx = trip.indexOf(fromStation.id)
                val toIdx = trip.indexOf(toStation.id)
                if (fromIdx < 0 || toIdx <= fromIdx) return@mapNotNull null
                CandidateTrip(
                    trip = trip,
                    originStationId = fromStation.id,
                    searchDestId = toStation.id,
                    favoriteRouteDestId = null,
                    source = CandidateSource.CALENDAR_BOOKING,
                )
            }
    }

    internal fun normalizeStationName(name: String): String {
        val norm = StationTools.normalize(name)
        return if (norm.endsWith("站") && norm.length > 1) norm.removeSuffix("站") else norm
    }

    private fun bookingPriorityTier(booking: PaidCalendarBooking, now: LocalDateTime): Int = when {
        !now.isBefore(booking.departDateTime) && !now.isAfter(booking.arriveDateTime) -> 0
        now.isBefore(booking.departDateTime) -> 1
        else -> 2
    }

    private fun parseInternal(description: String): PaidCalendarBooking? {
        val plain = sanitizeDescription(description)
        val jsonText = extractJsonAfterMarker(plain) ?: return null
        val payload = json.decodeFromString<TraBookingV1Payload>(jsonText)

        if (payload.version != SUPPORTED_VERSION) return null
        val status = payload.status?.trim()?.lowercase() ?: return null
        if (status != "paid") return null
        val bookingCode = payload.bookingCode?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val dateStr = payload.date?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val bookingDate = LocalDate.parse(dateStr)
        val rawLegs = payload.legs?.takeIf { it.isNotEmpty() } ?: return null

        val legs = ArrayList<PaidCalendarLeg>(rawLegs.size)
        var currentDate = bookingDate
        var prevArrive: LocalDateTime? = null

        for (raw in rawLegs) {
            val rawType = raw.trainType?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            val trainNo = raw.trainNo?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            val from = raw.from?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            val to = raw.to?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            val depTime = parseLocalTime(raw.depart) ?: return null
            val arrTime = parseLocalTime(raw.arrive) ?: return null

            var depDt = LocalDateTime.of(currentDate, depTime)
            if (prevArrive != null && depDt.isBefore(prevArrive)) {
                currentDate = currentDate.plusDays(1)
                depDt = LocalDateTime.of(currentDate, depTime)
            }

            var arrDt = LocalDateTime.of(currentDate, arrTime)
            if (arrDt.isBefore(depDt)) {
                currentDate = currentDate.plusDays(1)
                arrDt = LocalDateTime.of(currentDate, arrTime)
            }

            legs += PaidCalendarLeg(
                trainType = normalizeTrainTypeName(rawType),
                rawTrainType = rawType,
                trainNo = trainNo,
                from = from,
                to = to,
                departTimeText = "%02d:%02d".format(depTime.hour, depTime.minute),
                arriveTimeText = "%02d:%02d".format(arrTime.hour, arrTime.minute),
                departDateTime = depDt,
                arriveDateTime = arrDt,
                reserved = raw.reserved,
                seat = raw.seat?.trim()?.takeIf { it.isNotEmpty() },
            )
            prevArrive = arrDt
        }

        val transfers = legs.zipWithNext { a, b ->
            val wait = ChronoUnit.MINUTES.between(a.arriveDateTime, b.departDateTime).toInt().coerceAtLeast(0)
            TransferWait(stationName = a.to, waitMinutes = wait)
        }

        return PaidCalendarBooking(
            version = SUPPORTED_VERSION,
            status = status,
            bookingCode = bookingCode,
            date = bookingDate,
            legs = legs,
            departDateTime = legs.first().departDateTime,
            arriveDateTime = legs.last().arriveDateTime,
            transfers = transfers,
        )
    }

    private fun sanitizeDescription(raw: String): String {
        val withNewlines = lineBreakTagRegex.replace(raw, "\n")
        val noTags = htmlTagRegex.replace(withNewlines, "")
        return noTags
            .replace("&quot;", "\"")
            .replace("&#34;", "\"")
            .replace("&apos;", "'")
            .replace("&#39;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("\r\n", "\n")
            .replace("\r", "\n")
    }

    private fun extractJsonAfterMarker(text: String): String? {
        val lines = text.split('\n')
        var markerLineIdx = -1
        var sameLineRemainder: String? = null

        for (i in lines.indices) {
            val trimmed = lines[i].trim()
            if (trimmed == MARKER) {
                markerLineIdx = i
                break
            }
            if (trimmed.startsWith(MARKER)) {
                val rest = trimmed.removePrefix(MARKER).trim()
                if (rest.startsWith("{")) {
                    markerLineIdx = i
                    sameLineRemainder = rest
                    break
                }
            }
        }
        if (markerLineIdx < 0) return null

        val remainder = if (sameLineRemainder != null) {
            sameLineRemainder + "\n" + lines.drop(markerLineIdx + 1).joinToString("\n")
        } else {
            lines.drop(markerLineIdx + 1).joinToString("\n")
        }

        val start = remainder.indexOf('{')
        if (start < 0) return null
        return extractBalancedJsonObject(remainder, start)
    }

    private fun extractBalancedJsonObject(text: String, start: Int): String? {
        var depth = 0
        var inString = false
        var escaped = false
        for (i in start until text.length) {
            val c = text[i]
            if (inString) {
                when {
                    escaped -> escaped = false
                    c == '\\' -> escaped = true
                    c == '"' -> inString = false
                }
            } else {
                when (c) {
                    '"' -> inString = true
                    '{' -> depth++
                    '}' -> {
                        depth--
                        if (depth == 0) return text.substring(start, i + 1)
                    }
                }
            }
        }
        return null
    }

    private fun parseLocalTime(raw: String?): LocalTime? {
        if (raw.isNullOrBlank()) return null
        val match = hmRegex.matchEntire(raw) ?: return null
        val h = match.groupValues[1].toIntOrNull() ?: return null
        val m = match.groupValues[2].toIntOrNull() ?: return null
        if (h !in 0..23 || m !in 0..59) return null
        return LocalTime.of(h, m)
    }

    private fun buildStationIndex(stations: List<Station>): Map<String, Station> {
        val map = HashMap<String, Station>(stations.size * 2)
        for (s in stations) {
            val key = StationTools.normalize(s.name)
            if (key.isNotEmpty() && key !in map) {
                map[key] = s
            }
        }
        return map
    }

    private fun normalizeTrainNo(no: String): String = no.trim().trimStart('0').ifEmpty { "0" }
}

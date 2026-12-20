package dev.railpal.domain

import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.abs

/**
 * 僅在手機本機記憶體中暫存的行事曆原始事件（絕不上傳、絕不寫入 logcat 或檔案）。
 */
data class RawCalendarEvent(
    val title: String,
    val startMillis: Long,
    val endMillis: Long = startMillis,
)

/**
 * 從行事曆「台鐵付款提醒」事件解析出的訂票資訊（純記憶體模型）。
 */
data class ParsedCalendarBooking(
    val bookingCode: String,
    val rideDate: LocalDate,
    val origin: Station,
    val dest: Station,
    val unpaid: Boolean,
    val eventStartMillis: Long,
) {
    val routeTitle: String get() = "${origin.name} → ${dest.name}"
}

/**
 * 行事曆「台鐵e訂通」付款提醒標題解析器（純 Kotlin，不依賴 Android、不輸出任何 log）。
 *
 * 支援格式範例：
 * - `台鐵付款提醒：訂票代碼 1234567 未付款，01/03 彰化 - 新竹`
 * - `台鐵付款提醒：訂票代碼 1234567 已付款，01/03 台北 - 台中`
 * - `台鐵付款提醒: 訂票代碼1234567, 1/3 彰化 → 新竹`
 *
 * 規則：
 * - 標題須以「台鐵付款提醒」或「臺鐵付款提醒」開頭。
 * - 相容全半形冒號／逗號／空白與 `-`、`–`、`—`、`→` 起訖分隔符。
 * - 站名以內建 `stations.json` 比對，「台」「臺」通用。
 * - 跨年推算年份：在 `{今年-1, 今年, 今年+1}` 中取最接近 [today] 的合法日期，並自動濾除已過期的乘車日（`< today`）。
 * - 同一訂票代碼若有多筆事件，自動去重（優先反映已付款狀態，同狀態保留較晚的事件）。
 */
object CalendarBookingParser {
    private val prefixRegex = Regex("""^\s*[台臺]鐵付款提醒\s*[:：]?\s*(.+)$""")
    private val codeRegex = Regex("""訂票代碼\s*[:：]?\s*(\d+)""")
    private val dateAndRouteRegex = Regex(
        """(\d{1,2})\s*/\s*(\d{1,2})\s+([^\s\-–—→,，:：]+)\s*[-–—→]\s*([^\s\-–—→,，:：]+)""",
    )

    /**
     * 解析單筆行事曆事件；不符合台鐵付款提醒格式、站名無效、起訖相同或乘車日已過（`< today`）時回傳 null。
     */
    fun parseEvent(
        event: RawCalendarEvent,
        stations: List<Station>,
        today: LocalDate,
    ): ParsedCalendarBooking? {
        if (stations.isEmpty()) return null
        val stationIndex = buildStationIndex(stations)
        return parseEventWithIndex(event, stationIndex, today)
    }

    /**
     * 批次解析多筆行事曆事件並依訂票代碼去重、依乘車日由近到遠排序。
     */
    fun parseAll(
        events: List<RawCalendarEvent>,
        stations: List<Station>,
        today: LocalDate,
    ): List<ParsedCalendarBooking> {
        if (events.isEmpty() || stations.isEmpty()) return emptyList()
        val stationIndex = buildStationIndex(stations)
        val byCode = LinkedHashMap<String, ParsedCalendarBooking>()
        for (ev in events) {
            val parsed = parseEventWithIndex(ev, stationIndex, today) ?: continue
            val existing = byCode[parsed.bookingCode]
            if (existing == null || shouldReplace(existing, parsed)) {
                byCode[parsed.bookingCode] = parsed
            }
        }
        return byCode.values.sortedWith(
            compareBy<ParsedCalendarBooking> { it.rideDate }
                .thenBy { it.eventStartMillis }
                .thenBy { it.bookingCode },
        )
    }

    /**
     * 由 MM/DD 與 [today] 推算最合理的乘車日期（支援跨年），若日期不合法或已過期（`< today`）回傳 null。
     */
    fun inferRideDate(month: Int, day: Int, today: LocalDate): LocalDate? {
        if (month !in 1..12 || day !in 1..31) return null
        val candidates = listOf(today.year - 1, today.year, today.year + 1).mapNotNull { year ->
            runCatching { LocalDate.of(year, month, day) }.getOrNull()
        }
        if (candidates.isEmpty()) return null
        val closest = candidates.minByOrNull { candidate ->
            abs(ChronoUnit.DAYS.between(today, candidate))
        } ?: return null
        return closest.takeIf { !it.isBefore(today) }
    }

    /**
     * 以「台」「臺」通用規則比對內建車站清單（必要時容忍尾端「站」字）。
     */
    fun matchStation(rawName: String, stationIndex: Map<String, Station>): Station? {
        val norm = StationTools.normalize(rawName)
        if (norm.isEmpty()) return null
        stationIndex[norm]?.let { return it }
        if (norm.endsWith("站") && norm.length > 1) {
            stationIndex[norm.removeSuffix("站")]?.let { return it }
        }
        return null
    }

    private fun buildStationIndex(stations: List<Station>): Map<String, Station> {
        val map = HashMap<String, Station>(stations.size * 2)
        for (s in stations) {
            val key = StationTools.normalize(s.name)
            // 若有多筆同名，保留較早出現的正式車站
            if (key.isNotEmpty() && key !in map) {
                map[key] = s
            }
        }
        return map
    }

    private fun parseEventWithIndex(
        event: RawCalendarEvent,
        stationIndex: Map<String, Station>,
        today: LocalDate,
    ): ParsedCalendarBooking? {
        val title = event.title.trim()
        val body = prefixRegex.matchEntire(title)?.groupValues?.getOrNull(1) ?: return null
        val code = codeRegex.find(body)?.groupValues?.getOrNull(1) ?: return null
        val match = dateAndRouteRegex.find(body) ?: return null

        val month = match.groupValues[1].toIntOrNull() ?: return null
        val day = match.groupValues[2].toIntOrNull() ?: return null
        val rideDate = inferRideDate(month, day, today) ?: return null

        val origin = matchStation(match.groupValues[3], stationIndex) ?: return null
        val dest = matchStation(match.groupValues[4], stationIndex) ?: return null
        if (origin.id == dest.id) return null

        val unpaid = body.contains("未付款")
        return ParsedCalendarBooking(
            bookingCode = code,
            rideDate = rideDate,
            origin = origin,
            dest = dest,
            unpaid = unpaid,
            eventStartMillis = event.startMillis,
        )
    }

    /**
     * 同訂票代碼去重規則：
     * 1. 優先反映已付款狀態（unpaid == false 勝過 unpaid == true）；
     * 2. 同付款狀態時保留較晚（最新）的事件。
     */
    private fun shouldReplace(existing: ParsedCalendarBooking, incoming: ParsedCalendarBooking): Boolean = when {
        existing.unpaid && !incoming.unpaid -> true
        !existing.unpaid && incoming.unpaid -> false
        else -> incoming.eventStartMillis >= existing.eventStartMillis
    }
}

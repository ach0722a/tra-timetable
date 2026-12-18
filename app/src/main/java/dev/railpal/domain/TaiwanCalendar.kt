package dev.railpal.domain

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/**
 * 當天日期類型（依中華民國政府行政機關辦公日曆表判斷，不含臨時颱風假）。
 * - [EVE_OF_HOLIDAY]：今天上班、明天放假（例如週五或連假前一日；週五隔天補班則不算）。
 * - [LAST_DAY_OF_HOLIDAY]：今天放假、明天上班（例如週日或連假收假日）。
 * - [WORKDAY]：其他上班日（今天上班、明天也上班）。
 * - [HOLIDAY]：其他放假日（今天放假、明天也放假，例如週六或連假中間）。
 */
enum class DayType(val label: String) {
    EVE_OF_HOLIDAY("放假前一天"),
    LAST_DAY_OF_HOLIDAY("放假最後一天"),
    WORKDAY("上班日"),
    HOLIDAY("放假日");

    companion object {
        fun parse(name: String?): DayType? = entries.firstOrNull { it.name == name }
    }
}

@Serializable
data class CalendarJson(
    val source: String = "",
    val years: List<Int> = emptyList(),
    val holidays: List<String> = emptyList(),
    val makeupWorkdays: List<String> = emptyList(),
)

/**
 * 政府辦公日曆表：內建 2026、2027 年國定假日與補班日，支援補班日（週六要上班）、連假與跨年邊界。
 * 若日期超出收錄年份或日曆檔無法載入，自動退回標準週末（週六、週日）判斷。
 * 預留每年更新機制：可從 filesDir/calendar/tw_calendar.json 覆蓋，或以 [parseGovCalendar] 匯入 data.gov.tw 官方 JSON。
 */
data class TaiwanCalendar(
    val years: Set<Int> = emptySet(),
    val holidays: Set<LocalDate> = emptySet(),
    val makeupWorkdays: Set<LocalDate> = emptySet(),
    val source: String = "",
) {
    /** 該日是否放假：補班日優先視為上班；其餘依國定假日表或週末判斷。 */
    fun isHoliday(date: LocalDate): Boolean {
        if (date in makeupWorkdays) return false
        if (date in holidays) return true
        return date.dayOfWeek == DayOfWeek.SATURDAY || date.dayOfWeek == DayOfWeek.SUNDAY
    }

    /** 判斷當天屬於哪一種日期類型（自動處理跨年邊界，例如 12/31 → 1/1）。 */
    fun classify(date: LocalDate): DayType {
        val todayHoliday = isHoliday(date)
        val tomorrowHoliday = isHoliday(date.plusDays(1))
        return when {
            !todayHoliday && tomorrowHoliday -> DayType.EVE_OF_HOLIDAY
            todayHoliday && !tomorrowHoliday -> DayType.LAST_DAY_OF_HOLIDAY
            !todayHoliday -> DayType.WORKDAY
            else -> DayType.HOLIDAY
        }
    }

    /** 合併另一份年份日曆（用於每年更新新年度資料，保留原本年份）。 */
    fun merge(other: TaiwanCalendar): TaiwanCalendar = TaiwanCalendar(
        years = years + other.years,
        holidays = holidays + other.holidays,
        makeupWorkdays = makeupWorkdays + other.makeupWorkdays,
        source = other.source.ifBlank { source },
    )

    fun toJson(): String = json.encodeToString(
        CalendarJson.serializer(),
        CalendarJson(
            source = source,
            years = years.sorted(),
            holidays = holidays.sorted().map { it.toString() },
            makeupWorkdays = makeupWorkdays.sorted().map { it.toString() },
        ),
    )

    companion object {
        const val ASSET_PATH = "calendar/tw_calendar.json"
        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        private val basicDate = DateTimeFormatter.BASIC_ISO_DATE

        /** 退回週末判斷的空白日曆（載入失敗或超範圍備援）。 */
        val FALLBACK = TaiwanCalendar()

        /** 解析專案精簡格式（assets/calendar/tw_calendar.json）。 */
        fun parse(text: String?): TaiwanCalendar {
            if (text.isNullOrBlank()) return FALLBACK
            return runCatching {
                val dto = json.decodeFromString(CalendarJson.serializer(), text)
                TaiwanCalendar(
                    years = dto.years.toSet(),
                    holidays = dto.holidays.mapNotNull { parseDate(it) }.toSet(),
                    makeupWorkdays = dto.makeupWorkdays.mapNotNull { parseDate(it) }.toSet(),
                    source = dto.source,
                )
            }.getOrDefault(FALLBACK)
        }

        /**
         * 解析 data.gov.tw / 政府行政機關辦公日曆表 JSON（每年更新用）。
         * 支援常見兩種欄位名稱：
         * - `{"date": "20260101", "isHoliday": true}`
         * - `{"西元日期": "20260101", "是否放假": "2"}`（"2" = 放假、"0" = 上班）
         */
        fun parseGovCalendar(text: String): TaiwanCalendar {
            val arr = runCatching { json.parseToJsonElement(text) as? JsonArray }.getOrNull() ?: return FALLBACK
            val years = mutableSetOf<Int>()
            val holidays = mutableSetOf<LocalDate>()
            val makeup = mutableSetOf<LocalDate>()
            for (el in arr) {
                val obj = el as? JsonObject ?: continue
                val dateStr = obj["date"]?.jsonPrimitive?.contentOrNull
                    ?: obj["西元日期"]?.jsonPrimitive?.contentOrNull
                    ?: continue
                val d = parseDate(dateStr) ?: continue
                years += d.year
                val isHol = obj["isHoliday"]?.jsonPrimitive?.booleanOrNull
                    ?: when (obj["是否放假"]?.jsonPrimitive?.contentOrNull?.trim()) {
                        "2", "true", "TRUE", "1" -> true
                        "0", "false", "FALSE" -> false
                        else -> null
                    }
                    ?: continue
                val weekend = d.dayOfWeek == DayOfWeek.SATURDAY || d.dayOfWeek == DayOfWeek.SUNDAY
                if (isHol && !weekend) holidays += d
                if (!isHol && weekend) makeup += d
            }
            if (years.isEmpty()) return FALLBACK
            return TaiwanCalendar(years, holidays, makeup, "政府行政機關辦公日曆表")
        }

        private fun parseDate(s: String): LocalDate? {
            val clean = s.trim().replace("/", "-")
            return runCatching {
                if (clean.length == 8 && clean.all { it.isDigit() }) LocalDate.parse(clean, basicDate)
                else LocalDate.parse(clean)
            }.getOrNull()
        }
    }
}

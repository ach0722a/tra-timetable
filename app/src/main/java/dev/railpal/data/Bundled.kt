package dev.railpal.data

import dev.railpal.data.tdx.TdxMapper
import dev.railpal.domain.FareClass
import dev.railpal.domain.Station
import dev.railpal.domain.Trip
import java.time.DayOfWeek
import java.time.LocalDate

/** 定期時刻表的一個車次：[days] 依星期一到星期日，對應 TDX ServiceDay。 */
data class GeneralTrip(val trip: Trip, val days: Set<DayOfWeek>) {
    companion object {
        val EVERY_DAY: Set<DayOfWeek> = DayOfWeek.entries.toSet()
    }
}

/** 定期時刻表（GeneralTrainTimetable）。國定假日等例外不在這裡處理：它只是當日時刻表抓到前的備援。 */
data class GeneralTimetable(val trains: List<GeneralTrip>, val effective: String = "", val expire: String = "") {
    fun forDate(date: LocalDate): List<Trip> = trains.filter { date.dayOfWeek in it.days }.map { it.trip }
}

/** 時刻表來源：當日時刻表（確定）或定期時刻表（備援，畫面會標示）。 */
enum class TimetableKind { DAILY, GENERAL }

/** 全線票價表：起訖站 → 三種車種成人全票。 */
class FareTable(private val rows: Map<String, String>) {
    private val parsed = HashMap<String, Map<String, Map<FareClass, Int>>>()

    val origins: Int get() = rows.size

    fun get(o: String, d: String): Map<FareClass, Int>? {
        val dests = synchronized(parsed) { parsed.getOrPut(o) { parseRow(rows[o].orEmpty()) } }
        return dests[d]
    }

    private fun parseRow(row: String): Map<String, Map<FareClass, Int>> = row.split(';').mapNotNull { cell ->
        val dest = cell.substringBefore(':', "").ifEmpty { return@mapNotNull null }
        val prices = cell.substringAfter(':').split(',')
        val m = buildMap {
            FareClass.entries.forEachIndexed { i, cls -> prices.getOrNull(i)?.toIntOrNull()?.let { put(cls, it) } }
        }
        if (m.isEmpty()) null else dest to m
    }.toMap()

    companion object {
        fun parse(body: String): FareTable = FareTable(TdxMapper.fareTableRows(body))
    }
}

/**
 * APK 內建的公開資料（scripts/fetch-tdx-assets.ps1 從 TDX 抓一次後打包）：
 * 車站與所屬路線、定期時刻表、全線票價表。第一次開 App 不用打 API 就能選站、查時刻、看票價。
 *
 * [read] 依檔名讀資料（App 內先看 filesDir 有沒有背景更新過的新版，再讀 assets）；找不到回 null。
 */
class BundledData(private val read: (String) -> String?) {
    val stations: List<Station> by lazy { read(STATIONS)?.let { TdxMapper.stations(it) }.orEmpty() }

    /** 站碼 → 所屬路線名稱（例如「縱貫線(北段)」）。 */
    val stationLines: Map<String, List<String>> by lazy { read(STATIONS)?.let { TdxMapper.stationLines(it) }.orEmpty() }

    val generalTimetable: GeneralTimetable by lazy {
        read(GENERAL_TIMETABLE)?.let { TdxMapper.generalTimetable(it) } ?: GeneralTimetable(emptyList())
    }

    val fares: FareTable by lazy { read(FARES)?.let { FareTable.parse(it) } ?: FareTable(emptyMap()) }

    /** 票價（台鐵票價兩個方向相同，表裡沒有時試反方向）。 */
    fun fare(o: String, d: String): Map<FareClass, Int>? = fares.get(o, d) ?: fares.get(d, o)

    companion object {
        const val DIR = "tdx"
        const val STATIONS = "stations.json"
        const val GENERAL_TIMETABLE = "general_timetable.json"
        const val FARES = "fares.json"
    }
}

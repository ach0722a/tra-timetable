package dev.railpal.data

import dev.railpal.domain.FareClass
import dev.railpal.domain.LiveEntry
import dev.railpal.domain.Station
import dev.railpal.domain.Trip
import java.time.LocalDate

/** 資料來源介面：TDX 真實資料與離線示範資料共用。 */
interface TraDataSource {
    /** 用於快取分區，例如 "tdx" 或 "mock"。 */
    val sourceId: String

    /** 全部車站（背景更新用；畫面一律先用本機快取或 APK 內建資料）。 */
    suspend fun stations(priority: Priority = Priority.BACKGROUND): List<Station>

    /** 某日全台鐵所有車次（一次抓全線，之後所有起訖查詢都在本機計算）。 */
    suspend fun timetable(date: LocalDate, priority: Priority = Priority.TIMETABLE): List<Trip>

    /** 全線列車動態（整個路網一次抓完）。 */
    suspend fun liveBoard(priority: Priority = Priority.LIVE): List<LiveEntry>

    /** 起訖站的成人全票票價（依車種等級）。 */
    suspend fun fares(originId: String, destId: String, priority: Priority = Priority.FARE): Map<FareClass, Int>

    /** 定期時刻表（每週背景更新，當日時刻表還沒抓到時的備援）。 */
    suspend fun generalTimetable(priority: Priority = Priority.BACKGROUND): GeneralTimetable
}

/** 給使用者看的錯誤，不包含任何金鑰或伺服器回應內容。 */
open class DataSourceException(message: String, cause: Throwable? = null) : Exception(message, cause)

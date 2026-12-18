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

    suspend fun stations(): List<Station>

    suspend fun timetable(date: LocalDate): List<Trip>

    suspend fun liveBoard(): List<LiveEntry>

    /** 起訖站的成人全票票價（依車種等級）。 */
    suspend fun fares(originId: String, destId: String): Map<FareClass, Int>
}

/** 給使用者看的錯誤，不包含任何金鑰或伺服器回應內容。 */
open class DataSourceException(message: String, cause: Throwable? = null) : Exception(message, cause)

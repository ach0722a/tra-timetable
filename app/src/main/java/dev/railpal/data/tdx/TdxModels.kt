package dev.railpal.data.tdx

import dev.railpal.data.GeneralTimetable
import dev.railpal.data.GeneralTrip
import dev.railpal.domain.DelayMerger
import dev.railpal.domain.FareClass
import dev.railpal.domain.LiveEntry
import dev.railpal.domain.RawStop
import dev.railpal.domain.Station
import dev.railpal.domain.TimeParser
import dev.railpal.domain.Trip
import dev.railpal.domain.normalizeTrainTypeName
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.DayOfWeek

@Serializable
data class TdxName(@SerialName("Zh_tw") val zh: String? = null, @SerialName("En") val en: String? = null)

@Serializable
data class TdxPosition(@SerialName("PositionLat") val lat: Double? = null, @SerialName("PositionLon") val lon: Double? = null)

@Serializable
data class TdxStation(
    @SerialName("StationID") val id: String = "",
    @SerialName("StationName") val name: TdxName = TdxName(),
    @SerialName("StationPosition") val position: TdxPosition? = null,
    /** APK 內建資料才有（從地址取出）；API 回應沒有，改從 StationAddress 取。 */
    @SerialName("LocationCity") val city: String? = null,
    @SerialName("StationAddress") val address: String? = null,
)

@Serializable
data class TdxStationResponse(@SerialName("Stations") val stations: List<TdxStation>? = null)

@Serializable
data class TdxTrainInfo(
    @SerialName("TrainNo") val trainNo: String = "",
    @SerialName("Direction") val direction: Int = 0,
    @SerialName("TrainTypeID") val typeId: String? = null,
    @SerialName("TrainTypeCode") val typeCode: String? = null,
    @SerialName("TrainTypeName") val typeName: TdxName = TdxName(),
    @SerialName("Note") val note: String? = null,
    @SerialName("SuspendedFlag") val suspended: Int = 0,
)

@Serializable
data class TdxStopTime(
    @SerialName("StopSequence") val seq: Int = 0,
    @SerialName("StationID") val stationId: String = "",
    @SerialName("ArrivalTime") val arrival: String? = null,
    @SerialName("DepartureTime") val departure: String? = null,
    @SerialName("SuspendedFlag") val suspended: Int = 0,
)

@Serializable
data class TdxTimetable(
    @SerialName("TrainInfo") val info: TdxTrainInfo = TdxTrainInfo(),
    @SerialName("StopTimes") val stops: List<TdxStopTime> = emptyList(),
)

@Serializable
data class TdxTimetableResponse(@SerialName("TrainTimetables") val timetables: List<TdxTimetable>? = null)

@Serializable
data class TdxServiceDay(
    @SerialName("Monday") val mon: Int = 1,
    @SerialName("Tuesday") val tue: Int = 1,
    @SerialName("Wednesday") val wed: Int = 1,
    @SerialName("Thursday") val thu: Int = 1,
    @SerialName("Friday") val fri: Int = 1,
    @SerialName("Saturday") val sat: Int = 1,
    @SerialName("Sunday") val sun: Int = 1,
)

@Serializable
data class TdxGeneralTimetable(
    @SerialName("TrainInfo") val info: TdxTrainInfo = TdxTrainInfo(),
    @SerialName("StopTimes") val stops: List<TdxStopTime> = emptyList(),
    @SerialName("ServiceDay") val serviceDay: TdxServiceDay = TdxServiceDay(),
)

@Serializable
data class TdxGeneralTimetableResponse(
    @SerialName("EffectiveDate") val effective: String = "",
    @SerialName("ExpireDate") val expire: String = "",
    @SerialName("TrainTimetables") val timetables: List<TdxGeneralTimetable>? = null,
)

@Serializable
data class TdxLine(@SerialName("LineID") val id: String = "", @SerialName("LineName") val name: TdxName = TdxName())

@Serializable
data class TdxLineStation(@SerialName("StationID") val stationId: String = "")

@Serializable
data class TdxStationOfLine(@SerialName("LineID") val lineId: String = "", @SerialName("Stations") val stations: List<TdxLineStation> = emptyList())

/** APK 內建 stations.json：TDX Station + Line + StationOfLine 合併（欄位名稱沿用 TDX）。 */
@Serializable
data class TdxBundledStations(
    @SerialName("Lines") val lines: List<TdxLine> = emptyList(),
    @SerialName("StationOfLines") val stationOfLines: List<TdxStationOfLine> = emptyList(),
)

/** APK 內建 fares.json：Fares[起站] = "迄站:自強,莒光,區間;…"。 */
@Serializable
data class TdxBundledFares(@SerialName("Fares") val fares: Map<String, String> = emptyMap())

@Serializable
data class TdxLive(
    @SerialName("TrainNo") val trainNo: String = "",
    @SerialName("StationID") val stationId: String = "",
    @SerialName("StationName") val stationName: TdxName = TdxName(),
    @SerialName("TrainStationStatus") val status: Int = 2,
    @SerialName("DelayTime") val delay: Int = 0,
    @SerialName("UpdateTime") val updateTime: String? = null,
)

@Serializable
data class TdxLiveResponse(@SerialName("TrainLiveBoards") val boards: List<TdxLive>? = null)

@Serializable
data class TdxFare(
    @SerialName("TicketType") val ticketType: Int = 1,
    @SerialName("FareClass") val fareClass: Int = 1,
    @SerialName("CabinClass") val cabinClass: Int = 1,
    @SerialName("Price") val price: Double = 0.0,
)

@Serializable
data class TdxOdFare(
    @SerialName("TrainType") val trainType: Int = 0,
    @SerialName("Fares") val fares: List<TdxFare> = emptyList(),
    @SerialName("TravelDistance") val distance: Double? = null,
)

@Serializable
data class TdxOdFareResponse(@SerialName("ODFares") val odFares: List<TdxOdFare>? = null)

@Serializable
data class TdxToken(
    @SerialName("access_token") val accessToken: String,
    @SerialName("expires_in") val expiresIn: Long = 3600,
)

/** TDX JSON → 領域模型。純 Kotlin，可單元測試。 */
object TdxMapper {
    val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
        isLenient = true
        explicitNulls = false
    }

    fun stations(body: String, strict: Boolean = false): List<Station> =
        json.decodeFromString<TdxStationResponse>(body).stations.required(strict, "Stations")
            .filter { it.id.isNotBlank() }
            .map {
                Station(
                    it.id, it.name.zh.orEmpty(), it.name.en.orEmpty(),
                    it.position?.lat, it.position?.lon,
                    city = it.city?.takeIf { c -> c.isNotBlank() } ?: cityOf(it.address),
                )
            }

    fun timetable(body: String, strict: Boolean = false): List<Trip> =
        json.decodeFromString<TdxTimetableResponse>(body).timetables.required(strict, "TrainTimetables").mapNotNull { toTrip(it) }

    private fun toTrip(tt: TdxTimetable): Trip? {
        if (tt.info.suspended == 1) return null
        val stops = TimeParser.normalizeStops(
            tt.stops.filter { it.suspended != 1 }.sortedBy { it.seq }.map { RawStop(it.stationId, it.arrival, it.departure) },
        )
        return if (stops.size < 2 || tt.info.trainNo.isBlank()) null
        else Trip(
            trainNo = tt.info.trainNo.trim(),
            typeName = cleanTypeName(tt.info.typeName.zh.orEmpty(), tt.info.typeCode, tt.info.typeId),
            direction = tt.info.direction,
            stops = stops,
            note = tt.info.note.orEmpty(),
        )
    }

    private val cityRegex = Regex("""^\d*\s*(\S{2}[縣市])""")

    /** 「300003新竹市東區…」→「新竹市」。TDX Station 沒有縣市欄位，從地址開頭取。 */
    fun cityOf(address: String?): String = address?.let { cityRegex.find(it)?.groupValues?.get(1) }.orEmpty()

    /** 定期時刻表（GeneralTrainTimetable，或 APK 內建的精簡版；兩者格式相同）。 */
    fun generalTimetable(body: String, strict: Boolean = false): GeneralTimetable {
        val r = json.decodeFromString<TdxGeneralTimetableResponse>(body)
        val trains = r.timetables.required(strict, "TrainTimetables").mapNotNull { g ->
            val trip = toTrip(TdxTimetable(g.info, g.stops)) ?: return@mapNotNull null
            val d = g.serviceDay
            val days = listOf(d.mon, d.tue, d.wed, d.thu, d.fri, d.sat, d.sun)
                .mapIndexedNotNull { i, v -> if (v == 1) DayOfWeek.of(i + 1) else null }.toSet()
            GeneralTrip(trip, days)
        }
        return GeneralTimetable(trains, r.effective.take(10), r.expire.take(10))
    }

    /** 站碼 → 所屬路線名稱（同一站可能屬於多條路線，例如轉乘站）。 */
    fun stationLines(body: String): Map<String, List<String>> {
        val r = json.decodeFromString<TdxBundledStations>(body)
        val names = r.lines.associate { it.id to (it.name.zh?.takeIf { n -> n.isNotBlank() } ?: it.id) }
        val out = LinkedHashMap<String, MutableList<String>>()
        for (l in r.stationOfLines) for (s in l.stations) {
            val list = out.getOrPut(s.stationId) { ArrayList() }
            val n = names[l.lineId] ?: l.lineId
            if (n !in list) list += n
        }
        return out
    }

    fun fareTableRows(body: String): Map<String, String> = json.decodeFromString<TdxBundledFares>(body).fares

    /** "自強(3000)(EMU3000 型電車)" → "自強3000"；"自強(推拉式自強號且無自行車車廂)" → "自強"；"普悠瑪(普悠瑪)" → "普悠瑪"。 */
    fun cleanTypeName(name: String, typeCode: String? = null, typeId: String? = null): String =
        normalizeTrainTypeName(name, typeCode, typeId)

    fun liveBoard(body: String, strict: Boolean = false): List<LiveEntry> =
        json.decodeFromString<TdxLiveResponse>(body).boards.required(strict, "TrainLiveBoards").map {
            LiveEntry(
                trainNo = it.trainNo.trim(),
                stationId = it.stationId,
                stationName = it.stationName.zh.orEmpty(),
                status = DelayMerger.statusOf(it.status),
                delayMinutes = it.delay,
                updatedAt = DelayMerger.parseInstant(it.updateTime),
            )
        }

    /** TDX ODFare TrainType 代碼（與時刻表 TrainTypeCode 相同）→ 票價等級。7（普快）不採用。 */
    private val fareCodes = mapOf(
        FareClass.EXPRESS to listOf(3, 1, 2, 11, 12),
        FareClass.CHUKUANG to listOf(4),
        FareClass.LOCAL to listOf(6, 10, 5),
    )

    /**
     * 取成人（FareClass 1）、標準座、一般票。
     * 同一起訖站可能同時有「順行繞島」與「逆行」兩種里程（例如新竹→花壇有 765 km 的環島方向），只採用最短里程那組。
     * 依 TrainType 代碼對應自強／莒光／區間；代碼都對不上時才退回用價格高低排序。
     */
    fun fares(body: String, strict: Boolean = false): Map<FareClass, Int> {
        val all = json.decodeFromString<TdxOdFareResponse>(body).odFares.required(strict, "ODFares")
        val shortest = all.mapNotNull { it.distance }.minOrNull()
        val priceByType = all.filter { shortest == null || it.distance == null || it.distance <= shortest + 0.01 }
            .mapNotNull { od ->
                od.fares.filter { it.fareClass == 1 && it.cabinClass == 1 && it.ticketType == 1 }
                    .ifEmpty { od.fares.filter { it.fareClass == 1 } }
                    .minOfOrNull { it.price }
                    ?.toInt()?.takeIf { it > 0 }
                    ?.let { od.trainType to it }
            }.toMap()
        if (priceByType.isEmpty()) return emptyMap()
        val byCode = fareCodes.mapNotNull { (cls, codes) ->
            codes.firstNotNullOfOrNull { priceByType[it] }?.let { cls to it }
        }.toMap()
        if (byCode.isNotEmpty()) return byCode
        val prices = priceByType.values.distinct().sortedDescending()
        return mapOf(
            FareClass.EXPRESS to prices.first(),
            FareClass.CHUKUANG to prices.getOrElse(1) { prices.first() },
            FareClass.LOCAL to prices.last(),
        )
    }

    fun token(body: String): TdxToken = json.decodeFromString(body)

    /**
     * 線上 API 的回應一定要有主要清單欄位；維護頁回 `{"Message":...}` 這類合法 JSON 時，
     * 不能當成「成功但沒有資料」（否則會把全部列車顯示成準點）。內建檔案用寬鬆模式。
     */
    private fun <T> List<T>?.required(strict: Boolean, field: String): List<T> =
        this ?: if (strict) throw MissingFieldException(field) else emptyList()
}

/** TDX 回應缺少必要欄位（例如維護中回傳的說明 JSON）。 */
class MissingFieldException(field: String) : IllegalStateException("TDX 回應缺少 $field")

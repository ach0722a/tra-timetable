package dev.railpal.data.tdx

import dev.railpal.domain.DelayMerger
import dev.railpal.domain.FareClass
import dev.railpal.domain.LiveEntry
import dev.railpal.domain.RawStop
import dev.railpal.domain.Station
import dev.railpal.domain.TimeParser
import dev.railpal.domain.Trip
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class TdxName(@SerialName("Zh_tw") val zh: String? = null, @SerialName("En") val en: String? = null)

@Serializable
data class TdxStation(
    @SerialName("StationID") val id: String = "",
    @SerialName("StationName") val name: TdxName = TdxName(),
)

@Serializable
data class TdxStationResponse(@SerialName("Stations") val stations: List<TdxStation> = emptyList())

@Serializable
data class TdxTrainInfo(
    @SerialName("TrainNo") val trainNo: String = "",
    @SerialName("Direction") val direction: Int = 0,
    @SerialName("TrainTypeName") val typeName: TdxName = TdxName(),
    @SerialName("Note") val note: String? = null,
)

@Serializable
data class TdxStopTime(
    @SerialName("StopSequence") val seq: Int = 0,
    @SerialName("StationID") val stationId: String = "",
    @SerialName("ArrivalTime") val arrival: String? = null,
    @SerialName("DepartureTime") val departure: String? = null,
)

@Serializable
data class TdxTimetable(
    @SerialName("TrainInfo") val info: TdxTrainInfo = TdxTrainInfo(),
    @SerialName("StopTimes") val stops: List<TdxStopTime> = emptyList(),
)

@Serializable
data class TdxTimetableResponse(@SerialName("TrainTimetables") val timetables: List<TdxTimetable> = emptyList())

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
data class TdxLiveResponse(@SerialName("TrainLiveBoards") val boards: List<TdxLive> = emptyList())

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
)

@Serializable
data class TdxOdFareResponse(@SerialName("ODFares") val odFares: List<TdxOdFare> = emptyList())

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

    fun stations(body: String): List<Station> =
        json.decodeFromString<TdxStationResponse>(body).stations
            .filter { it.id.isNotBlank() }
            .map { Station(it.id, it.name.zh.orEmpty(), it.name.en.orEmpty()) }

    fun timetable(body: String): List<Trip> =
        json.decodeFromString<TdxTimetableResponse>(body).timetables.mapNotNull { tt ->
            val stops = TimeParser.normalizeStops(
                tt.stops.sortedBy { it.seq }.map { RawStop(it.stationId, it.arrival, it.departure) },
            )
            if (stops.size < 2 || tt.info.trainNo.isBlank()) null
            else Trip(
                trainNo = tt.info.trainNo.trim(),
                typeName = cleanTypeName(tt.info.typeName.zh.orEmpty()),
                direction = tt.info.direction,
                stops = stops,
                note = tt.info.note.orEmpty(),
            )
        }

    private val typeRegex = Regex("""^([^(（]+)(?:[(（]([^)）]*)[)）])?""")

    /** "自強(3000)(EMU3000 型電車)" → "自強(3000)"；"自強(推拉式自強號且無自行車車廂)" → "自強"。 */
    fun cleanTypeName(name: String): String {
        val m = typeRegex.find(name.trim()) ?: return name.trim().ifEmpty { "列車" }
        val base = m.groupValues[1].trim()
        val inner = m.groupValues[2].trim()
        return when {
            base.isEmpty() -> "列車"
            inner.isNotEmpty() && inner.length <= 5 -> "$base($inner)"
            else -> base
        }
    }

    fun liveBoard(body: String): List<LiveEntry> =
        json.decodeFromString<TdxLiveResponse>(body).boards.map {
            LiveEntry(
                trainNo = it.trainNo.trim(),
                stationId = it.stationId,
                stationName = it.stationName.zh.orEmpty(),
                status = DelayMerger.statusOf(it.status),
                delayMinutes = it.delay,
                updatedAt = DelayMerger.parseInstant(it.updateTime),
            )
        }

    /**
     * 取成人、標準座、一般票的價格，依高低對應自強 > 莒光 > 區間/復興。
     * （TDX ODFare 的 TrainType 代碼版本間有差異，以價格排序最穩定。）
     */
    fun fares(body: String): Map<FareClass, Int> {
        val prices = json.decodeFromString<TdxOdFareResponse>(body).odFares.mapNotNull { od ->
            od.fares.filter { it.fareClass == 1 && it.cabinClass == 1 && it.ticketType == 1 }
                .ifEmpty { od.fares }
                .minOfOrNull { it.price }
                ?.toInt()
        }.filter { it > 0 }.distinct().sortedDescending()
        if (prices.isEmpty()) return emptyMap()
        return mapOf(
            FareClass.EXPRESS to prices.first(),
            FareClass.CHUKUANG to prices.getOrElse(1) { prices.first() },
            FareClass.LOCAL to prices.last(),
        )
    }

    fun token(body: String): TdxToken = json.decodeFromString(body)
}

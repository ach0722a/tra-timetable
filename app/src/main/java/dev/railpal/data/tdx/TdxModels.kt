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
data class TdxPosition(@SerialName("PositionLat") val lat: Double? = null, @SerialName("PositionLon") val lon: Double? = null)

@Serializable
data class TdxStation(
    @SerialName("StationID") val id: String = "",
    @SerialName("StationName") val name: TdxName = TdxName(),
    @SerialName("StationPosition") val position: TdxPosition? = null,
)

@Serializable
data class TdxStationResponse(@SerialName("Stations") val stations: List<TdxStation> = emptyList())

@Serializable
data class TdxTrainInfo(
    @SerialName("TrainNo") val trainNo: String = "",
    @SerialName("Direction") val direction: Int = 0,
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
    @SerialName("TravelDistance") val distance: Double? = null,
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
            .map {
                Station(
                    it.id, it.name.zh.orEmpty(), it.name.en.orEmpty(),
                    it.position?.lat, it.position?.lon,
                )
            }

    fun timetable(body: String): List<Trip> =
        json.decodeFromString<TdxTimetableResponse>(body).timetables.mapNotNull { tt ->
            if (tt.info.suspended == 1) return@mapNotNull null
            val stops = TimeParser.normalizeStops(
                tt.stops.filter { it.suspended != 1 }.sortedBy { it.seq }.map { RawStop(it.stationId, it.arrival, it.departure) },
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
    fun fares(body: String): Map<FareClass, Int> {
        val all = json.decodeFromString<TdxOdFareResponse>(body).odFares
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
}

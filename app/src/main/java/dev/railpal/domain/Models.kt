package dev.railpal.domain

/** 車站。id 採用 TDX 台鐵站碼（例如 1000 = 臺北）。 */
data class Station(
    val id: String,
    val name: String,
    val nameEn: String = "",
    val lat: Double? = null,
    val lon: Double? = null,
    /** 所屬縣市（例如「新竹市」），選站畫面分組用。 */
    val city: String = "",
)

/** 票價計算用的車種等級。 */
enum class FareClass { EXPRESS, CHUKUANG, LOCAL }

/** 一個停靠站的時刻，以「營運日 00:00 起算的分鐘數」表示，跨午夜時會大於 1440。 */
data class StopTime(
    val stationId: String,
    val arrival: Int,
    val departure: Int,
)

/** 一個車次在某營運日的完整行程。 */
data class Trip(
    val trainNo: String,
    val typeName: String,
    val direction: Int,
    val stops: List<StopTime>,
    val note: String = "",
) {
    val fareClass: FareClass get() = fareClassOf(typeName)

    fun indexOf(stationId: String): Int = stops.indexOfFirst { it.stationId == stationId }

    val firstStationId: String get() = stops.first().stationId
    val lastStationId: String get() = stops.last().stationId
}

fun fareClassOf(typeName: String): FareClass = when {
    typeName.contains("自強") || typeName.contains("普悠瑪") || typeName.contains("太魯閣") -> FareClass.EXPRESS
    typeName.contains("莒光") -> FareClass.CHUKUANG
    else -> FareClass.LOCAL
}

/** 一段搭乘：在 trip 上從 fromIndex 上車、toIndex 下車。 */
data class Leg(
    val trip: Trip,
    val fromIndex: Int,
    val toIndex: Int,
) {
    init {
        require(fromIndex < toIndex) { "fromIndex must be before toIndex" }
    }

    val from: StopTime get() = trip.stops[fromIndex]
    val to: StopTime get() = trip.stops[toIndex]
    val departure: Int get() = from.departure
    val arrival: Int get() = to.arrival
}

/** 一個行程方案（直達或轉乘）。 */
data class Journey(val legs: List<Leg>) {
    init {
        require(legs.isNotEmpty())
    }

    val departure: Int get() = legs.first().departure
    val arrival: Int get() = legs.last().arrival
    val duration: Int get() = arrival - departure
    val transfers: Int get() = legs.size - 1
    val isDirect: Boolean get() = legs.size == 1

    /** 每個轉乘站的等待分鐘數。 */
    val waits: List<Int> get() = legs.zipWithNext { a, b -> b.departure - a.arrival }

    val transferStationIds: List<String> get() = legs.dropLast(1).map { it.to.stationId }

    /** 用於去重的識別字串。 */
    val key: String get() = legs.joinToString("|") { "${it.trip.trainNo}:${it.from.stationId}-${it.to.stationId}" }
}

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

/**
 * 台鐵車種分類（顯示名稱、標籤色與篩選的單一真實來源）。
 * 僅依 TDX 的 TrainTypeName / TrainTypeCode / TrainTypeID 判斷，絕不以車次號碼猜測。
 */
enum class TrainClass(val label: String, val fareClass: FareClass) {
    TZE_CHIANG_3000("自強3000", FareClass.EXPRESS),
    TZE_CHIANG("自強", FareClass.EXPRESS),
    PUYUMA("普悠瑪", FareClass.EXPRESS),
    TAROKO("太魯閣", FareClass.EXPRESS),
    CHUKUANG("莒光", FareClass.CHUKUANG),
    FAST_LOCAL("區間快", FareClass.LOCAL),
    LOCAL("區間", FareClass.LOCAL),
    OTHER("列車", FareClass.LOCAL),
    ;

    companion object {
        /** TDX v3 EMU3000（新自強號）專屬 TrainTypeID（例如 110G / 110H / 110K / 110M）。 */
        private val emu3000TypeIds = setOf("110G", "110H", "110K", "110M")

        /**
         * 依 TDX 車種欄位分類：
         * - TrainTypeCode："1"=太魯閣、"2"=普悠瑪、"3"=一般自強、"4"=莒光、"6"=區間、"10"=區間快、"11"=自強3000（EMU3000）
         * - TrainTypeID："110G"/"110H"/"110K"/"110M" 為 EMU3000
         * - TrainTypeName.Zh_tw：例如「自強(3000)(EMU3000 型電車)」、「自強(推拉式自強號...)」、「普悠瑪(普悠瑪)」、「太魯閣(太魯閣)」
         * 舊快取／舊最愛車次若存過「自強(3000)」或「新自強」亦會正確歸類為 TZE_CHIANG_3000。
         */
        fun from(typeName: String, typeCode: String? = null, typeId: String? = null): TrainClass {
            val t = typeName.trim()
            val code = typeCode?.trim().orEmpty()
            val id = typeId?.trim()?.uppercase().orEmpty()
            return when {
                t.contains("3000") || t.contains("新自強") || code == "11" || id in emu3000TypeIds -> TZE_CHIANG_3000
                t.contains("普悠瑪") || code == "2" -> PUYUMA
                t.contains("太魯閣") || code == "1" -> TAROKO
                t.contains("自強") || code == "3" -> TZE_CHIANG
                t.contains("莒光") || code == "4" -> CHUKUANG
                t.contains("區間快") || code == "10" -> FAST_LOCAL
                t.contains("區間") || code == "6" -> LOCAL
                else -> OTHER
            }
        }
    }
}

/**
 * 將 TDX 原始車種名稱或舊快取字樣正規化為全 App 統一顯示文字：
 * - EMU3000（自強(3000)(EMU3000 型電車)／自強(3000)／新自強／code=11／id=110G,H,K,M）→「自強3000」
 * - 一般自強（推拉式、DMU3100 柴聯等）→「自強」
 * - 普悠瑪／太魯閣 →「普悠瑪」／「太魯閣」
 * - 莒光 →「莒光」；區間快 →「區間快」；區間／區間車 →「區間」
 * - 其他（復興、普快等）→ 去掉括號備註後保留原名，空白則「列車」。
 */
fun normalizeTrainTypeName(rawType: String, typeCode: String? = null, typeId: String? = null): String {
    val cls = TrainClass.from(rawType, typeCode, typeId)
    if (cls != TrainClass.OTHER) return cls.label
    val base = rawType.trim().substringBefore("(").substringBefore("（").trim()
    return base.ifEmpty { cls.label }
}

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
    /**
     * 這班車是哪一天發車的（相對於查詢日）：0 = 當天；-1 = 前一天發車、跨過午夜還在跑（時刻已減 1440）。
     * 只在記憶體中使用，不存資料庫。即時誤點要用「發車那天」判斷（審查 I1）。
     */
    val dayOffset: Int = 0,
) {
    val trainClass: TrainClass get() = TrainClass.from(typeName)
    val displayTypeName: String get() = normalizeTrainTypeName(typeName)
    val fareClass: FareClass get() = fareClassOf(typeName)

    fun indexOf(stationId: String): Int = stops.indexOfFirst { it.stationId == stationId }

    val firstStationId: String get() = stops.first().stationId
    val lastStationId: String get() = stops.last().stationId
}

fun fareClassOf(typeName: String): FareClass = TrainClass.from(typeName).fareClass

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
    val key: String get() = legs.joinToString("|") {
        val day = if (it.trip.dayOffset != 0) "@${it.trip.dayOffset}" else ""
        "${it.trip.trainNo}$day:${it.from.stationId}-${it.to.stationId}"
    }
}

/** 查詢某一天時，把跨午夜的車次放在正確的日子（審查 S2）。 */
object ServiceDay {
    const val DAY = 1440

    /** 前一天發車、過了午夜還在跑的車次：時刻減 1440，標記為前一天發車。 */
    fun carriedFromPreviousDay(previousDay: List<Trip>): List<Trip> =
        previousDay.filter { it.stops.last().arrival > DAY }
            .map { t ->
                t.copy(
                    stops = t.stops.map { StopTime(it.stationId, it.arrival - DAY, it.departure - DAY) },
                    dayOffset = t.dayOffset - 1,
                )
            }

    /**
     * 只留在查詢當天 00:00–23:59 上車的方案。當天車次過了午夜才上車的那段屬於隔天，
     * 會在隔天的查詢裡以「前一天發車」出現，不能在今天重複列一次（否則同一班車出現兩次，畫面也會閃退）。
     */
    fun boardingOnDay(journeys: List<Journey>): List<Journey> =
        journeys.filter { it.departure in 0 until DAY }.distinctBy { it.key }
}

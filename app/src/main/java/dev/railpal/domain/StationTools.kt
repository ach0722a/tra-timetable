package dev.railpal.domain

import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** 選站畫面用的車站工具：縣市分組、搜尋、最近車站。純 Kotlin，可單元測試。 */
object StationTools {
    /** 左欄縣市順序（北 → 南 → 東），市縣合併顯示（新竹市＋新竹縣＝新竹）。 */
    val COUNTY_ORDER = listOf(
        "基隆", "臺北", "新北", "桃園", "新竹", "苗栗", "臺中", "彰化", "南投",
        "雲林", "嘉義", "臺南", "高雄", "屏東", "宜蘭", "花蓮", "臺東",
    )

    /** 「新竹市」「新竹縣」→「新竹」；「台中市」→「臺中」。 */
    fun countyGroup(city: String): String = city.trim().replace('台', '臺').removeSuffix("市").removeSuffix("縣")

    /** 縣市名稱不是站名時的主要車站。 */
    private val MAIN_STATION = mapOf("新北" to "板橋", "雲林" to "斗六", "南投" to "集集")

    /** 這個縣市的主要車站：同名車站（新竹、臺中…），否則照 [MAIN_STATION]。 */
    fun isMainStation(county: String, s: Station): Boolean =
        normalize(s.name) == normalize(MAIN_STATION[county] ?: county)

    /** 依縣市分組，主要車站放第一個，其餘依站碼排序；組的順序照 [COUNTY_ORDER]，其他放最後。 */
    fun byCounty(stations: List<Station>): LinkedHashMap<String, List<Station>> {
        val groups = stations.filter { it.city.isNotBlank() }.groupBy { countyGroup(it.city) }
        val out = LinkedHashMap<String, List<Station>>()
        (COUNTY_ORDER + groups.keys.filter { it !in COUNTY_ORDER }.sorted()).forEach { c ->
            groups[c]?.let { out[c] = it.sortedWith(compareBy<Station>({ s -> !isMainStation(c, s) }, { s -> s.id })) }
        }
        return out
    }

    fun normalize(s: String) = s.replace('台', '臺').trim().lowercase()

    /**
     * 打字找站：中文部分字（「新」→ 新竹、新烏日…，「台中」也找得到「臺中」）、英文（不分大小寫）、站碼。
     * 站名開頭符合的排前面，其次依站碼。
     */
    fun search(stations: List<Station>, query: String): List<Station> {
        val q = normalize(query)
        if (q.isEmpty()) return emptyList()
        return stations.filter {
            normalize(it.name).contains(q) || it.nameEn.lowercase().contains(q) || it.id == q
        }.sortedWith(
            compareBy<Station>(
                { !(normalize(it.name).startsWith(q) || it.nameEn.lowercase().startsWith(q)) },
                { it.id },
            ),
        )
    }

    /** 兩點距離（公里，haversine）。 */
    fun distanceKm(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val r = 6371.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2).pow(2) + cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2).pow(2)
        return 2 * r * asin(sqrt(a))
    }

    /** 最近的 [n] 個車站（用內建車站座標在本機計算）。 */
    fun nearest(stations: List<Station>, lat: Double, lon: Double, n: Int = 1): List<Pair<Station, Double>> =
        stations.mapNotNull { s ->
            val sLat = s.lat ?: return@mapNotNull null
            val sLon = s.lon ?: return@mapNotNull null
            s to distanceKm(lat, lon, sLat, sLon)
        }.sortedBy { it.second }.take(n)
}

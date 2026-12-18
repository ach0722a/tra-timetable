package dev.railpal.data.mock

import dev.railpal.domain.Station

/** 示範用路網：真實站名、近似里程（公里），站碼採 TDX 格式。 */
internal object MockNetwork {
    data class S(val id: String, val name: String, val en: String, val km: Double, val major: Boolean = false)

    /** 西部幹線（基隆 → 高雄，山線）。 */
    val west = listOf(
        S("0900", "基隆", "Keelung", 0.0, true),
        S("0920", "八堵", "Badu", 3.7),
        S("0930", "七堵", "Qidu", 6.2, true),
        S("0960", "汐止", "Xizhi", 13.8),
        S("0980", "南港", "Nangang", 21.9, true),
        S("0990", "松山", "Songshan", 25.0, true),
        S("1000", "臺北", "Taipei", 28.3, true),
        S("1010", "萬華", "Wanhua", 31.1),
        S("1020", "板橋", "Banqiao", 35.4, true),
        S("1040", "樹林", "Shulin", 40.4, true),
        S("1070", "鶯歌", "Yingge", 50.4),
        S("1080", "桃園", "Taoyuan", 57.6, true),
        S("1100", "中壢", "Zhongli", 67.4, true),
        S("1120", "楊梅", "Yangmei", 77.0),
        S("1160", "湖口", "Hukou", 89.9),
        S("1180", "竹北", "Zhubei", 101.5),
        S("1210", "新竹", "Hsinchu", 106.7, true),
        S("1250", "竹南", "Zhunan", 124.6, true),
        S("3160", "苗栗", "Miaoli", 137.6, true),
        S("3230", "豐原", "Fengyuan", 179.4, true),
        S("3300", "臺中", "Taichung", 197.9, true),
        S("3340", "新烏日", "Xinwuri", 207.0, true),
        S("3360", "彰化", "Changhua", 218.0, true),
        S("3370", "花壇", "Huatan", 224.0),
        S("3390", "員林", "Yuanlin", 234.0, true),
        S("3420", "田中", "Tianzhong", 248.0),
        S("3430", "二水", "Ershui", 255.0),
        S("3470", "斗六", "Douliu", 271.0, true),
        S("3480", "斗南", "Dounan", 278.0),
        S("4080", "嘉義", "Chiayi", 314.0, true),
        S("4120", "新營", "Xinying", 343.0, true),
        S("4150", "隆田", "Longtian", 357.0),
        S("4170", "善化", "Shanhua", 368.0),
        S("4220", "臺南", "Tainan", 386.0, true),
        S("4310", "岡山", "Gangshan", 414.0),
        S("4340", "新左營", "Xinzuoying", 427.0, true),
        S("4400", "高雄", "Kaohsiung", 435.0, true),
    )

    /** 東部（臺北 → 花蓮，經八堵、宜蘭線、北迴線）。里程以臺北為 0。 */
    val east = listOf(
        S("1000", "臺北", "Taipei", 0.0, true),
        S("0990", "松山", "Songshan", 3.3, true),
        S("0980", "南港", "Nangang", 6.4, true),
        S("0960", "汐止", "Xizhi", 14.5),
        S("0930", "七堵", "Qidu", 22.1, true),
        S("0920", "八堵", "Badu", 24.6),
        S("7360", "瑞芳", "Ruifang", 35.0, true),
        S("7330", "三貂嶺", "Sandiaoling", 41.0),
        S("7290", "福隆", "Fulong", 61.0, true),
        S("7230", "頭城", "Toucheng", 85.0, true),
        S("7210", "礁溪", "Jiaoxi", 92.0, true),
        S("7190", "宜蘭", "Yilan", 99.0, true),
        S("7160", "羅東", "Luodong", 108.0, true),
        S("7130", "蘇澳新", "Su'aoxin", 118.0, true),
        S("7090", "南澳", "Nan'ao", 142.0),
        S("7060", "和平", "Heping", 166.0),
        S("7030", "新城", "Xincheng", 186.0, true),
        S("7000", "花蓮", "Hualien", 202.0, true),
    )

    /** 平溪線。 */
    val pingxi = listOf(
        S("7360", "瑞芳", "Ruifang", 0.0, true),
        S("7330", "三貂嶺", "Sandiaoling", 6.0),
        S("7331", "大華", "Dahua", 9.0),
        S("7332", "十分", "Shifen", 12.0),
        S("7333", "望古", "Wanggu", 14.0),
        S("7334", "嶺腳", "Lingjiao", 16.0),
        S("7335", "平溪", "Pingxi", 17.5),
        S("7336", "菁桐", "Jingtong", 19.0),
    )

    /** 六家線。 */
    val liujia = listOf(
        S("1210", "新竹", "Hsinchu", 0.0, true),
        S("1190", "北新竹", "North Hsinchu", 1.5),
        S("1191", "千甲", "Qianjia", 3.5),
        S("1192", "新莊", "Xinzhuang", 5.0),
        S("1193", "竹中", "Zhuzhong", 7.0),
        S("1194", "六家", "Liujia", 10.0),
    )

    /** 集集線。 */
    val jiji = listOf(
        S("3430", "二水", "Ershui", 0.0, true),
        S("3431", "源泉", "Yuanquan", 3.0),
        S("3432", "濁水", "Zhuoshui", 11.0),
        S("3433", "龍泉", "Longquan", 16.0),
        S("3434", "集集", "Jiji", 20.0),
        S("3435", "水里", "Shuili", 27.0),
        S("3436", "車埕", "Checheng", 29.7),
    )

    val lines = listOf(west, east, pingxi, liujia, jiji)

    /** 車站座標（取自 TDX 車站資料），供示範模式的即時地圖。 */
    private val geo: Map<String, Pair<Double, Double>> = mapOf(
        "0900" to Pair(25.13191, 121.73837),
        "0920" to Pair(25.10838, 121.72904),
        "0930" to Pair(25.09294, 121.71415),
        "0960" to Pair(25.0679, 121.66113),
        "0980" to Pair(25.05348, 121.60706),
        "0990" to Pair(25.04927, 121.57906),
        "1000" to Pair(25.04775, 121.51711),
        "1010" to Pair(25.03339, 121.49996),
        "1020" to Pair(25.01434, 121.46377),
        "1040" to Pair(24.99123, 121.42442),
        "1070" to Pair(24.95455, 121.35517),
        "1080" to Pair(24.98888, 121.31449),
        "1100" to Pair(24.95374, 121.22589),
        "1120" to Pair(24.91427, 121.14637),
        "1160" to Pair(24.90303, 121.04412),
        "1180" to Pair(24.83919, 121.00946),
        "1210" to Pair(24.80157, 120.97157),
        "1250" to Pair(24.68654, 120.88041),
        "3160" to Pair(24.57001, 120.82233),
        "3230" to Pair(24.25438, 120.72374),
        "3300" to Pair(24.13728, 120.68691),
        "3340" to Pair(24.10937, 120.61421),
        "3360" to Pair(24.08177, 120.53854),
        "3370" to Pair(24.02502, 120.53742),
        "3390" to Pair(23.95947, 120.56977),
        "3420" to Pair(23.85843, 120.59146),
        "3430" to Pair(23.81321, 120.61805),
        "3470" to Pair(23.71184, 120.54099),
        "3480" to Pair(23.67257, 120.48089),
        "4080" to Pair(23.47915, 120.44114),
        "4120" to Pair(23.30673, 120.32307),
        "4150" to Pair(23.19271, 120.31917),
        "4170" to Pair(23.13333, 120.30653),
        "4220" to Pair(22.99681, 120.21295),
        "4310" to Pair(22.79223, 120.30004),
        "4340" to Pair(22.68754, 120.30678),
        "4400" to Pair(22.63946, 120.30292),
        "7360" to Pair(25.10872, 121.80599),
        "7330" to Pair(25.06555, 121.82257),
        "7290" to Pair(25.01595, 121.94471),
        "7230" to Pair(24.85898, 121.82258),
        "7210" to Pair(24.82703, 121.77535),
        "7190" to Pair(24.75457, 121.75803),
        "7160" to Pair(24.67791, 121.77464),
        "7130" to Pair(24.60852, 121.82735),
        "7090" to Pair(24.46342, 121.80103),
        "7060" to Pair(24.29839, 121.75344),
        "7030" to Pair(24.12756, 121.64086),
        "7000" to Pair(23.99265, 121.60131),
        "7331" to Pair(25.04998, 121.79732),
        "7332" to Pair(25.04111, 121.77514),
        "7333" to Pair(25.03445, 121.76349),
        "7334" to Pair(25.03016, 121.74795),
        "7335" to Pair(25.02571, 121.74019),
        "7336" to Pair(25.02391, 121.72391),
        "1190" to Pair(24.80875, 120.98381),
        "1191" to Pair(24.80657, 121.0034),
        "1192" to Pair(24.78811, 121.02196),
        "1193" to Pair(24.78145, 121.03141),
        "1194" to Pair(24.80766, 121.03941),
        "3431" to Pair(23.79845, 120.64211),
        "3432" to Pair(23.83467, 120.70467),
        "3433" to Pair(23.83521, 120.75014),
        "3434" to Pair(23.82647, 120.78495),
        "3435" to Pair(23.81845, 120.85332),
        "3436" to Pair(23.83263, 120.86572),
    )

    val stations: List<Station> by lazy {
        lines.flatten().distinctBy { it.id }.map {
            val g = geo[it.id]
            Station(it.id, it.name, it.en, g?.first, g?.second)
        }
    }

    /**
     * 兩站之間的近似里程：同一條線直接相減；不同線則經由共同的轉乘站（最多兩次）。
     */
    fun distanceKm(a: String, b: String): Double {
        if (a == b) return 0.0
        fun onLine(l: List<S>, id: String) = l.firstOrNull { it.id == id }
        lines.forEach { l ->
            val x = onLine(l, a)
            val y = onLine(l, b)
            if (x != null && y != null) return kotlin.math.abs(x.km - y.km)
        }
        var best = Double.MAX_VALUE
        for (la in lines) for (lb in lines) {
            val x = onLine(la, a) ?: continue
            val y = onLine(lb, b) ?: continue
            if (la === lb) continue
            for (j in la) {
                val jb = onLine(lb, j.id)
                if (jb != null) {
                    best = minOf(best, kotlin.math.abs(x.km - j.km) + kotlin.math.abs(jb.km - y.km))
                } else {
                    // 再經一條線（兩次轉乘）
                    for (lm in lines) {
                        if (lm === la || lm === lb) continue
                        val jm = onLine(lm, j.id) ?: continue
                        for (k in lm) {
                            val kb = onLine(lb, k.id) ?: continue
                            best = minOf(
                                best,
                                kotlin.math.abs(x.km - j.km) + kotlin.math.abs(jm.km - k.km) + kotlin.math.abs(kb.km - y.km),
                            )
                        }
                    }
                }
            }
        }
        return if (best == Double.MAX_VALUE) 0.0 else best
    }
}

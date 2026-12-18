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
        S("1150", "湖口", "Hukou", 89.9),
        S("1170", "竹北", "Zhubei", 101.5),
        S("1210", "新竹", "Hsinchu", 106.7, true),
        S("1250", "竹南", "Zhunan", 124.6, true),
        S("3160", "苗栗", "Miaoli", 137.6, true),
        S("3230", "豐原", "Fengyuan", 179.4, true),
        S("3300", "臺中", "Taichung", 197.9, true),
        S("3340", "新烏日", "Xinwuri", 207.0, true),
        S("3360", "彰化", "Changhua", 218.0, true),
        S("3390", "員林", "Yuanlin", 234.0, true),
        S("3430", "田中", "Tianzhong", 248.0),
        S("3450", "二水", "Ershui", 255.0),
        S("3470", "斗六", "Douliu", 271.0, true),
        S("3480", "斗南", "Dounan", 278.0),
        S("4080", "嘉義", "Chiayi", 314.0, true),
        S("4120", "新營", "Xinying", 343.0, true),
        S("4160", "隆田", "Longtian", 357.0),
        S("4190", "善化", "Shanhua", 368.0),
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
        S("7240", "頭城", "Toucheng", 85.0, true),
        S("7210", "礁溪", "Jiaoxi", 92.0, true),
        S("7190", "宜蘭", "Yilan", 99.0, true),
        S("7160", "羅東", "Luodong", 108.0, true),
        S("7130", "蘇澳新", "Su'aoxin", 118.0, true),
        S("7080", "南澳", "Nan'ao", 142.0),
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
        S("1193", "千甲", "Qianjia", 3.5),
        S("1194", "新莊", "Xinzhuang", 5.0),
        S("1203", "竹中", "Zhuzhong", 7.0),
        S("1204", "六家", "Liujia", 10.0),
    )

    /** 集集線。 */
    val jiji = listOf(
        S("3450", "二水", "Ershui", 0.0, true),
        S("3431", "源泉", "Yuanquan", 3.0),
        S("3432", "濁水", "Zhuoshui", 11.0),
        S("3433", "龍泉", "Longquan", 16.0),
        S("3434", "集集", "Jiji", 20.0),
        S("3435", "水里", "Shuili", 27.0),
        S("3436", "車埕", "Checheng", 29.7),
    )

    val lines = listOf(west, east, pingxi, liujia, jiji)

    val stations: List<Station> by lazy {
        lines.flatten().distinctBy { it.id }.map { Station(it.id, it.name, it.en) }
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

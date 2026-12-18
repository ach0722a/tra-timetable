package dev.railpal.domain

/** 原始停靠資料（TDX 的 "HH:mm" 字串）。 */
data class RawStop(
    val stationId: String,
    val arrival: String?,
    val departure: String?,
)

object TimeParser {
    private val pattern = Regex("""^\s*(\d{1,2}):(\d{2})(?::(\d{2}))?\s*$""")

    /** "06:05" / "6:05" / "06:05:00" → 365。允許 24~47 時（部分資料以 24:xx 表示跨日）。 */
    fun parseHm(text: String): Int {
        val m = pattern.matchEntire(text) ?: throw IllegalArgumentException("無效時間格式")
        val h = m.groupValues[1].toInt()
        val min = m.groupValues[2].toInt()
        require(h in 0..47 && min in 0..59) { "時間超出範圍" }
        return h * 60 + min
    }

    fun parseHmOrNull(text: String?): Int? =
        if (text.isNullOrBlank()) null else runCatching { parseHm(text) }.getOrNull()

    /**
     * 把一個車次的停靠站時刻轉成單調遞增的分鐘數。
     * 跨午夜的列車（例如 23:50 → 00:20）後續時刻會加上 1440。
     * 缺到站或離站時間時以另一個補上；兩者皆缺的停靠站會被略過。
     */
    fun normalizeStops(raw: List<RawStop>): List<StopTime> {
        val result = ArrayList<StopTime>(raw.size)
        var offset = 0
        var last = -1
        for (r in raw) {
            val a0 = parseHmOrNull(r.arrival)
            val d0 = parseHmOrNull(r.departure)
            if (a0 == null && d0 == null) continue
            var arr = (a0 ?: d0!!) + offset
            if (last >= 0 && arr < last) {
                offset += 1440
                arr += 1440
            }
            var dep = (d0 ?: a0!!) + offset
            if (dep < arr) {
                offset += 1440
                dep += 1440
            }
            result += StopTime(r.stationId, arr, dep)
            last = dep
        }
        return result
    }

    /** 1505 → "01:05"（跨日只顯示鐘面時間）。 */
    fun format(minutes: Int): String {
        val m = ((minutes % 1440) + 1440) % 1440
        return "%02d:%02d".format(m / 60, m % 60)
    }

    /** 125 → "2小時05分"；45 → "45分"。 */
    fun duration(minutes: Int): String {
        val h = minutes / 60
        val m = minutes % 60
        return if (h > 0) "${h}小時%02d分".format(m) else "${m}分"
    }
}

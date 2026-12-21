package dev.railpal.domain

/**
 * 首頁最愛卡與桌面 Widget 共用的「這一列是什麼」小標與轉乘說明（純 Kotlin，便於單元測試）。
 *
 * - 你常搭：使用者收藏的最愛車次（直達）
 * - 轉乘方案：需換車的行程（同一趟兩段）
 * - 下一班／再下一班：其餘直達班次依出發先後
 */
object RowLabels {
    const val FAVORITE = "你常搭"
    const val NEXT = "下一班"
    const val LATER = "再下一班"
    const val TRANSFER = "轉乘方案"
    const val PAID = "已付款"

    /** 依列表順序為每一列產生小標。 */
    fun labels(journeys: List<Journey>, favoriteTrainNos: Set<String>): List<String> {
        var directSeen = 0
        return journeys.map { j ->
            when {
                !j.isDirect -> TRANSFER
                j.legs.first().trip.trainNo in favoriteTrainNos -> FAVORITE
                else -> if (directSeen++ == 0) NEXT else LATER
            }
        }
    }

    /** 轉乘各段車種＋車次（例：「① 區間 2253 → ② 自強3000 121」）；直達回傳 null。 */
    fun transferLegsText(journey: Journey): String? {
        if (journey.isDirect) return null
        return journey.legs.mapIndexed { i, leg ->
            "${circled(i + 1)} ${leg.trip.displayTypeName} ${leg.trip.trainNo}"
        }.joinToString(" → ")
    }

    /** 轉乘站與等待時間（例：「新竹轉車 · 等 9 分」）；直達回傳 null。 */
    fun transferStationText(journey: Journey, stationName: (String) -> String?): String? {
        if (journey.isDirect) return null
        val names = journey.transferStationIds.map { stationName(it) ?: it }
        val waits = journey.waits
        return names.mapIndexed { i, n ->
            val w = waits.getOrNull(i)
            if (w != null && w > 0) "${n}轉車 · 等 $w 分" else "${n}轉車"
        }.joinToString("，")
    }

    /** 極小 Widget 用的一行轉乘摘要（例：「①121 → ②2173 臺中轉」）；直達回傳 null。 */
    fun transferShortText(journey: Journey, stationName: (String) -> String?): String? {
        if (journey.isDirect) return null
        val nos = journey.legs.mapIndexed { i, leg -> "${circled(i + 1)}${leg.trip.trainNo}" }.joinToString(" → ")
        val at = journey.transferStationIds.joinToString("、") { stationName(it) ?: it }
        return "$nos ${at}轉"
    }

    fun circled(n: Int): String = when (n) {
        1 -> "①"
        2 -> "②"
        3 -> "③"
        4 -> "④"
        else -> "($n)"
    }

    /** 設定頁行事曆讀取狀態文字。 */
    fun calendarScanStatus(lastScan: String?, paidCount: Int): String =
        if (lastScan == null) "尚未讀取行事曆" else "上次讀行事曆 $lastScan，找到 $paidCount 筆已付款訂票"

    /** 設定頁「已隱藏 N 張票 · 全部顯示」左側文字；N=0 回 null（不顯示這行）。 */
    fun hiddenTicketsLabel(count: Int): String? =
        if (count <= 0) null else "已隱藏 $count 張票"
}

package dev.railpal.domain

/**
 * 開車前後用通知問「你在這班車上嗎？」（審查 I8）。不用位置：只看手機上的車票、最愛車次和時刻表。
 * 主人按「是」才開始搭乘中模式（從通知按下去，Android 12 起也允許啟動前景服務）。
 */
object BoardingPrompt {
    /** 開車前幾分鐘開始問。背景檢查約每 15 分鐘一次，所以視窗要比 15 分鐘寬。 */
    const val BEFORE_MIN = 15

    /** 開車後幾分鐘內還會問（剛上車才想到）。 */
    const val AFTER_MIN = 10

    /** 只問明確會搭的車：行事曆車票與最愛車次（最愛路線、查詢歷史的車太多，不問）。 */
    val ASK_SOURCES = setOf(CandidateSource.CALENDAR_BOOKING, CandidateSource.FAVORITE_TRAIN)

    /**
     * 選出現在要問的那一班：在 [開車前 BEFORE_MIN, 開車後 AFTER_MIN]（含誤點）內、還沒問過，
     * 車票優先，其次離開車時間最近的。
     */
    fun pick(
        candidates: List<CandidateTrip>,
        delays: Map<String, Int>,
        nowMin: Int,
        alreadyAsked: (CandidateTrip) -> Boolean,
    ): CandidateTrip? = candidates
        .filter { it.source in ASK_SOURCES }
        .mapNotNull { c ->
            val i = c.trip.indexOf(c.originStationId)
            if (i < 0 || i >= c.trip.stops.lastIndex) return@mapNotNull null
            val dep = c.trip.stops[i].departure + (delays[c.trip.trainNo] ?: 0).coerceAtLeast(0)
            val diff = nowMin - dep
            if (diff < -BEFORE_MIN || diff > AFTER_MIN) null else c to kotlin.math.abs(diff)
        }
        .filterNot { alreadyAsked(it.first) }
        .sortedWith(compareBy({ if (it.first.source == CandidateSource.CALENDAR_BOOKING) 0 else 1 }, { it.second }))
        .firstOrNull()?.first
}

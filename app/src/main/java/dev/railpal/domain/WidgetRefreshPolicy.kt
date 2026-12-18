package dev.railpal.domain

/** 桌面 Widget 動態更新模式。 */
enum class WidgetRefreshMode {
    /** 搭乘中：由 RidingForegroundService 每 90 秒抓全線即時動態時順帶用本機快取更新 Widget（0 額外 API 呼叫）。 */
    RIDING_SYNC,
    /** 下一班車 25 分鐘內發車：每 2 分鐘單次排程快速更新誤點與預計抵達時間，時間窗過後自動降回省電模式。 */
    FAST_UPCOMING,
    /** 平常省電模式：維持 15 分鐘背景週期（桌面無 Widget 時為 0 呼叫）。 */
    NORMAL_POWER_SAVE,
}

data class WidgetRefreshDecision(
    val mode: WidgetRefreshMode,
    val intervalSeconds: Int,
    val nextTrainMinutesAway: Int?,
    /** 是否需要啟動額外的快速單次排程（僅 FAST_UPCOMING 且桌面有 Widget 時為 true）。 */
    val scheduleFastWakeup: Boolean,
)

/**
 * Widget 動態更新頻率與 TDX 限流守衛策略（純 Kotlin，可完整單元測試）。
 */
object WidgetRefreshPolicy {
    /** 距離下一班車發車（含誤點）在此分鐘數內時啟用快速模式。 */
    const val FAST_WINDOW_MINUTES = 25
    /** 快速模式更新間隔（2 分鐘 = 120 秒）。 */
    const val FAST_INTERVAL_SECONDS = 120
    /** 搭乘中前景服務即時動態更新間隔（90 秒，對齊 TraRepository.LIVE_TTL_MS）。 */
    const val RIDING_INTERVAL_SECONDS = 90
    /** 平常省電模式更新間隔（15 分鐘 = 900 秒）。 */
    const val NORMAL_INTERVAL_SECONDS = 900
    /** TDX 帳號硬性限流：每分鐘 5 次。 */
    const val TDX_RATE_LIMIT_PER_MIN = 5.0

    /**
     * 依目前桌面是否有 Widget、是否搭乘中，以及各 Widget 路線下一班車的「預計發車分鐘數（已加誤點）」，
     * 決定當前的更新頻率模式。
     */
    fun decide(
        hasActiveWidgets: Boolean,
        isRiding: Boolean,
        upcomingEffectiveDeparturesMin: List<Int>,
        nowMin: Int,
    ): WidgetRefreshDecision {
        if (!hasActiveWidgets) {
            return WidgetRefreshDecision(
                mode = WidgetRefreshMode.NORMAL_POWER_SAVE,
                intervalSeconds = NORMAL_INTERVAL_SECONDS,
                nextTrainMinutesAway = null,
                scheduleFastWakeup = false,
            )
        }
        if (isRiding) {
            // 搭乘中由前景服務同步推送本機快取至 Widget，不另外排快刷，避免重複打 TDX API
            return WidgetRefreshDecision(
                mode = WidgetRefreshMode.RIDING_SYNC,
                intervalSeconds = RIDING_INTERVAL_SECONDS,
                nextTrainMinutesAway = nearestUpcomingMinutes(upcomingEffectiveDeparturesMin, nowMin),
                scheduleFastWakeup = false,
            )
        }
        val minAway = nearestUpcomingMinutes(upcomingEffectiveDeparturesMin, nowMin)
        return if (minAway != null && minAway in 0..FAST_WINDOW_MINUTES) {
            WidgetRefreshDecision(
                mode = WidgetRefreshMode.FAST_UPCOMING,
                intervalSeconds = FAST_INTERVAL_SECONDS,
                nextTrainMinutesAway = minAway,
                scheduleFastWakeup = true,
            )
        } else {
            WidgetRefreshDecision(
                mode = WidgetRefreshMode.NORMAL_POWER_SAVE,
                intervalSeconds = NORMAL_INTERVAL_SECONDS,
                nextTrainMinutesAway = minAway,
                scheduleFastWakeup = false,
            )
        }
    }

    /** 找出距離現在最近且尚未發車（diff >= 0）的分鐘數，正確處理跨午夜。 */
    fun nearestUpcomingMinutes(effectiveDeparturesMin: List<Int>, nowMin: Int): Int? =
        effectiveDeparturesMin
            .map { dep -> TrainEta.circularMinuteDiff(nowMin, dep) }
            .filter { it >= 0 }
            .minOrNull()

    /**
     * 估算在共用 [TraRepository.LIVE_TTL_MS]（90 秒快取）下，搭乘中＋Widget 合計的最高每分鐘 TDX API 呼叫率。
     * - 搭乘中：前景服務每 90 秒 1 次（Widget 吃本機快取 = 0 額外呼叫）→ 0.67 次／分
     * - 非搭乘中＋快開車：Widget 每 120 秒 1 次 → 0.50 次／分
     * - 平常模式：每 900 秒 1 次 → 0.067 次／分
     * - 嚴格遠低於 TDX 每分鐘 5 次限流。
     */
    fun maxCallsPerMinute(mode: WidgetRefreshMode, hasActiveWidgets: Boolean = true, isRiding: Boolean = false): Double {
        if (!hasActiveWidgets && !isRiding) return 0.0
        return when {
            isRiding || mode == WidgetRefreshMode.RIDING_SYNC -> 60.0 / RIDING_INTERVAL_SECONDS
            mode == WidgetRefreshMode.FAST_UPCOMING -> 60.0 / FAST_INTERVAL_SECONDS
            else -> 60.0 / NORMAL_INTERVAL_SECONDS
        }
    }
}

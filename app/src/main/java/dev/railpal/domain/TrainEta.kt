package dev.railpal.domain

/** Widget 抵達時間顯示格式（純資料，供 Glance Widget、設定頁預覽與單元測試共用）。 */
data class WidgetArrivalDisplay(
    /** 預計抵達時間（已加上誤點並正確跨午夜，例如 23:49 + 20 分 = "00:09"）。 */
    val estimatedTime: String,
    /** 表定抵達時間（未加誤點）。 */
    val scheduledTime: String,
    /** 是否為誤點狀態（delayMinutes > 0）。 */
    val delayed: Boolean,
    /** 寬版／主角卡顯示文字（準點 "→ 21:08"；誤點 "→ 預計 00:09"）。 */
    val heroText: String,
    /** 窄版 2×3 次要卡精簡顯示文字（準點 "→21:08"；誤點 "→00:09" 搭配紅色粗體，絕不擠爆斷字）。 */
    val compactText: String,
    /** 寬版單行次要卡顯示文字（準點 "→21:08"；誤點 "→預計00:09"）。 */
    val wideSecondaryText: String,
)

/**
 * 列車預計抵達／發車時間計算工具（純 Kotlin，無 Android 依賴）。
 * 所有時刻以「營運日 00:00 起算的分鐘數」計算，跨午夜自動以 mod 1440 格式化為 24 小時制 HH:mm。
 */
object TrainEta {
    /** 計算加上誤點後的營運日分鐘數（負值誤點視為 0）。 */
    fun estimatedMinutes(scheduledMinutes: Int, delayMinutes: Int?): Int =
        scheduledMinutes + (delayMinutes?.coerceAtLeast(0) ?: 0)

    /** 計算加上誤點後的 24 小時制時間字串（例：23:49 + 20 分 → "00:09"）。 */
    fun formatEstimatedTime(scheduledMinutes: Int, delayMinutes: Int?): String =
        TimeParser.format(estimatedMinutes(scheduledMinutes, delayMinutes))

    /** 直接對 "HH:mm" 字串加上誤點分鐘數並處理跨午夜（例：addMinutes("23:49", 20) == "00:09"）。 */
    fun addMinutes(scheduledHm: String, delayMinutes: Int?): String =
        formatEstimatedTime(TimeParser.parseHm(scheduledHm), delayMinutes)

    fun isDelayed(delayMinutes: Int?): Boolean = delayMinutes != null && delayMinutes > 0

    /** 產生 Widget 抵達時間顯示規格（準點維持清爽灰字，誤點顯示加誤點後預計時間並改紅／橘強調）。 */
    fun widgetArrivalDisplay(scheduledArrivalMinutes: Int, delayMinutes: Int?): WidgetArrivalDisplay {
        val scheduled = TimeParser.format(scheduledArrivalMinutes)
        val delayed = isDelayed(delayMinutes)
        val estimated = formatEstimatedTime(scheduledArrivalMinutes, delayMinutes)
        return WidgetArrivalDisplay(
            estimatedTime = estimated,
            scheduledTime = scheduled,
            delayed = delayed,
            heroText = if (delayed) "→ 預計 $estimated" else "→ $scheduled",
            compactText = if (delayed) "→$estimated" else "→$scheduled",
            wideSecondaryText = if (delayed) "→預計$estimated" else "→$scheduled",
        )
    }

    /** 營運日兩個鐘面分鐘數之間的最短循環差值（回傳 [-720, +720]；b - a）。 */
    fun circularMinuteDiff(fromMin: Int, toMin: Int): Int {
        val a = ((fromMin % 1440) + 1440) % 1440
        val b = ((toMin % 1440) + 1440) % 1440
        var diff = b - a
        if (diff > 720) diff -= 1440
        if (diff < -720) diff += 1440
        return diff
    }

    /**
     * 計算從 [nowMin]（0..1439）起算，距離目標時刻 [targetMin]（可大於 1440）還剩幾分鐘。
     * 正值表示尚未抵達／發車，負值表示已過幾分鐘。
     */
    fun minutesFromNow(targetMin: Int, nowMin: Int, tripStartMin: Int = targetMin): Int {
        val normNow = ((nowMin % 1440) + 1440) % 1440
        val adjustedNow = if (tripStartMin >= 720 && normNow < tripStartMin - 360) normNow + 1440 else normNow
        return targetMin - adjustedNow
    }
}

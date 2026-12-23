package dev.railpal.domain

import java.time.LocalDate

/**
 * 首頁查詢日期（審查 S3）：「今天」會跟著日子走；使用者指定的日期維持不變，直到那天已經過去。
 *
 * - [pinned] 為 null 表示「今天」。
 * - [timeMinutes] 為 null 表示「現在」；指定時間只對當天有效，過了一天就改回「現在」。
 */
data class QueryDate(
    val date: LocalDate,
    val pinned: LocalDate? = null,
    val timeMinutes: Int? = null,
) {
    val followsToday: Boolean get() = pinned == null

    /** 使用者選了某一天；選的是今天就當作「今天」。 */
    fun pick(d: LocalDate, today: LocalDate): QueryDate =
        if (d == today) QueryDate(today, null, timeMinutes) else QueryDate(d, d, timeMinutes)

    /** 回到前景、跨日或每分鐘呼叫：「今天」換成新的一天；指定日期已過也改回今天。 */
    fun roll(today: LocalDate): QueryDate = when {
        pinned != null && !pinned.isBefore(today) -> if (date == pinned) this else copy(date = pinned)
        date == today && pinned == null -> this
        else -> QueryDate(today, null, null)
    }

    companion object {
        fun today(today: LocalDate) = QueryDate(today)
    }
}

package dev.railpal.domain

import java.time.LocalDate

/**
 * 主人手動隱藏（退票或不搭了）的已付款車票：以「訂票代碼＋乘車日」為鍵存在本機。
 * 被隱藏的票不再出現在首頁、Widget 與自動偵測上車候選；乘車日過了 30 天才清掉紀錄。
 */
object HiddenTickets {
    private const val SEP = "@"

    fun key(bookingCode: String, date: LocalDate): String = "${bookingCode.trim()}$SEP$date"

    fun key(booking: PaidCalendarBooking): String = key(booking.bookingCode, booking.date)

    /** 拆回（訂票代碼, 乘車日）；格式不符回 null。 */
    fun parseKey(key: String): Pair<String, LocalDate>? {
        val idx = key.lastIndexOf(SEP)
        if (idx <= 0) return null
        val date = runCatching { LocalDate.parse(key.substring(idx + 1)) }.getOrNull() ?: return null
        return key.substring(0, idx) to date
    }

    fun isHidden(booking: PaidCalendarBooking, hidden: Set<String>): Boolean = key(booking) in hidden

    /** 濾掉已隱藏的已付款車票。 */
    fun filterVisible(bookings: List<PaidCalendarBooking>, hidden: Set<String>): List<PaidCalendarBooking> =
        if (hidden.isEmpty()) bookings else bookings.filterNot { isHidden(it, hidden) }

    /** 濾掉與已隱藏車票同代碼同日的舊版「台鐵付款提醒」，避免隱藏後改由備援卡片冒出來。 */
    fun filterLegacy(bookings: List<ParsedCalendarBooking>, hidden: Set<String>): List<ParsedCalendarBooking> =
        if (hidden.isEmpty()) bookings else bookings.filterNot { key(it.bookingCode, it.rideDate) in hidden }

    /**
     * 只保留行事曆中仍存在的隱藏紀錄：[present] 是本次掃描行事曆讀到的所有訂票鍵（含已過期者）。
     * 行事曆事件被刪掉（或已移出掃描範圍）時，該筆隱藏紀錄就會被清掉。
     */
    fun prune(hidden: Set<String>, present: Set<String>): Set<String> = hidden.intersect(present)

    /** 隱藏紀錄保留到乘車日後這麼多天（比自動記錄搭車往前找的 7 天長得多）。 */
    const val KEEP_DAYS_AFTER_RIDE = 30L

    /**
     * 只清掉乘車日已過很久的隱藏紀錄（審查 I4）。不再依「這次掃描行事曆有沒有讀到」決定：
     * 行事曆重新同步或查詢失敗時讀到空的，不能讓「不搭了」的票又跑回來。格式不符的鍵保留。
     */
    fun pruneExpired(hidden: Set<String>, today: LocalDate, keepDays: Long = KEEP_DAYS_AFTER_RIDE): Set<String> =
        hidden.filterTo(LinkedHashSet()) { k ->
            val date = parseKey(k)?.second ?: return@filterTo true
            !date.isBefore(today.minusDays(keepDays))
        }
}

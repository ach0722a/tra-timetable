package dev.railpal.domain

import dev.railpal.data.JourneyOption
import dev.railpal.data.db.FavoriteTrainEntity
import kotlinx.serialization.Serializable
import java.time.LocalDate
import java.time.ZonedDateTime

/**
 * 主人在 App 內對某班車點選「訂票」時於手機本機記錄的待配對項目（絕不上傳、絕不寫 log）。
 * 超過 7 天（7 × 24 小時）仍未對上行事曆付款提醒時自動清除。
 */
@Serializable
data class PendingBooking(
    /** ISO 格式乘車日（yyyy-MM-dd）。 */
    val rideDate: String,
    val originId: String,
    val destId: String,
    val trainNo: String,
    val tappedAtMs: Long,
) {
    val date: LocalDate? get() = runCatching { LocalDate.parse(rideDate) }.getOrNull()

    companion object {
        fun of(
            rideDate: LocalDate,
            originId: String,
            destId: String,
            trainNo: String,
            tappedAtMs: Long,
        ) = PendingBooking(
            rideDate = rideDate.toString(),
            originId = originId.trim(),
            destId = destId.trim(),
            trainNo = trainNo.trim(),
            tappedAtMs = tappedAtMs,
        )
    }
}

/** 行事曆訂票車次判斷結果來源（依嚴格四層優先序）。 */
enum class CalendarTripResolution {
    /** (a) 主人曾為此訂票代碼手動選過車次（最高優先）。 */
    USER_SELECTED,
    /** (b1) 7 天內有效的待訂票中，與行事曆「日期＋起訖站」相同且剛好按過 1 班 → 自動配對。 */
    PENDING_SINGLE,
    /** (b2) 7 天內有效的待訂票中，與行事曆「日期＋起訖站」相同且按過多班 → 採最後按的那班並提示可一鍵更改。 */
    PENDING_MULTIPLE,
    /** (c) 我的最愛車次中，符合該起訖站且於乘車日行駛者剛好唯一 1 班。 */
    FAVORITE_AUTO,
    /** (d) 無法自動確定（0 班或多班符合），請主人點選車次。 */
    NEEDS_SELECTION,
}

/** 經車次判斷後的行事曆預訂行程。 */
data class ResolvedCalendarTrip(
    val booking: ParsedCalendarBooking,
    val resolution: CalendarTripResolution,
    val option: JourneyOption? = null,
) {
    val isResolved: Boolean get() = option != null && resolution != CalendarTripResolution.NEEDS_SELECTION
    val inferredFromMultiplePending: Boolean get() = resolution == CalendarTripResolution.PENDING_MULTIPLE
    val directLeg: Leg? get() = option?.journey?.legs?.firstOrNull()
    val trainNo: String? get() = directLeg?.trip?.trainNo
}

/** 桌面 Widget 應優先顯示的預訂班次與頂部狀態標籤。 */
data class WidgetBookingSelection(
    val trip: ResolvedCalendarTrip,
    /** 例如「即將搭乘 · 今日」「即將搭乘 · 明晚」「即將搭乘 · 明日」。 */
    val badgeLabel: String,
    val isToday: Boolean,
)

/**
 * 行事曆預訂車次判斷引擎（純 Kotlin，無 Android 依賴）：
 * (a) 主人曾對這個訂票代碼手動選過車次 → 直接採用（若該車次已不在當日時刻表則優雅退回下一步）。
 * (b) 7 天內有效的「待訂票」中，與行事曆事件「日期＋起訖站」相同：
 *     - 剛好按過 1 班 → 直接配對認定該班（[CalendarTripResolution.PENDING_SINGLE]）。
 *     - 按過多班 → 採用最後按（`tappedAtMs` 最新）的那班（[CalendarTripResolution.PENDING_MULTIPLE]），
 *       首頁卡片顯示「認定 XXX 次，點此更改」。
 * (c) 我的最愛車次自動命中 → 符合該段起訖站且於乘車日確實有行駛者剛好 1 班時自動採用。
 * (d) 都不行 → 標記為 [CalendarTripResolution.NEEDS_SELECTION] 待選車次。
 */
object CalendarTripResolver {
    /** 乘車前一天開始在桌面 Widget 顯示預訂班次的小時門檻（18:00 起）。 */
    const val EVE_WIDGET_START_HOUR = 18

    /** 待訂票有效期限：7 天（7 × 24 小時）。超過即自動丟掉不再參與配對。 */
    const val PENDING_BOOKING_TTL_MS = 7L * 24L * 60L * 60L * 1000L

    /** 過濾掉超過 [ttlMs]（預設 7 天）的待訂票。 */
    fun pruneExpiredPending(
        pendingBookings: List<PendingBooking>,
        nowMs: Long,
        ttlMs: Long = PENDING_BOOKING_TTL_MS,
    ): List<PendingBooking> = pendingBookings.filter { p ->
        val age = nowMs - p.tappedAtMs
        age <= ttlMs
    }

    /** 寫入或更新一筆待訂票（同日期＋起訖＋車次更新 tappedAtMs），並同步清掉超過 7 天的舊紀錄。 */
    fun upsertPending(
        existing: List<PendingBooking>,
        incoming: PendingBooking,
        nowMs: Long,
        ttlMs: Long = PENDING_BOOKING_TTL_MS,
    ): List<PendingBooking> {
        val fresh = pruneExpiredPending(existing, nowMs, ttlMs)
        val normIncomingNo = normalizeTrainNo(incoming.trainNo)
        val filtered = fresh.filterNot {
            it.rideDate == incoming.rideDate &&
                it.originId == incoming.originId &&
                it.destId == incoming.destId &&
                normalizeTrainNo(it.trainNo) == normIncomingNo
        }
        return filtered + incoming
    }

    fun resolve(
        booking: ParsedCalendarBooking,
        savedTrainNo: String?,
        favoriteTrains: List<FavoriteTrainEntity>,
        tripsForDate: List<Trip>,
        fareTable: Map<FareClass, Int>? = null,
        pendingBookings: List<PendingBooking> = emptyList(),
        nowMs: Long = System.currentTimeMillis(),
    ): ResolvedCalendarTrip {
        val byNo = tripsForDate.associateBy { normalizeTrainNo(it.trainNo) }

        // (a) 主人曾對此訂票代碼手動選過車次（最高優先）
        if (!savedTrainNo.isNullOrBlank()) {
            val savedTrip = byNo[normalizeTrainNo(savedTrainNo)]
            val opt = savedTrip?.let { buildDirectOption(it, booking.origin.id, booking.dest.id, fareTable) }
            if (opt != null) {
                return ResolvedCalendarTrip(
                    booking = booking,
                    resolution = CalendarTripResolution.USER_SELECTED,
                    option = opt,
                )
            }
        }

        // (b) 7 天內有效的「待訂票」中，與行事曆事件的日期＋起訖站相同
        val rideDateStr = booking.rideDate.toString()
        val matchedPendingByTrain = LinkedHashMap<String, Pair<PendingBooking, JourneyOption>>()
        for (p in pruneExpiredPending(pendingBookings, nowMs)) {
            if (p.rideDate != rideDateStr || p.originId != booking.origin.id || p.destId != booking.dest.id) continue
            val normNo = normalizeTrainNo(p.trainNo)
            val trip = byNo[normNo] ?: continue
            val opt = buildDirectOption(trip, booking.origin.id, booking.dest.id, fareTable) ?: continue
            val prev = matchedPendingByTrain[normNo]
            if (prev == null || p.tappedAtMs >= prev.first.tappedAtMs) {
                matchedPendingByTrain[normNo] = p to opt
            }
        }
        if (matchedPendingByTrain.isNotEmpty()) {
            val sorted = matchedPendingByTrain.values.sortedByDescending { it.first.tappedAtMs }
            val chosen = sorted.first().second
            val resolution = if (sorted.size == 1) {
                CalendarTripResolution.PENDING_SINGLE
            } else {
                CalendarTripResolution.PENDING_MULTIPLE
            }
            return ResolvedCalendarTrip(
                booking = booking,
                resolution = resolution,
                option = chosen,
            )
        }

        // (c) 我的最愛車次自動命中：起訖站符合且在乘車日確實有行駛者「剛好只有 1 班」
        val matchingFavorites = favoriteTrains
            .filter { it.originId == booking.origin.id && it.destId == booking.dest.id }
            .map { normalizeTrainNo(it.trainNo) }
            .distinct()
            .mapNotNull { no ->
                val trip = byNo[no] ?: return@mapNotNull null
                buildDirectOption(trip, booking.origin.id, booking.dest.id, fareTable)
            }

        if (matchingFavorites.size == 1) {
            return ResolvedCalendarTrip(
                booking = booking,
                resolution = CalendarTripResolution.FAVORITE_AUTO,
                option = matchingFavorites.first(),
            )
        }

        // (d) 0 班或多班 → 待選車次
        return ResolvedCalendarTrip(
            booking = booking,
            resolution = CalendarTripResolution.NEEDS_SELECTION,
            option = null,
        )
    }

    /** 列出某乘車日該段起訖站的所有直達班次（供「選車次畫面」使用，依發車時間排序）。 */
    fun directOptionsForBooking(
        booking: ParsedCalendarBooking,
        tripsForDate: List<Trip>,
        fareTable: Map<FareClass, Int>? = null,
    ): List<JourneyOption> = tripsForDate
        .mapNotNull { trip -> buildDirectOption(trip, booking.origin.id, booking.dest.id, fareTable) }
        .sortedBy { it.journey.departure }

    /**
     * 選出桌面 Widget 此刻應優先顯示的預訂車次：
     * - 僅納入已認出車次（[ResolvedCalendarTrip.isResolved]）的預訂。
     * - 乘車當天（`rideDate == today`）：發車前與行駛中（預計抵達時間 >= 現在）皆優先顯示，標籤「即將搭乘 · 今日」。
     * - 乘車前一天（`rideDate == today + 1`）：晚上 [EVE_WIDGET_START_HOUR]（18:00）起優先顯示，
     *   若該班次為 18:00 後發車標示「即將搭乘 · 明晚」，其餘標示「即將搭乘 · 明日」。
     * - 更早（例如 2 天或 5 天前，或前一天 18:00 前）絕不搶佔桌面 Widget。
     */
    fun selectForWidget(
        resolved: List<ResolvedCalendarTrip>,
        now: ZonedDateTime,
        liveDelaysByTrainNo: Map<String, Int> = emptyMap(),
    ): WidgetBookingSelection? {
        val today = now.toLocalDate()
        val tomorrow = today.plusDays(1)
        val nowMin = now.hour * 60 + now.minute

        val candidates = resolved
            .filter { it.isResolved && it.directLeg != null }
            .mapNotNull { item ->
                val leg = item.directLeg ?: return@mapNotNull null
                when (item.booking.rideDate) {
                    today -> {
                        val delay = (liveDelaysByTrainNo[leg.trip.trainNo] ?: 0).coerceAtLeast(0)
                        val effectiveArrival = leg.arrival + delay
                        if (effectiveArrival >= nowMin) {
                            WidgetBookingSelection(
                                trip = item,
                                badgeLabel = "即將搭乘 · 今日",
                                isToday = true,
                            )
                        } else {
                            null
                        }
                    }
                    tomorrow -> {
                        if (now.hour >= EVE_WIDGET_START_HOUR) {
                            val label = if (leg.departure >= EVE_WIDGET_START_HOUR * 60) {
                                "即將搭乘 · 明晚"
                            } else {
                                "即將搭乘 · 明日"
                            }
                            WidgetBookingSelection(
                                trip = item,
                                badgeLabel = label,
                                isToday = false,
                            )
                        } else {
                            null
                        }
                    }
                    else -> null
                }
            }

        return candidates.minWithOrNull(
            compareBy<WidgetBookingSelection> { it.trip.booking.rideDate }
                .thenBy { it.trip.directLeg?.departure ?: Int.MAX_VALUE }
                .thenBy { it.trip.booking.bookingCode },
        )
    }

    /**
     * 取出乘車日為 [date] 且已認出車次的預訂班次，轉為自動偵測上車最高優先候選（[CandidateSource.CALENDAR_BOOKING]）。
     */
    fun ridingCandidatesForDate(
        resolved: List<ResolvedCalendarTrip>,
        date: LocalDate,
    ): List<CandidateTrip> = resolved
        .filter { it.isResolved && it.booking.rideDate == date }
        .mapNotNull { item ->
            val leg = item.directLeg ?: return@mapNotNull null
            CandidateTrip(
                trip = leg.trip,
                originStationId = item.booking.origin.id,
                searchDestId = item.booking.dest.id,
                favoriteRouteDestId = null,
                source = CandidateSource.CALENDAR_BOOKING,
            )
        }

    private fun buildDirectOption(
        trip: Trip,
        originId: String,
        destId: String,
        fareTable: Map<FareClass, Int>?,
    ): JourneyOption? {
        val fromIdx = trip.indexOf(originId)
        val toIdx = trip.indexOf(destId)
        if (fromIdx < 0 || toIdx <= fromIdx) return null
        val leg = Leg(trip, fromIdx, toIdx)
        val fare = fareTable?.get(trip.fareClass)
        return JourneyOption(Journey(listOf(leg)), fare, fareApprox = false)
    }

    private fun normalizeTrainNo(no: String): String = no.trim().trimStart('0').ifEmpty { "0" }
}

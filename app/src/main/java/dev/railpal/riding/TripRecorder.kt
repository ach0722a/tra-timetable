package dev.railpal.riding

import android.content.Context
import dev.railpal.data.CalendarBookingScanner
import dev.railpal.data.TraRepository
import dev.railpal.data.db.TripRecordEntity
import dev.railpal.domain.AutoEndReason
import dev.railpal.domain.HiddenTickets
import dev.railpal.domain.LocatedRide
import dev.railpal.domain.RidingEnd
import dev.railpal.domain.RidingOutcome
import dev.railpal.domain.RidingTracker
import dev.railpal.domain.TraBookingV1Parser
import dev.railpal.domain.TripRules
import dev.railpal.domain.TripSource
import dev.railpal.domain.TripStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDateTime
import java.util.UUID

/**
 * 自動記錄搭車：搭乘中結束時、以及已付款車票過了抵達時間後各記一筆。
 * 全部用手機上已有的資料（0 次 TDX 呼叫）；不存訂票代碼、不存座標。
 */
class TripRecorder(private val context: Context, private val repo: TraRepository) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** 要在畫面上問「有搭完嗎」的紀錄。 */
    val ask = MutableStateFlow<TripRecordEntity?>(null)

    /** App 是否在前景。 */
    @Volatile var foreground = false

    private fun localTime(ms: Long): LocalDateTime = LocalDateTime.ofInstant(Instant.ofEpochMilli(ms), TraRepository.zone)

    private suspend fun locate(e: RidingEnding): LocatedRide? {
        val started = localTime(e.session.startedAtMs)
        val day = started.toLocalDate()
        val trips = listOf(day, day.minusDays(1), day.plusDays(1)).mapNotNull { d ->
            runCatching { repo.trainByNo(e.session.trainNo, d) }.getOrNull()?.let { d to it }
        }
        return TripRules.locate(e.session, started, trips)
    }

    /**
     * 搭乘中結束。App 在前景時直接在畫面問，否則用通知問。
     * 用 App 層級的 scope 執行，服務關掉也會寫完。
     */
    fun settle(ending: RidingEnding?, end: RidingEnd) {
        if (ending == null) return
        val now = TraRepository.now().toLocalDateTime()
        scope.launch {
            if (!repo.settings.current().autoRecordTrips) return@launch
            val ride = locate(ending) ?: return@launch
            val outcome = TripRules.decide(
                end = end,
                tracked = ending.tracked,
                startedAt = localTime(ending.session.startedAtMs),
                now = now,
                departAt = ride.departAt,
                arriveAt = ride.arriveAt,
                delayMinutes = ending.lastDelay,
            )
            if (outcome == RidingOutcome.DROP) return@launch
            val names = runCatching { repo.stations().associate { it.id to it.name } }.getOrDefault(emptyMap())
            val from = ride.trip.stops[ride.fromIndex]
            val to = ride.trip.stops[ride.toIndex]
            val depMin = ride.departAt.hour * 60 + ride.departAt.minute
            val ts = System.currentTimeMillis()
            val saved = repo.trips.recordRiding(
                TripRecordEntity(
                    date = ride.departAt.toLocalDate().toString(),
                    trainNo = TripRules.normalizeTrainNo(ride.trip.trainNo),
                    typeName = ride.trip.displayTypeName,
                    originId = from.stationId,
                    originName = names[from.stationId] ?: from.stationId,
                    destId = to.stationId,
                    destName = names[to.stationId] ?: to.stationId,
                    departMin = depMin,
                    arriveMin = depMin + (to.arrival - from.departure),
                    delayMin = ending.lastDelay,
                    source = TripSource.RIDING.name,
                    status = (if (outcome == RidingOutcome.DONE) TripStatus.DONE else TripStatus.PENDING).name,
                    createdAt = ts,
                    updatedAt = ts,
                ),
            )
            if (saved?.isPending == true) {
                if (foreground) ask.value = saved else RidingNotifications.postTripQuestion(context, saved)
            }
        }
    }

    fun endOf(reason: AutoEndReason?): RidingEnd = when (reason) {
        AutoEndReason.ARRIVED_AT_ALIGHTING, AutoEndReason.PASSED_ALIGHTING -> RidingEnd.ARRIVED
        AutoEndReason.PAST_ETA_BUFFER -> RidingEnd.PAST_ETA
        AutoEndReason.OFF_ROUTE -> RidingEnd.OFF_ROUTE
        null -> RidingEnd.STOPPED
    }

    /** App 中途被關掉、而且早就過了抵達時間（加緩衝）的搭乘。 */
    suspend fun isOverdue(e: RidingEnding): Boolean {
        if (e.tracked) return false
        val ride = locate(e) ?: return false
        val limit = ride.arriveAt.plusMinutes((e.lastDelay ?: 0) + RidingTracker.PAST_ETA_BUFFER_MINUTES.toLong())
        // 上車當下就已經過站的車交給原本的搭乘中判斷
        return localTime(e.session.startedAtMs).isBefore(limit) && TraRepository.now().toLocalDateTime().isAfter(limit)
    }

    /** App 被系統關掉後的收尾：過了抵達時間就結束並問主人；還在路上而且 App 在前景時接回通知。 */
    suspend fun recover() {
        if (RidingForegroundService.running) return
        val ending = repo.ridingStore.ending() ?: return
        if (isOverdue(ending)) {
            RidingForegroundService.stopRiding(context)
            settle(ending, RidingEnd.FOUND_LATER)
        } else if (foreground) {
            runCatching { RidingForegroundService.resume(context) }
        }
    }

    /**
     * 過了抵達時間、沒按「不搭了」的已付款車票：列成「待確認」，主人回答「有搭／沒搭」後才算（審查 I3）。
     * 往前找 7 天，但不補開始記錄之前的；同時段已經有別班車的紀錄（改搭別班）就不記。
     */
    suspend fun recordTickets() {
        val st = repo.settings.current()
        repo.trips.purge()
        if (!st.autoRecordTrips) return
        val since = localTime(repo.settings.tripRecordSince())
        if (!st.calendarSyncEnabled || !CalendarBookingScanner.hasCalendarPermission(context)) return
        val now = TraRepository.now().toLocalDateTime()
        val descriptions = CalendarBookingScanner.scanPaidBookingDescriptions(
            context,
            now.toLocalDate(),
            lookbackDays = CalendarBookingScanner.TRIP_RECORD_LOOKBACK_DAYS,
        )
        val bookings = HiddenTickets.filterVisible(
            descriptions.mapNotNull { TraBookingV1Parser.parse(it) }.distinctBy { HiddenTickets.key(it) },
            repo.calendarBookingStore.hiddenTickets(),
        ).filter { it.arriveDateTime.isBefore(now) && it.arriveDateTime.isAfter(since) }
        if (bookings.isEmpty()) return
        val stations = runCatching { repo.stations() }.getOrDefault(emptyList())
        val ridingNo = repo.ridingStore.session.value?.let { TripRules.normalizeTrainNo(it.trainNo) }
        val existing = repo.trips.active()
        for (b in bookings) {
            // 車還在路上（誤點）：等搭乘中自己結束
            if (b.legs.any { TripRules.normalizeTrainNo(it.trainNo) == ridingNo }) continue
            val legs = TripRules.fromTicket(b, stations, UUID.randomUUID().toString(), System.currentTimeMillis())
                .filterNot { TripRules.overlapsOtherTrain(existing, it) }
            if (legs.isNotEmpty()) repo.trips.recordTicket(legs)
        }
    }
}

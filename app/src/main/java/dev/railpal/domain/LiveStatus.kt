package dev.railpal.domain

import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime

enum class TrainStationStatus { APPROACHING, AT_STATION, DEPARTED }

/** TDX TrainLiveBoard 的一筆資料。 */
data class LiveEntry(
    val trainNo: String,
    val stationId: String,
    val stationName: String,
    val status: TrainStationStatus,
    val delayMinutes: Int,
    val updatedAt: Instant?,
)

/** 合併後某車次的即時狀態。 */
data class TrainLive(
    val trainNo: String,
    val delayMinutes: Int,
    val stationId: String,
    val stationName: String,
    val status: TrainStationStatus,
    val updatedAt: Instant?,
) {
    val positionText: String
        get() = when (status) {
            TrainStationStatus.APPROACHING -> "即將抵達 $stationName"
            TrainStationStatus.AT_STATION -> "停靠 $stationName"
            TrainStationStatus.DEPARTED -> "已離開 $stationName"
        }

    val delayText: String get() = delayText(delayMinutes)
}

fun delayText(delay: Int): String = if (delay <= 0) "準點" else "晚 $delay 分"

/** 某班車此刻的即時狀態（審查 I2）：準點、晚 N 分、尚無即時資料三種，全 App 用同一套文字。 */
sealed interface LiveState {
    data object OnTime : LiveState
    data class Late(val minutes: Int) : LiveState
    data object NoData : LiveState

    /** 完整文字（詳情、首頁卡片、分享文字）。 */
    val text: String
        get() = when (this) {
            OnTime -> "準點"
            is Late -> "晚 $minutes 分"
            NoData -> LiveRules.NO_DATA
        }

    /** 窄欄位（結果列、看板列、小工具）用的短文字。 */
    val shortText: String
        get() = when (this) {
            OnTime -> "準點"
            is Late -> "晚${minutes}分"
            NoData -> LiveRules.NO_DATA_SHORT
        }

    companion object {
        fun of(live: TrainLive?): LiveState = when {
            live == null -> NoData
            live.delayMinutes > 0 -> Late(live.delayMinutes)
            else -> OnTime
        }

        fun ofDelay(delayMinutes: Int?): LiveState = when {
            delayMinutes == null -> NoData
            delayMinutes > 0 -> Late(delayMinutes)
            else -> OnTime
        }
    }
}

/**
 * 什麼時候可以用即時資料（審查 I1、I2）。
 * - 只用在「發車那天是今天」的車次（查明天就不能套今天的誤點）；前一天發車、過午夜還在跑的車也算。
 * - 資料超過 [STALE_MS] 要標時間；超過 [EXPIRE_MS] 就不再顯示誤點（當作尚無資料）。
 */
object LiveRules {
    const val NO_DATA = "尚無即時資料"
    const val NO_DATA_SHORT = "尚無資料"
    const val STALE_MS = 5 * 60_000L
    const val EXPIRE_MS = 15 * 60_000L

    /**
     * 查 [queryDate] 那天的 [trip]，能不能套用此刻（[today]、[nowMinutes]）的即時資料。
     * 發車那天 = 查詢日 + [Trip.dayOffset]。前一天發車的車，只在它還沒跑完（最後到站後 60 分鐘內）時才算。
     */
    fun appliesTo(queryDate: LocalDate, trip: Trip, today: LocalDate, nowMinutes: Int): Boolean {
        val serviceDate = queryDate.plusDays(trip.dayOffset.toLong())
        if (serviceDate == today) return true
        if (serviceDate != today.minusDays(1)) return false
        // 換算成「發車那天 00:00 起算」的分鐘數
        val lastArrival = trip.stops.last().arrival - trip.dayOffset * 1440
        return nowMinutes + 1440 <= lastArrival + 60
    }

    /** 這份即時資料還能不能用（沒抓過或超過 15 分鐘都不能）。 */
    fun usable(fetchedAt: Long, nowMs: Long): Boolean = fetchedAt > 0 && nowMs - fetchedAt <= EXPIRE_MS

    /** 資料有點舊（5～15 分鐘）時要加的說明，例如「8 分鐘前的資料」。 */
    fun ageNote(fetchedAt: Long, nowMs: Long): String? {
        if (fetchedAt <= 0) return null
        val age = nowMs - fetchedAt
        if (age < STALE_MS || age > EXPIRE_MS) return null
        return "${age / 60_000} 分鐘前的資料"
    }
}

/** 一個停靠站加上推估時刻。 */
data class EstimatedStop(
    val stop: StopTime,
    val estimatedArrival: Int,
    val estimatedDeparture: Int,
    val passed: Boolean,
    val isCurrent: Boolean,
)

object DelayMerger {
    fun parseInstant(text: String?): Instant? =
        if (text.isNullOrBlank()) null else runCatching { OffsetDateTime.parse(text).toInstant() }.getOrNull()

    fun statusOf(code: Int): TrainStationStatus = when (code) {
        0 -> TrainStationStatus.APPROACHING
        1 -> TrainStationStatus.AT_STATION
        else -> TrainStationStatus.DEPARTED
    }

    /**
     * 同一車次可能有多筆（不同車站或重複推送）。取更新時間最新者；
     * 更新時間相同時，取行程上較後面的車站（若提供 trip 資訊），再取狀態較前進者。
     */
    fun latestByTrain(entries: List<LiveEntry>, trips: Map<String, Trip> = emptyMap()): Map<String, TrainLive> =
        entries.groupBy { it.trainNo.trim() }.mapValues { (no, list) ->
            val trip = trips[no]
            val e = list.maxWithOrNull(
                compareBy<LiveEntry>(
                    { it.updatedAt ?: Instant.EPOCH },
                    { trip?.indexOf(it.stationId) ?: -1 },
                    { it.status.ordinal },
                ),
            )!!
            TrainLive(no, maxOf(0, e.delayMinutes), e.stationId, e.stationName, e.status, e.updatedAt)
        }

    /**
     * 依即時狀態推估每站時刻：目前位置之前的站標為已過；之後的站以表定 + 誤點推估。
     * 沒有即時資料時，以 [nowMinutes]（營運日分鐘數）判斷已過的站，推估時刻等於表定。
     */
    fun estimate(trip: Trip, live: TrainLive?, nowMinutes: Int? = null): List<EstimatedStop> {
        val cur = live?.let { trip.indexOf(it.stationId) } ?: -1
        val delay = live?.delayMinutes ?: 0
        return trip.stops.mapIndexed { i, s ->
            val passed = when {
                cur >= 0 -> i < cur || (i == cur && live!!.status == TrainStationStatus.DEPARTED)
                live == null && nowMinutes != null -> s.departure < nowMinutes
                else -> false
            }
            val shift = if (cur >= 0 && i < cur) 0 else delay
            EstimatedStop(
                stop = s,
                estimatedArrival = s.arrival + shift,
                estimatedDeparture = s.departure + shift,
                passed = passed,
                isCurrent = i == cur,
            )
        }
    }

    /** 對一個行程方案，回傳各段車次的即時狀態（沒資料的不放）。 */
    fun forJourney(journey: Journey, live: Map<String, TrainLive>): Map<String, TrainLive> =
        journey.legs.mapNotNull { leg -> live[leg.trip.trainNo]?.let { leg.trip.trainNo to it } }.toMap()

    /**
     * 誤點後轉乘是否仍來得及：上一段推估抵達 + 最短轉乘 ≤ 下一段推估出發。
     * 回傳每個轉乘點的推估剩餘轉乘時間（可能為負）。
     */
    fun transferSlack(journey: Journey, live: Map<String, TrainLive>, minTransfer: (String) -> Int): List<Int> =
        journey.legs.zipWithNext { a, b ->
            val arr = a.arrival + (live[a.trip.trainNo]?.delayMinutes ?: 0)
            val dep = b.departure + (live[b.trip.trainNo]?.delayMinutes ?: 0)
            dep - arr - minTransfer(a.to.stationId)
        }
}

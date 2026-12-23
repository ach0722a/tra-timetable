package dev.railpal.domain

import dev.railpal.data.db.TripRecordEntity
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.temporal.ChronoUnit

/** 一筆搭車紀錄是怎麼來的。 */
enum class TripSource(val label: String) {
    RIDING("搭乘中"), TICKET("依車票"), MANUAL("手動");

    companion object {
        fun parse(name: String?): TripSource = entries.firstOrNull { it.name == name } ?: MANUAL
    }
}

/** DONE = 有搭完；PENDING = 沒到站就結束、或只有車票，等主人回答，不列入統計。 */
enum class TripStatus {
    DONE, PENDING;

    companion object {
        fun parse(name: String?): TripStatus = entries.firstOrNull { it.name == name } ?: DONE
    }
}

/** 搭乘中模式是怎麼結束的。 */
enum class RidingEnd {
    /** 即時資料顯示已到站或已過站。 */
    ARRIVED,
    /** 超過預計抵達時間。 */
    PAST_ETA,
    OFF_ROUTE,
    /** 主人按「結束搭乘」、改搭別班，或被系統停止。 */
    STOPPED,
    /** App 被關掉，回來時早就過了抵達時間。 */
    FOUND_LATER,
}

enum class RidingOutcome { DONE, ASK, DROP }

/** 搭乘工作階段對應到的實際日期與時刻。 */
data class LocatedRide(
    val trip: Trip,
    val fromIndex: Int,
    val toIndex: Int,
    val departAt: LocalDateTime,
    val arriveAt: LocalDateTime,
)

object TripRules {
    /** 提早這幾分鐘內按結束也算到站（車快停好時就會按）。 */
    const val ARRIVAL_TOLERANCE_MIN = 3L

    /** 按錯又馬上結束：不記。 */
    const val MISTAP_SECONDS = 60L

    fun normalizeTrainNo(no: String): String = no.trim().trimStart('0').ifEmpty { "0" }

    /** 從候選營運日中挑出上車時刻最接近 [startedAt] 的那一天（處理跨午夜的車）。 */
    fun locate(session: RidingSession, startedAt: LocalDateTime, tripsByDate: List<Pair<LocalDate, Trip>>): LocatedRide? =
        tripsByDate.filter { it.second.stops.size >= 2 }.map { (date, trip) ->
            val from = trip.indexOf(session.originStationId).coerceIn(0, trip.stops.lastIndex - 1)
            val to = trip.indexOf(session.alightingStationId).takeIf { it > from } ?: trip.stops.lastIndex
            val midnight = date.atStartOfDay()
            LocatedRide(
                trip, from, to,
                departAt = midnight.plusMinutes(trip.stops[from].departure.toLong()),
                arriveAt = midnight.plusMinutes(trip.stops[to].arrival.toLong()),
            )
        }.minByOrNull { kotlin.math.abs(ChronoUnit.MINUTES.between(startedAt, it.departAt)) }

    /**
     * 決定結束搭乘後要直接記、問主人，還是不記。
     * [tracked]：這次 App 執行期間確實看過這班車還在路上（App 中途被關掉就是 false）。
     */
    fun decide(
        end: RidingEnd,
        tracked: Boolean,
        startedAt: LocalDateTime,
        now: LocalDateTime,
        departAt: LocalDateTime,
        arriveAt: LocalDateTime,
        delayMinutes: Int?,
    ): RidingOutcome {
        val delay = (delayMinutes ?: 0).coerceAtLeast(0).toLong()
        val nearArrival = !now.isBefore(arriveAt.plusMinutes(delay - ARRIVAL_TOLERANCE_MIN))
        return when (end) {
            // 火車不會早到 10 分鐘以上：資料怪怪的就問，不要亂記
            RidingEnd.ARRIVED ->
                if (tracked && !now.isBefore(arriveAt.minusMinutes(10))) RidingOutcome.DONE else RidingOutcome.ASK
            // 整趟沒拿到過即時資料就超時結束：不確定有沒有搭完，問主人（審查 I11）
            RidingEnd.PAST_ETA -> if (tracked && delayMinutes != null) RidingOutcome.DONE else RidingOutcome.ASK
            RidingEnd.FOUND_LATER -> RidingOutcome.ASK
            RidingEnd.OFF_ROUTE, RidingEnd.STOPPED -> when {
                now.isBefore(departAt.plusMinutes(delay)) -> RidingOutcome.DROP
                nearArrival && tracked -> RidingOutcome.DONE
                end == RidingEnd.STOPPED &&
                    ChronoUnit.SECONDS.between(startedAt, now) in 0 until MISTAP_SECONDS -> RidingOutcome.DROP
                else -> RidingOutcome.ASK
            }
        }
    }

    /**
     * 搭乘中結束後要寫入的內容；回傳 null 表示維持現狀。
     * 搭乘中優先於車票；手動新增的不覆蓋，只補上空著的誤點。
     */
    fun mergeRiding(existing: TripRecordEntity?, incoming: TripRecordEntity): TripRecordEntity? {
        if (existing == null) return incoming
        val replaced = incoming.copy(
            id = existing.id, createdAt = existing.createdAt, seat = existing.seat, groupKey = existing.groupKey,
        )
        return when {
            existing.deletedAt != null -> incoming.copy(id = existing.id)
            existing.sourceType == TripSource.TICKET || existing.isPending -> replaced
            incoming.isPending -> null
            existing.sourceType == TripSource.MANUAL ->
                if (existing.delayMin == null && incoming.delayMin != null) {
                    existing.copy(delayMin = incoming.delayMin, updatedAt = incoming.updatedAt)
                } else {
                    null
                }
            else -> replaced
        }
    }

    /**
     * 車票：沒有紀錄才新增。已有紀錄時只補一次座位與轉乘關聯（groupKey 有值代表補過了），
     * 所以主人之後改掉或刪掉的內容不會又被車票蓋回來。
     */
    fun mergeTicket(existing: TripRecordEntity?, incoming: TripRecordEntity): TripRecordEntity? = when {
        existing == null -> incoming
        existing.deletedAt != null || existing.groupKey != null -> null
        else -> existing.copy(
            groupKey = incoming.groupKey,
            seat = existing.seat ?: incoming.seat,
            updatedAt = incoming.updatedAt,
        )
    }

    /**
     * 車票上這段的時間，已經有另一班車的搭乘中或手動紀錄（改搭別班）：不要再依車票記一筆（審查 I3）。
     */
    fun overlapsOtherTrain(records: List<TripRecordEntity>, leg: TripRecordEntity): Boolean = records.any { r ->
        r.deletedAt == null && r.sourceType != TripSource.TICKET && r.trainNo != leg.trainNo &&
            r.departAt.isBefore(leg.arriveAt) && leg.departAt.isBefore(r.arriveAt)
    }

    /** 匯入：同一天同一班車已經有了就不重複；手機上只有待確認或依車票的資料時，改用比較確定的那筆。 */
    fun mergeImport(existing: TripRecordEntity?, incoming: TripRecordEntity): TripRecordEntity? = when {
        existing == null -> incoming.copy(id = 0)
        existing.deletedAt != null -> incoming.copy(id = existing.id)
        incoming.isPending -> null
        existing.isPending -> incoming.copy(id = existing.id)
        existing.sourceType == TripSource.TICKET && incoming.sourceType != TripSource.TICKET -> incoming.copy(id = existing.id)
        else -> null
    }

    /** 已付款車票的各段 → 紀錄。只取站名、時刻、座位，不帶訂票代碼。 */
    fun fromTicket(
        booking: PaidCalendarBooking,
        stations: List<Station>,
        groupKey: String,
        nowMs: Long,
    ): List<TripRecordEntity> {
        val index = HashMap<String, Station>()
        stations.forEach { s -> StationTools.normalize(s.name).let { if (it !in index) index[it] = s } }
        return booking.legs.map { leg ->
            val from = CalendarBookingParser.matchStation(leg.from, index)
            val to = CalendarBookingParser.matchStation(leg.to, index)
            val date = leg.departDateTime.toLocalDate()
            val midnight = date.atStartOfDay()
            TripRecordEntity(
                date = date.toString(),
                trainNo = normalizeTrainNo(leg.trainNo),
                typeName = leg.trainType,
                originId = from?.id.orEmpty(),
                originName = from?.name ?: leg.from,
                destId = to?.id.orEmpty(),
                destName = to?.name ?: leg.to,
                departMin = ChronoUnit.MINUTES.between(midnight, leg.departDateTime).toInt(),
                arriveMin = ChronoUnit.MINUTES.between(midnight, leg.arriveDateTime).toInt(),
                seat = leg.seat,
                source = TripSource.TICKET.name,
                // 只有車票、沒有搭乘證據：先列「待確認」，主人按「有搭」才算進統計（審查 I3）
                status = TripStatus.PENDING.name,
                groupKey = groupKey,
                createdAt = nowMs,
                updatedAt = nowMs,
            )
        }
    }
}

/** 一趟（可能含轉乘的多段）。 */
data class TripGroup(val legs: List<TripRecordEntity>) {
    val date: LocalDate get() = legs.first().localDate
    val route: String get() = "${legs.first().originName} → ${legs.last().destName}"
}

enum class TripPeriod(val label: String) {
    MONTH("本月"), YEAR("今年"), ALL("全部");

    fun contains(date: LocalDate, today: LocalDate): Boolean = when (this) {
        MONTH -> YearMonth.from(date) == YearMonth.from(today)
        YEAR -> date.year == today.year
        ALL -> true
    }

    /** 回顧圖標題用；不含確切日期。 */
    fun title(today: LocalDate): String = when (this) {
        MONTH -> "${today.year} 年 ${today.monthValue} 月"
        YEAR -> "${today.year} 年"
        ALL -> "到目前為止"
    }
}

data class TrainStat(val typeName: String, val trainNo: String, val count: Int, val delayMinutes: Int) {
    val label: String get() = "$typeName $trainNo 次"
}

data class TripSummary(
    val tripCount: Int = 0,
    /** 依表定時刻加總（不含誤點）。 */
    val rideMinutes: Int = 0,
    /** 有誤點資料的段數；0 時 [delayMinutes] 沒有意義，畫面顯示「沒有資料」。 */
    val delayKnownLegs: Int = 0,
    val delayMinutes: Int = 0,
    val onTimeLegs: Int = 0,
    val topTrain: TrainStat? = null,
    /** 誤點次數最多的車；[TrainStat.count] 是誤點次數。 */
    val topDelayed: TrainStat? = null,
    val topRoutes: List<Pair<String, Int>> = emptyList(),
    val topSeat: String? = null,
    val firstDate: LocalDate? = null,
    val lastDate: LocalDate? = null,
) {
    val canRecap: Boolean get() = tripCount >= TripStats.MIN_RECAP_TRIPS
}

object TripStats {
    const val MIN_RECAP_TRIPS = 3

    /** 下一段在同一站、這段時間內發車就算轉乘。 */
    const val MAX_TRANSFER_WAIT_MIN = 90L

    /** 下一班車誤點時，表定發車可能比上一段表定抵達還早。 */
    private const val MAX_NEGATIVE_WAIT_MIN = 30L

    /** 把已完成的各段併成一趟趟，最近的在前。 */
    fun group(records: List<TripRecordEntity>): List<TripGroup> {
        val out = ArrayList<MutableList<TripRecordEntity>>()
        records.filter { it.deletedAt == null && !it.isPending }
            .sortedWith(compareBy({ it.departAt }, { it.id }))
            .forEach { r ->
                val prev = out.lastOrNull()
                if (prev != null && isSameTrip(prev, r)) prev += r else out += mutableListOf(r)
            }
        return out.map { TripGroup(it) }.reversed()
    }

    private fun isSameTrip(group: List<TripRecordEntity>, next: TripRecordEntity): Boolean {
        val last = group.last()
        if (last.groupKey != null && last.groupKey == next.groupKey) return true
        if (station(last.destName) != station(next.originName)) return false
        // 又回到這趟經過的站 → 是回程，不是轉乘
        if (group.any { station(it.originName) == station(next.destName) }) return false
        return ChronoUnit.MINUTES.between(last.arriveAt, next.departAt) in -MAX_NEGATIVE_WAIT_MIN..MAX_TRANSFER_WAIT_MIN
    }

    private fun station(name: String) = StationTools.normalize(name)

    /** [groups] 要由新到舊（[group] 的順序）：次數相同時取最近搭過的。 */
    fun summarize(groups: List<TripGroup>): TripSummary {
        if (groups.isEmpty()) return TripSummary()
        val legs = groups.flatMap { it.legs }
        val known = legs.filter { it.delayMin != null }
        fun stat(list: List<TripRecordEntity>) =
            TrainStat(list.first().displayType, list.first().trainNo, list.size, list.sumOf { it.delayMin ?: 0 })
        val late = known.filter { it.delayMin!! > 0 }.groupBy { it.trainNo }.values.map { stat(it) }
        return TripSummary(
            tripCount = groups.size,
            rideMinutes = legs.sumOf { it.arriveMin - it.departMin },
            delayKnownLegs = known.size,
            delayMinutes = known.sumOf { it.delayMin ?: 0 },
            onTimeLegs = known.count { it.delayMin == 0 },
            topTrain = legs.groupBy { it.trainNo }.values.maxByOrNull { it.size }?.let { stat(it) },
            topDelayed = late.maxWithOrNull(compareBy({ it.count }, { it.delayMinutes })),
            topRoutes = groups.groupingBy { it.route }.eachCount().entries
                .sortedByDescending { it.value }.take(3).map { it.key to it.value },
            topSeat = legs.mapNotNull { it.seat }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key,
            firstDate = groups.minOf { it.date },
            lastDate = groups.maxOf { it.date },
        )
    }
}

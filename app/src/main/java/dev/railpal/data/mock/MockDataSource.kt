package dev.railpal.data.mock

import dev.railpal.data.GeneralTimetable
import dev.railpal.data.GeneralTrip
import dev.railpal.data.Priority
import dev.railpal.data.TraDataSource
import dev.railpal.domain.FareClass
import dev.railpal.domain.LiveEntry
import dev.railpal.domain.Station
import dev.railpal.domain.StopTime
import dev.railpal.domain.TrainStationStatus
import dev.railpal.domain.Trip
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 沒有 TDX 金鑰時使用的示範資料：真實站名、合理的班距與行駛時間，
 * 以及依時間推算的模擬誤點與列車位置。
 */
class MockDataSource(
    private val now: () -> ZonedDateTime = { ZonedDateTime.now(ZoneId.of("Asia/Taipei")) },
) : TraDataSource {
    override val sourceId: String = "mock"

    override suspend fun stations(priority: Priority): List<Station> = MockNetwork.stations

    override suspend fun timetable(date: LocalDate, priority: Priority): List<Trip> = MockTimetable.generate(date)

    /** 示範資料每天班表相同，定期時刻表就是任一天的班表、每天行駛。 */
    override suspend fun generalTimetable(priority: Priority): GeneralTimetable =
        GeneralTimetable(MockTimetable.generate(LocalDate.of(2026, 1, 5)).map { GeneralTrip(it, GeneralTrip.EVERY_DAY) })

    override suspend fun liveBoard(priority: Priority): List<LiveEntry> {
        val t = now()
        val today = t.toLocalDate()
        val minutes = t.hour * 60 + t.minute
        val names = MockNetwork.stations.associate { it.id to it.name }
        val out = ArrayList<LiveEntry>()
        // 今天的車與昨天跨午夜還在跑的車
        listOf(today to minutes, today.minusDays(1) to minutes + 1440).forEach { (d, nowMin) ->
            for (trip in MockTimetable.generate(d)) {
                val delay = mockDelay(trip.trainNo, d)
                val first = trip.stops.first().departure
                val last = trip.stops.last().arrival + delay
                if (nowMin < first || nowMin > last) continue
                val pos = position(trip, delay, nowMin) ?: continue
                out += LiveEntry(
                    trainNo = trip.trainNo,
                    stationId = trip.stops[pos.first].stationId,
                    stationName = names[trip.stops[pos.first].stationId] ?: "",
                    status = pos.second,
                    delayMinutes = delay,
                    updatedAt = t.toInstant(),
                )
            }
        }
        return out
    }

    override suspend fun fares(originId: String, destId: String, priority: Priority): Map<FareClass, Int> {
        val km = MockNetwork.distanceKm(originId, destId)
        return mapOf(
            FareClass.EXPRESS to maxOf(20, (km * 2.27).roundToInt()),
            FareClass.CHUKUANG to maxOf(17, (km * 1.75).roundToInt()),
            FareClass.LOCAL to maxOf(15, (km * 1.46).roundToInt()),
        )
    }

    companion object {
        /** 決定性的模擬誤點：約六成準點，其餘 1~30 分。 */
        fun mockDelay(trainNo: String, date: LocalDate): Int {
            val h = abs((trainNo.hashCode() * 31 + date.dayOfYear * 17) % 100)
            return when {
                h < 60 -> 0
                h < 80 -> 1 + h % 5
                h < 95 -> 6 + h % 10
                else -> 16 + h % 15
            }
        }

        internal fun position(trip: Trip, delay: Int, nowMin: Int): Pair<Int, TrainStationStatus>? {
            val stops = trip.stops
            for (i in stops.indices) {
                val a = stops[i].arrival + delay
                val d = stops[i].departure + delay
                if (nowMin in a..d) return i to TrainStationStatus.AT_STATION
                if (nowMin < a) {
                    if (i == 0) return null
                    return if (a - nowMin <= 2) i to TrainStationStatus.APPROACHING
                    else (i - 1) to TrainStationStatus.DEPARTED
                }
            }
            return null
        }
    }
}

internal object MockTimetable {
    private data class Pattern(
        val type: String,
        val line: List<MockNetwork.S>,
        val from: String,
        val to: String,
        val firstStart: Int,
        val lastStart: Int,
        val headway: Int,
        val minPerKm: Double,
        val dwell: Int,
        val numberBase: Int,
        val stopsAt: (MockNetwork.S) -> Boolean,
        val note: String = "",
    )

    private val westMajor: (MockNetwork.S) -> Boolean = { it.major }
    private val all: (MockNetwork.S) -> Boolean = { true }

    private val patterns = listOf(
        Pattern("自強(3000)", MockNetwork.west, "1000", "4400", 6 * 60, 20 * 60, 60, 0.6, 2, 101, westMajor, "EMU3000"),
        Pattern("自強", MockNetwork.west, "0930", "1210", 6 * 60 + 25, 21 * 60 + 25, 60, 0.62, 1, 161, westMajor),
        Pattern("莒光", MockNetwork.west, "0900", "4400", 7 * 60 + 15, 16 * 60 + 15, 180, 0.72, 2, 501, {
            it.major || it.id == "3430" || it.id == "1120"
        }),
        Pattern("區間", MockNetwork.west, "0900", "1210", 5 * 60 + 30, 23 * 60, 30, 1.0, 1, 1101, all),
        Pattern("區間", MockNetwork.west, "1210", "3300", 6 * 60, 22 * 60, 60, 0.95, 1, 2101, all),
        Pattern("區間", MockNetwork.west, "3300", "4080", 5 * 60 + 50, 22 * 60 + 10, 40, 0.95, 1, 2301, all),
        Pattern("區間", MockNetwork.west, "4080", "4400", 5 * 60 + 40, 23 * 60, 30, 0.95, 1, 3101, all),
        Pattern("自強(普悠瑪)", MockNetwork.east, "1000", "7000", 6 * 60 + 10, 20 * 60 + 10, 60, 0.68, 1, 201, westMajor),
        Pattern("區間", MockNetwork.east, "1000", "7130", 5 * 60 + 40, 22 * 60 + 40, 60, 1.05, 1, 4101, all),
        Pattern("區間", MockNetwork.pingxi, "7360", "7336", 6 * 60 + 5, 20 * 60 + 5, 60, 1.7, 1, 4701, all),
        Pattern("區間", MockNetwork.liujia, "1210", "1194", 6 * 60, 23 * 60, 30, 1.3, 1, 1501, all),
        Pattern("區間", MockNetwork.jiji, "3430", "3436", 6 * 60 + 20, 20 * 60 + 20, 90, 1.5, 1, 2701, all),
    )

    private val cache = HashMap<LocalDate, List<Trip>>()

    fun generate(date: LocalDate): List<Trip> = synchronized(cache) {
        cache.getOrPut(date) { build(date) }
    }

    private fun build(date: LocalDate): List<Trip> {
        val trips = ArrayList<Trip>()
        val weekend = date.dayOfWeek.value >= 6
        for (p in patterns) {
            val i0 = p.line.indexOfFirst { it.id == p.from }
            val i1 = p.line.indexOfFirst { it.id == p.to }
            val forward = p.line.subList(minOf(i0, i1), maxOf(i0, i1) + 1)
            var n = 0
            for ((dir, seq) in listOf(0 to forward, 1 to forward.reversed())) {
                var start = p.firstStart + if (dir == 1) 7 else 0
                while (start <= p.lastStart + if (dir == 1) 7 else 0) {
                    // 週末少數區間車停駛，讓日期有差異
                    val skip = weekend && p.type == "區間" && n % 7 == 6
                    if (!skip) trips += buildTrip(p, seq, dir, start, (p.numberBase + n * 2 + dir).toString())
                    n++
                    start += p.headway
                }
            }
        }
        return trips
    }

    private fun buildTrip(p: Pattern, seq: List<MockNetwork.S>, dir: Int, start: Int, no: String): Trip {
        val stops = ArrayList<StopTime>()
        var t = start
        var lastKm: Double? = null
        for ((idx, s) in seq.withIndex()) {
            val isEnd = idx == 0 || idx == seq.lastIndex
            if (!isEnd && !p.stopsAt(s)) continue
            if (lastKm != null) t += maxOf(2, (abs(s.km - lastKm) * p.minPerKm).roundToInt())
            val dwell = if (isEnd) 0 else p.dwell
            stops += StopTime(s.id, t, t + dwell)
            t += dwell
            lastKm = s.km
        }
        return Trip(no, p.type, dir, stops, p.note)
    }
}

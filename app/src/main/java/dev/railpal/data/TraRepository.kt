package dev.railpal.data

import android.content.Context
import dev.railpal.data.db.AppDatabase
import dev.railpal.data.db.FareEntity
import dev.railpal.data.db.HistoryEntity
import dev.railpal.data.db.StationEntity
import dev.railpal.data.db.TripEntity
import dev.railpal.data.mock.MockDataSource
import dev.railpal.data.tdx.TdxDataSource
import dev.railpal.domain.DelayMerger
import dev.railpal.domain.FareClass
import dev.railpal.domain.Journey
import dev.railpal.domain.JourneyPlanner
import dev.railpal.domain.Station
import dev.railpal.domain.StopTime
import dev.railpal.domain.TrainLive
import dev.railpal.domain.Trip
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

data class JourneyOption(val journey: Journey, val fare: Int?)

data class SearchResult(
    val date: LocalDate,
    val afterMinutes: Int,
    val options: List<JourneyOption>,
    val sourceId: String,
)

data class LiveSnapshot(val trains: Map<String, TrainLive>, val fetchedAt: Long, val error: String?)

class TraRepository(context: Context) {
    private val db = AppDatabase.get(context)
    private val dao = db.timetable()
    private val historyDao = db.history()
    val credentials = CredentialStore(context)
    val settings = SettingsStore(context)

    private val tdx = TdxDataSource({ credentials.load() })
    private val mock = MockDataSource()

    private val plannerLock = Mutex()
    private var plannerCache: Triple<String, LocalDate, Int>? = null
    private var planner: JourneyPlanner? = null
    private var tripsCache: Triple<String, LocalDate, Map<String, Trip>>? = null

    private val liveLock = Mutex()
    private var liveCache: Pair<String, LiveSnapshot>? = null

    companion object {
        val zone: ZoneId = ZoneId.of("Asia/Taipei")
        const val HISTORY_KEEP = 100
        const val LIVE_TTL_MS = 45_000L
        const val FARE_TTL_MS = 30L * 24 * 3600 * 1000

        /** 大站跨月台較遠，轉乘時間抓寬一點。 */
        val transferOverrides = mapOf("1000" to 7, "3300" to 7, "4400" to 7, "1210" to 6, "3360" to 6)

        fun now(): ZonedDateTime = ZonedDateTime.now(zone)
    }

    suspend fun source(): TraDataSource {
        val s = settings.current()
        if (s.forceMock) return mock
        return if (credentials.load()?.isComplete == true) tdx else mock
    }

    suspend fun isMock(): Boolean = source().sourceId == mock.sourceId

    suspend fun stations(): List<Station> {
        val src = source()
        val cached = dao.stations(src.sourceId)
        if (cached.isNotEmpty()) return cached.map { Station(it.id, it.name, it.nameEn) }
        val fresh = src.stations()
        dao.insertStations(fresh.map { StationEntity(src.sourceId, it.id, it.name, it.nameEn) })
        return fresh
    }

    /** 取得某日時刻表；有快取就用快取（離線可查），否則向來源下載並存入 Room。 */
    suspend fun timetable(date: LocalDate, forceRefresh: Boolean = false): List<Trip> {
        val src = source()
        val key = date.toString()
        if (!forceRefresh && dao.meta(src.sourceId, key) != null) {
            return dao.trips(src.sourceId, key).map { it.toTrip() }
        }
        val trips = try {
            src.timetable(date)
        } catch (e: DataSourceException) {
            val cached = dao.trips(src.sourceId, key)
            if (cached.isNotEmpty()) return cached.map { it.toTrip() }
            throw e
        }
        dao.replaceDay(src.sourceId, key, trips.map { TripEntity.from(src.sourceId, key, it) }, System.currentTimeMillis())
        return trips
    }

    /** 搜尋用的車次集合：當日車次 + 前一日跨午夜仍在行駛的車次（若已快取）。 */
    private suspend fun tripsForSearch(date: LocalDate, after: Int): List<Trip> {
        val today = timetable(date)
        if (after >= 180) return today
        val src = source()
        val yKey = date.minusDays(1).toString()
        if (dao.meta(src.sourceId, yKey) == null) return today
        val carried = dao.trips(src.sourceId, yKey).map { it.toTrip() }
            .filter { it.stops.last().arrival > 1440 }
            .map { t ->
                t.copy(
                    trainNo = t.trainNo,
                    stops = t.stops.map { StopTime(it.stationId, it.arrival - 1440, it.departure - 1440) },
                )
            }
        return today + carried
    }

    private suspend fun plannerFor(date: LocalDate, after: Int): JourneyPlanner = plannerLock.withLock {
        val src = source()
        val minTransfer = settings.current().minTransfer
        val bucket = if (after < 180) 0 else 1
        val k = Triple(src.sourceId + "#" + bucket, date, minTransfer)
        planner?.takeIf { plannerCache == k }?.let { return it }
        val trips = tripsForSearch(date, after)
        JourneyPlanner(trips, minTransfer, transferOverrides).also {
            planner = it
            plannerCache = k
        }
    }

    suspend fun tripsByNo(date: LocalDate): Map<String, Trip> {
        val src = source()
        tripsCache?.takeIf { it.first == src.sourceId && it.second == date }?.let { return it.third }
        val m = timetable(date).associateBy { it.trainNo }
        tripsCache = Triple(src.sourceId, date, m)
        return m
    }

    suspend fun search(originId: String, destId: String, date: LocalDate, after: Int, withFares: Boolean = true): SearchResult {
        val src = source()
        val p = plannerFor(date, after)
        val journeys = p.plan(originId, destId, after)
        val options = journeys.map { j -> JourneyOption(j, if (withFares) fareOf(j) else null) }
        return SearchResult(date, after, options, src.sourceId)
    }

    suspend fun minTransfer(stationId: String): Int =
        transferOverrides[stationId] ?: settings.current().minTransfer

    /** 方案總票價：各段依車種等級加總（轉乘實際購票規則可能略有差異）。 */
    suspend fun fareOf(j: Journey): Int? {
        var sum = 0
        for (leg in j.legs) {
            val f = fareTable(leg.from.stationId, leg.to.stationId) ?: return null
            sum += f[leg.trip.fareClass] ?: return null
        }
        return sum
    }

    private val fareMemo = HashMap<String, Map<FareClass, Int>?>()

    private suspend fun fareTable(o: String, d: String): Map<FareClass, Int>? {
        val src = source()
        val memoKey = "${src.sourceId}/$o/$d"
        if (fareMemo.containsKey(memoKey)) return fareMemo[memoKey]
        val cached = dao.fare(src.sourceId, o, d)
        val result: Map<FareClass, Int>? =
            if (cached != null && System.currentTimeMillis() - cached.fetchedAt < FARE_TTL_MS) {
                buildMap {
                    cached.express?.let { put(FareClass.EXPRESS, it) }
                    cached.chukuang?.let { put(FareClass.CHUKUANG, it) }
                    cached.local?.let { put(FareClass.LOCAL, it) }
                }
            } else {
                runCatching { src.fares(o, d) }.getOrNull()?.also {
                    if (it.isNotEmpty()) {
                        dao.insertFare(
                            FareEntity(
                                src.sourceId, o, d, it[FareClass.EXPRESS], it[FareClass.CHUKUANG], it[FareClass.LOCAL],
                                System.currentTimeMillis(),
                            ),
                        )
                    }
                }
            }
        fareMemo[memoKey] = result
        return result
    }

    /** 即時動態（全線一次取回，短暫快取）。失敗時回傳空資料與錯誤訊息，不會中斷查詢。 */
    suspend fun live(force: Boolean = false): LiveSnapshot = liveLock.withLock {
        val src = source()
        val now = System.currentTimeMillis()
        liveCache?.takeIf { !force && it.first == src.sourceId && now - it.second.fetchedAt < LIVE_TTL_MS }
            ?.let { return it.second }
        val snap = try {
            val entries = src.liveBoard()
            val trips = runCatching { tripsByNo(now().toLocalDate()) }.getOrDefault(emptyMap())
            LiveSnapshot(DelayMerger.latestByTrain(entries, trips), now, null)
        } catch (e: DataSourceException) {
            LiveSnapshot(liveCache?.second?.trains ?: emptyMap(), now, e.message)
        }
        liveCache = src.sourceId to snap
        snap
    }

    /** 每日同步：車站、今天、明天的時刻表，並清掉過期資料。 */
    suspend fun dailySync() {
        val src = source()
        val fresh = src.stations()
        if (fresh.isNotEmpty()) dao.insertStations(fresh.map { StationEntity(src.sourceId, it.id, it.name, it.nameEn) })
        val today = now().toLocalDate()
        timetable(today, forceRefresh = true)
        timetable(today.plusDays(1), forceRefresh = true)
        dao.deleteTripsBefore(today.minusDays(1).toString())
        dao.deleteMetaBefore(today.minusDays(1).toString())
        plannerLock.withLock { planner = null; plannerCache = null }
        tripsCache = null
    }

    suspend fun onSourceChanged() {
        plannerLock.withLock { planner = null; plannerCache = null }
        tripsCache = null
        fareMemo.clear()
        liveLock.withLock { liveCache = null }
    }

    fun lastSync(): Flow<dev.railpal.data.db.TimetableMetaEntity?> = dao.latestMeta()

    // ---- 搜尋歷史 / 常用路線 ----
    fun history(): Flow<List<HistoryEntity>> = historyDao.observeAll()

    suspend fun recordSearch(o: Station, d: Station) =
        historyDao.record(o.id, o.name, d.id, d.name, System.currentTimeMillis(), HISTORY_KEEP)

    suspend fun setPinned(id: Long, pinned: Boolean) = historyDao.setPinned(id, pinned)

    suspend fun deleteHistory(id: Long) = historyDao.delete(id)

    suspend fun pinnedRoutes(): List<HistoryEntity> = historyDao.pinned()

    suspend fun widgetRoutes(): List<HistoryEntity> = historyDao.pinned().ifEmpty { historyDao.top(1) }

    /** 某路線從現在起的接下來幾班（考慮誤點：表定已過但誤點後尚未開出的車也列入）。 */
    suspend fun upcoming(originId: String, destId: String, count: Int, live: LiveSnapshot? = null): List<JourneyOption> {
        val n = now()
        val nowMin = n.hour * 60 + n.minute
        val res = search(originId, destId, n.toLocalDate(), maxOf(0, nowMin - 40), withFares = false)
        val trains = live?.trains ?: emptyMap()
        return res.options.filter { o ->
            val first = o.journey.legs.first()
            first.departure + (trains[first.trip.trainNo]?.delayMinutes ?: 0) >= nowMin
        }.take(count)
    }
}

package dev.railpal.data

import android.content.Context
import dev.railpal.BuildConfig
import dev.railpal.data.db.AppDatabase
import dev.railpal.data.db.FareEntity
import dev.railpal.data.db.HistoryEntity
import dev.railpal.data.db.StationEntity
import dev.railpal.data.db.TripEntity
import dev.railpal.data.mock.MockDataSource
import dev.railpal.data.tdx.TdxCredentials
import dev.railpal.data.tdx.TdxDataSource
import dev.railpal.domain.DelayMerger
import dev.railpal.domain.FareClass
import dev.railpal.domain.Journey
import dev.railpal.domain.JourneyPlanner
import dev.railpal.domain.Leg
import dev.railpal.domain.Station
import dev.railpal.domain.StopTime
import dev.railpal.domain.TrainLive
import dev.railpal.domain.Trip
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

/** fareApprox = true 表示轉乘方案以起訖站票價（取各段最高車種）估算。 */
data class JourneyOption(val journey: Journey, val fare: Int?, val fareApprox: Boolean = false)

data class SearchResult(
    val originId: String,
    val destId: String,
    val date: LocalDate,
    val options: List<JourneyOption>,
    val sourceId: String,
)

data class LiveSnapshot(val trains: Map<String, TrainLive>, val fetchedAt: Long, val error: String?)

/** 車站看板的一列：某車次在該站的到／離站。 */
data class BoardEntry(val trip: Trip, val stopIndex: Int) {
    val stop: StopTime get() = trip.stops[stopIndex]
    val isTerminal: Boolean get() = stopIndex == trip.stops.lastIndex
    val isOrigin: Boolean get() = stopIndex == 0
}

class TraRepository(context: Context) {
    private val db = AppDatabase.get(context)
    private val dao = db.timetable()
    private val historyDao = db.history()
    val credentials = CredentialStore(context)
    val settings = SettingsStore(context)

    private val tdx = TdxDataSource({ effectiveCredentials() })
    private val mock = MockDataSource()

    private val plannerLock = Mutex()
    private var plannerKey: String? = null
    private var planner: JourneyPlanner? = null
    private val searchCache = LinkedHashMap<String, SearchResult>()
    private var tripsCache: Triple<String, LocalDate, Map<String, Trip>>? = null

    private val liveLock = Mutex()
    private var liveCache: Pair<String, LiveSnapshot>? = null

    companion object {
        val zone: ZoneId = ZoneId.of("Asia/Taipei")
        const val HISTORY_KEEP = 100
        /** TDX 一般會員每分鐘只有 5 次，即時資料快取 90 秒。 */
        const val LIVE_TTL_MS = 90_000L
        const val FARE_TTL_MS = 30L * 24 * 3600 * 1000

        /** 主人的常用路線：第一次開啟時預設釘選。 */
        const val DEFAULT_ORIGIN = "1210" // 新竹
        const val DEFAULT_DEST = "3370" // 花壇

        /** 大站跨月台較遠，轉乘時間抓寬一點。 */
        val transferOverrides = mapOf("1000" to 7, "3300" to 7, "4400" to 7, "1210" to 6, "3360" to 6)

        fun now(): ZonedDateTime = ZonedDateTime.now(zone)
        fun nowMinutes(): Int = now().let { it.hour * 60 + it.minute }
    }

    /** App 內設定頁輸入的金鑰優先；沒有的話用建置時從 local.properties 注入的金鑰。 */
    suspend fun effectiveCredentials(): TdxCredentials? =
        chooseCredentials(credentials.load(), TdxCredentials(BuildConfig.TDX_CLIENT_ID, BuildConfig.TDX_CLIENT_SECRET))

    val hasBuiltInKey: Boolean get() = BuildConfig.TDX_CLIENT_ID.isNotBlank() && BuildConfig.TDX_CLIENT_SECRET.isNotBlank()

    suspend fun source(): TraDataSource {
        if (settings.current().forceMock) return mock
        return if (effectiveCredentials() != null) tdx else mock
    }

    suspend fun isMock(): Boolean = source().sourceId == mock.sourceId

    suspend fun stations(): List<Station> {
        val src = source()
        val cached = dao.stations(src.sourceId)
        if (cached.isNotEmpty()) return cached.map { it.toStation() }
        val fresh = src.stations()
        dao.insertStations(fresh.map { StationEntity.from(src.sourceId, it) })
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

    /** 搜尋用的車次：當日車次 + 前一日跨午夜仍在行駛的車次（若已快取，不額外打 API）。 */
    private suspend fun tripsForSearch(date: LocalDate): List<Trip> {
        val today = timetable(date)
        val src = source()
        val yKey = date.minusDays(1).toString()
        if (dao.meta(src.sourceId, yKey) == null) return today
        val carried = dao.trips(src.sourceId, yKey).map { it.toTrip() }
            .filter { it.stops.last().arrival > 1440 }
            .map { t -> t.copy(stops = t.stops.map { StopTime(it.stationId, it.arrival - 1440, it.departure - 1440) }) }
        return today + carried
    }

    private suspend fun plannerFor(date: LocalDate): JourneyPlanner = plannerLock.withLock {
        val src = source()
        val minTransfer = settings.current().minTransfer
        val k = "${src.sourceId}/$date/$minTransfer"
        planner?.takeIf { plannerKey == k }?.let { return it }
        val trips = tripsForSearch(date)
        JourneyPlanner(trips, minTransfer, transferOverrides).also {
            planner = it
            plannerKey = k
            searchCache.clear()
        }
    }

    suspend fun tripsByNo(date: LocalDate): Map<String, Trip> {
        val src = source()
        tripsCache?.takeIf { it.first == src.sourceId && it.second == date }?.let { return it.third }
        val m = timetable(date).associateBy { it.trainNo }
        tripsCache = Triple(src.sourceId, date, m)
        return m
    }

    /** 整天的班次（直達＋值得的轉乘方案），依出發時間排序；篩選與捲動在畫面端處理。 */
    suspend fun search(originId: String, destId: String, date: LocalDate, withFares: Boolean = true): SearchResult {
        val src = source()
        val p = plannerFor(date)
        val key = "${src.sourceId}/$date/$originId/$destId"
        val base = searchCache[key] ?: withContext(Dispatchers.Default) {
            val journeys = p.plan(originId, destId, 0, maxTransferOptions = 80)
            SearchResult(originId, destId, date, journeys.map { JourneyOption(it, null) }, src.sourceId)
        }.also {
            searchCache[key] = it
            while (searchCache.size > 20) searchCache.remove(searchCache.keys.first())
        }
        if (!withFares) return base
        val od = fareTable(originId, destId)
        val priced = base.options.map { o ->
            val j = o.journey
            if (j.isDirect) {
                o.copy(fare = od?.get(j.legs[0].trip.fareClass))
            } else {
                // TDX 每分鐘只能呼叫 5 次：轉乘不逐段查價，以起訖站票價、各段最高車種估算
                val cls = j.legs.minOf { it.trip.fareClass.ordinal }.let { FareClass.entries[it] }
                o.copy(fare = od?.get(cls), fareApprox = true)
            }
        }
        return base.copy(options = priced)
    }

    suspend fun minTransfer(stationId: String): Int =
        transferOverrides[stationId] ?: settings.current().minTransfer

    private val fareMemo = HashMap<String, Map<FareClass, Int>?>()

    suspend fun fareTable(o: String, d: String): Map<FareClass, Int>? {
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
                val fetched = runCatching { src.fares(o, d) }.getOrNull()
                if (!fetched.isNullOrEmpty()) {
                    dao.insertFare(
                        FareEntity(
                            src.sourceId, o, d, fetched[FareClass.EXPRESS], fetched[FareClass.CHUKUANG], fetched[FareClass.LOCAL],
                            System.currentTimeMillis(),
                        ),
                    )
                } else {
                    // 失敗不記憶，下次再試
                    return null
                }
                fetched
            }
        fareMemo[memoKey] = result
        return result
    }

    /** 即時動態（全線一次取回，短暫快取）。失敗時沿用上一份資料並帶錯誤訊息，不會中斷查詢。 */
    suspend fun live(force: Boolean = false): LiveSnapshot = liveLock.withLock {
        val src = source()
        val now = System.currentTimeMillis()
        liveCache?.takeIf {
            it.first == src.sourceId && now - it.second.fetchedAt < if (force) 20_000 else LIVE_TTL_MS
        }?.let { return it.second }
        val snap = try {
            val entries = src.liveBoard()
            val trips = runCatching { tripsByNo(now().toLocalDate()) }.getOrDefault(emptyMap())
            LiveSnapshot(DelayMerger.latestByTrain(entries, trips), now, null)
        } catch (e: DataSourceException) {
            LiveSnapshot(liveCache?.second?.trains ?: emptyMap(), liveCache?.second?.fetchedAt ?: 0, e.message)
        }
        liveCache = src.sourceId to snap
        snap
    }

    /** 車站看板：今日經過該站的車次（依該站時刻排序），不另外呼叫 API。 */
    suspend fun stationBoard(stationId: String, date: LocalDate = now().toLocalDate()): List<BoardEntry> =
        timetable(date).mapNotNull { t ->
            val i = t.indexOf(stationId)
            if (i < 0) null else BoardEntry(t, i)
        }.sortedBy { it.stop.departure }

    suspend fun trainByNo(no: String, date: LocalDate = now().toLocalDate()): Trip? =
        tripsByNo(date)[no.trim().trimStart('0').ifEmpty { "0" }] ?: tripsByNo(date)[no.trim()]

    /** 把整個車次包成一個「從首站到終點」的行程，方便重用詳情畫面。 */
    fun wholeTrip(t: Trip) = JourneyOption(Journey(listOf(Leg(t, 0, t.stops.lastIndex))), null)

    /** 每日同步：車站、今天、明天的時刻表，並清掉過期資料。 */
    suspend fun dailySync() {
        val src = source()
        val fresh = src.stations()
        if (fresh.isNotEmpty()) dao.insertStations(fresh.map { StationEntity.from(src.sourceId, it) })
        val today = now().toLocalDate()
        timetable(today, forceRefresh = true)
        timetable(today.plusDays(1), forceRefresh = true)
        dao.deleteTripsBefore(today.minusDays(1).toString())
        dao.deleteMetaBefore(today.minusDays(1).toString())
        onSourceChanged()
    }

    suspend fun onSourceChanged() {
        plannerLock.withLock {
            planner = null
            plannerKey = null
            searchCache.clear()
        }
        tripsCache = null
        fareMemo.clear()
        liveLock.withLock { liveCache = null }
    }

    fun lastSync(): Flow<dev.railpal.data.db.TimetableMetaEntity?> = dao.latestMeta()

    // ---- 搜尋歷史 / 常用路線 ----
    fun history(): Flow<List<HistoryEntity>> = historyDao.observeAll()

    /** 第一次啟動時預設釘選 新竹 → 花壇。 */
    suspend fun seedDefaults() {
        if (settings.seeded()) return
        if (historyDao.find(DEFAULT_ORIGIN, DEFAULT_DEST) == null) {
            historyDao.upsert(
                HistoryEntity(
                    originId = DEFAULT_ORIGIN, originName = "新竹", destId = DEFAULT_DEST, destName = "花壇",
                    pinned = true, lastUsed = System.currentTimeMillis(), useCount = 0,
                ),
            )
        }
        settings.markSeeded()
    }

    suspend fun recordSearch(o: Station, d: Station) =
        historyDao.record(o.id, o.name, d.id, d.name, System.currentTimeMillis(), HISTORY_KEEP)

    suspend fun setPinned(id: Long, pinned: Boolean) = historyDao.setPinned(id, pinned)

    suspend fun pinRoute(o: Station, d: Station, pinned: Boolean) {
        val h = historyDao.find(o.id, d.id)
        if (h == null) {
            historyDao.upsert(HistoryEntity(originId = o.id, originName = o.name, destId = d.id, destName = d.name, pinned = pinned, lastUsed = System.currentTimeMillis()))
        } else {
            historyDao.setPinned(h.id, pinned)
        }
    }

    suspend fun deleteHistory(id: Long) = historyDao.delete(id)

    suspend fun clearUnpinnedHistory() = historyDao.trimUnpinned(0)

    suspend fun widgetRoutes(): List<HistoryEntity> = historyDao.pinned().ifEmpty { historyDao.top(1) }

    /** 某路線從現在起的接下來幾班（考慮誤點：表定已過但誤點後尚未開出的車也列入）。 */
    suspend fun upcoming(originId: String, destId: String, count: Int, live: LiveSnapshot? = null): List<JourneyOption> {
        val n = now()
        val nowMin = n.hour * 60 + n.minute
        val res = search(originId, destId, n.toLocalDate(), withFares = false)
        val trains = live?.trains ?: emptyMap()
        return res.options.filter { o ->
            val first = o.journey.legs.first()
            first.departure + (trains[first.trip.trainNo]?.delayMinutes ?: 0) >= nowMin
        }.take(count)
    }
}

/** 金鑰優先順序：設定頁手動輸入（完整時）＞ 建置時內建；兩者都不完整則 null（改用示範資料）。 */
fun chooseCredentials(manual: TdxCredentials?, builtIn: TdxCredentials?): TdxCredentials? =
    manual?.takeIf { it.isComplete } ?: builtIn?.takeIf { it.isComplete }

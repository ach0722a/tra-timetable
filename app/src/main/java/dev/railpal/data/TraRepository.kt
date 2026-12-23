package dev.railpal.data

import android.content.Context
import android.util.Log
import dev.railpal.BuildConfig
import dev.railpal.data.db.AppDatabase
import dev.railpal.data.db.FareEntity
import dev.railpal.data.db.FavoriteEntity
import dev.railpal.data.db.FavoriteStationEntity
import dev.railpal.data.db.FavoriteTrainEntity
import dev.railpal.data.db.HistoryEntity
import dev.railpal.data.db.RouteUsageEntity
import dev.railpal.data.db.StationEntity
import dev.railpal.data.db.TripEntity
import dev.railpal.data.db.TripRecordEntity
import dev.railpal.data.mock.MockDataSource
import dev.railpal.data.tdx.TdxCredentials
import dev.railpal.data.tdx.TdxCallCounter
import dev.railpal.data.tdx.TdxDataSource
import dev.railpal.data.tdx.TdxFakeInterceptor
import dev.railpal.data.tdx.TdxMapper
import dev.railpal.domain.CalendarBookingParser
import dev.railpal.domain.CalendarTripResolution
import dev.railpal.domain.CalendarTripResolver
import dev.railpal.domain.CandidateSource
import dev.railpal.domain.CandidateTrip
import dev.railpal.domain.DayType
import dev.railpal.domain.DelayMerger
import dev.railpal.riding.RidingStore
import dev.railpal.riding.TripRecorder
import dev.railpal.domain.FareClass
import dev.railpal.domain.Journey
import dev.railpal.domain.JourneyPlanner
import dev.railpal.domain.Leg
import dev.railpal.domain.HiddenTickets
import dev.railpal.domain.PaidCalendarBooking
import dev.railpal.domain.ParsedCalendarBooking
import dev.railpal.domain.ResolvedCalendarTrip
import dev.railpal.domain.SelectedWidgetRoute
import dev.railpal.domain.ServiceDay
import dev.railpal.domain.Station
import dev.railpal.domain.StopTime
import dev.railpal.domain.TaiwanCalendar
import dev.railpal.domain.TraBookingV1Parser
import dev.railpal.domain.TrainClass
import dev.railpal.domain.TrainLive
import dev.railpal.domain.Trip
import dev.railpal.domain.WidgetBookingSelection
import dev.railpal.domain.WidgetRouteSelector
import dev.railpal.domain.WidgetRule
import dev.railpal.domain.normalizeTrainTypeName
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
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
    /** 用哪一份時刻表算的：當日（確定）或定期（備援，畫面會標示）。 */
    val kind: TimetableKind = TimetableKind.DAILY,
)

/** 當日時刻表的下載狀態。 */
enum class LoadState { LOADING, FAILED, READY }

/** 常用路線的接下來幾班。只有當日時刻表確定沒有班次時，[confirmedNone] 才是 true。 */
data class Upcoming(
    val options: List<JourneyOption>,
    val kind: TimetableKind,
    val dailyState: LoadState?,
    val favoriteTrainNos: Set<String> = emptySet(),
) {
    val confirmedNone: Boolean get() = options.isEmpty() && kind == TimetableKind.DAILY
}

/** 最愛車次今日運行狀態：[option] 為 null 表示該車次「今日未行駛」。 */
data class FavoriteTrainStatus(
    val favorite: FavoriteTrainEntity,
    val option: JourneyOption?,
    val timetableKind: TimetableKind,
    val dailyState: LoadState?,
) {
    val notRunningToday: Boolean get() = option == null
    val displayTypeName: String
        get() = option?.journey?.legs?.firstOrNull()?.trip?.displayTypeName
            ?: normalizeTrainTypeName(favorite.typeName)
    val trainClass: TrainClass get() = TrainClass.from(displayTypeName)
}

data class LiveSnapshot(val trains: Map<String, TrainLive>, val fetchedAt: Long, val error: String?) {
    /** 還能用的即時資料：沒抓過或超過 15 分鐘就是空的（審查 I2：不能拿很久以前的資料顯示準點／誤點）。 */
    fun usableTrains(nowMs: Long = System.currentTimeMillis()): Map<String, TrainLive> =
        if (dev.railpal.domain.LiveRules.usable(fetchedAt, nowMs)) trains else emptyMap()

    /** 資料 5～15 分鐘前抓的：畫面要標「N 分鐘前的資料」。 */
    fun ageNote(nowMs: Long = System.currentTimeMillis()): String? = dev.railpal.domain.LiveRules.ageNote(fetchedAt, nowMs)
}

/** 車站看板的一列：某車次在該站的到／離站。 */
data class BoardEntry(val trip: Trip, val stopIndex: Int) {
    val stop: StopTime get() = trip.stops[stopIndex]
    val isTerminal: Boolean get() = stopIndex == trip.stops.lastIndex
    val isOrigin: Boolean get() = stopIndex == 0
}

class TraRepository(private val context: Context) {
    private val db = AppDatabase.get(context)
    private val dao = db.timetable()
    private val historyDao = db.history()
    private val favoriteDao = db.favorites()
    val favorites = Favorites(favoriteDao)
    private val favoriteStationDao = db.favoriteStations()
    val favoriteStations = FavoriteStations(favoriteStationDao)
    private val favoriteTrainDao = db.favoriteTrains()
    val favoriteTrains = FavoriteTrains(favoriteTrainDao)
    private val routeUsageDao = db.routeUsage()
    val routeLearner = RouteLearner(routeUsageDao)
    val credentials = CredentialStore(context)
    val settings = SettingsStore(context)
    val ridingStore = RidingStore(context)
    val calendarBookingStore = CalendarBookingStore(context)
    private val tripRecordDao = db.tripRecords()

    /** 搭車紀錄（只存在手機上）。 */
    val trips = TripRecords(tripRecordDao)
    val tripRecorder = TripRecorder(context.applicationContext, this)

    fun tripRecordsFlow(): Flow<List<TripRecordEntity>> = tripRecordDao.observeActive()

    /** 中華民國政府行政機關辦公日曆表（內建 2026–2027，支援 filesDir 每年更新覆蓋）。 */
    @Volatile var calendar: TaiwanCalendar = loadCalendar()
        private set

    /** 背景下載（當日時刻表、預抓）用；不綁畫面，畫面關掉也會把已排隊的請求做完。 */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** 所有 TDX 請求共用的優先佇列（每分鐘 5 次）。 */
    val queue = RequestQueue()

    private val tdx = TdxDataSource({ effectiveCredentials() }, client = tdxClient(), queue = queue)
    private val mock = MockDataSource()

    /** APK 內建資料；背景更新寫到 filesDir/tdx/ 後重新載入。 */
    @Volatile var bundled = BundledData(::readTdxFile)
        private set

    private val plannerLock = Mutex()
    private var plannerKey: String? = null
    private var planner: JourneyPlanner? = null
    private val searchCache = LinkedHashMap<String, SearchResult>()
    private var tripsCache: Triple<String, LocalDate, Map<String, Trip>>? = null

    private val liveLock = Mutex()
    private var liveCache: Pair<String, LiveSnapshot>? = null

    /** 本機資料有更新（當日時刻表抓到等）時 +1，畫面據此重新查一次本機資料。 */
    val dataVersion = MutableStateFlow(0L)

    /** 本機行事曆異動（由 CalendarChangeObserver 觸發）時 +1，畫面可即時重掃。 */
    val calendarVersion = MutableStateFlow(0L)

    fun notifyCalendarChanged() {
        calendarVersion.update { it + 1 }
    }

    /** 當日時刻表下載排程：失敗後有等待時間，不會一直重試（審查 S1）。 */
    private val dailyLoader = DailyTimetableLoader(
        scope = scope,
        hasDay = { d -> dao.meta(source().sourceId, d.toString()) != null },
        download = { d, p -> downloadDaily(d, p) },
        onStored = { d ->
            invalidateLocal()
            // 今天的抓到後，明天的用最低優先順序預抓（不會擋住畫面要用的請求）
            if (d == now().toLocalDate()) ensureDaily(d.plusDays(1), Priority.BACKGROUND)
        },
    )

    /** 各日期當日時刻表的下載狀態。 */
    val dailyStates: kotlinx.coroutines.flow.StateFlow<Map<LocalDate, LoadState>> get() = dailyLoader.states

    companion object {
        val zone: ZoneId = ZoneId.of("Asia/Taipei")
        const val HISTORY_KEEP = 100
        /** 即時動態（全線一次抓）快取 90 秒；只有畫面正在顯示即時資料時才會更新。 */
        const val LIVE_TTL_MS = 90_000L
        /** 等即時資料最多 25 秒，超過就先沿用上一份（佇列裡的請求取消，下一輪再排）。 */
        const val LIVE_WAIT_MS = 25_000L
        /** 票價很少變動：查到後快取一年（全線票價表也打包在 APK 裡）。 */
        const val FARE_TTL_MS = 365L * 24 * 3600 * 1000
        const val LIVE_PENDING_HINT = "即時資料稍後更新"

        /** 主人的常用路線：第一次開啟時預設釘選。 */
        const val DEFAULT_ORIGIN = "1210" // 新竹
        const val DEFAULT_DEST = "3370" // 花壇

        /** 大站跨月台較遠，轉乘時間抓寬一點。 */
        val transferOverrides = mapOf("1000" to 7, "3300" to 7, "4400" to 7, "1210" to 6, "3360" to 6)

        fun now(): ZonedDateTime = ZonedDateTime.now(zone)
        fun nowMinutes(): Int = now().let { it.hour * 60 + it.minute }
    }

    private fun readTdxFile(name: String): String? {
        val updated = File(context.filesDir, "${BundledData.DIR}/$name")
        if (updated.exists()) runCatching { return updated.readText() }
        return runCatching { context.assets.open("${BundledData.DIR}/$name").bufferedReader().use { it.readText() } }.getOrNull()
    }

    private fun readAsset(path: String): String? =
        runCatching { context.assets.open(path).bufferedReader().use { it.readText() } }.getOrNull()

    private fun loadCalendar(): TaiwanCalendar {
        val base = TaiwanCalendar.parse(readAsset(TaiwanCalendar.ASSET_PATH))
        val overrideFile = File(context.filesDir, TaiwanCalendar.ASSET_PATH)
        if (!overrideFile.exists()) return base
        val extra = runCatching { TaiwanCalendar.parse(overrideFile.readText()) }.getOrNull() ?: return base
        return base.merge(extra)
    }

    /** 預留每年更新政府辦公日曆表：合併新年度並持久化至 filesDir。 */
    suspend fun updateCalendar(newYearCalendar: TaiwanCalendar) = withContext(Dispatchers.IO) {
        val merged = calendar.merge(newYearCalendar)
        val file = File(context.filesDir, TaiwanCalendar.ASSET_PATH)
        file.parentFile?.mkdirs()
        file.writeText(merged.toJson())
        calendar = merged
    }

    fun dayType(date: LocalDate = now().toLocalDate()): DayType = calendar.classify(date)

    /** debug 建置可用 -Ptdx.fake=429|replay 換成不連網的假 TDX（不用掉真實配額）。 */
    private fun tdxClient(): OkHttpClient {
        TdxCallCounter.log = { Log.i("TdxCalls", it) }
        val fake = BuildConfig.TDX_FAKE
        if (fake.isEmpty()) return TdxDataSource.defaultClient
        return TdxDataSource.defaultClient.newBuilder().addInterceptor(TdxFakeInterceptor(fake, ::readAsset)).build()
    }

    /** App 內設定頁輸入的金鑰優先；沒有的話用建置時從 local.properties 注入的金鑰。 */
    suspend fun effectiveCredentials(): TdxCredentials? {
        if (BuildConfig.TDX_FAKE.isNotEmpty()) return TdxCredentials("fake", "fake")
        return chooseCredentials(credentials.load(), TdxCredentials(BuildConfig.TDX_CLIENT_ID, BuildConfig.TDX_CLIENT_SECRET))
    }

    val hasBuiltInKey: Boolean get() = BuildConfig.TDX_CLIENT_ID.isNotBlank() && BuildConfig.TDX_CLIENT_SECRET.isNotBlank()

    suspend fun source(): TraDataSource {
        if (BuildConfig.TDX_FORCE_MOCK || settings.current().forceMock) return mock
        return if (effectiveCredentials() != null) tdx else mock
    }

    suspend fun isMock(): Boolean = source().sourceId == mock.sourceId

    /** 車站：本機快取（每週背景更新）→ APK 內建。畫面上不會為了車站清單打 API。縣市一律補上（選站分組用）。 */
    suspend fun stations(): List<Station> {
        val src = source()
        val cities = withContext(Dispatchers.IO) { bundled.stations.associate { it.id to it.city } }
        fun List<Station>.withCity() = map { s -> if (s.city.isBlank()) s.copy(city = cities[s.id].orEmpty()) else s }
        val cached = dao.stations(src.sourceId)
        if (cached.isNotEmpty()) return cached.map { it.toStation() }.withCity()
        if (src === tdx) {
            val b = withContext(Dispatchers.IO) { bundled.stations }
            if (b.isNotEmpty()) return b
        }
        val fresh = src.stations(Priority.TIMETABLE)
        dao.insertStations(fresh.map { StationEntity.from(src.sourceId, it) })
        return fresh.withCity()
    }

    // ---- 常用車站 ----
    fun favoriteStationsFlow(): Flow<List<FavoriteStationEntity>> = favoriteStationDao.observeAll()

    suspend fun toggleFavoriteStation(id: String): Boolean = favoriteStations.toggle(id)

    suspend fun reorderFavoriteStations(ids: List<String>) = favoriteStations.reorder(ids)

    /** 站碼 → 所屬路線（內建資料）。 */
    fun stationLines(): Map<String, List<String>> = bundled.stationLines

    private data class TimetableView(val trips: List<Trip>, val kind: TimetableKind)

    /**
     * 本機時刻表，不等網路：當日時刻表（已下載）優先；沒有的話用定期時刻表並在背景排隊下載當日時刻表。
     * 示範資料在本機產生，直接當作當日時刻表。
     */
    private suspend fun localTimetable(date: LocalDate, fetchPriority: Priority? = Priority.TIMETABLE): TimetableView {
        val src = source()
        val key = date.toString()
        if (dao.meta(src.sourceId, key) != null) {
            return TimetableView(dao.trips(src.sourceId, key).map { it.toTrip() }, TimetableKind.DAILY)
        }
        if (src !== tdx) {
            val trips = src.timetable(date)
            dao.replaceDay(src.sourceId, key, trips.map { TripEntity.from(src.sourceId, key, it) }, System.currentTimeMillis())
            return TimetableView(trips, TimetableKind.DAILY)
        }
        if (fetchPriority != null) ensureDaily(date, fetchPriority)
        val general = withContext(Dispatchers.Default) { bundled.generalTimetable.forDate(date) }
        return TimetableView(general, TimetableKind.GENERAL)
    }

    /** 某日時刻表（本機）。給看板、車次查詢等用。 */
    suspend fun timetable(date: LocalDate): List<Trip> = localTimetable(date).trips

    /**
     * 在背景排隊下載某日全台鐵時刻表（一次抓全線，之後所有起訖查詢都在本機算）。
     * 同一天同時只會有一個下載；已經在排隊時，用較高的優先順序再送一次會把佇列裡的請求升級。
     * 剛失敗過就不送（等待 5、15、60 分鐘），所以畫面重新整理不會變成一直重試。
     */
    fun ensureDaily(date: LocalDate, priority: Priority = Priority.TIMETABLE) {
        dailyLoader.ensure(date, priority)
    }

    /** 下載並存入 Room；成功回傳 true。被限流時佇列會延後重試，最後仍失敗才標記 FAILED（畫面顯示「稍後重試」）。 */
    suspend fun fetchDaily(date: LocalDate, priority: Priority): Boolean {
        if (source() !== tdx) return true
        return when (dailyLoader.fetch(date, priority)) {
            is DailyFetchResult.Updated, DailyFetchResult.AlreadyHave -> true
            else -> false
        }
    }

    /** 實際連網下載一天的時刻表並存起來；空的當作還沒公布（失敗）。 */
    private suspend fun downloadDaily(date: LocalDate, priority: Priority): Int {
        val src = source()
        if (src !== tdx) return 0
        val trips = src.timetable(date, priority)
        if (trips.isEmpty()) throw DataSourceException("當日時刻表尚未公布")
        val key = date.toString()
        dao.replaceDay(src.sourceId, key, trips.map { TripEntity.from(src.sourceId, key, it) }, System.currentTimeMillis())
        return trips.size
    }

    private suspend fun invalidateLocal() {
        plannerLock.withLock {
            planner = null
            plannerKey = null
            searchCache.clear()
        }
        tripsCache = null
        dataVersion.update { it + 1 }
    }

    /**
     * 搜尋用的車次：當日車次 + 前一日跨午夜仍在行駛的車次（只用本機資料）。
     * 前一天沒有當日時刻表時用定期時刻表補（不連網），不然凌晨那幾班會不見。
     */
    private suspend fun tripsForSearch(date: LocalDate): TimetableView {
        val today = localTimetable(date)
        val src = source()
        val yesterday = date.minusDays(1)
        val prev = if (dao.meta(src.sourceId, yesterday.toString()) != null) {
            dao.trips(src.sourceId, yesterday.toString()).map { it.toTrip() }
        } else if (src === tdx) {
            withContext(Dispatchers.Default) { bundled.generalTimetable.forDate(yesterday) }
        } else {
            emptyList()
        }
        return today.copy(trips = today.trips + ServiceDay.carriedFromPreviousDay(prev))
    }

    private suspend fun plannerFor(date: LocalDate): Pair<JourneyPlanner, TimetableKind> = plannerLock.withLock {
        val src = source()
        val minTransfer = settings.current().minTransfer
        val view = tripsForSearch(date)
        val k = "${src.sourceId}/$date/$minTransfer/${view.kind}/${view.trips.size}"
        planner?.takeIf { plannerKey == k }?.let { return it to view.kind }
        JourneyPlanner(view.trips, minTransfer, transferOverrides).also {
            planner = it
            plannerKey = k
            searchCache.clear()
        } to view.kind
    }

    suspend fun tripsByNo(date: LocalDate): Map<String, Trip> {
        val src = source()
        tripsCache?.takeIf { it.first == src.sourceId && it.second == date }?.let { return it.third }
        val m = localTimetable(date, fetchPriority = null).trips.associateBy { it.trainNo }
        tripsCache = Triple(src.sourceId, date, m)
        return m
    }

    /** 整天的班次（直達＋值得的轉乘方案），依出發時間排序；只用本機資料，不等網路。 */
    suspend fun search(originId: String, destId: String, date: LocalDate, withFares: Boolean = true): SearchResult {
        val src = source()
        val (p, kind) = plannerFor(date)
        val key = "${src.sourceId}/$date/$originId/$destId/$kind"
        val base = searchCache[key] ?: withContext(Dispatchers.Default) {
            val journeys = ServiceDay.boardingOnDay(p.plan(originId, destId, 0, maxTransferOptions = 80))
            SearchResult(originId, destId, date, journeys.map { JourneyOption(it, null) }, src.sourceId, kind)
        }.also {
            searchCache[key] = it
            while (searchCache.size > 20) searchCache.remove(searchCache.keys.first())
        }
        if (!withFares) return base
        // 票價只讀快取（全線票價表已打包在 APK），快取沒有時由呼叫端在背景 fareTable() 補上
        return withFares(base, cachedFareTable(originId, destId))
    }

    suspend fun minTransfer(stationId: String): Int =
        transferOverrides[stationId] ?: settings.current().minTransfer

    val fares = FareFetcher(
        readCache = { src, o, d ->
            dao.fare(src, o, d)?.takeIf { System.currentTimeMillis() - it.fetchedAt < FARE_TTL_MS }?.let { c ->
                buildMap {
                    c.express?.let { put(FareClass.EXPRESS, it) }
                    c.chukuang?.let { put(FareClass.CHUKUANG, it) }
                    c.local?.let { put(FareClass.LOCAL, it) }
                }
            } ?: if (src == tdx.sourceId) withContext(Dispatchers.IO) { bundled.fare(o, d) } else null
        },
        writeCache = { src, o, d, f ->
            dao.insertFare(FareEntity(src, o, d, f[FareClass.EXPRESS], f[FareClass.CHUKUANG], f[FareClass.LOCAL], System.currentTimeMillis()))
        },
    )

    /** 只讀快取（本機快取 → APK 內建全線票價表），不呼叫 API。 */
    suspend fun cachedFareTable(o: String, d: String): Map<FareClass, Int>? = fares.cached(source().sourceId, o, d)

    /** 快取優先；都沒有才打一次 ODFare（票價優先順序），被限流時排隊稍後重試。請在背景呼叫。 */
    suspend fun fareTable(o: String, d: String): Map<FareClass, Int>? {
        val src = source()
        return fares.get(src.sourceId, o, d) { src.fares(o, d, Priority.FARE) }
    }

    /** 把票價套進查詢結果（轉乘以起訖站票價、各段最高車種估算）。 */
    fun withFares(res: SearchResult, od: Map<FareClass, Int>?): SearchResult = res.copy(options = priceOptions(res.options, od))

    /** 上一份即時資料（不打 API）；首頁等不需要即時更新的畫面用。 */
    fun cachedLive(): LiveSnapshot? = liveCache?.second

    /**
     * 即時動態（全線一次取回，快取 [LIVE_TTL_MS]）。只有畫面正在顯示即時資料時才呼叫。
     * 排隊太久或失敗時沿用上一份資料並帶「即時資料稍後更新」提示，不會中斷查詢。
     */
    suspend fun live(force: Boolean = false): LiveSnapshot = liveLock.withLock {
        val src = source()
        val now = System.currentTimeMillis()
        liveCache?.takeIf {
            it.first == src.sourceId && it.second.error == null && now - it.second.fetchedAt < if (force) 20_000 else LIVE_TTL_MS
        }?.let { return it.second }
        val prev = liveCache?.takeIf { it.first == src.sourceId }?.second
        val entries = try {
            withTimeoutOrNull(LIVE_WAIT_MS) { src.liveBoard(Priority.LIVE) }
        } catch (e: DataSourceException) {
            null
        }
        val snap = if (entries == null) {
            LiveSnapshot(prev?.trains ?: emptyMap(), prev?.fetchedAt ?: 0, LIVE_PENDING_HINT)
        } else {
            val trips = runCatching { tripsByNo(now().toLocalDate()) }.getOrDefault(emptyMap())
            LiveSnapshot(DelayMerger.latestByTrain(entries, trips), System.currentTimeMillis(), null)
        }
        liveCache = src.sourceId to snap
        snap
    }

    /** 車站看板：今日經過該站的車次（本機時刻表 + 全線即時動態），不另外呼叫 API。 */
    suspend fun stationBoard(stationId: String, date: LocalDate = now().toLocalDate()): List<BoardEntry> =
        timetable(date).mapNotNull { t ->
            val i = t.indexOf(stationId)
            if (i < 0) null else BoardEntry(t, i)
        }.sortedBy { it.stop.departure }

    suspend fun trainByNo(no: String, date: LocalDate = now().toLocalDate()): Trip? =
        tripsByNo(date)[no.trim().trimStart('0').ifEmpty { "0" }] ?: tripsByNo(date)[no.trim()]

    /** 把整個車次包成一個「從首站到終點」的行程，方便重用詳情畫面。 */
    fun wholeTrip(t: Trip) = JourneyOption(Journey(listOf(Leg(t, 0, t.stops.lastIndex))), null)

    /** 每日背景同步（低優先順序）：今天、明天的全線時刻表，並清掉過期資料。 */
    suspend fun dailySync(): Boolean {
        val today = now().toLocalDate()
        val ok1 = fetchDaily(today, Priority.BACKGROUND)
        val ok2 = fetchDaily(today.plusDays(1), Priority.BACKGROUND)
        dao.deleteTripsBefore(today.minusDays(1).toString())
        dao.deleteMetaBefore(today.minusDays(1).toString())
        return ok1 && ok2
    }

    /** 每週背景更新（最低優先順序）：車站寫進 Room、定期時刻表存到 filesDir 覆蓋 APK 內建版。 */
    suspend fun weeklyStaticSync(): Boolean {
        val src = source()
        if (src !== tdx) return true
        return try {
            val st = src.stations(Priority.BACKGROUND)
            if (st.isNotEmpty()) dao.insertStations(st.map { StationEntity.from(src.sourceId, it) })
            val raw = tdx.generalTimetableRaw(Priority.BACKGROUND)
            if (runCatching { TdxMapper.generalTimetable(raw, strict = true) }.getOrNull()?.trains?.isNotEmpty() == true) {
                withContext(Dispatchers.IO) {
                    val dir = File(context.filesDir, BundledData.DIR).apply { mkdirs() }
                    val tmp = File(dir, BundledData.GENERAL_TIMETABLE + ".tmp")
                    tmp.writeText(raw)
                    tmp.renameTo(File(dir, BundledData.GENERAL_TIMETABLE))
                }
                bundled = BundledData(::readTdxFile)
                invalidateLocal()
            }
            true
        } catch (e: DataSourceException) {
            false
        }
    }

    /**
     * 每月背景更新常用路線的票價（全線票價表 ODFare 一次 660 MB，不適合在手機上抓；
     * 全表隨 APK 更新，這裡只更新常用路線，抓到的寫進長期快取）。
     */
    suspend fun monthlyFareSync(): Boolean {
        val src = source()
        if (src !== tdx) return true
        val routes = (favoriteDao.all().map { it.originId to it.destId } + historyDao.top(5).map { it.originId to it.destId }).distinct()
        var ok = true
        for ((o, d) in routes) {
            try {
                val f = src.fares(o, d, Priority.BACKGROUND)
                if (f.isNotEmpty()) {
                    dao.insertFare(FareEntity(src.sourceId, o, d, f[FareClass.EXPRESS], f[FareClass.CHUKUANG], f[FareClass.LOCAL], System.currentTimeMillis()))
                }
            } catch (e: DataSourceException) {
                ok = false
            }
        }
        fares.clearMemo()
        return ok
    }

    suspend fun onSourceChanged() {
        invalidateLocal()
        fares.clearMemo()
        liveLock.withLock { liveCache = null }
    }

    fun lastSync(): Flow<dev.railpal.data.db.TimetableMetaEntity?> = dao.latestMeta()

    // ---- 搜尋歷史 / 常用路線 ----
    fun history(): Flow<List<HistoryEntity>> = historyDao.observeAll()

    /** 上次從 [originId] 出發時查過的目的地站碼；完全沒查過回傳 null。 */
    suspend fun lastDestFromOrigin(originId: String): String? = historyDao.lastFromOrigin(originId)?.destId

    // ---- 我的最愛（路線＋車次）----
    fun favoritesFlow(): Flow<List<FavoriteEntity>> = favoriteDao.observeAll()

    fun favoriteTrainsFlow(): Flow<List<FavoriteTrainEntity>> = favoriteTrainDao.observeAll()

    fun routeUsageFlow(): Flow<List<RouteUsageEntity>> = routeUsageDao.observeAll()

    /**
     * 第一次啟動時預設加入：
     * - 新竹 → 花壇（Widget 規則：放假前一天）
     * - 花壇 → 新竹（Widget 規則：放假最後一天）
     */
    suspend fun seedDefaults() {
        if (settings.seeded()) return
        if (favoriteDao.all().isEmpty()) {
            favorites.add(DEFAULT_ORIGIN, "新竹", DEFAULT_DEST, "花壇", WidgetRule.EVE_OF_HOLIDAY)
            favorites.add(DEFAULT_DEST, "花壇", DEFAULT_ORIGIN, "新竹", WidgetRule.LAST_DAY_OF_HOLIDAY)
        }
        settings.markSeeded()
    }

    /** 常用車站預設值（新竹、花壇、彰化）：新安裝與舊版升級都只寫一次。 */
    suspend fun seedFavoriteStations() {
        favoriteStations.seedDefaults(settings.stationsSeeded())
        settings.markStationsSeeded()
    }

    suspend fun recordSearch(o: Station, d: Station) {
        val ts = System.currentTimeMillis()
        historyDao.record(o.id, o.name, d.id, d.name, ts, HISTORY_KEEP)
        routeLearner.record(dayType(), o.id, o.name, d.id, d.name, ts)
    }

    suspend fun toggleFavorite(o: Station, d: Station): Boolean = favorites.toggle(o.id, o.name, d.id, d.name)

    suspend fun addFavorite(oId: String, oName: String, dId: String, dName: String, rule: WidgetRule = WidgetRule.NONE) =
        favorites.add(oId, oName, dId, dName, rule)

    suspend fun setFavoriteWidgetRule(id: Long, rule: WidgetRule) = favorites.setWidgetRule(id, rule)

    suspend fun removeFavorite(id: Long) = favorites.removeById(id)

    suspend fun reorderFavorites(ids: List<Long>) = favorites.reorder(ids)

    suspend fun toggleFavoriteTrain(
        trainNo: String,
        typeName: String,
        originId: String,
        originName: String,
        destId: String,
        destName: String,
    ): Boolean = favoriteTrains.toggle(trainNo, typeName, originId, originName, destId, destName)

    suspend fun removeFavoriteTrain(id: Long) = favoriteTrains.removeById(id)

    suspend fun clearAutoLearning() = routeLearner.clear()

    /** 刪除單筆搜尋歷史。 */
    suspend fun deleteHistory(id: Long) = historyDao.delete(id)

    /** 全部清除搜尋歷史（我的最愛不受影響）。 */
    suspend fun clearHistory() = historyDao.deleteAll()

    // ---- 行事曆訂票（TRA_BOOKING_V1 已付款訂票 + 台鐵付款提醒備援；僅於本機記憶體解析，絕不上傳、不記 log）----

    /** 掃描行事曆中尚未過期的 `TRA_BOOKING_V1` 已付款訂票（前 1 天緩衝至未來 14 天，0 TDX 網路呼叫）。 */
    suspend fun scanPaidCalendarBookings(
        now: LocalDateTime = now().toLocalDateTime(),
    ): List<PaidCalendarBooking> {
        if (!settings.current().calendarSyncEnabled) return emptyList()
        if (!CalendarBookingScanner.hasCalendarPermission(context)) return emptyList()
        val descriptions = CalendarBookingScanner.scanPaidBookingDescriptions(context, now.toLocalDate())
        // 行事曆事件被刪掉時自動清掉對應的隱藏紀錄
        val hidden = calendarBookingStore.hiddenTickets()
        if (hidden.isNotEmpty()) {
            // 範圍要涵蓋自動記錄搭車往前找的天數，否則「不搭了」的票過兩天會被當成有搭
            val recent = CalendarBookingScanner.scanPaidBookingDescriptions(
                context,
                now.toLocalDate(),
                lookbackDays = CalendarBookingScanner.TRIP_RECORD_LOOKBACK_DAYS + 1,
            )
            val present = recent.mapNotNull { TraBookingV1Parser.parse(it) }.map { HiddenTickets.key(it) }.toSet()
            val kept = HiddenTickets.prune(hidden, present)
            if (kept.size != hidden.size) calendarBookingStore.retainHiddenTickets(kept)
        }
        if (descriptions.isEmpty()) return emptyList()
        return HiddenTickets.filterVisible(TraBookingV1Parser.parseUpcoming(descriptions, now), hidden)
    }

    /** 隱藏一張已付款車票（退票或不搭了）：首頁、Widget、自動偵測上車都不再使用。 */
    suspend fun hidePaidTicket(booking: PaidCalendarBooking): String {
        val key = HiddenTickets.key(booking)
        calendarBookingStore.hideTicket(key)
        trips.removeTicketRecords(booking.legs.map { it.departDateTime.toLocalDate().toString() to it.trainNo })
        return key
    }

    suspend fun unhidePaidTicket(key: String) = calendarBookingStore.unhideTicket(key)

    suspend fun clearHiddenPaidTickets() = calendarBookingStore.clearHiddenTickets()

    /** 選出桌面 Widget 此刻應優先顯示的 `TRA_BOOKING_V1` 已付款訂票（出發前 24h ～ 抵達後 30m）。 */
    suspend fun activePaidWidgetBooking(
        now: ZonedDateTime = now(),
    ): PaidCalendarBooking? {
        val list = runCatching { scanPaidCalendarBookings(now.toLocalDateTime()) }.getOrDefault(emptyList())
        if (list.isEmpty()) return null
        return TraBookingV1Parser.selectActiveBooking(list, now)
    }

    /** 掃描行事曆「台鐵付款提醒」並依優先序判斷即將搭乘車次（自動濾除與 `TRA_BOOKING_V1` 重複者，0 TDX 網路呼叫）。 */
    suspend fun resolveCalendarBookings(
        today: LocalDate = now().toLocalDate(),
        paidBookings: List<PaidCalendarBooking>? = null,
    ): List<ResolvedCalendarTrip> {
        if (!settings.current().calendarSyncEnabled) return emptyList()
        if (!CalendarBookingScanner.hasCalendarPermission(context)) return emptyList()
        val rawEvents = CalendarBookingScanner.scanRawEvents(context, today)
        if (rawEvents.isEmpty()) return emptyList()
        val stations = runCatching { stations() }.getOrDefault(emptyList())
        val rawParsed = CalendarBookingParser.parseAll(rawEvents, stations, today)
        if (rawParsed.isEmpty()) return emptyList()

        val paid = paidBookings ?: runCatching { scanPaidCalendarBookings() }.getOrDefault(emptyList())
        val parsed = HiddenTickets.filterLegacy(
            TraBookingV1Parser.deduplicateLegacyReminders(paid, rawParsed),
            calendarBookingStore.hiddenTickets(),
        )
        if (parsed.isEmpty()) return emptyList()

        val savedSelections = calendarBookingStore.all()
        val nowMs = System.currentTimeMillis()
        val pendingBookings = calendarBookingStore.validPendingBookings(nowMs)
        val favTrains = favoriteTrainDao.all()
        val tripsByDate = HashMap<LocalDate, List<Trip>>()
        val faresByOd = HashMap<Pair<String, String>, Map<FareClass, Int>?>()

        return parsed.map { booking ->
            val trips = tripsByDate.getOrPut(booking.rideDate) {
                runCatching { localTimetable(booking.rideDate, fetchPriority = null).trips }.getOrDefault(emptyList())
            }
            val fare = faresByOd.getOrPut(booking.origin.id to booking.dest.id) {
                runCatching { cachedFareTable(booking.origin.id, booking.dest.id) }.getOrNull()
            }
            val resolved = CalendarTripResolver.resolve(
                booking = booking,
                savedTrainNo = savedSelections[booking.bookingCode],
                favoriteTrains = favTrains,
                tripsForDate = trips,
                fareTable = fare,
                pendingBookings = pendingBookings,
                nowMs = nowMs,
            )
            // 單筆待訂票自動配對成功：順手把訂票代碼綁定該車次並清掉已配對的待訂票，避免殘留（主人之後仍可點更換車次覆蓋）
            if (resolved.resolution == CalendarTripResolution.PENDING_SINGLE) {
                resolved.trainNo?.let { no ->
                    calendarBookingStore.save(booking.bookingCode, no)
                    calendarBookingStore.removePendingForRouteDate(booking.rideDate, booking.origin.id, booking.dest.id)
                }
            }
            resolved
        }
    }

    /** 儲存主人對此訂票代碼選擇的車次（本機 DataStore），並清理該日同路線的待訂票紀錄。 */
    suspend fun saveCalendarBookingTrain(
        bookingCode: String,
        trainNo: String,
        rideDate: LocalDate? = null,
        originId: String? = null,
        destId: String? = null,
    ) {
        calendarBookingStore.save(bookingCode, trainNo)
        if (rideDate != null && !originId.isNullOrBlank() && !destId.isNullOrBlank()) {
            calendarBookingStore.removePendingForRouteDate(rideDate, originId, destId)
        }
    }

    /** 主人點擊「訂票」時記錄本機待訂票（7 天內自動配對行事曆付款提醒，逾期自動清理，絕不上傳或記 log）。 */
    suspend fun recordPendingBooking(
        rideDate: LocalDate,
        originId: String,
        destId: String,
        trainNo: String,
    ) {
        calendarBookingStore.recordPendingBooking(rideDate, originId, destId, trainNo)
    }

    /** 查詢某筆訂票在乘車日該段起訖站的所有直達班次（供選車次畫面使用）。 */
    suspend fun directOptionsForBooking(booking: ParsedCalendarBooking): List<JourneyOption> {
        val today = now().toLocalDate()
        val fetchPriority = if (!booking.rideDate.isAfter(today.plusDays(1))) Priority.TIMETABLE else null
        val trips = localTimetable(booking.rideDate, fetchPriority = fetchPriority).trips
        val fare = runCatching { cachedFareTable(booking.origin.id, booking.dest.id) }.getOrNull()
        return CalendarTripResolver.directOptionsForBooking(booking, trips, fare)
    }

    /** 選出桌面 Widget 此刻應優先顯示的舊版付款提醒預訂車次（僅於無 `TRA_BOOKING_V1` 時作為備援）。 */
    suspend fun activeWidgetBooking(
        now: ZonedDateTime = now(),
        live: LiveSnapshot? = cachedLive(),
        paidBookings: List<PaidCalendarBooking>? = null,
    ): WidgetBookingSelection? {
        val resolved = runCatching { resolveCalendarBookings(now.toLocalDate(), paidBookings) }.getOrDefault(emptyList())
        if (resolved.isEmpty()) return null
        val delays = live?.usableTrains()?.mapValues { it.value.delayMinutes }.orEmpty()
        return CalendarTripResolver.selectForWidget(resolved, now, delays)
    }

    /** 取出今日已認出的行事曆訂票班次（`TRA_BOOKING_V1` 第一段優先，其次付款提醒備援），作為自動偵測上車最高優先候選（0 API 呼叫）。 */
    suspend fun calendarRidingCandidates(date: LocalDate = now().toLocalDate()): List<CandidateTrip> {
        if (!settings.current().calendarSyncEnabled) return emptyList()
        if (!CalendarBookingScanner.hasCalendarPermission(context)) return emptyList()
        val paid = runCatching { scanPaidCalendarBookings() }.getOrDefault(emptyList())
        val out = ArrayList<CandidateTrip>()
        val seen = HashSet<Pair<String, String>>()

        if (paid.isNotEmpty()) {
            val stations = runCatching { stations() }.getOrDefault(emptyList())
            val trips = runCatching { localTimetable(date, fetchPriority = null).trips }.getOrDefault(emptyList())
            for (cand in TraBookingV1Parser.ridingCandidatesForDate(paid, date, stations, trips)) {
                if (seen.add(cand.trip.trainNo to cand.originStationId)) {
                    out += cand
                }
            }
        }

        val resolved = runCatching { resolveCalendarBookings(date, paid) }.getOrDefault(emptyList())
        for (cand in CalendarTripResolver.ridingCandidatesForDate(resolved, date)) {
            if (seen.add(cand.trip.trainNo to cand.originStationId)) {
                out += cand
            }
        }
        return out
    }

    /**
     * 收集自動偵測上車的候選班次（純本機時刻表，0 API 呼叫）：
     * 最高優先為當日已認出的行事曆預訂車次，其次涵蓋最愛車次、最近查詢歷史與最愛路線。
     */
    suspend fun ridingCandidates(date: LocalDate = now().toLocalDate()): List<CandidateTrip> {
        val trips = localTimetable(date, fetchPriority = null).trips
        if (trips.isEmpty()) return emptyList()
        val byNo = trips.associateBy { it.trainNo }
        val out = ArrayList<CandidateTrip>()
        val seen = HashSet<Pair<String, String>>()

        // 0. 最高優先：乘車當天已認出的行事曆預訂班次（即使不在最愛或查詢歷史內）
        for (cal in calendarRidingCandidates(date)) {
            if (seen.add(cal.trip.trainNo to cal.originStationId)) {
                out += cal
            }
        }

        val favRoutes = favoriteDao.all()
        val favDestByOrigin = favRoutes.groupBy { it.originId }.mapValues { (_, list) -> list.first().destId }

        // 1. 最愛車次（明確指定車次＋起訖站）
        for (ft in favoriteTrainDao.all()) {
            val trip = byNo[ft.trainNo] ?: continue
            val fromIdx = trip.indexOf(ft.originId)
            val toIdx = trip.indexOf(ft.destId)
            if (fromIdx >= 0 && toIdx > fromIdx && seen.add(trip.trainNo to ft.originId)) {
                out += CandidateTrip(
                    trip = trip,
                    originStationId = ft.originId,
                    searchDestId = ft.destId,
                    favoriteRouteDestId = favDestByOrigin[ft.originId],
                    source = CandidateSource.FAVORITE_TRAIN,
                )
            }
        }

        // 2. 最近查詢歷史（前 5 條路線的直達車）
        for (h in historyDao.top(5)) {
            for (trip in trips) {
                val fromIdx = trip.indexOf(h.originId)
                val toIdx = trip.indexOf(h.destId)
                if (fromIdx >= 0 && toIdx > fromIdx && seen.add(trip.trainNo to h.originId)) {
                    out += CandidateTrip(
                        trip = trip,
                        originStationId = h.originId,
                        searchDestId = h.destId,
                        favoriteRouteDestId = favDestByOrigin[h.originId],
                        source = CandidateSource.SEARCH_HISTORY,
                    )
                }
            }
        }

        // 3. 最愛路線的直達車
        for (f in favRoutes) {
            for (trip in trips) {
                val fromIdx = trip.indexOf(f.originId)
                val toIdx = trip.indexOf(f.destId)
                if (fromIdx >= 0 && toIdx > fromIdx && seen.add(trip.trainNo to f.originId)) {
                    out += CandidateTrip(
                        trip = trip,
                        originStationId = f.originId,
                        searchDestId = null,
                        favoriteRouteDestId = f.destId,
                        source = CandidateSource.FAVORITE_ROUTE,
                    )
                }
            }
        }
        return out
    }

    /** 依今日日期類型、路線規則、上班日預設路線與自動學習選出 Widget 要顯示的路線（純本機，0 API 呼叫）。 */
    suspend fun selectedWidgetRoutes(dayType: DayType = dayType()): List<SelectedWidgetRoute> {
        val st = settings.current()
        val favs = favoriteDao.all()
        val learned = routeLearner.forDayType(dayType)
        val hist = historyDao.top(2).map { RouteRef(it.originId, it.originName, it.destId, it.destName) }
        return WidgetRouteSelector.select(
            dayType = dayType,
            favorites = favs,
            workdayDefault = st.workdayDefaultRoute,
            workdayDefaultCustomized = st.workdayCustomized,
            learnedForDayType = learned,
            fallbackHistory = hist,
            maxRoutes = 2,
        )
    }

    /** Widget 顯示路線（向後相容介面）。 */
    suspend fun widgetRoutes(): List<RouteRef> = selectedWidgetRoutes().map { it.route }

    /** 計算每個最愛車次的今日班次狀態；當日無該車次或未停靠起訖站時 option 為 null（「今日未行駛」）。 */
    suspend fun favoriteTrainStatuses(
        trains: List<FavoriteTrainEntity>,
        date: LocalDate = now().toLocalDate(),
    ): List<FavoriteTrainStatus> {
        if (trains.isEmpty()) return emptyList()
        val view = localTimetable(date, fetchPriority = null)
        val byNo = view.trips.associateBy { it.trainNo }
        val dState = dailyStates.value[date]
        return trains.map { fav ->
            val trip = byNo[fav.trainNo]
            val opt = trip?.let { t ->
                val fromIdx = t.indexOf(fav.originId)
                val toIdx = t.indexOf(fav.destId)
                if (fromIdx >= 0 && toIdx > fromIdx) {
                    val fare = cachedFareTable(fav.originId, fav.destId)?.get(t.fareClass)
                    JourneyOption(Journey(listOf(Leg(t, fromIdx, toIdx))), fare)
                } else null
            }
            FavoriteTrainStatus(fav, opt, view.kind, dState)
        }
    }

    /**
     * 某路線從現在起的接下來幾班（考慮誤點：表定已過但誤點後尚未開出的車也列入）。只用本機資料。
     * 若 [prioritizeFavorites] 為 true，同路線尚未發車的最愛車次優先排在最前面。
     */
    suspend fun upcoming(
        originId: String,
        destId: String,
        count: Int,
        live: LiveSnapshot? = null,
        prioritizeFavorites: Boolean = true,
    ): Upcoming {
        val n = now()
        val nowMin = n.hour * 60 + n.minute
        val res = search(originId, destId, n.toLocalDate(), withFares = false)
        val trains = live?.usableTrains() ?: emptyMap()
        val remaining = res.options.filter { o ->
            val first = o.journey.legs.first()
            first.departure + (trains[first.trip.trainNo]?.delayMinutes ?: 0) >= nowMin
        }
        val favNos = if (prioritizeFavorites) favoriteTrains.trainNosForRoute(originId, destId) else emptySet()
        val list = if (favNos.isNotEmpty()) {
            WidgetRouteSelector.prioritizeFavoriteTrains(remaining, favNos, count)
        } else {
            remaining.take(count)
        }
        return Upcoming(list, res.kind, dailyStates.value[n.toLocalDate()], favNos)
    }
}

/** 金鑰優先順序：設定頁手動輸入（完整時）＞ 建置時內建；兩者都不完整則 null（改用示範資料）。 */
fun chooseCredentials(manual: TdxCredentials?, builtIn: TdxCredentials?): TdxCredentials? =
    manual?.takeIf { it.isComplete } ?: builtIn?.takeIf { it.isComplete }

/** TDX 每分鐘只能呼叫 5 次：轉乘不逐段查價，以起訖站票價、各段最高車種估算。 */
fun priceOptions(options: List<JourneyOption>, od: Map<FareClass, Int>?): List<JourneyOption> = options.map { o ->
    val j = o.journey
    if (j.isDirect) {
        o.copy(fare = od?.get(j.legs[0].trip.fareClass), fareApprox = false)
    } else {
        val cls = j.legs.minOf { it.trip.fareClass.ordinal }.let { FareClass.entries[it] }
        o.copy(fare = od?.get(cls), fareApprox = true)
    }
}

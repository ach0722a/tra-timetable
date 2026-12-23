package dev.railpal.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.railpal.R
import dev.railpal.RailPalApp
import dev.railpal.data.AppSettings
import dev.railpal.data.BoardEntry
import dev.railpal.data.CalendarBookingScanner
import dev.railpal.data.DataSourceException
import dev.railpal.data.DailyFetchResult
import dev.railpal.data.FavoriteTrainStatus
import dev.railpal.data.JourneyOption
import dev.railpal.data.LiveSnapshot
import dev.railpal.data.RouteRef
import dev.railpal.data.SearchResult
import dev.railpal.data.ThemeMode
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import dev.railpal.data.Upcoming
import dev.railpal.data.TimetableKind
import dev.railpal.data.LoadState
import dev.railpal.data.TraRepository
import dev.railpal.data.db.HistoryEntity
import dev.railpal.data.toRoute
import dev.railpal.data.db.FavoriteEntity
import dev.railpal.data.db.FavoriteStationEntity
import dev.railpal.data.db.FavoriteTrainEntity
import dev.railpal.data.db.RouteUsageEntity
import dev.railpal.domain.CalendarBookingParser
import dev.railpal.domain.CalendarTripResolution
import dev.railpal.domain.CoarseCoordinate
import dev.railpal.domain.DayType
import dev.railpal.domain.FareClass
import dev.railpal.domain.Journey
import dev.railpal.domain.Leg
import dev.railpal.domain.LocationOriginResolver
import dev.railpal.domain.PaidCalendarBooking
import dev.railpal.domain.LiveRules
import dev.railpal.domain.LiveState
import dev.railpal.domain.QueryDate
import dev.railpal.domain.ResolvedCalendarTrip
import dev.railpal.domain.RowLabels
import dev.railpal.domain.RidingDetector
import dev.railpal.domain.RidingEnd
import dev.railpal.domain.RidingProgress
import dev.railpal.domain.RidingSession
import dev.railpal.domain.Station
import dev.railpal.domain.StationTools
import dev.railpal.domain.TimeParser
import dev.railpal.domain.TrainClass
import dev.railpal.domain.WidgetRule
import dev.railpal.riding.AutoBoardingMonitorWorker
import dev.railpal.riding.RidingForegroundService
import dev.railpal.widget.RouteWidget
import dev.railpal.widget.WidgetState
import dev.railpal.work.DailySyncWorker
import dev.railpal.work.WidgetRefreshScheduler
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.format.DateTimeFormatter

enum class Screen { HOME, RESULTS, DETAIL, SETTINGS, BOARD, MAP, FAVORITES, CALENDAR_PICKER, TRIPS }
enum class TimeMode(val label: String) { DEPART("出發時間"), ARRIVE("抵達時間") }
enum class TypeFilter(val label: String) {
    ALL("全部車種"),
    TZE_CHIANG_3000("自強3000"),
    TZE_CHIANG("一般自強"),
    PUYUMA_TAROKO("普悠瑪／太魯閣"),
    CHUKUANG("莒光"),
    RESERVED("對號列車"),
    LOCAL("區間車"),
}
enum class TransferMode(val label: String) { DIRECT("直達"), WITH_TRANSFER("含轉乘") }

/** 常用路線卡片。[upcoming] 為 null 表示還在算；[failed] 表示本機資料也拿不到（顯示「稍後重試」）。 */
data class PinnedSummary(val route: RouteRef, val upcoming: Upcoming?, val failed: Boolean = false) {
    val next: List<JourneyOption> get() = upcoming?.options.orEmpty()

    /** 卡片沒有班次時要顯示的文字：只有當日時刻表確定今天沒車才說「今日已無班次」。 */
    val emptyText: String
        get() = when {
            failed -> "稍後重試"
            upcoming == null -> "載入中…"
            upcoming.confirmedNone -> "今日已無班次"
            upcoming.dailyState == LoadState.FAILED -> "稍後重試"
            else -> "載入中…"
        }

    /** 目前顯示的是定期時刻表（當日時刻表還沒抓到）。 */
    val general: Boolean get() = upcoming?.kind == TimetableKind.GENERAL
}

/** 這些畫面需要即時動態；只有它們在前景顯示時才更新（App 在背景不輪詢）。 */
val LIVE_SCREENS = setOf(Screen.RESULTS, Screen.DETAIL, Screen.BOARD, Screen.MAP)

data class UiState(
    val stations: List<Station> = emptyList(),
    val origin: Station? = null,
    val dest: Station? = null,
    val date: LocalDate = TraRepository.now().toLocalDate(),
    /** 使用者指定的日期；null = 「今天」（跟著日子走，過了午夜自動換成新的一天）。 */
    val pinnedDate: LocalDate? = null,
    /** null = 現在 */
    val timeMinutes: Int? = null,
    /** 每分鐘 +1，讓顯示「現在」的畫面重畫（審查 S3）。 */
    val minuteTick: Long = 0,
    val timeMode: TimeMode = TimeMode.DEPART,
    val typeFilter: TypeFilter = TypeFilter.ALL,
    val transferMode: TransferMode = TransferMode.DIRECT,
    val searching: Boolean = false,
    val result: SearchResult? = null,
    /** 查詢時採用的時間（分），結果頁用來決定捲動位置。 */
    val anchorMinutes: Int = 0,
    val error: String? = null,
    val selected: JourneyOption? = null,
    /** 直接開啟預訂班次詳情時對應的乘車日（避免把未來日期誤判成今日即時誤點）。 */
    val selectedDate: LocalDate? = null,
    val live: LiveSnapshot? = null,
    /** 金鑰／資料來源判斷完成前為 false：此時顯示載入中，不顯示示範資料橫幅。 */
    val sourceReady: Boolean = false,
    val mock: Boolean = false,
    val keySource: String = "",
    /** 結果頁的票價還在背景查詢（快取沒有、可能在排隊等 TDX 限流）。 */
    val faresPending: Boolean = false,
    val pinned: List<PinnedSummary> = emptyList(),
    val favoriteTrainStatuses: List<FavoriteTrainStatus> = emptyList(),
    val paidCalendarBookings: List<PaidCalendarBooking> = emptyList(),
    val calendarBookings: List<ResolvedCalendarTrip> = emptyList(),
    /** 上次讀取行事曆的時間（hh:mm）；尚未讀取或未開啟時為 null。 */
    val calendarLastScan: String? = null,
    val pickingBooking: ResolvedCalendarTrip? = null,
    val pickingBookingOptions: List<JourneyOption> = emptyList(),
    val pickingBookingLoading: Boolean = false,
    val todayDayType: DayType = DayType.WORKDAY,
    val boardStation: Station? = null,
    val board: List<BoardEntry> = emptyList(),
    val boardLoading: Boolean = false,
    val stack: List<Screen> = listOf(Screen.HOME),
    val message: String? = null,
    /** 剛隱藏的車票鍵：MainActivity 顯示帶「復原」的 Snackbar 後清除。 */
    val undoHideKey: String? = null,
    /** 沒有直達車時自動改列轉乘方案。 */
    val autoTransfer: Boolean = false,
) {
    val screen: Screen get() = stack.last()

    val filtered: List<JourneyOption>
        get() {
            val all = result?.options.orEmpty().filter { matchesType(it.journey, typeFilter) }
            val directs = all.filter { it.journey.isDirect }
            return if (transferMode == TransferMode.DIRECT && directs.isNotEmpty()) directs else all
        }

    val showingTransfers: Boolean
        get() = filtered.any { !it.journey.isDirect }

    companion object {
        fun matchesType(j: Journey, f: TypeFilter): Boolean = when (f) {
            TypeFilter.ALL -> true
            TypeFilter.TZE_CHIANG_3000 -> j.legs.all { it.trip.trainClass == TrainClass.TZE_CHIANG_3000 }
            TypeFilter.TZE_CHIANG -> j.legs.all { it.trip.trainClass == TrainClass.TZE_CHIANG }
            TypeFilter.PUYUMA_TAROKO -> j.legs.all {
                it.trip.trainClass == TrainClass.PUYUMA || it.trip.trainClass == TrainClass.TAROKO
            }
            TypeFilter.CHUKUANG -> j.legs.all { it.trip.trainClass == TrainClass.CHUKUANG }
            TypeFilter.RESERVED -> j.legs.all { it.trip.fareClass != FareClass.LOCAL }
            TypeFilter.LOCAL -> j.legs.all { it.trip.fareClass == FareClass.LOCAL }
        }
    }
}

class MainViewModel(app: Application) : AndroidViewModel(app) {
    val repo: TraRepository = RailPalApp.repo(app)

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    val history: StateFlow<List<HistoryEntity>> =
        repo.history().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** 常用車站（選站畫面「★ 常用」）。 */
    val favoriteStations: StateFlow<List<FavoriteStationEntity>> =
        repo.favoriteStationsFlow().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    fun toggleFavoriteStation(id: String) = viewModelScope.launch {
        val now = repo.toggleFavoriteStation(id)
        val name = _state.value.stations.firstOrNull { it.id == id }?.name ?: id
        _state.update { it.copy(message = if (now) "已把$name 加入常用車站" else "已從常用車站移除$name") }
    }

    fun reorderFavoriteStations(ids: List<String>) = viewModelScope.launch { repo.reorderFavoriteStations(ids) }

    /** 我的最愛（路線，依使用者排序）。 */
    val favorites: StateFlow<List<FavoriteEntity>> =
        repo.favoritesFlow().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** 最愛車次（依使用者排序）。 */
    val favoriteTrains: StateFlow<List<FavoriteTrainEntity>> =
        repo.favoriteTrainsFlow().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** 自動學習紀錄（依日期類型統計路線查詢次數）。 */
    val routeUsage: StateFlow<List<RouteUsageEntity>> =
        repo.routeUsageFlow().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** 有沒有還沒回答「有搭完嗎」的搭車紀錄（首頁圖示顯示紅點）。 */
    val hasTripQuestion: StateFlow<Boolean> = repo.tripRecordsFlow().map { list -> list.any { it.isPending } }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    val settings = repo.settings.settings.stateIn(viewModelScope, SharingStarted.Eagerly, AppSettings())
    val lastSync = repo.lastSync().stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** 搭乘中模式即時工作階段與進度（與前景服務共用狀態）。 */
    val ridingSession: StateFlow<RidingSession?> = repo.ridingStore.session
    val ridingProgress: StateFlow<RidingProgress?> = repo.ridingStore.progress

    private val _showChangeAlighting = MutableStateFlow(false)
    val showChangeAlighting: StateFlow<Boolean> = _showChangeAlighting.asStateFlow()

    /** Activity 是否在前景（由 MainActivity 的生命週期設定）。 */
    private val foreground = MutableStateFlow(false)

    /** 使用者是否已經手動變更過出發／抵達站（或從 Widget 指定路線）；為 true 時絕不讓冷啟動定位覆蓋。 */
    @Volatile private var userEditedStations = false

    /** 冷啟動定位只於本次 App 啟動執行一次（頁面切換回首頁或旋轉螢幕不重跑）。 */
    @Volatile private var coldStartLocationClaimed = false

    private var initialSetupJob: Job? = null

    /** 「今天」換日、指定日期已過就改回今天；回傳日期有沒有變。 */
    private fun rollDate(): Boolean {
        val today = TraRepository.now().toLocalDate()
        var changed = false
        _state.update { st ->
            val q = QueryDate(st.date, st.pinnedDate, st.timeMinutes).roll(today)
            changed = q.date != st.date
            st.copy(
                date = q.date,
                pinnedDate = q.pinned,
                timeMinutes = q.timeMinutes,
                todayDayType = if (changed) repo.dayType() else st.todayDayType,
                minuteTick = st.minuteTick + 1,
            )
        }
        return changed
    }

    fun setForeground(v: Boolean) {
        foreground.value = v
        repo.tripRecorder.foreground = v
        if (v) {
            rollDate()
            _state.update { it.copy(todayDayType = repo.dayType()) }
            viewModelScope.launch {
                // 放著幾小時再打開：「下一班」用現在的時間重算（只讀手機上的資料）
                refreshPinned()
                refreshFavoriteTrains()
                val calEnabled = runCatching { repo.settings.current().calendarSyncEnabled }.getOrDefault(false)
                RailPalApp.calendarObserver(getApplication()).syncRegistration(calEnabled)
                runCatching { repo.tripRecorder.recover() }
                refreshCalendarBookings()
                RouteWidget.updateIfDayStateChanged(getApplication())
                WidgetRefreshScheduler.scheduleNext(getApplication())
            }
        }
    }

    init {
        _state.update { it.copy(todayDayType = repo.dayType()) }
        initialSetupJob = viewModelScope.launch {
            repo.seedDefaults()
            repo.seedFavoriteStations()
            reloadSource().join()
            prefetchPinnedFares()
        }
        viewModelScope.launch { favorites.collect { refreshPinned() } }
        viewModelScope.launch {
            favoriteTrains.collect {
                refreshFavoriteTrains()
                refreshPinned()
                refreshCalendarBookings()
            }
        }
        viewModelScope.launch {
            settings.map { it.calendarSyncEnabled }.distinctUntilChanged().drop(1).collect { enabled ->
                RailPalApp.calendarObserver(getApplication()).syncRegistration(enabled)
                refreshCalendarBookings()
                RouteWidget.updateAllLocalOnly(getApplication())
            }
        }
        viewModelScope.launch {
            repo.calendarVersion.drop(1).collect {
                refreshCalendarBookings()
            }
        }
        // 當日時刻表抓到（或下載狀態改變）時，用新的本機資料重新整理畫面
        viewModelScope.launch {
            combine(repo.dataVersion, repo.dailyStates) { v, s -> v to s }.drop(1).collect { refreshFromLocal() }
        }
        // 前景時每分鐘重算首頁（換日、已開走的車不再寫「下一班」）；只讀手機上的資料，0 次 TDX 呼叫
        viewModelScope.launch {
            foreground.collectLatest { fg ->
                if (!fg) return@collectLatest
                while (true) {
                    val n = TraRepository.now()
                    delay(((60 - n.second) * 1000L).coerceIn(1_000L, 60_000L))
                    val dayChanged = rollDate()
                    refreshPinned()
                    if (dayChanged) {
                        refreshFavoriteTrains()
                        refreshCalendarBookings()
                    }
                }
            }
        }
        // 即時動態：只有前景、而且畫面需要時才每 90 秒更新一次
        viewModelScope.launch {
            combine(foreground, _state.map { it.screen in LIVE_SCREENS }.distinctUntilChanged()) { fg, need -> fg && need }
                .distinctUntilChanged()
                .collectLatest { active ->
                    if (!active) return@collectLatest
                    while (true) {
                        val snap = repo.live()
                        _state.update { it.copy(live = snap) }
                        delay(TraRepository.LIVE_TTL_MS)
                    }
                }
        }
    }

    /** 本機資料更新後：重算結果頁（保留選取）、常用路線、車站看板。 */
    private suspend fun refreshFromLocal() {
        _state.value.result?.let { cur ->
            val res = runCatching { repo.search(cur.originId, cur.destId, cur.date) }.getOrNull()
            if (res != null) {
                _state.update { st ->
                    if (st.result?.originId != cur.originId || st.result.destId != cur.destId || st.result.date != cur.date) st
                    else st.copy(
                        result = res,
                        selected = st.selected?.let { sel -> res.options.firstOrNull { it.journey.key == sel.journey.key } ?: sel },
                    )
                }
                fillFares(res)
            }
        }
        _state.value.boardStation?.takeIf { _state.value.screen == Screen.BOARD }?.let { st ->
            runCatching { repo.stationBoard(st.id, TraRepository.now().toLocalDate()) }.getOrNull()?.let { list ->
                _state.update { it.copy(board = list) }
            }
        }
        refreshPinned()
        refreshFavoriteTrains()
        refreshCalendarBookings()
    }

    fun reloadSource() = viewModelScope.launch {
        repo.onSourceChanged()
        val mock = repo.isMock()
        val keySource = when {
            mock -> "示範資料"
            repo.credentials.load()?.isComplete == true -> "TDX（設定頁金鑰）"
            else -> "TDX（建置內建金鑰）"
        }
        try {
            val stations = repo.stations()
            _state.update { s ->
                s.copy(
                    stations = stations,
                    sourceReady = true,
                    mock = mock,
                    keySource = keySource,
                    origin = s.origin?.let { o -> stations.firstOrNull { it.id == o.id } }
                        ?: stations.firstOrNull { it.id == TraRepository.DEFAULT_ORIGIN },
                    dest = s.dest?.let { d -> stations.firstOrNull { it.id == d.id } }
                        ?: stations.firstOrNull { it.id == TraRepository.DEFAULT_DEST },
                    error = null,
                )
            }
        } catch (e: DataSourceException) {
            // 車站清單有 APK 內建資料，正常不會走到這裡；萬一失敗也只顯示小提示，不擋操作
            _state.update { it.copy(sourceReady = true, mock = mock, keySource = keySource, error = "資料稍後更新") }
        }
        refreshPinned()
        refreshFavoriteTrains()
        refreshCalendarBookings()
    }

    /** 常用路線的票價先在背景排隊查好寫進快取，之後查時刻表就直接有票價。 */
    private fun prefetchPinnedFares() = viewModelScope.launch {
        repo.favoritesFlow().first().forEach { r -> runCatching { repo.fareTable(r.originId, r.destId) } }
    }

    private var fareJob: Job? = null

    /** 結果沒有票價（快取沒有）時在背景查；被限流會排隊重試，查到後更新同一份結果。 */
    private fun fillFares(res: SearchResult) {
        fareJob?.cancel()
        if (res.options.none { it.fare == null }) {
            _state.update { it.copy(faresPending = false) }
            return
        }
        _state.update { it.copy(faresPending = true) }
        fareJob = viewModelScope.launch {
            val od = runCatching { repo.fareTable(res.originId, res.destId) }.getOrNull()
            _state.update { st ->
                val cur = st.result
                if (cur == null || cur.originId != res.originId || cur.destId != res.destId || cur.date != res.date) {
                    st
                } else {
                    val priced = repo.withFares(cur, od)
                    st.copy(
                        result = priced,
                        faresPending = false,
                        selected = st.selected?.let { sel -> priced.options.firstOrNull { it.journey.key == sel.journey.key } ?: sel },
                    )
                }
            }
        }
    }

    fun refreshLive() = viewModelScope.launch {
        val snap = repo.live(force = true)
        _state.update { it.copy(live = snap, message = snap.error) }
        refreshPinned()
    }

    private suspend fun refreshPinned() {
        val pinned = favorites.value.map { it.toRoute() }
        if (pinned.isEmpty()) {
            _state.update { it.copy(pinned = emptyList()) }
            return
        }
        val live = _state.value.live ?: repo.cachedLive()
        val list = pinned.map { r ->
            runCatching { PinnedSummary(r, repo.upcoming(r.originId, r.destId, 2, live)) }
                .getOrElse { PinnedSummary(r, null, failed = true) }
        }
        _state.update { it.copy(pinned = list) }
    }

    private suspend fun refreshFavoriteTrains() {
        val trains = favoriteTrains.value
        if (trains.isEmpty()) {
            _state.update { it.copy(favoriteTrainStatuses = emptyList()) }
            return
        }
        val statuses = runCatching { repo.favoriteTrainStatuses(trains) }.getOrDefault(emptyList())
        _state.update { it.copy(favoriteTrainStatuses = statuses) }
    }

    /** 掃描本機行事曆訂票（`TRA_BOOKING_V1` 已付款優先，其次付款提醒備援；純本機記憶體，0 TDX 呼叫、0 log）。 */
    suspend fun refreshCalendarBookings() {
        val paidList = runCatching { repo.scanPaidCalendarBookings() }.getOrDefault(emptyList())
        val legacyList = runCatching { repo.resolveCalendarBookings(paidBookings = paidList) }.getOrDefault(emptyList())
        val scanned = runCatching {
            repo.settings.current().calendarSyncEnabled && CalendarBookingScanner.hasCalendarPermission(getApplication())
        }.getOrDefault(false)
        val scanTime = TraRepository.now().let { "%02d:%02d".format(it.hour, it.minute) }
        _state.update {
            it.copy(
                paidCalendarBookings = paidList,
                calendarBookings = legacyList,
                calendarLastScan = if (scanned) scanTime else null,
            )
        }
        runCatching { repo.tripRecorder.recordTickets() }
        val today = TraRepository.now().toLocalDate()
        val hasTodayBooking = paidList.any { it.date == today || it.legs.first().departDateTime.toLocalDate() == today } ||
            legacyList.any { it.isResolved && it.booking.rideDate == today }
        val autoDetect = runCatching { repo.settings.current().autoDetectRiding }.getOrDefault(false)
        AutoBoardingMonitorWorker.syncSchedule(getApplication(), autoDetect || hasTodayBooking)
    }

    fun rescanCalendarBookings(showToast: Boolean = false) = viewModelScope.launch {
        refreshCalendarBookings()
        RouteWidget.updateAllLocalOnly(getApplication())
        if (showToast) {
            val count = _state.value.paidCalendarBookings.size + _state.value.calendarBookings.size
            _state.update {
                it.copy(
                    message = RowLabels.calendarScanStatus(it.calendarLastScan, it.paidCalendarBookings.size) +
                        if (count > it.paidCalendarBookings.size) "（另有 ${count - it.paidCalendarBookings.size} 筆付款提醒）" else "",
                )
            }
        }
    }

    /** 已隱藏（退票或不搭了）的車票鍵集合；設定頁顯示「已隱藏 N 張票」。 */
    val hiddenTickets: StateFlow<Set<String>> =
        repo.calendarBookingStore.hiddenTicketsFlow.stateIn(viewModelScope, SharingStarted.Eagerly, emptySet())

    /** 首頁「不搭了」：隱藏這張票，首頁、Widget、自動偵測上車都拿掉，並提供復原。 */
    fun hidePaidTicket(booking: PaidCalendarBooking) = viewModelScope.launch {
        val key = repo.hidePaidTicket(booking)
        _state.update { st -> st.copy(paidCalendarBookings = st.paidCalendarBookings.filterNot { it.bookingCode == booking.bookingCode && it.date == booking.date }) }
        afterHiddenChanged()
        _state.update { it.copy(undoHideKey = key) }
    }

    fun undoHidePaidTicket(key: String) = viewModelScope.launch {
        repo.unhidePaidTicket(key)
        afterHiddenChanged()
    }

    fun consumeUndoHide() = _state.update { it.copy(undoHideKey = null) }

    /** 設定頁「全部顯示」：清掉所有隱藏紀錄。 */
    fun showAllHiddenTickets() = viewModelScope.launch {
        val n = hiddenTickets.value.size
        repo.clearHiddenPaidTickets()
        afterHiddenChanged()
        _state.update { it.copy(message = "已重新顯示 $n 張票") }
    }

    private suspend fun afterHiddenChanged() {
        refreshCalendarBookings()
        RouteWidget.updateAllLocalOnly(getApplication())
    }

    fun setCalendarSyncEnabled(enabled: Boolean) = viewModelScope.launch {
        repo.settings.setCalendarSyncEnabled(enabled)
        RailPalApp.calendarObserver(getApplication()).syncRegistration(enabled)
        refreshCalendarBookings()
        RouteWidget.updateAllLocalOnly(getApplication())
        WidgetRefreshScheduler.scheduleNext(getApplication())
        _state.update {
            it.copy(
                message = if (enabled) "已開啟顯示行事曆訂票（僅在本機記憶體解析）"
                else "已關閉顯示行事曆訂票",
            )
        }
    }

    fun openPaidBookingDetail(booking: PaidCalendarBooking, twoPane: Boolean) {
        val leg = booking.primaryDetailLeg
        val stations = _state.value.stations
        val stationIndex = buildMap {
            for (s in stations) {
                val key = StationTools.normalize(s.name)
                if (key.isNotEmpty() && key !in this) put(key, s)
            }
        }
        val originId = CalendarBookingParser.matchStation(leg.from, stationIndex)?.id
        val destId = CalendarBookingParser.matchStation(leg.to, stationIndex)?.id
        openBookingTrainFromWidget(
            trainNo = leg.trainNo,
            originId = originId,
            destId = destId,
            dateStr = leg.departDateTime.toLocalDate().toString(),
            twoPane = twoPane,
        )
    }

    fun dismissCalendarPrompt() = viewModelScope.launch {
        repo.settings.markCalendarPromptDismissed()
    }

    fun openCalendarTrainPicker(trip: ResolvedCalendarTrip) {
        _state.update {
            it.copy(
                pickingBooking = trip,
                pickingBookingOptions = emptyList(),
                pickingBookingLoading = true,
                stack = it.stack.filter { s -> s != Screen.CALENDAR_PICKER } + Screen.CALENDAR_PICKER,
            )
        }
        viewModelScope.launch {
            val opts = runCatching { repo.directOptionsForBooking(trip.booking) }.getOrDefault(emptyList())
            _state.update { st ->
                if (st.pickingBooking?.booking?.bookingCode != trip.booking.bookingCode) st
                else st.copy(pickingBookingOptions = opts, pickingBookingLoading = false)
            }
        }
    }

    fun selectTrainForBooking(bookingCode: String, option: JourneyOption) = viewModelScope.launch {
        val leg = option.journey.legs.firstOrNull() ?: return@launch
        val pickedBooking = _state.value.pickingBooking?.booking
        repo.saveCalendarBookingTrain(
            bookingCode = bookingCode,
            trainNo = leg.trip.trainNo,
            rideDate = pickedBooking?.rideDate,
            originId = pickedBooking?.origin?.id,
            destId = pickedBooking?.dest?.id,
        )
        refreshCalendarBookings()
        RouteWidget.updateAllLocalOnly(getApplication())
        WidgetRefreshScheduler.scheduleNext(getApplication())
        val dateStr = pickedBooking?.let { "${it.rideDate.monthValue}/${it.rideDate.dayOfMonth}" }.orEmpty()
        _state.update { st ->
            val newStack = st.stack.filter { it != Screen.CALENDAR_PICKER }.ifEmpty { listOf(Screen.HOME) }
            st.copy(
                pickingBooking = null,
                pickingBookingOptions = emptyList(),
                pickingBookingLoading = false,
                stack = newStack,
                message = "已設定 $dateStr 搭乘 ${leg.trip.displayTypeName} ${leg.trip.trainNo} 次",
            )
        }
    }

    /** 主人在 App 內按「訂票」時記錄待訂票（本機 7 天有效），用於自動配對行事曆付款提醒。 */
    fun recordPendingBooking(rideDate: LocalDate, originId: String, destId: String, trainNo: String) = viewModelScope.launch {
        repo.recordPendingBooking(rideDate, originId, destId, trainNo)
        refreshCalendarBookings()
    }

    /** 針對整段行程（直達或轉乘各段）記錄待訂票。 */
    fun recordPendingBooking(rideDate: LocalDate, journey: Journey) = viewModelScope.launch {
        journey.legs.forEach { leg ->
            repo.recordPendingBooking(rideDate, leg.from.stationId, leg.to.stationId, leg.trip.trainNo)
        }
        refreshCalendarBookings()
    }

    fun openCalendarBookingDetail(trip: ResolvedCalendarTrip, twoPane: Boolean) {
        val opt = trip.option
        if (opt == null) {
            openCalendarTrainPicker(trip)
            return
        }
        _state.update {
            val base = it.stack.takeWhile { s -> s != Screen.DETAIL }
            it.copy(
                selected = opt,
                selectedDate = trip.booking.rideDate,
                stack = if (twoPane) base else base + Screen.DETAIL,
            )
        }
    }

    fun openBookingTrainFromWidget(
        trainNo: String,
        originId: String?,
        destId: String?,
        dateStr: String?,
        twoPane: Boolean,
    ) = viewModelScope.launch {
        initialSetupJob?.join()
        val rideDate = runCatching { dateStr?.let { LocalDate.parse(it) } }.getOrNull() ?: TraRepository.now().toLocalDate()
        val trip = runCatching { repo.trainByNo(trainNo, rideDate) }.getOrNull() ?: return@launch
        val fromIdx = originId?.let { trip.indexOf(it) }?.takeIf { it >= 0 } ?: 0
        val toIdx = destId?.let { trip.indexOf(it) }?.takeIf { it > fromIdx } ?: trip.stops.lastIndex
        val fare = if (originId != null && destId != null) {
            runCatching { repo.cachedFareTable(originId, destId)?.get(trip.fareClass) }.getOrNull()
        } else null
        val opt = JourneyOption(Journey(listOf(Leg(trip, fromIdx, toIdx))), fare)
        _state.update {
            val base = it.stack.takeWhile { s -> s != Screen.DETAIL }
            it.copy(
                selected = opt,
                selectedDate = rideDate,
                stack = if (twoPane) base else base + Screen.DETAIL,
            )
        }
    }

    fun setOrigin(s: Station) {
        userEditedStations = true
        _state.update { it.copy(origin = s) }
    }

    fun setDest(s: Station) {
        userEditedStations = true
        _state.update { it.copy(dest = s) }
    }

    fun swap() {
        userEditedStations = true
        _state.update { it.copy(origin = it.dest, dest = it.origin) }
    }

    fun markUserEditedStations() {
        userEditedStations = true
    }

    /** 標記冷啟動定位已啟動；同一次冷啟動僅回傳一次 true。 */
    fun claimColdStartLocation(): Boolean = synchronized(this) {
        if (coldStartLocationClaimed || userEditedStations) false
        else {
            coldStartLocationClaimed = true
            true
        }
    }

    suspend fun hasAskedLocationPermission(): Boolean = repo.settings.locationPermissionAsked()

    fun markLocationPermissionAsked() = viewModelScope.launch { repo.settings.markLocationPermissionAsked() }

    /**
     * 冷啟動非同步定位預設出發站與目的地：
     * - 等內建車站與常用車站預設值載入完畢後於背景執行（逾時約 3 秒自動放棄）
     * - 常用車站 5 km 內優先；若為常用車站，目的地自動帶出上次從該站出發的歷史紀錄（無紀錄則留空）
     * - 若使用者已手動改站則直接放棄，絕不覆蓋。
     */
    fun applyColdStartLocation(fetchLocation: suspend () -> CoarseCoordinate?) = viewModelScope.launch {
        initialSetupJob?.join()
        if (userEditedStations) return@launch
        val stations = _state.value.stations.ifEmpty { runCatching { repo.stations() }.getOrDefault(emptyList()) }
        val favIds = runCatching { repo.favoriteStations.ids().toSet() }.getOrDefault(emptySet())
        val resolved = LocationOriginResolver.resolveWithTimeout(
            timeoutMs = LocationOriginResolver.DEFAULT_TIMEOUT_MS,
            fetchLocation = fetchLocation,
            stations = stations,
            favoriteStationIds = favIds,
            currentDest = _state.value.dest,
            lastDestIdForOrigin = { oId -> repo.lastDestFromOrigin(oId) },
            isManuallyEdited = { userEditedStations },
        ) ?: return@launch
        _state.update { s ->
            if (userEditedStations) s else s.copy(origin = resolved.origin, dest = resolved.dest)
        }
    }
    fun setDate(d: LocalDate) = _state.update {
        val q = QueryDate(it.date, it.pinnedDate, it.timeMinutes).pick(d, TraRepository.now().toLocalDate())
        it.copy(date = q.date, pinnedDate = q.pinned)
    }
    fun setTime(m: Int?) = _state.update { it.copy(timeMinutes = m) }
    fun setNow() = _state.update { it.copy(timeMinutes = null, date = TraRepository.now().toLocalDate(), pinnedDate = null) }
    fun toggleTimeMode() = _state.update { it.copy(timeMode = TimeMode.entries[(it.timeMode.ordinal + 1) % TimeMode.entries.size]) }
    fun cycleType() = _state.update { it.copy(typeFilter = TypeFilter.entries[(it.typeFilter.ordinal + 1) % TypeFilter.entries.size]) }
    fun setType(t: TypeFilter) = _state.update { it.copy(typeFilter = t) }
    fun toggleTransfer() = _state.update { it.copy(transferMode = TransferMode.entries[(it.transferMode.ordinal + 1) % TransferMode.entries.size]) }
    fun setTransfer(t: TransferMode) = _state.update { it.copy(transferMode = t) }
    fun consumeMessage() = _state.update { it.copy(message = null) }

    fun searchRoute(originId: String, destId: String) = viewModelScope.launch {
        userEditedStations = true
        val stations = _state.value.stations.ifEmpty { runCatching { repo.stations() }.getOrDefault(emptyList()) }
        val o = stations.firstOrNull { it.id == originId } ?: return@launch
        val d = stations.firstOrNull { it.id == destId } ?: return@launch
        _state.update { it.copy(stations = stations, origin = o, dest = d, timeMinutes = null, date = TraRepository.now().toLocalDate(), pinnedDate = null) }
        search()
    }

    fun search() {
        rollDate()
        val s = _state.value
        val o = s.origin ?: return
        val d = s.dest ?: return
        if (o.id == d.id) {
            _state.update { it.copy(message = "起訖站不能相同") }
            return
        }
        val now = TraRepository.now()
        val anchor = s.timeMinutes ?: if (s.date == now.toLocalDate()) now.hour * 60 + now.minute else 0
        _state.update { it.copy(searching = true, error = null, selected = null) }
        viewModelScope.launch {
            try {
                val res = repo.search(o.id, d.id, s.date)
                repo.recordSearch(o, d)
                _state.update { st ->
                    st.copy(
                        searching = false,
                        result = res,
                        anchorMinutes = anchor,
                        stack = listOf(Screen.HOME, Screen.RESULTS),
                        autoTransfer = st.transferMode == TransferMode.DIRECT && res.options.none { it.journey.isDirect },
                    )
                }
                fillFares(res)
            } catch (e: DataSourceException) {
                _state.update { it.copy(searching = false, error = e.message) }
            }
        }
    }

    fun select(o: JourneyOption, twoPane: Boolean) = _state.update {
        val base = it.stack.takeWhile { s -> s != Screen.DETAIL }
        it.copy(selected = o, selectedDate = null, stack = if (twoPane) base else base + Screen.DETAIL)
    }

    fun openSettings() = _state.update { it.copy(stack = it.stack + Screen.SETTINGS) }
    fun openMap() = _state.update { it.copy(stack = it.stack + Screen.MAP) }

    fun openBoard(station: Station) {
        _state.update { it.copy(boardStation = station, board = emptyList(), boardLoading = true, stack = it.stack.filter { s -> s != Screen.BOARD } + Screen.BOARD) }
        viewModelScope.launch {
            try {
                val list = repo.stationBoard(station.id, TraRepository.now().toLocalDate())
                _state.update { it.copy(board = list, boardLoading = false) }
            } catch (e: DataSourceException) {
                _state.update { it.copy(boardLoading = false, message = e.message) }
            }
        }
    }

    fun lookupTrain(no: String, twoPane: Boolean) = viewModelScope.launch {
        if (no.isBlank()) return@launch
        try {
            val t = repo.trainByNo(no)
            if (t == null) {
                _state.update { it.copy(message = "今天沒有 $no 次列車") }
            } else {
                val opt = repo.wholeTrip(t)
                _state.update { it.copy(selected = opt, stack = if (twoPane) listOf(Screen.HOME) else listOf(Screen.HOME, Screen.DETAIL)) }
            }
        } catch (e: DataSourceException) {
            _state.update { it.copy(message = e.message) }
        }
    }

    fun back(): Boolean {
        val s = _state.value
        if (s.stack.size <= 1) {
            if (s.selected != null) {
                _state.update { it.copy(selected = null) }
                return true
            }
            return false
        }
        val popped = s.stack.last()
        _state.update {
            it.copy(
                stack = it.stack.dropLast(1),
                selected = if (popped == Screen.DETAIL) null else it.selected,
                selectedDate = if (popped == Screen.DETAIL) null else it.selectedDate,
                result = if (popped == Screen.RESULTS) null else it.result,
                pickingBooking = if (popped == Screen.CALENDAR_PICKER) null else it.pickingBooking,
                pickingBookingOptions = if (popped == Screen.CALENDAR_PICKER) emptyList() else it.pickingBookingOptions,
            )
        }
        return true
    }

    fun goHome() = _state.update {
        it.copy(
            stack = listOf(Screen.HOME),
            result = null,
            selected = null,
            selectedDate = null,
            pickingBooking = null,
            pickingBookingOptions = emptyList(),
        )
    }

    fun openTrips() = _state.update { it.copy(stack = it.stack.filter { s -> s != Screen.TRIPS } + Screen.TRIPS) }

    fun setAutoRecordTrips(enabled: Boolean) = viewModelScope.launch { repo.settings.setAutoRecordTrips(enabled) }

    fun openFavorites() = _state.update { it.copy(stack = it.stack.filter { s -> s != Screen.FAVORITES } + Screen.FAVORITES) }

    /** 結果頁右上的愛心：加入或移出我的最愛。 */
    fun toggleFavoriteCurrent() = viewModelScope.launch {
        val res = _state.value.result ?: return@launch
        val names = _state.value.stations.associate { it.id to it.name }
        val o = Station(res.originId, names[res.originId] ?: res.originId)
        val d = Station(res.destId, names[res.destId] ?: res.destId)
        val now = repo.toggleFavorite(o, d)
        RouteWidget.updateAllLocalOnly(getApplication())
        _state.update { it.copy(message = if (now) "已加入我的最愛，首頁與 Widget 會顯示下一班" else "已從我的最愛移除") }
    }

    fun removeFavorite(id: Long) = viewModelScope.launch {
        repo.removeFavorite(id)
        RouteWidget.updateAllLocalOnly(getApplication())
    }

    /** 我的最愛清單拖曳排序後，依新順序存回去。 */
    fun reorderFavorites(ids: List<Long>) = viewModelScope.launch {
        repo.reorderFavorites(ids)
        RouteWidget.updateAllLocalOnly(getApplication())
    }

    /** 設定最愛路線的 Widget 顯示規則（放假前一天／放假最後一天／上班日／總是／不指定）。 */
    fun setFavoriteWidgetRule(id: Long, rule: WidgetRule) = viewModelScope.launch {
        repo.setFavoriteWidgetRule(id, rule)
        RouteWidget.updateAllLocalOnly(getApplication())
        _state.update { it.copy(message = "Widget 規則已設為「${rule.label}」") }
    }

    /** 結果頁／詳情頁加入或移出「最愛車次」。 */
    fun toggleFavoriteTrain(
        trainNo: String,
        typeName: String,
        originId: String,
        originName: String,
        destId: String,
        destName: String,
    ) = viewModelScope.launch {
        val added = repo.toggleFavoriteTrain(trainNo, typeName, originId, originName, destId, destName)
        RouteWidget.updateAllLocalOnly(getApplication())
        _state.update {
            it.copy(
                message = if (added) "已將 $trainNo 次（$originName→$destName）加入最愛車次"
                else "已從最愛車次移除 $trainNo 次",
            )
        }
    }

    fun removeFavoriteTrain(id: Long) = viewModelScope.launch {
        repo.removeFavoriteTrain(id)
        RouteWidget.updateAllLocalOnly(getApplication())
    }

    fun openFavoriteTrain(status: FavoriteTrainStatus, twoPane: Boolean) {
        val opt = status.option
        if (opt == null) {
            _state.update { it.copy(message = "${status.favorite.trainNo} 次列車今日未行駛") }
        } else {
            select(opt, twoPane)
        }
    }

    /** 設定頁：指定上班日 Widget 預設路線。 */
    fun setWorkdayDefault(origin: Station, dest: Station) = viewModelScope.launch {
        repo.settings.setWorkdayDefault(origin.id, origin.name, dest.id, dest.name, customized = true)
        RouteWidget.updateAllLocalOnly(getApplication())
        _state.update { it.copy(message = "上班日預設路線已設為 ${origin.name} → ${dest.name}") }
    }

    /** 設定頁：恢復上班日預設路線為初始設定（新竹 → 花壇，並允許自動學習）。 */
    fun resetWorkdayDefault() = viewModelScope.launch {
        repo.settings.setWorkdayDefault(TraRepository.DEFAULT_ORIGIN, "新竹", TraRepository.DEFAULT_DEST, "花壇", customized = false)
        RouteWidget.updateAllLocalOnly(getApplication())
        _state.update { it.copy(message = "已恢復上班日預設路線（新竹 → 花壇）") }
    }

    /** 設定頁：清除依日期類型統計的自動學習紀錄。 */
    fun clearAutoLearning() = viewModelScope.launch {
        repo.clearAutoLearning()
        RouteWidget.updateAllLocalOnly(getApplication())
        _state.update { it.copy(message = "已清除常查路線紀錄") }
    }

    /** 設定頁即時預覽不同日期類型的 Widget 顯示狀態（0 次 TDX API 呼叫）。 */
    suspend fun loadWidgetPreview(dayType: DayType): WidgetState =
        RouteWidget.buildState(repo, dayType, _state.value.live ?: repo.cachedLive(), includeRiding = false, includeBooking = false)

    /** 刪除單筆搜尋歷史（垃圾桶）。 */
    fun deleteHistory(h: HistoryEntity) = viewModelScope.launch { repo.deleteHistory(h.id) }

    fun clearHistory() = viewModelScope.launch { repo.clearHistory() }

    /** 分享文字：從最接近現在的班次起列出最多 8 班。 */
    fun shareText(): String {
        val s = _state.value
        val res = s.result ?: return ""
        val names = s.stations.associate { it.id to it.name }
        val list = s.filtered
        val start = list.indexOfFirst { it.journey.departure >= s.anchorMinutes }.coerceAtLeast(0)
        val live = s.live?.usableTrains().orEmpty()
        val now = TraRepository.now()
        val nowMin = now.hour * 60 + now.minute
        return buildString {
            append("${names[res.originId]} → ${names[res.destId]}　${res.date.format(dateFmt)}\n")
            list.drop(start).take(8).forEach { o ->
                val j = o.journey
                val first = j.legs.first().trip
                append("${TimeParser.format(j.departure)} → ${TimeParser.format(j.arrival)}　")
                append(j.legs.joinToString("＋") { "${it.trip.displayTypeName} ${it.trip.trainNo}" })
                if (!j.isDirect) append("（${j.transferStationIds.joinToString("、") { names[it] ?: it }} 轉）")
                // 只有今天發車、還沒開走的車才寫即時狀態（審查 I1、I2）
                val l = live[first.trainNo]
                val sameDay = res.date == now.toLocalDate()
                if (LiveRules.appliesTo(res.date, first, now.toLocalDate(), nowMin) && (l != null || (sameDay && j.departure >= nowMin))) {
                    append("　" + LiveState.of(l).text)
                }
                o.fare?.let { append("　$${it}${if (o.fareApprox) " 約" else ""}") }
                append('\n')
            }
            append("— ").append(getApplication<Application>().getString(R.string.app_name))
        }.trimEnd()
    }

    // ---- 設定 ----
    fun saveCredentials(id: String, secret: String) = viewModelScope.launch {
        if (id.isBlank() || secret.isBlank()) {
            _state.update { it.copy(message = "Client ID 與 Client Secret 都要填") }
            return@launch
        }
        repo.credentials.save(id, secret)
        _state.update { it.copy(message = "已加密儲存，正在用 TDX 下載時刻表…") }
        reloadSource().join()
        DailySyncWorker.runNow(getApplication())
    }

    fun clearCredentials() = viewModelScope.launch {
        repo.credentials.clear()
        _state.update { it.copy(message = "已刪除設定頁金鑰") }
        reloadSource()
    }

    fun setForceMock(v: Boolean) = viewModelScope.launch {
        repo.settings.setForceMock(v)
        reloadSource()
    }

    fun setTheme(m: ThemeMode) = viewModelScope.launch { repo.settings.setTheme(m) }

    fun setMinTransfer(v: Int) = viewModelScope.launch {
        repo.settings.setMinTransfer(v)
        repo.onSourceChanged()
    }

    // ---- 搭乘中模式 ----
    fun startRiding(leg: Leg, manual: Boolean = true) {
        viewModelScope.launch {
            val favDest = favorites.value.firstOrNull { it.originId == leg.from.stationId }?.destId
            val destId = RidingDetector.resolveDefaultAlightingStation(
                trip = leg.trip,
                originStationId = leg.from.stationId,
                searchDestId = leg.to.stationId,
                favoriteRouteDestId = favDest,
            )
            startRidingInternal(
                trainNo = leg.trip.trainNo,
                typeName = leg.trip.displayTypeName,
                originId = leg.from.stationId,
                alightingId = destId,
                manual = manual,
            )
        }
    }

    fun startRiding(
        trainNo: String,
        typeName: String,
        originId: String,
        alightingId: String,
        manual: Boolean = true,
    ) {
        startRidingInternal(trainNo, typeName, originId, alightingId, manual)
    }

    private fun startRidingInternal(
        trainNo: String,
        typeName: String,
        originId: String,
        alightingId: String,
        manual: Boolean,
    ) {
        RidingForegroundService.startRiding(
            context = getApplication(),
            trainNo = trainNo,
            typeName = typeName,
            originStationId = originId,
            alightingStationId = alightingId,
            manual = manual,
        )
        val destName = _state.value.stations.firstOrNull { it.id == alightingId }?.name ?: alightingId
        _state.update { it.copy(message = "已開啟搭乘中進度通知（$typeName $trainNo 次，往$destName）") }
    }

    fun stopRiding() {
        _showChangeAlighting.value = false
        val ending = repo.ridingStore.ending()
        RidingForegroundService.stopRiding(getApplication())
        repo.tripRecorder.settle(ending, RidingEnd.STOPPED)
        _state.update { it.copy(message = "已結束搭乘追蹤") }
    }

    fun openChangeAlightingDialog() {
        val session = ridingSession.value ?: return
        _showChangeAlighting.value = true
        if (ridingProgress.value == null) {
            viewModelScope.launch {
                val today = TraRepository.now().toLocalDate()
                val trip = runCatching {
                    repo.trainByNo(session.trainNo, today) ?: repo.trainByNo(session.trainNo, today.minusDays(1))
                }.getOrNull() ?: return@launch
                val stationsById = _state.value.stations.associateBy { it.id }
                val live = (_state.value.live ?: repo.cachedLive())?.usableTrains()?.get(trip.trainNo)
                val progress = dev.railpal.domain.RidingTracker.evaluate(
                    session = session,
                    trip = trip,
                    stationsById = stationsById,
                    live = live,
                    nowMin = TraRepository.nowMinutes(),
                )
                repo.ridingStore.updateProgress(progress)
            }
        }
    }

    fun dismissChangeAlightingDialog() {
        _showChangeAlighting.value = false
    }

    fun changeAlightingStation(stationId: String) {
        _showChangeAlighting.value = false
        if (ridingSession.value == null) {
            _state.update { it.copy(message = "搭乘已經結束") }
            return
        }
        RidingForegroundService.changeAlighting(getApplication(), stationId)
        val name = _state.value.stations.firstOrNull { it.id == stationId }?.name ?: stationId
        _state.update { it.copy(message = "已更改下車站為$name，通知已同步更新") }
    }

    fun openRidingTrain(trainNo: String, twoPane: Boolean) = viewModelScope.launch {
        initialSetupJob?.join()
        val session = ridingSession.value
        val today = TraRepository.now().toLocalDate()
        val trip = runCatching { repo.trainByNo(trainNo, today) ?: repo.trainByNo(trainNo, today.minusDays(1)) }.getOrNull()
            ?: return@launch
        val fromIdx = session?.let { trip.indexOf(it.originStationId) }?.takeIf { it >= 0 } ?: 0
        val toIdx = session?.let { trip.indexOf(it.alightingStationId) }?.takeIf { it > fromIdx } ?: trip.stops.lastIndex
        val opt = JourneyOption(Journey(listOf(Leg(trip, fromIdx, toIdx))), null)
        select(opt, twoPane)
    }

    fun setAutoDetectRiding(enabled: Boolean) = viewModelScope.launch {
        repo.settings.setAutoDetectRiding(enabled)
        val hasTodayBooking = _state.value.calendarBookings.any {
            it.isResolved && it.booking.rideDate == TraRepository.now().toLocalDate()
        }
        AutoBoardingMonitorWorker.syncSchedule(getApplication(), enabled || hasTodayBooking)
        _state.update {
            it.copy(
                message = if (enabled) "已開啟自動偵測上車（僅在車站附近開車前後 15 分鐘短暫啟用）"
                else "已關閉自動偵測上車，仍可手動點「我在這班車上」",
            )
        }
    }

    suspend fun hasPromptedBgLocation(): Boolean = repo.settings.bgLocationPrompted()

    fun markBgLocationPrompted() = viewModelScope.launch { repo.settings.markBgLocationPrompted() }

    private var syncJob: Job? = null

    /** 「立即更新時刻表」：真的重抓今天的時刻表，並分別顯示等待中、成功、失敗（審查 I5）。 */
    fun syncNow() {
        if (syncJob?.isActive == true) {
            _state.update { it.copy(message = "時刻表更新中，請稍候") }
            return
        }
        syncJob = viewModelScope.launch {
            _state.update { it.copy(message = "正在更新時刻表…") }
            val r = try {
                repo.refreshTimetableNow()
            } catch (e: DataSourceException) {
                DailyFetchResult.Failed(e.message ?: "下載失敗")
            }
            val msg = when (r) {
                null -> "目前使用示範資料，不需要更新"
                is DailyFetchResult.Updated -> "時刻表已更新（今天 ${r.trips} 班）"
                is DailyFetchResult.Failed -> "時刻表更新失敗（${r.message}），先用手機上的時刻表"
                is DailyFetchResult.Waiting -> "剛更新失敗，約 ${(r.waitMs / 60_000).coerceAtLeast(1)} 分鐘後再試"
                DailyFetchResult.AlreadyHave -> "時刻表已是最新"
            }
            _state.update { it.copy(message = msg) }
            if (r is DailyFetchResult.Updated) RouteWidget.updateAllLocalOnly(getApplication())
        }
    }

    companion object {
        val dateFmt: DateTimeFormatter = DateTimeFormatter.ofPattern("M/d（E）", java.util.Locale.TAIWAN)
        val dateTimeFmt: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy/MM/dd", java.util.Locale.TAIWAN)
    }
}

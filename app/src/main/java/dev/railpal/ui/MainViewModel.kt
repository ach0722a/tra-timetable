package dev.railpal.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.railpal.R
import dev.railpal.RailPalApp
import dev.railpal.data.AppSettings
import dev.railpal.data.BoardEntry
import dev.railpal.data.DataSourceException
import dev.railpal.data.JourneyOption
import dev.railpal.data.LiveSnapshot
import dev.railpal.data.SearchResult
import dev.railpal.data.TraRepository
import dev.railpal.data.db.HistoryEntity
import dev.railpal.domain.FareClass
import dev.railpal.domain.Journey
import dev.railpal.domain.Station
import dev.railpal.domain.TimeParser
import dev.railpal.widget.RouteWidget
import dev.railpal.work.DailySyncWorker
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

enum class Screen { HOME, RESULTS, DETAIL, SETTINGS, BOARD, MAP }
enum class TimeMode(val label: String) { DEPART("出發時間"), ARRIVE("抵達時間") }
enum class TypeFilter(val label: String) { ALL("全部車種"), RESERVED("對號列車"), LOCAL("區間車") }
enum class TransferMode(val label: String) { DIRECT("直達"), WITH_TRANSFER("含轉乘") }

data class PinnedSummary(val route: HistoryEntity, val next: List<JourneyOption>)

data class UiState(
    val stations: List<Station> = emptyList(),
    val origin: Station? = null,
    val dest: Station? = null,
    val date: LocalDate = TraRepository.now().toLocalDate(),
    /** null = 現在 */
    val timeMinutes: Int? = null,
    val timeMode: TimeMode = TimeMode.DEPART,
    val typeFilter: TypeFilter = TypeFilter.ALL,
    val transferMode: TransferMode = TransferMode.DIRECT,
    val searching: Boolean = false,
    val result: SearchResult? = null,
    /** 查詢時採用的時間（分），結果頁用來決定捲動位置。 */
    val anchorMinutes: Int = 0,
    val error: String? = null,
    val selected: JourneyOption? = null,
    val live: LiveSnapshot? = null,
    /** 金鑰／資料來源判斷完成前為 false：此時顯示載入中，不顯示示範資料橫幅。 */
    val sourceReady: Boolean = false,
    val mock: Boolean = false,
    val keySource: String = "",
    /** 結果頁的票價還在背景查詢（快取沒有、可能在排隊等 TDX 限流）。 */
    val faresPending: Boolean = false,
    val pinned: List<PinnedSummary> = emptyList(),
    val boardStation: Station? = null,
    val board: List<BoardEntry> = emptyList(),
    val boardLoading: Boolean = false,
    val stack: List<Screen> = listOf(Screen.HOME),
    val message: String? = null,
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

    val settings = repo.settings.settings.stateIn(viewModelScope, SharingStarted.Eagerly, AppSettings())
    val lastSync = repo.lastSync().stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private var liveJob: Job? = null

    init {
        viewModelScope.launch {
            repo.seedDefaults()
            reloadSource().join()
            startLiveLoop()
            prefetchPinnedFares()
        }
        viewModelScope.launch { history.collect { refreshPinned() } }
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
            _state.update { it.copy(sourceReady = true, mock = mock, keySource = keySource, error = e.message) }
        }
        refreshPinned()
    }

    /** 常用路線的票價先在背景排隊查好寫進快取，之後查時刻表就直接有票價。 */
    private fun prefetchPinnedFares() = viewModelScope.launch {
        repo.history().first().filter { it.pinned }.forEach { r -> runCatching { repo.fareTable(r.originId, r.destId) } }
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

    private fun startLiveLoop() {
        liveJob?.cancel()
        liveJob = viewModelScope.launch {
            while (true) {
                val snap = repo.live()
                _state.update { it.copy(live = snap) }
                delay(TraRepository.LIVE_TTL_MS)
            }
        }
    }

    fun refreshLive() = viewModelScope.launch {
        val snap = repo.live(force = true)
        _state.update { it.copy(live = snap, message = snap.error) }
        refreshPinned()
    }

    private suspend fun refreshPinned() {
        val pinned = history.value.filter { it.pinned }
        if (pinned.isEmpty()) {
            _state.update { it.copy(pinned = emptyList()) }
            return
        }
        val live = _state.value.live
        val list = pinned.map { r ->
            PinnedSummary(r, runCatching { repo.upcoming(r.originId, r.destId, 2, live) }.getOrDefault(emptyList()))
        }
        _state.update { it.copy(pinned = list) }
    }

    fun setOrigin(s: Station) = _state.update { it.copy(origin = s) }
    fun setDest(s: Station) = _state.update { it.copy(dest = s) }
    fun swap() = _state.update { it.copy(origin = it.dest, dest = it.origin) }
    fun setDate(d: LocalDate) = _state.update { it.copy(date = d) }
    fun setTime(m: Int?) = _state.update { it.copy(timeMinutes = m) }
    fun setNow() = _state.update { it.copy(timeMinutes = null, date = TraRepository.now().toLocalDate()) }
    fun toggleTimeMode() = _state.update { it.copy(timeMode = TimeMode.entries[(it.timeMode.ordinal + 1) % TimeMode.entries.size]) }
    fun cycleType() = _state.update { it.copy(typeFilter = TypeFilter.entries[(it.typeFilter.ordinal + 1) % TypeFilter.entries.size]) }
    fun setType(t: TypeFilter) = _state.update { it.copy(typeFilter = t) }
    fun toggleTransfer() = _state.update { it.copy(transferMode = TransferMode.entries[(it.transferMode.ordinal + 1) % TransferMode.entries.size]) }
    fun setTransfer(t: TransferMode) = _state.update { it.copy(transferMode = t) }
    fun consumeMessage() = _state.update { it.copy(message = null) }

    fun searchRoute(originId: String, destId: String) = viewModelScope.launch {
        val stations = _state.value.stations.ifEmpty { runCatching { repo.stations() }.getOrDefault(emptyList()) }
        val o = stations.firstOrNull { it.id == originId } ?: return@launch
        val d = stations.firstOrNull { it.id == destId } ?: return@launch
        _state.update { it.copy(stations = stations, origin = o, dest = d, timeMinutes = null, date = TraRepository.now().toLocalDate()) }
        search()
    }

    fun search() {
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
        it.copy(selected = o, stack = if (twoPane) base else base + Screen.DETAIL)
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
                result = if (popped == Screen.RESULTS) null else it.result,
            )
        }
        return true
    }

    fun goHome() = _state.update { it.copy(stack = listOf(Screen.HOME), result = null, selected = null) }

    fun togglePin(h: HistoryEntity) = viewModelScope.launch {
        repo.setPinned(h.id, !h.pinned)
        RouteWidget.updateAll(getApplication())
    }

    fun deleteHistory(h: HistoryEntity) = viewModelScope.launch {
        repo.deleteHistory(h.id)
        RouteWidget.updateAll(getApplication())
    }

    fun clearHistory() = viewModelScope.launch { repo.clearUnpinnedHistory() }

    fun pinCurrent() = viewModelScope.launch {
        val s = _state.value
        val o = s.origin ?: return@launch
        val d = s.dest ?: return@launch
        val pinnedNow = history.value.any { it.originId == o.id && it.destId == d.id && it.pinned }
        repo.pinRoute(o, d, !pinnedNow)
        RouteWidget.updateAll(getApplication())
        _state.update { it.copy(message = if (pinnedNow) "已從常用路線移除" else "已加入常用路線，首頁與 Widget 會顯示下一班") }
    }

    /** 分享文字：從最接近現在的班次起列出最多 8 班。 */
    fun shareText(): String {
        val s = _state.value
        val res = s.result ?: return ""
        val names = s.stations.associate { it.id to it.name }
        val list = s.filtered
        val start = list.indexOfFirst { it.journey.departure >= s.anchorMinutes }.coerceAtLeast(0)
        val live = s.live?.trains.orEmpty()
        return buildString {
            append("${names[res.originId]} → ${names[res.destId]}　${res.date.format(dateFmt)}\n")
            list.drop(start).take(8).forEach { o ->
                val j = o.journey
                val first = j.legs.first().trip
                append("${TimeParser.format(j.departure)} → ${TimeParser.format(j.arrival)}　")
                append(j.legs.joinToString("＋") { "${it.trip.typeName} ${it.trip.trainNo}" })
                if (!j.isDirect) append("（${j.transferStationIds.joinToString("、") { names[it] ?: it }} 轉）")
                live[first.trainNo]?.let { append("　${it.delayText}") }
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

    fun setMinTransfer(v: Int) = viewModelScope.launch {
        repo.settings.setMinTransfer(v)
        repo.onSourceChanged()
    }

    fun syncNow() = viewModelScope.launch {
        try {
            repo.dailySync()
            _state.update { it.copy(message = "時刻表已更新") }
            RouteWidget.updateAll(getApplication())
        } catch (e: DataSourceException) {
            _state.update { it.copy(message = e.message) }
        }
    }

    companion object {
        val dateFmt: DateTimeFormatter = DateTimeFormatter.ofPattern("M/d（E）", java.util.Locale.TAIWAN)
        val dateTimeFmt: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy/MM/dd", java.util.Locale.TAIWAN)
    }
}

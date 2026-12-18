package dev.railpal.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.railpal.RailPalApp
import dev.railpal.data.DataSourceException
import dev.railpal.data.JourneyOption
import dev.railpal.data.LiveSnapshot
import dev.railpal.data.SearchResult
import dev.railpal.data.TraRepository
import dev.railpal.data.db.HistoryEntity
import dev.railpal.domain.Station
import dev.railpal.widget.RouteWidget
import dev.railpal.work.DailySyncWorker
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.format.DateTimeFormatter

enum class Screen { HOME, RESULTS, DETAIL, SETTINGS }
enum class ResultFilter(val label: String) { ALL("全部"), DIRECT("直達"), TRANSFER("轉乘") }

data class PinnedSummary(val route: HistoryEntity, val next: List<JourneyOption>)

data class UiState(
    val stations: List<Station> = emptyList(),
    val origin: Station? = null,
    val dest: Station? = null,
    val date: LocalDate = TraRepository.now().toLocalDate(),
    /** null = 現在 */
    val timeMinutes: Int? = null,
    val searching: Boolean = false,
    val result: SearchResult? = null,
    val error: String? = null,
    val filter: ResultFilter = ResultFilter.ALL,
    val selected: JourneyOption? = null,
    val live: LiveSnapshot? = null,
    val mock: Boolean = true,
    val hasKey: Boolean = false,
    val pinned: List<PinnedSummary> = emptyList(),
    val stack: List<Screen> = listOf(Screen.HOME),
    val message: String? = null,
) {
    val screen: Screen get() = stack.last()

    val filtered: List<JourneyOption>
        get() = result?.options.orEmpty().filter {
            when (filter) {
                ResultFilter.ALL -> true
                ResultFilter.DIRECT -> it.journey.isDirect
                ResultFilter.TRANSFER -> !it.journey.isDirect
            }
        }
}

class MainViewModel(app: Application) : AndroidViewModel(app) {
    val repo: TraRepository = RailPalApp.repo(app)

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    val history: StateFlow<List<HistoryEntity>> =
        repo.history().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val settings = repo.settings.settings.stateIn(viewModelScope, SharingStarted.Eagerly, dev.railpal.data.AppSettings())
    val lastSync = repo.lastSync().stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private var liveJob: Job? = null

    init {
        reloadSource()
        viewModelScope.launch {
            history.collect { refreshPinned() }
        }
        startLiveLoop()
    }

    fun reloadSource() = viewModelScope.launch {
        repo.onSourceChanged()
        val mock = repo.isMock()
        val hasKey = repo.credentials.load()?.isComplete == true
        try {
            val stations = repo.stations()
            _state.update { s ->
                s.copy(
                    stations = stations,
                    mock = mock,
                    hasKey = hasKey,
                    origin = s.origin?.let { o -> stations.firstOrNull { it.id == o.id } } ?: stations.firstOrNull { it.id == "1000" },
                    dest = s.dest?.let { d -> stations.firstOrNull { it.id == d.id } } ?: stations.firstOrNull { it.id == "1210" },
                    error = null,
                )
            }
        } catch (e: DataSourceException) {
            _state.update { it.copy(mock = mock, hasKey = hasKey, error = e.message) }
        }
        refreshPinned()
    }

    private fun startLiveLoop() {
        liveJob?.cancel()
        liveJob = viewModelScope.launch {
            while (true) {
                val snap = repo.live()
                _state.update { it.copy(live = snap) }
                delay(60_000)
            }
        }
    }

    fun refreshLive() = viewModelScope.launch {
        val snap = repo.live(force = true)
        _state.update { it.copy(live = snap) }
        refreshPinned()
    }

    private suspend fun refreshPinned() {
        val pinned = history.value.filter { it.pinned }
        val live = _state.value.live ?: repo.live()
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
    fun setFilter(f: ResultFilter) = _state.update { it.copy(filter = f) }
    fun consumeMessage() = _state.update { it.copy(message = null) }

    fun searchRoute(originId: String, destId: String) {
        val st = _state.value.stations
        val o = st.firstOrNull { it.id == originId }
        val d = st.firstOrNull { it.id == destId }
        if (o == null || d == null) {
            // 車站尚未載入時稍後再試
            viewModelScope.launch {
                val stations = runCatching { repo.stations() }.getOrDefault(emptyList())
                val o2 = stations.firstOrNull { it.id == originId } ?: return@launch
                val d2 = stations.firstOrNull { it.id == destId } ?: return@launch
                _state.update { it.copy(stations = stations, origin = o2, dest = d2, timeMinutes = null, date = TraRepository.now().toLocalDate()) }
                search()
            }
            return
        }
        _state.update { it.copy(origin = o, dest = d, timeMinutes = null, date = TraRepository.now().toLocalDate()) }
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
        val after = s.timeMinutes ?: if (s.date == now.toLocalDate()) now.hour * 60 + now.minute else 0
        _state.update { it.copy(searching = true, error = null, selected = null) }
        viewModelScope.launch {
            try {
                val res = repo.search(o.id, d.id, s.date, after)
                repo.recordSearch(o, d)
                _state.update { st ->
                    st.copy(
                        searching = false,
                        result = res,
                        stack = listOf(Screen.HOME, Screen.RESULTS),
                        filter = ResultFilter.ALL,
                    )
                }
            } catch (e: DataSourceException) {
                _state.update { it.copy(searching = false, error = e.message) }
            }
        }
    }

    fun select(o: JourneyOption, twoPane: Boolean) = _state.update {
        it.copy(selected = o, stack = if (twoPane) listOf(Screen.HOME, Screen.RESULTS) else listOf(Screen.HOME, Screen.RESULTS, Screen.DETAIL))
    }

    fun openSettings() = _state.update { it.copy(stack = it.stack + Screen.SETTINGS) }

    fun back(): Boolean {
        val s = _state.value
        if (s.stack.size <= 1) return false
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

    fun pinCurrent() = viewModelScope.launch {
        val s = _state.value
        val o = s.origin ?: return@launch
        val d = s.dest ?: return@launch
        val h = history.value.firstOrNull { it.originId == o.id && it.destId == d.id } ?: return@launch
        repo.setPinned(h.id, !h.pinned)
        RouteWidget.updateAll(getApplication())
        _state.update { it.copy(message = if (h.pinned) "已取消釘選" else "已釘選，首頁與 Widget 會顯示下一班") }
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
        _state.update { it.copy(message = "已刪除金鑰，改用示範資料") }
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
        val dateFmt: DateTimeFormatter = DateTimeFormatter.ofPattern("M/d (E)", java.util.Locale.TAIWAN)
    }
}

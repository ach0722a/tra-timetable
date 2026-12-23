package dev.railpal.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalDate

/** 一次當日時刻表下載的結果（「立即更新」據此分別顯示成功、失敗、等待中）。 */
sealed interface DailyFetchResult {
    /** 下載成功並存進手機，[trips] 為班次數。 */
    data class Updated(val trips: Int) : DailyFetchResult

    /** 手機上已經有這天的時刻表，沒有連網。 */
    data object AlreadyHave : DailyFetchResult

    /** 剛失敗過，還在等待時間內，這次沒有連網。 */
    data class Waiting(val waitMs: Long) : DailyFetchResult

    /** 下載失敗；手機上原本的資料（若有）保留不動。 */
    data class Failed(val message: String) : DailyFetchResult
}

/**
 * 某日全線時刻表的下載排程（從 TraRepository 拆出來，方便測試呼叫次數）。
 *
 * - 同一天同時只會有一個下載；更高優先順序的請求會再送一次，讓佇列把同一個請求升級。
 * - 失敗後由 [backoff] 決定幾點前不再自動重試（審查 S1：避免「失敗 → 狀態改變 → 畫面重新整理 → 又去下載」的循環）。
 * - [refresh] = true 時即使手機上已有資料也重抓；失敗時保留舊資料（審查 I5）。
 */
class DailyTimetableLoader(
    private val scope: CoroutineScope,
    private val hasDay: suspend (LocalDate) -> Boolean,
    /** 下載並存進手機，回傳班次數；失敗丟 [DataSourceException]。 */
    private val download: suspend (LocalDate, Priority) -> Int,
    private val onStored: suspend (LocalDate) -> Unit = {},
    val backoff: FetchBackoff<LocalDate> = FetchBackoff(),
) {
    private val _states = MutableStateFlow<Map<LocalDate, LoadState>>(emptyMap())
    val states: StateFlow<Map<LocalDate, LoadState>> = _states.asStateFlow()

    private val jobs = HashMap<LocalDate, Pair<Priority, Job>>()

    /** 在背景排隊下載（畫面要用時呼叫；剛失敗過就什麼都不做）。 */
    fun ensure(date: LocalDate, priority: Priority) {
        synchronized(jobs) {
            val running = jobs[date]
            if (running != null && running.second.isActive && running.first <= priority) return
            if (!backoff.canTry(date)) return
            jobs[date] = priority to scope.launch { fetch(date, priority) }
        }
    }

    suspend fun fetch(
        date: LocalDate,
        priority: Priority,
        force: Boolean = false,
        refresh: Boolean = false,
    ): DailyFetchResult {
        if (!refresh && hasDay(date)) {
            setState(date, LoadState.READY)
            return DailyFetchResult.AlreadyHave
        }
        if (!backoff.canTry(date, force)) return DailyFetchResult.Waiting(backoff.waitMs(date))
        setState(date, LoadState.LOADING)
        return try {
            val n = download(date, priority)
            backoff.onSuccess(date)
            setState(date, LoadState.READY)
            onStored(date)
            DailyFetchResult.Updated(n)
        } catch (e: DataSourceException) {
            backoff.onFailure(date)
            setState(date, if (hasDay(date)) LoadState.READY else LoadState.FAILED)
            DailyFetchResult.Failed(e.message ?: "下載失敗")
        }
    }

    private fun setState(date: LocalDate, s: LoadState) {
        if (_states.value[date] != s) _states.update { it + (date to s) }
    }
}

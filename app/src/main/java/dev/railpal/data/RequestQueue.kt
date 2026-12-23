package dev.railpal.data

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.cancellation.CancellationException

/** TDX 請求優先順序（越前面越優先）。 */
enum class Priority {
    /** 使用者正在看的時刻表。 */
    TIMETABLE,

    /** 即時誤點。 */
    LIVE,

    /** 票價。 */
    FARE,

    /** 背景更新：車站、定期時刻表、預抓明天。 */
    BACKGROUND,
}

/**
 * 所有 TDX 請求共用的優先佇列。
 *
 * - 滑動視窗限流：[window] 毫秒內最多 [maxCalls] 次（TDX 一般會員每分鐘 5 次）。額度用完時排隊等，不丟錯誤。
 * - 有空額度時，先送優先順序最高的請求；同順序依先來後到。
 * - 相同 key 的請求（例如同一天的時刻表）同時只會送出一次，其他人共用結果。
 * - 被限流（伺服器回 429 → [RateLimitedException]）時整個佇列暫停 [backoff] 後再重試同一個請求；
 *   超過 [backoff] 次數才把錯誤交給呼叫端。其他錯誤直接交給呼叫端，不重試。
 */
class RequestQueue(
    private val maxCalls: Int = 5,
    private val window: Long = 60_000,
    private val backoff: List<Long> = listOf(15_000, 30_000, 60_000, 120_000),
    /** 計時用單調時鐘（手機調時間不會讓佇列卡住或連發，審查小問題 11）。 */
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    private class Entry(val key: String, var priority: Priority, val seq: Long) {
        val result = CompletableDeferred<Any?>()
        var notBefore = 0L
        var attempts = 0
        var running = false
    }

    private val lock = Mutex()
    private val stamps = ArrayDeque<Long>()
    private val entries = LinkedHashMap<String, Entry>()
    private var seq = 0L
    private var pausedUntil = 0L
    private val changed = MutableStateFlow(0L)

    /** 目前排隊（含執行中）的請求數，測試與除錯用。 */
    suspend fun pending(): Int = lock.withLock { entries.size }

    /** 最近一分鐘已用掉的呼叫數，測試與除錯用。 */
    suspend fun usedInWindow(): Int = lock.withLock { prune(clock()); stamps.size }

    @Suppress("UNCHECKED_CAST")
    suspend fun <T> submit(key: String, priority: Priority, block: suspend () -> T): T {
        val (entry, owner) = lock.withLock {
            val existing = entries[key]
            if (existing != null) {
                if (priority < existing.priority) existing.priority = priority
                existing to false
            } else {
                Entry(key, priority, seq++).also { entries[key] = it } to true
            }
        }
        if (!owner) {
            signal()
            return entry.result.await() as T
        }
        try {
            while (true) {
                val wait = lock.withLock { tryStart(entry) }
                if (wait == 0L) {
                    val value = try {
                        block()
                    } catch (e: RateLimitedException) {
                        val giveUp = lock.withLock {
                            entry.running = false
                            val delay = backoff.getOrNull(entry.attempts)
                            entry.attempts++
                            if (delay == null) {
                                true
                            } else {
                                val until = clock() + delay
                                entry.notBefore = until
                                pausedUntil = maxOf(pausedUntil, until)
                                false
                            }
                        }
                        signal()
                        if (giveUp) throw e
                        continue
                    }
                    finish(entry)
                    entry.result.complete(value)
                    return value
                }
                val seen = changed.value
                withTimeoutOrNull(wait) { changed.first { it != seen } }
            }
        } catch (e: Throwable) {
            finish(entry)
            // 共用這個請求的人也要收到結果；擁有者被取消時，改給他們一般錯誤，讓畫面改用快取。
            entry.result.completeExceptionally(
                if (e is CancellationException) DataSourceException("請求已取消，稍後重試") else e,
            )
            throw e
        }
    }

    /** 可以送出就佔用額度並回傳 0；否則回傳建議等待的毫秒數。呼叫時必須持有 [lock]。 */
    private fun tryStart(entry: Entry): Long {
        val now = clock()
        prune(now)
        val ready = entries.values.filter { !it.running && it.notBefore <= now && pausedUntil <= now }
        val head = ready.minWithOrNull(compareBy<Entry> { it.priority }.thenBy { it.seq })
        if (head === entry && stamps.size < maxCalls) {
            stamps.addLast(now)
            entry.running = true
            return 0
        }
        val waits = buildList {
            if (pausedUntil > now) add(pausedUntil - now)
            if (entry.notBefore > now) add(entry.notBefore - now)
            if (stamps.size >= maxCalls) add(window - (now - stamps.first()))
        }
        return (waits.maxOrNull() ?: 1_000L).coerceIn(1, window)
    }

    private fun prune(now: Long) {
        while (stamps.isNotEmpty() && now - stamps.first() >= window) stamps.removeFirst()
    }

    /** 收尾不可取消：請求被取消時也一定要把位置讓出來，否則同一個請求會一直占著（審查小問題 11）。 */
    private suspend fun finish(entry: Entry) = withContext(NonCancellable) {
        lock.withLock {
            entry.running = false
            if (entries[entry.key] === entry) entries.remove(entry.key)
        }
        signal()
    }

    private fun signal() {
        changed.value = changed.value + 1
    }
}

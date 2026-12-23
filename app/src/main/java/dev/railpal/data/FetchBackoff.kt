package dev.railpal.data

/**
 * 下載失敗後「幾點前不要再試」（審查 S1）。
 *
 * 當日時刻表下載失敗時，畫面會因狀態改變而重新整理、又去要時刻表；沒有這層保護就會一直重試，
 * 把所有裝置共用的每分鐘 5 次額度用光。連續失敗依序等 [delaysMs]（預設 5、15、60 分鐘，之後都是 60 分鐘），
 * 成功一次就清掉。使用者按「立即更新」時可以略過（[force]），但同一時間仍只會送一次。
 *
 * 計時用 [clock]（正式版用開機後經過時間，手機調時間也不會卡住或連發）。
 */
class FetchBackoff<K>(
    private val delaysMs: List<Long> = DEFAULT_DELAYS,
    private val clock: () -> Long = { android.os.SystemClock.elapsedRealtime() },
) {
    private data class Failure(val count: Int, val retryAt: Long)

    private val failures = HashMap<K, Failure>()

    @Synchronized
    fun canTry(key: K, force: Boolean = false): Boolean {
        if (force) return true
        val f = failures[key] ?: return true
        return clock() >= f.retryAt
    }

    /** 還要等多久（毫秒）才會自動再試；可以試時回傳 0。 */
    @Synchronized
    fun waitMs(key: K): Long = failures[key]?.let { (it.retryAt - clock()).coerceAtLeast(0) } ?: 0

    @Synchronized
    fun onFailure(key: K) {
        val n = (failures[key]?.count ?: 0) + 1
        val delay = delaysMs.getOrElse(n - 1) { delaysMs.last() }
        failures[key] = Failure(n, clock() + delay)
    }

    @Synchronized
    fun onSuccess(key: K) {
        failures.remove(key)
    }

    @Synchronized
    fun failureCount(key: K): Int = failures[key]?.count ?: 0

    companion object {
        val DEFAULT_DELAYS = listOf(5 * 60_000L, 15 * 60_000L, 60 * 60_000L)
    }
}

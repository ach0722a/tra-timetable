package dev.railpal.data

import dev.railpal.domain.FareClass
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** TDX 限流（本機限流器排不到，或伺服器回 429）。呼叫端可以稍後重試。 */
class RateLimitedException(message: String) : DataSourceException(message)

/**
 * 起訖站票價：記憶體 → 本機 30 天快取 → ODFare（每組起訖站只打一次）。
 *
 * - 同時有多個查詢要同一組票價時，只有第一個會呼叫 API，其他人等它寫進快取後直接讀快取。
 * - 被限流時不放棄：依 [retryDelays] 排隊稍後重試；全部用完才回 null（畫面顯示「—」，下次查詢再試）。
 * - 空結果或其他錯誤不寫入快取，也不記憶，下次查詢會再試。
 */
class FareFetcher(
    /** 讀本機快取；過期（超過 30 天）要回 null。 */
    private val readCache: suspend (source: String, o: String, d: String) -> Map<FareClass, Int>?,
    private val writeCache: suspend (source: String, o: String, d: String, fares: Map<FareClass, Int>) -> Unit,
    private val retryDelays: List<Long> = listOf(20_000, 40_000, 60_000),
    private val sleeper: suspend (Long) -> Unit = { delay(it) },
) {
    private val memo = HashMap<String, Map<FareClass, Int>>()
    private val memoLock = Mutex()
    /** 每組起訖站一把鎖：同一組只打一次 API；不同組互不等待（限流由 RateLimiter 統一排隊）。 */
    private val fetchLocks = HashMap<String, Mutex>()

    private fun key(source: String, o: String, d: String) = "$source/$o/$d"

    /** 只看快取，不呼叫 API。 */
    suspend fun cached(source: String, o: String, d: String): Map<FareClass, Int>? {
        val k = key(source, o, d)
        memoLock.withLock { memo[k] }?.let { return it }
        val c = readCache(source, o, d)?.takeIf { it.isNotEmpty() } ?: return null
        memoLock.withLock { memo[k] = c }
        return c
    }

    /** 快取優先；沒有才呼叫 [fetch]，被限流時排隊重試。 */
    suspend fun get(source: String, o: String, d: String, fetch: suspend () -> Map<FareClass, Int>): Map<FareClass, Int>? {
        cached(source, o, d)?.let { return it }
        val lock = memoLock.withLock { fetchLocks.getOrPut(key(source, o, d)) { Mutex() } }
        return lock.withLock {
            // 排在前面的人可能已經查好寫進快取了
            cached(source, o, d)?.let { return@withLock it }
            var attempt = 0
            while (true) {
                val fetched = try {
                    fetch()
                } catch (e: RateLimitedException) {
                    if (attempt >= retryDelays.size) return@withLock null
                    sleeper(retryDelays[attempt++])
                    continue
                } catch (e: DataSourceException) {
                    return@withLock null
                }
                if (fetched.isEmpty()) return@withLock null
                writeCache(source, o, d, fetched)
                memoLock.withLock { memo[key(source, o, d)] = fetched }
                return@withLock fetched
            }
            @Suppress("UNREACHABLE_CODE")
            null // while(true) 不會走到這裡
        }
    }

    suspend fun clearMemo() = memoLock.withLock { memo.clear() }
}

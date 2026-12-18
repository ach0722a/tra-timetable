package dev.railpal

import dev.railpal.data.DataSourceException
import dev.railpal.data.Priority
import dev.railpal.data.RateLimitedException
import dev.railpal.data.RequestQueue
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** 所有 TDX 請求共用的優先佇列：用虛擬時間測，不打網路。 */
class RequestQueueTest {
    private fun TestScope.queue(maxCalls: Int = 5, backoff: List<Long> = listOf(15_000, 30_000)) =
        RequestQueue(maxCalls, 60_000, backoff, clock = { testScheduler.currentTime })

    @Test fun higherPriorityGoesFirstWhenQuotaFrees() = runTest {
        val q = queue(maxCalls = 1)
        val order = ArrayList<String>()
        q.submit("first", Priority.BACKGROUND) { order += "first" }
        launch { q.submit("bg", Priority.BACKGROUND) { order += "bg" } }
        runCurrent()
        launch { q.submit("fare", Priority.FARE) { order += "fare" } }
        runCurrent()
        launch { q.submit("timetable", Priority.TIMETABLE) { order += "timetable" } }
        testScheduler.advanceUntilIdle()
        // 後來的時刻表請求插隊到最前面；同一分鐘只送 1 次
        assertEquals(listOf("first", "timetable", "fare", "bg"), order)
        assertTrue(testScheduler.currentTime >= 180_000)
    }

    @Test fun sameKeyIsSentOnceAndShared() = runTest {
        val q = queue()
        var calls = 0
        val a = async { q.submit("timetable/2026-12-18", Priority.BACKGROUND) { calls++; delay(1_000); "ok" } }
        val b = async { q.submit("timetable/2026-12-18", Priority.TIMETABLE) { calls++; "again" } }
        assertEquals("ok", a.await())
        assertEquals("ok", b.await())
        assertEquals(1, calls)
        assertEquals(0, q.pending())
    }

    @Test fun laterCallerUpgradesPriorityOfSharedRequest() = runTest {
        val q = queue(maxCalls = 1)
        val order = ArrayList<String>()
        q.submit("fill", Priority.TIMETABLE) { }
        launch { q.submit("tomorrow", Priority.BACKGROUND) { order += "tomorrow" } }
        runCurrent()
        launch { q.submit("live", Priority.LIVE) { order += "live" } }
        runCurrent()
        // 使用者打開明天的時刻表：同一個請求升級成 TIMETABLE
        launch { q.submit("tomorrow", Priority.TIMETABLE) { order += "dup" } }
        testScheduler.advanceUntilIdle()
        assertEquals(listOf("tomorrow", "live"), order)
    }

    @Test fun slidingWindowAllowsFivePerMinute() = runTest {
        val q = queue(maxCalls = 5)
        val starts = ArrayList<Long>()
        repeat(7) { i -> q.submit("k$i", Priority.LIVE) { starts += testScheduler.currentTime } }
        assertEquals(List(5) { 0L }, starts.take(5))
        assertEquals(60_000L, starts[5])
        assertEquals(60_000L, starts[6])
        assertEquals(2, q.usedInWindow())
        // 任何 60 秒內都不超過 5 次
        starts.forEach { t -> assertTrue(starts.count { it in t until t + 60_000 } <= 5) }
    }

    @Test fun rateLimitPausesWholeQueueThenRetries() = runTest {
        val q = queue(backoff = listOf(15_000, 30_000))
        var attempts = 0
        val starts = HashMap<String, Long>()
        val a = async {
            q.submit("a", Priority.TIMETABLE) {
                attempts++
                if (attempts == 1) throw RateLimitedException("TDX 呼叫次數已達上限")
                starts["a"] = testScheduler.currentTime
                "a"
            }
        }
        runCurrent()
        val b = async { q.submit("b", Priority.LIVE) { starts["b"] = testScheduler.currentTime; "b" } }
        assertEquals("a", a.await())
        assertEquals("b", b.await())
        assertEquals(2, attempts)
        // 429 之後整個佇列暫停 15 秒，別的請求也不會馬上送出
        assertEquals(15_000L, starts["a"])
        assertTrue(starts.getValue("b") >= 15_000L)
    }

    @Test fun rateLimitRethrownAfterBackoffExhausted() = runTest {
        val q = queue(backoff = listOf(15_000))
        var attempts = 0
        try {
            q.submit("a", Priority.LIVE) { attempts++; throw RateLimitedException("上限") }
            fail()
        } catch (e: RateLimitedException) {
        }
        assertEquals(2, attempts)
        assertEquals(0, q.pending())
    }

    @Test fun otherErrorsAreNotRetried() = runTest {
        val q = queue()
        var attempts = 0
        try {
            q.submit("a", Priority.LIVE) { attempts++; throw DataSourceException("HTTP 503") }
            fail()
        } catch (e: DataSourceException) {
            assertEquals("HTTP 503", e.message)
        }
        assertEquals(1, attempts)
    }

    @Test fun cancelledOwnerGivesWaitersRetryableError() = runTest {
        val q = queue()
        val owner = launch { q.submit("a", Priority.BACKGROUND) { awaitCancellation() } }
        runCurrent()
        val waiter = async { runCatching { q.submit("a", Priority.TIMETABLE) { "x" } } }
        runCurrent()
        owner.cancel()
        val r = waiter.await()
        assertTrue(r.exceptionOrNull() is DataSourceException)
        assertEquals(0, q.pending())
    }
}

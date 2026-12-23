package dev.railpal

import dev.railpal.data.DailyFetchResult
import dev.railpal.data.DailyTimetableLoader
import dev.railpal.data.DataSourceException
import dev.railpal.data.FetchBackoff
import dev.railpal.data.Priority
import dev.railpal.data.RequestQueue
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/**
 * 審查 S1：當日時刻表下載一直失敗（TDX 回 500、離線）時，不能因為「狀態改變 → 畫面重新整理 → 又去下載」而一直重試。
 *
 * 模擬方式和 App 一樣：畫面收集下載狀態，每次狀態改變就重新查本機時刻表（查不到就呼叫 ensure）。
 * 送出的請求經過真正的 [RequestQueue]（每分鐘 5 次），用虛擬時間跑 3 分鐘與 60 分鐘。
 */
class DailyRetryLoopTest {
    private val day = LocalDate.of(2026, 12, 24)

    private class Harness(val loader: DailyTimetableLoader, val calls: () -> Int)

    private fun TestScope.harness(backoff: FetchBackoff<LocalDate>): Harness {
        val queue = RequestQueue(5, 60_000, listOf(15_000, 30_000, 60_000, 120_000), clock = { testScheduler.currentTime })
        var calls = 0
        val loader = DailyTimetableLoader(
            scope = backgroundScope,
            hasDay = { false },
            download = { d, p ->
                queue.submit("DailyTrainTimetable/$d", p) {
                    calls++
                    delay(300)
                    throw DataSourceException("TDX 伺服器暫時無法使用（HTTP 500）")
                }
            },
            backoff = backoff,
        )
        // 首頁：狀態一改變就重新整理（本機沒有當日時刻表 → 要求下載）
        backgroundScope.launch { loader.states.drop(1).collect { loader.ensure(day, Priority.TIMETABLE) } }
        // 首頁每分鐘也會重算一次（審查 S3 的修正）
        backgroundScope.launch { while (true) { delay(60_000); loader.ensure(day, Priority.TIMETABLE) } }
        loader.ensure(day, Priority.TIMETABLE)
        return Harness(loader, { calls })
    }

    /** 修改前的行為：失敗後沒有等待時間。 */
    private fun TestScope.noBackoff() = FetchBackoff<LocalDate>(listOf(0L), clock = { testScheduler.currentTime })
    private fun TestScope.realBackoff() = FetchBackoff<LocalDate>(clock = { testScheduler.currentTime })

    @Test fun before_fixLoopUsesWholeQuota() = runTest {
        val h = harness(noBackoff())
        testScheduler.advanceTimeBy(3 * 60_000L)
        // 修改前：每分鐘打滿 5 次（審查時實測 3 分鐘 19 次）
        assertTrue("修改前 3 分鐘應該打滿額度，實際 ${h.calls()}", h.calls() >= 14)
    }

    @Test fun afterFix_failuresWaitBeforeRetrying() = runTest {
        val h = harness(realBackoff())
        testScheduler.advanceTimeBy(3 * 60_000L)
        assertEquals("3 分鐘內只試 1 次", 1, h.calls())
        testScheduler.advanceTimeBy(57 * 60_000L)
        // 0、5、20 分鐘各一次；下一次在 80 分鐘
        assertEquals("60 分鐘內只試 3 次", 3, h.calls())
    }

    @Test fun manualUpdateBypassesWaitOnceAndReportsFailure() = runTest {
        val h = harness(realBackoff())
        testScheduler.advanceTimeBy(60_000L)
        assertEquals(1, h.calls())
        val r = h.loader.fetch(day, Priority.TIMETABLE, force = true, refresh = true)
        assertTrue(r is DailyFetchResult.Failed)
        assertEquals(2, h.calls())
        // 手動失敗後一樣進入等待，不會因此連發
        testScheduler.advanceTimeBy(3 * 60_000L)
        assertEquals(2, h.calls())
    }

    @Test fun waitingIsReportedWithoutNetwork() = runTest {
        val h = harness(realBackoff())
        testScheduler.advanceTimeBy(60_000L)
        val r = h.loader.fetch(day, Priority.TIMETABLE)
        assertTrue(r is DailyFetchResult.Waiting)
        assertEquals(1, h.calls())
    }

    /** 審查 I5：手機上已有時刻表時，「立即更新」修改前不連網就說已更新；修改後要真的重抓。 */
    @Test fun manualRefreshReallyDownloadsEvenWhenDataExists() = runTest {
        var downloads = 0
        val loader = DailyTimetableLoader(
            scope = backgroundScope,
            hasDay = { true },
            download = { _, _ -> downloads++; 812 },
            backoff = realBackoff(),
        )
        // 平常（畫面要資料）：已有就不連網
        assertEquals(DailyFetchResult.AlreadyHave, loader.fetch(day, Priority.TIMETABLE))
        assertEquals(0, downloads)
        // 立即更新：真的抓
        assertEquals(DailyFetchResult.Updated(812), loader.fetch(day, Priority.TIMETABLE, force = true, refresh = true))
        assertEquals(1, downloads)
    }

    @Test fun successClearsBackoffAndKeepsOldDataOnFailedRefresh() = runTest {
        var stored = false
        var fail = true
        val loader = DailyTimetableLoader(
            scope = backgroundScope,
            hasDay = { stored },
            download = { _, _ -> if (fail) throw DataSourceException("x") else { stored = true; 900 } },
            backoff = realBackoff(),
        )
        assertTrue(loader.fetch(day, Priority.TIMETABLE) is DailyFetchResult.Failed)
        assertEquals(dev.railpal.data.LoadState.FAILED, loader.states.value[day])
        fail = false
        assertEquals(DailyFetchResult.Updated(900), loader.fetch(day, Priority.TIMETABLE, force = true))
        assertEquals(0, loader.backoff.failureCount(day))
        // 已有資料時重抓失敗：保留舊資料，狀態仍是 READY
        fail = true
        assertTrue(loader.fetch(day, Priority.TIMETABLE, force = true, refresh = true) is DailyFetchResult.Failed)
        assertEquals(dev.railpal.data.LoadState.READY, loader.states.value[day])
    }
}

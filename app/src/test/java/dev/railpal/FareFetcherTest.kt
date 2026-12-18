package dev.railpal

import dev.railpal.data.DataSourceException
import dev.railpal.data.FareFetcher
import dev.railpal.data.JourneyOption
import dev.railpal.data.RateLimitedException
import dev.railpal.data.priceOptions
import dev.railpal.domain.FareClass
import dev.railpal.domain.Journey
import dev.railpal.domain.Leg
import dev.railpal.domain.StopTime
import dev.railpal.domain.Trip
import dev.railpal.ui.UiState
import dev.railpal.ui.fareLabel
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 票價：只打一次 ODFare、30 天快取優先、被限流時排隊重試。 */
class FareFetcherTest {
    private val fares = mapOf(FareClass.EXPRESS to 349, FareClass.CHUKUANG to 269, FareClass.LOCAL to 225)

    private class Env {
        val db = HashMap<String, Map<FareClass, Int>>()
        val sleeps = ArrayList<Long>()
        var writes = 0
        val fetcher = FareFetcher(
            readCache = { s, o, d -> db["$s/$o/$d"] },
            writeCache = { s, o, d, f -> writes++; db["$s/$o/$d"] = f },
            sleeper = { sleeps += it },
        )
    }

    @Test fun cacheHitDoesNotCallApi() = runTest {
        val e = Env()
        e.db["tdx/1210/3370"] = fares
        var calls = 0
        assertEquals(fares, e.fetcher.get("tdx", "1210", "3370") { calls++; emptyMap() })
        assertEquals(fares, e.fetcher.cached("tdx", "1210", "3370"))
        assertEquals(0, calls)
    }

    @Test fun missFetchesOnceAndWritesCache() = runTest {
        val e = Env()
        var calls = 0
        assertNull(e.fetcher.cached("tdx", "1210", "3370"))
        assertEquals(fares, e.fetcher.get("tdx", "1210", "3370") { calls++; fares })
        assertEquals(fares, e.fetcher.get("tdx", "1210", "3370") { calls++; fares })
        assertEquals(fares, e.fetcher.cached("tdx", "1210", "3370"))
        assertEquals(1, calls)
        assertEquals(1, e.writes)
        assertEquals(fares, e.db["tdx/1210/3370"])
    }

    @Test fun concurrentRequestsForSameOdCallApiOnce() = runTest {
        val e = Env()
        var calls = 0
        val results = (1..4).map {
            async { e.fetcher.get("tdx", "1210", "3370") { calls++; yield(); fares } }
        }.awaitAll()
        assertTrue(results.all { it == fares })
        assertEquals(1, calls)
    }

    @Test fun rateLimitedRequestIsQueuedAndRetried() = runTest {
        val e = Env()
        var calls = 0
        val got = e.fetcher.get("tdx", "1210", "3370") {
            calls++
            if (calls <= 2) throw RateLimitedException("TDX 呼叫次數已達上限") else fares
        }
        assertEquals(fares, got)
        assertEquals(3, calls)
        assertEquals(listOf(20_000L, 40_000L), e.sleeps)
        assertEquals(fares, e.db["tdx/1210/3370"])
    }

    @Test fun givesUpAfterRetriesWithoutCachingThenTriesAgainNextTime() = runTest {
        val e = Env()
        var calls = 0
        assertNull(e.fetcher.get("tdx", "1210", "3370") { calls++; throw RateLimitedException("上限") })
        assertEquals(4, calls) // 第一次 + 3 次重試
        assertEquals(0, e.writes)
        assertEquals(fares, e.fetcher.get("tdx", "1210", "3370") { calls++; fares })
    }

    @Test fun otherErrorsAndEmptyResultsAreNotCachedOrRetried() = runTest {
        val e = Env()
        var calls = 0
        assertNull(e.fetcher.get("tdx", "1210", "3370") { calls++; throw DataSourceException("TDX 查詢失敗（HTTP 404）") })
        assertNull(e.fetcher.get("tdx", "1210", "3370") { calls++; emptyMap() })
        assertEquals(2, calls)
        assertTrue(e.sleeps.isEmpty())
        assertEquals(0, e.writes)
    }

    @Test fun cacheIsPartitionedBySource() = runTest {
        val e = Env()
        e.db["mock/1210/3370"] = mapOf(FareClass.LOCAL to 1)
        assertNull(e.fetcher.cached("tdx", "1210", "3370"))
    }

    private fun trip(no: String, type: String) = Trip(no, type, 0, listOf(StopTime("A", 600, 600), StopTime("B", 650, 651), StopTime("C", 700, 700)))

    @Test fun pricingAndFareLabel() {
        val direct = JourneyOption(Journey(listOf(Leg(trip("2213", "區間"), 0, 2))), null)
        val transfer = JourneyOption(Journey(listOf(Leg(trip("135", "自強"), 0, 1), Leg(trip("2223", "區間"), 1, 2))), null)
        val priced = priceOptions(listOf(direct, transfer), fares)
        assertEquals(225, priced[0].fare)
        assertFalse(priced[0].fareApprox)
        assertEquals(349, priced[1].fare)
        assertTrue(priced[1].fareApprox)
        assertEquals("$225", fareLabel(priced[0], false))
        assertEquals("約$349", fareLabel(priced[1], false))
        val unpriced = priceOptions(listOf(direct), null)[0]
        assertEquals("查價中", fareLabel(unpriced, true))
        assertEquals("—", fareLabel(unpriced, false))
    }

    @Test fun noDemoBannerBeforeSourceIsKnown() {
        val s = UiState()
        assertFalse(s.sourceReady)
        assertFalse(s.mock)
    }
}

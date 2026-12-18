package dev.railpal

import dev.railpal.data.DataSourceException
import dev.railpal.data.RateLimitedException
import dev.railpal.data.tdx.RateLimiter
import dev.railpal.data.tdx.TdxCredentials
import dev.railpal.data.tdx.TdxDataSource
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

/** TDX OAuth 與 API 呼叫：用 MockWebServer 模擬，不連真實伺服器。 */
class TdxClientTest {
    private lateinit var server: MockWebServer
    private val tokenCalls = AtomicInteger()
    private val apiCalls = AtomicInteger()
    private var now = 1_000_000L
    private var issued = 0
    /** 回傳 401 的 token（模擬被撤銷）。 */
    private val revoked = HashSet<String>()
    private var apiStatus = 200
    private var tokenStatus = 200

    private val secret = "SUPER-SECRET-VALUE"
    private val stationsBody = """{"Stations":[{"StationID":"1000","StationName":{"Zh_tw":"臺北","En":"Taipei"},"StationAddress":"100230臺北市中正區","StationPosition":{"PositionLat":25.04,"PositionLon":121.51}}]}"""

    @Before fun setUp() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return if (request.path!!.startsWith("/token")) {
                    tokenCalls.incrementAndGet()
                    val body = request.body.readUtf8()
                    if (tokenStatus != 200 || !body.contains("client_secret=$secret")) {
                        MockResponse().setResponseCode(if (tokenStatus != 200) tokenStatus else 401).setBody("""{"error":"invalid_client","secret":"$secret"}""")
                    } else {
                        issued++
                        MockResponse().setBody("""{"access_token":"tok$issued","expires_in":86400,"token_type":"Bearer"}""")
                    }
                } else {
                    apiCalls.incrementAndGet()
                    val auth = request.getHeader("Authorization").orEmpty()
                    when {
                        apiStatus != 200 -> MockResponse().setResponseCode(apiStatus).setBody("boom $secret")
                        auth.removePrefix("Bearer ") in revoked -> MockResponse().setResponseCode(401)
                        else -> MockResponse().setBody(stationsBody)
                    }
                }
            }
        }
        server.start()
    }

    @After fun tearDown() = server.shutdown()

    private fun source(cred: TdxCredentials? = TdxCredentials("id", secret), limiter: RateLimiter = RateLimiter(100, 60_000, 0)) =
        TdxDataSource(
            credentials = { cred },
            client = OkHttpClient(),
            baseUrl = server.url("/api/").toString(),
            tokenUrl = server.url("/token").toString(),
            clock = { now },
            limiter = limiter,
        )

    @Test fun tokenIsCachedAcrossCalls() = runTest {
        val src = source()
        assertEquals("臺北", src.stations().single().name)
        src.stations()
        src.stations()
        assertEquals(1, tokenCalls.get())
        assertEquals(3, apiCalls.get())
        assertTrue(src.hasValidToken)
    }

    @Test fun tokenRefreshedAfterExpiryWithSafetyMargin() = runTest {
        val src = source()
        src.stations()
        // expires_in 86400 秒，安全邊界 10 分鐘：過了 23 小時 51 分就應該換新
        now += 86_400_000L - TdxDataSource.TOKEN_MARGIN_MS + 1
        assertFalse(src.hasValidToken)
        src.stations()
        assertEquals(2, tokenCalls.get())
    }

    @Test fun tokenStillValidJustBeforeMargin() = runTest {
        val src = source()
        src.stations()
        now += 86_400_000L - TdxDataSource.TOKEN_MARGIN_MS - 1_000
        src.stations()
        assertEquals(1, tokenCalls.get())
    }

    @Test fun api401RefetchesTokenAndRetriesOnce() = runTest {
        val src = source()
        src.stations()
        revoked += "tok1"
        assertEquals("臺北", src.stations().single().name)
        assertEquals(2, tokenCalls.get())
        assertEquals(3, apiCalls.get()) // 1 + (401 + 重試)
    }

    @Test fun persistent401FailsAfterSingleRetry() = runTest {
        val src = source()
        apiStatus = 401
        try {
            src.stations()
            fail()
        } catch (e: DataSourceException) {
            assertTrue(e.message!!.contains("401"))
            assertFalse(e.message!!.contains(secret))
        }
        assertEquals(2, apiCalls.get())
        assertEquals(2, tokenCalls.get())
    }

    @Test fun invalidCredentialsGiveGenericMessageWithoutSecret() = runTest {
        val src = source(TdxCredentials("id", "wrong"))
        try {
            src.stations()
            fail()
        } catch (e: DataSourceException) {
            assertTrue(e.message!!.contains("金鑰無效"))
            assertFalse(e.message!!.contains("wrong"))
            assertFalse(e.message!!.contains(secret))
        }
        assertEquals(0, apiCalls.get())
    }

    @Test fun serverErrorsMappedToStatusOnly() = runTest {
        val src = source()
        for ((code, word) in listOf(429 to "上限", 503 to "503", 404 to "404")) {
            apiStatus = code
            try {
                src.stations()
                fail()
            } catch (e: DataSourceException) {
                assertTrue(e.message, e.message!!.contains(word))
                assertFalse(e.message!!.contains(secret))
                assertFalse(e.message!!.contains("boom"))
            }
        }
    }

    @Test fun missingCredentials() = runTest {
        try {
            source(null).stations()
            fail()
        } catch (e: DataSourceException) {
            assertEquals("尚未設定 TDX 金鑰", e.message)
        }
        assertEquals(0, tokenCalls.get())
    }

    @Test fun networkFailureIsFriendly() = runTest {
        val src = source()
        server.shutdown()
        try {
            src.stations()
            fail()
        } catch (e: DataSourceException) {
            assertTrue(e.message!!.startsWith("網路連線失敗"))
            assertFalse(e.message!!.contains("127.0.0.1"))
        }
    }

    @Test fun credentialsToStringHidesSecret() {
        assertFalse(TdxCredentials("id", secret).toString().contains(secret))
        assertFalse(TdxCredentials("id", secret).toString().contains("id"))
    }

    @Test fun rateLimiterWaitsThenThrowsWhenWaitTooLong() = runTest {
        var clock = 0L
        val sleeps = ArrayList<Long>()
        val limiter = RateLimiter(maxCalls = 2, window = 60_000, maxWait = 30_000, clock = { clock }, sleeper = { sleeps += it; clock += it })
        limiter.acquire()
        clock = 40_000
        limiter.acquire()
        limiter.acquire() // 要等第一次呼叫滿 60 秒 → 等 20 秒
        assertEquals(listOf(20_000L), sleeps)
        // 現在視窗內有 40s、60s 兩次；再呼叫需等 40 秒 > 30 秒上限
        try {
            limiter.acquire()
            fail()
        } catch (e: DataSourceException) {
            assertTrue(e.message!!.contains("上限"))
        }
    }

    @Test fun sourceRespectsLimiter() = runTest {
        val src = source(limiter = RateLimiter(2, 60_000, 0, clock = { now }))
        src.stations()
        src.stations()
        try {
            src.stations()
            fail()
        } catch (e: DataSourceException) {
            assertTrue(e.message!!.contains("上限"))
        }
        assertEquals(2, apiCalls.get())
    }

    @Test fun rateLimitErrorsAreRetryable() = runTest {
        // 本機限流器排不到 → RateLimitedException
        val src = source(limiter = RateLimiter(1, 60_000, 0, clock = { now }))
        src.stations()
        try {
            src.stations()
            fail()
        } catch (e: RateLimitedException) {
            assertTrue(e.message!!.contains("上限"))
        }
        // 伺服器回 429 → 也是 RateLimitedException
        apiStatus = 429
        try {
            source().stations()
            fail()
        } catch (e: RateLimitedException) {
            assertFalse(e.message!!.contains(secret))
        }
    }

    @Test fun limiterWaitLimitCanBeExtendedForQueuedCalls() = runTest {
        var clock = 0L
        val sleeps = ArrayList<Long>()
        val limiter = RateLimiter(maxCalls = 1, window = 60_000, maxWait = 20_000, clock = { clock }, sleeper = { sleeps += it; clock += it })
        limiter.acquire()
        clock = 5_000
        try {
            limiter.acquire() // 要等 55 秒 > 預設 20 秒
            fail()
        } catch (e: RateLimitedException) {
        }
        limiter.acquire(TdxDataSource.FARE_MAX_WAIT_MS) // 票價願意排隊：等到下一個視窗
        assertEquals(listOf(55_000L), sleeps)
    }

    @Test fun faresQueueBehindLimiterInsteadOfFailing() = runTest {
        var clock = 0L
        val sleeps = ArrayList<Long>()
        val limiter = RateLimiter(maxCalls = 2, window = 60_000, maxWait = 0, clock = { clock }, sleeper = { sleeps += it; clock += it })
        val src = source(limiter = limiter)
        src.stations()
        src.stations()
        // stationsBody 不是票價格式，結果為空 map；重點是沒有丟出限流錯誤，而是等了下一個視窗
        src.fares("1210", "3370")
        assertEquals(listOf(60_000L), sleeps)
        assertEquals(3, apiCalls.get())
    }
}

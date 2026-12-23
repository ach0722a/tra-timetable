package dev.railpal

import dev.railpal.data.DataSourceException
import dev.railpal.data.Priority
import dev.railpal.data.RequestQueue
import dev.railpal.data.tdx.TdxCredentials
import dev.railpal.data.tdx.TdxDataSource
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.time.LocalDate

/**
 * 審查 S4：TDX 回 200 但內容不是預期的 JSON（維護頁、Wi-Fi 登入頁、空白、缺欄位）時，
 * 一律變成一般的下載失敗（DataSourceException），不能閃退，也不能當成「成功、沒有誤點」。
 */
class TdxBadResponseTest {
    private lateinit var server: MockWebServer
    @Volatile private var apiBody = ""

    @Before fun setUp() {
        server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                if (request.path!!.startsWith("/token")) {
                    MockResponse().setBody("""{"access_token":"t","expires_in":86400,"token_type":"Bearer"}""")
                } else {
                    MockResponse().setBody(apiBody)
                }
        }
        server.start()
    }

    @After fun tearDown() = server.shutdown()

    private fun source() = TdxDataSource(
        credentials = { TdxCredentials("id", "secret") },
        client = OkHttpClient(),
        baseUrl = server.url("/api/").toString(),
        tokenUrl = server.url("/token").toString(),
        queue = RequestQueue(100, 60_000, emptyList()),
    )

    private val badBodies = listOf(
        "<html><body>系統維護中</body></html>",
        "",
        "{\"Message\":\"maintenance\"}",
        "{\"TrainLiveBoards\":null,\"TrainTimetables\":null}",
        "[1,2,3]",
    )

    private fun assertFails(what: String, block: suspend () -> Any?) = runBlocking {
        try {
            val r = block()
            fail("$what 應該失敗，卻得到 $r")
        } catch (e: DataSourceException) {
            // OK：一般錯誤，畫面會沿用本機資料
        }
    }

    @Test fun malformedBodiesBecomeOrdinaryFailures() {
        val src = source()
        for (body in badBodies) {
            apiBody = body
            assertFails("liveBoard '$body'") { src.liveBoard(Priority.LIVE) }
            assertFails("timetable '$body'") { src.timetable(LocalDate.of(2026, 12, 24), Priority.TIMETABLE) }
            assertFails("stations '$body'") { src.stations(Priority.BACKGROUND) }
            assertFails("fares '$body'") { src.fares("1210", "3370", Priority.FARE) }
        }
    }

    @Test fun validButEmptyListsStillSucceed() = runBlocking {
        val src = source()
        apiBody = "{\"TrainLiveBoards\":[]}"
        assertEquals(0, src.liveBoard(Priority.LIVE).size)
        apiBody = "{\"ODFares\":[]}"
        assertEquals(0, src.fares("1210", "3370", Priority.FARE).size)
    }
}

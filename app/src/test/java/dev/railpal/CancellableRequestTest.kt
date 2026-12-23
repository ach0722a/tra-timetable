package dev.railpal

import dev.railpal.data.DataSourceException
import dev.railpal.data.Priority
import dev.railpal.data.RequestQueue
import dev.railpal.data.tdx.TdxCredentials
import dev.railpal.data.tdx.TdxDataSource
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.TimeUnit

class CancellableRequestTest {
    /** 審查 I12：「最多等 25 秒」要真的有效；修改前要等到讀取逾時（測試設 6 秒，正式 60 秒）。 */
    @Test fun givingUpCancelsTheNetworkCall() = runBlocking {
        val server = MockWebServer()
        server.start()
        server.enqueue(MockResponse().setBody("""{"access_token":"t","expires_in":86400,"token_type":"Bearer"}"""))
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        val src = TdxDataSource(
            credentials = { TdxCredentials("a", "b") },
            client = OkHttpClient.Builder().readTimeout(6, TimeUnit.SECONDS).build(),
            baseUrl = server.url("/api/").toString(),
            tokenUrl = server.url("/token").toString(),
            queue = RequestQueue(100, 60_000, emptyList()),
        )
        val t0 = System.nanoTime()
        val r = withTimeoutOrNull(1_000) { src.liveBoard(Priority.LIVE) }
        val ms = (System.nanoTime() - t0) / 1_000_000
        assertNull(r)
        assertTrue("要求 1 秒放棄，實際 $ms ms", ms < 3_000)
        runCatching { server.shutdown() }
        Unit
    }

    /** 審查小問題 11：請求被取消時，佇列一定要讓出位置，同一個請求不能一直占著。 */
    @Test fun cancelledOwnerFreesTheSlotEvenWhenLockIsBusy() = runTest {
        val q = RequestQueue(5, 60_000, emptyList(), clock = { testScheduler.currentTime })
        val started = CompletableDeferred<Unit>()
        val owner = launch {
            q.submit("live", Priority.LIVE) { started.complete(Unit); awaitCancellation() }
        }
        started.await()
        val sharer = async { runCatching { q.submit("live", Priority.LIVE) { "dup" } } }
        runCurrent()
        owner.cancel()
        runCurrent()
        assertTrue(sharer.await().exceptionOrNull() is DataSourceException)
        assertEquals(0, q.pending())
        assertEquals("again", q.submit("live", Priority.LIVE) { "again" })
    }
}

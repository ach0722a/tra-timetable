package dev.railpal.data.tdx

import dev.railpal.data.DataSourceException
import dev.railpal.data.GeneralTimetable
import dev.railpal.data.Priority
import dev.railpal.data.RateLimitedException
import dev.railpal.data.RequestQueue
import dev.railpal.data.TraDataSource
import dev.railpal.domain.FareClass
import dev.railpal.domain.LiveEntry
import dev.railpal.domain.Station
import dev.railpal.domain.Trip
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import okhttp3.FormBody
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.time.LocalDate
import java.util.concurrent.TimeUnit

data class TdxCredentials(val clientId: String, val clientSecret: String) {
    val isComplete: Boolean get() = clientId.isNotBlank() && clientSecret.isNotBlank()

    /** 避免 data class 預設 toString 把 secret 印出來。 */
    override fun toString(): String = "TdxCredentials(***)"
}

/** 非 2xx 回應。只帶狀態碼，不帶伺服器內容。 */
class TdxHttpException(val code: Int, message: String) : DataSourceException(message)

/**
 * 計算實際送出的 TDX API 呼叫（不含取 token），依端點分類。只記數字，不記網址參數或回應內容。
 * 用於驗收「每分鐘遠低於 5 次」與除錯畫面；logcat 標籤 TdxCalls。
 */
object TdxCallCounter : Interceptor {
    private val counts = java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.atomic.AtomicInteger>()
    @Volatile var log: (String) -> Unit = {}

    fun category(path: String): String = path.substringAfter("/Rail/TRA/", path).substringBefore('/').substringBefore('?')

    override fun intercept(chain: Interceptor.Chain): okhttp3.Response {
        val path = chain.request().url.encodedPath
        if ("/Rail/TRA/" in path) {
            val cat = category(path)
            val n = counts.getOrPut(cat) { java.util.concurrent.atomic.AtomicInteger() }.incrementAndGet()
            log("call $cat #$n total=${total()}")
        }
        return chain.proceed(chain.request())
    }

    fun total(): Int = counts.values.sumOf { it.get() }
    fun snapshot(): Map<String, Int> = counts.mapValues { it.value.get() }.toSortedMap()
    fun reset() = counts.clear()
}

/**
 * 交通部 TDX 台鐵 v3 API（OAuth2 client_credentials）。
 * - token 快取到過期前 [TOKEN_MARGIN_MS]；API 回 401 時清掉 token 重新取一次再重試。
 * - 安全：金鑰與 token 不寫入 log；錯誤訊息只含 HTTP 狀態碼與一般說明，不含伺服器回應內容或 URL 參數。
 */
class TdxDataSource(
    private val credentials: suspend () -> TdxCredentials?,
    private val client: OkHttpClient = defaultClient,
    private val baseUrl: String = BASE_URL,
    private val tokenUrl: String = TOKEN_URL,
    private val clock: () -> Long = System::currentTimeMillis,
    private val queue: RequestQueue = RequestQueue(),
) : TraDataSource {
    override val sourceId: String = "tdx"

    private val tokenLock = Mutex()
    private var token: String? = null
    private var tokenExpiry: Long = 0

    /** 目前快取的 token 是否有效（測試用，不回傳 token 本身）。 */
    val hasValidToken: Boolean get() = token != null && clock() < tokenExpiry

    override suspend fun stations(priority: Priority): List<Station> =
        get("Station?\$format=JSON", priority) { TdxMapper.stations(it, strict = true) }

    override suspend fun timetable(date: LocalDate, priority: Priority): List<Trip> =
        get("DailyTrainTimetable/TrainDate/$date?\$format=JSON", priority) { TdxMapper.timetable(it, strict = true) }

    override suspend fun liveBoard(priority: Priority): List<LiveEntry> =
        get("TrainLiveBoard?\$format=JSON", priority) { TdxMapper.liveBoard(it, strict = true) }

    override suspend fun fares(originId: String, destId: String, priority: Priority): Map<FareClass, Int> =
        get("ODFare/$originId/to/$destId?\$format=JSON", priority) { TdxMapper.fares(it, strict = true) }

    override suspend fun generalTimetable(priority: Priority): GeneralTimetable =
        get("GeneralTrainTimetable?\$format=JSON", priority) { TdxMapper.generalTimetable(it, strict = true) }

    /** 原始回應（背景更新定期時刻表時直接存檔，下次啟動用同一個解析器讀）。 */
    suspend fun generalTimetableRaw(priority: Priority = Priority.BACKGROUND): String =
        get("GeneralTrainTimetable?\$format=JSON", priority) { it }

    fun invalidateToken() {
        token = null
        tokenExpiry = 0
    }

    private suspend fun accessToken(): String = tokenLock.withLock {
        val now = clock()
        token?.takeIf { now < tokenExpiry }?.let { return it }
        val cred = credentials()?.takeIf { it.isComplete }
            ?: throw DataSourceException("尚未設定 TDX 金鑰")
        val body = FormBody.Builder()
            .add("grant_type", "client_credentials")
            .add("client_id", cred.clientId.trim())
            .add("client_secret", cred.clientSecret.trim())
            .build()
        val req = Request.Builder().url(tokenUrl).post(body).build()
        val text = try {
            execute(req)
        } catch (e: TdxHttpException) {
            throw DataSourceException(
                if (e.code == 400 || e.code == 401) "TDX 金鑰無效（HTTP ${e.code}），請檢查設定" else "TDX 授權失敗（HTTP ${e.code}）",
            )
        }
        val t = runCatching { TdxMapper.token(text) }.getOrElse {
            throw DataSourceException("TDX 授權回應格式錯誤")
        }
        token = t.accessToken
        tokenExpiry = now + (t.expiresIn * 1000 - TOKEN_MARGIN_MS).coerceAtLeast(30_000)
        t.accessToken
    }

    /**
     * 所有 API 呼叫都進同一個優先佇列（相同路徑同時只送一次）。
     * 429 → [RateLimitedException]，由佇列延後重試；401 → 重新取 token 再試一次。
     * 回應在佇列裡就解析好，同時在等同一份資料的呼叫端共用結果。
     */
    private suspend fun <T> get(path: String, priority: Priority, parse: (String) -> T): T =
        queue.submit(path, priority) {
            val body = try {
                execute(apiRequest(path, accessToken()))
            } catch (e: TdxHttpException) {
                if (e.code != 401) throw friendly(e)
                // 401：token 可能被撤銷或過期，重新取得後只重試一次
                tokenLock.withLock { invalidateToken() }
                try {
                    execute(apiRequest(path, accessToken()))
                } catch (e2: TdxHttpException) {
                    throw friendly(e2)
                }
            }
            withContext(Dispatchers.Default) { parseOrFail(body, parse) }
        }

    /**
     * 維護頁、公共 Wi-Fi 登入頁、空白內容（狀態碼仍是 200）或缺少必要欄位：一律當成下載失敗，
     * 讓呼叫端走「沿用本機資料、稍後重試」，不會讓 App 閃退，也不會被當成「成功但沒有任何誤點」。
     */
    private fun <T> parseOrFail(body: String, parse: (String) -> T): T = try {
        parse(body)
    } catch (e: DataSourceException) {
        throw e
    } catch (e: kotlin.coroutines.cancellation.CancellationException) {
        throw e
    } catch (e: Exception) {
        throw DataSourceException("TDX 回應格式錯誤，稍後重試")
    }

    private fun apiRequest(path: String, bearer: String) = Request.Builder()
        .url(baseUrl + path)
        .header("Authorization", "Bearer $bearer")
        .build()

    private fun friendly(e: TdxHttpException): DataSourceException = if (e.code == 429) {
        RateLimitedException("TDX 呼叫次數已達上限，請稍後再試")
    } else DataSourceException(
        when (e.code) {
            401, 403 -> "TDX 拒絕存取（HTTP ${e.code}），請檢查金鑰"
            in 500..599 -> "TDX 伺服器暫時無法使用（HTTP ${e.code}）"
            else -> "TDX 查詢失敗（HTTP ${e.code}）"
        },
    )

    /**
     * 可取消的網路請求（審查 I12）：呼叫端放棄等待（例如即時資料最多等 25 秒）時，連線立刻中斷，
     * 不會卡到 OkHttp 的讀取逾時（正式設定 60 秒）才結束，也不會擋住後面排隊的請求。
     */
    private suspend fun execute(req: Request): String = suspendCancellableCoroutine { cont ->
        val call = client.newCall(req)
        cont.invokeOnCancellation { runCatching { call.cancel() } }
        call.enqueue(object : okhttp3.Callback {
            override fun onFailure(call: okhttp3.Call, e: IOException) {
                // 不把原始例外訊息（可能含 URL）往外丟
                if (cont.isActive) cont.resumeWithException(DataSourceException("網路連線失敗，已改用本機快取（若有）"))
            }

            override fun onResponse(call: okhttp3.Call, response: okhttp3.Response) {
                val result = runCatching {
                    response.use { resp ->
                        if (!resp.isSuccessful) throw TdxHttpException(resp.code, "HTTP ${resp.code}")
                        resp.body?.string() ?: throw DataSourceException("TDX 回應為空")
                    }
                }
                if (!cont.isActive) return
                result.fold(
                    onSuccess = { cont.resume(it) },
                    onFailure = { e ->
                        cont.resumeWithException(
                            if (e is DataSourceException) e else DataSourceException("網路連線失敗，已改用本機快取（若有）"),
                        )
                    },
                )
            }
        })
    }

    companion object {
        const val BASE_URL = "https://tdx.transportdata.tw/api/basic/v3/Rail/TRA/"
        const val TOKEN_URL = "https://tdx.transportdata.tw/auth/realms/TDXConnect/protocol/openid-connect/token"

        /** token 到期前 10 分鐘就視為過期，避免邊界時間失效。 */
        const val TOKEN_MARGIN_MS = 10 * 60 * 1000L


        /**
         * OkHttp 預設會自動加上 Accept-Encoding: gzip 並透明解壓（自己加這個標頭反而會關掉自動解壓）。
         * 測試 TdxClientTest.requestsAskForGzip 會檢查送出的請求確實帶有這個標頭。
         */
        val defaultClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .addInterceptor(TdxCallCounter)
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(60, TimeUnit.SECONDS)
                .build()
        }
    }
}

package dev.railpal.data.tdx

import dev.railpal.data.DataSourceException
import dev.railpal.data.RateLimitedException
import dev.railpal.data.TraDataSource
import dev.railpal.domain.FareClass
import dev.railpal.domain.LiveEntry
import dev.railpal.domain.Station
import dev.railpal.domain.Trip
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.FormBody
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
 * 滑動視窗限流：[window] 毫秒內最多 [maxCalls] 次。超過時等待，但最多等 [maxWait] 毫秒，否則丟出錯誤。
 * TDX 一般會員實測為每分鐘 5 次（回應標頭 X-RateLimit-Limit-Minute: 5）。
 */
class RateLimiter(
    private val maxCalls: Int,
    private val window: Long,
    private val maxWait: Long,
    private val clock: () -> Long = System::currentTimeMillis,
    private val sleeper: suspend (Long) -> Unit = { delay(it) },
) {
    private val lock = Mutex()
    private val stamps = ArrayDeque<Long>()

    /** [waitLimit] 可覆寫預設的最長等待（例如票價願意排隊等下一個視窗）。 */
    suspend fun acquire(waitLimit: Long = maxWait) = lock.withLock {
        var now = clock()
        while (stamps.isNotEmpty() && now - stamps.first() >= window) stamps.removeFirst()
        if (stamps.size >= maxCalls) {
            val wait = window - (now - stamps.first())
            if (wait > waitLimit) throw RateLimitedException("TDX 呼叫次數已達上限（每分鐘 $maxCalls 次），請稍後再試")
            sleeper(wait)
            now = clock()
            while (stamps.isNotEmpty() && now - stamps.first() >= window) stamps.removeFirst()
        }
        stamps.addLast(now)
    }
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
    private val limiter: RateLimiter = RateLimiter(maxCalls = 5, window = 60_000, maxWait = 20_000),
) : TraDataSource {
    override val sourceId: String = "tdx"

    private val tokenLock = Mutex()
    private var token: String? = null
    private var tokenExpiry: Long = 0

    /** 目前快取的 token 是否有效（測試用，不回傳 token 本身）。 */
    val hasValidToken: Boolean get() = token != null && clock() < tokenExpiry

    override suspend fun stations(): List<Station> =
        TdxMapper.stations(get("Station?\$format=JSON"))

    override suspend fun timetable(date: LocalDate): List<Trip> =
        TdxMapper.timetable(get("DailyTrainTimetable/TrainDate/$date?\$format=JSON"))

    override suspend fun liveBoard(): List<LiveEntry> =
        TdxMapper.liveBoard(get("TrainLiveBoard?\$format=JSON"))

    override suspend fun fares(originId: String, destId: String): Map<FareClass, Int> =
        TdxMapper.fares(get("ODFare/$originId/to/$destId?\$format=JSON", waitLimit = FARE_MAX_WAIT_MS))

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

    private suspend fun get(path: String, waitLimit: Long? = null): String {
        if (waitLimit != null) limiter.acquire(waitLimit) else limiter.acquire()
        try {
            return execute(apiRequest(path, accessToken()))
        } catch (e: TdxHttpException) {
            if (e.code != 401) throw friendly(e)
        }
        // 401：token 可能被撤銷或過期，重新取得後只重試一次
        tokenLock.withLock { invalidateToken() }
        if (waitLimit != null) limiter.acquire(waitLimit) else limiter.acquire()
        return try {
            execute(apiRequest(path, accessToken()))
        } catch (e: TdxHttpException) {
            throw friendly(e)
        }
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

    private suspend fun execute(req: Request): String = withContext(Dispatchers.IO) {
        try {
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) throw TdxHttpException(resp.code, "HTTP ${resp.code}")
                resp.body?.string() ?: throw DataSourceException("TDX 回應為空")
            }
        } catch (e: IOException) {
            // 不把原始例外訊息（可能含 URL）往外丟
            throw DataSourceException("網路連線失敗，已改用本機快取（若有）")
        }
    }

    companion object {
        const val BASE_URL = "https://tdx.transportdata.tw/api/basic/v3/Rail/TRA/"
        const val TOKEN_URL = "https://tdx.transportdata.tw/auth/realms/TDXConnect/protocol/openid-connect/token"

        /** token 到期前 10 分鐘就視為過期，避免邊界時間失效。 */
        const val TOKEN_MARGIN_MS = 10 * 60 * 1000L

        /** 票價不急：願意在本機限流器排隊等到下一個一分鐘視窗。 */
        const val FARE_MAX_WAIT_MS = 65_000L

        val defaultClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(60, TimeUnit.SECONDS)
                .build()
        }
    }
}

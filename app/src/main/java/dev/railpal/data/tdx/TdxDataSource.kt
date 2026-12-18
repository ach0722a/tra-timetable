package dev.railpal.data.tdx

import dev.railpal.data.DataSourceException
import dev.railpal.data.TraDataSource
import dev.railpal.domain.FareClass
import dev.railpal.domain.LiveEntry
import dev.railpal.domain.Station
import dev.railpal.domain.Trip
import kotlinx.coroutines.Dispatchers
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

/**
 * 交通部 TDX 台鐵 v3 API。
 * 安全：金鑰與 token 不寫入 log，錯誤訊息只含 HTTP 狀態碼，不含伺服器回應內容。
 */
class TdxDataSource(
    private val credentials: suspend () -> TdxCredentials?,
    private val client: OkHttpClient = defaultClient,
) : TraDataSource {
    override val sourceId: String = "tdx"

    private val tokenLock = Mutex()
    private var token: String? = null
    private var tokenExpiry: Long = 0

    override suspend fun stations(): List<Station> =
        TdxMapper.stations(get("Station?\$format=JSON"))

    override suspend fun timetable(date: LocalDate): List<Trip> =
        TdxMapper.timetable(get("DailyTrainTimetable/TrainDate/$date?\$format=JSON"))

    override suspend fun liveBoard(): List<LiveEntry> =
        TdxMapper.liveBoard(get("TrainLiveBoard?\$format=JSON"))

    override suspend fun fares(originId: String, destId: String): Map<FareClass, Int> =
        TdxMapper.fares(get("ODFare/$originId/to/$destId?\$format=JSON"))

    private suspend fun accessToken(): String = tokenLock.withLock {
        val now = System.currentTimeMillis()
        token?.takeIf { now < tokenExpiry }?.let { return it }
        val cred = credentials()?.takeIf { it.isComplete }
            ?: throw DataSourceException("尚未設定 TDX 金鑰")
        val body = FormBody.Builder()
            .add("grant_type", "client_credentials")
            .add("client_id", cred.clientId.trim())
            .add("client_secret", cred.clientSecret.trim())
            .build()
        val req = Request.Builder().url(TOKEN_URL).post(body).build()
        val text = execute(req, isAuth = true)
        val t = runCatching { TdxMapper.token(text) }.getOrElse {
            throw DataSourceException("TDX 授權回應格式錯誤")
        }
        token = t.accessToken
        tokenExpiry = now + (t.expiresIn - 300).coerceAtLeast(60) * 1000
        t.accessToken
    }

    private suspend fun get(path: String): String {
        val req = Request.Builder()
            .url(BASE_URL + path)
            .header("Authorization", "Bearer ${accessToken()}")
            .build()
        return execute(req, isAuth = false)
    }

    private suspend fun execute(req: Request, isAuth: Boolean): String = withContext(Dispatchers.IO) {
        try {
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    if (!isAuth && resp.code == 401) {
                        tokenLock.withLock { token = null }
                    }
                    throw DataSourceException(
                        when {
                            isAuth && (resp.code == 400 || resp.code == 401) -> "TDX 金鑰無效，請到設定頁檢查"
                            resp.code == 429 -> "TDX 呼叫次數已達上限，請稍後再試"
                            else -> "TDX 伺服器錯誤（HTTP ${resp.code}）"
                        },
                    )
                }
                resp.body?.string() ?: throw DataSourceException("TDX 回應為空")
            }
        } catch (e: IOException) {
            // 不把原始例外訊息（可能含 URL）往外丟
            throw DataSourceException("網路連線失敗")
        }
    }

    companion object {
        const val BASE_URL = "https://tdx.transportdata.tw/api/basic/v3/Rail/TRA/"
        const val TOKEN_URL = "https://tdx.transportdata.tw/auth/realms/TDXConnect/protocol/openid-connect/token"

        val defaultClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(60, TimeUnit.SECONDS)
                .build()
        }
    }
}

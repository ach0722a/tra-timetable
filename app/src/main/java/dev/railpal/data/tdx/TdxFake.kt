package dev.railpal.data.tdx

import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody

/**
 * 模擬器實測用的假 TDX（debug 建置旗標 -Ptdx.fake=429 或 -Ptdx.fake=replay），完全不連網、不用掉真實配額。
 *
 * - "429"：token 給假值，所有 API 都回 429（模擬「同一分鐘配額已被別的裝置用光」）。
 * - "500"／"html"／"offline"：API 一律回 500、回維護網頁（狀態碼 200）、或像離線一樣連不上。
 * - "slow"：同 replay，但即時動態要等 20 秒才回。
 * - "replay"：回放錄好的資料：車站／定期時刻表用 APK 內建資料，當日時刻表用定期時刻表代替，
 *   即時動態用 debug assets 的 replay/TrainLiveBoard.json，票價回空（App 用內建全線票價表）。
 *
 * 放在 [TdxCallCounter] 之後，所以呼叫次數照樣計算。正式建置 tdx.fake 為空字串，不會啟用。
 */
class TdxFakeInterceptor(
    private val mode: String,
    private val asset: (String) -> String?,
    private val latencyMs: Long = 300,
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val req = chain.request()
        val path = req.url.encodedPath
        if (latencyMs > 0) Thread.sleep(latencyMs)
        if (path.contains("/token")) {
            return respond(req, 200, """{"access_token":"fake-token","expires_in":86400,"token_type":"Bearer"}""")
        }
        if (mode == "429") return respond(req, 429, """{"message":"API rate limit exceeded"}""")
        // 錯誤情境（審查 S1、S4、I5、I6 的重現用）：只影響 API，token 照常
        when (mode) {
            "500" -> return respond(req, 500, "{}")
            "html" -> return respond(req, 200, "<html><body>maintenance</body></html>", "text/html")
            "offline" -> throw java.io.IOException("fake offline")
            "slow" -> if (TdxCallCounter.category(path) == "TrainLiveBoard") Thread.sleep(20_000)
        }
        val body = when (TdxCallCounter.category(path)) {
            "Station" -> asset("tdx/stations.json")
            "GeneralTrainTimetable", "DailyTrainTimetable" -> asset("tdx/general_timetable.json")
            "TrainLiveBoard" -> asset("replay/TrainLiveBoard.json")
            "ODFare" -> """{"ODFares":[]}"""
            else -> null
        }
        return if (body != null) respond(req, 200, body) else respond(req, 404, "{}")
    }

    private fun respond(req: okhttp3.Request, code: Int, body: String, type: String = "application/json") = Response.Builder()
        .request(req)
        .protocol(Protocol.HTTP_1_1)
        .code(code)
        .message(if (code == 200) "OK" else "HTTP $code")
        .body(body.toResponseBody(type.toMediaType()))
        .build()
}

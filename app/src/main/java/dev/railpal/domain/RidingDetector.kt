package dev.railpal.domain

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** 僅存於手機記憶體的位置樣本（絕不寫入 logcat、檔案或上傳網路）。 */
data class LocationSample(
    val lat: Double,
    val lon: Double,
    val timestampMs: Long,
)

enum class CandidateSource {
    CALENDAR_BOOKING,
    SEARCH_HISTORY,
    FAVORITE_TRAIN,
    FAVORITE_ROUTE,
}

/** 候選搭乘班次（來自最近查詢紀錄、最愛車次或最愛路線）。 */
data class CandidateTrip(
    val trip: Trip,
    val originStationId: String,
    /** 主人查詢此班次時指定的目的地（優先作為預設下車站）。 */
    val searchDestId: String? = null,
    /** 最愛路線的終點站（次優先）。 */
    val favoriteRouteDestId: String? = null,
    val source: CandidateSource = CandidateSource.SEARCH_HISTORY,
)

data class ScoredCandidate(
    val candidate: CandidateTrip,
    val alightingStationId: String,
    val score: Double,
    val speedKmh: Double,
    val liveMatched: Boolean,
    val routeAlignment: Double,
)

sealed interface BoardingDetectionResult {
    data class NotDetected(val reason: String) : BoardingDetectionResult
    data class Confirmed(
        val candidate: CandidateTrip,
        val alightingStationId: String,
        val confidence: Double,
        val speedKmh: Double,
    ) : BoardingDetectionResult
    data class NeedsConfirmation(val candidates: List<ScoredCandidate>) : BoardingDetectionResult
}

/**
 * 自動偵測上車純邏輯引擎（純 Kotlin，無 Android 依賴，所有位置運算僅在記憶體完成）。
 *
 * 運作規則：
 * 1. 候選時間窗：出發站表定（或加誤點後）開車時間前後 [DEPARTURE_WINDOW_MIN]（15 分鐘）內。
 * 2. 車站觸發範圍：手機大約位置在出發站 [NEAR_STATION_METERS]（500 公尺）內，才啟動短時間低頻追蹤。
 * 3. 上車判定：
 *    - 連續位置樣本移動速度須像火車（> [MIN_TRAIN_SPEED_KMH] = 30 km/h，且排除不合理跳點）。
 *    - 移動方向與位置須吻合該車次後續停靠站路線方向（反向或偏離則排除）。
 *    - 搭配全線即時看板（`TrainLiveBoard`）比對列車所在區間／站點。
 *    - 唯一高信心吻合 → [BoardingDetectionResult.Confirmed]；
 *    - 多班吻合時若第一名顯著領先（差距 ≥ [CLEAR_WINNER_MARGIN]）→ 自動選取第一名；
 *      否則回傳 [BoardingDetectionResult.NeedsConfirmation]，提示「你在 XXX 次嗎？」。
 */
object RidingDetector {
    const val DEPARTURE_WINDOW_MIN = 15
    const val NEAR_STATION_METERS = 500.0
    const val MIN_TRAIN_SPEED_KMH = 30.0
    const val MAX_TRAIN_SPEED_KMH = 180.0
    const val MAX_CORRIDOR_KM = 2.5
    const val MIN_DIRECTION_COSINE = 0.35
    const val AUTO_CONFIRM_SCORE = 0.72
    const val ASK_CONFIRM_SCORE = 0.45
    const val CLEAR_WINNER_MARGIN = 0.18
    const val OFF_ROUTE_KM = 5.0
    const val OFF_ROUTE_CONSECUTIVE_SAMPLES = 3
    const val MIN_SAMPLE_INTERVAL_MS = 10_000L

    /** 兩點距離（公尺）。 */
    fun distanceMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double =
        StationTools.distanceKm(lat1, lon1, lat2, lon2) * 1000.0

    /** 是否在出發站 [radiusMeters]（預設 500 m）內。 */
    fun isNearDepartureStation(
        coord: CoarseCoordinate,
        station: Station,
        radiusMeters: Double = NEAR_STATION_METERS,
    ): Boolean {
        val sLat = station.lat ?: return false
        val sLon = station.lon ?: return false
        return distanceMeters(coord.lat, coord.lon, sLat, sLon) <= radiusMeters
    }

    /**
     * 檢查現在時間 [nowMin] 是否在表定或加誤點後開車時間前後 [windowMinutes]（預設 15 分鐘）內。
     * 正確處理跨午夜（例如 23:55 與 00:05 差 10 分鐘）。
     */
    fun isWithinDepartureWindow(
        scheduledDepMin: Int,
        delayMin: Int,
        nowMin: Int,
        windowMinutes: Int = DEPARTURE_WINDOW_MIN,
    ): Boolean {
        val delay = delayMin.coerceAtLeast(0)
        val effectiveDep = scheduledDepMin + delay
        val diffScheduled = abs(TrainEta.circularMinuteDiff(nowMin, scheduledDepMin))
        val diffEffective = abs(TrainEta.circularMinuteDiff(nowMin, effectiveDep))
        // 若已誤點，在 [表定 - window, 預計發車 + window] 區間內都算在視窗內
        val signedFromScheduled = TrainEta.circularMinuteDiff(scheduledDepMin, nowMin)
        val inDelaySpan = delay > 0 && signedFromScheduled in -windowMinutes..(delay + windowMinutes)
        return diffScheduled <= windowMinutes || diffEffective <= windowMinutes || inDelaySpan
    }

    /**
     * 篩出同時符合「開車前後 15 分鐘」且「手機距出發站 ≤ 500 公尺」的候選車次。
     * 若結果為空，不應啟動任何持續定位追蹤。
     */
    fun filterTrackingCandidates(
        candidates: List<CandidateTrip>,
        stationsById: Map<String, Station>,
        live: Map<String, TrainLive>,
        currentCoord: CoarseCoordinate,
        nowMin: Int,
        windowMinutes: Int = DEPARTURE_WINDOW_MIN,
        radiusMeters: Double = NEAR_STATION_METERS,
    ): List<CandidateTrip> = candidates.filter { c ->
        val fromIdx = c.trip.indexOf(c.originStationId)
        if (fromIdx < 0 || fromIdx >= c.trip.stops.lastIndex) return@filter false
        val station = stationsById[c.originStationId] ?: return@filter false
        if (!isNearDepartureStation(currentCoord, station, radiusMeters)) return@filter false
        val depMin = c.trip.stops[fromIdx].departure
        val delay = live[c.trip.trainNo]?.delayMinutes ?: 0
        isWithinDepartureWindow(depMin, delay, nowMin, windowMinutes)
    }

    /** 依優先順序決定預設下車站：查詢目的地 > 最愛路線終點 > 列車終點站。 */
    fun resolveDefaultAlightingStation(
        trip: Trip,
        originStationId: String,
        searchDestId: String? = null,
        favoriteRouteDestId: String? = null,
    ): String {
        val fromIdx = trip.indexOf(originStationId)
        fun validDest(id: String?): String? {
            if (id.isNullOrBlank()) return null
            val idx = trip.indexOf(id)
            return if (idx > fromIdx && idx >= 0) id else null
        }
        return validDest(searchDestId)
            ?: validDest(favoriteRouteDestId)
            ?: trip.lastStationId
    }

    /** 計算兩個位置樣本之間的移動速度（km/h）。 */
    fun speedKmh(a: LocationSample, b: LocationSample): Double {
        val dtMs = b.timestampMs - a.timestampMs
        if (dtMs <= 0L) return 0.0
        val distKm = StationTools.distanceKm(a.lat, a.lon, b.lat, b.lon)
        return distKm / (dtMs / 3_600_000.0)
    }

    /** 計算樣本序列整體移動速度（取相鄰合理間隔樣本之平均或首尾速度）。 */
    fun recentSpeedKmh(samples: List<LocationSample>): Double {
        if (samples.size < 2) return 0.0
        val sorted = samples.sortedBy { it.timestampMs }
        val first = sorted.first()
        val last = sorted.last()
        val totalDt = last.timestampMs - first.timestampMs
        if (totalDt < MIN_SAMPLE_INTERVAL_MS) return 0.0
        return speedKmh(first, last)
    }

    /**
     * 核心上車判定演算法：比對連續位置樣本速度、沿路線方向吻合度與全線即時看板狀態。
     */
    fun detectBoarding(
        candidates: List<CandidateTrip>,
        samples: List<LocationSample>,
        stationsById: Map<String, Station>,
        live: Map<String, TrainLive>,
        nowMin: Int,
    ): BoardingDetectionResult {
        if (candidates.isEmpty()) return BoardingDetectionResult.NotDetected("無候選班次")
        val sorted = samples.sortedBy { it.timestampMs }
        if (sorted.size < 2) return BoardingDetectionResult.NotDetected("定位樣本不足")
        val first = sorted.first()
        val last = sorted.last()
        if (last.timestampMs - first.timestampMs < MIN_SAMPLE_INTERVAL_MS) {
            return BoardingDetectionResult.NotDetected("定位時間間隔不足")
        }

        val speed = speedKmh(first, last)
        if (speed <= MIN_TRAIN_SPEED_KMH) {
            return BoardingDetectionResult.NotDetected("移動速度不足（${"%.1f".format(speed)} km/h）")
        }
        if (speed > MAX_TRAIN_SPEED_KMH) {
            return BoardingDetectionResult.NotDetected("定位跳動過大")
        }

        val scored = candidates.mapNotNull { cand ->
            scoreCandidate(cand, first, last, speed, stationsById, live[cand.trip.trainNo], nowMin)
        }.filter { it.score >= ASK_CONFIRM_SCORE }
            .sortedByDescending { it.score }

        if (scored.isEmpty()) {
            return BoardingDetectionResult.NotDetected("移動方向或即時動態與候選班次不吻合")
        }

        val top = scored.first()
        if (scored.size == 1) {
            return if (top.score >= AUTO_CONFIRM_SCORE && top.liveMatched) {
                BoardingDetectionResult.Confirmed(
                    candidate = top.candidate,
                    alightingStationId = top.alightingStationId,
                    confidence = top.score,
                    speedKmh = speed,
                )
            } else {
                BoardingDetectionResult.NeedsConfirmation(listOf(top))
            }
        }

        val second = scored[1]
        val clearMargin = (top.score - second.score) >= CLEAR_WINNER_MARGIN
        return if (top.score >= AUTO_CONFIRM_SCORE && top.liveMatched && clearMargin) {
            BoardingDetectionResult.Confirmed(
                candidate = top.candidate,
                alightingStationId = top.alightingStationId,
                confidence = top.score,
                speedKmh = speed,
            )
        } else {
            BoardingDetectionResult.NeedsConfirmation(scored.take(3))
        }
    }

    private fun scoreCandidate(
        cand: CandidateTrip,
        first: LocationSample,
        last: LocationSample,
        speed: Double,
        stationsById: Map<String, Station>,
        trainLive: TrainLive?,
        nowMin: Int,
    ): ScoredCandidate? {
        val fromIdx = cand.trip.indexOf(cand.originStationId)
        if (fromIdx < 0 || fromIdx >= cand.trip.stops.lastIndex) return null

        val depMin = cand.trip.stops[fromIdx].departure
        val delay = trainLive?.delayMinutes ?: 0
        if (!isWithinDepartureWindow(depMin, delay, nowMin, DEPARTURE_WINDOW_MIN + 10)) {
            return null
        }

        // 建立從出發站起往後數個停靠站的座標折線
        val upcomingCoords = cand.trip.stops
            .drop(fromIdx)
            .take(5)
            .mapNotNull { stop -> stationsById[stop.stationId]?.let { st -> st.lat?.let { lat -> st.lon?.let { lon -> lat to lon } } } }
        if (upcomingCoords.size < 2) return null

        // 1. 計算移動向量與路線前進方向的一致性（取最吻合的前進區段）
        val moveVec = toLocalKm(first.lat, first.lon, last.lat, last.lon)
        val moveLen = hypot(moveVec.first, moveVec.second)
        if (moveLen <= 0.05) return null

        var bestAlignment = -1.0
        var minCorridorKm = Double.MAX_VALUE
        for (i in 0 until upcomingCoords.lastIndex) {
            val (aLat, aLon) = upcomingCoords[i]
            val (bLat, bLon) = upcomingCoords[i + 1]
            val segVec = toLocalKm(aLat, aLon, bLat, bLon)
            val segLen = hypot(segVec.first, segVec.second)
            if (segLen <= 0.05) continue
            val cosSim = (moveVec.first * segVec.first + moveVec.second * segVec.second) / (moveLen * segLen)
            val dist = pointToSegmentDistanceKm(last.lat, last.lon, aLat, aLon, bLat, bLon)
            if (dist < minCorridorKm) minCorridorKm = dist
            if (dist <= MAX_CORRIDOR_KM * 1.5 && cosSim > bestAlignment) {
                bestAlignment = cosSim
            }
        }

        // 方向相反或偏離鐵路廊帶太遠 → 直接排除
        if (bestAlignment < MIN_DIRECTION_COSINE || minCorridorKm > MAX_CORRIDOR_KM) {
            return null
        }

        // 路線吻合度得分（0..0.42）
        val dirNorm = ((bestAlignment - MIN_DIRECTION_COSINE) / (1.0 - MIN_DIRECTION_COSINE)).coerceIn(0.0, 1.0)
        val corridorNorm = (1.0 - minCorridorKm / MAX_CORRIDOR_KM).coerceIn(0.0, 1.0)
        val routeScore = (0.65 * dirNorm + 0.35 * corridorNorm) * 0.42

        // 2. 全線即時看板區間吻合度（0..0.35）
        var liveMatched = false
        val liveScore = if (trainLive != null) {
            val liveIdx = cand.trip.indexOf(trainLive.stationId)
            when {
                liveIdx < 0 -> 0.12
                liveIdx == fromIdx && (trainLive.status == TrainStationStatus.DEPARTED || trainLive.status == TrainStationStatus.AT_STATION) -> {
                    liveMatched = true
                    0.35
                }
                liveIdx == fromIdx + 1 && trainLive.status == TrainStationStatus.APPROACHING -> {
                    liveMatched = true
                    0.35
                }
                liveIdx == fromIdx + 1 -> {
                    liveMatched = true
                    0.30
                }
                liveIdx == fromIdx + 2 -> {
                    liveMatched = true
                    0.22
                }
                liveIdx == fromIdx && trainLive.status == TrainStationStatus.APPROACHING -> {
                    // 剛進站準備開，略低於已離站
                    liveMatched = true
                    0.20
                }
                else -> {
                    // 即時位置遠離出發區間（例如已過很多站或還在很前面）→ 明顯不吻合
                    0.0
                }
            }
        } else {
            // 無即時看板時保留中性分數，最多進入「需確認」而不會誤判自動上車
            0.14
        }

        // 若有即時資料但完全不在這個區間（差距 ≥ 3 站），不應入選
        if (trainLive != null && liveScore == 0.0) return null

        // 3. 發車時間接近度（0..0.13）
        val effectiveDep = depMin + delay
        val depDiffMin = abs(TrainEta.circularMinuteDiff(nowMin, effectiveDep))
        val timeNorm = (1.0 - depDiffMin / (DEPARTURE_WINDOW_MIN + 10.0)).coerceIn(0.0, 1.0)
        val timeScore = timeNorm * 0.13

        // 4. 速度合理度（0..0.10；火車典型 40..130 km/h 滿分）
        val speedNorm = when {
            speed in 45.0..135.0 -> 1.0
            speed > 135.0 -> (1.0 - (speed - 135.0) / 45.0).coerceIn(0.2, 1.0)
            else -> ((speed - MIN_TRAIN_SPEED_KMH) / 15.0).coerceIn(0.2, 1.0)
        }
        val speedScore = speedNorm * 0.10

        val sourceBonus = if (cand.source == CandidateSource.CALENDAR_BOOKING) 0.04 else 0.0
        val totalScore = (routeScore + liveScore + timeScore + speedScore + sourceBonus).coerceIn(0.0, 1.0)
        val alightingId = resolveDefaultAlightingStation(
            trip = cand.trip,
            originStationId = cand.originStationId,
            searchDestId = cand.searchDestId,
            favoriteRouteDestId = cand.favoriteRouteDestId,
        )
        return ScoredCandidate(
            candidate = cand,
            alightingStationId = alightingId,
            score = totalScore,
            speedKmh = speed,
            liveMatched = liveMatched,
            routeAlignment = bestAlignment,
        )
    }

    /**
     * 判斷連續定位樣本是否已明顯偏離鐵道路線（用於有定位時的自動結束搭乘判定）。
     */
    fun isOffRoute(
        samples: List<LocationSample>,
        trip: Trip,
        stationsById: Map<String, Station>,
        thresholdKm: Double = OFF_ROUTE_KM,
        consecutiveRequired: Int = OFF_ROUTE_CONSECUTIVE_SAMPLES,
    ): Boolean {
        if (samples.size < consecutiveRequired) return false
        val coords = trip.stops.mapNotNull { stop ->
            stationsById[stop.stationId]?.let { st ->
                st.lat?.let { lat -> st.lon?.let { lon -> lat to lon } }
            }
        }
        if (coords.isEmpty()) return false
        val tail = samples.sortedBy { it.timestampMs }.takeLast(consecutiveRequired)
        return tail.all { sample ->
            val minDist = distanceToPolylineKm(sample.lat, sample.lon, coords)
            minDist > thresholdKm
        }
    }

    internal fun distanceToPolylineKm(lat: Double, lon: Double, polyline: List<Pair<Double, Double>>): Double {
        if (polyline.isEmpty()) return Double.MAX_VALUE
        if (polyline.size == 1) return StationTools.distanceKm(lat, lon, polyline[0].first, polyline[0].second)
        var best = Double.MAX_VALUE
        for (i in 0 until polyline.lastIndex) {
            val d = pointToSegmentDistanceKm(
                lat, lon,
                polyline[i].first, polyline[i].second,
                polyline[i + 1].first, polyline[i + 1].second,
            )
            if (d < best) best = d
        }
        return best
    }

    private fun toLocalKm(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Pair<Double, Double> {
        val avgLatRad = Math.toRadians((lat1 + lat2) * 0.5)
        val dy = (lat2 - lat1) * 111.32
        val dx = (lon2 - lon1) * 111.32 * cos(avgLatRad)
        return dx to dy
    }

    internal fun pointToSegmentDistanceKm(
        pLat: Double, pLon: Double,
        aLat: Double, aLon: Double,
        bLat: Double, bLon: Double,
    ): Double {
        val ab = toLocalKm(aLat, aLon, bLat, bLon)
        val ap = toLocalKm(aLat, aLon, pLat, pLon)
        val abLenSq = ab.first * ab.first + ab.second * ab.second
        if (abLenSq < 1e-9) return hypot(ap.first, ap.second)
        val t = ((ap.first * ab.first + ap.second * ab.second) / abLenSq).coerceIn(0.0, 1.0)
        val projX = ab.first * t
        val projY = ab.second * t
        return hypot(ap.first - projX, ap.second - projY)
    }
}

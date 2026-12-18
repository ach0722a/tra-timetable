package dev.railpal.domain

import kotlinx.coroutines.withTimeoutOrNull

/** 僅存於記憶體的粗略定位座標（絕不寫入 log、檔案或上傳網路）。 */
data class CoarseCoordinate(val lat: Double, val lon: Double)

/** 冷啟動自動定位所決定的出發站與目的地。 */
data class ResolvedOriginDest(
    val origin: Station,
    val dest: Station?,
    val isFavoriteOrigin: Boolean,
    val distanceKm: Double,
)

/** 冷啟動時的粗略定位權限決策。 */
enum class LocationPermissionAction {
    /** 已有大約位置權限：直接背景定位。 */
    FETCH_NOW,
    /** 尚未詢問過：請求一次大約位置權限並記住狀態。 */
    REQUEST_ONCE,
    /** 之前已拒絕過且目前未授權：維持既有預設，不再重複彈窗。 */
    SKIP,
}

/**
 * 冷啟動依大約位置預設出發站與目的地的純邏輯解析器（純 Kotlin，無 Android 依賴，可完整單元測試）。
 *
 * 規則：
 * 1. 使用內建車站座標在本機計算距離。
 * 2. 若最近的常用車站（favoriteStationIds）在 [FAVORITE_PRIORITY_KM]（5.0 km）內，優先選該常用車站；
 *    否則選所有車站中距離最近的車站。
 * 3. 若選出的出發站為常用車站，目的地設為「上次從該站出發時查過的目的地」（無歷史紀錄則留空 null）；
 *    若為非常用車站，保留原本預設目的地，但若剛好與出發站相同則留空 null（避免出發 == 抵達）。
 * 4. 逾時（預設 3 秒）、定位失敗或使用者已手動改站時，回傳 null（維持既有站、不覆蓋）。
 */
object LocationOriginResolver {
    const val FAVORITE_PRIORITY_KM = 5.0
    const val DEFAULT_TIMEOUT_MS = 3_000L

    fun decidePermissionAction(granted: Boolean, alreadyAsked: Boolean): LocationPermissionAction = when {
        granted -> LocationPermissionAction.FETCH_NOW
        !alreadyAsked -> LocationPermissionAction.REQUEST_ONCE
        else -> LocationPermissionAction.SKIP
    }

    /** 依座標與常用車站清單挑出最合適的出發站（常用車站 ≤ 5 km 優先）。 */
    fun pickOrigin(
        lat: Double,
        lon: Double,
        stations: List<Station>,
        favoriteStationIds: Set<String>,
        favoriteRadiusKm: Double = FAVORITE_PRIORITY_KM,
    ): Triple<Station, Boolean, Double>? {
        val withCoords = stations.mapNotNull { s ->
            val sLat = s.lat ?: return@mapNotNull null
            val sLon = s.lon ?: return@mapNotNull null
            s to StationTools.distanceKm(lat, lon, sLat, sLon)
        }
        if (withCoords.isEmpty()) return null

        val nearestFav = withCoords
            .filter { (s, d) -> s.id in favoriteStationIds && d <= favoriteRadiusKm }
            .minByOrNull { it.second }
        if (nearestFav != null) {
            return Triple(nearestFav.first, true, nearestFav.second)
        }

        val nearestAny = withCoords.minByOrNull { it.second } ?: return null
        return Triple(nearestAny.first, nearestAny.first.id in favoriteStationIds, nearestAny.second)
    }

    /** 決定出發站與對應目的地。 */
    fun resolve(
        lat: Double,
        lon: Double,
        stations: List<Station>,
        favoriteStationIds: Set<String>,
        currentDest: Station?,
        lastDestIdForOrigin: String?,
        favoriteRadiusKm: Double = FAVORITE_PRIORITY_KM,
    ): ResolvedOriginDest? {
        val (origin, isFav, distKm) = pickOrigin(lat, lon, stations, favoriteStationIds, favoriteRadiusKm) ?: return null
        val dest: Station? = if (isFav) {
            lastDestIdForOrigin
                ?.takeIf { it != origin.id }
                ?.let { id -> stations.firstOrNull { it.id == id } }
        } else {
            currentDest?.takeIf { it.id != origin.id }
        }
        return ResolvedOriginDest(
            origin = origin,
            dest = dest,
            isFavoriteOrigin = isFav,
            distanceKm = distKm,
        )
    }

    /**
     * 非同步冷啟動定位流程（含逾時保護與手動修改防覆蓋）。
     * 定位座標僅於記憶體中計算，絕不寫入 log 或上傳。
     */
    suspend fun resolveWithTimeout(
        timeoutMs: Long = DEFAULT_TIMEOUT_MS,
        fetchLocation: suspend () -> CoarseCoordinate?,
        stations: List<Station>,
        favoriteStationIds: Set<String>,
        currentDest: Station?,
        lastDestIdForOrigin: suspend (String) -> String?,
        isManuallyEdited: () -> Boolean,
        favoriteRadiusKm: Double = FAVORITE_PRIORITY_KM,
    ): ResolvedOriginDest? {
        if (isManuallyEdited() || stations.isEmpty()) return null
        val coord = runCatching { withTimeoutOrNull(timeoutMs) { fetchLocation() } }.getOrNull() ?: return null
        if (isManuallyEdited()) return null
        val (origin, isFav, distKm) = pickOrigin(coord.lat, coord.lon, stations, favoriteStationIds, favoriteRadiusKm)
            ?: return null
        val lastDestId = if (isFav) runCatching { lastDestIdForOrigin(origin.id) }.getOrNull() else null
        if (isManuallyEdited()) return null
        val dest: Station? = if (isFav) {
            lastDestId?.takeIf { it != origin.id }?.let { id -> stations.firstOrNull { it.id == id } }
        } else {
            currentDest?.takeIf { it.id != origin.id }
        }
        return ResolvedOriginDest(
            origin = origin,
            dest = dest,
            isFavoriteOrigin = isFav,
            distanceKm = distKm,
        )
    }
}

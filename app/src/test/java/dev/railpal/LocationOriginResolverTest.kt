package dev.railpal

import dev.railpal.domain.CoarseCoordinate
import dev.railpal.domain.LocationOriginResolver
import dev.railpal.domain.LocationPermissionAction
import dev.railpal.domain.Station
import dev.railpal.domain.StationTools
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocationOriginResolverTest {
    private val taipei = Station("1000", "臺北", "Taipei", 25.04775, 121.51705, "臺北市")
    private val hsinchu = Station("1210", "新竹", "Hsinchu", 24.80161, 120.97165, "新竹市")
    private val northHsinchu = Station("1190", "北新竹", "North Hsinchu", 24.80897, 120.98395, "新竹市")
    private val changhua = Station("3360", "彰化", "Changhua", 24.08164, 120.53854, "彰化縣")
    private val huatan = Station("3370", "花壇", "Huatan", 24.02517, 120.53761, "彰化縣")
    private val dacun = Station("3380", "大村", "Dacun", 23.99006, 120.56054, "彰化縣")
    private val stations = listOf(taipei, northHsinchu, hsinchu, changhua, huatan, dacun)
    private val favorites = setOf("1210", "3370", "3360") // 新竹、花壇、彰化

    @Test fun picksNearestStationWhenNoFavoriteWithin5Km() {
        // 離臺北約 0.5 km，離所有常用站皆遠大於 5 km
        val res = LocationOriginResolver.resolve(
            lat = 25.052,
            lon = 121.517,
            stations = stations,
            favoriteStationIds = favorites,
            currentDest = huatan,
            lastDestIdForOrigin = null,
        )
        assertNotNull(res)
        assertEquals("1000", res!!.origin.id)
        assertFalse(res.isFavoriteOrigin)
        // 非常用站保留原本預設目的地
        assertEquals("3370", res.dest?.id)
    }

    @Test fun prioritizesFavoriteStationWithin5KmEvenIfNonFavoriteIsCloser() {
        // 座標設計：距一般車站大村約 1.5 km、距常用車站花壇約 4.2 km（<= 5.0 km）
        val lat = 23.996
        val lon = 120.550
        val dDacun = StationTools.distanceKm(lat, lon, dacun.lat!!, dacun.lon!!)
        val dHuatan = StationTools.distanceKm(lat, lon, huatan.lat!!, huatan.lon!!)
        assertTrue("距大村應約 1.5 km（實際 $dDacun）", dDacun in 1.0..2.0)
        assertTrue("距花壇應在 3.0~5.0 km（實際 $dHuatan）", dHuatan in 3.0..5.0)
        assertTrue(dDacun < dHuatan)

        val res = LocationOriginResolver.resolve(
            lat = lat,
            lon = lon,
            stations = stations,
            favoriteStationIds = favorites,
            currentDest = hsinchu,
            lastDestIdForOrigin = "1210",
        )
        assertNotNull(res)
        assertEquals("3370", res!!.origin.id) // 5 km 內常用站花壇勝出
        assertTrue(res.isFavoriteOrigin)
        assertEquals("1210", res.dest?.id)
    }

    @Test fun fallsBackToNearestRegularStationWhenFavoriteExceeds5Km() {
        // 座標設計：距大村約 1.5 km、距最近常用站花壇約 6.0 km（> 5.0 km）
        val lat = 23.980
        val lon = 120.570
        val dDacun = StationTools.distanceKm(lat, lon, dacun.lat!!, dacun.lon!!)
        val dHuatan = StationTools.distanceKm(lat, lon, huatan.lat!!, huatan.lon!!)
        assertTrue("距大村應約 1.5 km（實際 $dDacun）", dDacun in 1.0..2.0)
        assertTrue("距花壇應 > 5.0 km（實際 $dHuatan）", dHuatan > 5.0)

        val res = LocationOriginResolver.resolve(
            lat = lat,
            lon = lon,
            stations = stations,
            favoriteStationIds = favorites,
            currentDest = hsinchu,
            lastDestIdForOrigin = null,
        )
        assertNotNull(res)
        assertEquals("3380", res!!.origin.id) // 超過 5 km，改選最近的一般車站大村
        assertFalse(res.isFavoriteOrigin)
        assertEquals("1210", res.dest?.id)
    }

    @Test fun favoriteOriginUsesLastHistoryDestOrBlankWhenNoHistory() {
        // 在彰化且曾查過 彰化→新竹 → 帶出 彰化→新竹
        val withHist = LocationOriginResolver.resolve(
            lat = changhua.lat!!,
            lon = changhua.lon!!,
            stations = stations,
            favoriteStationIds = favorites,
            currentDest = huatan,
            lastDestIdForOrigin = "1210",
        )
        assertEquals("3360", withHist!!.origin.id)
        assertEquals("1210", withHist.dest?.id)

        // 在彰化但完全沒查過彰化出發的歷史紀錄 → 目的地留空（null）
        val noHist = LocationOriginResolver.resolve(
            lat = changhua.lat!!,
            lon = changhua.lon!!,
            stations = stations,
            favoriteStationIds = favorites,
            currentDest = huatan,
            lastDestIdForOrigin = null,
        )
        assertEquals("3360", noHist!!.origin.id)
        assertNull(noHist.dest)
    }

    @Test fun neverProducesSameOriginAndDest() {
        // 非常用站臺北剛好等於原本預設目的地臺北 → 目的地改為 null 避免起訖同站
        val same = LocationOriginResolver.resolve(
            lat = taipei.lat!!,
            lon = taipei.lon!!,
            stations = stations,
            favoriteStationIds = favorites,
            currentDest = taipei,
            lastDestIdForOrigin = null,
        )
        assertEquals("1000", same!!.origin.id)
        assertNull(same.dest)
    }

    @Test fun permissionDecisionNeverRepromptsAfterDenial() {
        assertEquals(LocationPermissionAction.FETCH_NOW, LocationOriginResolver.decidePermissionAction(granted = true, alreadyAsked = false))
        assertEquals(LocationPermissionAction.FETCH_NOW, LocationOriginResolver.decidePermissionAction(granted = true, alreadyAsked = true))
        assertEquals(LocationPermissionAction.REQUEST_ONCE, LocationOriginResolver.decidePermissionAction(granted = false, alreadyAsked = false))
        assertEquals(LocationPermissionAction.SKIP, LocationOriginResolver.decidePermissionAction(granted = false, alreadyAsked = true))
    }

    @Test fun manualEditPreventsDelayedLocationFromOverwriting() = runTest {
        var manuallyEdited = false
        val res = LocationOriginResolver.resolveWithTimeout(
            timeoutMs = 3_000L,
            fetchLocation = {
                delay(500L)
                // 模擬定位回傳前使用者已經手動改站
                manuallyEdited = true
                CoarseCoordinate(changhua.lat!!, changhua.lon!!)
            },
            stations = stations,
            favoriteStationIds = favorites,
            currentDest = huatan,
            lastDestIdForOrigin = { "1210" },
            isManuallyEdited = { manuallyEdited },
        )
        assertNull("使用者手動改站後不得被延遲定位覆蓋", res)
    }

    @Test fun timeoutOrFailurePreservesExistingStationsWithoutThrowing() = runTest {
        // 逾時（> 3 秒）→ 回傳 null
        val timedOut = LocationOriginResolver.resolveWithTimeout(
            timeoutMs = 3_000L,
            fetchLocation = {
                delay(5_000L)
                CoarseCoordinate(changhua.lat!!, changhua.lon!!)
            },
            stations = stations,
            favoriteStationIds = favorites,
            currentDest = huatan,
            lastDestIdForOrigin = { "1210" },
            isManuallyEdited = { false },
        )
        assertNull(timedOut)

        // 定位例外失敗 → 安全回傳 null
        val failed = LocationOriginResolver.resolveWithTimeout(
            timeoutMs = 3_000L,
            fetchLocation = { error("location provider unavailable") },
            stations = stations,
            favoriteStationIds = favorites,
            currentDest = huatan,
            lastDestIdForOrigin = { "1210" },
            isManuallyEdited = { false },
        )
        assertNull(failed)
    }

    @Test fun resolvesCorrectlyAgainstBundledStationsJson() = runTest {
        val bundledStations = BundledDataTest.bundled.stations
        // 彰化站附近座標 → 應解析出彰化（3360）
        val res = LocationOriginResolver.resolveWithTimeout(
            timeoutMs = 3_000L,
            fetchLocation = { CoarseCoordinate(24.0818, 120.5385) },
            stations = bundledStations,
            favoriteStationIds = favorites,
            currentDest = huatan,
            lastDestIdForOrigin = { "1210" },
            isManuallyEdited = { false },
        )
        assertNotNull(res)
        assertEquals("3360", res!!.origin.id)
        assertEquals("彰化", res.origin.name)
        assertEquals("1210", res.dest?.id)
        assertEquals("新竹", res.dest?.name)
    }
}

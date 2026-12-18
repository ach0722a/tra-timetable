package dev.railpal

import dev.railpal.domain.BoardingDetectionResult
import dev.railpal.domain.CandidateSource
import dev.railpal.domain.CandidateTrip
import dev.railpal.domain.CoarseCoordinate
import dev.railpal.domain.LocationSample
import dev.railpal.domain.RidingDetector
import dev.railpal.domain.Station
import dev.railpal.domain.StopTime
import dev.railpal.domain.TimeParser
import dev.railpal.domain.TrainLive
import dev.railpal.domain.TrainStationStatus
import dev.railpal.domain.Trip
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class RidingDetectorTest {
    private val hsinchu = Station("1210", "新竹", "Hsinchu", 24.80161, 120.97165, "新竹市")
    private val zhunan = Station("1250", "竹南", "Zhunan", 24.68652, 120.88069, "苗栗縣")
    private val houlong = Station("2130", "後龍", "Houlong", 24.61619, 120.78730, "苗栗縣")
    private val tongxiao = Station("2170", "通霄", "Tongxiao", 24.48947, 120.67847, "苗栗縣")
    private val changhua = Station("3360", "彰化", "Changhua", 24.08164, 120.53854, "彰化縣")
    private val zhubei = Station("1180", "竹北", "Zhubei", 24.83898, 121.00926, "新竹縣")

    private val stationsById = listOf(zhubei, hsinchu, zhunan, houlong, tongxiao, changhua).associateBy { it.id }

    private fun trip285(): Trip = Trip(
        trainNo = "285",
        typeName = "自強(3000)(EMU3000 型電車)",
        direction = 1,
        stops = listOf(
            StopTime("1210", TimeParser.parseHm("21:52"), TimeParser.parseHm("21:55")),
            StopTime("1250", TimeParser.parseHm("22:09"), TimeParser.parseHm("22:11")),
            StopTime("2130", TimeParser.parseHm("22:22"), TimeParser.parseHm("22:23")),
            StopTime("2170", TimeParser.parseHm("22:37"), TimeParser.parseHm("22:38")),
            StopTime("3360", TimeParser.parseHm("23:26"), TimeParser.parseHm("23:26")),
        ),
    )

    private fun trip2273(): Trip = Trip(
        trainNo = "2273",
        typeName = "區間",
        direction = 1,
        stops = listOf(
            StopTime("1210", TimeParser.parseHm("21:57"), TimeParser.parseHm("21:59")),
            StopTime("1250", TimeParser.parseHm("22:15"), TimeParser.parseHm("22:16")),
            StopTime("2130", TimeParser.parseHm("22:30"), TimeParser.parseHm("22:31")),
            StopTime("3360", TimeParser.parseHm("23:56"), TimeParser.parseHm("23:56")),
        ),
    )

    @Test fun departureWindowIncludes15MinBeforeAndAfterAndDelayAndMidnight() {
        val dep = TimeParser.parseHm("21:55")
        assertTrue(RidingDetector.isWithinDepartureWindow(dep, 0, TimeParser.parseHm("21:40")))
        assertTrue(RidingDetector.isWithinDepartureWindow(dep, 0, TimeParser.parseHm("21:55")))
        assertTrue(RidingDetector.isWithinDepartureWindow(dep, 0, TimeParser.parseHm("22:10")))
        assertFalse(RidingDetector.isWithinDepartureWindow(dep, 0, TimeParser.parseHm("21:39")))
        assertFalse(RidingDetector.isWithinDepartureWindow(dep, 0, TimeParser.parseHm("22:11")))

        // 誤點 20 分：預計 22:15 發車 → 22:28 仍在視窗內，22:32 超出視窗
        assertTrue(RidingDetector.isWithinDepartureWindow(dep, 20, TimeParser.parseHm("22:28")))
        assertFalse(RidingDetector.isWithinDepartureWindow(dep, 20, TimeParser.parseHm("22:32")))

        // 跨午夜：23:55 發車 → 00:08（13 分後）仍在視窗內
        assertTrue(RidingDetector.isWithinDepartureWindow(TimeParser.parseHm("23:55"), 0, TimeParser.parseHm("00:08")))
        assertFalse(RidingDetector.isWithinDepartureWindow(TimeParser.parseHm("23:55"), 0, TimeParser.parseHm("00:15")))
    }

    @Test fun nearStationThresholdStrictlyEnforces500Meters() {
        val t285 = CandidateTrip(trip285(), originStationId = "1210", searchDestId = "3360")
        val nowMin = TimeParser.parseHm("21:50")

        // 距新竹站約 200 m → 納入追蹤
        val inside = CoarseCoordinate(hsinchu.lat!! + 0.0015, hsinchu.lon!!)
        assertTrue(RidingDetector.distanceMeters(inside.lat, inside.lon, hsinchu.lat!!, hsinchu.lon!!) < 500.0)
        assertEquals(
            1,
            RidingDetector.filterTrackingCandidates(listOf(t285), stationsById, emptyMap(), inside, nowMin).size,
        )

        // 距新竹站約 800 m → 不啟動追蹤
        val outside = CoarseCoordinate(hsinchu.lat!! + 0.0072, hsinchu.lon!!)
        assertTrue(RidingDetector.distanceMeters(outside.lat, outside.lon, hsinchu.lat!!, hsinchu.lon!!) > 500.0)
        assertTrue(
            RidingDetector.filterTrackingCandidates(listOf(t285), stationsById, emptyMap(), outside, nowMin).isEmpty(),
        )
    }

    @Test fun autoConfirmsWhenSpeedAbove30KmhAlongRouteAndLiveMatches() {
        val cand = CandidateTrip(trip285(), originStationId = "1210", searchDestId = "3360", source = CandidateSource.FAVORITE_TRAIN)
        // 從新竹往竹南前進約 1.4 km，耗時 60 秒（約 84 km/h）
        val s1 = LocationSample(hsinchu.lat!!, hsinchu.lon!!, 0L)
        val s2 = LocationSample(
            hsinchu.lat!! + (zhunan.lat!! - hsinchu.lat!!) * 0.09,
            hsinchu.lon!! + (zhunan.lon!! - hsinchu.lon!!) * 0.09,
            60_000L,
        )
        val speed = RidingDetector.speedKmh(s1, s2)
        assertTrue("預期速度應 > 30 km/h，實際 $speed", speed > 30.0)

        val live = mapOf(
            "285" to TrainLive("285", 0, "1210", "新竹", TrainStationStatus.DEPARTED, Instant.now()),
        )
        val res = RidingDetector.detectBoarding(
            candidates = listOf(cand),
            samples = listOf(s1, s2),
            stationsById = stationsById,
            live = live,
            nowMin = TimeParser.parseHm("21:57"),
        )
        assertTrue("應自動判定已上車，實際=$res", res is BoardingDetectionResult.Confirmed)
        val confirmed = res as BoardingDetectionResult.Confirmed
        assertEquals("285", confirmed.candidate.trip.trainNo)
        assertEquals("3360", confirmed.alightingStationId)
    }

    @Test fun rejectsWalkingSpeedAndReverseDirection() {
        val cand = CandidateTrip(trip285(), originStationId = "1210", searchDestId = "3360")
        val live = mapOf(
            "285" to TrainLive("285", 0, "1210", "新竹", TrainStationStatus.DEPARTED, Instant.now()),
        )

        // 走路約 5 km/h（60 秒走 83 m）→ 不誤判
        val walk1 = LocationSample(hsinchu.lat!!, hsinchu.lon!!, 0L)
        val walk2 = LocationSample(hsinchu.lat!! - 0.0005, hsinchu.lon!! - 0.0005, 60_000L)
        assertTrue(RidingDetector.speedKmh(walk1, walk2) < 10.0)
        val walkRes = RidingDetector.detectBoarding(
            candidates = listOf(cand),
            samples = listOf(walk1, walk2),
            stationsById = stationsById,
            live = live,
            nowMin = TimeParser.parseHm("21:57"),
        )
        assertTrue("走路速度不應誤判上車：$walkRes", walkRes is BoardingDetectionResult.NotDetected)

        // 反方向往竹北開（高速 80 km/h 但往北而非往南）→ 不誤判
        val rev1 = LocationSample(hsinchu.lat!!, hsinchu.lon!!, 0L)
        val rev2 = LocationSample(
            hsinchu.lat!! + (zhubei.lat!! - hsinchu.lat!!) * 0.25,
            hsinchu.lon!! + (zhubei.lon!! - hsinchu.lon!!) * 0.25,
            60_000L,
        )
        assertTrue(RidingDetector.speedKmh(rev1, rev2) > 40.0)
        val revRes = RidingDetector.detectBoarding(
            candidates = listOf(cand),
            samples = listOf(rev1, rev2),
            stationsById = stationsById,
            live = live,
            nowMin = TimeParser.parseHm("21:57"),
        )
        assertTrue("反方向高速移動不應誤判上車：$revRes", revRes is BoardingDetectionResult.NotDetected)
    }

    @Test fun multipleCandidatesAutoPicksClearWinnerOrAsksConfirmationWhenClose() {
        val c285 = CandidateTrip(trip285(), originStationId = "1210", searchDestId = "3360")
        val c2273 = CandidateTrip(trip2273(), originStationId = "1210", searchDestId = "3360")

        val s1 = LocationSample(hsinchu.lat!!, hsinchu.lon!!, 0L)
        val s2 = LocationSample(
            hsinchu.lat!! + (zhunan.lat!! - hsinchu.lat!!) * 0.09,
            hsinchu.lon!! + (zhunan.lon!! - hsinchu.lon!!) * 0.09,
            60_000L,
        )

        // 情境 A：兩班車都剛從新竹出發、時間與區間極接近 → 回傳 NeedsConfirmation（「你在 XXX 次嗎？」）
        val bothCloseLive = mapOf(
            "285" to TrainLive("285", 0, "1210", "新竹", TrainStationStatus.DEPARTED, Instant.now()),
            "2273" to TrainLive("2273", 0, "1210", "新竹", TrainStationStatus.DEPARTED, Instant.now()),
        )
        val ambiguous = RidingDetector.detectBoarding(
            candidates = listOf(c285, c2273),
            samples = listOf(s1, s2),
            stationsById = stationsById,
            live = bothCloseLive,
            nowMin = TimeParser.parseHm("21:57"),
        )
        assertTrue("兩班接近應詢問確認：$ambiguous", ambiguous is BoardingDetectionResult.NeedsConfirmation)
        val list = (ambiguous as BoardingDetectionResult.NeedsConfirmation).candidates
        assertEquals(2, list.size)

        // 情境 B：285 剛離站且完全吻合，2273 尚無即時資料且時間差較遠 → 285 明顯勝出自動選取
        val clearLive = mapOf(
            "285" to TrainLive("285", 0, "1210", "新竹", TrainStationStatus.DEPARTED, Instant.now()),
        )
        val clear = RidingDetector.detectBoarding(
            candidates = listOf(c285, c2273),
            samples = listOf(s1, s2),
            stationsById = stationsById,
            live = clearLive,
            nowMin = TimeParser.parseHm("21:56"),
        )
        assertTrue("一班明顯領先應自動選取：$clear", clear is BoardingDetectionResult.Confirmed)
        assertEquals("285", (clear as BoardingDetectionResult.Confirmed).candidate.trip.trainNo)
    }

    @Test fun offRouteDetectionRequiresConsecutiveFarSamples() {
        val trip = trip285()
        // 離海線鐵道 20 km 以上（例如跑到南投埔里方向）
        val far1 = LocationSample(24.0, 120.95, 1_000L)
        val far2 = LocationSample(24.0, 120.96, 61_000L)
        val far3 = LocationSample(24.0, 120.97, 121_000L)
        val onTrack = LocationSample(zhunan.lat!!, zhunan.lon!!, 121_000L)

        // 僅 2 筆偏離尚未達到連續 3 筆門檻
        assertFalse(RidingDetector.isOffRoute(listOf(far1, far2), trip, stationsById))
        // 最後一筆回到鐵道上 → 不算離線
        assertFalse(RidingDetector.isOffRoute(listOf(far1, far2, onTrack), trip, stationsById))
        // 連續 3 筆皆遠離鐵道 > 5 km → 判定離線自動結束
        assertTrue(RidingDetector.isOffRoute(listOf(far1, far2, far3), trip, stationsById))
    }
}

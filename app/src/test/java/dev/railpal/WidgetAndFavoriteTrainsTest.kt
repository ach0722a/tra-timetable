package dev.railpal

import dev.railpal.data.FavoriteTrainStatus
import dev.railpal.data.FavoriteTrainStore
import dev.railpal.data.FavoriteTrains
import dev.railpal.data.JourneyOption
import dev.railpal.data.LoadState
import dev.railpal.data.RouteLearner
import dev.railpal.data.RouteRef
import dev.railpal.data.RouteUsageStore
import dev.railpal.data.TimetableKind
import dev.railpal.data.db.FavoriteEntity
import dev.railpal.data.db.FavoriteTrainEntity
import dev.railpal.data.db.RouteUsageEntity
import dev.railpal.domain.DayType
import dev.railpal.domain.Journey
import dev.railpal.domain.Leg
import dev.railpal.domain.StopTime
import dev.railpal.domain.Trip
import dev.railpal.domain.WidgetRouteSelector
import dev.railpal.domain.WidgetRule
import dev.railpal.work.WidgetMidnightWorker
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

private class MemFavoriteTrainStore : FavoriteTrainStore {
    val rows = ArrayList<FavoriteTrainEntity>()
    private var nextId = 1L
    override suspend fun all() = rows.sortedWith(compareBy({ it.sortOrder }, { it.id }))
    override suspend fun insert(f: FavoriteTrainEntity): Long {
        if (rows.any { it.trainNo == f.trainNo && it.originId == f.originId && it.destId == f.destId }) return -1
        val e = f.copy(id = nextId++)
        rows += e
        return e.id
    }
    override suspend fun deleteById(id: Long) { rows.removeAll { it.id == id } }
    override suspend fun updateOrder(id: Long, order: Int) {
        val i = rows.indexOfFirst { it.id == id }
        rows[i] = rows[i].copy(sortOrder = order)
    }
}

private class MemRouteUsageStore : RouteUsageStore {
    val map = LinkedHashMap<Triple<String, String, String>, RouteUsageEntity>()
    override suspend fun all() = map.values.sortedWith(compareByDescending<RouteUsageEntity> { it.count }.thenByDescending { it.lastUsed })
    override suspend fun forDayType(dayType: String) = all().filter { it.dayType == dayType }
    override suspend fun find(dayType: String, originId: String, destId: String) = map[Triple(dayType, originId, destId)]
    override suspend fun upsert(e: RouteUsageEntity) { map[Triple(e.dayType, e.originId, e.destId)] = e }
    override suspend fun clearAll() { map.clear() }
}

class WidgetAndFavoriteTrainsTest {
    private val hsinchuHuatan = FavoriteEntity(1, "1210", "新竹", "3370", "花壇", 0, WidgetRule.EVE_OF_HOLIDAY.name)
    private val huatanHsinchu = FavoriteEntity(2, "3370", "花壇", "1210", "新竹", 1, WidgetRule.LAST_DAY_OF_HOLIDAY.name)
    private val taipeiTaichung = FavoriteEntity(3, "1000", "臺北", "3300", "臺中", 2, WidgetRule.ALWAYS.name)
    private val defaultWorkday = RouteRef("1210", "新竹", "3370", "花壇")

    @Test fun defaultRulesSwitchByDayType() {
        val favs = listOf(hsinchuHuatan, huatanHsinchu)

        // 放假前一天 → 新竹→花壇
        val eve = WidgetRouteSelector.select(DayType.EVE_OF_HOLIDAY, favs, defaultWorkday, false, emptyList())
        assertEquals(listOf("新竹 → 花壇"), eve.map { it.route.title })
        assertEquals("放假前一天", eve.first().reason)

        // 放假最後一天 → 花壇→新竹
        val last = WidgetRouteSelector.select(DayType.LAST_DAY_OF_HOLIDAY, favs, defaultWorkday, false, emptyList())
        assertEquals(listOf("花壇 → 新竹"), last.map { it.route.title })
        assertEquals("放假最後一天", last.first().reason)

        // 上班日無規則且無自動學習 → 初始預設 新竹→花壇
        val work = WidgetRouteSelector.select(DayType.WORKDAY, favs, defaultWorkday, false, emptyList())
        assertEquals(listOf("新竹 → 花壇"), work.map { it.route.title })
        assertEquals("上班日預設", work.first().reason)
    }

    @Test fun widgetRulePriorityExplicitThenAlwaysThenCustomWorkdayThenLearned() {
        val learnedWorkday = listOf(RouteUsageEntity(DayType.WORKDAY.name, "1210", "新竹", "1000", "臺北", 5, 1000L))

        // 1. 明確日期類型規則優先於 ALWAYS
        val eve = WidgetRouteSelector.select(
            DayType.EVE_OF_HOLIDAY,
            listOf(taipeiTaichung, hsinchuHuatan),
            defaultWorkday,
            false,
            emptyList(),
            maxRoutes = 2,
        )
        assertEquals(listOf("新竹 → 花壇", "臺北 → 臺中"), eve.map { it.route.title })

        // 2. 上班日未設規則、未自訂上班日預設 → 採用自動學習
        val learned = WidgetRouteSelector.select(
            DayType.WORKDAY,
            listOf(hsinchuHuatan, huatanHsinchu),
            defaultWorkday,
            workdayDefaultCustomized = false,
            learnedForDayType = learnedWorkday,
        )
        assertEquals(listOf("新竹 → 臺北"), learned.map { it.route.title })
        assertTrue(learned.first().reason.contains("自動學習"))

        // 3. 使用者在設定頁明確自訂上班日預設 → 優先於自動學習
        val custom = WidgetRouteSelector.select(
            DayType.WORKDAY,
            listOf(hsinchuHuatan, huatanHsinchu),
            workdayDefault = RouteRef("3300", "臺中", "3360", "彰化"),
            workdayDefaultCustomized = true,
            learnedForDayType = learnedWorkday,
        )
        assertEquals(listOf("臺中 → 彰化"), custom.map { it.route.title })

        // 4. 最愛路線設為「上班日」規則 → 優先於設定頁上班日預設
        val explicitWorkday = FavoriteEntity(9, "1000", "臺北", "1080", "桃園", 0, WidgetRule.WORKDAY.name)
        val explicit = WidgetRouteSelector.select(
            DayType.WORKDAY,
            listOf(hsinchuHuatan, explicitWorkday),
            workdayDefault = RouteRef("3300", "臺中", "3360", "彰化"),
            workdayDefaultCustomized = true,
            learnedForDayType = learnedWorkday,
        )
        assertEquals(listOf("臺北 → 桃園"), explicit.map { it.route.title })
    }

    private fun directOption(trainNo: String, dep: Int, arr: Int): JourneyOption {
        val trip = Trip(trainNo, "區間車", 1, listOf(StopTime("1210", dep, dep), StopTime("3370", arr, arr)))
        return JourneyOption(Journey(listOf(Leg(trip, 0, 1))), 100)
    }

    @Test fun favoriteTrainsPrioritizedBeforeRegularUpcoming() {
        val upcoming = listOf(
            directOption("2153", 1020, 1110),
            directOption("125", 1040, 1120),
            directOption("2213", 1080, 1170),
            directOption("2223", 1120, 1210),
        )
        // 2213 尚未發車且在最愛車次內 → 排第一，其餘補滿 3 班
        val res = WidgetRouteSelector.prioritizeFavoriteTrains(upcoming, setOf("2213"), count = 3)
        assertEquals(listOf("2213", "2153", "125"), res.map { it.journey.legs.first().trip.trainNo })

        // 最愛車次今日未行駛或已開走（不在 upcoming 中）→ 退回原本下一班順序
        val fallback = WidgetRouteSelector.prioritizeFavoriteTrains(upcoming, setOf("9999"), count = 3)
        assertEquals(listOf("2153", "125", "2213"), fallback.map { it.journey.legs.first().trip.trainNo })
    }

    @Test fun favoriteTrainsStoreAndNotRunningTodayStatus() = runTest {
        val store = MemFavoriteTrainStore()
        val mgr = FavoriteTrains(store)
        assertTrue(mgr.toggle("2213", "區間車", "1210", "新竹", "3370", "花壇"))
        assertTrue(mgr.isFavorite("2213", "1210", "3370"))
        assertEquals(setOf("2213"), mgr.trainNosForRoute("1210", "3370"))
        // 同車次重複加入不重複
        mgr.add("2213", "區間車", "1210", "新竹", "3370", "花壇")
        assertEquals(1, mgr.list().size)

        val fav = mgr.list().single()
        val notRunning = FavoriteTrainStatus(fav, option = null, TimetableKind.DAILY, LoadState.READY)
        assertTrue(notRunning.notRunningToday)

        val running = FavoriteTrainStatus(fav, option = directOption("2213", 1080, 1170), TimetableKind.DAILY, LoadState.READY)
        assertFalse(running.notRunningToday)

        assertFalse(mgr.toggle("2213", "區間車", "1210", "新竹", "3370", "花壇"))
        assertTrue(mgr.list().isEmpty())

        // 最愛車次儲存與顯示自動正規化為自強3000
        assertTrue(mgr.toggle("143", "自強(3000)", "1000", "臺北", "3300", "臺中"))
        val emuFav = mgr.list().single()
        assertEquals("自強3000", emuFav.typeName)
        val emuStatus = FavoriteTrainStatus(emuFav, option = null, TimetableKind.DAILY, LoadState.READY)
        assertEquals("自強3000", emuStatus.displayTypeName)
    }

    @Test fun autoLearnerCountsByDayTypeAndClears() = runTest {
        val learner = RouteLearner(MemRouteUsageStore())
        learner.record(DayType.WORKDAY, "1210", "新竹", "1000", "臺北", 100L)
        learner.record(DayType.WORKDAY, "1210", "新竹", "1000", "臺北", 200L)
        learner.record(DayType.WORKDAY, "1210", "新竹", "3300", "臺中", 300L)
        learner.record(DayType.EVE_OF_HOLIDAY, "1210", "新竹", "3370", "花壇", 400L)

        assertEquals("1000", learner.topForDayType(DayType.WORKDAY)?.destId)
        assertEquals(2, learner.topForDayType(DayType.WORKDAY)?.count)
        assertEquals("3370", learner.topForDayType(DayType.EVE_OF_HOLIDAY)?.destId)
        assertNull(learner.topForDayType(DayType.LAST_DAY_OF_HOLIDAY))

        // 同次數時取最近使用者
        learner.record(DayType.WORKDAY, "1210", "新竹", "3300", "臺中", 500L)
        assertEquals("3300", learner.topForDayType(DayType.WORKDAY)?.destId)

        learner.clear()
        assertTrue(learner.all().isEmpty())
        assertNull(learner.topForDayType(DayType.WORKDAY))
    }

    @Test fun midnightWorkerComputesExactDelayToNextMidnight() {
        val zone = ZoneId.of("Asia/Taipei")
        val almostMidnight = ZonedDateTime.of(2026, 12, 18, 23, 59, 55, 0, zone)
        // 目標 00:00:05 → 10 秒 = 10_000 ms
        assertEquals(10_000L, WidgetMidnightWorker.millisUntilNextMidnight(almostMidnight))

        val noon = ZonedDateTime.of(2026, 12, 18, 12, 0, 0, 0, zone)
        assertEquals((12L * 3600 + 5) * 1000, WidgetMidnightWorker.millisUntilNextMidnight(noon))
    }
}

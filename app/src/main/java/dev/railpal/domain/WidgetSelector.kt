package dev.railpal.domain

import dev.railpal.data.JourneyOption
import dev.railpal.data.RouteRef
import dev.railpal.data.db.FavoriteEntity
import dev.railpal.data.db.RouteUsageEntity
import dev.railpal.data.toRoute

/**
 * 最愛路線在桌面 Widget 上的顯示規則。
 */
enum class WidgetRule(val label: String) {
    NONE("不指定"),
    ALWAYS("總是"),
    EVE_OF_HOLIDAY("放假前一天"),
    LAST_DAY_OF_HOLIDAY("放假最後一天"),
    WORKDAY("上班日");

    fun matches(dayType: DayType): Boolean = when (this) {
        NONE -> false
        ALWAYS -> true
        EVE_OF_HOLIDAY -> dayType == DayType.EVE_OF_HOLIDAY
        LAST_DAY_OF_HOLIDAY -> dayType == DayType.LAST_DAY_OF_HOLIDAY
        WORKDAY -> dayType == DayType.WORKDAY
    }

    companion object {
        fun parse(name: String?): WidgetRule = entries.firstOrNull { it.name == name } ?: NONE
    }
}

/** Widget 選出的路線與命中原因（用於在 Widget 上清楚標示，如「放假前一天」「自動學習」）。 */
data class SelectedWidgetRoute(val route: RouteRef, val reason: String)

/**
 * 依當天日期類型（放假前一天／放假最後一天／上班日／放假日）、路線規則、設定頁上班日預設路線與自動學習紀錄，
 * 決定桌面 Widget 要顯示哪些路線。
 *
 * 優先順序：
 * 1. 最愛路線中明確符合今日類型的規則（例如「放假前一天」→ 新竹→花壇），接著規則為「總是」的最愛路線。
 * 2. 若今日為上班日且使用者在設定頁明確指定了上班日預設路線 → 採用該設定路線。
 * 3. 若今日沒有任何明確規則命中 → 採用自動學習紀錄中該日期類型最常查詢的路線。
 * 4. 若仍沒有：上班日退回初始預設路線（新竹→花壇）；其餘類型退回第一條最愛路線或最近查詢歷史。
 */
object WidgetRouteSelector {
    fun select(
        dayType: DayType,
        favorites: List<FavoriteEntity>,
        workdayDefault: RouteRef?,
        workdayDefaultCustomized: Boolean,
        learnedForDayType: List<RouteUsageEntity>,
        fallbackHistory: List<RouteRef> = emptyList(),
        maxRoutes: Int = 2,
    ): List<SelectedWidgetRoute> {
        val result = ArrayList<SelectedWidgetRoute>()
        val seen = HashSet<Pair<String, String>>()
        fun add(r: RouteRef, reason: String) {
            if (result.size >= maxRoutes) return
            if (seen.add(r.originId to r.destId)) result += SelectedWidgetRoute(r, reason)
        }

        // 1a. 明確符合今天日期類型的最愛規則
        favorites.filter {
            val rule = WidgetRule.parse(it.widgetRule)
            rule != WidgetRule.ALWAYS && rule.matches(dayType)
        }.forEach { add(it.toRoute(), dayType.label) }

        // 1b. 規則為「總是」的最愛路線
        favorites.filter { WidgetRule.parse(it.widgetRule) == WidgetRule.ALWAYS }
            .forEach { add(it.toRoute(), WidgetRule.ALWAYS.label) }

        if (result.isNotEmpty()) return result

        // 2. 上班日且使用者有明確指定上班日預設路線
        if (dayType == DayType.WORKDAY && workdayDefaultCustomized && workdayDefault != null) {
            add(workdayDefault, "上班日預設")
            return result
        }

        // 3. 自動學習：該日期類型最常查詢的路線
        learnedForDayType
            .sortedWith(compareByDescending<RouteUsageEntity> { it.count }.thenByDescending { it.lastUsed })
            .firstOrNull()
            ?.let { u ->
                add(RouteRef(u.originId, u.originName, u.destId, u.destName), "自動學習（${dayType.label}）")
                return result
            }

        // 4. 最後備援：上班日用初始預設路線，其餘用最愛路線或最近歷史
        if (dayType == DayType.WORKDAY && workdayDefault != null) {
            add(workdayDefault, "上班日預設")
            return result
        }
        favorites.firstOrNull()?.let { add(it.toRoute(), dayType.label) }
        if (result.isEmpty()) {
            fallbackHistory.firstOrNull()?.let { add(it, dayType.label) }
        }
        return result
    }

    /**
     * 同一路線優先顯示尚未發車的最愛車次，其餘依原本下一班（出發時間先後）補齊至 [count] 班。
     */
    fun prioritizeFavoriteTrains(
        upcoming: List<JourneyOption>,
        favoriteTrainNos: Set<String>,
        count: Int,
    ): List<JourneyOption> {
        if (favoriteTrainNos.isEmpty() || upcoming.isEmpty()) return upcoming.take(count)
        val (favs, others) = upcoming.partition { opt ->
            opt.journey.isDirect && opt.journey.legs.first().trip.trainNo in favoriteTrainNos
        }
        return (favs + others).take(count)
    }
}

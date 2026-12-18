package dev.railpal.data

import dev.railpal.data.db.FavoriteEntity
import dev.railpal.data.db.FavoriteTrainEntity
import dev.railpal.data.db.RouteUsageEntity
import dev.railpal.domain.DayType
import dev.railpal.domain.WidgetRule
import dev.railpal.domain.normalizeTrainTypeName

/** 一條路線（我的最愛卡片、Widget 用）。[favoriteId] 不是最愛時為 null。 */
data class RouteRef(
    val originId: String,
    val originName: String,
    val destId: String,
    val destName: String,
    val favoriteId: Long? = null,
    val widgetRule: WidgetRule = WidgetRule.NONE,
) {
    val title: String get() = "$originName → $destName"
}

fun FavoriteEntity.toRoute() = RouteRef(originId, originName, destId, destName, id, WidgetRule.parse(widgetRule))

/** 我的最愛的儲存介面（Room 的 FavoriteDao 實作；單元測試用記憶體版本）。 */
interface FavoriteStore {
    /** 依 sortOrder 排序。 */
    suspend fun all(): List<FavoriteEntity>
    suspend fun insert(f: FavoriteEntity): Long
    suspend fun deleteById(id: Long)
    suspend fun updateOrder(id: Long, order: Int)
    suspend fun updateRule(id: Long, rule: String)
}

/**
 * 我的最愛（路線）：加入、移出、排序、Widget 規則設定。
 * 新加入的排在最後；排序後 sortOrder 重新編為 0..n-1。
 */
class Favorites(private val store: FavoriteStore) {
    suspend fun list(): List<FavoriteEntity> = store.all()

    suspend fun isFavorite(o: String, d: String): Boolean = store.all().any { it.originId == o && it.destId == d }

    /** 加入；已經在最愛裡就不動。 */
    suspend fun add(o: String, oName: String, d: String, dName: String, widgetRule: WidgetRule = WidgetRule.NONE) {
        val all = store.all()
        if (all.any { it.originId == o && it.destId == d }) return
        store.insert(
            FavoriteEntity(
                originId = o,
                originName = oName,
                destId = d,
                destName = dName,
                sortOrder = (all.maxOfOrNull { it.sortOrder } ?: -1) + 1,
                widgetRule = widgetRule.name,
            ),
        )
    }

    suspend fun setWidgetRule(id: Long, rule: WidgetRule) {
        store.updateRule(id, rule.name)
    }

    suspend fun remove(o: String, d: String) {
        store.all().filter { it.originId == o && it.destId == d }.forEach { store.deleteById(it.id) }
        renumber()
    }

    suspend fun removeById(id: Long) {
        store.deleteById(id)
        renumber()
    }

    /** 加入或移出；回傳之後是否在最愛裡。 */
    suspend fun toggle(o: String, oName: String, d: String, dName: String): Boolean =
        if (isFavorite(o, d)) {
            remove(o, d)
            false
        } else {
            add(o, oName, d, dName)
            true
        }

    /** 拖曳排序：把第 [from] 個移到第 [to] 個位置。 */
    suspend fun move(from: Int, to: Int) {
        val list = store.all().toMutableList()
        if (from !in list.indices || to !in list.indices || from == to) return
        list.add(to, list.removeAt(from))
        list.forEachIndexed { i, f -> if (f.sortOrder != i) store.updateOrder(f.id, i) }
    }

    /** 依畫面上的順序（id 清單）存回去。 */
    suspend fun reorder(ids: List<Long>) {
        val byId = store.all().associateBy { it.id }
        ids.filter { it in byId }.forEachIndexed { i, id -> if (byId.getValue(id).sortOrder != i) store.updateOrder(id, i) }
    }

    private suspend fun renumber() {
        store.all().forEachIndexed { i, f -> if (f.sortOrder != i) store.updateOrder(f.id, i) }
    }
}

/** 最愛車次儲存介面（Room 的 FavoriteTrainDao 實作；單元測試用記憶體版本）。 */
interface FavoriteTrainStore {
    suspend fun all(): List<FavoriteTrainEntity>
    suspend fun insert(f: FavoriteTrainEntity): Long
    suspend fun deleteById(id: Long)
    suspend fun updateOrder(id: Long, order: Int)
}

/** 最愛車次管理（例如 2213 新竹→花壇）。 */
class FavoriteTrains(private val store: FavoriteTrainStore) {
    suspend fun list(): List<FavoriteTrainEntity> = store.all()

    suspend fun isFavorite(trainNo: String, originId: String, destId: String): Boolean =
        store.all().any { it.trainNo == trainNo && it.originId == originId && it.destId == destId }

    suspend fun trainNosForRoute(originId: String, destId: String): Set<String> =
        store.all().filter { it.originId == originId && it.destId == destId }.map { it.trainNo }.toSet()

    suspend fun add(
        trainNo: String,
        typeName: String,
        originId: String,
        originName: String,
        destId: String,
        destName: String,
    ) {
        val all = store.all()
        if (all.any { it.trainNo == trainNo && it.originId == originId && it.destId == destId }) return
        store.insert(
            FavoriteTrainEntity(
                trainNo = trainNo,
                typeName = normalizeTrainTypeName(typeName),
                originId = originId,
                originName = originName,
                destId = destId,
                destName = destName,
                sortOrder = (all.maxOfOrNull { it.sortOrder } ?: -1) + 1,
            ),
        )
    }

    suspend fun remove(trainNo: String, originId: String, destId: String) {
        store.all().filter { it.trainNo == trainNo && it.originId == originId && it.destId == destId }
            .forEach { store.deleteById(it.id) }
        renumber()
    }

    suspend fun removeById(id: Long) {
        store.deleteById(id)
        renumber()
    }

    /** 加入或移除最愛車次；回傳之後是否在最愛車次裡。 */
    suspend fun toggle(
        trainNo: String,
        typeName: String,
        originId: String,
        originName: String,
        destId: String,
        destName: String,
    ): Boolean = if (isFavorite(trainNo, originId, destId)) {
        remove(trainNo, originId, destId)
        false
    } else {
        add(trainNo, typeName, originId, originName, destId, destName)
        true
    }

    private suspend fun renumber() {
        store.all().forEachIndexed { i, f -> if (f.sortOrder != i) store.updateOrder(f.id, i) }
    }
}

/** 自動學習紀錄儲存介面（Room 的 RouteUsageDao 實作；單元測試用記憶體版本）。 */
interface RouteUsageStore {
    suspend fun all(): List<RouteUsageEntity>
    suspend fun forDayType(dayType: String): List<RouteUsageEntity>
    suspend fun find(dayType: String, originId: String, destId: String): RouteUsageEntity?
    suspend fun upsert(e: RouteUsageEntity)
    suspend fun clearAll()
}

/** 依不同日期類型自動學習最常查詢路線。 */
class RouteLearner(private val store: RouteUsageStore) {
    suspend fun record(dayType: DayType, originId: String, originName: String, destId: String, destName: String, nowMs: Long) {
        val existing = store.find(dayType.name, originId, destId)
        store.upsert(
            RouteUsageEntity(
                dayType = dayType.name,
                originId = originId,
                originName = originName,
                destId = destId,
                destName = destName,
                count = (existing?.count ?: 0) + 1,
                lastUsed = nowMs,
            ),
        )
    }

    suspend fun forDayType(dayType: DayType): List<RouteUsageEntity> = store.forDayType(dayType.name)

    suspend fun topForDayType(dayType: DayType): RouteUsageEntity? =
        forDayType(dayType).sortedWith(compareByDescending<RouteUsageEntity> { it.count }.thenByDescending { it.lastUsed }).firstOrNull()

    suspend fun all(): List<RouteUsageEntity> = store.all()

    suspend fun clear() = store.clearAll()
}

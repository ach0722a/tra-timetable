package dev.railpal.data

import dev.railpal.data.db.FavoriteEntity

/** 一條路線（我的最愛卡片、Widget 用）。[favoriteId] 不是最愛時為 null。 */
data class RouteRef(val originId: String, val originName: String, val destId: String, val destName: String, val favoriteId: Long? = null) {
    val title: String get() = "$originName → $destName"
}

fun FavoriteEntity.toRoute() = RouteRef(originId, originName, destId, destName, id)

/** 我的最愛的儲存介面（Room 的 FavoriteDao 實作；單元測試用記憶體版本）。 */
interface FavoriteStore {
    /** 依 sortOrder 排序。 */
    suspend fun all(): List<FavoriteEntity>
    suspend fun insert(f: FavoriteEntity): Long
    suspend fun deleteById(id: Long)
    suspend fun updateOrder(id: Long, order: Int)
}

/**
 * 我的最愛（路線）：加入、移出、排序。
 * 新加入的排在最後；排序後 sortOrder 重新編為 0..n-1。
 */
class Favorites(private val store: FavoriteStore) {
    suspend fun list(): List<FavoriteEntity> = store.all()

    suspend fun isFavorite(o: String, d: String): Boolean = store.all().any { it.originId == o && it.destId == d }

    /** 加入；已經在最愛裡就不動。 */
    suspend fun add(o: String, oName: String, d: String, dName: String) {
        val all = store.all()
        if (all.any { it.originId == o && it.destId == d }) return
        store.insert(FavoriteEntity(originId = o, originName = oName, destId = d, destName = dName, sortOrder = (all.maxOfOrNull { it.sortOrder } ?: -1) + 1))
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

package dev.railpal.data

import dev.railpal.data.db.FavoriteStationEntity

/** 常用車站的儲存介面（Room 的 FavoriteStationDao 實作；單元測試用記憶體版本）。 */
interface FavoriteStationStore {
    /** 依 sortOrder 排序。 */
    suspend fun all(): List<FavoriteStationEntity>
    suspend fun insert(f: FavoriteStationEntity)
    suspend fun delete(stationId: String)
    suspend fun updateOrder(stationId: String, order: Int)
}

/** 常用車站：加入、移除、排序，以及第一次使用時的預設值（新竹、花壇、彰化）。 */
class FavoriteStations(private val store: FavoriteStationStore) {
    companion object {
        /** 預設常用車站：新竹、花壇、彰化。 */
        val DEFAULTS = listOf("1210", "3370", "3360")
    }

    suspend fun ids(): List<String> = store.all().map { it.stationId }

    suspend fun contains(id: String): Boolean = store.all().any { it.stationId == id }

    /** 預設值只在從來沒設定過時寫入（[alreadySeeded] 由呼叫端用設定記錄）。 */
    suspend fun seedDefaults(alreadySeeded: Boolean) {
        if (alreadySeeded) return
        DEFAULTS.forEach { add(it) }
    }

    suspend fun add(id: String) {
        val all = store.all()
        if (all.any { it.stationId == id }) return
        store.insert(FavoriteStationEntity(id, (all.maxOfOrNull { it.sortOrder } ?: -1) + 1))
    }

    suspend fun remove(id: String) {
        store.delete(id)
        store.all().forEachIndexed { i, f -> if (f.sortOrder != i) store.updateOrder(f.stationId, i) }
    }

    /** 長按或點星號：加入或移除；回傳之後是否為常用。 */
    suspend fun toggle(id: String): Boolean = if (contains(id)) {
        remove(id)
        false
    } else {
        add(id)
        true
    }

    /** 依畫面上的順序（站碼清單）存回去。 */
    suspend fun reorder(ids: List<String>) {
        val cur = store.all().associateBy { it.stationId }
        ids.filter { it in cur }.forEachIndexed { i, id -> if (cur.getValue(id).sortOrder != i) store.updateOrder(id, i) }
    }
}

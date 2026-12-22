package dev.railpal.data

import dev.railpal.data.db.TripRecordEntity
import dev.railpal.domain.TripRules
import dev.railpal.domain.TripSource
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

interface TripRecordStore {
    suspend fun find(date: String, trainNo: String): TripRecordEntity?
    suspend fun byId(id: Long): TripRecordEntity?

    /** 含已刪除的。 */
    suspend fun all(): List<TripRecordEntity>
    suspend fun insert(r: TripRecordEntity): Long
    suspend fun update(r: TripRecordEntity)
    suspend fun remove(id: Long)
    suspend fun purgeDeletedBefore(ms: Long)
}

/** 匯入結果（筆數）。 */
data class ImportResult(val added: Int, val updated: Int, val unchanged: Int)

/**
 * 搭車紀錄（只存在手機上）。同一天同一班車只有一筆。
 * 刪除先標記 deletedAt：可以復原，而且車票重新掃描時不會又自動加回來；30 天後才真的清掉。
 */
class TripRecords(private val store: TripRecordStore, private val now: () -> Long = System::currentTimeMillis) {
    private val lock = Mutex()

    private suspend fun put(r: TripRecordEntity): TripRecordEntity =
        if (r.id == 0L) r.copy(id = store.insert(r)) else r.also { store.update(it) }

    /** 回傳真正寫入的紀錄；維持現狀時回傳 null。 */
    suspend fun recordRiding(incoming: TripRecordEntity): TripRecordEntity? = lock.withLock {
        TripRules.mergeRiding(store.find(incoming.date, incoming.trainNo), incoming)?.let { put(it) }
    }

    /** 同一張票的各段；沿用既有的 groupKey，讓轉乘維持同一趟。 */
    suspend fun recordTicket(legs: List<TripRecordEntity>) {
        lock.withLock {
            val key = legs.firstNotNullOfOrNull { store.find(it.date, it.trainNo)?.groupKey }
            for (leg in legs) {
                val incoming = if (key != null) leg.copy(groupKey = key) else leg
                TripRules.mergeTicket(store.find(leg.date, leg.trainNo), incoming)?.let { put(it) }
            }
        }
    }

    /** 按了「不搭了」：拿掉由這張票自動記的紀錄（搭乘中或手動的不動）。復原後重新掃描會再加回來。 */
    suspend fun removeTicketRecords(keys: List<Pair<String, String>>) {
        lock.withLock {
            for ((date, no) in keys) {
                val r = store.find(date, TripRules.normalizeTrainNo(no)) ?: continue
                if (r.sourceType == TripSource.TICKET && r.deletedAt == null) store.remove(r.id)
            }
        }
    }

    /** 手動新增或修改；同一天已有同一班車時回傳 false。 */
    suspend fun save(record: TripRecordEntity): Boolean = lock.withLock {
        val clash = store.find(record.date, record.trainNo)?.takeIf { it.id != record.id }
        if (clash != null && clash.deletedAt == null) return@withLock false
        if (clash != null) store.remove(clash.id)
        val old = if (record.id != 0L) store.byId(record.id) else null
        put(record.copy(updatedAt = now()))
        // 改了日期或車次：留下舊的刪除標記，避免車票又把舊的加回來
        if (old != null && old.sourceType != TripSource.MANUAL && (old.date != record.date || old.trainNo != record.trainNo)) {
            store.insert(old.copy(id = 0, deletedAt = now()))
        }
        true
    }

    suspend fun delete(id: Long) {
        lock.withLock { store.byId(id)?.let { store.update(it.copy(deletedAt = now())) } }
    }

    suspend fun restore(id: Long) {
        lock.withLock { store.byId(id)?.let { store.update(it.copy(deletedAt = null)) } }
    }

    suspend fun importAll(records: List<TripRecordEntity>): ImportResult = lock.withLock {
        var added = 0
        var updated = 0
        var unchanged = 0
        for (r in records) {
            val existing = store.find(r.date, r.trainNo)
            val merged = TripRules.mergeImport(existing, r)
            if (merged != null) put(merged)
            when {
                merged == null -> unchanged++
                existing == null || existing.deletedAt != null -> added++
                else -> updated++
            }
        }
        ImportResult(added, updated, unchanged)
    }

    suspend fun active(): List<TripRecordEntity> = store.all().filter { it.deletedAt == null }

    suspend fun purge() = store.purgeDeletedBefore(now() - KEEP_DELETED_MS)

    companion object {
        const val KEEP_DELETED_MS = 30L * 24 * 3600 * 1000
    }
}

package dev.railpal.data.db

import dev.railpal.data.FavoriteStationStore
import dev.railpal.data.FavoriteStore
import dev.railpal.data.FavoriteTrainStore
import dev.railpal.data.RouteUsageStore
import dev.railpal.data.TripRecordStore
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface TimetableDao {
    @Query("SELECT * FROM stations WHERE sourceId = :source")
    suspend fun stations(source: String): List<StationEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertStations(list: List<StationEntity>)

    @Query("SELECT * FROM trips WHERE sourceId = :source AND date = :date")
    suspend fun trips(source: String, date: String): List<TripEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTrips(list: List<TripEntity>)

    @Query("DELETE FROM trips WHERE sourceId = :source AND date = :date")
    suspend fun deleteTrips(source: String, date: String)

    @Query("SELECT * FROM timetable_meta WHERE sourceId = :source AND date = :date")
    suspend fun meta(source: String, date: String): TimetableMetaEntity?

    @Query("SELECT * FROM timetable_meta ORDER BY fetchedAt DESC LIMIT 1")
    fun latestMeta(): Flow<TimetableMetaEntity?>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMeta(meta: TimetableMetaEntity)

    @Query("DELETE FROM trips WHERE date < :before")
    suspend fun deleteTripsBefore(before: String)

    @Query("DELETE FROM timetable_meta WHERE date < :before")
    suspend fun deleteMetaBefore(before: String)

    @Transaction
    suspend fun replaceDay(source: String, date: String, trips: List<TripEntity>, fetchedAt: Long) {
        deleteTrips(source, date)
        insertTrips(trips)
        insertMeta(TimetableMetaEntity(source, date, fetchedAt, trips.size))
    }

    @Query("SELECT * FROM fares WHERE sourceId = :source AND originId = :o AND destId = :d")
    suspend fun fare(source: String, o: String, d: String): FareEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertFare(f: FareEntity)
}

@Dao
interface HistoryDao {
    @Query("SELECT * FROM history ORDER BY pinned DESC, lastUsed DESC")
    fun observeAll(): Flow<List<HistoryEntity>>

    @Query("SELECT * FROM history WHERE pinned = 1 ORDER BY lastUsed DESC")
    suspend fun pinned(): List<HistoryEntity>

    @Query("SELECT * FROM history ORDER BY pinned DESC, lastUsed DESC LIMIT :limit")
    suspend fun top(limit: Int): List<HistoryEntity>

    @Query("SELECT * FROM history WHERE originId = :o AND destId = :d")
    suspend fun find(o: String, d: String): HistoryEntity?

    /** 某出發站最近一次查詢紀錄（冷啟動依位置自動帶出目的地用）。 */
    @Query("SELECT * FROM history WHERE originId = :originId ORDER BY lastUsed DESC LIMIT 1")
    suspend fun lastFromOrigin(originId: String): HistoryEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(h: HistoryEntity)

    @Query("UPDATE history SET pinned = :pinned WHERE id = :id")
    suspend fun setPinned(id: Long, pinned: Boolean)

    @Query("DELETE FROM history WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM history")
    suspend fun deleteAll()

    @Query("SELECT COUNT(*) FROM history WHERE pinned = 0")
    suspend fun unpinnedCount(): Int

    /** 只刪未釘選的最舊紀錄，保留最近 [keep] 筆。 */
    @Query(
        "DELETE FROM history WHERE pinned = 0 AND id NOT IN " +
            "(SELECT id FROM history WHERE pinned = 0 ORDER BY lastUsed DESC LIMIT :keep)",
    )
    suspend fun trimUnpinned(keep: Int)

    @Transaction
    suspend fun record(originId: String, originName: String, destId: String, destName: String, now: Long, keep: Int) {
        val existing = find(originId, destId)
        upsert(
            existing?.copy(
                originName = originName,
                destName = destName,
                lastUsed = now,
                useCount = existing.useCount + 1,
            ) ?: HistoryEntity(originId = originId, originName = originName, destId = destId, destName = destName, lastUsed = now),
        )
        trimUnpinned(keep)
    }
}

@Dao
interface FavoriteDao : FavoriteStore {
    @Query("SELECT * FROM favorites ORDER BY sortOrder, id")
    fun observeAll(): Flow<List<FavoriteEntity>>

    @Query("SELECT * FROM favorites ORDER BY sortOrder, id")
    override suspend fun all(): List<FavoriteEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    override suspend fun insert(f: FavoriteEntity): Long

    @Query("DELETE FROM favorites WHERE id = :id")
    override suspend fun deleteById(id: Long)

    @Query("UPDATE favorites SET sortOrder = :order WHERE id = :id")
    override suspend fun updateOrder(id: Long, order: Int)

    @Query("UPDATE favorites SET widgetRule = :rule WHERE id = :id")
    override suspend fun updateRule(id: Long, rule: String)
}

@Dao
interface FavoriteStationDao : FavoriteStationStore {
    @Query("SELECT * FROM favorite_stations ORDER BY sortOrder, stationId")
    fun observeAll(): Flow<List<FavoriteStationEntity>>

    @Query("SELECT * FROM favorite_stations ORDER BY sortOrder, stationId")
    override suspend fun all(): List<FavoriteStationEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    override suspend fun insert(f: FavoriteStationEntity)

    @Query("DELETE FROM favorite_stations WHERE stationId = :stationId")
    override suspend fun delete(stationId: String)

    @Query("UPDATE favorite_stations SET sortOrder = :order WHERE stationId = :stationId")
    override suspend fun updateOrder(stationId: String, order: Int)
}

@Dao
interface FavoriteTrainDao : FavoriteTrainStore {
    @Query("SELECT * FROM favorite_trains ORDER BY sortOrder, id")
    fun observeAll(): Flow<List<FavoriteTrainEntity>>

    @Query("SELECT * FROM favorite_trains ORDER BY sortOrder, id")
    override suspend fun all(): List<FavoriteTrainEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    override suspend fun insert(f: FavoriteTrainEntity): Long

    @Query("DELETE FROM favorite_trains WHERE id = :id")
    override suspend fun deleteById(id: Long)

    @Query("UPDATE favorite_trains SET sortOrder = :order WHERE id = :id")
    override suspend fun updateOrder(id: Long, order: Int)
}

@Dao
interface RouteUsageDao : RouteUsageStore {
    @Query("SELECT * FROM route_usage ORDER BY count DESC, lastUsed DESC")
    fun observeAll(): Flow<List<RouteUsageEntity>>

    @Query("SELECT * FROM route_usage ORDER BY count DESC, lastUsed DESC")
    override suspend fun all(): List<RouteUsageEntity>

    @Query("SELECT * FROM route_usage WHERE dayType = :dayType ORDER BY count DESC, lastUsed DESC")
    override suspend fun forDayType(dayType: String): List<RouteUsageEntity>

    @Query("SELECT * FROM route_usage WHERE dayType = :dayType AND originId = :originId AND destId = :destId")
    override suspend fun find(dayType: String, originId: String, destId: String): RouteUsageEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    override suspend fun upsert(e: RouteUsageEntity)

    @Query("DELETE FROM route_usage")
    override suspend fun clearAll()
}

@Dao
interface TripRecordDao : TripRecordStore {
    @Query("SELECT * FROM trip_records WHERE deletedAt IS NULL ORDER BY date DESC, departMin DESC")
    fun observeActive(): Flow<List<TripRecordEntity>>

    @Query("SELECT * FROM trip_records WHERE date = :date AND trainNo = :trainNo")
    override suspend fun find(date: String, trainNo: String): TripRecordEntity?

    @Query("SELECT * FROM trip_records WHERE id = :id")
    override suspend fun byId(id: Long): TripRecordEntity?

    @Query("SELECT * FROM trip_records")
    override suspend fun all(): List<TripRecordEntity>

    @Insert
    override suspend fun insert(r: TripRecordEntity): Long

    @Update
    override suspend fun update(r: TripRecordEntity)

    @Query("DELETE FROM trip_records WHERE id = :id")
    override suspend fun remove(id: Long)

    @Query("DELETE FROM trip_records WHERE deletedAt IS NOT NULL AND deletedAt < :ms")
    override suspend fun purgeDeletedBefore(ms: Long)
}

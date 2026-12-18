package dev.railpal.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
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

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(h: HistoryEntity)

    @Query("UPDATE history SET pinned = :pinned WHERE id = :id")
    suspend fun setPinned(id: Long, pinned: Boolean)

    @Query("DELETE FROM history WHERE id = :id")
    suspend fun delete(id: Long)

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

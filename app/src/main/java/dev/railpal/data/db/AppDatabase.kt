package dev.railpal.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [StationEntity::class, TripEntity::class, TimetableMetaEntity::class, FareEntity::class, HistoryEntity::class, FavoriteEntity::class, FavoriteStationEntity::class],
    version = 4,
    exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun timetable(): TimetableDao
    abstract fun history(): HistoryDao
    abstract fun favorites(): FavoriteDao
    abstract fun favoriteStations(): FavoriteStationDao

    companion object {
        @Volatile private var instance: AppDatabase? = null

        fun get(context: Context): AppDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context.applicationContext, AppDatabase::class.java, "railpal.db")
                .addMigrations(MIGRATION_3_4)
                .fallbackToDestructiveMigration(true)
                .build().also { instance = it }
        }
    }
}

/**
 * v3 → v4：新增「我的最愛」資料表，把原本釘選的常用路線（history.pinned = 1）搬過去，
 * 順序與原本首頁一樣（最近使用的在前）；新增「常用車站」資料表（預設值由 App 第一次啟動時寫入）。
 * 搜尋歷史、時刻表快取、票價快取都不動，主人手機上的資料都保留。
 */
val MIGRATION_3_4_SQL: List<String> = listOf(
    "CREATE TABLE IF NOT EXISTS `favorites` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `originId` TEXT NOT NULL, " +
        "`originName` TEXT NOT NULL, `destId` TEXT NOT NULL, `destName` TEXT NOT NULL, `sortOrder` INTEGER NOT NULL)",
    "CREATE UNIQUE INDEX IF NOT EXISTS `index_favorites_originId_destId` ON `favorites` (`originId`, `destId`)",
    "INSERT OR IGNORE INTO favorites (originId, originName, destId, destName, sortOrder) " +
        "SELECT h.originId, h.originName, h.destId, h.destName, " +
        "(SELECT COUNT(*) FROM history h2 WHERE h2.pinned = 1 AND (h2.lastUsed > h.lastUsed OR (h2.lastUsed = h.lastUsed AND h2.id < h.id))) " +
        "FROM history h WHERE h.pinned = 1 ORDER BY h.lastUsed DESC, h.id",
    "CREATE TABLE IF NOT EXISTS `favorite_stations` (`stationId` TEXT NOT NULL, `sortOrder` INTEGER NOT NULL, PRIMARY KEY(`stationId`))",
)

val MIGRATION_3_4 = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        MIGRATION_3_4_SQL.forEach { db.execSQL(it) }
    }
}

package dev.railpal.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        StationEntity::class,
        TripEntity::class,
        TimetableMetaEntity::class,
        FareEntity::class,
        HistoryEntity::class,
        FavoriteEntity::class,
        FavoriteStationEntity::class,
        FavoriteTrainEntity::class,
        RouteUsageEntity::class,
        TripRecordEntity::class,
    ],
    version = 7,
    exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun timetable(): TimetableDao
    abstract fun history(): HistoryDao
    abstract fun favorites(): FavoriteDao
    abstract fun favoriteStations(): FavoriteStationDao
    abstract fun favoriteTrains(): FavoriteTrainDao
    abstract fun routeUsage(): RouteUsageDao
    abstract fun tripRecords(): TripRecordDao

    companion object {
        @Volatile private var instance: AppDatabase? = null

        fun get(context: Context): AppDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context.applicationContext, AppDatabase::class.java, "railpal.db")
                .addMigrations(MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7)
                // 只有很早期的 v1、v2 才清空重建；其他版本缺遷移時寧可報錯，也不能把搭車紀錄清掉
                .fallbackToDestructiveMigrationFrom(true, 1, 2)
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

/**
 * v4 → v5：
 * - favorites 新增 widgetRule 欄位（預設 'NONE'；既有的 新竹→花壇 設為 EVE_OF_HOLIDAY、花壇→新竹 設為 LAST_DAY_OF_HOLIDAY）
 * - 新增 favorite_trains（最愛車次）
 * - 新增 route_usage（依日期類型自動學習最常查詢路線）
 */
val MIGRATION_4_5_SQL: List<String> = listOf(
    "ALTER TABLE `favorites` ADD COLUMN `widgetRule` TEXT NOT NULL DEFAULT 'NONE'",
    "UPDATE `favorites` SET `widgetRule` = 'EVE_OF_HOLIDAY' WHERE `originId` = '1210' AND `destId` = '3370' AND `widgetRule` = 'NONE'",
    "UPDATE `favorites` SET `widgetRule` = 'LAST_DAY_OF_HOLIDAY' WHERE `originId` = '3370' AND `destId` = '1210' AND `widgetRule` = 'NONE'",
    "CREATE TABLE IF NOT EXISTS `favorite_trains` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `trainNo` TEXT NOT NULL, " +
        "`typeName` TEXT NOT NULL, `originId` TEXT NOT NULL, `originName` TEXT NOT NULL, `destId` TEXT NOT NULL, `destName` TEXT NOT NULL, `sortOrder` INTEGER NOT NULL)",
    "CREATE UNIQUE INDEX IF NOT EXISTS `index_favorite_trains_trainNo_originId_destId` ON `favorite_trains` (`trainNo`, `originId`, `destId`)",
    "CREATE TABLE IF NOT EXISTS `route_usage` (`dayType` TEXT NOT NULL, `originId` TEXT NOT NULL, `originName` TEXT NOT NULL, " +
        "`destId` TEXT NOT NULL, `destName` TEXT NOT NULL, `count` INTEGER NOT NULL, `lastUsed` INTEGER NOT NULL, PRIMARY KEY(`dayType`, `originId`, `destId`))",
)

val MIGRATION_4_5 = object : Migration(4, 5) {
    override fun migrate(db: SupportSQLiteDatabase) {
        MIGRATION_4_5_SQL.forEach { db.execSQL(it) }
    }
}

/**
 * v5 → v6：正規化既有時刻表快取（trips）與最愛車次（favorite_trains）的車種名稱：
 * - 將舊版的「自強(3000)」「新自強」統一為「自強3000」
 * - 將「普悠瑪(普悠瑪)」「自強(普悠瑪)」統一為「普悠瑪」，「太魯閣(太魯閣)」統一為「太魯閣」
 * 一般自強、莒光、區間、區間快及所有最愛與歷史紀錄皆完整保留。
 */
val MIGRATION_5_6_SQL: List<String> = listOf(
    "UPDATE `trips` SET `typeName` = '自強3000' WHERE `typeName` LIKE '%3000%' OR `typeName` LIKE '%新自強%'",
    "UPDATE `trips` SET `typeName` = '普悠瑪' WHERE `typeName` LIKE '%普悠瑪%'",
    "UPDATE `trips` SET `typeName` = '太魯閣' WHERE `typeName` LIKE '%太魯閣%'",
    "UPDATE `favorite_trains` SET `typeName` = '自強3000' WHERE `typeName` LIKE '%3000%' OR `typeName` LIKE '%新自強%'",
    "UPDATE `favorite_trains` SET `typeName` = '普悠瑪' WHERE `typeName` LIKE '%普悠瑪%'",
    "UPDATE `favorite_trains` SET `typeName` = '太魯閣' WHERE `typeName` LIKE '%太魯閣%'",
)

val MIGRATION_5_6 = object : Migration(5, 6) {
    override fun migrate(db: SupportSQLiteDatabase) {
        MIGRATION_5_6_SQL.forEach { db.execSQL(it) }
    }
}

/** v6 → v7：新增搭車紀錄（trip_records）；其他資料表完全不動。 */
val MIGRATION_6_7_SQL: List<String> = listOf(
    "CREATE TABLE IF NOT EXISTS `trip_records` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `date` TEXT NOT NULL, " +
        "`trainNo` TEXT NOT NULL, `typeName` TEXT NOT NULL, `originId` TEXT NOT NULL, `originName` TEXT NOT NULL, " +
        "`destId` TEXT NOT NULL, `destName` TEXT NOT NULL, `departMin` INTEGER NOT NULL, `arriveMin` INTEGER NOT NULL, " +
        "`delayMin` INTEGER, `seat` TEXT, `source` TEXT NOT NULL, `status` TEXT NOT NULL, `groupKey` TEXT, " +
        "`createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, `deletedAt` INTEGER)",
    "CREATE UNIQUE INDEX IF NOT EXISTS `index_trip_records_date_trainNo` ON `trip_records` (`date`, `trainNo`)",
)

val MIGRATION_6_7 = object : Migration(6, 7) {
    override fun migrate(db: SupportSQLiteDatabase) {
        MIGRATION_6_7_SQL.forEach { db.execSQL(it) }
    }
}

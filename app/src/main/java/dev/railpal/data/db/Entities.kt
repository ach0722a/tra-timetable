package dev.railpal.data.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import dev.railpal.domain.Station
import dev.railpal.domain.StopTime
import dev.railpal.domain.Trip
import dev.railpal.domain.TripSource
import dev.railpal.domain.TripStatus
import dev.railpal.domain.normalizeTrainTypeName
import java.time.LocalDate
import java.time.LocalDateTime

@Entity(tableName = "stations", primaryKeys = ["sourceId", "id"])
data class StationEntity(
    val sourceId: String,
    val id: String,
    val name: String,
    val nameEn: String,
    val lat: Double?,
    val lon: Double?,
) {
    fun toStation() = Station(id, name, nameEn, lat, lon)

    companion object {
        fun from(sourceId: String, s: Station) = StationEntity(sourceId, s.id, s.name, s.nameEn, s.lat, s.lon)
    }
}

@Entity(tableName = "trips", primaryKeys = ["sourceId", "date", "trainNo"])
data class TripEntity(
    val sourceId: String,
    val date: String,
    val trainNo: String,
    val typeName: String,
    val direction: Int,
    val note: String,
    /** "stationId,arr,dep;stationId,arr,dep;..." */
    val stops: String,
) {
    fun toTrip() = Trip(
        trainNo = trainNo,
        typeName = normalizeTrainTypeName(typeName),
        direction = direction,
        stops = decodeStops(stops),
        note = note,
    )

    companion object {
        fun from(sourceId: String, date: String, t: Trip) = TripEntity(
            sourceId, date, t.trainNo, t.typeName, t.direction, t.note, encodeStops(t.stops),
        )

        fun encodeStops(stops: List<StopTime>): String =
            stops.joinToString(";") { "${it.stationId},${it.arrival},${it.departure}" }

        fun decodeStops(text: String): List<StopTime> =
            if (text.isEmpty()) emptyList() else text.split(';').map {
                val p = it.split(',')
                StopTime(p[0], p[1].toInt(), p[2].toInt())
            }
    }
}

@Entity(tableName = "timetable_meta", primaryKeys = ["sourceId", "date"])
data class TimetableMetaEntity(
    val sourceId: String,
    val date: String,
    val fetchedAt: Long,
    val tripCount: Int,
)

@Entity(tableName = "fares", primaryKeys = ["sourceId", "originId", "destId"])
data class FareEntity(
    val sourceId: String,
    val originId: String,
    val destId: String,
    val express: Int?,
    val chukuang: Int?,
    val local: Int?,
    val fetchedAt: Long,
)

@Entity(
    tableName = "history",
    indices = [Index(value = ["originId", "destId"], unique = true)],
)
data class HistoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val originId: String,
    val originName: String,
    val destId: String,
    val destName: String,
    val pinned: Boolean = false,
    val lastUsed: Long,
    val useCount: Int = 1,
)

/** 我的最愛（路線），依 [sortOrder] 排序。v4 起取代 history.pinned（由 MIGRATION_3_4 搬移）；v5 新增 widgetRule。 */
@Entity(tableName = "favorites", indices = [Index(value = ["originId", "destId"], unique = true)])
data class FavoriteEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val originId: String,
    val originName: String,
    val destId: String,
    val destName: String,
    val sortOrder: Int,
    val widgetRule: String = "NONE",
)

/** 常用車站（選站畫面「★ 常用」分類），依 [sortOrder] 排序。v4 新增。 */
@Entity(tableName = "favorite_stations")
data class FavoriteStationEntity(
    @PrimaryKey val stationId: String,
    val sortOrder: Int,
)

/** 最愛車次（例如 2213 新竹→花壇），依 [sortOrder] 排序。v5 新增。 */
@Entity(
    tableName = "favorite_trains",
    indices = [Index(value = ["trainNo", "originId", "destId"], unique = true)],
)
data class FavoriteTrainEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val trainNo: String,
    val typeName: String,
    val originId: String,
    val originName: String,
    val destId: String,
    val destName: String,
    val sortOrder: Int,
)

/** 自動學習紀錄：依日期類型（[dayType]）累計各路線查詢次數，無明確規則時由 Widget 自動採用。v5 新增。 */
@Entity(tableName = "route_usage", primaryKeys = ["dayType", "originId", "destId"])
data class RouteUsageEntity(
    val dayType: String,
    val originId: String,
    val originName: String,
    val destId: String,
    val destName: String,
    val count: Int,
    val lastUsed: Long,
)

/**
 * 搭車紀錄的一段（轉乘時多段組成一趟）。只存在手機上；不存訂票代碼、不存座標。v7 新增。
 * [date] 是上車那天；時刻是從那天 00:00 起算的分鐘數，跨午夜抵達會超過 1440。
 */
@Entity(tableName = "trip_records", indices = [Index(value = ["date", "trainNo"], unique = true)])
data class TripRecordEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val date: String,
    val trainNo: String,
    val typeName: String,
    val originId: String,
    val originName: String,
    val destId: String,
    val destName: String,
    val departMin: Int,
    val arriveMin: Int,
    /** 最後一次拿到的即時誤點；沒有資料是 null，不是 0。 */
    val delayMin: Int? = null,
    val seat: String? = null,
    /** [TripSource] 的名稱。 */
    val source: String,
    /** [TripStatus] 的名稱。 */
    val status: String,
    /** 同一張車票的各段共用的隨機識別碼（與訂票代碼無關）。 */
    val groupKey: String? = null,
    val createdAt: Long,
    val updatedAt: Long,
    /** 已刪除的時間（可復原）。 */
    val deletedAt: Long? = null,
) {
    val sourceType: TripSource get() = TripSource.parse(source)
    val isPending: Boolean get() = status == TripStatus.PENDING.name
    val displayType: String get() = normalizeTrainTypeName(typeName)
    val localDate: LocalDate get() = LocalDate.parse(date)
    val departAt: LocalDateTime get() = localDate.atStartOfDay().plusMinutes(departMin.toLong())
    val arriveAt: LocalDateTime get() = localDate.atStartOfDay().plusMinutes(arriveMin.toLong())
}

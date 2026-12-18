package dev.railpal.data.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import dev.railpal.domain.Station
import dev.railpal.domain.StopTime
import dev.railpal.domain.Trip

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
        typeName = typeName,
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

/** 我的最愛（路線），依 [sortOrder] 排序。v4 起取代 history.pinned（由 MIGRATION_3_4 搬移）。 */
@Entity(tableName = "favorites", indices = [Index(value = ["originId", "destId"], unique = true)])
data class FavoriteEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val originId: String,
    val originName: String,
    val destId: String,
    val destName: String,
    val sortOrder: Int,
)

/** 常用車站（選站畫面「★ 常用」分類），依 [sortOrder] 排序。v4 新增。 */
@Entity(tableName = "favorite_stations")
data class FavoriteStationEntity(
    @PrimaryKey val stationId: String,
    val sortOrder: Int,
)

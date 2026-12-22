package dev.railpal.domain

import dev.railpal.data.db.TripRecordEntity
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.time.LocalDate

/** 搭車紀錄備份檔（JSON）。沒有訂票代碼、沒有座標。 */
object TripBackup {
    const val FORMAT = "tra-trip-history"
    const val VERSION = 1

    class InvalidBackup(message: String) : Exception(message)

    /** [skipped]：檔案裡看不懂的筆數。 */
    data class Parsed(val records: List<TripRecordEntity>, val skipped: Int)

    @Serializable
    private data class FileDto(
        val format: String = "",
        val version: Int = 0,
        @SerialName("exported_on") val exportedOn: String = "",
        val trips: List<LegDto> = emptyList(),
    )

    @Serializable
    private data class LegDto(
        val date: String = "",
        @SerialName("train_type") val trainType: String = "",
        @SerialName("train_no") val trainNo: String = "",
        val from: String = "",
        @SerialName("from_id") val fromId: String = "",
        val to: String = "",
        @SerialName("to_id") val toId: String = "",
        val depart: String = "",
        val arrive: String = "",
        @SerialName("delay_minutes") val delayMinutes: Int? = null,
        val seat: String? = null,
        val source: String = "",
        val status: String = "",
        val group: String? = null,
    )

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = true
    }

    fun encode(records: List<TripRecordEntity>, today: LocalDate): String = json.encodeToString(
        FileDto(
            format = FORMAT,
            version = VERSION,
            exportedOn = today.toString(),
            trips = records.filter { it.deletedAt == null }.sortedBy { it.departAt }.map {
                LegDto(
                    date = it.date, trainType = it.typeName, trainNo = it.trainNo,
                    from = it.originName, fromId = it.originId, to = it.destName, toId = it.destId,
                    depart = TimeParser.format(it.departMin), arrive = TimeParser.format(it.arriveMin),
                    delayMinutes = it.delayMin, seat = it.seat, source = it.source, status = it.status, group = it.groupKey,
                )
            },
        ),
    )

    fun decode(text: String, nowMs: Long): Parsed {
        val dto = runCatching { json.decodeFromString<FileDto>(text.removePrefix("﻿")) }.getOrNull()
        if (dto == null || dto.format != FORMAT) throw InvalidBackup("這不是搭車紀錄的備份檔")
        if (dto.version > VERSION) throw InvalidBackup("這個備份來自較新的版本，請先更新 App")
        val records = dto.trips.mapNotNull { leg -> runCatching { toRecord(leg, nowMs) }.getOrNull() }
        return Parsed(records, dto.trips.size - records.size)
    }

    private fun toRecord(d: LegDto, nowMs: Long): TripRecordEntity {
        val date = LocalDate.parse(d.date.trim())
        require(date.year in 2000..2100)
        val no = d.trainNo.trim()
        require(no.length in 1..6 && no.all { it in '0'..'9' || it in 'A'..'Z' || it in 'a'..'z' })
        val from = d.from.trim().take(20)
        val to = d.to.trim().take(20)
        require(from.isNotEmpty() && to.isNotEmpty() && from != to)
        val dep = TimeParser.parseHm(d.depart)
        var arr = TimeParser.parseHm(d.arrive)
        require(dep < 1440 && arr < 1440)
        if (arr <= dep) arr += 1440
        return TripRecordEntity(
            date = date.toString(),
            trainNo = TripRules.normalizeTrainNo(no),
            typeName = normalizeTrainTypeName(d.trainType.take(20)),
            originId = d.fromId.trim().take(10),
            originName = from,
            destId = d.toId.trim().take(10),
            destName = to,
            departMin = dep,
            arriveMin = arr,
            delayMin = d.delayMinutes?.takeIf { it in 0..1440 },
            seat = d.seat?.trim()?.take(40)?.ifEmpty { null },
            source = TripSource.parse(d.source).name,
            status = TripStatus.parse(d.status).name,
            groupKey = d.group?.take(40)?.ifEmpty { null },
            createdAt = nowMs,
            updatedAt = nowMs,
        )
    }
}

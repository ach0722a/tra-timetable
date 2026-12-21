package dev.railpal.data

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dev.railpal.domain.CalendarTripResolver
import dev.railpal.domain.PendingBooking
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.time.LocalDate

private val Context.calendarBookingStore by preferencesDataStore(name = "calendar_booking_selections")

/**
 * 行事曆訂票車次綁定（訂票代碼 → 車次）與待訂票（7 天過期）的本機持久化介面。
 * 所有資料僅存放於手機本機，絕不上傳也不記錄 log。
 */
interface CalendarBookingSelectionStore {
    suspend fun all(): Map<String, String>
    suspend fun get(bookingCode: String): String?
    suspend fun save(bookingCode: String, trainNo: String)
    suspend fun remove(bookingCode: String)
    suspend fun validPendingBookings(nowMs: Long = System.currentTimeMillis()): List<PendingBooking>
    suspend fun recordPendingBooking(
        rideDate: LocalDate,
        originId: String,
        destId: String,
        trainNo: String,
        nowMs: Long = System.currentTimeMillis(),
    )
    suspend fun removePendingForRouteDate(rideDate: LocalDate, originId: String, destId: String)
}

class CalendarBookingStore(private val context: Context) : CalendarBookingSelectionStore {
    private val json = Json { ignoreUnknownKeys = true }
    private val pendingKey = stringPreferencesKey("pending_bookings_json")
    private val hiddenKey = stringSetPreferencesKey("hidden_tickets")

    /** 已隱藏（退票或不搭了）的車票鍵集合（`HiddenTickets.key`）。 */
    val hiddenTicketsFlow: Flow<Set<String>> = context.calendarBookingStore.data.map { it[hiddenKey].orEmpty() }

    suspend fun hiddenTickets(): Set<String> = hiddenTicketsFlow.first()

    suspend fun hideTicket(key: String) {
        if (key.isBlank()) return
        context.calendarBookingStore.edit { it[hiddenKey] = it[hiddenKey].orEmpty() + key }
    }

    suspend fun unhideTicket(key: String) {
        context.calendarBookingStore.edit { prefs ->
            val remaining = prefs[hiddenKey].orEmpty() - key
            if (remaining.isEmpty()) prefs.remove(hiddenKey) else prefs[hiddenKey] = remaining
        }
    }

    suspend fun clearHiddenTickets() {
        context.calendarBookingStore.edit { it.remove(hiddenKey) }
    }

    /** 以 [keep] 取代隱藏集合（只在內容變少時才寫入）。 */
    suspend fun retainHiddenTickets(keep: Set<String>) {
        context.calendarBookingStore.edit { prefs ->
            val current = prefs[hiddenKey].orEmpty()
            val next = current.intersect(keep)
            if (next.size != current.size) {
                if (next.isEmpty()) prefs.remove(hiddenKey) else prefs[hiddenKey] = next
            }
        }
    }

    private fun keyFor(bookingCode: String) = stringPreferencesKey(PREFIX + bookingCode.trim())

    val selectionsFlow: Flow<Map<String, String>> = context.calendarBookingStore.data.map { prefs ->
        buildMap {
            prefs.asMap().forEach { (k, v) ->
                val name = k.name
                val trainNo = v as? String
                if (name.startsWith(PREFIX) && !trainNo.isNullOrBlank()) {
                    put(name.removePrefix(PREFIX), trainNo)
                }
            }
        }
    }

    override suspend fun all(): Map<String, String> = selectionsFlow.first()

    override suspend fun get(bookingCode: String): String? =
        context.calendarBookingStore.data.first()[keyFor(bookingCode)]

    override suspend fun save(bookingCode: String, trainNo: String) {
        val code = bookingCode.trim()
        val no = trainNo.trim()
        if (code.isEmpty() || no.isEmpty()) return
        context.calendarBookingStore.edit { it[keyFor(code)] = no }
    }

    override suspend fun remove(bookingCode: String) {
        val code = bookingCode.trim()
        if (code.isEmpty()) return
        context.calendarBookingStore.edit { it.remove(keyFor(code)) }
    }

    private fun decodePending(raw: String?): List<PendingBooking> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching { json.decodeFromString<List<PendingBooking>>(raw) }.getOrDefault(emptyList())
    }

    override suspend fun validPendingBookings(nowMs: Long): List<PendingBooking> {
        val raw = context.calendarBookingStore.data.first()[pendingKey]
        val list = decodePending(raw)
        val valid = CalendarTripResolver.pruneExpiredPending(list, nowMs)
        if (valid.size != list.size) {
            context.calendarBookingStore.edit { prefs ->
                if (valid.isEmpty()) prefs.remove(pendingKey)
                else prefs[pendingKey] = json.encodeToString(valid)
            }
        }
        return valid
    }

    override suspend fun recordPendingBooking(
        rideDate: LocalDate,
        originId: String,
        destId: String,
        trainNo: String,
        nowMs: Long,
    ) {
        val cleanNo = trainNo.trim()
        if (cleanNo.isEmpty() || originId.isBlank() || destId.isBlank() || originId == destId) return
        val incoming = PendingBooking.of(rideDate, originId, destId, cleanNo, nowMs)
        context.calendarBookingStore.edit { prefs ->
            val current = decodePending(prefs[pendingKey])
            val updated = CalendarTripResolver.upsertPending(current, incoming, nowMs)
            prefs[pendingKey] = json.encodeToString(updated)
        }
    }

    override suspend fun removePendingForRouteDate(rideDate: LocalDate, originId: String, destId: String) {
        val dateStr = rideDate.toString()
        context.calendarBookingStore.edit { prefs ->
            val current = decodePending(prefs[pendingKey])
            val remaining = current.filterNot {
                it.rideDate == dateStr && it.originId == originId && it.destId == destId
            }
            if (remaining.size != current.size) {
                if (remaining.isEmpty()) prefs.remove(pendingKey)
                else prefs[pendingKey] = json.encodeToString(remaining)
            }
        }
    }

    companion object {
        private const val PREFIX = "code_"
    }
}

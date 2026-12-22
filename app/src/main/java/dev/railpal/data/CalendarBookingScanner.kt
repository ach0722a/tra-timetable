package dev.railpal.data

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract
import androidx.core.content.ContextCompat
import dev.railpal.domain.RawCalendarEvent
import dev.railpal.domain.TraBookingV1Parser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.ZoneId

/**
 * 本機行事曆只讀掃描器（CalendarContract.Instances）：
 * - 已付款訂票（`TRA_BOOKING_V1`）：掃描前 1 天（涵蓋跨夜行程）至未來 14 天，僅讀取含 `TRA_BOOKING_V1` 標記的說明。
 * - 付款提醒備援（`台鐵付款提醒`）：掃描今天前 1 天至未來 60 天，僅讀取含前綴的標題。
 * - 所有事件僅在記憶體中過濾與解析，絕不上傳、絕不儲存非訂票行程、絕不寫入 logcat。
 */
object CalendarBookingScanner {
    const val LOOKBACK_DAYS = 1L
    const val PAID_BOOKING_LOOKAHEAD_DAYS = 14L
    const val LOOKAHEAD_DAYS = 60L

    /** 自動記錄搭車時往前找的天數（App 幾天沒執行也補得到）。 */
    const val TRIP_RECORD_LOOKBACK_DAYS = 7L

    fun hasCalendarPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) ==
            PackageManager.PERMISSION_GRANTED

    /**
     * 讀取 [today - 1 天, today + 14 天] 內說明含 `TRA_BOOKING_V1` 標記的事件內容（僅在記憶體解析，其他事件一律忽略）。
     */
    suspend fun scanPaidBookingDescriptions(
        context: Context,
        today: LocalDate = TraRepository.now().toLocalDate(),
        zone: ZoneId = TraRepository.zone,
        lookbackDays: Long = LOOKBACK_DAYS,
    ): List<String> = withContext(Dispatchers.IO) {
        if (!hasCalendarPermission(context)) return@withContext emptyList()
        val startMs = today.minusDays(lookbackDays).atStartOfDay(zone).toInstant().toEpochMilli()
        val endMs = today.plusDays(PAID_BOOKING_LOOKAHEAD_DAYS + 1).atStartOfDay(zone).toInstant().toEpochMilli() - 1L

        val uriBuilder = CalendarContract.Instances.CONTENT_URI.buildUpon()
        ContentUris.appendId(uriBuilder, startMs)
        ContentUris.appendId(uriBuilder, endMs)

        val projection = arrayOf(CalendarContract.Instances.DESCRIPTION)

        val out = ArrayList<String>()
        runCatching {
            context.contentResolver.query(
                uriBuilder.build(),
                projection,
                null,
                null,
                "${CalendarContract.Instances.BEGIN} ASC",
            )?.use { cursor ->
                val descCol = cursor.getColumnIndex(CalendarContract.Instances.DESCRIPTION)
                if (descCol < 0) return@use
                while (cursor.moveToNext()) {
                    val desc = cursor.getString(descCol) ?: continue
                    if (!desc.contains(TraBookingV1Parser.MARKER)) continue
                    out += desc
                }
            }
        }
        out
    }

    /**
     * 讀取 [today - 1 天, today + 60 天] 內含有台鐵付款提醒前綴的行事曆事件（只回傳符合前綴的事件以縮小記憶體範圍）。
     */
    suspend fun scanRawEvents(
        context: Context,
        today: LocalDate = TraRepository.now().toLocalDate(),
        zone: ZoneId = TraRepository.zone,
    ): List<RawCalendarEvent> = withContext(Dispatchers.IO) {
        if (!hasCalendarPermission(context)) return@withContext emptyList()
        val startMs = today.minusDays(LOOKBACK_DAYS).atStartOfDay(zone).toInstant().toEpochMilli()
        val endMs = today.plusDays(LOOKAHEAD_DAYS + 1).atStartOfDay(zone).toInstant().toEpochMilli() - 1L

        val uriBuilder = CalendarContract.Instances.CONTENT_URI.buildUpon()
        ContentUris.appendId(uriBuilder, startMs)
        ContentUris.appendId(uriBuilder, endMs)

        val projection = arrayOf(
            CalendarContract.Instances.TITLE,
            CalendarContract.Instances.BEGIN,
            CalendarContract.Instances.END,
        )

        val out = ArrayList<RawCalendarEvent>()
        runCatching {
            context.contentResolver.query(
                uriBuilder.build(),
                projection,
                null,
                null,
                "${CalendarContract.Instances.BEGIN} ASC",
            )?.use { cursor ->
                val titleCol = cursor.getColumnIndex(CalendarContract.Instances.TITLE)
                val beginCol = cursor.getColumnIndex(CalendarContract.Instances.BEGIN)
                val endCol = cursor.getColumnIndex(CalendarContract.Instances.END)
                if (titleCol < 0 || beginCol < 0) return@use
                while (cursor.moveToNext()) {
                    val title = cursor.getString(titleCol)?.trim() ?: continue
                    if (!title.contains("台鐵付款提醒") && !title.contains("臺鐵付款提醒")) continue
                    val begin = cursor.getLong(beginCol)
                    val end = if (endCol >= 0) cursor.getLong(endCol) else begin
                    out += RawCalendarEvent(title = title, startMillis = begin, endMillis = end)
                }
            }
        }
        out
    }
}

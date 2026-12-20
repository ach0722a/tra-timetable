package dev.railpal.data

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract
import androidx.core.content.ContextCompat
import dev.railpal.domain.RawCalendarEvent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.ZoneId

/**
 * 本機行事曆只讀掃描器（CalendarContract.Instances）：
 * - 掃描範圍：今天前 1 天（確保前一天 22:00 的付款提醒在乘車當天仍可讀到）至未來 60 天。
 * - 所有事件標題與時間僅在記憶體中過濾與解析，絕不上傳、絕不寫入 logcat 或本機檔案。
 */
object CalendarBookingScanner {
    const val LOOKBACK_DAYS = 1L
    const val LOOKAHEAD_DAYS = 60L

    fun hasCalendarPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) ==
            PackageManager.PERMISSION_GRANTED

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

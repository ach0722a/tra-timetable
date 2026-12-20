package dev.railpal.data

import android.content.Context
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.CalendarContract
import dev.railpal.widget.RouteWidget
import dev.railpal.work.WidgetRefreshScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 監聽本機行事曆事件異動（`CalendarContract.Events.CONTENT_URI`）：
 * - 僅在「顯示行事曆訂票」開關開啟且已有 `READ_CALENDAR` 權限時註冊；關閉或未授權時反註冊。
 * - 加上 1 秒 debounce 避免連續同步觸發多次重繪。
 * - 異動時僅執行 `RouteWidget.updateAllLocalOnly`（0 額外 TDX API 呼叫）並通知 App 本機重掃。
 */
class CalendarChangeObserver(
    context: Context,
    private val isSyncEnabled: suspend () -> Boolean,
    private val onCalendarChanged: suspend () -> Unit = {},
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
    private val appContext = context.applicationContext
    private val lock = Any()

    @Volatile
    private var registered: Boolean = false
    private var debounceJob: Job? = null

    private val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) {
            scheduleRefresh()
        }

        override fun onChange(selfChange: Boolean, uri: Uri?) {
            scheduleRefresh()
        }
    }

    val isRegistered: Boolean get() = registered

    /** 依設定開關與權限狀態同步註冊或反註冊。 */
    fun syncRegistration(enabled: Boolean) {
        val shouldRegister = enabled && CalendarBookingScanner.hasCalendarPermission(appContext)
        synchronized(lock) {
            if (shouldRegister && !registered) {
                runCatching {
                    appContext.contentResolver.registerContentObserver(
                        CalendarContract.Events.CONTENT_URI,
                        true,
                        observer,
                    )
                    registered = true
                }
            } else if (!shouldRegister && registered) {
                runCatching {
                    appContext.contentResolver.unregisterContentObserver(observer)
                }
                debounceJob?.cancel()
                debounceJob = null
                registered = false
            }
        }
    }

    private fun scheduleRefresh() {
        synchronized(lock) {
            debounceJob?.cancel()
            debounceJob = scope.launch {
                delay(DEBOUNCE_MS)
                val active = runCatching { isSyncEnabled() }.getOrDefault(false) &&
                    CalendarBookingScanner.hasCalendarPermission(appContext)
                if (!active) {
                    syncRegistration(false)
                    return@launch
                }
                runCatching { onCalendarChanged() }
                runCatching { RouteWidget.updateAllLocalOnly(appContext) }
                runCatching { WidgetRefreshScheduler.scheduleNext(appContext) }
            }
        }
    }

    companion object {
        const val DEBOUNCE_MS = 1_000L
    }
}

package dev.railpal

import android.app.Application
import android.content.Context
import android.content.res.Configuration
import dev.railpal.data.CalendarChangeObserver
import dev.railpal.data.TraRepository
import dev.railpal.riding.AutoBoardingMonitorWorker
import dev.railpal.riding.RidingNotifications
import dev.railpal.widget.RouteWidget
import dev.railpal.work.DailySyncWorker
import dev.railpal.work.MonthlyFareWorker
import dev.railpal.work.WeeklySyncWorker
import dev.railpal.work.WidgetMidnightWorker
import dev.railpal.work.WidgetRefreshWorker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class RailPalApp : Application() {
    val repository: TraRepository by lazy { TraRepository(this) }
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val calendarObserver: CalendarChangeObserver by lazy {
        CalendarChangeObserver(
            context = this,
            isSyncEnabled = { repository.settings.current().calendarSyncEnabled },
            onCalendarChanged = { repository.notifyCalendarChanged() },
            scope = appScope,
        )
    }

    private var lastFontScale = 0f

    /** 系統字體大小改變時立刻重排小工具，不用等下次定時更新（純本機，0 次 TDX 呼叫）。 */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (newConfig.fontScale == lastFontScale) return
        lastFontScale = newConfig.fontScale
        appScope.launch { runCatching { RouteWidget.onFontScaleChanged(this@RailPalApp, newConfig.fontScale) } }
    }

    override fun onCreate() {
        super.onCreate()
        lastFontScale = resources.configuration.fontScale
        RidingNotifications.ensureChannels(this)
        DailySyncWorker.schedule(this)
        WeeklySyncWorker.schedule(this)
        MonthlyFareWorker.schedule(this)
        WidgetRefreshWorker.schedule(this)
        WidgetMidnightWorker.scheduleNext(this)
        // 記下「從什麼時候開始記錄搭車」；更早的車票不補
        appScope.launch { runCatching { repository.settings.tripRecordSince() } }
        appScope.launch {
            repository.settings.settings
                .map { it.calendarSyncEnabled }
                .distinctUntilChanged()
                .collect { enabled ->
                    calendarObserver.syncRegistration(enabled)
                }
        }
        appScope.launch {
            val enabled = runCatching {
                repository.settings.current().autoDetectRiding || repository.calendarRidingCandidates().isNotEmpty()
            }.getOrDefault(false)
            AutoBoardingMonitorWorker.syncSchedule(this@RailPalApp, enabled)
        }
    }

    companion object {
        fun repo(context: Context): TraRepository = (context.applicationContext as RailPalApp).repository
        fun calendarObserver(context: Context): CalendarChangeObserver =
            (context.applicationContext as RailPalApp).calendarObserver
    }
}

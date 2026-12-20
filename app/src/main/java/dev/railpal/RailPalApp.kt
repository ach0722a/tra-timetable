package dev.railpal

import android.app.Application
import android.content.Context
import dev.railpal.data.TraRepository
import dev.railpal.riding.AutoBoardingMonitorWorker
import dev.railpal.riding.RidingNotifications
import dev.railpal.work.DailySyncWorker
import dev.railpal.work.MonthlyFareWorker
import dev.railpal.work.WeeklySyncWorker
import dev.railpal.work.WidgetMidnightWorker
import dev.railpal.work.WidgetRefreshWorker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class RailPalApp : Application() {
    val repository: TraRepository by lazy { TraRepository(this) }
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        RidingNotifications.ensureChannels(this)
        DailySyncWorker.schedule(this)
        WeeklySyncWorker.schedule(this)
        MonthlyFareWorker.schedule(this)
        WidgetRefreshWorker.schedule(this)
        WidgetMidnightWorker.scheduleNext(this)
        appScope.launch {
            val enabled = runCatching {
                repository.settings.current().autoDetectRiding || repository.calendarRidingCandidates().isNotEmpty()
            }.getOrDefault(false)
            AutoBoardingMonitorWorker.syncSchedule(this@RailPalApp, enabled)
        }
    }

    companion object {
        fun repo(context: Context): TraRepository = (context.applicationContext as RailPalApp).repository
    }
}

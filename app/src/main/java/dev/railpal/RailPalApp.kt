package dev.railpal

import android.app.Application
import android.content.Context
import dev.railpal.data.TraRepository
import dev.railpal.work.DailySyncWorker
import dev.railpal.work.MonthlyFareWorker
import dev.railpal.work.WeeklySyncWorker
import dev.railpal.work.WidgetMidnightWorker
import dev.railpal.work.WidgetRefreshWorker

class RailPalApp : Application() {
    val repository: TraRepository by lazy { TraRepository(this) }

    override fun onCreate() {
        super.onCreate()
        DailySyncWorker.schedule(this)
        WeeklySyncWorker.schedule(this)
        MonthlyFareWorker.schedule(this)
        WidgetRefreshWorker.schedule(this)
        WidgetMidnightWorker.scheduleNext(this)
    }

    companion object {
        fun repo(context: Context): TraRepository = (context.applicationContext as RailPalApp).repository
    }
}

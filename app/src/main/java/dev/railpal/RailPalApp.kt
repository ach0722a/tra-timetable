package dev.railpal

import android.app.Application
import android.content.Context
import dev.railpal.data.TraRepository
import dev.railpal.work.DailySyncWorker
import dev.railpal.work.WidgetRefreshWorker

class RailPalApp : Application() {
    val repository: TraRepository by lazy { TraRepository(this) }

    override fun onCreate() {
        super.onCreate()
        DailySyncWorker.schedule(this)
        WidgetRefreshWorker.schedule(this)
    }

    companion object {
        fun repo(context: Context): TraRepository = (context.applicationContext as RailPalApp).repository
    }
}

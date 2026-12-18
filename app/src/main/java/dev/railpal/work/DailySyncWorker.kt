package dev.railpal.work

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dev.railpal.RailPalApp
import dev.railpal.data.DataSourceException
import dev.railpal.widget.RouteWidget
import java.util.concurrent.TimeUnit

/** 每日更新時刻表快取（今天＋明天）。 */
class DailySyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = try {
        RailPalApp.repo(applicationContext).dailySync()
        RouteWidget.updateAll(applicationContext)
        Result.success()
    } catch (e: DataSourceException) {
        if (runAttemptCount < 3) Result.retry() else Result.failure()
    }

    companion object {
        private const val NAME = "daily_timetable_sync"

        fun schedule(context: Context) {
            val req = PeriodicWorkRequestBuilder<DailySyncWorker>(1, TimeUnit.DAYS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.KEEP, req)
        }

        fun runNow(context: Context) {
            WorkManager.getInstance(context).enqueueUniqueWork(
                "$NAME-now",
                ExistingWorkPolicy.REPLACE,
                OneTimeWorkRequestBuilder<DailySyncWorker>().build(),
            )
        }
    }
}

/** Widget 定期刷新（WorkManager 最短 15 分鐘）。 */
class WidgetRefreshWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        RouteWidget.updateAll(applicationContext)
        return Result.success()
    }

    companion object {
        fun schedule(context: Context) {
            val req = PeriodicWorkRequestBuilder<WidgetRefreshWorker>(15, TimeUnit.MINUTES).build()
            WorkManager.getInstance(context)
                .enqueueUniquePeriodicWork("widget_refresh", ExistingPeriodicWorkPolicy.KEEP, req)
        }
    }
}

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
import dev.railpal.data.TraRepository
import dev.railpal.widget.RouteWidget
import java.time.Duration
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit

private val networkOnly = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

/**
 * 每日背景更新今天＋明天的全線時刻表（最低優先順序）。
 * 第一次安裝不會馬上跑（App 內建定期時刻表，使用者查詢時才用較高優先順序抓當日時刻表）。
 */
class DailySyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val ok = RailPalApp.repo(applicationContext).dailySync()
        RouteWidget.updateAllLocalOnly(applicationContext)
        return if (ok || runAttemptCount >= 3) Result.success() else Result.retry()
    }

    companion object {
        private const val NAME = "daily_timetable_sync"

        fun schedule(context: Context) {
            val req = PeriodicWorkRequestBuilder<DailySyncWorker>(1, TimeUnit.DAYS)
                .setConstraints(networkOnly)
                .setInitialDelay(6, TimeUnit.HOURS)
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.UPDATE, req)
        }

        fun runNow(context: Context) {
            WorkManager.getInstance(context).enqueueUniqueWork(
                "$NAME-now",
                ExistingWorkPolicy.REPLACE,
                OneTimeWorkRequestBuilder<DailySyncWorker>().setConstraints(networkOnly).build(),
            )
        }
    }
}

/** 每週背景更新車站與定期時刻表（APK 內建一份，所以第一週不用抓）。 */
class WeeklySyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result =
        if (RailPalApp.repo(applicationContext).weeklyStaticSync() || runAttemptCount >= 3) Result.success() else Result.retry()

    companion object {
        fun schedule(context: Context) {
            val req = PeriodicWorkRequestBuilder<WeeklySyncWorker>(7, TimeUnit.DAYS)
                .setConstraints(networkOnly)
                .setInitialDelay(7, TimeUnit.DAYS)
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork("weekly_static_sync", ExistingPeriodicWorkPolicy.KEEP, req)
        }
    }
}

/** 每月背景更新常用路線的票價（全線票價表打包在 APK）。 */
class MonthlyFareWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result =
        if (RailPalApp.repo(applicationContext).monthlyFareSync() || runAttemptCount >= 3) Result.success() else Result.retry()

    companion object {
        fun schedule(context: Context) {
            val req = PeriodicWorkRequestBuilder<MonthlyFareWorker>(30, TimeUnit.DAYS)
                .setConstraints(networkOnly)
                .setInitialDelay(30, TimeUnit.DAYS)
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork("monthly_fare_sync", ExistingPeriodicWorkPolicy.KEEP, req)
        }
    }
}

/** Widget 定期刷新（WorkManager 最短 15 分鐘）：桌面沒有 Widget 時不會打 API；若快開車則自動啟動 2 分鐘快速排程。 */
class WidgetRefreshWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val repo = RailPalApp.repo(applicationContext)
        // 搭車紀錄：只讀手機上的行事曆與狀態，不呼叫 TDX
        runCatching { repo.tripRecorder.recover() }
        runCatching { repo.tripRecorder.recordTickets() }
        if (!repo.ridingStore.isRiding) {
            RouteWidget.updateAll(applicationContext)
        }
        WidgetRefreshScheduler.scheduleNext(applicationContext)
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

/**
 * 每日 00:00 自動依政府辦公日曆切換 Widget 顯示路線，只使用本機時刻表（0 次 TDX API 呼叫）。
 */
class WidgetMidnightWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        RouteWidget.updateAllLocalOnly(applicationContext)
        scheduleNext(applicationContext, policy = ExistingWorkPolicy.REPLACE)
        return Result.success()
    }

    companion object {
        private const val NAME = "widget_midnight_refresh"

        /** 計算距離下一個 00:00:05（台北時間）的毫秒數。 */
        fun millisUntilNextMidnight(now: ZonedDateTime = TraRepository.now()): Long {
            val next = now.toLocalDate().plusDays(1).atStartOfDay(now.zone).plusSeconds(5)
            return Duration.between(now, next).toMillis().coerceAtLeast(1_000L)
        }

        /**
         * 排下一次午夜更新。
         * - App 啟動時用 [ExistingWorkPolicy.KEEP]：系統可能正是為了午夜這次才把 App 叫起來，
         *   用「取代」會把正要執行的那次取消，小工具就停在昨天（審查 I13）。
         * - 這次做完後才用「取代」排隔天。
         */
        fun scheduleNext(
            context: Context,
            now: ZonedDateTime = TraRepository.now(),
            policy: ExistingWorkPolicy = ExistingWorkPolicy.KEEP,
        ) {
            val delayMs = millisUntilNextMidnight(now)
            val req = OneTimeWorkRequestBuilder<WidgetMidnightWorker>()
                .setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(NAME, policy, req)
        }
    }
}

package dev.railpal.riding

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dev.railpal.RailPalApp
import dev.railpal.data.TraRepository
import dev.railpal.domain.BoardingPrompt
import dev.railpal.domain.CandidateTrip
import dev.railpal.domain.RidingDetector
import java.util.concurrent.TimeUnit

/**
 * 「開車前問我在不在車上」背景檢查（審查 I7、I8）：
 * - 設定關閉時不排程，也不執行任何事（不取用位置）。
 * - 開啟時約每 15 分鐘看一次手機上的車票與最愛車次，開車前 15 分到開車後 10 分內用通知問「你在這班車上嗎？」，
 *   主人按「是」才開始搭乘中模式。完全不用位置、0 次 TDX 呼叫（只讀手機上的時刻表與最後一份即時資料）。
 * - 同一天同一班只問一次。
 */
class AutoBoardingMonitorWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val repo = RailPalApp.repo(applicationContext)
        if (!repo.settings.current().autoDetectRiding) return Result.success()
        if (repo.ridingStore.isRiding) return Result.success()

        val candidates = runCatching { repo.ridingCandidates() }.getOrDefault(emptyList())
        if (candidates.isEmpty()) return Result.success()
        val delays = repo.cachedLive()?.usableTrains().orEmpty().mapValues { it.value.delayMinutes }
        val today = TraRepository.now().toLocalDate().toString()
        val prefs = applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        fun key(c: CandidateTrip) = "$today/${c.trip.trainNo}"

        val pick = BoardingPrompt.pick(candidates, delays, TraRepository.nowMinutes()) { c ->
            prefs.contains(key(c)) || repo.ridingStore.isConfirmSuppressed(c.trip.trainNo)
        } ?: return Result.success()

        val destId = RidingDetector.resolveDefaultAlightingStation(
            trip = pick.trip,
            originStationId = pick.originStationId,
            searchDestId = pick.searchDestId,
            favoriteRouteDestId = pick.favoriteRouteDestId,
        )
        val names = runCatching { repo.stations().associate { it.id to it.name } }.getOrDefault(emptyMap())
        RidingNotifications.postBoardingQuestion(
            context = applicationContext,
            candidate = pick,
            alightingStationId = destId,
            originName = names[pick.originStationId] ?: pick.originStationId,
            alightingName = names[destId] ?: destId,
        )
        // 只保留今天的「問過了」紀錄
        prefs.edit().apply {
            prefs.all.keys.filterNot { it.startsWith("$today/") }.forEach { remove(it) }
            putBoolean(key(pick), true)
        }.apply()
        return Result.success()
    }

    companion object {
        private const val WORK_NAME = "auto_boarding_monitor"
        private const val PREFS = "boarding_prompt"

        fun syncSchedule(context: Context, enabled: Boolean) {
            val wm = WorkManager.getInstance(context)
            if (!enabled) {
                wm.cancelUniqueWork(WORK_NAME)
                return
            }
            val req = PeriodicWorkRequestBuilder<AutoBoardingMonitorWorker>(15, TimeUnit.MINUTES).build()
            wm.enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, req)
        }
    }
}

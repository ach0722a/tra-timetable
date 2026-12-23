package dev.railpal.work

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dev.railpal.RailPalApp
import dev.railpal.data.TraRepository
import dev.railpal.domain.TrainEta
import dev.railpal.domain.WidgetRefreshDecision
import dev.railpal.domain.WidgetRefreshPolicy
import dev.railpal.widget.RouteWidget
import java.util.concurrent.TimeUnit

/**
 * Widget 智慧動態更新排程器：
 * - 搭乘中：由 RidingForegroundService 每 90 秒更新即時動態後直接用本機快取同步 Widget（0 額外 API 呼叫），取消獨立快刷。
 * - 快開車（距離 Widget 下一班車發車 ≤ 25 分鐘，含已誤點尚未開出）：每 2 分鐘鏈式排程單次更新，時間窗結束立刻降回 15 分鐘省電模式。
 * - 桌面沒有 Widget 時不排程、不打 API。
 */
object WidgetRefreshScheduler {
    private const val FAST_WORK_NAME = "widget_fast_refresh"

    suspend fun evaluateDecision(context: Context): WidgetRefreshDecision {
        val hasWidgets = RouteWidget.hasActiveWidgets(context)
        val repo = RailPalApp.repo(context)
        val isRiding = repo.ridingStore.isRiding
        if (!hasWidgets || isRiding) {
            return WidgetRefreshPolicy.decide(
                hasActiveWidgets = hasWidgets,
                isRiding = isRiding,
                upcomingEffectiveDeparturesMin = emptyList(),
                nowMin = TraRepository.nowMinutes(),
            )
        }

        val now = TraRepository.now()
        val nowMin = now.hour * 60 + now.minute
        val live = repo.cachedLive()
        val paidBookingDeps = runCatching { repo.activePaidWidgetBooking(now) }.getOrNull()
            ?.legs
            ?.filter { it.departDateTime.toLocalDate() == now.toLocalDate() }
            ?.map { leg ->
                val depMin = leg.departDateTime.hour * 60 + leg.departDateTime.minute
                val delay = live?.usableTrains()?.get(leg.trainNo)?.delayMinutes ?: 0
                TrainEta.estimatedMinutes(depMin, delay)
            }
            .orEmpty()
        val bookingDep = runCatching { repo.activeWidgetBooking(now, live) }.getOrNull()
            ?.takeIf { it.isToday }
            ?.trip?.directLeg
            ?.let { leg ->
                val delay = live?.usableTrains()?.get(leg.trip.trainNo)?.delayMinutes ?: 0
                TrainEta.estimatedMinutes(leg.departure, delay)
            }
        val routes = runCatching { repo.selectedWidgetRoutes(repo.dayType(now.toLocalDate())).take(2) }.getOrDefault(emptyList())
        val effectiveDeps = buildList {
            addAll(paidBookingDeps)
            if (bookingDep != null) add(bookingDep)
            routes.forEach { sel ->
                val up = runCatching {
                    repo.upcoming(sel.route.originId, sel.route.destId, 1, live, prioritizeFavorites = true)
                }.getOrNull()
                val firstOpt = up?.options?.firstOrNull() ?: return@forEach
                val firstLeg = firstOpt.journey.legs.first()
                val delay = live?.usableTrains()?.get(firstLeg.trip.trainNo)?.delayMinutes ?: 0
                add(TrainEta.estimatedMinutes(firstOpt.journey.departure, delay))
            }
        }
        return WidgetRefreshPolicy.decide(
            hasActiveWidgets = true,
            isRiding = false,
            upcomingEffectiveDeparturesMin = effectiveDeps,
            nowMin = nowMin,
        )
    }

    suspend fun scheduleNext(context: Context): WidgetRefreshDecision {
        val decision = evaluateDecision(context)
        val wm = WorkManager.getInstance(context)
        if (decision.scheduleFastWakeup) {
            val req = OneTimeWorkRequestBuilder<WidgetFastRefreshWorker>()
                .setInitialDelay(decision.intervalSeconds.toLong(), TimeUnit.SECONDS)
                .build()
            wm.enqueueUniqueWork(FAST_WORK_NAME, ExistingWorkPolicy.REPLACE, req)
        } else {
            wm.cancelUniqueWork(FAST_WORK_NAME)
        }
        return decision
    }

    fun cancelFastRefresh(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork(FAST_WORK_NAME)
    }
}

/** 列車快開（≤ 25 分鐘）時的 2 分鐘鏈式快刷 Worker：每次最多 1 次全線 TrainLiveBoard（受 90 秒 TTL 與每分鐘 5 次限流保護）。 */
class WidgetFastRefreshWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        if (!RouteWidget.hasActiveWidgets(applicationContext)) {
            WidgetRefreshScheduler.cancelFastRefresh(applicationContext)
            return Result.success()
        }
        val repo = RailPalApp.repo(applicationContext)
        if (repo.ridingStore.isRiding) {
            // 搭乘中改由 RidingForegroundService 同步推播，不再重複抓取
            WidgetRefreshScheduler.cancelFastRefresh(applicationContext)
            return Result.success()
        }
        RouteWidget.updateAll(applicationContext)
        WidgetRefreshScheduler.scheduleNext(applicationContext)
        return Result.success()
    }
}

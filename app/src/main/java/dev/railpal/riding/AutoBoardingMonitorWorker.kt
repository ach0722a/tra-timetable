package dev.railpal.riding

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dev.railpal.RailPalApp
import dev.railpal.data.TraRepository
import dev.railpal.domain.BoardingDetectionResult
import dev.railpal.domain.LocationSample
import dev.railpal.domain.RidingDetector
import dev.railpal.ui.fetchCoarseLocation
import kotlinx.coroutines.delay
import java.util.concurrent.TimeUnit

/**
 * 省電自動偵測上車背景排程：
 * - 未開啟設定開關、無大約位置權限或已在搭乘中時直接結束（0 定位、0 網路）。
 * - 先用本機時刻表篩出「開車前後 15 分鐘」的候選車次；若沒有任何車次在時間窗內，直接結束（0 定位、0 網路）。
 * - 僅在時間窗內取一次大約位置，確認在出發站 500 公尺內才低頻（每 45 秒、最多 4 次）觀察是否以 > 30 km/h 沿路線移動。
 * - 所有座標僅於記憶體短暫運算，絕不上傳、不寫 logcat 或檔案。
 */
class AutoBoardingMonitorWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val repo = RailPalApp.repo(applicationContext)
        if (repo.ridingStore.isRiding) return Result.success()
        val autoDetectEnabled = repo.settings.current().autoDetectRiding
        val calendarCandidates = runCatching { repo.calendarRidingCandidates() }.getOrDefault(emptyList())
        if (!autoDetectEnabled && calendarCandidates.isEmpty()) return Result.success()
        if (ContextCompat.checkSelfPermission(applicationContext, Manifest.permission.ACCESS_COARSE_LOCATION) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return Result.success()
        }

        val nowMin = TraRepository.nowMinutes()
        val candidates = if (autoDetectEnabled) {
            runCatching { repo.ridingCandidates() }.getOrDefault(calendarCandidates)
        } else {
            calendarCandidates
        }
        if (candidates.isEmpty()) return Result.success()

        val cachedLive = repo.cachedLive()?.usableTrains().orEmpty()
        val inTimeWindow = candidates.filter { c ->
            val fromIdx = c.trip.indexOf(c.originStationId)
            if (fromIdx < 0 || fromIdx >= c.trip.stops.lastIndex) return@filter false
            val dep = c.trip.stops[fromIdx].departure
            val delay = cachedLive[c.trip.trainNo]?.delayMinutes ?: 0
            RidingDetector.isWithinDepartureWindow(dep, delay, nowMin)
        }
        if (inTimeWindow.isEmpty()) return Result.success()

        val stationsById = runCatching { repo.stations().associateBy { it.id } }.getOrDefault(emptyMap())
        val firstCoord = runCatching { fetchCoarseLocation(applicationContext, timeoutMs = 3_000L) }.getOrNull()
            ?: return Result.success()
        val nearCandidates = RidingDetector.filterTrackingCandidates(
            candidates = inTimeWindow,
            stationsById = stationsById,
            live = cachedLive,
            currentCoord = firstCoord,
            nowMin = nowMin,
        )
        if (nearCandidates.isEmpty()) return Result.success()

        val samples = mutableListOf(LocationSample(firstCoord.lat, firstCoord.lon, System.currentTimeMillis()))
        repeat(MAX_LOW_FREQ_POLLS) {
            if (repo.ridingStore.isRiding) return Result.success()
            delay(LOW_FREQ_INTERVAL_MS)
            val next = runCatching { fetchCoarseLocation(applicationContext, timeoutMs = 3_000L) }.getOrNull()
                ?: return@repeat
            samples += LocationSample(next.lat, next.lon, System.currentTimeMillis())
            val speed = RidingDetector.recentSpeedKmh(samples)
            if (speed <= RidingDetector.MIN_TRAIN_SPEED_KMH) return@repeat

            val live = runCatching { repo.live().trains }.getOrDefault(cachedLive)
            when (val res = RidingDetector.detectBoarding(nearCandidates, samples, stationsById, live, TraRepository.nowMinutes())) {
                is BoardingDetectionResult.Confirmed -> {
                    RidingForegroundService.startRiding(
                        context = applicationContext,
                        trainNo = res.candidate.trip.trainNo,
                        typeName = res.candidate.trip.displayTypeName,
                        originStationId = res.candidate.originStationId,
                        alightingStationId = res.alightingStationId,
                        manual = false,
                    )
                    return Result.success()
                }
                is BoardingDetectionResult.NeedsConfirmation -> {
                    val top = res.candidates.firstOrNull()
                    if (top != null && !repo.ridingStore.isConfirmSuppressed(top.candidate.trip.trainNo)) {
                        val destName = stationsById[top.alightingStationId]?.name ?: top.alightingStationId
                        RidingNotifications.postBoardingConfirmation(applicationContext, top, destName)
                    }
                    return Result.success()
                }
                is BoardingDetectionResult.NotDetected -> Unit
            }
        }
        return Result.success()
    }

    companion object {
        private const val WORK_NAME = "auto_boarding_monitor"
        private const val LOW_FREQ_INTERVAL_MS = 45_000L
        private const val MAX_LOW_FREQ_POLLS = 4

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

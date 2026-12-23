package dev.railpal.riding

import android.Manifest
import android.app.Notification
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import dev.railpal.RailPalApp
import dev.railpal.data.TraRepository
import dev.railpal.domain.LocationSample
import dev.railpal.domain.RidingEnd
import dev.railpal.domain.RidingSession
import dev.railpal.domain.RidingTracker
import dev.railpal.ui.fetchCoarseLocation
import dev.railpal.widget.RouteWidget
import dev.railpal.work.WidgetRefreshScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * 搭乘中模式前景服務：
 * - 每 90 秒透過共用 `TraRepository.live()` 更新全線即時看板（與前景畫面共用快取，遵守每分鐘 5 次限流）。
 * - 取得最新即時資料後順帶以 `RouteWidget.updateAllLocalOnly` 同步更新桌面 Widget（0 額外 TDX API 呼叫）。
 * - 距離下車站剩 1 站或 ≤ 5 分鐘時觸發一次「準備下車」高優先權提醒。
 * - 到站、過站、持續偏離路線或逾時後自動結束並關閉服務，絕不留背景耗電。
 * - Android 14/15/16 權限安全：優先使用 `FOREGROUND_SERVICE_TYPE_DATA_SYNC`，即使無定位權限（手動「我在這班車上」）也絕不崩潰！
 */
class RidingForegroundService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var pollJob: Job? = null

    /** 僅存於記憶體的最近粗略位置樣本，用於判斷是否已離開鐵道路線；絕不寫入 logcat 或檔案。 */
    private val inMemorySamples = ArrayList<LocationSample>(6)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val repo = RailPalApp.repo(applicationContext)
        val store = repo.ridingStore

        when (intent?.action) {
            ACTION_STOP -> {
                val ending = store.ending()
                stopTracking()
                repo.tripRecorder.settle(ending, RidingEnd.STOPPED)
                return START_NOT_STICKY
            }
            ACTION_CHANGE_ALIGHTING -> {
                val newStationId = intent.getStringExtra(EXTRA_ALIGHTING_ID)
                val cur = store.session.value
                if (cur != null && !newStationId.isNullOrBlank()) {
                    val updated = RidingTracker.changeAlightingStation(cur, newStationId)
                    store.setSession(updated)
                    ensureForegroundStarted("${updated.displayTypeName} ${updated.trainNo} 次")
                    serviceScope.launch { runCatching { RouteWidget.updateAllLocalOnly(applicationContext) } }
                    startPollingLoop(immediate = true)
                    return START_STICKY
                }
                if (cur == null) {
                    stopTracking()
                    return START_NOT_STICKY
                }
            }
            ACTION_START -> {
                val trainNo = intent.getStringExtra(EXTRA_TRAIN_NO)
                val originId = intent.getStringExtra(EXTRA_ORIGIN_ID)
                val alightingId = intent.getStringExtra(EXTRA_ALIGHTING_ID)
                if (!trainNo.isNullOrBlank() && !originId.isNullOrBlank() && !alightingId.isNullOrBlank()) {
                    val typeName = intent.getStringExtra(EXTRA_TYPE_NAME).orEmpty()
                    val manual = intent.getBooleanExtra(EXTRA_MANUAL, true)
                    val session = RidingSession(
                        trainNo = trainNo,
                        typeName = typeName,
                        originStationId = originId,
                        alightingStationId = alightingId,
                        startedAtMs = System.currentTimeMillis(),
                        alightingAlertSent = false,
                        manual = manual,
                    )
                    inMemorySamples.clear()
                    // 還在搭別班就換車：先把前一班收尾
                    store.ending()?.takeIf { it.session.trainNo != trainNo }
                        ?.let { repo.tripRecorder.settle(it, RidingEnd.STOPPED) }
                    store.setSession(session)
                    RidingNotifications.cancelConfirmation(applicationContext)
                    ensureForegroundStarted("${session.displayTypeName} ${session.trainNo} 次")
                    serviceScope.launch { runCatching { RouteWidget.updateAllLocalOnly(applicationContext) } }
                    startPollingLoop(immediate = true)
                    return START_STICKY
                }
            }
        }

        // 系統重啟服務時，若有尚未結束的搭乘狀態就接續，否則立刻停止
        val existing = store.session.value
        if (existing != null) {
            ensureForegroundStarted("${existing.displayTypeName} ${existing.trainNo} 次")
            startPollingLoop(immediate = true)
            return START_STICKY
        }
        stopTracking()
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        // Android 15/16 foreground service timeout 保護：安全收尾不崩潰
        val repo = RailPalApp.repo(applicationContext)
        val ending = repo.ridingStore.ending()
        stopTracking()
        repo.tripRecorder.settle(ending, RidingEnd.STOPPED)
    }

    override fun onDestroy() {
        running = false
        pollJob?.cancel()
        inMemorySamples.clear()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun ensureForegroundStarted(trainLabel: String) {
        val existingProgress = RailPalApp.repo(applicationContext).ridingStore.progress.value
        val notif = if (existingProgress != null) {
            RidingNotifications.buildOngoingNotification(applicationContext, existingProgress)
        } else {
            RidingNotifications.buildPlaceholderOngoingNotification(applicationContext, trainLabel)
        }
        startForegroundSafely(notif)
    }

    /**
     * Android 14/15/16 安全啟動前景服務：
     * - 搭乘中核心為每 90 秒同步即時看板，以 `FOREGROUND_SERVICE_TYPE_DATA_SYNC` 啟動；
     * - 不依賴定位權限，即使使用者拒絕定位或手動啟動也絕不拋出 SecurityException。
     */
    /** 這次服務啟動後有沒有呼叫過 startForeground。 */
    private var foregroundStarted = false

    private fun startForegroundSafely(notification: Notification) {
        foregroundStarted = true
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val fgsType = ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            try {
                ServiceCompat.startForeground(this, RidingNotifications.NOTIF_ID_ONGOING, notification, fgsType)
            } catch (_: Throwable) {
                runCatching { startForeground(RidingNotifications.NOTIF_ID_ONGOING, notification) }
            }
        } else {
            startForeground(RidingNotifications.NOTIF_ID_ONGOING, notification)
        }
    }

    private fun startPollingLoop(immediate: Boolean) {
        running = true
        pollJob?.cancel()
        pollJob = serviceScope.launch {
            // 搭乘中不需獨立快刷排程，由本服務同步本機刷新 Widget
            WidgetRefreshScheduler.cancelFastRefresh(applicationContext)
            if (!immediate) delay(TraRepository.LIVE_TTL_MS)
            while (isActive) {
                val keepGoing = evaluateOnce()
                if (!keepGoing) {
                    stopTracking()
                    break
                }
                delay(TraRepository.LIVE_TTL_MS)
            }
        }
    }

    private suspend fun evaluateOnce(): Boolean {
        val repo = RailPalApp.repo(applicationContext)
        val store = repo.ridingStore
        val session = store.session.value ?: return false
        // App 被關掉後很久才接回來：不要把過期的搭乘當成今天這班繼續追
        store.ending()?.takeIf { repo.tripRecorder.isOverdue(it) }?.let {
            repo.tripRecorder.settle(it, RidingEnd.FOUND_LATER)
            return false
        }

        val today = TraRepository.now().toLocalDate()
        val trip = orNull {
            repo.trainByNo(session.trainNo, today) ?: repo.trainByNo(session.trainNo, today.minusDays(1))
        } ?: return false

        val stationsById = orNull { repo.stations().associateBy { it.id } }.orEmpty()
        // 等即時資料時（網路慢或排隊，最多約 25 秒）主人可能按了「結束」：取消要往外傳，不能當成一般錯誤吞掉
        val liveSnap = orNull { repo.live() }
        currentCoroutineContext().ensureActive()
        // 等待期間搭乘已結束或換了一班：不要把舊的搭乘寫回去（審查 I6）
        val cur = store.session.value
        if (cur == null || cur.startedAtMs != session.startedAtMs || cur.trainNo != session.trainNo) return cur != null

        // 僅在「已開自動偵測且有大約位置權限」時偶爾取一次粗略位置，只留記憶體判斷是否離線
        val allowCoarse = runCatching { repo.settings.current().autoDetectRiding }.getOrDefault(false) &&
            ContextCompat.checkSelfPermission(applicationContext, Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        if (allowCoarse) {
            val coord = runCatching { fetchCoarseLocation(applicationContext, timeoutMs = 2_500L) }.getOrNull()
            if (coord != null) {
                inMemorySamples.add(LocationSample(coord.lat, coord.lon, System.currentTimeMillis()))
                while (inMemorySamples.size > 5) inMemorySamples.removeAt(0)
            }
        }

        val nowMin = TraRepository.nowMinutes()
        val trainLive = liveSnap?.usableTrains()?.get(trip.trainNo)
        val progress = RidingTracker.evaluate(
            session = cur,
            trip = trip,
            stationsById = stationsById,
            live = trainLive,
            nowMin = nowMin,
            recentSamples = if (allowCoarse) inMemorySamples.toList() else emptyList(),
            knownDelay = store.ending()?.lastDelay,
        )
        currentCoroutineContext().ensureActive()
        if (store.session.value?.startedAtMs != session.startedAtMs) return store.session.value != null

        // 搭車紀錄用：只採用搭乘期間拿到的即時資料，沒有就留空
        val freshDelay = trainLive?.delayMinutes?.takeIf { (liveSnap?.fetchedAt ?: 0L) >= session.startedAtMs - LIVE_FRESH_MS }
        store.noteTracking(freshDelay, inProgress = !progress.shouldAutoEnd)
        if (progress.shouldAutoEnd) {
            repo.tripRecorder.settle(store.ending(), repo.tripRecorder.endOf(progress.autoEndReason))
        }

        if (progress.shouldAlertAlighting) {
            RidingNotifications.postAlightingAlert(applicationContext, progress)
            val marked = progress.session.copy(alightingAlertSent = true)
            store.setSession(marked)
            store.updateProgress(progress.copy(session = marked))
        } else {
            store.updateProgress(progress)
        }

        val updatedNotif = RidingNotifications.buildOngoingNotification(applicationContext, store.progress.value ?: progress)
        if (RidingNotifications.hasNotificationPermission(applicationContext)) {
            runCatching {
                NotificationManagerCompat.from(applicationContext).notify(RidingNotifications.NOTIF_ID_ONGOING, updatedNotif)
            }
        }

        // 與搭乘中通知共用同一次 TrainLiveBoard，以本機快取同步更新桌面 Widget（0 額外 TDX API 呼叫！）
        if (!progress.shouldAutoEnd) {
            runCatching { RouteWidget.updateAllLocalOnly(applicationContext) }
        }

        return !progress.shouldAutoEnd
    }

    /** 一般錯誤回傳 null；取消（主人按了結束、服務被關）照樣往外傳。 */
    private suspend fun <T> orNull(block: suspend () -> T): T? = try {
        block()
    } catch (e: kotlin.coroutines.cancellation.CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    private fun stopTracking() {
        // 用 startForegroundService 叫起來、但已經沒有搭乘（例如改下車站時剛好結束）：
        // Android 規定一定要先 startForeground 才能停，否則 App 會被系統關掉（審查小問題 1）
        if (!foregroundStarted) {
            runCatching {
                startForegroundSafely(RidingNotifications.buildPlaceholderOngoingNotification(applicationContext, "搭乘已結束"))
            }
        }
        running = false
        pollJob?.cancel()
        pollJob = null
        inMemorySamples.clear()
        val appCtx = applicationContext
        val store = RailPalApp.repo(appCtx).ridingStore
        store.setSession(null)
        RidingNotifications.cancelAllRidingNotifications(appCtx)
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        // 使用獨立 IO Scope，避免 stopSelf() 取消 serviceScope 導致 Widget 無法立即恢復最愛路線
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            runCatching { RouteWidget.updateAllLocalOnly(appCtx) }
            runCatching { WidgetRefreshScheduler.scheduleNext(appCtx) }
        }
        stopSelf()
    }

    companion object {
        private const val LIVE_FRESH_MS = 10 * 60_000L

        /** 這個 App 行程裡，搭乘中服務是否正在追蹤。 */
        @Volatile var running = false
            private set

        /** App 被關掉後重新打開：接回還沒結束的搭乘。 */
        fun resume(context: Context) {
            ContextCompat.startForegroundService(context, Intent(context, RidingForegroundService::class.java))
        }

        const val ACTION_START = "dev.railpal.riding.ACTION_START"
        const val ACTION_CHANGE_ALIGHTING = "dev.railpal.riding.ACTION_CHANGE_ALIGHTING"
        const val ACTION_STOP = "dev.railpal.riding.ACTION_STOP"

        const val EXTRA_TRAIN_NO = "train_no"
        const val EXTRA_TYPE_NAME = "type_name"
        const val EXTRA_ORIGIN_ID = "origin_id"
        const val EXTRA_ALIGHTING_ID = "alighting_id"
        const val EXTRA_MANUAL = "manual"

        fun startIntent(
            context: Context,
            trainNo: String,
            typeName: String,
            originStationId: String,
            alightingStationId: String,
            manual: Boolean = true,
        ): Intent = Intent(context, RidingForegroundService::class.java).apply {
            action = ACTION_START
            putExtra(EXTRA_TRAIN_NO, trainNo)
            putExtra(EXTRA_TYPE_NAME, typeName)
            putExtra(EXTRA_ORIGIN_ID, originStationId)
            putExtra(EXTRA_ALIGHTING_ID, alightingStationId)
            putExtra(EXTRA_MANUAL, manual)
        }

        fun changeAlightingIntent(context: Context, alightingStationId: String): Intent =
            Intent(context, RidingForegroundService::class.java).apply {
                action = ACTION_CHANGE_ALIGHTING
                putExtra(EXTRA_ALIGHTING_ID, alightingStationId)
            }

        fun stopIntent(context: Context): Intent =
            Intent(context, RidingForegroundService::class.java).apply {
                action = ACTION_STOP
            }

        fun startRiding(
            context: Context,
            trainNo: String,
            typeName: String,
            originStationId: String,
            alightingStationId: String,
            manual: Boolean = true,
        ) {
            val intent = startIntent(context, trainNo, typeName, originStationId, alightingStationId, manual)
            ContextCompat.startForegroundService(context, intent)
        }

        fun changeAlighting(context: Context, alightingStationId: String) {
            val intent = changeAlightingIntent(context, alightingStationId)
            ContextCompat.startForegroundService(context, intent)
        }

        fun stopRiding(context: Context) {
            val appCtx = context.applicationContext
            val store = RailPalApp.repo(appCtx).ridingStore
            store.setSession(null)
            RidingNotifications.cancelAllRidingNotifications(appCtx)
            runCatching { appCtx.stopService(Intent(appCtx, RidingForegroundService::class.java)) }
            CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                runCatching { RouteWidget.updateAllLocalOnly(appCtx) }
                runCatching { WidgetRefreshScheduler.scheduleNext(appCtx) }
            }
        }
    }
}

/** 處理通知列的「略過」等輕量互動，無需啟動前景服務。 */
class RidingActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == ACTION_DISMISS_CONFIRM) {
            val trainNo = intent.getStringExtra(EXTRA_TRAIN_NO)
            if (!trainNo.isNullOrBlank()) {
                RailPalApp.repo(context).ridingStore.markConfirmDismissed(trainNo)
            }
            RidingNotifications.cancelConfirmation(context)
        }
    }

    companion object {
        const val ACTION_DISMISS_CONFIRM = "dev.railpal.riding.ACTION_DISMISS_CONFIRM"
        const val EXTRA_TRAIN_NO = "train_no"
    }
}

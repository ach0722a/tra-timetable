package dev.railpal.riding

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import dev.railpal.R
import dev.railpal.data.db.TripRecordEntity
import dev.railpal.domain.CandidateTrip
import dev.railpal.domain.TimeParser
import dev.railpal.domain.RidingProgress
import dev.railpal.ui.MainActivity

/**
 * 搭乘中模式通知建構工具：
 * 1. 常駐進度通知（靜音、可點「改下車站」或「結束搭乘」）
 * 2. 到站前高優先權提醒通知（震動＋音效，同趟僅一次）
 * 3. 上車確認通知（「你在 XXX 次嗎？」一鍵確認或略過）
 */
object RidingNotifications {
    const val CHANNEL_ONGOING = "riding_ongoing"
    const val CHANNEL_ALERTS = "riding_alerts"

    const val CHANNEL_TRIPS = "trip_records"

    const val NOTIF_ID_ONGOING = 3001
    const val NOTIF_ID_ALIGHTING_ALERT = 3002
    const val NOTIF_ID_CONFIRM_BOARDING = 3003
    const val NOTIF_ID_TRIP_QUESTION = 3004

    fun ensureChannels(context: Context) {
        val mgr = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val ongoing = NotificationChannel(
            CHANNEL_ONGOING,
            "搭乘中進度",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "顯示目前搭乘車次的即時誤點、預計抵達時間與剩餘站數"
            setShowBadge(false)
        }
        val alerts = NotificationChannel(
            CHANNEL_ALERTS,
            "到站提醒與上車確認",
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = "距離下車站剩 1 站或 5 分鐘內時提醒準備下車，以及自動偵測上車確認"
            enableVibration(true)
            vibrationPattern = longArrayOf(0L, 300L, 180L, 300L)
        }
        mgr.createNotificationChannel(ongoing)
        mgr.createNotificationChannel(alerts)
        mgr.createNotificationChannel(
            NotificationChannel(CHANNEL_TRIPS, "搭車紀錄", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "沒到站就結束搭乘時，問你有沒有搭完"
            },
        )
    }

    fun hasNotificationPermission(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS,
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun buildOngoingNotification(context: Context, progress: RidingProgress): Notification {
        ensureChannels(context)
        val openTrainIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(MainActivity.EXTRA_OPEN_RIDING_TRAIN, progress.session.trainNo)
        }
        val contentPi = PendingIntent.getActivity(
            context,
            101,
            openTrainIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val changeAlightingIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(MainActivity.EXTRA_OPEN_CHANGE_ALIGHTING, true)
            putExtra(MainActivity.EXTRA_OPEN_RIDING_TRAIN, progress.session.trainNo)
        }
        val changePi = PendingIntent.getActivity(
            context,
            102,
            changeAlightingIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val stopIntent = RidingForegroundService.stopIntent(context)
        val stopPi = PendingIntent.getService(
            context,
            103,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val bigText = buildString {
            append(progress.notificationBody)
            progress.currentPositionText?.let { append("\n目前位置：$it") }
        }

        return NotificationCompat.Builder(context, CHANNEL_ONGOING)
            .setSmallIcon(R.drawable.ic_notif_train)
            .setContentTitle(progress.notificationTitle)
            .setContentText(progress.notificationBody)
            .setStyle(NotificationCompat.BigTextStyle().bigText(bigText))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(contentPi)
            .addAction(0, "改下車站", changePi)
            .addAction(0, "結束搭乘", stopPi)
            .build()
    }

    fun buildPlaceholderOngoingNotification(context: Context, trainLabel: String): Notification {
        ensureChannels(context)
        val stopPi = PendingIntent.getService(
            context,
            103,
            RidingForegroundService.stopIntent(context),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(context, CHANNEL_ONGOING)
            .setSmallIcon(R.drawable.ic_notif_train)
            .setContentTitle("$trainLabel · 搭乘中")
            .setContentText("正在同步即時誤點與剩餘站數…")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .addAction(0, "結束搭乘", stopPi)
            .build()
    }

    fun postAlightingAlert(context: Context, progress: RidingProgress) {
        if (!hasNotificationPermission(context)) return
        ensureChannels(context)
        val openTrainIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(MainActivity.EXTRA_OPEN_RIDING_TRAIN, progress.session.trainNo)
        }
        val pi = PendingIntent.getActivity(
            context,
            201,
            openTrainIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notif = NotificationCompat.Builder(context, CHANNEL_ALERTS)
            .setSmallIcon(R.drawable.ic_notif_train)
            .setContentTitle(progress.alightingAlertTitle)
            .setContentText(progress.alightingAlertBody)
            .setStyle(NotificationCompat.BigTextStyle().bigText(progress.alightingAlertBody))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setDefaults(NotificationCompat.DEFAULT_ALL)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setAutoCancel(true)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(pi)
            .build()
        runCatching { NotificationManagerCompat.from(context).notify(NOTIF_ID_ALIGHTING_ALERT, notif) }
    }

    /** 開車前後問「你在這班車上嗎？」：按「是」才開始搭乘中模式（審查 I8，不用位置）。 */
    fun postBoardingQuestion(
        context: Context,
        candidate: CandidateTrip,
        alightingStationId: String,
        originName: String,
        alightingName: String,
    ) {
        if (!hasNotificationPermission(context)) return
        ensureChannels(context)
        val trip = candidate.trip
        val label = "${trip.displayTypeName} ${trip.trainNo} 次"

        val confirmIntent = RidingForegroundService.startIntent(
            context = context,
            trainNo = trip.trainNo,
            typeName = trip.displayTypeName,
            originStationId = candidate.originStationId,
            alightingStationId = alightingStationId,
            manual = true,
        )
        val confirmPi = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            PendingIntent.getForegroundService(
                context,
                301,
                confirmIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        } else {
            PendingIntent.getService(
                context,
                301,
                confirmIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }

        val dismissIntent = Intent(context, RidingActionReceiver::class.java).apply {
            action = RidingActionReceiver.ACTION_DISMISS_CONFIRM
            putExtra(RidingActionReceiver.EXTRA_TRAIN_NO, trip.trainNo)
        }
        val dismissPi = PendingIntent.getBroadcast(
            context,
            302,
            dismissIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val dep = trip.stops.getOrNull(trip.indexOf(candidate.originStationId))?.departure
        val body = (dep?.let { "${TimeParser.format(it)} " } ?: "") +
            "$originName → $alightingName。按「是」開始顯示搭乘進度和下車提醒。"
        val notif = NotificationCompat.Builder(context, CHANNEL_ALERTS)
            .setSmallIcon(R.drawable.ic_notif_train)
            .setContentTitle("你在 $label 上嗎？")
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(confirmPi)
            .addAction(0, "是，我在車上", confirmPi)
            .addAction(0, "不是", dismissPi)
            .build()
        runCatching { NotificationManagerCompat.from(context).notify(NOTIF_ID_CONFIRM_BOARDING, notif) }
    }

    /** 沒到站就結束：問「有搭完嗎」，點開到搭車紀錄頁回答。 */
    fun postTripQuestion(context: Context, record: TripRecordEntity) {
        if (!hasNotificationPermission(context)) return
        ensureChannels(context)
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(MainActivity.EXTRA_OPEN_TRIPS, true)
        }
        val pi = PendingIntent.getActivity(
            context,
            401,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notif = NotificationCompat.Builder(context, CHANNEL_TRIPS)
            .setSmallIcon(R.drawable.ic_notif_train)
            .setContentTitle("${record.displayType} ${record.trainNo} 次，有搭完嗎？")
            .setContentText("${record.originName} → ${record.destName}，回答後才會列入搭車紀錄")
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()
        runCatching { NotificationManagerCompat.from(context).notify(NOTIF_ID_TRIP_QUESTION, notif) }
    }

    fun cancelTripQuestion(context: Context) {
        runCatching { NotificationManagerCompat.from(context).cancel(NOTIF_ID_TRIP_QUESTION) }
    }

    fun cancelAllRidingNotifications(context: Context) {
        val mgr = NotificationManagerCompat.from(context)
        runCatching { mgr.cancel(NOTIF_ID_ONGOING) }
        runCatching { mgr.cancel(NOTIF_ID_CONFIRM_BOARDING) }
    }

    fun cancelConfirmation(context: Context) {
        runCatching { NotificationManagerCompat.from(context).cancel(NOTIF_ID_CONFIRM_BOARDING) }
    }
}

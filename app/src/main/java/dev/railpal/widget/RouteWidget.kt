package dev.railpal.widget

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Build
import android.util.TypedValue
import android.widget.RemoteViews
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.AndroidRemoteViews
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
import androidx.glance.background
import androidx.glance.color.ColorProvider
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider as FixedColorProvider
import dev.railpal.R
import dev.railpal.RailPalApp
import dev.railpal.data.DataSourceException
import dev.railpal.data.LiveSnapshot
import dev.railpal.data.TraRepository
import dev.railpal.domain.CalendarBookingParser
import dev.railpal.domain.DayType
import dev.railpal.domain.PaidCalendarBooking
import dev.railpal.domain.RidingProgress
import dev.railpal.domain.RidingSession
import dev.railpal.domain.RidingTracker
import dev.railpal.domain.Station
import dev.railpal.domain.StationTools
import dev.railpal.domain.TimeParser
import dev.railpal.domain.RowLabels
import dev.railpal.domain.TraBookingV1Parser
import dev.railpal.domain.TrainEta
import dev.railpal.domain.TrainLive
import dev.railpal.domain.Trip
import dev.railpal.domain.WidgetBookingSelection
import dev.railpal.ui.MainActivity
import dev.railpal.ui.PinnedSummary
import dev.railpal.work.WidgetMidnightWorker
import dev.railpal.work.WidgetRefreshScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.concurrent.atomic.AtomicInteger

data class WidgetRow(
    val dep: String,
    val arr: String,
    val train: String,
    val delay: Int?,
    val transfer: Boolean,
    val isFavoriteTrain: Boolean = false,
    val trainType: String = WidgetThemeColors.trainTypeLabel(train.substringBefore(" ")),
    val trainNo: String = train.substringAfter(" ", ""),
    val scheduledArr: String = arr,
    /** 這一列的小標（你常搭／下一班／再下一班／轉乘方案）。 */
    val label: String = "",
    /** 轉乘各段（例：「① 區間 2253 → ② 自強3000 121」），直達為 null。 */
    val transferLegs: String? = null,
    /** 轉乘站與等待（例：「新竹轉車 · 等 9 分」），直達為 null。 */
    val transferStation: String? = null,
    /** 極小尺寸（2×2）用的一行轉乘摘要（例：「①121 → ②2173 臺中轉」）。 */
    val transferShort: String? = null,
) {
    val isDelayed: Boolean get() = TrainEta.isDelayed(delay)
    val heroArrText: String get() = if (isDelayed) "→ 預計 $arr" else "→ $arr"
    val compactArrText: String get() = "→$arr"
    /** 窄版主角卡抵達（誤點以紅字＋狀態膠囊表示，省略「預計」以免和小標擠在一起被截斷）。 */
    val narrowHeroArrText: String get() = "→ $arr"
    /** 窄版轉乘：每段一行（① 區間 2253 ／ ② 自強3000 121）。 */
    val transferLegsStacked: String? get() = transferLegs?.replace(" → ", "\n")
    val wideSecondaryArrText: String get() = if (isDelayed) "→預計$arr" else "→$arr"
}

data class WidgetRoute(
    val originId: String,
    val destId: String,
    val title: String,
    val reason: String,
    val rows: List<WidgetRow>,
    /** 沒有班次時的文字：只有當日時刻表確定沒車才是「今日已無班次」，否則「載入中…」／「稍後重試」。 */
    val emptyText: String = "載入中…",
)

/** 搭乘中模式的桌面 Widget 卡片資料（與 RidingStore / 快取 TrainLiveBoard 共用，0 額外 API 呼叫）。 */
data class WidgetRidingCard(
    val trainNo: String,
    val trainType: String,
    val alightingStationId: String,
    val alightingStationName: String,
    val scheduledArrival: String,
    val estimatedArrival: String,
    val delayMinutes: Int,
    val remainingStops: Int,
    val nextStopName: String?,
    val currentPositionText: String?,
) {
    val isDelayed: Boolean get() = TrainEta.isDelayed(delayMinutes)
    /** 單行預計抵達標題（例：「預計 00:09 抵 花壇」）。 */
    val etaHeadline: String get() = "預計 $estimatedArrival 抵 $alightingStationName"
    /** 窄版 2×3 第一行大字預計時間（例：「預計 00:09」）。 */
    val etaTimeLabel: String get() = "預計 $estimatedArrival"
    /** 窄版 2×3 第二行下車站（例：「抵 花壇」）。 */
    val destLabel: String get() = "抵 $alightingStationName"
    /** 剩餘站數與下一站摘要（例：「剩 4 站 · 下一站：苗栗」）。 */
    val stopsSummary: String
        get() = when {
            remainingStops > 0 && !nextStopName.isNullOrBlank() -> "剩 $remainingStops 站 · 下一站：$nextStopName"
            remainingStops > 0 -> "剩 $remainingStops 站"
            else -> "即將抵達 $alightingStationName"
        }
    val remainingStopsLabel: String
        get() = if (remainingStops > 0) "剩 $remainingStops 站" else "即將到站"
    val nextStopLabel: String?
        get() = nextStopName?.takeIf { it.isNotBlank() }?.let { "下一站：$it" }
    /** 寬版附註：目前位置與原表定時間。 */
    val wideDetailText: String?
        get() = buildList {
            currentPositionText?.takeIf { it.isNotBlank() }?.let { add("目前：$it") }
            if (isDelayed && scheduledArrival != estimatedArrival) add("原表定 $scheduledArrival")
        }.takeIf { it.isNotEmpty() }?.joinToString(" · ")
}

/** 點擊搭乘中或預訂 Widget 開啟班次詳情頁的 Intent 參數規格（純 Kotlin，便於單元測試驗證）。 */
data class WidgetRidingDetailTarget(
    val packageName: String,
    val className: String,
    val extras: Map<String, String>,
)

/** 行事曆預訂「即將搭乘」的桌面 Widget 卡片資料（前一天 18:00 起與乘車當天優先顯示）。 */
data class WidgetBookingCard(
    val bookingCode: String,
    val rideDate: LocalDate,
    val dayBadge: String,
    val originId: String,
    val originName: String,
    val destId: String,
    val destName: String,
    val trainNo: String,
    val trainType: String,
    val depTime: String,
    val scheduledArr: String,
    val estimatedArr: String,
    val delayMinutes: Int?,
    val unpaid: Boolean,
) {
    val isDelayed: Boolean get() = TrainEta.isDelayed(delayMinutes)
    val routeTitle: String get() = "$originName → $destName"
    val etaArrText: String get() = if (isDelayed) "→ 預計 $estimatedArr" else "→ $estimatedArr"
    val dateShort: String get() = "${rideDate.monthValue}/${rideDate.dayOfMonth}"
}

/** `TRA_BOOKING_V1` 已付款訂票單段 Widget 顯示資料（純記憶體、合併現有快取誤點）。 */
data class WidgetPaidBookingLeg(
    val trainType: String,
    val trainNo: String,
    val from: String,
    val to: String,
    val depTime: String,
    val scheduledArr: String,
    val estimatedArr: String,
    val delayMinutes: Int?,
    val reserved: Boolean,
    val seat: String?,
) {
    val isDelayed: Boolean get() = TrainEta.isDelayed(delayMinutes)
    val compactRouteText: String get() = "$from→$to"
    val wideRouteText: String get() = "$from → $to"
    val timeRangeText: String get() = if (isDelayed) "$depTime→預計$estimatedArr" else "$depTime → $estimatedArr"
    val heroArrText: String get() = if (isDelayed) "→ 預計 $estimatedArr" else "→ $estimatedArr"
}

/** `TRA_BOOKING_V1` 已付款訂票桌面 Widget 卡片資料（出發前 24h ～ 抵達後 30m 顯示）。 */
data class WidgetPaidBookingCard(
    val bookingCode: String,
    val rideDate: LocalDate,
    val dateLabel: String,
    val compactDateLabel: String,
    val countdownText: String,
    val routeTitle: String,
    val legs: List<WidgetPaidBookingLeg>,
    val transferSummaries: List<String>,
    val detailTrainNo: String,
    val detailOriginId: String?,
    val detailDestId: String?,
    val detailDate: LocalDate,
) {
    val isTransfer: Boolean get() = legs.size > 1
    val shortDateLabel: String get() = "${rideDate.monthValue}/${rideDate.dayOfMonth}"
}

data class WidgetState(
    val dayTypeLabel: String,
    val routes: List<WidgetRoute>,
    val updated: String,
    val mock: Boolean,
    val error: String?,
    val riding: WidgetRidingCard? = null,
    val paidBooking: WidgetPaidBookingCard? = null,
    val upcomingBooking: WidgetBookingCard? = null,
) {
    val isRiding: Boolean get() = riding != null
    val hasPaidBooking: Boolean get() = riding == null && paidBooking != null
    val hasUpcomingBooking: Boolean get() = riding == null && paidBooking == null && upcomingBooking != null
}

private object GlancePalette {
    val container = ColorProvider(day = WidgetThemeColors.containerDay, night = WidgetThemeColors.containerNight)
    val card = ColorProvider(day = WidgetThemeColors.cardDay, night = WidgetThemeColors.cardNight)
    val heroCard = ColorProvider(day = WidgetThemeColors.heroCardDay, night = WidgetThemeColors.heroCardNight)
    val accent = ColorProvider(day = WidgetThemeColors.accentDay, night = WidgetThemeColors.accentNight)
    val textPrimary = ColorProvider(day = WidgetThemeColors.textPrimaryDay, night = WidgetThemeColors.textPrimaryNight)
    val textSecondary = ColorProvider(day = WidgetThemeColors.textSecondaryDay, night = WidgetThemeColors.textSecondaryNight)
    val tagBg = ColorProvider(day = WidgetThemeColors.tagBgDay, night = WidgetThemeColors.tagBgNight)
    val refreshBg = ColorProvider(day = WidgetThemeColors.refreshBgDay, night = WidgetThemeColors.refreshBgNight)
    val transferBg = ColorProvider(day = WidgetThemeColors.transferBgDay, night = WidgetThemeColors.transferBgNight)
    val transferText = ColorProvider(day = WidgetThemeColors.transferTextDay, night = WidgetThemeColors.transferTextNight)
    val star = ColorProvider(day = WidgetThemeColors.starDay, night = WidgetThemeColors.starNight)
    val onTimeBg = ColorProvider(day = WidgetThemeColors.onTimeBgDay, night = WidgetThemeColors.onTimeBgNight)
    val onTimeText = ColorProvider(day = WidgetThemeColors.onTimeTextDay, night = WidgetThemeColors.onTimeTextNight)
    val lateBg = ColorProvider(day = WidgetThemeColors.lateBgDay, night = WidgetThemeColors.lateBgNight)
    val lateText = ColorProvider(day = WidgetThemeColors.lateTextDay, night = WidgetThemeColors.lateTextNight)
    val badgeBg = ColorProvider(day = WidgetThemeColors.bookingBadgeBgDay, night = WidgetThemeColors.bookingBadgeBgNight)
    val unpaidBg = ColorProvider(day = WidgetThemeColors.unpaidBgDay, night = WidgetThemeColors.unpaidBgNight)
    val white = FixedColorProvider(Color.White)
}

class RouteWidget : GlanceAppWidget() {

    override val sizeMode: SizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val localOnly = localOnlyDepth.get() > 0
        val state = load(context, allowLiveFetch = !localOnly)
        provideContent { Content(state) }
    }

    private suspend fun load(context: Context, allowLiveFetch: Boolean): WidgetState {
        val repo = RailPalApp.repo(context)
        val now = TraRepository.now()
        val dayType = repo.dayType(now.toLocalDate())
        repo.settings.setLastWidgetDayState("${now.toLocalDate()}:${dayType.name}")
        val live = if (allowLiveFetch) repo.live() else repo.cachedLive()
        return buildState(repo, dayType, live, "%02d:%02d".format(now.hour, now.minute))
    }

    companion object {
        /** 目前的系統字體大小；由 [RailPalApp] 在改變時更新。 */
        private val fontScale = mutableFloatStateOf(0f)

        /** 系統字體大小改變：立刻重排（純本機，0 次 TDX 呼叫）。 */
        suspend fun onFontScaleChanged(context: Context, scale: Float) {
            fontScale.floatValue = scale
            updateAllLocalOnly(context)
        }

        /** > 0 時，provideGlance 只用本機時刻表與快取即時資料（0 TDX API 呼叫；支援多張 Widget 同時刷新）。 */
        private val localOnlyDepth = AtomicInteger(0)

        fun shortType(t: String) = WidgetThemeColors.trainTypeLabel(t)

        /** 點擊搭乘中 Widget 開啟 MainActivity 班次詳情頁的 Intent 規格。 */
        fun ridingDetailTarget(trainNo: String): WidgetRidingDetailTarget =
            WidgetRidingDetailTarget(
                packageName = "dev.railpal",
                className = MainActivity::class.java.name,
                extras = mapOf(MainActivity.EXTRA_OPEN_RIDING_TRAIN to trainNo),
            )

        /** 建立點擊搭乘中 Widget 開啟該班次詳情頁的 Intent。 */
        fun ridingDetailIntent(trainNo: String): Intent {
            val target = ridingDetailTarget(trainNo)
            return Intent().setClassName(target.packageName, target.className).apply {
                addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                target.extras.forEach { (k, v) -> putExtra(k, v) }
            }
        }

        /** 點擊預訂「即將搭乘」Widget 開啟該班次詳情頁的 Intent 規格。 */
        fun bookingDetailTarget(card: WidgetBookingCard): WidgetRidingDetailTarget =
            WidgetRidingDetailTarget(
                packageName = "dev.railpal",
                className = MainActivity::class.java.name,
                extras = mapOf(
                    MainActivity.EXTRA_OPEN_BOOKING_TRAIN to card.trainNo,
                    MainActivity.EXTRA_OPEN_BOOKING_ORIGIN to card.originId,
                    MainActivity.EXTRA_OPEN_BOOKING_DEST to card.destId,
                    MainActivity.EXTRA_OPEN_BOOKING_DATE to card.rideDate.toString(),
                ),
            )

        /** 建立點擊預訂「即將搭乘」Widget 開啟該班次詳情頁的 Intent。 */
        fun bookingDetailIntent(card: WidgetBookingCard): Intent {
            val target = bookingDetailTarget(card)
            return Intent().setClassName(target.packageName, target.className).apply {
                addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                target.extras.forEach { (k, v) -> putExtra(k, v) }
            }
        }

        /** 點擊 `TRA_BOOKING_V1` 已付款訂票 Widget 開啟班次詳情頁的 Intent 規格。 */
        fun paidBookingDetailTarget(card: WidgetPaidBookingCard): WidgetRidingDetailTarget {
            val extras = LinkedHashMap<String, String>()
            extras[MainActivity.EXTRA_OPEN_BOOKING_TRAIN] = card.detailTrainNo
            card.detailOriginId?.let { extras[MainActivity.EXTRA_OPEN_BOOKING_ORIGIN] = it }
            card.detailDestId?.let { extras[MainActivity.EXTRA_OPEN_BOOKING_DEST] = it }
            extras[MainActivity.EXTRA_OPEN_BOOKING_DATE] = card.detailDate.toString()
            return WidgetRidingDetailTarget(
                packageName = "dev.railpal",
                className = MainActivity::class.java.name,
                extras = extras,
            )
        }

        /** 建立點擊 `TRA_BOOKING_V1` 已付款訂票 Widget 開啟班次詳情頁的 Intent。 */
        fun paidBookingDetailIntent(card: WidgetPaidBookingCard): Intent {
            val target = paidBookingDetailTarget(card)
            return Intent().setClassName(target.packageName, target.className).apply {
                addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                target.extras.forEach { (k, v) -> putExtra(k, v) }
            }
        }

        /**
         * 由 [PaidCalendarBooking] 建構桌面 Widget 的已付款訂票卡片資料：
         * - 沿用現有 [LiveSnapshot] 依 `train_no` 合併誤點與加誤點 ETA（0 額外 TDX API 呼叫）。
         * - `seat` 僅非空才帶入，為 `null` 時不顯示座位。
         */
        fun buildPaidBookingCard(
            booking: PaidCalendarBooking,
            now: LocalDateTime,
            live: LiveSnapshot? = null,
            stations: List<Station> = emptyList(),
        ): WidgetPaidBookingCard {
            val today = now.toLocalDate()
            val stationIndex = buildMap {
                for (s in stations) {
                    val key = StationTools.normalize(s.name)
                    if (key.isNotEmpty() && key !in this) put(key, s)
                }
            }
            val liveMap = live?.usableTrains().orEmpty()
            val legCards = booking.legs.map { leg ->
                val isOperatingToday = leg.departDateTime.toLocalDate() == today || leg.arriveDateTime.toLocalDate() == today
                val trainLive = if (isOperatingToday) {
                    liveMap[leg.trainNo] ?: liveMap[leg.trainNo.trimStart('0').ifEmpty { "0" }]
                } else null
                val delay = trainLive?.delayMinutes?.coerceAtLeast(0)
                val arrMin = leg.arriveDateTime.hour * 60 + leg.arriveDateTime.minute
                val estimatedArr = if (delay != null && delay > 0) {
                    TrainEta.formatEstimatedTime(arrMin, delay)
                } else {
                    leg.arriveTimeText
                }
                WidgetPaidBookingLeg(
                    trainType = WidgetThemeColors.trainTypeLabel(leg.trainType),
                    trainNo = leg.trainNo,
                    from = leg.from,
                    to = leg.to,
                    depTime = leg.departTimeText,
                    scheduledArr = leg.arriveTimeText,
                    estimatedArr = estimatedArr,
                    delayMinutes = delay,
                    reserved = leg.reserved,
                    seat = leg.seat,
                )
            }

            val primary = booking.primaryDetailLeg
            val detailOriginId = CalendarBookingParser.matchStation(primary.from, stationIndex)?.id
            val detailDestId = CalendarBookingParser.matchStation(primary.to, stationIndex)?.id

            return WidgetPaidBookingCard(
                bookingCode = booking.bookingCode,
                rideDate = booking.date,
                dateLabel = TraBookingV1Parser.formatDateWithWeekday(booking.date),
                compactDateLabel = TraBookingV1Parser.formatCompactDateWithWeekday(booking.date),
                countdownText = TraBookingV1Parser.formatCountdown(booking, now),
                routeTitle = booking.routeTitle,
                legs = legCards,
                transferSummaries = booking.transfers.map { it.summaryText },
                detailTrainNo = primary.trainNo,
                detailOriginId = detailOriginId,
                detailDestId = detailDestId,
                detailDate = primary.departDateTime.toLocalDate(),
            )
        }

        /** 由 [WidgetBookingSelection] 建構桌面 Widget 的「即將搭乘」卡片資料（支援誤點與跨午夜 ETA）。 */
        fun buildBookingCard(
            selection: WidgetBookingSelection,
            live: TrainLive? = null,
        ): WidgetBookingCard? {
            val leg = selection.trip.directLeg ?: return null
            val b = selection.trip.booking
            val delay = if (selection.isToday) live?.delayMinutes?.coerceAtLeast(0) else null
            val scheduledArr = TimeParser.format(leg.arrival)
            val estimatedArr = TrainEta.formatEstimatedTime(leg.arrival, delay)
            return WidgetBookingCard(
                bookingCode = b.bookingCode,
                rideDate = b.rideDate,
                dayBadge = selection.badgeLabel,
                originId = b.origin.id,
                originName = b.origin.name,
                destId = b.dest.id,
                destName = b.dest.name,
                trainNo = leg.trip.trainNo,
                trainType = WidgetThemeColors.trainTypeLabel(leg.trip.displayTypeName),
                depTime = TimeParser.format(leg.departure),
                scheduledArr = scheduledArr,
                estimatedArr = estimatedArr,
                delayMinutes = delay,
                unpaid = b.unpaid,
            )
        }

        /** 由已計算好的 [RidingProgress] 轉為桌面 Widget 搭乘中卡片資料。 */
        fun buildRidingCard(progress: RidingProgress): WidgetRidingCard = WidgetRidingCard(
            trainNo = progress.session.trainNo,
            trainType = WidgetThemeColors.trainTypeLabel(progress.displayTypeName),
            alightingStationId = progress.session.alightingStationId,
            alightingStationName = progress.alightingStationName,
            scheduledArrival = progress.scheduledArrivalText,
            estimatedArrival = progress.estimatedArrivalText,
            delayMinutes = progress.delayMinutes,
            remainingStops = progress.remainingStops,
            nextStopName = progress.nextStopName,
            currentPositionText = progress.currentPositionText,
        )

        /**
         * 依 [RidingSession]、本機班次時刻與快取即時動態建構搭乘中 Widget 卡片（純 Kotlin、0 API 呼叫）。
         * 自動加上誤點並正確處理跨午夜（例如 23:49 + 20 分 = 00:09）。
         */
        fun buildRidingCard(
            session: RidingSession,
            trip: Trip?,
            stationsById: Map<String, Station>,
            live: TrainLive?,
            nowMin: Int,
            fallbackProgress: RidingProgress? = null,
        ): WidgetRidingCard {
            if (trip != null) {
                val progress = RidingTracker.evaluate(
                    session = session,
                    trip = trip,
                    stationsById = stationsById,
                    live = live,
                    nowMin = nowMin,
                )
                return buildRidingCard(progress)
            }
            if (fallbackProgress != null &&
                fallbackProgress.session.trainNo == session.trainNo &&
                fallbackProgress.session.alightingStationId == session.alightingStationId
            ) {
                return buildRidingCard(fallbackProgress)
            }
            val delay = (live?.delayMinutes ?: 0).coerceAtLeast(0)
            val alightingName = stationsById[session.alightingStationId]?.name ?: session.alightingStationId
            return WidgetRidingCard(
                trainNo = session.trainNo,
                trainType = WidgetThemeColors.trainTypeLabel(session.displayTypeName),
                alightingStationId = session.alightingStationId,
                alightingStationName = alightingName,
                scheduledArrival = "--:--",
                estimatedArrival = "--:--",
                delayMinutes = delay,
                remainingStops = 0,
                nextStopName = null,
                currentPositionText = live?.positionText,
            )
        }

        /**
         * 依嚴格優先序切換 Widget 顯示狀態：
         * 1. 搭乘中車次（riding）
         * 2. 行事曆已付款訂票（paidBooking：`TRA_BOOKING_V1`，出發前 24h ～ 抵達後 30m）
         * 3. 行事曆付款提醒備援（upcomingBooking：無 `TRA_BOOKING_V1` 時適用）
         * 4. 原本放假自動切換的最愛路線（routes）
         */
        fun resolveWidgetState(
            dayTypeLabel: String,
            updated: String,
            mock: Boolean,
            error: String?,
            routes: List<WidgetRoute>,
            riding: WidgetRidingCard?,
            upcomingBooking: WidgetBookingCard? = null,
            paidBooking: WidgetPaidBookingCard? = null,
        ): WidgetState = when {
            riding != null -> WidgetState(
                dayTypeLabel = dayTypeLabel,
                routes = emptyList(),
                updated = updated,
                mock = mock,
                error = error,
                riding = riding,
                paidBooking = null,
                upcomingBooking = null,
            )
            paidBooking != null -> WidgetState(
                dayTypeLabel = dayTypeLabel,
                routes = emptyList(),
                updated = updated,
                mock = mock,
                error = error,
                riding = null,
                paidBooking = paidBooking,
                upcomingBooking = null,
            )
            upcomingBooking != null -> WidgetState(
                dayTypeLabel = dayTypeLabel,
                routes = emptyList(),
                updated = updated,
                mock = mock,
                error = error,
                riding = null,
                paidBooking = null,
                upcomingBooking = upcomingBooking,
            )
            else -> WidgetState(
                dayTypeLabel = dayTypeLabel,
                routes = routes,
                updated = updated,
                mock = mock,
                error = error,
                riding = null,
                paidBooking = null,
                upcomingBooking = null,
            )
        }

        /** 依班次表定時刻與即時誤點組裝單列 WidgetRow（抵達時間自動加上誤點並處理跨午夜）。 */
        fun buildRow(
            scheduledDepMin: Int,
            scheduledArrMin: Int,
            rawTypeName: String,
            trainNo: String,
            delayMinutes: Int?,
            transfer: Boolean,
            isFavoriteTrain: Boolean = false,
            label: String = "",
            transferLegs: String? = null,
            transferStation: String? = null,
            transferShort: String? = null,
        ): WidgetRow {
            val shortType = WidgetThemeColors.trainTypeLabel(rawTypeName)
            val scheduledArr = TimeParser.format(scheduledArrMin)
            val estimatedArr = TrainEta.formatEstimatedTime(scheduledArrMin, delayMinutes)
            return WidgetRow(
                dep = TimeParser.format(scheduledDepMin),
                arr = estimatedArr,
                train = "$shortType $trainNo",
                delay = delayMinutes,
                transfer = transfer,
                isFavoriteTrain = isFavoriteTrain,
                trainType = shortType,
                trainNo = trainNo,
                scheduledArr = scheduledArr,
                label = label,
                transferLegs = transferLegs,
                transferStation = transferStation,
                transferShort = transferShort,
            )
        }

        /** 建立指定日期類型的 Widget 畫面狀態（純本機或使用傳入的 live，供 Widget 與設定頁預覽共用）。 */
        suspend fun buildState(
            repo: TraRepository,
            dayType: DayType,
            live: LiveSnapshot? = repo.cachedLive(),
            updated: String = TraRepository.now().let { "%02d:%02d".format(it.hour, it.minute) },
            includeRiding: Boolean = true,
            includeBooking: Boolean = true,
        ): WidgetState = try {
            val mock = repo.isMock()
            val ridingSession = if (includeRiding) repo.ridingStore.session.value else null
            if (ridingSession != null) {
                val now = TraRepository.now()
                val today = now.toLocalDate()
                val nowMin = now.hour * 60 + now.minute
                val trip = runCatching {
                    repo.trainByNo(ridingSession.trainNo, today) ?: repo.trainByNo(ridingSession.trainNo, today.minusDays(1))
                }.getOrNull()
                val stationsById = runCatching { repo.stations().associateBy { it.id } }.getOrDefault(emptyMap())
                val trainLive = live?.usableTrains()?.get(ridingSession.trainNo)
                val ridingCard = buildRidingCard(
                    session = ridingSession,
                    trip = trip,
                    stationsById = stationsById,
                    live = trainLive,
                    nowMin = nowMin,
                    fallbackProgress = repo.ridingStore.progress.value,
                )
                resolveWidgetState(
                    dayTypeLabel = dayType.label,
                    updated = updated,
                    mock = mock,
                    error = live?.error,
                    routes = emptyList(),
                    riding = ridingCard,
                )
            } else {
                val now = TraRepository.now()
                val paidList = if (includeBooking) {
                    runCatching { repo.scanPaidCalendarBookings(now.toLocalDateTime()) }.getOrDefault(emptyList())
                } else emptyList()
                val activePaid = if (includeBooking) {
                    TraBookingV1Parser.selectActiveBooking(paidList, now)
                } else null
                val paidCard = activePaid?.let { booking ->
                    val stations = runCatching { repo.stations() }.getOrDefault(emptyList())
                    buildPaidBookingCard(booking, now.toLocalDateTime(), live, stations)
                }
                if (paidCard != null) {
                    resolveWidgetState(
                        dayTypeLabel = dayType.label,
                        updated = updated,
                        mock = mock,
                        error = live?.error,
                        routes = emptyList(),
                        riding = null,
                        paidBooking = paidCard,
                    )
                } else {
                    val bookingSel = if (includeBooking) {
                        runCatching { repo.activeWidgetBooking(now, live, paidList) }.getOrNull()
                    } else null
                    val bookingCard = bookingSel?.let { sel ->
                        val trainNo = sel.trip.trainNo
                        buildBookingCard(sel, trainNo?.let { live?.usableTrains()?.get(it) })
                    }
                    if (bookingCard != null) {
                        resolveWidgetState(
                            dayTypeLabel = dayType.label,
                            updated = updated,
                            mock = mock,
                            error = live?.error,
                            routes = emptyList(),
                            riding = null,
                            upcomingBooking = bookingCard,
                        )
                    } else {
                        val selected = repo.selectedWidgetRoutes(dayType).take(2)
                        val stationNames = if (selected.isEmpty()) emptyMap() else
                            runCatching { repo.stations().associate { it.id to it.name } }.getOrDefault(emptyMap())
                        val routes = selected.map { sel ->
                            val r = sel.route
                            val up = repo.upcoming(r.originId, r.destId, 4, live, prioritizeFavorites = true)
                            val labels = RowLabels.labels(up.options.map { it.journey }, up.favoriteTrainNos)
                            WidgetRoute(
                                originId = r.originId,
                                destId = r.destId,
                                title = r.title,
                                reason = sel.reason,
                                rows = up.options.mapIndexed { idx, o ->
                                    val first = o.journey.legs.first()
                                    buildRow(
                                        scheduledDepMin = o.journey.departure,
                                        scheduledArrMin = o.journey.arrival,
                                        rawTypeName = first.trip.typeName,
                                        trainNo = first.trip.trainNo,
                                        delayMinutes = live?.usableTrains()?.get(first.trip.trainNo)?.delayMinutes,
                                        transfer = !o.journey.isDirect,
                                        isFavoriteTrain = o.journey.isDirect && first.trip.trainNo in up.favoriteTrainNos,
                                        label = labels[idx],
                                        transferLegs = RowLabels.transferLegsText(o.journey),
                                        transferStation = RowLabels.transferStationText(o.journey) { stationNames[it] },
                                        transferShort = RowLabels.transferShortText(o.journey) { stationNames[it] },
                                    )
                                },
                                emptyText = PinnedSummary(r, up).emptyText,
                            )
                        }
                        resolveWidgetState(
                            dayTypeLabel = dayType.label,
                            updated = updated,
                            mock = mock,
                            error = live?.error,
                            routes = routes,
                            riding = null,
                        )
                    }
                }
            }
        } catch (e: DataSourceException) {
            WidgetState(dayType.label, emptyList(), updated, false, e.message)
        }

        suspend fun hasActiveWidgets(context: Context): Boolean =
            runCatching { GlanceAppWidgetManager(context).getGlanceIds(RouteWidget::class.java).isNotEmpty() }.getOrDefault(false)

        /** 正常刷新（含最多 1 次即時動態；桌面無 Widget 時不動作）。 */
        suspend fun updateAll(context: Context) {
            if (!hasActiveWidgets(context)) return
            RouteWidget().updateAll(context)
        }

        /** 純本機刷新（0 次 TDX API 呼叫）：用於每日 00:00、放假狀態切換、規則與最愛變更、搭乘中同步。 */
        suspend fun updateAllLocalOnly(context: Context) {
            if (!hasActiveWidgets(context)) return
            localOnlyDepth.incrementAndGet()
            try {
                RouteWidget().updateAll(context)
            } finally {
                localOnlyDepth.decrementAndGet()
            }
        }

        /** 若今天日期或放假狀態與上次不同，立即用本機資料更新 Widget（0 次 TDX API 呼叫）。 */
        suspend fun updateIfDayStateChanged(context: Context) {
            val repo = RailPalApp.repo(context)
            val today = TraRepository.now().toLocalDate()
            val cur = "$today:${repo.dayType(today).name}"
            if (repo.settings.lastWidgetDayState() != cur) {
                repo.settings.setLastWidgetDayState(cur)
                updateAllLocalOnly(context)
            }
        }
    }

    @Composable
    internal fun Content(s: WidgetState) {
        val size = LocalSize.current
        val w = size.width.value
        val h = size.height.value
        // 車票與搭乘中：先量字寬再決定怎麼排，座位與站名不會被切成「…」
        fontScale.floatValue // 讀一下：系統字體改變時，還開著的小工具會立刻重排
        val metrics = PaintTextMetrics(LocalContext.current)
        when {
            s.riding != null -> {
                PlanContent(
                    TicketWidgetPlanner.riding(s.riding, s.updated, s.mock, w, h, metrics),
                    actionStartActivity(ridingDetailIntent(s.riding.trainNo)),
                    metrics,
                )
                return
            }
            s.paidBooking != null -> {
                PlanContent(
                    TicketWidgetPlanner.ticket(TicketWidgetPlanner.of(s.paidBooking, s.updated), w, h, metrics),
                    actionStartActivity(paidBookingDetailIntent(s.paidBooking)),
                    metrics,
                )
                return
            }
            s.upcomingBooking != null -> {
                PlanContent(
                    TicketWidgetPlanner.ticket(TicketWidgetPlanner.of(s.upcomingBooking, s.updated), w, h, metrics),
                    actionStartActivity(bookingDetailIntent(s.upcomingBooking)),
                    metrics,
                )
                return
            }
        }
        val spec = WidgetLayoutSpec.from(size)
        Column(
            modifier = GlanceModifier
                .fillMaxSize()
                .background(GlancePalette.container)
                .cornerRadius(22.dp)
                .padding(spec.outerPaddingDp.dp),
        ) {
            when {
                s.routes.isEmpty() -> EmptyStateContent(s, spec)
                else -> {
                    val (routeCount, maxRows) = spec.routeSlice(s.routes.size)
                    val visibleRoutes = s.routes.take(routeCount)
                    visibleRoutes.forEachIndexed { idx, route ->
                        val topGap = if (idx == 0) 0.dp else 10.dp
                        RouteSection(
                            route = route,
                            state = s,
                            spec = spec,
                            maxRows = maxRows,
                            isPrimaryRoute = idx == 0,
                            modifier = GlanceModifier.fillMaxWidth().padding(top = topGap),
                        )
                    }
                }
            }
        }
    }

    /** 照 [WidgetPlan] 畫出車票／搭乘中卡片；要放什麼、多大都由規劃決定，這裡不再自行加字。 */
    @Composable
    private fun PlanContent(plan: WidgetPlan, open: androidx.glance.action.Action, metrics: PaintTextMetrics) {
        Column(
            modifier = GlanceModifier
                .fillMaxSize()
                .background(GlancePalette.container)
                .cornerRadius(22.dp)
                .padding(plan.outerPaddingDp.dp)
                .clickable(open),
        ) {
            // RemoteViews 每層最多 10 個子項目，超過就再包一層
            plan.blocks.chunked(10).forEach { group ->
                Column(modifier = GlanceModifier.fillMaxWidth()) { group.forEach { PlanBlockView(it, metrics) } }
            }
        }
    }

    @Composable
    private fun PlanBlockView(block: PlanBlock, metrics: PaintTextMetrics) {
        val base = GlanceModifier.fillMaxWidth()
        val card = when (block.style) {
            BlockStyle.PLAIN -> base
            BlockStyle.HERO -> base.background(GlancePalette.heroCard).cornerRadius(16.dp)
            BlockStyle.CARD -> base.background(GlancePalette.card).cornerRadius(14.dp)
        }
        Box(modifier = GlanceModifier.fillMaxWidth().padding(top = block.gapTopDp.dp)) {
            Column(modifier = card.padding(horizontal = block.padHDp.dp, vertical = block.padVDp.dp)) {
                block.rows.withIndex().chunked(10).forEach { group ->
                    Column(modifier = GlanceModifier.fillMaxWidth()) {
                        group.forEach { (i, row) -> PlanRowView(row, if (i == 0) 0 else block.rowGapDp, metrics) }
                    }
                }
            }
        }
    }

    @Composable
    private fun PlanRowView(row: PlanRow, topGapDp: Int, metrics: PaintTextMetrics) {
        Row(
            modifier = GlanceModifier.fillMaxWidth().padding(top = topGapDp.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalAlignment = if (row.centered) Alignment.CenterHorizontally else Alignment.Start,
        ) {
            val firstEnd = row.segs.indexOfFirst { it.end }
            row.segs.forEachIndexed { i, seg ->
                if (i == firstEnd) Spacer(GlanceModifier.defaultWeight())
                Box(modifier = GlanceModifier.padding(start = seg.gapDp.dp)) { PlanSegView(seg, metrics) }
            }
        }
    }

    @Composable
    private fun PlanSegView(seg: PlanSeg, metrics: PaintTextMetrics) {
        if (seg.style == PlanStyle.REFRESH) {
            RefreshCircleButton(compact = true)
            return
        }
        val (day, night) = with(WidgetThemeColors) {
            when (seg.style) {
                PlanStyle.PRIMARY -> textPrimaryDay to textPrimaryNight
                PlanStyle.SECONDARY -> textSecondaryDay to textSecondaryNight
                PlanStyle.ACCENT, PlanStyle.SEAT, PlanStyle.CONNECTOR -> accentDay to accentNight
                PlanStyle.LATE, PlanStyle.STATUS_LATE -> lateTextDay to lateTextNight
                PlanStyle.STATUS_OK -> onTimeTextDay to onTimeTextNight
                PlanStyle.UNPAID -> unpaidTextDay to unpaidTextNight
                else -> Color.White to Color.White
            }
        }
        val background = when (seg.style) {
            PlanStyle.SEAT, PlanStyle.CONNECTOR -> GlancePalette.tagBg
            PlanStyle.TRAIN_TYPE -> FixedColorProvider(WidgetThemeColors.trainTypeColor(seg.text))
            PlanStyle.STATUS_OK -> GlancePalette.onTimeBg
            PlanStyle.STATUS_LATE -> GlancePalette.lateBg
            PlanStyle.BADGE -> GlancePalette.badgeBg
            PlanStyle.UNPAID -> GlancePalette.unpaidBg
            else -> null
        }
        val radius = if (seg.style == PlanStyle.SEAT || seg.style == PlanStyle.TRAIN_TYPE) 6.dp else 999.dp
        val box = if (background == null) GlanceModifier else GlanceModifier.background(background).cornerRadius(radius)
        Box(modifier = box.padding(horizontal = seg.style.padH.dp, vertical = seg.style.padV.dp)) {
            AndroidRemoteViews(planText(LocalContext.current, seg, metrics.sizeDp(seg.sp), day, night))
        }
    }

    /**
     * 字級用 dp 交給桌面，不用 sp：sp 會由桌面依當下的系統字體再放大一次，
     * 字體剛改變時就會用新字體畫舊版面，把座位擠掉。系統字體大小已算進 [sizeDp]。
     */
    private fun planText(context: Context, seg: PlanSeg, sizeDp: Float, day: Color, night: Color): RemoteViews =
        RemoteViews(context.packageName, R.layout.widget_plan_text).apply {
            val id = R.id.widget_plan_text
            setTextViewText(id, seg.text)
            setTextViewTextSize(id, TypedValue.COMPLEX_UNIT_DIP, sizeDp)
            // 座位萬一量測有誤差也寧可折行，不出現「…」
            setInt(id, "setMaxLines", if (seg.style == PlanStyle.SEAT) 3 else 1)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                setColorInt(id, "setTextColor", day.toArgb(), night.toArgb())
            } else {
                val dark = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
                setTextColor(id, (if (dark) night else day).toArgb())
            }
        }

    @Composable
    private fun EmptyStateContent(s: WidgetState, spec: WidgetLayoutSpec) {
        val openHome = actionStartActivity<MainActivity>()
        Row(
            modifier = GlanceModifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "台鐵時刻表",
                style = TextStyle(
                    color = GlancePalette.textPrimary,
                    fontSize = spec.routeTitleSp.sp,
                    fontWeight = FontWeight.Bold,
                ),
                maxLines = 1,
                modifier = GlanceModifier.defaultWeight().clickable(openHome),
            )
            RefreshCircleButton(compact = !spec.isWide)
        }
        Box(
            modifier = GlanceModifier
                .fillMaxSize()
                .padding(top = 8.dp),
        ) {
            Column(
                modifier = GlanceModifier
                    .fillMaxSize()
                    .background(GlancePalette.card)
                    .cornerRadius(16.dp)
                    .padding(14.dp)
                    .clickable(openHome),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = s.error ?: "尚未設定最愛路線",
                    style = TextStyle(
                        color = GlancePalette.textPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                    ),
                    maxLines = 2,
                )
                Text(
                    text = "打開 App 加入最愛路線，即時顯示下一班車與誤點。",
                    style = TextStyle(
                        color = GlancePalette.textSecondary,
                        fontSize = 12.sp,
                    ),
                    maxLines = 2,
                    modifier = GlanceModifier.padding(top = 4.dp),
                )
                Box(
                    modifier = GlanceModifier
                        .padding(top = 10.dp)
                        .background(GlancePalette.tagBg)
                        .cornerRadius(999.dp)
                        .padding(horizontal = 12.dp, vertical = 5.dp),
                ) {
                    Text(
                        text = "前往設定",
                        style = TextStyle(
                            color = GlancePalette.accent,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                        ),
                        maxLines = 1,
                    )
                }
            }
        }
    }

    @Composable
    private fun RouteSection(
        route: WidgetRoute,
        state: WidgetState,
        spec: WidgetLayoutSpec,
        maxRows: Int,
        isPrimaryRoute: Boolean,
        modifier: GlanceModifier,
    ) {
        val openRoute = actionStartActivity(
            Intent().setClassName("dev.railpal", MainActivity::class.java.name)
                .putExtra(MainActivity.EXTRA_ORIGIN, route.originId)
                .putExtra(MainActivity.EXTRA_DEST, route.destId),
        )
        val badgeLabel = buildString {
            append(route.reason.ifBlank { state.dayTypeLabel })
            if (state.mock && isPrimaryRoute) append(" · 示範")
        }
        val updatedText = WidgetLayoutSpec.updatedLabel(state.updated)
        val titleSp = spec.titleSpFor(route.title) - if (isPrimaryRoute) 0 else 2

        Column(modifier = modifier) {
            // 標頭第 1 列：完整路線名（太長自動縮字、最多兩行，不出現「...」）＋重整鈕
            Row(
                modifier = GlanceModifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = route.title,
                    style = TextStyle(
                        color = GlancePalette.textPrimary,
                        fontSize = titleSp.sp,
                        fontWeight = FontWeight.Bold,
                    ),
                    maxLines = 2,
                    modifier = GlanceModifier.defaultWeight().clickable(openRoute),
                )
                if (isPrimaryRoute) {
                    Box(modifier = GlanceModifier.padding(start = 6.dp)) {
                        RefreshCircleButton(compact = !spec.isWide)
                    }
                }
            }

            // 標頭第 2 列：為什麼顯示這條路線（例：上班日／常查路線）＋「11:52 更新」
            if (spec.showHeaderMetaRow) {
                Row(
                    modifier = GlanceModifier.fillMaxWidth().padding(top = 3.dp).clickable(openRoute),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    DayTagPill(badgeLabel)
                    Spacer(GlanceModifier.defaultWeight())
                    if (isPrimaryRoute) {
                        Text(
                            text = updatedText,
                            style = TextStyle(
                                color = GlancePalette.textSecondary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                            ),
                            maxLines = 1,
                        )
                    }
                }
            }

            // 班次卡片清單（轉乘卡較高，依版面高度自動少放一張，避免被裁切）
            val fitCount = spec.fitRows(route.rows.map { it.transfer }, maxRows)
            val rows = route.rows.take(fitCount)
            if (rows.isEmpty()) {
                Box(
                    modifier = GlanceModifier
                        .fillMaxWidth()
                        .padding(top = 8.dp)
                        .background(GlancePalette.card)
                        .cornerRadius(16.dp)
                        .padding(horizontal = 12.dp, vertical = 14.dp)
                        .clickable(openRoute),
                ) {
                    Text(
                        text = route.emptyText,
                        style = TextStyle(
                            color = GlancePalette.textSecondary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                        ),
                        maxLines = 2,
                    )
                }
            } else {
                rows.forEachIndexed { rowIdx, row ->
                    val topPad = if (rowIdx == 0) (if (spec.isWide) 8.dp else 7.dp) else spec.cardSpacingDp.dp
                    val isHero = rowIdx == 0 && isPrimaryRoute
                    Box(modifier = GlanceModifier.fillMaxWidth().padding(top = topPad)) {
                        if (isHero) {
                            HeroTrainCard(row, spec, openRoute)
                        } else {
                            SecondaryTrainCard(row, spec, openRoute)
                        }
                    }
                }
            }
        }
    }

    /** 轉乘行程的兩段車次與轉車站（同一張卡內，看得出是同一趟）。 */
    @Composable
    private fun TransferLines(row: WidgetRow, legsSp: Int, stationSp: Int, topPad: Int, stacked: Boolean = false, short: Boolean = false) {
        if (short && row.transferShort != null) {
            Text(
                text = row.transferShort,
                style = TextStyle(
                    color = GlancePalette.textPrimary,
                    fontSize = (legsSp - 1).sp,
                    fontWeight = FontWeight.Bold,
                ),
                maxLines = 1,
                modifier = GlanceModifier.fillMaxWidth().padding(top = topPad.dp),
            )
            return
        }
        (if (stacked) row.transferLegsStacked else row.transferLegs)?.let {
            Text(
                text = it,
                style = TextStyle(
                    color = GlancePalette.textPrimary,
                    fontSize = legsSp.sp,
                    fontWeight = FontWeight.Bold,
                ),
                maxLines = if (stacked) 3 else 2,
                modifier = GlanceModifier.fillMaxWidth().padding(top = topPad.dp),
            )
        }
        row.transferStation?.let {
            Text(
                text = it,
                style = TextStyle(
                    color = GlancePalette.transferText,
                    fontSize = stationSp.sp,
                    fontWeight = FontWeight.Medium,
                ),
                maxLines = 1,
                modifier = GlanceModifier.fillMaxWidth().padding(top = 1.dp),
            )
        }
    }

    @Composable
    private fun HeroTrainCard(
        row: WidgetRow,
        spec: WidgetLayoutSpec,
        openRoute: androidx.glance.action.Action,
    ) {
        Column(
            modifier = GlanceModifier
                .fillMaxWidth()
                .background(GlancePalette.heroCard)
                .cornerRadius(16.dp)
                .padding(horizontal = 11.dp, vertical = spec.heroVerticalPaddingDp.dp)
                .clickable(openRoute),
        ) {
            if (spec.inlineHeroArrival) {
                // 寬版主角卡：第 1 列「小標 ＋ 超大發車 → 抵達 ＋ 狀態膠囊」，第 2 列車種膠囊＋車次（轉乘則列出 ①② 兩段）
                Row(
                    modifier = GlanceModifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(modifier = GlanceModifier.padding(end = 6.dp)) { RowLabelPill(row.label) }
                    Row(
                        modifier = GlanceModifier.defaultWeight(),
                        verticalAlignment = Alignment.Bottom,
                    ) {
                        Text(
                            text = row.dep,
                            style = TextStyle(
                                color = GlancePalette.textPrimary,
                                fontSize = spec.heroDepSp.sp,
                                fontWeight = FontWeight.Bold,
                            ),
                            maxLines = 1,
                        )
                        Text(
                            text = " ${row.heroArrText}",
                            style = TextStyle(
                                color = if (row.isDelayed) GlancePalette.lateText else GlancePalette.textSecondary,
                                fontSize = spec.heroArrSp.sp,
                                fontWeight = if (row.isDelayed) FontWeight.Bold else FontWeight.Medium,
                            ),
                            maxLines = 1,
                            modifier = GlanceModifier.padding(bottom = 2.dp),
                        )
                    }
                    StatusPill(row.delay, spec.statusSp)
                }
                if (row.transfer) {
                    TransferLines(row, legsSp = 13, stationSp = 12, topPad = 4, short = spec.mode == WidgetLayoutMode.COMPACT_HERO)
                } else {
                    Row(
                        modifier = GlanceModifier.fillMaxWidth().padding(top = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TrainIdentityGroup(row, spec.typeBadgeSp, spec.trainNoSp)
                    }
                }
            } else {
                // 窄版主角卡：第 1 列大字發車＋狀態；第 2 列抵達＋小標；第 3 列車種車次（轉乘則 ①② 兩段＋轉車站）
                Row(
                    modifier = GlanceModifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = row.dep,
                        style = TextStyle(
                            color = GlancePalette.textPrimary,
                            fontSize = spec.heroDepSp.sp,
                            fontWeight = FontWeight.Bold,
                        ),
                        maxLines = 1,
                        modifier = GlanceModifier.defaultWeight(),
                    )
                    StatusPill(row.delay, spec.statusSp)
                }
                Row(
                    modifier = GlanceModifier.fillMaxWidth().padding(top = 1.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = row.narrowHeroArrText,
                        style = TextStyle(
                            color = if (row.isDelayed) GlancePalette.lateText else GlancePalette.textSecondary,
                            fontSize = spec.heroArrSp.sp,
                            fontWeight = if (row.isDelayed) FontWeight.Bold else FontWeight.Medium,
                        ),
                        maxLines = 1,
                        modifier = GlanceModifier.defaultWeight(),
                    )
                    RowLabelPill(row.label)
                }
                if (row.transfer) {
                    TransferLines(row, legsSp = 12, stationSp = 11, topPad = 3, stacked = true, short = spec.mode == WidgetLayoutMode.COMPACT_HERO)
                } else {
                    Row(
                        modifier = GlanceModifier.fillMaxWidth().padding(top = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TrainIdentityGroup(
                            row = row,
                            badgeSp = if (row.trainType.length >= 4) (spec.typeBadgeSp - 1).coerceAtLeast(10) else spec.typeBadgeSp,
                            trainNoSp = spec.trainNoSp,
                            compactBadge = row.trainType.length >= 4,
                        )
                    }
                }
            }
        }
    }

    @Composable
    private fun SecondaryTrainCard(
        row: WidgetRow,
        spec: WidgetLayoutSpec,
        openRoute: androidx.glance.action.Action,
    ) {
        val bg = if (row.isFavoriteTrain) GlancePalette.heroCard else GlancePalette.card
        if (spec.singleLineSecondary) {
            // 寬版卡：第 1 列「小標 發車 → 抵達 ｜ 車種車次 ｜ 狀態」；轉乘則第 2 列列出 ①② 兩段與轉車站
            Column(
                modifier = GlanceModifier
                    .fillMaxWidth()
                    .background(bg)
                    .cornerRadius(14.dp)
                    .padding(horizontal = 11.dp, vertical = 7.dp)
                    .clickable(openRoute),
            ) {
                Row(
                    modifier = GlanceModifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(modifier = GlanceModifier.padding(end = 6.dp)) { RowLabelPill(row.label) }
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(
                            text = row.dep,
                            style = TextStyle(
                                color = GlancePalette.textPrimary,
                                fontSize = spec.secondaryDepSp.sp,
                                fontWeight = FontWeight.Bold,
                            ),
                            maxLines = 1,
                        )
                        Text(
                            text = row.wideSecondaryArrText,
                            style = TextStyle(
                                color = if (row.isDelayed) GlancePalette.lateText else GlancePalette.textSecondary,
                                fontSize = spec.secondaryArrSp.sp,
                                fontWeight = if (row.isDelayed) FontWeight.Bold else FontWeight.Medium,
                            ),
                            maxLines = 1,
                            modifier = GlanceModifier.padding(start = 3.dp, bottom = 1.dp),
                        )
                    }
                    Row(
                        modifier = GlanceModifier.defaultWeight().padding(horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (!row.transfer) TrainIdentityGroup(row, spec.typeBadgeSp, 13)
                    }
                    StatusPill(row.delay, spec.statusSp)
                }
                if (row.transfer) {
                    TransferLines(row, legsSp = 12, stationSp = 11, topPad = 2)
                }
            }
        } else {
            // 窄版雙行卡：第 1 列大字發車＋小標＋狀態；第 2 列車種車次＋抵達（轉乘則 ①② 兩段＋轉車站）
            Column(
                modifier = GlanceModifier
                    .fillMaxWidth()
                    .background(bg)
                    .cornerRadius(14.dp)
                    .padding(horizontal = if (spec.isWide) 10.dp else 9.dp, vertical = spec.secondaryVerticalPaddingDp.dp)
                    .clickable(openRoute),
            ) {
                Row(
                    modifier = GlanceModifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = row.dep,
                        style = TextStyle(
                            color = GlancePalette.textPrimary,
                            fontSize = spec.secondaryDepSp.sp,
                            fontWeight = FontWeight.Bold,
                        ),
                        maxLines = 1,
                    )
                    Box(modifier = GlanceModifier.defaultWeight().padding(start = 5.dp)) {
                        RowLabelPill(row.label)
                    }
                    StatusPill(row.delay, spec.statusSp, compact = !spec.isWide)
                }
                if (row.transfer) {
                    Text(
                        text = row.compactArrText,
                        style = TextStyle(
                            color = if (row.isDelayed) GlancePalette.lateText else GlancePalette.textSecondary,
                            fontSize = 12.sp,
                            fontWeight = if (row.isDelayed) FontWeight.Bold else FontWeight.Medium,
                        ),
                        maxLines = 1,
                    )
                    TransferLines(row, legsSp = 12, stationSp = 11, topPad = 1, stacked = !spec.isWide)
                } else {
                    Row(
                        modifier = GlanceModifier.fillMaxWidth().padding(top = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            modifier = GlanceModifier.defaultWeight(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            val tightCompact = !spec.isWide && row.trainType.length >= 4
                            TrainIdentityGroup(
                                row = row,
                                badgeSp = if (tightCompact) 9 else (spec.typeBadgeSp - 1).coerceAtLeast(10),
                                trainNoSp = if (tightCompact) 12 else 13,
                                compactBadge = !spec.isWide,
                            )
                        }
                        Text(
                            text = if (spec.isWide) row.heroArrText else row.compactArrText,
                            style = TextStyle(
                                color = if (row.isDelayed) GlancePalette.lateText else GlancePalette.textSecondary,
                                fontSize = if (!spec.isWide && row.trainType.length >= 4) 11.sp else 12.sp,
                                fontWeight = if (row.isDelayed) FontWeight.Bold else FontWeight.Medium,
                            ),
                            maxLines = 1,
                            modifier = GlanceModifier.padding(start = 2.dp),
                        )
                    }
                }
            }
        }
    }

    @Composable
    private fun TrainIdentityGroup(
        row: WidgetRow,
        badgeSp: Int,
        trainNoSp: Int,
        compactBadge: Boolean = false,
    ) {
        TrainTypePill(row.trainType, badgeSp, compact = compactBadge)
        if (row.trainNo.isNotBlank()) {
            Text(
                text = row.trainNo,
                style = TextStyle(
                    color = GlancePalette.textPrimary,
                    fontSize = trainNoSp.sp,
                    fontWeight = FontWeight.Bold,
                ),
                maxLines = 1,
                modifier = GlanceModifier.padding(start = if (compactBadge) 3.dp else 5.dp),
            )
        }
    }

    /** 每列前面的小標：你常搭／下一班／再下一班／轉乘方案。 */
    @Composable
    private fun RowLabelPill(label: String) {
        if (label.isBlank()) return
        val (bg, fg) = when (label) {
            RowLabels.FAVORITE -> GlancePalette.tagBg to GlancePalette.star
            RowLabels.TRANSFER -> GlancePalette.transferBg to GlancePalette.transferText
            RowLabels.LATER -> GlancePalette.transferBg to GlancePalette.textSecondary
            else -> GlancePalette.tagBg to GlancePalette.accent
        }
        Box(
            modifier = GlanceModifier
                .background(bg)
                .cornerRadius(6.dp)
                .padding(horizontal = 5.dp, vertical = 1.dp),
        ) {
            Text(
                text = label,
                style = TextStyle(
                    color = fg,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                ),
                maxLines = 1,
            )
        }
    }

    @Composable
    private fun DayTagPill(text: String) {
        Box(
            modifier = GlanceModifier
                .background(GlancePalette.tagBg)
                .cornerRadius(999.dp)
                .padding(horizontal = 8.dp, vertical = 2.dp),
        ) {
            Text(
                text = text,
                style = TextStyle(
                    color = GlancePalette.accent,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                ),
                maxLines = 1,
            )
        }
    }

    @Composable
    private fun TrainTypePill(trainType: String, fontSp: Int, compact: Boolean = false) {
        val bg = FixedColorProvider(WidgetThemeColors.trainTypeColor(trainType))
        Box(
            modifier = GlanceModifier
                .background(bg)
                .cornerRadius(6.dp)
                .padding(horizontal = if (compact) 4.dp else 6.dp, vertical = 1.dp),
        ) {
            Text(
                text = trainType,
                style = TextStyle(
                    color = GlancePalette.white,
                    fontSize = fontSp.sp,
                    fontWeight = FontWeight.Bold,
                ),
                maxLines = 1,
            )
        }
    }

    @Composable
    private fun StatusPill(delay: Int?, fontSp: Int, compact: Boolean = false) {
        val isLate = delay != null && delay > 0
        val noData = delay == null
        Box(
            modifier = GlanceModifier
                .background(if (isLate) GlancePalette.lateBg else if (noData) GlancePalette.tagBg else GlancePalette.onTimeBg)
                .cornerRadius(999.dp)
                .padding(horizontal = if (compact) 6.dp else 8.dp, vertical = if (compact) 2.dp else 3.dp),
        ) {
            Text(
                text = WidgetThemeColors.statusText(delay),
                style = TextStyle(
                    color = if (isLate) GlancePalette.lateText else if (noData) GlancePalette.textSecondary else GlancePalette.onTimeText,
                    fontSize = fontSp.sp,
                    fontWeight = if (noData) FontWeight.Normal else FontWeight.Bold,
                ),
                maxLines = 1,
            )
        }
    }

    @Composable
    private fun RefreshCircleButton(compact: Boolean) {
        val btnSize = if (compact) 26.dp else 28.dp
        val iconSize = if (compact) 15.dp else 16.dp
        Box(
            modifier = GlanceModifier
                .size(btnSize)
                .background(GlancePalette.refreshBg)
                .cornerRadius(14.dp)
                .clickable(actionRunCallback<RefreshAction>()),
            contentAlignment = Alignment.Center,
        ) {
            Image(
                provider = ImageProvider(R.drawable.ic_widget_refresh),
                contentDescription = "重新整理",
                colorFilter = ColorFilter.tint(GlancePalette.accent),
                modifier = GlanceModifier.size(iconSize),
            )
        }
    }
}

class RefreshAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        RailPalApp.repo(context).live(force = true)
        RouteWidget().update(context, glanceId)
        WidgetRefreshScheduler.scheduleNext(context)
    }
}

class RouteWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = RouteWidget()
}

/**
 * 監聽系統日期／時區變更（含每日 00:00 跨日）：立即用本機資料切換 Widget 路線（0 次 TDX API 呼叫），
 * 並重新排程隔日 00:00 的保底更新。
 */
class DateChangeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                RouteWidget.updateAllLocalOnly(context.applicationContext)
                WidgetMidnightWorker.scheduleNext(context.applicationContext, policy = androidx.work.ExistingWorkPolicy.REPLACE)
            } finally {
                pending.finish()
            }
        }
    }
}

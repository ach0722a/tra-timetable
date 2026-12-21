package dev.railpal.widget

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalSize
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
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
    val ridingBadgeBg = ColorProvider(day = WidgetThemeColors.ridingBadgeBgDay, night = WidgetThemeColors.ridingBadgeBgNight)
    val refreshBg = ColorProvider(day = WidgetThemeColors.refreshBgDay, night = WidgetThemeColors.refreshBgNight)
    val transferBg = ColorProvider(day = WidgetThemeColors.transferBgDay, night = WidgetThemeColors.transferBgNight)
    val transferText = ColorProvider(day = WidgetThemeColors.transferTextDay, night = WidgetThemeColors.transferTextNight)
    val star = ColorProvider(day = WidgetThemeColors.starDay, night = WidgetThemeColors.starNight)
    val onTimeBg = ColorProvider(day = WidgetThemeColors.onTimeBgDay, night = WidgetThemeColors.onTimeBgNight)
    val onTimeText = ColorProvider(day = WidgetThemeColors.onTimeTextDay, night = WidgetThemeColors.onTimeTextNight)
    val lateBg = ColorProvider(day = WidgetThemeColors.lateBgDay, night = WidgetThemeColors.lateBgNight)
    val lateText = ColorProvider(day = WidgetThemeColors.lateTextDay, night = WidgetThemeColors.lateTextNight)
    val bookingBadgeBg = ColorProvider(day = WidgetThemeColors.bookingBadgeBgDay, night = WidgetThemeColors.bookingBadgeBgNight)
    val unpaidBg = ColorProvider(day = WidgetThemeColors.unpaidBgDay, night = WidgetThemeColors.unpaidBgNight)
    val unpaidText = ColorProvider(day = WidgetThemeColors.unpaidTextDay, night = WidgetThemeColors.unpaidTextNight)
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
            val liveMap = live?.trains.orEmpty()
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
            val delay = if (selection.isToday) (live?.delayMinutes ?: 0).coerceAtLeast(0) else null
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
                val trainLive = live?.trains?.get(ridingSession.trainNo)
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
                        buildBookingCard(sel, trainNo?.let { live?.trains?.get(it) })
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
                                        delayMinutes = live?.trains?.get(first.trip.trainNo)?.delayMinutes,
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
    private fun Content(s: WidgetState) {
        val spec = WidgetLayoutSpec.from(LocalSize.current)
        Column(
            modifier = GlanceModifier
                .fillMaxSize()
                .background(GlancePalette.container)
                .cornerRadius(22.dp)
                .padding(spec.outerPaddingDp.dp),
        ) {
            when {
                s.riding != null -> RidingContent(s.riding, s, spec)
                s.paidBooking != null -> PaidBookingContent(s.paidBooking, s, spec)
                s.upcomingBooking != null -> BookingContent(s.upcomingBooking, s, spec)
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

    @Composable
    private fun PaidBookingContent(
        card: WidgetPaidBookingCard,
        state: WidgetState,
        spec: WidgetLayoutSpec,
    ) {
        val openTrain = actionStartActivity(paidBookingDetailIntent(card))

        if (spec.isWide) {
            // 寬版（4×3 / 4×4）頂部單列：青綠「已付款訂票」膠囊 + 日期 + 倒數 + 重整鈕
            Row(
                modifier = GlanceModifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(modifier = GlanceModifier.clickable(openTrain)) {
                    BookingBadgePill("已付款車票", compact = false)
                }
                Text(
                    text = card.dateLabel,
                    style = TextStyle(
                        color = GlancePalette.textSecondary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                    ),
                    maxLines = 1,
                    modifier = GlanceModifier.padding(start = 6.dp).clickable(openTrain),
                )
                Text(
                    text = card.countdownText,
                    style = TextStyle(
                        color = GlancePalette.accent,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                    ),
                    maxLines = 1,
                    modifier = GlanceModifier.padding(start = 6.dp, end = 6.dp).defaultWeight().clickable(openTrain),
                )
                RefreshCircleButton(compact = false)
            }
        } else {
            // 窄版（2×3 / 2×2）頂部：第 1 列青綠膠囊＋精簡月/日＋重整鈕（雙位數如 12/20 也絕不省略）；第 2 列大字倒數
            Row(
                modifier = GlanceModifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(modifier = GlanceModifier.clickable(openTrain)) {
                    BookingBadgePill("已付款車票", compact = true)
                }
                Spacer(GlanceModifier.defaultWeight().clickable(openTrain))
                Text(
                    text = card.shortDateLabel,
                    style = TextStyle(
                        color = GlancePalette.textSecondary,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                    ),
                    maxLines = 1,
                    modifier = GlanceModifier.padding(end = 5.dp).clickable(openTrain),
                )
                RefreshCircleButton(compact = true)
            }
            if (spec.showHeaderMetaRow) {
                Row(
                    modifier = GlanceModifier.fillMaxWidth().padding(top = 4.dp).clickable(openTrain),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = card.countdownText,
                        style = TextStyle(
                            color = GlancePalette.accent,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                        ),
                        maxLines = 1,
                        modifier = GlanceModifier.defaultWeight(),
                    )
                }
            }
        }

        when {
            card.isTransfer && spec.mode == WidgetLayoutMode.COMPACT_HERO ->
                PaidTransferCompactHeroBody(card, openTrain)
            card.isTransfer && spec.isWide ->
                PaidTransferWideBody(card, spec, openTrain)
            card.isTransfer ->
                PaidTransferCompact2x3Body(card, state, spec, openTrain)
            else ->
                PaidSingleLegBody(card, card.legs.first(), state, spec, openTrain)
        }
    }

    @Composable
    private fun PaidTransferCompact2x3Body(
        card: WidgetPaidBookingCard,
        state: WidgetState,
        spec: WidgetLayoutSpec,
        openTrain: androidx.glance.action.Action,
    ) {
        val visibleLegs = card.legs.take(2)
        val tall = spec.maxRowsSingleRoute >= 3
        visibleLegs.forEachIndexed { idx, leg ->
            if (idx > 0) {
                val transferText = card.transferSummaries.getOrNull(idx - 1)
                if (!transferText.isNullOrBlank()) {
                    Box(
                        modifier = GlanceModifier
                            .fillMaxWidth()
                            .padding(top = if (tall) 6.dp else 4.dp)
                            .clickable(openTrain),
                        contentAlignment = Alignment.Center,
                    ) {
                        TransferConnectorPill(transferText, compact = false)
                    }
                }
            }
            val topPad = if (idx == 0) (if (tall) 8.dp else 5.dp) else (if (tall) 6.dp else 4.dp)
            Box(modifier = GlanceModifier.fillMaxWidth().padding(top = topPad)) {
                PaidLegCompactCard(
                    leg = leg,
                    highlight = leg.reserved || idx == visibleLegs.lastIndex,
                    tall = tall,
                    openTrain = openTrain,
                )
            }
        }
        if (card.legs.size > 2) {
            Text(
                text = "共 ${card.legs.size} 段 · 點擊查看完整行程",
                style = TextStyle(
                    color = GlancePalette.textSecondary,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Medium,
                ),
                maxLines = 1,
                modifier = GlanceModifier.padding(top = 4.dp).clickable(openTrain),
            )
        } else if (tall) {
            Box(modifier = GlanceModifier.fillMaxWidth().padding(top = 7.dp)) {
                Row(
                    modifier = GlanceModifier
                        .fillMaxWidth()
                        .background(GlancePalette.card)
                        .cornerRadius(12.dp)
                        .padding(horizontal = 9.dp, vertical = 6.dp)
                        .clickable(openTrain),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "訂票 ${card.bookingCode}",
                        style = TextStyle(
                            color = GlancePalette.textPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                        ),
                        maxLines = 1,
                        modifier = GlanceModifier.defaultWeight(),
                    )
                    Text(
                        text = WidgetLayoutSpec.updatedLabel(state.updated),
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
    }

    @Composable
    private fun PaidLegCompactCard(
        leg: WidgetPaidBookingLeg,
        highlight: Boolean,
        tall: Boolean,
        openTrain: androidx.glance.action.Action,
    ) {
        val tightBadge = leg.trainType.length >= 4
        Column(
            modifier = GlanceModifier
                .fillMaxWidth()
                .background(if (highlight) GlancePalette.heroCard else GlancePalette.card)
                .cornerRadius(14.dp)
                .padding(horizontal = 9.dp, vertical = if (tall) 9.dp else 6.dp)
                .clickable(openTrain),
        ) {
            // 第 1 列：車種膠囊 + 車次 + 起訖站
            Row(
                modifier = GlanceModifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = GlanceModifier.defaultWeight(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TrainTypePill(
                        trainType = leg.trainType,
                        fontSp = if (tightBadge) 9 else 11,
                        compact = true,
                    )
                    Text(
                        text = leg.trainNo,
                        style = TextStyle(
                            color = GlancePalette.textPrimary,
                            fontSize = if (tightBadge) 12.sp else 14.sp,
                            fontWeight = FontWeight.Bold,
                        ),
                        maxLines = 1,
                        modifier = GlanceModifier.padding(start = 4.dp),
                    )
                }
                Text(
                    text = leg.compactRouteText,
                    style = TextStyle(
                        color = GlancePalette.textPrimary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                    ),
                    maxLines = 1,
                )
            }

            // 第 2 列：大字發車 → 抵達（誤點時紅字顯示預計抵達）＋ 誤點膠囊（有誤點時）
            Row(
                modifier = GlanceModifier.fillMaxWidth().padding(top = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = leg.timeRangeText,
                    style = TextStyle(
                        color = if (leg.isDelayed) GlancePalette.lateText else GlancePalette.textPrimary,
                        fontSize = if (leg.isDelayed) 13.sp else 16.sp,
                        fontWeight = FontWeight.Bold,
                    ),
                    maxLines = 1,
                    modifier = GlanceModifier.defaultWeight(),
                )
                if (leg.isDelayed) {
                    StatusPill(leg.delayMinutes, fontSp = 10, compact = true)
                }
            }

            // 第 3 列：座位（僅 seat 非空才顯示）
            if (!leg.seat.isNullOrBlank()) {
                Row(
                    modifier = GlanceModifier.fillMaxWidth().padding(top = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SeatPill(leg.seat, compact = false)
                }
            }
        }
    }

    @Composable
    private fun PaidTransferWideBody(
        card: WidgetPaidBookingCard,
        spec: WidgetLayoutSpec,
        openTrain: androidx.glance.action.Action,
    ) {
        val visibleLegs = card.legs.take(2)
        val expanded = spec.mode == WidgetLayoutMode.WIDE_EXPANDED
        visibleLegs.forEachIndexed { idx, leg ->
            if (idx > 0) {
                val transferText = card.transferSummaries.getOrNull(idx - 1)
                if (!transferText.isNullOrBlank()) {
                    Box(
                        modifier = GlanceModifier
                            .fillMaxWidth()
                            .padding(top = if (expanded) 9.dp else 6.dp)
                            .clickable(openTrain),
                        contentAlignment = Alignment.Center,
                    ) {
                        TransferConnectorPill(transferText, compact = false)
                    }
                }
            }
            val topPad = if (idx == 0) (if (expanded) 10.dp else 7.dp) else (if (expanded) 9.dp else 6.dp)
            Box(modifier = GlanceModifier.fillMaxWidth().padding(top = topPad)) {
                PaidLegWideCard(
                    leg = leg,
                    highlight = leg.reserved || idx == visibleLegs.lastIndex,
                    expanded = expanded,
                    bookingCode = if (idx == visibleLegs.lastIndex) card.bookingCode else null,
                    openTrain = openTrain,
                )
            }
        }
    }

    @Composable
    private fun PaidLegWideCard(
        leg: WidgetPaidBookingLeg,
        highlight: Boolean,
        expanded: Boolean,
        bookingCode: String?,
        openTrain: androidx.glance.action.Action,
    ) {
        Column(
            modifier = GlanceModifier
                .fillMaxWidth()
                .background(if (highlight) GlancePalette.heroCard else GlancePalette.card)
                .cornerRadius(16.dp)
                .padding(horizontal = 13.dp, vertical = if (expanded) 12.dp else 9.dp)
                .clickable(openTrain),
        ) {
            Row(
                modifier = GlanceModifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = GlanceModifier.defaultWeight(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TrainTypePill(leg.trainType, fontSp = 12, compact = false)
                    Text(
                        text = leg.trainNo,
                        style = TextStyle(
                            color = GlancePalette.textPrimary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                        ),
                        maxLines = 1,
                        modifier = GlanceModifier.padding(start = 6.dp),
                    )
                    Text(
                        text = " ${leg.wideRouteText}",
                        style = TextStyle(
                            color = GlancePalette.textPrimary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                        ),
                        maxLines = 1,
                        modifier = GlanceModifier.padding(start = 4.dp),
                    )
                }
                Text(
                    text = leg.timeRangeText,
                    style = TextStyle(
                        color = if (leg.isDelayed) GlancePalette.lateText else GlancePalette.textPrimary,
                        fontSize = if (leg.isDelayed) 15.sp else 17.sp,
                        fontWeight = FontWeight.Bold,
                    ),
                    maxLines = 1,
                )
            }

            val showSecondRow = !leg.seat.isNullOrBlank() || leg.isDelayed || !bookingCode.isNullOrBlank()
            if (showSecondRow) {
                Row(
                    modifier = GlanceModifier.fillMaxWidth().padding(top = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (!leg.seat.isNullOrBlank()) {
                        SeatPill(leg.seat, compact = false)
                    }
                    Spacer(GlanceModifier.defaultWeight())
                    if (leg.isDelayed) {
                        StatusPill(leg.delayMinutes, fontSp = 12, compact = true)
                    } else if (!bookingCode.isNullOrBlank()) {
                        Text(
                            text = "訂票 $bookingCode",
                            style = TextStyle(
                                color = GlancePalette.textSecondary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                            ),
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }

    @Composable
    private fun PaidTransferCompactHeroBody(
        card: WidgetPaidBookingCard,
        openTrain: androidx.glance.action.Action,
    ) {
        val first = card.legs.first()
        val last = card.legs.last()
        val seat = card.legs.firstNotNullOfOrNull { it.seat }
        val transferText = card.transferSummaries.firstOrNull()
        Box(modifier = GlanceModifier.fillMaxWidth().padding(top = 5.dp)) {
            Column(
                modifier = GlanceModifier
                    .fillMaxWidth()
                    .background(GlancePalette.heroCard)
                    .cornerRadius(14.dp)
                    .padding(horizontal = 9.dp, vertical = 7.dp)
                    .clickable(openTrain),
            ) {
                Text(
                    text = "${card.routeTitle} · ${card.countdownText}",
                    style = TextStyle(
                        color = GlancePalette.textPrimary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                    ),
                    maxLines = 1,
                )
                Text(
                    text = "${first.depTime} → ${last.estimatedArr}",
                    style = TextStyle(
                        color = if (last.isDelayed) GlancePalette.lateText else GlancePalette.textPrimary,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                    ),
                    maxLines = 1,
                    modifier = GlanceModifier.padding(top = 2.dp),
                )
                Row(
                    modifier = GlanceModifier.fillMaxWidth().padding(top = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (!transferText.isNullOrBlank()) {
                        Text(
                            text = transferText,
                            style = TextStyle(
                                color = GlancePalette.accent,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                            ),
                            maxLines = 1,
                            modifier = GlanceModifier.defaultWeight(),
                        )
                    }
                    if (!seat.isNullOrBlank()) {
                        SeatPill(seat, compact = true)
                    }
                }
            }
        }
    }

    @Composable
    private fun PaidSingleLegBody(
        card: WidgetPaidBookingCard,
        leg: WidgetPaidBookingLeg,
        state: WidgetState,
        spec: WidgetLayoutSpec,
        openTrain: androidx.glance.action.Action,
    ) {
        val tall = spec.maxRowsSingleRoute >= 3
        val tightBadge = leg.trainType.length >= 4

        // 起訖站標題列
        Row(
            modifier = GlanceModifier
                .fillMaxWidth()
                .padding(top = if (spec.isWide) 6.dp else 4.dp)
                .clickable(openTrain),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = card.routeTitle,
                style = TextStyle(
                    color = GlancePalette.textPrimary,
                    fontSize = (if (spec.isWide) spec.routeTitleSp else 17).sp,
                    fontWeight = FontWeight.Bold,
                ),
                maxLines = 1,
                modifier = GlanceModifier.defaultWeight(),
            )
        }

        // 主角單段大字卡
        Box(modifier = GlanceModifier.fillMaxWidth().padding(top = if (spec.isWide || tall) 7.dp else 5.dp)) {
            Column(
                modifier = GlanceModifier
                    .fillMaxWidth()
                    .background(GlancePalette.heroCard)
                    .cornerRadius(16.dp)
                    .padding(horizontal = if (spec.isWide) 12.dp else 10.dp, vertical = if (spec.isWide || tall) 10.dp else 8.dp)
                    .clickable(openTrain),
            ) {
                if (spec.inlineHeroArrival) {
                    Row(
                        modifier = GlanceModifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            modifier = GlanceModifier.defaultWeight(),
                            verticalAlignment = Alignment.Bottom,
                        ) {
                            Text(
                                text = leg.depTime,
                                style = TextStyle(
                                    color = GlancePalette.textPrimary,
                                    fontSize = spec.heroDepSp.sp,
                                    fontWeight = FontWeight.Bold,
                                ),
                                maxLines = 1,
                            )
                            Text(
                                text = " ${leg.heroArrText}",
                                style = TextStyle(
                                    color = if (leg.isDelayed) GlancePalette.lateText else GlancePalette.textSecondary,
                                    fontSize = spec.heroArrSp.sp,
                                    fontWeight = if (leg.isDelayed) FontWeight.Bold else FontWeight.Medium,
                                ),
                                maxLines = 1,
                                modifier = GlanceModifier.padding(bottom = 2.dp),
                            )
                        }
                        if (leg.delayMinutes != null) {
                            StatusPill(leg.delayMinutes, spec.statusSp)
                        }
                    }
                    Row(
                        modifier = GlanceModifier.fillMaxWidth().padding(top = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            modifier = GlanceModifier.defaultWeight(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            TrainTypePill(leg.trainType, fontSp = 12, compact = false)
                            Text(
                                text = leg.trainNo,
                                style = TextStyle(
                                    color = GlancePalette.textPrimary,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Bold,
                                ),
                                maxLines = 1,
                                modifier = GlanceModifier.padding(start = 6.dp),
                            )
                            if (!leg.seat.isNullOrBlank()) {
                                Box(modifier = GlanceModifier.padding(start = 8.dp)) {
                                    SeatPill(leg.seat, compact = false)
                                }
                            }
                        }
                        Text(
                            text = if (leg.isDelayed && leg.scheduledArr != leg.estimatedArr) {
                                "原表定 ${leg.scheduledArr}"
                            } else {
                                "訂票 ${card.bookingCode}"
                            },
                            style = TextStyle(
                                color = GlancePalette.textSecondary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                            ),
                            maxLines = 1,
                        )
                    }
                } else {
                    Row(
                        modifier = GlanceModifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = leg.depTime,
                            style = TextStyle(
                                color = GlancePalette.textPrimary,
                                fontSize = spec.heroDepSp.sp,
                                fontWeight = FontWeight.Bold,
                            ),
                            maxLines = 1,
                            modifier = GlanceModifier.defaultWeight(),
                        )
                        if (leg.delayMinutes != null) {
                            StatusPill(leg.delayMinutes, fontSp = 11, compact = true)
                        }
                    }
                    Text(
                        text = leg.heroArrText,
                        style = TextStyle(
                            color = if (leg.isDelayed) GlancePalette.lateText else GlancePalette.textSecondary,
                            fontSize = spec.heroArrSp.sp,
                            fontWeight = if (leg.isDelayed) FontWeight.Bold else FontWeight.Medium,
                        ),
                        maxLines = 1,
                        modifier = GlanceModifier.padding(top = 2.dp),
                    )
                    Row(
                        modifier = GlanceModifier.fillMaxWidth().padding(top = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TrainTypePill(
                            trainType = leg.trainType,
                            fontSp = if (tightBadge) 10 else 11,
                            compact = tightBadge,
                        )
                        Text(
                            text = leg.trainNo,
                            style = TextStyle(
                                color = GlancePalette.textPrimary,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                            ),
                            maxLines = 1,
                            modifier = GlanceModifier.padding(start = 5.dp).defaultWeight(),
                        )
                        if (!leg.seat.isNullOrBlank()) {
                            SeatPill(leg.seat, compact = true)
                        }
                    }
                }
            }
        }

        if (spec.mode != WidgetLayoutMode.COMPACT_HERO) {
            Box(modifier = GlanceModifier.fillMaxWidth().padding(top = if (tall || spec.isWide) 7.dp else 5.dp)) {
                Row(
                    modifier = GlanceModifier
                        .fillMaxWidth()
                        .background(GlancePalette.card)
                        .cornerRadius(14.dp)
                        .padding(horizontal = 10.dp, vertical = if (tall || spec.isWide) 8.dp else 7.dp)
                        .clickable(openTrain),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "訂票 ${card.bookingCode}",
                        style = TextStyle(
                            color = GlancePalette.textPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                        ),
                        maxLines = 1,
                        modifier = GlanceModifier.defaultWeight(),
                    )
                    Text(
                        text = if (spec.isWide) "點擊查看詳情 ›" else WidgetLayoutSpec.updatedLabel(state.updated),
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
    }

    @Composable
    private fun TransferConnectorPill(text: String, compact: Boolean) {
        Box(
            modifier = GlanceModifier
                .background(GlancePalette.tagBg)
                .cornerRadius(999.dp)
                .padding(horizontal = if (compact) 8.dp else 10.dp, vertical = if (compact) 2.dp else 3.dp),
        ) {
            Text(
                text = "↓ $text",
                style = TextStyle(
                    color = GlancePalette.accent,
                    fontSize = if (compact) 11.sp else 12.sp,
                    fontWeight = FontWeight.Bold,
                ),
                maxLines = 1,
            )
        }
    }

    @Composable
    private fun SeatPill(seat: String, compact: Boolean) {
        Box(
            modifier = GlanceModifier
                .background(GlancePalette.tagBg)
                .cornerRadius(6.dp)
                .padding(horizontal = if (compact) 6.dp else 8.dp, vertical = 2.dp),
        ) {
            Text(
                text = "座位 $seat",
                style = TextStyle(
                    color = GlancePalette.accent,
                    fontSize = if (compact) 11.sp else 12.sp,
                    fontWeight = FontWeight.Bold,
                ),
                maxLines = 1,
            )
        }
    }

    @Composable
    private fun BookingContent(
        booking: WidgetBookingCard,
        state: WidgetState,
        spec: WidgetLayoutSpec,
    ) {
        val openTrain = actionStartActivity(bookingDetailIntent(booking))

        // 頂部：明確標示「即將搭乘 · 明晚／今日」+ 更新時間 + 重整鈕
        Row(
            modifier = GlanceModifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(modifier = GlanceModifier.clickable(openTrain)) {
                BookingBadgePill(booking.dayBadge, compact = !spec.isWide)
            }
            Spacer(GlanceModifier.defaultWeight().clickable(openTrain))
            if (spec.isWide) {
                Text(
                    text = WidgetLayoutSpec.updatedLabel(state.updated),
                    style = TextStyle(
                        color = GlancePalette.textSecondary,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                    ),
                    maxLines = 1,
                    modifier = GlanceModifier.padding(end = 6.dp).clickable(openTrain),
                )
            }
            RefreshCircleButton(compact = !spec.isWide)
        }

        // 起訖站標題列 + 未付款極簡小標（窄版 2×3 保持大字留白絕不裁切）
        Row(
            modifier = GlanceModifier
                .fillMaxWidth()
                .padding(top = if (spec.isWide) 6.dp else 5.dp)
                .clickable(openTrain),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = booking.routeTitle,
                style = TextStyle(
                    color = GlancePalette.textPrimary,
                    fontSize = (if (spec.isWide) spec.routeTitleSp else 17).sp,
                    fontWeight = FontWeight.Bold,
                ),
                maxLines = 1,
                modifier = GlanceModifier.defaultWeight(),
            )
            if (booking.unpaid) {
                Box(modifier = GlanceModifier.padding(start = 4.dp)) {
                    UnpaidPill(compact = !spec.isWide)
                }
            }
        }

        val tall = spec.maxRowsSingleRoute >= 3
        val tightBadge = booking.trainType.length >= 4

        // 主角預訂班次卡：超大發車時間 + 誤點膠囊 + 加誤點預計抵達時間（含跨午夜）+ 車種膠囊＋車次
        Box(modifier = GlanceModifier.fillMaxWidth().padding(top = if (spec.isWide || tall) 7.dp else 5.dp)) {
            Column(
                modifier = GlanceModifier
                    .fillMaxWidth()
                    .background(GlancePalette.heroCard)
                    .cornerRadius(16.dp)
                    .padding(horizontal = if (spec.isWide) 12.dp else 10.dp, vertical = if (spec.isWide || tall) 10.dp else 8.dp)
                    .clickable(openTrain),
            ) {
                if (spec.inlineHeroArrival) {
                    Row(
                        modifier = GlanceModifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            modifier = GlanceModifier.defaultWeight(),
                            verticalAlignment = Alignment.Bottom,
                        ) {
                            Text(
                                text = booking.depTime,
                                style = TextStyle(
                                    color = GlancePalette.textPrimary,
                                    fontSize = spec.heroDepSp.sp,
                                    fontWeight = FontWeight.Bold,
                                ),
                                maxLines = 1,
                            )
                            Text(
                                text = " ${booking.etaArrText}",
                                style = TextStyle(
                                    color = if (booking.isDelayed) GlancePalette.lateText else GlancePalette.textSecondary,
                                    fontSize = spec.heroArrSp.sp,
                                    fontWeight = if (booking.isDelayed) FontWeight.Bold else FontWeight.Medium,
                                ),
                                maxLines = 1,
                                modifier = GlanceModifier.padding(bottom = 2.dp),
                            )
                        }
                        if (booking.delayMinutes != null) {
                            StatusPill(booking.delayMinutes, spec.statusSp)
                        } else {
                            DayTagPill("表定")
                        }
                    }
                    Row(
                        modifier = GlanceModifier.fillMaxWidth().padding(top = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            modifier = GlanceModifier.defaultWeight(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            TrainTypePill(booking.trainType, fontSp = 12, compact = false)
                            Text(
                                text = booking.trainNo,
                                style = TextStyle(
                                    color = GlancePalette.textPrimary,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Bold,
                                ),
                                maxLines = 1,
                                modifier = GlanceModifier.padding(start = 6.dp),
                            )
                        }
                        Text(
                            text = if (booking.isDelayed && booking.scheduledArr != booking.estimatedArr) {
                                "原表定 ${booking.scheduledArr}"
                            } else {
                                "訂票 ${booking.bookingCode}"
                            },
                            style = TextStyle(
                                color = GlancePalette.textSecondary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                            ),
                            maxLines = 1,
                        )
                    }
                } else {
                    // 窄版 2×3 現代大字卡：發車時間＋誤點膠囊、預計抵達時間、車種膠囊＋車次
                    Row(
                        modifier = GlanceModifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = booking.depTime,
                            style = TextStyle(
                                color = GlancePalette.textPrimary,
                                fontSize = spec.heroDepSp.sp,
                                fontWeight = FontWeight.Bold,
                            ),
                            maxLines = 1,
                            modifier = GlanceModifier.defaultWeight(),
                        )
                        if (booking.delayMinutes != null) {
                            StatusPill(booking.delayMinutes, fontSp = 11, compact = true)
                        } else {
                            DayTagPill("表定")
                        }
                    }
                    Text(
                        text = booking.etaArrText,
                        style = TextStyle(
                            color = if (booking.isDelayed) GlancePalette.lateText else GlancePalette.textSecondary,
                            fontSize = spec.heroArrSp.sp,
                            fontWeight = if (booking.isDelayed) FontWeight.Bold else FontWeight.Medium,
                        ),
                        maxLines = 1,
                        modifier = GlanceModifier.padding(top = 2.dp),
                    )
                    Row(
                        modifier = GlanceModifier.fillMaxWidth().padding(top = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TrainTypePill(
                            trainType = booking.trainType,
                            fontSp = if (tightBadge) 10 else 11,
                            compact = tightBadge,
                        )
                        Text(
                            text = booking.trainNo,
                            style = TextStyle(
                                color = GlancePalette.textPrimary,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                            ),
                            maxLines = 1,
                            modifier = GlanceModifier.padding(start = 5.dp).defaultWeight(),
                        )
                        if (booking.isDelayed && booking.scheduledArr != booking.estimatedArr) {
                            Text(
                                text = "表定 ${booking.scheduledArr}",
                                style = TextStyle(
                                    color = GlancePalette.textSecondary,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Medium,
                                ),
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }

        // 次要資訊卡（2×3 高度充裕或寬版時顯示訂票代碼與快速提示）
        if (spec.mode != WidgetLayoutMode.COMPACT_HERO) {
            Box(modifier = GlanceModifier.fillMaxWidth().padding(top = if (tall || spec.isWide) 7.dp else 5.dp)) {
                Row(
                    modifier = GlanceModifier
                        .fillMaxWidth()
                        .background(GlancePalette.card)
                        .cornerRadius(14.dp)
                        .padding(horizontal = 10.dp, vertical = if (tall || spec.isWide) 8.dp else 7.dp)
                        .clickable(openTrain),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "訂票 ${booking.bookingCode}",
                        style = TextStyle(
                            color = GlancePalette.textPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                        ),
                        maxLines = 1,
                        modifier = GlanceModifier.defaultWeight(),
                    )
                    Text(
                        text = if (spec.isWide) "點擊查看詳情 ›" else WidgetLayoutSpec.updatedLabel(state.updated),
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
    }

    @Composable
    private fun BookingBadgePill(text: String, compact: Boolean) {
        Box(
            modifier = GlanceModifier
                .background(GlancePalette.bookingBadgeBg)
                .cornerRadius(999.dp)
                .padding(horizontal = if (compact) 7.dp else 10.dp, vertical = 3.dp),
        ) {
            Text(
                text = text,
                style = TextStyle(
                    color = GlancePalette.white,
                    fontSize = if (compact) 10.sp else 12.sp,
                    fontWeight = FontWeight.Bold,
                ),
                maxLines = 1,
            )
        }
    }

    @Composable
    private fun UnpaidPill(compact: Boolean) {
        Box(
            modifier = GlanceModifier
                .background(GlancePalette.unpaidBg)
                .cornerRadius(999.dp)
                .padding(horizontal = if (compact) 6.dp else 8.dp, vertical = 2.dp),
        ) {
            Text(
                text = "未付款",
                style = TextStyle(
                    color = GlancePalette.unpaidText,
                    fontSize = if (compact) 10.sp else 11.sp,
                    fontWeight = FontWeight.Bold,
                ),
                maxLines = 1,
            )
        }
    }

    @Composable
    private fun RidingContent(riding: WidgetRidingCard, state: WidgetState, spec: WidgetLayoutSpec) {
        val openTrain = actionStartActivity(ridingDetailIntent(riding.trainNo))
        val badgeText = if (state.mock && spec.isWide) "搭乘中 · 示範" else "搭乘中"

        // 頂部：醒目青綠「搭乘中」膠囊 + 更新時間 + 重整鈕（重整鈕獨立點擊，其餘區域直開該班次詳情頁）
        Row(
            modifier = GlanceModifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(modifier = GlanceModifier.clickable(openTrain)) {
                RidingBadgePill(badgeText, compact = !spec.isWide)
            }
            Spacer(GlanceModifier.defaultWeight().clickable(openTrain))
            Text(
                text = WidgetLayoutSpec.updatedLabel(state.updated),
                style = TextStyle(
                    color = GlancePalette.textSecondary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                ),
                maxLines = 1,
                modifier = GlanceModifier.padding(end = 6.dp).clickable(openTrain),
            )
            RefreshCircleButton(compact = !spec.isWide)
        }

        when {
            spec.isWide -> RidingWideCards(riding, spec, openTrain)
            spec.mode == WidgetLayoutMode.COMPACT_HERO -> RidingHeroOnlyCard(riding, openTrain)
            else -> RidingCompact2x3Cards(riding, spec, openTrain)
        }
    }

    @Composable
    private fun RidingCompact2x3Cards(
        riding: WidgetRidingCard,
        spec: WidgetLayoutSpec,
        openTrain: androidx.glance.action.Action,
    ) {
        val tall = spec.maxRowsSingleRoute >= 3
        val tightBadge = riding.trainType.length >= 4

        // 主角卡：車種專屬色膠囊 + 車次 + 誤點膠囊 + 大字預計抵達時間與下車站
        Box(modifier = GlanceModifier.fillMaxWidth().padding(top = if (tall) 8.dp else 6.dp)) {
            Column(
                modifier = GlanceModifier
                    .fillMaxWidth()
                    .background(GlancePalette.heroCard)
                    .cornerRadius(16.dp)
                    .padding(horizontal = 9.dp, vertical = if (tall) 10.dp else 8.dp)
                    .clickable(openTrain),
            ) {
                Row(
                    modifier = GlanceModifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        modifier = GlanceModifier.defaultWeight(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TrainTypePill(
                            trainType = riding.trainType,
                            fontSp = if (tightBadge) 9 else 10,
                            compact = true,
                        )
                        Text(
                            text = riding.trainNo,
                            style = TextStyle(
                                color = GlancePalette.textPrimary,
                                fontSize = if (tightBadge) 13.sp else 14.sp,
                                fontWeight = FontWeight.Bold,
                            ),
                            maxLines = 1,
                            modifier = GlanceModifier.padding(start = 3.dp),
                        )
                    }
                    StatusPill(
                        delay = riding.delayMinutes,
                        fontSp = if (tightBadge) 10 else 11,
                        compact = true,
                    )
                }

                Text(
                    text = riding.etaTimeLabel,
                    style = TextStyle(
                        color = if (riding.isDelayed) GlancePalette.lateText else GlancePalette.textPrimary,
                        fontSize = if (tall) 22.sp else 20.sp,
                        fontWeight = FontWeight.Bold,
                    ),
                    maxLines = 1,
                    modifier = GlanceModifier.padding(top = if (tall) 7.dp else 5.dp),
                )

                Row(
                    modifier = GlanceModifier.fillMaxWidth().padding(top = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = riding.destLabel,
                        style = TextStyle(
                            color = GlancePalette.textPrimary,
                            fontSize = if (tall) 16.sp else 15.sp,
                            fontWeight = FontWeight.Bold,
                        ),
                        maxLines = 1,
                        modifier = GlanceModifier.defaultWeight(),
                    )
                    if (riding.isDelayed && riding.scheduledArrival != riding.estimatedArrival) {
                        Text(
                            text = "表定 ${riding.scheduledArrival}",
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
        }

        // 進度卡：剩 N 站 + 下一站（寬裕高度時附目前位置）
        Box(modifier = GlanceModifier.fillMaxWidth().padding(top = if (tall) 8.dp else 6.dp)) {
            Column(
                modifier = GlanceModifier
                    .fillMaxWidth()
                    .background(GlancePalette.card)
                    .cornerRadius(14.dp)
                    .padding(horizontal = 10.dp, vertical = if (tall) 10.dp else 8.dp)
                    .clickable(openTrain),
            ) {
                Text(
                    text = riding.remainingStopsLabel,
                    style = TextStyle(
                        color = GlancePalette.accent,
                        fontSize = if (tall) 17.sp else 15.sp,
                        fontWeight = FontWeight.Bold,
                    ),
                    maxLines = 1,
                )
                riding.nextStopLabel?.let { nextText ->
                    Text(
                        text = nextText,
                        style = TextStyle(
                            color = GlancePalette.textPrimary,
                            fontSize = if (tall) 14.sp else 13.sp,
                            fontWeight = FontWeight.Bold,
                        ),
                        maxLines = 1,
                        modifier = GlanceModifier.padding(top = 3.dp),
                    )
                }
                if (tall && !riding.currentPositionText.isNullOrBlank()) {
                    Text(
                        text = "目前：${riding.currentPositionText}",
                        style = TextStyle(
                            color = GlancePalette.textSecondary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                        ),
                        maxLines = 1,
                        modifier = GlanceModifier.padding(top = 4.dp),
                    )
                }
            }
        }
    }

    @Composable
    private fun RidingHeroOnlyCard(
        riding: WidgetRidingCard,
        openTrain: androidx.glance.action.Action,
    ) {
        val tightBadge = riding.trainType.length >= 4
        Box(modifier = GlanceModifier.fillMaxWidth().padding(top = 6.dp)) {
            Column(
                modifier = GlanceModifier
                    .fillMaxWidth()
                    .background(GlancePalette.heroCard)
                    .cornerRadius(16.dp)
                    .padding(horizontal = 9.dp, vertical = 7.dp)
                    .clickable(openTrain),
            ) {
                Row(
                    modifier = GlanceModifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        modifier = GlanceModifier.defaultWeight(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TrainTypePill(riding.trainType, fontSp = if (tightBadge) 9 else 10, compact = true)
                        Text(
                            text = riding.trainNo,
                            style = TextStyle(
                                color = GlancePalette.textPrimary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                            ),
                            maxLines = 1,
                            modifier = GlanceModifier.padding(start = 3.dp),
                        )
                    }
                    StatusPill(riding.delayMinutes, fontSp = 10, compact = true)
                }
                Text(
                    text = riding.etaHeadline,
                    style = TextStyle(
                        color = if (riding.isDelayed) GlancePalette.lateText else GlancePalette.textPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                    ),
                    maxLines = 1,
                    modifier = GlanceModifier.padding(top = 4.dp),
                )
                Text(
                    text = riding.stopsSummary,
                    style = TextStyle(
                        color = GlancePalette.accent,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                    ),
                    maxLines = 1,
                    modifier = GlanceModifier.padding(top = 3.dp),
                )
            }
        }
    }

    @Composable
    private fun RidingWideCards(
        riding: WidgetRidingCard,
        spec: WidgetLayoutSpec,
        openTrain: androidx.glance.action.Action,
    ) {
        val shortHeight = spec.mode == WidgetLayoutMode.COMPACT_HERO
        // 寬版主角卡：車種＋車次＋誤點膠囊、超大單行「預計 HH:MM 抵 XX」、目前位置與原表定時間
        Box(modifier = GlanceModifier.fillMaxWidth().padding(top = if (shortHeight) 6.dp else 8.dp)) {
            Column(
                modifier = GlanceModifier
                    .fillMaxWidth()
                    .background(GlancePalette.heroCard)
                    .cornerRadius(16.dp)
                    .padding(horizontal = 12.dp, vertical = if (shortHeight) 7.dp else 10.dp)
                    .clickable(openTrain),
            ) {
                Row(
                    modifier = GlanceModifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        modifier = GlanceModifier.defaultWeight(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TrainTypePill(riding.trainType, fontSp = 12, compact = false)
                        Text(
                            text = riding.trainNo,
                            style = TextStyle(
                                color = GlancePalette.textPrimary,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold,
                            ),
                            maxLines = 1,
                            modifier = GlanceModifier.padding(start = 6.dp),
                        )
                    }
                    StatusPill(riding.delayMinutes, fontSp = spec.statusSp)
                }

                Row(
                    modifier = GlanceModifier.fillMaxWidth().padding(top = if (shortHeight) 4.dp else 6.dp),
                    verticalAlignment = Alignment.Bottom,
                ) {
                    Text(
                        text = riding.etaTimeLabel,
                        style = TextStyle(
                            color = if (riding.isDelayed) GlancePalette.lateText else GlancePalette.textPrimary,
                            fontSize = if (shortHeight) 20.sp else 23.sp,
                            fontWeight = FontWeight.Bold,
                        ),
                        maxLines = 1,
                    )
                    Text(
                        text = " ${riding.destLabel}",
                        style = TextStyle(
                            color = GlancePalette.textPrimary,
                            fontSize = if (shortHeight) 18.sp else 20.sp,
                            fontWeight = FontWeight.Bold,
                        ),
                        maxLines = 1,
                        modifier = GlanceModifier.padding(bottom = 1.dp),
                    )
                }

                if (!shortHeight && !riding.wideDetailText.isNullOrBlank()) {
                    Text(
                        text = riding.wideDetailText!!,
                        style = TextStyle(
                            color = GlancePalette.textSecondary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                        ),
                        maxLines = 1,
                        modifier = GlanceModifier.padding(top = 3.dp),
                    )
                }
            }
        }

        // 寬版進度卡：單行清楚顯示「剩 N 站 · 下一站：XX」
        Box(modifier = GlanceModifier.fillMaxWidth().padding(top = if (shortHeight) 6.dp else 8.dp)) {
            Row(
                modifier = GlanceModifier
                    .fillMaxWidth()
                    .background(GlancePalette.card)
                    .cornerRadius(14.dp)
                    .padding(horizontal = 12.dp, vertical = if (shortHeight) 6.dp else 10.dp)
                    .clickable(openTrain),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = riding.remainingStopsLabel,
                    style = TextStyle(
                        color = GlancePalette.accent,
                        fontSize = if (shortHeight) 14.sp else 16.sp,
                        fontWeight = FontWeight.Bold,
                    ),
                    maxLines = 1,
                )
                riding.nextStopLabel?.let { nextText ->
                    Text(
                        text = " · $nextText",
                        style = TextStyle(
                            color = GlancePalette.textPrimary,
                            fontSize = if (shortHeight) 14.sp else 15.sp,
                            fontWeight = FontWeight.Bold,
                        ),
                        maxLines = 1,
                    )
                }
            }
        }
    }

    @Composable
    private fun RidingBadgePill(text: String, compact: Boolean) {
        Box(
            modifier = GlanceModifier
                .background(GlancePalette.ridingBadgeBg)
                .cornerRadius(999.dp)
                .padding(horizontal = if (compact) 8.dp else 10.dp, vertical = 3.dp),
        ) {
            Text(
                text = text,
                style = TextStyle(
                    color = GlancePalette.white,
                    fontSize = if (compact) 11.sp else 12.sp,
                    fontWeight = FontWeight.Bold,
                ),
                maxLines = 1,
            )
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
        Box(
            modifier = GlanceModifier
                .background(if (isLate) GlancePalette.lateBg else GlancePalette.onTimeBg)
                .cornerRadius(999.dp)
                .padding(horizontal = if (compact) 6.dp else 8.dp, vertical = if (compact) 2.dp else 3.dp),
        ) {
            Text(
                text = WidgetThemeColors.statusText(delay),
                style = TextStyle(
                    color = if (isLate) GlancePalette.lateText else GlancePalette.onTimeText,
                    fontSize = fontSp.sp,
                    fontWeight = FontWeight.Bold,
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
                WidgetMidnightWorker.scheduleNext(context.applicationContext)
            } finally {
                pending.finish()
            }
        }
    }
}

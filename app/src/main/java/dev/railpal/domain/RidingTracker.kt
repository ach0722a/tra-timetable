package dev.railpal.domain

/** 進行中的搭乘工作階段（不含任何經緯度座標）。 */
data class RidingSession(
    val trainNo: String,
    val typeName: String,
    val originStationId: String,
    val alightingStationId: String,
    val startedAtMs: Long,
    val alightingAlertSent: Boolean = false,
    val manual: Boolean = true,
) {
    val displayTypeName: String get() = normalizeTrainTypeName(typeName)
}

/** 可供快速切換的下車站選項。 */
data class AlightingStopOption(
    val stationId: String,
    val stationName: String,
    val scheduledArrivalMin: Int,
    val estimatedArrivalMin: Int,
    val isCurrentAlighting: Boolean,
)

enum class AutoEndReason(val label: String) {
    ARRIVED_AT_ALIGHTING("列車已抵達下車站"),
    PASSED_ALIGHTING("列車已過下車站"),
    OFF_ROUTE("位置已離開鐵道路線"),
    PAST_ETA_BUFFER("已超過預計抵達時間"),
}

/** 搭乘中即時進度快照（供常駐通知、下車提醒、App 畫面與單元測試共用）。 */
data class RidingProgress(
    val session: RidingSession,
    val displayTypeName: String,
    val alightingStationName: String,
    val delayMinutes: Int,
    val scheduledArrivalMin: Int,
    val estimatedArrivalMin: Int,
    /** 距離下車站還剩幾站（1 = 下一站就是下車站；0 = 已抵達或已過站）。 */
    val remainingStops: Int,
    val nextStopId: String?,
    val nextStopName: String?,
    val currentPositionText: String?,
    /** 距離預計抵達下車站還剩幾分鐘（可能為負）。 */
    val minutesUntilAlighting: Int,
    /** 是否應觸發「準備下車」高優先權提醒（同趟只觸發一次）。 */
    val shouldAlertAlighting: Boolean,
    /** 是否應自動結束搭乘中追蹤並關閉前景服務。 */
    val shouldAutoEnd: Boolean,
    val autoEndReason: AutoEndReason?,
    /** 該車剩餘可選的下車站清單（供通知列「改下車站」按鈕使用）。 */
    val remainingAlightingOptions: List<AlightingStopOption>,
) {
    val estimatedArrivalText: String get() = TimeParser.format(estimatedArrivalMin)
    val scheduledArrivalText: String get() = TimeParser.format(scheduledArrivalMin)
    val delayText: String get() = delayText(delayMinutes)

    /** 常駐通知標題（例：「自強3000 285 次 · 晚 20 分」）。 */
    val notificationTitle: String
        get() = "$displayTypeName ${session.trainNo} 次 · $delayText"

    /** 常駐通知內文（例：「預計 00:09 抵彰化 · 剩 3 站 · 下一站：苗栗」）。 */
    val notificationBody: String
        get() = buildString {
            append("預計 $estimatedArrivalText 抵$alightingStationName")
            if (remainingStops > 0) {
                append(" · 剩 $remainingStops 站")
                if (!nextStopName.isNullOrBlank()) {
                    append(" · 下一站：$nextStopName")
                }
            } else {
                append(" · 即將到站")
            }
        }

    /** 到站前提醒標題。 */
    val alightingAlertTitle: String
        get() = "準備下車：即將抵達 $alightingStationName"

    /** 到站前提醒內文。 */
    val alightingAlertBody: String
        get() = buildString {
            append("$displayTypeName ${session.trainNo} 次")
            if (remainingStops == 1) {
                append(" · 下一站就是$alightingStationName")
            } else if (minutesUntilAlighting in 0..RidingTracker.ALIGHTING_ALERT_MINUTES) {
                append(" · 約 ${minutesUntilAlighting.coerceAtLeast(1)} 分鐘後抵達")
            }
            append("（預計 $estimatedArrivalText")
            if (delayMinutes > 0) append("，$delayText")
            append("）")
        }
}

/**
 * 搭乘中進度計算、到站前提醒與自動結束判定（純 Kotlin，可完整單元測試）。
 */
object RidingTracker {
    /** 到站前剩餘站數門檻（剩 1 站即提醒）。 */
    const val ALIGHTING_ALERT_STOPS = 1
    /** 到站前剩餘分鐘數門檻（≤ 5 分鐘即提醒）。 */
    const val ALIGHTING_ALERT_MINUTES = 5
    /** 超過預計抵達時間幾分鐘後自動結束追蹤。 */
    const val PAST_ETA_BUFFER_MINUTES = 15

    /** 這趟完全沒拿到過即時資料時，再多等這麼久才自動結束（審查 I11：誤點可能超過 15 分）。 */
    const val NO_LIVE_EXTRA_BUFFER_MINUTES = 45

    /** 變更下車站：若改往更後面或未提醒的站，重設 [alightingAlertSent] 以便在新下車站前正常提醒。 */
    fun changeAlightingStation(session: RidingSession, newStationId: String): RidingSession =
        if (newStationId == session.alightingStationId) session
        else session.copy(alightingStationId = newStationId, alightingAlertSent = false)

    fun evaluate(
        session: RidingSession,
        trip: Trip,
        stationsById: Map<String, Station>,
        live: TrainLive?,
        nowMin: Int,
        recentSamples: List<LocationSample> = emptyList(),
        pastEtaBufferMinutes: Int = PAST_ETA_BUFFER_MINUTES,
        /** 這趟最後一次已知的誤點（即時清單暫時沒有這班車、或 App 被重開時沿用）。 */
        knownDelay: Int? = null,
    ): RidingProgress {
        val originIdx = trip.indexOf(session.originStationId).coerceAtLeast(0)
        val rawAlightIdx = trip.indexOf(session.alightingStationId)
        val alightingIdx = if (rawAlightIdx > originIdx) rawAlightIdx else trip.stops.lastIndex
        val effectiveAlightingId = trip.stops[alightingIdx].stationId
        val alightingName = stationsById[effectiveAlightingId]?.name ?: effectiveAlightingId

        // 沒有即時資料時沿用最後一次已知誤點，不當成 0（審查 I11）
        val delay = (live?.delayMinutes ?: knownDelay ?: 0).coerceAtLeast(0)
        val etaBuffer = if (live == null && knownDelay == null) pastEtaBufferMinutes + NO_LIVE_EXTRA_BUFFER_MINUTES else pastEtaBufferMinutes
        val scheduledArr = trip.stops[alightingIdx].arrival
        val estimatedArr = TrainEta.estimatedMinutes(scheduledArr, delay)
        val minutesUntil = TrainEta.minutesFromNow(
            targetMin = estimatedArr,
            nowMin = nowMin,
            tripStartMin = trip.stops.first().departure,
        )

        val liveIdx = live?.let { trip.indexOf(it.stationId) } ?: -1
        var autoEndReason: AutoEndReason? = null

        val nextStopIdx: Int?
        val remainingStops: Int

        if (live != null && liveIdx >= 0) {
            when (live.status) {
                TrainStationStatus.APPROACHING -> {
                    if (liveIdx > alightingIdx) {
                        autoEndReason = AutoEndReason.PASSED_ALIGHTING
                        nextStopIdx = null
                        remainingStops = 0
                    } else {
                        nextStopIdx = liveIdx
                        remainingStops = (alightingIdx - liveIdx + 1).coerceAtLeast(1)
                    }
                }
                TrainStationStatus.AT_STATION -> {
                    when {
                        liveIdx == alightingIdx -> {
                            autoEndReason = AutoEndReason.ARRIVED_AT_ALIGHTING
                            nextStopIdx = null
                            remainingStops = 0
                        }
                        liveIdx > alightingIdx -> {
                            autoEndReason = AutoEndReason.PASSED_ALIGHTING
                            nextStopIdx = null
                            remainingStops = 0
                        }
                        else -> {
                            nextStopIdx = liveIdx + 1
                            remainingStops = alightingIdx - liveIdx
                        }
                    }
                }
                TrainStationStatus.DEPARTED -> {
                    if (liveIdx >= alightingIdx) {
                        autoEndReason = AutoEndReason.PASSED_ALIGHTING
                        nextStopIdx = null
                        remainingStops = 0
                    } else {
                        nextStopIdx = liveIdx + 1
                        remainingStops = alightingIdx - liveIdx
                    }
                }
            }
        } else {
            // 尚無即時看板資料時，依表定＋誤點與目前時間推算剩餘站數
            val upcomingIdx = ((originIdx + 1)..trip.stops.lastIndex).firstOrNull { idx ->
                val stopEta = TrainEta.estimatedMinutes(trip.stops[idx].arrival, delay)
                TrainEta.minutesFromNow(stopEta, nowMin, trip.stops.first().departure) > 0
            }
            if (upcomingIdx == null || upcomingIdx > alightingIdx) {
                nextStopIdx = null
                remainingStops = 0
            } else {
                nextStopIdx = upcomingIdx
                remainingStops = (alightingIdx - upcomingIdx + 1).coerceAtLeast(1)
            }
        }

        // 若未因到站結束，再檢查離線／偏離鐵路或超過預計抵達時間緩衝
        if (autoEndReason == null) {
            if (recentSamples.isNotEmpty() && RidingDetector.isOffRoute(recentSamples, trip, stationsById)) {
                autoEndReason = AutoEndReason.OFF_ROUTE
            } else if (minutesUntil <= -etaBuffer) {
                autoEndReason = AutoEndReason.PAST_ETA_BUFFER
            }
        }

        val shouldAutoEnd = autoEndReason != null
        val hitStopThreshold = remainingStops in 1..ALIGHTING_ALERT_STOPS
        val hitTimeThreshold = minutesUntil in 0..ALIGHTING_ALERT_MINUTES
        val shouldAlert = !session.alightingAlertSent && !shouldAutoEnd && (hitStopThreshold || hitTimeThreshold)

        val nextId = nextStopIdx?.takeIf { it in trip.stops.indices }?.let { trip.stops[it].stationId }
        val nextName = nextId?.let { stationsById[it]?.name ?: it }

        val selectableStart = maxOf(originIdx + 1, nextStopIdx ?: (originIdx + 1)).coerceAtMost(trip.stops.lastIndex)
        val remainingOptions = (selectableStart..trip.stops.lastIndex).map { idx ->
            val st = trip.stops[idx]
            AlightingStopOption(
                stationId = st.stationId,
                stationName = stationsById[st.stationId]?.name ?: st.stationId,
                scheduledArrivalMin = st.arrival,
                estimatedArrivalMin = TrainEta.estimatedMinutes(st.arrival, delay),
                isCurrentAlighting = st.stationId == effectiveAlightingId,
            )
        }

        return RidingProgress(
            session = session.copy(alightingStationId = effectiveAlightingId),
            displayTypeName = trip.displayTypeName,
            alightingStationName = alightingName,
            delayMinutes = delay,
            scheduledArrivalMin = scheduledArr,
            estimatedArrivalMin = estimatedArr,
            remainingStops = remainingStops,
            nextStopId = nextId,
            nextStopName = nextName,
            currentPositionText = live?.positionText,
            minutesUntilAlighting = minutesUntil,
            shouldAlertAlighting = shouldAlert,
            shouldAutoEnd = shouldAutoEnd,
            autoEndReason = autoEndReason,
            remainingAlightingOptions = remainingOptions,
        )
    }
}

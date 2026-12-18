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
import dev.railpal.domain.DayType
import dev.railpal.domain.TimeParser
import dev.railpal.domain.TrainEta
import dev.railpal.ui.MainActivity
import dev.railpal.ui.PinnedSummary
import dev.railpal.work.WidgetMidnightWorker
import dev.railpal.work.WidgetRefreshScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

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
) {
    val isDelayed: Boolean get() = TrainEta.isDelayed(delay)
    val heroArrText: String get() = if (isDelayed) "→ 預計 $arr" else "→ $arr"
    val compactArrText: String get() = "→$arr"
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

data class WidgetState(
    val dayTypeLabel: String,
    val routes: List<WidgetRoute>,
    val updated: String,
    val mock: Boolean,
    val error: String?,
)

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
    val white = FixedColorProvider(Color.White)
}

class RouteWidget : GlanceAppWidget() {

    override val sizeMode: SizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val localOnly = localOnlyRefresh
        localOnlyRefresh = false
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
        /** 為 true 時，下一次 provideGlance 只用本機時刻表與快取即時資料（0 TDX API 呼叫）。 */
        @Volatile
        private var localOnlyRefresh: Boolean = false

        fun shortType(t: String) = WidgetThemeColors.trainTypeLabel(t)

        /** 依班次表定時刻與即時誤點組裝單列 WidgetRow（抵達時間自動加上誤點並處理跨午夜）。 */
        fun buildRow(
            scheduledDepMin: Int,
            scheduledArrMin: Int,
            rawTypeName: String,
            trainNo: String,
            delayMinutes: Int?,
            transfer: Boolean,
            isFavoriteTrain: Boolean = false,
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
            )
        }

        /** 建立指定日期類型的 Widget 畫面狀態（純本機或使用傳入的 live，供 Widget 與設定頁預覽共用）。 */
        suspend fun buildState(
            repo: TraRepository,
            dayType: DayType,
            live: LiveSnapshot? = repo.cachedLive(),
            updated: String = TraRepository.now().let { "%02d:%02d".format(it.hour, it.minute) },
        ): WidgetState = try {
            val selected = repo.selectedWidgetRoutes(dayType).take(2)
            val mock = repo.isMock()
            WidgetState(
                dayTypeLabel = dayType.label,
                routes = selected.map { sel ->
                    val r = sel.route
                    val up = repo.upcoming(r.originId, r.destId, 4, live, prioritizeFavorites = true)
                    WidgetRoute(
                        originId = r.originId,
                        destId = r.destId,
                        title = r.title,
                        reason = sel.reason,
                        rows = up.options.map { o ->
                            val first = o.journey.legs.first()
                            buildRow(
                                scheduledDepMin = o.journey.departure,
                                scheduledArrMin = o.journey.arrival,
                                rawTypeName = first.trip.typeName,
                                trainNo = first.trip.trainNo,
                                delayMinutes = live?.trains?.get(first.trip.trainNo)?.delayMinutes,
                                transfer = !o.journey.isDirect,
                                isFavoriteTrain = o.journey.isDirect && first.trip.trainNo in up.favoriteTrainNos,
                            )
                        },
                        emptyText = PinnedSummary(r, up).emptyText,
                    )
                },
                updated = updated,
                mock = mock,
                error = live?.error,
            )
        } catch (e: DataSourceException) {
            WidgetState(dayType.label, emptyList(), updated, false, e.message)
        }

        suspend fun hasActiveWidgets(context: Context): Boolean =
            runCatching { GlanceAppWidgetManager(context).getGlanceIds(RouteWidget::class.java).isNotEmpty() }.getOrDefault(false)

        /** 正常刷新（含最多 1 次即時動態；桌面無 Widget 時不動作）。 */
        suspend fun updateAll(context: Context) {
            if (!hasActiveWidgets(context)) return
            localOnlyRefresh = false
            RouteWidget().updateAll(context)
        }

        /** 純本機刷新（0 次 TDX API 呼叫）：用於每日 00:00、放假狀態切換、規則與最愛變更。 */
        suspend fun updateAllLocalOnly(context: Context) {
            if (!hasActiveWidgets(context)) return
            localOnlyRefresh = true
            RouteWidget().updateAll(context)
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
            if (s.routes.isEmpty()) {
                EmptyStateContent(s, spec)
            } else {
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

        Column(modifier = modifier) {
            // 標頭第 1 列：大字路線名（寬版同列顯示標籤、時間與重整鈕；窄版右側放重整鈕）
            Row(
                modifier = GlanceModifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = route.title,
                    style = TextStyle(
                        color = GlancePalette.textPrimary,
                        fontSize = (if (isPrimaryRoute) spec.routeTitleSp else spec.routeTitleSp - 2).sp,
                        fontWeight = FontWeight.Bold,
                    ),
                    maxLines = 1,
                    modifier = GlanceModifier.defaultWeight().clickable(openRoute),
                )
                if (spec.inlineHeaderMeta) {
                    Box(modifier = GlanceModifier.padding(start = 6.dp).clickable(openRoute)) {
                        DayTagPill(badgeLabel)
                    }
                    if (isPrimaryRoute) {
                        Text(
                            text = state.updated,
                            style = TextStyle(
                                color = GlancePalette.textSecondary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                            ),
                            maxLines = 1,
                            modifier = GlanceModifier.padding(start = 8.dp, end = 6.dp),
                        )
                        RefreshCircleButton(compact = false)
                    }
                } else if (isPrimaryRoute) {
                    Box(modifier = GlanceModifier.padding(start = 6.dp)) {
                        RefreshCircleButton(compact = true)
                    }
                }
            }

            // 窄版標頭第 2 列：放假狀態膠囊 + 極簡更新時間戳
            if (!spec.inlineHeaderMeta && spec.showHeaderMetaRow) {
                Row(
                    modifier = GlanceModifier.fillMaxWidth().padding(top = 3.dp).clickable(openRoute),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    DayTagPill(badgeLabel)
                    Spacer(GlanceModifier.defaultWeight())
                    Text(
                        text = state.updated,
                        style = TextStyle(
                            color = GlancePalette.textSecondary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                        ),
                        maxLines = 1,
                    )
                }
            }

            // 班次卡片清單
            val rows = route.rows.take(maxRows)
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
                // 寬版主角卡：第 1 列「超大發車 → 抵達 ＋ 狀態膠囊」，第 2 列「★ 車種膠囊 車次 轉乘」
                Row(
                    modifier = GlanceModifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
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
                Row(
                    modifier = GlanceModifier.fillMaxWidth().padding(top = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TrainIdentityGroup(row, spec.typeBadgeSp, spec.trainNoSp, showFullTransfer = true)
                }
            } else {
                // 窄版 2×3 / 2×2 主角卡：3 行超清晰留白，大字絕不擠壓折行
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
                        text = row.heroArrText,
                        style = TextStyle(
                            color = if (row.isDelayed) GlancePalette.lateText else GlancePalette.textSecondary,
                            fontSize = spec.heroArrSp.sp,
                            fontWeight = if (row.isDelayed) FontWeight.Bold else FontWeight.Medium,
                        ),
                        maxLines = 1,
                        modifier = GlanceModifier.defaultWeight(),
                    )
                    if (row.transfer) {
                        TransferPill("轉乘")
                    }
                }
                Row(
                    modifier = GlanceModifier.fillMaxWidth().padding(top = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TrainIdentityGroup(
                        row = row,
                        badgeSp = if (row.trainType.length >= 4) (spec.typeBadgeSp - 1).coerceAtLeast(10) else spec.typeBadgeSp,
                        trainNoSp = spec.trainNoSp,
                        showFullTransfer = false,
                        compactBadge = row.trainType.length >= 4,
                    )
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
            // 寬版單行卡：發車 → 抵達 ｜ 車種膠囊 車次 ｜ 狀態膠囊（僅 3 個頂層子節點，符合 Glance 上限）
            Row(
                modifier = GlanceModifier
                    .fillMaxWidth()
                    .background(bg)
                    .cornerRadius(14.dp)
                    .padding(horizontal = 11.dp, vertical = 8.dp)
                    .clickable(openRoute),
                verticalAlignment = Alignment.CenterVertically,
            ) {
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
                    TrainIdentityGroup(row, spec.typeBadgeSp, 13, showFullTransfer = false, compactTransfer = true)
                }
                StatusPill(row.delay, spec.statusSp)
            }
        } else {
            // 窄版 2×3（或 3 格寬）雙行卡：第 1 列大字發車 (+轉乘小標) + 狀態膠囊；第 2 列車種膠囊 + 車次 + 抵達時間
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
                    Row(
                        modifier = GlanceModifier.defaultWeight(),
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
                        if (spec.isWide) {
                            Text(
                                text = " ${row.heroArrText}",
                                style = TextStyle(
                                    color = if (row.isDelayed) GlancePalette.lateText else GlancePalette.textSecondary,
                                    fontSize = spec.secondaryArrSp.sp,
                                    fontWeight = if (row.isDelayed) FontWeight.Bold else FontWeight.Medium,
                                ),
                                maxLines = 1,
                                modifier = GlanceModifier.padding(top = 2.dp),
                            )
                        } else if (row.transfer) {
                            Box(modifier = GlanceModifier.padding(start = 5.dp)) {
                                TransferPill("轉")
                            }
                        }
                    }
                    StatusPill(row.delay, spec.statusSp)
                }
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
                            showFullTransfer = spec.isWide,
                            compactTransfer = false,
                            compactBadge = !spec.isWide,
                        )
                    }
                    if (!spec.isWide) {
                        val tightCompact = row.trainType.length >= 4
                        Text(
                            text = row.compactArrText,
                            style = TextStyle(
                                color = if (row.isDelayed) GlancePalette.lateText else GlancePalette.textSecondary,
                                fontSize = if (tightCompact) 11.sp else 12.sp,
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
        showFullTransfer: Boolean,
        compactTransfer: Boolean = false,
        compactBadge: Boolean = false,
    ) {
        if (row.isFavoriteTrain) {
            Text(
                text = "★",
                style = TextStyle(
                    color = GlancePalette.star,
                    fontSize = trainNoSp.sp,
                    fontWeight = FontWeight.Bold,
                ),
                maxLines = 1,
                modifier = GlanceModifier.padding(end = if (compactBadge) 2.dp else 3.dp),
            )
        }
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
        if (row.transfer && (showFullTransfer || compactTransfer)) {
            Box(modifier = GlanceModifier.padding(start = 4.dp)) {
                TransferPill(if (showFullTransfer) "轉乘" else "轉")
            }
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
    private fun TransferPill(label: String) {
        Box(
            modifier = GlanceModifier
                .background(GlancePalette.transferBg)
                .cornerRadius(6.dp)
                .padding(horizontal = 5.dp, vertical = 1.dp),
        ) {
            Text(
                text = label,
                style = TextStyle(
                    color = GlancePalette.transferText,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                ),
                maxLines = 1,
            )
        }
    }

    @Composable
    private fun StatusPill(delay: Int?, fontSp: Int) {
        val isLate = delay != null && delay > 0
        Box(
            modifier = GlanceModifier
                .background(if (isLate) GlancePalette.lateBg else GlancePalette.onTimeBg)
                .cornerRadius(999.dp)
                .padding(horizontal = 8.dp, vertical = 3.dp),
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

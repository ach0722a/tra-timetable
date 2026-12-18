package dev.railpal.widget

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.action.ActionParameters
import androidx.glance.action.clickable
import androidx.glance.action.actionStartActivity
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
import androidx.glance.background
import androidx.glance.layout.Alignment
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
import androidx.glance.unit.ColorProvider
import dev.railpal.R
import dev.railpal.RailPalApp
import dev.railpal.data.DataSourceException
import dev.railpal.data.LiveSnapshot
import dev.railpal.data.TraRepository
import dev.railpal.domain.DayType
import dev.railpal.domain.TimeParser
import dev.railpal.ui.MainActivity
import dev.railpal.ui.PinnedSummary
import dev.railpal.work.WidgetMidnightWorker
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
)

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

class RouteWidget : GlanceAppWidget() {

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
        return buildState(repo, dayType, live, "%02d:%02d 更新".format(now.hour, now.minute))
    }

    companion object {
        // 與 App 相同的淺色青綠配色（文字色在白底對比度皆 ≥ 4.5:1）
        private val bg = Color(0xFFF7F9FA)
        private val fg = Color(0xFF1F2933)
        private val sub = Color(0xFF5B6670)
        private val accent = Color(0xFF0B7285)
        private val ok = Color(0xFF1A7A4A)
        private val late = Color(0xFFC62828)

        /** 為 true 時，下一次 provideGlance 只用本機時刻表與快取即時資料（0 TDX API 呼叫）。 */
        @Volatile
        private var localOnlyRefresh: Boolean = false

        fun shortType(t: String) = t.substringBefore("(")

        /** 建立指定日期類型的 Widget 畫面狀態（純本機或使用傳入的 live，供 Widget 與設定頁預覽共用）。 */
        suspend fun buildState(
            repo: TraRepository,
            dayType: DayType,
            live: LiveSnapshot? = repo.cachedLive(),
            updated: String = TraRepository.now().let { "%02d:%02d 更新".format(it.hour, it.minute) },
        ): WidgetState = try {
            val selected = repo.selectedWidgetRoutes(dayType).take(2)
            val mock = repo.isMock()
            WidgetState(
                dayTypeLabel = dayType.label,
                routes = selected.map { sel ->
                    val r = sel.route
                    val up = repo.upcoming(r.originId, r.destId, 3, live, prioritizeFavorites = true)
                    WidgetRoute(
                        originId = r.originId,
                        destId = r.destId,
                        title = r.title,
                        reason = sel.reason,
                        rows = up.options.map { o ->
                            val first = o.journey.legs.first()
                            WidgetRow(
                                dep = TimeParser.format(o.journey.departure),
                                arr = TimeParser.format(o.journey.arrival),
                                train = "${shortType(first.trip.typeName)} ${first.trip.trainNo}",
                                delay = live?.trains?.get(first.trip.trainNo)?.delayMinutes,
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
        Column(
            modifier = GlanceModifier.fillMaxSize().background(bg).cornerRadius(20.dp).padding(12.dp),
        ) {
            Row(modifier = GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "下一班 · ${s.dayTypeLabel}" + if (s.mock) "（示範）" else "",
                    style = TextStyle(color = ColorProvider(accent), fontSize = 13.sp, fontWeight = FontWeight.Bold),
                    modifier = GlanceModifier.defaultWeight().clickable(actionStartActivity<MainActivity>()),
                )
                Text(s.updated, style = TextStyle(color = ColorProvider(sub), fontSize = 11.sp))
                Spacer(GlanceModifier.width(8.dp))
                Image(
                    provider = ImageProvider(R.drawable.ic_widget_refresh),
                    contentDescription = "重新整理",
                    modifier = GlanceModifier.size(22.dp).clickable(actionRunCallback<RefreshAction>()),
                )
            }
            Spacer(GlanceModifier.height(6.dp))
            if (s.routes.isEmpty()) {
                Text(
                    s.error ?: "在 App 裡把路線加入我的最愛，這裡就會顯示接下來的班次。",
                    style = TextStyle(color = ColorProvider(fg), fontSize = 13.sp),
                    modifier = GlanceModifier.clickable(actionStartActivity<MainActivity>()),
                )
            }
            s.routes.forEach { r -> RouteBlock(r) }
        }
    }

    @Composable
    private fun RouteBlock(r: WidgetRoute) {
        val open = actionStartActivity(
            Intent().setClassName("dev.railpal", MainActivity::class.java.name)
                .putExtra(MainActivity.EXTRA_ORIGIN, r.originId)
                .putExtra(MainActivity.EXTRA_DEST, r.destId),
        )
        Column(modifier = GlanceModifier.fillMaxWidth().padding(vertical = 4.dp).clickable(open)) {
            Row(modifier = GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    r.title,
                    style = TextStyle(color = ColorProvider(fg), fontSize = 14.sp, fontWeight = FontWeight.Bold),
                    modifier = GlanceModifier.defaultWeight(),
                )
                if (r.reason.isNotBlank()) {
                    Text(
                        r.reason,
                        style = TextStyle(color = ColorProvider(accent), fontSize = 11.sp),
                    )
                }
            }
            if (r.rows.isEmpty()) {
                Text(r.emptyText, style = TextStyle(color = ColorProvider(sub), fontSize = 12.sp))
            }
            r.rows.forEach { row ->
                Row(modifier = GlanceModifier.fillMaxWidth().padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "${row.dep}→${row.arr}",
                        style = TextStyle(color = ColorProvider(fg), fontSize = 14.sp, fontWeight = FontWeight.Medium),
                    )
                    Spacer(GlanceModifier.width(6.dp))
                    Text(
                        (if (row.isFavoriteTrain) "★ " else "") + row.train + if (row.transfer) " 轉" else "",
                        style = TextStyle(
                            color = ColorProvider(if (row.isFavoriteTrain) accent else sub),
                            fontSize = 12.sp,
                            fontWeight = if (row.isFavoriteTrain) FontWeight.Bold else FontWeight.Normal,
                        ),
                        modifier = GlanceModifier.defaultWeight(),
                    )
                    val d = row.delay
                    Text(
                        when {
                            d == null || d <= 0 -> "準點"
                            else -> "晚${d}分"
                        },
                        style = TextStyle(
                            color = ColorProvider(if (d != null && d > 0) late else ok),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                        ),
                    )
                }
            }
        }
    }
}

class RefreshAction : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        RailPalApp.repo(context).live(force = true)
        RouteWidget().update(context, glanceId)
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

package dev.railpal.widget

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
import dev.railpal.ui.PinnedSummary
import dev.railpal.data.TraRepository
import dev.railpal.domain.TimeParser
import dev.railpal.ui.MainActivity

data class WidgetRow(val dep: String, val arr: String, val train: String, val delay: Int?, val transfer: Boolean)
data class WidgetRoute(
    val originId: String,
    val destId: String,
    val title: String,
    val rows: List<WidgetRow>,
    /** 沒有班次時的文字：只有當日時刻表確定沒車才是「今日已無班次」，否則「載入中…」／「稍後重試」。 */
    val emptyText: String = "載入中…",
)
data class WidgetState(val routes: List<WidgetRoute>, val updated: String, val mock: Boolean, val error: String?)

class RouteWidget : GlanceAppWidget() {

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val state = load(context)
        provideContent { Content(state) }
    }

    private suspend fun load(context: Context): WidgetState {
        val repo = RailPalApp.repo(context)
        val now = TraRepository.now()
        val updated = "%02d:%02d 更新".format(now.hour, now.minute)
        return try {
            val routes = repo.widgetRoutes().take(2)
            val live = repo.live()
            val mock = repo.isMock()
            WidgetState(
                routes = routes.map { r ->
                    val up = repo.upcoming(r.originId, r.destId, 3, live)
                    WidgetRoute(
                        r.originId, r.destId, r.title,
                        up.options.map { o ->
                            val first = o.journey.legs.first()
                            WidgetRow(
                                dep = TimeParser.format(o.journey.departure),
                                arr = TimeParser.format(o.journey.arrival),
                                train = "${shortType(first.trip.typeName)} ${first.trip.trainNo}",
                                delay = live.trains[first.trip.trainNo]?.delayMinutes,
                                transfer = !o.journey.isDirect,
                            )
                        },
                        emptyText = PinnedSummary(r, up).emptyText,
                    )
                },
                updated = updated,
                mock = mock,
                error = live.error,
            )
        } catch (e: DataSourceException) {
            WidgetState(emptyList(), updated, false, e.message)
        }
    }

    companion object {
        // 與 App 相同的淺色青綠配色（文字色在白底對比度皆 ≥ 4.5:1）
        private val bg = Color(0xFFF7F9FA)
        private val fg = Color(0xFF1F2933)
        private val sub = Color(0xFF5B6670)
        private val accent = Color(0xFF0B7285)
        private val ok = Color(0xFF1A7A4A)
        private val late = Color(0xFFC62828)

        fun shortType(t: String) = t.substringBefore("(")

        suspend fun updateAll(context: Context) = RouteWidget().updateAll(context)
    }

    @Composable
    private fun Content(s: WidgetState) {
        Column(
            modifier = GlanceModifier.fillMaxSize().background(bg).cornerRadius(20.dp).padding(12.dp),
        ) {
            Row(modifier = GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "下一班" + if (s.mock) "（示範）" else "",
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
            Text(r.title, style = TextStyle(color = ColorProvider(fg), fontSize = 14.sp, fontWeight = FontWeight.Bold))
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
                        row.train + if (row.transfer) " 轉" else "",
                        style = TextStyle(color = ColorProvider(sub), fontSize = 12.sp),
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

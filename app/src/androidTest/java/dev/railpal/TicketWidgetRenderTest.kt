package dev.railpal

import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.glance.appwidget.ExperimentalGlanceRemoteViewsApi
import androidx.glance.appwidget.GlanceRemoteViews
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.railpal.widget.RouteWidget
import dev.railpal.widget.WidgetPaidBookingCard
import dev.railpal.widget.WidgetPaidBookingLeg
import dev.railpal.widget.WidgetRidingCard
import dev.railpal.widget.WidgetState
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.LocalDate

/**
 * 用真的 RemoteViews 畫出小工具，逐一檢查文字有沒有變成「…」或被切掉，並存下圖片。
 * 圖片在 App 私有目錄 files/widget-shots/，只用假資料。
 */
@RunWith(AndroidJUnit4::class)
@OptIn(ExperimentalGlanceRemoteViewsApi::class)
class TicketWidgetRenderTest {

    private val app: Context = InstrumentationRegistry.getInstrumentation().targetContext

    /** 名稱 → 尺寸（dp）。 */
    private val sizes = listOf(
        "min" to (110 to 110),
        "2x2" to (155 to 150),
        "2x3" to (155 to 230),
        "outer-wide" to (232 to 172),
        "wide" to (330 to 172),
        "wide-tall" to (330 to 270),
        "inner" to (290 to 200),
        "inner-large" to (420 to 330),
    )

    private fun leg(type: String, no: String, from: String, to: String, dep: String, arr: String, seat: String?, delay: Int? = null, eta: String = arr) =
        WidgetPaidBookingLeg(type, no, from, to, dep, arr, eta, delay, seat != null, seat)

    private fun paid(vararg legs: WidgetPaidBookingLeg) = WidgetState(
        "上班日", emptyList(), "09:41", mock = true, error = null,
        paidBooking = WidgetPaidBookingCard(
            bookingCode = "TEST20261224",
            rideDate = LocalDate.of(2026, 12, 24),
            dateLabel = "12/24（週四）",
            compactDateLabel = "12/24(四)",
            countdownText = "約 22 小時後出發",
            routeTitle = "${legs.first().from} → ${legs.last().to}",
            legs = legs.toList(),
            transferSummaries = legs.drop(1).map { "${it.from}轉乘 · 等 19 分" },
            detailTrainNo = legs.last().trainNo,
            detailOriginId = null,
            detailDestId = null,
            detailDate = LocalDate.of(2026, 12, 24),
        ),
    )

    private val states = listOf(
        "single" to paid(leg("自強", "108", "彰化", "新竹", "08:18", "09:29", "4車19號")),
        "single-long" to paid(leg("自強3000", "1234", "新左營", "臺中港", "08:18", "09:29", "12車48號", 20, "09:49")),
        "transfer" to paid(
            leg("區間", "2224", "花壇", "彰化", "07:50", "07:59", null),
            leg("自強", "108", "彰化", "新竹", "08:18", "09:29", "4車19號"),
        ),
        "transfer-long" to paid(
            leg("自強3000", "1234", "新左營", "彰化", "05:50", "07:59", "12車48號"),
            leg("自強3000", "4321", "彰化", "長榮大學", "08:18", "09:29", "11車52號", 20, "09:49"),
        ),
        "riding" to WidgetState(
            "上班日", emptyList(), "09:41", mock = false, error = null,
            riding = WidgetRidingCard("1234", "自強3000", "2", "長榮大學", "23:49", "00:09", 20, 12, "新左營", "臺中港 → 新左營 之間"),
        ),
    )

    @Test fun nothingIsCutOff() = renderAll(listOf(1f to 1f, 1.3f to 1.3f))

    /** 小工具排好之後系統字體才變大：桌面用新字體重畫舊版面，也不能切掉任何字。 */
    @Test fun nothingIsCutOffWhenLauncherFontChangesLater() = renderAll(listOf(1f to 1.3f))

    private fun withFont(scale: Float) =
        app.createConfigurationContext(Configuration(app.resources.configuration).apply { fontScale = scale })

    /** [scales]：排版時的字體大小 → 桌面畫的時候的字體大小。 */
    private fun renderAll(scales: List<Pair<Float, Float>>) {
        val out = File(app.filesDir, "widget-shots").apply { mkdirs() }
        val problems = mutableListOf<String>()
        for ((planned, scale) in scales) {
            val context = withFont(planned)
            val launcher = withFont(scale)
            val density = context.resources.displayMetrics.density
            for ((sizeName, size) in sizes) for ((stateName, state) in states) {
                val tag = "${stateName}_${sizeName}_$scale" + if (planned == scale) "" else "_late"
                val remote = runBlocking {
                    GlanceRemoteViews().compose(context, DpSize(size.first.dp, size.second.dp)) { RouteWidget().Content(state) }
                }.remoteViews
                val w = (size.first * density).toInt()
                val h = (size.second * density).toInt()
                val texts = mutableListOf<String>()
                InstrumentationRegistry.getInstrumentation().runOnMainSync {
                    val host = FrameLayout(launcher)
                    host.addView(remote.apply(launcher, host))
                    host.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
                    host.layout(0, 0, w, h)
                    textViews(host).forEach { v ->
                        val text = v.text.toString()
                        texts += text
                        val layout = v.layout
                        val lines = layout?.lineCount ?: 0
                        if ((0 until lines).any { layout!!.getEllipsisCount(it) > 0 }) problems += "$tag：「$text」變成…"
                        if (layout != null && layout.height > v.height) problems += "$tag：「$text」上下被切"
                        if (layout != null && layout.getLineWidth(0) > v.width + 1) problems += "$tag：「$text」左右被切"
                        if (lines > 1) problems += "$tag：「$text」折行"
                        val r = Rect(0, 0, v.width, v.height)
                        host.offsetDescendantRectToMyCoords(v, r)
                        if (r.left < 0 || r.top < 0 || r.right > w || r.bottom > h) problems += "$tag：「$text」超出小工具 $r"
                    }
                    val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                    host.draw(Canvas(bitmap))
                    File(out, "$tag.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
                    bitmap.recycle()
                }
                val paid = state.paidBooking
                if (paid != null) {
                    for (seat in paid.legs.mapNotNull { it.seat }) assertEquals("$tag $texts", 1, texts.count { seat in it })
                    assertTrue("$tag $texts", texts.count { paid.bookingCode in it } <= 1)
                }
            }
        }
        assertTrue(problems.joinToString("\n"), problems.isEmpty())
    }

    private fun textViews(v: View): List<TextView> = when (v) {
        is TextView -> listOf(v)
        is ViewGroup -> (0 until v.childCount).flatMap { textViews(v.getChildAt(it)) }
        else -> emptyList()
    }
}

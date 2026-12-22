package dev.railpal.ui

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import dev.railpal.domain.TimeParser
import dev.railpal.domain.TripPeriod
import dev.railpal.domain.TripSummary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate

/** 分享回顧圖專用（獨立類別，避免和其他 FileProvider 在 manifest 合併時衝突）。 */
class TripShareProvider : FileProvider()

/** 把一段期間的搭車總結畫成 1080×1920 的直式圖。 */
object TripRecapImage {
    const val WIDTH = 1080
    const val HEIGHT = 1920
    private const val MARGIN = 84f

    /** [dates]、[seat] 為 null 時不放（預設），圖上就沒有確切日期與座位。 */
    fun draw(title: String, s: TripSummary, dates: String?, seat: String?): Bitmap {
        val bmp = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.shader = LinearGradient(0f, 0f, 0f, HEIGHT.toFloat(), 0xFF0B5563.toInt(), 0xFF1A97AA.toInt(), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, WIDTH.toFloat(), HEIGHT.toFloat(), p)
        p.shader = null

        text(c, "我的台鐵搭車回顧", MARGIN, 170f, 46f, SOFT)
        text(c, title, MARGIN, 262f, 80f, WHITE, bold = true)
        dates?.let { text(c, it, MARGIN, 322f, 36f, SOFT) }

        // 主角：搭了幾趟
        val count = s.tripCount.toString()
        val w = text(c, count, MARGIN, 590f, 260f, WHITE, bold = true, maxWidth = 700f)
        text(c, "趟", MARGIN + w + 24f, 590f, 84f, SOFT, bold = true)

        // 鐵軌
        p.color = 0x66FFFFFF
        c.drawRect(MARGIN, 660f, WIDTH - MARGIN, 666f, p)
        c.drawRect(MARGIN, 692f, WIDTH - MARGIN, 698f, p)
        var x = MARGIN + 12f
        while (x < WIDTH - MARGIN - 10f) {
            c.drawRect(x, 650f, x + 10f, 708f, p)
            x += 46f
        }

        val half = (WIDTH - MARGIN * 2 - 32f) / 2
        card(c, MARGIN, 760f, half, 210f, "總共搭了", TimeParser.duration(s.rideMinutes), null)
        card(
            c, MARGIN + half + 32f, 760f, half, 210f, "總共誤點",
            if (s.delayKnownLegs == 0) "沒有資料" else TimeParser.duration(s.delayMinutes),
            if (s.delayKnownLegs == 0) null else "${s.delayKnownLegs} 班裡有 ${s.onTimeLegs} 班準點",
        )
        val full = WIDTH - MARGIN * 2
        card(c, MARGIN, 1002f, full, 210f, "最常搭的車", s.topTrain?.label ?: "—", s.topTrain?.let { "搭了 ${it.count} 次" })
        card(
            c, MARGIN, 1244f, full, 210f, "最常誤點的車",
            s.topDelayed?.label ?: if (s.delayKnownLegs == 0) "沒有資料" else "沒有誤點，太幸運了",
            s.topDelayed?.let { "晚了 ${it.count} 次，平均 ${it.delayMinutes / it.count} 分" },
        )

        text(c, "最常走的路線", MARGIN, 1536f, 36f, SOFT)
        s.topRoutes.forEachIndexed { i, (route, n) ->
            val y = 1600f + i * 62f
            text(c, "${i + 1}　$route", MARGIN, y, 46f, WHITE, bold = true, maxWidth = full - 160f)
            text(c, "$n 趟", WIDTH - MARGIN, y, 42f, SOFT, align = Paint.Align.RIGHT)
        }
        seat?.let { text(c, "最常坐 $it", MARGIN, 1812f, 36f, SOFT, maxWidth = 640f) }
        text(c, "火車_台鐵時刻表", WIDTH - MARGIN, 1856f, 30f, 0xAAFFFFFF.toInt(), align = Paint.Align.RIGHT)
        return bmp
    }

    private const val WHITE = 0xFFFFFFFF.toInt()
    private const val SOFT = 0xFFD3F1F6.toInt()

    private fun card(c: Canvas, x: Float, y: Float, w: Float, h: Float, label: String, value: String, note: String?) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x26FFFFFF }
        c.drawRoundRect(RectF(x, y, x + w, y + h), 36f, 36f, p)
        val inner = w - 72f
        text(c, label, x + 36f, y + 60f, 34f, SOFT, maxWidth = inner)
        text(c, value, x + 36f, y + 128f, 58f, WHITE, bold = true, maxWidth = inner)
        note?.let { text(c, it, x + 36f, y + 180f, 34f, SOFT, maxWidth = inner) }
    }

    /** 畫一行字，太寬就縮小；回傳實際寬度。 */
    private fun text(
        c: Canvas,
        s: String,
        x: Float,
        y: Float,
        size: Float,
        color: Int,
        bold: Boolean = false,
        maxWidth: Float = WIDTH - MARGIN * 2,
        align: Paint.Align = Paint.Align.LEFT,
    ): Float {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            textSize = size
            textAlign = align
            typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        }
        val w = p.measureText(s)
        if (w > maxWidth) p.textSize = size * maxWidth / w
        c.drawText(s, x, y, p)
        return p.measureText(s)
    }

    private fun fileName() = "台鐵搭車回顧_${System.currentTimeMillis()}.png"

    /** 存到相簿（Android 10 以上不需要任何權限）。 */
    fun saveToGallery(context: Context, bmp: Bitmap): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
        val cr = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, fileName())
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/台鐵搭車回顧")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val uri = runCatching { cr.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) }.getOrNull() ?: return false
        return runCatching {
            cr.openOutputStream(uri)!!.use { check(bmp.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            cr.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
        }.onFailure { runCatching { cr.delete(uri, null, null) } }.isSuccess
    }

    fun shareIntent(context: Context, bmp: Bitmap): Intent {
        val dir = File(context.cacheDir, "trip_recap").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val file = File(dir, fileName())
        file.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        val uri = FileProvider.getUriForFile(context, context.packageName + ".tripshare", file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = android.content.ClipData.newRawUri(null, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return Intent.createChooser(send, "分享搭車回顧")
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TripRecapDialog(period: TripPeriod, today: LocalDate, summary: TripSummary, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var showDates by remember { mutableStateOf(false) }
    var showSeat by remember { mutableStateOf(false) }
    var bitmap by remember { mutableStateOf<Bitmap?>(null) }
    var status by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(period, summary, showDates, showSeat) {
        val first = summary.firstDate
        val last = summary.lastDate
        val dates = if (showDates && first != null && last != null) {
            "${first.format(MainViewModel.dateTimeFmt)} – ${last.format(MainViewModel.dateTimeFmt)}"
        } else {
            null
        }
        bitmap = withContext(Dispatchers.Default) {
            TripRecapImage.draw(period.title(today), summary, dates, summary.topSeat.takeIf { showSeat })
        }
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text("回顧圖") },
                    navigationIcon = { IconButton(onClick = onDismiss) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") } },
                )
            },
        ) { pad ->
            Column(
                Modifier.padding(pad).fillMaxSize().padding(horizontal = 16.dp).padding(bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    val b = bitmap
                    if (b == null) {
                        CircularProgressIndicator()
                    } else {
                        Image(
                            b.asImageBitmap(),
                            "搭車回顧圖預覽",
                            contentScale = ContentScale.Fit,
                            modifier = Modifier.clip(RoundedCornerShape(12.dp)),
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(showDates, { showDates = !showDates }, { Text("放上日期範圍") })
                    if (summary.topSeat != null) FilterChip(showSeat, { showSeat = !showSeat }, { Text("放上常坐座位") })
                }
                status?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.secondary) }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        OutlinedButton(
                            onClick = {
                                val b = bitmap ?: return@OutlinedButton
                                scope.launch {
                                    val ok = withContext(Dispatchers.IO) { TripRecapImage.saveToGallery(ctx, b) }
                                    status = if (ok) "已存到相簿" else "存不進相簿，請改用分享"
                                }
                            },
                            enabled = bitmap != null,
                            modifier = Modifier.weight(1f),
                        ) { Text("存到相簿") }
                    }
                    Button(
                        onClick = {
                            val b = bitmap ?: return@Button
                            scope.launch {
                                val intent = withContext(Dispatchers.IO) { runCatching { TripRecapImage.shareIntent(ctx, b) }.getOrNull() }
                                if (intent == null || runCatching { ctx.startActivity(intent) }.isFailure) status = "無法分享，請再試一次"
                            }
                        },
                        enabled = bitmap != null,
                        modifier = Modifier.weight(1f),
                    ) { Text("分享") }
                }
            }
        }
    }
}

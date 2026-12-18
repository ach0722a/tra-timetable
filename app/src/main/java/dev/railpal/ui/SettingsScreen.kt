package dev.railpal.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.railpal.data.ThemeMode
import dev.railpal.data.TraRepository
import dev.railpal.domain.DayType
import dev.railpal.widget.WidgetState
import java.time.Instant
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(state: UiState, vm: MainViewModel, modifier: Modifier = Modifier) {
    val settings by vm.settings.collectAsState()
    val lastSync by vm.lastSync.collectAsState()
    val favorites by vm.favorites.collectAsState()
    val favTrains by vm.favoriteTrains.collectAsState()
    val routeUsage by vm.routeUsage.collectAsState()
    val favStations by vm.favoriteStations.collectAsState()
    var id by remember { mutableStateOf("") }
    var secret by remember { mutableStateOf("") }
    var pickingWorkday by remember { mutableStateOf(false) }
    var previewDayType by remember(state.todayDayType) { mutableStateOf(state.todayDayType) }
    var widgetPreview by remember { mutableStateOf<WidgetState?>(null) }

    LaunchedEffect(previewDayType, settings, favorites, favTrains, routeUsage, state.pinned) {
        widgetPreview = vm.loadWidgetPreview(previewDayType)
    }

    Column(modifier) {
        TopAppBar(
            title = { Text("設定") },
            navigationIcon = { IconButton(onClick = { vm.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") } },
        )
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            ElevatedCard {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("桌面 Widget 與放假自動切換", style = MaterialTheme.typography.titleMedium)
                    val today = TraRepository.now().toLocalDate()
                    val yearsText = vm.repo.calendar.years.sorted().joinToString("、").ifEmpty { "週末判斷" }
                    Text(
                        "今日：${today.format(MainViewModel.dateTimeFmt)}（${state.todayDayType.label}）· 政府辦公日曆：$yearsText 年（不含臨時颱風假）",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.secondary,
                    )
                    Text(
                        "Widget 會於每日 00:00 與放假狀態變更時自動依本機資料切換路線（不增加 TDX 呼叫），同路線優先顯示尚未發車的最愛車次。",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    HorizontalDivider(Modifier.padding(vertical = 4.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("上班日預設路線", style = MaterialTheme.typography.titleSmall)
                            Text(
                                "${settings.workdayOriginName} → ${settings.workdayDestName}" +
                                    if (settings.workdayCustomized) "（已自訂）" else "（初始預設，無規則時採自動學習）",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        OutlinedButton(onClick = { pickingWorkday = true }) { Text("選擇") }
                    }
                    if (settings.workdayCustomized) {
                        TextButton(onClick = vm::resetWorkdayDefault) { Text("恢復初始預設（新竹 → 花壇）") }
                    }
                    HorizontalDivider(Modifier.padding(vertical = 4.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("自動學習紀錄（${routeUsage.size} 筆）", style = MaterialTheme.typography.titleSmall)
                            val topSummary = DayType.entries.mapNotNull { dt ->
                                routeUsage.filter { it.dayType == dt.name }
                                    .maxWithOrNull(compareBy<dev.railpal.data.db.RouteUsageEntity> { it.count }.thenBy { it.lastUsed })
                                    ?.let { "${dt.label}：${it.originName}→${it.destName}（${it.count}次）" }
                            }.joinToString("；")
                            Text(
                                topSummary.ifEmpty { "尚未累積紀錄；日常查詢後會在沒有指定規則時自動採用最常查的路線。" },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = vm::clearAutoLearning,
                            enabled = routeUsage.isNotEmpty(),
                        ) { Text("清除自動學習紀錄") }
                        val ctx = androidx.compose.ui.platform.LocalContext.current
                        OutlinedButton(onClick = {
                            val mgr = android.appwidget.AppWidgetManager.getInstance(ctx)
                            val provider = android.content.ComponentName(ctx, dev.railpal.widget.RouteWidgetReceiver::class.java)
                            if (mgr.isRequestPinAppWidgetSupported) mgr.requestPinAppWidget(provider, null, null)
                        }) { Text("加到主畫面") }
                    }
                    HorizontalDivider(Modifier.padding(vertical = 4.dp))
                    Text("Widget 預覽（切換模擬日期類型）", style = MaterialTheme.typography.titleSmall)
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        listOf(
                            DayType.EVE_OF_HOLIDAY,
                            DayType.LAST_DAY_OF_HOLIDAY,
                            DayType.WORKDAY,
                            DayType.HOLIDAY,
                        ).forEach { dt ->
                            FilterChip(
                                selected = previewDayType == dt,
                                onClick = { previewDayType = dt },
                                label = { Text(dt.label + if (dt == state.todayDayType) "（今）" else "") },
                            )
                        }
                    }
                    widgetPreview?.let { WidgetPreviewCard(it) }
                }
            }
            ElevatedCard {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("主題", style = MaterialTheme.typography.titleMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ThemeMode.entries.forEach { m ->
                            FilterChip(selected = settings.theme == m, onClick = { vm.setTheme(m) }, label = { Text(m.label) })
                        }
                    }
                    Text("預設固定淺色，手機開深色模式也不會變。", style = MaterialTheme.typography.bodySmall)
                }
            }
            ElevatedCard {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("TDX API 金鑰", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "目前使用：${state.keySource}。" + when {
                            vm.repo.hasBuiltInKey -> "此 APK 建置時已從 local.properties 注入金鑰；在這裡輸入會優先使用（加密存放於 Android Keystore）。"
                            else -> "此 APK 不含內建金鑰。在這裡輸入 Client ID / Secret 後加密存放於 Android Keystore；申請方式見 docs/TDX-setup.md。"
                        },
                        style = MaterialTheme.typography.bodySmall,
                    )
                    OutlinedTextField(
                        value = id, onValueChange = { id = it }, label = { Text("Client ID") },
                        singleLine = true, modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = secret, onValueChange = { secret = it }, label = { Text("Client Secret") },
                        singleLine = true, visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { vm.saveCredentials(id, secret); id = ""; secret = "" }) { Text("儲存") }
                        OutlinedButton(onClick = vm::clearCredentials) { Text("刪除設定頁金鑰") }
                    }
                    Text(
                        "金鑰只會傳給 TDX 官方授權伺服器，不會寫入記錄檔或錯誤訊息。",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            ElevatedCard {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("資料", style = MaterialTheme.typography.titleMedium)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("使用示範資料")
                            Text("即使有金鑰也改用離線示範時刻", style = MaterialTheme.typography.bodySmall)
                        }
                        Switch(checked = settings.forceMock, onCheckedChange = vm::setForceMock)
                    }
                    Text("目前來源：${if (!state.sourceReady) "載入中…" else if (state.mock) "示範資料" else "TDX"}", style = MaterialTheme.typography.bodySmall)
                    Text(
                        "最近一次時刻表更新：" + (lastSync?.let {
                            ZonedDateTime.ofInstant(Instant.ofEpochMilli(it.fetchedAt), TraRepository.zone)
                                .format(DateTimeFormatter.ofPattern("M/d HH:mm")) + "（${it.date}，${it.tripCount} 班）"
                        } ?: "尚未更新"),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Text("每天會在背景自動更新今天與明天的時刻表，離線也能查詢。", style = MaterialTheme.typography.bodySmall)
                    OutlinedButton(onClick = vm::syncNow) { Text("立即更新時刻表") }
                }
            }
            ElevatedCard {
                Column(Modifier.padding(16.dp)) {
                    Text("最短轉乘時間：${settings.minTransfer} 分", style = MaterialTheme.typography.titleMedium)
                    Text("臺北、臺中、高雄等大站固定至少 7 分。", style = MaterialTheme.typography.bodySmall)
                    Slider(
                        value = settings.minTransfer.toFloat(),
                        onValueChange = { vm.setMinTransfer(it.toInt()) },
                        valueRange = 2f..15f,
                        steps = 12,
                    )
                }
            }
            ElevatedCard {
                Column(Modifier.padding(16.dp)) {
                    Text("關於", style = MaterialTheme.typography.titleMedium)
                    Text("自用版：無廣告、無付費功能、無追蹤或分析 SDK。訂票請使用官方台鐵e訂通或臺鐵官網。", style = MaterialTheme.typography.bodySmall)
                    Spacer(Modifier.height(4.dp))
                    Text("資料來源：交通部 TDX 運輸資料流通服務平臺；政府辦公日曆表（行政院人事行政總處）。", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }

    if (pickingWorkday) {
        val curOrigin = state.stations.firstOrNull { it.id == settings.workdayOriginId } ?: state.origin
        val curDest = state.stations.firstOrNull { it.id == settings.workdayDestId } ?: state.dest
        StationPicker(
            stations = state.stations,
            favoriteIds = favStations.map { it.stationId },
            origin = curOrigin,
            dest = curDest,
            startWithDest = false,
            onConfirm = { o, d ->
                if (o != null && d != null && o.id != d.id) vm.setWorkdayDefault(o, d)
                pickingWorkday = false
            },
            onDismiss = { pickingWorkday = false },
            onToggleFavorite = vm::toggleFavoriteStation,
            onReorderFavorites = vm::reorderFavoriteStations,
            title = "選擇上班日預設路線",
        )
    }
}

@Composable
private fun WidgetPreviewCard(s: WidgetState) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = Color(0xFFF7F9FA),
        shadowElevation = 2.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(12.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "下一班 · ${s.dayTypeLabel}" + if (s.mock) "（示範）" else "",
                    color = Color(0xFF0B7285),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                Text(s.updated, color = Color(0xFF5B6670), fontSize = 11.sp)
            }
            Spacer(Modifier.height(6.dp))
            if (s.routes.isEmpty()) {
                Text(s.error ?: "尚未設定路線", color = Color(0xFF1F2933), fontSize = 13.sp)
            }
            s.routes.forEach { r ->
                Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(r.title, color = Color(0xFF1F2933), fontSize = 14.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                        if (r.reason.isNotBlank()) {
                            Text(r.reason, color = Color(0xFF0B7285), fontSize = 11.sp)
                        }
                    }
                    if (r.rows.isEmpty()) {
                        Text(r.emptyText, color = Color(0xFF5B6670), fontSize = 12.sp)
                    }
                    r.rows.forEach { row ->
                        Row(Modifier.fillMaxWidth().padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("${row.dep}→${row.arr}", color = Color(0xFF1F2933), fontSize = 14.sp, fontWeight = FontWeight.Medium)
                            Spacer(Modifier.width(6.dp))
                            Text(
                                (if (row.isFavoriteTrain) "★ " else "") + row.train + if (row.transfer) " 轉" else "",
                                color = if (row.isFavoriteTrain) Color(0xFF0B7285) else Color(0xFF5B6670),
                                fontSize = 12.sp,
                                fontWeight = if (row.isFavoriteTrain) FontWeight.Bold else FontWeight.Normal,
                                modifier = Modifier.weight(1f),
                            )
                            val d = row.delay
                            Text(
                                if (d == null || d <= 0) "準點" else "晚${d}分",
                                color = if (d != null && d > 0) Color(0xFFC62828) else Color(0xFF1A7A4A),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                }
            }
        }
    }
}

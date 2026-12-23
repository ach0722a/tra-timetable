package dev.railpal.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import dev.railpal.data.CalendarBookingScanner
import dev.railpal.data.ThemeMode
import dev.railpal.data.TraRepository
import dev.railpal.domain.DayType
import dev.railpal.riding.RidingNotifications
import dev.railpal.widget.WidgetLayoutSpec
import dev.railpal.domain.RowLabels
import dev.railpal.widget.WidgetRoute
import dev.railpal.widget.WidgetRow
import dev.railpal.widget.WidgetState
import dev.railpal.widget.WidgetThemeColors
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
    val hiddenTickets by vm.hiddenTickets.collectAsState()
    var id by remember { mutableStateOf("") }
    var secret by remember { mutableStateOf("") }
    var pickingWorkday by remember { mutableStateOf(false) }
    var previewDayType by remember(state.todayDayType) { mutableStateOf(state.todayDayType) }
    var previewWide by remember { mutableStateOf(false) }
    var widgetPreview by remember { mutableStateOf<WidgetState?>(null) }
    var showBgLocationDialog by remember { mutableStateOf(false) }
    var showCalendarPermDialog by remember { mutableStateOf(false) }
    var bgPermissionStatus by remember { mutableStateOf(0) } // 觸發權限狀態重讀

    val ctx = LocalContext.current
    val hasCalendarPerm = remember(bgPermissionStatus) {
        CalendarBookingScanner.hasCalendarPermission(ctx)
    }
    val requestCalendarPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        bgPermissionStatus++
        if (granted) {
            vm.setCalendarSyncEnabled(true)
        } else {
            vm.dismissCalendarPrompt()
            vm.setCalendarSyncEnabled(false)
        }
    }
    val hasCoarse = remember(bgPermissionStatus) {
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
    }
    val hasBgLocation = remember(bgPermissionStatus) {
        Build.VERSION.SDK_INT < Build.VERSION_CODES.Q ||
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED
    }
    val requestNotifPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        bgPermissionStatus++
    }
    val requestBgLocPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        bgPermissionStatus++
        vm.setAutoDetectRiding(true)
    }
    val requestCoarsePerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        bgPermissionStatus++
        if (granted) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_BACKGROUND_LOCATION) != PackageManager.PERMISSION_GRANTED
            ) {
                showBgLocationDialog = true
            } else {
                vm.setAutoDetectRiding(true)
            }
        } else {
            vm.setAutoDetectRiding(false)
        }
    }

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
                    val totalBookings = state.paidCalendarBookings.size + state.calendarBookings.size
                    Text("顯示行事曆訂票", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("顯示行事曆訂票", style = MaterialTheme.typography.titleSmall)
                            Text(
                                when {
                                    settings.calendarSyncEnabled && hasCalendarPerm ->
                                        "已啟用（本機記憶體掃描，目前辨識 $totalBookings 筆即將搭乘）"
                                    settings.calendarSyncEnabled ->
                                        "已開啟，但尚未取得行事曆讀取權限"
                                    else ->
                                        "目前關閉；開啟後才會請求行事曆權限並於首頁與 Widget 顯示訂票"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.secondary,
                            )
                        }
                        Switch(
                            checked = settings.calendarSyncEnabled && hasCalendarPerm,
                            onCheckedChange = { enable ->
                                if (!enable) {
                                    vm.setCalendarSyncEnabled(false)
                                } else if (hasCalendarPerm) {
                                    vm.setCalendarSyncEnabled(true)
                                } else {
                                    showCalendarPermDialog = true
                                }
                            },
                        )
                    }
                    if (settings.calendarSyncEnabled && hasCalendarPerm) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                RowLabels.calendarScanStatus(state.calendarLastScan, state.paidCalendarBookings.size),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.weight(1f),
                            )
                            OutlinedButton(onClick = { vm.rescanCalendarBookings(showToast = true) }) {
                                Text("立即重讀")
                            }
                        }
                    }
                    RowLabels.hiddenTicketsLabel(hiddenTickets.size)?.let { label ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                label,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = { vm.showAllHiddenTickets() }) { Text("全部顯示") }
                        }
                    }
                    Text(
                        "僅讀取手機行事曆中含 TRA_BOOKING_V1 標記的台鐵已付款訂票與「台鐵付款提醒」事件，僅於手機記憶體即時解析，絕不上傳、絕不儲存非訂票行程、絕不記錄 log。",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Text(
                        "預設關閉，絕不在啟動時主動要求權限；若拒絕授權或關閉開關，Widget 與首頁維持原有最愛路線行為。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            ElevatedCard {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("搭乘中模式與自動偵測上車", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("自動偵測上車（搭乘中模式）", style = MaterialTheme.typography.titleSmall)
                            Text(
                                if (settings.autoDetectRiding) {
                                    if (hasBgLocation) "已啟用（已取得背景大約位置）" else "已啟用（前景大約位置，手動模式隨時可用）"
                                } else {
                                    "目前關閉；仍可在班次頁手動點「我在這班車上」"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.secondary,
                            )
                        }
                        Switch(
                            checked = settings.autoDetectRiding,
                            onCheckedChange = { enable ->
                                if (!enable) {
                                    vm.setAutoDetectRiding(false)
                                } else {
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                        !RidingNotifications.hasNotificationPermission(ctx)
                                    ) {
                                        requestNotifPerm.launch(Manifest.permission.POST_NOTIFICATIONS)
                                    }
                                    if (!hasCoarse) {
                                        showBgLocationDialog = true
                                    } else if (!hasBgLocation) {
                                        showBgLocationDialog = true
                                    } else {
                                        vm.setAutoDetectRiding(true)
                                    }
                                }
                            },
                        )
                    }
                    Text(
                        "省電運作方式：只會在最近查詢或最愛班次開車前後 15 分鐘、且手機在出發站 500 公尺內時，短暫以「大約位置（非高精度 GPS）」每 30–60 秒確認一次是否上車；上車後於通知列即時顯示誤點、預計抵達時間、剩餘站數，到站前 1 站或 5 分鐘內震動提醒，下車即完全停止服務。",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Text(
                        "隱私保證：所有定位座標僅在手機記憶體中本機運算，絕不上傳任何伺服器、絕不寫入記錄檔或本機檔案。即使不開啟自動偵測或拒絕背景定位，仍可隨時在班次詳情、查詢結果或最愛車次點「我在這班車上」使用完整通知與下車提醒。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            ElevatedCard {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("搭車紀錄", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("自動記錄搭車", style = MaterialTheme.typography.titleSmall)
                            Text(
                                if (settings.autoRecordTrips) "到站後、或已付款車票過了抵達時間，自動記一筆"
                                else "目前關閉；仍可在紀錄頁手動新增",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.secondary,
                            )
                        }
                        Switch(checked = settings.autoRecordTrips, onCheckedChange = { vm.setAutoRecordTrips(it) })
                    }
                    Text(
                        "紀錄只存在這支手機上，不會上傳，也不存訂票代碼和定位。換手機或移除 App 前，請先到紀錄頁右上角選單「匯出備份」，再到新手機匯入。",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    OutlinedButton(onClick = vm::openTrips) { Text("看搭車紀錄") }
                }
            }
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
                        "平常每 15 分鐘省電更新；下一班車 25 分鐘內發車自動加速為每 2 分鐘，搭乘中與常駐通知共用即時快取（0 額外呼叫）。誤點時抵達時間會自動加上誤點並以紅字標示。",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    HorizontalDivider(Modifier.padding(vertical = 4.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("上班日預設路線", style = MaterialTheme.typography.titleSmall)
                            Text(
                                "${settings.workdayOriginName} → ${settings.workdayDestName}" +
                                    if (settings.workdayCustomized) "（已自訂）" else "（初始預設，沒設規則時改顯示你最常查的路線）",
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
                            Text("常查路線紀錄（${routeUsage.size} 筆）", style = MaterialTheme.typography.titleSmall)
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
                        ) { Text("清除常查路線紀錄") }
                        val ctx = androidx.compose.ui.platform.LocalContext.current
                        OutlinedButton(onClick = {
                            val mgr = android.appwidget.AppWidgetManager.getInstance(ctx)
                            val provider = android.content.ComponentName(ctx, dev.railpal.widget.RouteWidgetReceiver::class.java)
                            if (mgr.isRequestPinAppWidgetSupported) mgr.requestPinAppWidget(provider, null, null)
                        }) { Text("加到主畫面") }
                    }
                    HorizontalDivider(Modifier.padding(vertical = 4.dp))
                    Text("Widget 預覽（支援自由調整大小）", style = MaterialTheme.typography.titleSmall)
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
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FilterChip(
                            selected = !previewWide,
                            onClick = { previewWide = false },
                            label = { Text("2×3 精巧") },
                        )
                        FilterChip(
                            selected = previewWide,
                            onClick = { previewWide = true },
                            label = { Text("4×3 寬版") },
                        )
                    }
                    val previewDark = useDarkTheme(settings.theme, isSystemInDarkTheme())
                    widgetPreview?.let {
                        Box(
                            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            WidgetPreviewCard(
                                s = it,
                                wide = previewWide,
                                dark = previewDark,
                            )
                        }
                    }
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

    if (showCalendarPermDialog) {
        AlertDialog(
            onDismissRequest = { showCalendarPermDialog = false },
            title = { Text("顯示行事曆訂票：權限說明") },
            text = {
                Text(
                    "僅讀取手機行事曆中含 TRA_BOOKING_V1 標記的台鐵已付款訂票與「台鐵付款提醒」事件，僅在手機記憶體即時解析，絕不上傳、不儲存非訂票行程、不記錄 log。\n\n" +
                        "本功能只會讀取日曆（絕不修改或新增事件）。若不想授權，點「暫不開啟」即可，其餘查詢與 Widget 功能完全不受影響。",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showCalendarPermDialog = false
                        requestCalendarPerm.launch(Manifest.permission.READ_CALENDAR)
                    },
                ) { Text("了解並前往授權") }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        showCalendarPermDialog = false
                        vm.dismissCalendarPrompt()
                    },
                ) { Text("暫不開啟") }
            },
        )
    }

    if (showBgLocationDialog) {
        AlertDialog(
            onDismissRequest = { showBgLocationDialog = false },
            title = { Text("背景大約位置權限說明") },
            text = {
                Text(
                    "自動偵測上車只會在你查詢過或最愛班次「開車前後 15 分鐘」且靠近出發站 500 公尺內時，短暫讀取一次手機大約位置（不開高精度 GPS），確認已離站或到達即立刻關閉。\n\n" +
                        "所有座標只在本機記憶體計算，絕不上傳、不寫入 log 或檔案。若不想授與背景位置，點「暫不開啟」即可，你仍可隨時手動點「我在這班車上」。",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showBgLocationDialog = false
                        vm.markBgLocationPrompted()
                        if (!hasCoarse) {
                            requestCoarsePerm.launch(Manifest.permission.ACCESS_COARSE_LOCATION)
                        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && !hasBgLocation) {
                            requestBgLocPerm.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
                        } else {
                            vm.setAutoDetectRiding(true)
                        }
                    },
                ) { Text("了解並前往授權") }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        showBgLocationDialog = false
                        vm.markBgLocationPrompted()
                    },
                ) { Text("暫不開啟") }
            },
        )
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
private fun WidgetPreviewCard(s: WidgetState, wide: Boolean, dark: Boolean) {
    val spec = remember(wide) {
        if (wide) WidgetLayoutSpec.from(310f, 225f) else WidgetLayoutSpec.from(175f, 270f)
    }
    val containerColor = if (dark) WidgetThemeColors.containerNight else WidgetThemeColors.containerDay
    val cardColor = if (dark) WidgetThemeColors.cardNight else WidgetThemeColors.cardDay
    val heroCardColor = if (dark) WidgetThemeColors.heroCardNight else WidgetThemeColors.heroCardDay
    val accentColor = if (dark) WidgetThemeColors.accentNight else WidgetThemeColors.accentDay
    val textPrimary = if (dark) WidgetThemeColors.textPrimaryNight else WidgetThemeColors.textPrimaryDay
    val textSecondary = if (dark) WidgetThemeColors.textSecondaryNight else WidgetThemeColors.textSecondaryDay
    val tagBg = if (dark) WidgetThemeColors.tagBgNight else WidgetThemeColors.tagBgDay
    val refreshBg = if (dark) WidgetThemeColors.refreshBgNight else WidgetThemeColors.refreshBgDay
    val transferBg = if (dark) WidgetThemeColors.transferBgNight else WidgetThemeColors.transferBgDay
    val transferText = if (dark) WidgetThemeColors.transferTextNight else WidgetThemeColors.transferTextDay
    val starColor = if (dark) WidgetThemeColors.starNight else WidgetThemeColors.starDay
    val onTimeBg = if (dark) WidgetThemeColors.onTimeBgNight else WidgetThemeColors.onTimeBgDay
    val onTimeText = if (dark) WidgetThemeColors.onTimeTextNight else WidgetThemeColors.onTimeTextDay
    val lateBg = if (dark) WidgetThemeColors.lateBgNight else WidgetThemeColors.lateBgDay
    val lateText = if (dark) WidgetThemeColors.lateTextNight else WidgetThemeColors.lateTextDay

    Surface(
        shape = RoundedCornerShape(22.dp),
        color = containerColor,
        shadowElevation = 3.dp,
        modifier = if (wide) Modifier.fillMaxWidth() else Modifier.width(214.dp),
    ) {
        Column(Modifier.padding(spec.outerPaddingDp.dp)) {
            if (s.routes.isEmpty()) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "台鐵時刻表",
                        color = textPrimary,
                        fontSize = spec.routeTitleSp.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    PreviewRefreshCircle(refreshBg, accentColor, compact = !wide)
                }
                Spacer(Modifier.height(8.dp))
                Surface(shape = RoundedCornerShape(16.dp), color = cardColor, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(s.error ?: "尚未設定最愛路線", color = textPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                        Text("加入最愛路線後，即可在桌面即時查看下一班車與誤點。", color = textSecondary, fontSize = 12.sp)
                    }
                }
            } else {
                val (routeCount, maxRows) = spec.routeSlice(s.routes.size)
                s.routes.take(routeCount).forEachIndexed { idx, route ->
                    if (idx > 0) Spacer(Modifier.height(10.dp))
                    PreviewRouteSection(
                        route = route,
                        state = s,
                        spec = spec,
                        maxRows = maxRows,
                        isPrimaryRoute = idx == 0,
                        cardColor = cardColor,
                        heroCardColor = heroCardColor,
                        accentColor = accentColor,
                        textPrimary = textPrimary,
                        textSecondary = textSecondary,
                        tagBg = tagBg,
                        refreshBg = refreshBg,
                        transferBg = transferBg,
                        transferText = transferText,
                        starColor = starColor,
                        onTimeBg = onTimeBg,
                        onTimeText = onTimeText,
                        lateBg = lateBg,
                        lateText = lateText,
                    )
                }
            }
        }
    }
}

@Composable
private fun PreviewRouteSection(
    route: WidgetRoute,
    state: WidgetState,
    spec: WidgetLayoutSpec,
    maxRows: Int,
    isPrimaryRoute: Boolean,
    cardColor: Color,
    heroCardColor: Color,
    accentColor: Color,
    textPrimary: Color,
    textSecondary: Color,
    tagBg: Color,
    refreshBg: Color,
    transferBg: Color,
    transferText: Color,
    starColor: Color,
    onTimeBg: Color,
    onTimeText: Color,
    lateBg: Color,
    lateText: Color,
) {
    val badgeLabel = buildString {
        append(route.reason.ifBlank { state.dayTypeLabel })
        if (state.mock && isPrimaryRoute) append(" · 示範")
    }
    val c = PreviewColors(accentColor, textPrimary, textSecondary, tagBg, transferBg, transferText, starColor, onTimeBg, onTimeText, lateBg, lateText)
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = route.title,
                color = textPrimary,
                fontSize = (spec.titleSpFor(route.title) - if (isPrimaryRoute) 0 else 2).sp,
                fontWeight = FontWeight.Bold,
                maxLines = 2,
                modifier = Modifier.weight(1f),
            )
            if (isPrimaryRoute) {
                Spacer(Modifier.width(6.dp))
                PreviewRefreshCircle(refreshBg, accentColor, compact = !spec.isWide)
            }
        }
        if (spec.showHeaderMetaRow) {
            Spacer(Modifier.height(4.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                PreviewPill(badgeLabel, tagBg, accentColor, 11)
                Spacer(Modifier.weight(1f))
                if (isPrimaryRoute) {
                    Text(WidgetLayoutSpec.updatedLabel(state.updated), color = textSecondary, fontSize = 11.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                }
            }
        }

        val rows = route.rows.take(spec.fitRows(route.rows.map { it.transfer }, maxRows))
        if (rows.isEmpty()) {
            Spacer(Modifier.height(8.dp))
            Surface(shape = RoundedCornerShape(16.dp), color = cardColor, modifier = Modifier.fillMaxWidth()) {
                Text(route.emptyText, color = textSecondary, fontSize = 14.sp, modifier = Modifier.padding(12.dp))
            }
        } else {
            rows.forEachIndexed { rowIdx, row ->
                Spacer(Modifier.height(if (rowIdx == 0) (if (spec.isWide) 8.dp else 7.dp) else spec.cardSpacingDp.dp))
                val isHero = rowIdx == 0 && isPrimaryRoute
                if (isHero) {
                    PreviewHeroCard(row, spec, heroCardColor, c)
                } else {
                    PreviewSecondaryCard(row, spec, if (row.isFavoriteTrain) heroCardColor else cardColor, c)
                }
            }
        }
    }
}

private data class PreviewColors(
    val accent: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val tagBg: Color,
    val transferBg: Color,
    val transferText: Color,
    val star: Color,
    val onTimeBg: Color,
    val onTimeText: Color,
    val lateBg: Color,
    val lateText: Color,
)

@Composable
private fun PreviewRowLabel(label: String, c: PreviewColors) {
    if (label.isBlank()) return
    val (bg, fg) = when (label) {
        RowLabels.FAVORITE -> c.tagBg to c.star
        RowLabels.TRANSFER -> c.transferBg to c.transferText
        RowLabels.LATER -> c.transferBg to c.textSecondary
        else -> c.tagBg to c.accent
    }
    PreviewTransferPill(label, bg, fg)
}

@Composable
private fun PreviewTransferLines(row: WidgetRow, legsSp: Int, stationSp: Int, c: PreviewColors, stacked: Boolean = false) {
    (if (stacked) row.transferLegsStacked else row.transferLegs)?.let {
        Text(it, color = c.textPrimary, fontSize = legsSp.sp, fontWeight = FontWeight.Bold, maxLines = 2, modifier = Modifier.padding(top = 3.dp))
    }
    row.transferStation?.let {
        Text(it, color = c.transferText, fontSize = stationSp.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

@Composable
private fun PreviewHeroCard(
    row: WidgetRow,
    spec: WidgetLayoutSpec,
    heroCardColor: Color,
    c: PreviewColors,
) {
    val arrColor = if (row.isDelayed) c.lateText else c.textSecondary
    val arrWeight = if (row.isDelayed) FontWeight.Bold else FontWeight.Medium
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = heroCardColor,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(horizontal = 11.dp, vertical = spec.heroVerticalPaddingDp.dp)) {
            if (spec.inlineHeroArrival) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    PreviewRowLabel(row.label, c)
                    Spacer(Modifier.width(6.dp))
                    Row(Modifier.weight(1f), verticalAlignment = Alignment.Bottom) {
                        Text(row.dep, color = c.textPrimary, fontSize = spec.heroDepSp.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                        Text(" ${row.heroArrText}", color = arrColor, fontSize = spec.heroArrSp.sp, fontWeight = arrWeight, maxLines = 1, modifier = Modifier.padding(bottom = 2.dp))
                    }
                    PreviewStatusPill(row.delay, spec.statusSp, c.onTimeBg, c.onTimeText, c.lateBg, c.lateText)
                }
                if (row.transfer) {
                    PreviewTransferLines(row, 13, 12, c)
                } else {
                    Spacer(Modifier.height(5.dp))
                    PreviewTrainIdentity(row, spec.typeBadgeSp, spec.trainNoSp, c.textPrimary)
                }
            } else {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(row.dep, color = c.textPrimary, fontSize = spec.heroDepSp.sp, fontWeight = FontWeight.Bold, maxLines = 1, modifier = Modifier.weight(1f))
                    PreviewStatusPill(row.delay, spec.statusSp, c.onTimeBg, c.onTimeText, c.lateBg, c.lateText)
                }
                Spacer(Modifier.height(1.dp))
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(row.narrowHeroArrText, color = arrColor, fontSize = spec.heroArrSp.sp, fontWeight = arrWeight, maxLines = 1, modifier = Modifier.weight(1f))
                    PreviewRowLabel(row.label, c)
                }
                if (row.transfer) {
                    PreviewTransferLines(row, 12, 11, c, stacked = true)
                } else {
                    Spacer(Modifier.height(4.dp))
                    PreviewTrainIdentity(
                        row = row,
                        badgeSp = if (row.trainType.length >= 4) (spec.typeBadgeSp - 1).coerceAtLeast(10) else spec.typeBadgeSp,
                        trainNoSp = spec.trainNoSp,
                        textPrimary = c.textPrimary,
                        compactBadge = row.trainType.length >= 4,
                    )
                }
            }
        }
    }
}

@Composable
private fun PreviewSecondaryCard(
    row: WidgetRow,
    spec: WidgetLayoutSpec,
    cardColor: Color,
    c: PreviewColors,
) {
    val arrColor = if (row.isDelayed) c.lateText else c.textSecondary
    val arrWeight = if (row.isDelayed) FontWeight.Bold else FontWeight.Medium
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = cardColor,
        modifier = Modifier.fillMaxWidth(),
    ) {
        if (spec.singleLineSecondary) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 11.dp, vertical = 7.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    PreviewRowLabel(row.label, c)
                    Spacer(Modifier.width(6.dp))
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(row.dep, color = c.textPrimary, fontSize = spec.secondaryDepSp.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                        Text(row.wideSecondaryArrText, color = arrColor, fontSize = spec.secondaryArrSp.sp, fontWeight = arrWeight, maxLines = 1, modifier = Modifier.padding(start = 3.dp, bottom = 1.dp))
                    }
                    Box(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                        if (!row.transfer) PreviewTrainIdentity(row, spec.typeBadgeSp, 13, c.textPrimary)
                    }
                    PreviewStatusPill(row.delay, spec.statusSp, c.onTimeBg, c.onTimeText, c.lateBg, c.lateText)
                }
                if (row.transfer) PreviewTransferLines(row, 12, 11, c)
            }
        } else {
            Column(Modifier.padding(horizontal = if (spec.isWide) 10.dp else 9.dp, vertical = spec.secondaryVerticalPaddingDp.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(row.dep, color = c.textPrimary, fontSize = spec.secondaryDepSp.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                    Box(Modifier.weight(1f).padding(start = 5.dp)) { PreviewRowLabel(row.label, c) }
                    PreviewStatusPill(row.delay, spec.statusSp, c.onTimeBg, c.onTimeText, c.lateBg, c.lateText)
                }
                if (row.transfer) {
                    Text(row.compactArrText, color = arrColor, fontSize = 12.sp, fontWeight = arrWeight, maxLines = 1)
                    PreviewTransferLines(row, 12, 11, c, stacked = !spec.isWide)
                } else {
                    Spacer(Modifier.height(4.dp))
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        val tightCompact = !spec.isWide && row.trainType.length >= 4
                        Box(Modifier.weight(1f)) {
                            PreviewTrainIdentity(
                                row = row,
                                badgeSp = if (tightCompact) 9 else (spec.typeBadgeSp - 1).coerceAtLeast(10),
                                trainNoSp = if (tightCompact) 12 else 13,
                                textPrimary = c.textPrimary,
                                compactBadge = !spec.isWide,
                            )
                        }
                        Text(
                            if (spec.isWide) row.heroArrText else row.compactArrText,
                            color = arrColor,
                            fontSize = if (tightCompact) 11.sp else 12.sp,
                            fontWeight = arrWeight,
                            maxLines = 1,
                            modifier = Modifier.padding(start = 2.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PreviewTrainIdentity(
    row: WidgetRow,
    badgeSp: Int,
    trainNoSp: Int,
    textPrimary: Color,
    compactBadge: Boolean = false,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = row.trainType,
            color = Color.White,
            fontSize = badgeSp.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier
                .background(WidgetThemeColors.trainTypeColor(row.trainType), RoundedCornerShape(6.dp))
                .padding(horizontal = if (compactBadge) 4.dp else 6.dp, vertical = 1.dp),
        )
        if (row.trainNo.isNotBlank()) {
            Text(
                text = row.trainNo,
                color = textPrimary,
                fontSize = trainNoSp.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                modifier = Modifier.padding(start = if (compactBadge) 3.dp else 5.dp),
            )
        }
    }
}

@Composable
private fun PreviewPill(text: String, bg: Color, fg: Color, fontSp: Int) {
    Text(
        text = text,
        color = fg,
        fontSize = fontSp.sp,
        fontWeight = FontWeight.Bold,
        maxLines = 1,
        modifier = Modifier
            .background(bg, RoundedCornerShape(50))
            .padding(horizontal = 8.dp, vertical = 2.dp),
    )
}

@Composable
private fun PreviewTransferPill(label: String, bg: Color, fg: Color) {
    Text(
        text = label,
        color = fg,
        fontSize = 10.sp,
        fontWeight = FontWeight.Bold,
        maxLines = 1,
        modifier = Modifier
            .background(bg, RoundedCornerShape(6.dp))
            .padding(horizontal = 5.dp, vertical = 1.dp),
    )
}

@Composable
private fun PreviewStatusPill(
    delay: Int?,
    fontSp: Int,
    onTimeBg: Color,
    onTimeText: Color,
    lateBg: Color,
    lateText: Color,
) {
    val isLate = delay != null && delay > 0
    val noData = delay == null
    Text(
        text = WidgetThemeColors.statusText(delay),
        color = if (isLate) lateText else if (noData) MaterialTheme.colorScheme.onSurfaceVariant else onTimeText,
        fontSize = fontSp.sp,
        fontWeight = if (noData) FontWeight.Normal else FontWeight.Bold,
        maxLines = 1,
        modifier = Modifier
            .background(if (isLate) lateBg else if (noData) MaterialTheme.colorScheme.surfaceVariant else onTimeBg, RoundedCornerShape(50))
            .padding(horizontal = 8.dp, vertical = 3.dp),
    )
}

@Composable
private fun PreviewRefreshCircle(bg: Color, tint: Color, compact: Boolean) {
    val btnSize = if (compact) 26.dp else 28.dp
    val iconSize = if (compact) 15.dp else 16.dp
    Box(
        modifier = Modifier.size(btnSize).clip(CircleShape).background(bg),
        contentAlignment = Alignment.Center,
    ) {
        Icon(Icons.Rounded.Refresh, contentDescription = "重新整理", tint = tint, modifier = Modifier.size(iconSize))
    }
}

package dev.railpal.ui

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.outlined.EventNote
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.DirectionsTransit
import androidx.compose.material.icons.filled.SwapHoriz
import dev.railpal.data.CalendarBookingScanner
import dev.railpal.domain.HiddenTickets
import dev.railpal.domain.CalendarTripResolution
import dev.railpal.domain.Leg
import dev.railpal.domain.PaidCalendarBooking
import dev.railpal.domain.ResolvedCalendarTrip
import dev.railpal.domain.RowLabels
import dev.railpal.domain.RidingProgress
import dev.railpal.domain.TraBookingV1Parser
import dev.railpal.domain.TrainClass
import dev.railpal.domain.TrainEta
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Map
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Train
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.BorderStroke
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.railpal.R
import dev.railpal.data.BookingInfo
import dev.railpal.data.BookingLauncher
import dev.railpal.data.FavoriteTrainStatus
import dev.railpal.data.TraRepository
import dev.railpal.data.db.HistoryEntity
import dev.railpal.domain.TimeParser
import java.time.Instant
import java.time.ZoneOffset

private enum class Picking { ORIGIN, DEST, BOARD }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    state: UiState,
    history: List<HistoryEntity>,
    vm: MainViewModel,
    twoPane: Boolean,
    modifier: Modifier = Modifier,
) {
    var picking by remember { mutableStateOf<Picking?>(null) }
    var showDate by remember { mutableStateOf(false) }
    var showTime by remember { mutableStateOf(false) }
    var showTrainLookup by remember { mutableStateOf(false) }
    var showTypeMenu by remember { mutableStateOf(false) }
    val ridingSession by vm.ridingSession.collectAsState()
    val ridingProgress by vm.ridingProgress.collectAsState()
    val settings by vm.settings.collectAsState()
    var pendingBoardLeg by remember { mutableStateOf<Leg?>(null) }
    var actionFavoriteTrain by remember { mutableStateOf<FavoriteTrainStatus?>(null) }
    var confirmClearHistory by remember { mutableStateOf(false) }
    val requestBoardPermission = rememberStartRidingLauncher {
        pendingBoardLeg?.let { vm.startRiding(it, manual = true) }
        pendingBoardLeg = null
    }
    val requestCalendarPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            vm.setCalendarSyncEnabled(true)
        } else {
            vm.dismissCalendarPrompt()
        }
    }
    val ctx = LocalContext.current

    Column(modifier) {
        TopAppBar(
            title = {
                Column {
                    Text(stringResource(R.string.app_name), fontWeight = FontWeight.Bold)
                    Text(if (state.sourceReady) state.keySource else "載入中…", style = MaterialTheme.typography.labelSmall)
                }
            },
            colors = TopAppBarDefaults.topAppBarColors(
                containerColor = MaterialTheme.colorScheme.primary,
                titleContentColor = MaterialTheme.colorScheme.onPrimary,
                actionIconContentColor = MaterialTheme.colorScheme.onPrimary,
            ),
            actions = {
                IconButton(onClick = vm::openTrips) {
                    val hasQuestion by vm.hasTripQuestion.collectAsState()
                    BadgedBox(badge = { if (hasQuestion) Badge() }) {
                        Icon(Icons.AutoMirrored.Outlined.EventNote, if (hasQuestion) "搭車紀錄，有一筆等你確認" else "搭車紀錄")
                    }
                }
                IconButton(onClick = vm::openFavorites) { Icon(Icons.Filled.Favorite, "我的最愛") }
                IconButton(onClick = vm::openSettings) { Icon(Icons.Outlined.Settings, "設定") }
            },
        )
        val homeList = rememberLazyListState()
        // 搭乘中卡片出現時捲回最上面，不會被車票卡擠到畫面外（審查 I14）
        val riding = ridingProgress != null
        LaunchedEffect(riding) { if (riding) homeList.scrollToItem(0) }
        LazyColumn(
            state = homeList,
            contentPadding = PaddingValues(16.dp, 12.dp, 16.dp, 32.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (state.sourceReady && state.mock) item { MockBanner(true, Modifier.fillMaxWidth()) }
            ridingProgress?.let { rp ->
                item(key = "active_riding") {
                    ActiveRidingCard(
                        progress = rp,
                        onOpen = { vm.openRidingTrain(rp.session.trainNo, twoPane) },
                        onChangeAlighting = vm::openChangeAlightingDialog,
                        onStop = vm::stopRiding,
                    )
                }
            }
            // 同一訂票代碼可能有不同乘車日（審查 I10），key 要含日期，否則畫面會閃退
            items(state.paidCalendarBookings, key = { "paid_${HiddenTickets.key(it)}" }) { paid ->
                PaidUpcomingBookingCard(
                    booking = paid,
                    state = state,
                    onOpenDetail = { vm.openPaidBookingDetail(paid, twoPane) },
                    onOpenBookingRecord = { BookingLauncher.openBookingRecord(ctx, paid.bookingCode) },
                    onHide = { vm.hidePaidTicket(paid) },
                )
            }
            items(state.calendarBookings, key = { "cal_${it.booking.bookingCode}@${it.booking.rideDate}" }) { calTrip ->
                if (calTrip.resolution == CalendarTripResolution.NEEDS_SELECTION) {
                    CalendarBookingPickCard(
                        trip = calTrip,
                        onPickTrain = { vm.openCalendarTrainPicker(calTrip) },
                        onOpenBookingRecord = { BookingLauncher.openBookingRecord(ctx, calTrip.booking.bookingCode) },
                    )
                } else {
                    UpcomingBookingCard(
                        trip = calTrip,
                        state = state,
                        onOpenDetail = { vm.openCalendarBookingDetail(calTrip, twoPane) },
                        onChangeTrain = { vm.openCalendarTrainPicker(calTrip) },
                        onOpenBookingRecord = { BookingLauncher.openBookingRecord(ctx, calTrip.booking.bookingCode) },
                    )
                }
            }
            item {
                Row(verticalAlignment = Alignment.Bottom) {
                    StationButton("出發", state.origin?.name, Modifier.weight(1f)) { picking = Picking.ORIGIN }
                    IconButton(onClick = vm::swap, modifier = Modifier.padding(horizontal = 4.dp).padding(bottom = 10.dp)) {
                        Icon(Icons.Filled.SwapHoriz, "對調起訖站", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(32.dp))
                    }
                    StationButton("抵達", state.dest?.name, Modifier.weight(1f)) { picking = Picking.DEST }
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val now = TraRepository.now()
                    val minutes = state.timeMinutes ?: (now.hour * 60 + now.minute)
                    CardButton(onClick = { showDate = true }, modifier = Modifier.weight(2.4f).height(52.dp)) {
                        Text(
                            state.date.format(MainViewModel.dateTimeFmt) + "  " + TimeParser.format(minutes),
                            fontSize = 18.sp, fontWeight = FontWeight.Medium,
                        )
                    }
                    CardButton(onClick = vm::setNow, modifier = Modifier.weight(1f).height(52.dp)) {
                        Text("現在", fontSize = 16.sp)
                    }
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ToggleButton(state.timeMode.label, Modifier.weight(1f), vm::toggleTimeMode)
                    Box(Modifier.weight(1f)) {
                        ToggleButton(state.typeFilter.label, Modifier.fillMaxWidth()) { showTypeMenu = true }
                        DropdownMenu(expanded = showTypeMenu, onDismissRequest = { showTypeMenu = false }) {
                            TypeFilter.entries.forEach { f ->
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            f.label,
                                            fontWeight = if (state.typeFilter == f) FontWeight.Bold else FontWeight.Normal,
                                            color = if (state.typeFilter == f) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                        )
                                    },
                                    onClick = {
                                        vm.setType(f)
                                        showTypeMenu = false
                                    },
                                )
                            }
                        }
                    }
                    ToggleButton(state.transferMode.label, Modifier.weight(1f), vm::toggleTransfer)
                }
            }
            item {
                Button(
                    onClick = vm::search,
                    enabled = !state.searching && state.origin != null && state.dest != null,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth().height(58.dp),
                ) {
                    if (state.searching) {
                        CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                    } else {
                        Text("查詢", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    }
                }
                state.error?.let { SoftHint(it) }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    QuickButton("查詢車次", Icons.Outlined.Train, Modifier.weight(1f)) { showTrainLookup = true }
                    QuickButton("查詢車站", Icons.Outlined.Place, Modifier.weight(1f)) { picking = Picking.BOARD }
                    QuickButton("即時地圖", Icons.Outlined.Map, Modifier.weight(1f), vm::openMap)
                }
            }

            if (!settings.calendarSyncEnabled && !settings.calendarPromptDismissed) {
                item(key = "calendar_guide") {
                    CalendarSyncGuideCard(
                        onEnable = {
                            if (CalendarBookingScanner.hasCalendarPermission(ctx)) {
                                vm.setCalendarSyncEnabled(true)
                            } else {
                                requestCalendarPermission.launch(Manifest.permission.READ_CALENDAR)
                            }
                        },
                        onDismiss = vm::dismissCalendarPrompt,
                    )
                }
            }

            if (state.pinned.isNotEmpty() || state.favoriteTrainStatuses.isNotEmpty()) {
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        SectionTitle("我的最愛", Icons.Filled.Favorite, Modifier.weight(1f))
                        TextButton(onClick = vm::openFavorites) { Text("管理") }
                    }
                }
                items(state.pinned, key = { "p" + it.route.favoriteId + it.route.originId + it.route.destId }) { p ->
                    FavoriteCard(p, state, onClick = { vm.searchRoute(p.route.originId, p.route.destId) })
                }
                // 已在上方路線卡以「你常搭」列出的最愛車次不再重複顯示單張卡（完整清單在「我的最愛」頁）
                val shownTrainNos = state.pinned.flatMap { p ->
                    p.next.filter { it.journey.isDirect }.map { it.journey.legs.first().trip.trainNo }
                }.toSet()
                val extraTrains = state.favoriteTrainStatuses.filter { st ->
                    st.favorite.trainNo !in shownTrainNos &&
                        state.pinned.none { it.route.originId == st.favorite.originId && it.route.destId == st.favorite.destId }
                }
                items(extraTrains, key = { "ft" + it.favorite.id }) { st ->
                    FavoriteTrainCard(
                        status = st,
                        state = state,
                        onClick = { vm.openFavoriteTrain(st, twoPane) },
                        onLongClick = { actionFavoriteTrain = st },
                    )
                }
            }

            val recent = history
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SectionTitle("搜尋歷史（${recent.size}）", Icons.Outlined.History, Modifier.weight(1f))
                    if (recent.isNotEmpty()) TextButton(onClick = { confirmClearHistory = true }) { Text("全部清除") }
                }
            }
            if (recent.isEmpty()) {
                item { Text("查過的路線會留在這裡（保留最近 100 筆）。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            items(recent, key = { "h" + it.id }) { h ->
                HistoryRow(h, onClick = { vm.searchRoute(h.originId, h.destId) }, onDelete = { vm.deleteHistory(h) })
            }
        }
    }

    picking?.let { p ->
        val favStations by vm.favoriteStations.collectAsState()
        StationPicker(
            stations = state.stations,
            favoriteIds = favStations.map { it.stationId },
            origin = state.origin,
            dest = state.dest,
            startWithDest = p == Picking.DEST,
            onConfirm = { o, d ->
                o?.let(vm::setOrigin)
                d?.let(vm::setDest)
                picking = null
            },
            onDismiss = { picking = null },
            onToggleFavorite = vm::toggleFavoriteStation,
            onReorderFavorites = vm::reorderFavoriteStations,
            single = p == Picking.BOARD,
            title = if (p == Picking.BOARD) "查詢車站看板" else "選擇車站",
            onPickSingle = {
                vm.openBoard(it)
                picking = null
            },
        )
    }
    if (showDate) {
        val dp = rememberDatePickerState(
            initialSelectedDateMillis = state.date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
        )
        DatePickerDialog(
            onDismissRequest = { showDate = false },
            confirmButton = {
                TextButton(onClick = {
                    dp.selectedDateMillis?.let { vm.setDate(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate()) }
                    showDate = false
                    showTime = true
                }) { Text("下一步：時間") }
            },
            dismissButton = { TextButton(onClick = { showDate = false }) { Text("取消") } },
        ) { DatePicker(dp) }
    }
    if (showTime) {
        val now = TraRepository.now()
        val init = state.timeMinutes ?: (now.hour * 60 + now.minute)
        val tp = rememberTimePickerState(init / 60, init % 60, is24Hour = true)
        AlertDialog(
            onDismissRequest = { showTime = false },
            title = { Text(state.timeMode.label) },
            text = { TimePicker(tp) },
            confirmButton = { TextButton(onClick = { vm.setTime(tp.hour * 60 + tp.minute); showTime = false }) { Text("確定") } },
            dismissButton = { TextButton(onClick = { showTime = false }) { Text("取消") } },
        )
    }
    if (confirmClearHistory) {
        AlertDialog(
            onDismissRequest = { confirmClearHistory = false },
            title = { Text("清除搜尋歷史？") },
            text = { Text("${history.size} 筆搜尋歷史會全部刪除，無法復原。最愛路線不受影響。") },
            confirmButton = { TextButton(onClick = { vm.clearHistory(); confirmClearHistory = false }) { Text("清除") } },
            dismissButton = { TextButton(onClick = { confirmClearHistory = false }) { Text("取消") } },
        )
    }
    if (showTrainLookup) {
        var no by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showTrainLookup = false },
            title = { Text("查詢車次") },
            text = {
                OutlinedTextField(
                    value = no,
                    onValueChange = { v -> no = v.filter { it.isDigit() }.take(5) },
                    label = { Text("車次號碼") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
            },
            confirmButton = { TextButton(onClick = { vm.lookupTrain(no, twoPane); showTrainLookup = false }) { Text("查詢") } },
            dismissButton = { TextButton(onClick = { showTrainLookup = false }) { Text("取消") } },
        )
    }
    actionFavoriteTrain?.let { st ->
        val fav = st.favorite
        val leg = st.option?.journey?.legs?.firstOrNull()
        val isRiding = ridingSession?.trainNo == fav.trainNo
        FavoriteTrainActionSheet(
            status = st,
            isRiding = isRiding,
            onDismiss = { actionFavoriteTrain = null },
            onBook = {
                actionFavoriteTrain = null
                val bookDate = TraRepository.now().toLocalDate()
                vm.recordPendingBooking(bookDate, fav.originId, fav.destId, fav.trainNo)
                BookingLauncher.open(
                    ctx,
                    BookingInfo(
                        trainNo = fav.trainNo,
                        date = bookDate,
                        originName = fav.originName,
                        destName = fav.destName,
                    ),
                )
            },
            onToggleRiding = if (leg != null) {
                {
                    actionFavoriteTrain = null
                    if (isRiding) {
                        vm.stopRiding()
                    } else {
                        pendingBoardLeg = leg
                        requestBoardPermission()
                    }
                }
            } else null,
        )
    }
}

@Composable
private fun StationButton(label: String, name: String?, modifier: Modifier, onClick: () -> Unit) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
        Spacer(Modifier.height(4.dp))
        Surface(
            onClick = onClick,
            shape = RoundedCornerShape(12.dp),
            color = MaterialTheme.colorScheme.primaryContainer,
            shadowElevation = 2.dp,
            modifier = Modifier.fillMaxWidth().height(76.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Text(
                    name ?: "選擇",
                    fontSize = 30.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    maxLines = 1,
                )
            }
        }
    }
}

/** 淺灰卡片按鈕：黑字、輕微陰影（日期、現在、三個切換）。 */
@Composable
private fun CardButton(onClick: () -> Unit, modifier: Modifier, content: @Composable () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        shadowElevation = 2.dp,
        modifier = modifier,
    ) {
        Box(contentAlignment = Alignment.Center) { content() }
    }
}

@Composable
private fun ToggleButton(text: String, modifier: Modifier, onClick: () -> Unit) {
    CardButton(onClick = onClick, modifier = modifier.height(48.dp)) {
        Text(text, fontSize = 15.sp, maxLines = 1)
    }
}

@Composable
private fun QuickButton(text: String, icon: ImageVector, modifier: Modifier, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        modifier = modifier.height(64.dp),
        contentPadding = PaddingValues(4.dp),
        // 次要按鈕：淺底（深色模式下自動轉深色卡片）、青綠框、青綠字
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            contentColor = MaterialTheme.colorScheme.secondary,
        ),
        border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.secondary),
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(icon, null, Modifier.size(20.dp))
            Text(text, fontSize = 14.sp, maxLines = 1)
        }
    }
}

/** 不擋操作的小提示（例如「即時資料稍後更新」），取代原本的紅色錯誤條。 */
@Composable
fun SoftHint(message: String, modifier: Modifier = Modifier) {
    Text(
        message,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.fillMaxWidth().padding(top = 6.dp),
        textAlign = TextAlign.Center,
    )
}

@Composable
fun ErrorBox(message: String, onRetry: (() -> Unit)? = null) {
    Surface(color = MaterialTheme.colorScheme.errorContainer, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(message, color = MaterialTheme.colorScheme.onErrorContainer, modifier = Modifier.weight(1f))
            if (onRetry != null) TextButton(onClick = onRetry) { Text("重試") }
        }
    }
}

@Composable
private fun SectionTitle(text: String, icon: ImageVector, modifier: Modifier = Modifier) {
    Row(modifier.padding(top = 12.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(6.dp))
        Text(text, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
    }
}

/** 我的最愛路線卡片：每列前面標明是什麼（你常搭／下一班／再下一班／轉乘方案），轉乘列出 ①② 兩段與轉車站。 */
@Composable
private fun FavoriteCard(p: PinnedSummary, state: UiState, onClick: () -> Unit) {
    val stationNames = remember(state.stations) { state.stations.associate { it.id to it.name } }
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shadowElevation = 2.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Favorite, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.secondary)
                Spacer(Modifier.width(6.dp))
                Text(p.route.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                if (p.route.widgetRule != dev.railpal.domain.WidgetRule.NONE) {
                    Text(
                        "桌面：${p.route.widgetRule.label}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.padding(end = if (p.general && p.next.isNotEmpty()) 6.dp else 0.dp),
                    )
                }
                if (p.general && p.next.isNotEmpty()) {
                    Text("定期時刻", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (p.next.isEmpty()) {
                Text(p.emptyText, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
            }
            val favNos = p.upcoming?.favoriteTrainNos.orEmpty()
            val labels = RowLabels.labels(p.next.map { it.journey }, favNos)
            p.next.forEachIndexed { i, o ->
                val first = o.journey.legs.first()
                val live = state.live?.usableTrains()?.get(first.trip.trainNo)
                val lastLive = state.live?.usableTrains()?.get(o.journey.legs.last().trip.trainNo)
                val arrDelay = if (o.journey.isDirect) live?.delayMinutes else lastLive?.delayMinutes
                val delayed = TrainEta.isDelayed(arrDelay)
                val big = i == 0
                Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    RowKindChip(labels[i])
                    Spacer(Modifier.width(8.dp))
                    if (o.journey.isDirect) {
                        TrainBadge(first.trip)
                        Spacer(Modifier.width(8.dp))
                    }
                    Text(
                        "${TimeParser.format(o.journey.departure)} → ",
                        style = if (big) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyLarge,
                        fontWeight = if (big) FontWeight.Bold else FontWeight.Normal,
                    )
                    Text(
                        if (delayed) TrainEta.formatEstimatedTime(o.journey.arrival, arrDelay) else TimeParser.format(o.journey.arrival),
                        style = if (big) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyLarge,
                        fontWeight = if (big || delayed) FontWeight.Bold else FontWeight.Normal,
                        color = if (delayed) RailColors.late else MaterialTheme.colorScheme.onSurface,
                    )
                    Box(Modifier.weight(1f))
                    DelayChip(live, short = true)
                }
                if (!o.journey.isDirect) {
                    Column(Modifier.padding(start = 12.dp, top = 4.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            o.journey.legs.forEachIndexed { li, leg ->
                                if (li > 0) Text("  →  ", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(RowLabels.circled(li + 1) + " ", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                                TrainBadge(leg.trip)
                            }
                        }
                        RowLabels.transferStationText(o.journey) { stationNames[it] }?.let {
                            Text(
                                it,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 2.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

/** 最愛卡每列前面的小標（固定寬度，讓各列對齊）。 */
@Composable
private fun RowKindChip(label: String) {
    val (bg, fg) = when (label) {
        RowLabels.FAVORITE -> MaterialTheme.colorScheme.tertiaryContainer to MaterialTheme.colorScheme.onTertiaryContainer
        RowLabels.TRANSFER -> MaterialTheme.colorScheme.surfaceContainerHighest to MaterialTheme.colorScheme.onSurfaceVariant
        RowLabels.NEXT -> MaterialTheme.colorScheme.secondaryContainer to MaterialTheme.colorScheme.onSecondaryContainer
        else -> MaterialTheme.colorScheme.surfaceContainerHigh to MaterialTheme.colorScheme.onSurfaceVariant
    }
    Text(
        label,
        color = fg,
        fontSize = 11.sp,
        fontWeight = FontWeight.Bold,
        maxLines = 1,
        softWrap = false,
        textAlign = TextAlign.Center,
        modifier = Modifier
            .width(60.dp)
            .background(bg, RoundedCornerShape(6.dp))
            .padding(vertical = 2.dp),
    )
}

@Composable
private fun CalendarSyncGuideCard(
    onEnable: () -> Unit,
    onDismiss: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        shadowElevation = 1.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(Icons.Filled.CalendarMonth, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                Text(
                    "顯示行事曆訂票",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
            Text(
                "僅在本機記憶體讀取含 TRA_BOOKING_V1 標記的台鐵已付款訂票與「台鐵付款提醒」事件，自動顯示即將搭乘班次、轉乘與座位，絕不上傳也不記錄 log。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(onClick = onEnable, contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)) {
                    Text("開啟顯示行事曆訂票", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }
                TextButton(onClick = onDismiss) {
                    Text("暫不需要", fontSize = 13.sp)
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PaidUpcomingBookingCard(
    booking: PaidCalendarBooking,
    state: UiState,
    onOpenDetail: () -> Unit,
    onOpenBookingRecord: () -> Unit,
    onHide: () -> Unit,
) {
    var confirmHide by remember { mutableStateOf(false) }
    if (confirmHide) {
        HideTicketDialog(
            booking = booking,
            onConfirm = { confirmHide = false; onHide() },
            onDismiss = { confirmHide = false },
        )
    }
    val now = TraRepository.now().toLocalDateTime()
    val today = now.toLocalDate()
    val dateBadge = when (booking.date) {
        today -> "今日 ${TraBookingV1Parser.formatDateWithWeekday(booking.date)}"
        today.plusDays(1) -> "明日 ${TraBookingV1Parser.formatDateWithWeekday(booking.date)}"
        else -> TraBookingV1Parser.formatDateWithWeekday(booking.date)
    }
    val countdown = TraBookingV1Parser.formatCountdown(booking, now)

    Surface(
        onClick = onOpenDetail,
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.65f)),
        shadowElevation = 2.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            // 放不下就換行，不截斷
            FlowRow(
                itemVerticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    "已付款車票",
                    color = MaterialTheme.colorScheme.onPrimary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(999.dp))
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                )
                Text(
                    dateBadge,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                )
                Text(
                    countdown,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .background(MaterialTheme.colorScheme.secondaryContainer, RoundedCornerShape(999.dp))
                        .padding(horizontal = 9.dp, vertical = 2.dp),
                )
            }

            Text(
                booking.routeTitle,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
            )

            booking.legs.forEachIndexed { idx, leg ->
                if (idx > 0) {
                    val transfer = booking.transfers.getOrNull(idx - 1)
                    if (transfer != null) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f), RoundedCornerShape(8.dp))
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "↓ ${transfer.summaryText}",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                            )
                        }
                    }
                }
                val isLegToday = leg.departDateTime.toLocalDate() == today || leg.arriveDateTime.toLocalDate() == today
                val live = if (isLegToday) {
                    state.live?.usableTrains()?.get(leg.trainNo)
                        ?: state.live?.usableTrains()?.get(leg.trainNo.trimStart('0').ifEmpty { "0" })
                } else null
                val delayed = isLegToday && TrainEta.isDelayed(live?.delayMinutes)
                val arrMin = leg.arriveDateTime.hour * 60 + leg.arriveDateTime.minute
                val arrDisplay = if (delayed) {
                    "預計 ${TrainEta.formatEstimatedTime(arrMin, live?.delayMinutes)}"
                } else {
                    leg.arriveTimeText
                }

                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = if (leg.reserved) MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.35f)
                    else MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.65f),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(horizontal = 10.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        FlowRow(
                            itemVerticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            TrainTypePill(trainClass = TrainClass.from(leg.trainType), label = leg.trainType)
                            Text(
                                leg.trainNo,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                "${leg.from} → ${leg.to}",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            if (live != null) {
                                DelayChip(live)
                            }
                        }
                        // 座位是最重要的資訊：和時間同列放不下就自己一列
                        FlowRow(
                            itemVerticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                "${leg.departTimeText} → $arrDisplay",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = if (delayed) RailColors.late else MaterialTheme.colorScheme.onSurface,
                            )
                            if (!leg.seat.isNullOrBlank()) {
                                Text(
                                    "座位 ${leg.seat}",
                                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier
                                        .background(MaterialTheme.colorScheme.secondaryContainer, RoundedCornerShape(6.dp))
                                        .padding(horizontal = 8.dp, vertical = 2.dp),
                                )
                            }
                        }
                    }
                }
            }

            FlowRow(
                itemVerticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    "訂票 ${booking.bookingCode}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(
                        onClick = { confirmHide = true },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                        modifier = Modifier.height(36.dp),
                    ) {
                        Text("不搭了", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = onOpenBookingRecord,
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        modifier = Modifier.height(36.dp),
                    ) {
                        Icon(Icons.AutoMirrored.Filled.OpenInNew, null, Modifier.size(14.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("查訂票紀錄", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    }
                }
            }
        }
    }
}

@Composable
private fun CalendarBookingPickCard(
    trip: ResolvedCalendarTrip,
    onPickTrain: () -> Unit,
    onOpenBookingRecord: () -> Unit,
) {
    val b = trip.booking
    val dateShort = "${b.rideDate.monthValue}/${b.rideDate.dayOfMonth}"
    Surface(
        onClick = onPickTrain,
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(
            width = 1.5.dp,
            color = if (b.unpaid) RailColors.unpaidText.copy(alpha = 0.55f) else MaterialTheme.colorScheme.primary.copy(alpha = 0.55f),
        ),
        shadowElevation = 2.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier
                        .background(MaterialTheme.colorScheme.secondaryContainer, RoundedCornerShape(999.dp))
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                ) {
                    Icon(
                        Icons.Filled.CalendarMonth,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.size(13.dp),
                    )
                    Text(
                        "行事曆訂票",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                }
                Spacer(Modifier.weight(1f))
                if (b.unpaid) {
                    Text(
                        "記得付款",
                        color = RailColors.unpaidText,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .background(RailColors.unpaidBg, RoundedCornerShape(999.dp))
                            .padding(horizontal = 9.dp, vertical = 2.dp),
                    )
                }
            }
            Text(
                "$dateShort ${b.origin.name} → ${b.dest.name}（訂票 ${b.bookingCode}）要搭哪班？",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = onPickTrain,
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    modifier = Modifier.weight(1f).height(40.dp),
                ) {
                    Text("選擇車次", fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                }
                OutlinedButton(
                    onClick = onOpenBookingRecord,
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                    modifier = Modifier.weight(1f).height(40.dp),
                ) {
                    Icon(Icons.AutoMirrored.Filled.OpenInNew, null, Modifier.size(15.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("查訂票紀錄", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun UpcomingBookingCard(
    trip: ResolvedCalendarTrip,
    state: UiState,
    onOpenDetail: () -> Unit,
    onChangeTrain: () -> Unit,
    onOpenBookingRecord: () -> Unit,
) {
    val b = trip.booking
    val leg = trip.directLeg ?: return
    val today = TraRepository.now().toLocalDate()
    val isToday = b.rideDate == today
    val dateBadge = when (b.rideDate) {
        today -> "今日 ${formatBookingDateWithWeekday(b.rideDate)}"
        today.plusDays(1) -> "明日 ${formatBookingDateWithWeekday(b.rideDate)}"
        else -> formatBookingDateWithWeekday(b.rideDate)
    }
    val live = if (isToday) state.live?.usableTrains()?.get(leg.trip.trainNo) else null
    val delayed = isToday && TrainEta.isDelayed(live?.delayMinutes)

    Surface(
        onClick = onOpenDetail,
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)),
        shadowElevation = 2.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "即將搭乘",
                    color = MaterialTheme.colorScheme.onPrimary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(999.dp))
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                )
                Text(
                    dateBadge,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.weight(1f),
                )
                if (b.unpaid) {
                    Text(
                        "記得付款",
                        color = RailColors.unpaidText,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .background(RailColors.unpaidBg, RoundedCornerShape(999.dp))
                            .padding(horizontal = 9.dp, vertical = 2.dp),
                    )
                }
            }

            FlowRow(
                itemVerticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                TrainBadge(leg.trip)
                Text(
                    "${b.origin.name} → ${b.dest.name}",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                if (isToday) {
                    DelayChip(live)
                }
            }

            Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    "${TimeParser.format(leg.departure)} → ",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    if (delayed) "預計 ${TrainEta.formatEstimatedTime(leg.arrival, live?.delayMinutes)}" else TimeParser.format(leg.arrival),
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = if (delayed) RailColors.late else MaterialTheme.colorScheme.onSurface,
                )
            }

            val metaParts = buildList {
                add("訂票 ${b.bookingCode}")
                when (trip.resolution) {
                    CalendarTripResolution.PENDING_SINGLE -> add("依訂票紀錄自動配對")
                    CalendarTripResolution.FAVORITE_AUTO -> add("最愛車次自動帶入")
                    else -> Unit
                }
                trip.option?.fare?.let { add("$$it") }
            }
            Text(
                metaParts.joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            if (trip.inferredFromMultiplePending) {
                Surface(
                    onClick = onChangeTrain,
                    shape = RoundedCornerShape(8.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.75f),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        "認定 ${leg.trip.trainNo} 次，點此更改",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (b.unpaid) {
                    Button(
                        onClick = onOpenBookingRecord,
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = RailColors.unpaidText,
                            contentColor = Color.White,
                        ),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        modifier = Modifier.weight(1f).height(40.dp),
                    ) {
                        Icon(Icons.AutoMirrored.Filled.OpenInNew, null, Modifier.size(15.dp))
                        Spacer(Modifier.width(5.dp))
                        Text("開啟 e訂通", fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                    }
                } else {
                    OutlinedButton(
                        onClick = onOpenBookingRecord,
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                        modifier = Modifier.weight(1f).height(40.dp),
                    ) {
                        Icon(Icons.AutoMirrored.Filled.OpenInNew, null, Modifier.size(15.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("查訂票紀錄", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    }
                }
                OutlinedButton(
                    onClick = onChangeTrain,
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    modifier = Modifier.weight(1f).height(40.dp),
                ) {
                    Text("更換車次", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun ActiveRidingCard(
    progress: RidingProgress,
    onOpen: () -> Unit,
    onChangeAlighting: () -> Unit,
    onStop: () -> Unit,
) {
    Surface(
        onClick = onOpen,
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.secondaryContainer,
        shadowElevation = 2.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.DirectionsTransit, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.secondary)
                Spacer(Modifier.width(6.dp))
                Text(
                    "搭乘中 · ${progress.notificationTitle}",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.weight(1f),
                )
            }
            Text(
                progress.notificationBody,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(onClick = onChangeAlighting) { Text("改下車站") }
                OutlinedButton(onClick = onStop) { Text("結束搭乘") }
            }
        }
    }
}

@Composable
private fun HistoryRow(h: HistoryEntity, onClick: () -> Unit, onDelete: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(Modifier.padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.History, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(10.dp))
            Text(
                "${h.originName} → ${h.destName}",
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text("${h.useCount} 次", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.End)
            IconButton(onClick = onDelete) { Icon(Icons.Outlined.Delete, "刪除這筆搜尋紀錄") }
        }
    }
}

/** 「不搭了」確認對話框：確定後這張票從首頁、Widget、自動偵測上車拿掉（可於 Snackbar 或設定頁復原）。 */
@Composable
private fun HideTicketDialog(
    booking: PaidCalendarBooking,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("不顯示這張票？") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("退票或不搭了的話，這張票會從首頁、桌面 Widget 和自動偵測上車拿掉。")
                Text(
                    "${TraBookingV1Parser.formatDateWithWeekday(booking.date)}　${booking.routeTitle}",
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    "行事曆不會被修改；之後可在設定頁「全部顯示」復原。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = { TextButton(onClick = onConfirm) { Text("不顯示") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

package dev.railpal.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Map
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Train
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.railpal.R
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
            actions = { IconButton(onClick = vm::openSettings) { Icon(Icons.Outlined.Settings, "設定") } },
        )
        LazyColumn(contentPadding = PaddingValues(16.dp, 12.dp, 16.dp, 32.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (state.sourceReady && state.mock) item { MockBanner(true, Modifier.fillMaxWidth()) }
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
                    FilledTonalButton(
                        onClick = { showDate = true },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(2.4f).height(52.dp),
                    ) {
                        Text(
                            state.date.format(MainViewModel.dateTimeFmt) + "  " + TimeParser.format(minutes),
                            fontSize = 18.sp, fontWeight = FontWeight.Medium,
                        )
                    }
                    FilledTonalButton(onClick = vm::setNow, shape = RoundedCornerShape(12.dp), modifier = Modifier.weight(1f).height(52.dp)) {
                        Text("現在", fontSize = 16.sp)
                    }
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ToggleButton(state.timeMode.label, Modifier.weight(1f), vm::toggleTimeMode)
                    ToggleButton(state.typeFilter.label, Modifier.weight(1f), vm::cycleType)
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
                state.error?.let { ErrorBox(it, onRetry = { vm.reloadSource() }) }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    QuickButton("查詢車次", Icons.Outlined.Train, Modifier.weight(1f)) { showTrainLookup = true }
                    QuickButton("查詢車站", Icons.Outlined.Place, Modifier.weight(1f)) { picking = Picking.BOARD }
                    QuickButton("即時地圖", Icons.Outlined.Map, Modifier.weight(1f), vm::openMap)
                }
            }

            if (state.pinned.isNotEmpty()) {
                item { SectionTitle("常用路線", Icons.Filled.Bookmark) }
                items(state.pinned, key = { "p" + it.route.id }) { p ->
                    PinnedCard(p, state, onClick = { vm.searchRoute(p.route.originId, p.route.destId) }, onUnpin = { vm.togglePin(p.route) })
                }
            }

            val recent = history.filter { !it.pinned }
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SectionTitle("搜尋歷史（${recent.size}）", Icons.Outlined.History, Modifier.weight(1f))
                    if (recent.isNotEmpty()) TextButton(onClick = vm::clearHistory) { Text("全部清除") }
                }
            }
            if (recent.isEmpty()) {
                item { Text("查過的路線會留在這裡（保留最近 100 筆）。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            items(recent, key = { "h" + it.id }) { h ->
                HistoryRow(h, onClick = { vm.searchRoute(h.originId, h.destId) }, onPin = { vm.togglePin(h) }, onDelete = { vm.deleteHistory(h) })
            }
        }
    }

    picking?.let { p ->
        StationPicker(
            title = when (p) {
                Picking.ORIGIN -> "選擇出發站"
                Picking.DEST -> "選擇抵達站"
                Picking.BOARD -> "查詢車站看板"
            },
            stations = state.stations,
            onPick = {
                when (p) {
                    Picking.ORIGIN -> vm.setOrigin(it)
                    Picking.DEST -> vm.setDest(it)
                    Picking.BOARD -> vm.openBoard(it)
                }
                picking = null
            },
            onDismiss = { picking = null },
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
}

@Composable
private fun StationButton(label: String, name: String?, modifier: Modifier, onClick: () -> Unit) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
        Spacer(Modifier.height(4.dp))
        Surface(
            onClick = onClick,
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.primaryContainer,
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

@Composable
private fun ToggleButton(text: String, modifier: Modifier, onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, shape = RoundedCornerShape(12.dp), modifier = modifier.height(48.dp), contentPadding = PaddingValues(4.dp)) {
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
        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.primary),
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(icon, null, Modifier.size(20.dp))
            Text(text, fontSize = 14.sp, maxLines = 1)
        }
    }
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

@Composable
private fun PinnedCard(p: PinnedSummary, state: UiState, onClick: () -> Unit, onUnpin: () -> Unit) {
    ElevatedCard(Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Column(Modifier.padding(start = 14.dp, end = 4.dp, top = 6.dp, bottom = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "${p.route.originName} → ${p.route.destName}",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onUnpin) { Icon(Icons.Filled.Bookmark, "取消常用", tint = MaterialTheme.colorScheme.secondary) }
            }
            if (p.next.isEmpty()) {
                Text("今日已無班次", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            p.next.forEachIndexed { i, o ->
                val first = o.journey.legs.first()
                Row(Modifier.padding(top = 4.dp, end = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "${TimeParser.format(o.journey.departure)} → ${TimeParser.format(o.journey.arrival)}",
                        style = if (i == 0) MaterialTheme.typography.titleLarge else MaterialTheme.typography.bodyLarge,
                        fontWeight = if (i == 0) FontWeight.Bold else FontWeight.Normal,
                    )
                    Spacer(Modifier.width(8.dp))
                    TrainBadge(first.trip)
                    if (!o.journey.isDirect) Text(" 轉乘", style = MaterialTheme.typography.labelMedium)
                    Box(Modifier.weight(1f))
                    DelayChip(state.live?.trains?.get(first.trip.trainNo))
                }
            }
        }
    }
}

@Composable
private fun HistoryRow(h: HistoryEntity, onClick: () -> Unit, onPin: () -> Unit, onDelete: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(Modifier.padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                "${h.originName} → ${h.destName}",
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text("${h.useCount} 次", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.End)
            IconButton(onClick = onPin) { Icon(Icons.Outlined.BookmarkBorder, "加入常用路線") }
            IconButton(onClick = onDelete) { Icon(Icons.Outlined.Close, "刪除") }
        }
    }
}

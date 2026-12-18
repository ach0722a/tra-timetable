package dev.railpal.ui

import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.railpal.data.TraRepository
import dev.railpal.data.db.HistoryEntity
import dev.railpal.domain.TimeParser
import java.time.Instant
import java.time.ZoneOffset

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    state: UiState,
    history: List<HistoryEntity>,
    vm: MainViewModel,
    modifier: Modifier = Modifier,
) {
    var picking by remember { mutableStateOf<Int?>(null) } // 0 起站 1 迄站
    var showDate by remember { mutableStateOf(false) }
    var showTime by remember { mutableStateOf(false) }

    LazyColumn(modifier, contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("鐵道隨行", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                    Text(
                        if (state.mock) "示範資料模式" else "TDX 即時資料",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                IconButton(onClick = vm::openSettings) { Icon(Icons.Outlined.Settings, "設定") }
            }
            Spacer(Modifier.height(12.dp))
            MockBanner(state.mock, Modifier.fillMaxWidth())
            Spacer(Modifier.height(12.dp))
        }
        item { SearchCard(state, vm, onPick = { picking = it }, onDate = { showDate = true }, onTime = { showTime = true }) }

        if (state.pinned.isNotEmpty()) {
            item { SectionTitle("釘選路線", Icons.Filled.PushPin) }
            items(state.pinned, key = { "p" + it.route.id }) { p -> PinnedCard(p, state, onClick = { vm.searchRoute(p.route.originId, p.route.destId) }) }
        }

        val recent = history.filter { !it.pinned }
        if (recent.isNotEmpty()) {
            item { SectionTitle("搜尋紀錄（${recent.size}）", Icons.Outlined.History) }
            items(recent, key = { "h" + it.id }) { h ->
                HistoryRow(h, onClick = { vm.searchRoute(h.originId, h.destId) }, onPin = { vm.togglePin(h) }, onDelete = { vm.deleteHistory(h) })
            }
        }
    }

    if (picking != null) {
        StationPicker(
            title = if (picking == 0) "選擇起站" else "選擇迄站",
            stations = state.stations,
            onPick = { if (picking == 0) vm.setOrigin(it) else vm.setDest(it); picking = null },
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
                }) { Text("確定") }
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
            title = { Text("出發時間") },
            text = { TimePicker(tp) },
            confirmButton = { TextButton(onClick = { vm.setTime(tp.hour * 60 + tp.minute); showTime = false }) { Text("確定") } },
            dismissButton = { TextButton(onClick = { vm.setTime(null); showTime = false }) { Text("用現在") } },
        )
    }
}

@Composable
private fun SearchCard(state: UiState, vm: MainViewModel, onPick: (Int) -> Unit, onDate: () -> Unit, onTime: () -> Unit) {
    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    StationField("起站", state.origin?.name ?: "選擇", onClick = { onPick(0) })
                    HorizontalDivider(Modifier.padding(vertical = 4.dp))
                    StationField("迄站", state.dest?.name ?: "選擇", onClick = { onPick(1) })
                }
                FilledTonalIconButton(onClick = vm::swap) { Icon(Icons.Default.SwapVert, "對調起訖站") }
            }
            Spacer(Modifier.height(12.dp))
            val today = TraRepository.now().toLocalDate()
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                listOf("今天" to today, "明天" to today.plusDays(1)).forEach { (label, d) ->
                    FilterChip(selected = state.date == d, onClick = { vm.setDate(d) }, label = { Text(label) })
                }
                FilterChip(
                    selected = state.date != today && state.date != today.plusDays(1),
                    onClick = onDate,
                    label = { Text(if (state.date != today && state.date != today.plusDays(1)) state.date.format(MainViewModel.dateFmt) else "其他日期") },
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Schedule, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                TextButton(onClick = onTime) {
                    Text(state.timeMinutes?.let { TimeParser.format(it) + " 之後出發" } ?: "現在出發")
                }
            }
            Button(
                onClick = vm::search,
                enabled = !state.searching && state.origin != null && state.dest != null,
                modifier = Modifier.fillMaxWidth().height(52.dp),
            ) {
                if (state.searching) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                } else {
                    Icon(Icons.Default.Search, null)
                    Spacer(Modifier.width(8.dp))
                    Text("查詢班次")
                }
            }
            state.error?.let {
                Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 8.dp))
            }
        }
    }
}

@Composable
private fun StationField(label: String, value: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(48.dp))
        Text(value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun SectionTitle(text: String, icon: androidx.compose.ui.graphics.vector.ImageVector) {
    Row(Modifier.padding(top = 20.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(6.dp))
        Text(text, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
    }
}

@Composable
private fun PinnedCard(p: PinnedSummary, state: UiState, onClick: () -> Unit) {
    ElevatedCard(Modifier.fillMaxWidth().padding(bottom = 8.dp).clickable(onClick = onClick)) {
        Column(Modifier.padding(14.dp)) {
            Text("${p.route.originName} → ${p.route.destName}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            if (p.next.isEmpty()) {
                Text("今日已無班次", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            p.next.forEachIndexed { i, o ->
                val first = o.journey.legs.first()
                Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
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
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "${h.originName} → ${h.destName}",
            style = MaterialTheme.typography.bodyLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text("${h.useCount} 次", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        IconButton(onClick = onPin) { Icon(Icons.Outlined.PushPin, "釘選") }
        IconButton(onClick = onDelete) { Icon(Icons.Outlined.Close, "刪除") }
    }
}

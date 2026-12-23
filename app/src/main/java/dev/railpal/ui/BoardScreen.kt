package dev.railpal.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.railpal.data.BoardEntry
import dev.railpal.data.TraRepository
import dev.railpal.domain.TimeParser
import dev.railpal.domain.TrainStationStatus

/** 車站到離站看板：當日時刻表 + 即時誤點（不額外呼叫 API）。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BoardScreen(state: UiState, vm: MainViewModel, twoPane: Boolean, modifier: Modifier = Modifier) {
    val st = state.boardStation ?: return
    val names = state.stations.associate { it.id to it.name }
    val live = state.live?.usableTrains().orEmpty()
    val nowMin = TraRepository.nowMinutes()
    var dir by remember { mutableIntStateOf(-1) } // -1 全部、0 順行、1 逆行
    val list = state.board.filter { dir < 0 || it.trip.direction == dir }
    val listState = rememberLazyListState()
    val target = list.indexOfFirst { it.stop.departure + (live[it.trip.trainNo]?.delayMinutes ?: 0) >= nowMin }
    LaunchedEffect(list.size, st.id, dir) { if (target > 0) listState.scrollToItem((target - 1).coerceAtLeast(0)) }

    Column(modifier) {
        TopAppBar(
            title = {
                Column {
                    Text("${st.name} 車站看板", fontWeight = FontWeight.Bold)
                    Text("今日 ${state.board.size} 班・誤點每 90 秒更新", style = MaterialTheme.typography.labelSmall)
                }
            },
            colors = TopAppBarDefaults.topAppBarColors(
                containerColor = MaterialTheme.colorScheme.primary,
                titleContentColor = MaterialTheme.colorScheme.onPrimary,
                navigationIconContentColor = MaterialTheme.colorScheme.onPrimary,
                actionIconContentColor = MaterialTheme.colorScheme.onPrimary,
            ),
            navigationIcon = { IconButton(onClick = { vm.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") } },
            actions = { IconButton(onClick = vm::refreshLive) { Icon(Icons.Default.Refresh, "更新誤點") } },
        )
        Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
            listOf(-1 to "全部", 0 to "順行", 1 to "逆行").forEach { (d, label) ->
                FilterChip(dir == d, { dir = d }, label = { Text(label) }, modifier = Modifier.padding(end = 8.dp))
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
            listOf("時間" to 64, "車次" to 92).forEach { (h, w) -> Text(h, Modifier.width(w.dp), style = MaterialTheme.typography.labelMedium) }
            Text("往", Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
            Text("狀態", Modifier.width(84.dp), style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center)
        }
        HorizontalDivider()
        if (state.boardLoading) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            return
        }
        LazyColumn(state = listState, contentPadding = PaddingValues(bottom = 24.dp)) {
            items(list, key = { it.trip.trainNo + "/" + it.stopIndex }) { e ->
                BoardRow(e, names, live[e.trip.trainNo], nowMin) { vm.select(vm.repo.wholeTrip(e.trip), twoPane) }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            }
        }
    }
}

@Composable
private fun BoardRow(e: BoardEntry, names: Map<String, String>, live: dev.railpal.domain.TrainLive?, nowMin: Int, onClick: () -> Unit) {
    val time = if (e.isTerminal) e.stop.arrival else e.stop.departure
    val pos = live?.let { e.trip.indexOf(it.stationId) } ?: -1
    val passed = live != null && (pos > e.stopIndex || (pos == e.stopIndex && live.status == TrainStationStatus.DEPARTED))
    val gone = passed || (live == null && time < nowMin)
    val main = if (gone) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.onSurface
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(TimeParser.format(time), Modifier.width(64.dp), fontSize = 20.sp, fontWeight = FontWeight.Bold, color = main)
        Column(Modifier.width(92.dp)) {
            TrainTypePill(
                trainClass = e.trip.trainClass,
                label = e.trip.displayTypeName,
                faded = gone,
                fontSize = 11.sp,
            )
            Text(e.trip.trainNo, color = main, fontSize = 15.sp)
        }
        Text(
            when {
                e.isTerminal -> "本站終點"
                else -> names[e.trip.lastStationId] ?: e.trip.lastStationId
            },
            Modifier.weight(1f), fontSize = 17.sp, color = main,
        )
        val (txt, color) = when {
            passed -> "已過站" to MaterialTheme.colorScheme.outline
            live == null -> if (time < nowMin) "已開出" to MaterialTheme.colorScheme.outline else dev.railpal.domain.LiveRules.NO_DATA_SHORT to MaterialTheme.colorScheme.outline
            live.status == TrainStationStatus.AT_STATION && pos == e.stopIndex -> "停靠中" to MaterialTheme.colorScheme.primary
            live.delayMinutes > 0 -> "晚${live.delayMinutes}分" to RailColors.late
            else -> "準點" to RailColors.onTime
        }
        Text(txt, Modifier.width(84.dp), color = color, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
    }
}

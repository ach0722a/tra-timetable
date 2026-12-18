package dev.railpal.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.railpal.data.JourneyOption
import dev.railpal.data.db.HistoryEntity
import dev.railpal.domain.TimeParser

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ResultsScreen(
    state: UiState,
    history: List<HistoryEntity>,
    vm: MainViewModel,
    twoPane: Boolean,
    modifier: Modifier = Modifier,
) {
    val res = state.result ?: return
    val names = state.stations.associate { it.id to it.name }
    val pinned = history.any { it.originId == state.origin?.id && it.destId == state.dest?.id && it.pinned }
    Column(modifier) {
        TopAppBar(
            title = {
                Column {
                    Text("${state.origin?.name} → ${state.dest?.name}", fontWeight = FontWeight.Bold)
                    Text(
                        res.date.format(MainViewModel.dateFmt) + " · " + TimeParser.format(res.afterMinutes) + " 後",
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            },
            navigationIcon = { IconButton(onClick = vm::goHome) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") } },
            actions = {
                IconButton(onClick = vm::pinCurrent) {
                    Icon(if (pinned) Icons.Filled.PushPin else Icons.Outlined.PushPin, "釘選路線")
                }
                IconButton(onClick = vm::refreshLive) { Icon(Icons.Default.Refresh, "更新誤點") }
            },
        )
        Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ResultFilter.entries.forEach { f ->
                val n = res.options.count {
                    when (f) {
                        ResultFilter.ALL -> true
                        ResultFilter.DIRECT -> it.journey.isDirect
                        ResultFilter.TRANSFER -> !it.journey.isDirect
                    }
                }
                FilterChip(selected = state.filter == f, onClick = { vm.setFilter(f) }, label = { Text("${f.label} $n") })
            }
        }
        state.live?.error?.let {
            Text("即時資料：$it", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 16.dp))
        }
        val list = state.filtered
        if (list.isEmpty()) {
            Text(
                "這個時段之後沒有可搭的班次。可以改查明天或更早的時間。",
                modifier = Modifier.padding(24.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item { MockBanner(state.mock, Modifier.fillMaxWidth()) }
            items(list, key = { it.journey.key }) { o ->
                JourneyCard(o, names, state, selected = twoPane && state.selected?.journey?.key == o.journey.key) {
                    vm.select(o, twoPane)
                }
            }
        }
    }
}

@Composable
fun JourneyCard(o: JourneyOption, names: Map<String, String>, state: UiState, selected: Boolean, onClick: () -> Unit) {
    val j = o.journey
    val live = state.live?.trains.orEmpty()
    val firstLive = live[j.legs.first().trip.trainNo]
    Card(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        colors = CardDefaults.cardColors(
            containerColor = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer,
        ),
        border = if (selected) BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null,
    ) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(TimeParser.format(j.departure), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                Text("  →  ", color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(TimeParser.format(j.arrival), style = MaterialTheme.typography.headlineSmall)
                Spacer(Modifier.weight(1f))
                Column(horizontalAlignment = Alignment.End) {
                    Text(TimeParser.duration(j.duration), style = MaterialTheme.typography.labelLarge)
                    Text(o.fare?.let { "NT$ $it" } ?: "票價 —", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.secondary)
                }
            }
            Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                j.legs.forEachIndexed { i, leg ->
                    if (i > 0) Text(" › ", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    TrainBadge(leg.trip)
                }
                Spacer(Modifier.weight(1f))
                DelayChip(firstLive)
            }
            if (!j.isDirect) {
                val parts = j.transferStationIds.zip(j.waits).joinToString("、") { (s, w) -> "${names[s] ?: s} 等 $w 分" }
                Text(
                    "轉乘 ${j.transfers} 次：$parts",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.tertiary,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
            firstLive?.let {
                Row(Modifier.padding(top = 2.dp)) {
                    Text("目前：${it.positionText}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.width(4.dp))
                }
            }
        }
    }
}

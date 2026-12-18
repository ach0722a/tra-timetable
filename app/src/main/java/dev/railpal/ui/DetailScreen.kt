package dev.railpal.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material.icons.outlined.Train
import androidx.compose.material3.Button
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import dev.railpal.data.BookingLauncher
import dev.railpal.data.JourneyOption
import dev.railpal.data.TraRepository
import dev.railpal.domain.DelayMerger
import dev.railpal.domain.EstimatedStop
import dev.railpal.domain.Leg
import dev.railpal.domain.TimeParser
import dev.railpal.domain.TrainLive

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DetailScreen(
    option: JourneyOption?,
    state: UiState,
    vm: MainViewModel,
    showBack: Boolean,
    modifier: Modifier = Modifier,
) {
    if (option == null) {
        Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(Icons.Outlined.Train, null, Modifier.size(56.dp), tint = MaterialTheme.colorScheme.outline)
                Text("選一個班次查看停靠站與即時位置", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        return
    }
    val j = option.journey
    val names = state.stations.associate { it.id to it.name }
    val live = state.live?.trains.orEmpty()
    val ctx = LocalContext.current
    val now = TraRepository.now()
    val isToday = (state.result?.date ?: now.toLocalDate()) == now.toLocalDate()
    val nowMin = if (isToday) now.hour * 60 + now.minute else null
    val slack = DelayMerger.transferSlack(j, live) { TraRepository.transferOverrides[it] ?: vm.settings.value.minTransfer }

    Column(modifier) {
        TopAppBar(
            title = { Text("班次詳情") },
            navigationIcon = {
                if (showBack) IconButton(onClick = { vm.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") }
            },
        )
        LazyColumn(contentPadding = PaddingValues(16.dp, 0.dp, 16.dp, 32.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Surface(color = MaterialTheme.colorScheme.primaryContainer, shape = RoundedCornerShape(20.dp)) {
                    Column(Modifier.fillMaxWidth().padding(16.dp)) {
                        Text(
                            "${names[j.legs.first().from.stationId]} → ${names[j.legs.last().to.stationId]}",
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(
                            "${TimeParser.format(j.departure)} – ${TimeParser.format(j.arrival)}",
                            style = MaterialTheme.typography.headlineMedium,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            buildString {
                                append(TimeParser.duration(j.duration))
                                append(if (j.isDirect) " · 直達" else " · 轉乘 ${j.transfers} 次")
                                option.fare?.let { append(if (option.fareApprox) " · 全票約 NT$ $it（各段票價加總可能不同）" else " · 全票 NT$ $it") }
                            },
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Spacer(Modifier.height(8.dp))
                        Button(onClick = { BookingLauncher.open(ctx) }) {
                            Icon(Icons.AutoMirrored.Filled.OpenInNew, null)
                            Spacer(Modifier.width(6.dp))
                            Text(if (BookingLauncher.isOfficialAppInstalled(ctx)) "開啟台鐵e訂通訂票" else "到臺鐵官網訂票")
                        }
                    }
                }
            }
            j.legs.forEachIndexed { i, leg ->
                item(key = "leg$i") { LegCard(leg, live[leg.trip.trainNo], names, nowMin) }
                if (i < j.legs.lastIndex) {
                    item(key = "tr$i") { TransferRow(names[leg.to.stationId] ?: "", j.waits[i], slack[i]) }
                }
            }
        }
    }
}

@Composable
private fun TransferRow(station: String, wait: Int, slack: Int) {
    val risky = slack < 0
    Surface(
        color = if (risky) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.secondaryContainer,
        shape = RoundedCornerShape(14.dp),
    ) {
        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.SwapHoriz, null)
            Spacer(Modifier.width(8.dp))
            Column {
                Text("在 $station 轉乘，表定等候 $wait 分", fontWeight = FontWeight.SemiBold)
                if (risky) Text("依目前誤點推估可能來不及轉乘，請留意後續班次", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun LegCard(leg: Leg, live: TrainLive?, names: Map<String, String>, nowMin: Int?) {
    var expanded by remember { mutableStateOf(false) }
    val est = DelayMerger.estimate(leg.trip, live, nowMin)
    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TrainBadge(leg.trip)
                Text(
                    "  往 ${names[leg.trip.lastStationId] ?: leg.trip.lastStationId}",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f),
                )
                DelayChip(live)
            }
            Text(
                live?.let { "目前位置：${it.positionText}" + (it.updatedAt?.let { u -> "（${java.time.ZonedDateTime.ofInstant(u, TraRepository.zone).toLocalTime().withNano(0)} 更新）" } ?: "") }
                    ?: "尚無即時資料（未發車或已抵達）",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp, bottom = 8.dp),
            )
            if (leg.trip.note.isNotBlank()) {
                Text(leg.trip.note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary)
            }
            val range = if (expanded) est.indices else leg.fromIndex..leg.toIndex
            range.forEach { idx ->
                StopRow(
                    est[idx],
                    names[est[idx].stop.stationId] ?: est[idx].stop.stationId,
                    inLeg = idx in leg.fromIndex..leg.toIndex,
                    isBoard = idx == leg.fromIndex,
                    isAlight = idx == leg.toIndex,
                    delay = live?.delayMinutes ?: 0,
                )
            }
            TextButton(onClick = { expanded = !expanded }) {
                Text(if (expanded) "只看乘車區間" else "顯示全部 ${est.size} 站")
            }
        }
    }
}

@Composable
private fun StopRow(e: EstimatedStop, name: String, inLeg: Boolean, isBoard: Boolean, isAlight: Boolean, delay: Int) {
    val dim = e.passed || !inLeg
    val color = if (dim) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.onSurface
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(22.dp), contentAlignment = Alignment.Center) {
            val dot = when {
                e.isCurrent -> MaterialTheme.colorScheme.secondary
                isBoard || isAlight -> MaterialTheme.colorScheme.primary
                else -> MaterialTheme.colorScheme.outlineVariant
            }
            Box(Modifier.size(if (e.isCurrent || isBoard || isAlight) 12.dp else 8.dp).background(dot, CircleShape))
        }
        Text(
            name + when {
                isBoard -> "（上車）"
                isAlight -> "（下車）"
                else -> ""
            },
            color = color,
            fontWeight = if (isBoard || isAlight || e.isCurrent) FontWeight.Bold else FontWeight.Normal,
            modifier = Modifier.weight(1f),
        )
        if (e.isCurrent) {
            Text("● 列車在此  ", color = MaterialTheme.colorScheme.secondary, style = MaterialTheme.typography.labelSmall)
        }
        val shown = if (isAlight) e.stop.arrival else e.stop.departure
        val estShown = if (isAlight) e.estimatedArrival else e.estimatedDeparture
        if (estShown != shown && !e.passed) {
            Text(
                TimeParser.format(shown),
                color = MaterialTheme.colorScheme.outline,
                textDecoration = TextDecoration.LineThrough,
                style = MaterialTheme.typography.bodySmall,
            )
            Spacer(Modifier.width(6.dp))
            Text(TimeParser.format(estShown), color = RailColors.delay(delay), fontWeight = FontWeight.Bold)
        } else {
            Text(TimeParser.format(shown), color = color)
        }
    }
}


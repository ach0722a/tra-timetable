package dev.railpal.ui

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.outlined.BookmarkBorder
import androidx.compose.material.icons.outlined.Map
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.railpal.data.JourneyOption
import dev.railpal.data.TimetableKind
import dev.railpal.data.TraRepository
import dev.railpal.data.db.HistoryEntity
import dev.railpal.domain.TimeParser
import dev.railpal.domain.TrainLive
import dev.railpal.domain.TrainStationStatus

/**
 * 結果列的即時狀態。color 為 null 時用一般文字色（gone 時整列灰色）；只有「晚 N 分」用紅字。
 */
data class RowStatus(val text: String, val color: Color?, val gone: Boolean)

fun rowStatus(o: JourneyOption, live: TrainLive?, isToday: Boolean, nowMin: Int): RowStatus {
    val leg = o.journey.legs.first()
    if (live != null) {
        val pos = leg.trip.indexOf(live.stationId)
        val passed = pos > leg.fromIndex || (pos == leg.fromIndex && live.status == TrainStationStatus.DEPARTED)
        return when {
            passed -> RowStatus("已過站", null, true) // 灰色，與已開走的列一致
            live.delayMinutes > 0 -> RowStatus("晚${live.delayMinutes}分", RailColors.late, false)
            else -> RowStatus("準點", RailColors.onTime, false)
        }
    }
    // 沒有即時資料：今天已過發車時間 → 已開出（灰）；今天尚未發車 → 沒有誤點通報，顯示準點；其他日期不顯示。
    return when {
        !isToday -> RowStatus("", null, false)
        leg.departure < nowMin -> RowStatus("已開出", null, true)
        else -> RowStatus("準點", RailColors.onTime, false)
    }
}

/** 票價欄：有票價顯示 $N（轉乘估算加「約」）；背景查價中顯示「查價中」；查不到才是「—」。 */
fun fareLabel(o: JourneyOption, faresPending: Boolean): String =
    o.fare?.let { (if (o.fareApprox) "約" else "") + "$$it" } ?: if (faresPending) "查價中" else "—"

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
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
    val favs by vm.favorites.collectAsState()
    val favTrains by vm.favoriteTrains.collectAsState()
    val favorite = favs.any { it.originId == res.originId && it.destId == res.destId }
    val favTrainNos = remember(favTrains, res.originId, res.destId) {
        favTrains.filter { it.originId == res.originId && it.destId == res.destId }.map { it.trainNo }.toSet()
    }
    val list = state.filtered
    val live = state.live?.trains.orEmpty()
    val now = TraRepository.now()
    val isToday = res.date == now.toLocalDate()
    val nowMin = now.hour * 60 + now.minute
    val ctx = LocalContext.current
    var showFilter by remember { mutableStateOf(false) }

    val target = remember(list, state.anchorMinutes, state.timeMode) {
        if (state.timeMode == TimeMode.ARRIVE) {
            list.indexOfLast { it.journey.arrival <= state.anchorMinutes }.coerceAtLeast(0)
        } else {
            list.indexOfFirst { it.journey.departure >= state.anchorMinutes }.let { if (it < 0) list.lastIndex.coerceAtLeast(0) else it }
        }
    }
    val listState = rememberLazyListState()
    LaunchedEffect(list, target) {
        if (list.isNotEmpty()) listState.scrollToItem((target - 1).coerceAtLeast(0))
    }

    Box(modifier) {
        Column(Modifier.fillMaxSize()) {
            TopAppBar(
                title = {
                    Column {
                        Text("${names[res.originId]} → ${names[res.destId]}", fontWeight = FontWeight.Bold)
                        Text(
                            res.date.format(MainViewModel.dateFmt) + "・" + state.typeFilter.label + "・" +
                                (if (state.showingTransfers) "含轉乘" else "直達") + "・${list.size} 班",
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    titleContentColor = MaterialTheme.colorScheme.onPrimary,
                    navigationIconContentColor = MaterialTheme.colorScheme.onPrimary,
                    actionIconContentColor = MaterialTheme.colorScheme.onPrimary,
                ),
                navigationIcon = { IconButton(onClick = vm::goHome) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") } },
                actions = {
                    IconButton(onClick = vm::openMap) { Icon(Icons.Outlined.Map, "即時地圖") }
                    IconButton(onClick = vm::toggleFavoriteCurrent) {
                        Icon(
                            if (favorite) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
                            if (favorite) "從我的最愛移除" else "加入我的最愛",
                        )
                    }
                    IconButton(onClick = { showFilter = true }) { Icon(Icons.Default.FilterList, "篩選") }
                },
            )
            if (state.sourceReady && state.mock) MockBanner(true, Modifier.fillMaxWidth().padding(8.dp))
            if (res.kind == TimetableKind.GENERAL) {
                Text(
                    "目前顯示定期時刻表，當日時刻表更新中",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
            state.live?.error?.let {
                Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
            }
            if (state.transferMode == TransferMode.DIRECT && state.showingTransfers) {
                Text(
                    "沒有直達車，以下列出轉乘方案",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.tertiary,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }
            if (list.isEmpty()) {
                Text("這天沒有符合條件的班次。試試看改成「含轉乘」或「全部車種」。", modifier = Modifier.padding(24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = PaddingValues(bottom = 96.dp)) {
                itemsIndexed(list, key = { _, o -> o.journey.key }) { _, o ->
                    val st = rowStatus(o, live[o.journey.legs.first().trip.trainNo], isToday, nowMin)
                    val firstTrip = o.journey.legs.first().trip
                    val isFavTrain = o.journey.isDirect && firstTrip.trainNo in favTrainNos
                    ResultRow(
                        o, names, st, state.faresPending,
                        selected = twoPane && state.selected?.journey?.key == o.journey.key,
                        isFavoriteTrain = isFavTrain,
                        onToggleFavoriteTrain = if (o.journey.isDirect) {
                            {
                                vm.toggleFavoriteTrain(
                                    trainNo = firstTrip.trainNo,
                                    typeName = firstTrip.displayTypeName,
                                    originId = res.originId,
                                    originName = names[res.originId] ?: res.originId,
                                    destId = res.destId,
                                    destName = names[res.destId] ?: res.destId,
                                )
                            }
                        } else null,
                        onClick = { vm.select(o, twoPane) },
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                }
            }
        }
        FloatingActionButton(
            onClick = {
                val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, vm.shareText())
                ctx.startActivity(Intent.createChooser(send, "分享班次"))
            },
            containerColor = MaterialTheme.colorScheme.secondary,
            contentColor = MaterialTheme.colorScheme.onSecondary,
            modifier = Modifier.align(Alignment.BottomEnd).padding(20.dp),
        ) { Icon(Icons.Default.Share, "分享班次") }
    }

    if (showFilter) {
        ModalBottomSheet(onDismissRequest = { showFilter = false }) {
            Column(Modifier.padding(start = 20.dp, end = 20.dp, bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("車種", style = MaterialTheme.typography.titleSmall)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    TypeFilter.entries.forEach { f -> FilterChip(state.typeFilter == f, { vm.setType(f) }, label = { Text(f.label) }) }
                }
                Text("轉乘", style = MaterialTheme.typography.titleSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TransferMode.entries.forEach { f -> FilterChip(state.transferMode == f, { vm.setTransfer(f) }, label = { Text(f.label) }) }
                }
            }
        }
    }
}

@Composable
private fun ResultRow(
    o: JourneyOption,
    names: Map<String, String>,
    st: RowStatus,
    faresPending: Boolean,
    selected: Boolean,
    isFavoriteTrain: Boolean,
    onToggleFavoriteTrain: (() -> Unit)?,
    onClick: () -> Unit,
) {
    val j = o.journey
    val faded = st.gone
    val main = if (faded) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.onSurface
    Row(
        Modifier
            .fillMaxWidth()
            .background(if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(start = 10.dp, end = 4.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            Modifier.width(76.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            j.legs.forEach { leg ->
                TrainTypePill(
                    trainClass = leg.trip.trainClass,
                    label = leg.trip.displayTypeName,
                    faded = faded,
                    fontSize = 11.sp,
                )
                Text(leg.trip.trainNo, color = if (faded) main else MaterialTheme.colorScheme.tertiary, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            }
        }
        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(TimeParser.format(j.departure), fontSize = 24.sp, fontWeight = FontWeight.Bold, color = main)
                Column(Modifier.padding(horizontal = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("→", color = MaterialTheme.colorScheme.outline)
                }
                Text(TimeParser.format(j.arrival), fontSize = 24.sp, fontWeight = FontWeight.Bold, color = main)
            }
            Text(TimeParser.duration(j.duration).replace("小時", "時"), color = MaterialTheme.colorScheme.outline, fontSize = 13.sp)
            if (!j.isDirect) {
                Text(
                    j.transferStationIds.zip(j.waits).joinToString("、") { (s, w) -> "${names[s] ?: s}轉 等${w}分" },
                    fontSize = 12.sp,
                    color = if (faded) main else MaterialTheme.colorScheme.tertiary,
                    textAlign = TextAlign.Center,
                )
            }
        }
        Text(
            st.text,
            color = st.color ?: if (faded) main else MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 14.sp,
            fontWeight = if (st.color != null) FontWeight.Bold else FontWeight.Normal,
            textAlign = TextAlign.Center,
            modifier = Modifier.width(52.dp),
        )
        Text(
            fareLabel(o, faresPending),
            color = if (faded) main else MaterialTheme.colorScheme.secondary,
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.End,
            modifier = Modifier.width(50.dp),
        )
        if (onToggleFavoriteTrain != null) {
            IconButton(onClick = onToggleFavoriteTrain, modifier = Modifier.width(36.dp)) {
                Icon(
                    if (isFavoriteTrain) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
                    if (isFavoriteTrain) "從最愛車次移除" else "加入最愛車次",
                    tint = if (isFavoriteTrain) RailColors.late else MaterialTheme.colorScheme.outline,
                )
            }
        }
    }
}

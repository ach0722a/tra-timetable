package dev.railpal.ui

import android.content.Intent
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.material.icons.automirrored.filled.OpenInNew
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
import androidx.compose.material.icons.filled.DirectionsTransit
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material3.Surface
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import dev.railpal.data.BookingInfo
import dev.railpal.data.BookingLauncher
import dev.railpal.domain.Leg
import dev.railpal.domain.TrainEta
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
    val ridingSession by vm.ridingSession.collectAsState()
    var pendingBoardLeg by remember { mutableStateOf<Leg?>(null) }
    val requestBoardPermission = rememberStartRidingLauncher {
        pendingBoardLeg?.let { vm.startRiding(it, manual = true) }
        pendingBoardLeg = null
    }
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
    var actionOption by remember { mutableStateOf<JourneyOption?>(null) }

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
                    val firstLeg = o.journey.legs.first()
                    val trainLive = live[firstLeg.trip.trainNo]
                    val st = rowStatus(o, trainLive, isToday, nowMin)
                    val firstTrip = firstLeg.trip
                    val isFavTrain = o.journey.isDirect && firstTrip.trainNo in favTrainNos
                    val isRidingThis = o.journey.isDirect && ridingSession?.trainNo == firstTrip.trainNo
                    val originName = names[res.originId] ?: res.originId
                    val destName = names[res.destId] ?: res.destId
                    val bookingTrainNo = o.journey.legs.joinToString("/") { it.trip.trainNo }
                    ResultRow(
                        o, names, st, trainLive?.delayMinutes, state.faresPending,
                        selected = twoPane && state.selected?.journey?.key == o.journey.key,
                        isFavoriteTrain = isFavTrain,
                        isRiding = isRidingThis,
                        onBook = {
                            BookingLauncher.open(
                                ctx,
                                BookingInfo(
                                    trainNo = bookingTrainNo,
                                    date = res.date,
                                    originName = originName,
                                    destName = destName,
                                ),
                            )
                        },
                        onToggleRiding = if (o.journey.isDirect) {
                            {
                                if (isRidingThis) {
                                    vm.stopRiding()
                                } else {
                                    pendingBoardLeg = firstLeg
                                    requestBoardPermission()
                                }
                            }
                        } else null,
                        onToggleFavoriteTrain = if (o.journey.isDirect) {
                            {
                                vm.toggleFavoriteTrain(
                                    trainNo = firstTrip.trainNo,
                                    typeName = firstTrip.displayTypeName,
                                    originId = res.originId,
                                    originName = originName,
                                    destId = res.destId,
                                    destName = destName,
                                )
                            }
                        } else null,
                        onLongClick = { actionOption = o },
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

    actionOption?.let { opt ->
        val j = opt.journey
        val firstLeg = j.legs.first()
        val isRidingThis = j.isDirect && ridingSession?.trainNo == firstLeg.trip.trainNo
        val originName = names[res.originId] ?: res.originId
        val destName = names[res.destId] ?: res.destId
        val trainNos = j.legs.joinToString("/") { it.trip.trainNo }
        ModalBottomSheet(onDismissRequest = { actionOption = null }) {
            Column(
                Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    "${firstLeg.trip.displayTypeName} $trainNos 次 · $originName → $destName",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                Surface(
                    onClick = {
                        actionOption = null
                        BookingLauncher.open(ctx, BookingInfo(trainNos, res.date, originName, destName))
                    },
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.AutoMirrored.Filled.OpenInNew, null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(10.dp))
                        Text(
                            if (BookingLauncher.isOfficialAppInstalled(ctx)) "開啟台鐵e訂通訂票（並複製車次）" else "開啟臺鐵官網訂票（並複製車次）",
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
                if (j.isDirect) {
                    Surface(
                        onClick = {
                            actionOption = null
                            if (isRidingThis) {
                                vm.stopRiding()
                            } else {
                                pendingBoardLeg = firstLeg
                                requestBoardPermission()
                            }
                        },
                        shape = RoundedCornerShape(12.dp),
                        color = if (isRidingThis) RailColors.late.copy(alpha = 0.12f) else MaterialTheme.colorScheme.secondaryContainer,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                Icons.Filled.DirectionsTransit,
                                null,
                                tint = if (isRidingThis) RailColors.late else MaterialTheme.colorScheme.secondary,
                            )
                            Spacer(Modifier.width(10.dp))
                            Text(
                                if (isRidingThis) "搭乘中・結束追蹤" else "我在這班車上（常駐進度與下車提醒）",
                                fontWeight = FontWeight.SemiBold,
                                color = if (isRidingThis) RailColors.late else MaterialTheme.colorScheme.onSecondaryContainer,
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ResultRow(
    o: JourneyOption,
    names: Map<String, String>,
    st: RowStatus,
    delayMinutes: Int?,
    faresPending: Boolean,
    selected: Boolean,
    isFavoriteTrain: Boolean,
    isRiding: Boolean,
    onBook: () -> Unit,
    onToggleRiding: (() -> Unit)?,
    onToggleFavoriteTrain: (() -> Unit)?,
    onLongClick: () -> Unit,
    onClick: () -> Unit,
) {
    val j = o.journey
    val faded = st.gone
    val main = if (faded) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.onSurface
    val delayed = !faded && TrainEta.isDelayed(delayMinutes)
    Column(
        Modifier
            .fillMaxWidth()
            .background(if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(start = 10.dp, end = 4.dp, top = 11.dp, bottom = 10.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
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
                    Text(
                        if (delayed) TrainEta.formatEstimatedTime(j.arrival, delayMinutes) else TimeParser.format(j.arrival),
                        fontSize = 24.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (delayed) RailColors.late else main,
                    )
                }
                Text(
                    buildString {
                        append(TimeParser.duration(j.duration).replace("小時", "時"))
                        if (delayed) append(" · 預計抵達")
                    },
                    color = if (delayed) RailColors.late else MaterialTheme.colorScheme.outline,
                    fontSize = 12.sp,
                )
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
        if (!faded || isRiding) {
            Row(
                Modifier.fillMaxWidth().padding(start = 78.dp, end = 8.dp, top = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (onToggleRiding != null) {
                    Surface(
                        onClick = onToggleRiding,
                        shape = RoundedCornerShape(999.dp),
                        color = if (isRiding) RailColors.late.copy(alpha = 0.14f) else MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f),
                    ) {
                        Row(
                            Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                Icons.Filled.DirectionsTransit,
                                null,
                                modifier = Modifier.size(13.dp),
                                tint = if (isRiding) RailColors.late else MaterialTheme.colorScheme.secondary,
                            )
                            Spacer(Modifier.width(3.dp))
                            Text(
                                if (isRiding) "搭乘中・結束追蹤" else "我在這班車上",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (isRiding) RailColors.late else MaterialTheme.colorScheme.secondary,
                            )
                        }
                    }
                }
                if (!faded) {
                    Surface(
                        onClick = onBook,
                        shape = RoundedCornerShape(999.dp),
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.75f),
                    ) {
                        Row(
                            Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                Icons.AutoMirrored.Filled.OpenInNew,
                                null,
                                modifier = Modifier.size(13.dp),
                                tint = MaterialTheme.colorScheme.primary,
                            )
                            Spacer(Modifier.width(3.dp))
                            Text(
                                "訂票",
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }
            }
        }
    }
}

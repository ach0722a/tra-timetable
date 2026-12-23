package dev.railpal.ui

import android.content.Intent
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.DirectionsTransit
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Map
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.railpal.data.BookingInfo
import dev.railpal.data.BookingLauncher
import dev.railpal.data.JourneyOption
import dev.railpal.data.TimetableKind
import dev.railpal.data.TraRepository
import dev.railpal.data.db.HistoryEntity
import dev.railpal.domain.Leg
import dev.railpal.domain.TimeParser
import dev.railpal.domain.LiveRules
import dev.railpal.domain.TrainEta
import dev.railpal.domain.TrainLive
import dev.railpal.domain.TrainStationStatus

/**
 * 結果列的即時狀態。color 為 null 時用一般文字色（gone 時整列灰色）；只有「晚 N 分」用紅字。
 */
data class RowStatus(val text: String, val color: Color?, val gone: Boolean)

fun rowStatus(o: JourneyOption, live: TrainLive?, isToday: Boolean, nowMin: Int, liveApplies: Boolean = isToday): RowStatus {
    val leg = o.journey.legs.first()
    // 發車那天不是今天的車（例如查明天）不套用即時資料（審查 I1）
    val l = if (liveApplies) live else null
    if (l != null) {
        val pos = leg.trip.indexOf(l.stationId)
        val passed = pos > leg.fromIndex || (pos == leg.fromIndex && l.status == TrainStationStatus.DEPARTED)
        return when {
            passed -> RowStatus("已過站", null, true) // 灰色，與已開走的列一致
            l.delayMinutes > 0 -> RowStatus("晚${l.delayMinutes}分", RailColors.late, false)
            else -> RowStatus("準點", RailColors.onTime, false)
        }
    }
    // 沒有即時資料：今天已過發車時間 → 已開出（灰）；今天尚未發車 → 「尚無資料」（不再當成準點，審查 I2）；其他日期不顯示。
    return when {
        !isToday -> RowStatus("", null, false)
        leg.departure < nowMin -> RowStatus("已開出", null, true)
        else -> RowStatus(LiveRules.NO_DATA_SHORT, null, false)
    }
}

/** 票價欄：有票價顯示 $N（轉乘估算加「約」）；背景查價中顯示「查價中」；查不到才是「—」。 */
fun fareLabel(o: JourneyOption, faresPending: Boolean): String =
    o.fare?.let { (if (o.fareApprox) "約" else "") + "$$it" } ?: if (faresPending) "查價中" else "—"

/**
 * 依實際欄寬自適應結果列字級與欄寬（特別照顧 Fold 展開雙欄左欄與窄螢幕手機，確保時間如 07:49 絕不斷行）。
 */
data class ResultRowMetrics(
    val horizontalStartDp: Int,
    val horizontalEndDp: Int,
    val typeColWidthDp: Int,
    val typePillSp: Int,
    val trainNoSp: Int,
    val timeSp: Int,
    val arrowPadDp: Int,
    val statusWidthDp: Int,
    val statusSp: Int,
    val fareWidthDp: Int,
    val fareSp: Int,
    val heartWidthDp: Int,
    val compactHeader: Boolean,
    /** false：字體放大時狀態（已開出、晚 N 分）移到時間下方第二行，避免被切掉。 */
    val statusInline: Boolean = true,
) {
    /** 固定欄位寬度加總（不含中間彈性時間欄）。 */
    val fixedColumnsWidthDp: Int
        get() = horizontalStartDp + horizontalEndDp + typeColWidthDp + statusWidthDp + fareWidthDp + heartWidthDp

    companion object {
        /** 字體放大到這個倍數以上、且畫面不寬時，狀態改放第二行。 */
        const val STACK_STATUS_FONT_SCALE = 1.15f

        fun forWidth(widthDp: Float, fontScale: Float = 1f): ResultRowMetrics {
            val base = baseForWidth(widthDp)
            if (fontScale < STACK_STATUS_FONT_SCALE || widthDp >= 600f) return base
            // 狀態欄讓出來：票價欄多一點空間給放大的「查價中」/「$1234」。
            return base.copy(
                statusInline = false,
                fareWidthDp = base.fareWidthDp + base.statusWidthDp / 2,
                statusWidthDp = 0,
            )
        }

        private fun baseForWidth(widthDp: Float): ResultRowMetrics = when {
            widthDp < 350f -> ResultRowMetrics(
                horizontalStartDp = 6,
                horizontalEndDp = 2,
                typeColWidthDp = 62,
                typePillSp = 10,
                trainNoSp = 13,
                timeSp = 17,
                arrowPadDp = 2,
                statusWidthDp = 42,
                statusSp = 12,
                fareWidthDp = 40,
                fareSp = 13,
                heartWidthDp = 32,
                compactHeader = true,
            )
            widthDp < 410f -> ResultRowMetrics(
                horizontalStartDp = 8,
                horizontalEndDp = 2,
                typeColWidthDp = 66,
                typePillSp = 10,
                trainNoSp = 13,
                timeSp = 19,
                arrowPadDp = 3,
                statusWidthDp = 46,
                statusSp = 12,
                fareWidthDp = 44,
                fareSp = 13,
                heartWidthDp = 34,
                compactHeader = true,
            )
            else -> ResultRowMetrics(
                horizontalStartDp = 10,
                horizontalEndDp = 4,
                typeColWidthDp = 74,
                typePillSp = 11,
                trainNoSp = 15,
                timeSp = 22,
                arrowPadDp = 5,
                statusWidthDp = 52,
                statusSp = 13,
                fareWidthDp = 50,
                fareSp = 15,
                heartWidthDp = 36,
                compactHeader = false,
            )
        }
    }
}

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
    val live = state.live?.usableTrains().orEmpty()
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

    BoxWithConstraints(modifier) {
        val fontScale = LocalDensity.current.fontScale
        val metrics = remember(maxWidth, fontScale) { ResultRowMetrics.forWidth(maxWidth.value, fontScale) }
        val actionIconMod = if (metrics.compactHeader) Modifier.size(38.dp) else Modifier
        Column(Modifier.fillMaxSize()) {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            "${names[res.originId]} → ${names[res.destId]}",
                            fontWeight = FontWeight.Bold,
                            fontSize = if (metrics.compactHeader) 18.sp else 20.sp,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            res.date.format(MainViewModel.dateFmt) + " · " + state.typeFilter.label + " · " +
                                (if (state.showingTransfers) "含轉乘" else "直達") + " · ${list.size} 班",
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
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
                    IconButton(onClick = vm::openMap, modifier = actionIconMod) { Icon(Icons.Outlined.Map, "即時地圖") }
                    IconButton(onClick = vm::toggleFavoriteCurrent, modifier = actionIconMod) {
                        Icon(
                            if (favorite) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
                            if (favorite) "從我的最愛移除" else "加入我的最愛",
                        )
                    }
                    IconButton(onClick = { showFilter = true }, modifier = actionIconMod) { Icon(Icons.Default.FilterList, "篩選") }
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
                    val st = rowStatus(
                        o, trainLive, isToday, nowMin,
                        liveApplies = LiveRules.appliesTo(res.date, firstLeg.trip, now.toLocalDate(), nowMin),
                    )
                    val firstTrip = firstLeg.trip
                    val isFavTrain = o.journey.isDirect && firstTrip.trainNo in favTrainNos
                    val originName = names[res.originId] ?: res.originId
                    val destName = names[res.destId] ?: res.destId
                    ResultRow(
                        o = o,
                        names = names,
                        st = st,
                        delayMinutes = trainLive?.delayMinutes,
                        faresPending = state.faresPending,
                        metrics = metrics,
                        selected = twoPane && state.selected?.journey?.key == o.journey.key,
                        isFavoriteTrain = isFavTrain,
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
                        vm.recordPendingBooking(res.date, j)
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
    metrics: ResultRowMetrics,
    selected: Boolean,
    isFavoriteTrain: Boolean,
    onToggleFavoriteTrain: (() -> Unit)?,
    onLongClick: () -> Unit,
    onClick: () -> Unit,
) {
    val j = o.journey
    val faded = st.gone
    val main = if (faded) MaterialTheme.colorScheme.outline else MaterialTheme.colorScheme.onSurface
    val delayed = !faded && TrainEta.isDelayed(delayMinutes)
    Row(
        Modifier
            .fillMaxWidth()
            .background(if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(
                start = metrics.horizontalStartDp.dp,
                end = metrics.horizontalEndDp.dp,
                top = 11.dp,
                bottom = 11.dp,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(
            Modifier.width(metrics.typeColWidthDp.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            j.legs.forEach { leg ->
                TrainTypePill(
                    trainClass = leg.trip.trainClass,
                    label = leg.trip.displayTypeName,
                    faded = faded,
                    fontSize = metrics.typePillSp.sp,
                )
                Text(
                    leg.trip.trainNo,
                    color = if (faded) main else MaterialTheme.colorScheme.tertiary,
                    fontSize = metrics.trainNoSp.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    TimeParser.format(j.departure),
                    fontSize = metrics.timeSp.sp,
                    fontWeight = FontWeight.Bold,
                    color = main,
                    maxLines = 1,
                    softWrap = false,
                )
                Text(
                    "→",
                    color = MaterialTheme.colorScheme.outline,
                    fontSize = (metrics.timeSp - 6).coerceAtLeast(12).sp,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.padding(horizontal = metrics.arrowPadDp.dp),
                )
                Text(
                    if (delayed) TrainEta.formatEstimatedTime(j.arrival, delayMinutes) else TimeParser.format(j.arrival),
                    fontSize = metrics.timeSp.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (delayed) RailColors.late else main,
                    maxLines = 1,
                    softWrap = false,
                )
            }
            Text(
                buildString {
                    append(TimeParser.duration(j.duration).replace("小時", "時"))
                    if (delayed) append(" · 預計抵達")
                },
                color = if (delayed) RailColors.late else MaterialTheme.colorScheme.outline,
                fontSize = 12.sp,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
            if (!metrics.statusInline && st.text.isNotBlank()) {
                Text(
                    st.text,
                    color = st.color ?: if (faded) main else MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = metrics.statusSp.sp,
                    fontWeight = if (st.color != null) FontWeight.Bold else FontWeight.Normal,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (!j.isDirect) {
                Text(
                    j.transferStationIds.zip(j.waits).joinToString("、") { (s, w) -> "${names[s] ?: s}轉 等${w}分" },
                    fontSize = 11.sp,
                    color = if (faded) main else MaterialTheme.colorScheme.tertiary,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (metrics.statusInline) {
            Text(
                st.text,
                color = st.color ?: if (faded) main else MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = metrics.statusSp.sp,
                fontWeight = if (st.color != null) FontWeight.Bold else FontWeight.Normal,
                textAlign = TextAlign.Center,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.width(metrics.statusWidthDp.dp),
            )
        }
        Text(
            fareLabel(o, faresPending),
            color = if (faded) main else MaterialTheme.colorScheme.secondary,
            fontSize = metrics.fareSp.sp,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.End,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.width(metrics.fareWidthDp.dp),
        )
        if (onToggleFavoriteTrain != null) {
            IconButton(onClick = onToggleFavoriteTrain, modifier = Modifier.width(metrics.heartWidthDp.dp)) {
                Icon(
                    if (isFavoriteTrain) Icons.Filled.Favorite else Icons.Outlined.FavoriteBorder,
                    if (isFavoriteTrain) "從最愛車次移除" else "加入最愛車次",
                    tint = if (isFavoriteTrain) RailColors.late else MaterialTheme.colorScheme.outline,
                )
            }
        }
    }
}

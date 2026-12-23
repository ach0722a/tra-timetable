package dev.railpal.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.DirectionsTransit
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Route
import androidx.compose.material.icons.outlined.Train
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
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
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import dev.railpal.data.BookingInfo
import dev.railpal.data.BookingLauncher
import dev.railpal.data.FavoriteTrainStatus
import dev.railpal.data.TraRepository
import dev.railpal.data.db.FavoriteEntity
import dev.railpal.domain.Leg
import dev.railpal.domain.TimeParser
import dev.railpal.domain.TrainEta
import dev.railpal.domain.WidgetRule

/** 拖曳時把第 [from] 個移到 [to]（純函式，畫面與測試共用）。 */
fun <T> List<T>.moved(from: Int, to: Int): List<T> {
    if (from !in indices || to !in indices || from == to) return this
    return toMutableList().apply { add(to, removeAt(from)) }
}

/**
 * 我的最愛頁面：分為「路線」與「車次」兩個區塊。
 * - 路線：點一下查詢、長按右側把手拖曳排序、可設定桌面 Widget 自動切換規則（放假前一天／放假最後一天／上班日／總是）。
 * - 車次：顯示今日發車與抵達時間及即時誤點；若當日未行駛則顯示「今日未行駛」。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FavoritesScreen(vm: MainViewModel, twoPane: Boolean = false, modifier: Modifier = Modifier) {
    val state by vm.state.collectAsState()
    val favorites by vm.favorites.collectAsState()
    val ridingSession by vm.ridingSession.collectAsState()
    var pendingBoardLeg by remember { mutableStateOf<Leg?>(null) }
    var actionFavoriteTrain by remember { mutableStateOf<FavoriteTrainStatus?>(null) }
    val requestBoardPermission = rememberStartRidingLauncher {
        pendingBoardLeg?.let { vm.startRiding(it, manual = true) }
        pendingBoardLeg = null
    }
    val ctx = LocalContext.current
    val items = remember { mutableStateListOf<FavoriteEntity>() }
    var dragging by remember { mutableStateOf<Long?>(null) }
    var offset by remember { mutableFloatStateOf(0f) }
    val rowPx = with(LocalDensity.current) { 112.dp.toPx() }

    LaunchedEffect(favorites) {
        if (dragging == null) {
            items.clear()
            items.addAll(favorites)
        }
    }

    Column(modifier) {
        TopAppBar(
            title = { Text("我的最愛", fontWeight = FontWeight.Bold) },
            navigationIcon = { IconButton(onClick = { vm.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") } },
            colors = TopAppBarDefaults.topAppBarColors(
                containerColor = MaterialTheme.colorScheme.primary,
                titleContentColor = MaterialTheme.colorScheme.onPrimary,
                navigationIconContentColor = MaterialTheme.colorScheme.onPrimary,
            ),
        )
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // ---- 區塊一：路線 ----
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Route, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(6.dp))
                Text("路線（${items.size}）", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
            }
            if (items.isEmpty()) {
                Text(
                    "還沒有最愛的路線。查詢後點結果頁右上角的愛心，就會加到這裡。",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                )
            } else {
                Text(
                    "長按右側把手可拖曳排序；下方標籤可設定桌面 Widget 依政府辦公日曆自動切換。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            items.forEach { f ->
                val isDragging = dragging == f.id
                val curRule = WidgetRule.parse(f.widgetRule)
                Surface(
                    onClick = { vm.searchRoute(f.originId, f.destId) },
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    shadowElevation = if (isDragging) 8.dp else 2.dp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .zIndex(if (isDragging) 1f else 0f)
                        .graphicsLayer { translationY = if (isDragging) offset else 0f },
                ) {
                    Column(Modifier.padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.Favorite, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.secondary)
                            Spacer(Modifier.width(8.dp))
                            Text("${f.originName} → ${f.destName}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                            IconButton(onClick = { vm.removeFavorite(f.id) }) { Icon(Icons.Outlined.Delete, "從我的最愛移除") }
                            Icon(
                                Icons.Filled.DragHandle,
                                "拖曳排序",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier
                                    .size(44.dp)
                                    .padding(10.dp)
                                    .pointerInput(f.id) {
                                        detectDragGesturesAfterLongPress(
                                            onDragStart = { dragging = f.id; offset = 0f },
                                            onDrag = { change, amount ->
                                                change.consume()
                                                offset += amount.y
                                                val from = items.indexOfFirst { it.id == f.id }
                                                val to = when {
                                                    offset > rowPx / 2 && from < items.lastIndex -> from + 1
                                                    offset < -rowPx / 2 && from > 0 -> from - 1
                                                    else -> from
                                                }
                                                if (to != from) {
                                                    val next = items.toList().moved(from, to)
                                                    items.clear()
                                                    items.addAll(next)
                                                    offset -= if (to > from) rowPx else -rowPx
                                                }
                                            },
                                            onDragEnd = {
                                                dragging = null
                                                offset = 0f
                                                vm.reorderFavorites(items.map { it.id })
                                            },
                                            onDragCancel = { dragging = null; offset = 0f },
                                        )
                                    },
                            )
                        }
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .padding(end = 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("Widget：", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            listOf(
                                WidgetRule.EVE_OF_HOLIDAY,
                                WidgetRule.LAST_DAY_OF_HOLIDAY,
                                WidgetRule.WORKDAY,
                                WidgetRule.ALWAYS,
                                WidgetRule.NONE,
                            ).forEach { rule ->
                                FilterChip(
                                    selected = curRule == rule,
                                    onClick = { vm.setFavoriteWidgetRule(f.id, rule) },
                                    label = { Text(rule.label, style = MaterialTheme.typography.labelSmall) },
                                )
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(8.dp))

            // ---- 區塊二：車次 ----
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Train, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(6.dp))
                Text(
                    "車次（${state.favoriteTrainStatuses.size}）",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            if (state.favoriteTrainStatuses.isEmpty()) {
                Text(
                    "還沒有最愛的車次。在班次結果頁或班次詳情頁點車次旁的愛心即可加入；同路線尚未發車的最愛車次會優先顯示在 Widget。",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            state.favoriteTrainStatuses.forEach { st ->
                FavoriteTrainCard(
                    status = st,
                    state = state,
                    onClick = { vm.openFavoriteTrain(st, twoPane) },
                    onLongClick = { actionFavoriteTrain = st },
                    onDelete = { vm.removeFavoriteTrain(st.favorite.id) },
                )
            }
        }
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FavoriteTrainActionSheet(
    status: FavoriteTrainStatus,
    isRiding: Boolean,
    onDismiss: () -> Unit,
    onBook: () -> Unit,
    onToggleRiding: (() -> Unit)?,
) {
    val fav = status.favorite
    val ctx = LocalContext.current
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                "${status.displayTypeName} ${fav.trainNo} 次 · ${fav.originName} → ${fav.destName}",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
            Surface(
                onClick = onBook,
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
            if (onToggleRiding != null) {
                Surface(
                    onClick = onToggleRiding,
                    shape = RoundedCornerShape(12.dp),
                    color = if (isRiding) RailColors.late.copy(alpha = 0.12f) else MaterialTheme.colorScheme.secondaryContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Filled.DirectionsTransit,
                            null,
                            tint = if (isRiding) RailColors.late else MaterialTheme.colorScheme.secondary,
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            if (isRiding) "搭乘中・結束追蹤" else "我在這班車上（常駐進度與下車提醒）",
                            fontWeight = FontWeight.SemiBold,
                            color = if (isRiding) RailColors.late else MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun FavoriteTrainCard(
    status: FavoriteTrainStatus,
    state: UiState,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    onDelete: (() -> Unit)? = null,
) {
    val fav = status.favorite
    val opt = status.option
    val live = state.live?.usableTrains()?.get(fav.trainNo)
    val delay = live?.delayMinutes
    val delayed = TrainEta.isDelayed(delay)
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shadowElevation = 2.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .combinedClickable(onClick = onClick, onLongClick = onLongClick)
                .padding(start = 14.dp, end = if (onDelete != null) 4.dp else 14.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TrainBadge(typeName = status.displayTypeName, trainNo = fav.trainNo)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "${fav.originName} → ${fav.destName}",
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (opt == null) {
                    Text(
                        "今日未行駛",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.outline,
                    )
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "${TimeParser.format(opt.journey.departure)} → ",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            softWrap = false,
                        )
                        Text(
                            if (delayed) TrainEta.formatEstimatedTime(opt.journey.arrival, delay) else TimeParser.format(opt.journey.arrival),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = if (delayed) RailColors.late else MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            softWrap = false,
                        )
                        Spacer(Modifier.width(10.dp))
                        DelayChip(live, short = true)
                    }
                }
            }
            if (onDelete != null) {
                IconButton(onClick = onDelete) { Icon(Icons.Outlined.Delete, "移除最愛車次") }
            }
        }
    }
}

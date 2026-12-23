package dev.railpal.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.CancellationSignal
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.zIndex
import androidx.core.content.ContextCompat
import dev.railpal.domain.CoarseCoordinate
import dev.railpal.domain.LocationOriginResolver
import dev.railpal.domain.Station
import dev.railpal.domain.StationTools
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicInteger

/** 左欄最上面的「★ 常用」分類。 */
const val FAVORITE_GROUP = "★ 常用"

fun normalizeName(s: String) = StationTools.normalize(s)

/**
 * 選擇車站（版型參考主人提供的圖，配色用自己的淺色青綠主題）：
 * 右上依序為定位、搜尋、確定；上方出發／抵達兩格與對調鈕（點哪一格就是在選哪一個，選中的格子高亮）；
 * 下方左欄縣市（最上面「★ 常用」，預設選它）、右欄該縣市車站（選中的站打勾、青綠色字）。
 * 任何車站長按或點星號可加入／移除常用；常用分類裡可長按把手拖曳排序。
 *
 * [single] 為 true 時（查詢車站看板）只選一個站，點了就回傳，不顯示出發／抵達兩格。
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun StationPicker(
    stations: List<Station>,
    favoriteIds: List<String>,
    origin: Station?,
    dest: Station?,
    startWithDest: Boolean,
    onConfirm: (Station?, Station?) -> Unit,
    onDismiss: () -> Unit,
    onToggleFavorite: (String) -> Unit,
    onReorderFavorites: (List<String>) -> Unit,
    single: Boolean = false,
    title: String = "選擇車站",
    onPickSingle: (Station) -> Unit = {},
) {
    var o by remember { mutableStateOf(origin) }
    var d by remember { mutableStateOf(dest) }
    var editingDest by remember { mutableStateOf(startWithDest) }
    var group by remember { mutableStateOf(FAVORITE_GROUP) }
    var searching by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var hint by remember { mutableStateOf<String?>(null) }
    val ctx = LocalContext.current
    val byId = remember(stations) { stations.associateBy { it.id } }
    val groups = remember(stations) { StationTools.byCounty(stations) }
    val current = if (single) null else if (editingDest) d else o

    fun pick(s: Station) {
        if (single) {
            onPickSingle(s)
            return
        }
        if (editingDest) d = s else {
            o = s
            editingDest = true // 選完出發自動換到抵達
        }
        group = StationTools.countyGroup(s.city).takeIf { group != FAVORITE_GROUP } ?: group
    }

    fun locate() {
        val loc = lastKnownLocation(ctx)
        if (loc == null) {
            hint = "暫時取不到位置，請確認定位已開啟後再試一次"
            return
        }
        val near = StationTools.nearest(stations, loc.latitude, loc.longitude, 1).firstOrNull()
        if (near == null) {
            hint = "找不到附近的車站"
            return
        }
        hint = "最近的車站：${near.first.name}（約 %.1f 公里）".format(near.second)
        group = StationTools.countyGroup(near.first.city)
        pick(near.first)
    }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) locate() else hint = "沒有定位權限，無法找最近的車站（可到系統設定開啟）"
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text(title, fontWeight = FontWeight.Bold) },
                    navigationIcon = { IconButton(onClick = onDismiss) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") } },
                    actions = {
                        IconButton(onClick = {
                            val granted = ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_COARSE_LOCATION) ==
                                PackageManager.PERMISSION_GRANTED
                            if (granted) locate() else permission.launch(Manifest.permission.ACCESS_COARSE_LOCATION)
                        }) { Icon(Icons.Filled.MyLocation, "找最近的車站") }
                        IconButton(onClick = { searching = !searching; query = "" }) { Icon(Icons.Filled.Search, "搜尋車站") }
                        if (!single) TextButton(onClick = { onConfirm(o, d) }) { Text("確定", color = MaterialTheme.colorScheme.onPrimary, fontSize = 17.sp) }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        titleContentColor = MaterialTheme.colorScheme.onPrimary,
                        navigationIconContentColor = MaterialTheme.colorScheme.onPrimary,
                        actionIconContentColor = MaterialTheme.colorScheme.onPrimary,
                    ),
                )
            },
            containerColor = MaterialTheme.colorScheme.background,
        ) { pad ->
            Column(Modifier.padding(pad).fillMaxSize()) {
                if (!single) {
                    Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.Bottom) {
                        PickCell("出發", o?.name, active = !editingDest, Modifier.weight(1f)) { editingDest = false }
                        IconButton(onClick = { val t = o; o = d; d = t }, modifier = Modifier.padding(bottom = 10.dp)) {
                            Icon(Icons.Filled.SwapHoriz, "對調出發與抵達", tint = MaterialTheme.colorScheme.secondary, modifier = Modifier.size(30.dp))
                        }
                        PickCell("抵達", d?.name, active = editingDest, Modifier.weight(1f)) { editingDest = true }
                    }
                }
                if (searching) {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        placeholder = { Text("輸入站名（可打部分字）或英文") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                    )
                }
                hint?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
                }
                if (searching && query.isNotBlank()) {
                    val results = StationTools.search(stations, query)
                    LazyColumn(Modifier.fillMaxSize()) {
                        if (results.isEmpty()) item { Text("找不到「$query」", modifier = Modifier.padding(16.dp)) }
                        items(results, key = { it.id }) { s ->
                            StationRow(s, selected = current?.id == s.id, favorite = s.id in favoriteIds, onClick = { pick(s) }, onToggleFavorite = { onToggleFavorite(s.id) }, subtitle = s.nameEn)
                        }
                    }
                } else {
                    Row(Modifier.fillMaxSize()) {
                        // 左欄：★ 常用 + 縣市
                        Column(Modifier.weight(0.42f).fillMaxHeight().verticalScroll(rememberScrollState())) {
                            (listOf(FAVORITE_GROUP) + groups.keys).forEach { g ->
                                val sel = g == group
                                val hasCurrent = current != null && (g == StationTools.countyGroup(current.city) || (g == FAVORITE_GROUP && current.id in favoriteIds))
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .background(if (sel) MaterialTheme.colorScheme.surface else Color.Transparent)
                                        .combinedClickable(onClick = { group = g })
                                        .padding(horizontal = 16.dp, vertical = 14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        g,
                                        fontSize = 18.sp,
                                        fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal,
                                        color = if (sel) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.weight(1f),
                                    )
                                    if (hasCurrent) Icon(Icons.Filled.Check, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.secondary)
                                }
                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                            }
                        }
                        // 右欄：該分類的車站
                        // 右欄底色跟著主題（深色模式不能寫死白底，審查 I9）
                        Box(Modifier.weight(0.58f).fillMaxHeight().background(MaterialTheme.colorScheme.surface)) {
                            if (group == FAVORITE_GROUP) {
                                FavoriteStationList(
                                    favoriteIds.mapNotNull { byId[it] },
                                    currentId = current?.id,
                                    onPick = ::pick,
                                    onToggleFavorite = onToggleFavorite,
                                    onReorder = onReorderFavorites,
                                )
                            } else {
                                LazyColumn(Modifier.fillMaxSize()) {
                                    items(groups[group].orEmpty(), key = { it.id }) { s ->
                                        StationRow(s, selected = current?.id == s.id, favorite = s.id in favoriteIds, onClick = { pick(s) }, onToggleFavorite = { onToggleFavorite(s.id) })
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PickCell(label: String, name: String?, active: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, color = MaterialTheme.colorScheme.secondary, style = MaterialTheme.typography.labelLarge)
        Spacer(Modifier.height(4.dp))
        Surface(
            onClick = onClick,
            shape = RoundedCornerShape(10.dp),
            color = MaterialTheme.colorScheme.surface,
            shadowElevation = if (active) 0.dp else 2.dp,
            modifier = Modifier
                .fillMaxWidth()
                .height(64.dp)
                .then(if (active) Modifier.border(2.dp, MaterialTheme.colorScheme.secondary, RoundedCornerShape(10.dp)) else Modifier),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Text(
                    name ?: "選擇",
                    fontSize = 26.sp,
                    fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                    color = if (active) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurface,
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun StationRow(
    s: Station,
    selected: Boolean,
    favorite: Boolean,
    onClick: () -> Unit,
    onToggleFavorite: () -> Unit,
    subtitle: String = "",
    trailing: @Composable () -> Unit = {},
) {
    Column {
        Row(
            Modifier
                .fillMaxWidth()
                .height(56.dp)
                .combinedClickable(onClick = onClick, onLongClick = onToggleFavorite)
                .padding(start = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    s.name,
                    fontSize = 18.sp,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                    color = if (selected) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurface,
                )
                if (subtitle.isNotBlank()) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (selected) Icon(Icons.Filled.Check, "已選", tint = MaterialTheme.colorScheme.secondary)
            IconButton(onClick = onToggleFavorite) {
                Icon(
                    if (favorite) Icons.Filled.Star else Icons.Outlined.StarBorder,
                    if (favorite) "從常用移除" else "加入常用",
                    tint = if (favorite) Color(0xFFB7791F) else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            trailing()
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
    }
}

/** 「★ 常用」分類：可長按右側把手拖曳排序。 */
@Composable
private fun FavoriteStationList(
    favorites: List<Station>,
    currentId: String?,
    onPick: (Station) -> Unit,
    onToggleFavorite: (String) -> Unit,
    onReorder: (List<String>) -> Unit,
) {
    val items = remember { mutableStateListOf<Station>() }
    var dragging by remember { mutableStateOf<String?>(null) }
    var offset by remember { mutableFloatStateOf(0f) }
    val rowPx = with(LocalDensity.current) { 57.dp.toPx() }
    LaunchedEffect(favorites) {
        if (dragging == null) {
            items.clear()
            items.addAll(favorites)
        }
    }
    if (items.isEmpty()) {
        Text("長按任何車站或點星號，就會加到常用。", modifier = Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        return
    }
    Column(Modifier.verticalScroll(rememberScrollState())) {
        items.forEach { s ->
            val isDragging = dragging == s.id
            Box(
                Modifier
                    .zIndex(if (isDragging) 1f else 0f)
                    .graphicsLayer { translationY = if (isDragging) offset else 0f }
                    .background(if (isDragging) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent),
            ) {
                StationRow(
                    s, selected = currentId == s.id, favorite = true,
                    onClick = { onPick(s) },
                    onToggleFavorite = { onToggleFavorite(s.id) },
                    trailing = {
                        Icon(
                            Icons.Filled.DragHandle,
                            "拖曳排序",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .size(44.dp)
                                .padding(10.dp)
                                .pointerInput(s.id) {
                                    detectDragGesturesAfterLongPress(
                                        onDragStart = { dragging = s.id; offset = 0f },
                                        onDrag = { change, amount ->
                                            change.consume()
                                            offset += amount.y
                                            val from = items.indexOfFirst { it.id == s.id }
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
                                            onReorder(items.map { it.id })
                                        },
                                        onDragCancel = { dragging = null; offset = 0f },
                                    )
                                },
                        )
                    },
                )
            }
        }
    }
}

/**
 * 取得目前位置（只用 coarse 權限）：先用各定位來源的最後已知位置，沒有就回 null（畫面顯示提示）。
 * 沒有權限或定位關閉時不會丟例外。
 */
@SuppressLint("MissingPermission")
fun lastKnownLocation(ctx: Context): Location? {
    if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) return null
    val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return null
    val providers = buildList {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) add(LocationManager.FUSED_PROVIDER)
        add(LocationManager.NETWORK_PROVIDER)
        add(LocationManager.GPS_PROVIDER)
        add(LocationManager.PASSIVE_PROVIDER)
    }
    return providers.mapNotNull { p -> runCatching { lm.getLastKnownLocation(p) }.getOrNull() }.maxByOrNull { it.time }
}

/**
 * 非同步取得手機大約位置（只用 ACCESS_COARSE_LOCATION，附帶約 3 秒逾時保護）。
 * 座標只在本機記憶體中傳遞與計算，絕不寫入 log 或上傳網路。
 */
@SuppressLint("MissingPermission")
suspend fun fetchCoarseLocation(
    ctx: Context,
    timeoutMs: Long = LocationOriginResolver.DEFAULT_TIMEOUT_MS,
): CoarseCoordinate? = withContext(Dispatchers.IO) {
    if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
        return@withContext null
    }
    // 若系統已有 5 分鐘內的快取粗略位置，直接回傳（0 等待、不阻塞首頁）
    val cached = lastKnownLocation(ctx)
    if (cached != null && kotlin.math.abs(System.currentTimeMillis() - cached.time) <= 5 * 60_000L) {
        return@withContext CoarseCoordinate(cached.latitude, cached.longitude)
    }
    val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return@withContext cached?.let {
        CoarseCoordinate(it.latitude, it.longitude)
    }
    val allProviders = runCatching { lm.allProviders.toSet() }.getOrDefault(emptySet())
    val activeProviders = buildList {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && LocationManager.FUSED_PROVIDER in allProviders) {
            add(LocationManager.FUSED_PROVIDER)
        }
        if (LocationManager.NETWORK_PROVIDER in allProviders && runCatching { lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER) }.getOrDefault(false)) {
            add(LocationManager.NETWORK_PROVIDER)
        }
        if (LocationManager.GPS_PROVIDER in allProviders && runCatching { lm.isProviderEnabled(LocationManager.GPS_PROVIDER) }.getOrDefault(false)) {
            add(LocationManager.GPS_PROVIDER)
        }
    }

    val fresh: Location? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && activeProviders.isNotEmpty()) {
        val result = CompletableDeferred<Location?>()
        val remaining = AtomicInteger(activeProviders.size)
        val signals = ArrayList<CancellationSignal>(activeProviders.size)
        for (provider in activeProviders) {
            val sig = CancellationSignal()
            signals += sig
            try {
                lm.getCurrentLocation(provider, sig, ctx.mainExecutor) { loc ->
                    if (loc != null) {
                        result.complete(loc)
                    } else if (remaining.decrementAndGet() == 0) {
                        result.complete(null)
                    }
                }
            } catch (_: Throwable) {
                if (remaining.decrementAndGet() == 0) result.complete(null)
            }
        }
        try {
            withTimeoutOrNull(timeoutMs) { result.await() }
        } finally {
            signals.forEach { runCatching { it.cancel() } }
        }
    } else {
        null
    }

    val loc = fresh ?: cached ?: lastKnownLocation(ctx)
    loc?.let { CoarseCoordinate(it.latitude, it.longitude) }
}

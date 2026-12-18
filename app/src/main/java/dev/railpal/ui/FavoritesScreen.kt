package dev.railpal.ui

import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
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
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import dev.railpal.data.db.FavoriteEntity

/** 拖曳時把第 [from] 個移到 [to]（純函式，畫面與測試共用）。 */
fun <T> List<T>.moved(from: Int, to: Int): List<T> {
    if (from !in indices || to !in indices || from == to) return this
    return toMutableList().apply { add(to, removeAt(from)) }
}

/** 我的最愛清單：點一下查詢、垃圾桶刪除、長按右側把手拖曳排序。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FavoritesScreen(vm: MainViewModel, modifier: Modifier = Modifier) {
    val favorites by vm.favorites.collectAsState()
    val items = remember { mutableStateListOf<FavoriteEntity>() }
    var dragging by remember { mutableStateOf<Long?>(null) }
    var offset by remember { mutableFloatStateOf(0f) }
    val rowPx = with(LocalDensity.current) { 72.dp.toPx() }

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
        if (items.isEmpty()) {
            Text(
                "還沒有最愛的路線。查詢後點結果頁右上角的愛心，就會加到這裡。",
                modifier = Modifier.padding(24.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else {
            Text(
                "長按右側把手可拖曳排序；首頁與 Widget 依這個順序顯示。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp),
            )
        }
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items.forEach { f ->
                val isDragging = dragging == f.id
                Surface(
                    onClick = { vm.searchRoute(f.originId, f.destId) },
                    shape = RoundedCornerShape(12.dp),
                    color = Color.White,
                    shadowElevation = if (isDragging) 8.dp else 2.dp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(64.dp)
                        .zIndex(if (isDragging) 1f else 0f)
                        .graphicsLayer { translationY = if (isDragging) offset else 0f },
                ) {
                    Row(Modifier.padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("${f.originName} → ${f.destName}", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                        IconButton(onClick = { vm.removeFavorite(f.id) }) { Icon(Icons.Outlined.Delete, "從我的最愛移除") }
                        Icon(
                            Icons.Filled.DragHandle,
                            "拖曳排序",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .size(48.dp)
                                .padding(12.dp)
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
                        Spacer(Modifier.width(4.dp))
                    }
                }
            }
        }
    }
}

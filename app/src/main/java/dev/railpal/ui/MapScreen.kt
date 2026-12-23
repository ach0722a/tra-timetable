package dev.railpal.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.railpal.domain.TrainStationStatus

/**
 * 即時地圖：用 TDX 車站座標畫出示意圖（不需要地圖金鑰），
 * 依 TrainLiveBoard 把每班列車標在目前車站，顏色代表誤點程度。可雙指縮放、拖曳。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MapScreen(state: UiState, vm: MainViewModel, modifier: Modifier = Modifier) {
    val stations = state.stations.filter { it.lat != null && it.lon != null }
    val byId = stations.associateBy { it.id }
    val trains = state.live?.usableTrains()?.values.orEmpty().filter { byId.containsKey(it.stationId) }
    val routeIds = setOfNotNull(state.result?.originId, state.result?.destId)
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    val tf = rememberTransformableState { z, pan, _ ->
        scale = (scale * z).coerceIn(1f, 8f)
        offset += pan
    }
    val grid = MaterialTheme.colorScheme.outlineVariant
    val stationColor = MaterialTheme.colorScheme.outline
    val routeColor = MaterialTheme.colorScheme.primary
    val onTime = RailColors.onTime
    val slight = RailColors.slightlyLate
    val late = RailColors.late

    Column(modifier) {
        TopAppBar(
            title = {
                Column {
                    Text("即時地圖", fontWeight = FontWeight.Bold)
                    Text(
                        "行駛中 ${trains.size} 班・誤點 ${trains.count { it.delayMinutes > 0 }} 班",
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
            navigationIcon = { IconButton(onClick = { vm.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") } },
            actions = { IconButton(onClick = vm::refreshLive) { Icon(Icons.Default.Refresh, "更新") } },
        )
        Row(Modifier.padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Legend(onTime, "準點")
            Legend(slight, "晚 1–5 分")
            Legend(late, "晚 6 分以上")
        }
        state.live?.error?.let { Text("即時資料：$it", color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 16.dp)) }
        if (stations.isEmpty()) {
            Text("車站座標尚未載入", Modifier.padding(24.dp))
            return
        }
        val minLat = stations.minOf { it.lat!! }
        val maxLat = stations.maxOf { it.lat!! }
        val minLon = stations.minOf { it.lon!! }
        val maxLon = stations.maxOf { it.lon!! }
        Box(
            Modifier.fillMaxSize().padding(8.dp).background(MaterialTheme.colorScheme.surfaceContainer)
                .transformable(tf),
        ) {
            Canvas(
                Modifier.fillMaxSize().graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    translationX = offset.x
                    translationY = offset.y
                },
            ) {
                val pad = 24f
                // 等比例投影（經度依緯度縮放）
                val latSpan = maxLat - minLat
                val lonSpan = (maxLon - minLon) * kotlin.math.cos(Math.toRadians((minLat + maxLat) / 2))
                val k = minOf((size.width - 2 * pad) / lonSpan, (size.height - 2 * pad) / latSpan).toFloat()
                val cx = (size.width - lonSpan.toFloat() * k) / 2
                val cy = (size.height - latSpan.toFloat() * k) / 2
                fun p(lat: Double, lon: Double) = Offset(
                    cx + ((lon - minLon) * kotlin.math.cos(Math.toRadians((minLat + maxLat) / 2))).toFloat() * k,
                    cy + (maxLat - lat).toFloat() * k,
                )
                stations.forEach { s ->
                    val inRoute = s.id in routeIds
                    drawCircle(if (inRoute) routeColor else stationColor, radius = if (inRoute) 7f / scale else 2.5f / scale, center = p(s.lat!!, s.lon!!))
                }
                trains.forEach { t ->
                    val s = byId[t.stationId]!!
                    val c = when {
                        t.delayMinutes <= 0 -> onTime
                        t.delayMinutes <= 5 -> slight
                        else -> late
                    }
                    val center = p(s.lat!!, s.lon!!) + if (t.status == TrainStationStatus.AT_STATION) Offset.Zero else Offset(5f / scale, -5f / scale)
                    drawCircle(Color.White, radius = 8f / scale, center = center)
                    drawCircle(c, radius = 6f / scale, center = center)
                }
                drawRect(grid, style = androidx.compose.ui.graphics.drawscope.Stroke(1f))
            }
        }
    }
}

@Composable
private fun Legend(c: Color, label: String) {
    Box(Modifier.size(12.dp).background(c, CircleShape))
    Text(" $label", style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(end = 12.dp))
}

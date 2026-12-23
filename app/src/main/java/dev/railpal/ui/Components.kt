package dev.railpal.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.railpal.domain.TrainClass
import dev.railpal.domain.TrainLive
import dev.railpal.domain.Trip
import dev.railpal.domain.LiveState
import dev.railpal.domain.normalizeTrainTypeName

/** 全 App 統一車種膠囊標籤（自強3000 採專屬靛紫色，一般自強採暖紅色，不換行）。 */
@Composable
fun TrainTypePill(
    trainClass: TrainClass,
    label: String = trainClass.label,
    faded: Boolean = false,
    fontSize: TextUnit = 12.sp,
    modifier: Modifier = Modifier,
) {
    val bg = if (faded) MaterialTheme.colorScheme.outline.copy(alpha = 0.22f) else RailColors.trainClass(trainClass)
    val fg = if (faded) MaterialTheme.colorScheme.outline else Color.White
    Text(
        text = label,
        color = fg,
        fontSize = fontSize,
        fontWeight = FontWeight.Bold,
        maxLines = 1,
        softWrap = false,
        modifier = modifier
            .background(bg, RoundedCornerShape(6.dp))
            .padding(horizontal = if (fontSize.value <= 11f) 5.dp else 6.dp, vertical = 1.dp),
    )
}

@Composable
fun TrainBadge(trip: Trip, modifier: Modifier = Modifier) {
    TrainBadge(typeName = trip.displayTypeName, trainNo = trip.trainNo, modifier = modifier)
}

@Composable
fun TrainBadge(typeName: String, trainNo: String, modifier: Modifier = Modifier) {
    val label = normalizeTrainTypeName(typeName)
    val cls = TrainClass.from(label)
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        TrainTypePill(trainClass = cls, label = label)
        Text(
            " $trainNo",
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            softWrap = false,
        )
    }
}

/**
 * 即時狀態小標籤（審查 I2）：有資料才寫「準點」或「晚 N 分」；沒有資料寫「尚無即時資料」（灰色），
 * 不再把「沒有資料」當成準點。[short] 用在窄欄位。
 */
@Composable
fun DelayChip(live: TrainLive?, modifier: Modifier = Modifier, short: Boolean = false) {
    val state = LiveState.of(live)
    val c = when (state) {
        LiveState.NoData -> MaterialTheme.colorScheme.outline
        is LiveState.Late -> RailColors.delay(state.minutes)
        LiveState.OnTime -> RailColors.delay(0)
    }
    Text(
        if (short) state.shortText else state.text,
        color = c,
        fontSize = 12.sp,
        fontWeight = if (state == LiveState.NoData) FontWeight.Normal else FontWeight.Bold,
        maxLines = 1,
        softWrap = false,
        modifier = modifier
            .background(c.copy(alpha = 0.12f), RoundedCornerShape(50))
            .padding(horizontal = 8.dp, vertical = 2.dp),
    )
}

@Composable
fun MockBanner(visible: Boolean, modifier: Modifier = Modifier) {
    if (!visible) return
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        shape = RoundedCornerShape(12.dp),
        modifier = modifier,
    ) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Outlined.Info, null, tint = MaterialTheme.colorScheme.onSecondaryContainer)
            Text(
                "目前為示範資料（站名真實、時刻為模擬）。到設定填入 TDX 金鑰即可使用正式時刻與即時誤點。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
            )
        }
    }
}

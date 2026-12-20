package dev.railpal.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.outlined.ConfirmationNumber
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.railpal.data.BookingLauncher
import dev.railpal.data.JourneyOption
import dev.railpal.domain.FareClass
import dev.railpal.domain.TimeParser
import dev.railpal.domain.TrainClass
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale

private enum class PickerFilter(val label: String) {
    ALL("全部"),
    RESERVED("對號列車"),
    EMU3000("自強3000"),
    LOCAL("區間車"),
}

internal fun formatBookingDateWithWeekday(date: LocalDate): String {
    val dow = date.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.TRADITIONAL_CHINESE)
    return "${date.monthValue}/${date.dayOfMonth}（$dow）"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CalendarTrainPickerScreen(
    state: UiState,
    vm: MainViewModel,
    modifier: Modifier = Modifier,
) {
    val target = state.pickingBooking
    val favTrains by vm.favoriteTrains.collectAsState()
    var filter by remember(target?.booking?.bookingCode) { mutableStateOf(PickerFilter.ALL) }
    val ctx = LocalContext.current

    Column(modifier) {
        TopAppBar(
            title = {
                Column {
                    Text("選擇搭乘車次", fontWeight = FontWeight.Bold)
                    if (target != null) {
                        val b = target.booking
                        Text(
                            "${formatBookingDateWithWeekday(b.rideDate)} ${b.origin.name} → ${b.dest.name}",
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                }
            },
            navigationIcon = {
                IconButton(onClick = { vm.back() }) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回")
                }
            },
            colors = TopAppBarDefaults.topAppBarColors(
                containerColor = MaterialTheme.colorScheme.primary,
                titleContentColor = MaterialTheme.colorScheme.onPrimary,
                navigationIconContentColor = MaterialTheme.colorScheme.onPrimary,
            ),
        )

        if (target == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("找不到對應的行事曆訂票紀錄", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            return
        }

        val booking = target.booking
        val favNos = remember(favTrains, booking.origin.id, booking.dest.id) {
            favTrains
                .filter { it.originId == booking.origin.id && it.destId == booking.dest.id }
                .map { it.trainNo }
                .toSet()
        }
        val filtered = remember(state.pickingBookingOptions, filter) {
            state.pickingBookingOptions.filter { opt ->
                val trip = opt.journey.legs.first().trip
                when (filter) {
                    PickerFilter.ALL -> true
                    PickerFilter.RESERVED -> trip.fareClass != FareClass.LOCAL
                    PickerFilter.EMU3000 -> trip.trainClass == TrainClass.TZE_CHIANG_3000
                    PickerFilter.LOCAL -> trip.fareClass == FareClass.LOCAL
                }
            }
        }

        // 訂票資訊摘要列 + 快速「查訂票紀錄」按鈕
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            shadowElevation = 1.dp,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(
                        Icons.Outlined.ConfirmationNumber,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        "訂票代碼 ${booking.bookingCode}",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f),
                    )
                    if (booking.unpaid) {
                        Text(
                            "記得付款",
                            color = RailColors.unpaidText,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .background(RailColors.unpaidBg, RoundedCornerShape(999.dp))
                                .padding(horizontal = 8.dp, vertical = 2.dp),
                        )
                    }
                    OutlinedButton(
                        onClick = { BookingLauncher.openBookingRecord(ctx, booking.bookingCode) },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        modifier = Modifier.height(34.dp),
                    ) {
                        Icon(Icons.AutoMirrored.Filled.OpenInNew, null, Modifier.size(14.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("查訂票紀錄", fontSize = 12.sp)
                    }
                }
                Text(
                    "點選您預訂的班次，將自動綁定此訂票代碼並同步到首頁、Widget 與當日上車偵測。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    PickerFilter.entries.forEach { f ->
                        FilterChip(
                            selected = filter == f,
                            onClick = { filter = f },
                            label = { Text(f.label) },
                        )
                    }
                }
            }
        }

        if (state.pickingBookingLoading) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        } else if (filtered.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                Text(
                    "該日期目前沒有符合條件的直達班次，請切換篩選條件或稍後更新時刻表。",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            LazyColumn(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                items(filtered, key = { it.journey.key }) { opt ->
                    val leg = opt.journey.legs.first()
                    val isSelected = target.trainNo == leg.trip.trainNo
                    val isFav = leg.trip.trainNo in favNos
                    PickerTrainRow(
                        option = opt,
                        isSelected = isSelected,
                        isFavorite = isFav,
                        onClick = { vm.selectTrainForBooking(booking.bookingCode, opt) },
                    )
                }
            }
        }
    }
}

@Composable
private fun PickerTrainRow(
    option: JourneyOption,
    isSelected: Boolean,
    isFavorite: Boolean,
    onClick: () -> Unit,
) {
    val leg = option.journey.legs.first()
    val trip = leg.trip
    val durMin = option.journey.duration
    val durText = if (durMin >= 60) "${durMin / 60}時${durMin % 60}分" else "${durMin}分"

    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        color = if (isSelected) MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f) else MaterialTheme.colorScheme.surfaceContainerLow,
        border = if (isSelected) BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary) else null,
        shadowElevation = 1.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.width(86.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                TrainTypePill(trainClass = trip.trainClass, label = trip.displayTypeName)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (isFavorite) {
                        Text(
                            "★ ",
                            color = MaterialTheme.colorScheme.secondary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    Text(
                        trip.trainNo,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                    )
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    "${TimeParser.format(option.journey.departure)} → ${TimeParser.format(option.journey.arrival)}",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
                Text(
                    durText + if (isFavorite) " · 最愛車次" else "",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                option.fare?.let { fare ->
                    Text(
                        "$$fare",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                if (isSelected) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        Icon(
                            Icons.Filled.CheckCircle,
                            contentDescription = "目前選擇",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            "已選",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }
        }
    }
}

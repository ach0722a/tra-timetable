package dev.railpal.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.railpal.data.TraRepository
import dev.railpal.data.db.TripRecordEntity
import dev.railpal.domain.TimeParser
import dev.railpal.domain.TripGroup
import dev.railpal.domain.TripPeriod
import dev.railpal.domain.TripSource
import dev.railpal.domain.TripSummary
import dev.railpal.domain.delayText
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TripHistoryScreen(vm: MainViewModel, trips: TripHistoryViewModel, modifier: Modifier = Modifier) {
    val st by trips.state.collectAsState()
    var menu by remember { mutableStateOf(false) }
    var recap by remember { mutableStateOf(false) }
    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        uri?.let { trips.export(it) }
    }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { trips.import(it) }
    }
    LaunchedEffect(Unit) { trips.opened() }

    Column(modifier) {
        TopAppBar(
            title = { Text("搭車紀錄") },
            navigationIcon = { IconButton(onClick = { vm.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") } },
            actions = {
                IconButton(onClick = trips::startAdd) { Icon(Icons.Filled.Add, "手動新增") }
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, "更多") }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(
                            text = { Text("匯出備份") },
                            enabled = !st.empty,
                            onClick = {
                                menu = false
                                exporter.launch("台鐵搭車紀錄_${TraRepository.now().toLocalDate()}.json")
                            },
                        )
                        DropdownMenuItem(
                            text = { Text("匯入備份") },
                            onClick = {
                                menu = false
                                importer.launch(arrayOf("application/json", "text/*", "application/octet-stream"))
                            },
                        )
                    }
                }
            },
        )
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp, 4.dp, 16.dp, 32.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            items(st.pending, key = { "q${it.id}" }) { PendingCard(it, trips) }
            item(key = "period") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TripPeriod.entries.forEach { p ->
                        FilterChip(selected = st.period == p, onClick = { trips.setPeriod(p) }, label = { Text(p.label) })
                    }
                }
            }
            if (st.groups.isEmpty()) {
                item(key = "empty") { EmptyTrips(st.period, anyRecord = !st.empty, onAdd = trips::startAdd) }
            } else {
                item(key = "summary") { SummaryCard(st.summary, onRecap = { recap = true }) }
                items(st.groups, key = { "t${it.legs.first().id}" }) { TripCard(it, onEdit = trips::edit) }
            }
        }
    }
    if (recap) TripRecapDialog(st.period, st.today, st.summary) { recap = false }
}

@Composable
private fun EmptyTrips(period: TripPeriod, anyRecord: Boolean, onAdd: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(vertical = 40.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            if (anyRecord && period != TripPeriod.ALL) "${period.label}還沒有搭車紀錄" else "還沒有搭車紀錄",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
        )
        Text(
            "上車時點「我在這班車上」，到站後就會自動記一筆；行事曆裡已付款的車票，過了抵達時間也會記。",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedButton(onClick = onAdd) { Text("手動新增") }
    }
}

@Composable
private fun SummaryCard(s: TripSummary, onRecap: () -> Unit) {
    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row {
                Stat("搭了", "${s.tripCount} 趟", Modifier.weight(0.8f))
                Stat("搭車時間", TimeParser.duration(s.rideMinutes), Modifier.weight(1.2f))
                Stat("總誤點", if (s.delayKnownLegs == 0) "沒有資料" else TimeParser.duration(s.delayMinutes), Modifier.weight(1f))
            }
            HorizontalDivider()
            s.topTrain?.let { SummaryLine("最常搭", it.label, "${it.count} 次") }
            SummaryLine(
                "最常誤點",
                s.topDelayed?.label ?: if (s.delayKnownLegs == 0) "沒有資料" else "都準點",
                s.topDelayed?.let { "晚 ${it.count} 次，平均 ${it.delayMinutes / it.count} 分" },
            )
            if (s.canRecap) {
                Button(onClick = onRecap, modifier = Modifier.fillMaxWidth()) { Text("做成回顧圖") }
            } else {
                Text(
                    "再多搭幾趟就能看回顧",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun Stat(label: String, value: String, modifier: Modifier) {
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun SummaryLine(label: String, value: String, note: String?) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
        note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

private fun shortDate(d: LocalDate, today: LocalDate): String =
    (if (d.year != today.year) "${d.year}/" else "") + d.format(MainViewModel.dateFmt)

@Composable
private fun TripCard(g: TripGroup, onEdit: (TripRecordEntity) -> Unit) {
    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(vertical = 8.dp)) {
            Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    shortDate(g.date, TraRepository.now().toLocalDate()),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    g.route + if (g.legs.size > 1) "（轉乘）" else "",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                )
            }
            g.legs.forEach { leg -> LegRow(leg, showStations = g.legs.size > 1) { onEdit(leg) } }
        }
    }
}

@Composable
private fun LegRow(r: TripRecordEntity, showStations: Boolean, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClickLabel = "修改", onClick = onClick).padding(horizontal = 16.dp, vertical = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TrainBadge(r.displayType, r.trainNo)
            Text(
                "${TimeParser.format(r.departMin)} → ${TimeParser.format(r.arriveMin)}",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
            r.delayMin?.let { Text(delayText(it), style = MaterialTheme.typography.bodyMedium, color = RailColors.delay(it), fontWeight = FontWeight.Bold) }
        }
        val notes = listOfNotNull(
            "${r.originName} → ${r.destName}".takeIf { showStations },
            r.seat?.let { "座位 $it" },
            r.sourceType.label.takeIf { r.sourceType != TripSource.RIDING },
        )
        if (notes.isNotEmpty()) {
            Text(notes.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun PendingCard(r: TripRecordEntity, trips: TripHistoryViewModel) {
    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(pendingTitle(r), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(pendingText(r), style = MaterialTheme.typography.bodyMedium)
            PendingActions(r, trips)
        }
    }
}

private fun pendingTitle(r: TripRecordEntity): String =
    if (r.sourceType == TripSource.TICKET) "有搭這班嗎？" else "有搭完嗎？"

private fun pendingText(r: TripRecordEntity): String =
    "${shortDate(r.localDate, TraRepository.now().toLocalDate())} ${r.displayType} ${r.trainNo} 次，" +
        "${r.originName} → ${r.destName}。" +
        if (r.sourceType == TripSource.TICKET) "這是依車票記下的，回答「有搭」才會算進紀錄。"
        else "還沒看到到站就結束了，回答後才會列入紀錄。"

@Composable
private fun PendingActions(r: TripRecordEntity, trips: TripHistoryViewModel) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        TextButton(onClick = { trips.delete(r) }) { Text("沒搭") }
        if (r.sourceType == TripSource.TICKET) {
            TextButton(onClick = { trips.confirmDone(r) }) { Text("有搭") }
        } else {
            TextButton(onClick = { trips.edit(r) }) { Text("提早下車") }
            TextButton(onClick = { trips.confirmDone(r) }) { Text("有搭完") }
        }
    }
}

/** 全 App 共用：剛按結束搭乘時的詢問，以及新增／修改畫面。 */
@Composable
fun TripDialogs(vm: MainViewModel, trips: TripHistoryViewModel) {
    val ask by trips.ask.collectAsState()
    val editing by trips.editing.collectAsState()
    ask?.let { r ->
        AlertDialog(
            onDismissRequest = trips::dismissAsk,
            title = { Text(pendingTitle(r)) },
            text = { Text(pendingText(r)) },
            confirmButton = { PendingActions(r, trips) },
        )
    }
    editing?.let { TripEditDialog(it, vm, trips) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TripEditDialog(initial: TripRecordEntity, vm: MainViewModel, trips: TripHistoryViewModel) {
    val ui by vm.state.collectAsState()
    val favStations by vm.favoriteStations.collectAsState()
    var r by remember(initial.id) { mutableStateOf(initial) }
    var delayInput by remember(initial.id) { mutableStateOf(initial.delayMin?.toString().orEmpty()) }
    var seat by remember(initial.id) { mutableStateOf(initial.seat.orEmpty()) }
    var picker by remember { mutableStateOf<String?>(null) }
    var hint by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val saveError by trips.saveError.collectAsState()

    // 日期、車次、起訖站改了就自動帶入表定時刻（查手機上的時刻表）
    val key = listOf(r.date, r.trainNo, r.originId, r.destId)
    LaunchedEffect(key) {
        if (key == listOf(initial.date, initial.trainNo, initial.originId, initial.destId)) return@LaunchedEffect
        if (r.trainNo.isBlank() || r.originId.isBlank() || r.destId.isBlank()) return@LaunchedEffect
        delay(300)
        val found = trips.lookup(r.localDate, r.trainNo, r.originId, r.destId)
        if (found != null) {
            r = r.copy(typeName = found.typeName, departMin = found.departMin, arriveMin = found.arriveMin)
            hint = "已帶入 ${found.typeName} ${r.trainNo} 次的表定時刻"
        } else {
            hint = "時刻表裡找不到這班車停這兩站，請自己填時間"
        }
    }

    fun save() {
        val d = delayInput.trim()
        error = when {
            r.trainNo.isBlank() -> "請填車次"
            r.originName.isBlank() || r.destName.isBlank() -> "請選起訖站"
            r.originName == r.destName -> "起訖站不能相同"
            r.departMin < 0 || r.arriveMin < 0 -> "請填發車和抵達時間"
            r.departMin % 1440 == r.arriveMin % 1440 -> "發車和抵達時間不能相同"
            else -> null
        }
        if (error != null) return
        val dep = r.departMin % 1440
        val arr = (r.arriveMin % 1440).let { if (it <= dep) it + 1440 else it }
        trips.save(
            r.copy(
                typeName = r.typeName.ifBlank { "列車" },
                departMin = dep, arriveMin = arr,
                delayMin = d.toIntOrNull(), seat = seat.trim().ifEmpty { null },
            ),
        )
    }

    Dialog(onDismissRequest = trips::closeEditor, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = { Text(if (initial.id == 0L) "新增搭車紀錄" else "修改搭車紀錄") },
                    navigationIcon = {
                        IconButton(onClick = trips::closeEditor) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") }
                    },
                    actions = {
                        if (initial.id != 0L) IconButton(onClick = { trips.delete(initial) }) { Icon(Icons.Outlined.Delete, "刪除") }
                        TextButton(onClick = ::save) { Text("儲存") }
                    },
                )
            },
        ) { pad ->
            Column(
                Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (initial.isPending) Text("把抵達站改成你下車的站，再按儲存。", style = MaterialTheme.typography.bodyMedium)
                FieldButton("日期", r.localDate.format(MainViewModel.dateTimeFmt)) { picker = "date" }
                OutlinedTextField(
                    value = r.trainNo,
                    onValueChange = { v -> r = r.copy(trainNo = v.filter { it in '0'..'9' }.take(5)) },
                    label = { Text("車次") },
                    supportingText = r.typeName.takeIf { it.isNotBlank() }?.let { t -> { Text(t) } },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )
                FieldButton(
                    "起訖站",
                    if (r.originName.isBlank() && r.destName.isBlank()) "選擇車站" else "${r.originName.ifBlank { "？" }} → ${r.destName.ifBlank { "？" }}",
                ) { picker = "station" }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FieldButton("表定發車", timeOrBlank(r.departMin), Modifier.weight(1f)) { picker = "dep" }
                    FieldButton("表定抵達", timeOrBlank(r.arriveMin), Modifier.weight(1f)) { picker = "arr" }
                }
                hint?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary) }
                OutlinedTextField(
                    value = delayInput,
                    onValueChange = { v -> delayInput = v.filter { it in '0'..'9' }.take(3) },
                    label = { Text("誤點幾分鐘（不知道就留空，準點填 0）") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = seat,
                    onValueChange = { seat = it.take(40) },
                    label = { Text("座位（可不填）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                (error ?: saveError)?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                Button(onClick = ::save, modifier = Modifier.fillMaxWidth()) { Text("儲存") }
            }
        }
    }

    when (picker) {
        "date" -> {
            val dp = rememberDatePickerState(
                initialSelectedDateMillis = r.localDate.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
            )
            DatePickerDialog(
                onDismissRequest = { picker = null },
                confirmButton = {
                    TextButton(onClick = {
                        dp.selectedDateMillis?.let {
                            r = r.copy(date = Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate().toString())
                        }
                        picker = null
                    }) { Text("確定") }
                },
                dismissButton = { TextButton(onClick = { picker = null }) { Text("取消") } },
            ) { DatePicker(dp) }
        }
        "station" -> StationPicker(
            stations = ui.stations,
            favoriteIds = favStations.map { it.stationId },
            origin = ui.stations.firstOrNull { it.id == r.originId },
            dest = ui.stations.firstOrNull { it.id == r.destId },
            startWithDest = initial.isPending,
            onConfirm = { o, d ->
                r = r.copy(
                    originId = o?.id ?: r.originId, originName = o?.name ?: r.originName,
                    destId = d?.id ?: r.destId, destName = d?.name ?: r.destName,
                )
                picker = null
            },
            onDismiss = { picker = null },
            onToggleFavorite = vm::toggleFavoriteStation,
            onReorderFavorites = vm::reorderFavoriteStations,
        )
        "dep", "arr" -> {
            val dep = picker == "dep"
            val init = (if (dep) r.departMin else r.arriveMin).takeIf { it >= 0 } ?: 480
            val tp = rememberTimePickerState((init / 60) % 24, init % 60, is24Hour = true)
            AlertDialog(
                onDismissRequest = { picker = null },
                title = { Text(if (dep) "表定發車" else "表定抵達") },
                text = { TimePicker(tp) },
                confirmButton = {
                    TextButton(onClick = {
                        val m = tp.hour * 60 + tp.minute
                        r = if (dep) r.copy(departMin = m) else r.copy(arriveMin = m)
                        picker = null
                    }) { Text("確定") }
                },
                dismissButton = { TextButton(onClick = { picker = null }) { Text("取消") } },
            )
        }
    }
}

private fun timeOrBlank(min: Int): String = if (min < 0) "--:--" else TimeParser.format(min)

@Composable
private fun FieldButton(label: String, value: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedButton(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
            Text(value, style = MaterialTheme.typography.titleMedium)
        }
    }
}

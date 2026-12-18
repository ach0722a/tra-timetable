package dev.railpal.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import dev.railpal.data.ThemeMode
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import dev.railpal.data.TraRepository
import java.time.Instant
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(state: UiState, vm: MainViewModel, modifier: Modifier = Modifier) {
    val settings by vm.settings.collectAsState()
    val lastSync by vm.lastSync.collectAsState()
    var id by remember { mutableStateOf("") }
    var secret by remember { mutableStateOf("") }

    Column(modifier) {
        TopAppBar(
            title = { Text("設定") },
            navigationIcon = { IconButton(onClick = { vm.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") } },
        )
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            ElevatedCard {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("TDX API 金鑰", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "目前使用：${state.keySource}。" + when {
                            vm.repo.hasBuiltInKey -> "此 APK 建置時已從 local.properties 注入金鑰；在這裡輸入會優先使用（加密存放於 Android Keystore）。"
                            else -> "此 APK 不含內建金鑰。在這裡輸入 Client ID / Secret 後加密存放於 Android Keystore；申請方式見 docs/TDX-setup.md。"
                        },
                        style = MaterialTheme.typography.bodySmall,
                    )
                    OutlinedTextField(
                        value = id, onValueChange = { id = it }, label = { Text("Client ID") },
                        singleLine = true, modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = secret, onValueChange = { secret = it }, label = { Text("Client Secret") },
                        singleLine = true, visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { vm.saveCredentials(id, secret); id = ""; secret = "" }) { Text("儲存") }
                        OutlinedButton(onClick = vm::clearCredentials) { Text("刪除設定頁金鑰") }
                    }
                    Text(
                        "金鑰只會傳給 TDX 官方授權伺服器，不會寫入記錄檔或錯誤訊息。",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            ElevatedCard {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("主題", style = MaterialTheme.typography.titleMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ThemeMode.entries.forEach { m ->
                            FilterChip(selected = settings.theme == m, onClick = { vm.setTheme(m) }, label = { Text(m.label) })
                        }
                    }
                    Text("預設固定淺色，手機開深色模式也不會變。", style = MaterialTheme.typography.bodySmall)
                }
            }
            ElevatedCard {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("資料", style = MaterialTheme.typography.titleMedium)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("使用示範資料")
                            Text("即使有金鑰也改用離線示範時刻", style = MaterialTheme.typography.bodySmall)
                        }
                        Switch(checked = settings.forceMock, onCheckedChange = vm::setForceMock)
                    }
                    Text("目前來源：${if (!state.sourceReady) "載入中…" else if (state.mock) "示範資料" else "TDX"}", style = MaterialTheme.typography.bodySmall)
                    Text(
                        "最近一次時刻表更新：" + (lastSync?.let {
                            ZonedDateTime.ofInstant(Instant.ofEpochMilli(it.fetchedAt), TraRepository.zone)
                                .format(DateTimeFormatter.ofPattern("M/d HH:mm")) + "（${it.date}，${it.tripCount} 班）"
                        } ?: "尚未更新"),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Text("每天會在背景自動更新今天與明天的時刻表，離線也能查詢。", style = MaterialTheme.typography.bodySmall)
                    OutlinedButton(onClick = vm::syncNow) { Text("立即更新時刻表") }
                }
            }
            ElevatedCard {
                Column(Modifier.padding(16.dp)) {
                    Text("最短轉乘時間：${settings.minTransfer} 分", style = MaterialTheme.typography.titleMedium)
                    Text("臺北、臺中、高雄等大站固定至少 7 分。", style = MaterialTheme.typography.bodySmall)
                    Slider(
                        value = settings.minTransfer.toFloat(),
                        onValueChange = { vm.setMinTransfer(it.toInt()) },
                        valueRange = 2f..15f,
                        steps = 12,
                    )
                }
            }
            ElevatedCard {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("桌面 Widget", style = MaterialTheme.typography.titleMedium)
                    Text("顯示常用路線接下來 3 班與誤點，每 15 分鐘更新，也可按 Widget 右上角立即更新。", style = MaterialTheme.typography.bodySmall)
                    val ctx = androidx.compose.ui.platform.LocalContext.current
                    OutlinedButton(onClick = {
                        val mgr = android.appwidget.AppWidgetManager.getInstance(ctx)
                        val provider = android.content.ComponentName(ctx, dev.railpal.widget.RouteWidgetReceiver::class.java)
                        if (mgr.isRequestPinAppWidgetSupported) mgr.requestPinAppWidget(provider, null, null)
                    }) { Text("加到主畫面") }
                }
            }
            ElevatedCard {
                Column(Modifier.padding(16.dp)) {
                    Text("關於", style = MaterialTheme.typography.titleMedium)
                    Text("自用版：無廣告、無付費功能、無追蹤或分析 SDK。訂票請使用官方台鐵e訂通或臺鐵官網。", style = MaterialTheme.typography.bodySmall)
                    Spacer(Modifier.height(4.dp))
                    Text("資料來源：交通部 TDX 運輸資料流通服務平臺。", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

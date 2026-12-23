package dev.railpal.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.windowsizeclass.ExperimentalMaterial3WindowSizeClassApi
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.material3.windowsizeclass.calculateWindowSizeClass
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.railpal.domain.LocationOriginResolver
import dev.railpal.domain.LocationPermissionAction
import dev.railpal.domain.TimeParser
import dev.railpal.riding.RidingNotifications
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val vm: MainViewModel by viewModels()

    private val requestCoarseLocation = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            vm.applyColdStartLocation { fetchCoarseLocation(applicationContext) }
        }
    }

    @OptIn(ExperimentalMaterial3WindowSizeClassApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val openedForRoute = handleIntent(intent)
        if (!openedForRoute && vm.claimColdStartLocation()) {
            lifecycleScope.launch {
                val granted = ContextCompat.checkSelfPermission(
                    this@MainActivity,
                    Manifest.permission.ACCESS_COARSE_LOCATION,
                ) == PackageManager.PERMISSION_GRANTED
                val alreadyAsked = vm.hasAskedLocationPermission()
                when (LocationOriginResolver.decidePermissionAction(granted, alreadyAsked)) {
                    LocationPermissionAction.FETCH_NOW ->
                        vm.applyColdStartLocation { fetchCoarseLocation(applicationContext) }
                    LocationPermissionAction.REQUEST_ONCE -> {
                        vm.markLocationPermissionAsked()
                        requestCoarseLocation.launch(Manifest.permission.ACCESS_COARSE_LOCATION)
                    }
                    LocationPermissionAction.SKIP -> Unit
                }
            }
        }
        // 只有 App 在前景時才更新即時資料
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) = vm.setForeground(true)
            override fun onStop(owner: LifecycleOwner) = vm.setForeground(false)
        })
        setContent {
            val settings by vm.settings.collectAsState()
            // 狀態列圖示顏色跟著 App 的主題，而不是手機設定（審查小問題 2：App 深色、手機淺色時圖示變黑看不到）
            val dark = useDarkTheme(settings.theme, androidx.compose.foundation.isSystemInDarkTheme())
            androidx.compose.runtime.LaunchedEffect(dark) {
                val transparent = android.graphics.Color.TRANSPARENT
                val style = if (dark) androidx.activity.SystemBarStyle.dark(transparent)
                else androidx.activity.SystemBarStyle.light(transparent, transparent)
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
            }
            RailPalTheme(settings.theme) {
                val size = calculateWindowSizeClass(this)
                val twoPane = size.widthSizeClass != WindowWidthSizeClass.Compact
                App(vm, twoPane)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?): Boolean {
        if (intent == null) return false
        var handled = false
        val openChange = intent.getBooleanExtra(EXTRA_OPEN_CHANGE_ALIGHTING, false)
        val ridingTrain = intent.getStringExtra(EXTRA_OPEN_RIDING_TRAIN)
        if (!ridingTrain.isNullOrBlank()) {
            intent.removeExtra(EXTRA_OPEN_RIDING_TRAIN)
            vm.openRidingTrain(ridingTrain, twoPane = false)
            handled = true
        }
        if (openChange) {
            intent.removeExtra(EXTRA_OPEN_CHANGE_ALIGHTING)
            vm.openChangeAlightingDialog()
            handled = true
        }
        if (intent.getBooleanExtra(EXTRA_OPEN_TRIPS, false)) {
            intent.removeExtra(EXTRA_OPEN_TRIPS)
            vm.openTrips()
            handled = true
        }
        val bookingTrain = intent.getStringExtra(EXTRA_OPEN_BOOKING_TRAIN)
        if (!bookingTrain.isNullOrBlank()) {
            val bo = intent.getStringExtra(EXTRA_OPEN_BOOKING_ORIGIN)
            val bd = intent.getStringExtra(EXTRA_OPEN_BOOKING_DEST)
            val bDate = intent.getStringExtra(EXTRA_OPEN_BOOKING_DATE)
            intent.removeExtra(EXTRA_OPEN_BOOKING_TRAIN)
            intent.removeExtra(EXTRA_OPEN_BOOKING_ORIGIN)
            intent.removeExtra(EXTRA_OPEN_BOOKING_DEST)
            intent.removeExtra(EXTRA_OPEN_BOOKING_DATE)
            vm.openBookingTrainFromWidget(bookingTrain, bo, bd, bDate, twoPane = false)
            handled = true
        }
        val o = intent.getStringExtra(EXTRA_ORIGIN)
        val d = intent.getStringExtra(EXTRA_DEST)
        if (o != null && d != null) {
            intent.removeExtra(EXTRA_ORIGIN)
            vm.markUserEditedStations()
            vm.searchRoute(o, d)
            handled = true
        }
        return handled
    }

    companion object {
        const val EXTRA_ORIGIN = "origin"
        const val EXTRA_DEST = "dest"
        const val EXTRA_OPEN_RIDING_TRAIN = "open_riding_train"
        const val EXTRA_OPEN_CHANGE_ALIGHTING = "open_change_alighting"
        const val EXTRA_OPEN_TRIPS = "open_trips"
        const val EXTRA_OPEN_BOOKING_TRAIN = "open_booking_train"
        const val EXTRA_OPEN_BOOKING_ORIGIN = "open_booking_origin"
        const val EXTRA_OPEN_BOOKING_DEST = "open_booking_dest"
        const val EXTRA_OPEN_BOOKING_DATE = "open_booking_date"
    }
}

/**
 * 要求 Android 13+ 通知權限後執行動作（供各畫面「我在這班車上」共用；即使未授權或舊版系統仍可啟動追蹤）。
 */
@Composable
fun rememberStartRidingLauncher(onReady: () -> Unit): () -> Unit {
    val ctx = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        onReady()
    }
    return {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !RidingNotifications.hasNotificationPermission(ctx)) {
            launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            onReady()
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun App(vm: MainViewModel, twoPane: Boolean, trips: TripHistoryViewModel = viewModel()) {
    val state by vm.state.collectAsState()
    val history by vm.history.collectAsState()
    val showChangeAlighting by vm.showChangeAlighting.collectAsState()
    val ridingProgress by vm.ridingProgress.collectAsState()
    val snackbar = remember { SnackbarHostState() }

    LaunchedEffect(state.message) {
        state.message?.let {
            snackbar.showSnackbar(it)
            vm.consumeMessage()
        }
    }
    val tripMessage by trips.message.collectAsState()
    val tripUndo by trips.undoDelete.collectAsState()
    LaunchedEffect(tripMessage) {
        tripMessage?.let {
            snackbar.showSnackbar(it)
            trips.message.value = null
        }
    }
    LaunchedEffect(tripUndo) {
        tripUndo?.let { id ->
            val result = snackbar.showSnackbar("已刪除這筆搭車紀錄", actionLabel = "復原", duration = SnackbarDuration.Long)
            if (result == SnackbarResult.ActionPerformed) trips.undo(id)
            trips.undoDelete.value = null
        }
    }
    LaunchedEffect(state.undoHideKey) {
        state.undoHideKey?.let { key ->
            val result = snackbar.showSnackbar(
                message = "已隱藏這張票",
                actionLabel = "復原",
                duration = SnackbarDuration.Short,
            )
            vm.consumeUndoHide()
            if (result == SnackbarResult.ActionPerformed) vm.undoHidePaidTicket(key)
        }
    }
    BackHandler(enabled = state.stack.size > 1 || (twoPane && state.selected != null)) { vm.back() }

    Scaffold(snackbarHost = { SnackbarHost(snackbar) }, contentWindowInsets = WindowInsets(0)) { pad ->
        Surface(Modifier.fillMaxSize().padding(pad).navigationBarsPadding(), color = MaterialTheme.colorScheme.background) {
            when {
                state.screen == Screen.SETTINGS -> SettingsScreen(state, vm, Modifier.fillMaxSize())
                state.screen == Screen.TRIPS -> TripHistoryScreen(vm, trips, Modifier.fillMaxSize())
                state.screen == Screen.FAVORITES -> FavoritesScreen(vm, twoPane, Modifier.fillMaxSize())
                state.screen == Screen.MAP -> MapScreen(state, vm, Modifier.fillMaxSize())
                state.screen == Screen.CALENDAR_PICKER -> CalendarTrainPickerScreen(state, vm, Modifier.fillMaxSize())
                twoPane -> Row(Modifier.fillMaxSize()) {
                    Box(Modifier.weight(0.52f).fillMaxHeight()) {
                        when (state.screen) {
                            Screen.BOARD -> BoardScreen(state, vm, twoPane = true, modifier = Modifier.fillMaxSize())
                            Screen.RESULTS, Screen.DETAIL ->
                                if (state.result != null) ResultsScreen(state, history, vm, twoPane = true, modifier = Modifier.fillMaxSize())
                                else HomeScreen(state, history, vm, twoPane = true, modifier = Modifier.fillMaxSize())
                            else -> HomeScreen(state, history, vm, twoPane = true, modifier = Modifier.fillMaxSize())
                        }
                    }
                    VerticalDivider(Modifier.width(1.dp))
                    Box(Modifier.weight(0.48f).fillMaxHeight()) {
                        DetailScreen(state.selected, state, vm, showBack = false, modifier = Modifier.fillMaxSize())
                    }
                }
                state.screen == Screen.DETAIL -> DetailScreen(state.selected, state, vm, showBack = true, modifier = Modifier.fillMaxSize())
                state.screen == Screen.BOARD -> BoardScreen(state, vm, twoPane = false, modifier = Modifier.fillMaxSize())
                state.screen == Screen.RESULTS && state.result != null -> ResultsScreen(state, history, vm, twoPane = false, modifier = Modifier.fillMaxSize())
                else -> HomeScreen(state, history, vm, twoPane = false, modifier = Modifier.fillMaxSize())
            }
        }
    }

    TripDialogs(vm, trips)

    if (showChangeAlighting) {
        val progress = ridingProgress
        val options = progress?.remainingAlightingOptions.orEmpty()
        ModalBottomSheet(onDismissRequest = vm::dismissChangeAlightingDialog) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = if (progress != null) "改下車站（${progress.displayTypeName} ${progress.session.trainNo} 次）" else "改下車站",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = "選取新的下車站後，會立刻重算剩餘站數與預計抵達時間並同步更新通知。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (options.isEmpty()) {
                    Text(
                        "目前沒有可切換的剩餘停靠站。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 12.dp),
                    )
                } else {
                    LazyColumn(modifier = Modifier.fillMaxWidth().height(320.dp)) {
                        items(options, key = { it.stationId }) { stop ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { vm.changeAlightingStation(stop.stationId) }
                                    .padding(vertical = 12.dp, horizontal = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = stop.stationName,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = if (stop.isCurrentAlighting) FontWeight.Bold else FontWeight.Normal,
                                    color = if (stop.isCurrentAlighting) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.weight(1f),
                                )
                                val delayed = stop.estimatedArrivalMin != stop.scheduledArrivalMin
                                Text(
                                    text = if (delayed) "預計 ${TimeParser.format(stop.estimatedArrivalMin)}" else TimeParser.format(stop.scheduledArrivalMin),
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = if (delayed) FontWeight.Bold else FontWeight.Normal,
                                    color = if (delayed) RailColors.late else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                if (stop.isCurrentAlighting) {
                                    Spacer(Modifier.width(8.dp))
                                    Icon(Icons.Filled.Check, "目前下車站", tint = MaterialTheme.colorScheme.primary)
                                }
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                        }
                    }
                }
            }
        }
    }
}

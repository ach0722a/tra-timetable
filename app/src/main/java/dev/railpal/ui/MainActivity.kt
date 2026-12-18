package dev.railpal.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import dev.railpal.domain.LocationOriginResolver
import dev.railpal.domain.LocationPermissionAction
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.windowsizeclass.ExperimentalMaterial3WindowSizeClassApi
import androidx.compose.material3.windowsizeclass.WindowWidthSizeClass
import androidx.compose.material3.windowsizeclass.calculateWindowSizeClass
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner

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
        val o = intent?.getStringExtra(EXTRA_ORIGIN) ?: return false
        val d = intent.getStringExtra(EXTRA_DEST) ?: return false
        intent.removeExtra(EXTRA_ORIGIN)
        vm.markUserEditedStations()
        vm.searchRoute(o, d)
        return true
    }

    companion object {
        const val EXTRA_ORIGIN = "origin"
        const val EXTRA_DEST = "dest"
    }
}

@Composable
fun App(vm: MainViewModel, twoPane: Boolean) {
    val state by vm.state.collectAsState()
    val history by vm.history.collectAsState()
    val snackbar = remember { SnackbarHostState() }

    LaunchedEffect(state.message) {
        state.message?.let {
            snackbar.showSnackbar(it)
            vm.consumeMessage()
        }
    }
    BackHandler(enabled = state.stack.size > 1 || (twoPane && state.selected != null)) { vm.back() }

    Scaffold(snackbarHost = { SnackbarHost(snackbar) }, contentWindowInsets = WindowInsets(0)) { pad ->
        Surface(Modifier.fillMaxSize().padding(pad).navigationBarsPadding(), color = MaterialTheme.colorScheme.background) {
            when {
                state.screen == Screen.SETTINGS -> SettingsScreen(state, vm, Modifier.fillMaxSize())
                state.screen == Screen.FAVORITES -> FavoritesScreen(vm, twoPane, Modifier.fillMaxSize())
                state.screen == Screen.MAP -> MapScreen(state, vm, Modifier.fillMaxSize())
                twoPane -> Row(Modifier.fillMaxSize()) {
                    Box(Modifier.weight(0.5f).fillMaxHeight()) {
                        when (state.screen) {
                            Screen.BOARD -> BoardScreen(state, vm, twoPane = true, modifier = Modifier.fillMaxSize())
                            Screen.RESULTS, Screen.DETAIL ->
                                if (state.result != null) ResultsScreen(state, history, vm, twoPane = true, modifier = Modifier.fillMaxSize())
                                else HomeScreen(state, history, vm, twoPane = true, modifier = Modifier.fillMaxSize())
                            else -> HomeScreen(state, history, vm, twoPane = true, modifier = Modifier.fillMaxSize())
                        }
                    }
                    VerticalDivider(Modifier.width(1.dp))
                    Box(Modifier.weight(0.5f).fillMaxHeight()) {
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
}

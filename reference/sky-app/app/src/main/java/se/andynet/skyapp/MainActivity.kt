package se.andynet.skyapp

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.ui.unit.dp
import se.andynet.skyapp.playback.PlayKind
import se.andynet.skyapp.ui.MiniPlayer
import se.andynet.skyapp.ui.MiniPlayerDefaults
import se.andynet.skyapp.ui.radio.RadioScreen
import se.andynet.skyapp.ui.alerts.AlertsScreen
import se.andynet.skyapp.ui.alerts.AlertsViewModel
import se.andynet.skyapp.ui.alerts.AlertEditor
import se.andynet.skyapp.push.AlertNotifications
import android.content.Intent
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import se.andynet.skyapp.ui.history.HistoryScreen
import se.andynet.skyapp.ui.history.HistoryViewModel
import se.andynet.skyapp.ui.radio.RadioViewModel
import androidx.compose.foundation.layout.BoxScope
import se.andynet.skyapp.ui.AppIcons
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.ui.Alignment
import se.andynet.skyapp.ui.FloatingNavBar
import se.andynet.skyapp.ui.FloatingNavBarDefaults
import se.andynet.skyapp.ui.NavItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewmodel.compose.viewModel
import se.andynet.skyapp.ui.map.MapScreen
import se.andynet.skyapp.ui.map.FilterEditor
import se.andynet.skyapp.ui.map.MapViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import se.andynet.skyapp.data.AppSettings
import se.andynet.skyapp.ui.settings.SettingsScreen
import se.andynet.skyapp.ui.theme.SkyTheme
import se.andynet.skyapp.ui.theme.isDark

enum class Tab(val label: String, @DrawableRes val icon: Int) {
    MAP("Map", AppIcons.Map),
    RADIO("Radio", AppIcons.Radio),
    HISTORY("History", AppIcons.History),
    ALERTS("Alerts", AppIcons.Bell),
}

/** The nav bar's buttons. Filters opens a sheet over the map, Settings a screen. */
private enum class BarItem(val label: String, @DrawableRes val icon: Int, val tab: Tab?) {
    MAP("Map", AppIcons.Map, Tab.MAP),
    FILTERS("Filters", AppIcons.Funnel, null),
    RADIO("Radio", AppIcons.Radio, Tab.RADIO),
    HISTORY("History", AppIcons.History, Tab.HISTORY),
    ALERTS("Alerts", AppIcons.Bell, Tab.ALERTS),
    SETTINGS("Settings", AppIcons.Settings, null),
}

class MainActivity : ComponentActivity() {
    /** An aircraft to show on the map, from a tapped alert notification. */
    private val focusRequests = MutableStateFlow<String?>(null)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        intent?.getStringExtra(AlertNotifications.EXTRA_FOCUS_HEX)?.let { focusRequests.value = it }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val repo = (application as SkyApp).settings
        handleIntent(intent)
        lifecycleScope.launch { (application as SkyApp).push.refresh() }
        setContent {
            val settings by repo.settings.collectAsStateWithLifecycle(initialValue = AppSettings())
            val dark = isDark(settings.theme)
            LaunchedEffect(dark) {
                val style = if (dark) SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                else SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
            }
            LaunchedEffect(settings.keepScreenOn) {
                if (settings.keepScreenOn) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
            SkyTheme(settings.theme) {
                AppRoot(settings, repo, focusRequests)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AppRoot(settings: AppSettings, repo: se.andynet.skyapp.data.SettingsRepository, focusRequests: MutableStateFlow<String?>) {
    var tab by rememberSaveable { mutableStateOf(Tab.MAP) }
    var showSettings by rememberSaveable { mutableStateOf(false) }

    val app = LocalContext.current.applicationContext as SkyApp
    val mapVm: MapViewModel = viewModel { MapViewModel(app.settings) }
    val radioVm: RadioViewModel = viewModel { RadioViewModel(app.settings, app.player) }
    val historyVm: HistoryViewModel = viewModel { HistoryViewModel(app.settings) }
    val alertsVm: AlertsViewModel = viewModel { AlertsViewModel(app) }
    val alertEditing by alertsVm.editing.collectAsStateWithLifecycle()

    // A tapped alert notification: show that aircraft on the map.
    LaunchedEffect(Unit) {
        focusRequests.collect { hex ->
            if (hex != null) {
                showSettings = false; tab = Tab.MAP
                mapVm.focusWhenSeen(hex)
                focusRequests.value = null
            }
        }
    }
    val nowPlaying by app.player.state.collectAsStateWithLifecycle()
    val activeFilter by mapVm.activeFilter.collectAsStateWithLifecycle()
    val editingFilter by mapVm.editing.collectAsStateWithLifecycle()
    val filtersOpen by mapVm.filtersOpen.collectAsStateWithLifecycle()
    val showMiniPlayer = nowPlaying.kind != PlayKind.NONE

    // Room the floating UI takes at the bottom: the nav bar, plus the mini player when shown.
    val barSpace = FloatingNavBarDefaults.contentPadding() +
        if (showMiniPlayer) MiniPlayerDefaults.Height + MiniPlayerDefaults.Gap else 0.dp

    // Mini player (when something plays) above the tabs; Settings is the bar's last item and
    // opens a screen rather than switching tab.
    val navBar: @Composable BoxScope.() -> Unit = {
        Column(
            Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = FloatingNavBarDefaults.BottomMargin)
                .width(IntrinsicSize.Max),
            verticalArrangement = Arrangement.spacedBy(MiniPlayerDefaults.Gap),
        ) {
            AnimatedVisibility(showMiniPlayer, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
                MiniPlayer(
                    nowPlaying,
                    onClick = { tab = Tab.RADIO },
                    onTogglePlayPause = { app.player.togglePlayPause() },
                    onStop = { app.player.stop() },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            val selected = if (tab == Tab.MAP && filtersOpen) BarItem.FILTERS else BarItem.entries.first { it.tab == tab }
            FloatingNavBar(
                items = BarItem.entries.map { NavItem(it.label, it.icon, dot = it == BarItem.FILTERS && activeFilter.isActive) },
                selectedIndex = selected.ordinal,
                onSelect = { i ->
                    when (val item = BarItem.entries[i]) {
                        BarItem.FILTERS -> { tab = Tab.MAP; mapVm.setFiltersOpen(true) }
                        BarItem.SETTINGS -> showSettings = true
                        else -> tab = item.tab!!
                    }
                },
            )
        }
    }

    val mapActive = tab == Tab.MAP && !showSettings

    Box(Modifier.fillMaxSize()) {
        // The map is always here, so coming back to it is instant: no reload, and
        // the trails fill in for the time away. Other screens cover it and block its touches.
        MapScreen(
            vm = mapVm,
            bottomInset = barSpace,
            navBar = navBar,
            onShowHistory = { hex -> historyVm.openAircraft(hex); tab = Tab.HISTORY },
            onCreateAlert = { a -> alertsVm.newFor(a) },
            keepPolling = alertEditing != null,
            active = mapActive,
        )

        if (tab != Tab.MAP) {
            CoverScreen {
                when (tab) {
                    Tab.HISTORY -> HistoryScreen(
                        historyVm,
                        onShowTrack = { track -> mapVm.showHistory(track); tab = Tab.MAP },
                        bottomPadding = barSpace,
                    )
                    Tab.ALERTS -> AlertsScreen(alertsVm, bottomPadding = barSpace, onShowOnMap = { hex ->
                        tab = Tab.MAP; mapVm.focusWhenSeen(hex)
                    })
                    else -> Scaffold(
                        topBar = { TopAppBar(title = { Text(tab.label) }) },
                        contentWindowInsets = WindowInsets.statusBars,
                    ) { padding ->
                        RadioScreen(
                            radioVm, nowPlaying,
                            onTogglePlayPause = { app.player.togglePlayPause() },
                            modifier = Modifier.padding(padding),
                            bottomPadding = barSpace,
                        )
                    }
                }
            }
            // The map draws the bar itself (when active), so its aircraft sheet can cover it.
            navBar()
        }

        // The rule editor for a saved filter, over everything. The map keeps polling
        // underneath so the editor's "matches now" count stays live.
        editingFilter?.let { f ->
            BackHandler { mapVm.closeEditor() }
            CoverScreen {
                FilterEditor(
                    initial = f,
                    isNew = mapVm.savedFilters.value.none { it.id == f.id },
                    mapVm = mapVm,
                    onMakeAlert = { name, node, region -> alertsVm.newFrom(name, node, region) },
                )
            }
        }

        // The alert editor (from Alerts, a filter, or "Alert me" on an aircraft), over everything.
        if (alertEditing != null) {
            BackHandler { alertsVm.closeEditor() }
            CoverScreen { AlertEditor(alertsVm, mapVm) }
        }

        if (showSettings) {
            BackHandler { showSettings = false }
            CoverScreen { SettingsScreen(settings = settings, repo = repo, onBack = { showSettings = false }) }
        }
    }
}

/** A full-screen layer over the map: opaque, and swallows touches so the map below can't pan. */
@Composable
private fun CoverScreen(content: @Composable () -> Unit) {
    Box(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } },
    ) { content() }
}

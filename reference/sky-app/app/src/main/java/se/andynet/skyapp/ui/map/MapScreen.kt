package se.andynet.skyapp.ui.map

import android.graphics.RectF
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import se.andynet.skyapp.data.OpenAipKey
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLngBounds
import se.andynet.skyapp.ui.AppIcons
import se.andynet.skyapp.ui.FloatingNavBarDefaults
import se.andynet.skyapp.ui.history.HistoryTrack
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.geometry.LatLng
import android.graphics.PointF
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.Point
import se.andynet.skyapp.data.ActiveFilter
import se.andynet.skyapp.data.MapFilter
import se.andynet.skyapp.data.adsb.Aircraft
import se.andynet.skyapp.ui.theme.isDark

@Composable
fun MapScreen(
    vm: MapViewModel,
    modifier: Modifier = Modifier,
    /** Space at the bottom covered by floating UI (the nav bar); map controls stay above it. */
    bottomInset: Dp = 0.dp,
    /** The app's nav bar. Drawn here so the aircraft sheet can slide up over it. */
    navBar: @Composable BoxScope.() -> Unit = {},
    /** "Past flights" in the aircraft sheet: open History for this hex. */
    onShowHistory: (String) -> Unit = {},
    /** "Alert me" in the aircraft sheet. */
    onCreateAlert: (Aircraft) -> Unit = {},
    /**
     * False while another tab or Settings covers the map. The map stays alive
     * (no reload) but stops polling and rendering, and hides its overlays and Back handling.
     */
    active: Boolean = true,
    /**
     * Poll even while the map is hidden, e.g. while an alert editor over another tab shows
     * live matches and aircraft. The MapView itself stays paused.
     */
    keepPolling: Boolean = false,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val settings by vm.settings.collectAsStateWithLifecycle()
    val state by vm.state.collectAsStateWithLifecycle()
    val filter by vm.filter.collectAsStateWithLifecycle()
    val activeFilter by vm.activeFilter.collectAsStateWithLifecycle()
    val saved by vm.savedFilters.collectAsStateWithLifecycle()
    val filtersOpen by vm.filtersOpen.collectAsStateWithLifecycle()
    // The base map; `dark` is whether it's a dark map, which sets label and border colours.
    val mapStyle = settings.mapStyle.resolve(isDark(settings.theme))
    val dark = mapStyle.dark
    var expanded by rememberSaveable { mutableStateOf(false) }

    // Poll only while the map is showing and the app is in the foreground. On return after
    // a pause, the poll loop fills the gap in the trails from history.
    LaunchedEffect(vm, lifecycleOwner, active || keepPolling) {
        if (active || keepPolling) lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { vm.runPolling() }
    }

    val mapView = remember {
        MapLibre.getInstance(context)
        // Until the style has loaded, MapLibre paints the "foreground load colour" (white by
        // default), which flashed every time the Map tab came back. Use the style's background.
        val loadColor = mapStyle.background
        val options = MapLibreMapOptions.createFromAttributes(context).foregroundLoadColor(loadColor)
        MapView(context, options).apply {
            setBackgroundColor(loadColor)
            onCreate(null)
        }
    }
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    /** True from the start of a touch gesture on the map until the camera settles. */
    var userMoving by remember { mutableStateOf(false) }
    var aipKey by remember { mutableStateOf<String?>(null) }
    var style by remember { mutableStateOf<Style?>(null) }
    val currentSettings by rememberUpdatedState(settings)

    // The MapView runs (started/resumed) only while the app is in the foreground AND the map
    // is the active tab. It is torn down only when this screen leaves composition for good.
    val mapLife = remember(mapView) { MapViewLife(mapView) }
    val activeState = rememberUpdatedState(active)
    DisposableEffect(lifecycleOwner, mapView) {
        val observer = LifecycleEventObserver { _, _ -> mapLife.sync(lifecycleOwner.lifecycle.currentState, activeState.value) }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            map?.cameraPosition?.let { c ->
                vm.camera = CameraState(c.target?.latitude ?: 0.0, c.target?.longitude ?: 0.0, c.zoom, c.bearing)
            }
            mapLife.destroy()
        }
    }
    LaunchedEffect(active) { mapLife.sync(lifecycleOwner.lifecycle.currentState, active) }

    // Get the map once, wire up taps.
    LaunchedEffect(mapView) {
        mapView.getMapAsync { m ->
            m.uiSettings.isRotateGesturesEnabled = true
            m.uiSettings.isCompassEnabled = true
            m.uiSettings.isLogoEnabled = false
            m.addOnMapClickListener { latLng ->
                if (vm.state.value.historyTrack != null) return@addOnMapClickListener true
                val p = m.projection.toScreenLocation(latLng)
                val r = 30f * context.resources.displayMetrics.density / 2
                val hit = m.queryRenderedFeatures(RectF(p.x - r, p.y - r, p.x + r, p.y + r), MapIds.LYR_AIRCRAFT)
                    .minByOrNull { f ->
                        val pt = f.geometry() as? Point ?: return@minByOrNull Double.MAX_VALUE
                        val s = m.projection.toScreenLocation(LatLng(pt.latitude(), pt.longitude()))
                        ((s.x - p.x) * (s.x - p.x) + (s.y - p.y) * (s.y - p.y)).toDouble()
                    }
                vm.select(hit?.getStringProperty("hex"))
                true
            }
            // Following stops when the user pans away from the plane (zoom and rotate keep the
            // middle while following, see the focal point below, so they don't count).
            m.addOnCameraMoveStartedListener { reason ->
                if (reason == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE) userMoving = true
            }
            m.addOnCameraIdleListener {
                if (!userMoving) return@addOnCameraIdleListener
                userMoving = false
                if (!vm.following.value) return@addOnCameraIdleListener
                val st = vm.state.value
                val a = st.aircraft.firstOrNull { it.hex == st.selectedHex } ?: return@addOnCameraIdleListener
                val p = m.projection.toScreenLocation(LatLng(a.lat!!, a.lon!!))
                val dx = p.x - mapView.width / 2f
                val dy = p.y - mapView.height / 2f
                val limit = 48 * context.resources.displayMetrics.density
                if (dx * dx + dy * dy > limit * limit) vm.setFollowing(false)
            }
            map = m
        }
    }

    // (Re)load the style when the theme changes.
    LaunchedEffect(map, mapStyle) {
        val m = map ?: return@LaunchedEffect
        style = null
        m.setStyle(Style.Builder().fromUri(mapStyle.url!!)) { s ->
            setupStyle(context, s, dark, currentSettings)
            style = s
        }
    }

    // Initial camera: where we left off, else the receiver. Set once, after the style has
    // loaded, because loading a style can apply the style's own default view.
    var cameraSet by remember { mutableStateOf(false) }
    LaunchedEffect(map, style, state.receiver) {
        val m = map ?: return@LaunchedEffect
        if (cameraSet || style == null) return@LaunchedEffect
        val c = vm.camera
        val r = state.receiver
        val pos = when {
            c != null -> CameraPosition.Builder().target(LatLng(c.lat, c.lon)).zoom(c.zoom).bearing(c.bearing).build()
            r?.lat != null && r.lon != null -> CameraPosition.Builder().target(LatLng(r.lat, r.lon)).zoom(8.0).build()
            else -> return@LaunchedEffect
        }
        m.cameraPosition = pos
        cameraSet = true
    }

    // Keep MapLibre's attribution button and compass clear of the floating bar and status bar.
    val density = LocalDensity.current
    val topInsetPx = WindowInsets.statusBars.getTop(density)
    LaunchedEffect(map, bottomInset, topInsetPx) {
        val m = map ?: return@LaunchedEffect
        val margin = with(density) { 8.dp.roundToPx() }
        val bottom = with(density) { bottomInset.roundToPx() }
        m.uiSettings.setAttributionMargins(margin, 0, 0, bottom)
        // Under the layers button (44 dp + its 12 dp margin).
        m.uiSettings.setCompassMargins(0, topInsetPx + with(density) { 64.dp.roundToPx() }, with(density) { 12.dp.roundToPx() }, 0)
    }

    // Fit a history track into view, clear of the banner and the floating UI.
    LaunchedEffect(map, style, state.historyTrack) {
        val m = map ?: return@LaunchedEffect
        val h = state.historyTrack ?: return@LaunchedEffect
        if (style == null) return@LaunchedEffect
        val bounds = LatLngBounds.Builder().includes(h.points.map { LatLng(it.lat, it.lon) }).build()
        val pad = with(density) { 48.dp.roundToPx() }
        val top = topInsetPx + with(density) { 96.dp.roundToPx() }
        val bottom = with(density) { bottomInset.roundToPx() } + pad
        m.easeCamera(CameraUpdateFactory.newLatLngBounds(bounds, pad, top, pad, bottom), 600)
    }

    // openAIP layers: the key comes from tar1090's config.js; the opacity follows the
    // slider live while it's dragged and is saved when let go.
    var aipOpacityPreview by remember { mutableStateOf<Float?>(null) }
    val aip = settings.aip.let { a -> aipOpacityPreview?.let { a.copy(opacity = it) } ?: a }
    val aipKeyState by produceState(AipKeyState.LOADING, settings.adsbUrl, settings.aip.enabled) {
        if (!settings.aip.enabled) return@produceState
        aipKey = OpenAipKey.get(settings.adsbUrl)
        value = if (aipKey != null) AipKeyState.AVAILABLE else AipKeyState.MISSING
    }
    LaunchedEffect(style, aipKeyState, aip, dark) {
        val s = style ?: return@LaunchedEffect
        if (!s.isFullyLoaded) return@LaunchedEffect
        AipMapLayers.apply(s, if (aipKeyState == AipKeyState.AVAILABLE) aipKey else null, aip, dark)
    }

    // Follow the selected aircraft: keep it in the middle as it moves. Pinch zoom and
    // rotation turn around the middle meanwhile, so the plane stays put.
    val following by vm.following.collectAsStateWithLifecycle()
    LaunchedEffect(map, following) {
        val m = map ?: return@LaunchedEffect
        m.uiSettings.focalPoint = if (following) PointF(mapView.width / 2f, mapView.height / 2f) else null
        if (!following) return@LaunchedEffect
        vm.state
            .map { st -> st.aircraft.firstOrNull { it.hex == st.selectedHex }?.let { LatLng(it.lat!!, it.lon!!) } }
            .distinctUntilChanged()
            .collect { p ->
                if (p != null && !userMoving) m.easeCamera(CameraUpdateFactory.newLatLng(p), FOLLOW_EASE_MS)
            }
    }

    // Jump to an aircraft picked in the filter sheet's search.
    LaunchedEffect(map) {
        val m = map ?: return@LaunchedEffect
        vm.focus.collect { hex ->
            val a = vm.state.value.aircraft.firstOrNull { it.hex == hex } ?: return@collect
            val zoom = maxOf(m.cameraPosition.zoom, 9.0)
            m.easeCamera(CameraUpdateFactory.newLatLngZoom(LatLng(a.lat!!, a.lon!!), zoom), 600)
        }
    }

    LaunchedEffect(style, settings.iconScale) { style?.takeIf { it.isFullyLoaded }?.let { applySettings(it, settings) } }

    // Push data to the map whenever state or relevant settings change.
    LaunchedEffect(style) {
        val s = style ?: return@LaunchedEffect
        var glow: Pair<IconClass, String>? = null
        combine(vm.state, vm.settings, vm.activeFilter) { st, se, fi -> Triple(st, se, fi) }
            .map { (st, se, fi) -> buildFeatures(st, se, fi) }
            .flowOn(Dispatchers.Default)
            .collect { f ->
                // A newer style is loading (map style switched): this one can't be touched any
                // more, and this effect is about to be restarted for the new one.
                if (!s.isFullyLoaded) return@collect
                if (f.glow != null && f.glow != glow) {
                    glow = f.glow
                    setSelectionGlow(context, s, f.glow.first, f.glow.second)
                }
                s.getSourceAs<GeoJsonSource>(MapIds.SRC_AIRCRAFT)?.setGeoJson(featureCollection(f.aircraft))
                s.getSourceAs<GeoJsonSource>(MapIds.SRC_TRAILS)?.setGeoJson(featureCollection(f.trails))
                s.getSourceAs<GeoJsonSource>(MapIds.SRC_SELECTED_TRAIL)?.setGeoJson(featureCollection(f.selectedTrail))
                s.getSourceAs<GeoJsonSource>(MapIds.SRC_HEADING)?.setGeoJson(featureCollection(f.heading))
                s.getSourceAs<GeoJsonSource>(MapIds.SRC_TRAIL_GAPS)?.setGeoJson(featureCollection(f.gaps))
                s.getSourceAs<GeoJsonSource>(MapIds.SRC_HEADING_TICKS)?.setGeoJson(featureCollection(f.headingTicks))
            }
    }

    // If the selected aircraft disappears, close its sheet.
    val selected = state.selected
    LaunchedEffect(state.selectedHex, selected == null, state.lastSuccessMs) {
        if (state.selectedHex != null && selected == null && state.lastSuccessMs > 0) {
            vm.select(null); expanded = false
        }
    }

    Box(modifier.fillMaxSize()) {
        AndroidView(factory = { mapView }, modifier = Modifier.fillMaxSize())

        if (active) Column(
            Modifier.align(Alignment.TopCenter).windowInsetsPadding(WindowInsets.statusBars).padding(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ConnectionWarning(lastSuccessMs = state.lastSuccessMs, error = state.error)
            state.notice?.let { msg ->
                LaunchedEffect(msg) { delay(6000); vm.clearNotice() }
                Surface(
                    onClick = vm::clearNotice,
                    shape = RoundedCornerShape(percent = 50),
                    color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = FloatingNavBarDefaults.BackgroundAlpha),
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                ) {
                    Text(msg, style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp))
                }
            }
            if (activeFilter.isActive && state.historyTrack == null) {
                val outside = remember(state.aircraft, activeFilter) { state.aircraft.count { !activeFilter.matches(it, state.routeOf(it)) } }
                FilterPill(
                    outside = outside, dimmed = settings.dimFiltered,
                    onClick = { vm.setFiltersOpen(true) },
                    onClear = vm::clearAllFilters,
                )
            }
        }

        if (active) state.historyTrack?.let { h ->
            BackHandler { vm.clearHistory() }
            HistoryBanner(
                h, onClose = vm::clearHistory,
                modifier = Modifier.align(Alignment.TopCenter).windowInsetsPadding(WindowInsets.statusBars).padding(12.dp),
            )
        }

        if (!active) return@Box

        if (state.historyTrack == null) MapRoundButton(
            icon = AppIcons.Layers, description = "Map layers", on = settings.aip.enabled,
            onClick = { vm.setLayersOpen(true) },
            modifier = Modifier.align(Alignment.TopEnd).windowInsetsPadding(WindowInsets.statusBars).padding(12.dp),
        )

        navBar()

        AircraftSheet(
            aircraft = selected,
            route = selected?.let { state.routeOf(it) },
            photo = state.selectedPhoto,
            expanded = expanded,
            onExpandedChange = { expanded = it },
            onDismiss = { vm.select(null); expanded = false },
            onShowHistory = { hex -> expanded = false; vm.select(null); onShowHistory(hex) },
            onCreateAlert = onCreateAlert,
            following = following,
            onFollowChange = vm::setFollowing,
        )
        LaunchedEffect(state.selectedHex) { if (state.selectedHex == null) expanded = false }
        if (filtersOpen) FilterSheet(
            filter = filter,
            saved = saved,
            aircraft = state.aircraft,
            onToggleSaved = vm::setFilterEnabled,
            onEditSaved = vm::editFilter,
            onClearAll = vm::clearAllFilters,
            onChange = vm::setFilter,
            onJumpTo = { hex -> vm.setFiltersOpen(false); vm.focusOn(hex) },
            onDismiss = { vm.setFiltersOpen(false) },
        )
        val layersOpen by vm.layersOpen.collectAsStateWithLifecycle()
        if (layersOpen) LayersSheet(
            mapStyle = settings.mapStyle,
            onMapStyle = vm::setMapStyle,
            aip = aip,
            keyState = aipKeyState,
            onEnabled = vm::setAipEnabled,
            onCategories = vm::setAipCategories,
            onOpacityPreview = { aipOpacityPreview = it },
            onOpacity = { vm.setAipOpacity(it); aipOpacityPreview = null },
            onDismiss = { vm.setLayersOpen(false) },
        )
        if (selected != null) {
            if (expanded) BackHandler { expanded = false } else BackHandler { vm.select(null) }
        }
    }
}

/**
 * Moves the MapView through its lifecycle calls to match "app state AND tab active", without
 * calling any of them twice.
 */
private class MapViewLife(private val view: MapView) {
    private var started = false
    private var resumed = false

    fun sync(appState: Lifecycle.State, active: Boolean) {
        val wantStarted = active && appState.isAtLeast(Lifecycle.State.STARTED)
        val wantResumed = active && appState.isAtLeast(Lifecycle.State.RESUMED)
        if (wantStarted && !started) { view.onStart(); started = true }
        if (wantResumed && !resumed) { view.onResume(); resumed = true }
        if (!wantResumed && resumed) { view.onPause(); resumed = false }
        if (!wantStarted && started) { view.onStop(); started = false }
    }

    fun destroy() {
        sync(Lifecycle.State.CREATED, false)
        view.onDestroy()
    }
}

/** Shown while a past flight is on the map; ✕ goes back to live traffic. */
@Composable
private fun HistoryBanner(h: HistoryTrack, onClose: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        shadowElevation = 6.dp,
    ) {
        Row(Modifier.padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("HISTORY · ${h.title}", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                Text(h.subtitle, style = MaterialTheme.typography.bodySmall)
            }
            IconButton(onClick = onClose) {
                Icon(painterResource(AppIcons.Close), "Back to live traffic", Modifier.size(20.dp))
            }
        }
    }
}

/** Shows that a filter is on and how many aircraft it hides; tap to edit, ✕ to clear. */
/** A round button floating on the map; filled while its feature is on. */
@Composable
private fun MapRoundButton(icon: Int, description: String, on: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = colors.surfaceContainer.copy(alpha = FloatingNavBarDefaults.BackgroundAlpha),
        contentColor = if (on) colors.primary else colors.onSurface,
        border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.5f)),
        modifier = modifier.size(44.dp),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(painterResource(icon), contentDescription = description, modifier = Modifier.size(22.dp))
        }
    }
}

@Composable
private fun FilterPill(outside: Int, dimmed: Boolean, onClick: () -> Unit, onClear: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(percent = 50),
        color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = FloatingNavBarDefaults.BackgroundAlpha),
        contentColor = MaterialTheme.colorScheme.onSurface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
    ) {
        Row(Modifier.padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(AppIcons.Funnel), null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
            Text(
                "Filter on · $outside " + if (dimmed) "dimmed" else "hidden",
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.padding(start = 8.dp),
            )
            IconButton(onClick = onClear, modifier = Modifier.size(36.dp)) {
                Icon(painterResource(AppIcons.Close), "Clear filter", Modifier.size(16.dp))
            }
        }
    }
}

/** Shown only when something is wrong: the server can't be reached, or updates have stopped. */
@Composable
private fun ConnectionWarning(lastSuccessMs: Long, error: String?, modifier: Modifier = Modifier) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(1000); now = System.currentTimeMillis() } }
    // Polling pauses on other tabs and in the background, so count from when the map was
    // shown again (this is only composed while the map is showing) or the app was resumed.
    // Otherwise the old timestamp flashed the warning before the first new poll arrived.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val shownSince by produceState(System.currentTimeMillis(), lifecycle) {
        lifecycle.currentStateFlow.collect { if (it == Lifecycle.State.RESUMED) value = System.currentTimeMillis() }
    }
    val ageS = (now - maxOf(lastSuccessMs, shownSince)) / 1000
    val text = when {
        lastSuccessMs == 0L && error != null -> "Can't reach server · retrying"
        lastSuccessMs != 0L && ageS >= 5 -> "No update for ${ageS}s · retrying"
        else -> return
    }
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.errorContainer,
        tonalElevation = 2.dp,
    ) {
        Text(
            text,
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            color = MaterialTheme.colorScheme.onErrorContainer,
        )
    }
}

/** History mode: only the past flight's track, with the plane at its last position. */
private fun historyFeatures(st: MapUiState, h: HistoryTrack): MapFeatures {
    val line = ArrayList<Feature>()
    val gaps = ArrayList<Feature>()
    trailFeatures(h.points, line, gaps)
    val last = h.points.last()
    val prev = h.points.getOrNull(h.points.size - 2) ?: last
    val plane = Feature.fromGeometry(Point.fromLngLat(last.lon, last.lat)).apply {
        addStringProperty("hex", "")
        addNumberProperty("track", bearing(prev.lat, prev.lon, last.lat, last.lon))
        val cls = AircraftIcons.classify(h.typeCode, null).cls
        addStringProperty("icon", iconId(cls))
        addNumberProperty("size", cls.scale)
        addNumberProperty("opacity", 1f)
        addStringProperty("color", AltitudeColors.hex(last.alt, last.onGround))
        addStringProperty("label", h.title)
        addBooleanProperty("selected", true)
    }
    val glow = AircraftIcons.classify(h.typeCode, null).cls to AltitudeColors.hex(last.alt, last.onGround)
    return MapFeatures(listOf(plane), emptyList(), line, gaps = gaps, glow = glow)
}

private fun bearing(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
    val p1 = Math.toRadians(lat1); val p2 = Math.toRadians(lat2); val dl = Math.toRadians(lon2 - lon1)
    val y = Math.sin(dl) * Math.cos(p2)
    val x = Math.cos(p1) * Math.sin(p2) - Math.sin(p1) * Math.cos(p2) * Math.cos(dl)
    return (Math.toDegrees(Math.atan2(y, x)) + 360) % 360
}

private class MapFeatures(
    val aircraft: List<Feature>,
    val trails: List<Feature>,
    val selectedTrail: List<Feature>,
    val heading: List<Feature> = emptyList(),
    val headingTicks: List<Feature> = emptyList(),
    val gaps: List<Feature> = emptyList(),
    /** The selected plane's icon class and colour, for its glow. */
    val glow: Pair<IconClass, String>? = null,
)

private fun buildFeatures(st: MapUiState, se: se.andynet.skyapp.data.AppSettings, filter: ActiveFilter): MapFeatures {
    st.historyTrack?.let { return historyFeatures(st, it) }
    // The filter: aircraft outside it are left out, or dimmed. The selected one always shows.
    val shown = ArrayList<Pair<Aircraft, Boolean>>(st.aircraft.size)
    for (a in st.aircraft) {
        val match = !filter.isActive || a.hex == st.selectedHex || filter.matches(a, st.routeOf(a))
        if (match || se.dimFiltered) shown += a to match
    }
    // Dimmed ones first, so matching aircraft are drawn on top of them.
    shown.sortBy { it.second }
    val aircraft = shown.map { (a, match) ->
        Feature.fromGeometry(Point.fromLngLat(a.lon!!, a.lat!!)).apply {
            addStringProperty("hex", a.hex)
            addNumberProperty("track", a.track ?: 0.0)
            val cls = AircraftIcons.classify(a.typeCode, a.category).cls
            addStringProperty("icon", iconId(cls))
            addNumberProperty("size", cls.scale)
            addStringProperty("color", if (match) AltitudeColors.hex(a.altitude, a.onGround) else DIM_COLOR)
            addNumberProperty("opacity", if (match) 1f else DIM_OPACITY)
            addStringProperty("label", if (match) Fmt.label(a, se.labelFields, st.routeOf(a)) else "")
            addBooleanProperty("selected", a.hex == st.selectedHex)
        }
    }
    val trails = ArrayList<Feature>()
    val gaps = ArrayList<Feature>()
    // Only trails of matching aircraft on the map: one that has left (or whose position went
    // stale) loses its trail at once instead of leaving a line without a plane.
    val onMap = shown.filter { it.second }.mapTo(HashSet()) { it.first.hex }
    if (se.trailSeconds > 0) st.trails.forEach { (hex, pts) ->
        if (hex != st.selectedHex && hex in onMap) trailFeatures(pts, trails, gaps)
    }
    val selectedTrail = ArrayList<Feature>()
    trailFeatures(st.selectedTrail, selectedTrail, gaps)
    // Heading line for the selected plane only, not on the ground.
    val heading = ArrayList<Feature>()
    val ticks = ArrayList<Feature>()
    st.selected?.let { a ->
        val track = a.track
        val gs = a.groundSpeed
        if (!a.onGround && track != null && gs != null && a.hasPosition) {
            headingFeatures(a.lat!!, a.lon!!, track, gs, se.headingLineMinutes,
                AltitudeColors.hex(a.altitude, a.onGround), heading, ticks)
        }
    }
    val glow = st.aircraft.firstOrNull { it.hex == st.selectedHex }?.let {
        AircraftIcons.classify(it.typeCode, it.category).cls to AltitudeColors.hex(it.altitude, it.onGround)
    }
    return MapFeatures(aircraft, trails, selectedTrail, heading, ticks, gaps, glow)
}

/** How long the camera takes to glide to a followed plane's new position (it moves once a second). */
private const val FOLLOW_EASE_MS = 900

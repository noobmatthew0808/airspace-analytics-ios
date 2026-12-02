package se.andynet.skyapp.ui.map

import android.annotation.SuppressLint
import android.graphics.PointF
import android.view.MotionEvent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression.get
import org.maplibre.android.style.expressions.Expression.literal
import org.maplibre.android.style.expressions.Expression.switchCase
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.PropertyFactory.circleColor
import org.maplibre.android.style.layers.PropertyFactory.circleRadius
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeColor
import org.maplibre.android.style.layers.PropertyFactory.circleStrokeWidth
import org.maplibre.android.style.layers.PropertyFactory.fillColor
import org.maplibre.android.style.layers.PropertyFactory.fillOpacity
import org.maplibre.android.style.layers.PropertyFactory.lineColor
import org.maplibre.android.style.layers.PropertyFactory.lineWidth
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point
import org.maplibre.geojson.Polygon
import se.andynet.skyapp.data.rules.Geo
import se.andynet.skyapp.data.rules.Region
import se.andynet.skyapp.ui.AppIcons
import se.andynet.skyapp.ui.theme.isDark
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.exp
import kotlin.math.roundToInt

private const val SRC_AREA = "area"
private const val SRC_HANDLES = "area-handles"
private const val SRC_PLANES = "area-planes"
/** How close (dp) a touch must start to a handle to drag it instead of the map. */
private const val GRAB_DP = 28f
/** Held this long without moving, a corner is removed. */
private const val LONG_PRESS_MS = 550L
private const val ACCENT = "#4F8FF7"

/**
 * Draws a rule's area on a map: a circle with a
 * draggable centre and edge (plus a radius slider), or a polygon that starts as a hexagon
 * on the circle. Drag a corner to move it, tap the map to add one into the nearest edge,
 * hold a corner to remove it. Live aircraft are shown as dots, the ones inside highlighted.
 */
@OptIn(ExperimentalMaterial3Api::class)
@SuppressLint("ClickableViewAccessibility")
@Composable
fun AreaEditor(initial: Region?, mapVm: MapViewModel, onDone: (Region?) -> Unit, onCancel: () -> Unit) {
    val context = LocalContext.current
    val settings by mapVm.settings.collectAsStateWithLifecycle()
    val state by mapVm.state.collectAsStateWithLifecycle()
    val mapStyle = settings.mapStyle.resolve(isDark(settings.theme))
    val dark = mapStyle.dark

    // Start: the given area, else a circle around the middle of the live map (or the receiver).
    var region by remember {
        mutableStateOf(initial ?: run {
            val c = mapVm.camera
            val r = state.receiver
            when {
                c != null -> Region.circle(c.lat, c.lon)
                r?.lat != null && r.lon != null -> Region.circle(r.lat, r.lon)
                else -> Region.circle(58.4, 15.6)
            }
        })
    }
    val current by rememberUpdatedState(region)
    /** Bumped to fit the whole area into view again (after the slider, a shape switch, Reset). */
    var fitTick by remember { mutableStateOf(0) }
    BackHandler(onBack = onCancel)

    val mapView = remember {
        MapLibre.getInstance(context)
        val bg = mapStyle.background
        MapView(context, MapLibreMapOptions.createFromAttributes(context).foregroundLoadColor(bg)).apply {
            setBackgroundColor(bg)
            onCreate(null); onStart(); onResume()
        }
    }
    DisposableEffect(mapView) { onDispose { mapView.onPause(); mapView.onStop(); mapView.onDestroy() } }
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var style by remember { mutableStateOf<Style?>(null) }

    LaunchedEffect(mapView) {
        mapView.getMapAsync { m ->
            m.uiSettings.isLogoEnabled = false
            m.uiSettings.isRotateGesturesEnabled = false
            m.uiSettings.isTiltGesturesEnabled = false
            m.setStyle(Style.Builder().fromUri(mapStyle.url!!)) { s ->
                s.addSource(GeoJsonSource(SRC_AREA))
                s.addSource(GeoJsonSource(SRC_PLANES))
                s.addSource(GeoJsonSource(SRC_HANDLES))
                s.addLayer(FillLayer("area-fill", SRC_AREA).withProperties(fillColor(ACCENT), fillOpacity(0.15f)))
                s.addLayer(LineLayer("area-line", SRC_AREA).withProperties(lineColor(ACCENT), lineWidth(2f)))
                s.addLayer(
                    CircleLayer("area-planes", SRC_PLANES).withProperties(
                        circleRadius(switchCase(get("in"), literal(5f), literal(3.5f))),
                        circleColor(switchCase(get("in"), literal("#F59E0B"), literal(if (dark) "#8B8FA3" else "#5B6072"))),
                        circleStrokeWidth(1f), circleStrokeColor(if (dark) "#0F1117" else "#FFFFFF"),
                    )
                )
                s.addLayer(
                    CircleLayer("area-handles", SRC_HANDLES).withProperties(
                        circleRadius(9f), circleColor("#FFFFFF"), circleStrokeColor(ACCENT), circleStrokeWidth(3f),
                    )
                )
                style = s
            }
            // Tap on the map: a new corner, into the nearest edge.
            m.addOnMapClickListener { ll ->
                val r = current
                if (!r.isCircle) region = r.copy(points = Geo.insertPoint(r.points.orEmpty(), listOf(ll.latitude, ll.longitude)))
                true
            }
            map = m
        }
    }

    // Fit the area into view when the map is ready, and when asked to.
    LaunchedEffect(map, style, fitTick) {
        val m = map ?: return@LaunchedEffect
        if (style == null) return@LaunchedEffect
        val pts = outline(region)
        if (pts.size >= 2) {
            val b = LatLngBounds.Builder().includes(pts.map { LatLng(it.first, it.second) }).build()
            if (fitTick == 0) {
                m.cameraPosition = CameraPosition.Builder().target(b.center).zoom(8.0).build()
                m.moveCamera(CameraUpdateFactory.newLatLngBounds(b, 120))
            } else m.easeCamera(CameraUpdateFactory.newLatLngBounds(b, 120), 400)
        }
    }

    // Redraw the area, its handles and the aircraft whenever they change.
    LaunchedEffect(style, region, state.aircraft) {
        val s = style ?: return@LaunchedEffect
        if (!s.isFullyLoaded) return@LaunchedEffect
        val ring = outline(region).map { Point.fromLngLat(it.second, it.first) }
        val area = if (ring.size >= 3) listOf(Feature.fromGeometry(Polygon.fromLngLats(listOf(ring + ring.first()))))
        else if (ring.size == 2) listOf(Feature.fromGeometry(LineString.fromLngLats(ring))) else emptyList()
        s.getSourceAs<GeoJsonSource>(SRC_AREA)?.setGeoJson(FeatureCollection.fromFeatures(area))
        s.getSourceAs<GeoJsonSource>(SRC_HANDLES)?.setGeoJson(
            FeatureCollection.fromFeatures(handles(region).map { Feature.fromGeometry(Point.fromLngLat(it.second, it.first)) })
        )
        val inside = Geo.contains(region)
        s.getSourceAs<GeoJsonSource>(SRC_PLANES)?.setGeoJson(FeatureCollection.fromFeatures(state.aircraft.map { a ->
            Feature.fromGeometry(Point.fromLngLat(a.lon!!, a.lat!!)).apply {
                addBooleanProperty("in", inside?.invoke(a.lat, a.lon) == true)
            }
        }))
    }

    // Dragging handles: touches that start near one are ours, the rest go to the map.
    LaunchedEffect(map) {
        val m = map ?: return@LaunchedEffect
        val grabPx = GRAB_DP * context.resources.displayMetrics.density
        var dragging = -1
        var downAt = 0L
        var moved = false
        var downX = 0f
        var downY = 0f
        mapView.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    val hs = handles(current)
                    dragging = hs.indices.minByOrNull { i ->
                        val p = m.projection.toScreenLocation(LatLng(hs[i].first, hs[i].second))
                        hypot(p.x - e.x, p.y - e.y)
                    }?.takeIf { i ->
                        val p = m.projection.toScreenLocation(LatLng(hs[i].first, hs[i].second))
                        hypot(p.x - e.x, p.y - e.y) <= grabPx
                    } ?: -1
                    downAt = e.eventTime; moved = false; downX = e.x; downY = e.y
                    dragging >= 0
                }
                MotionEvent.ACTION_MOVE -> {
                    if (dragging < 0) return@setOnTouchListener false
                    if (!moved && hypot(e.x - downX, e.y - downY) < grabPx / 3) return@setOnTouchListener true
                    moved = true
                    val ll = m.projection.fromScreenLocation(PointF(e.x, e.y))
                    region = moveHandle(current, dragging, ll.latitude, ll.longitude)
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (dragging < 0) return@setOnTouchListener false
                    val r = current
                    if (!moved && !r.isCircle && e.eventTime - downAt >= LONG_PRESS_MS && r.points.orEmpty().size > 3) {
                        region = r.copy(points = r.points!!.filterIndexed { i, _ -> i != dragging })
                    }
                    dragging = -1
                    true
                }
                else -> dragging >= 0
            }
        }
    }

    val error = Geo.validate(region)
    val inside = remember(region, state.aircraft) {
        Geo.contains(region)?.let { c -> state.aircraft.count { c(it.lat!!, it.lon!!) } }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Area") },
                navigationIcon = { IconButton(onClick = onCancel) { Icon(painterResource(AppIcons.Back), "Back") } },
                actions = {
                    if (initial != null) TextButton(onClick = { onDone(null) }) { Text("Remove") }
                    TextButton(onClick = { onDone(region) }, enabled = error == null) { Text("Done") }
                },
            )
        },
        contentWindowInsets = WindowInsets.statusBars,
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            Box(Modifier.weight(1f).fillMaxWidth()) {
                AndroidView(factory = { mapView }, modifier = Modifier.fillMaxSize())
            }
            Surface(color = MaterialTheme.colorScheme.surface) {
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp).navigationBarsPadding(),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                        listOf(true to "Circle", false to "Polygon").forEachIndexed { i, (circle, label) ->
                            SegmentedButton(
                                selected = region.isCircle == circle,
                                onClick = {
                                    if (region.isCircle != circle) {
                                        region = if (circle) Geo.toCircle(region) else Geo.toPolygon(region)
                                        fitTick++
                                    }
                                },
                                shape = SegmentedButtonDefaults.itemShape(i, 2), icon = {},
                            ) { Text(label) }
                        }
                    }
                    if (region.isCircle) {
                        val km = region.radiusKm ?: Region.DEFAULT_RADIUS_KM
                        Text("Radius: ${Geo.formatKm(km)}", style = MaterialTheme.typography.bodyMedium)
                        // Logarithmic: fine steps for small circles, still reaching a few hundred km.
                        Slider(
                            value = (ln(km.coerceIn(1.0, 500.0)) / ln(500.0)).toFloat(),
                            onValueChange = { v ->
                                val k = exp(v * ln(500.0))
                                val rounded = if (k < 10) (k * 2).roundToInt() / 2.0 else k.roundToInt().toDouble()
                                region = region.copy(radiusKm = rounded.coerceAtLeast(1.0))
                            },
                            onValueChangeFinished = { fitTick++ },
                        )
                    } else {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                "${region.points?.size ?: 0} corners",
                                style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 12.dp).weight(1f),
                            )
                            TextButton(onClick = { region = Geo.toPolygon(Geo.toCircle(region)); fitTick++ }) { Text("Reset") }
                        }
                    }
                    Text(
                        (if (region.isCircle) "Drag the middle to move the circle, the edge to resize it."
                        else "Drag a corner to move it. Tap the map to add one; hold a corner to remove it.") +
                            (error?.let { " $it." } ?: inside?.let { " $it aircraft inside now." } ?: ""),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

/** The area's outline as (lat, lon). */
private fun outline(r: Region): List<Pair<Double, Double>> = if (r.isCircle) {
    val c = r.center
    if (c == null) emptyList() else Geo.circleRing(c[0], c[1], r.radiusKm ?: 1.0)
} else r.points.orEmpty().map { it[0] to it[1] }

/** Draggable handles: a circle's centre and east edge, or a polygon's corners. */
private fun handles(r: Region): List<Pair<Double, Double>> = if (r.isCircle) {
    val c = r.center
    if (c == null) emptyList() else listOf(c[0] to c[1], Geo.destination(c[0], c[1], 90.0, r.radiusKm ?: 1.0))
} else r.points.orEmpty().map { it[0] to it[1] }

private fun moveHandle(r: Region, i: Int, lat: Double, lon: Double): Region = if (r.isCircle) {
    val c = r.center ?: return r
    if (i == 0) r.copy(center = listOf(lat, lon))
    else r.copy(radiusKm = (Geo.haversineKm(c[0], c[1], lat, lon) * 10).roundToInt().coerceAtLeast(5) / 10.0)
} else r.copy(points = r.points.orEmpty().mapIndexed { j, p -> if (j == i) listOf(lat, lon) else p })

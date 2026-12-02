package se.andynet.skyapp.ui.map

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import se.andynet.skyapp.data.adsb.Aircraft
import se.andynet.skyapp.data.adsb.IcaoCountry
import se.andynet.skyapp.data.adsb.num
import se.andynet.skyapp.data.adsb.str
import se.andynet.skyapp.data.photos.Photo
import se.andynet.skyapp.data.routes.Route
import se.andynet.skyapp.ui.AppIcons
import java.util.Locale
import kotlin.math.roundToInt

/**
 * The selected aircraft, as one sheet that follows the finger between three positions:
 * hidden (below the screen), collapsed (the header and three key values peek up from the
 * bottom, over the nav bar) and expanded (full screen, scrollable).
 *
 * Drag the header up or down, or tap it, to move between collapsed and expanded. Dragging the
 * collapsed sheet down closes it ([onDismiss]); so does tapping the map.
 */
@Composable
fun AircraftSheet(
    aircraft: Aircraft?,
    route: Route?,
    photo: Photo?,
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    onShowHistory: (String) -> Unit = {},
    /** "Alert" button: make an alert rule for this aircraft. */
    onCreateAlert: (Aircraft) -> Unit = {},
    /** Whether the map follows this aircraft, and the button that turns it on and off. */
    following: Boolean = false,
    onFollowChange: (Boolean) -> Unit = {},
) {
    // Keep showing the last aircraft while the sheet slides away.
    var shown by remember { mutableStateOf<Aircraft?>(null) }
    if (aircraft != null) shown = aircraft
    val a = shown

    BoxWithConstraints(modifier.fillMaxSize()) {
        val density = LocalDensity.current
        val fullH = constraints.maxHeight.toFloat()
        val navInset = WindowInsets.navigationBars.getBottom(density)
        val statusInset = WindowInsets.statusBars.getTop(density)
        var peekPx by remember { mutableIntStateOf(0) }

        val collapsedY = (fullH - peekPx - navInset).coerceAtLeast(0f)
        val target = when {
            aircraft == null || peekPx == 0 -> fullH
            expanded -> 0f
            else -> collapsedY
        }
        val offset = remember { Animatable(fullH) }
        var dragging by remember { mutableStateOf(false) }
        LaunchedEffect(target, dragging) {
            if (!dragging) offset.animateTo(target, spring(dampingRatio = 0.9f, stiffness = 500f))
            if (aircraft == null && offset.value >= fullH - 1) shown = null
        }
        // 0 when collapsed (or lower), 1 when expanded.
        val progress = if (collapsedY > 0f) (1f - offset.value / collapsedY).coerceIn(0f, 1f) else 1f

        val scope = rememberCoroutineScope()
        val dragModifier = Modifier.pointerInput(collapsedY, expanded) {
            var start = 0f
            detectVerticalDragGestures(
                onDragStart = { dragging = true; start = offset.value },
                onVerticalDrag = { change, dy ->
                    change.consume()
                    scope.launch { offset.snapTo((offset.value + dy).coerceIn(0f, fullH)) }
                },
                onDragEnd = {
                    val moved = offset.value - start
                    val threshold = 60.dp.toPx()
                    when {
                        moved < -threshold -> onExpandedChange(true)
                        moved > threshold && expanded -> onExpandedChange(false)
                        moved > threshold -> onDismiss()
                    }
                    dragging = false
                },
                onDragCancel = { dragging = false },
            )
        }

        if (a != null) {
            Surface(
                modifier = Modifier
                    .offset { IntOffset(0, offset.value.roundToInt()) }
                    .fillMaxWidth()
                    .height(with(density) { fullH.toDp() }),
                shape = RoundedCornerShape(topStart = 24.dp * (1 - progress), topEnd = 24.dp * (1 - progress)),
                color = MaterialTheme.colorScheme.surface,
                contentColor = MaterialTheme.colorScheme.onSurface,
                tonalElevation = 2.dp,
                shadowElevation = 12.dp,
            ) {
                Column {
                    // Header: drag or tap here to expand/collapse.
                    // Tap: expand/collapse. Long press: follow on/off.
                    val haptics = LocalHapticFeedback.current
                    Column(
                        dragModifier.combinedClickable(
                            onClick = { onExpandedChange(!expanded) },
                            onLongClick = {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                onFollowChange(!following)
                            },
                        )
                    ) {
                        Spacer(Modifier.height(with(density) { (statusInset * progress).toDp() }))
                        Column(Modifier.onSizeChanged { peekPx = it.height }) {
                            Box(
                                Modifier.align(Alignment.CenterHorizontally).padding(top = 8.dp, bottom = 6.dp)
                                    .size(width = 36.dp, height = 4.dp)
                                    .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f), CircleShape)
                            )
                            SheetHeader(a, route, photo, thumbAlpha = 1f - progress, following = following, onFollowChange = onFollowChange)
                            Row(
                                Modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(top = 10.dp, bottom = 12.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                AltitudeTile(a, Modifier.weight(1.2f))
                                ValueTile("V/S", Fmt.rate(a.verticalRate), Modifier.weight(1.1f))
                                ValueTile("Speed", Fmt.knots(a.groundSpeed), Modifier.weight(0.9f))
                            }
                        }
                    }
                    // Body: only reachable when expanded.
                    Column(
                        Modifier.weight(1f)
                            .alpha(progress)
                            .verticalScroll(rememberScrollState(), enabled = expanded)
                            .padding(horizontal = 12.dp)
                            .padding(bottom = with(density) { navInset.toDp() } + 16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        SheetBody(a, route, photo, onShowHistory = { onShowHistory(a.hex) }, onCreateAlert = { onCreateAlert(a) })
                    }
                }
            }
        }
    }
}

@Composable
private fun SheetHeader(
    a: Aircraft, route: Route?, photo: Photo?, thumbAlpha: Float,
    following: Boolean, onFollowChange: (Boolean) -> Unit,
) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    a.callsign ?: a.registration ?: a.hex.uppercase(),
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                )
                if (following) FollowingMark(onStop = { onFollowChange(false) }, Modifier.padding(start = 6.dp))
            }
            (a.description ?: a.typeCode)?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            route?.let {
                Text(
                    it.display,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
        if (photo != null && thumbAlpha > 0.01f) {
            AsyncImage(
                model = photo.thumbnailUrl,
                contentDescription = "Photo of the aircraft",
                contentScale = ContentScale.Crop,
                modifier = Modifier.alpha(thumbAlpha).width(120.dp).aspectRatio(1.5f).clip(RoundedCornerShape(10.dp)),
            )
        }
    }
}

/** Shown after the callsign while the map follows the plane; tap it to stop. */
@Composable
private fun FollowingMark(onStop: () -> Unit, modifier: Modifier = Modifier) {
    Icon(
        painterResource(AppIcons.MapPin),
        contentDescription = "Stop following",
        tint = MaterialTheme.colorScheme.primary,
        modifier = modifier.clip(CircleShape).clickable(onClick = onStop).padding(4.dp).size(22.dp),
    )
}

@Composable
private fun SheetBody(a: Aircraft, route: Route?, photo: Photo?, onShowHistory: () -> Unit, onCreateAlert: () -> Unit) {
    val r = a.raw
    fun n(k: String) = r.num(k)
    fun s(k: String) = r.str(k)
    fun i(k: String) = n(k)?.let { "%d".format(Locale.ROOT, it.toInt()) }
    fun d1(k: String, unit: String = "") = n(k)?.let { "%.1f".format(Locale.ROOT, it) + unit }

    photo?.let { PhotoWithCredit(it) }

    TileGrid(
        listOf(
            "Model" to (a.description ?: a.typeCode),
            "Country" to IcaoCountry.of(a.hex),
            "Registration" to a.registration,
            "Type" to a.typeCode,
            "Squawk" to a.squawk,
            "ICAO hex" to a.hex.uppercase(),
            "Category" to Fmt.category(a.category),
            "Flags" to Fmt.dbFlags(a.dbFlags),
            "Emergency" to s("emergency")?.takeIf { it != "none" },
        )
    )

    route?.takeIf { it.airports.size >= 2 }?.let { RouteBox(it) }

    // Non-ICAO addresses (~…) are made up by the feeder: no history, and no point alerting on them.
    if (!a.hex.startsWith("~")) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilledTonalButton(onClick = onShowHistory, modifier = Modifier.weight(1f)) {
            Icon(painterResource(AppIcons.History), null, Modifier.size(18.dp))
            Text("Past flights", Modifier.padding(start = 8.dp))
        }
        FilledTonalButton(onClick = onCreateAlert, modifier = Modifier.weight(1f)) {
            Icon(painterResource(AppIcons.Bell), null, Modifier.size(18.dp))
            Text("Alert me", Modifier.padding(start = 8.dp))
        }
    }

    Section("Position", initiallyOpen = true) {
        TileGrid(
            listOf(
                "Geometric alt." to Fmt.feet(n("alt_geom")),
                "Track" to Fmt.degrees(n("track")),
                "Position" to if (a.hasPosition) "%.3f°, %.3f°".format(Locale.ROOT, a.lat, a.lon) else null,
                "Distance" to Fmt.nm(a.distanceNm),
                "Bearing" to Fmt.degrees(n("r_dir")),
                "Position age" to d1("seen_pos", " s"),
            )
        )
    }
    Section("Speed") {
        TileGrid(
            listOf(
                "Ground speed" to Fmt.knots(n("gs")),
                "IAS" to Fmt.knots(n("ias")),
                "TAS" to Fmt.knots(n("tas")),
                "Mach" to n("mach")?.let { "%.3f".format(Locale.ROOT, it) },
                "Baro rate" to Fmt.rate(n("baro_rate")?.toInt()),
                "Geom. rate" to Fmt.rate(n("geom_rate")?.toInt()),
            )
        )
    }
    Section("Autopilot / FMS") {
        TileGrid(
            listOf(
                "Selected alt. (MCP)" to Fmt.feet(n("nav_altitude_mcp")),
                "Selected alt. (FMS)" to Fmt.feet(n("nav_altitude_fms")),
                "Selected heading" to Fmt.degrees(n("nav_heading")),
                "QNH" to d1("nav_qnh", " hPa"),
                "Modes" to (r["nav_modes"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content }
                    ?.ifEmpty { null }?.joinToString(", "),
                "True heading" to Fmt.degrees(n("true_heading")),
                "Mag. heading" to Fmt.degrees(n("mag_heading")),
                "Track rate" to d1("track_rate", "°/s"),
                "Roll" to d1("roll", "°"),
            )
        )
    }
    Section("Wind & air") {
        TileGrid(
            listOf(
                "Wind" to if (n("ws") != null && n("wd") != null) "${i("wd")}° / ${i("ws")} kt" else null,
                "Outside air temp." to i("oat")?.let { "$it °C" },
                "Total air temp." to i("tat")?.let { "$it °C" },
            )
        )
    }
    Section("Signal") {
        TileGrid(
            listOf(
                "Source" to Fmt.source(s("type")),
                "RSSI" to d1("rssi", " dBFS"),
                "Messages" to i("messages"),
                "Last seen" to d1("seen", " s ago"),
                "ADS-B version" to i("version"),
                "NACp / NIC / SIL" to listOf(i("nac_p"), i("nic"), i("sil")).let { l ->
                    if (l.all { it == null }) null else l.joinToString(" / ") { it ?: "–" }
                },
            )
        )
    }
}

/** Large photo with the photographer credit; tapping opens the photo page (planespotters' terms). */
@Composable
private fun PhotoWithCredit(photo: Photo) {
    val uri = LocalUriHandler.current
    Box(
        Modifier.fillMaxWidth().aspectRatio(1.5f).clip(RoundedCornerShape(12.dp))
            .clickable { runCatching { uri.openUri(photo.link) } },
    ) {
        AsyncImage(
            model = photo.largeUrl,
            contentDescription = "Photo of the aircraft",
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
        Box(
            Modifier.align(Alignment.BottomStart).fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.6f))))
                .padding(horizontal = 10.dp, vertical = 6.dp),
        ) {
            Text(
                "© ${photo.photographer} · planespotters.net",
                style = MaterialTheme.typography.labelSmall,
                color = Color.White,
                modifier = Modifier.align(Alignment.BottomEnd),
            )
        }
    }
}

@Composable
private fun RouteBox(route: Route) {
    Tile(Modifier.fillMaxWidth()) {
        Text(
            "ROUTE" + if (route.plausible == false) " (uncertain)" else "", style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        route.airports.forEachIndexed { idx, ap ->
            Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    ap.code, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary, modifier = Modifier.width(56.dp),
                )
                Text(
                    listOfNotNull(ap.name, ap.location?.takeIf { l -> ap.name?.contains(l) != true }).joinToString(", "),
                    style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            if (idx < route.airports.lastIndex) {
                Text(
                    "↓", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 20.dp),
                )
            }
        }
    }
}

/** A section that can be folded away, as in tar1090's mobile details. Remembered per title. */
@Composable
private fun Section(title: String, initiallyOpen: Boolean = false, content: @Composable () -> Unit) {
    var open by rememberSaveable(title) { mutableStateOf(initiallyOpen) }
    Column {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { open = !open }
                .padding(horizontal = 4.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                title.uppercase(), style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f),
            )
            Icon(
                painterResource(if (open) AppIcons.ChevronUp else AppIcons.ChevronDown), null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp),
            )
        }
        AnimatedVisibility(open) { content() }
    }
}

/** Two value boxes per row; empty values are left out. */
@Composable
private fun TileGrid(items: List<Pair<String, String?>>) {
    val present = items.mapNotNull { (k, v) -> v?.let { k to it } }
    if (present.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        present.chunked(2).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { (k, v) -> ValueTile(k, v, Modifier.weight(1f)) }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun Tile(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), content = content)
    }
}

@Composable
private fun ValueTile(label: String, value: String?, modifier: Modifier = Modifier) {
    Tile(modifier) {
        Text(
            label.uppercase(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        Text(
            value ?: "–", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium,
            maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Altitude with a marker in the aircraft's altitude colour: ▲/▼ when climbing/descending. */
@Composable
private fun AltitudeTile(a: Aircraft, modifier: Modifier = Modifier) {
    val color = Color(android.graphics.Color.parseColor(AltitudeColors.hex(a.altitude, a.onGround)))
    val vr = a.verticalRate ?: 0
    val marker = when {
        a.onGround -> "●"
        vr >= 200 -> "▲"
        vr <= -200 -> "▼"
        else -> "●"
    }
    Tile(modifier) {
        Text("BARO ALT", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(marker, color = color, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(end = 4.dp))
            Text(Fmt.altitude(a) ?: "–", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium, maxLines = 1)
        }
    }
}

package se.andynet.skyapp.ui.history

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DateRangePicker
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberDateRangePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import se.andynet.skyapp.data.RecentSearch
import se.andynet.skyapp.data.adsb.IcaoCountry
import se.andynet.skyapp.data.history.AdvancedQuery
import se.andynet.skyapp.data.history.AircraftInfo
import se.andynet.skyapp.data.history.AircraftType
import se.andynet.skyapp.data.history.Flight
import se.andynet.skyapp.data.history.SkyHistoryApi
import se.andynet.skyapp.ui.AppIcons
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/** History tab: search sky-history, an aircraft's flights per day, and tracks. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun HistoryScreen(vm: HistoryViewModel, onShowTrack: (HistoryTrack) -> Unit, bottomPadding: Dp) {
    val state by vm.state.collectAsStateWithLifecycle()
    val recent by vm.recent.collectAsStateWithLifecycle()
    val page = state.aircraftPage

    if (page != null) {
        BackHandler { vm.closeAircraft() }
        AircraftPage(page, onBack = vm::closeAircraft, onDay = vm::setDay, onFlight = vm::openFlight, bottomPadding = bottomPadding)
    } else {
        // Back closes the keyboard first (the system does that); only then does it clear the search.
        val imeVisible = WindowInsets.isImeVisible
        BackHandler(enabled = state.search != null && !imeVisible) { vm.clearSearch() }
        SearchPage(vm, state, recent, bottomPadding)
    }

    state.flightActions?.let { fa ->
        FlightActionsSheet(
            fa,
            showAircraftLink = page == null,
            onDismiss = vm::closeFlight,
            onShowOnMap = { f ->
                vm.closeFlight()
                vm.loadTrack(f, onShowTrack)
            },
            onOpenAircraft = { f -> vm.closeFlight(); vm.openAircraft(f.icao, f.date) },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun SearchPage(vm: HistoryViewModel, state: HistoryUiState, recent: List<RecentSearch>, bottomPadding: Dp) {
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    fun done() { focus.clearFocus(); keyboard?.hide() }
    var query by rememberSaveable { mutableStateOf("") }
    var showAdvanced by rememberSaveable { mutableStateOf(false) }
    val search = state.search
    val listState = rememberLazyListState()

    // Load more when the end of the list comes into view.
    LaunchedEffect(listState) {
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index to listState.layoutInfo.totalItemsCount }
            .collect { (last, total) -> if (last != null && total > 0 && last >= total - 3) vm.loadMore() }
    }

    Scaffold(topBar = { TopAppBar(title = { Text("History") }) }, contentWindowInsets = WindowInsets.statusBars) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            state = listState,
            contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = bottomPadding),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    placeholder = { Text("Registration, callsign, ICAO hex or type") },
                    leadingIcon = { Icon(painterResource(AppIcons.Search), null, Modifier.size(20.dp)) },
                    trailingIcon = {
                        IconButton(onClick = { showAdvanced = !showAdvanced }) {
                            Icon(painterResource(AppIcons.Filters), "Advanced search", Modifier.size(20.dp))
                        }
                    },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search, capitalization = KeyboardCapitalization.Characters),
                    keyboardActions = KeyboardActions(onSearch = { done(); vm.quickSearch(query) }),
                    shape = RoundedCornerShape(16.dp),
                )
            }
            item {
                AnimatedVisibility(showAdvanced) {
                    AdvancedPanel(state.types, onNeedTypes = vm::ensureTypes) { a -> done(); vm.advancedSearch(a) }
                }
            }

            if (search == null) {
                if (recent.isNotEmpty()) {
                    item {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            SectionTitle("Recent searches", Modifier.weight(1f))
                            TextButton(onClick = { vm.clearRecent() }) { Text("Clear") }
                        }
                    }
                    item {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            recent.forEach { r ->
                                SuggestionChip(onClick = {
                                    done()
                                    if (r.isQuick) query = r.q!!
                                    vm.repeat(r)
                                }, label = { Text(r.label) })
                            }
                        }
                    }
                } else {
                    item {
                        Text(
                            "Search past flights from skyhistory.eu: a registration (SE-MKG), callsign (SAS579), " +
                                "ICAO hex (4AB567) or type (A20N). Use the filter button for dates.",
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(8.dp),
                        )
                    }
                }
                return@LazyColumn
            }

            item {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
                    SectionTitle(
                        buildString {
                            append("%,d flights".format(search.total).replace(',', ' '))
                            search.type?.let { append(" · by $it") }
                        },
                        Modifier.weight(1f),
                    )
                    TextButton(onClick = vm::clearSearch) { Text("Clear") }
                }
            }
            search.error?.let { item { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(8.dp)) } }
            search.aircraft?.let { ac ->
                item { AircraftCard(ac, onClick = { vm.openAircraft(ac.icao) }) }
            }
            items(search.flights, key = { "f" + it.id }) { f ->
                FlightRow(f, showAircraft = search.aircraft == null, onClick = { vm.openFlight(f) })
            }
            if (search.loading) item { Box(Modifier.fillMaxWidth().padding(16.dp), Alignment.Center) { CircularProgressIndicator() } }
        }
    }
}

/** ICAO / callsign / type (with suggestions) and a day or a date range. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun AdvancedPanel(types: List<AircraftType>, onNeedTypes: () -> Unit, onSearch: (AdvancedQuery) -> Unit) {
    var icao by rememberSaveable { mutableStateOf("") }
    var callsign by rememberSaveable { mutableStateOf("") }
    var type by rememberSaveable { mutableStateOf("") }
    var day by rememberSaveable { mutableStateOf<String?>(null) }
    var from by rememberSaveable { mutableStateOf<String?>(null) }
    var to by rememberSaveable { mutableStateOf<String?>(null) }
    var pickDay by remember { mutableStateOf(false) }
    var pickRange by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { onNeedTypes() }

    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(icao, { icao = it }, Modifier.weight(1f), label = { Text("ICAO hex") }, singleLine = true)
                OutlinedTextField(callsign, { callsign = it }, Modifier.weight(1f), label = { Text("Callsign") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters))
            }
            OutlinedTextField(type, { type = it }, Modifier.fillMaxWidth(), label = { Text("Type (e.g. A20N)") }, singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters))
            val suggestions = remember(type, types) {
                if (type.length < 2) emptyList() else types.filter {
                    it.typeCode.startsWith(type, true) || it.description?.contains(type, true) == true
                }.sortedByDescending { it.aircraftCount }.take(6)
            }
            if (suggestions.isNotEmpty() && suggestions.none { it.typeCode.equals(type, true) }) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    suggestions.forEach { t ->
                        SuggestionChip(onClick = { type = t.typeCode }, label = { Text("${t.typeCode} · ${t.description ?: ""}", maxLines = 1) })
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(onClick = { pickDay = true }) {
                    Icon(painterResource(AppIcons.Calendar), null, Modifier.size(16.dp))
                    Text(day ?: "Day", Modifier.padding(start = 6.dp))
                }
                OutlinedButton(onClick = { pickRange = true }) {
                    Text(if (from != null) "$from – ${to ?: "…"}" else "Date range")
                }
                if (day != null || from != null) TextButton(onClick = { day = null; from = null; to = null }) { Text("Any date") }
            }
            FilledTonalButton(
                onClick = {
                    onSearch(AdvancedQuery(icao, callsign, type, day?.let(LocalDate::parse), from?.let(LocalDate::parse), to?.let(LocalDate::parse)))
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Search") }
            Text("A date needs an ICAO, callsign or type. A range can be at most a year.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }

    if (pickDay) {
        val st = rememberDatePickerState()
        DatePickerDialog(
            onDismissRequest = { pickDay = false },
            confirmButton = {
                TextButton(onClick = {
                    st.selectedDateMillis?.let { day = utcDate(it).toString(); from = null; to = null }
                    pickDay = false
                }) { Text("OK") }
            },
        ) { DatePicker(st) }
    }
    if (pickRange) {
        val st = rememberDateRangePickerState()
        DatePickerDialog(
            onDismissRequest = { pickRange = false },
            confirmButton = {
                TextButton(onClick = {
                    st.selectedStartDateMillis?.let { from = utcDate(it).toString(); day = null }
                    st.selectedEndDateMillis?.let { to = utcDate(it).toString() }
                    pickRange = false
                }) { Text("OK") }
            },
        ) { DateRangePicker(st, Modifier.weight(1f)) }
    }
}

/** An aircraft's flights on one (UTC) day, with previous/next day and a date picker. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AircraftPage(
    page: AircraftPageState,
    onBack: () -> Unit,
    onDay: (LocalDate) -> Unit,
    onFlight: (Flight) -> Unit,
    bottomPadding: Dp,
) {
    var pick by remember { mutableStateOf(false) }
    val info = page.info
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(info?.registration ?: page.icao.uppercase()) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(painterResource(AppIcons.Back), "Back") } },
            )
        },
        contentWindowInsets = WindowInsets.statusBars,
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = bottomPadding),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            page.photo?.let { p ->
                item {
                    val uri = LocalUriHandler.current
                    Box(Modifier.fillMaxWidth().aspectRatio(1.5f).clip(RoundedCornerShape(12.dp)).clickable { runCatching { uri.openUri(p.link) } }) {
                        AsyncImage(p.largeUrl, "Photo of the aircraft", Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                        Text("© ${p.photographer} · planespotters.net", style = MaterialTheme.typography.labelSmall,
                            color = androidx.compose.ui.graphics.Color.White,
                            modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp))
                    }
                }
            }
            item {
                Column(Modifier.padding(horizontal = 4.dp)) {
                    Text(info?.description ?: info?.typeCode ?: "Unknown aircraft", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Text(
                        listOfNotNull(info?.typeCode, "HEX " + page.icao.uppercase(), IcaoCountry.of(page.icao)).joinToString(" · "),
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            item {
                Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
                    Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { page.date?.let { onDay(it.minusDays(1)) } }, enabled = page.date != null) {
                            Icon(painterResource(AppIcons.ChevronLeft), "Previous day")
                        }
                        Row(
                            Modifier.weight(1f).clip(RoundedCornerShape(8.dp)).clickable { pick = true }.padding(8.dp),
                            horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(painterResource(AppIcons.Calendar), null, Modifier.size(16.dp))
                            Text(page.date?.let { HistoryFormat.day(it) } ?: "No flights found",
                                style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(start = 8.dp))
                        }
                        IconButton(onClick = { page.date?.let { onDay(it.plusDays(1)) } }, enabled = page.date != null) {
                            Icon(painterResource(AppIcons.ChevronRight), "Next day")
                        }
                    }
                }
            }
            when {
                page.loading -> item { Box(Modifier.fillMaxWidth().padding(16.dp), Alignment.Center) { CircularProgressIndicator() } }
                page.error != null -> item { Text(page.error, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(8.dp)) }
                page.flights.isEmpty() && page.date != null ->
                    item { Text("No flights this day (UTC).", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(8.dp)) }
            }
            items(page.flights, key = { "f" + it.id }) { f -> FlightRow(f, showAircraft = false, onClick = { onFlight(f) }) }
        }
    }

    if (pick) {
        val st = rememberDatePickerState(initialSelectedDateMillis = page.date?.atStartOfDay(ZoneOffset.UTC)?.toInstant()?.toEpochMilli())
        DatePickerDialog(
            onDismissRequest = { pick = false },
            confirmButton = { TextButton(onClick = { st.selectedDateMillis?.let { onDay(utcDate(it)) }; pick = false }) { Text("OK") } },
        ) { DatePicker(st) }
    }
}

@Composable
private fun AircraftCard(ac: AircraftInfo, onClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.secondaryContainer,
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).clickable(onClick = onClick),
    ) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(AppIcons.Plane), null, Modifier.size(24.dp))
            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                Text(listOfNotNull(ac.registration, ac.typeCode).joinToString(" · ").ifEmpty { ac.icao.uppercase() },
                    style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(listOfNotNull(ac.description, "HEX " + ac.icao.uppercase()).joinToString(" · "), style = MaterialTheme.typography.bodySmall)
            }
            Text("Flights by day", style = MaterialTheme.typography.labelMedium)
            Icon(painterResource(AppIcons.ChevronRight), null, Modifier.size(18.dp))
        }
    }
}

@Composable
private fun FlightRow(f: Flight, showAircraft: Boolean, onClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable(onClick = onClick),
    ) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(f.callsign ?: "—", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    if (f.isLive) {
                        Text(" LIVE", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    }
                }
                if (showAircraft) {
                    Text(listOfNotNull(f.registration, f.typeCode, f.description).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(HistoryFormat.day(f.firstSeen.atZone(java.time.ZoneId.systemDefault()).toLocalDate()),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(HistoryFormat.times(f) + " · " + HistoryFormat.duration(f.duration),
                    style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
            }
        }
    }
}

/**
 * What to do with a flight: show it on our map (only if our receiver heard it), or open it on
 * a public tracker in the browser (clearly marked as web links).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FlightActionsSheet(
    fa: FlightActionsState,
    showAircraftLink: Boolean,
    onDismiss: () -> Unit,
    onShowOnMap: (Flight) -> Unit,
    onOpenAircraft: (Flight) -> Unit,
) {
    val f = fa.flight
    val uri = LocalUriHandler.current
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp).navigationBarsPadding()) {
            Text(listOfNotNull(f.callsign, f.registration).joinToString(" · ").ifEmpty { f.icao.uppercase() },
                style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Text(HistoryFormat.dayAndTimes(f) + " · " + HistoryFormat.duration(f.duration),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(listOfNotNull(f.typeCode, f.description).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

            SectionTitle("In the app", Modifier.padding(top = 12.dp))
            ActionRow(
                icon = AppIcons.Route,
                title = "Show track on map",
                subtitle = when (fa.hasTrace) {
                    null -> "Checking your receiver…"
                    true -> "From your receiver"
                    false -> "Not heard by your receiver that day"
                },
                enabled = fa.hasTrace == true,
                loading = fa.hasTrace == null,
                onClick = { onShowOnMap(f) },
            )
            if (showAircraftLink) {
                ActionRow(AppIcons.Plane, "All flights of ${f.registration ?: f.icao.uppercase()}", "Flights by day", onClick = { onOpenAircraft(f) })
            }

            SectionTitle("Web (opens in browser)", Modifier.padding(top = 12.dp))
            ActionRow(AppIcons.ExternalLink, "adsb.lol", "Replay this flight · adsb.lol", external = true,
                onClick = { runCatching { uri.openUri(SkyHistoryApi.replayUrl("https://adsb.lol", f)) } })
            ActionRow(AppIcons.ExternalLink, "ADS-B Exchange", "Replay this flight · globe.adsbexchange.com", external = true,
                onClick = { runCatching { uri.openUri(SkyHistoryApi.replayUrl("https://globe.adsbexchange.com", f)) } })
        }
    }
}

@Composable
private fun ActionRow(
    icon: Int, title: String, subtitle: String, enabled: Boolean = true, loading: Boolean = false,
    external: Boolean = false, onClick: () -> Unit,
) {
    val alpha = if (enabled) 1f else 0.45f
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(enabled = enabled, onClick = onClick)
            .padding(vertical = 10.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(24.dp), Alignment.Center) {
            if (loading) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            else Icon(painterResource(icon), null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary.copy(alpha = alpha))
        }
        Column(Modifier.weight(1f).padding(start = 14.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface.copy(alpha = alpha))
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = alpha))
        }
        if (external) Text("↗", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(text.uppercase(), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier.padding(start = 4.dp, top = 4.dp, bottom = 2.dp))
}

/** Material date pickers return UTC midnight millis. */
private fun utcDate(millis: Long): LocalDate = Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate()

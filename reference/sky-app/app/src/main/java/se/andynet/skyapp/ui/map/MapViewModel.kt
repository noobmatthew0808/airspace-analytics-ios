package se.andynet.skyapp.ui.map

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import se.andynet.skyapp.data.adsb.ChunkHistory
import se.andynet.skyapp.ui.history.HistoryTrack
import se.andynet.skyapp.data.photos.Photo
import se.andynet.skyapp.data.photos.Planespotters
import se.andynet.skyapp.data.routes.Route
import se.andynet.skyapp.data.routes.RouteService
import se.andynet.skyapp.data.AppSettings
import se.andynet.skyapp.data.ActiveFilter
import se.andynet.skyapp.data.MapFilter
import se.andynet.skyapp.data.SavedFilter
import kotlinx.coroutines.flow.combine
import se.andynet.skyapp.data.SettingsRepository
import se.andynet.skyapp.data.adsb.AdsbApi
import se.andynet.skyapp.data.adsb.Aircraft
import se.andynet.skyapp.data.adsb.Receiver
import se.andynet.skyapp.data.adsb.TrailPoint

data class CameraState(val lat: Double, val lon: Double, val zoom: Double, val bearing: Double)

data class MapUiState(
    val receiver: Receiver? = null,
    /** Aircraft with a position fresh enough to draw. */
    val aircraft: List<Aircraft> = emptyList(),
    /** Recent positions per hex, oldest first, limited to the trail setting. */
    val trails: Map<String, List<TrailPoint>> = emptyMap(),
    val selectedHex: String? = null,
    /** Full recent track of the selected aircraft (server trace + live points). */
    val selectedTrail: List<TrailPoint> = emptyList(),
    /** Known routes by normalized callsign (adsb.im). */
    val routes: Map<String, Route> = emptyMap(),
    /** Photo of the selected aircraft, once loaded (null: none or not yet). */
    val selectedPhoto: Photo? = null,
    /** A past flight shown instead of live traffic (from the History tab), or null. */
    val historyTrack: HistoryTrack? = null,
    val lastSuccessMs: Long = 0,
    val error: String? = null,
    val totalAircraft: Int = 0,
    /** A short message shown over the map, e.g. when an alert's aircraft can't be found. */
    val notice: String? = null,
) {
    val selected: Aircraft? get() = selectedHex?.let { h -> aircraft.firstOrNull { it.hex == h } }

    fun routeOf(a: Aircraft): Route? = RouteService.normalize(a.callsign)?.let { routes[it] }
}

class MapViewModel(private val settingsRepo: SettingsRepository) : ViewModel() {

    val settings: StateFlow<AppSettings> =
        settingsRepo.settings.stateIn(viewModelScope, SharingStarted.Eagerly, AppSettings())

    private val api = AdsbApi { settings.value.adsbUrl }

    private val _state = MutableStateFlow(MapUiState())
    val state: StateFlow<MapUiState> = _state.asStateFlow()

    /** The map filter. Changed here at once, saved in the background. */
    private val _filter = MutableStateFlow(MapFilter())
    val filter: StateFlow<MapFilter> = _filter.asStateFlow()
    private var filterSave: Job? = null

    /** Named filters from the rule editor. */
    val savedFilters: StateFlow<List<SavedFilter>> =
        settingsRepo.savedFilters.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** The quick filter and the saved filters that are on, ready to test aircraft. */
    val activeFilter: StateFlow<ActiveFilter> = combine(_filter, savedFilters) { q, s -> ActiveFilter(q, s) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, ActiveFilter.NONE)

    /** The saved filter open in the editor (a new one has an id not in [savedFilters]), or null. */
    private val _editing = MutableStateFlow<SavedFilter?>(null)
    val editing: StateFlow<SavedFilter?> = _editing.asStateFlow()

    /** Whether the filter sheet is open (opened from the nav bar). */
    private val _filtersOpen = MutableStateFlow(false)
    val filtersOpen: StateFlow<Boolean> = _filtersOpen.asStateFlow()

    /** Aircraft the map should move to (from the filter sheet's search). */
    private val _focus = MutableSharedFlow<String>(extraBufferCapacity = 1)
    val focus: SharedFlow<String> = _focus.asSharedFlow()

    /** Last camera, so the map comes back where it was after switching tabs. */
    var camera: CameraState? = null

    private val history = ChunkHistory { settings.value.adsbUrl }
    private val routeService = RouteService()
    private val planespotters = Planespotters()
    private var photoJob: Job? = null

    private val trails = HashMap<String, ArrayDeque<TrailPoint>>()
    private var traceJob: Job? = null

    /** Aircraft already checked against the icon table this session (each counted once). */
    private val iconChecked = HashSet<String>()
    /** Unknown types not yet saved: type → (desc, category, aircraft count). */
    private val pendingUnknown = HashMap<String, Triple<String?, String?, Int>>()
    private var lastUnknownFlushMs = 0L

    /** Server time of the last successful poll. */
    private var lastPollT: Double? = null
    /** Trails are complete from this time on (live polls plus filled-in history). */
    private var coveredFrom: Double? = null
    /** Backfills run one at a time, in order. */
    private val backfillLock = Mutex()

    init {
        viewModelScope.launch { _filter.value = settingsRepo.mapFilter.first() }
        viewModelScope.launch { routeService.routes.collect { r -> _state.update { it.copy(routes = r) } } }
        // A longer trail setting needs older history than we have.
        viewModelScope.launch {
            settings.map { it.trailSeconds }.distinctUntilChanged().collect { secs ->
                val now = lastPollT ?: return@collect
                val from = coveredFrom ?: return@collect
                if (secs > 0 && now - secs < from) backfill(now - secs, from)
            }
        }
    }

    /** Polls while the caller's coroutine is active (the map screen runs it while STARTED). */
    suspend fun runPolling() {
        var failures = 0
        while (true) {
            try {
                val receiver = _state.value.receiver ?: api.receiver().also { r ->
                    _state.update { it.copy(receiver = r) }
                }
                val (now, list) = api.aircraft()
                applyPoll(now, list)
                failures = 0
                // Routes for everything on the map, batched. Runs alongside polling.
                for (a in _state.value.aircraft) routeService.request(a.callsign, a.lat, a.lon)
                viewModelScope.launch { routeService.pump() }
                delay(receiver.refreshMs)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failures++
                Log.w(TAG, "poll failed ($failures)", e)
                _state.update { it.copy(error = e.message ?: e.javaClass.simpleName) }
                // Back off gently: 1 s, 2 s, 4 s … capped at 10 s.
                delay((1000L shl (failures - 1).coerceAtMost(4)).coerceAtMost(10_000))
            }
        }
    }

    private fun applyPoll(now: Double, list: List<Aircraft>) {
        // First poll: fill the trail window from history. After a gap (app was in the
        // background, network trouble): fill just the gap. Live points keep coming meanwhile.
        val prev = lastPollT
        lastPollT = now
        val keep = settings.value.trailSeconds
        when {
            prev == null && keep > 0 -> backfill(now - keep, now)
            prev == null -> coveredFrom = now
            now - prev > GAP_S && keep > 0 -> backfill(maxOf(prev, now - keep), now)
        }
        // The selected aircraft's full track gets the gap filled the same way.
        if (prev != null && now - prev > GAP_S) _state.value.selectedHex?.let(::loadTrace)

        val showGround = settings.value.showGroundObjects
        val visible = list.filter {
            it.hasPosition && (it.seenPos ?: 0.0) < MAX_POSITION_AGE_S && (showGround || !it.isNonAircraft)
        }
        val keepSeconds = settings.value.trailSeconds
        val selectedHex = _state.value.selectedHex
        var selectedTrail = _state.value.selectedTrail

        collectUnknownTypes(visible)

        for (a in visible) {
            val p = TrailPoint(a.lat!!, a.lon!!, a.altitude, a.onGround, now - (a.seenPos ?: 0.0))
            val q = trails.getOrPut(a.hex) { ArrayDeque() }
            val last = q.lastOrNull()
            if (last == null || last.lat != p.lat || last.lon != p.lon) q.addLast(p)
            if (a.hex == selectedHex) {
                val sl = selectedTrail.lastOrNull()
                if (sl == null || (p.t > sl.t && (sl.lat != p.lat || sl.lon != p.lon))) selectedTrail = selectedTrail + p
            }
        }
        // Drop old points, and trails of aircraft that have gone.
        val cutoff = now - keepSeconds
        val it = trails.entries.iterator()
        while (it.hasNext()) {
            val (_, q) = it.next()
            while (q.isNotEmpty() && q.first().t < cutoff) q.removeFirst()
            if (q.isEmpty()) it.remove()
        }

        _state.update { s ->
            s.copy(
                aircraft = visible,
                trails = trailSnapshot(keepSeconds),
                selectedTrail = selectedTrail,
                lastSuccessMs = System.currentTimeMillis(),
                error = null,
                totalAircraft = list.size,
            )
        }
        pendingFocus?.let { (hex, until) ->
            when {
                visible.any { it.hex == hex } -> { pendingFocus = null; focusOn(hex) }
                System.currentTimeMillis() > until -> {
                    pendingFocus = null
                    val who = list.firstOrNull { it.hex == hex }?.let { it.registration ?: it.callsign } ?: hex.uppercase()
                    _state.update { it.copy(notice = "$who isn't on the map right now (no position)") }
                }
            }
        }
    }

    /** Notes types the icon table doesn't know; saved at most every 30 s. */
    private fun collectUnknownTypes(visible: List<Aircraft>) {
        for (a in visible) {
            if (!iconChecked.add(a.hex)) continue
            val type = a.typeCode?.trim()?.uppercase()?.ifEmpty { null } ?: continue
            if (AircraftIcons.classify(type, a.category).source == IconSource.TABLE) continue
            val old = pendingUnknown[type]
            pendingUnknown[type] = Triple(a.description, a.category, (old?.third ?: 0) + 1)
        }
        val now = System.currentTimeMillis()
        if (pendingUnknown.isNotEmpty() && now - lastUnknownFlushMs > 30_000) {
            val batch = HashMap(pendingUnknown)
            pendingUnknown.clear()
            lastUnknownFlushMs = now
            viewModelScope.launch { settingsRepo.addUnknownTypes(batch) }
        }
    }

    private fun trailSnapshot(keepSeconds: Int) =
        if (keepSeconds > 0) trails.mapValues { (_, q) -> q.toList() } else emptyMap()

    /**
     * Fills trails between [fromT] and [toT] from tar1090's history chunks,
     * only for aircraft on the map right now. Runs in the background; failures just leave
     * the trails as they were.
     */
    private fun backfill(fromT: Double, toT: Double) {
        viewModelScope.launch {
            backfillLock.withLock {
                try {
                    val refs = history.index()
                        // Named chunks end at endT; current_* hold the newest minutes.
                        .filter { it.endT == null || it.endT >= fromT }
                    val parts = coroutineScope {
                        refs.map { r -> async { history.points(r.name, fromT, toT) } }.awaitAll()
                    }
                    mergeHistory(parts)
                    coveredFrom = minOf(coveredFrom ?: fromT, fromT)
                    Log.i(TAG, "backfilled ${toT - fromT}s from ${refs.size} chunks")
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "backfill failed", e)
                    if (coveredFrom == null) coveredFrom = toT
                }
            }
        }
    }

    private fun mergeHistory(parts: List<Map<String, List<TrailPoint>>>) {
        val onMap = _state.value.aircraft.mapTo(HashSet()) { it.hex }
        val byHex = HashMap<String, MutableList<TrailPoint>>()
        for (part in parts) for ((hex, pts) in part) if (hex in onMap) byHex.getOrPut(hex) { ArrayList() } += pts
        for ((hex, pts) in byHex) {
            val merged = (trails[hex].orEmpty() + pts).sortedBy { it.t }
            // Drop near-duplicates: the same position, or two points within half a second.
            val q = ArrayDeque<TrailPoint>(merged.size)
            for (p in merged) {
                val last = q.lastOrNull()
                if (last != null && (p.t - last.t < 0.5 || (last.lat == p.lat && last.lon == p.lon))) continue
                q.addLast(p)
            }
            trails[hex] = q
        }
        val keep = settings.value.trailSeconds
        val cutoff = (lastPollT ?: return) - keep
        trails.values.forEach { q -> while (q.isNotEmpty() && q.first().t < cutoff) q.removeFirst() }
        _state.update { it.copy(trails = trailSnapshot(keep)) }
    }

    fun setFilter(f: MapFilter) {
        _filter.value = f
        filterSave?.cancel()
        filterSave = viewModelScope.launch { delay(500); settingsRepo.setMapFilter(f) }
    }

    fun setFiltersOpen(open: Boolean) { _filtersOpen.value = open }

    /** Clears the quick filter and switches every saved filter off (the pill's ✕). */
    fun clearAllFilters() {
        setFilter(MapFilter())
        viewModelScope.launch { savedFilters.value.filter { it.enabled }.forEach { settingsRepo.putSavedFilter(it.copy(enabled = false)) } }
    }

    /** Opens the editor on [f] (null: a new filter). The sheet closes meanwhile. */
    fun editFilter(f: SavedFilter?) {
        _filtersOpen.value = false
        _editing.value = f ?: SavedFilter()
    }

    /** Closes the editor and goes back to the filter sheet. */
    fun closeEditor() {
        _editing.value = null
        _filtersOpen.value = true
    }

    fun saveFilter(f: SavedFilter) {
        viewModelScope.launch { settingsRepo.putSavedFilter(f) }
        closeEditor()
    }

    fun deleteFilter(id: String) {
        viewModelScope.launch { settingsRepo.deleteSavedFilter(id) }
        closeEditor()
    }

    fun setFilterEnabled(f: SavedFilter, on: Boolean) {
        viewModelScope.launch { settingsRepo.putSavedFilter(f.copy(enabled = on)) }
    }

    /** An aircraft to select once it shows up on the map (from a notification), and until when. */
    private var pendingFocus: Pair<String, Long>? = null

    /**
     * Selects [hex] and moves the map to it on the next poll, or as soon as it shows up within
     * 20 s. Always waits for a fresh poll: while the map was hidden its data is old, and the
     * plane may have moved on or left. If it doesn't show up, the map says so.
     */
    fun focusWhenSeen(hex: String) {
        pendingFocus = hex.lowercase() to System.currentTimeMillis() + 20_000
    }

    fun clearNotice() = _state.update { it.copy(notice = null) }

    /** Selects an aircraft and moves the map to it. */
    fun focusOn(hex: String) {
        select(hex)
        _focus.tryEmit(hex)
    }

    /** Shows a past flight's track on the map (live traffic is hidden meanwhile). */
    fun showHistory(track: HistoryTrack) {
        select(null)
        _state.update { it.copy(historyTrack = track) }
    }

    fun clearHistory() = _state.update { it.copy(historyTrack = null) }

    /** The map layers sheet. */
    private val _layersOpen = MutableStateFlow(false)
    val layersOpen: StateFlow<Boolean> = _layersOpen.asStateFlow()
    fun setLayersOpen(open: Boolean) { _layersOpen.value = open }

    fun setMapStyle(style: se.andynet.skyapp.data.MapStyle) = viewModelScope.launch { settingsRepo.setMapStyle(style) }
    fun setAipEnabled(on: Boolean) = viewModelScope.launch { settingsRepo.setAipEnabled(on) }
    fun setAipCategories(c: Set<se.andynet.skyapp.data.AipCategory>) = viewModelScope.launch { settingsRepo.setAipCategories(c) }
    fun setAipOpacity(o: Float) = viewModelScope.launch { settingsRepo.setAipOpacity(o) }

    /** The map keeps the selected aircraft in the middle. Off when the selection changes. */
    private val _following = MutableStateFlow(false)
    val following: StateFlow<Boolean> = _following.asStateFlow()

    fun setFollowing(on: Boolean) {
        _following.value = on && _state.value.selectedHex != null
    }

    fun select(hex: String?) {
        if (hex == _state.value.selectedHex) return
        _following.value = false
        traceJob?.cancel()
        val live = hex?.let { trails[it]?.toList() }.orEmpty()
        _state.update { it.copy(selectedHex = hex, selectedTrail = live, selectedPhoto = null) }
        photoJob?.cancel()
        if (hex != null) photoJob = viewModelScope.launch {
            val photo = runCatching { planespotters.photo(hex) }
                .onFailure { e -> if (e !is CancellationException) Log.w(TAG, "photo $hex failed", e) }
                .getOrNull() ?: return@launch
            _state.update { if (it.selectedHex == hex) it.copy(selectedPhoto = photo) else it }
        }
        if (hex != null) loadTrace(hex)
    }

    /** Loads [hex]'s recent track from the server, under the live points newer than it. */
    private fun loadTrace(hex: String) {
        if (_state.value.receiver?.haveTraces == false) return
        traceJob?.cancel()
        traceJob = viewModelScope.launch {
            val trace = runCatching { api.recentTrace(hex) }
                .onFailure { e -> if (e !is CancellationException) Log.w(TAG, "trace $hex failed", e) }
                .getOrNull() ?: return@launch
            _state.update { s ->
                if (s.selectedHex != hex) return@update s
                // Server trace first, then live points newer than its end.
                val end = trace.lastOrNull()?.t ?: 0.0
                s.copy(selectedTrail = trace + s.selectedTrail.filter { it.t > end })
            }
        }
    }

    companion object {
        private const val TAG = "MapViewModel"
        /** Hide aircraft whose last position is older than this. */
        const val MAX_POSITION_AGE_S = 60.0
        /** A pause between polls longer than this is filled from history. */
        const val GAP_S = 15.0
    }
}

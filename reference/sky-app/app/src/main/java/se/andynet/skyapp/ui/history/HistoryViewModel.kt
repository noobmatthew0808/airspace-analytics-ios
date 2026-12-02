package se.andynet.skyapp.ui.history

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import se.andynet.skyapp.data.AppSettings
import se.andynet.skyapp.data.RecentSearch
import se.andynet.skyapp.data.SettingsRepository
import se.andynet.skyapp.data.adsb.AdsbApi
import se.andynet.skyapp.data.adsb.TrailPoint
import se.andynet.skyapp.data.history.AdvancedQuery
import se.andynet.skyapp.data.history.AircraftInfo
import se.andynet.skyapp.data.history.AircraftType
import se.andynet.skyapp.data.history.Flight
import se.andynet.skyapp.data.history.SkyHistoryApi
import se.andynet.skyapp.data.photos.Photo
import se.andynet.skyapp.data.photos.Planespotters
import java.time.LocalDate

/** A past flight's track to draw on the map (from our own receiver's globe_history). */
data class HistoryTrack(val title: String, val subtitle: String, val points: List<TrailPoint>, val typeCode: String? = null)

data class SearchState(
    val description: String = "",
    val type: String? = null,
    val total: Int = 0,
    val flights: List<Flight> = emptyList(),
    val aircraft: AircraftInfo? = null,
    val loading: Boolean = false,
    val error: String? = null,
)

data class AircraftPageState(
    val icao: String,
    val info: AircraftInfo? = null,
    val photo: Photo? = null,
    val date: LocalDate? = null,
    val flights: List<Flight> = emptyList(),
    val loading: Boolean = true,
    val error: String? = null,
)

/** The flight whose actions are shown. [hasTrace]: null while checking our receiver. */
data class FlightActionsState(val flight: Flight, val hasTrace: Boolean? = null)

data class HistoryUiState(
    val search: SearchState? = null,
    /** Non-null when the aircraft page is open (on top of the search). */
    val aircraftPage: AircraftPageState? = null,
    val flightActions: FlightActionsState? = null,
    val types: List<AircraftType> = emptyList(),
)

class HistoryViewModel(private val settingsRepo: SettingsRepository) : ViewModel() {

    private val settings: StateFlow<AppSettings> =
        settingsRepo.settings.stateIn(viewModelScope, SharingStarted.Eagerly, AppSettings())
    private val api = SkyHistoryApi { settings.value.historyUrl }
    private val adsb = AdsbApi { settings.value.adsbUrl }
    private val planespotters = Planespotters()

    val recent: StateFlow<List<RecentSearch>> =
        settingsRepo.recentSearches.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    private val _state = MutableStateFlow(HistoryUiState())
    val state: StateFlow<HistoryUiState> = _state.asStateFlow()

    /** What "load more" continues. */
    private var lastQuick: String? = null
    private var lastAdvanced: AdvancedQuery? = null
    private var searchJob: Job? = null
    /** Day traces from our receiver, by "icao/date" (null = not heard that day). */
    private val traceCache = HashMap<String, List<TrailPoint>?>()

    fun quickSearch(q: String) {
        val query = q.trim().ifEmpty { return }
        lastQuick = query; lastAdvanced = null
        viewModelScope.launch { settingsRepo.addRecentSearch(RecentSearch(q = query)) }
        runSearch(query, reset = true) { off -> api.search(query, off) }
    }

    fun advancedSearch(a: AdvancedQuery) {
        if (a.isEmpty) {
            _state.update { it.copy(search = SearchState(error = "Enter an ICAO, callsign or type")) }; return
        }
        lastAdvanced = a; lastQuick = null
        viewModelScope.launch { settingsRepo.addRecentSearch(RecentSearch.of(a)) }
        runSearch(RecentSearch.of(a).label, reset = true) { off -> api.advanced(a, off) }
    }

    fun repeat(r: RecentSearch) = if (r.isQuick) quickSearch(r.q!!) else advancedSearch(r.toAdvanced())

    fun clearRecent() = viewModelScope.launch { settingsRepo.clearRecentSearches() }

    fun loadMore() {
        val s = _state.value.search ?: return
        if (s.loading || s.flights.size >= s.total) return
        val off = s.flights.size
        lastQuick?.let { q -> runSearch(s.description, reset = false) { api.search(q, off) } }
            ?: lastAdvanced?.let { a -> runSearch(s.description, reset = false) { api.advanced(a, off) } }
    }

    fun clearSearch() {
        searchJob?.cancel()
        lastQuick = null; lastAdvanced = null
        _state.update { it.copy(search = null) }
    }

    private fun runSearch(description: String, reset: Boolean, fetch: suspend (Int) -> se.andynet.skyapp.data.history.SearchPage) {
        searchJob?.cancel()
        _state.update { st ->
            val prev = if (reset) SearchState(description = description) else st.search ?: SearchState(description = description)
            st.copy(search = prev.copy(loading = true, error = null))
        }
        searchJob = viewModelScope.launch {
            try {
                val off = if (reset) 0 else _state.value.search?.flights?.size ?: 0
                val page = fetch(off)
                _state.update { st ->
                    val prev = st.search ?: SearchState(description = description)
                    st.copy(
                        search = prev.copy(
                            type = page.type ?: prev.type,
                            total = page.total,
                            flights = if (reset) page.flights else prev.flights + page.flights,
                            aircraft = page.aircraft ?: if (reset) null else prev.aircraft,
                            loading = false,
                        )
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "search failed", e)
                _state.update { st -> st.copy(search = st.search?.copy(loading = false, error = e.message ?: "Search failed")) }
            }
        }
    }

    /** Loads the type list once, for autocomplete in advanced search. */
    fun ensureTypes() {
        if (_state.value.types.isNotEmpty()) return
        viewModelScope.launch {
            runCatching { api.aircraftTypes() }.onSuccess { t -> _state.update { it.copy(types = t) } }
        }
    }

    /** Opens the aircraft page on [date], or on the day of its latest flight. */
    fun openAircraft(icao: String, date: LocalDate? = null) {
        val hex = icao.lowercase()
        _state.update { it.copy(aircraftPage = AircraftPageState(icao = hex, date = date), flightActions = null) }
        viewModelScope.launch {
            try {
                val (info, latest) = api.aircraft(hex)
                val day = date ?: latest.firstOrNull()?.date
                _state.update { st -> st.copy(aircraftPage = st.aircraftPage?.takeIf { it.icao == hex }?.copy(info = info, date = day)) }
                if (day != null) loadDay(hex, day) else
                    _state.update { st -> st.copy(aircraftPage = st.aircraftPage?.copy(loading = false)) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "aircraft failed", e)
                _state.update { st -> st.copy(aircraftPage = st.aircraftPage?.copy(loading = false, error = e.message)) }
            }
        }
        viewModelScope.launch {
            val photo = runCatching { planespotters.photo(hex) }.getOrNull() ?: return@launch
            _state.update { st -> st.copy(aircraftPage = st.aircraftPage?.takeIf { it.icao == hex }?.copy(photo = photo)) }
        }
    }

    fun closeAircraft() = _state.update { it.copy(aircraftPage = null) }

    fun setDay(date: LocalDate) {
        val page = _state.value.aircraftPage ?: return
        _state.update { it.copy(aircraftPage = page.copy(date = date, loading = true, flights = emptyList(), error = null)) }
        viewModelScope.launch { loadDay(page.icao, date) }
    }

    private suspend fun loadDay(icao: String, date: LocalDate) {
        try {
            val flights = api.flightsOn(icao, date)
            _state.update { st ->
                st.copy(aircraftPage = st.aircraftPage?.takeIf { it.icao == icao && it.date == date }
                    ?.copy(flights = flights, loading = false) ?: st.aircraftPage)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _state.update { st -> st.copy(aircraftPage = st.aircraftPage?.copy(loading = false, error = e.message)) }
        }
    }

    /** Shows a flight's actions and checks whether our receiver has its track. */
    fun openFlight(f: Flight) {
        _state.update { it.copy(flightActions = FlightActionsState(f)) }
        viewModelScope.launch {
            val points = dayTrace(f.icao, f.date)
            _state.update { st ->
                st.copy(flightActions = st.flightActions?.takeIf { it.flight == f }?.copy(hasTrace = points.inWindow(f).size >= 2))
            }
        }
    }

    fun closeFlight() = _state.update { it.copy(flightActions = null) }

    /** Loads [f]'s track and hands it to [onReady] (on the main thread) if our receiver has it. */
    fun loadTrack(f: Flight, onReady: (HistoryTrack) -> Unit) {
        viewModelScope.launch { trackFor(f)?.let(onReady) }
    }

    /** The flight's track from our receiver, cut to its time window. */
    suspend fun trackFor(f: Flight): HistoryTrack? {
        val pts = dayTrace(f.icao, f.date).inWindow(f).takeIf { it.size >= 2 } ?: return null
        return HistoryTrack(
            title = listOfNotNull(f.callsign, f.registration).joinToString(" · ").ifEmpty { f.icao.uppercase() },
            subtitle = HistoryFormat.dayAndTimes(f),
            points = pts,
            typeCode = f.typeCode,
        )
    }

    private suspend fun dayTrace(icao: String, date: LocalDate): List<TrailPoint>? {
        val key = "${icao.lowercase()}/$date"
        if (traceCache.containsKey(key)) return traceCache[key]
        return try {
            adsb.historyTrace(icao, date).also { traceCache[key] = it }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "trace $key failed", e)
            null
        }
    }

    private fun List<TrailPoint>?.inWindow(f: Flight): List<TrailPoint> {
        val from = f.firstSeen.epochSecond - 60.0
        val to = f.lastSeen.epochSecond + 60.0
        return this.orEmpty().filter { it.t in from..to }
    }

    companion object {
        private const val TAG = "HistoryViewModel"
    }
}

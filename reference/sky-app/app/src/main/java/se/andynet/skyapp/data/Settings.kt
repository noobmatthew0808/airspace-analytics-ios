package se.andynet.skyapp.data

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

enum class ThemeMode { AUTO, LIGHT, DARK }

/** Fields that can be shown in an aircraft's map label, in display order. */
enum class LabelField(val title: String) {
    CALLSIGN("Callsign"),
    ROUTE("Route"),
    REGISTRATION("Registration"),
    TYPE("Type"),
    ALTITUDE("Altitude"),
    SPEED("Speed"),
    VERTICAL_RATE("Vertical rate"),
    SQUAWK("Squawk"),
}

enum class LabelPreset(val title: String, val fields: Set<LabelField>) {
    NONE("None", emptySet()),
    MINIMAL("Minimal", setOf(LabelField.CALLSIGN)),
    STANDARD("Standard", setOf(LabelField.CALLSIGN, LabelField.ALTITUDE)),
    DETAILED("Detailed", setOf(LabelField.CALLSIGN, LabelField.ROUTE, LabelField.TYPE, LabelField.ALTITUDE, LabelField.SPEED)),
}

/** Base URLs default to the public hosts. */
/** The old icon size that is the new 100 % (2026-12-01). */
const val OLD_ICON_SCALE_FACTOR = 1.2f

object Defaults {
    const val ADSB_URL = "https://adsb.andynet.se"
    const val AIRBAND_URL = "https://airband.andynet.se"
    const val HISTORY_URL = "https://skyhistory.eu"
    /** sky-alert's public sync-key API. */
    const val ALERTS_URL = "https://alerts.andynet.se"
    const val ICON_SCALE = 1.0f
    const val TRAIL_SECONDS = 90
    const val MAX_TRAIL_SECONDS = 300
    const val TRAIL_STEP_SECONDS = 30
    /** Heading line lengths to choose from, in minutes (0 = off). */
    val HEADING_LINE_MINUTES = listOf(0, 1, 2, 5, 10, 15, 20, 30)
    val LABEL_FIELDS = LabelPreset.STANDARD.fields
}

data class AppSettings(
    val theme: ThemeMode = ThemeMode.AUTO,
    val adsbUrl: String = Defaults.ADSB_URL,
    val airbandUrl: String = Defaults.AIRBAND_URL,
    val historyUrl: String = Defaults.HISTORY_URL,
    val iconScale: Float = Defaults.ICON_SCALE,
    /** Trail length in seconds. 0 hides trails (the selected aircraft still shows its track). */
    val trailSeconds: Int = Defaults.TRAIL_SECONDS,
    val labelFields: Set<LabelField> = Defaults.LABEL_FIELDS,
    /** Show ground vehicles, towers and obstacles (ADS-B category C). Off by default. */
    val showGroundObjects: Boolean = false,
    /** Dashed line ahead of the selected plane: where it gets in this many minutes. 0 = off. */
    val headingLineMinutes: Int = 0,
    /** Aircraft outside the map filter: dimmed (grey, no label) instead of hidden. */
    val dimFiltered: Boolean = false,
    val alertsUrl: String = Defaults.ALERTS_URL,
    /** openAIP aviation layer over the map. */
    val aip: AipSettings = AipSettings(),
    /** The base map: AUTO follows the app theme. */
    val mapStyle: MapStyle = MapStyle.AUTO,
    /** Keep the screen on while the app is in front (e.g. a tablet used as a display). */
    val keepScreenOn: Boolean = false,
)

/**
 * Base map styles, all OpenFreeMap vector styles (free, no key). AUTO picks
 * Dark or Light by the app theme; any other one is used whatever the theme.
 */
enum class MapStyle(val title: String, val url: String?, val dark: Boolean, val background: Int) {
    AUTO("Follow theme", null, false, 0),
    DARK("Dark", "https://tiles.openfreemap.org/styles/dark", true, 0xFF0C0C0C.toInt()),
    LIGHT("Light", "https://tiles.openfreemap.org/styles/positron", false, 0xFFF2F3F0.toInt()),
    LIBERTY("Liberty", "https://tiles.openfreemap.org/styles/liberty", false, 0xFFF8F4F0.toInt()),
    BRIGHT("Bright", "https://tiles.openfreemap.org/styles/bright", false, 0xFFF8F4F0.toInt()),
    FIORD("Fiord", "https://tiles.openfreemap.org/styles/fiord", true, 0xFF45516E.toInt());

    /** The style actually shown: AUTO turned into Dark or Light. */
    fun resolve(appDark: Boolean): MapStyle = if (this == AUTO) (if (appDark) DARK else LIGHT) else this
}

/**
 * This device's push registration: the UnifiedPush endpoint and Web Push keys
 * from the connector, and the device id sky-alert gave it. [wanted] is whether the user
 * turned notifications on here.
 */
data class PushState(
    val wanted: Boolean = false,
    val endpoint: String? = null,
    val pubKey: String? = null,
    val auth: String? = null,
    val deviceId: String? = null,
    /** The sync key the device is registered under (to move it when the key changes). */
    val registeredKey: String? = null,
    val error: String? = null,
)

private val Context.dataStore by preferencesDataStore(name = "settings")

class SettingsRepository(private val context: Context) {
    private object Keys {
        val THEME = stringPreferencesKey("theme")
        val ADSB_URL = stringPreferencesKey("adsb_url")
        val AIRBAND_URL = stringPreferencesKey("airband_url")
        val HISTORY_URL = stringPreferencesKey("history_url")
        /** Icon size where 100 % is the old 120 % (2026-12-01). */
        val ICON_SCALE = floatPreferencesKey("icon_size")
        /** The size before that; read once, divided by [OLD_ICON_SCALE_FACTOR]. */
        val OLD_ICON_SCALE = floatPreferencesKey("icon_scale")
        val TRAIL_SECONDS = intPreferencesKey("trail_seconds")
        val LABEL_FIELDS = stringPreferencesKey("label_fields")
        val SHOW_GROUND_OBJECTS = booleanPreferencesKey("show_ground_objects")
        val RECENT_SEARCHES = stringPreferencesKey("recent_searches")
        val HEADING_LINE_MINUTES = intPreferencesKey("heading_line_minutes")
        val UNKNOWN_TYPES = stringPreferencesKey("unknown_types")
        val DIM_FILTERED = booleanPreferencesKey("dim_filtered")
        val KEEP_SCREEN_ON = booleanPreferencesKey("keep_screen_on")
        val MAP_STYLE = stringPreferencesKey("map_style")
        val AIP_ENABLED = booleanPreferencesKey("aip_enabled")
        val AIP_CATEGORIES = stringPreferencesKey("aip_categories")
        val AIP_OPACITY = floatPreferencesKey("aip_opacity")
        val MAP_FILTER = stringPreferencesKey("map_filter")
        val SAVED_FILTERS = stringPreferencesKey("saved_filters")
        val ALERTS_URL = stringPreferencesKey("alerts_url")
        val SYNC_KEY = stringPreferencesKey("sync_key")
        val PUSH_WANTED = booleanPreferencesKey("push_wanted")
        val PUSH_ENDPOINT = stringPreferencesKey("push_endpoint")
        val PUSH_PUBKEY = stringPreferencesKey("push_pubkey")
        val PUSH_AUTH = stringPreferencesKey("push_auth")
        val PUSH_DEVICE_ID = stringPreferencesKey("push_device_id")
        val PUSH_REGISTERED_KEY = stringPreferencesKey("push_registered_key")
        val PUSH_ERROR = stringPreferencesKey("push_error")
    }

    val settings: Flow<AppSettings> = context.dataStore.data.map { p -> p.toSettings() }

    private fun Preferences.toSettings() = AppSettings(
        theme = this[Keys.THEME]?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() } ?: ThemeMode.AUTO,
        adsbUrl = this[Keys.ADSB_URL] ?: Defaults.ADSB_URL,
        airbandUrl = this[Keys.AIRBAND_URL] ?: Defaults.AIRBAND_URL,
        historyUrl = this[Keys.HISTORY_URL] ?: Defaults.HISTORY_URL,
        iconScale = this[Keys.ICON_SCALE] ?: this[Keys.OLD_ICON_SCALE]?.let { it / OLD_ICON_SCALE_FACTOR } ?: Defaults.ICON_SCALE,
        trailSeconds = (this[Keys.TRAIL_SECONDS] ?: Defaults.TRAIL_SECONDS).let { v ->
            // Fixed steps; older saved values are snapped onto them.
            val step = Defaults.TRAIL_STEP_SECONDS
            ((v + step / 2) / step * step).coerceIn(0, Defaults.MAX_TRAIL_SECONDS)
        },
        labelFields = this[Keys.LABEL_FIELDS]?.let { s ->
            s.split(',').mapNotNull { n -> LabelField.entries.firstOrNull { it.name == n } }.toSet()
        } ?: Defaults.LABEL_FIELDS,
        showGroundObjects = this[Keys.SHOW_GROUND_OBJECTS] ?: false,
        headingLineMinutes = (this[Keys.HEADING_LINE_MINUTES] ?: 0).takeIf { it in Defaults.HEADING_LINE_MINUTES } ?: 0,
        dimFiltered = this[Keys.DIM_FILTERED] ?: false,
        keepScreenOn = this[Keys.KEEP_SCREEN_ON] ?: false,
        alertsUrl = this[Keys.ALERTS_URL] ?: Defaults.ALERTS_URL,
        aip = AipSettings(
            enabled = this[Keys.AIP_ENABLED] ?: false,
            categories = this[Keys.AIP_CATEGORIES]?.let { s ->
                s.split(',').mapNotNull { id -> AipCategory.entries.firstOrNull { it.id == id } }.toSet()
            } ?: AipCategory.DEFAULTS,
            opacity = this[Keys.AIP_OPACITY] ?: AipSettings().opacity,
        ),
        mapStyle = this[Keys.MAP_STYLE]?.let { n -> MapStyle.entries.firstOrNull { it.name == n } } ?: MapStyle.AUTO,
    )

    suspend fun setTheme(mode: ThemeMode) = context.dataStore.edit { it[Keys.THEME] = mode.name }

    suspend fun setAdsbUrl(url: String) = context.dataStore.edit { it[Keys.ADSB_URL] = url.cleanUrl() }
    suspend fun setAirbandUrl(url: String) = context.dataStore.edit { it[Keys.AIRBAND_URL] = url.cleanUrl() }
    suspend fun setHistoryUrl(url: String) = context.dataStore.edit { it[Keys.HISTORY_URL] = url.cleanUrl() }
    suspend fun setAlertsUrl(url: String) = context.dataStore.edit { it[Keys.ALERTS_URL] = url.cleanUrl() }

    suspend fun resetUrls() = context.dataStore.edit {
        it.remove(Keys.ADSB_URL); it.remove(Keys.AIRBAND_URL); it.remove(Keys.HISTORY_URL); it.remove(Keys.ALERTS_URL)
    }

    suspend fun setIconScale(scale: Float) = context.dataStore.edit { it[Keys.ICON_SCALE] = scale }
    suspend fun setTrailSeconds(s: Int) = context.dataStore.edit { it[Keys.TRAIL_SECONDS] = s }
    suspend fun setLabelFields(fields: Set<LabelField>) = context.dataStore.edit {
        it[Keys.LABEL_FIELDS] = fields.joinToString(",") { f -> f.name }
    }

    suspend fun setHeadingLineMinutes(m: Int) = context.dataStore.edit { it[Keys.HEADING_LINE_MINUTES] = m }

    suspend fun setShowGroundObjects(show: Boolean) = context.dataStore.edit { it[Keys.SHOW_GROUND_OBJECTS] = show }

    /** History searches, newest first. */
    val recentSearches: Flow<List<RecentSearch>> = context.dataStore.data.map { p ->
        p[Keys.RECENT_SEARCHES]?.let { RecentSearch.decodeList(it) }.orEmpty()
    }

    suspend fun addRecentSearch(search: RecentSearch) = context.dataStore.edit { p ->
        val list = p[Keys.RECENT_SEARCHES]?.let { RecentSearch.decodeList(it) }.orEmpty()
        val next = (listOf(search) + list.filter { it != search }).take(RecentSearch.MAX)
        p[Keys.RECENT_SEARCHES] = RecentSearch.encodeList(next)
    }

    /** Types the icon table didn't know, most seen first. */
    val unknownTypes: Flow<List<UnknownType>> = context.dataStore.data.map { p ->
        p[Keys.UNKNOWN_TYPES]?.let { UnknownType.decode(it) }.orEmpty()
    }

    /** Adds sightings: [seen] maps type → (desc, category, aircraft count). */
    suspend fun addUnknownTypes(seen: Map<String, Triple<String?, String?, Int>>) = context.dataStore.edit { p ->
        val now = System.currentTimeMillis()
        val byType = p[Keys.UNKNOWN_TYPES]?.let { UnknownType.decode(it) }.orEmpty().associateBy { it.type }.toMutableMap()
        for ((type, v) in seen) {
            val old = byType[type]
            byType[type] = UnknownType(type, v.first ?: old?.desc, v.second ?: old?.category, (old?.count ?: 0) + v.third, now)
        }
        val list = byType.values.sortedWith(compareByDescending<UnknownType> { it.count }.thenByDescending { it.lastSeenMs })
            .take(UnknownType.MAX)
        p[Keys.UNKNOWN_TYPES] = UnknownType.encode(list)
    }

    suspend fun setDimFiltered(dim: Boolean) = context.dataStore.edit { it[Keys.DIM_FILTERED] = dim }

    suspend fun setKeepScreenOn(on: Boolean) = context.dataStore.edit { it[Keys.KEEP_SCREEN_ON] = on }

    suspend fun setMapStyle(style: MapStyle) = context.dataStore.edit { it[Keys.MAP_STYLE] = style.name }

    suspend fun setAipEnabled(on: Boolean) = context.dataStore.edit { it[Keys.AIP_ENABLED] = on }
    suspend fun setAipCategories(c: Set<AipCategory>) =
        context.dataStore.edit { it[Keys.AIP_CATEGORIES] = c.joinToString(",") { cat -> cat.id } }
    suspend fun setAipOpacity(o: Float) = context.dataStore.edit { it[Keys.AIP_OPACITY] = o }

    /** The map filter, kept across restarts. */
    val mapFilter: Flow<MapFilter> = context.dataStore.data.map { p ->
        p[Keys.MAP_FILTER]?.let { runCatching { Http.json.decodeFromString(MapFilter.serializer(), it) }.getOrNull() } ?: MapFilter()
    }

    suspend fun setMapFilter(f: MapFilter) = context.dataStore.edit { it[Keys.MAP_FILTER] = Http.json.encodeToString(MapFilter.serializer(), f) }

    /** Named filters from the rule editor, in the user's order. */
    val savedFilters: Flow<List<SavedFilter>> = context.dataStore.data.map { p ->
        p[Keys.SAVED_FILTERS]?.let { SavedFilter.decodeList(it) }.orEmpty()
    }

    /** Adds [f], or replaces the filter with the same id in place. */
    suspend fun putSavedFilter(f: SavedFilter) = context.dataStore.edit { p ->
        val list = p[Keys.SAVED_FILTERS]?.let { SavedFilter.decodeList(it) }.orEmpty()
        val next = if (list.any { it.id == f.id }) list.map { if (it.id == f.id) f else it } else list + f
        p[Keys.SAVED_FILTERS] = SavedFilter.encodeList(next)
    }

    suspend fun deleteSavedFilter(id: String) = context.dataStore.edit { p ->
        val list = p[Keys.SAVED_FILTERS]?.let { SavedFilter.decodeList(it) }.orEmpty()
        p[Keys.SAVED_FILTERS] = SavedFilter.encodeList(list.filter { it.id != id })
    }

    /**
     * The sync key, made on first use: 128 random bits as base64url. It works
     * like a password for this device's alerts; the same key on another device shares them.
     */
    val syncKey: Flow<String?> = context.dataStore.data.map { it[Keys.SYNC_KEY] }

    suspend fun ensureSyncKey(): String {
        var key = ""
        context.dataStore.edit { p ->
            key = p[Keys.SYNC_KEY] ?: SyncKeys.generate().also { p[Keys.SYNC_KEY] = it }
        }
        return key
    }

    suspend fun setSyncKey(key: String) = context.dataStore.edit { it[Keys.SYNC_KEY] = key.trim() }

    val push: Flow<PushState> = context.dataStore.data.map { p ->
        PushState(
            wanted = p[Keys.PUSH_WANTED] ?: false,
            endpoint = p[Keys.PUSH_ENDPOINT], pubKey = p[Keys.PUSH_PUBKEY], auth = p[Keys.PUSH_AUTH],
            deviceId = p[Keys.PUSH_DEVICE_ID], registeredKey = p[Keys.PUSH_REGISTERED_KEY], error = p[Keys.PUSH_ERROR],
        )
    }

    suspend fun setPushWanted(on: Boolean) = context.dataStore.edit { it[Keys.PUSH_WANTED] = on }

    suspend fun setPushEndpoint(endpoint: String?, pubKey: String?, auth: String?) = context.dataStore.edit { p ->
        if (endpoint == null) {
            p.remove(Keys.PUSH_ENDPOINT); p.remove(Keys.PUSH_PUBKEY); p.remove(Keys.PUSH_AUTH)
        } else {
            p[Keys.PUSH_ENDPOINT] = endpoint
            if (pubKey != null) p[Keys.PUSH_PUBKEY] = pubKey else p.remove(Keys.PUSH_PUBKEY)
            if (auth != null) p[Keys.PUSH_AUTH] = auth else p.remove(Keys.PUSH_AUTH)
        }
    }

    suspend fun setPushRegistered(deviceId: String?, key: String?) = context.dataStore.edit { p ->
        if (deviceId == null) p.remove(Keys.PUSH_DEVICE_ID) else p[Keys.PUSH_DEVICE_ID] = deviceId
        if (key == null) p.remove(Keys.PUSH_REGISTERED_KEY) else p[Keys.PUSH_REGISTERED_KEY] = key
    }

    suspend fun setPushError(error: String?) = context.dataStore.edit { p ->
        if (error == null) p.remove(Keys.PUSH_ERROR) else p[Keys.PUSH_ERROR] = error
    }

    suspend fun clearUnknownTypes() = context.dataStore.edit { it.remove(Keys.UNKNOWN_TYPES) }

    suspend fun clearRecentSearches() = context.dataStore.edit { it.remove(Keys.RECENT_SEARCHES) }

    private fun String.cleanUrl() = trim().trimEnd('/')
}

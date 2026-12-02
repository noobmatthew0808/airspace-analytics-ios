package se.andynet.skyapp.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request

/**
 * openAIP's aviation map: airspaces and points from its vector tiles, drawn
 * over the map. Groups and colours follow the user's tar1090 fork.
 */
enum class AipCategory(
    val id: String,
    val title: String,
    /** Line, fill and dot colour. */
    val color: String,
    /** Airspace `type` values in this group; empty for a point layer. Null: every other airspace. */
    val airspaceTypes: List<String>?,
    /** The tile's source layer for points. */
    val pointLayer: String? = null,
    val defaultOn: Boolean = false,
) {
    DANGER("airspaces_danger", "Restricted / danger / prohibited", "#DC1E1E", listOf("restricted", "danger", "prohibited")),
    ALERT("airspaces_alert", "Alert / warning", "#DC6414", listOf("alert", "warning", "tfr"), defaultOn = true),
    CTR("airspaces_ctr", "Control zones (CTR / ATZ)", "#1E50DC", listOf("ctr", "atz", "matz", "htz"), defaultOn = true),
    TMA("airspaces_tma", "Control areas (TMA / CTA)", "#3080CC", listOf("tma", "cta", "tiz", "tia", "trp"), defaultOn = true),
    MILITARY("airspaces_military", "Military (TRA / TSA)", "#B414B4", listOf("tra", "tsa", "mtr", "mta", "mrt", "adiz"), defaultOn = true),
    RMZ_TMZ("airspaces_rmz_tmz", "Radio / transponder zones (RMZ / TMZ)", "#DC8C14", listOf("rmz", "tmz"), defaultOn = true),
    GLIDING("airspaces_gliding", "Gliding / VFR sectors", "#3CA03C", listOf("gliding_sector", "vfr_sector")),
    OTHER("airspaces_other", "Other (FIR, airways …)", "#969696", null),
    AIRPORTS("airports", "Airports", "#009B9B", emptyList(), pointLayer = "airports", defaultOn = true),
    NAVAIDS("navaids", "Navaids", "#8A3CE0", emptyList(), pointLayer = "navaids"),
    REPORTING("reporting_points", "Reporting points", "#7A7AC0", emptyList(), pointLayer = "reporting_points"),
    OBSTACLES("obstacles", "Obstacles", "#CC5500", emptyList(), pointLayer = "obstacles"),
    HOTSPOTS("hotspots", "Thermal hotspots", "#2E9E2E", emptyList(), pointLayer = "hotspots");

    val isAirspace get() = pointLayer == null

    companion object {
        val DEFAULTS: Set<AipCategory> = entries.filter { it.defaultOn }.toSet()
        /** Every airspace type some group names, for "other". */
        val NAMED_TYPES: List<String> = entries.flatMap { it.airspaceTypes.orEmpty() }
    }
}

/** The openAIP layer's settings. [opacity] scales lines, dots and labels; fills are a tenth of it. */
data class AipSettings(
    val enabled: Boolean = false,
    val categories: Set<AipCategory> = AipCategory.DEFAULTS,
    val opacity: Float = 0.8f,
)

/**
 * The openAIP API key. The user's tar1090 already has one in its public `config.js`
 * (`OpenAIPAPIKey = "…"`), so the app reads it from there instead of holding its own.
 */
object OpenAipKey {
    private var cached: Pair<String, String?>? = null
    private val KEY = Regex("""OpenAIPAPIKey\s*=\s*["']([^"']+)["']""")

    /** The key from [adsbUrl]'s config.js, or null if it has none. Cached per URL. */
    suspend fun get(adsbUrl: String): String? {
        cached?.let { (url, key) -> if (url == adsbUrl) return key }
        val key = withContext(Dispatchers.IO) {
            runCatching {
                Http.client.newCall(Request.Builder().url(adsbUrl.trimEnd('/') + "/config.js").build()).execute().use { r ->
                    if (!r.isSuccessful) return@use null
                    parse(r.body.string())
                }
            }.getOrNull()
        }
        cached = adsbUrl to key
        return key
    }

    /** The key set in [configJs], ignoring commented-out lines. */
    fun parse(configJs: String): String? = configJs.lineSequence()
        .filterNot { it.trimStart().startsWith("//") }
        .firstNotNullOfOrNull { KEY.find(it)?.groupValues?.get(1) }

    /** The vector tile URL template for MapLibre. */
    fun tileUrl(key: String) = "https://api.tiles.openaip.net/api/data/openaip/{z}/{x}/{y}.pbf?apiKey=$key"
}

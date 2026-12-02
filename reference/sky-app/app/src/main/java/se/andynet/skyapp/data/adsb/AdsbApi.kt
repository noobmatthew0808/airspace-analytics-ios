package se.andynet.skyapp.data.adsb

import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.async
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import se.andynet.skyapp.data.Http

/** The parts of tar1090's receiver.json the app uses. */
data class Receiver(
    val refreshMs: Long,
    val lat: Double?,
    val lon: Double?,
    val haveTraces: Boolean,
    val version: String?,
)

/**
 * The flight field as a callsign: without padding, and null when there is none.
 * `@` is character 0 in the Mode S set, sent for empty positions; some transponders
 * send nothing but `@@@@@@@@`, which tar1090 also shows as no callsign.
 */
fun cleanCallsign(flight: String?): String? = flight?.replace("@", "")?.trim()?.ifEmpty { null }

/**
 * One aircraft from aircraft.json. The raw object is kept so the detail screen
 * can show every field, while the map uses the typed accessors below.
 */
class Aircraft(val raw: JsonObject) {
    val hex: String = raw.str("hex") ?: ""
    val callsign: String? = cleanCallsign(raw.str("flight"))
    val registration: String? = raw.str("r")
    val typeCode: String? = raw.str("t")
    val description: String? = raw.str("desc")
    val lat: Double? = raw.num("lat")
    val lon: Double? = raw.num("lon")
    val track: Double? = raw.num("track") ?: raw.num("true_heading") ?: raw.num("mag_heading")
    val onGround: Boolean = raw.str("alt_baro") == "ground"
    /** Barometric altitude in feet, falling back to geometric. Null when on the ground or unknown. */
    val altitude: Int? = if (onGround) null else (raw.num("alt_baro") ?: raw.num("alt_geom"))?.toInt()
    val groundSpeed: Double? = raw.num("gs")
    val verticalRate: Int? = (raw.num("baro_rate") ?: raw.num("geom_rate"))?.toInt()
    val squawk: String? = raw.str("squawk")
    val seenPos: Double? = raw.num("seen_pos")
    val distanceNm: Double? = raw.num("r_dst")
    val dbFlags: Int = raw.num("dbFlags")?.toInt() ?: 0

    val hasPosition get() = lat != null && lon != null
    val isMilitary get() = dbFlags and 1 != 0
    /** readsb's emergency status (general, lifeguard, minfuel, nordo, unlawful, downed). */
    val isEmergency get() = raw.str("emergency").let { it != null && it != "none" }
    val category: String? = raw.str("category")

    /**
     * Ground vehicles, towers and obstacles rather than aircraft: ADS-B emitter category
     * C1–C7 (emergency/service vehicles, obstacles), or a tar1090-db type for ground objects.
     * Balloons, gliders, drones etc. (category B) still count as aircraft.
     */
    val isNonAircraft get() = category?.startsWith("C") == true || typeCode?.uppercase() in GROUND_TYPES

    companion object {
        private val GROUND_TYPES = setOf("TWR", "GND", "GRND", "SERV")
    }
}

/** A point on a trail. [alt] is in feet, null on the ground. [t] is epoch seconds. */
data class TrailPoint(
    val lat: Double, val lon: Double, val alt: Int?, val onGround: Boolean, val t: Double,
    /** readsb trace flag: this point starts a new leg (a take-off after a landing). */
    val newLeg: Boolean = false,
)

class AdsbApi(private val baseUrl: () -> String) {

    suspend fun receiver(): Receiver {
        val o = Http.json.parseToJsonElement(Http.getText("${baseUrl()}/data/receiver.json")).jsonObject
        return Receiver(
            refreshMs = o.num("refresh")?.toLong()?.coerceIn(500, 10_000) ?: 1000,
            lat = o.num("lat"),
            lon = o.num("lon"),
            haveTraces = (o["haveTraces"] as? JsonPrimitive)?.booleanOrNull ?: false,
            version = o.str("version"),
        )
    }

    /** Returns the server's "now" (epoch seconds) and the aircraft list. */
    suspend fun aircraft(): Pair<Double, List<Aircraft>> {
        val o = Http.json.parseToJsonElement(Http.getText("${baseUrl()}/data/aircraft.json")).jsonObject
        val now = o.num("now") ?: (System.currentTimeMillis() / 1000.0)
        val list = o["aircraft"]?.jsonArray.orEmpty().mapNotNull { (it as? JsonObject)?.let(::Aircraft) }
        return now to list.filter { it.hex.isNotEmpty() }
    }

    /**
     * The recent trace of one aircraft (readsb `trace_recent`), oldest first.
     * Each entry is `[secondsAfterTimestamp, lat, lon, alt|"ground"|null, ...]`.
     */
    suspend fun recentTrace(hex: String): List<TrailPoint> = coroutineScope {
        // As tar1090: trace_full holds the whole time readsb has kept (it's written now and
        // then), trace_recent the last few minutes since. Together they're the full track.
        val h = hex.lowercase()
        val dir = "${baseUrl()}/data/traces/${h.takeLast(2)}"
        val full = async { Http.getTextOrNull("$dir/trace_full_$h.json")?.let { runCatching { parseTrace(it) }.getOrNull() } }
        val recent = parseTrace(Http.getText("$dir/trace_recent_$h.json"))
        val older = full.await().orEmpty()
        val start = recent.firstOrNull()?.t ?: Double.MAX_VALUE
        older.filter { it.t < start } + recent
    }

    /**
     * A whole UTC day's trace of one aircraft from readsb's globe_history on our own server
     * (receiver.json `haveReplay`). Null if the receiver never heard it that day.
     */
    suspend fun historyTrace(hex: String, date: java.time.LocalDate): List<TrailPoint>? {
        val h = hex.lowercase()
        val path = "%04d/%02d/%02d".format(date.year, date.monthValue, date.dayOfMonth)
        val text = Http.getTextOrNull("${baseUrl()}/globe_history/$path/traces/${h.takeLast(2)}/trace_full_$h.json")
        return text?.let { parseTrace(it) }
    }

    /** readsb trace JSON: `timestamp` plus `trace` entries `[dt, lat, lon, alt|"ground"|null, ...]`. */
    private fun parseTrace(text: String): List<TrailPoint> {
        val o = Http.json.parseToJsonElement(text).jsonObject
        val base = o.num("timestamp") ?: return emptyList()
        return o["trace"]?.jsonArray.orEmpty().mapNotNull { e ->
            val a = e as? JsonArray ?: return@mapNotNull null
            val dt = a.getOrNull(0).num() ?: return@mapNotNull null
            val lat = a.getOrNull(1).num() ?: return@mapNotNull null
            val lon = a.getOrNull(2).num() ?: return@mapNotNull null
            val altEl = a.getOrNull(3) as? JsonPrimitive
            val ground = altEl?.isString == true && altEl.content == "ground"
            // Index 6 is a bit field: 1 = stale position, 2 = start of a new leg.
            val flags = (a.getOrNull(6) as? JsonPrimitive)?.doubleOrNull?.toInt() ?: 0
            TrailPoint(lat, lon, if (ground) null else altEl?.doubleOrNull?.toInt(), ground, base + dt, newLeg = flags and 2 != 0)
        }
    }
}

/** A history chunk file and the time (epoch seconds) of its newest snapshot, if known. */
data class ChunkRef(val name: String, val endT: Double?)

/**
 * Reads tar1090's rolling history in `chunks/` (what tar1090 uses to draw trails at startup).
 * `chunks.json` lists `chunk_<endMillis>.gz` files of ~7.5 min each, oldest first, plus
 * `current_large.gz` and `current_small.gz` for the newest minutes. Each file holds snapshots
 * taken every few seconds: `{"files": [{"now": t, "aircraft": [[hex, alt, gs, track, lat, lon,
 * seen_pos, type, flight, messages], ...]}, ...]}`. The server sends them with
 * `Content-Encoding: gzip`, which OkHttp unpacks for us.
 */
class ChunkHistory(private val baseUrl: () -> String) {

    suspend fun index(): List<ChunkRef> {
        val o = Http.json.parseToJsonElement(Http.getText("${baseUrl()}/chunks/chunks.json")).jsonObject
        return o["chunks"]?.jsonArray.orEmpty().mapNotNull { (it as? JsonPrimitive)?.content }.map { name ->
            val ms = Regex("""chunk_(\d+)\.gz""").matchEntire(name)?.groupValues?.get(1)?.toLongOrNull()
            ChunkRef(name, ms?.let { it / 1000.0 })
        }
    }

    /** Positions per hex from one chunk, limited to times within [fromT, toT). */
    suspend fun points(name: String, fromT: Double, toT: Double): Map<String, List<TrailPoint>> {
        val text = Http.getText("${baseUrl()}/chunks/$name")
        return withContext(Dispatchers.Default) {
            val out = HashMap<String, MutableList<TrailPoint>>()
            val files = Http.json.parseToJsonElement(text).jsonObject["files"]?.jsonArray.orEmpty()
            for (f in files) {
                val snap = f as? JsonObject ?: continue
                val now = snap.num("now") ?: continue
                for (e in snap["aircraft"]?.jsonArray.orEmpty()) {
                    val a = e as? JsonArray ?: continue
                    val hex = (a.getOrNull(0) as? JsonPrimitive)?.content ?: continue
                    val lat = a.getOrNull(4).num() ?: continue
                    val lon = a.getOrNull(5).num() ?: continue
                    val t = now - (a.getOrNull(6).num() ?: 0.0)
                    if (t < fromT || t >= toT) continue
                    val altEl = a.getOrNull(1) as? JsonPrimitive
                    val ground = altEl?.isString == true && altEl.content == "ground"
                    out.getOrPut(hex) { ArrayList() } +=
                        TrailPoint(lat, lon, if (ground) null else altEl?.doubleOrNull?.toInt(), ground, t)
                }
            }
            out
        }
    }
}

internal fun JsonObject.str(key: String): String? =
    (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

internal fun JsonObject.num(key: String): Double? = this[key].num()

internal fun JsonElement?.num(): Double? =
    (this as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull

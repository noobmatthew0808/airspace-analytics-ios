package se.andynet.skyapp.data.routes

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.put
import se.andynet.skyapp.data.Http

data class Airport(
    val iata: String?, val icao: String?, val location: String?, val name: String?,
    /** ISO 3166-1 alpha-2, e.g. "SE". */
    val country: String? = null,
) {
    /** "ARN", falling back to the ICAO code. */
    val code: String get() = iata ?: icao ?: "?"
}

data class Route(val callsign: String, val airports: List<Airport>, val plausible: Boolean?) {
    /** "ARN → CDG" (or "ARN → CPH → CDG" for multi-leg). Prefixed with "?" when implausible. */
    val display: String get() = (if (plausible == false) "? " else "") + airports.joinToString(" → ") { it.code }
}

/**
 * Flight routes by callsign from the community route API, batched and cached the way
 * tar1090 does it:
 *
 * - plain **HTTP** to adsb.im (HTTPS costs the volunteer-run server a lot of CPU),
 * - one POST for up to 100 callsigns; small batches wait up to 3.5 s to collect more,
 * - only one request in flight; after an error, wait 15 s,
 * - answers (including "unknown route") are cached for 6 h, missing answers for up to 30 s.
 *
 * Callers [request] callsigns as aircraft appear and call [pump] regularly (every poll).
 */
class RouteService {
    private class Entry(val route: Route?, val nextUpdateS: Double)
    private class Pending(val callsign: String, val lat: Double?, val lon: Double?)

    private val cache = HashMap<String, Entry>()
    private val todo = LinkedHashMap<String, Pending>()
    private var inFlight = false
    private var lastLookupS = 0.0
    private var notBeforeS = 0.0

    private val _routes = MutableStateFlow<Map<String, Route>>(emptyMap())
    /** Known routes by normalized callsign. Callsigns with no known route are absent. */
    val routes: StateFlow<Map<String, Route>> = _routes.asStateFlow()

    /** Queues a lookup unless a fresh answer is cached or one is already queued. */
    fun request(callsign: String?, lat: Double?, lon: Double?) {
        val cs = normalize(callsign) ?: return
        if (cs in todo) return
        val cached = cache[cs]
        if (cached != null && nowS() < cached.nextUpdateS) return
        todo[cs] = Pending(cs, lat, lon)
    }

    /** Sends a batch if it's time. Call from a coroutine; returns quickly when there's nothing to do. */
    suspend fun pump() {
        val now = nowS()
        if (inFlight || todo.isEmpty() || now < notBeforeS) return
        // Bundle small batches: wait up to 3.5 s for more callsigns, like tar1090.
        if (todo.size < 10 && now - lastLookupS < 3.5) return

        val batch = todo.values.take(MAX_BATCH)
        inFlight = true
        lastLookupS = now
        try {
            val body = buildJsonObject {
                put("planes", buildJsonArray {
                    for (p in batch) add(buildJsonObject {
                        put("callsign", p.callsign)
                        p.lat?.let { put("lat", it) }
                        p.lon?.let { put("lng", it) }
                    })
                })
            }
            val text = Http.postJson(URL, body.toString())
            val answered = HashSet<String>()
            val done = nowS()
            for (e in Http.json.parseToJsonElement(text).jsonArray) {
                val o = e as? JsonObject ?: continue
                val route = parseRoute(o) ?: continue
                cache[route.callsign] = Entry(route.takeIf { it.airports.isNotEmpty() }, done + CACHE_S)
                answered += route.callsign
            }
            for (p in batch) {
                todo.remove(p.callsign)
                if (p.callsign !in answered) {
                    // No answer for this one: try again at the next 30 s boundary.
                    cache[p.callsign] = Entry(null, Math.ceil(done / 30) * 30)
                }
            }
            _routes.value = cache.mapNotNull { (k, v) -> v.route?.let { k to it } }.toMap()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "route lookup failed, waiting 15 s", e)
            notBeforeS = nowS() + 15
        } finally {
            inFlight = false
        }
    }

    private fun parseRoute(o: JsonObject): Route? {
        val cs = (o["callsign"] as? JsonPrimitive)?.content ?: return null
        val airports = (o["_airports"] as? JsonArray).orEmpty().mapNotNull { a ->
            val ao = a as? JsonObject ?: return@mapNotNull null
            fun s(k: String) = (ao[k] as? JsonPrimitive)?.takeIf { it.isString }?.content?.ifBlank { null }
            Airport(iata = s("iata"), icao = s("icao"), location = s("location"), name = s("name"), country = s("countryiso2"))
        }
        return Route(cs, airports, (o["plausible"] as? JsonPrimitive)?.booleanOrNull)
    }

    companion object {
        private const val TAG = "RouteService"
        /** HTTP on purpose (see class doc). Allowed as cleartext in network_security_config.xml. */
        const val URL = "http://adsb.im/api/0/routeset"
        private const val MAX_BATCH = 100
        private const val CACHE_S = 6 * 3600.0

        fun normalize(callsign: String?): String? = callsign?.trim()?.uppercase()?.ifEmpty { null }

        private fun nowS() = System.currentTimeMillis() / 1000.0
    }
}

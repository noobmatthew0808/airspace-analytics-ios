package se.andynet.skyapp.data.history

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import se.andynet.skyapp.data.Http
import java.net.URLEncoder
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/** One flight segment as sky-history stores it: no positions, just when and who. */
data class Flight(
    val id: Long,
    val icao: String,
    val callsign: String?,
    /** UTC date the flight is filed under (same as readsb's globe_history day). */
    val date: LocalDate,
    val firstSeen: Instant,
    val lastSeen: Instant,
    /** "archive" (adsb.lol daily release) or "live" (gap-filled from feeders). */
    val source: String?,
    val registration: String?,
    val typeCode: String?,
    val description: String?,
) {
    val duration: Duration get() = Duration.between(firstSeen, lastSeen)
    val isLive get() = source == "live"
}

data class AircraftInfo(val icao: String, val registration: String?, val typeCode: String?, val description: String?)

data class SearchPage(
    /** What the quick search took the query for: icao / registration / type / callsign (null for advanced). */
    val type: String?,
    val total: Int,
    val offset: Int,
    val flights: List<Flight>,
    /** Set when the query was an ICAO hex. */
    val aircraft: AircraftInfo?,
)

data class AircraftType(val typeCode: String, val description: String?, val aircraftCount: Int)

/** Advanced search filters. A date filter needs icao, callsign or type; a range is at most a year. */
data class AdvancedQuery(
    val icao: String? = null,
    val callsign: String? = null,
    val typeCode: String? = null,
    val date: LocalDate? = null,
    val dateFrom: LocalDate? = null,
    val dateTo: LocalDate? = null,
) {
    val isEmpty get() = icao.isNullOrBlank() && callsign.isNullOrBlank() && typeCode.isNullOrBlank()
}

/**
 * Client for sky-history's API (the same unauthenticated `/api/...` endpoints the web UI
 * uses). Field names checked against skyhistory.eu on 2026-11-29.
 */
class SkyHistoryApi(private val baseUrl: () -> String) {

    suspend fun search(q: String, offset: Int = 0, limit: Int = PAGE): SearchPage {
        val o = get("/api/search?q=${enc(q.trim())}&limit=$limit&offset=$offset")
        val results = o["results"]
        val (aircraft, flights) = when (results) {
            is JsonObject -> parseAircraft(results["aircraft"] as? JsonObject) to flights(results["flights"])
            else -> null to flights(results)
        }
        return SearchPage(o.str("type"), o.int("total"), offset, flights, aircraft)
    }

    suspend fun advanced(q: AdvancedQuery, offset: Int = 0, limit: Int = PAGE): SearchPage {
        val params = buildList {
            q.icao?.trim()?.takeIf { it.isNotEmpty() }?.let { add("icao=" + enc(it.lowercase())) }
            q.callsign?.trim()?.takeIf { it.isNotEmpty() }?.let { add("callsign=" + enc(it.uppercase())) }
            q.typeCode?.trim()?.takeIf { it.isNotEmpty() }?.let { add("type_code=" + enc(it.uppercase())) }
            q.date?.let { add("date=$it") }
            q.dateFrom?.let { add("date_from=$it") }
            q.dateTo?.let { add("date_to=$it") }
            add("limit=$limit"); add("offset=$offset")
        }.joinToString("&")
        val o = get("/api/search/advanced?$params")
        return SearchPage(null, o.int("total"), offset, flights(o["flights"]), null)
    }

    /** Flights of one aircraft on one UTC day, newest first. */
    suspend fun flightsOn(icao: String, date: LocalDate): List<Flight> =
        advanced(AdvancedQuery(icao = icao, date = date), limit = 200).flights

    /** The aircraft and its most recent flights (newest first). */
    suspend fun aircraft(icao: String, limit: Int = 1): Pair<AircraftInfo?, List<Flight>> {
        val info = runCatching { parseAircraft(get("/api/aircraft/${enc(icao.lowercase())}")["aircraft"] as? JsonObject) }.getOrNull()
        val flights = flights(get("/api/aircraft/${enc(icao.lowercase())}/flights?limit=$limit")["flights"])
        return info to flights
    }

    suspend fun aircraftTypes(): List<AircraftType> =
        (get("/api/aircraft-types")["types"] as? JsonArray).orEmpty().mapNotNull { e ->
            val t = e as? JsonObject ?: return@mapNotNull null
            AircraftType(t.str("type_code") ?: return@mapNotNull null, t.str("description"), t.int("aircraft_count"))
        }

    private suspend fun get(path: String): JsonObject =
        Http.json.parseToJsonElement(Http.getText(baseUrl() + path)).jsonObject

    private fun flights(e: Any?): List<Flight> = (e as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.let(::parseFlight) }

    private fun parseFlight(o: JsonObject): Flight? {
        val first = o.str("first_seen")?.let(::instant) ?: return null
        return Flight(
            id = (o["id"] as? JsonPrimitive)?.longOrNull ?: 0,
            icao = o.str("icao") ?: return null,
            callsign = o.str("callsign")?.trim()?.ifEmpty { null },
            date = o.str("date")?.take(10)?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
                ?: first.atZone(ZoneOffset.UTC).toLocalDate(),
            firstSeen = first,
            lastSeen = o.str("last_seen")?.let(::instant) ?: first,
            source = o.str("source"),
            registration = o.str("registration"),
            typeCode = o.str("type_code"),
            description = o.str("description"),
        )
    }

    private fun parseAircraft(o: JsonObject?): AircraftInfo? = o?.let {
        AircraftInfo(it.str("icao") ?: return null, it.str("registration"), it.str("type_code"), it.str("description"))
    }

    private fun instant(s: String) = runCatching { Instant.parse(s) }.getOrNull()
    private fun enc(s: String) = URLEncoder.encode(s, Charsets.UTF_8)
    private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.takeIf { it.isString }?.content?.ifBlank { null }
    private fun JsonObject.int(k: String) = (this[k] as? JsonPrimitive)?.intOrNull ?: 0

    companion object {
        const val PAGE = 50

        private val HMS: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneOffset.UTC)

        /**
         * Web replay link on a public tar1090 (adsb.lol, ADS-B Exchange), opened on this flight's
         * day and time window (tar1090's showTrace/startTime/endTime, UTC).
         */
        fun replayUrl(base: String, f: Flight): String {
            val start = f.firstSeen.minusSeconds(60)
            val end = f.lastSeen.plusSeconds(60)
            val sameDay = start.atZone(ZoneOffset.UTC).toLocalDate() == f.date && end.atZone(ZoneOffset.UTC).toLocalDate() == f.date
            val window = if (sameDay) "&startTime=${HMS.format(start)}&endTime=${HMS.format(end)}" else ""
            return "$base/?icao=${f.icao.lowercase()}&showTrace=${f.date}$window&trackLabels"
        }
    }
}

package se.andynet.skyapp.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import se.andynet.skyapp.data.history.AdvancedQuery
import java.time.LocalDate

/** A History search to offer again: a quick query, or advanced filters (dates as ISO strings). */
@Serializable
data class RecentSearch(
    val q: String? = null,
    val icao: String? = null,
    val callsign: String? = null,
    val type: String? = null,
    val date: String? = null,
    val from: String? = null,
    val to: String? = null,
) {
    val isQuick get() = q != null

    /** Short text for a chip, e.g. "SE-MKG" or "SAS* · 2026-11-28". */
    val label: String
        get() = q ?: listOfNotNull(icao?.uppercase(), callsign, type, date, from?.let { f -> "$f – ${to ?: ""}" })
            .joinToString(" · ")

    fun toAdvanced() = AdvancedQuery(
        icao = icao, callsign = callsign, typeCode = type,
        date = date?.let(LocalDate::parse), dateFrom = from?.let(LocalDate::parse), dateTo = to?.let(LocalDate::parse),
    )

    companion object {
        const val MAX = 10

        fun of(a: AdvancedQuery) = RecentSearch(
            icao = a.icao?.trim()?.ifEmpty { null }, callsign = a.callsign?.trim()?.ifEmpty { null },
            type = a.typeCode?.trim()?.ifEmpty { null }, date = a.date?.toString(),
            from = a.dateFrom?.toString(), to = a.dateTo?.toString(),
        )

        private val serializer = ListSerializer(serializer())
        fun encodeList(l: List<RecentSearch>) = Http.json.encodeToString(serializer, l)
        fun decodeList(s: String): List<RecentSearch> = runCatching { Http.json.decodeFromString(serializer, s) }.getOrDefault(emptyList())
    }
}

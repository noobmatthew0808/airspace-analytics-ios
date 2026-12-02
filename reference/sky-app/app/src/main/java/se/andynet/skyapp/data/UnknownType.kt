package se.andynet.skyapp.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer

/**
 * An aircraft type the icon table didn't know (it got its icon from the ADS-B category or the
 * generic plane). Collected on the phone so they can be added to the table.
 */
@Serializable
data class UnknownType(
    val type: String,
    val desc: String? = null,
    val category: String? = null,
    /** Aircraft seen with this type (each counted once per app session). */
    val count: Int = 0,
    val lastSeenMs: Long = 0,
) {
    companion object {
        const val MAX = 300
        private val serializer = ListSerializer(serializer())
        fun encode(l: List<UnknownType>) = Http.json.encodeToString(serializer, l)
        fun decode(s: String): List<UnknownType> = runCatching { Http.json.decodeFromString(serializer, s) }.getOrDefault(emptyList())

        /** One line per type, for pasting into a chat or an issue. */
        fun asText(l: List<UnknownType>) = l.joinToString("\n") { u ->
            listOfNotNull(u.type, u.desc, u.category, "${u.count}×").joinToString(" · ")
        }
    }
}

package se.andynet.skyapp.data

import kotlinx.serialization.Serializable
import se.andynet.skyapp.data.adsb.Aircraft
import se.andynet.skyapp.ui.map.AircraftIcons
import se.andynet.skyapp.ui.map.IconClass

/** Aircraft kinds for the filter chips, each a group of icon classes. */
enum class KindFilter(val title: String, val classes: Set<IconClass>) {
    AIRLINER("Airliners", setOf(IconClass.JET_NARROW, IconClass.JET_WIDE, IconClass.JET_QUAD)),
    REGIONAL("Regional jets", setOf(IconClass.JET_REGIONAL)),
    TURBOPROP("Turboprops", setOf(IconClass.TURBOPROP)),
    BIZJET("Business jets", setOf(IconClass.BIZJET)),
    LIGHT("Light aircraft", setOf(IconClass.LIGHT)),
    HELICOPTER("Helicopters", setOf(IconClass.HELICOPTER)),
    FIGHTER("Fighters", setOf(IconClass.FIGHTER)),
    GLIDER("Gliders & balloons", setOf(IconClass.GLIDER, IconClass.BALLOON)),
    DRONE("Drones", setOf(IconClass.DRONE)),
    OTHER("Unknown type", setOf(IconClass.GENERIC)),
}

/** Flags from the database or the transponder. */
enum class FlagFilter(val title: String) {
    MILITARY("Military"),
    INTERESTING("Interesting"),
    EMERGENCY("Emergency"),
}

/**
 * What the map shows. Chips of the same kind are ORed (Airliners OR
 * Helicopters), kinds are ANDed (… AND Military AND the altitude band AND the search).
 * An empty set or the full altitude range means "no condition".
 */
@Serializable
data class MapFilter(
    val kinds: Set<KindFilter> = emptySet(),
    val flags: Set<FlagFilter> = emptySet(),
    /** Altitude band in feet. Ground counts as 0 ft. [maxFt] at [ALT_TOP] means no upper limit. */
    val minFt: Int = 0,
    val maxFt: Int = ALT_TOP,
    /** Matches callsign, registration, type or hex (case-insensitive, contains). */
    val text: String = "",
) {
    val isActive: Boolean
        get() = kinds.isNotEmpty() || flags.isNotEmpty() || minFt > 0 || maxFt < ALT_TOP || text.isNotBlank()

    /** Number of separate conditions set, for the pill and the nav badge. */
    val count: Int
        get() = listOf(kinds.isNotEmpty(), flags.isNotEmpty(), minFt > 0 || maxFt < ALT_TOP, text.isNotBlank()).count { it }

    fun matches(a: Aircraft): Boolean {
        if (kinds.isNotEmpty()) {
            val cls = AircraftIcons.classify(a.typeCode, a.category).cls
            if (kinds.none { cls in it.classes }) return false
        }
        if (flags.isNotEmpty() && flags.none { a.has(it) }) return false
        if (minFt > 0 || maxFt < ALT_TOP) {
            val alt = if (a.onGround) 0 else a.altitude ?: return false
            if (alt < minFt) return false
            if (maxFt < ALT_TOP && alt > maxFt) return false
        }
        if (text.isNotBlank() && !matchesText(a, text)) return false
        return true
    }

    companion object {
        /** Top of the altitude slider; the top position means "and above". */
        const val ALT_TOP = 45_000
        const val ALT_STEP = 1_000

        private val EMERGENCY_SQUAWKS = setOf("7500", "7600", "7700")

        private fun Aircraft.has(f: FlagFilter) = when (f) {
            FlagFilter.MILITARY -> isMilitary
            FlagFilter.INTERESTING -> dbFlags and 2 != 0
            FlagFilter.EMERGENCY -> squawk in EMERGENCY_SQUAWKS || isEmergency
        }

        /** Each word must be found in one of the aircraft's names. */
        fun matchesText(a: Aircraft, text: String): Boolean {
            val names = listOfNotNull(a.callsign, a.registration, a.typeCode, a.hex).map { it.uppercase() }
            return text.uppercase().split(' ').filter { it.isNotEmpty() }.all { w -> names.any { w in it } }
        }
    }
}

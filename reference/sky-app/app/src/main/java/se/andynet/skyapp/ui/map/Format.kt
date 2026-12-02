package se.andynet.skyapp.ui.map

import se.andynet.skyapp.data.LabelField
import se.andynet.skyapp.data.adsb.Aircraft
import se.andynet.skyapp.data.routes.Route
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Altitude colour scale written for this app (not taken from tar1090): hue moves from
 * orange near the ground through yellow, green and cyan to blue and violet at cruise.
 */
object AltitudeColors {
    private val stops = listOf(
        0 to 20f,
        4_000 to 50f,
        10_000 to 120f,
        20_000 to 185f,
        30_000 to 225f,
        40_000 to 285f,
    )
    const val GROUND = "#8C8C8C"
    const val UNKNOWN = "#B0B0B0"

    fun hex(altitudeFt: Int?, onGround: Boolean): String {
        if (onGround) return GROUND
        val alt = altitudeFt ?: return UNKNOWN
        val hue = when {
            alt <= stops.first().first -> stops.first().second
            alt >= stops.last().first -> stops.last().second
            else -> {
                val i = stops.indexOfLast { it.first <= alt }
                val (a0, h0) = stops[i]
                val (a1, h1) = stops[i + 1]
                h0 + (h1 - h0) * (alt - a0).toFloat() / (a1 - a0)
            }
        }
        return hslToHex(hue, 0.85f, 0.55f)
    }

    /** Plain Kotlin HSL → "#RRGGBB" (no Android classes, so it also runs in unit tests). */
    private fun hslToHex(h: Float, s: Float, l: Float): String {
        val c = (1 - abs(2 * l - 1)) * s
        val x = c * (1 - abs((h / 60f) % 2 - 1))
        val m = l - c / 2
        val (r, g, b) = when {
            h < 60 -> Triple(c, x, 0f)
            h < 120 -> Triple(x, c, 0f)
            h < 180 -> Triple(0f, c, x)
            h < 240 -> Triple(0f, x, c)
            h < 300 -> Triple(x, 0f, c)
            else -> Triple(c, 0f, x)
        }
        fun ch(v: Float) = ((v + m) * 255).roundToInt().coerceIn(0, 255)
        return String.format(Locale.ROOT, "#%02X%02X%02X", ch(r), ch(g), ch(b))
    }
}

object Fmt {
    fun altitude(a: Aircraft): String? = when {
        a.onGround -> "Ground"
        a.altitude != null -> "%,d ft".format(Locale.ROOT, a.altitude).replace(',', ' ')
        else -> null
    }

    fun feet(v: Double?): String? = v?.let { "%,d ft".format(Locale.ROOT, it.roundToInt()).replace(',', ' ') }
    fun knots(v: Double?): String? = v?.let { "${it.roundToInt()} kt" }
    fun degrees(v: Double?): String? = v?.let { "${it.roundToInt()}°" }
    fun nm(v: Double?): String? = v?.let { "%.1f nm".format(Locale.ROOT, it) }
    fun rate(v: Int?): String? = v?.let {
        val s = "%,d".format(Locale.ROOT, abs(it)).replace(',', ' ')
        when {
            it > 0 -> "+$s ft/min"
            it < 0 -> "−$s ft/min"
            else -> "0 ft/min"
        }
    }

    /**
     * Sweden's transition altitude: 5000 ft unless an area publishes another (AIP ES ENR 1.7,
     * "the highest of 5000 ft AMSL or 3000 ft AGL"). Below it ATC gives altitudes in feet,
     * above it flight levels.
     */
    const val TRANSITION_ALTITUDE_FT = 5000

    /** "FL347" at or above the transition altitude, "2625ft" below it, as ATC would say it. */
    fun labelAltitude(ft: Int): String =
        if (ft >= TRANSITION_ALTITUDE_FT) "FL" + (ft / 100).toString().padStart(3, '0') else "${ft}ft"

    /** Map label: identity on the first line, the route on its own line, numbers last. */
    fun label(a: Aircraft, fields: Set<LabelField>, route: Route? = null): String {
        if (fields.isEmpty()) return ""
        val line1 = buildList {
            if (LabelField.CALLSIGN in fields) (a.callsign ?: a.registration ?: a.hex.uppercase()).let(::add)
            if (LabelField.REGISTRATION in fields) a.registration?.takeIf { it != a.callsign }?.let(::add)
            if (LabelField.TYPE in fields) a.typeCode?.let(::add)
        }
        val line2 = buildList {
            if (LabelField.ALTITUDE in fields) {
                when {
                    a.onGround -> add("GND")
                    a.altitude != null -> add(labelAltitude(a.altitude))
                }
            }
            if (LabelField.SPEED in fields) a.groundSpeed?.let { add("${it.roundToInt()}kt") }
            if (LabelField.VERTICAL_RATE in fields) a.verticalRate?.takeIf { abs(it) >= 200 }?.let {
                add(if (it > 0) "↑" else "↓")
            }
            if (LabelField.SQUAWK in fields) a.squawk?.let(::add)
        }
        val routeLine = if (LabelField.ROUTE in fields && route != null) listOf(route.airports.joinToString("-") { it.code }) else emptyList()
        return listOf(line1, routeLine, line2).filter { it.isNotEmpty() }.joinToString("\n") { it.joinToString(" ") }
    }

    private val categories = mapOf(
        "A1" to "Light", "A2" to "Small", "A3" to "Large", "A4" to "High vortex large",
        "A5" to "Heavy", "A6" to "High performance", "A7" to "Rotorcraft",
        "B1" to "Glider", "B2" to "Lighter than air", "B3" to "Parachutist", "B4" to "Ultralight",
        "B6" to "UAV", "B7" to "Space vehicle",
        "C1" to "Emergency vehicle", "C2" to "Service vehicle", "C3" to "Obstacle",
    )

    fun category(code: String?): String? = code?.let { c -> categories[c]?.let { "$c · $it" } ?: c }

    fun source(type: String?): String? = when (type) {
        null -> null
        "adsb_icao", "adsb_icao_nt" -> "ADS-B"
        "adsr_icao" -> "ADS-R"
        "tisb_icao", "tisb_trackfile", "tisb_other" -> "TIS-B"
        "mlat" -> "MLAT"
        "mode_s" -> "Mode S"
        "adsc" -> "ADS-C"
        else -> type
    }

    fun dbFlags(flags: Int): String? = buildList {
        if (flags and 1 != 0) add("Military")
        if (flags and 2 != 0) add("Interesting")
        if (flags and 4 != 0) add("PIA")
        if (flags and 8 != 0) add("LADD")
    }.ifEmpty { null }?.joinToString(", ")
}

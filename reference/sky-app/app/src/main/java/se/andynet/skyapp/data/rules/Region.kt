package se.andynet.skyapp.data.rules

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * An area a rule is limited to (sky-alert's `rules.Region`): one circle or one
 * polygon. Points are [lat, lon] in degrees. A rule with an area never matches an aircraft
 * without a position.
 */
@Serializable
data class Region(
    val type: String,
    val center: List<Double>? = null,
    @SerialName("radius_km") val radiusKm: Double? = null,
    val points: List<List<Double>>? = null,
) {
    val isCircle get() = type == "circle"

    companion object {
        const val DEFAULT_RADIUS_KM = 25.0

        fun circle(lat: Double, lon: Double, km: Double = DEFAULT_RADIUS_KM) =
            Region("circle", center = listOf(lat, lon), radiusKm = km)

        fun polygon(points: List<Pair<Double, Double>>) = Region("polygon", points = points.map { listOf(it.first, it.second) })
    }
}

/** Geometry for areas, the same as sky-alert's (`server/internal/rules/region.go`). */
object Geo {
    private const val R = 6371.0
    private const val RAD = Math.PI / 180

    const val MAX_RADIUS_KM = 2000.0
    const val MAX_POLY_POINTS = 500

    fun haversineKm(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val dLat = (lat2 - lat1) * RAD
        val dLon = (lon2 - lon1) * RAD
        val h = sin(dLat / 2).let { it * it } + cos(lat1 * RAD) * cos(lat2 * RAD) * sin(dLon / 2).let { it * it }
        return 2 * R * asin(sqrt(h))
    }

    /** The point [km] away from (lat, lon) towards [bearing] (degrees from north). */
    fun destination(lat: Double, lon: Double, bearing: Double, km: Double): Pair<Double, Double> {
        val d = km / R
        val b = bearing * RAD
        val lat1 = lat * RAD
        val lon1 = lon * RAD
        val lat2 = asin(sin(lat1) * cos(d) + cos(lat1) * sin(d) * cos(b))
        val lon2 = lon1 + atan2(sin(b) * sin(d) * cos(lat1), cos(d) - sin(lat1) * sin(lat2))
        return lat2 / RAD to ((lon2 / RAD + 540) % 360) - 180
    }

    /** A circle as a ring of points. */
    fun circleRing(lat: Double, lon: Double, km: Double, steps: Int = 72): List<Pair<Double, Double>> =
        (0 until steps).map { destination(lat, lon, 360.0 * it / steps, km) }

    /** Even-odd ray casting on plain lat/lon, as sky-alert does. */
    fun inPolygon(pts: List<List<Double>>, lat: Double, lon: Double): Boolean {
        var inside = false
        var j = pts.size - 1
        for (i in pts.indices) {
            val yi = pts[i][0]; val xi = pts[i][1]
            val yj = pts[j][0]; val xj = pts[j][1]
            if ((yi > lat) != (yj > lat) && lon < (xj - xi) * (lat - yi) / (yj - yi) + xi) inside = !inside
            j = i
        }
        return inside
    }

    /** What's wrong with [r] (the same checks as sky-alert), or null. */
    fun validate(r: Region): String? = when (r.type) {
        "circle" -> when {
            r.center?.size != 2 || !valid(r.center[0], r.center[1]) -> "The circle needs a centre"
            r.radiusKm == null || r.radiusKm <= 0 || r.radiusKm > MAX_RADIUS_KM -> "The radius must be between 0 and ${MAX_RADIUS_KM.toInt()} km"
            else -> null
        }
        "polygon" -> when {
            (r.points?.size ?: 0) < 3 -> "An area needs at least 3 corners"
            r.points!!.size > MAX_POLY_POINTS -> "An area can have at most $MAX_POLY_POINTS corners"
            r.points.any { it.size != 2 || !valid(it[0], it[1]) } -> "A corner is not a valid position"
            else -> null
        }
        else -> "Unknown area type ${r.type}"
    }

    private fun valid(lat: Double, lon: Double) = lat in -90.0..90.0 && lon in -180.0..180.0

    /** A test for positions, or null if [r] isn't valid. */
    fun contains(r: Region): ((Double, Double) -> Boolean)? {
        if (validate(r) != null) return null
        return if (r.isCircle) {
            val c = r.center!!
            val km = r.radiusKm!!
            { lat, lon -> haversineKm(c[0], c[1], lat, lon) <= km }
        } else {
            val pts = r.points!!.toList();
            { lat, lon -> inPolygon(pts, lat, lon) }
        }
    }

    /**
     * Adds [p] into the edge it lengthens least, so a point beside an edge bends that edge
     * instead of joining the last and first points.
     */
    fun insertPoint(pts: List<List<Double>>, p: List<Double>): List<List<Double>> {
        if (pts.size < 3) return pts + listOf(p)
        var best = 0
        var bestCost = Double.MAX_VALUE
        for (i in pts.indices) {
            val a = pts[i]
            val b = pts[(i + 1) % pts.size]
            val cost = haversineKm(a[0], a[1], p[0], p[1]) + haversineKm(p[0], p[1], b[0], b[1]) - haversineKm(a[0], a[1], b[0], b[1])
            if (cost < bestCost) { bestCost = cost; best = i + 1 }
        }
        return pts.subList(0, best) + listOf(p) + pts.subList(best, pts.size)
    }

    /** A circle turned into a hexagon on it, ready to drag into shape (as the web editor does). */
    fun toPolygon(r: Region): Region {
        val c = r.center ?: return r
        return Region.polygon(circleRing(c[0], c[1], r.radiusKm ?: Region.DEFAULT_RADIUS_KM, 6))
    }

    /** A polygon turned into the circle around its corners. */
    fun toCircle(r: Region): Region {
        val pts = r.points.orEmpty()
        if (pts.isEmpty()) return r
        val lat = pts.sumOf { it[0] } / pts.size
        val lon = pts.sumOf { it[1] } / pts.size
        val km = pts.maxOf { haversineKm(lat, lon, it[0], it[1]) }
        return Region.circle(lat, lon, (km * 10).roundToInt() / 10.0)
    }

    fun describe(r: Region): String =
        if (r.isCircle) "Circle, ${formatKm(r.radiusKm ?: 0.0)}" else "Area with ${r.points?.size ?: 0} corners"

    fun formatKm(km: Double) = if (km < 10) "%.1f km".format(java.util.Locale.ROOT, km) else "${km.roundToInt()} km"
}

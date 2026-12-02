package se.andynet.skyapp.data.rules

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import se.andynet.skyapp.data.adsb.Aircraft
import se.andynet.skyapp.data.adsb.num
import se.andynet.skyapp.data.adsb.str
import se.andynet.skyapp.data.routes.Route
import java.util.Locale

/**
 * A port of the alert server's rule matcher (`server/internal/rules`), so filters and alerts
 * share one format. Both run the same cases (`server/internal/rules/testdata/match_cases.json`).
 * Keep the two in step: change the server first, then here.
 *
 * A node is a group ([op] "all"/"any", holding [items]) or a condition ([field], [cmp], [value]).
 * Either can be negated with [not]. A condition on a value the aircraft doesn't have never
 * matches (unless it's an "exists" test), so under a "not" it does match.
 */
@Serializable
data class Node(
    val op: String? = null,
    val not: Boolean = false,
    val items: List<Node> = emptyList(),
    val field: String? = null,
    val cmp: String? = null,
    val value: JsonElement? = null,
    /** A saved list in sky-alert's library. The app has no library, so these don't compile here. */
    val list: String? = null,
) {
    val isGroup get() = op != null

    companion object {
        fun all(vararg items: Node) = Node(op = "all", items = items.toList())
        fun any(vararg items: Node) = Node(op = "any", items = items.toList())
    }
}

class RuleException(message: String) : Exception(message)

/** The aircraft being evaluated, with its route if one is known. */
class Ctx(val a: Aircraft, val route: Route? = null)

typealias Matcher = (Ctx) -> Boolean

enum class FieldKind { STRING, NUMBER, BOOL }

/** A field conditions can test. [title] and [hint] are for the editor. */
class FieldDef internal constructor(
    val name: String,
    val kind: FieldKind,
    val title: String,
    val hint: String,
    internal val str: ((Ctx) -> String)? = null,
    /** Another form of the same text (IATA for ICAO codes); either may match. */
    internal val alt: ((Ctx) -> String)? = null,
    internal val num: ((Ctx) -> Double?)? = null,
    internal val bool: ((Ctx) -> Boolean)? = null,
) {
    val cmps: List<String>
        get() = when (kind) {
            FieldKind.STRING -> Rules.STRING_CMPS
            FieldKind.NUMBER -> Rules.NUMBER_CMPS
            FieldKind.BOOL -> Rules.BOOL_CMPS
        }
}

object Rules {
    /** How deeply groups may nest, counting the root group (same as sky-alert). */
    const val MAX_DEPTH = 4

    val STRING_CMPS = listOf("eq", "glob", "contains", "regex", "between", "exists")
    val NUMBER_CMPS = listOf("lt", "lte", "gt", "gte", "eq", "between", "exists")
    val BOOL_CMPS = listOf("is")

    private fun text(name: String, title: String, hint: String, alt: ((Ctx) -> String?)? = null, get: (Ctx) -> String?) =
        FieldDef(name, FieldKind.STRING, title, hint, str = { c -> get(c).orEmpty() }, alt = alt?.let { a -> { c -> a(c).orEmpty() } })

    private fun number(name: String, title: String, hint: String, get: (Ctx) -> Double?) =
        FieldDef(name, FieldKind.NUMBER, title, hint, num = get)

    private fun flag(name: String, title: String, hint: String, get: (Ctx) -> Boolean) =
        FieldDef(name, FieldKind.BOOL, title, hint, bool = get)

    private fun dbFlag(bit: Int): (Ctx) -> Boolean = { c -> c.a.dbFlags and bit != 0 }

    private fun origin(r: Route?) = r?.airports?.firstOrNull()
    private fun destination(r: Route?) = r?.airports?.takeIf { it.size >= 2 }?.last()

    /** The fields, in the order the editor lists them. Same names and meaning as sky-alert's. */
    val FIELDS: List<FieldDef> = listOf(
        text("type", "Type", "ICAO type code, e.g. A400") { it.a.typeCode },
        text("callsign", "Callsign", "Flight / callsign") { it.a.callsign },
        text("reg", "Registration", "e.g. SE-ROM") { it.a.registration },
        text("operator", "Operator", "ICAO code from the callsign (RCH123 gives RCH)") { operator(it.a.callsign) },
        text("hex", "ICAO hex", "24-bit address, e.g. 4ab123") { it.a.hex.lowercase(Locale.ROOT) },
        text("desc", "Description", "Type description, e.g. BOEING 737-800") { it.a.description },
        number("alt", "Altitude", "Barometric altitude, ft (unknown on the ground)") { it.a.raw.num("alt_baro") },
        number("gs", "Ground speed", "Knots") { it.a.raw.num("gs") },
        text("squawk", "Squawk", "e.g. 7700") { it.a.squawk },
        flag("on_ground", "On the ground", "Reported on the ground") { it.a.onGround },
        flag("military", "Military", "Aircraft database flag", dbFlag(1)),
        flag("interesting", "Interesting", "Aircraft database flag", dbFlag(2)),
        flag("pia", "PIA", "Privacy ICAO address", dbFlag(4)),
        flag("ladd", "LADD", "On the FAA LADD list", dbFlag(8)),
        flag("emergency_active", "Emergency", "Emergency status set (not none)") { it.a.isEmergency },
        text("emergency", "Emergency status", "none, general, lifeguard, minfuel, nordo, unlawful, downed") { it.a.raw.str("emergency") },
        text("origin", "Origin", "Airport code, e.g. LPI or ESSL", alt = { origin(it.route)?.iata }) { origin(it.route)?.icao },
        text("destination", "Destination", "Airport code, e.g. LPI or ESSL", alt = { destination(it.route)?.iata }) { destination(it.route)?.icao },
        text("origin_country", "Origin country", "ISO code like SE") { origin(it.route)?.country },
        text("destination_country", "Destination country", "ISO code like SE") { destination(it.route)?.country },
        text("route", "Route", "Airport codes, e.g. GOT-HEL or ESGG-EFHK", alt = { c -> c.route?.airports?.joinToString("-") { it.iata ?: it.icao.orEmpty() } }) { c ->
            c.route?.airports?.joinToString("-") { it.icao.orEmpty() }
        },
        flag("route_plausible", "Route plausible", "A route is known and fits the position") { it.route?.plausible == true },
        text("category", "Category", "Emitter category, A1–A7, B1–B7 …") { it.a.category },
        text("source", "Source", "adsb_icao, mlat, tisb_* …") { it.a.raw.str("type") },
    )

    private val byName = FIELDS.associateBy { it.name }

    fun field(name: String?): FieldDef? = name?.let { byName[it] }

    /** ICAO operator code: three letters then a digit ("RCH123" gives "RCH"), else null. */
    fun operator(callsign: String?): String? {
        val c = callsign?.trim() ?: return null
        if (c.length < 4 || c[3] !in '0'..'9') return null
        if ((0 until 3).any { !c[it].isAsciiLetter() }) return null
        return c.substring(0, 3).uppercase(Locale.ROOT)
    }

    private fun Char.isAsciiLetter() = this in 'A'..'Z' || this in 'a'..'z'

    /** Validates [root] (which must be a group) and returns its matcher. Throws [RuleException]. */
    fun compile(root: Node): Matcher {
        if (!root.isGroup) throw RuleException("match must be a group (op \"all\" or \"any\")")
        return compileNode(root, "match", 1)
    }

    /**
     * [root] limited to [region] (null: anywhere), or null if either isn't valid. An aircraft
     * without a position never matches a rule with an area, as in sky-alert.
     */
    fun compileWithRegion(root: Node, region: Region?): Matcher? {
        val m = try { compile(root) } catch (_: RuleException) { return null }
        if (region == null) return m
        val inside = Geo.contains(region) ?: return null
        return { c -> val lat = c.a.lat; val lon = c.a.lon; lat != null && lon != null && inside(lat, lon) && m(c) }
    }

    /** null if [root] is valid, else what's wrong with it. */
    fun validate(root: Node): String? = try { compile(root); null } catch (e: RuleException) { e.message }

    private fun compileNode(n: Node, path: String, depth: Int): Matcher {
        if (n.op != null) {
            if (n.field != null || n.cmp != null || n.value.isSet() || n.list != null) {
                throw RuleException("$path: a node is either a group (op) or a condition (field), not both")
            }
            if (depth > MAX_DEPTH) throw RuleException("$path: groups nested deeper than $MAX_DEPTH levels")
            if (n.items.isEmpty()) throw RuleException("$path: group has no items")
            val ms = n.items.mapIndexed { i, it -> compileNode(it, "$path.items[$i]", depth + 1) }
            val m: Matcher = when (n.op) {
                "all" -> { c -> ms.all { it(c) } }
                "any" -> { c -> ms.any { it(c) } }
                else -> throw RuleException("$path: op must be \"all\" or \"any\", not \"${n.op}\"")
            }
            return negate(m, n.not)
        }
        if (n.field.isNullOrEmpty()) throw RuleException("$path: node has neither op nor field")
        if (n.items.isNotEmpty()) throw RuleException("$path: a condition cannot have items")
        val m = try {
            compileCondition(n)
        } catch (e: RuleException) {
            throw RuleException("$path: ${e.message}")
        }
        return negate(m, n.not)
    }

    private fun negate(m: Matcher, not: Boolean): Matcher = if (not) { c -> !m(c) } else m

    private fun JsonElement?.isSet() = this != null && this != JsonNull

    private fun compileCondition(n: Node): Matcher {
        val f = byName[n.field] ?: throw RuleException("unknown field \"${n.field}\"")
        if (n.list != null) throw RuleException("saved lists are only available in sky-alert")
        if (n.cmp == "exists") {
            val want = if (n.value.isSet()) n.value.asBool() ?: throw RuleException("exists takes true or false") else true
            return when (f.kind) {
                FieldKind.STRING -> { c -> (f.str!!(c).isNotEmpty() || f.alt?.invoke(c)?.isNotEmpty() == true) == want }
                FieldKind.NUMBER -> { c -> (f.num!!(c) != null) == want }
                FieldKind.BOOL -> throw RuleException("field \"${n.field}\" does not support exists")
            }
        }
        return when (f.kind) {
            FieldKind.STRING -> compileString(f, n)
            FieldKind.NUMBER -> compileNumber(f, n)
            FieldKind.BOOL -> compileBool(f, n)
        }
    }

    private fun JsonElement?.asBool(): Boolean? = (this as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull
    private fun JsonElement?.asNumber(): Double? = (this as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull

    /** "x" or ["x", "y"]. */
    private fun stringList(v: JsonElement?): List<String> = when {
        v is JsonPrimitive && v.isString -> listOf(v.content)
        v is JsonArray && v.all { it is JsonPrimitive && it.isString } -> v.map { (it as JsonPrimitive).content }
        else -> throw RuleException("value must be a string or a list of strings")
    }

    private fun compileString(f: FieldDef, n: Node): Matcher {
        if (!n.value.isSet()) throw RuleException("${n.cmp} needs a value")
        val clean = stringList(n.value).map { it.trim() }.filter { it.isNotEmpty() }
        if (clean.isEmpty()) throw RuleException("${n.cmp} needs a non-empty value")
        val test = stringTest(n, clean)
        val get = f.str!!
        val alt = f.alt ?: return { c -> test(get(c)) }
        return { c -> test(get(c)) || test(alt(c)) }
    }

    /** The comparison itself, on one value ("" never matches). */
    private fun stringTest(n: Node, clean: List<String>): (String) -> Boolean = when (n.cmp) {
        "eq", "in" -> {
            val set = clean.mapTo(HashSet()) { it.lowercase(Locale.ROOT) }
            val t: (String) -> Boolean = { s -> s.isNotEmpty() && s.lowercase(Locale.ROOT) in set }
            t
        }
        "contains" -> {
            val vs = clean.map { it.lowercase(Locale.ROOT) }
            val t: (String) -> Boolean = { s -> val l = s.lowercase(Locale.ROOT); l.isNotEmpty() && vs.any { it in l } }
            t
        }
        "glob", "regex" -> {
            val parts = clean.map { v ->
                if (n.cmp == "glob") "^" + globToRegex(v) + "$"
                else {
                    try { Regex(v) } catch (e: Exception) { throw RuleException("bad regex \"$v\": ${e.message}") }
                    "(?:$v)"
                }
            }
            val re = try {
                Regex(parts.joinToString("|"), RegexOption.IGNORE_CASE)
            } catch (e: Exception) {
                throw RuleException("bad pattern: ${e.message}")
            }
            val t: (String) -> Boolean = { s -> s.isNotEmpty() && re.containsMatchIn(s) }
            t
        }
        "between" -> {
            if (clean.size != 2) throw RuleException("between needs [low, high]")
            val lo = clean[0].lowercase(Locale.ROOT)
            val hi = clean[1].lowercase(Locale.ROOT)
            // Compared as strings of equal length (squawks 7000..7077, hex ranges).
            val t: (String) -> Boolean = { s ->
                val l = s.lowercase(Locale.ROOT)
                l.isNotEmpty() && l.length == lo.length && l.length == hi.length && l >= lo && l <= hi
            }
            t
        }
        else -> throw RuleException("unknown comparison \"${n.cmp}\" for text field \"${n.field}\"")
    }

    /** * and ? wildcards; everything else literal. */
    private fun globToRegex(g: String) = buildString {
        for (ch in g) when (ch) {
            '*' -> append(".*")
            '?' -> append('.')
            else -> append(Regex.escape(ch.toString()))
        }
    }

    private fun compileNumber(f: FieldDef, n: Node): Matcher {
        val get = f.num!!
        if (n.cmp !in setOf("lt", "lte", "gt", "gte", "eq", "between")) {
            throw RuleException("unknown comparison \"${n.cmp}\" for number field \"${n.field}\"")
        }
        if (n.cmp == "between") {
            val arr = n.value as? JsonArray
            val r = arr?.map { it.asNumber() }
            if (r == null || r.size != 2 || r.any { it == null }) throw RuleException("between needs [low, high]")
            val lo = minOf(r[0]!!, r[1]!!)
            val hi = maxOf(r[0]!!, r[1]!!)
            return { c -> val v = get(c); v != null && v >= lo && v <= hi }
        }
        val x = n.value.asNumber() ?: throw RuleException("${n.cmp} needs a number")
        val cmp: (Double) -> Boolean = when (n.cmp) {
            "lt" -> { v -> v < x }
            "lte" -> { v -> v <= x }
            "gt" -> { v -> v > x }
            "gte" -> { v -> v >= x }
            else -> { v -> v == x }
        }
        return { c -> val v = get(c); v != null && cmp(v) }
    }

    private fun compileBool(f: FieldDef, n: Node): Matcher {
        if (n.cmp != "is") throw RuleException("field \"${n.field}\" only supports \"is\"")
        val want = if (n.value.isSet()) n.value.asBool() ?: throw RuleException("is takes true or false") else true
        val get = f.bool!!
        return { c -> get(c) == want }
    }
}

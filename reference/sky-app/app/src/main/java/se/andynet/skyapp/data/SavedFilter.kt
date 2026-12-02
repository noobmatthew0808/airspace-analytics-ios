package se.andynet.skyapp.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import se.andynet.skyapp.data.adsb.Aircraft
import se.andynet.skyapp.data.routes.Route
import se.andynet.skyapp.data.rules.Ctx
import se.andynet.skyapp.data.rules.Matcher
import se.andynet.skyapp.data.rules.Node
import se.andynet.skyapp.data.rules.Region
import se.andynet.skyapp.data.rules.RuleException
import se.andynet.skyapp.data.rules.Rules
import java.util.UUID

/** A named filter built with the rule editor. [match] is sky-alert's format. */
@Serializable
data class SavedFilter(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "",
    val enabled: Boolean = true,
    val match: Node = Node.all(),
    /** Only aircraft inside this area, or null for anywhere. */
    val region: Region? = null,
) {
    companion object {
        private val listSerializer = ListSerializer(serializer())
        fun decodeList(s: String): List<SavedFilter> =
            runCatching { Http.json.decodeFromString(listSerializer, s) }.getOrDefault(emptyList())
        fun encodeList(l: List<SavedFilter>): String = Http.json.encodeToString(listSerializer, l)
    }
}

/**
 * Everything that decides what the map shows: the quick filter AND (if any saved filters are
 * on) at least one of them. Saved filters that don't compile are ignored.
 */
class ActiveFilter(val quick: MapFilter, saved: List<SavedFilter>) {
    private val matchers: List<Matcher> = saved.filter { it.enabled }.mapNotNull { f -> Rules.compileWithRegion(f.match, f.region) }

    val savedOn: Int get() = matchers.size
    val isActive: Boolean get() = quick.isActive || matchers.isNotEmpty()

    fun matches(a: Aircraft, route: Route?): Boolean {
        if (quick.isActive && !quick.matches(a)) return false
        if (matchers.isEmpty()) return true
        val ctx = Ctx(a, route)
        return matchers.any { it(ctx) }
    }

    companion object {
        val NONE = ActiveFilter(MapFilter(), emptyList())
    }
}

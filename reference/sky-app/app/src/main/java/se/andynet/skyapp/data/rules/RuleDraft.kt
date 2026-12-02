package se.andynet.skyapp.data.rules

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import java.util.concurrent.atomic.AtomicLong

/**
 * What the rule editor edits: a [Node] tree with values kept as typed text, so half-typed
 * numbers aren't lost. The editor allows the root group plus one level of subgroups holding
 * only conditions; [fromNode] gives null for anything deeper.
 */
sealed interface Draft { val id: Long }

/** How a group combines its items. NONE is "any" negated. */
enum class GroupMode(val title: String) { ALL("All"), ANY("Any"), NONE("None") }

data class GroupDraft(
    override val id: Long = Drafts.nextId(),
    val mode: GroupMode = GroupMode.ALL,
    val items: List<Draft> = emptyList(),
) : Draft

data class CondDraft(
    override val id: Long = Drafts.nextId(),
    val field: String = "type",
    val cmp: String = "eq",
    val not: Boolean = false,
    /** The value, or comma-separated values, or the low end of "between". */
    val a: String = "",
    /** The high end of "between". */
    val b: String = "",
    /** For "is" (yes/no) and "exists" (known/unknown). */
    val flag: Boolean = true,
) : Draft {
    val def: FieldDef? get() = Rules.field(this.field)

    /** Switches field, keeping the comparison when the new field supports it. */
    fun withField(name: String): CondDraft {
        val f = Rules.field(name) ?: return this
        return copy(field = name, cmp = if (cmp in f.cmps) cmp else f.cmps.first(), flag = true)
    }
}

object Drafts {
    private val ids = AtomicLong(1)
    fun nextId() = ids.getAndIncrement()

    /** Comparisons whose value is a comma-separated list. Regex is one pattern (commas are syntax). */
    private val LIST_CMPS = setOf("eq", "in", "glob", "contains")

    /** The editor's model of [n], or null if it's deeper than the editor handles or uses saved lists. */
    fun fromNode(n: Node): GroupDraft? = group(n, depth = 1)

    private fun group(n: Node, depth: Int): GroupDraft? {
        if (!n.isGroup || depth > 2) return null
        val mode = when {
            n.op == "any" && n.not -> GroupMode.NONE
            n.op == "any" -> GroupMode.ANY
            n.op == "all" && !n.not -> GroupMode.ALL
            else -> return null // "not all" has no mode here
        }
        val items = n.items.map { if (it.isGroup) group(it, depth + 1) ?: return null else cond(it) ?: return null }
        return GroupDraft(mode = mode, items = items)
    }

    private fun cond(n: Node): CondDraft? {
        if (n.list != null) return null
        val v = n.value
        val base = CondDraft(field = n.field ?: return null, cmp = if (n.cmp == "in") "eq" else n.cmp ?: return null, not = n.not)
        return when {
            n.cmp == "is" || n.cmp == "exists" -> base.copy(flag = (v as? JsonPrimitive)?.booleanOrNull ?: true)
            n.cmp == "between" && v is JsonArray && v.size == 2 -> base.copy(a = text(v[0]), b = text(v[1]))
            v is JsonArray -> base.copy(a = v.joinToString(", ") { text(it) })
            v != null -> base.copy(a = text(v))
            else -> base
        }
    }

    private fun text(e: JsonElement): String {
        val p = e as? JsonPrimitive ?: return e.toString()
        if (p.isString) return p.content
        val d = p.doubleOrNull ?: return p.content
        return if (d == Math.floor(d) && !d.isInfinite()) d.toLong().toString() else d.toString()
    }

    fun toNode(g: GroupDraft): Node = Node(
        op = if (g.mode == GroupMode.ALL) "all" else "any",
        not = g.mode == GroupMode.NONE,
        items = g.items.map {
            when (it) {
                is GroupDraft -> toNode(it)
                is CondDraft -> toNode(it)
            }
        },
    )

    fun toNode(c: CondDraft): Node {
        val kind = c.def?.kind
        val value: JsonElement? = when {
            c.cmp == "is" || c.cmp == "exists" -> if (c.flag) null else JsonPrimitive(false)
            c.cmp == "between" -> JsonArray(listOf(scalar(c.a, kind), scalar(c.b, kind)))
            kind == FieldKind.STRING && c.cmp in LIST_CMPS -> {
                val parts = c.a.split(',').map { it.trim() }.filter { it.isNotEmpty() }
                if (parts.size == 1) JsonPrimitive(parts[0]) else JsonArray(parts.map { JsonPrimitive(it) })
            }
            else -> scalar(c.a, kind)
        }
        return Node(field = c.field, cmp = c.cmp, not = c.not, value = value)
    }

    /** A number for number fields when it parses (else the text, which then fails validation). */
    private fun scalar(s: String, kind: FieldKind?): JsonPrimitive {
        val t = s.trim()
        if (kind != FieldKind.NUMBER) return JsonPrimitive(t)
        val d = t.replace(',', '.').replace(" ", "").toDoubleOrNull() ?: return JsonPrimitive(t)
        return if (d == Math.floor(d) && !d.isInfinite()) JsonPrimitive(d.toLong()) else JsonPrimitive(d)
    }
}

/** Human-readable rules, for lists and the editor. */
object RuleText {
    fun cmpTitle(kind: FieldKind, cmp: String): String = when (kind) {
        FieldKind.STRING -> when (cmp) {
            "eq", "in" -> "is one of"
            "glob" -> "matches wildcard"
            "contains" -> "contains"
            "regex" -> "matches regex"
            "between" -> "is between"
            "exists" -> "is known / unknown"
            else -> cmp
        }
        FieldKind.NUMBER -> when (cmp) {
            "lt" -> "is below"
            "lte" -> "is at most"
            "gt" -> "is above"
            "gte" -> "is at least"
            "eq" -> "equals"
            "between" -> "is between"
            "exists" -> "is known / unknown"
            else -> cmp
        }
        FieldKind.BOOL -> "is"
    }

    /** One line, e.g. "Type is one of A400, C130 and (Squawk is one of 7700 or Altitude is below 1000)". */
    fun summary(n: Node): String = Drafts.fromNode(n)?.let { group(it, top = true) } ?: "Advanced rule"

    private fun group(g: GroupDraft, top: Boolean): String {
        if (g.items.isEmpty()) return "No conditions"
        val sep = if (g.mode == GroupMode.ALL) " and " else " or "
        val body = g.items.joinToString(sep) {
            when (it) {
                is GroupDraft -> "(" + group(it, top = false) + ")"
                is CondDraft -> cond(it)
            }
        }
        return if (g.mode == GroupMode.NONE) "none of: $body" else body
    }

    fun cond(c: CondDraft): String {
        val f = c.def ?: return c.field
        val not = if (c.not) "not " else ""
        return when {
            f.kind == FieldKind.BOOL -> not + (if (c.flag) "" else "not ") + f.title
            c.cmp == "exists" -> "$not${f.title} is " + if (c.flag) "known" else "unknown"
            c.cmp == "between" -> "$not${f.title} between ${c.a} and ${c.b}"
            else -> "$not${f.title} ${cmpTitle(f.kind, c.cmp)} ${c.a}"
        }.replaceFirstChar { it.uppercase() }
    }
}

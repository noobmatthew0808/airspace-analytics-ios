package se.andynet.skyapp.data.rules

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RuleDraftTest {
    private val json = Json { ignoreUnknownKeys = true }
    private fun node(s: String) = json.decodeFromString(Node.serializer(), s)
    private fun str(n: Node) = json.encodeToString(Node.serializer(), n)

    @Test fun roundTripsTheEditorsShapes() {
        val src = """{"op":"all","items":[{"field":"type","cmp":"eq","value":["A400","C130"]},""" +
            """{"op":"any","not":true,"items":[{"field":"squawk","cmp":"eq","value":"7700"},{"field":"alt","cmp":"lt","value":1000}]},""" +
            """{"field":"military","cmp":"is","value":false},{"field":"gs","cmp":"between","value":[100,250.5]},""" +
            """{"not":true,"field":"reg","cmp":"exists"}]}"""
        val draft = Drafts.fromNode(node(src))!!
        assertEquals(src, str(Drafts.toNode(draft)))
    }

    @Test fun numbersStayTextUntilTheyParse() {
        val g = GroupDraft(items = listOf(CondDraft(field = "alt", cmp = "lt", a = "1 000")))
        assertNull(Rules.validate(Drafts.toNode(g)))
        val bad = GroupDraft(items = listOf(CondDraft(field = "alt", cmp = "lt", a = "low")))
        assert(Rules.validate(Drafts.toNode(bad)) != null)
    }

    @Test fun deeperTreesAreNotEditable() {
        assertNull(Drafts.fromNode(node("""{"op":"all","items":[{"op":"any","items":[{"op":"all","items":[{"field":"military","cmp":"is"}]}]}]}""")))
        assertNull(Drafts.fromNode(node("""{"op":"all","not":true,"items":[{"field":"military","cmp":"is"}]}""")))
    }

    @Test fun summaryReadsLikeASentence() {
        val n = node("""{"op":"all","items":[{"field":"military","cmp":"is"},{"op":"any","items":[{"field":"squawk","cmp":"eq","value":["7500","7700"]},{"field":"alt","cmp":"lt","value":1000}]}]}""")
        assertEquals("Military and (Squawk is one of 7500, 7700 or Altitude is below 1000)", RuleText.summary(n))
    }

    @Test fun switchingFieldKeepsAValidComparison() {
        val c = CondDraft(field = "type", cmp = "glob").withField("alt")
        assertEquals("lt", c.cmp)
        assertEquals("is", CondDraft().withField("military").cmp)
        assertEquals("between", CondDraft(cmp = "between").withField("gs").cmp)
    }
}

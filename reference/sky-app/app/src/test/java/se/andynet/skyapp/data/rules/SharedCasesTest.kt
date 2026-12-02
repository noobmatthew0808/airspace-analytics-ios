package se.andynet.skyapp.data.rules

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test
import se.andynet.skyapp.data.adsb.Aircraft
import se.andynet.skyapp.data.routes.Airport
import se.andynet.skyapp.data.routes.Route

/**
 * Runs the rule-matching cases shared with the alert server
 * (server/internal/rules/testdata/match_cases.json), so this port and the Go original agree.
 */
class SharedCasesTest {
    private val json = Json { ignoreUnknownKeys = true }
    private val root = json.parseToJsonElement(
        javaClass.classLoader!!.getResource("match_cases.json")!!.readText()
    ).jsonObject

    private fun str(o: JsonObject, k: String) = (o[k] as? JsonPrimitive)?.content

    private val planes: Map<String, Ctx> = root["aircraft"]!!.jsonObject.mapValues { (_, v) ->
        val o = v.jsonObject
        val route = o["_route"]?.jsonObject?.let { r ->
            Route(
                callsign = "",
                airports = r["airports"]!!.jsonArray.map { a ->
                    val ao = a.jsonObject
                    Airport(iata = str(ao, "iata"), icao = str(ao, "icao"), location = null, name = null, country = str(ao, "countryiso2"))
                },
                plausible = (r["plausible"] as? JsonPrimitive)?.booleanOrNull,
            )
        }
        Ctx(Aircraft(o), route)
    }

    @Test fun casesMatchLikeSkyAlert() {
        val failures = ArrayList<String>()
        for (c in root["cases"]!!.jsonArray) {
            val o = c.jsonObject
            val name = o["name"]!!.jsonPrimitive.content
            val m = try {
                Rules.compile(json.decodeFromJsonElement(Node.serializer(), o["match"]!!))
            } catch (e: RuleException) {
                failures += "$name: ${e.message}"; continue
            }
            val want = o["want"]!!.jsonObject
            assertEquals("$name: expectations for every aircraft", planes.keys, want.keys)
            for ((plane, ctx) in planes) {
                val w = want[plane]!!.jsonPrimitive.boolean
                if (m(ctx) != w) failures += "$name: $plane got ${!w}, want $w"
            }
        }
        if (failures.isNotEmpty()) fail(failures.joinToString("\n"))
    }

    @Test fun invalidRulesDontCompile() {
        for (c in root["invalid"]!!.jsonArray) {
            val o = c.jsonObject
            val node = json.decodeFromJsonElement(Node.serializer(), o["match"]!!)
            if (Rules.validate(node) == null) fail("invalid \"${o["name"]!!.jsonPrimitive.content}\" compiled")
        }
    }

    @Test fun nodesRoundTripWithoutDefaults() {
        val n = Node.all(Node(field = "military", cmp = "is"))
        assertEquals("""{"op":"all","items":[{"field":"military","cmp":"is"}]}""", json.encodeToString(Node.serializer(), n))
    }
}

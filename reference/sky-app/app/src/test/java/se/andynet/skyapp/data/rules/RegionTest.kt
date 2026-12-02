package se.andynet.skyapp.data.rules

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import se.andynet.skyapp.data.adsb.Aircraft

class RegionTest {
    private val json = Json { ignoreUnknownKeys = true }
    // Linköping and Stockholm are about 172 km apart.
    private val linkoping = 58.41 to 15.62
    private val stockholm = 59.33 to 18.07

    @Test fun circleContainsByDistance() {
        val c = Geo.contains(Region.circle(linkoping.first, linkoping.second, 25.0))!!
        assertTrue(c(58.5, 15.7))
        assertFalse(c(stockholm.first, stockholm.second))
        val big = Geo.contains(Region.circle(linkoping.first, linkoping.second, 180.0))!!
        assertTrue(big(stockholm.first, stockholm.second))
    }

    @Test fun polygonIsEvenOdd() {
        val square = Region.polygon(listOf(58.0 to 15.0, 59.0 to 15.0, 59.0 to 16.0, 58.0 to 16.0))
        val c = Geo.contains(square)!!
        assertTrue(c(58.5, 15.5))
        assertFalse(c(58.5, 16.5))
    }

    @Test fun validationMatchesSkyAlert() {
        assertNull(Geo.validate(Region.circle(58.0, 15.0, 10.0)))
        assertNotNull(Geo.validate(Region.circle(58.0, 15.0, 0.0)))
        assertNotNull(Geo.validate(Region.circle(58.0, 15.0, 2500.0)))
        assertNotNull(Geo.validate(Region.polygon(listOf(58.0 to 15.0, 59.0 to 15.0))))
        assertNotNull(Geo.validate(Region("blob")))
    }

    @Test fun insertedPointGoesIntoTheNearestEdge() {
        val sq = listOf(listOf(0.0, 0.0), listOf(0.0, 1.0), listOf(1.0, 1.0), listOf(1.0, 0.0))
        // Just outside the edge between corners 1 and 2 (lon 1).
        val out = Geo.insertPoint(sq, listOf(0.5, 1.2))
        assertEquals(listOf(0.5, 1.2), out[2])
        assertEquals(5, out.size)
    }

    @Test fun circleToPolygonAndBack() {
        val hex = Geo.toPolygon(Region.circle(linkoping.first, linkoping.second, 20.0))
        assertEquals(6, hex.points!!.size)
        val back = Geo.toCircle(hex)
        assertEquals(20.0, back.radiusKm!!, 0.5)
    }

    @Test fun regionLimitsARuleAndNeedsAPosition() {
        val node = Node.all(Node(field = "military", cmp = "is"))
        val m = Rules.compileWithRegion(node, Region.circle(linkoping.first, linkoping.second, 30.0))!!
        fun ac(s: String) = Ctx(Aircraft(json.parseToJsonElement(s).jsonObject))
        assertTrue(m(ac("""{"hex":"a","dbFlags":1,"lat":58.42,"lon":15.6}""")))
        assertFalse(m(ac("""{"hex":"b","dbFlags":1,"lat":59.33,"lon":18.07}""")))
        assertFalse(m(ac("""{"hex":"c","dbFlags":1}""")))
        assertNull(Rules.compileWithRegion(node, Region.circle(0.0, 0.0, -1.0)))
    }

    @Test fun serialisesLikeSkyAlert() {
        val s = json.encodeToString(Region.serializer(), Region.circle(58.0, 15.0, 25.0))
        assertEquals("""{"type":"circle","center":[58.0,15.0],"radius_km":25.0}""", s)
        val p = json.decodeFromString(Region.serializer(), """{"type":"polygon","points":[[58,15],[59,15],[59,16]]}""")
        assertEquals(3, p.points!!.size)
    }
}

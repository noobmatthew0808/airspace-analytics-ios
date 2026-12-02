package se.andynet.skyapp.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import se.andynet.skyapp.data.adsb.Aircraft

class MapFilterTest {
    private fun ac(json: String) = Aircraft(Json.parseToJsonElement(json).jsonObject)

    private val airliner = ac("""{"hex":"4ab123","flight":"SAS123  ","r":"SE-ROA","t":"A20N","alt_baro":36000}""")
    private val heli = ac("""{"hex":"4ac001","flight":"SWEPOL1","r":"SE-JPA","t":"EC35","alt_baro":1500}""")
    private val gripen = ac("""{"hex":"4a8001","t":"JAS39","alt_baro":12000,"dbFlags":1}""")
    private val taxiing = ac("""{"hex":"4ab999","t":"B738","alt_baro":"ground"}""")
    private val mayday = ac("""{"hex":"400001","t":"C172","alt_baro":2000,"squawk":"7700"}""")

    @Test fun emptyFilterMatchesEverything() {
        val f = MapFilter()
        assertFalse(f.isActive)
        listOf(airliner, heli, gripen, taxiing, mayday).forEach { assertTrue(f.matches(it)) }
    }

    @Test fun kindsAreOredWithinTheGroup() {
        val f = MapFilter(kinds = setOf(KindFilter.AIRLINER, KindFilter.HELICOPTER))
        assertTrue(f.matches(airliner))
        assertTrue(f.matches(heli))
        assertFalse(f.matches(mayday))
    }

    @Test fun groupsAreAnded() {
        val f = MapFilter(kinds = setOf(KindFilter.HELICOPTER, KindFilter.AIRLINER), flags = setOf(FlagFilter.MILITARY))
        assertFalse(f.matches(heli))
        assertFalse(f.matches(gripen)) // military, but not one of the kinds
        assertTrue(MapFilter(flags = setOf(FlagFilter.MILITARY)).matches(gripen))
    }

    @Test fun emergencyBySquawk() {
        val f = MapFilter(flags = setOf(FlagFilter.EMERGENCY))
        assertTrue(f.matches(mayday))
        assertFalse(f.matches(airliner))
    }

    @Test fun altitudeBandCountsGroundAsZero() {
        val low = MapFilter(maxFt = 5_000)
        assertTrue(low.matches(taxiing))
        assertTrue(low.matches(heli))
        assertFalse(low.matches(airliner))
        val high = MapFilter(minFt = 10_000)
        assertFalse(high.matches(taxiing))
        assertTrue(high.matches(airliner)) // top of the slider = no upper limit
    }

    @Test fun textMatchesAnyNameAndEveryWord() {
        assertTrue(MapFilter(text = "sas").matches(airliner))
        assertTrue(MapFilter(text = "se-ro").matches(airliner))
        assertTrue(MapFilter(text = "4AB1").matches(airliner))
        assertTrue(MapFilter(text = "sas a20n").matches(airliner))
        assertFalse(MapFilter(text = "sas b738").matches(airliner))
    }
}

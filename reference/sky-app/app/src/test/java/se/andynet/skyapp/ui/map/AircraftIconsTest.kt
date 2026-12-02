package se.andynet.skyapp.ui.map

import org.junit.Assert.assertEquals
import org.junit.Test

class AircraftIconsTest {
    private fun cls(t: String?, cat: String? = null) = AircraftIcons.classify(t, cat)

    @Test fun commonTypesComeFromTheTable() {
        assertEquals(IconClass.JET_NARROW, cls("A20N").cls)
        assertEquals(IconClass.JET_NARROW, cls("B38M").cls)
        assertEquals(IconClass.JET_WIDE, cls("A359").cls)
        assertEquals(IconClass.JET_QUAD, cls("A388").cls)
        assertEquals(IconClass.JET_REGIONAL, cls("CRJ9").cls)
        assertEquals(IconClass.TURBOPROP, cls("AT76").cls)
        assertEquals(IconClass.LIGHT, cls("C172").cls)
        assertEquals(IconClass.HELICOPTER, cls("EC35").cls)
        assertEquals(IconClass.FIGHTER, cls("EUFI").cls)
        assertEquals(IconSource.TABLE, cls("A20N").source)
    }

    @Test fun exactCodesWinOverPrefixes() {
        // "C1" is the light-aircraft prefix, but the C-130 and C-17 are listed exactly.
        assertEquals(IconClass.TURBOPROP, cls("C130").cls)
        assertEquals(IconClass.JET_QUAD, cls("C17").cls)
        // "PA" is light, but the Cheyenne turboprops are listed exactly.
        assertEquals(IconClass.TURBOPROP, cls("PAY3").cls)
    }

    @Test fun familiesMatchByPrefix() {
        assertEquals(IconClass.JET_NARROW, cls("A32X").cls)
        assertEquals(IconClass.JET_WIDE, cls("B77F").cls)
        assertEquals(IconSource.TABLE, cls("B77F").source)
    }

    @Test fun unknownTypesFallBackToCategoryThenGeneric() {
        assertEquals(IconChoice(IconClass.HELICOPTER, IconSource.CATEGORY), cls("ZZZZ", "A7"))
        assertEquals(IconChoice(IconClass.JET_WIDE, IconSource.CATEGORY), cls(null, "A5"))
        assertEquals(IconChoice(IconClass.GENERIC, IconSource.GENERIC), cls("ZZZZ", "A2"))
        assertEquals(IconChoice(IconClass.GENERIC, IconSource.GENERIC), cls(null, null))
    }
}

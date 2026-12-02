package se.andynet.skyapp.ui.map

import org.junit.Assert.assertEquals
import org.junit.Test

class AltitudeLabelTest {
    @Test fun feetBelowTransitionAltitude() {
        assertEquals("2625ft", Fmt.labelAltitude(2625))
        assertEquals("4975ft", Fmt.labelAltitude(4975))
    }

    @Test fun flightLevelFromTransitionAltitude() {
        assertEquals("FL050", Fmt.labelAltitude(5000))
        assertEquals("FL347", Fmt.labelAltitude(34_725))
    }
}

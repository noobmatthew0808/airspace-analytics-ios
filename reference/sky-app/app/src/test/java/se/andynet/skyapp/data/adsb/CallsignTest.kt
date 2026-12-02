package se.andynet.skyapp.data.adsb

import org.junit.Assert.assertEquals
import org.junit.Test

class CallsignTest {
    @Test
    fun cleansFlightField() {
        assertEquals("SAS123", cleanCallsign("SAS123  "))
        assertEquals(null, cleanCallsign("@@@@@@@@"))
        assertEquals(null, cleanCallsign("        "))
        assertEquals(null, cleanCallsign(null))
        assertEquals("SEABC", cleanCallsign("SEABC@@@"))
    }
}

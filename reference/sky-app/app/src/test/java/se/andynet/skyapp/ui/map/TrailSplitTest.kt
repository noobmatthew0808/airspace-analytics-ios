package se.andynet.skyapp.ui.map

import org.junit.Assert.assertEquals
import org.junit.Test
import org.maplibre.geojson.Feature
import se.andynet.skyapp.data.adsb.TrailPoint

class TrailSplitTest {
    private fun p(t: Double, newLeg: Boolean = false, alt: Int = 30_000) =
        TrailPoint(58.0 + t / 10_000, 15.0, alt, false, t, newLeg)

    @Test fun keepsWholeTrailWithoutBreaks() {
        val pts = (0..10).map { p(it * 10.0) }
        assertEquals(pts, currentLeg(pts))
    }

    @Test fun cutsAtALongGap() {
        // Inbound flight, 40 min on the ground, outbound flight: only the outbound one stays.
        val inbound = (0..5).map { p(it * 10.0) }
        val outbound = (0..5).map { p(3000.0 + it * 10.0) }
        assertEquals(outbound, currentLeg(inbound + outbound))
    }

    @Test fun cutsAtANewLegFlag() {
        val a = (0..5).map { p(it * 10.0) }
        val b = listOf(p(70.0, newLeg = true)) + (1..5).map { p(70.0 + it * 10.0) }
        assertEquals(b, currentLeg(a + b))
    }

    @Test fun shortGapsBecomeDottedConnectors() {
        // A 3-minute coverage gap: two solid pieces and one gap connector.
        val pts = (0..5).map { p(it * 10.0) } + (0..5).map { p(230.0 + it * 10.0) }
        val lines = ArrayList<Feature>()
        val gaps = ArrayList<Feature>()
        trailFeatures(pts, lines, gaps)
        assertEquals(1, gaps.size)
        assertEquals(2, lines.size)
    }

    @Test fun noGapsForADenseTrail() {
        val lines = ArrayList<Feature>()
        val gaps = ArrayList<Feature>()
        trailFeatures((0..30).map { p(it * 8.0) }, lines, gaps)
        assertEquals(0, gaps.size)
        assertEquals(1, lines.size)
    }
}

class AltitudeColorsTest {
    @Test fun knownColours() {
        assertEquals(AltitudeColors.GROUND, AltitudeColors.hex(null, true))
        assertEquals(AltitudeColors.UNKNOWN, AltitudeColors.hex(null, false))
        // Hue 120 (green), 85 % saturation, 55 % lightness.
        assertEquals("#2BEE2B", AltitudeColors.hex(10_000, false)) // checked with Python colorsys
    }
}

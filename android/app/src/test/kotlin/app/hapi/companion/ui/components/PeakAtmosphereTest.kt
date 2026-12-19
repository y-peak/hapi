package app.hapi.companion.ui.components

import app.hapi.companion.ui.theme.Daylight
import kotlin.math.abs
import org.junit.Assert.*
import org.junit.Test

class PeakAtmosphereTest {
    private fun at(hour: Float, phase: Float = .25f) = Atmosphere(Daylight(hour, phase))

    @Test fun mistSunlitCloudsAndAlpenglowHaveDifferentPeaks() {
        val dawn = at(6.75f)
        assertEquals(1f, dawn.mist, .001f)
        assertEquals(0f, dawn.afterglow, .001f)
        val noon = at(12f)
        assertEquals(0f, noon.mist, .001f)
        assertEquals(1f, noon.clouds, .001f)
        assertEquals(0f, noon.warmth, .001f)
        assertEquals(1f, at(17.9f).afterglow, .001f)
        assertEquals(0f, at(3f).clouds, .001f)
    }

    @Test fun twilightAndMidnightNeverFlash() {
        var prev = at(0f)
        for (minute in 1..1440) {
            val now = at(minute % 1440 / 60f)
            assertTrue(abs(prev.mist - now.mist) < .025f)
            assertTrue(abs(prev.clouds - now.clouds) < .025f)
            assertTrue(abs(prev.afterglow - now.afterglow) < .025f)
            assertTrue(abs(prev.time.stars - now.time.stars) < .025f)
            assertTrue(abs(orbitAlpha(prev.time.moon) - orbitAlpha(now.time.moon)) < .04f)
            assertTrue(abs(orbitAlpha(prev.time.sun) - orbitAlpha(now.time.sun)) < .04f)
            prev = now
        }
    }

    @Test fun reservedOrbitLeavesRoomForUpdateButtonAndFadesBelowHorizon() {
        for (i in 0..100) {
            val t = i / 100f
            val reserved = orbitX(t, compact = false, reserveEnd = true)
            assertTrue(reserved in 0.45f..0.65f)
            assertTrue(reserved <= orbitX(t, compact = false, reserveEnd = false))
        }
        assertEquals(0f, orbitAlpha(-.1f), .001f)
        assertEquals(0f, orbitAlpha(1.1f), .001f)
        assertEquals(1f, orbitAlpha(.5f), .001f)
    }

    @Test fun lunarReflectionTracksIllumination() {
        assertEquals(0f, at(3f, 0f).moonlight, .001f)
        assertEquals(.5f, at(3f, .25f).moonlight, .001f)
        assertEquals(1f, at(3f, .5f).moonlight, .001f)
        assertEquals(at(3f, .25f).moonlight, at(3f, .75f).moonlight, .001f)
    }
}

package app.hapi.companion.ui.theme

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.math.abs
import org.junit.Assert.*
import org.junit.Test

class DaylightTest {
    @Test fun wallClockFollowsZoneWhilePhaseFollowsInstant() {
        val instant = Instant.parse("2000-01-06T18:14:00Z")
        val utc = Daylight.at(instant, ZoneOffset.UTC)
        val local = Daylight.at(instant, ZoneId.of("Asia/Shanghai"))
        assertEquals(2f + 14f / 60, local.hour, .001f)
        assertEquals(0f, local.phase, .001f)
        assertEquals(utc.phase, local.phase, 0f)
        assertEquals(.5f, Daylight.at(instant.plusSeconds(1275720), ZoneOffset.UTC).phase, .001f)
        assertTrue(local.moon in .5f..1f)
        assertTrue(local.sun < 0f)
        assertEquals(1f, local.stars, .001f)
        assertEquals(.5f, Daylight(12f, .1f).sun, .001f)
        assertEquals(0f, Daylight(12f, .1f).stars, .001f)
    }

    @Test fun hourlyScenesAndTwilightStopsAreDistinct() {
        val hours = (0..23).map { it.toFloat() } + listOf(5.5f, 6.5f, 17.5f, 18.5f, 18.75f, 19.5f)
        val scenes = hours.map { Daylight(it, .25f) }
        assertEquals(30, scenes.map { it.sky.top }.distinct().size)
        assertEquals(3f, scenes.minBy { it.light }.hour, 0f)
        assertEquals(12f, scenes.maxBy { it.light }.hour, 0f)
        assertEquals(scenes.first().sky, Daylight(24f, .25f).sky)
        for (i in 0 until 24) {
            val midpoint = Daylight(i + .3f, .25f)
            assertNotEquals(scenes[i].sky, midpoint.sky)
        }
    }

    @Test fun fullDayHasNoAbruptPaletteChangesEvenAtMidnight() {
        var last = Daylight(0f, 0f).sky
        for (minute in 1..1440) {
            val now = Daylight((minute % 1440) / 60f, 0f).sky
            fun close(a: Color, b: Color) {
                for (bit in listOf(0, 8, 16)) {
                    assertTrue("minute $minute", abs(((a.toArgb() shr bit) and 255) -
                        ((b.toArgb() shr bit) and 255)) <= 6)
                }
            }
            close(last.top, now.top)
            close(last.edge, now.edge)
            close(last.far, now.far)
            close(last.face, now.face)
            close(last.near, now.near)
            close(last.accent, now.accent)
            last = now
        }
    }

    @Test fun textContrastAndOledBlackAreStable() {
        fun check(ink: Color, bg: Color) {
            val a = ink.luminance()
            val b = bg.luminance()
            assertTrue((maxOf(a, b) + .05f) / (minOf(a, b) + .05f) >= 4.5f)
        }
        for (dark in listOf(false, true)) {
            val shell = peakScheme(if (dark) darkColorScheme() else lightColorScheme(), dark, false)
            for (minute in 0 until 1440 step 5) {
                val sky = Daylight(minute / 60f, .1f).sky
                val scheme = shell.inDaylight(sky, dark, false, false)
                check(scheme.onBackground, scheme.background)
                check(scheme.onSurface, scheme.surface)
                check(scheme.onPrimary, scheme.primary)
                check(scheme.onPrimaryContainer, scheme.primaryContainer)
                assertEquals(shell.error, scheme.error)
                val oled = shell.copy(background = Color.Black, surface = Color.Black)
                    .inDaylight(sky, true, true, false)
                assertEquals(Color.Black, oled.background)
                assertEquals(Color.Black, oled.surface)
            }
        }
    }

    @Test fun naturalThemeMaintainsContrastForEveryMinute() {
        val day = peakScheme(lightColorScheme(), false, false)
        val night = peakScheme(darkColorScheme(), true, false)
        var previous = Daylight(0f, .5f).light
        for (minute in 1..1440) {
            val time = Daylight((minute % 1440) / 60f, .5f)
            val sky = time.sky
            val colors = naturalSurfaces(
                night.inDaylight(sky, true, false, false),
                day.inDaylight(sky, false, false, false),
                time.light,
            )
            assertTrue("abrupt change at $minute", abs(previous - time.light) < .025f)
            previous = time.light
            fun check(ink: Color, bg: Color) {
                val a = ink.luminance() + .05f
                val b = bg.luminance() + .05f
                assertTrue("contrast at $minute: $ink on $bg", maxOf(a,b) / minOf(a,b) >= 4.5f)
            }
            check(colors.onBackground, colors.background)
            check(colors.onSurface, colors.surface)
            check(colors.onSurfaceVariant, colors.surfaceVariant)
            check(colors.primary, colors.surface)
            check(colors.onPrimary, colors.primary)
        }
    }
}

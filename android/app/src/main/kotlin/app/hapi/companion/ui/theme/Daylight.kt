package app.hapi.companion.ui.theme

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleStartEffect
import java.time.Instant
import java.time.ZoneId
import kotlin.math.floor

// A local, illustrated day. The stylised horizon follows wall time, never GPS.
internal data class Daylight(val hour: Float, val phase: Float) {
    val sun = (hour - 5.5f) / 13f
    val moon = ((hour + 6f) % 24f) / 12f
    val stars = ramp(17.5f, 19.5f, hour) + 1f - ramp(4.5f, 6.5f, hour)

    companion object {
        // Mean lunar month from the 2000-01-06 new moon (NASA phase catalogue).
        private val epoch = Instant.parse("2000-01-06T18:14:00Z").epochSecond

        fun at(instant: Instant, zone: ZoneId): Daylight {
            val local = instant.atZone(zone)
            val cycles = (instant.epochSecond - epoch) / (29.530588 * 86400.0)
            return Daylight(local.hour + local.minute / 60f, (cycles - floor(cycles)).toFloat())
        }
    }
}

internal fun ramp(a: Float, b: Float, t: Float): Float {
    val x = ((t - a) / (b - a)).coerceIn(0f, 1f)
    return x * x * (3f - 2f * x)
}

// Previews and isolated composables stay deterministic.
internal val LocalDaylight = compositionLocalOf { Daylight(12f, .25f) }

@Composable
internal fun rememberDaylight(): Daylight {
    val context = LocalContext.current
    fun now() = Daylight.at(Instant.now(), ZoneId.systemDefault())
    var light by remember { mutableStateOf(now()) }
    LifecycleStartEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) { light = now() }
        }
        val filter = IntentFilter(Intent.ACTION_TIME_TICK).apply {
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        light = now()
        onStopOrDispose { context.unregisterReceiver(receiver) }
    }
    return light
}

// Zenith, horizon, far rock, sunlit face, foreground and interface accent.
internal data class Sky(
    val top: Color, val edge: Color, val far: Color, val face: Color, val near: Color, val accent: Color,
) {
    fun mix(to: Sky, t: Float) = Sky(
        lerp(top, to.top, t), lerp(edge, to.edge, t), lerp(far, to.far, t),
        lerp(face, to.face, t), lerp(near, to.near, t), lerp(accent, to.accent, t),
    )
}

private fun sky(a: Long, b: Long, c: Long, d: Long, e: Long, f: Long) =
    Sky(Color(a), Color(b), Color(c), Color(d), Color(e), Color(f))

private val midnight = sky(0xff152451, 0xff7279c6, 0xff515b9e, 0xff91a5e8, 0xff182e59, 0xff6475ed)
private val blueHour = sky(0xff414b96, 0xfff4adbb, 0xff786caf, 0xffc8a6dc, 0xff31386f, 0xff9255cb)
private val daylightStops = listOf(
    0f to midnight,
    4.5f to sky(0xff233665, 0xff809ad2, 0xff526bae, 0xff8cbde3, 0xff213965, 0xff4d76cd),
    5.4f to blueHour,
    6.5f to sky(0xffafaeef, 0xffffd7ab, 0xffb499cc, 0xffffcfcd, 0xff696bb5, 0xffc25983),
    8.5f to sky(0xff93c9fa, 0xffffefd1, 0xff93b1e7, 0xffdaedfc, 0xff427bbe, 0xff387cca),
    12f to sky(0xff80c8ff, 0xffc7faef, 0xff78b7df, 0xffd6faff, 0xff396ebd, 0xff197fbc),
    15f to sky(0xff9db9ff, 0xfffeecc6, 0xff8aace5, 0xfff9f1dc, 0xff4e67b3, 0xff535ccc),
    17f to sky(0xffc5acee, 0xffffcd99, 0xffba88bc, 0xffffcfbf, 0xff6754a2, 0xffb54a83),
    18f to sky(0xff9376cb, 0xffffa780, 0xffab649a, 0xffffb194, 0xff533d8b, 0xffc4497f),
    18.8f to blueHour,
    20.5f to sky(0xff302865, 0xffa590d9, 0xff6556a9, 0xffac91e4, 0xff2c285e, 0xff805ade),
    24f to midnight,
)

internal fun Daylight.sky(): Sky {
    val i = daylightStops.indexOfFirst { it.first >= hour }.coerceAtLeast(1)
    val (a, start) = daylightStops[i - 1]
    val (b, end) = daylightStops[i]
    return start.mix(end, ramp(a, b, hour))
}

// Tint surfaces more than content. Preserve status colours, explicit palettes and pure OLED blacks.
internal fun ColorScheme.inDaylight(sky: Sky, dark: Boolean, oled: Boolean, preset: Boolean): ColorScheme {
    val strength = if (preset) .35f else 1f
    val wash = if (dark) sky.far else sky.edge
    fun tint(base: Color, weight: Float): Color {
        if (oled && base == Color.Black) return base
        return lerp(base, wash, weight * strength * if (dark) .55f else 1f)
    }
    val accent = if (dark) lerp(sky.accent, Color.White, .59f) else sky.accent
    return copy(
        background = tint(background, .20f), surface = tint(surface, .07f),
        surfaceVariant = tint(surfaceVariant, .19f), surfaceTint = lerp(surfaceTint, accent, .30f * strength),
        surfaceContainerLowest = tint(surfaceContainerLowest, .05f),
        surfaceContainerLow = tint(surfaceContainerLow, .10f),
        surfaceContainer = tint(surfaceContainer, .15f),
        surfaceContainerHigh = tint(surfaceContainerHigh, .16f),
        surfaceContainerHighest = tint(surfaceContainerHighest, .17f),
        outlineVariant = tint(outlineVariant, .20f),
        primary = lerp(primary, accent, .38f * strength),
        primaryContainer = tint(primaryContainer, .25f),
        secondaryContainer = tint(secondaryContainer, .18f),
        tertiaryContainer = tint(tertiaryContainer, .13f),
    )
}

// Perceptual light, not display brightness. Keep a long blue hour but pass
// through mid-grey relatively quickly, where neither ink has much contrast.
private val lightLevels = listOf(
    0f to .015f, 3f to 0f, 5f to .10f, 6f to .27f, 6.5f to .50f,
    7f to .73f, 10f to .96f, 12f to 1f, 15f to .96f, 17f to .84f,
    18f to .73f, 18.75f to .50f, 19.5f to .27f, 22f to .07f, 24f to .015f,
)

internal val Daylight.light: Float
    get() {
        val i = lightLevels.indexOfFirst { it.first >= hour }.coerceAtLeast(1)
        val (a, from) = lightLevels[i - 1]
        val (b, to) = lightLevels[i]
        val x = ((hour - a) / (b - a)).coerceIn(0f, 1f)
        val level = from + (to - from) * x
        val distance = (level - .5f) * 2f
        // Preserve colour in the warm shoulder hours instead of spending
        // the whole morning and evening on desaturated mid-tones.
        val remainder = 1f - kotlin.math.abs(distance)
        val eased = remainder * remainder * (.30f + .70f * remainder) * .5f
        return if (level < .5f) eased else 1f - eased
    }

internal val Daylight.isNight: Boolean get() = light < .5f

// Interpolate the material surfaces together. Each converges on the same
// twilight value so the foreground can change polarity once, without fading
// through grey on grey. Code, warnings and diffs keep their paired colours.
internal fun naturalSurfaces(night: ColorScheme, day: ColorScheme, light: Float): ColorScheme {
    val dark = light < .5f
    val base = if (dark) night else day
    val twilight = Color(0xff716fa5)
    fun tone(a: Color, b: Color) = if (dark) lerp(a, twilight, light * 2f)
        else lerp(twilight, b, light * 2f - 1f)
    val surface = tone(night.surface, day.surface)
    val background = tone(night.background, day.background)
    val variant = tone(night.surfaceVariant, day.surfaceVariant)
    val primary = base.primary.readableOn(surface)
    return base.copy(
        background = background, onBackground = base.onBackground.readableOn(background),
        surface = surface, onSurface = base.onSurface.readableOn(surface),
        surfaceVariant = variant, onSurfaceVariant = base.onSurfaceVariant.readableOn(variant),
        surfaceBright = tone(night.surfaceBright, day.surfaceBright),
        surfaceDim = tone(night.surfaceDim, day.surfaceDim),
        surfaceContainerLowest = tone(night.surfaceContainerLowest, day.surfaceContainerLowest),
        surfaceContainerLow = tone(night.surfaceContainerLow, day.surfaceContainerLow),
        surfaceContainer = tone(night.surfaceContainer, day.surfaceContainer),
        surfaceContainerHigh = tone(night.surfaceContainerHigh, day.surfaceContainerHigh),
        surfaceContainerHighest = tone(night.surfaceContainerHighest, day.surfaceContainerHighest),
        outlineVariant = tone(night.outlineVariant, day.outlineVariant),
        primary = primary, onPrimary = base.onPrimary.readableOn(primary),
    )
}

internal fun Color.readableOn(canvas: Color): Color {
    val bg = canvas.luminance() + .05f
    fun readable(ink: Color): Boolean {
        val fg = ink.luminance() + .05f
        return maxOf(fg, bg) >= 4.5f * minOf(fg, bg)
    }
    if (readable(this)) return this
    val limit = if (bg > .229f) Color.Black else Color.White
    for (step in 1..9) {
        val candidate = lerp(this, limit, step / 10f)
        if (readable(candidate)) return candidate
    }
    return limit
}

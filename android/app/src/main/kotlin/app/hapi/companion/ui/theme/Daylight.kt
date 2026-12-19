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
    private val sample = sampleDay(hour)
    val sky = sample.sky
    val light = perceptualLight(sample.level)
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

private data class LightStop(val hour: Float, val level: Float, val sky: Sky)

private fun stop(hour: Float, level: Float, top: Long, edge: Long, far: Long, face: Long, near: Long, accent: Long) =
    LightStop(hour, level, Sky(Color(top), Color(edge), Color(far), Color(face), Color(near), Color(accent)))

// One visual score for the landscape and the surrounding surfaces. Extra stops
// capture the warm horizon at dawn and the much shorter afterglow at dusk.
private val midnight = stop(0f, .025f, 0xff141f50, 0xff696cb4, 0xff4a5093, 0xff879edf, 0xff15274e, 0xff596ed7)
private val daylightStops = listOf(
    midnight,
    stop(1f, .015f, 0xff101b40, 0xff5064a3, 0xff3c5188, 0xff7d97cf, 0xff122345, 0xff4766bf),
    stop(2f, .007f, 0xff0a1936, 0xff36588a, 0xff324872, 0xff6991bd, 0xff0f213d, 0xff3d62ac),
    stop(3f, 0f,    0xff080f29, 0xff314472, 0xff293961, 0xff647fac, 0xff0b1831, 0xff384e9b),
    stop(4f, .035f, 0xff1c204e, 0xff5d66a3, 0xff474d84, 0xff807fbd, 0xff1d2450, 0xff5957b4),
    stop(5f, .10f,  0xff41467f, 0xffbf98c4, 0xff715f9d, 0xffb195ce, 0xff383969, 0xff8050b4),
    stop(5.5f,.18f, 0xff6866a4, 0xfffab5b8, 0xff9076aa, 0xffe7acd0, 0xff49447c, 0xff9d548f),
    stop(6f, .27f,  0xff998bca, 0xffffc49e, 0xffad89b6, 0xffffbbab, 0xff625592, 0xffb15383),
    stop(6.5f,.50f, 0xffbfaae1, 0xffffd1a3, 0xffbd97c6, 0xffffd2c2, 0xff7262aa, 0xffc25983),
    stop(7f, .73f,  0xffffc19f, 0xffffedd1, 0xffc3a1bc, 0xffffe9c4, 0xff8369a1, 0xffb75568),
    stop(8f, .85f,  0xff98dedf, 0xfffff1cb, 0xff88b6cc, 0xffe2fff3, 0xff407fa1, 0xff197d92),
    stop(9f, .92f,  0xff8fc2f9, 0xffe8f9f1, 0xff8bafe4, 0xffe6f9ff, 0xff4978be, 0xff3975cb),
    stop(10f,.96f,  0xff77baff, 0xffd9f2ff, 0xff79a9eb, 0xffdeefff, 0xff3e6fc1, 0xff3568cc),
    stop(11f,.985f, 0xff70cbee, 0xffd0f8ef, 0xff69b4d6, 0xffccf6ff, 0xff397eb0, 0xff1b779e),
    stop(12f,1f,    0xff86ceff, 0xffebfbff, 0xff85bdea, 0xfff1fcff, 0xff3c71bc, 0xff2673bf),
    stop(13f,.99f,  0xff82baff, 0xffd3ebff, 0xff8cabee, 0xffdff8ff, 0xff406bc4, 0xff3e63bf),
    stop(14f,.98f,  0xff73bede, 0xffc3f5ec, 0xff73b6cf, 0xffd1fcfa, 0xff367eac, 0xff217a9e),
    stop(15f,.96f,  0xff94bbf4, 0xfff9f0d8, 0xff8aace5, 0xfff9f1dc, 0xff506eb8, 0xff535ccc),
    stop(16f,.91f,  0xffb1b3ef, 0xffffe3b7, 0xffaf9dce, 0xffffe9be, 0xff7264ab, 0xff8754ac),
    stop(17f,.84f,  0xffe8abbb, 0xffffce84, 0xffc787a7, 0xffffe2a8, 0xff82539b, 0xffaf4979),
    stop(17.5f,.79f,0xffd78aba, 0xffffb177, 0xffbc719a, 0xffffd59a, 0xff743f88, 0xffbd496d),
    stop(18f,.73f,  0xffa676c3, 0xffff9983, 0xffaa608d, 0xffffb382, 0xff56367e, 0xffc4497f),
    stop(18.5f,.58f,0xff7957ae, 0xfffa90aa, 0xff915ca2, 0xfff5a3bd, 0xff483275, 0xffac45a3),
    stop(18.75f,.50f,0xff614d9f,0xffe789b9, 0xff795599, 0xffd894c2, 0xff402e6c, 0xff9c47ad),
    stop(19f,.42f,  0xff504596, 0xffc788c8, 0xff685698, 0xffc28dd0, 0xff372d68, 0xff8f48b9),
    stop(19.5f,.27f,0xff334681, 0xff888ce3, 0xff545eac, 0xffa895e5, 0xff253068, 0xff6857ca),
    stop(20f,.19f,  0xff203971, 0xff748edb, 0xff4a64ad, 0xff9eb7ef, 0xff192f61, 0xff445fc9),
    stop(21f,.13f,  0xff342763, 0xff9980cf, 0xff6353a0, 0xffaf95de, 0xff2d235d, 0xff7c58d1),
    stop(22f,.07f,  0xff241d53, 0xff776bc3, 0xff534894, 0xff9894db, 0xff211e50, 0xff6e50c0),
    stop(23f,.04f,  0xff192352, 0xff6679bd, 0xff475b99, 0xff889ede, 0xff182955, 0xff5366ca),
    midnight.copy(hour = 24f),
)

private fun sampleDay(hour: Float): LightStop {
    val i = daylightStops.indexOfFirst { it.hour >= hour }.coerceAtLeast(1)
    val a = daylightStops[i - 1]
    val b = daylightStops[i]
    val position = ((hour - a.hour) / (b.hour - a.hour)).coerceIn(0f, 1f)
    return LightStop(hour, a.level + (b.level - a.level) * position, a.sky.mix(b.sky, ramp(a.hour, b.hour, hour)))
}

// Tint surfaces more than content. Preserve status colours, explicit palettes and pure OLED blacks.
internal fun ColorScheme.inDaylight(sky: Sky, dark: Boolean, oled: Boolean, preset: Boolean): ColorScheme {
    val strength = if (preset) .35f else 1f
    val wash = if (dark) sky.far else sky.edge
    fun tint(base: Color, weight: Float): Color {
        if (oled && base == Color.Black) return base
        return lerp(base, wash, weight * strength * if (dark) .55f else 1f)
    }
    val accent = if (dark) lerp(sky.accent, Color.White, .50f) else sky.accent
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
private fun perceptualLight(level: Float): Float {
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

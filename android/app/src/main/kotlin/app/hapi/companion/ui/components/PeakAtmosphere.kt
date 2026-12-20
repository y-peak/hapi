package app.hapi.companion.ui.components

import android.animation.ValueAnimator
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import app.hapi.companion.ui.theme.Daylight
import app.hapi.companion.ui.theme.ramp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

internal data class Atmosphere(val time: Daylight) {
    private fun window(start: Float, peak: Float, end: Float) =
        ramp(start, peak, time.hour) * (1f - ramp(peak, end, time.hour))

    val mist = window(4.75f, 6.75f, 9.5f)
    val clouds = ramp(5.5f, 8f, time.hour) * (1f - ramp(17f, 19.25f, time.hour))
    val afterglow = window(15.5f, 17.9f, 19.5f)
    val warmth = maxOf(afterglow, mist * .62f)
    val moonlight = (.5 - .5 * kotlin.math.cos(time.phase * 2 * PI)).toFloat()
}

internal fun orbitX(progress: Float, compact: Boolean, reserveEnd: Boolean): Float = when {
    compact -> .16f + .68f * progress
    reserveEnd -> .45f + .20f * progress
    else -> .45f + .425f * progress
}

internal fun orbitAlpha(progress: Float) = ramp(0f, .06f, progress) * (1f - ramp(.94f, 1f, progress))

// Read these states in Canvas only. A passing cloud must never recompose the feed.
internal class SkyMotion {
    // Eight-minute orbit. The same clock drives the clouds, lake and moon glow.
    var seconds by mutableFloatStateOf(0f)
    val drift get() = (seconds / 240f) % 1f
    var star by mutableIntStateOf(0)
    val flash = Animatable(0f)
}

@Composable
internal fun rememberSkyMotion(air: Atmosphere, compact: Boolean): SkyMotion {
    val owner = LocalLifecycleOwner.current
    val motion = remember { SkyMotion() }
    val stars = air.time.stars > .25f
    if (compact || LocalInspectionMode.current || !ValueAnimator.areAnimatorsEnabled()) return motion
    LaunchedEffect(owner) {
        owner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (isActive && ValueAnimator.areAnimatorsEnabled()) {
                motion.seconds = (android.os.SystemClock.elapsedRealtime() % 480_000L) / 1000f
                delay(100)
            }
        }
    }
    if (stars) {
        LaunchedEffect(owner) {
            owner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                motion.flash.snapTo(0f)
                var untilStreak = Random.nextInt(5, 10)
                while (isActive && ValueAnimator.areAnimatorsEnabled()) {
                    delay(Random.nextLong(3200L, 7300L))
                    if (--untilStreak == 0) {
                        motion.star = -1
                        untilStreak = Random.nextInt(9, 17)
                    } else {
                        motion.star = Random.nextInt(4)
                    }
                    motion.flash.animateTo(1f, tween(if (motion.star < 0) 900 else 1550, easing = LinearEasing))
                    motion.flash.snapTo(0f)
                }
            }
        }
    }
    return motion
}

// A seeded sky stays put across recompositions. Rotate the whole field behind
// the mountains, fading it near the title instead of moving the text layer.
private class Star(val x: Float, val y: Float, val radius: Float, val phase: Float)

private val skyStars = buildList<Star> {
    val random = Random(20261220)
    repeat(440) {
        val x = random.nextFloat() * 360f - 180f
        val y = random.nextFloat() * 360f - 180f
        if (x * x + y * y in 85f * 85f..180f * 180f &&
            none { (it.x - x) * (it.x - x) + (it.y - y) * (it.y - y) < 36f }) {
            add(Star(x, y, .38f + .54f * random.nextFloat(), random.nextFloat() * 6.28f))
        }
    }
}

internal fun DrawScope.drawStarField(seconds: Float, opacity: Float, compact: Boolean) {
    val angle = seconds * (2f * PI.toFloat() / 480f)
    val c = cos(angle)
    val s = sin(angle)
    for (star in skyStars) {
        val x = (215f + c * star.x - s * star.y) / 330f
        val y = (130f + s * star.x + c * star.y) / 76f
        if (x !in 0f..1f || y !in 0f..0.66f) continue
        val visibility = if (compact) 1f else ramp(.32f, .5f, x)
        val glint = .68f + .32f * sin(star.phase + seconds * (2f * PI.toFloat() / 6f))
        drawCircle(Color.White, size.height * star.radius / 76f,
            Offset(size.width * x, size.height * y), alpha = opacity * glint * visibility)
    }
}

internal fun DrawScope.drawClouds(air: Atmosphere, drift: Float) {
    if (air.clouds <= 0f) return
    val w = size.width
    val h = size.height
    val silk = lerp(Color.White, Color(0xffffd59b), air.warmth)
    fun wisp(phase: Float, y: Float, span: Float, alpha: Float) {
        val x = w * ((phase + drift) % 1f * 1.24f - .12f)
        val length = w * span
        val line = h * y
        val path = Path().apply {
            moveTo(x - length, line)
            cubicTo(x - length * .5f, line, x - length * .31f, line - h * .10f, x, line - h * .042f)
            cubicTo(x + length * .25f, line - h * .068f, x + length * .42f, line, x + length, line)
            close()
        }
        drawPath(path, silk, alpha = alpha * air.clouds)
        drawLine(silk, Offset(x - length * .52f, line + h * .024f),
            Offset(x + length * .25f, line + h * .024f), h * .009f, StrokeCap.Round, alpha = alpha * air.clouds)
    }
    wisp(.48f, .29f, .097f, .42f)
    wisp(.80f, .16f, .085f, .52f)
    wisp(.24f, .37f, .115f, .33f)
    wisp(.99f, .26f, .078f, .41f)
}

internal fun DrawScope.drawShootingStar(progress: Float, night: Float) {
    if (progress <= 0f || progress >= 1f) return
    val h = size.height
    val w = size.width
    val alpha = night * sin(PI * progress).toFloat()
    val head = Offset(w * (.91f - .29f * progress), h * (.02f + .34f * progress))
    val tail = head + Offset(w * .128f, -h * .15f)
    drawLine(Brush.linearGradient(listOf(Color(0x00fff5cb), Color(0xfffff5cb)), tail, head),
        tail, head, h * .012f, StrokeCap.Round, alpha = alpha)
    drawCircle(Color(0xfffff7de), h * .017f, head, alpha = alpha)
}

internal fun DrawScope.drawValleyMist(air: Atmosphere) {
    if (air.mist <= 0f) return
    val h = size.height
    val w = size.width
    val fog = Color(0xfffff4ed)
    fun bank(x: Float, y: Float, width: Float, strength: Float) {
        val centre = Offset(w * x, h * y)
        val radius = .10f * h
        scale(w * width / radius, 1f, centre) {
            drawCircle(Brush.radialGradient(listOf(fog, fog.copy(alpha = 0f)), centre, radius),
                radius, centre, alpha = strength * air.mist)
        }
    }
    bank(.55f, .60f, .22f, .68f)
    bank(.83f, .54f, .17f, .53f)
}

// Draw reflections before the banks so the shoreline occludes the glints.
internal fun DrawScope.drawLakeLight(air: Atmosphere, reserveEnd: Boolean, rise: Float, seconds: Float) {
    val w = size.width
    val h = size.height
    fun reflection(progress: Float, ink: Color, strength: Float) {
        val alpha = orbitAlpha(progress) * strength * rise
        if (alpha <= 0f) return
        val x = w * orbitX(progress, compact = false, reserveEnd = reserveEnd)
        val centre = Offset(x, h * .795f)
        val radius = h * .079f
        scale(1.85f, 1f, centre) {
            drawCircle(Brush.radialGradient(listOf(ink, ink.copy(alpha = 0f)), centre, radius),
                radius, centre, alpha = .62f * alpha)
        }
        for (i in 0..5) {
            val wave = sin(seconds * (2f * PI.toFloat() / 5f) + i * 1.37f)
            val mid = x + w * (sin(i * 2.65f + progress * 14f) * .009f + wave * .008f)
            val half = w * (.037f - i * .0046f) * (1f + wave * .25f)
            val y = h * (.728f + i * .022f)
            drawLine(ink, Offset(mid - half, y), Offset(mid + half, y),
                h * .010f, StrokeCap.Round, alpha = alpha * (.90f - i * .105f) * (.77f + .23f * wave))
        }
    }
    reflection(air.time.sun, lerp(Color.White, Color(0xffffdf96), air.warmth), .86f)
    reflection(air.time.moon, Color(0xffdaedff), .22f + .65f * air.moonlight)
}

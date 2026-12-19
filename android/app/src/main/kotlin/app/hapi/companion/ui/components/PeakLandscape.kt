package app.hapi.companion.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import app.hapi.companion.ui.theme.LocalDaylight
import app.hapi.companion.ui.theme.ramp
import app.hapi.companion.ui.theme.sky
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

/** Shared by the session banner, launch animation and workspace mark. */
@Composable
internal fun PeakLandscape(
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    reserveEnd: Boolean = false,
    sunrise: () -> Float = { 1f },
) {
    val dark = MaterialTheme.colorScheme.surface.luminance() < .45f
    val time = LocalDaylight.current
    val sky = remember(time) { time.sky() }
    val pulse = remember { Animatable(0f) }
    val owner = LocalLifecycleOwner.current
    if (!compact && time.stars > .05f && android.animation.ValueAnimator.areAnimatorsEnabled()) {
        LaunchedEffect(owner) {
            owner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (isActive) {
                    delay(5200)
                    pulse.animateTo(1f, tween(640))
                    pulse.animateTo(0f, tween(960))
                }
            }
        }
    }
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val rise = sunrise()
        val night = time.stars
        val top = if (dark) lerp(sky.top, Color(0xff0e1a39), .43f) else sky.top
        val edge = if (dark) lerp(sky.edge, sky.near, .32f) else sky.edge
        drawRect(Brush.verticalGradient(listOf(top, edge), endY = h * .68f))

        // The two arcs overlap just below the horizon during twilight.
        fun orb(progress: Float, moon: Boolean) {
            if (progress !in 0f..1f) return
            val arc = kotlin.math.sqrt(4f * progress * (1f - progress))
            val x = when {
                compact -> .16f + .68f * progress
                reserveEnd -> .45f + .20f * progress
                else -> .45f + .425f * progress
            }
            val c = Offset(w * x, h * (.64f - .40f * arc + .54f * (1f - rise)))
            val r = h * if (moon) .114f else .126f
            val opacity = ramp(0f, .06f, progress) * (1f - ramp(.94f, 1f, progress))
            val glow = if (moon) Color(0xffd5e4ff) else Color(0xffffefad)
            val halo = r * if (moon) 3.1f else 4.6f
            drawCircle(Brush.radialGradient(listOf(glow.copy(alpha = if (moon) .42f else .86f),
                glow.copy(alpha = 0f)), c, halo), halo, c, alpha = opacity)
            if (moon) {
                moonDisc(c, r, time.phase, opacity)
            } else {
                drawCircle(Color.White.copy(alpha = .19f * opacity), r * 1.36f, c)
                drawCircle(Color(0xfffff9dc), r, c, alpha = opacity)
            }
        }
        orb(time.sun, false)
        orb(time.moon, true)

        fun star(x: Float, y: Float, radius: Float, alpha: Float) {
            val cx = x * w
            val cy = y * h
            val d = radius * h * rise
            if (d <= 0f || alpha <= 0f) return
            val p = Path().apply {
                moveTo(cx, cy - d)
                quadraticTo(cx, cy, cx + d * .76f, cy)
                quadraticTo(cx, cy, cx, cy + d)
                quadraticTo(cx, cy, cx - d * .76f, cy)
                quadraticTo(cx, cy, cx, cy - d)
            }
            drawPath(p, Color.White, alpha = alpha)
        }
        val glint = pulse.value * night
        star(if (compact) .16f else .395f, .19f, .038f + .021f * glint, .8f)
        star(.93f, .225f, .038f, .53f + .42f * glint)
        if (night > 0f) {
            star(.557f, .12f, .026f, .85f * night)
            star(.815f, .30f, .025f, .8f * night)
            for (i in 1..19) {
                val x = .32f + (i * 31 % 97) / 145f
                val y = (i * i * 7 % 41 + 4) / 100f
                drawCircle(Color.White, h * (.005f + .002f * (i % 3)), Offset(w * x, h * y),
                    alpha = (.36f + (i % 4) * .12f) * night * rise)
            }
        }

        // Faceted foothills frame a narrow glacial lake. Only the right side of
        // the wide banner carries detail, leaving the title on quiet sky.
        fun x(v: Float) = w * if (compact) (v - .345f) / .62f else v
        fun layer(color: Color, vararg points: Float) {
            val path = Path().apply {
                moveTo(x(points[0]), h * points[1])
                for (i in 2 until points.size step 2) lineTo(x(points[i]), h * points[i + 1])
                close()
            }
            drawPath(path, color)
        }
        val far = if (dark) lerp(sky.far, sky.near, .31f) else sky.far
        val near = if (dark) lerp(sky.near, Color(0xff0d1833), .36f) else sky.near
        val face = lerp(sky.face, far, if (dark) .36f else .1f)
        layer(lerp(far, edge, .43f), .29f,.74f, .47f,.46f, .54f,.55f, .63f,.41f,
            .77f,.66f, .94f,.40f, 1f,.48f, 1f,1f, .29f,1f)
        layer(far, .35f,.78f, .53f,.405f, .61f,.59f, .65f,.56f, .75f,.345f,
            .84f,.57f, .88f,.53f, 1f,.74f, 1f,1f, .35f,1f)
        layer(face, .53f,.405f, .61f,.59f, .555f,.54f, .57f,.61f, .51f,.52f)
        layer(face, .75f,.345f, .84f,.57f, .78f,.492f, .794f,.565f, .737f,.457f)
        layer(lerp(far, near, .39f), .29f,.75f, .425f,.53f, .56f,.708f,
            .7f,.56f, .815f,.71f, 1f,.48f, 1f,1f, .29f,1f)
        drawRect(Brush.verticalGradient(listOf(lerp(edge, face, .37f), far), h * .716f, h),
            Offset(0f, h * .716f))
        layer(lerp(edge, Color.White, .22f), .58f,.719f, .704f,.719f, .627f,.741f, .68f,.756f,
            .57f,.793f, .642f,.758f, .60f,.743f, .652f,.728f)
        layer(lerp(far, near, .68f), .23f,.59f, .388f,.616f, .51f,.772f, .615f,.827f,
            .50f,.85f, .33f,.89f, .23f,1f)
        layer(near, 1f,.55f, .91f,.67f, .85f,.69f, .761f,.82f, .55f,.943f,
            .42f,1f, 1f,1f)
        layer(lerp(near, far, .28f), 0f,.75f, .39f,.735f, .56f,.926f, .71f,1f, 0f,1f)
        if (!compact) {
            val veil = if (dark) lerp(Color(0xff15203a), sky.near, .29f)
                else lerp(Color(0xfff4f7ff), sky.edge, .23f)
            drawRect(Brush.linearGradient(
                0f to veil, .55f to veil.copy(alpha = .93f), .75f to veil.copy(alpha = .68f),
                .92f to veil.copy(alpha = .13f), 1f to veil.copy(alpha = 0f),
                start = Offset(0f, h), end = Offset(w * .51f, 0f),
            ))
        }
    }
}

// Project the sunlit half of a sphere. A dim rim keeps new moons visible.
private fun DrawScope.moonDisc(c: Offset, r: Float, phase: Float, opacity: Float) {
    val light = Color(0xfffff7de)
    drawCircle(Color(0xff5768aa), r, c, alpha = opacity * .82f)
    drawCircle(light, r, c, alpha = opacity * .52f, style = Stroke(r * .055f))
    val side = if (phase < .5f) 1f else -1f
    val terminator = cos(phase * 2 * PI).toFloat()
    val path = Path().apply {
        moveTo(c.x, c.y - r)
        for (i in 1..24) {
            val angle = i * PI / 24
            lineTo(c.x + side * r * sin(angle).toFloat(), c.y - r * cos(angle).toFloat())
        }
        for (i in 23 downTo 0) {
            val angle = i * PI / 24
            lineTo(c.x + side * r * sin(angle).toFloat() * terminator, c.y - r * cos(angle).toFloat())
        }
        close()
    }
    rotate(18f * side, c) { drawPath(path, light, alpha = opacity) }
}

@Composable
internal fun PeakMark(modifier: Modifier = Modifier) {
    PeakLandscape(modifier.size(64.dp).clip(RoundedCornerShape(21.dp)), compact = true)
}

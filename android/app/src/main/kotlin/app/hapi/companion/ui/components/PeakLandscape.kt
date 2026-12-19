package app.hapi.companion.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.unit.dp
import app.hapi.companion.ui.theme.LocalDaylight
import app.hapi.companion.ui.theme.LocalNightAmount
import app.hapi.companion.ui.theme.Sky
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

internal fun Sky.titleSky(shade: Float) = lerp(
    lerp(Color(0xfff4f7ff), edge, .23f),
    lerp(Color(0xff15203a), near, .29f),
    shade,
)

/** Shared by the session banner, launch animation and workspace mark. */
@Composable
internal fun PeakLandscape(
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    reserveEnd: Boolean = false,
    sunrise: () -> Float = { 1f },
) {
    val shade = LocalNightAmount.current
    val time = LocalDaylight.current
    val sky = time.sky
    val air = remember(time) { Atmosphere(time) }
    val motion = rememberSkyMotion(air, compact)
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val rise = sunrise()
        val night = time.stars
        val top = lerp(sky.top, Color(0xff0e1a39), .43f * shade)
        val edge = lerp(sky.edge, sky.near, .32f * shade)
        drawRect(Brush.verticalGradient(listOf(top, edge), endY = h * .68f))

        // The two arcs overlap just below the horizon during twilight.
        fun orb(progress: Float, moon: Boolean) {
            if (progress !in 0f..1f) return
            val arc = kotlin.math.sqrt(4f * progress * (1f - progress))
            val x = orbitX(progress, compact, reserveEnd)
            val c = Offset(w * x, h * (.64f - .40f * arc + .54f * (1f - rise)))
            val r = h * if (moon) .114f else .126f
            val opacity = orbitAlpha(progress)
            val glow = if (moon) Color(0xffd5e4ff) else Color(0xffffefad)
            val halo = r * if (moon) 3.1f else 4.6f
            drawCircle(Brush.radialGradient(listOf(glow.copy(alpha = if (moon) .21f + .30f * air.moonlight else .86f),
                glow.copy(alpha = 0f)), c, halo), halo, c, alpha = opacity)
            if (moon) {
                moonDisc(c, r, time.phase, opacity)
            } else {
                drawCircle(Color.White.copy(alpha = .19f * opacity), r * 1.36f, c)
                drawCircle(Color(0xfffff9dc), r, c, alpha = opacity)
            }
        }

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
        val progress = motion.flash.value
        fun glint(index: Int) = if (motion.star == index) sin(progress * PI).toFloat() * night else 0f
        if (night > 0f) {
            star(if (compact) .16f else .395f, .19f, .034f + .022f * glint(0), .88f * night)
            star(.93f, .225f, .036f + .018f * glint(1), .78f * night)
            star(.557f, .12f, .026f + .019f * glint(2), .85f * night)
            star(.815f, .30f, .025f + .018f * glint(3), .8f * night)
            for (i in 1..19) {
                val x = .32f + (i * 31 % 97) / 145f
                val y = (i * i * 7 % 41 + 4) / 100f
                drawCircle(Color.White, h * (.005f + .002f * (i % 3)), Offset(w * x, h * y),
                    alpha = (.36f + (i % 4) * .12f) * night * rise)
            }
        }

        if (motion.star < 0) drawShootingStar(progress, night)
        orb(time.sun, false)
        orb(time.moon, true)
        if (!compact) drawClouds(air, motion.drift)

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
        val far = lerp(sky.far, sky.near, .31f * shade)
        val near = lerp(sky.near, Color(0xff0d1833), .36f * shade)
        val snow = lerp(sky.face, far, .1f + .26f * shade)
        val face = lerp(snow, Color(0xffffcb80), .45f * air.afterglow)
        layer(lerp(far, edge, .43f), .29f,.74f, .47f,.46f, .54f,.55f, .63f,.41f,
            .77f,.66f, .94f,.40f, 1f,.48f, 1f,1f, .29f,1f)
        layer(far, .35f,.78f, .53f,.405f, .61f,.59f, .65f,.56f, .75f,.345f,
            .84f,.57f, .88f,.53f, 1f,.74f, 1f,1f, .35f,1f)
        layer(face, .53f,.405f, .61f,.59f, .555f,.54f, .57f,.61f, .51f,.52f)
        layer(face, .75f,.345f, .84f,.57f, .78f,.492f, .794f,.565f, .737f,.457f)
        if (air.afterglow > 0f) {
            val rim = Color(0xffffde98).copy(alpha = .85f * air.afterglow)
            layer(rim, .53f,.405f, .61f,.59f, .556f,.497f)
            layer(rim, .75f,.345f, .84f,.57f, .773f,.439f)
        }
        if (!compact) drawValleyMist(air)
        layer(lerp(far, near, .39f), .29f,.75f, .425f,.53f, .56f,.708f,
            .7f,.56f, .815f,.71f, 1f,.48f, 1f,1f, .29f,1f)
        drawRect(Brush.verticalGradient(listOf(lerp(edge, face, .37f), far), h * .716f, h),
            Offset(0f, h * .716f))
        if (!compact) drawLakeLight(air, reserveEnd, rise)
        layer(lerp(far, near, .68f), .23f,.59f, .388f,.616f, .51f,.772f, .615f,.827f,
            .50f,.85f, .33f,.89f, .23f,1f)
        layer(near, 1f,.55f, .91f,.67f, .85f,.69f, .761f,.82f, .55f,.943f,
            .42f,1f, 1f,1f)
        layer(lerp(near, far, .28f), 0f,.75f, .39f,.735f, .56f,.926f, .71f,1f, 0f,1f)
        if (!compact) {
            val veil = sky.titleSky(shade)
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

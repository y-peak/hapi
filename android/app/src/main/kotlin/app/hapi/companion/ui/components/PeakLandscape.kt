package app.hapi.companion.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp

/** The same layered horizon fits the wide session header and compact workspace mark. */
@Composable
internal fun PeakLandscape(modifier: Modifier = Modifier, compact: Boolean = false, sunrise: () -> Float = { 1f }) {
    val night = MaterialTheme.colorScheme.surface.luminance() < .45f
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val u = if (compact) w else w * .74f
        val start = w - u
        fun x(v: Float) = start + u * v
        val sky = if (night) listOf(Color(0xFF222E52), Color(0xFF334784), Color(0xFF694E88))
            else listOf(Color(0xFFDCF9F1), Color(0xFFD6EBFF), Color(0xFFE6DEFF), Color(0xFFFFDFEC))
        drawRect(Brush.horizontalGradient(sky))
        val rise = sunrise()
        val sun = Offset(x(if (compact) .65f else .39f), h * (.35f + .49f * (1f - rise)))
        val r = h * .13f
        drawCircle(Color.White.copy(alpha = .22f), r * 1.55f, sun)
        drawCircle(if (night) Color(0xFFFFEDCC) else Color(0xFFFFF7DE), r, sun)
        fun star(a: Float, b: Float, radius: Float) {
            val c = Offset(x(a), h * b)
            val d = radius * h * rise
            val p = Path().apply {
                moveTo(c.x, c.y-d)
                quadraticTo(c.x,c.y,c.x+d,c.y)
                quadraticTo(c.x,c.y,c.x,c.y+d)
                quadraticTo(c.x,c.y,c.x-d,c.y)
                quadraticTo(c.x,c.y,c.x,c.y-d)
            }
            drawPath(p, Color.White.copy(alpha = .9f))
        }
        star(.23f, .23f, .057f)
        star(.55f, .16f, .036f)
        if (compact) star(.80f, .26f, .05f)
        fun ridge(day: Long, evening: Long, vararg points: Pair<Float, Float>) {
            val p = Path().apply {
                moveTo(start, h)
                points.forEach { (a,b) -> lineTo(x(a), b*h) }
                lineTo(w, h)
                close()
            }
            drawPath(p, Color(if (night) evening else day))
        }
        ridge(0xFFB8B9F9,0xFF6E6BC0, .29f to .53f,.36f to .64f,.52f to .32f,.70f to .7f,1f to .41f)
        ridge(0xFF94C9FA,0xFF425EA4, .20f to .78f,.36f to .43f,.55f to .81f,.74f to .5f,1f to .82f)
        ridge(0xFF78DEC9,0xFF30698A, .28f to .81f,.40f to .66f,.60f to .9f,.85f to .61f,1f to .79f)
        ridge(0xFF7799EF,0xFF323C73, .50f to .87f,.62f to .75f,.77f to .88f,1f to .65f)
    }
}

@Composable
internal fun PeakMark(modifier: Modifier = Modifier) {
    PeakLandscape(modifier.size(64.dp).clip(RoundedCornerShape(21.dp)), compact = true)
}

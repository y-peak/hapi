package app.hapi.companion.feature.home

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.hapi.companion.R
import app.hapi.companion.ui.theme.Wash
import kotlin.math.exp

/** One crest crosses the row from left to right, with a smaller trailing wave.
 * Only the draw pass runs per frame. There is no measured completion percentage. */
@Composable
internal fun RestoreStatus(done: Boolean) {
    val dark = MaterialTheme.colorScheme.surface.luminance() < .45f
    val wash = if (done) Wash.Mint else Wash.Iris
    val ink = if (dark) wash.glow else wash.ink
    Row(
        Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }
            .background(if (dark) wash.night else wash.mist, RoundedCornerShape(14.dp))
            .heightIn(min = 40.dp).padding(horizontal = 11.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (done) {
            Icon(painterResource(R.drawable.ic_sym_check), null, Modifier.size(17.dp), tint = ink)
        } else {
            val phase by rememberInfiniteTransition(label = "restore").animateFloat(
                initialValue = -.32f, targetValue = 1.64f,
                animationSpec = infiniteRepeatable(tween(1450, easing = LinearEasing)),
                label = "wave",
            )
            Canvas(Modifier.size(34.dp, 20.dp)) {
                val stroke = 2.2.dp.toPx()
                val center = size.height / 2
                val crest = phase
                repeat(10) { i ->
                    val x = i / 9f
                    val distance = x - crest
                    val leading = exp(-distance * distance * 38f)
                    val trailing = exp(-(distance + .38f) * (distance + .38f) * 48f)
                    val amplitude = leading + .52f * trailing
                    val half = (1.25f + 7.3f * amplitude).dp.toPx()
                    val px = stroke / 2 + x * (size.width - stroke)
                    val tint = lerp(ink, if (dark) Color(0xFF78F2EF) else Color(0xFF3479EB), leading)
                    drawLine(tint.copy(alpha = .38f + .62f * amplitude.coerceAtMost(1f)),
                        Offset(px, center - half), Offset(px, center + half), stroke, StrokeCap.Round)
                }
            }
        }
        Text(if (done) "已同步" else "同步中", color = ink, style = MaterialTheme.typography.labelLarge)
    }
}

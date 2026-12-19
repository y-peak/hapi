package app.hapi.companion.feature.chat

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlin.math.cos

internal fun dotLight(phase: Float, index: Int): Float {
    val distance = (phase - .30f - index * .19f) / .3f
    return (.5 + .5 * cos(Math.PI * distance.coerceIn(-1f, 1f))).toFloat()
}

@Composable
internal fun ThinkingDots() {
    val phase = rememberInfiniteTransition(label = "thinking").animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1320, easing = LinearEasing), RepeatMode.Restart),
        label = "pulse",
    )
    val ink = MaterialTheme.colorScheme.onSurface
    // Only invalidate the drawing layer, never the text field or transcript.
    Canvas(Modifier.width(42.dp).height(20.dp).background(MaterialTheme.colorScheme.surface.copy(alpha = .94f), CircleShape).semantics { contentDescription = "正在处理" }) {
        repeat(3) { i ->
            val light = dotLight(phase.value, i)
            drawCircle(
                ink.copy(alpha = .26f + .66f * light),
                (2.25f + .65f * light).dp.toPx(),
                center + Offset((i - 1) * 10.dp.toPx(), -1.3.dp.toPx() * light),
            )
        }
    }
}

package app.hapi.companion

import android.animation.ValueAnimator
import androidx.activity.BackEventCompat
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp

/**
 * Keep the thread in place during predictive back. Register before the inner
 * NavHost and voice controls so their own back actions still have priority.
 */
@Composable
internal fun ChatBackSurface(enabled: Boolean, onBack: () -> Unit, content: @Composable () -> Unit) {
    var drag by remember { mutableFloatStateOf(0f) }
    val currentBack by rememberUpdatedState(onBack)
    val active by rememberUpdatedState(enabled)
    val displacement = animateFloatAsState(
        drag, tween(if (drag == 0f) 135 else 65), label = "chat-back",
    )
    PredictiveBackHandler(enabled) { events ->
        val motion = ValueAnimator.areAnimatorsEnabled()
        try {
            events.collect { event ->
                val direction = if (event.swipeEdge == BackEventCompat.EDGE_RIGHT) -1f else 1f
                val distance = ((event.progress - .12f) / .88f).coerceIn(0f, 1f)
                if (motion) drag = direction * distance * distance
            }
            // Only successful collection, including a hardware Back with no
            // progress events, commits. Cancellation leaves the stack intact.
            if (active) currentBack()
        } finally {
            drag = 0f
        }
    }
    Box(Modifier.fillMaxSize().graphicsLayer {
        val p = displacement.value
        val fraction = kotlin.math.abs(p)
        translationX = 9.dp.toPx() * p
        scaleX = 1f - .023f * fraction
        scaleY = scaleX
        clip = fraction > 0f
        shape = RoundedCornerShape(18.dp * fraction)
    }) { content() }
}

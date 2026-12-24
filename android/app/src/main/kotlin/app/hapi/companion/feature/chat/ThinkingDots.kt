package app.hapi.companion.feature.chat

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.hapi.companion.R
import app.hapi.companion.ui.theme.hapi
import java.util.Locale
import kotlin.math.cos
import kotlinx.coroutines.delay

internal fun dotLight(phase: Float, index: Int): Float {
    val distance = (phase - .30f - index * .19f) / .3f
    return (.5 + .5 * cos(Math.PI * distance.coerceIn(-1f, 1f))).toFloat()
}

internal fun formatTurnTime(milliseconds: Long): String {
    val seconds = milliseconds.coerceAtLeast(0) / 1_000
    val mmss = String.format(Locale.ROOT, "%02d:%02d", seconds / 60 % 60, seconds % 60)
    if (seconds < 3600) return mmss
    return String.format(Locale.ROOT, "%02d:%s", seconds / 3600, mmss)
}

@Composable
internal fun ThinkingDots(startedAt: Long?, modifier: Modifier = Modifier) {
    val label = stringResource(R.string.chat_turn_running)
    Row(
        modifier = modifier
            .testTag("chat-turn-progress")
            .background(MaterialTheme.colorScheme.surfaceContainer, CircleShape)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Pulse(label.takeIf { startedAt == null })
        if (startedAt != null) {
            Text(
                label, modifier = Modifier.padding(start = 6.dp),
                color = MaterialTheme.hapi.textSecondary, style = MaterialTheme.typography.labelMedium,
            )
            TurnClock(startedAt)
        }
    }
}

// Recompute from the turn boundary after a delayed frame or foreground return.
// Only this text observes the tick. Never use a heartbeat or draft timestamp.
@Composable
private fun TurnClock(startedAt: Long) {
    var elapsed by remember(startedAt) { mutableLongStateOf(System.currentTimeMillis() - startedAt) }
    LaunchedEffect(startedAt) {
        while (true) {
            elapsed = (System.currentTimeMillis() - startedAt).coerceAtLeast(0)
            delay(1_000L - elapsed % 1_000L)
        }
    }
    Text(
        formatTurnTime(elapsed),
        style = MaterialTheme.typography.labelMedium.copy(
            fontFeatureSettings = "tnum", fontWeight = FontWeight.SemiBold,
        ),
        color = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.padding(start = 5.dp).testTag("chat-turn-clock"),
    )
}

@Composable
private fun Pulse(description: String?) {
    val phase = rememberInfiniteTransition(label = "thinking").animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1320, easing = LinearEasing), RepeatMode.Restart),
        label = "pulse",
    )
    val ink = MaterialTheme.colorScheme.primary
    // Only invalidate the drawing layer, never the text field or transcript.
    Canvas(Modifier.width(26.dp).height(16.dp).semantics {
        if (description != null) contentDescription = description
    }) {
        repeat(3) { i ->
            val light = dotLight(phase.value, i)
            drawCircle(
                ink.copy(alpha = .26f + .66f * light),
                (2.25f + .65f * light).dp.toPx(),
                center + Offset((i - 1) * 9.dp.toPx(), -1.3.dp.toPx() * light),
            )
        }
    }
}

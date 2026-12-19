package app.hapi.companion

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.hapi.companion.ui.components.PeakLandscape
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

internal val LocalFirstScreen = staticCompositionLocalOf<CompletableDeferred<Unit>?> { null }

/** Compose the real destination immediately. The cover never owns navigation,
 * and a slow or offline Hub cannot keep it on screen indefinitely. */
@Composable
internal fun PeakLaunch(cold: Boolean, content: @Composable () -> Unit) {
    val ready = remember { if (cold) CompletableDeferred<Unit>() else null }
    var covered by remember { mutableStateOf(cold) }
    CompositionLocalProvider(LocalFirstScreen provides ready) {
        Box(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize().then(if (covered) Modifier.clearAndSetSemantics {} else Modifier)) {
                content()
            }
            if (covered && ready != null) {
                val rise = remember { Animatable(0f) }
                val opacity = remember { Animatable(1f) }
                LaunchedEffect(ready) {
                    rise.animateTo(1f, tween(550))
                    withTimeoutOrNull(760) { ready.await() }
                    opacity.animateTo(0f, tween(190))
                    covered = false
                }
                PeakSunrise({ rise.value }, Modifier.graphicsLayer { alpha = opacity.value })
            }
        }
    }
}

@Composable
internal fun PeakSunrise(progress: () -> Float, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Box(modifier.fillMaxSize().testTag("peak-launch").background(colors.background)
        .pointerInput(Unit) { detectTapGestures {} }, contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val radius = size.minDimension * .71f
            drawCircle(Brush.radialGradient(listOf(colors.primary.copy(alpha = .11f), Color.Transparent),
                center, radius), radius)
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.offset(y = (-20).dp)) {
            PeakLandscape(Modifier.size(96.dp).graphicsLayer {
                scaleX = .86f + .14f * progress()
                scaleY = scaleX
                translationY = 12.dp.toPx() * (1f - progress())
            }.clip(RoundedCornerShape(30.dp)), compact = true, sunrise = progress)
            Spacer(Modifier.height(20.dp))
            Text("Peak Remote", fontSize = 24.sp, fontWeight = FontWeight.Bold,
                letterSpacing = (-.6).sp, color = colors.onBackground,
                modifier = Modifier.graphicsLayer {
                    alpha = ((progress() - .12f) / .88f).coerceIn(0f, 1f)
                    translationY = 9.dp.toPx() * (1f - alpha)
                })
        }
    }
}

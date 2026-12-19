package app.hapi.companion.feature.chat.composer

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.hapi.companion.R
import app.hapi.companion.ui.theme.Wash
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.sin

@Composable
internal fun VoicePanel(
    state: DictationState,
    preview: String,
    level: () -> Float?,
    onCancel: (() -> Unit)?,
    onFinish: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val dark = colors.surface.luminance() < .45f
    val accents = listOf(Wash.Mint, Wash.Sky, Wash.Iris)
    val wash = accents.map { if (dark) it.night else it.mist }
    val ink = accents.map { if (dark) it.glow else it.ink }
    val recording = state as? DictationState.Recording
    val label = when (state) {
        is DictationState.Recording -> stringResource(R.string.voice_listening)
        DictationState.Transcribing -> stringResource(R.string.voice_transcribing)
        else -> stringResource(R.string.voice_starting)
    }
    Column(
        Modifier.fillMaxWidth().background(Brush.horizontalGradient(wash.map { it.copy(alpha = .48f) }))
            .padding(horizontal = 10.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (preview.isNotBlank()) {
            Text(preview, Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                maxLines = 2, overflow = TextOverflow.Ellipsis, color = colors.onSurface, fontSize = 16.sp)
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (onCancel != null) {
                FilledIconButton(onClick = onCancel, colors = IconButtonDefaults.filledIconButtonColors(
                    containerColor = colors.surface, contentColor = colors.onSurface)) {
                    Icon(painterResource(R.drawable.ic_sym_close), stringResource(R.string.chat_cancel), Modifier.size(18.dp))
                }
            } else Spacer(Modifier.width(48.dp))
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(label, color = colors.primary, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    if (recording != null) RecordingTime(recording.startedAtMs)
                }
                val phase = rememberInfiniteTransition(label = "voice").animateFloat(0f, (2 * PI).toFloat(),
                    infiniteRepeatable(tween(1450, easing = LinearEasing)), label = "pulse")
                Canvas(Modifier.fillMaxWidth().height(34.dp)) {
                    val brush = Brush.horizontalGradient(ink)
                    val count = (size.width / 5.dp.toPx()).toInt().coerceIn(9, 57)
                    val step = size.width / count
                    val amplitude = level()?.let { .24f + .76f * it } ?: if (recording != null) .95f else .58f
                    repeat(count) { i ->
                        val t = (i + .5f) / count
                        val x = step * (i + .5f)
                        val wave = .5f + .3f * sin(phase.value - t * 17f) + .2f * sin(phase.value * 2 - t * 47f)
                        val h = .5.dp.toPx() + size.height * .41f * sin(t * PI.toFloat()) * wave * amplitude
                        drawLine(brush, Offset(x, center.y - h), Offset(x, center.y + h),
                            strokeWidth = minOf(3.dp.toPx(), step * .6f), cap = StrokeCap.Round)
                    }
                }
            }
            if (recording != null) {
                FilledIconButton(onClick = onFinish) {
                    Icon(painterResource(R.drawable.ic_sym_check),
                        stringResource(R.string.chat_composer_stop_recording), Modifier.size(20.dp))
                }
            } else Spacer(Modifier.width(48.dp))
        }
    }
}

@Composable
private fun RecordingTime(startedAtMs: Long) {
    var elapsed by remember(startedAtMs) { mutableLongStateOf(0) }
    LaunchedEffect(startedAtMs) {
        while (true) {
            val millis = (System.currentTimeMillis() - startedAtMs).coerceAtLeast(0)
            elapsed = millis / 1000
            delay(1000 - millis % 1000)
        }
    }
    Text(formatElapsed(elapsed), color = MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"))
}

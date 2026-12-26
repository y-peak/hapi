package app.hapi.companion.feature.chat.composer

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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.hapi.companion.R
import app.hapi.companion.ui.theme.Wash
import kotlinx.coroutines.delay

@Composable
internal fun VoicePanel(
    state: DictationState,
    level: () -> Float?,
    onCancel: (() -> Unit)?,
    onFinish: () -> Unit,
    forAnswer: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    val dark = colors.surface.luminance() < .45f
    val accents = listOf(Wash.Mint, Wash.Sky, Wash.Iris)
    val wash = accents.map { if (dark) it.night else it.mist }
    val ink = accents.map { if (dark) it.glow else it.ink }
    val recording = state as? DictationState.Recording
    val label = when (state) {
        is DictationState.Recording -> stringResource(if (forAnswer) R.string.question_voice_listening else R.string.voice_listening)
        DictationState.UploadPaused -> stringResource(R.string.peak_voice_waiting)
        DictationState.Transcribing -> stringResource(R.string.voice_transcribing)
        else -> stringResource(R.string.voice_starting)
    }
    Column(
        Modifier.fillMaxWidth().background(Brush.horizontalGradient(wash.map { it.copy(alpha = .48f) }))
            .padding(horizontal = 10.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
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
                if (recording != null) {
                    MicHistory(recording.startedAtMs, level, ink)
                } else if (state != DictationState.UploadPaused) {
                    Box(Modifier.fillMaxWidth().height(34.dp), contentAlignment = Alignment.Center) {
                        LinearProgressIndicator(Modifier.fillMaxWidth(.65f))
                    }
                }
            }
            if (state == DictationState.UploadPaused) {
                Button(onClick = onFinish, contentPadding = PaddingValues(horizontal = 14.dp)) {
                    Text(stringResource(R.string.peak_voice_resume))
                }
            } else if (recording != null) {
                FilledIconButton(onClick = onFinish) {
                    Icon(painterResource(R.drawable.ic_sym_check),
                        stringResource(if (forAnswer) R.string.question_voice_fill else R.string.chat_composer_stop_recording), Modifier.size(20.dp))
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

@Composable
private fun MicHistory(startedAt: Long, level: () -> Float?, ink: List<androidx.compose.ui.graphics.Color>) {
    val sample by rememberUpdatedState(level)
    val history = remember(startedAt) { FloatArray(57) }
    var position by remember(startedAt) { mutableIntStateOf(0) }
    LaunchedEffect(startedAt) {
        var previous = 0f
        while (true) {
            val measured = sample()?.coerceIn(0f, 1f) ?: 0f
            previous = maxOf(measured, previous * .65f).takeIf { it > .025f } ?: 0f
            history[position] = previous
            position = (position + 1) % history.size
            delay(55)
        }
    }
    Canvas(Modifier.fillMaxWidth().height(34.dp)) {
        val brush = Brush.horizontalGradient(ink)
        val count = (size.width / 5.dp.toPx()).toInt().coerceIn(9, history.size)
        val step = size.width / count
        val stroke = minOf(3.dp.toPx(), step * .6f)
        repeat(count) { i ->
            val amplitude = history[(position + history.size - count + i) % history.size]
            val x = step * (i + .5f)
            val h = size.height * .44f * amplitude
            if (h == 0f) {
                drawCircle(brush, stroke / 2, Offset(x, center.y))
            } else {
                drawLine(brush, Offset(x, center.y - h), Offset(x, center.y + h),
                    strokeWidth = stroke, cap = StrokeCap.Round)
            }
        }
    }
}

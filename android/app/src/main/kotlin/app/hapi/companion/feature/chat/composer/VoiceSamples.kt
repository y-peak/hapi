package app.hapi.companion.feature.chat.composer

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.hapi.companion.ui.theme.Wash
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.res.stringResource
import app.hapi.companion.R
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

internal val LocalVoiceSamples = staticCompositionLocalOf<VoiceSamples?> { null }

/** Only opaque IDs live on the phone. Voice samples and transcripts stay on the server until rated. */
class VoiceSamples(private val scope: CoroutineScope, private val request: suspend (String) -> String) {
    private val rows = MutableStateFlow<Map<String, List<String>>>(emptyMap())
    val pending = rows.asStateFlow()

    @Synchronized fun offer(message: String, take: String) {
        rows.value = rows.value + (message to (rows.value[message].orEmpty() + take).distinct())
        scope.launch {
            delay(30 * 60_000L)
            remove(message, take)
        }
    }

    @Synchronized private fun remove(message: String, take: String) {
        val rest = rows.value[message].orEmpty() - take
        rows.value = if (rest.isEmpty()) rows.value - message else rows.value + (message to rest)
    }

    suspend fun rate(message: String, take: String, correct: Boolean): Boolean {
        check(take in rows.value[message].orEmpty())
        val data = JSONObject().put("op", if (correct) "accurate" else "incorrect").put("id", take)
        val response = JSONObject(request(data.toString()))
        val ok = response.optBoolean("ok")
        check(ok || response.optBoolean("expired"))
        remove(message, take)
        return ok
    }
}

@Composable
internal fun VoiceRating(message: String) {
    val store = LocalVoiceSamples.current ?: return
    val rows by store.pending.collectAsState()
    val takes = rows[message].orEmpty()
    val scope = rememberCoroutineScope()
    var pending by remember(message) { mutableStateOf<Pair<String, Boolean>?>(null) }
    var result by remember(message) { mutableIntStateOf(0) }
    fun rate(take: String, correct: Boolean) {
        if (pending != null) return
        result = 0
        pending = take to correct
        scope.launch {
            try {
                result = when {
                    !store.rate(message, take, correct) -> R.string.voice_expired
                    correct -> R.string.voice_discarded
                    else -> R.string.voice_archiving
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                result = R.string.voice_rate_failed
            } finally {
                pending = null
            }
        }
    }
    takes.forEachIndexed { index, take ->
        val suffix = if (takes.size > 1) " · ${index + 1}" else ""
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(R.string.voice_rating) + suffix,
                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            RatingPill(true, pending == null, pending == (take to true)) { rate(take, true) }
            RatingPill(false, pending == null, pending == (take to false)) { rate(take, false) }
        }
    }
    if (result != 0) {
        Row(Modifier.padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically) {
            val tint = MaterialTheme.colorScheme.onSurfaceVariant
            if (result == R.string.voice_discarded || result == R.string.voice_archiving) {
                Icon(painterResource(R.drawable.ic_sym_check_circle), null, Modifier.size(16.dp), tint)
            }
            Text(stringResource(result), style = MaterialTheme.typography.labelMedium, color = tint)
        }
    }
}

@Composable
private fun RatingPill(correct: Boolean, enabled: Boolean, loading: Boolean, click: () -> Unit) {
    val palette = if (correct) Wash.Mint else Wash.Iris
    val dark = MaterialTheme.colorScheme.surface.luminance() < .45f
    val ink = if (dark) palette.glow else palette.ink
    Box(
        Modifier.clickable(enabled = enabled, role = Role.Button, onClick = click).heightIn(min = 48.dp),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            shape = CircleShape,
            color = (if (dark) palette.night else palette.mist).copy(alpha = .72f),
            contentColor = ink,
            border = BorderStroke(1.dp, ink.copy(alpha = .14f)),
        ) {
            Row(Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalAlignment = Alignment.CenterVertically) {
                if (loading) {
                    CircularProgressIndicator(Modifier.size(17.dp), color = ink, strokeWidth = 2.dp)
                } else {
                    Icon(painterResource(if (correct) R.drawable.ic_sym_check else R.drawable.ic_sym_edit),
                        null, Modifier.size(17.dp))
                }
                Text(stringResource(if (correct) R.string.voice_correct else R.string.voice_wrong),
                    style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

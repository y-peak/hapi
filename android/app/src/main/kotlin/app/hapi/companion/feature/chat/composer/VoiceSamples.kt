package app.hapi.companion.feature.chat.composer

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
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
    private val rows = MutableStateFlow<Map<String, String>>(emptyMap())
    val pending = rows.asStateFlow()

    @Synchronized fun offer(message: String, take: String) {
        rows.value = rows.value + (message to take)
        scope.launch {
            delay(30 * 60_000L)
            remove(message, take)
        }
    }

    @Synchronized private fun remove(message: String, take: String) {
        if (rows.value[message] == take) rows.value = rows.value - message
    }

    suspend fun rate(message: String, take: String, correct: Boolean): Boolean {
        check(rows.value[message] == take)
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
    var busy by remember(message) { mutableStateOf(false) }
    var result by remember(message) { mutableIntStateOf(0) }
    val take = rows[message]
    val scope = rememberCoroutineScope()
    fun rate(correct: Boolean) {
        if (take == null || busy) return
        busy = true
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
                busy = false
            }
        }
    }
    if (take != null) {
        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Text(stringResource(R.string.voice_rating), style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            TextButton(modifier = Modifier.heightIn(min = 44.dp), enabled = !busy, onClick = { rate(true) }) { Text(stringResource(R.string.voice_correct)) }
            TextButton(modifier = Modifier.heightIn(min = 44.dp), enabled = !busy, onClick = { rate(false) }) { Text(stringResource(R.string.voice_wrong)) }
        }
    }
    if (result != 0) Text(stringResource(result), style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant)
}

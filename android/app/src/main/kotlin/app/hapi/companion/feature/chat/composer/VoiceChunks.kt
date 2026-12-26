package app.hapi.companion.feature.chat.composer

import app.hapi.data.api.ApiError
import java.io.IOException
import java.util.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.*

internal fun transientVoiceError(error: Throwable) = error is IOException ||
    error is ApiError && (error.status in setOf(408, 425, 429) || error.status in 500..599)

/** Freeze the exact request until the server confirms its exclusive end.
 * New microphone data must not change an outstanding segment on retry. */
internal class VoiceChunks(private val takeId: String, private val post: suspend (String) -> String) {
    private data class Segment(val body: String, val next: Int, val last: Boolean)
    private var pending: Segment? = null
    var offset = 0
        private set
    var completed = false
        private set

    suspend fun send(bytes: ByteArray, last: Boolean): String? {
        check(!completed && pending == null)
        val body = buildJsonObject {
            put("op", "chunk")
            put("id", takeId)
            put("offset", offset)
            put("audio", Base64.getEncoder().encodeToString(bytes))
            put("final", last)
        }.toString()
        pending = Segment(body, offset + bytes.size, last)
        return resumePending()
    }

    suspend fun resumePending(): String? {
        val segment = pending ?: return null
        var retries = 0
        while (true) {
            currentCoroutineContext().ensureActive()
            val raw = try {
                post(segment.body)
            } catch (error: Exception) {
                if (error is CancellationException || !transientVoiceError(error) || retries >= 3) throw error
                delay(200L shl retries++)
                continue
            }
            currentCoroutineContext().ensureActive()
            val ack = Json.parseToJsonElement(raw).jsonObject
            check(ack["ok"]?.jsonPrimitive?.booleanOrNull == true &&
                ack["nextOffset"]?.jsonPrimitive?.intOrNull == segment.next &&
                ack["final"]?.jsonPrimitive?.booleanOrNull == segment.last)
            val text = if (segment.last) checkNotNull(ack["text"]?.jsonPrimitive?.contentOrNull) else null
            offset = segment.next
            completed = segment.last
            pending = null
            return text
        }
    }
}

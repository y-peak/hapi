package app.hapi.companion.feature.chat.composer

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import app.hapi.data.api.ApiError
import app.hapi.data.api.HapiApi
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlinx.coroutines.*
import org.json.JSONObject

private const val RATE = 16000
private const val SECOND = RATE * 2

internal fun pcmWave(pcm: ByteArray): ByteArray {
    val out = ByteBuffer.allocate(44 + pcm.size).order(ByteOrder.LITTLE_ENDIAN)
    out.put("RIFF".toByteArray()).putInt(pcm.size + 36).put("WAVEfmt ".toByteArray())
        .putInt(16).putShort(1).putShort(1).putInt(RATE).putInt(SECOND)
        .putShort(2).putShort(16).put("data".toByteArray()).putInt(pcm.size).put(pcm)
    return out.array()
}

/** Send in order while capture continues. A slow network never blocks the microphone. */
internal class PeakRecorder(private val api: HapiApi, private val scope: CoroutineScope) : StreamingRecorder {
    override val filename = "speech.wav"
    override val mimeType = "audio/wav"
    private val peak = AtomicInteger()
    @Volatile private var take: Take? = null
    override val pendingId: String? get() = take?.id

    private class PcmBuffer : ByteArrayOutputStream() {
        @Synchronized fun segment(offset: Int, size: Int) = buf.copyOfRange(offset, offset + size)
    }

    private inner class Take {
        val id = UUID.randomUUID().toString().replace("-", "")
        val bytes = PcmBuffer()
        val chunks = VoiceChunks(id, api::peakVoice)
        @Volatile var running = true
        @Volatile var done = false
        @Volatile var failed = false
        lateinit var upload: Deferred<Result<String?>>
        lateinit var reader: Thread
    }

    override fun level() = normalizedMicPeak(peak.getAndSet(0))

    @SuppressLint("MissingPermission")
    override fun start() {
        if (take != null) cancel()
        val min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        check(min > 0)
        val mic = AudioRecord(MediaRecorder.AudioSource.MIC, RATE, AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT, maxOf(min * 2, SECOND))
        try {
            mic.startRecording()
            check(mic.recordingState == AudioRecord.RECORDSTATE_RECORDING)
        } catch (e: Exception) {
            mic.release()
            throw e
        }
        peak.set(0)
        val t = Take()
        take = t
        t.reader = kotlin.concurrent.thread(name = "PeakVoiceCapture") {
            val frame = ByteArray(1600)
            try {
                while (t.running) {
                    val count = mic.read(frame, 0, frame.size)
                    if (count <= 0) {
                        if (t.running) t.failed = true
                        break
                    }
                    if (t.bytes.size() + count > 300 * SECOND) {
                        t.failed = true
                        break
                    }
                    t.bytes.write(frame, 0, count)
                    var max = 0
                    for (i in 0 until count - 1 step 2) {
                        max = maxOf(max, abs((frame[i].toInt() and 255) or (frame[i + 1].toInt() shl 8)))
                    }
                    peak.accumulateAndGet(max, ::maxOf)
                }
            } catch (_: Exception) {
                t.failed = true
            } finally {
                runCatching { mic.stop() }
                mic.release()
                t.done = true
            }
        }
        t.upload = upload(t)
    }

    private fun upload(t: Take) = scope.async(Dispatchers.IO) {
        // Keep failures as values until the user stops capture. A failing network
        // must not cancel the microphone or its owning screen.
        try {
            Result.success(sendRemaining(t))
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: Exception) {
            Result.failure(error)
        }
    }

    private suspend fun sendRemaining(t: Take): String? {
        val chunks = t.chunks
        chunks.resumePending()?.let { return it }
        while (true) {
            currentCoroutineContext().ensureActive()
            check(!t.failed)
            val done = t.done
            val available = t.bytes.size() - chunks.offset
            if (!done && available < 2 * SECOND) {
                delay(75)
                continue
            }
            val size = minOf(available, SECOND * 10)
            val last = done && size == available
            val segment = t.bytes.segment(chunks.offset, size)
            try {
                chunks.send(segment, last)?.let { return it }
            } catch (error: ApiError) {
                // Only a definitive refusal of the first segment by a non-Peak
                // provider can switch to standard dictation, never a lost ACK.
                if (chunks.offset == 0 && error.status in setOf(404, 409)) return null
                throw error
            }
        }
    }

    override fun finishCapture(): Boolean {
        val t = take ?: return false
        t.running = false
        t.reader.join(800)
        if (!t.done || t.failed || t.bytes.size() < SECOND / 8) {
            cancel()
            return false
        }
        return true
    }

    override fun stop(): ByteArray? = if (finishCapture()) fallbackAudio() else null

    override fun fallbackAudio(): ByteArray? {
        val t = take ?: return null
        take = null
        return pcmWave(t.bytes.toByteArray())
    }

    override suspend fun result(retry: Boolean): Pair<String, String>? {
        val t = take ?: return null
        if (retry) t.upload = upload(t)
        val text = t.upload.await().getOrThrow() ?: return null
        if (take === t) take = null
        return text to t.id
    }

    override fun cancel() {
        val t = take ?: return
        take = null
        t.running = false
        t.upload.cancel()
        scope.launch(Dispatchers.IO) {
            runCatching { api.peakVoice(JSONObject().put("op", "cancel").put("id", t.id).toString()) }
        }
    }
}

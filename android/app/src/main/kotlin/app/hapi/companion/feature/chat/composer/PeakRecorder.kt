package app.hapi.companion.feature.chat.composer

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import app.hapi.data.api.HapiApi
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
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
internal class PeakRecorder(private val api: HapiApi, private val scope: CoroutineScope) : DictationRecorder {
    override val filename = "speech.wav"
    override val mimeType = "audio/wav"
    val preview = MutableStateFlow("")
    private val peak = AtomicInteger()
    private var take: Take? = null

    private class PcmBuffer : ByteArrayOutputStream() {
        @Synchronized fun segment(offset: Int, size: Int) = buf.copyOfRange(offset, offset + size)
    }

    private class Take {
        val id = UUID.randomUUID().toString().replace("-", "")
        val bytes = PcmBuffer()
        @Volatile var running = true
        @Volatile var done = false
        @Volatile var failed = false
        lateinit var upload: Deferred<String?>
        lateinit var reader: Thread
    }

    override fun level() = normalizedMicPeak(peak.getAndSet(0))

    @SuppressLint("MissingPermission")
    override fun start() {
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
        preview.value = ""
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
        t.upload = scope.async(Dispatchers.IO) {
            try {
                var offset = 0
                while (isActive) {
                    if (t.failed) break
                    val done = t.done
                    val available = t.bytes.size() - offset
                    if (!done && available < 2 * SECOND) {
                        delay(75)
                        continue
                    }
                    val size = minOf(available, SECOND * 10)
                    val last = done && size == available
                    val chunk = t.bytes.segment(offset, size)
                    val req = JSONObject().put("op", "chunk").put("id", t.id).put("offset", offset)
                        .put("audio", java.util.Base64.getEncoder().encodeToString(chunk)).put("final", last)
                    val result = JSONObject(api.peakVoice(req.toString()))
                    check(result.getBoolean("ok"))
                    val text = result.getString("text")
                    ensureActive()
                    if (last) return@async text
                    preview.value = text
                    offset += size
                }
                null
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                null // Existing standard WAV upload remains available on older hubs.
            }
        }
    }

    override fun stop(): ByteArray? {
        val t = take ?: return null
        t.running = false
        t.reader.join(800)
        if (!t.done || t.failed || t.bytes.size() < SECOND / 8) {
            cancel()
            return null
        }
        return pcmWave(t.bytes.toByteArray())
    }

    suspend fun result(): Pair<String, String>? {
        val t = take ?: return null
        return try {
            t.upload.await()?.let { it to t.id }
        } finally {
            if (take === t) take = null
            preview.value = ""
        }
    }

    override fun cancel() {
        val t = take ?: return
        take = null
        t.running = false
        t.upload.cancel()
        preview.value = ""
        scope.launch(Dispatchers.IO) {
            runCatching { api.peakVoice(JSONObject().put("op", "cancel").put("id", t.id).toString()) }
        }
    }
}

package app.hapi.companion.feature.chat.composer

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.hapi.companion.R

/** One take per listener. Late callbacks after cancellation must never edit a new draft. */
internal class DeviceDictation(
    private val onText: (String) -> Unit,
    private val reportError: (Int) -> Unit,
) : RecognitionListener {
    private var engine: SpeechRecognizer? = null
    var state by mutableStateOf<DictationState>(DictationState.Idle)
        private set
    var partial by mutableStateOf("")
        private set
    var level by mutableStateOf<Float?>(null)
        private set

    fun start(context: Context) {
        state = DictationState.Starting
        try {
            val recognizer = SpeechRecognizer.createSpeechRecognizer(context)
            engine = recognizer
            recognizer.setRecognitionListener(this)
            recognizer.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true))
        } catch (_: RuntimeException) {
            cancel()
            reportError(R.string.chat_dictation_start_failed)
        }
    }

    private var confirmedAction: ((String) -> Unit)? = null

    fun finish(onConfirmed: (String) -> Unit = onText) {
        if (state !is DictationState.Recording) return
        confirmedAction = onConfirmed
        state = DictationState.Transcribing
        try {
            engine?.stopListening()
        } catch (_: RuntimeException) {
            onError(SpeechRecognizer.ERROR_CLIENT)
        }
    }

    fun cancel() {
        val old = engine
        engine = null
        confirmedAction = null
        state = DictationState.Idle
        partial = ""
        level = null
        if (old != null) {
            runCatching { old.cancel() }
            runCatching { old.destroy() }
        }
    }

    override fun onReadyForSpeech(params: Bundle?) {
        if (state == DictationState.Starting) state = DictationState.Recording(System.currentTimeMillis())
    }

    override fun onBeginningOfSpeech() = onReadyForSpeech(null)
    override fun onEndOfSpeech() {
        if (engine != null) state = DictationState.Transcribing
    }

    override fun onRmsChanged(rmsdB: Float) {
        if (engine != null && rmsdB.isFinite()) level = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
    }

    private fun text(results: Bundle?) = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
        ?.firstOrNull()?.trim().orEmpty()

    override fun onPartialResults(partialResults: Bundle?) {
        if (engine != null) partial = text(partialResults)
    }

    override fun onResults(results: Bundle?) {
        if (engine == null) return
        val final = text(results)
        val action = confirmedAction ?: onText
        cancel()
        if (final.isNotBlank()) action(final) else reportError(R.string.chat_dictation_no_audio)
    }

    override fun onError(error: Int) {
        if (engine == null) return
        cancel()
        reportError(when (error) {
            SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> R.string.chat_dictation_no_audio
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> R.string.chat_notice_mic_permission
            else -> R.string.chat_dictation_failed
        })
    }

    override fun onBufferReceived(buffer: ByteArray?) = Unit
    override fun onEvent(eventType: Int, params: Bundle?) = Unit
}

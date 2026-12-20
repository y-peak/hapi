package app.hapi.companion.feature.chat.composer

import android.app.Application
import android.os.Bundle
import android.speech.SpeechRecognizer
import app.hapi.companion.R
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSpeechRecognizer

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class DeviceDictationTest {
    private val draft = mutableListOf("draft")
    private val errors = mutableListOf<Int>()
    private fun begin() = DeviceDictation({ draft.add(it) }, { errors.add(it) }).apply {
        start(RuntimeEnvironment.getApplication())
        onReadyForSpeech(null)
        assertIs<DictationState.Recording>(state)
    }
    private fun result(text: String) = Bundle().apply {
        putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf(text))
    }

    @Test fun onlyFinalTextIsAppendedOnce() {
        val take = begin()
        take.onPartialResults(result("first"))
        assertEquals("first", take.partial)
        assertEquals(listOf("draft"), draft)
        take.finish()
        assertEquals(DictationState.Transcribing, take.state)
        take.onResults(result("final"))
        take.onResults(result("duplicate"))
        assertEquals(listOf("draft", "final"), draft)
        assertEquals(DictationState.Idle, take.state)
        assertTrue(errors.isEmpty())
    }

    @Test fun cancelDisposesTheListenerAndDiscardsLateResults() {
        val take = begin()
        val listener = shadowOf(ShadowSpeechRecognizer.getLatestSpeechRecognizer())
        take.cancel()
        assertTrue(listener.isDestroyed)
        take.onResults(result("late"))
        take.onError(SpeechRecognizer.ERROR_CLIENT)
        assertEquals(listOf("draft"), draft)
        assertTrue(errors.isEmpty())
    }

    @Test fun onlyExplicitFinishSubmitsOnce() {
        val sent = mutableListOf<String>()
        val auto = begin()
        auto.onEndOfSpeech()
        auto.onResults(result("pause"))
        val confirmed = begin()
        confirmed.finish { sent.add(it) }
        confirmed.onEndOfSpeech()
        confirmed.onResults(result("done"))
        confirmed.onResults(result("duplicate"))
        assertEquals(listOf("draft", "pause"), draft)
        assertEquals(listOf("done"), sent)
    }

    @Test fun silenceDoesNotReplaceTheDraft() {
        val take = begin()
        take.onEndOfSpeech()
        take.onError(SpeechRecognizer.ERROR_NO_MATCH)
        assertEquals(listOf(R.string.chat_dictation_no_audio), errors)
        assertEquals(DictationState.Idle, take.state)
        assertEquals(listOf("draft"), draft)
    }
}

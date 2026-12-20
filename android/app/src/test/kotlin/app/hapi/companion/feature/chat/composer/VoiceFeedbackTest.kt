package app.hapi.companion.feature.chat.composer

import android.app.Application
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import app.hapi.companion.ui.theme.HapiTheme
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "zh-rCN-w360dp-h740dp")
class VoiceFeedbackTest {
    @get:Rule val compose = createComposeRule()

    @Test fun onlyTheRatedTakeIsMarked() = runTest {
        val calls = mutableListOf<JSONObject>()
        val samples = VoiceSamples(backgroundScope) { calls.add(JSONObject(it)); """{"ok":true}""" }
        samples.offer("one", "first")
        samples.offer("two", "second")
        compose.setContent {
            HapiTheme(darkTheme = true) {
                CompositionLocalProvider(LocalVoiceSamples provides samples) { VoiceRating("two") }
            }
        }
        compose.onNodeWithText("不准确").performClick()
        compose.waitForIdle()
        assertEquals("incorrect", calls.single().getString("op"))
        assertEquals("second", calls.single().getString("id"))
        assertEquals(mapOf("one" to listOf("first")), samples.pending.value)
        samples.rate("one", "first", true)
        assertEquals("accurate", calls.last().getString("op"))
        assertTrue(samples.pending.value.isEmpty())
    }

    @Test fun multipleTakesInOneEditedMessageAreRatedIndependently() = runTest {
        val samples = VoiceSamples(backgroundScope) { """{"ok":true}""" }
        samples.offer("draft", "first")
        samples.offer("draft", "second")
        assertEquals(listOf("first", "second"), samples.pending.value["draft"])
        samples.rate("draft", "second", false)
        assertEquals(listOf("first"), samples.pending.value["draft"])
    }

    @Test fun lightPillsStayTappableAndShowConfirmation() = runTest {
        val samples = VoiceSamples(backgroundScope) { """{"ok":true}""" }
        samples.offer("one", "first")
        compose.setContent {
            HapiTheme(darkTheme = false) {
                CompositionLocalProvider(LocalVoiceSamples provides samples) { VoiceRating("one") }
            }
        }
        compose.onNodeWithText("不准确").assertIsDisplayed().assertHasClickAction()
        compose.onNodeWithText("准确").assertIsDisplayed().performClick()
        compose.onNodeWithText("临时录音已清除").assertIsDisplayed()
        compose.onNodeWithText("不准确").assertDoesNotExist()
    }

    @Test fun waveFallbackPreservesMono16k() {
        val bytes = pcmWave(byteArrayOf(10, 0, 30, 1))
        val data = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(16000, data.getInt(24))
        assertEquals(4, data.getInt(40))
        assertEquals(10, data.getShort(44).toInt())
    }
}

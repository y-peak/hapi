package app.hapi.companion.feature.chat.composer

import android.app.Application
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import app.hapi.companion.feature.chat.ComposerUiState
import app.hapi.companion.ui.theme.HapiTheme
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "zh-rCN-w360dp-h740dp")
class VoicePanelTest {
    @get:Rule val compose = createComposeRule()

    @Test fun confirmationWaitsForTranscriptAndCancelRestoresDraft() {
        val stage = mutableStateOf<DictationState>(DictationState.Recording(System.currentTimeMillis()))
        var sends = 0
        compose.setContent {
            HapiTheme {
                ChatComposer(
                    state = ComposerUiState(text = "草稿", isSending = false, canSteer = false),
                    onTextChange = { _, _, _ -> }, onSend = { sends++ }, onSendSteer = { sends++ }, onAbort = {},
                    dictation = stage.value, voicePreview = "试一下", canCancelVoice = true,
                    onDictationToggle = { stage.value = DictationState.Transcribing },
                    onDictationCancel = { stage.value = DictationState.Idle },
                )
            }
        }
        compose.onNodeWithText("试一下").assertIsDisplayed()
        compose.onNodeWithContentDescription("结束录音并发送").performClick()
        compose.onNodeWithText("正在转文字").assertIsDisplayed()
        compose.onNodeWithContentDescription("取消").performClick()
        compose.onNodeWithText("草稿").assertIsDisplayed()
        assertEquals(0, sends)
    }

    @Test fun quietMicHasNoSyntheticAmplitude() {
        assertEquals(0f, normalizedMicPeak(0))
        assertEquals(0f, normalizedMicPeak(320))
        check(normalizedMicPeak(1200) < normalizedMicPeak(4800))
        assertEquals(1f, normalizedMicPeak(32767))
    }

    @Test fun nightPanelSamplesOnlyDuringRecording() {
        val stage = mutableStateOf<DictationState>(DictationState.Recording(System.currentTimeMillis()))
        var samples = 0
        compose.setContent {
            HapiTheme(darkTheme = true, dynamicColor = false) {
                VoicePanel(stage.value, "", { samples++; .5f }, {}, {})
            }
        }
        compose.mainClock.advanceTimeBy(200)
        compose.runOnIdle { check(samples > 1); stage.value = DictationState.Transcribing }
        compose.onNodeWithText("正在转文字").assertIsDisplayed()
        val stopped = compose.runOnIdle { samples }
        compose.mainClock.advanceTimeBy(300)
        compose.runOnIdle { assertEquals(stopped, samples) }
    }
}

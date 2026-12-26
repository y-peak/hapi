package app.hapi.companion.feature.chat.composer

import android.app.Application
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import app.hapi.companion.feature.chat.ComposerUiState
import app.hapi.companion.feature.chat.QueuedRowUi
import app.hapi.companion.feature.chat.attachments.ComposerAttachmentStatus
import app.hapi.companion.feature.chat.attachments.ComposerAttachmentUi
import app.hapi.companion.ui.theme.HapiTheme
import com.github.takahirom.roborazzi.captureRoboImage
import org.robolectric.annotation.GraphicsMode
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
                    dictation = stage.value, canCancelVoice = true,
                    onDictationToggle = { stage.value = DictationState.Transcribing },
                    onDictationCancel = { stage.value = DictationState.Idle },
                )
            }
        }
        compose.onNodeWithText("正在听 · 点 ✓ 填入").assertIsDisplayed()
        compose.onNodeWithContentDescription("结束录音并填入输入框").performClick()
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
                VoicePanel(stage.value, { samples++; .5f }, {}, {})
            }
        }
        compose.mainClock.advanceTimeBy(200)
        compose.runOnIdle { check(samples > 1); stage.value = DictationState.Transcribing }
        compose.onNodeWithText("正在转文字").assertIsDisplayed()
        val stopped = compose.runOnIdle { samples }
        compose.mainClock.advanceTimeBy(300)
        compose.runOnIdle { assertEquals(stopped, samples) }
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun pauseShowsTheRetainedTakeAndOffersResume() {
        var continued = false
        compose.setContent {
            HapiTheme(darkTheme = true, dynamicColor = false) {
                androidx.compose.material3.Surface {
                    VoicePanel(DictationState.UploadPaused, { error("not recording") }, {}, { continued = true })
                }
            }
        }
        compose.mainClock.advanceTimeBy(30_000)
        compose.onNodeWithText("录音已保留", substring = true).assertIsDisplayed()
        compose.onNodeWithContentDescription("取消").assertIsDisplayed()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/voice-paused.png")
        compose.onNodeWithText("继续上传").performClick()
        compose.runOnIdle { check(continued) }
    }

    @Test fun fileStaysVisibleThroughVoiceAndCancel() {
        val stage = mutableStateOf<DictationState>(DictationState.Recording(System.currentTimeMillis()))
        compose.setContent {
            HapiTheme {
                ChatComposer(
                    state = ComposerUiState(text = "", isSending = false, canSteer = false),
                    onTextChange = { _, _, _ -> }, onSend = {}, onSendSteer = {}, onAbort = {},
                    attachments = listOf(ComposerAttachmentUi("one", "notes.txt", "text/plain",
                        10, null, ComposerAttachmentStatus.Ready)),
                    dictation = stage.value, canCancelVoice = true,
                    onDictationToggle = { stage.value = DictationState.Transcribing },
                    onDictationCancel = { stage.value = DictationState.Idle },
                )
            }
        }
        compose.onNodeWithText("notes.txt").assertIsDisplayed()
        compose.onNodeWithContentDescription("结束录音并填入输入框").performClick()
        compose.onNodeWithText("notes.txt").assertIsDisplayed()
        compose.onNodeWithContentDescription("取消").performClick()
        compose.onNodeWithText("notes.txt").assertIsDisplayed()
    }

    @Test fun queuedTextAndAttachmentNameAreBothVisible() {
        compose.setContent {
            HapiTheme(darkTheme = true) {
                QueuedMessagesBar(
                    listOf(QueuedRowUi("remote", "local", "帮我看一下", listOf("notes.txt"), null, true, false)),
                    {}, {}, {}, {},
                )
            }
        }
        compose.onNodeWithText("帮我看一下").assertIsDisplayed()
        compose.onNodeWithText("1 个附件 · notes.txt").assertIsDisplayed()
    }
}

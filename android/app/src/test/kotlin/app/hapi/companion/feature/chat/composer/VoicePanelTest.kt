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

    @Test fun voiceActionsNeverSendAndCancelRestoresDraft() {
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
        compose.onNodeWithContentDescription("停止录音").performClick()
        compose.onNodeWithText("正在转文字").assertIsDisplayed()
        compose.onNodeWithContentDescription("取消").performClick()
        compose.onNodeWithText("草稿").assertIsDisplayed()
        assertEquals(0, sends)
    }
}

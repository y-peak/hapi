package app.hapi.companion.feature.chat.blocks

import android.app.Application
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import app.hapi.companion.ui.theme.HapiTheme
import app.hapi.protocol.chat.ChatToolCall
import app.hapi.protocol.wire.HapiJson
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "zh-rCN-w360dp-h740dp")
class QuestionVoiceTest {
    @get:Rule val compose = createComposeRule()

    @Test fun micExpandsNoteAndDoesNotSubmitOrLeakToNextQuestion() {
        val fields = QuestionVoice()
        val id = mutableStateOf("first")
        var key = ""
        var sends = 0
        val mic = QuestionMic(fields, true) { key = it }
        val tool = ChatToolCall(
            id = "q", name = "request_user_input", state = "running", createdAt = 0, description = null,
            input = HapiJson.parseToJsonElement(
                """{"questions":[{"id":"target","question":"选择","isOther":true,"options":[{"label":"选项"}]}]}"""),
        )
        compose.setContent {
            HapiTheme(darkTheme = id.value != "first", dynamicColor = false) {
                CompositionLocalProvider(LocalQuestionMic provides mic) {
                    QuestionAnswerFormView(tool, id.value, true, false, null, { sends++ })
                }
            }
        }
        val field = compose.onNodeWithTag("question-0-text")
        field.assertDoesNotExist()
        compose.onNodeWithTag("question-0-mic").assertIsDisplayed().performClick()
        field.performClick().performTextInput("已有")
        compose.runOnIdle {
            assertEquals("first:0", key)
            assertEquals(key, fields.focused)
            assertTrue(fields.insert(key, "备注"))
        }
        field.assertTextContains("已有 备注")
        compose.runOnIdle { id.value = "next" }
        compose.onNodeWithTag("question-0-mic").assertIsDisplayed()
        compose.runOnIdle {
            assertFalse(fields.insert(key, "过期"))
            assertEquals(0, sends)
        }
    }
}

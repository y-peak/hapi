package app.hapi.companion

import android.app.Application
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import app.hapi.companion.feature.chat.SessionOverflowMenu
import app.hapi.companion.ui.theme.HapiTheme
import kotlin.test.assertEquals
import org.json.JSONObject
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "zh-rCN-w360dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SessionMemoryUiTest {
    @get:Rule val compose = createComposeRule()
    private val writes = mutableListOf<JSONObject>()
    private suspend fun respond(payload: String): String {
        val data = JSONObject(payload)
        return when (data.getString("op")) {
            "list" -> """{"ok":true,"label":"Mac"}"""
            "start" -> {
                writes += data
                """{"ok":true,"sid":"created"}"""
            }
            else -> {
                if (data.has("mode")) writes += data
                """{"ok":true,"mode":"${data.optString("mode", "default")}","default":"all","revision":"1-0"}"""
            }
        }
    }

    private fun tap(text: String) = compose.onNodeWithText(text).performClick()

    @Test fun newConversationStagesOverrideBeforeFirstMessage() {
        compose.setContent {
            HapiTheme(darkTheme = false) {
                PeakWorkspace(::respond, {}, {}) { _, _ -> }
            }
        }
        tap("会话记忆")
        tap("已关闭")
        tap("确定")
        compose.waitForIdle()
        assertEquals(0, writes.size)
        tap("开始对话")
        compose.waitForIdle()
        assertEquals("off", writes.single().getString("memory"))
    }

    @Test fun darkChatMenuOpensSheetAndUsesSessionId() {
        compose.setContent {
            HapiTheme(darkTheme = true) {
                SessionOverflowMenu(true, {}, {}, memoryRequest = ::respond, memorySession = "chat")
            }
        }
        compose.onNodeWithContentDescription(RuntimeEnvironment.getApplication()
            .getString(R.string.chat_session_actions)).performClick()
        tap("会话记忆")
        tap("仅整理")
        tap("保存到此会话")
        compose.waitForIdle()
        assertEquals("write", writes.single().getString("mode"))
        assertEquals("chat", writes.single().getString("sid"))
    }

    @Test fun globalModeCannotFollowItself() {
        compose.setContent { HapiTheme { MemoryEntry(::respond, MemoryTarget()) } }
        tap("长期记忆默认值")
        compose.onNodeWithText("跟随默认").assertDoesNotExist()
        tap("已关闭")
        tap("保存默认值")
        compose.waitForIdle()
        assertEquals("", writes.single().getString("tid"))
    }
}

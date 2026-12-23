package app.hapi.companion.feature.home

import android.app.Application
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import app.hapi.companion.ui.theme.HapiTheme
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "zh-rCN-w360dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ThreadMenuTest {
    @get:Rule val compose = createComposeRule()
    private val pin = MacSection("p", "置顶", true)
    private val custom = MacSection("z", "小说", false)
    private val row = MacThread("a", "对话", "", false)
    private val actions = mutableListOf<String>()

    private fun show(item: MacThread, online: Boolean = true) {
        compose.setContent {
            HapiTheme {
                var visible by remember { mutableStateOf(false) }
                MacRow(item, online, false, false, { actions += "restore" }, {}, { actions += "open" }, { visible = true })
                if (visible) ThreadMenu(item, listOf(pin, custom), online, { input ->
                    val data = org.json.JSONObject(input)
                    val mode = data.optString("mode", "default")
                    if (data.getString("op") == "memory-set") actions += "memory:${data.getString("tid")}:$mode"
                    """{"ok":true,"mode":"$mode","default":"all","revision":"0-1"}"""
                }, { visible = false }, {}) { op, value ->
                    actions += "$op:$value"
                }
            }
        }
        compose.onNodeWithText(item.title).performTouchInput { longClick() }
    }

    @Test fun changeMemoryWithoutRestoring() {
        show(row)
        compose.onNodeWithText("会话记忆").performClick()
        compose.onNodeWithText("仅检索").performClick()
        compose.onNodeWithText("保存到此会话").performScrollTo().performClick()
        compose.waitForIdle()
        assertEquals(listOf("memory:a:read"), actions)
    }

    @Test fun localForkRequiresExplicitConfirmation() {
        show(row)
        compose.onNodeWithText("创建聊天分支").performClick()
        assertEquals(emptyList(), actions)
        compose.onNodeWithText("创建并打开").performClick()
        assertEquals(listOf("fork:"), actions)
    }

    @Test fun syncedLongPressRenamesWithoutOpening() {
        show(row.copy(sid = "hub", active = true))
        compose.onNodeWithText("重命名").performClick()
        compose.onNode(hasSetTextAction()).performTextReplacement("新标题")
        compose.onNodeWithText("保存").performClick()
        assertEquals(listOf("rename:新标题"), actions)
    }

    @Test fun selectsNativeSection() {
        show(row)
        compose.onNodeWithText("移动到分区").performClick()
        compose.onNodeWithText("小说").performClick()
        assertEquals(listOf("move:z"), actions)
    }

    @Test fun unpinMovesToRecent() {
        show(row.copy(section = pin))
        compose.onNodeWithText("取消置顶").performClick()
        assertEquals(listOf("move:"), actions)
    }

    @Test fun offlineDoesNotQueueMutations() {
        show(row, false)
        compose.onNodeWithText("置顶").assertIsNotEnabled()
        compose.onNodeWithText("重命名").assertIsNotEnabled()
        compose.onNodeWithText("创建聊天分支").assertIsNotEnabled()
    }

    @Test fun nativeOrderAcrossSyncStates() {
        val pinned = row.copy(id = "b", section = pin)
        val first = row.copy(id = "c", section = custom, position = 1)
        val next = row.copy(id = "d", section = custom, position = 2, sid = "hub")
        val last = row.copy(id = "e")
        assertEquals(listOf(pinned, first, next, row, last), sidebarOrder(listOf(row, next, last, first, pinned)))
    }
}

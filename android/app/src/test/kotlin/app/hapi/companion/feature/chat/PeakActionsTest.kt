package app.hapi.companion.feature.chat

import android.app.Application
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import app.hapi.companion.feature.chat.composer.QueuedMessagesBar
import app.hapi.companion.feature.sessions.MacRemovalDialog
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
class PeakActionsTest {
    @get:Rule val compose = createComposeRule()
    private val actions = mutableListOf<String>()

    @Test fun queueKeepsEditSteerCancelDistinct() {
        val row = QueuedRowUi("m", "l", "一条等待发送的消息", emptyList(), null, true, true)
        compose.setContent {
            HapiTheme {
                QueuedMessagesBar(
                    listOf(row), onSteer = { actions += "steer:$it" }, onRetry = { actions += "retry:$it" },
                    onEdit = { actions += "edit:$it" }, onCancel = { actions += "cancel:$it" },
                )
            }
        }
        compose.onNodeWithText(row.text).performClick()
        compose.onNodeWithText("立即发送").assertIsDisplayed().performClick()
        compose.onNodeWithContentDescription("取消").performClick()
        assertEquals(listOf("edit:m", "steer:m", "cancel:m"), actions)
    }

    @Test fun menuRoutesActionsAndHidesUnavailableOnes() {
        compose.setContent {
            HapiTheme {
                SessionOverflowMenu(
                    active = true, onReopen = {}, onDelete = { actions += "delete" },
                    onOpenFiles = {}, onOpenOutline = { actions += "outline" }, onExport = {},
                )
            }
        }
        compose.onNodeWithContentDescription("会话操作").performClick()
        compose.onNodeWithText("重命名").assertDoesNotExist()
        compose.onNodeWithText("重新打开").assertDoesNotExist()
        compose.onNodeWithText("草稿夹").assertDoesNotExist()
        compose.onNodeWithText("会话大纲").assertIsDisplayed().performClick()
        compose.onNodeWithContentDescription("会话操作").performClick()
        compose.onNodeWithText("删除").performClick()
        assertEquals(listOf("outline", "delete"), actions)
    }

    private fun showRemoval(synced: Boolean, online: Boolean = true, challenge: Boolean = false) {
        compose.setContent {
            HapiTheme {
                MacRemovalDialog(
                    "会话", synced, online, busy = false, confirmingErase = challenge,
                    onDismiss = { actions += "cancel" }, onRemoveSync = { actions += "remove" },
                    onRequestErase = { actions += "request" }, onErase = { actions += "erase" },
                )
            }
        }
    }

    @Test fun macOnlyRequiresChallenge() {
        showRemoval(false)
        compose.onNodeWithText("移除同步").assertDoesNotExist()
        compose.onNodeWithText("永久删除").assertDoesNotExist()
        compose.onNodeWithText("下一步").performClick()
        assertEquals(listOf("request"), actions)
    }

    @Test fun offlineMacCannotBeErased() {
        showRemoval(false, online = false)
        compose.onNodeWithText("下一步").assertIsNotEnabled()
        compose.onNodeWithText("取消").performClick()
        assertEquals(listOf("cancel"), actions)
    }

    @Test fun removingCopyDoesNotEraseMac() {
        showRemoval(true)
        compose.onNodeWithText("移除同步").performClick()
        compose.onNodeWithText("同时删除 Mac 原记录").performClick()
        assertEquals(listOf("remove", "request"), actions)
    }

    @Test fun secondConfirmationCanErase() {
        showRemoval(true, challenge = true)
        compose.onNodeWithText("移除同步").assertDoesNotExist()
        compose.onNodeWithText("永久删除").performClick()
        assertEquals(listOf("erase"), actions)
    }
}

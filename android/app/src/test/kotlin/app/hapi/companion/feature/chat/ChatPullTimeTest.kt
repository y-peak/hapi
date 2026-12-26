package app.hapi.companion.feature.chat

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import app.hapi.companion.ui.markdown.LocalMarkdownRenderCache
import app.hapi.companion.ui.markdown.MarkdownRenderCache
import app.hapi.companion.ui.theme.HapiTheme
import app.hapi.data.store.ChatHistoryPagingState
import app.hapi.protocol.chat.AgentTextBlock
import app.hapi.protocol.chat.RoundSummary
import app.hapi.protocol.chat.aggregateResponseGroups
import com.github.takahirom.roborazzi.captureRoboImage
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "zh-rCN-w360dp-h800dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ChatPullTimeTest {
    @get:Rule val compose = createComposeRule()

    private fun rows(range: IntRange) = range.map {
        AgentTextBlock("r$it", null, 1_000L, 1_000L, text = "Message $it", meta = null)
    }

    private fun state() = ChatUiState(
        sessionId = "fake", header = ChatHeaderUi("Chat", null, active = true, thinking = false),
        flavor = "codex", basePath = null, blocks = rows(200..234), permissionOverrides = emptyMap(),
        hasMore = true, isLoadingOlder = false, isSyncingTail = false, isInitialLoading = false,
        loadFailed = false, warning = null, tailRevision = 0,
    )

    private fun pull(distance: Float = 190f, cancelGesture: Boolean = false) {
        compose.onNodeWithTag("chat-transcript").performTouchInput {
            down(Offset(centerX, 60f))
            repeat(6) { moveBy(Offset(0f, distance / 6)) }
            if (cancelGesture) cancel() else up()
        }
        compose.waitForIdle()
    }

    @Test fun onlyANewPullAtTopLoadsAndKeepsTheAnchorAcrossAFullPage() {
        val cache = MarkdownRenderCache()
        lateinit var list: LazyListState
        var calls = 0
        var screen by mutableStateOf(state())
        var paging by mutableStateOf(ChatHistoryPagingState())
        val reading = TranscriptReadingState(false)
        compose.setContent {
            list = rememberLazyListState(1, 3)
            HapiTheme {
                CompositionLocalProvider(LocalMarkdownRenderCache provides cache) {
                    ChatTranscript(screen, paging, 0, false, {}, { _, _ -> }, {
                        calls++
                        paging = paging.begin()
                    }, {}, modifier = Modifier.height(280.dp), listState = list, readingState = reading)
                }
            }
        }
        pull(320f) // Reaching the top with leftover drag distance is not a new gesture.
        compose.runOnIdle { assertFalse(list.canScrollBackward); assertEquals(0, calls) }
        pull(60f)
        pull(cancelGesture = true)
        compose.runOnIdle { assertEquals(0, calls) }
        val anchor = compose.runOnIdle { list.layoutInfo.visibleItemsInfo.first().offset }
        pull()
        compose.onNodeWithTag("chat-history-loading").assertIsDisplayed()
        pull()
        compose.runOnIdle {
            assertEquals(1, calls)
            screen = screen.copy(blocks = rows(0..199) + screen.blocks, historyVersion = 1, messagesVersion = 1)
            paging = ChatHistoryPagingState()
        }
        compose.runOnIdle {
            // The preceding row may peek through the 10dp content padding.
            assertEquals(200, list.firstVisibleItemIndex)
            assertEquals(anchor, list.layoutInfo.visibleItemsInfo.single { it.key == "r200" }.offset)
            assertEquals(0, list.firstVisibleItemScrollOffset)
            assertEquals(1, calls)
            list.requestScrollToItem(0)
        }
        compose.runOnIdle { assertEquals(1, calls) }
        pull()
        compose.runOnIdle {
            assertEquals(2, calls)
            paging = ChatHistoryPagingState()
            screen = screen.copy(hasMore = false)
        }
        pull()
        compose.runOnIdle { assertEquals(2, calls) }
        compose.onNodeWithTag("chat-history-loading").assertDoesNotExist()
    }

    @Test fun shortHistoryDoesNotRequestAnotherPageOnItsOwn() {
        var calls = 0
        val cache = MarkdownRenderCache()
        var screen by mutableStateOf(state().copy(blocks = rows(0..0)))
        compose.setContent {
            HapiTheme {
                CompositionLocalProvider(LocalMarkdownRenderCache provides cache) {
                    ChatTranscript(screen, ChatHistoryPagingState(), 0, false, {}, { _, _ -> },
                        { calls++ }, {}, modifier = Modifier.height(340.dp))
                }
            }
        }
        compose.runOnIdle { assertEquals(0, calls) }
        pull()
        compose.runOnIdle {
            assertEquals(1, calls)
            screen = screen.copy(historyVersion = 1, messagesVersion = 1)
        }
        compose.runOnIdle { assertEquals(1, calls) }
        pull()
        compose.runOnIdle { assertEquals(2, calls) }
    }

    @Test fun receiptProgressAndIssueKeepAttachmentsAndEditActions() {
        var dark by mutableStateOf(false)
        val statuses = listOf(
            DeliveryReceipt(DeliveryStage.Hub),
            DeliveryReceipt(DeliveryStage.Mac),
            DeliveryReceipt(DeliveryStage.Waiting),
            DeliveryReceipt(DeliveryStage.Mac, DeliveryIssue.DirectoryTimeout, 18),
        )
        compose.setContent {
            HapiTheme(darkTheme = dark, dynamicColor = false) {
                Surface {
                    Column(Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
                        statuses.forEachIndexed { index, value ->
                            val row = QueuedRowUi("row$index", "local$index", "检查这次更新的状态",
                                if (index > 1) listOf("手机界面.png") else emptyList(),
                                null, canAct = true, canSteer = index == 2, receipt = value)
                            app.hapi.companion.feature.chat.composer.QueuedMessagesBar(
                                listOf(row), {}, {}, {}, {},
                            )
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        for (text in listOf("Hub 已收", "Mac 已接收", "等上一轮结束", "项目目录读取超时 · 18 秒", "立即发送"))
            compose.onNodeWithText(text).assertIsDisplayed()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/delivery-day.png")
        compose.runOnIdle { dark = true }
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/delivery-night.png")
    }

    @Test fun runningAndFinishedClocksRenderWithBothThemes() {
        val answer = rows(0..0).single().apply {
            roundSummary = RoundSummary(provider = "codex", turnId = "t", durationMs = 136_120.0)
        }
        val messages = listOf(answer)
        val footer = buildResponseFooters(messages, aggregateResponseGroups(messages)).getValue("r0")
        var dark by mutableStateOf(false)
        var start by mutableStateOf<Long?>(null)
        compose.setContent {
            HapiTheme(darkTheme = dark) {
                Surface {
                    Column(Modifier.fillMaxWidth().padding(16.dp)) {
                        ResponseActions(footer, {}, onShare = {}, onShareImage = {})
                        ThinkingDots(start, Modifier.align(Alignment.CenterHorizontally).padding(vertical = 6.dp))
                    }
                }
            }
        }
        compose.onNodeWithTag("chat-turn-clock").assertDoesNotExist()
        compose.onNodeWithText("用时 02:16").assertIsDisplayed()
        compose.runOnIdle { start = System.currentTimeMillis() - 136_000 }
        compose.onNodeWithText("已执行").assertIsDisplayed()
        compose.onNodeWithTag("chat-turn-clock").assertIsDisplayed()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/chat-time-day.png")
        compose.runOnIdle {
            dark = true
            start = System.currentTimeMillis() - 3_673_000
        }
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/chat-time-night.png")
        assertTrue(compose.onNodeWithTag("chat-turn-clock").fetchSemanticsNode().config[
            androidx.compose.ui.semantics.SemanticsProperties.Text].single().text.startsWith("01:01:"))
    }
}

package app.hapi.companion.feature.chat

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.hapi.companion.ui.markdown.LocalMarkdownRenderCache
import app.hapi.companion.ui.markdown.MarkdownRenderCache
import app.hapi.companion.ui.theme.HapiTheme
import app.hapi.data.store.ChatHistoryPagingState
import app.hapi.protocol.chat.AgentTextBlock
import app.hapi.protocol.chat.ChatToolCall
import app.hapi.protocol.chat.ToolCallBlock
import app.hapi.protocol.chat.ToolPermission
import app.hapi.companion.feature.sessions.replyTargets
import app.hapi.protocol.wire.AgentState
import app.hapi.protocol.wire.AgentStateRequest
import app.hapi.protocol.wire.AgentStateCompletedRequest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class TranscriptResumeTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun messages(count: Int) = List(count) {
        AgentTextBlock(id = "row-$it", localId = null, createdAt = it.toLong(), invokedAt = it.toLong(),
            text = "Reply $it\n\n" + "More text. ".repeat(14), meta = null)
    }

    private fun initial(blocks: List<AgentTextBlock>) = ChatUiState(
        sessionId = "resume", header = ChatHeaderUi("chat", active = true, thinking = true, subtitle = null),
        flavor = null, basePath = null, blocks = blocks.take(30), permissionOverrides = emptyMap(),
        hasMore = false, isLoadingOlder = false, isSyncingTail = false, isInitialLoading = false,
        loadFailed = false, warning = null, tailRevision = 0,
    )

    private fun request(id: String, name: String) = ToolCallBlock(
        id, null, 10, 10, children = emptyList(), meta = null,
        tool = ChatToolCall(id, name, "pending", null, 10, description = null,
            permission = ToolPermission(id, "pending", presence = emptySet())),
    )

    @Test fun requestOlderThanLoadedHistoryAppearsOnlyOnceAndOnlyWhileLive() {
        val agent = AgentState(requests = mapOf("request" to AgentStateRequest(
            tool = "request_user_input", createdAt = 1, toolCallId = "call")))
        val history = messages(5).drop(2)
        val visible = includeEarlierRequests(history, agent, 2)
        assertEquals(4, visible.size)
        assertEquals("request", (visible.first() as ToolCallBlock).tool.permission?.id)
        assertEquals("call", visible.first().id)
        assertEquals(visible, includeEarlierRequests(visible, agent, 2))
        val done = agent.copy(completedRequests = mapOf("request" to
            AgentStateCompletedRequest(tool = "request_user_input", status = "approved")))
        assertEquals(history, includeEarlierRequests(history, done, 2))
        assertEquals(history, includeEarlierRequests(history, null, 2))
    }

    @Test fun pendingApprovalWinsEvenWhileThinkingAndIgnoresStaleCards() {
        val state = initial(emptyList()).copy(
            header = ChatHeaderUi("chat", active = true, thinking = false, subtitle = null),
            blocks = listOf(request("q", "AskUserQuestion"), request("a", "Bash"), request("old", "AskUserQuestion")),
            pendingReplyIds = setOf("a", "q"),
        )
        assertEquals(2, state.replyRow())
        assertEquals(2, state.copy(header = state.header.copy(thinking = true)).replyRow())
        assertEquals(1, state.copy(permissionOverrides = mapOf("a" to PermissionRowOverride.Resolving)).replyRow())
        assertEquals(2, state.copy(permissionOverrides = mapOf("q" to PermissionRowOverride.Resolving)).replyRow())
        assertEquals(null, state.copy(pendingReplyIds = emptySet()).replyRow())
    }

    @Test fun olderAsyncPromptDoesNotReplaceLiveOutputOrHideAnApproval() {
        val id = "codex-async-question:old"
        val agent = AgentState(requests = mapOf(
            id to AgentStateRequest("request_user_input", createdAt = 1),
            "allow" to AgentStateRequest("Bash", createdAt = 1),
        ))
        val targets = replyTargets(agent, emptySet())
        assertEquals(setOf("allow"), targets)
        assertEquals(setOf(id, "allow"), replyTargets(agent, setOf(id)))
        assertEquals(listOf("allow"), includeEarlierRequests(emptyList(), agent, 3, targets).map { it.id })
    }

    @Test fun onlyMatchedCurrentQuestionCanPositionAnActiveTranscript() {
        val old = "codex-async-question:old"
        val current = "codex-async-question:current"
        val agent = AgentState(requests = listOf(old, current).associateWith {
            AgentStateRequest("request_user_input")
        })
        val state = initial(emptyList()).copy(
            blocks = listOf(request(old, "request_user_input"), request(current, "request_user_input")),
            pendingReplyIds = replyTargets(agent, setOf(current)),
        )
        assertEquals(2, state.replyRow())
        val remaining = agent.copy(requests = agent.requests?.minus(current))
        assertEquals(null, state.copy(pendingReplyIds = replyTargets(remaining, setOf(current))).replyRow())
        assertEquals(null, state.copy(pendingReplyIds = replyTargets(agent, emptySet())).replyRow())
    }

    @Test fun lateApprovalIsShownWhileRunningUntilAnswered() {
        val blocks = messages(40)
        val cache = MarkdownRenderCache()
        cache.prepare(blocks.map { it.text }.toSet())
        val state = mutableStateOf(initial(blocks))
        lateinit var list: LazyListState
        compose.setContent {
            list = rememberLazyListState()
            HapiTheme {
                CompositionLocalProvider(LocalMarkdownRenderCache provides cache) {
                    ChatTranscript(state.value, ChatHistoryPagingState(), 0, false, { _, _ -> }, { _, _ -> },
                        {}, {}, listState = list)
                }
            }
        }
        compose.runOnIdle {
            state.value = state.value.copy(
                blocks = blocks.take(10) + request("q", "Bash") + blocks.drop(10),
                pendingReplyIds = setOf("q"), messagesVersion = 1)
        }
        compose.runOnIdle {
            // The pending card arrived while this session was still running.
            assertEquals(11, list.firstVisibleItemIndex)
            state.value = state.value.copy(header = state.value.header.copy(thinking = false))
        }
        compose.runOnIdle {
            assertEquals(11, list.firstVisibleItemIndex)
            state.value = state.value.copy(header = state.value.header.copy(thinking = true))
        }
        compose.runOnIdle {
            assertEquals(11, list.firstVisibleItemIndex)
            state.value = state.value.copy(pendingReplyIds = emptySet())
        }
        compose.runOnIdle { assertFalse(list.canScrollForward) }
    }

    @Test fun backgroundStreamWaitsForVisibleChatBeforeMovingTail() {
        val blocks = messages(100)
        val cache = MarkdownRenderCache()
        cache.prepare(blocks.map { it.text }.toSet())
        val state = mutableStateOf(initial(blocks))
        val active = mutableStateOf(true)
        lateinit var list: LazyListState
        compose.setContent {
            list = rememberLazyListState()
            HapiTheme {
                CompositionLocalProvider(LocalMarkdownRenderCache provides cache) {
                    ChatTranscript(state.value, ChatHistoryPagingState(), 0, false, { _, _ -> }, { _, _ -> },
                        {}, {}, foreground = active.value, listState = list)
                }
            }
        }
        compose.runOnIdle { assertFalse(list.canScrollForward); active.value = false }
        val position = compose.runOnIdle { list.firstVisibleItemIndex }
        compose.runOnIdle { state.value = state.value.copy(blocks = blocks, messagesVersion = 1) }
        compose.runOnIdle { assertEquals(position, list.firstVisibleItemIndex); active.value = true }
        compose.runOnIdle { assertFalse(list.canScrollForward) }
    }

    @Test fun repeatedActivityStopsDuringStreamingResumeAtTheLatestReply() {
        val blocks = messages(230)
        val cache = MarkdownRenderCache()
        cache.prepare(blocks.map { it.text }.toSet())
        val source = MutableStateFlow(initial(blocks))
        lateinit var list: LazyListState
        compose.setContent {
            list = rememberLazyListState()
            val foreground = LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsState()
            val state = source.collectAsStateWithLifecycle()
            HapiTheme {
                CompositionLocalProvider(LocalMarkdownRenderCache provides cache) {
                    ChatTranscript(state.value, ChatHistoryPagingState(), 0, false, { _, _ -> }, { _, _ -> },
                        {}, {}, foreground = foreground.value == Lifecycle.State.RESUMED, listState = list)
                }
            }
        }
        val activity = compose.activity
        val scenario = compose.activityRule.scenario
        compose.waitForIdle()
        repeat(10) { cycle ->
            scenario.moveToState(Lifecycle.State.CREATED)
            repeat(20) { delta ->
                val count = 31 + cycle * 20 + delta
                source.value = source.value.copy(blocks = blocks.take(count), messagesVersion = count.toLong())
            }
            scenario.moveToState(Lifecycle.State.RESUMED)
            assertEquals(activity, compose.activity)
            compose.runOnIdle {
                assertEquals(source.value.blocks.size + 1, list.layoutInfo.totalItemsCount)
                assertFalse(list.canScrollForward)
            }
        }
    }
}

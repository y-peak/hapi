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

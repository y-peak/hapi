package app.hapi.companion.feature.chat

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import app.hapi.companion.feature.chat.blocks.AgentEventBlockView
import app.hapi.companion.ui.theme.HapiTheme
import app.hapi.protocol.chat.AgentEvent
import app.hapi.protocol.chat.AgentEventBlock
import app.hapi.protocol.wire.SessionSummary
import app.hapi.protocol.wire.SessionSummaryMetadata
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class CodexNoticesTest {
    @get:Rule val compose = createComposeRule()

    @Test fun onlyLiveConfirmedModelChangesAreReported() = runBlocking {
        val a = SessionSummary("session", true, model = "a",
            metadata = SessionSummaryMetadata(path = "/demo", flavor = "codex"))
        val b = a.copy(model = "b")
        val changes = flowOf(null, a, a.copy(modelReasoningEffort = "high"), b, b,
            b.copy(active = false), a, null, b).codexModelChanges().toList()
        assertEquals(listOf("模型已切换 · a → b"), changes)
    }

    @Test fun noticesAreReadableAndOldSwitchesDoNotSuppressNewOnes() {
        val rows = listOf("retry" to "Codex 正在重新连接…", "resumed" to "Codex 已恢复连接",
            "model" to "模型已切换 · a → b", "ui" to "已发布界面更新")
        val blocks = rows.map { (kind, label) ->
            val event = AgentEvent.of(buildJsonObject {
                put("type", "message")
                put("customType", "peak-codex-$kind")
                put("message", label)
            })
            AgentEventBlock(kind, 20L, null, null, event, null)
        }
        compose.setContent { HapiTheme(darkTheme = true) { Column { blocks.forEach { AgentEventBlockView(it) } } } }
        for ((_, text) in rows) compose.onNodeWithText(text).assertIsDisplayed()
        assertTrue(blocks.containsModelNotice(rows[2].second, 10L))
        assertFalse(blocks.containsModelNotice(rows[2].second, 30L))
    }
}

package app.hapi.companion.feature.sessions

import android.app.Application
import app.hapi.protocol.wire.AgentState
import app.hapi.protocol.wire.AgentStateRequest
import app.hapi.protocol.wire.AgentStateCompletedRequest
import kotlin.test.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class ReplyTargetsTest {
    private val old = "codex-async-question:previous"
    private val latest = "codex-async-question:current"
    private fun turn(status: String) = JSONObject().put("id", "turn").put("status", status)
        .put("questionIds", JSONArray().put(latest))

    @Test fun closedUnknownOrUnverifiedTurnsNeverAskForAReply() {
        for (status in listOf("interrupted", "completed", "failed", "unknown", "")) {
            assertTrue(currentQuestions(turn(status)).isEmpty())
        }
        assertTrue(currentQuestions(null).isEmpty())
        assertTrue(currentQuestions(turn("inProgress").put("id", "")).isEmpty())
    }

    @Test fun resolvedNewestQuestionDoesNotFallBackToEarlierUnresolvedQuestion() {
        val q = AgentStateRequest("request_user_input", createdAt = 300)
        val agent = AgentState(requests = mapOf(old to q, latest to q.copy(createdAt = 1)))
        val confirmed = currentQuestions(turn("inProgress"))
        assertEquals(setOf(latest), replyTargets(agent, confirmed))
        assertTrue(replyTargets(agent.copy(requests = mapOf(old to q)), confirmed).isEmpty())
        val done = AgentStateCompletedRequest(tool = "request_user_input", status = "approved")
        assertTrue(replyTargets(agent.copy(completedRequests = mapOf(latest to done)), confirmed).isEmpty())
        assertTrue(replyTargets(agent, emptySet()).isEmpty())
    }
}

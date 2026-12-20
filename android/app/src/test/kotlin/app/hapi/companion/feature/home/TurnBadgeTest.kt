package app.hapi.companion.feature.home

import app.hapi.companion.feature.sessions.SessionRowUi
import app.hapi.data.store.LastSeenState
import app.hapi.data.store.LastSeenStore
import app.hapi.protocol.wire.SessionSummary
import app.hapi.protocol.wire.PendingRequest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TurnBadgeTest {
    private val base = SessionSummary(id = "one", active = true, contentRevision = 7,
        hasConversationContent = true)

    private fun badge(s: SessionSummary = base, read: Long = 6, outcome: String? = null, confirmed: Set<String> = emptySet()): TurnBadge? {
        val seen = LastSeenState(lastSeen = mapOf("one" to read))
        return SessionRowUi(s, "同名", null, null, "codex", LastSeenStore.isUnread(s, seen)).turnBadge(outcome, confirmed)
    }

    @Test fun newResponseAfterViewingReturnsToUnreadForOnlyThatSession() {
        assertEquals(TurnBadge.New, badge())
        assertNull(badge(read = 7))
        assertEquals(TurnBadge.New, badge(base.copy(contentRevision = 8), read = 7))
        assertEquals(TurnBadge.New, badge(base.copy(id = "two"), read = 7))
    }

    @Test fun olderNonBlockingQuestionDoesNotKeepTheListWaiting() {
        val old = PendingRequest("codex-async-question:old", "input", "request_user_input", 10)
        val item = base.copy(lastUserMessageAt = 20, pendingRequestsCount = 1, pendingRequests = listOf(old))
        assertEquals(TurnBadge.New, badge(item))
        assertEquals(TurnBadge.New, badge(item.copy(lastUserMessageAt = 9)))
        assertEquals(TurnBadge.New, badge(item.copy(lastUserMessageAt = null)))
        assertEquals(TurnBadge.New, badge(item.copy(pendingRequestsCount = 2)))
        assertEquals(TurnBadge.Stopped, badge(item, outcome = "interrupted"))
        assertEquals(TurnBadge.Failed, badge(item, outcome = "failed"))
        assertEquals(TurnBadge.Running, badge(item.copy(thinking = true), confirmed = setOf("other")))
        assertEquals(TurnBadge.Waiting, badge(item.copy(thinking = true), confirmed = setOf(old.id)))
        assertEquals(TurnBadge.Waiting, badge(item.copy(pendingRequests = listOf(old.copy(id = "blocking")))))
    }

    @Test fun runningAndWaitingOverrideReceipt() {
        assertEquals(TurnBadge.Running, badge(base.copy(thinking = true), read = 7))
        assertEquals(TurnBadge.Waiting, badge(base.copy(pendingRequestsCount = 1)))
        assertEquals(TurnBadge.Running, badge(base.copy(thinking = true, pendingRequestsCount = 1)))
    }

    @Test fun doNotClaimCompletionOfDisconnectedFailedOrEmptyRows() {
        assertNull(badge(base.copy(active = false)))
        assertNull(badge(base.copy(contentRevision = 0, hasConversationContent = false)))
        assertEquals(TurnBadge.Stopped, badge(outcome = "interrupted"))
        assertEquals(TurnBadge.Failed, badge(outcome = "failed"))
    }

    @Test fun approvalOverridesRunningUntilResolvedAndRespectsCappedSummaries() {
        val running = base.copy(thinking = true)
        val item = running.copy(pendingRequestsCount = 1,
            pendingRequests = listOf(PendingRequest("a", "permission", "Bash", 11)))
        assertEquals(TurnBadge.Approval, badge(item))
        assertNull(badge(item.copy(active = false)))
        assertEquals(TurnBadge.Approval, badge(running.copy(pendingRequestsCount = 1,
            pendingRequestKinds = listOf("permission"))))
        assertEquals(TurnBadge.Running, badge(running))
    }
}

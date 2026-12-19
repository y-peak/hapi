package app.hapi.companion.feature.home

import app.hapi.companion.feature.sessions.SessionRowUi
import app.hapi.data.store.LastSeenState
import app.hapi.data.store.LastSeenStore
import app.hapi.protocol.wire.SessionSummary
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TurnBadgeTest {
    private val base = SessionSummary(id = "one", active = true, contentRevision = 7,
        hasConversationContent = true)

    private fun badge(s: SessionSummary = base, read: Long = 6, outcome: String? = null): TurnBadge? {
        val seen = LastSeenState(lastSeen = mapOf("one" to read))
        return SessionRowUi(s, "同名", null, null, "codex", LastSeenStore.isUnread(s, seen)).turnBadge(outcome)
    }

    @Test fun newResponseAfterViewingReturnsToUnreadForOnlyThatSession() {
        assertEquals(TurnBadge.New, badge())
        assertEquals(TurnBadge.Seen, badge(read = 7))
        assertEquals(TurnBadge.New, badge(base.copy(contentRevision = 8), read = 7))
        assertEquals(TurnBadge.New, badge(base.copy(id = "two"), read = 7))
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
}

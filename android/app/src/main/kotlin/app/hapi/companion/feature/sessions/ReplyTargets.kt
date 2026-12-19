package app.hapi.companion.feature.sessions

import app.hapi.protocol.wire.AgentState
import app.hapi.protocol.wire.SessionSummary

// Codex posts non-blocking questions as agent messages. The Hub may still
// list one after the user has moved on. Never age out approvals this way.
private fun earlierQuestion(id: String, raisedAt: Long?, lastUserAt: Long?): Boolean =
    id.startsWith("codex-async-question:") && raisedAt != null && lastUserAt != null && raisedAt < lastUserAt

internal val SessionSummary.hasCurrentRequest: Boolean
    get() = pendingRequestsCount > 0 && (
        pendingRequestsCount > pendingRequests.size || // Hub caps the preview at five.
            pendingRequests.any { it.kind != "input" || !earlierQuestion(it.id, it.since, lastUserMessageAt) }
        )

internal fun replyTargets(agent: AgentState?, summary: SessionSummary?, lastUserAt: Long?): Set<String> {
    val requests = agent?.requests ?: return emptySet()
    if (summary?.thinking == true || summary?.runningAttachedJob != null) return emptySet()
    val latest = maxOf(lastUserAt ?: 0L, summary?.lastUserMessageAt ?: 0L)
    return requests.filter { (id, request) ->
        agent.completedRequests?.containsKey(id) != true && !earlierQuestion(id, request.createdAt, latest)
    }.keys
}

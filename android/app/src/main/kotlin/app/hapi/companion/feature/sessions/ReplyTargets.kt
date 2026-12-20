package app.hapi.companion.feature.sessions

import app.hapi.protocol.wire.AgentState
import app.hapi.protocol.wire.SessionSummary
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import org.json.JSONObject

internal fun isAsyncQuestion(id: String) = id.startsWith("codex-async-question:")

// A request can survive an interrupt, history replay or an earlier turn for hours.
// Only IDs from the last question batch of the current live Mac turn are eligible.
internal fun currentQuestions(row: JSONObject?): Set<String> {
    if (row == null || row.optString("status") != "inProgress" ||
        row.isNull("id") || row.optString("id").isBlank()) return emptySet()
    val ids = row.optJSONArray("questionIds") ?: return emptySet()
    return buildSet {
        for (index in 0 until ids.length()) {
            val id = ids.optString(index)
            if (isAsyncQuestion(id)) add(id)
        }
    }
}

internal suspend fun lookupQuestions(
    ids: List<String>, fetch: suspend (Collection<String>) -> String,
): Map<String, Set<String>> {
    if (ids.isEmpty()) return emptyMap()
    // The Mac queue is shared by the list and the opening chat.
    repeat(3) { attempt ->
        try {
            val response = JSONObject(fetch(ids))
            if (response.optBoolean("ok")) {
                val states = response.optJSONObject("states")
                return ids.associateWith { currentQuestions(states?.optJSONObject(it)) }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Unconfirmed questions must never capture the reading position.
        }
        if (attempt < 2) delay(1500L * (attempt + 1))
    }
    return emptyMap()
}

internal fun SessionSummary.openRequests(confirmed: Set<String>) =
    pendingRequests.filter { !isAsyncQuestion(it.id) || it.id in confirmed }

internal val SessionSummary.hasUnlistedRequest: Boolean
    get() = pendingRequestsCount > pendingRequests.size &&
        (pendingRequests.isEmpty() || "permission" in pendingRequestKinds)

internal fun replyTargets(agent: AgentState?, confirmed: Set<String>): Set<String> {
    val requests = agent?.requests ?: return emptySet()
    return requests.keys.filterTo(mutableSetOf()) { id ->
        agent.completedRequests?.containsKey(id) != true && (!isAsyncQuestion(id) || id in confirmed)
    }
}

// The Hub caps pendingRequests, but reports kinds for the entire live set.
internal val SessionSummary.needsApproval: Boolean
    get() = active && (pendingRequests.any { it.kind == "permission" && !isAsyncQuestion(it.id) } ||
        (pendingRequestsCount > pendingRequests.size && "permission" in pendingRequestKinds))

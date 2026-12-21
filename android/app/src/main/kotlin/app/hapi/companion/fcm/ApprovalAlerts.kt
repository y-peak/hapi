package app.hapi.companion.fcm

import app.hapi.companion.feature.sessions.isAsyncQuestion
import app.hapi.companion.feature.sessions.lookupQuestions
import app.hapi.companion.feature.sessions.needsApproval
import app.hapi.protocol.wire.SessionSummary

// A pending question can outlive its turn. Confirm it before starting a foreground service.
internal data class TaskWatchPlan(
    val immediate: Set<String>,
    private val questions: Map<String, Set<String>>,
) {
    suspend fun confirmedQuestions(fetch: suspend (Collection<String>) -> String): Set<String> = buildSet {
        for (batch in questions.keys.chunked(16)) {
            for ((id, live) in lookupQuestions(batch, fetch)) {
                if (questions[id].orEmpty().any { it in live }) add(id)
            }
        }
    }
}

internal fun taskWatchPlan(rows: List<SessionSummary>): TaskWatchPlan {
    val immediate = mutableSetOf<String>()
    val questions = mutableMapOf<String, Set<String>>()
    for (row in rows) {
        if (!row.active) continue
        if (row.thinking || row.needsApproval) {
            immediate.add(row.id)
        } else if (row.pendingRequests.isNotEmpty()) {
            val ids = row.pendingRequests.map { it.id }.filterTo(mutableSetOf(), ::isAsyncQuestion)
            if (ids.isNotEmpty()) questions[row.id] = ids
        }
    }
    return TaskWatchPlan(immediate, questions)
}

/** One notification per session. Re-alert only for newly pending permissions. */
internal class ApprovalAlerts {
    private val posted = mutableMapOf<String, Set<String>>()
    val empty get() = posted.isEmpty()

    fun update(rows: List<SessionSummary>, watched: Set<String>, foreground: Boolean,
               show: (String) -> Unit, cancel: (String) -> Unit) {
        val pending = rows.filter { it.id in watched && it.needsApproval }.associate { row ->
            row.id to row.pendingRequests.filter { it.kind == "permission" && !isAsyncQuestion(it.id) }.map { it.id }.toSet()
        }
        for (id in posted.keys - pending.keys) {
            cancel(id)
            posted.remove(id)
        }
        if (foreground) return
        for ((id, requests) in pending) {
            val previous = posted[id]
            if (previous == null || !previous.containsAll(requests)) show(id)
            posted[id] = requests
        }
    }
}

/** Compare each watched session separately so one slow batch never clears another. */
internal class QuestionAlerts {
    private val posted = mutableMapOf<String, Set<String>>()
    val empty get() = posted.isEmpty()

    fun update(id: String, row: SessionSummary?, confirmed: Set<String>, foreground: Boolean,
               show: (String) -> Unit, cancel: (String) -> Unit) {
        val pending = if (row?.active == true && row.id == id)
            row.pendingRequests.map { it.id }.filterTo(mutableSetOf()) { isAsyncQuestion(it) && it in confirmed }
        else emptySet()
        if (pending.isEmpty()) {
            if (posted.remove(id) != null) cancel(id)
        } else if (!foreground) {
            if (!posted[id].orEmpty().containsAll(pending)) show(id)
            posted[id] = pending
        }
    }

    fun retain(watched: Set<String>, cancel: (String) -> Unit) {
        for (id in posted.keys - watched) {
            posted.remove(id)
            cancel(id)
        }
    }
}

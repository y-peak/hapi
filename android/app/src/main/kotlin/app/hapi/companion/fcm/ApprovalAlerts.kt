package app.hapi.companion.fcm

import app.hapi.companion.feature.sessions.isAsyncQuestion
import app.hapi.companion.feature.sessions.needsApproval
import app.hapi.protocol.wire.SessionSummary

// An input request can pause thinking. Only QuestionAlerts can confirm it is still live.
internal val SessionSummary.needsTaskWatch: Boolean
    get() = active && (thinking || needsApproval || pendingRequests.any { isAsyncQuestion(it.id) })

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

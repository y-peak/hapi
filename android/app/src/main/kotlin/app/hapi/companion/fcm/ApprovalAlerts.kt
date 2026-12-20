package app.hapi.companion.fcm

import app.hapi.companion.feature.sessions.needsApproval
import app.hapi.protocol.wire.SessionSummary

/** One notification per session. Re-alert only for newly pending permissions. */
internal class ApprovalAlerts {
    private val posted = mutableMapOf<String, Set<String>>()
    val empty get() = posted.isEmpty()

    fun update(rows: List<SessionSummary>, watched: Set<String>, foreground: Boolean,
               show: (String) -> Unit, cancel: (String) -> Unit) {
        val pending = rows.filter { it.id in watched && it.needsApproval }.associate { row ->
            row.id to row.pendingRequests.filter { it.kind == "permission" }.map { it.id }.toSet()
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

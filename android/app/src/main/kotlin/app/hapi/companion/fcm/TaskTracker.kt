package app.hapi.companion.fcm

/** Only a native completed turn can trigger a notification. Idle, offline and
 * permission prompts are not evidence of success. Use Mac-relative ages to
 * avoid comparing clocks on two different devices. */
internal class TaskTracker {
    private data class Watch(val since: Long, var turn: String? = null, var missingSince: Long? = null)
    private val watches = mutableMapOf<String, Watch>()
    val ids get() = watches.keys.toList()

    fun watch(ids: Collection<String>, now: Long) {
        ids.forEach { watches.getOrPut(it) { Watch(now) } }
    }

    fun missing(id: String, now: Long) {
        val watch = watches[id] ?: return
        if (watch.missingSince == null) watch.missingSince = now
    }

    fun sample(id: String, turn: String, status: String, age: Long?, now: Long): Boolean {
        val watch = watches[id] ?: return false
        if (turn.isBlank()) return false
        watch.missingSince = null
        if (status == "inProgress") {
            watch.turn = turn
            return false
        }
        val fresh = age != null && age in 0..(now - watch.since)
        if (watch.turn != turn && !fresh) return false
        if (status !in setOf("completed", "failed", "interrupted")) return false
        watches.remove(id)
        return status == "completed"
    }

    fun expire(now: Long) {
        watches.entries.removeAll { (_, watch) ->
            val missing = watch.missingSince
            (missing != null && now - missing >= 45L) ||
                now - watch.since >= (if (watch.turn == null) 60L else 18_000L)
        }
    }
}

package app.hapi.companion.fcm

/** Only a native completed turn can trigger a notification. Idle, offline and
 * permission prompts are not evidence of success. Use Mac-relative ages to
 * avoid comparing clocks on two different devices. */
internal class TaskTracker {
    private data class Watch(var since: Long, var turn: String? = null, var missingSince: Long? = null, var previous: String? = null)
    private val watches = mutableMapOf<String, Watch>()
    val ids get() = watches.keys.toList()

    fun watch(ids: Collection<String>, now: Long) {
        ids.forEach { watches.getOrPut(it) { Watch(now) } }
    }

    fun missing(id: String, now: Long) {
        val watch = watches[id] ?: return
        if (watch.missingSince == null) watch.missingSince = now
    }

    fun pending(id: String, now: Long) {
        val watch = watches[id] ?: return
        watch.since = now
        watch.missingSince = null
        watch.previous = watch.turn
        watch.turn = null
    }

    fun sample(
        id: String, turn: String, status: String, age: Long?, now: Long,
        awaitingDelivery: Boolean = false, startedAge: Long? = null,
    ): Boolean {
        val watch = watches[id] ?: return false
        if (turn.isBlank()) return false
        watch.missingSince = null
        if (status == "inProgress") {
            if (!awaitingDelivery && watch.previous == turn) watch.previous = null
            if (awaitingDelivery && startedAge != null && startedAge > now - watch.since) watch.previous = turn
            watch.turn = turn
            return false
        }
        if (awaitingDelivery) {
            // A quick turn can finish before the Hub confirms consumption.
            // A turn that started before submission must never steal its completion.
            val newer = startedAge != null && startedAge in 0..(now - watch.since) && turn != watch.previous
            if (!newer) {
                if (watch.turn != null) watch.since = now
                watch.previous = turn
            }
            watch.turn = null
            return false
        }
        if (turn == watch.previous) return false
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

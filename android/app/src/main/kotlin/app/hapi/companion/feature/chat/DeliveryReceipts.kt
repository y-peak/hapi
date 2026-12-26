package app.hapi.companion.feature.chat

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*

enum class DeliveryStage { Sending, Hub, Mac, Waiting, Invoked, Unconfirmed }
enum class DeliveryIssue {
    AwaitingMac, AwaitingCodex, AgentOffline, BridgeOffline, CodexTimeout, DirectoryTimeout, Denied, Missing,
}
data class DeliveryReceipt(
    val stage: DeliveryStage,
    val issue: DeliveryIssue? = null,
    val ageSec: Long = 0,
    val invokedAt: Long? = null,
)

private fun deliveryIssue(health: JsonObject?, stage: DeliveryStage): DeliveryIssue {
    fun value(key: String) = health?.get(key)?.jsonPrimitive?.contentOrNull
    return when {
        value("agent") == "offline" -> DeliveryIssue.AgentOffline
        value("bridge") == "offline" -> DeliveryIssue.BridgeOffline
        value("workspace") == "denied" -> DeliveryIssue.Denied
        value("workspace") == "missing" -> DeliveryIssue.Missing
        value("workspace") == "timeout" -> DeliveryIssue.DirectoryTimeout
        value("codex") in setOf("timeout", "unavailable") -> DeliveryIssue.CodexTimeout
        stage == DeliveryStage.Mac -> DeliveryIssue.AwaitingCodex
        else -> DeliveryIssue.AwaitingMac
    }
}

/** A missing row, a stale snapshot or a timeout can never confirm invocation. */
internal fun parseReceipts(raw: String, requested: Collection<String>): Map<String, DeliveryReceipt>? {
    val root = Json.parseToJsonElement(raw).jsonObject
    if (root["ok"]?.jsonPrimitive?.booleanOrNull != true) return null
    val rows = root["messages"] as? JsonObject ?: return null
    return buildMap {
        for (id in requested) {
            val row = rows[id] as? JsonObject ?: continue
            val at = row["invokedAt"]?.jsonPrimitive?.longOrNull?.takeIf { it > 0 }
            val stage = when (row["stage"]?.jsonPrimitive?.contentOrNull) {
                "hub" -> DeliveryStage.Hub
                "mac" -> DeliveryStage.Mac
                "waiting" -> DeliveryStage.Waiting
                "invoked" -> if (at != null) DeliveryStage.Invoked else DeliveryStage.Unconfirmed
                else -> DeliveryStage.Unconfirmed
            }
            val age = row["ageSec"]?.jsonPrimitive?.longOrNull?.coerceAtLeast(0) ?: 0L
            val delayed = stage in setOf(DeliveryStage.Hub, DeliveryStage.Mac) && age >= 15 &&
                row["delayed"]?.jsonPrimitive?.booleanOrNull == true
            put(id, DeliveryReceipt(stage, if (delayed) deliveryIssue(root["health"] as? JsonObject, stage) else null,
                age, at.takeIf { stage == DeliveryStage.Invoked }))
        }
    }
}

/**
 * Per account. Persist only identifiers, time and whether we already notified.
 * There is deliberately no sender here. Only the native queue may drain input.
 */
class DeliveryTracker internal constructor(
    saved: Set<String>,
    private val persist: (Set<String>) -> Unit,
    private val read: suspend (String, Collection<String>) -> String,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private data class Key(val sid: String, val id: String)
    private class Entry(val since: Long, var alerted: Boolean = false)
    private data class Cached(val time: Long, val ids: List<String>, val rows: Map<String, DeliveryReceipt>)
    private val entries = linkedMapOf<Key, Entry>()
    private val cache = mutableMapOf<String, Cached>()
    private val locks = List(16) { Mutex() }

    init {
        for (line in saved) {
            val fields = line.split('|')
            if (fields.size != 4) continue
            val timestamp = fields[2].toLongOrNull() ?: continue
            if (now() - timestamp in 0..RETENTION)
                entries[Key(fields[0], fields[1])] = Entry(timestamp, fields[3] == "1")
        }
        if (entries.size != saved.size) save()
    }

    @Synchronized fun track(sid: String, id: String) {
        if (sid.isBlank() || id.isBlank() || '|' in id || '|' in sid) return
        val key = Key(sid, id)
        if (entries.containsKey(key)) return
        entries[key] = Entry(now())
        if (entries.size > 128) entries.minByOrNull { it.value.since }?.key?.let { entries.remove(it) }
        cache.remove(sid)
        save()
    }

    @Synchronized fun finish(sid: String, id: String) {
        if (entries.remove(Key(sid, id)) != null) {
            cache.remove(sid)
            save()
        }
    }

    @Synchronized fun claimAlert(sid: String, id: String): Boolean {
        val entry = entries[Key(sid, id)] ?: return false
        if (entry.alerted) return false
        entry.alerted = true
        save()
        return true
    }

    @Synchronized fun pending(sid: String) = entries.keys.filter { it.sid == sid }.map { it.id }
    @Synchronized fun sessions() = entries.keys.mapTo(mutableSetOf()) { it.sid }
    @Synchronized fun pendingSince(sid: String) = entries.filterKeys { it.sid == sid }.values.maxOfOrNull { it.since }

    private fun save() = persist(entries.mapTo(mutableSetOf()) { (key, entry) ->
        listOf(key.sid, key.id, entry.since.toString(), if (entry.alerted) "1" else "0").joinToString("|")
    })

    /** Chat and notification observers share a single bounded read per session. */
    internal suspend fun check(sid: String, requested: Collection<String> = pending(sid)): Map<String, DeliveryReceipt>? =
        locks[sid.hashCode() and 15].withLock {
            val ids = requested.distinct()
            if (ids.isEmpty()) return@withLock emptyMap()
            val snapshot = synchronized(this) {
                cache[sid]?.takeIf { it.ids == ids && now()-it.time in 0..750 }?.let { return@withLock it.rows }
                ids.associateWith { entries[Key(sid, it)] }
            }
            val result = mutableMapOf<String, DeliveryReceipt>()
            try {
                for (batch in ids.chunked(32)) {
                    result += parseReceipts(read(sid, batch), batch) ?: return@withLock null
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                return@withLock null
            }
            synchronized(this) {
                var changed = false
                for ((id, entry) in snapshot) {
                    val key = Key(sid, id)
                    if (entry !== entries[key]) {
                        result.remove(id)
                    } else if (entry != null && (result[id]?.invokedAt != null ||
                            (id !in result && now() - entry.since > 60_000))) {
                        entries.remove(key)
                        changed = true
                    }
                }
                if (changed) save()
                cache.entries.removeAll { now() - it.value.time > 1000 }
                cache[sid] = Cached(now(), ids, result)
            }
            result
        }

    private companion object { const val RETENTION = 7 * 86_400_000L }
}

package app.hapi.companion.feature.monitor

import app.hapi.protocol.wire.SyncEvent
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

internal fun JSONObject.rows(key: String): List<JSONObject> {
    val a = optJSONArray(key) ?: return emptyList()
    return List(a.length()) { a.getJSONObject(it) }
}

internal fun JSONObject.label(key: String) = if (isNull(key)) "" else optString(key)
internal fun JSONObject.report() = optJSONObject("report") ?: JSONObject()
internal fun JSONObject.latest() = report().optJSONObject("latest")
internal fun JSONObject.busy() = optString("state") in setOf("running", "tool", "permission", "question")
internal fun JSONObject.waiting() = optString("state") in setOf("permission", "question")
internal fun JSONObject.speeds(): List<Double> {
    val a = optJSONArray("samples") ?: return emptyList()
    return List(a.length()) { a.getDouble(it) }
}

internal data class Volume(val input: Long = 0, val cached: Long = 0, val output: Long = 0,
    val reasoning: Long = 0, val replies: Long = 0, val turns: Long = 0) {
    val total get() = input + output
    operator fun plus(b: Volume) = Volume(input+b.input, cached+b.cached, output+b.output,
        reasoning+b.reasoning, replies+b.replies, turns+b.turns)
}

internal class Usage(rows: List<JSONObject>, days: Int, now: Long) {
    val daily = linkedMapOf<String, Long>()
    val projects = mutableMapOf<String, Long>()
    val models = mutableMapOf<String, Long>()
    val sessions = mutableMapOf<String, Long>()
    var sum = Volume()
    val firstToken = mutableMapOf<Pair<String, String>, MutableList<Double>>()
    val comparison: List<Pair<String, Pair<List<Double>, List<Double>>>>

    init {
        val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { timeZone = TimeZone.getTimeZone("Asia/Shanghai") }
        for (i in days-1 downTo 0) daily[fmt.format(Date((now-i*86400L)*1000))] = 0
        val timings = mutableMapOf<String, MutableMap<String, MutableList<Double>>>()
        for (row in rows) {
            val report = row.report()
            for (entry in report.rows("days")) {
                val day = entry.getString("day")
                if (day !in daily) continue
                val a = entry.getJSONArray("counts")
                val v = Volume(a.getLong(0),a.getLong(1),a.getLong(2),a.getLong(3),a.getLong(4),entry.getLong("turns"))
                sum += v
                fun MutableMap<String, Long>.add(k: String) { this[k] = (this[k] ?: 0L) + v.total }
                daily.add(day)
                models.add(entry.label("model").ifBlank { "未知模型" })
                projects.add(row.label("project").ifBlank { "未分组" })
                sessions.add(row.getString("sid"))
            }
            val a = report.optJSONArray("timings") ?: continue
            for (i in 0 until a.length()) {
                val t = a.getJSONArray(i)
                if (now - t.getLong(0) !in 0..604800L) continue
                val key = t.getString(1) + " · " + effort(t.getString(2))
                val first = t.optDouble(5)
                if (first.isFinite() && first >= 0)
                    firstToken.getOrPut(key to t.getString(3)) { mutableListOf() }.add(first)
                timings.getOrPut(key) { mutableMapOf() }.getOrPut(t.getString(3)) { mutableListOf() }.add(t.getDouble(4))
            }
        }
        comparison = timings.mapNotNull { (model, byMode) ->
            val fast = byMode["fast"] ?: return@mapNotNull null
            val normal = byMode["standard"] ?: return@mapNotNull null
            model to (fast to normal)
        }.sortedByDescending { it.second.first.size + it.second.second.size }
    }
}

internal fun effort(s: String) = when (s) {
    "xhigh" -> "极高"
    "high" -> "高"
    "medium" -> "中"
    "low" -> "低"
    else -> s
}

internal fun median(data: List<Double>): Double {
    val sorted = data.sorted()
    return (sorted[(data.size-1)/2] + sorted[data.size/2])/2
}

// Only retain timestamps and identifiers for the latest observed SSE frames, never their text.
internal class DeliveryMeter {
    private val received = linkedMapOf<String, Pair<Long, Long>>()
    @Synchronized fun observe(event: SyncEvent, now: Long = System.currentTimeMillis()) {
        if (event !is SyncEvent.MessageReceived) return
        val envelope = event.message.content as? JsonObject ?: return
        val content = envelope["content"] as? JsonObject ?: return
        val data = content["data"] as? JsonObject ?: return
        if ((data["type"] as? JsonPrimitive)?.content != "message" ||
            (data["live"] as? JsonPrimitive)?.content != "true") return
        val lag = now - event.message.createdAt
        if (lag !in 0L..30_000L) return
        received[event.sessionId] = now to lag
        if (received.size > 64) received.remove(received.keys.first())
    }
    @Synchronized fun lag(sid: String, now: Long): Long? =
        received[sid]?.takeIf { now-it.first in 0L..120_000L }?.second
}

// One observation per hour. A new billing window or a replenishment invalidates the slope.
internal fun weeklyHistory(raw: String?, now: Long, reset: Long, free: Double): Pair<String, Double?> {
    val history = raw?.let { runCatching { JSONObject(it) }.getOrNull() }
    val points = history?.takeIf { it.optLong("reset") == reset }?.rows("samples").orEmpty()
        .filter { now-it.optLong("t") in 0L..259200L }.toMutableList()
    if (points.lastOrNull()?.optDouble("v")?.let { free > it } == true) points.clear()
    if (points.isEmpty() || now-points.last().optLong("t") >= 3600)
        points.add(JSONObject().put("t", now).put("v", free))
    val elapsed = now-points.first().optLong("t")
    val forecast = if (elapsed >= 86400 && points.size >= 3 && reset > now)
        (free-(points.first().optDouble("v")-free)*(reset-now)/elapsed).coerceIn(0.0, 100.0)
    else null
    return JSONObject().put("reset", reset).put("samples", org.json.JSONArray(points)).toString() to forecast
}

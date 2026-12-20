package app.hapi.companion.feature.home

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import org.json.JSONObject

/** Reconcile an already open chat with the same native thread, also after a lost reply. */
internal suspend fun followMacBinding(
    tid: String, old: String, status: suspend () -> String, repair: suspend () -> String,
): String? {
    var sent = false
    repeat(22) { attempt ->
        if (attempt > 0) delay(2000)
        try {
            val index = JSONObject(status())
            if (!index.optBoolean("online")) return@repeat
            val rows = index.getJSONArray("threads")
            val row = (0 until rows.length()).map { rows.getJSONObject(it) }
                .singleOrNull { it.optString("id") == tid } ?: return null
            val sid = row.optString("sid")
            if (sid.isBlank()) return null
            if (sid != old && row.optBoolean("active")) return sid
            if (!sent && sid == old && !row.optBoolean("active") && row.optBoolean("frozen")) {
                sent = true
                val response = JSONObject(repair())
                if (response.optBoolean("ok")) {
                    return response.optString("sid").takeIf { it.isNotBlank() && it != old }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // A slow Mac may have completed the request after the HTTP response timed out.
        }
    }
    return null
}

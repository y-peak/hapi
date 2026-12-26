package app.hapi.companion.feature.remote

import kotlin.math.roundToInt

internal data class VideoStats(val fps: Int? = null, val rttMs: Int? = null, val decodeMs: Long? = null)

/** WebRTC reports cumulative presented frames. The relay calls us once per draw.
 * Neither input packet counts nor the long-poll duration measure playback quality. */
internal class FrameMeter {
    private var source = ""
    private var anchor = 0L
    private var initial = 0L
    private var previous = 0L
    private var last = 0L
    private var rate: Int? = null
    private var draws = 0L

    fun clear() {
        source = ""
        rate = null
        draws = 0
    }

    fun presented(route: String, now: Long, count: Long, rttMs: Int?): VideoStats =
        VideoStats(fps = sample(route, now, count), rttMs = rttMs?.takeIf { it in 0..60_000 })

    fun relayed(now: Long, decodeMs: Long): VideoStats =
        VideoStats(fps = sample("hub", now, ++draws), decodeMs = decodeMs.takeIf { it in 0..2_500 })

    private fun sample(route: String, now: Long, count: Long): Int? {
        if (count < 1) {
            clear()
            return null
        }
        if (source != route || now - last !in 0..2_500L || count < previous) {
            rate = null
            source = route
            anchor = now
            initial = count
        } else if (now - anchor >= 1_000L) {
            rate = ((count - initial) * 1_000.0 / (now - anchor)).roundToInt().takeIf { it in 0..240 }
            anchor = now
            initial = count
        }
        last = now
        previous = count
        return rate
    }
}

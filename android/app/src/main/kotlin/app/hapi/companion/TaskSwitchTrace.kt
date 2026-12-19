package app.hapi.companion

import android.content.Intent
import android.os.Build
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** History restores the existing screen, never a previous share, bind or alert. */
internal fun shouldRouteLaunch(flags: Int, restored: Boolean) =
    !restored && flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0

/** In-process only. No intent extras, URLs, ids, or chat data. Main thread only. */
internal object TaskSwitchTrace {
    private val events = ArrayDeque<String>()
    private val time = SimpleDateFormat("HH:mm:ss.SSS", Locale.ROOT)

    fun record(event: String) {
        if (events.size >= 18) events.removeFirst()
        events.addLast(time.format(Date()) + "   " + event)
    }

    fun snapshot(): String = "${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE}\n" +
        events.joinToString("\n")
}

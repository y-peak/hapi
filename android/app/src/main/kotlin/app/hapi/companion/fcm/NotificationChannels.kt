package app.hapi.companion.fcm

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import app.hapi.companion.R
import app.hapi.data.push.PushPayload

/**
 * The app's notification channels, created idempotently on app start
 * (`HapiApp.onCreate`) so they exist before the first FCM message — channel
 * routing itself lives in [PushPayload.channelId]:
 *
 *  - `permission_requests` — HIGH: an agent is blocked on the operator; the
 *    heads-up + sound interruption is the point.
 *  - `input_requests` — HIGH: an agent needs an answer, not tool approval.
 *  - `model_errors` — HIGH: the agent hit a model-side failure (rate limit,
 *    quota, crash); same urgency as a blocked permission, event-tagged so
 *    distinct errors do not overwrite each other.
 *  - `ready` — DEFAULT: the agent finished and is waiting for input.
 *  - [PushPayload.CHANNEL_OTHER] — DEFAULT: the bucket for unknown types /
 *    contract versions (never heads-up for those).
 *
 * minSdk is 26, so the channel APIs are unconditionally available. Importance
 * is only a creation-time default — operators can retune per channel in
 * system settings, which is exactly why these are separate channels.
 */
object NotificationChannels {

    const val TASK_DONE = "peak_task_done_v1"
    const val UPDATES = "peak_updates_v1"
    private const val LEGACY_SYNC = "peak_task_sync_v1"
    const val TASK_SYNC = "peak_task_sync_v2"

    // Android keeps channel importance across upgrades. Respect explicit choices on v1.
    fun progressChannel(manager: NotificationManager): String {
        val old = manager.getNotificationChannel(LEGACY_SYNC) ?: return TASK_SYNC
        return if (old.importance != NotificationManager.IMPORTANCE_LOW ||
            (android.os.Build.VERSION.SDK_INT >= 29 && old.hasUserSetImportance())
        ) LEGACY_SYNC else TASK_SYNC
    }

    fun ensureCreated(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        manager.createNotificationChannels(
            listOf(
                NotificationChannel(UPDATES, "应用更新", NotificationManager.IMPORTANCE_LOW)
                    .apply { setSound(null, null) },
                NotificationChannel(TASK_DONE, context.getString(R.string.peak_task_done),
                    NotificationManager.IMPORTANCE_HIGH).apply { enableVibration(true) },
                NotificationChannel(TASK_SYNC, context.getString(R.string.peak_task_progress),
                    NotificationManager.IMPORTANCE_DEFAULT).apply {
                    setSound(null, null)
                    enableVibration(false)
                    setShowBadge(false)
                },
                NotificationChannel(
                    PushPayload.CHANNEL_PERMISSION_REQUESTS,
                    context.getString(R.string.channel_permission_requests),
                    NotificationManager.IMPORTANCE_HIGH,
                ).apply {
                    description = context.getString(R.string.channel_permission_requests_desc)
                },
                NotificationChannel(
                    PushPayload.CHANNEL_INPUT_REQUESTS,
                    context.getString(R.string.channel_input_requests),
                    NotificationManager.IMPORTANCE_HIGH,
                ).apply {
                    description = context.getString(R.string.channel_input_requests_desc)
                },
                NotificationChannel(
                    PushPayload.CHANNEL_MODEL_ERROR,
                    context.getString(R.string.channel_model_errors),
                    NotificationManager.IMPORTANCE_HIGH,
                ).apply {
                    description = context.getString(R.string.channel_model_errors_desc)
                },
                NotificationChannel(
                    PushPayload.CHANNEL_READY,
                    context.getString(R.string.channel_ready),
                    NotificationManager.IMPORTANCE_DEFAULT,
                ).apply {
                    description = context.getString(R.string.channel_ready_desc)
                },
                NotificationChannel(
                    PushPayload.CHANNEL_OTHER,
                    context.getString(R.string.channel_other),
                    NotificationManager.IMPORTANCE_DEFAULT,
                ).apply {
                    description = context.getString(R.string.channel_other_desc)
                },
            )
        )
    }
}

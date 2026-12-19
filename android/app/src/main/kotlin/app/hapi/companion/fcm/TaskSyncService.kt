package app.hapi.companion.fcm

import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import app.hapi.companion.HapiApp
import app.hapi.companion.R
import app.hapi.companion.di.HubGraph
import app.hapi.companion.push.PushBinding
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import org.json.JSONObject

/** Self-hosted builds without FCM. Only sync state for work seen while visible. */
class TaskSyncService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var polling: Job? = null
    private var owner: HubGraph? = null
    private var tasks = TaskTracker()
    private val graph get() = (application as HapiApp).appGraph
    private fun now() = SystemClock.elapsedRealtime() / 1000

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            startForeground(719, NotificationCompat.Builder(this, NotificationChannels.TASK_SYNC)
                .setSmallIcon(R.drawable.ic_stat_hapi)
                .setContentTitle(getString(R.string.peak_task_sync))
                .setOngoing(true).setSilent(true).build())
        } catch (_: RuntimeException) {
            stopSelf()
            return START_NOT_STICKY
        }
        val hub = graph.activeHubGraph.value
        if (hub == null || intent == null || intent.getStringExtra("hub") != hub.hubUrl || !enabled(this)) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (owner !== hub) {
            polling?.cancel()
            owner = hub
            tasks = TaskTracker()
        }
        tasks.watch(intent.getStringArrayExtra("ids").orEmpty().toList(), intent.getLongExtra("since", now()))
        if (polling?.isActive != true) polling = scope.launch { monitor(hub) }
        return START_NOT_STICKY
    }

    private suspend fun monitor(hub: HubGraph) {
        var retry = 0
        while (graph.activeHubGraph.value === hub && enabled(this) && tasks.ids.isNotEmpty()) {
            try {
                for (ids in tasks.ids.chunked(16)) {
                    val response = JSONObject(hub.session.api.peakTasks(ids))
                    currentCoroutineContext().ensureActive()
                    if (graph.activeHubGraph.value !== hub) return stopSelf()
                    check(response.getBoolean("ok"))
                    val rows = response.getJSONObject("states")
                    for (id in ids) {
                        val row = rows.optJSONObject(id)
                        if (row == null) {
                            tasks.missing(id, now())
                            continue
                        }
                        if (row.isNull("id")) continue
                        val turn = row.getString("id")
                        val age = if (row.isNull("completedAt")) null else
                            response.getLong("now") - row.getLong("completedAt")
                        if (tasks.sample(id, turn, row.getString("status"), age, now())) {
                            val prefs = getSharedPreferences("peak-task-alerts", MODE_PRIVATE)
                            if (prefs.getString(id, null) != turn) {
                                PushNotifications.taskComplete(this, id)
                                prefs.edit().putString(id, turn).apply()
                            }
                        }
                    }
                }
                retry = 0
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (++retry >= 10) break
            }
            tasks.expire(now())
            if (tasks.ids.isNotEmpty()) delay(if (retry == 0) 3500L else 10_000L)
        }
        stopSelf()
    }

    override fun onTimeout(startId: Int, fgsType: Int) { stopSelf() }
    override fun onDestroy() {
        scope.cancel()
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    companion object {
        private fun enabled(context: Context): Boolean {
            val manager = context.getSystemService(NotificationManager::class.java) ?: return false
            return manager.areNotificationsEnabled() &&
                manager.getNotificationChannel(NotificationChannels.TASK_DONE)?.importance != NotificationManager.IMPORTANCE_NONE
        }

        fun watch(context: Context, hub: HubGraph, ids: Set<String>) {
            val app = context.applicationContext as? HapiApp ?: return
            try {
                if (!app.appGraph.foreground || app.appGraph.activeHubGraph.value !== hub ||
                    PushBinding.isAvailable(app) || !enabled(app) || ids.isEmpty()) return
                ContextCompat.startForegroundService(app, Intent(app, TaskSyncService::class.java)
                    .putExtra("hub", hub.hubUrl).putExtra("ids", ids.toTypedArray())
                    .putExtra("since", SystemClock.elapsedRealtime() / 1000))
            } catch (_: RuntimeException) {
                // A racing background transition may deny the start. Never block a send.
            }
        }
    }
}

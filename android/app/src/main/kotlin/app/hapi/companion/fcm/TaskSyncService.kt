package app.hapi.companion.fcm

import androidx.core.content.edit
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import androidx.core.content.ContextCompat
import app.hapi.companion.HapiApp
import app.hapi.companion.R
import app.hapi.companion.feature.sessions.needsApproval
import app.hapi.companion.feature.sessions.currentQuestions
import app.hapi.protocol.wire.SessionSummary
import app.hapi.data.push.PushPayload
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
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

internal enum class SyncStatus(val label: Int) {
    Approval(R.string.peak_task_approval), Reply(R.string.peak_task_reply),
    Delayed(R.string.peak_delivery_alert), Waiting(R.string.peak_delivery_waiting),
    Running(R.string.peak_task_running), Checking(R.string.peak_task_checking),
    Reconnecting(R.string.peak_task_reconnecting), Done(R.string.peak_task_completed_label)
}

internal data class SyncLine(val id: String, val title: String, val status: SyncStatus)

internal fun syncLine(id: String, row: SessionSummary?, confirmed: Set<String>, running: Boolean): SyncLine {
    val status = when {
        row?.needsApproval == true -> SyncStatus.Approval
        row?.active == true && row.pendingRequests.any { it.id in confirmed } -> SyncStatus.Reply
        running -> SyncStatus.Running
        else -> SyncStatus.Checking
    }
    val title = row?.metadata?.name.orEmpty().lineSequence().first().trim().take(100)
    return SyncLine(id, title, status)
}

/** Self-hosted builds without FCM. Only sync state for work seen while visible. */
class TaskSyncService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var polling: Job? = null
    private var owner: HubGraph? = null
    private var tasks = TaskTracker()
    private val alerts = ApprovalAlerts()
    private val questions = QuestionAlerts()
    private fun cancelQuestion(id: String) = PushNotifications.cancel(this, "question-$id")
    private val graph get() = (application as HapiApp).appGraph
    private fun now() = SystemClock.elapsedRealtime() / 1000

    private var shown = emptyList<SyncLine>()
    private val lastSubmission = mutableMapOf<String, Long>()

    private fun showTasks(hub: HubGraph, states: Map<String, SyncLine>, reconnecting: Boolean = false) {
        val ids = tasks.ids
        if (ids.isEmpty() || graph.activeHubGraph.value !== hub) return
        val lines = ids.map { id ->
            val line = states[id] ?: run {
                val row = hub.sessionStore.sessions.value.firstOrNull { it.id == id }
                syncLine(id, row, emptySet(), row?.thinking == true)
            }
            if (reconnecting && line.status in setOf(SyncStatus.Checking, SyncStatus.Running)) {
                line.copy(status = SyncStatus.Reconnecting)
            } else line
        }
        if (lines == shown) return
        val notification = PushNotifications.taskSync(this, lines)
        if (shown.isEmpty()) startForeground(PROGRESS_ID, notification)
        else getSystemService(NotificationManager::class.java)?.notify(PROGRESS_ID, notification)
        shown = lines
    }

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val hub = graph.activeHubGraph.value
        if (hub == null || intent == null || intent.getStringExtra("hub") != hub.hubUrl || !enabled(this)) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (owner !== hub) {
            polling?.cancel()
            clearAlerts()
            lastSubmission.clear()
            owner = hub
            tasks = TaskTracker()
            shown = emptyList()
        }
        val ids = intent.getStringArrayExtra("ids").orEmpty().toList()
        tasks.watch(ids, intent.getLongExtra("since", now()))
        for (id in ids) {
            val since = hub.deliveries.pendingSince(id) ?: continue
            if (lastSubmission.put(id, since) != since) tasks.pending(id, now())
        }
        try {
            showTasks(hub, shown.associateBy { it.id })
        } catch (_: RuntimeException) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (polling?.isActive != true) polling = scope.launch { monitor(hub) }
        return START_NOT_STICKY
    }

    private suspend fun monitor(hub: HubGraph) {
        var retry = 0
        while (graph.activeHubGraph.value === hub && enabled(this) && tasks.ids.isNotEmpty()) {
            val fresh = syncApprovals(hub)
            val summaries = fresh ?: hub.sessionStore.sessions.value.associateBy { it.id }
            val states = mutableMapOf<String, SyncLine>()
            var incomplete = false
            try {
                for (ids in tasks.ids.chunked(16)) {
                    val inspectQuestions = ids.any { id ->
                        summaries[id]?.pendingRequests?.any {
                            app.hapi.companion.feature.sessions.isAsyncQuestion(it.id)
                        } == true
                    }
                    val api = hub.session.api
                    // The Hub may know about a stalled input even when native status times out.
                    // Check pending IDs independently, without serializing one timeout per chat.
                    val (response, checked) = coroutineScope {
                        val turns = async {
                            try {
                                withTimeoutOrNull(6_000) {
                                    JSONObject(if (inspectQuestions) api.peakQuestions(ids) else api.peakTasks(ids))
                                }
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (_: Exception) {
                                null
                            }
                        }
                        val pending = ids.filter { hub.deliveries.pending(it).isNotEmpty() }
                        val checks = pending.chunked(3).flatMap { batch ->
                            batch.map { id -> async { id to withTimeoutOrNull(4_500) { hub.deliveries.check(id) } } }
                                .map { it.await() }
                        }.toMap()
                        (turns.await() ?: JSONObject()) to checks
                    }
                    currentCoroutineContext().ensureActive()
                    if (graph.activeHubGraph.value !== hub) return stopSelf()
                    val offline = response.optBoolean("offline")
                    val valid = response.optBoolean("ok") && response.optJSONObject("states") != null
                    if (!offline && !valid) incomplete = true
                    val rows = if (valid) response.getJSONObject("states") else JSONObject()
                    for (id in ids) {
                        val row = rows.optJSONObject(id)
                        // A failed fetch is unknown. A completed / missing turn is definitive.
                        val confirmed = currentQuestions(row)
                        val summary = summaries[id]
                        val running = row?.optString("status") == "inProgress"
                        val line = syncLine(id, summary, confirmed, running)
                        val receipts = checked[id]
                        val pending = hub.deliveries.pending(id)
                        val delayed = pending.filter { receipts?.get(it)?.issue != null }
                        val priority = line.status == SyncStatus.Approval || line.status == SyncStatus.Reply
                        states[id] = when {
                            priority -> line
                            delayed.isNotEmpty() -> line.copy(status = SyncStatus.Delayed)
                            running && pending.any { receipts?.get(it)?.stage ==
                                app.hapi.companion.feature.chat.DeliveryStage.Waiting } -> line.copy(status = SyncStatus.Waiting)
                            row == null -> line.copy(status = SyncStatus.Checking)
                            else -> line
                        }
                        if (!graph.foreground && !priority && delayed.count { hub.deliveries.claimAlert(id, it) } > 0) {
                            PushNotifications.deliveryDelayed(this, id, summary?.metadata?.name)
                        } else if (pending.isEmpty() && lastSubmission.remove(id) != null) {
                            PushNotifications.cancel(this, "delivery-$id")
                        }
                        if (!valid && !offline) continue
                        if (fresh != null || confirmed.isEmpty()) {
                            questions.update(id, fresh?.get(id), confirmed, graph.foreground,
                                { PushNotifications.question(this, it, summary?.metadata?.name) }, ::cancelQuestion)
                        }
                        if (row == null) {
                            tasks.missing(id, now())
                            continue
                        }
                        if (row.isNull("id")) continue
                        val turn = row.getString("id")
                        val age = if (row.isNull("completedAt")) null else
                            response.getLong("now") - row.getLong("completedAt")
                        val startedAge = if (row.isNull("startedAt")) null else
                            response.getLong("now") - row.getLong("startedAt")
                        if (tasks.sample(id, turn, row.getString("status"), age, now(),
                                awaitingDelivery = pending.isNotEmpty(), startedAge = startedAge)) {
                            val prefs = getSharedPreferences("peak-task-alerts", MODE_PRIVATE)
                            if (prefs.getString(id, null) != turn) {
                                PushNotifications.taskComplete(this, id, summary?.metadata?.name)
                                prefs.edit { putString(id, turn) }
                            }
                        }
                    }
                }
                retry = if (incomplete) retry + 1 else 0
                if (retry >= 10) break
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                if (++retry >= 10) break
            }
            tasks.expire(now())
            questions.retain(tasks.ids.toSet(), ::cancelQuestion)
            try {
                showTasks(hub, states, reconnecting = retry != 0)
            } catch (_: RuntimeException) {
                break
            }
            if (tasks.ids.isNotEmpty()) delay(if (retry == 0) 3500L else 10_000L)
        }
        stopSelf()
    }

    private fun clearAlerts() {
        questions.retain(emptySet(), ::cancelQuestion)
        alerts.update(emptyList(), emptySet(), true, {}, { PushNotifications.cancel(this, "approval-$it") })
    }

    // The native turn may still be running while a command awaits approval.
    // Only the Hub knows the live permission IDs. Never infer them from thinking.
    private suspend fun syncApprovals(hub: HubGraph): Map<String, SessionSummary>? {
        if (graph.foreground && alerts.empty && questions.empty) return null
        val rows = try {
            withTimeoutOrNull(3000) { hub.session.api.getSessions().sessions } ?: return null
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return null // A failed summary fetch must not block completion tracking.
        }
        if (graph.activeHubGraph.value !== hub) return null
        val byId = rows.associateBy { it.id }
        alerts.update(rows, tasks.ids.toSet(), graph.foreground,
            { PushNotifications.approval(this, it, byId[it]?.metadata?.name) },
            { PushNotifications.cancel(this, "approval-$it") })
        return byId
    }

    override fun onTimeout(startId: Int, fgsType: Int) { stopSelf() }
    override fun onDestroy() {
        scope.cancel()
        clearAlerts()
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    companion object {
        private const val PROGRESS_ID = 719

        internal fun enabled(context: Context): Boolean {
            val manager = context.getSystemService(NotificationManager::class.java) ?: return false
            return manager.areNotificationsEnabled() &&
                listOf(NotificationChannels.TASK_DONE, PushPayload.CHANNEL_PERMISSION_REQUESTS).any {
                    manager.getNotificationChannel(it)?.importance != NotificationManager.IMPORTANCE_NONE
                }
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

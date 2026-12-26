package app.hapi.companion.fcm

import app.hapi.data.push.PushPayload
import app.hapi.protocol.wire.SessionSummary
import app.hapi.protocol.wire.PendingRequest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import app.hapi.companion.MainActivity
import app.hapi.companion.R
import app.hapi.companion.shouldRouteLaunch
import kotlin.test.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class TaskNotificationTest {
    @Test fun progressIsNormalButQuietAndDoesNotForceSilentGrouping() {
        val app = RuntimeEnvironment.getApplication()
        NotificationChannels.ensureCreated(app)
        val progress = PushNotifications.taskSync(app)
        val channel = app.getSystemService(NotificationManager::class.java)!!.getNotificationChannel(progress.channelId)
        assertEquals(NotificationManager.IMPORTANCE_DEFAULT, channel.importance)
        assertFalse(channel.shouldVibrate())
        assertNull(channel.sound)
        assertNull(progress.group)
        assertTrue(progress.flags and Notification.FLAG_ONLY_ALERT_ONCE != 0)
    }

    @Test fun upgradeHonorsDisabledProgressChannel() {
        val app = RuntimeEnvironment.getApplication()
        val manager = app.getSystemService(NotificationManager::class.java)!!
        val legacy = "peak_task_sync_v1"
        manager.createNotificationChannel(android.app.NotificationChannel(legacy, "Old", NotificationManager.IMPORTANCE_NONE))
        NotificationChannels.ensureCreated(app)
        assertEquals(legacy, PushNotifications.taskSync(app).channelId)
    }

    @Test fun delayedReceiptDoesNotReplaceCompletionAndOpeningOnlyClearsThisConversation() {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        NotificationChannels.ensureCreated(app)
        val manager = app.getSystemService(NotificationManager::class.java)!!
        PushNotifications.deliveryDelayed(app, "a", "Private")
        PushNotifications.deliveryDelayed(app, "a", "Private")
        PushNotifications.taskComplete(app, "b", "Other")
        assertEquals(setOf("delivery-a", "task-b"), manager.activeNotifications.map { it.tag }.toSet())
        PushNotifications.taskOpened(app, "a")
        assertEquals(listOf("task-b"), manager.activeNotifications.map { it.tag })
        manager.cancelAll()
    }

    @Test fun resultsSurviveProgressRemovalUntilTheirOwnChatOpens() {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        NotificationChannels.ensureCreated(app)
        val manager = app.getSystemService(NotificationManager::class.java)!!
        manager.notify(719, PushNotifications.taskSync(app))
        PushNotifications.taskComplete(app, "a")
        PushNotifications.taskComplete(app, "b")
        manager.cancel(719)
        assertEquals(setOf("task-a", "task-b"), manager.activeNotifications.map { it.tag }.toSet())
        manager.activeNotifications.forEach {
            assertEquals(0L, it.notification.timeoutAfter)
            assertTrue(it.isClearable)
            assertEquals(0, it.notification.flags and Notification.FLAG_AUTO_CANCEL)
        }
        PushNotifications.taskOpened(app, "a")
        assertEquals("task-b", manager.activeNotifications.single().tag)
        manager.cancelAll()
        assertTrue(manager.activeNotifications.isEmpty())
    }

    @Test fun ongoingShowsOnlyTheSessionNameAndOpensTheRightConversation() {
        val app = RuntimeEnvironment.getApplication()
        NotificationChannels.ensureCreated(app)
        val line = SyncLine("s", "小说策划与正文创作", SyncStatus.Running)
        val n = PushNotifications.taskSync(app, listOf(line))
        assertEquals(line.title, n.extras.getString(Notification.EXTRA_TITLE))
        assertEquals(app.getString(SyncStatus.Running.label), n.extras.getString(Notification.EXTRA_TEXT))
        assertEquals("s", shadowOf(n.contentIntent).savedIntent.getStringExtra(PushNotifications.EXTRA_SESSION_ID))
        assertEquals(Notification.VISIBILITY_PRIVATE, n.visibility)
        assertFalse(n.publicVersion.extras.toString().contains(line.title))
        val multi = PushNotifications.taskSync(app, listOf(line, SyncLine("b", "项目", SyncStatus.Approval)))
        assertEquals(2, multi.extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)!!.size)
        assertFalse(shadowOf(multi.contentIntent).savedIntent.hasExtra(PushNotifications.EXTRA_SESSION_ID))
    }

    @Test fun compactCardUsesWavesOnlyForRunningTasks() {
        val app = RuntimeEnvironment.getApplication()
        for (state in SyncStatus.entries) {
            val card = TaskCards.single(app, SyncLine("test", "小说策划与正文创作", state))
                .apply(app, android.widget.FrameLayout(app))
            assertEquals("小说策划与正文创作", card.findViewById<android.widget.TextView>(R.id.task_title).text.toString())
            assertEquals(app.getString(state.label), card.findViewById<android.widget.TextView>(R.id.task_state).text.toString())
            val wave = card.findViewById<android.widget.ViewFlipper>(R.id.task_wave)
            if (state == SyncStatus.Running) assertTrue(assertNotNull(wave).childCount >= 4)
            else assertNull(wave)
        }
    }

    @Test fun expandedRowsOpenTheirOwnSessionAndPutRequestsFirst() {
        val app = RuntimeEnvironment.getApplication()
        val lines = listOf(SyncLine("a", "写作", SyncStatus.Running),
            SyncLine("b", "产品", SyncStatus.Reply), SyncLine("c", "开发", SyncStatus.Approval))
        val view = TaskCards.expanded(app, lines) { id ->
            android.app.PendingIntent.getActivity(app, id.first().code, Intent(app, MainActivity::class.java)
                .putExtra("test", id), android.app.PendingIntent.FLAG_IMMUTABLE)
        }.apply(app, android.widget.FrameLayout(app))
        val rows = view.findViewById<android.widget.LinearLayout>(R.id.task_rows)
        assertEquals(3, rows.childCount)
        assertEquals(listOf("开发", "产品", "写作"), (0..2).map {
            val row = rows.getChildAt(it)
            assertTrue(row.isClickable)
            row.findViewById<android.widget.TextView>(R.id.task_title).text.toString()
        })
    }

    @Test fun singleNotificationHasAnExpandedLinkAndNoTitleInPublicVersion() {
        val app = RuntimeEnvironment.getApplication()
        NotificationChannels.ensureCreated(app)
        val line = SyncLine("sample", "仅在私密视图展示", SyncStatus.Reply)
        val n = PushNotifications.taskSync(app, listOf(line))
        val builder = Notification.Builder.recoverBuilder(app, n)
        val content = builder.createBigContentView().apply(app, android.widget.FrameLayout(app))
        val action = content.findViewById<android.widget.TextView>(R.id.task_action)
        assertEquals(app.getString(R.string.peak_task_answer), action.text.toString())
        assertTrue(action.isClickable)
        assertFalse(n.publicVersion.extras.toString().contains(line.title))
    }

    @Test fun onlyConfirmedQuestionsChangeTheOngoingLabel() {
        val q = "codex-async-question:current"
        val row = SessionSummary(id = "s", active = true, thinking = true,
            pendingRequests = listOf(PendingRequest(q, "input", "tool", 1)))
        assertEquals(SyncStatus.Running, syncLine("s", row, emptySet(), true).status)
        assertEquals(SyncStatus.Reply, syncLine("s", row, setOf(q), true).status)
        assertEquals(SyncStatus.Checking, syncLine("s", null, emptySet(), false).status)
        assertEquals(SyncStatus.Approval, syncLine("s", row.copy(
            pendingRequests = listOf(PendingRequest("a", "permission", "tool", 1))), emptySet(), true).status)
    }

    @Test fun ongoingSyncTapOpensTheAppWithoutRoutingToASession() {
        val app = RuntimeEnvironment.getApplication()
        NotificationChannels.ensureCreated(app)
        val notification = PushNotifications.taskSync(app)
        assertEquals(NotificationChannels.TASK_SYNC, notification.channelId)
        assertTrue(notification.flags and Notification.FLAG_ONGOING_EVENT != 0)
        val tap = assertNotNull(notification.contentIntent, "Sync notification has no tap action")
        assertTrue(tap.isActivity)
        assertTrue(tap.isImmutable)
        repeat(2) {
            tap.send()
            val launch = assertNotNull(shadowOf(app).nextStartedActivity)
            assertEquals(MainActivity::class.java.name, launch.component?.className)
            assertEquals(Intent.ACTION_MAIN, launch.action)
            assertTrue(launch.hasCategory(Intent.CATEGORY_LAUNCHER))
            assertTrue(launch.flags and Intent.FLAG_ACTIVITY_NEW_TASK != 0)
            assertFalse(launch.hasExtra(PushNotifications.EXTRA_SESSION_ID))
            assertNull(launch.data)
        }
    }

    @Test fun privateSessionTargetAndSeparateSilentSyncChannel() {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        NotificationChannels.ensureCreated(app)
        val manager = app.getSystemService(NotificationManager::class.java)!!
        assertEquals(NotificationManager.IMPORTANCE_HIGH, manager.getNotificationChannel(NotificationChannels.TASK_DONE).importance)
        assertNull(manager.getNotificationChannel(NotificationChannels.TASK_SYNC).sound)
        PushNotifications.taskComplete(app, "private-session")
        val n = manager.activeNotifications.single().notification
        assertEquals(NotificationChannels.TASK_DONE, n.channelId)
        assertFalse(n.extras.getString(Notification.EXTRA_TITLE).orEmpty().contains("private-session"))
        assertFalse(n.extras.getString(Notification.EXTRA_TEXT).orEmpty().contains("private-session"))
        val intent = shadowOf(n.contentIntent).savedIntent
        assertEquals(MainActivity::class.java.name, intent.component?.className)
        assertEquals(PushNotifications.ACTION_OPEN_SESSION, intent.action)
        assertEquals("private-session", intent.getStringExtra(PushNotifications.EXTRA_SESSION_ID))
        assertTrue(shouldRouteLaunch(intent.flags, false))
        assertFalse(shouldRouteLaunch(intent.flags or Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY, false))
        assertFalse(shouldRouteLaunch(intent.flags, true))
    }

    @Test fun approvalOpensChatPrivatelyWithoutGrantingAndCanBeCleared() {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        NotificationChannels.ensureCreated(app)
        val manager = app.getSystemService(NotificationManager::class.java)!!
        PushNotifications.approval(app, "private-session")
        val n = manager.activeNotifications.single().notification
        assertEquals(PushPayload.CHANNEL_PERMISSION_REQUESTS, n.channelId)
        assertEquals(Notification.VISIBILITY_PRIVATE, n.visibility)
        assertTrue(n.actions.isNullOrEmpty())
        assertEquals("private-session", shadowOf(n.contentIntent).savedIntent.getStringExtra(PushNotifications.EXTRA_SESSION_ID))
        PushNotifications.cancel(app, "approval-private-session")
        assertTrue(manager.activeNotifications.isEmpty())
    }

    @Test fun oldQuestionsCannotStartSyncOnResume() = kotlinx.coroutines.runBlocking {
        val q = "codex-async-question:pending"
        fun row(id: String) = SessionSummary(id = id, active = true, thinking = false,
            pendingRequests = listOf(PendingRequest(q, "input", "tool", 1)))
        val plan = taskWatchPlan(listOf(row("done"), row("old"), row("live"), row("inactive").copy(active = false)))
        assertTrue(plan.immediate.isEmpty())
        val live = plan.confirmedQuestions { ids ->
            assertEquals(setOf("done", "old", "live"), ids.toSet())
            """{"ok":true,"states":{
              "done":{"id":"1","status":"completed","questionIds":["$q"]},
              "old":{"id":"2","status":"inProgress","questionIds":["codex-async-question:other"]},
              "live":{"id":"3","status":"inProgress","questionIds":["$q"]}}}"""
        }
        assertEquals(setOf("live"), live)
        assertTrue(plan.confirmedQuestions { """{"ok":true,"states":{}}""" }.isEmpty())
    }

    @Test fun workAndApprovalsDoNotWaitForQuestionLookup() = kotlinx.coroutines.runBlocking {
        val busy = SessionSummary(id = "busy", active = true, thinking = true)
        val approval = busy.copy(id = "approval", thinking = false,
            pendingRequests = listOf(PendingRequest("allow", "permission", "tool", 1)))
        val plan = taskWatchPlan(listOf(busy, approval, busy.copy(id = "idle", thinking = false)))
        assertEquals(setOf("busy", "approval"), plan.immediate)
        assertTrue(plan.confirmedQuestions { error("Unexpected lookup") }.isEmpty())
    }

    @Test fun questionsNeedBothTheCurrentTurnAndAPendingHubRequest() {
        val alerts = QuestionAlerts()
        val events = mutableListOf<String>()
        val q = "codex-async-question:live"
        val row = SessionSummary(id = "chat", active = true,
            pendingRequests = listOf(PendingRequest(q, "input", "tool", 1)))
        fun sample(pending: SessionSummary?, confirmed: Set<String>, foreground: Boolean = false) {
            alerts.update("chat", pending, confirmed, foreground,
                { events.add("show $it") }, { events.add("clear $it") })
        }
        sample(row, setOf("codex-async-question:old"))
        sample(row.copy(active = false), setOf(q))
        sample(row, setOf(q), true)
        sample(null, setOf(q))
        assertTrue(events.isEmpty())
        repeat(2) { sample(row, setOf(q)) }
        sample(row, emptySet())
        sample(row, setOf(q))
        sample(row.copy(pendingRequests = emptyList()), setOf(q))
        assertEquals(listOf("show chat", "clear chat", "show chat", "clear chat"), events)
        assertTrue(alerts.empty)
    }

    @Test fun questionNotificationOpensOnlyTheTargetSession() {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        NotificationChannels.ensureCreated(app)
        val manager = app.getSystemService(NotificationManager::class.java)!!
        PushNotifications.question(app, "private-session")
        val n = manager.activeNotifications.single().notification
        assertEquals(Notification.VISIBILITY_PRIVATE, n.visibility)
        assertFalse(n.extras.getString(Notification.EXTRA_TEXT).orEmpty().contains("private-session"))
        assertTrue(n.actions.isNullOrEmpty())
        assertEquals("private-session", shadowOf(n.contentIntent).savedIntent.getStringExtra(PushNotifications.EXTRA_SESSION_ID))
        PushNotifications.cancel(app, "question-private-session")
        assertTrue(manager.activeNotifications.isEmpty())
    }

    @Test fun backgroundAlertsOnlyOncePerLivePermission() {
        val alerts = ApprovalAlerts()
        val events = mutableListOf<String>()
        fun sample(kind: String, id: String, foreground: Boolean = false) {
            val row = SessionSummary(id = "chat", active = true, thinking = true,
                pendingRequests = listOf(PendingRequest(id, kind, "tool", 1)))
            alerts.update(listOf(row, row.copy(id = "unwatched")), setOf("chat"), foreground,
                { events.add("show $it") }, { events.add("clear $it") })
        }
        sample("input", "q")
        sample("permission", "a", true)
        assertTrue(events.isEmpty())
        sample("permission", "a")
        sample("permission", "a")
        sample("permission", "b")
        sample("input", "q", true)
        assertEquals(listOf("show chat", "show chat", "clear chat"), events)
        assertTrue(alerts.empty)
    }
}

package app.hapi.companion.fcm

import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import app.hapi.companion.MainActivity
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
}

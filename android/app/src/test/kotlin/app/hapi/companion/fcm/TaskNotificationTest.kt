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

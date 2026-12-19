package app.hapi.companion.feature.home

import android.app.Application
import android.app.NotificationManager
import app.hapi.companion.BuildConfig
import app.hapi.companion.MainActivity
import app.hapi.companion.fcm.NotificationChannels
import kotlin.test.*
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class UpdateCenterTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val manager get() = app.getSystemService(NotificationManager::class.java)!!
    private val code = BuildConfig.VERSION_CODE
    private fun status(version: Int) = JSONObject().put("update", JSONObject()
        .put("code", version).put("sha256", "a".repeat(64)).put("name", "Peak Remote"))

    @BeforeTest fun setup() {
        shadowOf(app).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        NotificationChannels.ensureCreated(app)
        app.getSharedPreferences("peak-update-notices", 0).edit().clear().commit()
        manager.cancelAll()
    }

    @Test fun latestOrOlderBuildHidesTheHeaderAction() {
        val center = UpdateCenter(app) { error("No separate check expected") }
        for (response in listOf(JSONObject(), status(code), status(code - 1))) {
            center.observe(response)
            assertNull(updateButton(center.latest, null))
            assertNull(center.offer)
        }
        assertTrue(manager.activeNotifications.isEmpty())
    }

    @Test fun oneNoticeSurvivesPollsRelaunchAndDismissalButTheNextBuildCanNotify() {
        val first = UpdateCenter(app) { error("No separate check expected") }
        first.observe(status(code + 1))
        assertNull(first.offer)
        assertEquals("有新版本", updateButton(first.latest, null))
        val tap = manager.activeNotifications.single().notification.contentIntent
        assertEquals(MainActivity::class.java.name, shadowOf(tap).savedIntent.component?.className)
        assertEquals(UpdateNotice.ACTION, shadowOf(tap).savedIntent.action)
        manager.cancelAll()
        repeat(4) { first.observe(status(code + 1)) }
        val next = UpdateCenter(app) { error("No separate check expected") }
        next.observe(status(code + 1))
        assertNull(next.offer)
        assertTrue(manager.activeNotifications.isEmpty())
        next.open()
        assertEquals(code + 1, next.offer?.target?.code)
        next.offer = null
        next.observe(status(code + 1))
        assertNull(next.offer)
        next.observe(status(code + 2))
        assertEquals(1, manager.activeNotifications.size)
    }

    @Test fun manualCheckShowsDetailsWithoutASecondNotification() {
        val center = UpdateCenter(app) { status(code + 1).toString() }
        runBlocking { center.check(true) }
        assertNotNull(center.offer)
        assertTrue(manager.activeNotifications.isEmpty())
    }

    @Test fun backgroundDiscoveryOnlyNotifiesAndNeverOpensADialog() {
        val center = UpdateCenter(app) { status(code + 1).toString() }
        runBlocking { center.check(false) }
        assertNull(center.offer)
        assertEquals(1, manager.activeNotifications.size)
    }
}

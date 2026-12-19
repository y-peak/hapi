package app.hapi.companion.feature.home

import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import app.hapi.companion.BuildConfig
import app.hapi.companion.fcm.NotificationChannels
import kotlin.test.*
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class UpdateDownloadTest {
    private val peakUpdates = UpdateStore()
    private val app get() = RuntimeEnvironment.getApplication()
    private val target = UpdateTarget(BuildConfig.VERSION_CODE + 1, "a".repeat(64))

    @Test fun activeDownloadAndVerifiedInstallStayAccessibleWithoutNewOffers() {
        val update = AvailableUpdate(target, "new", "")
        val newer = update.copy(target = target.copy(code = target.code + 1))
        val progress = Transfer.Downloading(target, 50)
        val ready = Transfer.Ready(target)
        assertFalse(canAnnounce(update, progress))
        assertFalse(canAnnounce(newer, progress))
        assertFalse(canAnnounce(update, ready))
        assertFalse(canAnnounce(update, Transfer.Ready(newer.target)))
        assertFalse(canAnnounce(update, Transfer.Failed(target)))
        assertTrue(canAnnounce(newer, ready))
        assertEquals("下载 50%", updateButton(newer, progress))
        assertEquals("继续安装", updateButton(update, ready))
        assertEquals("重试更新", updateButton(update, Transfer.Failed(target)))
        assertEquals("有新版本", updateButton(newer, ready))
    }

    @Test fun serviceIsStartedOnceAndAnotherTapPreservesProgress() {
        peakUpdates.start(app, target)
        assertEquals(Transfer.Downloading(target), peakUpdates.state.value)
        val intent = assertNotNull(shadowOf(app).nextStartedService)
        assertEquals(UpdateDownloadService::class.java.name, intent.component?.className)
        peakUpdates.progress(target, 61)
        peakUpdates.start(app, target)
        assertNull(shadowOf(app).nextStartedService)
        assertEquals(Transfer.Downloading(target, 61), peakUpdates.state.value)
        peakUpdates.ready(app, target)
        peakUpdates.start(app, target)
        assertNull(shadowOf(app).nextStartedService)
        assertEquals(Transfer.Ready(target), peakUpdates.state.value)
    }

    @Test fun persistedReadyVersionDoesNotOfferTheSameDownloadAfterRestart() {
        app.getSharedPreferences("peak-update", 0).edit()
            .putInt("version", target.code).putString("digest", target.sha256).commit()
        peakUpdates.restore(app)
        assertEquals(Transfer.Ready(target), peakUpdates.state.value)
        assertFalse(canAnnounce(AvailableUpdate(target, "new", ""), peakUpdates.state.value))
    }

    @Test fun progressAndVerifiedResultHaveSeparateTapActions() {
        shadowOf(app).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        NotificationChannels.ensureCreated(app)
        val manager = app.getSystemService(NotificationManager::class.java)!!
        UpdateNotifications.post(app, Transfer.Downloading(target, 42))
        UpdateNotifications.post(app, Transfer.Downloading(target, 63))
        val progress = manager.activeNotifications.single().notification
        assertEquals(NotificationChannels.UPDATES, progress.channelId)
        assertEquals(63, progress.extras.getInt(Notification.EXTRA_PROGRESS))
        assertEquals(100, progress.extras.getInt(Notification.EXTRA_PROGRESS_MAX))
        assertTrue(progress.flags and Notification.FLAG_ONGOING_EVENT != 0)
        assertTrue(UpdateNotifications.build(app, Transfer.Downloading(target, 100))
            .extras.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE))
        val ready = UpdateNotifications.build(app, Transfer.Ready(target))
        assertTrue(ready.contentIntent.isImmutable)
        assertTrue(ready.contentIntent.isActivity)
        assertNull(shadowOf(app).nextStartedActivity)
        ready.contentIntent.send()
        val install = assertNotNull(shadowOf(app).nextStartedActivity)
        assertEquals(UpdateInstallActivity::class.java.name, install.component?.className)
        assertEquals(target.code, install.getIntExtra("version", 0))
        assertNotEquals(ready.contentIntent, progress.contentIntent)
    }

    @Test fun invalidOrInterruptedTransferLeavesNoInstallablePackage() {
        val file = target.apk(app)
        runBlocking {
            assertFailsWith<IllegalStateException> { target.fetch(app) { it.writeText("invalid") } }
            assertFailsWith<kotlinx.coroutines.CancellationException> {
                target.fetch(app) {
                    it.writeText("partial")
                    throw kotlinx.coroutines.CancellationException()
                }
            }
        }
        assertFalse(file.exists())
        assertTrue(file.parentFile!!.listFiles().orEmpty().none { it.name.startsWith("incoming-") })
    }
}

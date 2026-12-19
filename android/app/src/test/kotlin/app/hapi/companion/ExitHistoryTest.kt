package app.hapi.companion

import android.app.Application
import android.app.ApplicationExitInfo
import kotlin.test.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class ExitHistoryTest {
    @Test fun neverCopiesMessagesOrPathNames() {
        val cause = IllegalStateException("chat-private")
        cause.stackTrace = arrayOf(StackTraceElement("example.Screen", "resume", "private-path", 37))
        val report = ExitHistory.summary(RuntimeException("private-token", cause))
        assertFalse(report.contains("private"))
        assertContains(report, "IllegalStateException")
        assertContains(report, "example.Screen.resume:37")
    }

    @Test fun separatesCrashesFromAppUpdatesAndMemoryPressure() {
        assertEquals("版本更新", ExitHistory.reason(ApplicationExitInfo.REASON_PACKAGE_UPDATED))
        assertEquals("系统内存不足", ExitHistory.reason(ApplicationExitInfo.REASON_LOW_MEMORY))
        assertEquals("应用崩溃", ExitHistory.reason(ApplicationExitInfo.REASON_CRASH))
    }
}

package app.hapi.companion.feature.home

import android.app.Application
import kotlinx.coroutines.test.runTest
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class FollowMacBindingTest {
    private val frozen = """{"online":true,"threads":[{"id":"mac","sid":"old","frozen":true}]}"""
    private val connected = """{"online":true,"threads":[{"id":"mac","sid":"new","active":true}]}"""

    @Test fun lostResponseFollowsSameNativeThreadWithoutResubmission() = runTest {
        var polls = 0
        var calls = 0
        val sid = followMacBinding("mac", "old", { if (++polls < 3) frozen else connected }) {
            calls++
            throw java.io.IOException()
        }
        assertEquals("new", sid)
        assertEquals(1, calls)
    }

    @Test fun confirmedReplacementIsOpenedOnce() = runTest {
        val sid = followMacBinding("mac", "old", { frozen }) { """{"ok":true,"sid":"new"}""" }
        assertEquals("new", sid)
    }

    @Test fun neverAutomaticallyRestoresLocalOrMerelyDisconnectedThreads() = runTest {
        var calls = 0
        for (index in listOf(frozen.replace("true}", "false}"), frozen.replace("mac", "different"),
                """{"online":true,"threads":[{"id":"mac"}]}""")) {
            assertNull(followMacBinding("mac", "old", { index }) { calls++; "{}" })
        }
        assertEquals(0, calls)
    }
}

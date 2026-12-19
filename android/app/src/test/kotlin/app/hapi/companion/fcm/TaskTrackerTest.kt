package app.hapi.companion.fcm

import kotlin.test.*

class TaskTrackerTest {
    @Test fun oldOrMissingSnapshotsNeverCompleteANewRequest() {
        val tracker = TaskTracker()
        tracker.watch(setOf("s"), 100)
        assertFalse(tracker.sample("s", "previous", "completed", 20, 103))
        assertFalse(tracker.sample("s", "previous", "completed", null, 103))
        assertTrue(tracker.sample("s", "fast", "completed", 1, 105))
        assertFalse(tracker.sample("s", "fast", "completed", 1, 105))
        assertTrue(tracker.ids.isEmpty())
    }

    @Test fun independentTasksAndRepeatedForegroundEvents() {
        val tracker = TaskTracker()
        tracker.watch(setOf("a", "b", "c"), 10)
        assertFalse(tracker.sample("a", "1", "inProgress", null, 12))
        tracker.watch(setOf("a"), 30)
        assertFalse(tracker.sample("b", "2", "interrupted", 1, 31))
        assertFalse(tracker.sample("c", "3", "failed", 2, 31))
        tracker.expire(100)
        assertEquals(listOf("a"), tracker.ids)
        assertTrue(tracker.sample("a", "1", "completed", null, 101))
        assertTrue(tracker.ids.isEmpty())
    }

    @Test fun removedSessionDoesNotLeaveNotificationRunning() {
        val tracker = TaskTracker()
        tracker.watch(setOf("removed"), 0)
        tracker.sample("removed", "1", "inProgress", null, 1)
        tracker.missing("removed", 10)
        tracker.missing("removed", 50)
        tracker.expire(56)
        assertTrue(tracker.ids.isEmpty())
    }

    @Test fun noEndlessSyncOnOfflineOrUnknownThread() {
        val tracker = TaskTracker()
        tracker.watch(setOf("pending", "running"), 10)
        tracker.sample("running", "1", "inProgress", null, 11)
        tracker.expire(70)
        assertEquals(listOf("running"), tracker.ids)
        tracker.expire(18010)
        assertTrue(tracker.ids.isEmpty())
    }
}

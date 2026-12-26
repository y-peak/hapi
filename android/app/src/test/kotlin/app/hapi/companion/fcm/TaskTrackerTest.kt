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

class PendingWatchTest {
    @Test fun fastNewTurnFinishingBeforeItsDelayedReceiptStillNotifiesOnce() {
        val tracker = TaskTracker()
        tracker.watch(listOf("s"), 0)
        tracker.sample("s", "old", "inProgress", null, 1)
        tracker.pending("s", 40)
        assertFalse(tracker.sample("s", "new", "completed", 0, 44, awaitingDelivery = true, startedAge = 2))
        assertTrue(tracker.sample("s", "new", "completed", 4, 48, startedAge = 6))
        assertFalse(tracker.sample("s", "new", "completed", 5, 49, startedAge = 7))
    }

    @Test fun stillRunningPreviousTurnCannotUseTheNextReceipt() {
        val tracker = TaskTracker()
        tracker.watch(listOf("s"), 0)
        tracker.sample("s", "old", "inProgress", null, 1)
        tracker.pending("s", 40)
        tracker.sample("s", "old", "inProgress", null, 41, awaitingDelivery = true, startedAge = 40)
        assertFalse(tracker.sample("s", "old", "completed", 0, 45, startedAge = 44))
        assertTrue(tracker.sample("s", "new", "completed", 0, 55, startedAge = 4))
    }

    @Test fun earlierCompletionDoesNotFinishANewUnconfirmedMessage() {
        val tracker = TaskTracker()
        tracker.watch(listOf("s"), 0)
        tracker.sample("s", "old", "inProgress", null, 1)
        tracker.pending("s", 40)
        assertFalse(tracker.sample("s", "old", "completed", 0, 45, awaitingDelivery = true))
        assertTrue("s" in tracker.ids)
        assertFalse(tracker.sample("s", "new", "inProgress", null, 47))
        assertTrue(tracker.sample("s", "new", "completed", 0, 51))
    }

    @Test fun delaysAreBoundedEvenAfterThePreviousTurnWasRunning() {
        val tracker = TaskTracker()
        tracker.watch(listOf("s"), 0)
        tracker.sample("s", "old", "inProgress", null, 2)
        tracker.pending("s", 20)
        tracker.sample("s", "old", "completed", 1, 24, awaitingDelivery = true)
        tracker.expire(85)
        assertTrue(tracker.ids.isEmpty())
    }
}

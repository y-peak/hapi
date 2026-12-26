package app.hapi.companion.feature.chat

import kotlin.test.*
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest

class DeliveryReceiptsTest {
    @Test fun separatesTheThreeCheckpointsAndNeverEquatesAQueueDropWithInvocation() {
        val r = parseReceipts("""{"ok":true,"health":{"workspace":"denied"},"messages":{
            "a":{"stage":"hub","ageSec":1},"b":{"stage":"mac","ageSec":16,"delayed":true},
            "c":{"stage":"waiting","ageSec":60},"d":{"stage":"invoked","invokedAt":4600},
            "e":{"stage":"unknown"},"f":{"stage":"invoked"},"z":{"stage":"mac"}}}""",
            listOf("a","b","c","d","e","f","missing"))!!
        assertEquals(DeliveryStage.Hub, r.getValue("a").stage)
        assertEquals(DeliveryIssue.Denied, r.getValue("b").issue)
        assertEquals(DeliveryStage.Waiting, r.getValue("c").stage)
        assertNull(r.getValue("c").issue)
        assertEquals(4600L, r.getValue("d").invokedAt)
        assertEquals(DeliveryStage.Unconfirmed, r.getValue("e").stage)
        assertNull(r["f"]?.invokedAt)
        assertFalse("missing" in r || "z" in r)
        assertNull(parseReceipts("""{"ok":false}""", listOf("a")))
    }

    @Test fun offlineTimeoutAndExplicitDenialAreDifferent() {
        fun issue(health: String) = parseReceipts("""{"ok":true,"health":{$health},
            "messages":{"k":{"stage":"hub","ageSec":19,"delayed":true}}}""", listOf("k"))!!.getValue("k").issue
        assertEquals(DeliveryIssue.DirectoryTimeout, issue(""""workspace":"timeout""""))
        assertEquals(DeliveryIssue.AgentOffline, issue(""""agent":"offline""""))
        assertEquals(DeliveryIssue.CodexTimeout, issue(""""codex":"timeout""""))
        assertEquals(DeliveryIssue.AwaitingMac, issue(""))
    }

    @Test fun recoversByIdAfterProcessDeathDeduplicatesReadsAndNeverResubmits() = runTest {
        var persisted = emptySet<String>()
        var calls = 0
        var now = 1_000_000L
        var raw = """{"ok":true,"messages":{"a":{"stage":"mac","ageSec":20,"delayed":true}}}"""
        fun create() = DeliveryTracker(persisted, { persisted = it }, { sid, ids ->
            calls++
            assertEquals("sid", sid)
            assertEquals(listOf("a"),ids.toList())
            delay(10)
            raw
        }, { now })
        val first = create()
        first.track("sid", "a")
        first.track("sid", "a")
        assertEquals(1, persisted.size)
        val second = create()
        val one = async { second.check("sid") }
        val two = async { second.check("sid") }
        assertEquals(DeliveryStage.Mac, one.await()?.get("a")?.stage)
        assertEquals(one.await(), two.await())
        assertEquals(1, calls)
        assertTrue(second.claimAlert("sid","a"))
        assertFalse(create().claimAlert("sid","a"))
        now += 90_000L
        assertEquals(listOf("a"), create().pending("sid"))
        raw = """{"ok":true,"messages":{"a":{"stage":"invoked","invokedAt":2100}}}"""
        second.check("sid")
        assertTrue(persisted.isEmpty())
        assertTrue(create().sessions().isEmpty())
    }

    @Test fun canceledMessageIsNotRestoredByAnOlderRead() = runTest {
        var persisted = emptySet<String>()
        val tracker = DeliveryTracker(emptySet(), { persisted = it }, { _, _ ->
            delay(500)
            """{"ok":true,"messages":{"a":{"stage":"hub","delayed":true}}}"""
        })
        tracker.track("sid", "a")
        val old = async { tracker.check("sid") }
        delay(100)
        tracker.finish("sid", "a")
        old.await()
        assertTrue(persisted.isEmpty())
        assertFalse(tracker.claimAlert("sid", "a"))
    }
}

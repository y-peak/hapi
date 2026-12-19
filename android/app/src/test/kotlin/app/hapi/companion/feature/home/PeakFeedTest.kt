package app.hapi.companion.feature.home

import kotlin.test.assertEquals
import org.junit.Test

class PeakFeedTest {
    private val local = MacThread("one", "分析硬件信息与显示器状态", "", false)
    private val synced = local.copy(sid = "hub1", active = true)
    private fun feed(threads: List<MacThread>, hub: Set<String> = emptySet(), query: String = "",
                     tab: FeedTab = FeedTab.All) = aggregateFeed(threads, hub, query, false, tab)

    @Test fun activityOrderDoesNotDependOnSync() {
        val latest = synced.copy(id = "latest")
        val data = feed(listOf(latest, local), setOf("hub1"))
        assertEquals(listOf(latest, local), data.ordered)
        assertEquals(listOf(local, latest), feed(listOf(local, latest), setOf("hub1")).ordered)
    }

    @Test fun firstPairing() {
        val data = feed(listOf(local))
        assertEquals(listOf(local), data.extras)
        assertEquals(listOf(1,0,1), FeedTab.entries.map(data::count))
    }

    @Test fun restoreDoesNotDuplicate() {
        val data = feed(listOf(synced), setOf("hub1"))
        assertEquals(listOf(1,1,0), FeedTab.entries.map(data::count))
        assertEquals(synced, data.linked["hub1"])
        assertEquals(emptyList(), data.extras)
    }

    @Test fun archivedCopyAndNativeSessions() {
        val archived = synced.copy(active=false)
        val data = feed(listOf(archived,local.copy(id="two")), setOf("other"),tab=FeedTab.Synced)
        assertEquals(listOf(3,2,1), FeedTab.entries.map(data::count))
        assertEquals(listOf(archived),data.extras)
    }

    @Test fun searchLocalAndReturnAfterRemoval() {
        assertEquals(listOf(local),feed(listOf(local),query="显示器",tab=FeedTab.Local).extras)
        assertEquals(0,feed(listOf(local),query="无结果").count(FeedTab.All))
        assertEquals(emptyList(),feed(listOf(local),tab=FeedTab.Synced).extras)
    }
}

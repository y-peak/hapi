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

    @Test fun desktopOrderSingleHomeAndRecentFallback() {
        val a = MacProject("a", "同名")
        val b = MacProject("b", "同名")
        val first = local.copy(projectId = "a")
        val more = synced.copy(id = "second", projectId = "a")
        val pinned = synced.copy(id = "pin", projectId = "a", section = MacSection("pin", "置顶", true))
        val other = local.copy(id = "other", projectId = "b")
        val recent = local.copy(id = "unassigned", projectId = "unavailable")
        val groups = macGroups(sidebarOrder(listOf(recent, other, more, pinned, first)), listOf(a, b), true)
        assertEquals(listOf("mac-section:pin", "mac-project:a", "mac-project:b", "mac-recent"), groups.map { it.key })
        assertEquals(listOf(pinned, more, first, other, recent), groups.flatMap { it.rows })
    }

    @Test fun emptyProjectsOnlyAppearOnUnfilteredAllTab() {
        val project = MacProject("p", "新项目")
        assertEquals(listOf("新项目"), macGroups(emptyList(), listOf(project), true).map { it.name })
        assertEquals(emptyList(), macGroups(emptyList(), listOf(project), false))
    }

    @Test fun staleCopiesReconcileWithoutRemovingIndependentSessions() {
        val visible = setOf("hub1", "other", "gone1", "gone2", "live", "orphan")
        val ids = setOf("hub1", "other", "orphan")
        val hidden = staleCopies(visible, setOf("live"), ids, setOf("orphan"), listOf(synced))
        assertEquals(setOf("gone1", "gone2", "orphan"), hidden)
        val result = feed(listOf(synced, local.copy(id="two")), visible - hidden)
        assertEquals(listOf(4, 3, 1), FeedTab.entries.map(result::count))
        assertEquals(emptySet(), staleCopies(visible, emptySet(), null, emptySet(), listOf(synced)))
        assertEquals(emptySet(), staleCopies(setOf("hub1"), emptySet(), emptySet(), emptySet(), listOf(synced)))
    }
}

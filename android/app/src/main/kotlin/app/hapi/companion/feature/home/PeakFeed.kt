package app.hapi.companion.feature.home

internal enum class FeedTab(val label: String) { All("全部会话"), Synced("已同步"), Local("仅本地") }
internal data class MacSection(val id: String, val name: String, val pinned: Boolean)
internal data class MacThread(
    val id: String, val title: String, val sid: String, val active: Boolean,
    val section: MacSection? = null, val position: Long = Long.MAX_VALUE,
    val hasFork: Boolean = false,
) {
    val nativeRemoval: String get() = if (hasFork) "archive" else "erase"
}

internal fun sidebarOrder(rows: List<MacThread>): List<MacThread> = rows.sortedWith(
    compareBy<MacThread> { when (it.section?.pinned) { true -> 0; false -> 1; null -> 2 } }
        .thenBy { it.section?.id }.thenBy { if (it.section == null) 0L else it.position }
)

internal data class PeakFeed(
    val ordered: List<MacThread>,
    val extras: List<MacThread>,
    val linked: Map<String, MacThread>,
    val syncedCount: Int,
    val localCount: Int,
) {
    fun count(tab: FeedTab): Int = when (tab) {
        FeedTab.All -> syncedCount + localCount
        FeedTab.Synced -> syncedCount
        FeedTab.Local -> localCount
    }
}

// Preserve the native row (and its gestures) when both feeds describe the same session.
internal fun aggregateFeed(
    threads: List<MacThread>, visibleIds: Set<String>, search: String, hubFilters: Boolean, tab: FeedTab
): PeakFeed {
    val linked = threads.filter { it.sid.isNotEmpty() }.associateBy { it.sid }
    val matches = threads.distinctBy { it.id }.filter { it.title.contains(search.trim(), ignoreCase = true) }
    val local = matches.filter { it.sid.isBlank() }
    val extraSynced = if (hubFilters) emptyList() else matches.filter {
        it.sid.isNotBlank() && it.sid !in visibleIds
    }.distinctBy { it.sid }
    val extras = when (tab) {
        FeedTab.All -> local + extraSynced
        FeedTab.Synced -> extraSynced
        FeedTab.Local -> local
    }
    // The Mac index already carries native updated_at order. Never partition
    // it by readiness. A retained thread keeps its position when restored.
    val ordered = threads.distinctBy { it.id }.filter {
        it in extras || (tab != FeedTab.Local && it.sid.isNotEmpty() && it.sid in visibleIds)
    }
    return PeakFeed(sidebarOrder(ordered), extras, linked, visibleIds.size + extraSynced.size, local.size)
}

// A Hub session may arrive via SSE before the restore response supplies its
// binding. Hide only the matching native id, never a similarly titled fork.
internal fun restoringCopies(row: MacThread?, visible: Map<String, String?>): Set<String> =
    if (row == null) emptySet() else visible.filter { (sid, tid) -> tid == row.id && sid != row.sid }.keys

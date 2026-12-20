package app.hapi.companion.feature.home

internal enum class FeedTab(val label: String) { All("全部会话"), Synced("已同步"), Local("仅本地") }
internal data class MacSection(val id: String, val name: String, val pinned: Boolean)
internal data class MacProject(val id: String, val name: String)
internal data class MacThread(
    val id: String, val title: String, val sid: String, val active: Boolean,
    val section: MacSection? = null, val position: Long = Long.MAX_VALUE,
    val hasFork: Boolean = false,
    val projectId: String? = null,
    val frozen: Boolean = false,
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

internal data class MacGroup(val key: String, val name: String, val rows: List<MacThread>, val project: Boolean = false)

// A pinned or explicitly sectioned thread has a single home. Keep the Mac's
// project order even when an unrelated session was updated more recently.
internal fun macGroups(rows: List<MacThread>, projects: List<MacProject>, showEmpty: Boolean): List<MacGroup> {
    val byProject = rows.filter { it.section == null }.groupBy { it.projectId }
    val ids = projects.mapTo(hashSetOf()) { it.id }
    return buildList {
        rows.filter { it.section != null }.groupBy { it.section!! }.forEach { (section, members) ->
            add(MacGroup("mac-section:" + section.id, section.name, members))
        }
        for (project in projects.distinctBy { it.id }) {
            val members = byProject[project.id].orEmpty()
            if (members.isNotEmpty() || showEmpty) {
                add(MacGroup("mac-project:" + project.id, project.name, members, project = true))
            }
        }
        val recent = rows.filter { it.section == null && it.projectId !in ids }
        if (recent.isNotEmpty()) add(MacGroup("mac-recent", "最近", recent))
    }
}

// An active session can arrive between two status polls. A missing snapshot
// (older Hub, offline or not loaded) must never imply that everything was deleted.
internal fun staleCopies(
    visible: Set<String>, active: Set<String>, hubIds: Set<String>?, unlinked: Set<String>,
    threads: List<MacThread>,
): Set<String> {
    if (hubIds == null) return emptySet()
    val linked = threads.mapTo(hashSetOf()) { it.sid }
    return visible.filterTo(hashSetOf()) { it !in active && it !in linked && (it !in hubIds || it in unlinked) }
}

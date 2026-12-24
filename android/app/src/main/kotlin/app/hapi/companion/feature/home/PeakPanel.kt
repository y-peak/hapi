package app.hapi.companion.feature.home

import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.hapi.companion.feature.sessions.MacRemovalDialog
import app.hapi.companion.feature.sessions.isAsyncQuestion
import app.hapi.companion.feature.sessions.lookupQuestions
import app.hapi.data.api.HapiApi
import kotlinx.coroutines.*
import org.json.JSONObject

/** Shared by home screens for this active Hub only. Never restore after process death. */
class HomeTabSelection {
    internal val remoteDrafts = app.hapi.companion.feature.remote.RemoteDrafts()
    internal var remote by mutableStateOf(false)
    internal var current by mutableStateOf(FeedTab.All)
}

internal class HomeFeed(
    val feed: PeakFeed,
    val tab: FeedTab,
    val empty: String,
    val reload: () -> Unit,
    val hiddenCopies: Set<String>,
    val awaitingIndex: Boolean,
    val groups: List<MacGroup>,
    val badge: (MacThread) -> TurnBadge?,
    val card: @Composable (MacThread) -> Unit,
) {
    fun collapsedBadge(rows: List<MacThread>): TurnBadge? {
        var waiting = false
        var running = false
        for (row in rows) {
            when (badge(row)) {
                TurnBadge.Approval -> return TurnBadge.Approval
                TurnBadge.Waiting -> waiting = true
                TurnBadge.Running -> running = true
                else -> Unit
            }
        }
        if (waiting) return TurnBadge.Waiting
        return if (running) TurnBadge.Running else null
    }
}

@Composable
internal fun PeakPanel(
    api: HapiApi, open: (String) -> Unit, onRemoved: (String) -> Unit, visible: Map<String, String?>,
    query: String, filters: Boolean,
    indexOwner: app.hapi.companion.feature.sessions.SessionListViewModel? = null,
    sessions: Map<String, app.hapi.companion.feature.sessions.SessionRowUi> = emptyMap(),
    selection: HomeTabSelection = indexOwner?.homeTab ?: remember(api) { HomeTabSelection() },
    refresh: () -> Unit,
): HomeFeed {
    val tab = selection.current
    var reload by remember { mutableIntStateOf(0) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var state by remember(api) { mutableStateOf(indexOwner?.peakSidebar?.let(::JSONObject)) }
    val firstScreen = app.hapi.companion.LocalFirstScreen.current
    var fallback by remember(api) { mutableStateOf(false) }
    if (state == null) LaunchedEffect(api) {
        // A slow index should not prevent access to the ordinary Hub rows.
        delay(1600)
        fallback = true
    }
    LaunchedEffect(state) { indexOwner?.peakSidebar = state?.toString() }
    var failed by remember { mutableStateOf(false) }
    var challenge by remember { mutableStateOf<Pair<MacThread, String>?>(null) }
    var confirm by remember { mutableStateOf<MacThread?>(null) }
    val updates = LocalUpdateCenter.current
    val transfer by peakUpdates.state.collectAsState()
    var busy by remember { mutableStateOf(false) }
    val attemptedRepairs = remember(api) { mutableSetOf<String>() }
    var restoring by remember { mutableStateOf<MacThread?>(null) }
    var restored by remember { mutableStateOf<MacThread?>(null) }
    LaunchedEffect(restored) {
        if (restored != null) {
            delay(2000L)
            restored = null
        }
    }
    val main = remember { android.os.Handler(android.os.Looper.getMainLooper()) }
    fun notify(text: String) {
        main.post { Toast.makeText(context.applicationContext, text, Toast.LENGTH_LONG).show() }
    }
    LaunchedEffect(api, reload, restoring, updates) {
        // Keep the existing row stable until the Hub confirms its new binding.
        if (restoring != null) return@LaunchedEffect
        var retry = 1000L
        while (isActive) {
            try {
                val data = JSONObject(api.peakStatus())
                updates?.observe(data)
                if (failed) refresh()
                failed = false
                state = data
                retry = 1000
                delay(5000L)
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                failed = true
                delay(retry)
                retry = (retry * 2).coerceAtMost(15000)
            }
        }
    }
    fun action(row: MacThread, op: String, token: String = "") {
        if (busy) return
        busy = true
        if (op == "restore" || op == "repair") {
            restored = null
            restoring = row
        }
        scope.launch {
            try {
                val result = JSONObject(api.peakAction(op, row.id, token))
                if (op == "${row.nativeRemoval}-request" && result.optBoolean("ok")) {
                    challenge = row to result.getString("token")
                    return@launch
                }
                if (result.optBoolean("ok") && op in listOf("erase", "archive", "remove") && row.sid.isNotBlank()) onRemoved(row.sid)
                if (op == "restore" || op == "repair") {
                    if (result.optBoolean("ok")) {
                        val sid = result.getString("sid").also { require(it.isNotBlank()) }
                        restored = row.copy(sid = sid, active = true, frozen = false)
                        state = state?.withRestoredBinding(row.id, sid)
                        if (result.optBoolean("oldQueue")) notify("已按 Mac 恢复，旧副本的排队消息未重发")
                        if (tab == FeedTab.Local) notify("已同步，可在「已同步」中查看")
                    } else notify(result.optString("error", "恢复失败，请重试"))
                } else {
                    state = JSONObject(api.peakStatus())
                    if (!result.optBoolean("ok")) notify(result.optString("error","操作失败"))
                    else if (op == "archive") notify("已归档 Mac 原记录，分支可继续使用")
                    else if (op == "erase") notify(if (row.sid.isBlank()) "已删除 Mac 会话" else "已删除 Mac 会话和同步副本")
                    else notify("已移除同步，随时可以从 Mac 恢复")
                }
                refresh()
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { notify("未确认结果，请等待列表刷新后重试") }
            finally {
                busy = false
                if (op == "restore" || op == "repair") {
                    restoring = null
                    reload++
                }
            }
        }
    }
    if (state != null || failed) SideEffect { firstScreen?.complete(Unit) }
    val online = !failed && state?.optBoolean("online") == true
    val status = when {
        failed -> "网络重连中"
        state == null -> "正在连接"
        online -> "Mac 在线"
        else -> "Mac 离线"
    }
    val sections = remember(state) {
        val data = state?.optJSONArray("sections")
        List(data?.length() ?: 0) { i ->
            val section = data!!.getJSONObject(i)
            val pinned = section.optBoolean("pinned")
            MacSection(section.getString("id"), if (pinned) "置顶" else section.getString("name"), pinned)
        }.sortedByDescending { it.pinned }
    }
    val projects = remember(state) {
        val data = state?.optJSONArray("projects")
        List(data?.length() ?: 0) { i ->
            val project = data!!.getJSONObject(i)
            MacProject(project.getString("id"), project.getString("name"))
        }
    }
    val threads = remember(state) {
        val rows = state?.optJSONArray("threads")
        List(rows?.length() ?: 0) { i ->
            val r = rows!!.getJSONObject(i)
            MacThread(r.getString("id"), r.getString("title"), r.optString("sid"), r.optBoolean("active"),
                sections.find { it.id == r.optString("sectionId") }, r.optLong("position", Long.MAX_VALUE),
                hasFork = r.optBoolean("hasFork"), projectId = r.optString("projectId").takeIf { it.isNotBlank() },
                frozen = r.optBoolean("frozen") && !r.optBoolean("active") && r.optString("sid").isNotBlank())
        }
    }
    // Invalidate old confirmations synchronously on a change of candidates,
    // turn activity or binding. A late response cannot overwrite a newer lookup.
    val pending = if (!online) emptyMap() else threads.mapNotNull { row ->
        val summary = sessions[row.sid]?.summary ?: return@mapNotNull null
        if (!row.active || !summary.active) return@mapNotNull null
        val ids = summary.pendingRequests.map { it.id }.filter(::isAsyncQuestion)
        if (ids.isEmpty()) null else row.sid to (summary.thinking to ids)
    }.toMap()
    var confirmed by remember(api, pending) { mutableStateOf(emptyMap<String, Set<String>>()) }
    LaunchedEffect(api, pending) {
        for (ids in pending.keys.chunked(16)) {
            confirmed += lookupQuestions(ids, api::peakQuestions)
        }
    }
    // Resolve unsuccessful native turns once when sessions settle, not on
    // every sidebar poll. Running notifications have priority on the Mac bridge.
    val idle = if (!online) emptyMap() else
        threads.mapNotNull { row ->
            sessions[row.sid]?.takeIf { row.active && it.summary.active && !it.summary.thinking }?.let {
                row.sid to it.summary.contentRevision
            }
        }.toMap()
    var outcomes by remember(api) { mutableStateOf(emptyMap<Pair<String, Long?>, String>()) }
    val canCheck = sessions.values.none { it.summary.thinking }
    LaunchedEffect(api, idle, canCheck) {
        outcomes = outcomes.filterKeys { (sid, rev) -> sid in idle && idle[sid] == rev }
        if (!canCheck) return@LaunchedEffect
        for (ids in idle.keys.chunked(16)) {
            try {
                val states = JSONObject(api.peakTasks(ids)).optJSONObject("states") ?: break
                outcomes += ids.associate { id ->
                    (id to idle[id]) to states.optJSONObject(id)?.optString("status").orEmpty()
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { break } // Read receipts still work without the native bridge.
        }
    }
    var managing by remember { mutableStateOf<MacThread?>(null) }
    managing?.let { row ->
        ThreadMenu(row, sections, online && !busy, memoryRequest = api::peakMac,
            projectName = projects.firstOrNull { it.id == row.projectId }?.name,
            dismiss = { managing = null },
            remove = { managing = null; confirm = row },
            submit = { op, value ->
                managing = null
                busy = true
                val payload = JSONObject().put("op", op).put("key", java.util.UUID.randomUUID().toString())
                    .put("tid", row.id).put("value", value).put("from", row.section?.id.orEmpty())
                scope.launch {
                    try {
                        val result = JSONObject(api.peakMac(payload.toString()))
                        if (!result.optBoolean("ok")) {
                            notify(result.optString("error", "操作未完成，请刷新列表"))
                        } else if (op == "fork") {
                            open(result.getString("sid"))
                        } else if (op == "rename" && row.sid.isNotBlank()) {
                            try {
                                api.renameSession(row.sid, value)
                            } catch (e: CancellationException) { throw e }
                            catch (_: Exception) { notify("Mac 已重命名，聊天页标题暂未更新") }
                        }
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) { notify("未收到 Mac 确认，请刷新列表查看结果") }
                    finally {
                        busy = false
                        reload++
                        refresh()
                    }
                }
            },
        )
    }
    val snapshot = state
    val missing = if (failed || snapshot == null) emptySet() else staleCopies(
        visible.keys, sessions.filterValues { it.summary.active }.keys,
        snapshot.idSet("hubSessionIds"), snapshot.idSet("unlinkedCopies").orEmpty(), threads,
    )
    LaunchedEffect(missing) { if (missing.isNotEmpty()) refresh() }
    val hidden = restoringCopies(restoring ?: restored, visible) + missing
    val feed = aggregateFeed(threads, visible.keys - hidden, query, filters, tab)
    val showDock = updates?.showProgress == true && updates.dockVisible
    if (query.isBlank()) PeakHeader(status, online, if (showDock) null else updateButton(updates?.latest, transfer), monitorEnabled = true) {
        updates?.open()
    }
    FeedTabs(feed, tab) { selection.current = it }
    if (busy && restoring == null && updates?.offer == null) LinearProgressIndicator(Modifier.fillMaxWidth())
    val empty = when {
        failed -> "暂时连不上服务器，正在重试…"
        state == null -> "正在读取会话…"
        query.isNotBlank() -> "没有找到匹配的会话"
        filters && tab != FeedTab.Local -> "没有符合筛选条件的会话"
        tab == FeedTab.Synced -> "还没有同步的会话。可在「仅本地」中选择恢复。"
        tab == FeedTab.Local -> "没有待恢复的本地会话"
        !online -> "Mac 离线，暂时没有可显示的会话"
        else -> "在 Mac 上新建 Codex 对话后，标题会显示在这里。"
    }
    val pendingNative = challenge
    val row = pendingNative?.first ?: confirm
    if (row != null) key(row.id) {
        fun dismiss() {
            challenge = null
            confirm = null
        }
        MacRemovalDialog(
            title = row.title,
            synced = row.sid.isNotBlank(),
            online = online,
            busy = busy,
            confirmingNative = pendingNative != null,
            hasFork = row.hasFork,
            onDismiss = ::dismiss,
            onRemoveSync = { dismiss(); action(row, "remove") },
            onRequestNative = { dismiss(); action(row, "${row.nativeRemoval}-request") },
            onConfirmNative = {
                if (pendingNative != null) {
                    dismiss()
                    action(row, row.nativeRemoval, pendingNative.second)
                }
            },
        )
    }
    // Only an authoritative frozen binding is eligible. Never sync a local-only
    // thread or loop on an offline Mac. Retry a failed repair on an explicit tap.
    LaunchedEffect(threads, online, busy, confirm, managing) {
        if (!online || busy || confirm != null || challenge != null || managing != null) return@LaunchedEffect
        val row = threads.firstOrNull { it.frozen && it.sid !in attemptedRepairs } ?: return@LaunchedEffect
        attemptedRepairs.add(row.sid)
        action(row, "repair", row.sid)
    }
    val groups = macGroups(feed.ordered, projects, tab == FeedTab.All && query.isBlank() && !filters)
    val revealed = remember(api, tab, query, filters, busy, failed) { mutableStateOf<String?>(null) }
    fun badge(item: MacThread) = if (online) sessions[item.sid]?.turnBadge(
        outcomes[item.sid to idle[item.sid]], confirmed[item.sid].orEmpty()) else null
    return HomeFeed(feed, tab, empty, { reload++ }, hidden, state == null && !failed && !fallback, groups, ::badge) { item ->
        MacRow(item, online, busy, failed,
            restore = { if (item.frozen) action(item, "repair", item.sid) else action(item, "restore") },
            remove = { confirm = item },
            open = { open(item.sid) }, manage = { managing = item },
            badge = badge(item), revealedThread = revealed,
            restoring = restoring?.id == item.id, justRestored = restored?.id == item.id)
    }
}

// Apply the confirmed binding immediately, even if the next index poll is slow.
internal fun JSONObject.withRestoredBinding(tid: String, sid: String): JSONObject {
    val updated = JSONObject(toString())
    val rows = updated.getJSONArray("threads")
    for (i in 0 until rows.length()) {
        val thread = rows.getJSONObject(i)
        if (thread.getString("id") == tid) {
            thread.put("sid", sid).put("active", true).remove("frozen")
            break
        }
    }
    return updated
}

private fun JSONObject.idSet(key: String): Set<String>? = optJSONArray(key)?.let { entries ->
    buildSet { for (index in 0 until entries.length()) add(entries.getString(index)) }
}

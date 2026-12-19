package app.hapi.companion.feature.home

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import app.hapi.companion.BuildConfig
import app.hapi.companion.feature.sessions.MacRemovalDialog
import app.hapi.data.api.HapiApi
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.*
import org.json.JSONObject

@Suppress("DEPRECATION")
private suspend fun installUpdate(ctx: Context, api: HapiApi, update: JSONObject, progress: (Int) -> Unit) {
    val pm = ctx.packageManager
    val code = update.getInt("code")
    check(code > BuildConfig.VERSION_CODE)
    val apk = withContext(Dispatchers.IO) {
        val dir = File(ctx.cacheDir, "peak-updates").apply { mkdirs() }
        val file = File(dir, "peak-$code.apk")
        val hash = update.getString("sha256")
        fun valid() = file.exists() && MessageDigest.getInstance("SHA-256").digest(file.readBytes())
            .joinToString("") { "%02x".format(it) } == hash
        if (!valid()) api.peakDownload(file, code, progress)
        progress(100)
        check(valid())
        val pkg = checkNotNull(pm.getPackageArchiveInfo(file.path, android.content.pm.PackageManager.GET_SIGNATURES))
        check(pkg.packageName == ctx.packageName && pkg.versionCode == code)
        val old = pm.getPackageInfo(ctx.packageName, android.content.pm.PackageManager.GET_SIGNATURES)
        check(!old.signatures.isNullOrEmpty() && old.signatures.contentEquals(pkg.signatures))
        file
    }
    if (!pm.canRequestPackageInstalls()) {
        Toast.makeText(ctx, "允许安装后，请返回再次点安装", Toast.LENGTH_LONG).show()
        ctx.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:"+ctx.packageName)))
        return
    }
    val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".attachments", apk)
    ctx.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri,"application/vnd.android.package-archive")
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
}

internal class HomeFeed(
    val feed: PeakFeed,
    val tab: FeedTab,
    val empty: String,
    val reload: () -> Unit,
    val hiddenCopies: Set<String>,
    val awaitingIndex: Boolean,
    val card: @Composable (MacThread) -> Unit,
)

@Composable
internal fun PeakPanel(
    api: HapiApi, open: (String) -> Unit, onRemoved: (String) -> Unit, visible: Map<String, String?>,
    query: String, filters: Boolean,
    indexOwner: app.hapi.companion.feature.sessions.SessionListViewModel? = null,
    sessions: Map<String, app.hapi.companion.feature.sessions.SessionRowUi> = emptyMap(),
    refresh: () -> Unit,
): HomeFeed {
    var tab by remember { mutableStateOf(FeedTab.All) }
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
    var offer by remember { mutableStateOf<JSONObject?>(null) }
    var busy by remember { mutableStateOf(false) }
    var restoring by remember { mutableStateOf<MacThread?>(null) }
    var restored by remember { mutableStateOf<MacThread?>(null) }
    LaunchedEffect(restored) {
        if (restored != null) {
            delay(2000L)
            restored = null
        }
    }
    var trigger by remember { mutableIntStateOf(0) }
    var lastCheck by remember { mutableIntStateOf(0) }
    val prefs = remember { context.getSharedPreferences("peak", Context.MODE_PRIVATE) }
    val main = remember { android.os.Handler(android.os.Looper.getMainLooper()) }
    fun notify(text: String) {
        main.post { Toast.makeText(context.applicationContext, text, Toast.LENGTH_LONG).show() }
    }
    LaunchedEffect(api, trigger, reload, restoring) {
        // Keep the existing row stable until the Hub confirms its new binding.
        if (restoring != null) return@LaunchedEffect
        var retry = 1000L
        var manual = trigger > lastCheck
        while (isActive) {
            try {
                val data = JSONObject(api.peakStatus())
                val update = data.optJSONObject("update")
                if (failed) refresh()
                failed = false
                state = data
                retry = 1000
                if (update != null && update.optInt("code") > BuildConfig.VERSION_CODE) {
                    if (manual || prefs.getLong("later",0) < System.currentTimeMillis()) offer = update
                } else if (manual) notify("当前已是最新版 " + BuildConfig.VERSION_NAME)
                lastCheck = trigger
                manual = false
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
        if (op == "restore") {
            restored = null
            restoring = row
        }
        scope.launch {
            try {
                val result = JSONObject(api.peakAction(op, row.id, token))
                if (op == "erase-request" && result.optBoolean("ok")) {
                    challenge = row to result.getString("token")
                    return@launch
                }
                if (result.optBoolean("ok") && op in listOf("erase", "remove")) onRemoved(row.sid)
                if (op == "restore") {
                    if (result.optBoolean("ok")) {
                        val sid = result.getString("sid").also { require(it.isNotBlank()) }
                        restored = row.copy(sid = sid, active = true)
                        state = state?.withRestoredBinding(row.id, sid)
                        if (tab == FeedTab.Local) notify("已同步，可在「已同步」中查看")
                    } else notify(result.optString("error", "恢复失败，请重试"))
                } else {
                    state = JSONObject(api.peakStatus())
                    if (!result.optBoolean("ok")) notify(result.optString("error","操作失败"))
                    else if (op == "erase") notify("已删除 Mac 会话和同步副本")
                    else notify("已移除同步，随时可以从 Mac 恢复")
                }
                refresh()
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { notify("未确认结果，请等待列表刷新后重试") }
            finally {
                busy = false
                if (op == "restore") {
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
    val threads = remember(state) {
        val rows = state?.optJSONArray("threads")
        List(rows?.length() ?: 0) { i ->
            val r = rows!!.getJSONObject(i)
            MacThread(r.getString("id"), r.getString("title"), r.optString("sid"), r.optBoolean("active"),
                sections.find { it.id == r.optString("sectionId") }, r.optLong("position", Long.MAX_VALUE))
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
        ThreadMenu(row, sections, online && !busy,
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
    val hidden = restoringCopies(restoring ?: restored, visible)
    val feed = aggregateFeed(threads, visible.keys - hidden, query, filters, tab)
    if (query.isBlank()) PeakHeader(status, online) { trigger++ }
    FeedTabs(feed, tab) { tab = it }
    if (busy && restoring == null && offer == null) LinearProgressIndicator(Modifier.fillMaxWidth())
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
    val pendingErase = challenge
    (pendingErase?.first ?: confirm)?.let { row ->
        fun dismiss() {
            challenge = null
            confirm = null
        }
        MacRemovalDialog(
            title = row.title,
            synced = row.sid.isNotBlank(),
            online = online,
            busy = busy,
            confirmingErase = pendingErase != null,
            onDismiss = ::dismiss,
            onRemoveSync = { dismiss(); action(row, "remove") },
            onRequestErase = { dismiss(); action(row, "erase-request") },
            onErase = {
                if (pendingErase != null) {
                    dismiss()
                    action(row, "erase", pendingErase.second)
                }
            },
        )
    }
    offer?.let { update ->
        fun later() {
            prefs.edit().putLong("later",System.currentTimeMillis()+86400000).apply()
            offer=null
        }
        var percent by remember(update.optInt("code")) { mutableIntStateOf(-1) }
        var expanded by remember { mutableStateOf(false) }
        var error by remember { mutableStateOf(false) }
        val notes = update.optString("notes")
        if (percent >= 0) {
            UpdateProgress(percent)
            return@let
        }
        AlertDialog(
            onDismissRequest = { later() },
            containerColor = MaterialTheme.colorScheme.surface,
            title = {
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    app.hapi.companion.ui.components.PeakMark(Modifier.size(42.dp))
                    Text("发现新版本", style = MaterialTheme.typography.titleLarge,
                        fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)
                }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (error) Text("下载或校验失败，请重试", color = MaterialTheme.colorScheme.error)
                    else if (!expanded) Text(notes.substringBefore("。").substringBefore("\n").take(36).ifBlank { "体验最新改进" })
                    TextButton(onClick = { expanded = !expanded }, contentPadding = PaddingValues(0.dp)) {
                        Text(if (expanded) "收起详情" else "更新详情", style = MaterialTheme.typography.labelMedium)
                    }
                    if (expanded) Text(update.optString("name") + "\n" + notes, style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                Button(enabled = !busy, onClick = {
                    busy = true
                    percent = 0
                    error = false
                    scope.launch {
                        try { installUpdate(context, api, update) { percent = it }; offer = null }
                        catch (e: CancellationException) { throw e }
                        catch (_: Exception) { error = true }
                        finally { busy = false; percent = -1 }
                    }
                }) { Text(if (error) "重试" else "立即更新") }
            },
            dismissButton = { TextButton(onClick = { later() }) { Text("稍后") } },
        )
    }
    return HomeFeed(feed, tab, empty, { reload++ }, hidden, state == null && !failed && !fallback) { item ->
        MacRow(item, online, busy, failed,
            restore = { action(item, "restore") },
            remove = { confirm = item },
            open = { open(item.sid) }, manage = { managing = item },
            badge = if (online) sessions[item.sid]?.turnBadge(outcomes[item.sid to idle[item.sid]]) else null,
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
            thread.put("sid", sid).put("active", true)
            break
        }
    }
    return updated
}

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
    val card: @Composable (MacThread, Boolean) -> Unit,
)

@Composable
internal fun PeakPanel(
    api: HapiApi, open: (String) -> Unit, visibleIds: Set<String>,
    query: String, filters: Boolean, refresh: () -> Unit,
): HomeFeed {
    var tab by remember { mutableStateOf(FeedTab.All) }
    var reload by remember { mutableIntStateOf(0) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf<JSONObject?>(null) }
    var failed by remember { mutableStateOf(false) }
    var releasing by remember { mutableStateOf<MacThread?>(null) }
    var confirm by remember { mutableStateOf<MacThread?>(null) }
    var offer by remember { mutableStateOf<JSONObject?>(null) }
    var busy by remember { mutableStateOf(false) }
    var trigger by remember { mutableIntStateOf(0) }
    var lastCheck by remember { mutableIntStateOf(0) }
    val prefs = remember { context.getSharedPreferences("peak", Context.MODE_PRIVATE) }
    fun notify(text: String) = Toast.makeText(context,text,Toast.LENGTH_LONG).show()
    LaunchedEffect(api, trigger, reload) {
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
    fun action(row: MacThread, op: String) {
        busy = true
        scope.launch {
            try {
                val result = JSONObject(api.peakAction(op,row.id))
                state = JSONObject(api.peakStatus())
                refresh()
                if (!result.optBoolean("ok")) notify(result.optString("error","操作失败"))
                else if (op == "restore") {
                    open(result.getString("sid"))
                } else if (op == "release") notify("手机已断开，历史记录已保留") else notify("已移除服务器正文，Mac 原记录仍在")
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { notify("未确认结果，请等待列表刷新后重试") }
            finally { busy = false }
        }
    }
    val online = !failed && state?.optBoolean("online") == true
    val status = when {
        failed -> "网络重连中"
        state == null -> "正在连接"
        online -> "Mac 在线"
        else -> "Mac 离线"
    }
    val threads = remember(state) {
        val rows = state?.optJSONArray("threads")
        List(rows?.length() ?: 0) { i ->
            val r = rows!!.getJSONObject(i)
            MacThread(r.getString("id"), r.getString("title"), r.optString("sid"), r.optBoolean("active"))
        }
    }
    val feed = aggregateFeed(threads, visibleIds, query, filters, tab)
    if (query.isBlank()) PeakHeader(status, online) { trigger++ }
    FeedTabs(feed, tab) { tab = it }
    if ((busy && offer == null) || (state == null && !failed)) LinearProgressIndicator(Modifier.fillMaxWidth())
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
    releasing?.let { row ->
        AlertDialog(onDismissRequest={releasing=null},title={Text("释放会话？")},
            text={Text("断开手机对这段会话的控制，保留两端历史。回到 Mac 后可点「重试」。")},
            confirmButton={TextButton(onClick={releasing=null;action(row,"release")}) { Text("释放") }},
            dismissButton={TextButton(onClick={releasing=null}) { Text("取消") }})
    }
    confirm?.let { row ->
        AlertDialog(onDismissRequest={confirm=null},title={Text("移除同步？")},
            text={Text("从服务器删除「"+row.title+"」的会话正文。保留标题和 Mac 原记录，以后可以重新恢复。")},
            confirmButton={TextButton(onClick={confirm=null;action(row,"remove")}) { Text("移除") }},
            dismissButton={TextButton(onClick={confirm=null}) { Text("取消") }})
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
        val installing = percent >= 0
        AlertDialog(
            onDismissRequest = { if (!installing) later() },
            title = { Text(if (installing) "正在更新" else "发现新版本", style = MaterialTheme.typography.titleLarge) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (installing) {
                        if (percent == 100) {
                            Text("正在校验安装包…")
                            LinearProgressIndicator(Modifier.fillMaxWidth())
                        } else {
                            Text("下载中  $percent%")
                            LinearProgressIndicator(progress = { percent / 100f }, modifier = Modifier.fillMaxWidth())
                        }
                    } else {
                        if (error) Text("下载或校验失败，请重试", color = MaterialTheme.colorScheme.error)
                        else Text(notes.substringBefore("。").substringBefore("\n").take(36).ifBlank { "体验最新改进" })
                        TextButton(onClick = { expanded = !expanded }, contentPadding = PaddingValues(0.dp)) {
                            Text(if (expanded) "收起详情" else "更新详情", style = MaterialTheme.typography.labelMedium)
                        }
                        if (expanded) Text(update.optString("name") + "\n" + notes, style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                if (!installing) Button(enabled = !busy, onClick = {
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
            dismissButton = { if (!installing) TextButton(onClick = { later() }) { Text("稍后") } },
        )
    }
    return HomeFeed(feed, tab, empty, { reload++ }) { item, native ->
        MacRow(item, native, online, busy, failed,
            restore = { action(item, "restore") },
            release = { releasing = item },
            remove = { confirm = item },
            open = { open(item.sid) })
    }
}

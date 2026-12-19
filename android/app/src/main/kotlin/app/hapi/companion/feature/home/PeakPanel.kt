package app.hapi.companion.feature.home

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import app.hapi.companion.BuildConfig
import app.hapi.data.api.HapiApi
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.*
import org.json.JSONObject

@Suppress("DEPRECATION")
private suspend fun installUpdate(ctx: Context, api: HapiApi, update: JSONObject) {
    val pm = ctx.packageManager
    val code = update.getInt("code")
    check(code > BuildConfig.VERSION_CODE)
    val apk = withContext(Dispatchers.IO) {
        val dir = File(ctx.cacheDir, "peak-updates").apply { mkdirs() }
        val file = File(dir, "peak-$code.apk")
        val hash = update.getString("sha256")
        fun valid() = file.exists() && MessageDigest.getInstance("SHA-256").digest(file.readBytes())
            .joinToString("") { "%02x".format(it) } == hash
        if (!valid()) api.peakDownload(file, code)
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

@Composable
internal fun PeakPanel(api: HapiApi, open: (String) -> Unit, refresh: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var expanded by remember { mutableStateOf(false) }
    var search by remember { mutableStateOf("") }
    var state by remember { mutableStateOf<JSONObject?>(null) }
    var failed by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf<JSONObject?>(null) }
    var offer by remember { mutableStateOf<JSONObject?>(null) }
    var busy by remember { mutableStateOf(false) }
    var trigger by remember { mutableIntStateOf(0) }
    var lastCheck by remember { mutableIntStateOf(0) }
    val prefs = remember { context.getSharedPreferences("peak", Context.MODE_PRIVATE) }
    fun notify(text: String) = Toast.makeText(context,text,Toast.LENGTH_LONG).show()
    LaunchedEffect(api, trigger, expanded) {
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
                delay(if (expanded) 3000L else 10000L)
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                failed = true
                delay(retry)
                retry = (retry * 2).coerceAtMost(15000)
            }
        }
    }
    fun action(row: JSONObject, op: String) {
        busy = true
        scope.launch {
            try {
                val result = JSONObject(api.peakAction(op,row.getString("id")))
                state = JSONObject(api.peakStatus())
                refresh()
                if (!result.optBoolean("ok")) notify(result.optString("error","操作失败"))
                else if (op == "restore") {
                    expanded = false
                    open(result.getString("sid"))
                } else notify("已移除服务器正文，Mac 原记录仍在")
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
    Row(Modifier.fillMaxWidth().padding(horizontal=12.dp),horizontalArrangement=Arrangement.SpaceBetween) {
        TextButton(onClick={expanded=true}) { Text("Mac 会话  ·  $status") }
        TextButton(onClick={trigger++}) { Text("检查更新") }
    }
    if (expanded) Dialog(onDismissRequest={expanded=false},properties=DialogProperties(usePlatformDefaultWidth=false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.safeDrawingPadding().padding(horizontal=18.dp)) {
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
                    Text("Mac 会话",Modifier.padding(top=12.dp),style=MaterialTheme.typography.titleLarge)
                    TextButton(onClick={expanded=false}) { Text("返回") }
                }
                Text(status + " · 恢复时才会同步对话正文",style=MaterialTheme.typography.bodySmall)
                OutlinedTextField(value=search,onValueChange={search=it},singleLine=true,
                    modifier=Modifier.fillMaxWidth().padding(vertical=12.dp),placeholder={Text("搜索会话名称")})
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                val rows = state?.optJSONArray("threads")
                val visible = (0 until (rows?.length() ?: 0)).map { rows!!.getJSONObject(it) }
                    .filter { it.getString("title").contains(search.trim(),ignoreCase=true) }
                if (visible.isEmpty()) Text(if (failed) "正在重试连接…" else if (search.isBlank()) "暂无会话" else "没有匹配的会话")
                LazyColumn {
                    items(visible,key={it.getString("id")}) { row ->
                        val sid = row.optString("sid")
                        val active = row.optBoolean("active")
                        Column(Modifier.padding(vertical=10.dp)) {
                            Text(row.getString("title"),style=MaterialTheme.typography.titleMedium)
                            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
                                Text(if (sid.isEmpty()) "仅 Mac" else if (active) "已同步" else "已断开",
                                    Modifier.padding(top=14.dp),style=MaterialTheme.typography.bodySmall)
                                Row {
                                    if (sid.isNotEmpty()) {
                                        TextButton(enabled=!busy && !failed,onClick={confirm=row}) { Text("移除同步") }
                                        TextButton(enabled=!busy,onClick={expanded=false;open(sid)}) { Text("查看") }
                                    }
                                    if (!active) TextButton(enabled=online && !busy,onClick={action(row,"restore")}) { Text("恢复") }
                                }
                            }
                        }
                        HorizontalDivider()
                    }
                }
            }
        }
    }
    confirm?.let { row ->
        AlertDialog(onDismissRequest={confirm=null},title={Text("移除同步？")},
            text={Text("从服务器删除「"+row.getString("title")+"」的会话正文。保留标题和 Mac 原记录，以后可以重新恢复。")},
            confirmButton={TextButton(onClick={confirm=null;action(row,"remove")}) { Text("移除") }},
            dismissButton={TextButton(onClick={confirm=null}) { Text("取消") }})
    }
    offer?.let { update ->
        fun later() {
            prefs.edit().putLong("later",System.currentTimeMillis()+86400000).apply()
            offer=null
        }
        AlertDialog(onDismissRequest={if (!busy) later()},title={Text("发现新版 "+update.optString("name"))},
            text={Text(if (busy) "正在下载并校验安装包…" else update.optString("notes"))},
            confirmButton={TextButton(enabled=!busy,onClick={
                busy=true
                scope.launch {
                    try { installUpdate(context,api,update); offer=null }
                    catch (e: CancellationException) { throw e }
                    catch (_: Exception) { notify("安装包下载或校验失败，请重试") }
                    finally { busy=false }
                }
            }) { Text("下载并安装") }},
            dismissButton={TextButton(enabled=!busy,onClick={later()}) { Text("稍后提醒") }})
    }
}

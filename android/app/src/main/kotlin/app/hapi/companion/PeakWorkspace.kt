package app.hapi.companion

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONObject

@Composable
internal fun PeakWorkspace(
    request: suspend (String) -> String, back: () -> Unit, advanced: () -> Unit, open: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var page by remember { mutableStateOf(JSONObject()) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var dialog by remember { mutableStateOf("") }
    var name by remember { mutableStateOf("") }
    val root = page.optString("root")
    val path = page.optString("path")
    val projects = page.optJSONArray("projects")
    val folders = page.optJSONArray("folders")
    val colors = MaterialTheme.colorScheme
    fun run(op: String, id: String = root, dir: String = path) {
        if (busy) return
        busy = true
        error = ""
        val payload = JSONObject().put("op", op).put("root", id).put("path", dir)
            .put("name", name.trim()).put("key", java.util.UUID.randomUUID().toString()).toString()
        scope.launch {
            try {
                val result = JSONObject(request(payload))
                when {
                    !result.optBoolean("ok") -> error = result.optString("error", "请刷新后重试")
                    op == "start" -> open(result.getString("sid"))
                    else -> page = result
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                error = "未收到 Mac 回复。请先刷新列表，确认操作结果。"
            } finally {
                busy = false
            }
        }
    }
    LaunchedEffect(Unit) { run("list") }
    BackHandler(enabled = busy || path.isNotEmpty()) {
        if (!busy) run("list", root, path.substringBeforeLast('/', ""))
    }
    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 20.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = back, enabled = !busy) { Text("取消") }
            Spacer(Modifier.weight(1f))
            TextButton(onClick = advanced, enabled = !busy) { Text("其他运行器") }
        }
        Text("新建对话", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Text("Mac 本机  /  Codex", color = colors.primary, modifier = Modifier.padding(vertical = 8.dp))
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (error.isNotEmpty()) {
            Text(error, color = colors.error)
            TextButton(onClick = { run("list", "", "") }, enabled = !busy) { Text("刷新项目") }
        }
        key(root, path) {
            LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                item {
                    WorkspaceRow("普通对话", "文稿 / Codex", root.isEmpty(), !busy) { run("list", "", "") }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("我的项目", Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                        TextButton(enabled = !busy, onClick = { run("list") }) { Text("刷新") }
                    }
                    if (!busy && projects?.length() == 0) Text("暂无本机项目，可将下方目录设为项目。", style = MaterialTheme.typography.bodySmall)
                }
                items(projects?.length() ?: 0) { i ->
                    val p = projects!!.getJSONObject(i)
                    WorkspaceRow(p.getString("name"), p.getString("label"), root == p.getString("id"), !busy) {
                        run("list", p.getString("id"), "")
                    }
                }
                if (page.has("label")) {
                    item {
                        HorizontalDivider(Modifier.padding(top = 12.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("工作目录", Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                            TextButton(onClick = { name = ""; dialog = "folder" }, enabled = !busy) { Text("＋ 文件夹") }
                        }
                        Text(page.getString("label"), color = colors.primary, style = MaterialTheme.typography.bodyMedium)
                        if (path.isNotEmpty()) {
                            TextButton(enabled = !busy, onClick = { run("list", root, path.substringBeforeLast('/', "")) }) { Text("↑  上一级") }
                            if (root.isEmpty()) TextButton(enabled = !busy, onClick = {
                                name = path.substringAfterLast('/'); dialog = "project"
                            }) { Text("将此目录设为 Codex 项目") }
                        }
                    }
                    items(folders?.length() ?: 0) { i ->
                        val folder = folders!!.getString(i)
                        WorkspaceRow(folder, "", false, !busy) { run("list", root, listOf(path, folder).filter { it.isNotEmpty() }.joinToString("/")) }
                    }
                    if (page.optBoolean("more")) item { Text("仅显示前 500 个目录") }
                }
            }
        }
        Text(page.optString("label"), Modifier.padding(vertical = 8.dp), style = MaterialTheme.typography.labelMedium)
        Button(enabled = !busy && page.has("label"), onClick = { run("start") },
            modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp).heightIn(min = 52.dp)) {
            Text(if (busy) "正在连接 Mac…" else "在此新建对话")
        }
    }
    if (dialog.isNotEmpty()) AlertDialog(
        onDismissRequest = { dialog = "" },
        title = { Text(if (dialog == "folder") "新建文件夹" else "创建 Codex 项目") },
        text = { OutlinedTextField(name, { name = it }, singleLine = true, label = { Text("名称") }) },
        confirmButton = { TextButton(enabled = name.isNotBlank(), onClick = { run(dialog); dialog = "" }) { Text("创建") } },
        dismissButton = { TextButton(onClick = { dialog = "" }) { Text("取消") } },
    )
}

@Composable
private fun WorkspaceRow(title: String, subtitle: String, selected: Boolean, enabled: Boolean, click: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(onClick = click, enabled = enabled, shape = RoundedCornerShape(16.dp),
        color = if (selected) colors.primaryContainer else colors.surfaceVariant.copy(alpha = .4f)) {
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, fontWeight = FontWeight.Medium)
                if (subtitle.isNotEmpty()) Text(subtitle, style = MaterialTheme.typography.bodySmall)
            }
            Text(if (selected) "✓" else "›", color = colors.primary)
        }
    }
}

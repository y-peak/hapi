package app.hapi.companion

import app.hapi.companion.ui.theme.TintTile
import app.hapi.companion.ui.theme.Wash
import androidx.activity.compose.BackHandler
import app.hapi.companion.ui.components.ActionGlyph
import app.hapi.companion.ui.components.ActionIcon
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONObject

private enum class Picker { None, Location, Project, Create, Browse, Source }
private data class Place(val root: String = "", val path: String = "", val label: String = "~/Documents/Codex")
private val placeSaver = listSaver<Place, String>(
    save = { listOf(it.root, it.path, it.label) },
    restore = { Place(it[0], it[1], it[2]) },
)

private fun JSONObject.place() = Place(optString("root", optString("id")), optString("path"), getString("label"))
private fun JSONObject.rows(key: String): List<JSONObject> {
    val array = optJSONArray(key) ?: return emptyList()
    return List(array.length()) { array.getJSONObject(it) }
}

@Composable
internal fun PeakWorkspace(
    request: suspend (String) -> String, back: () -> Unit, advanced: () -> Unit, open: (String, String) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(Modifier.fillMaxSize(), color = colors.background, contentColor = colors.onBackground) {
        WorkspaceContent(request, back, advanced, open)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun WorkspaceContent(
    request: suspend (String) -> String, back: () -> Unit, advanced: () -> Unit, open: (String, String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var page by remember { mutableStateOf(JSONObject()) }
    var chosen by rememberSaveable(stateSaver = placeSaver) { mutableStateOf(Place()) }
    var source by remember { mutableStateOf<Place?>(null) }
    var picker by remember { mutableStateOf(Picker.None) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var query by remember(picker) { mutableStateOf("") }
    var folder by remember { mutableStateOf<String?>(null) }
    var projectName by remember { mutableStateOf("") }
    var memory by rememberSaveable { mutableStateOf(MemoryMode.Follow) }
    var message by rememberSaveable { mutableStateOf("") }
    var atRoots by remember { mutableStateOf(true) }
    val projects = remember(page) { page.rows("projects") }
    val locations = remember(page) { page.rows("locations") }
    val project = projects.find { it.optString("id") == chosen.root }
    val colors = MaterialTheme.colorScheme
    val viewing = picker == Picker.Browse || picker == Picker.Source
    val current = if (page.has("label")) page.place() else Place()
    val ready = page.has("label")
    fun run(op: String, place: Place = Place(), name: String = "") {
        if (busy) return
        busy = true
        error = ""
        val input = JSONObject().put("op", op).put("root", place.root).put("path", place.path)
            .apply { if (op == "start") put("memory", memory.wire) }
            .put("name", name.trim()).put("key", java.util.UUID.randomUUID().toString()).toString()
        scope.launch {
            try {
                val result = JSONObject(request(input))
                when {
                    !result.optBoolean("ok") -> error = result.optString("error", "请刷新后重试")
                    op == "start" -> open(result.getString("sid"), message.trim())
                    else -> {
                        page = result
                        query = ""
                        if (viewing) atRoots = false
                        if (op == "project") {
                            chosen = result.place()
                            picker = Picker.None
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                error = "未收到 Mac 回复，请检查连接后刷新列表。"
            } finally {
                busy = false
            }
        }
    }
    fun browse(target: Picker) {
        atRoots = true
        error = ""
        picker = target
    }
    fun close() {
        if (busy) return
        error = ""
        picker = if (picker == Picker.Source) Picker.Create else Picker.None
    }
    fun up() {
        query = ""
        error = ""
        if (current.path.isEmpty()) atRoots = true
        else run("list", current.copy(path = current.path.substringBeforeLast('/', "")))
    }
    fun matches(text: String) = text.contains(query.trim(), ignoreCase = true)
    LaunchedEffect(Unit) { run("list") }
    BackHandler(enabled = busy) {}
    Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding().padding(horizontal = 14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(enabled = !busy, onClick = back) { Glyph(R.drawable.ic_sym_close, "关闭") }
            Text("新建对话", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            IconButton(enabled = !busy, onClick = { run("list") }) { Glyph(R.drawable.ic_sym_refresh, "刷新") }
        }
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                app.hapi.companion.ui.components.PeakMark(Modifier.padding(bottom = 16.dp))
                Text("想做点什么？", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
                FilledTonalButton(enabled = ready && !busy, onClick = { browse(Picker.Browse) }, modifier = Modifier.padding(top = 12.dp)) {
                    FolderIcon()
                    Spacer(Modifier.width(8.dp))
                    Text(if (chosen == Place()) "浏览 Mac 文件夹" else chosen.label,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (error.isNotEmpty() && picker == Picker.None) Text(error, color = colors.error)
        Surface(Modifier.padding(start = 14.dp), color = colors.surfaceContainer,
            shape = RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(enabled = !busy, onClick = { picker = Picker.Location }) {
                    FolderIcon(computer = true)
                    Text("  此计算机", color = colors.onSurface)
                }
                TextButton(enabled = ready && !busy, onClick = { picker = Picker.Project },
                    modifier = Modifier.weight(1f, fill = false)) {
                    FolderIcon()
                    Text("  " + (project?.optString("name") ?: "选择项目"), maxLines = 1,
                        overflow = TextOverflow.Ellipsis, color = colors.onSurfaceVariant)
                }
            }
        }
        if (ready) {
            MemoryEntry(request, MemoryTarget(), newMode = memory,
                onRetrySuccess = { previous -> if (error == previous) error = "" },
                onChoose = { if (!busy) memory = it })
            Spacer(Modifier.height(6.dp))
        }
        Surface(Modifier.fillMaxWidth().padding(bottom = 10.dp), color = colors.surface, shadowElevation = 2.dp,
            border = androidx.compose.foundation.BorderStroke(1.dp, colors.outlineVariant), shape = RoundedCornerShape(24.dp)) {
            Column(Modifier.padding(14.dp)) {
                BasicTextField(message, { message = it }, Modifier.fillMaxWidth().heightIn(min = 54.dp),
                    enabled = !busy, maxLines = 5, cursorBrush = SolidColor(colors.primary),
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.onSurface),
                    decorationBox = { field ->
                        Box {
                            if (message.isEmpty()) Text("和 Codex 一起工作", color = colors.onSurfaceVariant)
                            field()
                        }
                    })
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { browse(Picker.Browse) }, enabled = ready && !busy,
                        modifier = Modifier.weight(1f, fill = false)) {
                        FolderIcon()
                        Text("  " + chosen.label.substringAfterLast('/'), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    if (message.isBlank()) {
                        Button(enabled = ready && !busy, onClick = { run("start", chosen) }) { Text("开始对话") }
                    } else {
                        FilledIconButton(enabled = ready && !busy, onClick = { run("start", chosen) }) {
                            Glyph(R.drawable.ic_sym_arrow_upward, "新建并发送")
                        }
                    }
                }
            }
        }
    }
    if (picker != Picker.None) {
        val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true,
            confirmValueChange = { !busy || it != SheetValue.Hidden })
        ModalBottomSheet(onDismissRequest = { close() }, sheetState = sheet,
            shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp)) {
            Column(Modifier.fillMaxWidth().imePadding().padding(horizontal = 20.dp).padding(bottom = 16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(when (picker) {
                        Picker.Location -> "工作位置"
                        Picker.Project -> "选择项目"
                        Picker.Create -> "创建项目"
                        Picker.Source -> "源文件夹"
                        else -> "浏览 Mac 文件夹"
                    }, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                    IconButton(enabled = !busy, onClick = { close() }) { Glyph(R.drawable.ic_sym_close, "关闭") }
                }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (error.isNotEmpty()) Text(error, color = colors.error)
                if (picker == Picker.Create) {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        Spacer(Modifier.height(10.dp))
                        OutlinedTextField(projectName, { projectName = it }, Modifier.fillMaxWidth(), enabled = !busy,
                            leadingIcon = { FolderIcon() }, placeholder = { Text("项目名称") },
                            singleLine = true, shape = RoundedCornerShape(16.dp))
                        Text("源文件夹", Modifier.padding(vertical = 16.dp), fontWeight = FontWeight.SemiBold)
                        OutlinedCard(modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp)) {
                            Column(Modifier.fillMaxWidth().padding(18.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(source?.label ?: "在此电脑上添加文件夹", maxLines = 3, overflow = TextOverflow.Ellipsis)
                                FilledTonalButton(enabled = !busy, onClick = { browse(Picker.Source) }) {
                                    FolderIcon()
                                    Text(if (source == null) "  添加" else "  更换")
                                }
                            }
                        }
                        Row(Modifier.fillMaxWidth().padding(top = 18.dp), horizontalArrangement = Arrangement.End) {
                            TextButton(enabled = !busy, onClick = { close() }) { Text("取消") }
                            Button(enabled = !busy && source != null && projectName.isNotBlank(),
                                onClick = { source?.let { run("project", it, projectName) } }) { Text("创建项目") }
                        }
                    }
                } else {
                    OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().padding(vertical = 8.dp),
                        placeholder = { Text(when (picker) {
                            Picker.Project -> "搜索项目"
                            Picker.Location -> "搜索工作位置"
                            else -> "搜索当前目录"
                        }) }, singleLine = true, leadingIcon = { Glyph(R.drawable.ic_sym_search) },
                        shape = RoundedCornerShape(16.dp))
                    if (viewing && !atRoots) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TextButton(enabled = !busy, onClick = { up() }) { Text("↑ 上一级") }
                            Text(current.label, Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    key(picker, current, atRoots, query) {
                        LazyColumn(Modifier.weight(1f, fill = false).fillMaxWidth()) {
                            when (picker) {
                                Picker.Location -> {
                                    if (matches("此计算机 Mac")) item { PickRow("此计算机", "Mac", true, true) { close() } }
                                    if (matches("浏览文件夹")) item { PickRow("浏览文件夹") { browse(Picker.Browse) } }
                                    if (matches("其他运行器")) item { PickRow("其他运行器", computer = true) { advanced() } }
                                }
                                Picker.Project -> {
                                    val filtered = projects.filter { matches(it.getString("name")) || matches(it.getString("label")) }
                                    if (filtered.isEmpty()) item { Text("未找到项目", Modifier.padding(vertical = 16.dp), color = colors.onSurfaceVariant) }
                                    items(filtered, key = { it.getString("id") }) { row ->
                                        ProjectRow(row.getString("name"), row.getString("label"), row.getString("id") == chosen.root) {
                                            chosen = row.place()
                                            close()
                                        }
                                    }
                                }
                                else -> if (atRoots) {
                                    items(locations.filter { matches(it.getString("name")) || matches(it.getString("label")) }) { row ->
                                        PickRow(row.getString("name"), row.getString("label"), enabled = !busy) { run("list", row.place()) }
                                    }
                                } else {
                                    val array = page.getJSONArray("folders")
                                    val dirs = List(array.length()) { array.getString(it) }.filter(::matches)
                                    if (dirs.isEmpty()) item { Text("没有匹配的子文件夹", Modifier.padding(16.dp), color = colors.onSurfaceVariant) }
                                    items(dirs) { dir ->
                                        PickRow(dir, enabled = !busy) {
                                            run("list", current.copy(path = if (current.path.isEmpty()) dir else current.path + "/" + dir))
                                        }
                                    }
                                    if (page.optBoolean("more")) item { Text("仅显示前 3000 项") }
                                }
                            }
                        }
                    }
                    if (picker == Picker.Project) {
                        HorizontalDivider()
                        PickRow("新建项目", icon = R.drawable.ic_sym_add) {
                            source = chosen.takeIf { project == null && chosen != Place() }
                            projectName = source?.label?.substringAfterLast('/') ?: ""
                            picker = Picker.Create
                        }
                        PickRow("不在项目中工作", checked = project == null, icon = R.drawable.ic_sym_close) {
                            chosen = Place()
                            close()
                        }
                    } else if (viewing && !atRoots) {
                        HorizontalDivider()
                        Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                            TextButton(enabled = !busy, onClick = { folder = "" }) { Text("＋ 新建文件夹") }
                            Button(enabled = !busy && page.optBoolean("selectable"), onClick = {
                                if (picker == Picker.Source) {
                                    source = current
                                    if (projectName.isBlank()) projectName = current.label.substringAfterLast('/')
                                } else chosen = current
                                close()
                            }) { Text("选择此文件夹") }
                        }
                    }
                }
            }
        }
    }
    folder?.let { name ->
        AlertDialog(onDismissRequest = { folder = null }, title = { Text("新建文件夹") },
            text = { OutlinedTextField(name, { folder = it }, singleLine = true, placeholder = { Text("文件夹名称") }) },
            confirmButton = { TextButton(enabled = name.isNotBlank(), onClick = { folder = null; run("folder", current, name) }) { Text("创建") } },
            dismissButton = { TextButton(onClick = { folder = null }) { Text("取消") } })
    }
}

@Composable
private fun Glyph(id: Int, label: String? = null) {
    Icon(painterResource(id), label, Modifier.size(21.dp))
}

@Composable
internal fun FolderIcon(computer: Boolean = false) {
    if (computer) {
        Icon(painterResource(R.drawable.ic_peak_devices), null, Modifier.size(22.dp))
    } else {
        ActionIcon(ActionGlyph.Files, Modifier.size(21.dp))
    }
}

@Composable
private fun PickRow(title: String, subtitle: String = "", checked: Boolean = false,
    computer: Boolean = false, enabled: Boolean = true, icon: Int? = null, action: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(enabled = enabled, onClick = action).padding(vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically) {
        TintTile(when { computer -> Wash.Iris; checked -> Wash.Mint; icon != null -> Wash.Rose; else -> Wash.Sky }) {
            if (icon != null) Glyph(icon) else FolderIcon(computer)
        }
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (subtitle.isNotEmpty()) Text(subtitle, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (checked) Glyph(R.drawable.ic_sym_check) else if (icon == null) Glyph(R.drawable.ic_sym_chevron_right)
    }
}

@Composable
internal fun ProjectRow(title: String, path: String, checked: Boolean, onSelect: () -> Unit) {
    var expanded by rememberSaveable(path) { mutableStateOf(false) }
    val angle by androidx.compose.animation.core.animateFloatAsState(
        targetValue = if (expanded) 90f else 0f, label = "projectPath",
    )
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        Row(Modifier.weight(1f).clickable(onClick = onSelect).padding(vertical = 9.dp),
            verticalAlignment = Alignment.Top) {
            TintTile(if (checked) Wash.Mint else Wash.Sky) { FolderIcon() }
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Box(Modifier.heightIn(min = 36.dp), contentAlignment = Alignment.CenterStart) {
                    Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                if (expanded) Text(path, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (checked) Box(Modifier.height(36.dp), contentAlignment = Alignment.Center) {
                Glyph(R.drawable.ic_sym_check)
            }
        }
        IconButton(onClick = { expanded = !expanded }, modifier = Modifier.padding(top = 3.dp)) {
            Icon(painterResource(R.drawable.ic_sym_chevron_right),
                if (expanded) "收起项目路径" else "展开项目路径", Modifier.size(21.dp).rotate(angle))
        }
    }
}

package app.hapi.companion

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.hapi.companion.ui.components.ActionGlyph
import app.hapi.companion.ui.components.ActionIcon
import app.hapi.companion.ui.theme.TintTile
import app.hapi.companion.ui.theme.Wash
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONObject

internal typealias MemoryRequest = suspend (String) -> String

internal enum class MemoryMode(val wire: String, val label: String, val detail: String) {
    Follow("default", "跟随默认", ""),
    Both("all", "检索与整理", "检索已有记忆，也保存新要点"),
    Read("read", "仅检索", "可查已有记忆，不保存新要点"),
    Write("write", "仅整理", "只保存新要点，不检索已有记忆"),
    Off("off", "已关闭", "不检索长期记忆，也不保存新要点");

    companion object {
        fun parse(value: String) = entries.first { it.wire == value }
    }
}

internal data class MemoryTarget(val tid: String? = null, val sid: String? = null) {
    init {
        require(tid == null || tid.isNotBlank())
        require(sid == null || sid.isNotBlank())
        require(tid == null || sid == null)
    }
    val global get() = tid == null && sid == null

    fun payload(choice: MemoryMode?, revision: String?): String {
        require((choice == null) == (revision == null))
        require(!global || choice != MemoryMode.Follow)
        return JSONObject().apply {
            put("key", UUID.randomUUID().toString())
            put("op", if (choice == null) "memory-get" else "memory-set")
            if (sid != null) put("sid", sid) else put("tid", tid.orEmpty())
            if (choice != null) {
                put("mode", choice.wire)
                put("revision", revision)
            }
        }.toString()
    }
}

private data class Policy(val mode: MemoryMode, val default: MemoryMode, val revision: String)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MemoryEntry(
    request: MemoryRequest,
    target: MemoryTarget,
    enabled: Boolean = true,
    newMode: MemoryMode? = null,
    onRetrySuccess: (String) -> Unit = {},
    onChoose: ((MemoryMode) -> Unit)? = null,
) {
    val global = target.global && newMode == null
    val title = if (global) "长期记忆默认值" else "会话记忆"
    val colors = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    var policy by remember(target) { mutableStateOf<Policy?>(null) }
    var error by remember(target) { mutableStateOf<String?>(null) }
    var open by remember(target) { mutableStateOf(false) }
    var busy by remember(target) { mutableStateOf(false) }
    var draft by remember(target) { mutableStateOf(MemoryMode.Follow) }
    val selected = newMode ?: policy?.mode
    suspend fun load(save: MemoryMode? = null) {
        if (busy) return
        busy = true
        val previous = error
        error = null
        try {
            val result = JSONObject(request(target.payload(save, if (save != null) policy?.revision else null)))
            if (!result.optBoolean("ok")) {
                error = result.optString("error", "Mac 未确认，请重新读取")
                policy = null
                return
            }
            val fallback = MemoryMode.parse(result.getString("default"))
            val mode = if (target.global) fallback else MemoryMode.parse(result.getString("mode"))
            policy = Policy(mode, fallback, result.getString("revision"))
            draft = newMode ?: mode
            if (save != null) open = false
            if (previous != null) onRetrySuccess(previous)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            policy = null
            error = "无法确认 Mac 记忆设置，请检查连接后重新读取"
        } finally {
            busy = false
        }
    }
    LaunchedEffect(target, enabled) { if (enabled) load() }
    val note = when {
        !enabled -> "暂不可用"
        error != null -> "重试"
        selected == MemoryMode.Follow -> policy?.let { "默认 · ${it.default.label}" } ?: "跟随默认"
        else -> selected?.label ?: "读取中"
    }
    Surface(shape = RoundedCornerShape(16.dp), color = colors.surface) {
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp)
            .clickable(enabled = enabled, role = Role.Button) {
                draft = selected ?: MemoryMode.Follow
                open = true
                if (error != null) scope.launch { load() }
            }.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            TintTile(Wash.Sky, Modifier.size(38.dp)) { ActionIcon(ActionGlyph.Memory, Modifier.size(24.dp)) }
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Text(note, style = MaterialTheme.typography.bodySmall, color = colors.primary)
        }
    }
    if (!open) return
    ModalBottomSheet(onDismissRequest = { if (!busy) open = false }, containerColor = colors.surface) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)
            .navigationBarsPadding().padding(bottom = 16.dp)) {
            Text(title, style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(10.dp))
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (error != null) {
                Text(error.orEmpty(), color = colors.error)
                TextButton(onClick = { scope.launch { load() } }, enabled = !busy) { Text("重新读取") }
            } else if (policy != null) {
                MemoryMode.entries.filterNot { global && it == MemoryMode.Follow }.forEach { mode ->
                    val checked = mode == draft
                    Surface(shape = RoundedCornerShape(15.dp),
                        color = if (checked) colors.primaryContainer else colors.surface) {
                        Row(Modifier.fillMaxWidth().selectable(selected = checked, enabled = !busy, role = Role.RadioButton) { draft = mode }
                            .padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(mode.label, style = MaterialTheme.typography.titleMedium)
                                Text(mode.detail.ifEmpty { "当前默认 · ${policy?.default?.label}" },
                                    style = MaterialTheme.typography.bodySmall)
                            }
                            RadioButton(checked, onClick = null, enabled = !busy)
                        }
                    }
                }
                Text(when {
                    global -> "用于新会话及跟随默认的会话，单独设置不受影响。"
                    newMode != null -> "仅用于本次新建的会话，从第一轮生效。"
                    else -> "手机与 Mac 共用。关闭不删除已有记忆，重新开启不补录。"
                }, Modifier.padding(vertical = 14.dp), style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant)
                Button(modifier = Modifier.fillMaxWidth(), enabled = !busy, onClick = {
                    if (onChoose != null) {
                        onChoose(draft)
                        open = false
                    } else if (draft == selected) open = false
                    else scope.launch { load(draft) }
                }) { Text(if (newMode != null) "确定" else if (global) "保存默认值" else "保存到此会话") }
            }
        }
    }
}

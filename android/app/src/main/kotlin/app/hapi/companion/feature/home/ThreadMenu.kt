package app.hapi.companion.feature.home

import app.hapi.companion.ui.theme.TintTile
import app.hapi.companion.ui.theme.Wash
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.hapi.companion.R
import app.hapi.companion.ui.components.ActionGlyph
import app.hapi.companion.ui.components.ActionIcon

private enum class Pane { Actions, Name, Sections, NewSection, Fork }

@Composable
internal fun ThreadMenu(
    row: MacThread, sections: List<MacSection>, online: Boolean,
    memoryRequest: app.hapi.companion.MemoryRequest,
    dismiss: () -> Unit, remove: () -> Unit, projectName: String? = null, submit: (String, String) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val pin = sections.firstOrNull { it.pinned }
    val pinned = row.section?.pinned == true
    var pane by remember(row.id) { mutableStateOf(Pane.Actions) }
    var name by remember(pane) { mutableStateOf(if (pane == Pane.Name) row.title else "") }
    fun back() {
        pane = when (pane) {
            Pane.Actions -> return dismiss()
            Pane.NewSection -> Pane.Sections
            else -> Pane.Actions
        }
    }
    Dialog(onDismissRequest = ::back, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            Modifier.padding(horizontal = 20.dp).widthIn(max = 368.dp).fillMaxWidth(),
            shape = RoundedCornerShape(26.dp), color = colors.surface,
        ) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(12.dp)) {
                Row(Modifier.padding(start = 10.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(when (pane) {
                            Pane.Actions -> row.title
                            Pane.Name -> "重命名会话"
                            Pane.Sections -> "移动到分区"
                            Pane.NewSection -> "新建分区"
                            Pane.Fork -> "创建聊天分支"
                        }, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(if (!online) "Mac 离线" else if (pane == Pane.Actions)
                            (row.section?.name ?: projectName ?: "最近") + if (row.sid.isBlank()) " · 仅在 Mac" else " · 已同步"
                            else row.title,
                            style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    IconButton(onClick = dismiss) {
                        Box(Modifier.size(28.dp).background(colors.surfaceContainer, CircleShape), contentAlignment = Alignment.Center) {
                            Icon(painterResource(R.drawable.ic_sym_close), "关闭", Modifier.size(16.dp))
                        }
                    }
                }
                HorizontalDivider(Modifier.padding(horizontal = 10.dp, vertical = 6.dp), color = colors.outlineVariant.copy(alpha = .5f))
                when (pane) {
                    Pane.Actions -> {
                        ThreadOption(ActionGlyph.Rename, "重命名", online) { pane = Pane.Name }
                        ThreadOption(ActionGlyph.Fork, "创建聊天分支", online, "保留上下文") { pane = Pane.Fork }
                        if (pin != null) {
                            ThreadOption(ActionGlyph.Pin, if (pinned) "取消置顶" else "置顶", online,
                                when { pinned -> "移回最近"; row.section != null -> "移出当前分区"; else -> "" }) {
                                submit("move", if (pinned) "" else pin.id)
                            }
                        }
                        app.hapi.companion.MemoryEntry(memoryRequest, app.hapi.companion.MemoryTarget(tid = row.id), online)
                        ThreadOption(ActionGlyph.Sections, "移动到分区", online) { pane = Pane.Sections }
                        HorizontalDivider(Modifier.padding(horizontal = 10.dp, vertical = 6.dp), color = colors.outlineVariant.copy(alpha = .5f))
                        val synced = row.sid.isNotBlank()
                        val label = when {
                            synced -> "移除同步"
                            row.hasFork -> "归档会话"
                            else -> "删除会话"
                        }
                        ThreadOption(if (synced) ActionGlyph.Unlink else ActionGlyph.Delete, label,
                            online || synced, onClick = remove)
                    }
                    Pane.Sections -> {
                        ThreadOption(ActionGlyph.Clock, "最近", online && row.section != null,
                            if (row.section == null) "当前" else "") { submit("move", "") }
                        sections.forEach { section ->
                            val current = row.section?.id == section.id
                            ThreadOption(if (section.pinned) ActionGlyph.Pin else ActionGlyph.Sections,
                                section.name, online && !current, if (current) "当前" else "") {
                                submit("move", section.id)
                            }
                        }
                        ThreadOption(ActionGlyph.Plus, "新建分区", online) { pane = Pane.NewSection }
                        TextButton(onClick = ::back, modifier = Modifier.align(Alignment.End)) { Text("返回") }
                    }
                    else -> {
                        val fork = pane == Pane.Fork
                        val rename = pane == Pane.Name
                        val limit = if (rename) 80 else 40
                        if (fork) {
                            Text("从当前对话创建独立分支，保留已有上下文。新分支继承当前记忆设置，之后可单独调整。原会话保持不变。",
                                Modifier.padding(10.dp), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                        } else {
                            OutlinedTextField(name, { if (it.length <= limit) name = it },
                                Modifier.fillMaxWidth().padding(8.dp), singleLine = true,
                                shape = RoundedCornerShape(14.dp),
                                label = { Text(if (rename) "会话名称" else "分区名称") })
                        }
                        Row(Modifier.fillMaxWidth().padding(top = 8.dp, end = 6.dp, bottom = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End)) {
                            TextButton(onClick = ::back) { Text("返回") }
                            Button(enabled = online && (fork || name.isNotBlank() && (!rename || name.trim() != row.title)),
                                onClick = { submit(if (fork) "fork" else if (rename) "rename" else "create-section", name.trim()) }) {
                                Text(if (fork) "创建并打开" else if (rename) "保存" else "创建并移入")
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ThreadOption(glyph: ActionGlyph, title: String, enabled: Boolean, note: String = "", onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val destructive = glyph == ActionGlyph.Delete || glyph == ActionGlyph.Unlink
    val tint = when {
        !enabled -> colors.onSurface.copy(alpha = .45f)
        destructive -> colors.error
        glyph == ActionGlyph.Plus -> colors.primary
        else -> colors.onSurface
    }
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
        .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
        .heightIn(min = 52.dp).padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        val wash = when (glyph) {
            ActionGlyph.Rename -> Wash.Sky
            ActionGlyph.Fork -> Wash.Iris
            ActionGlyph.Pin -> Wash.Rose
            else -> Wash.Mint
        }
        if (enabled && !destructive) {
            TintTile(wash, Modifier.size(40.dp)) { ActionIcon(glyph, Modifier.size(24.dp)) }
        } else Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) { ActionIcon(glyph, tint = tint) }
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, color = tint)
        if (note.isNotBlank()) Text(note, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
    }
}

package app.hapi.companion.feature.sessions

import androidx.compose.foundation.background
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.hapi.companion.R
import app.hapi.companion.ui.components.ActionGlyph
import app.hapi.companion.ui.components.ActionIcon

@Composable
internal fun MacRemovalDialog(
    title: String,
    synced: Boolean,
    online: Boolean,
    busy: Boolean,
    confirmingErase: Boolean,
    onDismiss: () -> Unit,
    onRemoveSync: () -> Unit,
    onRequestErase: () -> Unit,
    onErase: () -> Unit,
) {
    val showOption = synced && !confirmingErase
    var includeMac by remember(showOption) { mutableStateOf(false) }
    val removeCopy = showOption && !includeMac
    SessionRemovalDialog(
        heading = when {
            confirmingErase -> "永久删除会话？"
            removeCopy -> "移除同步？"
            showOption -> "删除会话？"
            else -> "删除 Mac 会话？"
        },
        title = title,
        description = when {
            confirmingErase && synced -> "Mac 原记录和同步副本将被永久删除，无法恢复。项目文件不受影响。"
            confirmingErase -> "Mac 原记录将被永久删除，无法恢复。项目文件不受影响。"
            removeCopy -> "仅移除手机和服务器上的副本。\nMac 保留原记录，可随时恢复同步。"
            showOption -> "将删除 Mac 原记录和所有同步副本。\n删除后无法恢复，下一步需再次确认。"
            else -> "会话仅保存在 Mac 上，手机只显示标题。删除后将无法恢复。"
        } + if (!online) "\nMac 离线，暂时无法删除原记录。" else "",
        confirmLabel = when {
            confirmingErase -> "永久删除"
            removeCopy -> "移除同步"
            else -> "下一步"
        },
        destructive = !removeCopy,
        enabled = !busy && (removeCopy || online),
        onDismiss = onDismiss,
        onConfirm = when {
            confirmingErase -> onErase
            removeCopy -> onRemoveSync
            else -> onRequestErase
        },
        option = if (showOption) {
            {
                // If the Mac goes offline, allow unchecking without silently changing the action.
                MacEraseOption(includeMac, enabled = !busy && (online || includeMac)) { includeMac = it }
            }
        } else null,
    )
}

@Composable
private fun MacEraseOption(checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
            .background(if (checked) colors.error.copy(alpha = .09f) else colors.surfaceContainerLow)
            .toggleable(value = checked, enabled = enabled, role = Role.Checkbox, onValueChange = onChange)
            .heightIn(min = 48.dp).padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Checkbox(
            checked = checked, enabled = enabled, onCheckedChange = null,
            colors = CheckboxDefaults.colors(checkedColor = colors.error, checkmarkColor = colors.onError),
        )
        Text(
            "同时删除 Mac 原记录", style = MaterialTheme.typography.bodyMedium,
            color = when {
                !enabled -> colors.onSurface.copy(alpha = .38f)
                checked -> colors.error
                else -> colors.onSurface
            },
        )
    }
}

@Composable
internal fun SessionRemovalDialog(
    heading: String,
    title: String?,
    description: String,
    confirmLabel: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
    destructive: Boolean = true,
    enabled: Boolean = true,
    option: (@Composable () -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    val accent = if (destructive) colors.error else colors.primary
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            modifier = Modifier.padding(horizontal = 22.dp).widthIn(max = 368.dp).fillMaxWidth(),
            shape = RoundedCornerShape(26.dp),
            color = colors.surface,
        ) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(22.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(Modifier.size(40.dp).background(accent.copy(alpha = .09f), CircleShape), contentAlignment = Alignment.Center) {
                        ActionIcon(if (destructive) ActionGlyph.Delete else ActionGlyph.Unlink, Modifier.size(21.dp), accent)
                    }
                    Text(heading, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                }
                if (!title.isNullOrBlank()) {
                    Text(title, Modifier.padding(top = 16.dp), maxLines = 2, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.titleMedium)
                }
                Text(description, Modifier.padding(top = if (title == null) 14.dp else 6.dp),
                    style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                if (option != null) {
                    Spacer(Modifier.height(14.dp))
                    option()
                }
                Spacer(Modifier.height(if (option == null) 22.dp else 16.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    val button = Modifier.weight(1f).heightIn(min = 48.dp)
                    val shape = RoundedCornerShape(15.dp)
                    Button(onClick = onDismiss, modifier = button, shape = shape,
                        colors = ButtonDefaults.buttonColors(containerColor = colors.surfaceContainer, contentColor = colors.onSurface)) {
                        Text(stringResource(R.string.sessions_cancel))
                    }
                    Button(onClick = onConfirm, modifier = button, shape = shape, enabled = enabled,
                        contentPadding = PaddingValues(8.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = if (destructive) colors.onError else colors.onPrimary)) {
                        Text(confirmLabel)
                    }
                }
            }
        }
    }
}

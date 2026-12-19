package app.hapi.companion.feature.sessions

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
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
    val removeCopy = synced && !confirmingErase
    SessionRemovalDialog(
        heading = when {
            confirmingErase -> "永久删除会话？"
            removeCopy -> "移除同步？"
            else -> "删除 Mac 会话？"
        },
        title = title,
        description = when {
            confirmingErase && synced -> "Mac 原记录和同步副本将被永久删除，无法恢复。项目文件不受影响。"
            confirmingErase -> "Mac 原记录将被永久删除，无法恢复。项目文件不受影响。"
            removeCopy -> "移除手机和服务器上的副本。Mac 保留原记录，随时可以恢复同步。"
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
        alternate = if (removeCopy && online) onRequestErase else null,
    )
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
    alternate: (() -> Unit)? = null,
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
                if (alternate != null) {
                    Spacer(Modifier.height(10.dp))
                    Row(
                        Modifier.fillMaxWidth().clickable(enabled = enabled, role = Role.Button, onClick = alternate)
                            .heightIn(min = 48.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("同时删除 Mac 原记录", Modifier.weight(1f), color = colors.error, style = MaterialTheme.typography.bodyMedium)
                        Icon(painterResource(R.drawable.ic_sym_chevron_right), null, Modifier.size(18.dp), tint = colors.error)
                    }
                }
                Spacer(Modifier.height(if (alternate == null) 22.dp else 12.dp))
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

package app.hapi.companion.feature.chat.attachments

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.hapi.companion.R

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AttachmentPickerSheet(
    onDismiss: () -> Unit,
    onPickPhotos: () -> Unit,
    onTakePhoto: () -> Unit,
    onPickFiles: () -> Unit,
    clipboardLabel: String? = null,
    onPasteFromClipboard: (() -> Unit)? = null,
    canAttach: Boolean = true,
    onSchedule: (() -> Unit)? = null,
    scratchActive: Boolean = false,
    scratchCount: Int = 0,
    onToggleScratch: (() -> Unit)? = null,
) {
    fun select(action: () -> Unit) {
        onDismiss()
        action()
    }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surface,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
    ) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp).padding(bottom = 18.dp)) {
            if (canAttach) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Source(R.drawable.ic_sym_image, R.string.chat_picker_photos) { select(onPickPhotos) }
                    Source(R.drawable.ic_peak_camera, R.string.chat_picker_camera) { select(onTakePhoto) }
                    Source(R.drawable.ic_sym_attach_file, R.string.chat_picker_files) { select(onPickFiles) }
                }
            } else {
                Text("取消定时发送后即可添加附件", color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(12.dp))
            }
            if ((canAttach && onPasteFromClipboard != null) || onSchedule != null || onToggleScratch != null) {
                Spacer(Modifier.height(12.dp))
            }
            if (canAttach && onPasteFromClipboard != null) {
                Tool(R.drawable.ic_sym_content_copy, stringResource(R.string.chat_picker_clipboard),
                    clipboardLabel?.takeIf { it.isNotBlank() }) { select(onPasteFromClipboard) }
            }
            if (onSchedule != null) {
                Tool(R.drawable.ic_sym_schedule, stringResource(R.string.chat_schedule_send)) { select(onSchedule) }
            }
            if (onToggleScratch != null) {
                Tool(R.drawable.ic_sym_sticky_note, "暂存模式",
                    if (scratchCount > 0) "已暂存 $scratchCount 条" else null, scratchActive) { select(onToggleScratch) }
            }
        }
    }
}

@Composable
private fun RowScope.Source(icon: Int, label: Int, action: () -> Unit) {
    Surface(onClick = action, modifier = Modifier.weight(1f), shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Column(Modifier.heightIn(min = 90.dp).padding(vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(painterResource(icon), null, Modifier.size(26.dp), tint = MaterialTheme.colorScheme.onSurface)
            Text(stringResource(label), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Medium)
        }
    }
}

@Composable
private fun Tool(icon: Int, title: String, detail: String? = null, active: Boolean? = null, action: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(onClick = action).padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(painterResource(icon), null, Modifier.size(23.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Column(Modifier.weight(1f).padding(horizontal = 14.dp, vertical = 8.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (detail != null) Text(detail, style = MaterialTheme.typography.bodySmall, maxLines = 1,
                overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (active != null) Switch(checked = active, onCheckedChange = null)
        else Icon(painterResource(R.drawable.ic_sym_chevron_right), null, tint = MaterialTheme.colorScheme.outline)
    }
}

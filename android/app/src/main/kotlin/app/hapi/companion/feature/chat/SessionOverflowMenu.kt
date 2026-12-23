package app.hapi.companion.feature.chat

import app.hapi.companion.ui.theme.TintTile
import app.hapi.companion.ui.theme.Wash
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import app.hapi.companion.R
import app.hapi.companion.ui.components.ActionGlyph
import app.hapi.companion.ui.components.ActionIcon

/**
 * Top-bar ⋮ menu: navigation entries first (Files always, Scratchlist with
 * entry count when enabled); the input-translation toggle
 * when offered; Reopen only for inactive sessions; Delete last.
 */
@Composable
internal fun SessionOverflowMenu(
    active: Boolean,
    onReopen: () -> Unit,
    onDelete: () -> Unit,
    onOpenFiles: () -> Unit = {},
    memoryRequest: app.hapi.companion.MemoryRequest? = null,
    memorySession: String? = null,
    /** Entry-count suffix on the scratchlist row. */
    scratchlistCount: Int = 0,
    /** null ⇒ scratchlist row hidden (feature off / tests). */
    onOpenScratchlist: (() -> Unit)? = null,
    /** null ⇒ terminal row hidden (inactive/unsupported session / tests). */
    onOpenTerminal: (() -> Unit)? = null,
    /** null ⇒ agent-terminal toggle row hidden (non-PTY/inactive session / tests). */
    onToggleAgentTerminal: (() -> Unit)? = null,
    /** null ⇒ outline row hidden (tests / previews). */
    onOpenOutline: (() -> Unit)? = null,
    /** null ⇒ hidden (no export support / tests). */
    onExport: (() -> Unit)? = null,
    /** null ⇒ hidden (scratchlist off or empty composer). */
    onParkDraft: (() -> Unit)? = null,
    /** null ⇒ hidden (hub has no translation provider and the session is off). */
    onToggleTranslateInput: (() -> Unit)? = null,
    translateInputEnabled: Boolean = false,
    /** Cursor reopen gate reason (missing/checking) — disables the item. */
    reopenDisabledReason: String? = null,
    /** Cursor probe-unverified hint — item stays enabled with a caveat. */
    reopenHint: String? = null,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) {
            Icon(Icons.Filled.MoreVert, contentDescription = stringResource(R.string.chat_session_actions))
        }
        DropdownMenu(
            expanded = open,
            onDismissRequest = { open = false },
            modifier = Modifier.width(264.dp),
            offset = DpOffset((-8).dp, 2.dp),
            shape = RoundedCornerShape(24.dp),
            containerColor = MaterialTheme.colorScheme.surface,
            shadowElevation = 10.dp,
        ) {
            fun closeThen(action: () -> Unit): () -> Unit = { open = false; action() }
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 3.dp)) {
                Shortcut(ActionGlyph.Files, Wash.Sky, stringResource(R.string.chat_open_files), closeThen(onOpenFiles))
                onOpenScratchlist?.let {
                    val label = if (scratchlistCount > 0) stringResource(R.string.chat_open_scratchlist_count, scratchlistCount)
                        else stringResource(R.string.chat_open_scratchlist)
                    Shortcut(ActionGlyph.Notes, Wash.Rose, label, closeThen(it))
                }
                onOpenOutline?.let {
                    Shortcut(ActionGlyph.Outline, Wash.Iris, stringResource(R.string.outline_open), closeThen(it))
                }
            }
            MenuRule()
            if (open && memoryRequest != null && !memorySession.isNullOrBlank()) {
                app.hapi.companion.MemoryEntry(memoryRequest, app.hapi.companion.MemoryTarget(sid = memorySession))
            }
            onOpenTerminal?.let {
                MenuAction(ActionGlyph.Terminal, stringResource(R.string.chat_open_terminal), closeThen(it))
            }
            onToggleAgentTerminal?.let {
                MenuAction(ActionGlyph.Agent, stringResource(R.string.agent_terminal_menu), closeThen(it))
            }
            onExport?.let {
                MenuAction(ActionGlyph.Export, stringResource(R.string.sessions_action_export), closeThen(it))
            }
            onToggleTranslateInput?.let {
                val label = if (translateInputEnabled) R.string.chat_translate_input_off else R.string.chat_translate_input_on
                MenuAction(ActionGlyph.Translate, stringResource(label), closeThen(it))
            }
            onParkDraft?.let {
                MenuAction(ActionGlyph.Save, stringResource(R.string.chat_park_draft), closeThen(it))
            }
            if (!active) {
                MenuAction(
                    ActionGlyph.Reopen, stringResource(R.string.sessions_action_reopen), closeThen(onReopen),
                    enabled = reopenDisabledReason == null, hint = reopenDisabledReason ?: reopenHint,
                )
            }
            if (onOpenTerminal != null || onToggleAgentTerminal != null || onExport != null ||
                onToggleTranslateInput != null || onParkDraft != null || !active) MenuRule()
            MenuAction(ActionGlyph.Delete, stringResource(R.string.sessions_action_delete), closeThen(onDelete))
        }
    }
}

@Composable
private fun MenuRule() {
    HorizontalDivider(Modifier.padding(horizontal = 17.dp, vertical = 4.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .55f))
}

@Composable
private fun MenuAction(glyph: ActionGlyph, label: String, onClick: () -> Unit, enabled: Boolean = true, hint: String? = null) {
    val scheme = MaterialTheme.colorScheme
    val color = when {
        glyph == ActionGlyph.Delete -> scheme.error
        !enabled -> scheme.onSurface.copy(alpha = .45f)
        else -> scheme.onSurface
    }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 6.dp).clip(RoundedCornerShape(14.dp))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        ActionIcon(glyph, tint = if (enabled && glyph != ActionGlyph.Delete) scheme.onSurfaceVariant else color)
        Column {
            Text(label, style = MaterialTheme.typography.bodyLarge, color = color)
            hint?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant) }
        }
    }
}

@Composable
private fun RowScope.Shortcut(glyph: ActionGlyph, wash: Wash, label: String, action: () -> Unit) {
    Column(
        Modifier.weight(1f).clip(RoundedCornerShape(16.dp))
            .clickable(role = Role.Button, onClick = action).padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        TintTile(wash, Modifier.size(42.dp)) { ActionIcon(glyph, Modifier.size(25.dp)) }
        Text(label, style = MaterialTheme.typography.labelMedium,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}

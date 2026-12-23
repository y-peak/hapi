package app.hapi.companion.feature.settings

import app.hapi.companion.ui.theme.TintTile
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import app.hapi.companion.ui.theme.PeakTopBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.hapi.companion.R

/**
 * Settings hub (P2 IA): the category directory that replaced the former
 * single-column settings screen. Rows come from [SettingsHubCatalog] — the
 * owner-only Usage/Storage rows hide for non-owners exactly like the old
 * Insights section did (and like the web's owner-only nav categories).
 * Subpages are flat `settings/...` routes; back from a subpage lands here.
 */
@Composable
fun SettingsHubScreen(
    memoryRequest: app.hapi.companion.MemoryRequest? = null,
    balance: app.hapi.companion.DeepSeekBalance? = null,
    viewModel: SettingsViewModel,
    onOpenCategory: (String) -> Unit,
    onBack: () -> Unit,
) {
    val isOwner by viewModel.isOwner.collectAsState()
    SettingsHubContent(
        memoryRequest = if (isOwner) memoryRequest else null,
        balance = if (isOwner) balance else null,
        entries = SettingsHubCatalog.visibleEntries(SettingsHubState(isOwner = isOwner)),
        onOpenCategory = onOpenCategory,
        onBack = onBack,
    )
}

/** Entries-injected body of [SettingsHubScreen] — previewable without a VM. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SettingsHubContent(
    memoryRequest: app.hapi.companion.MemoryRequest? = null,
    balance: app.hapi.companion.DeepSeekBalance? = null,
    entries: List<SettingsHubEntry>,
    onOpenCategory: (String) -> Unit,
    onBack: () -> Unit,
) {
    Scaffold(
        topBar = {
            PeakTopBar(
                title = { Text(stringResource(R.string.settings_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.settings_back),
                        )
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
        ) {
            if (memoryRequest != null) {
                Text("长期记忆", Modifier.padding(start = 6.dp, bottom = 8.dp),
                    style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Surface(shape = RoundedCornerShape(21.dp), color = MaterialTheme.colorScheme.surface) {
                    Column {
                        app.hapi.companion.MemoryEntry(memoryRequest, app.hapi.companion.MemoryTarget())
                        if (balance != null) {
                            SettingsHubDivider()
                            app.hapi.companion.BalanceRow(balance)
                        }
                    }
                }
                androidx.compose.foundation.layout.Spacer(Modifier.padding(5.dp))
            }
            Surface(
                shape = RoundedCornerShape(21.dp),
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column {
                    entries.forEachIndexed { index, entry ->
                        if (index > 0) {
                            SettingsHubDivider()
                        }
                        SettingsHubRow(entry = entry, onClick = { onOpenCategory(entry.route) })
                    }
                }
            }
        }
    }
}

/** M3-list-item-style row: leading icon, title + summary, trailing chevron. */
@Composable
private fun SettingsHubRow(entry: SettingsHubEntry, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TintTile(entry.wash, Modifier.size(42.dp)) {
            Icon(painterResource(entry.icon), contentDescription = null, modifier = Modifier.size(26.dp))
        }
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = 14.dp),
        ) {
            Text(
                text = stringResource(entry.titleRes),
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
            )
            entry.descriptionRes?.let { descriptionRes ->
                Text(
                    text = stringResource(descriptionRes),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
        Icon(
            painterResource(R.drawable.ic_sym_chevron_right),
            modifier = Modifier.size(20.dp),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun SettingsHubDivider() {
    HorizontalDivider(
        color = MaterialTheme.colorScheme.outlineVariant,
        modifier = Modifier.padding(start = 72.dp, end = 16.dp),
    )
}

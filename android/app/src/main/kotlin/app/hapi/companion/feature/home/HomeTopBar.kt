package app.hapi.companion.feature.home

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.background
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.hapi.companion.R
import app.hapi.companion.feature.sessions.HomeConnectionStatus

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun HomeTopBar(
    activeHubUrl: String,
    pairedHubs: List<String>,
    hasActiveFilters: Boolean,
    /** Delayed transient SSE status, shown quietly under the title; null while connected. */
    connectionStatus: HomeConnectionStatus? = null,
    searchExpanded: Boolean,
    searchQuery: String,
    onOpenSearch: () -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onCloseSearch: () -> Unit,
    onOpenFilters: () -> Unit,
    onSwitchHub: (String) -> Unit,
    onPairAnotherHub: () -> Unit,
    onOpenSettings: (() -> Unit)?,
    remote: Boolean = false,
    onTab: ((Boolean) -> Unit)? = null,
    onGuide: (() -> Unit)? = null,
    onSignOut: () -> Unit,
) {
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val hideKeyboard: () -> Unit = {
        focusManager.clearFocus()
        keyboard?.hide()
    }
    val closeSearch = {
        hideKeyboard()
        onCloseSearch()
    }
    val imeVisible = WindowInsets.isImeVisible
    BackHandler(enabled = searchExpanded) {
        if (imeVisible) hideKeyboard() else closeSearch()
    }

    Crossfade(targetState = searchExpanded, animationSpec = tween(150), label = "home-search") { searching ->
        CenterAlignedTopAppBar(
            colors = androidx.compose.material3.TopAppBarDefaults.centerAlignedTopAppBarColors(
                containerColor = MaterialTheme.colorScheme.background,
            ),
            title = {
                if (searching) {
                    HomeSearchField(searchQuery, onSearchQueryChange, hideKeyboard, closeSearch)
                } else {
                    // The subtitle shares the bar, so a reconnect never
                    // shifts the list (iOS 26 navigation-subtitle parity).
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        if (onTab != null) {
                            Row(Modifier.clip(RoundedCornerShape(22.dp))
                                .background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(3.dp)) {
                                listOf(false, true).forEach { page ->
                                    val selected = remote == page
                                    Box(Modifier.clip(RoundedCornerShape(20.dp))
                                        .background(if (selected) MaterialTheme.colorScheme.surface else androidx.compose.ui.graphics.Color.Transparent)
                                        .selectable(selected, role = Role.Tab, onClick = { onTab(page) })
                                        .widthIn(min = 56.dp).heightIn(min = 38.dp),
                                        contentAlignment = Alignment.Center) {
                                        Text(if (page) "远控" else "会话", maxLines = 1,
                                            style = MaterialTheme.typography.titleSmall,
                                            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium)
                                    }
                                }
                            }
                        } else Text(
                            stringResource(R.string.sessions_section_sessions),
                            fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (!remote) connectionStatus?.let { status ->
                            Text(
                                stringResource(
                                    when (status) {
                                        HomeConnectionStatus.Connecting -> R.string.sessions_status_connecting
                                        HomeConnectionStatus.Reconnecting -> R.string.sessions_status_reconnecting
                                        HomeConnectionStatus.Paused -> R.string.sessions_status_paused
                                    },
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                modifier = Modifier.testTag("home-connection-status"),
                            )
                        }
                    }
                }
            },
            navigationIcon = {
                if (!searching) {
                    // Leave room for both tabs on compact screens.
                    Box(Modifier.width(if (onTab != null) 48.dp else 96.dp)) {
                        HubMenu(activeHubUrl, pairedHubs, onSwitchHub, onPairAnotherHub, onOpenSettings, onSignOut)
                    }
                }
            },
            actions = {
                if (!searching && remote && onGuide != null) {
                    androidx.compose.material3.TextButton(onClick = onGuide) { Text("教程") }
                }
                if (!searching && !remote) {
                    IconButton(onClick = onOpenSearch, modifier = Modifier.size(48.dp)) {
                        Icon(painterResource(R.drawable.ic_sym_search), stringResource(R.string.sessions_search_open))
                    }
                    val filterState = stringResource(
                        if (hasActiveFilters) R.string.sessions_filters_active else R.string.sessions_filter_all,
                    )
                    IconButton(
                        onClick = onOpenFilters,
                        modifier = Modifier.size(48.dp).semantics { stateDescription = filterState },
                    ) {
                        BadgedBox(badge = { if (hasActiveFilters) Badge() }) {
                            Icon(painterResource(R.drawable.ic_filter_list), stringResource(R.string.sessions_filters))
                        }
                    }
                }
            },
        )
    }
}

@Composable
private fun HomeSearchField(query: String, onQueryChange: (String) -> Unit, onSearch: () -> Unit, onClose: () -> Unit) {
    val focusRequester = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val hint = stringResource(R.string.sessions_search_hint)

    LaunchedEffect(Unit) {
        focusRequester.requestFocus()
        keyboard?.show()
    }

    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(
            painterResource(R.drawable.ic_sym_search),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 4.dp, end = 12.dp),
        )
        BasicTextField(
            value = query,
            onValueChange = onQueryChange,
            singleLine = true,
            textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface),
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { onSearch() }),
            modifier = Modifier.weight(1f).heightIn(min = 48.dp).focusRequester(focusRequester)
                .semantics { contentDescription = hint }.testTag("home-search-input"),
            decorationBox = { input ->
                Box(contentAlignment = Alignment.CenterStart) {
                    if (query.isEmpty()) {
                        Text(
                            hint,
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    input()
                }
            },
        )
        IconButton(onClick = onClose, modifier = Modifier.size(48.dp)) {
            Icon(painterResource(R.drawable.ic_sym_close), stringResource(R.string.sessions_search_close))
        }
    }
}

@Composable
private fun HubMenu(
    activeHubUrl: String,
    pairedHubs: List<String>,
    onSwitchHub: (String) -> Unit,
    onPairAnotherHub: () -> Unit,
    onOpenSettings: (() -> Unit)?,
    onSignOut: () -> Unit,
) {
    var menuOpen by rememberSaveable(activeHubUrl) { mutableStateOf(false) }
    Box {
        IconButton(
            onClick = { menuOpen = true },
            modifier = Modifier.size(48.dp).semantics { stateDescription = activeHubUrl },
        ) {
            Icon(painterResource(R.drawable.ic_hubs), stringResource(R.string.home_hub_menu))
        }
        val colors = MaterialTheme.colorScheme
        DropdownMenu(
            expanded = menuOpen,
            onDismissRequest = { menuOpen = false },
            modifier = Modifier.width(260.dp),
            shape = RoundedCornerShape(22.dp),
            containerColor = colors.surface,
            shadowElevation = 10.dp,
        ) {
            HubMenuItems(activeHubUrl, pairedHubs, onSwitchHub, onPairAnotherHub, onOpenSettings, onSignOut) {
                menuOpen = false
            }
        }
    }
}

@Composable
internal fun HubMenuItems(
    activeHubUrl: String,
    pairedHubs: List<String>,
    onSwitchHub: (String) -> Unit,
    onPairAnotherHub: () -> Unit,
    onOpenSettings: (() -> Unit)?,
    onSignOut: () -> Unit,
    dismiss: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.padding(horizontal = 9.dp)) {
        Text(
            stringResource(R.string.home_switch_hub),
            style = MaterialTheme.typography.labelMedium,
            color = colors.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
        )
        pairedHubs.forEach { hub ->
            val active = hub == activeHubUrl
            HubItem(
                label = Uri.parse(hub).authority ?: hub,
                icon = R.drawable.ic_hubs,
                active = active,
                modifier = Modifier.semantics { selected = active },
            ) {
                dismiss()
                if (!active) onSwitchHub(hub)
            }
        }
        HubItem(stringResource(R.string.home_pair_another), R.drawable.ic_sym_add) {
            dismiss()
            onPairAnotherHub()
        }
        HorizontalDivider(Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
        if (onOpenSettings != null) {
            HubItem(stringResource(R.string.home_settings), R.drawable.ic_peak_settings) {
                dismiss()
                onOpenSettings()
            }
        }
        HubItem(stringResource(R.string.home_sign_out), R.drawable.ic_peak_logout, destructive = true) {
            dismiss()
            onSignOut()
        }
    }
}

@Composable
private fun HubItem(
    label: String,
    @androidx.annotation.DrawableRes icon: Int,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    destructive: Boolean = false,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val ink = if (destructive) colors.error else colors.onSurface
    val shape = RoundedCornerShape(13.dp)
    DropdownMenuItem(
        onClick = onClick,
        modifier = modifier.fillMaxWidth().clip(shape)
            .then(if (active) Modifier.background(colors.primary.copy(alpha = .12f)) else Modifier),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
        leadingIcon = {
            Icon(painterResource(icon), null, Modifier.size(24.dp), tint = if (active) colors.primary else ink)
        },
        text = {
            Text(label, color = ink, fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
        },
        trailingIcon = if (active) {
            { Icon(painterResource(R.drawable.ic_sym_check), contentDescription = null, tint = colors.primary) }
        } else null,
    )
}

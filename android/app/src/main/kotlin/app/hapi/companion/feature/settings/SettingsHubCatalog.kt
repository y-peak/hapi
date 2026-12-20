package app.hapi.companion.feature.settings

import androidx.annotation.StringRes
import androidx.annotation.DrawableRes
import app.hapi.companion.ui.theme.Wash
import app.hapi.companion.R
import app.hapi.companion.Routes

/**
 * Inputs to hub-row visibility gates. Today only the owner gate
 * (`ns === 'default'`, the web twin of `OWNER_ONLY_CATEGORIES` in
 * `SettingsNav.tsx`); extend this class — not the entry shape — when a future
 * category needs more context (e.g. a feature flag).
 */
data class SettingsHubState(val isOwner: Boolean)

/**
 * One settings-hub row: a category destination. Rows render in list order as
 * icon + title + summary cards; `route` is a navigation route handled by the
 * hub screen's `onOpenCategory`.
 *
 * Adding a category (Display, Chat, Voice, a fork-only feature …) is a single
 * list element in [SettingsHubCatalog.entries] — no hub layout surgery. Keep
 * entries with no content on the current branch OUT of the catalog rather than
 * gating them to `false`: an empty subpage route is worse than an absent row.
 */
internal class SettingsHubEntry(
    val route: String,
    @StringRes val titleRes: Int,
    @StringRes val descriptionRes: Int? = null,
    @DrawableRes val icon: Int,
    val wash: Wash,
    val isVisible: (SettingsHubState) -> Boolean = { true },
)

/**
 * Declarative category list behind the settings hub. Mirrors the web's
 * `web/src/routes/settings/categories.ts` where the branch has content:
 * general (appearance/language/about + the dictation overrides), passkeys,
 * machines (custom names), plus the owner-only usage and storage dashboards.
 * Display/Chat/Voice join here in later slices.
 */
internal object SettingsHubCatalog {

    val entries: List<SettingsHubEntry> = listOf(
        SettingsHubEntry(
            route = Routes.SETTINGS_GENERAL,
            titleRes = R.string.settings_category_general,
            descriptionRes = R.string.settings_category_general_summary,
            icon = R.drawable.ic_peak_settings,
            wash = Wash.Sky,
        ),
        // Namespace-scoped, not owner-only: every signed-in namespace manages
        // its own passkeys (web twin: Settings → Passkeys).
        SettingsHubEntry(
            route = Routes.SETTINGS_PASSKEYS,
            titleRes = R.string.settings_passkeys,
            descriptionRes = R.string.settings_passkeys_summary,
            icon = R.drawable.ic_peak_lock,
            wash = Wash.Iris,
        ),
        // Not owner-only on web either (`machines` is absent from
        // `OWNER_ONLY_CATEGORIES`); the hub scopes the rename to the caller's
        // own namespace machines.
        SettingsHubEntry(
            route = Routes.SETTINGS_MACHINES,
            titleRes = R.string.settings_machines,
            descriptionRes = R.string.settings_machines_summary,
            icon = R.drawable.ic_peak_devices,
            wash = Wash.Mint,
        ),
        SettingsHubEntry(
            route = Routes.SETTINGS_USAGE,
            titleRes = R.string.settings_usage,
            descriptionRes = R.string.settings_usage_summary,
            icon = R.drawable.ic_peak_usage,
            wash = Wash.Rose,
            isVisible = { state -> state.isOwner },
        ),
        SettingsHubEntry(
            route = Routes.SETTINGS_STORAGE,
            titleRes = R.string.settings_storage,
            descriptionRes = R.string.settings_storage_summary,
            icon = R.drawable.ic_peak_storage,
            wash = Wash.Slate,
            isVisible = { state -> state.isOwner },
        ),
    )

    /** Rows to render for [state], in catalog order. */
    fun visibleEntries(state: SettingsHubState): List<SettingsHubEntry> =
        entries.filter { entry -> entry.isVisible(state) }
}

package app.hapi.companion.feature.newsession

import app.hapi.companion.feature.newsession.NewSessionLogic.usesNativePermissionSelect
import app.hapi.companion.feature.newsession.NewSessionLogic.worktreeNameError
import app.hapi.protocol.wire.AgentAvailabilityEntry
import app.hapi.protocol.wire.CodexModelSummary
import app.hapi.protocol.wire.Machine
import kotlinx.coroutines.launch

// ------------------------------------------------------------- UI models --

data class MachineOptionUi(
    val id: String,
    /** `displayName || host || id.take(8)` plus ` (platform)` and CLI version. */
    val label: String,
    /** e.g. `CPU 12% · Mem 45%`; null when the runner reports no health. */
    val healthLabel: String?,
)

/** Directory hint under the input (web `directoryStatusMessage` + tone). */
data class DirectoryStatusUi(val message: String, val isError: Boolean)

/**
 * User-facing strings the form ViewModel needs (B-M5a Strings seam): defaults
 * are the pre-i18n English (JVM tests construct without arguments; the MSG_*
 * companion constants they assert against alias these defaults); production
 * passes resource-resolved values from the Navigation holder.
 */
class NewSessionStrings(
    val worktreeMissing: String = NewSessionViewModel.MSG_WORKTREE_MISSING,
    val directoryMissing: String = NewSessionViewModel.MSG_DIRECTORY_MISSING,
    val directoryMissingConfirm: String = NewSessionViewModel.MSG_DIRECTORY_MISSING_CONFIRM,
    val createFailed: String = "Failed to create session",
    val codexModelsFailed: String = "Failed to load Codex models",
    /** `%1$s` = failure detail. */
    val modelsFailedDetail: String = "Failed to load models: %1\$s",
    val worktreeNameInvalid: String = "Name needs at least one letter or digit",
    val directoryOutsideWorkspaceRoots: String = "Directory must be inside one of this machine's workspace roots.",
    val directoryLookupFailed: String = "Failed to browse directories",
    val agentAvailabilityFailed: String = "Failed to check installed Agents",
    val runnerUpgradeRequired: String = "Upgrade and restart this machine's HAPI runner before creating sessions.",
    val noAvailableAgents: String = "No supported Agents are installed on this machine.",
    val selectedAgentUnavailable: String = "The selected Agent is not available on this machine.",
    // Flavor model pickers (web `newSession.agyModel.*`, `newSession.model.*`,
    // `newSession.opencodeModel.*`, `newSession.grokAutoUnavailable*`).
    /** Agy synthetic row suffix for a selection the catalog no longer lists. */
    val agyNotListed: String = "no longer listed",
    /** Transport fallback when the server error string is empty (web hook fallbacks). */
    val agyLoadFailed: String = "Failed to load Agy models",
    val cursorLoadFailed: String = "Failed to load Cursor models",
    val opencodeLoadFailed: String = "Failed to load OpenCode models",
    val opencodeLoadFailedDetail: String = "Failed to load OpenCode models: %1\$s",
    /** `newSession.opencodeModel.default` — the ` (default)` row annotation. */
    val opencodeDefaultLabel: String = "Default",
    val grokLoadFailed: String = "Failed to load Grok models",
    val copilotLoadFailed: String = "Failed to load Copilot models",
    val kimiLoadFailed: String = "Failed to load Kimi models",
    val piLoadFailed: String = "Failed to load Pi models",
    /** Variant-picker placeholder + the create-time variant guard error. */
    val selectVariant: String = "Select variant",
    /** Grok `auto` permission row suffix when the account/CLI lacks Auto. */
    val grokAutoUnavailable: String = "unavailable",
    val grokAutoUnavailableDesc: String = "Grok did not enable Auto permissions for this account or CLI build.",
)

/** Which permission control the current flavor renders (web `PermissionField`). */
sealed interface PermissionUi {
    /**
     * Native permission-mode picker (claude, grok, codex-family —
     * [NewSessionLogic.usesNativePermissionSelect]). [disabledValues] marks
     * rows the machine proved unavailable (grok `auto` without Auto
     * permission support); [hint] renders below the dropdown (web
     * `newSession.grokAutoUnavailableDesc`).
     */
    data class NativeSelect(
        val options: List<OptionItem>,
        val disabledValues: Set<String> = emptySet(),
        val hint: String? = null,
    ) : PermissionUi

    /** HAPI YOLO toggle (agy/cursor) with the native mode it maps to. */
    data class YoloToggle(val nativeModeLabel: String?) : PermissionUi

    /** Pi: the agent manages its own permissions. */
    data object Managed : PermissionUi
}

/** Machine codex-models catalog state (web `useCodexModels`). */
sealed interface CodexModelsUi {
    data object Hidden : CodexModelsUi
    data object Loading : CodexModelsUi
    data class Loaded(val models: List<CodexModelSummary>) : CodexModelsUi

    /** Runner has no machine RPC (`rpc_target_missing`) — hide the picker. */
    data object Unsupported : CodexModelsUi
    data class Failed(val message: String) : CodexModelsUi
}

/**
 * Agy model-picker section (web `useAgyModels` + `AgyModelSelector`): the
 * flavor renders its own selector instead of the generic model dropdown.
 */
sealed interface AgyUi {
    data object Hidden : AgyUi
    data object Loading : AgyUi

    /** `success:false` or a transport failure — the auth-required wall. */
    data class Error(val message: String, val fetching: Boolean = false) : AgyUi
    data object NoModels : AgyUi

    /** Usable catalog; [warning] is the raw server text of a stale sign-in check. */
    data class Ready(
        val options: List<OptionItem>,
        val selected: String,
        val warning: String?,
        val fetching: Boolean,
    ) : AgyUi
}

/** OpenCode model-picker section (web `OpencodeModelSelector`, cwd-scoped). */
sealed interface OpencodeUi {
    data object Hidden : OpencodeUi
    data object Loading : OpencodeUi
    data class Error(val message: String) : OpencodeUi
    data object Empty : OpencodeUi
    data class Ready(val options: List<OptionItem>, val selected: String) : OpencodeUi
}

/**
 * Cursor model-picker section (web dual base/variant or flat wire pickers).
 * [variantOptions] already carries the leading "Select variant" placeholder;
 * [selectedModel] is the base value in dual mode, the wire id in flat mode.
 */
sealed interface CursorUi {
    data object Hidden : CursorUi
    data object Loading : CursorUi
    data class Error(val message: String) : CursorUi
    data class Ready(
        val mode: CursorModels.PickerMode,
        val modelOptions: List<OptionItem>,
        val selectedModel: String,
        val variantOptions: List<OptionItem>,
        val selectedVariant: String,
        val showVariantPicker: Boolean,
        /** Catalog loaded but no picker-eligible rows (start a session once). */
        val unavailable: Boolean,
    ) : CursorUi
}

sealed interface AgentAvailabilityUi {
    data object Loading : AgentAvailabilityUi
    data class Loaded(val agents: List<AgentAvailabilityEntry>) : AgentAvailabilityUi
    data class Failed(val message: String, val upgradeRequired: Boolean = false) : AgentAvailabilityUi
}

data class NewSessionUiState(
    val form: NewSessionForm,
    val machines: List<MachineOptionUi>,
    val machinesLoading: Boolean,
    /** `runnerState.lastSpawnError` of the selected machine, formatted. */
    val runnerSpawnError: String?,
    val suggestions: List<String>,
    val recentPaths: List<String>,
    val directoryStatus: DirectoryStatusUi?,
    /** Creatable flavors (value = flavor id, label from the catalog). */
    val agents: List<OptionItem>,
    val agentAvailabilityLoading: Boolean,
    val agentAvailabilityError: String?,
    /** Null hides the model picker (v1: only claude + supported codex). */
    val modelOptions: List<OptionItem>?,
    val modelsLoading: Boolean,
    val modelsError: String?,
    /** Claude launch-effort options; null hides the field. */
    val effortOptions: List<OptionItem>?,
    /** Codex reasoning-effort options; null hides the field. */
    val reasoningEffortOptions: List<OptionItem>?,
    val permission: PermissionUi,
    val showCollaborationMode: Boolean,
    val collaborationModeOptions: List<OptionItem>,
    val showFastMode: Boolean,
    val showCopilotAgentMode: Boolean,
    val copilotAgentModeOptions: List<OptionItem>,
    val worktreeNameError: String?,
    val isSpawning: Boolean,
    val spawnError: String?,
    val canCreate: Boolean,
    /** Armed after the first Create tap on a missing simple directory. */
    val confirmCreateDirectory: Boolean,
    /** Dedicated agy/cursor/opencode picker sections (null-agent flavors hide). */
    val agy: AgyUi = AgyUi.Hidden,
    val opencode: OpencodeUi = OpencodeUi.Hidden,
    val cursor: CursorUi = CursorUi.Hidden,
)

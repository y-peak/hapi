package app.hapi.companion.feature.chat

import app.hapi.companion.ui.components.PeakSnackbarHost
import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import app.hapi.companion.feature.chat.blocks.LocalQuestionMic
import app.hapi.companion.feature.chat.blocks.QuestionMic
import app.hapi.companion.feature.chat.blocks.QuestionVoice
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import app.hapi.companion.R
import app.hapi.companion.feature.agentterminal.AgentTerminalPanel
import app.hapi.companion.feature.agentterminal.AgentTerminalViewModel
import app.hapi.companion.feature.chat.composer.DictationErrorKind
import app.hapi.companion.feature.chat.attachments.AttachmentPickerSheet
import app.hapi.companion.feature.chat.attachments.AttachmentPreparer
import app.hapi.companion.feature.chat.attachments.CameraCapture
import app.hapi.companion.feature.chat.attachments.ClipboardAttachments
import app.hapi.companion.feature.chat.attachments.ClipboardClipItem
import app.hapi.companion.feature.chat.attachments.PrepareResult
import app.hapi.companion.feature.chat.composer.ChatComposer
import app.hapi.companion.feature.chat.composer.DeviceDictation
import app.hapi.companion.feature.chat.composer.DictationController
import app.hapi.companion.feature.chat.composer.DictationEvent
import app.hapi.companion.feature.chat.composer.DictationState
import app.hapi.companion.feature.chat.composer.QueuedMessagesBar
import app.hapi.companion.feature.chat.share.ShareTurnDialog
import app.hapi.companion.feature.home.GlobalConnectionNotice
import app.hapi.companion.feature.home.OfflineBanner
import app.hapi.companion.feature.home.ReconnectingBanner
import app.hapi.companion.feature.home.connectionFailureReasonText
import app.hapi.companion.feature.sessions.DeleteSessionDialog
import app.hapi.companion.feature.sessions.CursorReopenGateReason
import app.hapi.companion.feature.sessions.SessionExportDialog
import app.hapi.companion.feature.sessions.SessionExportSupport
import app.hapi.companion.ui.markdown.LocalMarkdownRenderCache
import app.hapi.companion.feature.chat.preview.Page
import app.hapi.companion.feature.chat.preview.PreviewDialog
import app.hapi.companion.feature.chat.preview.localHtml
import app.hapi.companion.ui.markdown.LocalMarkdownLinkHandler
import app.hapi.companion.ui.theme.hapi
import app.hapi.data.sse.ConnectionFailure
import app.hapi.protocol.chat.ConversationOutlineItem
import app.hapi.protocol.chat.VisibleChatBlock
import app.hapi.protocol.chat.buildMessageMetadataLabels
import app.hapi.protocol.chat.messageMetadataForBlock
import java.io.File
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/** Pending camera capture across rotation/process death: uri + scratch path. */
private val CameraCaptureSaver = listSaver<CameraCapture?, String>(
    save = { capture ->
        if (capture == null) emptyList() else listOf(capture.uri.toString(), capture.file.absolutePath)
    },
    restore = { saved ->
        if (saved.size < 2) null else CameraCapture(Uri.parse(saved[0]), File(saved[1]))
    },
)

/** Conversation destination. ChatHost owns the shared session and reader navigation. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChatScreen(
    viewModel: ChatViewModel,
    media: ChatMedia,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
    /** null ⇒ mic button hidden (tests / previews without a controller). */
    dictation: DictationController? = null,
    /** Top-bar folder icon → session files browser (B-M4c). */
    onOpenFiles: () -> Unit = {},
    memoryRequest: app.hapi.companion.MemoryRequest? = null,
    balance: app.hapi.companion.DeepSeekBalance? = null,
    /** Markdown file citations → file viewer (full mode; optional line hint). */
    onOpenFile: (path: String, line: Int?) -> Unit = { _, _ -> },
    /** Markdown session citations → push that session's chat (web SessionPathAnchor parity). */
    onOpenSession: (String) -> Unit = {},
    /** null ⇒ no scratchlist top-bar entry (tests / previews). */
    onOpenScratchlist: (() -> Unit)? = null,
    /** null ⇒ no terminal overflow entry (tests / previews). */
    onOpenTerminal: (() -> Unit)? = null,
    /**
     * Agent PTY panel: null ⇒ no entry and no panel (tests /
     * previews). Entry additionally needs header.active + header.agentPty
     * (web `canViewAgentTerminal`); the panel re-checks and shows reasons.
     */
    agentTerminal: AgentTerminalViewModel? = null,
    /** null ⇒ no export entry in the overflow menu (tests / previews). */
    sessionExport: SessionExportSupport? = null,
    transcriptList: androidx.compose.foundation.lazy.LazyListState = androidx.compose.foundation.lazy.rememberLazyListState(),
    readingState: TranscriptReadingState = rememberTranscriptReadingState(viewModel.sessionId),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsState()
    val foreground = lifecycleState.isAtLeast(Lifecycle.State.RESUMED)
    val reconnecting by viewModel.reconnecting.collectAsState()
    val sessionOutage by viewModel.sessionOutageNotice.collectAsState()
    val globalConnectionNotice by viewModel.globalConnectionNotice.collectAsState()
    val isOffline = globalConnectionNotice is GlobalConnectionNotice.Offline
    val historyPaging by viewModel.historyPaging.collectAsState()
    val jumpToken by viewModel.jumpToken.collectAsState()
    val jumpingLatest by viewModel.jumpingLatest.collectAsState()
    val composerState by viewModel.composer.collectAsState()
    val followUpDefaultAdvertised by viewModel.followUpDefaultAdvertised.collectAsState()
    val pendingSchedule by viewModel.pendingSchedule.collectAsState()
    val scratchlistCount by viewModel.scratchlistCount.collectAsState()
    val codexPlanActions by viewModel.codexPlanActions.collectAsState()
    val queuedRows by viewModel.queuedRows.collectAsState()
    val configState by viewModel.config.collectAsState()
    // Older, already attached bridges only update the session summary.
    // Prefer a native transcript event when both arrive together.
    LaunchedEffect(viewModel, foreground) {
        if (foreground) viewModel.modelChanges.collectLatest { message ->
            val since = System.currentTimeMillis() - 3000
            delay(850)
            if (!viewModel.uiState.value.blocks.containsModelNotice(message, since)) {
                snackbarHostState.showSnackbar(message)
            }
        }
    }
    val cursorReopenGate by viewModel.cursorReopenGate.collectAsState()
    val cursorMigrationBanner by viewModel.cursorMigrationBanner.collectAsState()
    // Web `resolveCursorReopenGate` text mapping: the definitive-missing and
    // checking reasons disable the affordances; a probe error keeps them
    // enabled with the unverified hint (#1084).
    val reopenDisabledReason = when (cursorReopenGate.disabledReason) {
        CursorReopenGateReason.Missing -> stringResource(R.string.sessions_reopen_cursor_missing)
        CursorReopenGateReason.Checking -> stringResource(R.string.sessions_reopen_cursor_checking)
        null -> null
    }
    val reopenHint =
        if (cursorReopenGate.probeUnverified) stringResource(R.string.sessions_reopen_cursor_unverified) else null
    val toolbarHeight = maxOf(64.dp, with(LocalDensity.current) { 24.sp.toDp() + 16.sp.toDp() } + 16.dp)
    var configSheetOpen by remember { mutableStateOf(false) }
    var deleteDialogOpen by remember { mutableStateOf(false) }
    var messageInfoBlock by remember { mutableStateOf<VisibleChatBlock?>(null) }
    // Web terminalVisible (SessionChat state): survives rotation, resets on a
    // fresh app entry like the web's per-mount useState.
    var agentTerminalVisible by rememberSaveable { mutableStateOf(false) }
    // Saveable: a SAF export picker open on top may rotate/kill this activity,
    // and the dialog must come back to re-register for its picker result.
    var exportDialogOpen by rememberSaveable { mutableStateOf(false) }
    var shareTurnBlock by remember { mutableStateOf<VisibleChatBlock?>(null) }
    var outlineSheetOpen by remember { mutableStateOf(false) }

    val showAgentTerminal = agentTerminalVisible &&
        agentTerminal != null &&
        !state.isInitialLoading &&
        !state.loadFailed

    DisposableEffect(viewModel) {
        viewModel.setTranscriptVisible(true)
        onDispose { viewModel.setTranscriptVisible(false) }
    }

    LaunchedEffect(foreground, showAgentTerminal, state.readThroughRevision, state.isSyncingTail, state.warning) {
        if (foreground && !showAgentTerminal && state.blocks.isEmpty() && !state.hasMore) {
            viewModel.markDisplayed(state.readThroughRevision, state.renderedReadState)
        }
    }

    val context = LocalContext.current
    val chatVisible = foreground && !showAgentTerminal && !state.isInitialLoading && !state.loadFailed
    LaunchedEffect(viewModel.sessionId, chatVisible) {
        if (chatVisible) app.hapi.companion.fcm.PushNotifications.taskOpened(context, viewModel.sessionId)
    }

    // ------------------------------------------------------------ dictation --
    val questionVoice = remember(viewModel) { QuestionVoice() }
    var voiceTarget by rememberSaveable(viewModel.sessionId) { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    fun receiveVoice(text: String, takeId: String? = null) {
        val target = voiceTarget
        if (target != null) {
            if (!questionVoice.insert(target, text)) {
                scope.launch { snackbarHostState.showSnackbar(context.getString(R.string.question_voice_closed)) }
            }
        } else viewModel.appendDictatedText(text, takeId)
    }
    val dictationState = dictation?.state?.collectAsState()?.value ?: DictationState.Idle
    val dictationAvailable = dictation?.isAvailable?.collectAsState()?.value ?: false
    LaunchedEffect(dictation) {
        dictation?.refreshAvailability()
    }
    LaunchedEffect(dictation, context) {
        dictation?.events?.collect { event ->
            when (event) {
                is DictationEvent.Transcribed -> receiveVoice(event.text, event.takeId)
                DictationEvent.NoProvider -> snackbarHostState.showSnackbar(
                    context.getString(R.string.chat_notice_no_transcription),
                )
                is DictationEvent.Error -> snackbarHostState.showSnackbar(
                    event.detail?.takeUnless { it.startsWith("HTTP ") } ?: context.getString(
                        when (event.kind) {
                            DictationErrorKind.StartFailed -> R.string.chat_dictation_start_failed
                            DictationErrorKind.HubUnreachable -> R.string.chat_dictation_hub_unreachable
                            DictationErrorKind.RecordingFailed -> R.string.chat_dictation_recording_failed
                            DictationErrorKind.NoAudio -> R.string.chat_dictation_no_audio
                            DictationErrorKind.TranscriptionFailed -> R.string.chat_dictation_failed
                        },
                    ),
                )
            }
        }
    }
    var take by remember(viewModel) { mutableStateOf<DeviceDictation?>(null) }
    val voice = take
    val voiceState = voice?.state?.takeUnless { it == DictationState.Idle } ?: dictationState
    DisposableEffect(voice) { onDispose { voice?.cancel() } }
    androidx.lifecycle.compose.LifecycleEventEffect(Lifecycle.Event.ON_STOP) { voice?.cancel() }
    LaunchedEffect(voice, voice?.state) {
        if (voice == null || voice.state == DictationState.Idle) return@LaunchedEffect
        if (voice.state == DictationState.Starting || voice.state == DictationState.Transcribing) {
            val phase = voice.state
            kotlinx.coroutines.delay(if (phase == DictationState.Starting) 8_000 else 25_000)
            if (voice.state == phase) voice.onError(android.speech.SpeechRecognizer.ERROR_CLIENT)
        }
    }
    fun startVoice() {
        if (dictationAvailable) {
            if (dictationState == DictationState.Idle) dictation?.toggle()
        } else {
            val next = DeviceDictation({ receiveVoice(it) }) { message ->
                scope.launch { snackbarHostState.showSnackbar(context.getString(message)) }
            }
            take = next
            next.start(context)
        }
    }
    val micPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) startVoice()
        else scope.launch { snackbarHostState.showSnackbar(context.getString(R.string.chat_notice_mic_permission)) }
    }
    // Some vendors expose only a standalone recognition activity.
    val speech = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == android.app.Activity.RESULT_OK) {
            result.data?.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS)
                ?.firstOrNull()?.takeIf { it.isNotBlank() }?.let { receiveVoice(it) }
        }
    }
    val onDictationToggle: (String?) -> Unit = toggle@{ target ->
        if (voiceState != DictationState.Idle) {
            if (voiceState == DictationState.UploadPaused) dictation?.confirm()
            else if (voiceState is DictationState.Recording) {
                if (voice?.state is DictationState.Recording) voice.finish()
                else if (dictation?.state?.value is DictationState.Recording) dictation.confirm()
            }
            return@toggle
        }
        voiceTarget = target
        if (!dictationAvailable && !android.speech.SpeechRecognizer.isRecognitionAvailable(context)) {
            try {
                speech.launch(android.content.Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                    .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                        android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM))
            } catch (_: android.content.ActivityNotFoundException) {
                scope.launch { snackbarHostState.showSnackbar("设备没有可用的语音识别服务") }
            }
            return@toggle
        }
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED) startVoice()
        else micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
    }
    val cancelVoice: () -> Unit = {
        if (voice != null && voice.state != DictationState.Idle) voice.cancel() else dictation?.cancel()
    }
    val canCancelVoice = voiceState is DictationState.Recording || voiceState == DictationState.UploadPaused ||
        voiceState == DictationState.Transcribing || voice?.state == DictationState.Starting
    androidx.activity.compose.BackHandler(enabled = canCancelVoice, onBack = cancelVoice)
    val slashSuggestions by viewModel.slashSuggestions.collectAsState()
    val skillSuggestions by viewModel.skillSuggestions.collectAsState()
    val mentionSuggestions by viewModel.mentionSuggestions.collectAsState()

    // --------------------------------------------------------- attachments --
    val attachmentItems by viewModel.attachments.items.collectAsState()
    val schedulePicker = remember { mutableStateOf(false) }
    var attachmentSheetOpen by remember { mutableStateOf(false) }
    val preparer = remember { AttachmentPreparer(context) }

    /** Read + policy-apply one pick, then hand it to the upload tray. */
    suspend fun ingestUri(uri: Uri) {
        when (val result = preparer.prepare(uri)) {
            is PrepareResult.Ready -> viewModel.attachments.add(result.attachment)
            is PrepareResult.TooLarge -> snackbarHostState.showSnackbar(
                context.getString(R.string.chat_notice_attachment_too_large, result.filename),
            )
            is PrepareResult.Unreadable -> snackbarHostState.showSnackbar(
                context.getString(R.string.chat_notice_attachment_unreadable, result.filename),
            )
        }
    }

    fun ingestUris(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModel.attachments.prepareInBackground { uris.forEach { ingestUri(it) } }
    }

    // Paste-to-attach: the framework clipboard service, because another
    // app's content-URI grants travel via ClipData and Compose's
    // ClipboardManager is text-only.
    val clipboardManager = remember { context.getSystemService(ClipboardManager::class.java) }

    /** Attachable content URIs on [clip] (empty ⇒ fall through to text paste). */
    fun clipboardAttachableUris(clip: ClipData?): List<Uri> {
        if (clip == null) return emptyList()
        val items = (0 until clip.itemCount).map { ClipboardClipItem(clip.getItemAt(it).uri?.toString()) }
        return ClipboardAttachments.attachableUris(items).map(Uri::parse)
    }

    /** Snapshot the clipboard's attachable URIs and optional detail label. */
    fun readClipboardPick(): Pair<String?, List<Uri>>? {
        val clip = clipboardManager?.primaryClip ?: return null
        val uris = clipboardAttachableUris(clip)
        if (uris.isEmpty()) return null
        val firstMime = if (clip.description.mimeTypeCount > 0) clip.description.getMimeType(0) else null
        return ClipboardAttachments.detailLabel(clip.description.label, firstMime) to uris
    }

    // Ctrl/Cmd+V in the composer: attach clipboard files when present, else
    // report false so the default text paste runs (web handlePaste semantics).
    val pasteFromClipboard: () -> Boolean = {
        val uris = clipboardAttachableUris(clipboardManager?.primaryClip)
        if (uris.isEmpty()) {
            false
        } else {
            // Web `handlePaste`: attachments and scheduledAt are mutually
            // exclusive on the wire — consume the file paste without attaching
            // while a schedule is armed (text-only paste still falls through).
            if (pendingSchedule == null) ingestUris(uris)
            true
        }
    }

    // Clipboard row state for the "+" sheet — read on user tap (satisfying the
    // Android 10+ focused-app clipboard rule) and cleared on dismiss so
    // reopening after copying plain text never flashes a stale clip.
    var clipboardPick by remember { mutableStateOf<Pair<String?, List<Uri>>?>(null) }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(),
    ) { uris -> ingestUris(uris) }
    val documentPickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris -> ingestUris(uris) }

    // The camera app may rotate/kill us while open — keep the scratch target.
    var pendingCapture by rememberSaveable(stateSaver = CameraCaptureSaver) {
        mutableStateOf<CameraCapture?>(null)
    }
    val takePictureLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.TakePicture(),
    ) { success ->
        val capture = pendingCapture
        pendingCapture = null
        if (capture == null) return@rememberLauncherForActivityResult
        if (!success) {
            capture.discard()
            return@rememberLauncherForActivityResult
        }
        scope.launch {
            ingestUri(capture.uri)
            capture.discard()
        }
    }

    fun launchCamera() {
        val capture = preparer.newCameraCapture()
        pendingCapture = capture
        takePictureLauncher.launch(capture.uri)
    }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            launchCamera()
        } else {
            scope.launch {
                snackbarHostState.showSnackbar(context.getString(R.string.chat_notice_camera_permission))
            }
        }
    }
    val onTakePhoto: () -> Unit = {
        // The manifest declares CAMERA (QR pairing), which makes the runtime
        // grant mandatory for ACTION_IMAGE_CAPTURE too.
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED
        if (granted) launchCamera() else cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
    }

    val interactions = remember(state.flavor, state.permissionOverrides, codexPlanActions, state.historyGate, viewModel) {
        ChatInteractions(
            flavor = state.flavor,
            permissionOverrides = state.permissionOverrides,
            resolvePermission = viewModel::resolvePermission,
            retryFailedMessage = viewModel::retryFailedMessage,
            codexPlanActions = codexPlanActions,
            implementCodexPlan = viewModel::implementCodexPlan,
            continueCodexPlan = viewModel::continueCodexPlan,
            historyGate = state.historyGate,
            requestForkCurrent = viewModel::requestForkCurrent,
            requestForkAtMessage = viewModel::requestForkAtMessage,
            requestRewind = viewModel::requestRewind,
        )
    }

    /**
     * Reveal an outline entry's message in the transcript. Detaching from
     * the tail comes first — the follow-tail correction would otherwise
     * snap the list straight back to the newest message. Outline entries
     * and transcript rows use the same zero-based block order.
     */
    val onOutlineSelect: (ConversationOutlineItem) -> Unit = { item ->
        outlineSheetOpen = false
        // Jumping to a message from the outline returns to the transcript so
        // the scrolled target is actually visible instead of hidden behind the
        // agent PTY panel.
        agentTerminalVisible = false
        viewModel.dismissOutlinePaging()
        readingState.followsTail = false
        val rowIndex = state.blocks.indexOfFirst { it.stableId == item.targetBlockId }
        if (rowIndex >= 0) {
            scope.launch { transcriptList.scrollToItem(rowIndex) }
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                expandedHeight = toolbarHeight,
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.chat_back))
                    }
                },
                title = {
                    ChatTitle(
                        header = state.header,
                        reconnecting = reconnecting && !isOffline,
                        isOffline = isOffline,
                        disconnectFailure = sessionOutage?.failure,
                        retry = viewModel::retry,
                    )
                },
                actions = {
                    if (configState.flavor != "codex") {
                        IconButton(onClick = { configSheetOpen = true }) {
                            PeakTuneIcon(stringResource(R.string.chat_open_settings))
                        }
                    }
                    if (configState.flavor == "codex") {
                        TokenMeters(state.contextUsage, viewModel.loadPeakQuota, foreground, balance, viewModel.sessionId)
                    }
                    val inputTranslationAvailable by viewModel.inputTranslationAvailable.collectAsState()
                    SessionOverflowMenu(
                        memoryRequest = memoryRequest, memorySession = viewModel.sessionId,
                        active = state.header.active,
                        onOpenFiles = onOpenFiles,
                        scratchlistCount = scratchlistCount,
                        onOpenScratchlist = if (viewModel.scratchlistEnabled) onOpenScratchlist else null,
                        // Web terminalSupport gating: entry needs an active
                        // session AND a host that reports the capability.
                        onOpenTerminal = if (state.header.active && state.header.terminalSupported) onOpenTerminal else null,
                        // Web canViewAgentTerminal gating for the header toggle
                        // (the PTY panel's own entry point).
                        onToggleAgentTerminal = if (
                            agentTerminal != null && state.header.active && state.header.agentPty
                        ) {
                            { agentTerminalVisible = !agentTerminalVisible }
                        } else {
                            null
                        },
                        onOpenOutline = { outlineSheetOpen = true },
                        translateInputEnabled = state.header.translateInput,
                        // Web parity: offered when the hub has a provider, or to
                        // switch off a session that was left translating.
                        onToggleTranslateInput = if (inputTranslationAvailable || state.header.translateInput) {
                            viewModel::toggleTranslateInput
                        } else {
                            null
                        },
                        onExport = if (sessionExport != null) {
                            { exportDialogOpen = true }
                        } else {
                            null
                        },
                        onReopen = viewModel::reopenSession,
                        reopenDisabledReason = reopenDisabledReason,
                        reopenHint = reopenHint,
                        onDelete = { deleteDialogOpen = true },
                        // Draft-level action, relocated from the composer's
                        // own overflow (one less button in the input bar).
                        onParkDraft = if (viewModel.scratchlistEnabled && composerState.text.isNotBlank()) {
                            viewModel::parkComposerDraft
                        } else {
                            null
                        },
                    )
                },
            )
        },
        snackbarHost = { PeakSnackbarHost(snackbarHostState) },
        bottomBar = {
            app.hapi.companion.ui.theme.ReadingColumn {
                // Edge-to-edge (enforced by targetSdk 35+): the bar owns its own
                // system insets — nav-bar padding when the keyboard is closed,
                // IME padding when open (inset consumption prevents doubling).
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .imePadding(),
                ) {
                    QueuedMessagesBar(
                        rows = queuedRows,
                        onSteer = viewModel::steerQueuedMessage,
                        onRetry = viewModel::retryIndeterminateMessage,
                        onEdit = viewModel::editQueuedMessage,
                        onCancel = viewModel::cancelQueuedMessage,
                    )
                    androidx.compose.runtime.CompositionLocalProvider(
                        app.hapi.companion.feature.chat.attachments.LocalAttachmentTray provides viewModel.attachments,
                    ) {
                    ChatComposer(
                        schedulePicker = schedulePicker,
                        codexControls = if (configState.flavor == "codex") {
                            { card -> PeakControls(card, configState, { configSheetOpen = true }, viewModel::loadModelOptions,
                                viewModel::setModel, viewModel::setEffort, viewModel::setServiceTier) }
                        } else null,
                        state = composerState,
                        onTextChange = viewModel::onComposerChange,
                        onSend = { viewModel.sendMessage() },
                        onSendSteer = { viewModel.sendMessage(steer = true) },
                        onSendQueue = if (followUpDefaultAdvertised) {
                            { viewModel.sendMessage(steer = false) }
                        } else {
                            null
                        },
                        onAbort = viewModel::abortSession,
                        attachments = attachmentItems,
                        onAddAttachment = {
                            clipboardPick = if (pendingSchedule == null) readClipboardPick() else null
                            attachmentSheetOpen = true
                        },
                        onAttachmentRetry = viewModel.attachments::retry,
                        onAttachmentRemove = viewModel.attachments::remove,
                        onAttachmentMove = viewModel.attachments::move,
                        onPasteFromClipboard = pasteFromClipboard,
                        slashSuggestions = slashSuggestions,
                        onSlashCommandSelected = viewModel::selectSlashCommand,
                        skillSuggestions = skillSuggestions,
                        onSkillSelected = viewModel::selectSkillSuggestion,
                        mentionSuggestions = mentionSuggestions,
                        onMentionSelected = viewModel::selectMentionSuggestion,
                        pendingSchedule = pendingSchedule,
                        onScheduleSelected = viewModel::setPendingSchedule,
                        onClearSchedule = { viewModel.setPendingSchedule(null) },
                        dictation = if (dictationAvailable || configState.flavor == "codex" || voiceState != DictationState.Idle) voiceState else null,
                        voiceLevel = {
                            if (dictationState is DictationState.Recording) dictation?.recordingLevel()
                            else voice?.level
                        },
                        canCancelVoice = canCancelVoice,
                        onDictationToggle = { onDictationToggle(questionVoice.focused) },
                        voiceForAnswer = voiceTarget != null,
                        onDictationCancel = cancelVoice,
                        scratchlistCount = scratchlistCount,
                        onToggleScratchlist = if (viewModel.scratchlistEnabled) {
                            viewModel::toggleScratchlistMode
                        } else {
                            null
                        },
                    )
                    }
                }
            }
        },
    ) { padding ->
        // Markdown images pointing at absolute workspace paths are
        // containment-checked against the session root (web `workspacePath`).
        // The root arrives with the session detail after first composition,
        // so it rides on the media object; keyed on the path itself so the
        // media identity (and with it every LocalChatMedia reader) only
        // changes when the root really changes.
        val basePath = state.basePath
        var page by remember(media.sessionId) { mutableStateOf<Page?>(null) }
        val scopedMedia = remember(media, basePath) {
            media.copy(workspacePath = { basePath }, openPage = media.preview?.let { { target -> page = target } })
        }
        val preview = page
        if (preview != null && media.preview != null) {
            PreviewDialog(preview, media.preview) { page = null }
        }
        CompositionLocalProvider(
            LocalQuestionMic provides remember(questionVoice, voiceState, dictationAvailable, configState.flavor) {
                if (dictationAvailable || configState.flavor == "codex") {
                    QuestionMic(questionVoice, voiceState == DictationState.Idle) { key -> onDictationToggle(key) }
                } else null
            },
            app.hapi.companion.feature.chat.composer.LocalVoiceSamples provides viewModel.voiceSamples,
            LocalMarkdownRenderCache provides viewModel.markdownCache,
            LocalChatMedia provides scopedMedia,
            app.hapi.companion.feature.chat.attachments.LocalAttachmentTray provides viewModel.attachments,
            LocalMarkdownLinkHandler provides rememberChatLinkHandler(onOpenFile = { path, line ->
                val html = localHtml(path)
                if (html != null && line == null && media.preview != null)
                    page = Page(html.substringAfterLast('/'), html)
                else onOpenFile(path, line)
            }, onOpenSession = onOpenSession),
            LocalChatInteractions provides interactions,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
            ) {
                when (val notice = globalConnectionNotice) {
                    GlobalConnectionNotice.Offline -> OfflineBanner()
                    is GlobalConnectionNotice.Reconnecting -> if (!reconnecting) ReconnectingBanner(notice)
                    else -> Unit
                }
                val modelError by viewModel.modelError.collectAsState()
                modelError?.let { ModelErrorBanner(it, viewModel::resolveModelError) }
                // Web mounts the banner between header and thread
                // (`SessionChat.tsx`) — metadata-driven via SSE, visible even
                // while the transcript is still loading (#873).
                cursorMigrationBanner?.let { CursorMigrationBanner(state = it) }
                // Collapsed-by-default panels, each mounted only while the
                // session has something to show in it, sharing one height budget.
                // Yield vertical space while the agent PTY panel replaces the
                // transcript so expanded panels cannot crush the terminal grid
                // and its quick-key controls on compact phone screens.
                if (!showAgentTerminal) {
                    ChatPanels(status = state.sessionStatus, roster = state.teamRoster)
                }
                Box(modifier = Modifier.weight(1f)) {
                    when {
                        state.isInitialLoading -> InitialLoading()
                        state.loadFailed -> LoadFailed(onRetry = viewModel::retry)
                        // Web parity: the visible agent terminal REPLACES the
                        // transcript (web hides the thread with display:none);
                        // the composer below stays for chat.
                        showAgentTerminal -> AgentTerminalPanel(
                            viewModel = agentTerminal!!,
                            onHide = { agentTerminalVisible = false },
                            modifier = Modifier.fillMaxSize(),
                        )
                        state.blocks.isEmpty() && !state.hasMore -> EmptyChat()
                        else -> ChatTranscript(
                            state = state, paging = historyPaging, jumpToken = jumpToken,
                            jumpingLatest = jumpingLatest,
                            onViewport = viewModel::readingViewportChanged,
                            onLayout = viewModel::historyLaidOut,
                            foreground = foreground, onTailDisplayed = viewModel::markDisplayed,
                            onLoadOlder = viewModel::loadOlder,
                            onJumpToLatest = viewModel::jumpToLatest,
                            listState = transcriptList, readingState = readingState,
                            messageAggregates = state.messageAggregates,
                            onShowMessageInfo = { messageInfoBlock = it },
                            onShareTurn = { shareTurnBlock = it },
                        )
                    }
                    if (!state.loadFailed) state.warning?.let { warning ->
                        Box(Modifier.align(Alignment.TopCenter).padding(8.dp)) {
                            DegradedBanner(warning, viewModel::retry)
                        }
                    }
                    if (
                        !state.isInitialLoading &&
                        !state.loadFailed &&
                        state.isSyncingTail &&
                        state.blocks.isNotEmpty() &&
                        state.warning == null
                    ) {
                        Box(Modifier.align(Alignment.TopCenter).padding(top = 8.dp)) {
                            SyncingTailPill()
                        }
                    }
                }
                if (foreground && composerState.canSteer && !isOffline && !reconnecting && !showAgentTerminal &&
                    globalConnectionNotice !is GlobalConnectionNotice.Reconnecting && sessionOutage == null
                ) {
                    val start by viewModel.turnStartedAt.collectAsStateWithLifecycle()
                    ThinkingDots(
                        startedAt = start,
                        modifier = Modifier.align(Alignment.CenterHorizontally).padding(vertical = 6.dp),
                    )
                }
            }
        }
    }

    if (attachmentSheetOpen) {
        AttachmentPickerSheet(
            canAttach = pendingSchedule == null,
            onSchedule = if (configState.flavor == "codex" && !composerState.isSending &&
                !composerState.isRestoringAttachments && attachmentItems.isEmpty()
            ) ({ schedulePicker.value = !schedulePicker.value }) else null,
            scratchActive = composerState.scratchlistMode,
            scratchCount = scratchlistCount,
            onToggleScratch = if (configState.flavor == "codex" && viewModel.scratchlistEnabled)
                viewModel::toggleScratchlistMode else null,
            onDismiss = {
                attachmentSheetOpen = false
                clipboardPick = null
            },
            onPickPhotos = {
                photoPickerLauncher.launch(
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo),
                )
            },
            onTakePhoto = onTakePhoto,
            onPickFiles = { documentPickerLauncher.launch(arrayOf("*/*")) },
            clipboardLabel = clipboardPick?.first,
            onPasteFromClipboard = clipboardPick?.let { (_, uris) -> { ingestUris(uris) } },
        )
    }
    if (configSheetOpen) {
        SessionConfigSheet(
            config = configState,
            contextUsage = state.contextUsage,
            onDismiss = { configSheetOpen = false },
            onSetPermissionMode = viewModel::setPermissionMode,
            onSetModel = viewModel::setModel,
            onSetEffort = viewModel::setEffort,
            onLoadModelOptions = viewModel::loadModelOptions,
            onSetServiceTier = viewModel::setServiceTier,
        )
    }
    if (outlineSheetOpen) {
        OutlinePanel(
            items = state.conversationOutline,
            hasMore = state.hasMore,
            loadingMore = state.isLoadingOlder || state.isSyncingTail,
            // Bounded: one page per tap, in history mode; never the
            // transcript's persistent viewport demand.
            onLoadMore = viewModel::loadOlderForOutline,
            onSelect = onOutlineSelect,
            onDismiss = {
                outlineSheetOpen = false
                viewModel.dismissOutlinePaging()
            },
        )
    }
    if (deleteDialogOpen) {
        DeleteSessionDialog(
            sessionTitle = state.header.title,
            onConfirm = {
                deleteDialogOpen = false
                viewModel.deleteSession()
            },
            onDismiss = { deleteDialogOpen = false },
        )
    }
    messageInfoBlock?.let { infoBlock ->
        val labels = remember(infoBlock, state.messageAggregates) {
            messageMetadataForBlock(infoBlock, state.messageAggregates)
                ?.let(::buildMessageMetadataLabels)
                .orEmpty()
        }
        if (labels.isNotEmpty()) {
            MessageMetadataDialog(
                labels = labels,
                onDismiss = { messageInfoBlock = null },
            )
        }
    }
    if (exportDialogOpen && sessionExport != null) {
        SessionExportDialog(
            sessionId = viewModel.sessionId,
            support = sessionExport,
            onDismiss = { exportDialogOpen = false },
            onSaved = { filename ->
                scope.launch {
                    snackbarHostState.showSnackbar(
                        context.getString(R.string.session_export_saved, filename),
                    )
                }
            },
        )
    }
    shareTurnBlock?.let { shareBlock ->
        ShareTurnDialog(
            target = shareBlock,
            blocks = state.blocks,
            info = state.shareTurnInfo,
            onDismiss = { shareTurnBlock = null },
        )
    }

    val conversationHistory by viewModel.conversationHistory.collectAsState()
    conversationHistory.dialog?.let { action ->
        HistoryActionConfirmDialog(
            action = action,
            pending = conversationHistory.opPending,
            onConfirm = viewModel::confirmHistoryAction,
            onDismiss = viewModel::dismissHistoryDialog,
        )
    }
    if (conversationHistory.rewindFallbackLocalId != null) {
        RewindFallbackDialog(
            pending = conversationHistory.opPending,
            onConfirm = viewModel::confirmRewindFallback,
            onDismiss = viewModel::dismissRewindFallback,
        )
    }
}

@Composable
private fun ChatTitle(
    header: ChatHeaderUi,
    reconnecting: Boolean,
    isOffline: Boolean = false,
    disconnectFailure: ConnectionFailure? = null,
    retry: () -> Unit,
) {
    Column(Modifier.heightIn(min = 48.dp).then(if (reconnecting) Modifier.clickable(onClick = retry) else Modifier),
        verticalArrangement = Arrangement.Center) {
        Text(header.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        val subtitle = when {
            isOffline -> stringResource(R.string.chat_header_offline)
            reconnecting && disconnectFailure != null ->
                stringResource(R.string.chat_reconnecting_with_reason, connectionFailureReasonText(disconnectFailure))
            reconnecting -> stringResource(R.string.chat_reconnecting_retry)
            else -> header.subtitle.orEmpty()
        }
        // Always reserve the subtitle slot; reconnect phases never resize the transcript.
        Text(
            subtitle,
            style = app.hapi.companion.ui.theme.HapiTypography.caption,
            color = if (isOffline || reconnecting) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun SyncingTailPill() {
    Surface(
        shape = androidx.compose.foundation.shape.RoundedCornerShape(999.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface,
        tonalElevation = 2.dp,
        shadowElevation = 2.dp,
        modifier = Modifier.testTag("chat-syncing-tail-pill"),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
        ) {
            CircularProgressIndicator(
                strokeWidth = 1.5.dp,
                modifier = Modifier.size(12.dp),
            )
            Text(
                text = stringResource(R.string.chat_syncing_latest_messages),
                style = MaterialTheme.typography.labelSmall,
            )
        }
    }
}

/**
 * Maps raw English exception messages from `MessageWindowStore` into localized
 * string resource ids so `DegradedBanner` never leaks raw socket exceptions.
 */
internal fun localizedWindowWarningRes(rawWarning: String): Int {
    val lower = rawWarning.lowercase(Locale.ROOT)
    return when {
        "merged tool call" in lower -> R.string.chat_warning_refresh_tool_failed
        "older messages" in lower || "history cursor" in lower -> R.string.chat_warning_older_load_failed
        "timed out" in lower || "timeout" in lower -> R.string.chat_warning_sync_timeout
        "unable to resolve" in lower ||
            "connection abort" in lower ||
            "connection reset" in lower ||
            "failed to connect" in lower ||
            "network is unreachable" in lower ||
            "unexpected end of stream" in lower ||
            "broken pipe" in lower ||
            "offline" in lower ||
            "econn" in lower ||
            "socket" in lower -> R.string.chat_warning_network_error
        else -> R.string.chat_warning_sync_failed
    }
}

@Composable
private fun DegradedBanner(warning: String, onRetry: () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = stringResource(localizedWindowWarningRes(warning)),
                style = MaterialTheme.typography.labelMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 16.dp, top = 6.dp, bottom = 6.dp),
            )
            TextButton(onClick = onRetry) { Text(stringResource(R.string.chat_retry)) }
        }
    }
}

// ----------------------------------------------------------------- states --

@Composable
private fun InitialLoading() {
    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        CircularProgressIndicator()
        Spacer(modifier = Modifier.size(12.dp))
        Text(
            text = stringResource(R.string.chat_loading_messages),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun LoadFailed(onRetry: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(text = stringResource(R.string.chat_load_failed_title), style = MaterialTheme.typography.titleMedium)
        Spacer(modifier = Modifier.size(8.dp))
        Text(
            text = stringResource(R.string.chat_load_failed_hint),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(modifier = Modifier.size(12.dp))
        TextButton(onClick = onRetry) { Text(stringResource(R.string.chat_retry)) }
    }
}

@Composable
private fun EmptyChat() {
    Column(
        modifier = Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(text = stringResource(R.string.chat_empty_title), style = MaterialTheme.typography.titleMedium)
        Spacer(modifier = Modifier.size(8.dp))
        Text(
            text = stringResource(R.string.chat_empty_hint),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

// ------------------------------------------------------------- notices --

/**
 * Localize a [ChatNotice] (B-M5a). Server/exception detail text, when
 * present, is shown verbatim — matching the pre-i18n `message ?: fallback`
 * behavior — so hub-side wording is never mistranslated.
 */
internal fun chatNoticeText(context: Context, notice: ChatNotice): String = when (notice) {
    ChatNotice.DraftParked -> context.getString(R.string.chat_notice_draft_parked)
    ChatNotice.ScratchlistFull -> context.getString(R.string.chat_notice_scratchlist_full)
    ChatNotice.ScratchlistParkFailed -> context.getString(R.string.chat_notice_park_failed)
    ChatNotice.ScratchlistPromoteStagingFailed ->
        context.getString(R.string.chat_notice_scratchlist_stage_failed)
    ChatNotice.ScratchlistRehydratePartial ->
        context.getString(R.string.chat_notice_scratchlist_rehydrate_failed)
    ChatNotice.AttachmentsUploading -> context.getString(R.string.chat_notice_attachments_uploading)
    ChatNotice.PromotedAttachmentsLoading ->
        context.getString(R.string.chat_notice_promoted_attachments_loading)
    ChatNotice.ResumeFailed -> context.getString(R.string.chat_notice_resume_failed)
    ChatNotice.QueuedEditFilesUnavailable -> context.getString(R.string.chat_edit_files_unavailable)
    ChatNotice.QueuedEditKeptDraft -> context.getString(R.string.chat_notice_edit_kept_draft)
    ChatNotice.QueuedEditScheduleDropped -> context.getString(R.string.chat_notice_edit_schedule_dropped)
    ChatNotice.ScheduleAttachmentConflict -> context.getString(R.string.chat_notice_schedule_attachment_conflict)
    ChatNotice.QueuedAlreadyDelivered -> context.getString(R.string.chat_notice_already_delivered)
    ChatNotice.PermissionAlreadyHandled -> context.getString(R.string.chat_notice_request_already_handled)
    ChatNotice.DeleteConflictActive -> context.getString(R.string.sessions_error_delete_active)
    is ChatNotice.ModelErrorFailed -> notice.detail ?: context.getString(R.string.chat_model_error_failed)
    is ChatNotice.AbortFailed -> notice.detail ?: context.getString(R.string.chat_notice_abort_failed)
    is ChatNotice.RenameFailed -> notice.detail ?: context.getString(R.string.chat_notice_rename_failed)
    is ChatNotice.DeleteFailed -> notice.detail ?: context.getString(R.string.chat_notice_delete_failed)
    is ChatNotice.ReopenFailed -> notice.detail ?: context.getString(R.string.sessions_reopen_failed_fallback)
    is ChatNotice.CancelQueuedFailed -> notice.detail ?: context.getString(R.string.chat_notice_cancel_failed)
    is ChatNotice.SteerFailed -> notice.detail ?: context.getString(R.string.chat_notice_steer_failed)
    is ChatNotice.PermissionRequestFailed -> notice.detail ?: context.getString(R.string.chat_notice_request_failed)
    is ChatNotice.ModelsLoadFailed -> notice.detail ?: context.getString(R.string.chat_notice_models_failed)
    is ChatNotice.ReadStateFailed -> notice.detail ?: context.getString(R.string.chat_notice_read_state_failed)
    is ChatNotice.ConfigUpdateFailed -> notice.detail ?: context.getString(R.string.chat_notice_config_failed)
    is ChatNotice.TranslateInputFailed -> notice.detail ?: context.getString(R.string.chat_notice_config_failed)
    is ChatNotice.ForkFailed -> notice.detail ?: context.getString(R.string.chat_notice_fork_failed)
    is ChatNotice.RewindFailed -> notice.detail ?: context.getString(R.string.chat_notice_rewind_failed)
    ChatNotice.RewindDiverged -> context.getString(R.string.chat_notice_rewind_diverged)
}

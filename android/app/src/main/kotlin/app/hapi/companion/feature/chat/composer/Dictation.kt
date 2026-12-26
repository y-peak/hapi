package app.hapi.companion.feature.chat.composer

import app.hapi.data.api.HapiApi
import app.hapi.protocol.wire.TranscriptionProviderInfo
import app.hapi.protocol.wire.TranscriptionProvidersResponse
import app.hapi.protocol.wire.TranscriptionResponse
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.isActive

/**
 * Append a finished transcript to the composer text with a single space
 * separator (web `appendTranscript`, `useDictation.ts`).
 */
fun appendTranscript(text: String, transcript: String): String {
    val addition = transcript.trim()
    if (addition.isEmpty()) return text
    if (text.isEmpty()) return addition
    val separator = if (text.last().isWhitespace()) "" else " "
    return "$text$separator$addition"
}

/** Transport seam over the hub's two dictation endpoints (fake in tests). */
interface DictationApi {
    /** `GET /api/voice/transcription/providers`. */
    suspend fun transcriptionProviders(): TranscriptionProvidersResponse

    /** `POST /api/voice/transcription` (multipart, `mode=standard`). */
    suspend fun transcribe(
        audio: ByteArray,
        filename: String,
        mimeType: String,
        provider: String,
        language: String?,
    ): TranscriptionResponse
}

/** Production [DictationApi] over [HapiApi]. */
class HapiDictationApi(internal val api: HapiApi) : DictationApi {
    override suspend fun transcriptionProviders(): TranscriptionProvidersResponse =
        api.getTranscriptionProviders()

    override suspend fun transcribe(
        audio: ByteArray,
        filename: String,
        mimeType: String,
        provider: String,
        language: String?,
    ): TranscriptionResponse =
        api.transcribeVoice(audio, filename, mimeType, provider, mode = "standard", language = language)
}

/**
 * Recorder seam (production: [MediaRecorderDictation] — AAC/m4a via the
 * framework `MediaRecorder`; tests: scripted bytes).
 */
interface DictationRecorder {
    /** Peak since the previous sample, normalized to 0..1. */
    fun level(): Float? = null

    /** Container filename the produced audio should upload under (`speech.m4a`). */
    val filename: String

    /** MIME type of the produced audio (`audio/mp4`). */
    val mimeType: String

    /** Begin capturing; throws when the microphone cannot be opened. */
    fun start()

    /** Stop and finalize the take; the recorded bytes, or null when nothing usable was captured. */
    fun stop(): ByteArray?

    /** Abandon the take, discarding any captured data. */
    fun cancel()
}

internal interface StreamingRecorder : DictationRecorder {
    val pendingId: String?
    fun finishCapture(): Boolean
    fun fallbackAudio(): ByteArray?
    suspend fun result(retry: Boolean): Pair<String, String>?
}

/** The mic button / recording chip state machine. */
sealed interface DictationState {
    /** No take in progress — mic button shows the idle glyph. */
    data object Idle : DictationState

    /** Provider discovery / recorder spin-up after the first press. */
    data object Starting : DictationState

    /** Capturing; the chip derives elapsed time from [startedAtMs]. */
    data class Recording(val startedAtMs: Long) : DictationState

    /** Upload + transcription in flight — mic button shows a spinner. */
    data object Transcribing : DictationState

    /** Capture has stopped. Retain this take until the user resumes it or explicitly cancels. */
    data object UploadPaused : DictationState
}

/** One-shot dictation outcomes for the screen. */
sealed interface DictationEvent {
    /** Final transcript — append to the composer via [appendTranscript]. */
    data class Transcribed(val text: String, val takeId: String? = null) : DictationEvent

    /** The hub has no transcription provider configured. */
    data object NoProvider : DictationEvent

    /**
     * Recording or transcription failed (snackbar). [kind] localizes at the
     * UI layer; [detail] is server/exception text shown verbatim when present.
     */
    data class Error(val kind: DictationErrorKind, val detail: String? = null) : DictationEvent
}

/** Semantic dictation failure kinds (B-M5a) — resolved to strings by the UI. */
enum class DictationErrorKind {
    StartFailed,
    HubUnreachable,
    RecordingFailed,
    NoAudio,
    TranscriptionFailed,
}

/**
 * Web `resolveProvider` (`useVoiceInputPreferences.ts`) adapted to the
 * standard-only pipeline: the stored choice wins while the hub still offers it
 * with `standard`; otherwise the first standard-capable provider in the hub's
 * own preference order. Realtime-only entries (`browser-local`) never qualify.
 */
fun resolveStandardProvider(
    preferredId: String?,
    providers: List<TranscriptionProviderInfo>,
): TranscriptionProviderInfo? {
    val standard = providers.filter { it.modes.contains("standard") }
    return standard.firstOrNull { it.id == preferredId } ?: standard.firstOrNull()
}

/**
 * Press-to-toggle dictation (B-M3ce): [refreshAvailability] discovers a provider
 * on chat entry (`GET /providers`, first entry supporting `standard`). The first
 * [toggle] reuses it (or discovers one) and starts the recorder; the second
 * stops it and posts the audio to
 * `POST /api/voice/transcription`, emitting [DictationEvent.Transcribed]
 * with the hub's text. [cancel] abandons the take without uploading.
 *
 * Web reference: `useDictation.ts` (standard mode; the realtime path is out
 * of scope for v1). [preferredProviderId] is the settings-backed provider
 * choice (web `hapi-transcription-provider`), resolved against the hub list
 * and re-read per take; [languageCode] is the settings-backed BCP-47 override
 * (web `hapi-voice-lang`), null = auto-detect.
 *
 * Plain constructor over seams — JVM tests drive it with fakes.
 */
class DictationController(
    private val api: DictationApi,
    private val recorder: DictationRecorder,
    private val scope: CoroutineScope,
    private val now: () -> Long = System::currentTimeMillis,
    private val preferredProviderId: () -> String? = { null },
    private val languageCode: () -> String? = { null },
) {
    private val stream = (recorder as? StreamingRecorder) ?: (api as? HapiDictationApi)?.let { PeakRecorder(it.api, scope) }
    private var activeRecorder: DictationRecorder = recorder
    private val _state = MutableStateFlow<DictationState>(DictationState.Idle)
    val state: StateFlow<DictationState> = _state.asStateFlow()

    fun recordingLevel(): Float? =
        if (state.value is DictationState.Recording) activeRecorder.level() else null

    /** Hidden until the hub confirms a standard-capable provider. */
    private val _isAvailable = MutableStateFlow(false)
    val isAvailable: StateFlow<Boolean> = _isAvailable.asStateFlow()

    private val _events = MutableSharedFlow<DictationEvent>(extraBufferCapacity = 8)
    val events: SharedFlow<DictationEvent> = _events.asSharedFlow()

    /** Reused across takes; refreshed when the composer appears. */
    private var cachedProviderId: String? = null

    /**
     * The provider preference the cache was resolved under. A settings change
     * (different stored id) invalidates the memoized provider so the next take
     * re-resolves; unchanged preferences keep discovery to one call.
     */
    private var cachedForPreference: String? = null
    private var cacheInitialized = false

    private var job: Job? = null
    private var refreshingAvailability = false

    private fun invalidateCacheOnPreferenceChange() {
        val preferred = preferredProviderId()
        if (!cacheInitialized || cachedForPreference != preferred) {
            cachedProviderId = null
            cachedForPreference = preferred
            cacheInitialized = true
        }
    }

    /** Silent preflight; no microphone access or notices on chat entry. */
    suspend fun refreshAvailability() {
        if (_state.value != DictationState.Idle || refreshingAvailability) return
        refreshingAvailability = true
        cachedProviderId = null
        cachedForPreference = preferredProviderId()
        cacheInitialized = true
        _isAvailable.value = false
        try {
            cachedProviderId = discoverProvider(reportErrors = false)
            _isAvailable.value = cachedProviderId != null
        } finally {
            refreshingAvailability = false
        }
    }

    /** Mic button press: Idle → record, Recording → stop + transcribe. */
    fun toggle() {
        when (_state.value) {
            DictationState.Idle -> startRecording()
            is DictationState.Recording, DictationState.UploadPaused -> confirm()
            // Starting/Transcribing: an operation is already in flight.
            DictationState.Starting, DictationState.Transcribing -> Unit
        }
    }

    fun confirm() {
        if (_state.value is DictationState.Recording) stopAndTranscribe()
        else if (_state.value == DictationState.UploadPaused) stopAndTranscribe(retry = true)
    }

    /** Discard a recording or stop waiting for its transcript. */
    fun cancel() {
        if (_state.value == DictationState.Starting) {
            job?.cancel()
            _state.value = DictationState.Idle
            return
        }
        if (_state.value == DictationState.Transcribing || _state.value == DictationState.UploadPaused) {
            job?.cancel()
            if (activeRecorder === stream) stream?.cancel()
            _state.value = DictationState.Idle
            return
        }
        if (_state.value !is DictationState.Recording) return
        runCatching { activeRecorder.cancel() }
        _state.value = DictationState.Idle
    }

    private fun startRecording() {
        if (job?.isActive == true || refreshingAvailability) return
        _state.value = DictationState.Starting
        job = scope.launch {
            invalidateCacheOnPreferenceChange()
            val provider = cachedProviderId ?: discoverProvider() ?: run {
                _state.value = DictationState.Idle
                return@launch
            }
            cachedProviderId = provider
            _isAvailable.value = true
            try {
                activeRecorder = recorder
                if (provider == "openai-compatible" && stream != null) {
                    try {
                        stream.start()
                        activeRecorder = stream
                    } catch (_: Exception) {
                        recorder.start()
                    }
                } else recorder.start()
                _state.value = DictationState.Recording(now())
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Exception) {
                _events.tryEmit(DictationEvent.Error(DictationErrorKind.StartFailed, error.message))
                _state.value = DictationState.Idle
            }
        }
    }

    /** @return the chosen provider id, or null; preflight suppresses failure events. */
    private suspend fun discoverProvider(reportErrors: Boolean = true): String? {
        val providers = try {
            api.transcriptionProviders().providers
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Exception) {
            if (reportErrors) {
                _events.tryEmit(DictationEvent.Error(DictationErrorKind.HubUnreachable, error.message))
            }
            return null
        }
        // Stored preference first, then the hub's own order — both restricted
        // to providers that can transcribe an uploaded file (`standard`).
        val chosen = resolveStandardProvider(preferredProviderId(), providers)
        if (chosen == null && reportErrors) {
            _events.tryEmit(DictationEvent.NoProvider)
        }
        return chosen?.id
    }

    private fun stopAndTranscribe(retry: Boolean = false) {
        val provider = cachedProviderId ?: return
        val streaming = stream?.takeIf { activeRecorder === it }
        _state.value = DictationState.Transcribing
        job = scope.launch {
            var capturing = !retry
            var paused = false
            try {
                val audio = if (streaming != null) {
                    if (!retry && !withContext(Dispatchers.IO) { streaming.finishCapture() }) {
                        _events.tryEmit(DictationEvent.Error(DictationErrorKind.NoAudio))
                        return@launch
                    }
                    null
                } else activeRecorder.stop()
                capturing = false
                val live = streaming?.result(retry)
                val text = if (live != null) live.first else {
                    val wav = audio ?: withContext(Dispatchers.IO) { streaming?.fallbackAudio() }
                    if (wav == null || wav.isEmpty()) {
                        _events.tryEmit(DictationEvent.Error(DictationErrorKind.NoAudio))
                        return@launch
                    }
                    api.transcribe(
                        audio = wav,
                        filename = activeRecorder.filename,
                        mimeType = activeRecorder.mimeType,
                        provider = provider,
                        language = languageCode(),
                    ).text
                }
                if (!isActive) return@launch
                if (text.isBlank()) _events.tryEmit(DictationEvent.Error(DictationErrorKind.NoAudio))
                else _events.tryEmit(DictationEvent.Transcribed(text, live?.second))
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Exception) {
                if (!capturing && streaming?.pendingId != null && transientVoiceError(error)) {
                    paused = true
                } else {
                    streaming?.cancel()
                    val kind = if (capturing) DictationErrorKind.RecordingFailed else DictationErrorKind.TranscriptionFailed
                    _events.tryEmit(DictationEvent.Error(kind, if (streaming == null) error.message else null))
                }
            } finally {
                if (isActive) _state.value = if (paused) DictationState.UploadPaused else DictationState.Idle
            }
        }
    }
}

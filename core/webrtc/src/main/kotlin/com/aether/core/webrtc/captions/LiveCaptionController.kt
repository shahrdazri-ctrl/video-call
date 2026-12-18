package com.aether.core.webrtc.captions

import android.content.Context
import android.os.Build
import com.aether.core.common.PersianSpeech
import com.aether.core.common.dispatchers.AetherDispatchers
import com.aether.core.common.log.SafeLogger
import com.aether.core.common.time.Clock
import com.aether.core.webrtc.engine.CallAudioTaps
import com.aether.core.webrtc.engine.PlaybackPcmListener
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class CaptionStatus { OFF, STARTING, RUNNING, NEEDS_MODEL, DOWNLOADING, UNAVAILABLE }

data class CaptionUiState(
    val status: CaptionStatus = CaptionStatus.OFF,
    val engine: CaptionEngineKind? = null,
    val lines: ImmutableList<String> = persistentListOf(),
    val downloadProgress: Float? = null,
)

/** Chooses and constructs the recognizer; replaced in tests. */
fun interface CaptionEngineSelector {
    fun select(): CaptionEngine?
}

/**
 * Live call captions (Phase 157). Decoded far-end audio from [CallAudioTaps] is downmixed to 16 kHz on the playout
 * thread, queued (bounded, oldest dropped) and recognised on a single IO worker; text never leaves the device.
 * Engine preference: Android 13+ on-device SpeechRecognizer, else Vosk with a model the user downloaded
 * ([installModel]); otherwise [CaptionStatus.NEEDS_MODEL].
 */
@Singleton
class LiveCaptionController internal constructor(
    private val taps: CallAudioTaps,
    private val clock: Clock,
    worker: CoroutineDispatcher,
    val modelStore: VoskModelStore,
    private val selectorFactory: (LiveCaptionController) -> CaptionEngineSelector,
) {
    @Inject
    constructor(
        @ApplicationContext context: Context,
        taps: CallAudioTaps,
        clock: Clock,
        dispatchers: AetherDispatchers,
    ) : this(
        taps,
        clock,
        dispatchers.io.limitedParallelism(1),
        VoskModelStore(File(context.noBackupFilesDir, "vosk")),
        { controller -> defaultSelector(context, controller) },
    ) {
        voskModel = VoskModelSpec(
            PersianSpeech.LANGUAGE, PersianSpeech.ID, PersianSpeech.ARCHIVE, PersianSpeech.SHA256, PersianSpeech.BYTES,
        )
    }

    private val scope = CoroutineScope(SupervisorJob() + worker)
    private val _state = MutableStateFlow(CaptionUiState())
    val state: StateFlow<CaptionUiState> = _state.asStateFlow()
    private val transcript = CaptionTranscript()

    /** The bundled descriptor is small. The model is downloaded only by an explicit user action. */
    @Volatile
    var voskModel: VoskModelSpec? = null

    private var installing = false
    private var session: Job? = null
    private var frames: Channel<ShortArray>? = null
    private var listener: PlaybackPcmListener? = null

    fun enable() = scope.launch {
        if (session?.isActive == true || state.value.status == CaptionStatus.STARTING) return@launch
        if (installing) {
            _state.update { it.copy(status = CaptionStatus.DOWNLOADING) }
            return@launch
        }
        _state.update { it.copy(status = CaptionStatus.STARTING) }
        val engine = selectorFactory(this@LiveCaptionController).select()
        if (engine == null) {
            _state.update { it.copy(status = if (voskModel != null) CaptionStatus.NEEDS_MODEL else CaptionStatus.UNAVAILABLE) }
            return@launch
        }
        val started = engine.start()
        if (!started || state.value.status != CaptionStatus.STARTING) {
            engine.stop()
            if (state.value.status == CaptionStatus.STARTING) {
                val offer = engine.kind == CaptionEngineKind.PLATFORM_ON_DEVICE && voskModel != null
                _state.update { it.copy(status = if (offer) CaptionStatus.NEEDS_MODEL else CaptionStatus.UNAVAILABLE) }
            }
            return@launch
        }
        val queue = Channel<ShortArray>(QUEUE_BLOCKS, BufferOverflow.DROP_OLDEST)
        frames = queue
        val downsampler = PcmDownsampler()
        val tap = PlaybackPcmListener { rate, channels, pcm -> queue.trySend(downsampler.convert(rate, channels, pcm)) }
        listener = tap
        taps.addPlaybackListener(tap)
        _state.update { it.copy(status = CaptionStatus.RUNNING, engine = engine.kind) }
        session = scope.launch {
            launch {
                engine.segments.collect { segment ->
                    transcript.onSegment(segment, clock.nowMillis())
                    publish()
                }
            }
            launch {
                while (true) {
                    delay(EXPIRY_TICK_MS)
                    publish()
                }
            }
            try {
                for (block in queue) engine.feed(block, block.size)
            } finally {
                engine.stop()
            }
        }
    }

    fun disable() = scope.launch { stopSession(CaptionStatus.OFF) }

    internal fun platformUnavailable() = scope.launch {
        val current = state.value
        if (current.status == CaptionStatus.STARTING || current.engine == CaptionEngineKind.PLATFORM_ON_DEVICE) {
            stopSession(if (voskModel == null) CaptionStatus.UNAVAILABLE else CaptionStatus.NEEDS_MODEL)
        }
    }

    private fun stopSession(status: CaptionStatus) {
        listener?.let(taps::removePlaybackListener)
        listener = null
        frames?.close()
        frames = null
        session?.cancel()
        session = null
        transcript.clear()
        _state.value = CaptionUiState(status = status)
    }

    /** Downloads and installs the Vosk model, then starts captions. */
    fun installModel(spec: VoskModelSpec) = scope.launch {
        if (installing || state.value.status != CaptionStatus.NEEDS_MODEL) return@launch
        installing = true
        voskModel = spec
        _state.update { it.copy(status = CaptionStatus.DOWNLOADING, downloadProgress = 0f) }
        try {
            withContext(Dispatchers.IO) {
                modelStore.install(spec) { p ->
                    _state.update { if (it.status == CaptionStatus.DOWNLOADING) it.copy(downloadProgress = p) else it }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            SafeLogger.w(TAG, e) { "caption model install failed" }
            _state.update { if (it.status == CaptionStatus.DOWNLOADING) CaptionUiState(status = CaptionStatus.NEEDS_MODEL) else it }
            return@launch
        } finally {
            installing = false
        }
        if (state.value.status == CaptionStatus.DOWNLOADING) {
            _state.update { it.copy(downloadProgress = null) }
            enable()
        }
    }

    private fun publish() {
        val lines = transcript.lines(clock.nowMillis())
        if (lines != _state.value.lines) _state.update { it.copy(lines = lines) }
    }

    private companion object {
        const val TAG = "LiveCaptions"
        const val QUEUE_BLOCKS = 100
        const val EXPIRY_TICK_MS = 1_000L

        fun defaultSelector(context: Context, controller: LiveCaptionController) = CaptionEngineSelector {
            val spec = controller.voskModel
            val onDeviceSupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
            when {
                spec != null && controller.modelStore.isInstalled(spec) -> VoskCaptionEngine(controller.modelStore.modelDir(spec))
                onDeviceSupported && OnDeviceSpeechCaptionEngine.available(context) ->
                    OnDeviceSpeechCaptionEngine(context) { controller.platformUnavailable() }
                else -> null
            }
        }
    }
}

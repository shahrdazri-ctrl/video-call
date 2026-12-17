package com.aether.core.media.circle

import android.content.Context
import android.net.Uri
import androidx.camera.core.Preview
import androidx.compose.runtime.Immutable
import androidx.lifecycle.LifecycleOwner
import com.aether.core.common.dispatchers.AetherDispatchers
import com.aether.core.common.log.SafeLogger
import com.aether.core.media.pipeline.OutgoingMediaPipeline
import com.aether.core.media.pipeline.PreparedVideo
import com.aether.core.media.storage.MediaWorkspace
import com.aether.core.media.video.VideoCodec
import com.aether.core.media.video.VideoPreset
import com.aether.core.media.video.VideoTranscodeRequest
import com.aether.core.media.voice.VoiceRecordingEffect
import com.aether.core.media.voice.VoiceRecordingEvent
import com.aether.core.media.voice.VoiceRecordingPhase
import com.aether.core.media.voice.VoiceRecordingStateMachine
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.IOException
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** UI state of the circle recorder overlay. */
@Immutable
data class VideoCircleUiState(
    val phase: VoiceRecordingPhase = VoiceRecordingPhase.Idle,
    val capture: VideoCircleCaptureState = VideoCircleCaptureState(),
    val isEncoding: Boolean = false,
    val error: Boolean = false,
) {
    /** Ring progress toward the 60 s cap. */
    val recordProgress: Float get() = (capture.elapsedMs.toFloat() / VideoCircleSpec.MAX_DURATION_MS).coerceIn(0f, 1f)
}

/**
 * Hold-to-record round video notes: the same gesture grammar as voice notes ([VoiceRecordingStateMachine]: hold,
 * slide up to lock, slide to cancel, release to send), driving [VideoCircleRecorder]. On send, the raw capture is
 * re-encoded to the 360×360 circle spec and handed to [onSend] with its ThumbHash placeholder.
 */
class VideoCircleController @Inject constructor(
    @ApplicationContext context: Context,
    workspace: MediaWorkspace,
    private val pipeline: OutgoingMediaPipeline,
    private val dispatchers: AetherDispatchers,
) {
    val recorder = VideoCircleRecorder(context, workspace)
    private lateinit var scope: CoroutineScope
    private lateinit var machine: VoiceRecordingStateMachine
    private var onSend: (PreparedVideo) -> Unit = {}
    private var mirror: Job? = null

    private val _state = MutableStateFlow(VideoCircleUiState())
    val state: StateFlow<VideoCircleUiState> = _state.asStateFlow()

    fun attach(scope: CoroutineScope, lockDistancePx: Float, cancelDistancePx: Float, rtl: Boolean, onSend: (PreparedVideo) -> Unit) {
        this.scope = scope
        this.onSend = onSend
        machine = VoiceRecordingStateMachine(lockDistancePx, cancelDistancePx, VideoCircleSpec.MIN_DURATION_MS, rtl)
        mirror?.cancel()
        mirror = scope.launch(dispatchers.main) { recorder.state.collect { c -> _state.update { it.copy(capture = c) } } }
    }

    suspend fun bindCamera(owner: LifecycleOwner, surfaceProvider: Preview.SurfaceProvider) {
        try {
            recorder.bind(owner, surfaceProvider)
        } catch (e: VideoCircleRecorder.NoCameraException) {
            SafeLogger.w(TAG, e) { "no camera" }
            _state.update { it.copy(error = true) }
        }
    }

    fun dispatch(event: VoiceRecordingEvent) {
        when (machine.on(event, recorder.state.value.elapsedMs)) {
            VoiceRecordingEffect.START -> start()
            VoiceRecordingEffect.PAUSE -> recorder.pause()
            VoiceRecordingEffect.RESUME -> recorder.resume()
            // Circles have no separate review step: stopping a locked circle sends it.
            VoiceRecordingEffect.STOP_FOR_REVIEW, VoiceRecordingEffect.SEND -> finish()
            VoiceRecordingEffect.DISCARD -> recorder.cancel()
            VoiceRecordingEffect.LOCKED, null -> Unit
        }
        val phase = if (machine.phase == VoiceRecordingPhase.Review) VoiceRecordingPhase.Idle else machine.phase
        _state.update { it.copy(phase = phase) }
    }

    fun flip() = recorder.flip()

    fun release() {
        mirror?.cancel()
        recorder.unbind()
    }

    private fun start() {
        try {
            recorder.start()
            _state.update { it.copy(error = false) }
        } catch (e: IllegalStateException) {
            SafeLogger.w(TAG, e) { "circle recording unavailable" }
            machine.on(VoiceRecordingEvent.Cancel)
            _state.update { it.copy(error = true) }
        }
    }

    private fun finish() {
        if (machine.phase == VoiceRecordingPhase.Review) machine.on(VoiceRecordingEvent.Send)
        scope.launch(dispatchers.main) {
            _state.update { it.copy(isEncoding = true) }
            val raw = recorder.stop()
            try {
                if (raw != null) {
                    val prepared = pipeline.prepareVideo(request(Uri.fromFile(raw)))
                    onSend(prepared)
                }
            } catch (e: IOException) {
                SafeLogger.w(TAG, e) { "circle encode failed" }
                _state.update { it.copy(error = true) }
            } finally {
                raw?.delete()
                _state.update { it.copy(isEncoding = false) }
            }
        }
    }

    internal companion object {
        private const val TAG = "CircleController"

        fun request(source: Uri) = VideoTranscodeRequest(
            source = source,
            preset = VideoPreset.DATA_SAVER,
            allowedCodecs = listOf(VideoCodec.H264),
            squareEdge = VideoCircleSpec.EDGE,
            videoBitrate = VideoCircleSpec.VIDEO_BITRATE,
            audioBitrate = VideoCircleSpec.AUDIO_BITRATE,
        )
    }
}

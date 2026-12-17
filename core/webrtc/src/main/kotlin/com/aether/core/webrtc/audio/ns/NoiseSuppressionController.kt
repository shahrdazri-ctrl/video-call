package com.aether.core.webrtc.audio.ns

import com.aether.core.webrtc.engine.AudioProcessingConfig
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import livekit.org.webrtc.ExternalAudioProcessingFactory

/**
 * Process-wide microphone mode (Phase 151). The spectral gate switches instantly; APM constraints of [sourceConfig]
 * apply to microphone sources created afterwards (Studio Wide toggled mid-call takes effect on the next call or
 * renegotiated track). Persisting the user's choice is the settings screen's job; it calls [setMode] on start-up.
 */
@Singleton
class NoiseSuppressionController @Inject constructor(private val base: AudioProcessingConfig) {
    val processor = AetherNoiseSuppressor()
    private val _mode = MutableStateFlow(NoiseSuppressionMode.STANDARD)
    val mode: StateFlow<NoiseSuppressionMode> = _mode.asStateFlow()

    fun setMode(mode: NoiseSuppressionMode) {
        _mode.value = mode
        processor.mode = mode
    }

    fun sourceConfig(): AudioProcessingConfig = _mode.value.sourceConfig(base)

    /** Installs the processor as capture post-processing of a P2P factory. */
    fun attachTo(processing: ExternalAudioProcessingFactory) {
        processing.setCapturePostProcessing(processor)
        processing.setBypassFlagForCapturePost(false)
    }
}

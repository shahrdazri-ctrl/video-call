package com.aether.feature.calls.engine

import com.aether.core.webrtc.audio.ns.NoiseSuppressionController
import com.aether.core.webrtc.audio.ns.NoiseSuppressionMode
import com.aether.core.webrtc.captions.CaptionUiState
import com.aether.core.webrtc.captions.LiveCaptionController
import javax.inject.Inject
import kotlinx.coroutines.flow.StateFlow

/**
 * The call-wide audio features the call screens toggle: the microphone mode of Phase 151 and the on-device captions of
 * Phase 157. Production is [EngineCallAudioFeatures]; screen tests substitute an in-memory fake.
 */
interface CallAudioFeatures {
    val noiseMode: StateFlow<NoiseSuppressionMode>
    fun setNoiseMode(mode: NoiseSuppressionMode)

    val captions: StateFlow<CaptionUiState>
    fun setCaptionsEnabled(enabled: Boolean)

    /** Downloads the offered Vosk model (only when [CaptionUiState.status] asks for it), then starts captions. */
    fun installCaptionModel(): Boolean
}

class EngineCallAudioFeatures @Inject constructor(
    private val noise: NoiseSuppressionController,
    private val captionController: LiveCaptionController,
) : CallAudioFeatures {
    override val noiseMode: StateFlow<NoiseSuppressionMode> = noise.mode

    override fun setNoiseMode(mode: NoiseSuppressionMode) = noise.setMode(mode)

    override val captions: StateFlow<CaptionUiState> = captionController.state

    override fun setCaptionsEnabled(enabled: Boolean) {
        if (enabled) captionController.enable() else captionController.disable()
    }

    override fun installCaptionModel(): Boolean {
        val spec = captionController.voskModel ?: return false
        captionController.installModel(spec)
        return true
    }
}

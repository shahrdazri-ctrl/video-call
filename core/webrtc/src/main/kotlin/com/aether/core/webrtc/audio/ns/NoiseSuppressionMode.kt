package com.aether.core.webrtc.audio.ns

import com.aether.core.webrtc.engine.AudioProcessingConfig

/**
 * Microphone modes (Phase 151), mirroring the platform "mic modes":
 * - [STANDARD]: libwebrtc APM noise suppression (NS + AGC2 + AEC3), no extra processing.
 * - [VOICE_ISOLATION]: APM plus Aether's spectral gate tuned for speech: steady background noise (fans, traffic, cafés)
 *   is pushed down to about −26 dB.
 * - [STUDIO_WIDE]: full-band capture for music/instruments: APM noise suppression, AGC and high-pass are off (echo
 *   cancellation stays on so speakerphone still works) and no gating is applied.
 */
enum class NoiseSuppressionMode {
    STANDARD,
    VOICE_ISOLATION,
    STUDIO_WIDE,
    ;

    /** Spectral-gate tuning, `null` when the external processor is bypassed. */
    val gate: SpectralGateTuning?
        get() = when (this) {
            VOICE_ISOLATION -> SpectralGateTuning.VOICE_ISOLATION
            STANDARD, STUDIO_WIDE -> null
        }

    /** APM constraints for microphone sources created while this mode is selected. */
    fun sourceConfig(base: AudioProcessingConfig): AudioProcessingConfig = when (this) {
        STANDARD, VOICE_ISOLATION -> base
        STUDIO_WIDE -> base.copy(
            autoGainControl = false,
            noiseSuppression = false,
            highPassFilter = false,
            typingNoiseDetection = false,
            preferHardwareNoiseSuppressor = false,
        )
    }
}

/**
 * @property overSubtraction how far above the noise floor a bin must be before it passes (Wiener over-subtraction).
 * @property floorGain gain applied to bins judged to be noise (0.05 ≈ −26 dB); never 0, to avoid "dead air" artefacts.
 * @property gainSmoothing one-pole smoothing of per-bin gains across frames (suppresses musical noise).
 */
data class SpectralGateTuning(
    val overSubtraction: Float,
    val floorGain: Float,
    val gainSmoothing: Float,
) {
    companion object {
        val VOICE_ISOLATION = SpectralGateTuning(overSubtraction = 2.0f, floorGain = 0.05f, gainSmoothing = 0.55f)
    }
}

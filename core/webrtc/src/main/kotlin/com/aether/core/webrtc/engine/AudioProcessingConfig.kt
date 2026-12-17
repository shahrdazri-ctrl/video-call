package com.aether.core.webrtc.engine

/**
 * WebRTC audio processing module (APM) setup. libwebrtc's APM runs AEC3 (echo cancellation) and AGC2 (gain control)
 * when `googEchoCancellation` / `googAutoGainControl` are requested; the platform's hardware AEC/NS effects are only
 * used where they are known good, otherwise the software path is preferred (it is better tuned for VoIP).
 */
data class AudioProcessingConfig(
    val echoCancellation: Boolean = true,
    val autoGainControl: Boolean = true,
    val noiseSuppression: Boolean = true,
    val highPassFilter: Boolean = true,
    val typingNoiseDetection: Boolean = true,
    /** Prefer the device's AcousticEchoCanceler effect over AEC3 (only on devices with a verified effect). */
    val preferHardwareEchoCanceler: Boolean = false,
    val preferHardwareNoiseSuppressor: Boolean = false,
    /** Use the AAudio low-latency output path of the JavaAudioDeviceModule. */
    val lowLatency: Boolean = true,
    val stereoOutput: Boolean = false,
) {
    /** `googXxx` audio source constraints understood by libwebrtc's `AudioSource`. */
    fun sourceConstraints(): List<Pair<String, String>> = listOf(
        "googEchoCancellation" to echoCancellation.toString(),
        "googAutoGainControl" to autoGainControl.toString(),
        "googNoiseSuppression" to noiseSuppression.toString(),
        "googHighpassFilter" to highPassFilter.toString(),
        "googTypingNoiseDetection" to typingNoiseDetection.toString(),
    )

    /** Whether the hardware AEC should be enabled given the device's capability. */
    fun useHardwareAec(deviceSupportsAec: Boolean): Boolean = preferHardwareEchoCanceler && deviceSupportsAec

    fun useHardwareNs(deviceSupportsNs: Boolean): Boolean = preferHardwareNoiseSuppressor && deviceSupportsNs
}

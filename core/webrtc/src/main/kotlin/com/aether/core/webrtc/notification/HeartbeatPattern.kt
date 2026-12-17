package com.aether.core.webrtc.notification

/**
 * "Rhythmic heartbeat on incoming call" (§3 haptic choreography): lub (60 ms strong) – short gap – dub (90 ms softer)
 * – rest, repeating at ~60 bpm. Expressed as `VibrationEffect.createWaveform(timings, amplitudes, repeat)` inputs.
 */
object HeartbeatPattern {
    val timingsMs: LongArray = longArrayOf(0, 60, 120, 90, 730)
    val amplitudes: IntArray = intArrayOf(0, 255, 0, 160, 0)

    /** Loop from the first element so the rhythm is seamless. */
    const val REPEAT_INDEX = 0

    val periodMs: Long get() = timingsMs.sum()

    /** Legacy `Vibrator.vibrate(long[], int)` pattern for devices without amplitude control (off/on alternating). */
    val legacyPattern: LongArray get() = timingsMs
}

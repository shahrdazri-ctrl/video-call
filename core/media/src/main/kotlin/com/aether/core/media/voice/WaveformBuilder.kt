package com.aether.core.media.voice

import kotlin.math.log10
import kotlin.math.max
import kotlin.math.roundToInt

/** Amplitude processing for live meters and the 64-bucket waveform carried in `MediaAttachment.waveform`. */
object WaveformBuilder {
    const val DEFAULT_BUCKETS = 64
    private const val MAX_AMPLITUDE = 32767.0
    private const val FLOOR_DB = -50.0

    /** Maps a `MediaRecorder.getMaxAmplitude()` reading to [0, 1] on a perceptual (dB) scale. */
    fun normalize(maxAmplitude: Int): Float {
        if (maxAmplitude <= 0) return 0f
        val db = 20 * log10(maxAmplitude / MAX_AMPLITUDE)
        return ((db - FLOOR_DB) / -FLOOR_DB).coerceIn(0.0, 1.0).toFloat()
    }

    /** Peak-preserving reduction of [samples] (each in [0, 1]) to [buckets] bytes (0..255). */
    fun buckets(samples: List<Float>, buckets: Int = DEFAULT_BUCKETS): ByteArray {
        require(buckets > 0) { "buckets must be positive" }
        if (samples.isEmpty()) return ByteArray(buckets)
        return ByteArray(buckets) { b ->
            val from = b * samples.size / buckets
            val to = max(from + 1, (b + 1) * samples.size / buckets).coerceAtMost(samples.size)
            var peak = 0f
            for (i in from until to) peak = max(peak, samples[i])
            (peak.coerceIn(0f, 1f) * 255).roundToInt().toByte()
        }
    }

    fun fromBytes(waveform: ByteArray): List<Float> = waveform.map { (it.toInt() and 0xFF) / 255f }
}

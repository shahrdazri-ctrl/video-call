package com.aether.core.webrtc.audio.ns

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Streaming STFT spectral-gating noise suppressor (pure Kotlin, allocation-free per block).
 *
 * - Analysis/synthesis: square-root periodic Hann windows at 50 % overlap, which sum to unity, so with all gains at 1
 *   the output is the input delayed by [latencySamples].
 * - Noise floor: minimum statistics (Martin 2001, simplified) of the recursively smoothed power spectrum over
 *   [SUBWINDOWS] × [SUBWINDOW_FRAMES] frames (≈ 1.3 s), scaled by a bias factor. Speech is non-stationary, so its
 *   minima reveal the noise floor even while someone talks; a steady tone longer than the window is (correctly, for
 *   a voice mode) treated as noise.
 * - Gain: power-domain Wiener rule with over-subtraction, floored at [SpectralGateTuning.floorGain] and smoothed
 *   across frames.
 *
 * Input and output are mono float PCM at any scale (libwebrtc delivers ±32768); [process] works in place on blocks of
 * any length.
 */
class SpectralGate(sampleRate: Int, private val tuning: SpectralGateTuning) {
    val fftSize: Int = fftSizeFor(sampleRate)
    private val hop = fftSize / 2
    private val bins = fftSize / 2 + 1
    private val fft = Fft(fftSize)
    private val window = FloatArray(fftSize) { sqrt(0.5 - 0.5 * cos(2.0 * PI * it / fftSize)).toFloat() }

    /** Fixed algorithmic delay between input and output. */
    val latencySamples: Int = fftSize

    private val inputRing = FloatArray(fftSize)
    private var inputFill = 0
    private val overlap = FloatArray(fftSize)
    private val outputQueue = FloatArray(fftSize * 2)
    private var outRead = 0
    private var outCount = fftSize
    private val re = FloatArray(fftSize)
    private val im = FloatArray(fftSize)

    private val smoothedPower = FloatArray(bins)
    private val noise = FloatArray(bins)
    private val gains = FloatArray(bins) { 1f }
    private val subMin = Array(SUBWINDOWS) { FloatArray(bins) { Float.MAX_VALUE } }
    private val currentMin = FloatArray(bins) { Float.MAX_VALUE }
    private var subIndex = 0
    private var subFrame = 0
    private var frames = 0L

    fun process(samples: FloatArray, offset: Int = 0, length: Int = samples.size - offset) {
        for (i in offset until offset + length) {
            inputRing[inputFill++] = samples[i]
            if (inputFill == fftSize) {
                processFrame()
                System.arraycopy(inputRing, hop, inputRing, 0, fftSize - hop)
                inputFill = fftSize - hop
            }
            samples[i] = dequeue()
        }
    }

    fun reset() {
        inputRing.fill(0f)
        inputFill = 0
        overlap.fill(0f)
        outputQueue.fill(0f)
        outRead = 0
        outCount = fftSize
        smoothedPower.fill(0f)
        noise.fill(0f)
        gains.fill(1f)
        subMin.forEach { it.fill(Float.MAX_VALUE) }
        currentMin.fill(Float.MAX_VALUE)
        subIndex = 0
        subFrame = 0
        frames = 0
    }

    private fun dequeue(): Float {
        val v = outputQueue[outRead]
        outputQueue[outRead] = 0f
        outRead = (outRead + 1) % outputQueue.size
        outCount--
        return v
    }

    private fun processFrame() {
        for (i in 0 until fftSize) {
            re[i] = inputRing[i] * window[i]
            im[i] = 0f
        }
        fft.transform(re, im, inverse = false)
        updateNoise()
        computeGains()
        for (k in 0 until bins) {
            re[k] *= gains[k]
            im[k] *= gains[k]
            if (k in 1 until fftSize / 2) {
                re[fftSize - k] = re[k]
                im[fftSize - k] = -im[k]
            }
        }
        fft.transform(re, im, inverse = true)
        for (i in 0 until fftSize) overlap[i] += re[i] * window[i]
        // The first hop samples are complete: queue them, shift the overlap buffer.
        var write = (outRead + outCount) % outputQueue.size
        for (i in 0 until hop) {
            outputQueue[write] = overlap[i]
            write = (write + 1) % outputQueue.size
        }
        outCount += hop
        System.arraycopy(overlap, hop, overlap, 0, fftSize - hop)
        overlap.fill(0f, fftSize - hop, fftSize)
        frames++
    }

    private fun updateNoise() {
        val first = frames == 0L
        for (k in 0 until bins) {
            val p = re[k] * re[k] + im[k] * im[k]
            smoothedPower[k] = if (first) p else POWER_SMOOTHING * smoothedPower[k] + (1 - POWER_SMOOTHING) * p
            if (smoothedPower[k] < currentMin[k]) currentMin[k] = smoothedPower[k]
        }
        if (++subFrame == SUBWINDOW_FRAMES) {
            subFrame = 0
            System.arraycopy(currentMin, 0, subMin[subIndex], 0, bins)
            currentMin.fill(Float.MAX_VALUE)
            subIndex = (subIndex + 1) % SUBWINDOWS
        }
        for (k in 0 until bins) {
            var m = currentMin[k]
            for (w in 0 until SUBWINDOWS) if (subMin[w][k] < m) m = subMin[w][k]
            noise[k] = m * MIN_BIAS
        }
    }

    private fun computeGains() {
        val warmingUp = frames < SUBWINDOW_FRAMES
        for (k in 0 until bins) {
            val p = re[k] * re[k] + im[k] * im[k]
            val target = if (warmingUp || p <= 0f) {
                1f
            } else {
                max(tuning.floorGain, 1f - tuning.overSubtraction * noise[k] / p)
            }
            gains[k] = tuning.gainSmoothing * gains[k] + (1 - tuning.gainSmoothing) * target
        }
    }

    companion object {
        private const val POWER_SMOOTHING = 0.8f
        private const val SUBWINDOWS = 8
        private const val SUBWINDOW_FRAMES = 16

        /** Compensates the downward bias of a minimum over smoothed periodograms. */
        private const val MIN_BIAS = 2.0f

        /** ~20 ms frames: 1024 @ 48 kHz, 512 @ 16–32 kHz, 256 @ 8 kHz. */
        fun fftSizeFor(sampleRate: Int): Int = when {
            sampleRate >= 44_100 -> 1024
            sampleRate >= 16_000 -> 512
            else -> 256
        }
    }
}

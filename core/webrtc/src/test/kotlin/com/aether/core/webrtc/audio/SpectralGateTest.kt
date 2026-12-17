package com.aether.core.webrtc.audio

import com.aether.core.webrtc.audio.ns.AetherNoiseSuppressor
import com.aether.core.webrtc.audio.ns.NoiseSuppressionMode
import com.aether.core.webrtc.audio.ns.SpectralGate
import com.aether.core.webrtc.audio.ns.SpectralGateTuning
import com.aether.core.webrtc.engine.AudioProcessingConfig
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.sin
import kotlin.random.Random
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SpectralGateTest {
    private val rate = 48_000
    private val block = 480

    /** White noise throughout, 1 kHz "syllables" of 250 ms every 600 ms after the first second. */
    private fun scene(seconds: Int, toneAmp: Float = 8_000f, noiseAmp: Float = 1_500f): Pair<FloatArray, BooleanArray> {
        val random = Random(42)
        val n = rate * seconds
        val toneOn = BooleanArray(n) { i -> i >= rate && (i - rate) % (rate * 6 / 10) < rate / 4 }
        val x = FloatArray(n) { i ->
            val noise = (random.nextFloat() * 2 - 1) * noiseAmp
            val tone = if (toneOn[i]) toneAmp * sin(2 * PI * 1_000 * i / rate).toFloat() else 0f
            noise + tone
        }
        return x to toneOn
    }

    private fun runBlocks(gate: SpectralGate, x: FloatArray): FloatArray {
        val y = x.copyOf()
        var i = 0
        while (i < y.size) {
            val len = minOf(block, y.size - i)
            gate.process(y, i, len)
            i += len
        }
        return y
    }

    /** Goertzel power of [freq] over `[from, to)`. */
    private fun tonePower(x: FloatArray, from: Int, to: Int, freq: Double): Double {
        val w = 2 * PI * freq / rate
        val coeff = 2 * cos(w)
        var s1 = 0.0
        var s2 = 0.0
        for (i in from until to) {
            val s = x[i] + coeff * s1 - s2
            s2 = s1
            s1 = s
        }
        return (s1 * s1 + s2 * s2 - coeff * s1 * s2) / (to - from).toDouble()
    }

    private fun energy(x: FloatArray, from: Int, to: Int): Double = (from until to).sumOf { x[it].toDouble() * x[it] } / (to - from)

    private fun db(ratio: Double) = 10 * log10(ratio)

    @Test
    fun `unity gains reconstruct the input with a fixed delay`() {
        val gate = SpectralGate(rate, SpectralGateTuning(overSubtraction = 0f, floorGain = 1f, gainSmoothing = 0f))
        val random = Random(1)
        val x = FloatArray(rate / 2) { random.nextFloat() * 2 - 1 }
        val y = runBlocks(gate, x)
        val d = gate.latencySamples
        var maxErr = 0f
        // The very first half-frame has no predecessor to overlap with.
        for (i in d + gate.fftSize / 2 until x.size) maxErr = maxOf(maxErr, abs(y[i] - x[i - d]))
        assertTrue(maxErr < 1e-4f, "perfect reconstruction, max err $maxErr")
    }

    @Test
    fun `voice isolation removes steady noise and keeps the voice band tone`() {
        val (x, toneOn) = scene(seconds = 6)
        val gate = SpectralGate(rate, SpectralGateTuning.VOICE_ISOLATION)
        val y = runBlocks(gate, x)
        val d = gate.latencySamples
        // Noise-only stretch late in the file (between two syllables), compensated for the delay.
        val start = rate * 4
        val gapStart = (start until x.size - rate / 4).first { !toneOn[it] && toneOn[it - 1] } + rate / 50
        val gapEnd = gapStart + rate / 4
        val noiseReduction = db(energy(x, gapStart, gapEnd) / energy(y, gapStart + d, gapEnd + d))
        assertTrue(noiseReduction > 12, "noise reduced by $noiseReduction dB")

        val toneStart = (start until x.size).first { toneOn[it] && !toneOn[it - 1] } + rate / 50
        val toneEnd = toneStart + rate / 5
        val toneLoss = db(tonePower(x, toneStart, toneEnd, 1_000.0) / tonePower(y, toneStart + d, toneEnd + d, 1_000.0))
        assertTrue(abs(toneLoss) < 1.5, "tone changed by $toneLoss dB")
    }

    @Test
    fun `adapter processes float blocks in place only in voice isolation`() {
        val ns = AetherNoiseSuppressor()
        ns.initialize(rate, 1)
        val (x, _) = scene(seconds = 3, toneAmp = 0f)
        fun pass(): Double {
            ns.reset(rate)
            val out = FloatArray(x.size)
            val buffer = ByteBuffer.allocateDirect(block * 4).order(ByteOrder.nativeOrder())
            var i = 0
            while (i + block <= x.size) {
                buffer.clear()
                buffer.asFloatBuffer().put(x, i, block)
                ns.processAudio(1, block, buffer)
                buffer.asFloatBuffer().get(out, i, block)
                i += block
            }
            return energy(out, 2 * rate, 3 * rate)
        }
        assertFalse(ns.isEnabled())
        assertEquals(energy(x, 2 * rate, 3 * rate), pass(), 1e-6)
        ns.mode = NoiseSuppressionMode.VOICE_ISOLATION
        assertTrue(ns.isEnabled())
        assertTrue(db(energy(x, 2 * rate, 3 * rate) / pass()) > 12)
    }

    @Test
    fun `studio wide disables APM shaping but keeps echo cancellation`() {
        val studio = NoiseSuppressionMode.STUDIO_WIDE.sourceConfig(AudioProcessingConfig())
        assertTrue(studio.echoCancellation)
        assertFalse(studio.noiseSuppression || studio.autoGainControl || studio.highPassFilter)
        assertEquals(AudioProcessingConfig(), NoiseSuppressionMode.VOICE_ISOLATION.sourceConfig(AudioProcessingConfig()))
    }
}

package com.aether.core.webrtc.audio.ns

import com.aether.core.common.log.SafeLogger
import io.livekit.android.audio.AudioProcessorInterface
import java.nio.ByteBuffer
import java.nio.ByteOrder
import livekit.org.webrtc.ExternalAudioProcessingFactory

/**
 * Capture post-processor plugged into libwebrtc's APM, both for 1:1 calls ([ExternalAudioProcessingFactory] of the
 * P2P factory) and LiveKit group calls ([AudioProcessorInterface] via `AudioProcessorOptions.capturePostProcessor`).
 * libwebrtc hands one 10 ms block of 32-bit float samples (native byte order) per call on its audio thread; the mode can
 * be switched from any thread and takes effect on the next block.
 */
class AetherNoiseSuppressor : ExternalAudioProcessingFactory.AudioProcessing, AudioProcessorInterface {
    @Volatile
    var mode: NoiseSuppressionMode = NoiseSuppressionMode.STANDARD

    private val lock = Any()
    private var sampleRate = 0
    private var gate: SpectralGate? = null
    private var gateTuning: SpectralGateTuning? = null
    private var scratch = FloatArray(0)

    override fun isEnabled(): Boolean = mode.gate != null

    override fun getName(): String = NAME

    override fun initializeAudioProcessing(sampleRateHz: Int, numChannels: Int) = initialize(sampleRateHz, numChannels)

    override fun resetAudioProcessing(newRate: Int) = reset(newRate)

    override fun processAudio(numBands: Int, numFrames: Int, buffer: ByteBuffer) = process(numBands, numFrames, buffer)

    override fun initialize(sampleRateHz: Int, numChannels: Int) = synchronized(lock) {
        sampleRate = sampleRateHz
        gate = null
        SafeLogger.d(TAG) { "init ${sampleRateHz}Hz x$numChannels" }
    }

    override fun reset(newRate: Int) = synchronized(lock) {
        sampleRate = newRate
        gate = null
    }

    override fun process(numBands: Int, numFrames: Int, buffer: ByteBuffer) = synchronized(lock) {
        val tuning = mode.gate
        if (tuning == null || sampleRate <= 0) {
            gate = null
            return@synchronized
        }
        val g = gate?.takeIf { gateTuning == tuning } ?: SpectralGate(sampleRate, tuning).also {
            gate = it
            gateTuning = tuning
        }
        val floats = buffer.duplicate().order(ByteOrder.nativeOrder()).asFloatBuffer()
        val n = minOf(numFrames, floats.remaining())
        if (scratch.size < n) scratch = FloatArray(n)
        floats.get(scratch, 0, n)
        g.process(scratch, 0, n)
        floats.position(0)
        floats.put(scratch, 0, n)
    }

    companion object {
        const val NAME = "aether-ns"
        private const val TAG = "NoiseSuppressor"
    }
}

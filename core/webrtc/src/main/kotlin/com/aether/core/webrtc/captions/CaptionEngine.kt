package com.aether.core.webrtc.captions

import kotlinx.coroutines.flow.Flow

/** A recognised piece of speech: [final] segments are committed, partials replace each other. */
data class CaptionSegment(val text: String, val final: Boolean)

/**
 * Local streaming speech recognizer (Phase 157). Audio never leaves the device: implementations are either the
 * platform's *on-device* recognizer or Vosk. Input is 16 kHz mono PCM16 fed from a worker thread.
 */
interface CaptionEngine {
    val kind: CaptionEngineKind
    val segments: Flow<CaptionSegment>

    /** Prepares the recognizer; `false` if it cannot run (model missing, service unavailable). */
    suspend fun start(): Boolean
    fun feed(pcm: ShortArray, length: Int)
    fun stop()

    companion object {
        const val SAMPLE_RATE = 16_000
    }
}

enum class CaptionEngineKind { PLATFORM_ON_DEVICE, VOSK }

/** Converts playout PCM (any rate, interleaved PCM16LE) to the 16 kHz mono stream the recognizers expect. */
class PcmDownsampler(private val targetRate: Int = CaptionEngine.SAMPLE_RATE) {
    private var phase = 0.0

    fun convert(sampleRate: Int, channels: Int, pcm16le: ByteArray): ShortArray {
        val frames = pcm16le.size / (2 * channels)
        if (frames == 0) return ShortArray(0)
        val mono = FloatArray(frames) { f ->
            var sum = 0
            for (c in 0 until channels) {
                val i = (f * channels + c) * 2
                sum += (pcm16le[i].toInt() and BYTE_MASK) or (pcm16le[i + 1].toInt() shl BYTE_BITS)
            }
            sum.toFloat() / channels
        }
        if (sampleRate == targetRate) return ShortArray(frames) { mono[it].toInt().toShort() }
        val step = sampleRate.toDouble() / targetRate
        val out = ArrayList<Short>(frames * targetRate / sampleRate + 1)
        var pos = phase
        while (pos < frames - 1) {
            val j = pos.toInt()
            val v = mono[j] + (mono[j + 1] - mono[j]) * (pos - j)
            out += v.toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
            pos += step
        }
        phase = pos - frames
        return out.toShortArray()
    }

    private companion object {
        const val BYTE_MASK = 0xFF
        const val BYTE_BITS = 8
    }
}

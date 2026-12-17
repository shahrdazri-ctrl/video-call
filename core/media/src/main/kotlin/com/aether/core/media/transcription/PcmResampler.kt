package com.aether.core.media.transcription

import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * Streaming PCM converter: interleaved 16-bit PCM at any rate/channel count → mono 16-bit at [outRate] (16 kHz for
 * speech models). Down-mixes by averaging channels; downsampling averages each output step's input window (a box
 * anti-alias filter good enough for speech below 4 kHz), upsampling interpolates linearly. State carries across
 * [process] calls so decoder buffers of any size can be fed.
 */
class PcmResampler(private val inRate: Int, private val channels: Int, private val outRate: Int = SPEECH_RATE) {
    init {
        require(inRate > 0 && outRate > 0) { "rates must be positive" }
        require(channels in 1..MAX_CHANNELS) { "unsupported channel count" }
    }

    private val step = inRate.toDouble() / outRate
    private var pending = FloatArray(INITIAL_CAPACITY)
    private var pendingSize = 0
    private var position = 0.0

    /** Converts [length] interleaved samples (must be a multiple of the channel count) from [input]. */
    fun process(input: ShortArray, length: Int = input.size): ShortArray {
        require(length % channels == 0) { "partial frame" }
        appendMono(input, length)
        return drain(flush = false)
    }

    /** Emits the tail held back for interpolation; call once after the last [process]. */
    fun flush(): ShortArray = drain(flush = true)

    private fun appendMono(input: ShortArray, length: Int) {
        val frames = length / channels
        ensureCapacity(pendingSize + frames)
        var i = 0
        repeat(frames) {
            var sum = 0f
            repeat(channels) { sum += input[i++] }
            pending[pendingSize++] = sum / channels
        }
    }

    private fun drain(flush: Boolean): ShortArray {
        val lookahead = if (step >= 1.0) step else 1.0
        val limit = if (flush) pendingSize.toDouble() else pendingSize - lookahead
        val estimate = ((limit - position) / step).toInt().coerceAtLeast(0) + 1
        val out = ShortArray(estimate)
        var n = 0
        while (position < limit && n < out.size) {
            out[n++] = clamp(if (step >= 1.0) average(position) else interpolate(position))
            position += step
        }
        val consumed = floor(position).toInt().coerceAtMost(pendingSize)
        pending.copyInto(pending, 0, consumed, pendingSize)
        pendingSize -= consumed
        position -= consumed
        return if (n == out.size) out else out.copyOf(n)
    }

    private fun average(at: Double): Float {
        val start = floor(at).toInt()
        val end = floor(at + step).toInt().coerceIn(start + 1, pendingSize)
        var sum = 0f
        for (i in start until end) sum += pending[i]
        return sum / (end - start)
    }

    private fun interpolate(at: Double): Float {
        val i = floor(at).toInt()
        val a = pending[i]
        val b = if (i + 1 < pendingSize) pending[i + 1] else a
        return a + (b - a) * (at - i).toFloat()
    }

    private fun ensureCapacity(size: Int) {
        if (size > pending.size) pending = pending.copyOf(maxOf(size, pending.size * 2))
    }

    private fun clamp(v: Float): Short = v.roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()

    companion object {
        const val SPEECH_RATE = 16_000
        private const val MAX_CHANNELS = 8
        private const val INITIAL_CAPACITY = 8_192
    }
}

package com.aether.core.webrtc.audio.spatial

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Mixes the decoded audio of each remote member into one binaural stereo stream (Phase 156). Producers ([push],
 * called from libwebrtc's audio sink threads with 10 ms PCM16 frames) and the consumer ([render], the output thread)
 * meet in per-source FIFOs; a source that underruns is simply silent for that block. Sources are placed with
 * [SemicirclePlacement] in the order given to [setSources].
 */
class SpatialMixer(val sampleRate: Int = SAMPLE_RATE, private val spreadDegrees: Float = SemicirclePlacement.DEFAULT_SPREAD) {
    private class Source(val panner: BinauralPanner) {
        val fifo = FloatArray(FIFO_SIZE)
        var read = 0
        var count = 0
    }

    private val lock = Any()
    private val sources = LinkedHashMap<String, Source>()
    private val scratch = FloatArray(FIFO_SIZE)

    fun setSources(ids: List<String>) = synchronized(lock) {
        sources.keys.retainAll(ids.toSet())
        ids.forEach { id -> sources.getOrPut(id) { Source(BinauralPanner(sampleRate)) } }
        val angles = SemicirclePlacement.azimuths(ids.size, spreadDegrees)
        ids.forEachIndexed { i, id -> sources.getValue(id).panner.azimuthDegrees = angles[i] }
    }

    fun azimuthOf(id: String): Float? = synchronized(lock) { sources[id]?.panner?.azimuthDegrees }

    /** PCM16 frames from an `AudioTrackSink` (any channel count; channel 0 is used; resampled to [sampleRate]). */
    fun push(id: String, data: ByteBuffer, bitsPerSample: Int, rate: Int, channels: Int, frames: Int) {
        if (bitsPerSample != PCM16_BITS || channels <= 0 || frames <= 0) return
        val shorts = data.duplicate().order(ByteOrder.nativeOrder()).asShortBuffer()
        val mono = FloatArray(frames) { i -> shorts.get(i * channels) / PCM16_SCALE }
        pushMono(id, mono, rate)
    }

    fun pushMono(id: String, mono: FloatArray, rate: Int) = synchronized(lock) {
        val source = sources[id] ?: return
        val outFrames = if (rate == sampleRate) mono.size else (mono.size.toLong() * sampleRate / rate).toInt()
        for (i in 0 until outFrames) {
            val v = if (rate == sampleRate) {
                mono[i]
            } else {
                val pos = i.toDouble() * rate / sampleRate
                val j = pos.toInt().coerceAtMost(mono.size - 1)
                val k = (j + 1).coerceAtMost(mono.size - 1)
                (mono[j] + (mono[k] - mono[j]) * (pos - j)).toFloat()
            }
            if (source.count == FIFO_SIZE) {
                // Producer ahead of the output clock: drop the oldest sample to bound latency.
                source.read = (source.read + 1) % FIFO_SIZE
                source.count--
            }
            source.fifo[(source.read + source.count) % FIFO_SIZE] = v
            source.count++
        }
    }

    /** Renders [frames] stereo frames into [out] (interleaved, cleared first), returns the number of active sources. */
    fun render(out: FloatArray, frames: Int): Int = synchronized(lock) {
        out.fill(0f, 0, frames * 2)
        var active = 0
        for (source in sources.values) {
            if (source.count < frames) continue
            for (i in 0 until frames) scratch[i] = source.fifo[(source.read + i) % FIFO_SIZE]
            source.read = (source.read + frames) % FIFO_SIZE
            source.count -= frames
            source.panner.process(scratch, 0, frames, out)
            active++
        }
        for (i in 0 until frames * 2) out[i] = out[i].coerceIn(-1f, 1f)
        active
    }

    companion object {
        const val SAMPLE_RATE = 48_000
        private const val FIFO_SIZE = 48_000 / 5
        private const val PCM16_BITS = 16
        private const val PCM16_SCALE = 32_768f
    }
}

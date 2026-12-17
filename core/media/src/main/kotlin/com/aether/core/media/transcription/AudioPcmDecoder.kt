package com.aether.core.media.transcription

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import java.io.File
import java.io.IOException
import java.nio.ByteOrder
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.ensureActive

/**
 * Decodes the audio track of a local file (Opus/OGG, AAC/MP4, …) with the platform codec and streams it as
 * 16 kHz mono 16-bit PCM blocks via [PcmResampler]. Must run off the main thread (Law 4).
 */
class AudioPcmDecoder(private val outRate: Int = PcmResampler.SPEECH_RATE) {
    /** Calls [onPcm] with successive 16 kHz mono blocks; returns the decoded duration in ms. */
    suspend fun decode(file: File, onPcm: suspend (ShortArray) -> Unit): Long {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(file.absolutePath)
            val track = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: throw IOException("no audio track")
            extractor.selectTrack(track)
            val format = extractor.getTrackFormat(track)
            val decoder = MediaCodec.createDecoderByType(checkNotNull(format.getString(MediaFormat.KEY_MIME)))
            codec = decoder
            decoder.configure(format, null, null, 0)
            decoder.start()
            return pump(extractor, decoder, format, onPcm)
        } finally {
            codec?.runCatching { stop() }
            codec?.release()
            extractor.release()
        }
    }

    private suspend fun pump(extractor: MediaExtractor, codec: MediaCodec, input: MediaFormat, onPcm: suspend (ShortArray) -> Unit): Long {
        var resampler: PcmResampler? = null
        var floatPcm = false
        var inputDone = false
        var lastPtsUs = 0L
        val info = MediaCodec.BufferInfo()
        while (true) {
            coroutineContext.ensureActive()
            if (!inputDone) inputDone = feed(extractor, codec)
            val index = codec.dequeueOutputBuffer(info, TIMEOUT_US)
            when {
                index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    val out = codec.outputFormat
                    floatPcm = out.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                        out.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                    resampler = PcmResampler(
                        out.getInteger(MediaFormat.KEY_SAMPLE_RATE),
                        out.getInteger(MediaFormat.KEY_CHANNEL_COUNT),
                        outRate,
                    )
                }
                index >= 0 -> {
                    val r = resampler ?: PcmResampler(
                        input.getInteger(MediaFormat.KEY_SAMPLE_RATE),
                        input.getInteger(MediaFormat.KEY_CHANNEL_COUNT),
                        outRate,
                    ).also { resampler = it }
                    if (info.size > 0) {
                        val pcm = readPcm(codec, index, info, floatPcm)
                        val block = r.process(pcm)
                        if (block.isNotEmpty()) onPcm(block)
                        lastPtsUs = maxOf(lastPtsUs, info.presentationTimeUs)
                    }
                    codec.releaseOutputBuffer(index, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                        val tail = r.flush()
                        if (tail.isNotEmpty()) onPcm(tail)
                        return lastPtsUs / US_PER_MS
                    }
                }
            }
        }
    }

    private fun feed(extractor: MediaExtractor, codec: MediaCodec): Boolean {
        val index = codec.dequeueInputBuffer(TIMEOUT_US)
        if (index < 0) return false
        val buffer = checkNotNull(codec.getInputBuffer(index))
        val size = extractor.readSampleData(buffer, 0)
        return if (size < 0) {
            codec.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            true
        } else {
            codec.queueInputBuffer(index, 0, size, extractor.sampleTime, 0)
            extractor.advance()
            false
        }
    }

    private fun readPcm(codec: MediaCodec, index: Int, info: MediaCodec.BufferInfo, floatPcm: Boolean): ShortArray {
        val buffer = checkNotNull(codec.getOutputBuffer(index)).order(ByteOrder.nativeOrder())
        buffer.position(info.offset)
        buffer.limit(info.offset + info.size)
        return if (floatPcm) {
            val floats = buffer.asFloatBuffer()
            ShortArray(floats.remaining()) { (floats.get().coerceIn(-1f, 1f) * Short.MAX_VALUE).toInt().toShort() }
        } else {
            val shorts = buffer.asShortBuffer()
            ShortArray(shorts.remaining()).also { shorts.get(it) }
        }
    }

    private companion object {
        const val TIMEOUT_US = 10_000L
        const val US_PER_MS = 1_000L
    }
}

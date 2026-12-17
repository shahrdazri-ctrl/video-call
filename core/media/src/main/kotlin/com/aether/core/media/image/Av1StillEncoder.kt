package com.aether.core.media.image

import android.graphics.Bitmap
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Build
import androidx.annotation.RequiresApi
import com.aether.core.common.log.SafeLogger
import com.aether.core.media.container.Av1
import com.aether.core.media.container.AvifWriter
import java.io.ByteArrayOutputStream
import kotlin.math.roundToInt

/**
 * Still-image AVIF encoder on top of a hardware AV1 `MediaCodec` encoder (API 34+ devices that ship one, e.g.
 * Tensor G3+). The single key frame is fed as YUV 4:2:0 through `getInputImage`, and the AV1 OBUs plus the
 * encoder's `av1C` record are packaged by [AvifWriter]. Returns null whenever the device cannot do it, and callers
 * fall back to WebP.
 */
class Av1StillEncoder private constructor(private val codecName: String, private val capabilities: MediaCodecInfo.CodecCapabilities) {
    /** Encodes [bitmap] at [quality] (0..100); null if the encoder rejects the size or produces no usable config. */
    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    fun encode(bitmap: Bitmap, quality: Int): ByteArray? {
        val w = bitmap.width and 1.inv()
        val h = bitmap.height and 1.inv()
        val video = capabilities.videoCapabilities ?: return null
        if (w < 2 || h < 2 || !video.isSizeSupported(w, h)) return null
        val format = MediaFormat.createVideoFormat(MIME, w, h).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
            setInteger(MediaFormat.KEY_FRAME_RATE, 1)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 0)
            val encoderCaps = capabilities.encoderCapabilities
            val qualityRange = encoderCaps.qualityRange
            val cq = encoderCaps.isBitrateModeSupported(MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CQ)
            if (cq && qualityRange.upper > qualityRange.lower) {
                setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CQ)
                val q = qualityRange.lower + (qualityRange.upper - qualityRange.lower) * quality / 100
                setInteger(MediaFormat.KEY_QUALITY, q)
            } else {
                setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR)
                // One frame per second: the bitrate is the frame budget in bits.
                val bitsPerPixel = MIN_BPP + (MAX_BPP - MIN_BPP) * quality / 100f
                setInteger(MediaFormat.KEY_BIT_RATE, video.bitrateRange.clamp((w * h * bitsPerPixel).roundToInt()))
            }
        }
        val codec = MediaCodec.createByCodecName(codecName)
        return try {
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
            runCodec(codec, bitmap, w, h)
        } catch (e: IllegalStateException) {
            SafeLogger.w(TAG, e) { "AV1 still encode failed" }
            null
        } catch (e: IllegalArgumentException) {
            SafeLogger.w(TAG, e) { "AV1 still encode rejected" }
            null
        } finally {
            runCatching { codec.stop() }
            codec.release()
        }
    }

    private fun runCodec(codec: MediaCodec, bitmap: Bitmap, w: Int, h: Int): ByteArray? {
        val info = MediaCodec.BufferInfo()
        var config: ByteArray? = null
        val frame = ByteArrayOutputStream()
        var inputDone = false
        val deadline = System.nanoTime() + TIMEOUT_NS
        while (System.nanoTime() < deadline) {
            if (!inputDone) {
                val inIndex = codec.dequeueInputBuffer(POLL_US)
                if (inIndex >= 0) {
                    val image = checkNotNull(codec.getInputImage(inIndex)) { "no input image" }
                    YuvConverter.writeBitmap(bitmap, w, h, image)
                    codec.queueInputBuffer(inIndex, 0, w * h * 3 / 2, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                    inputDone = true
                }
            }
            val outIndex = codec.dequeueOutputBuffer(info, POLL_US)
            when {
                outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    codec.outputFormat.getByteBuffer("csd-0")?.let { buf -> config = ByteArray(buf.remaining()).also { buf.get(it) } }
                }
                outIndex >= 0 -> {
                    val buf = checkNotNull(codec.getOutputBuffer(outIndex))
                    val bytes = ByteArray(info.size)
                    buf.position(info.offset)
                    buf.get(bytes)
                    if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) {
                        if (config == null) config = bytes
                    } else {
                        frame.write(bytes)
                    }
                    codec.releaseOutputBuffer(outIndex, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                }
            }
        }
        val av1c = config?.takeIf { Av1.isAv1ConfigRecord(it) } ?: return null
        if (frame.size() == 0) return null
        return AvifWriter.write(w, h, av1c, Av1.stripTemporalDelimiters(frame.toByteArray()))
    }

    companion object {
        private const val TAG = "Av1Still"
        private const val MIME = MediaFormat.MIMETYPE_VIDEO_AV1
        private const val POLL_US = 10_000L
        private const val TIMEOUT_NS = 5_000_000_000L
        private const val MIN_BPP = 0.04f
        private const val MAX_BPP = 1.6f

        /** A hardware AV1 encoder on API 34+, or null (software AV1 encoders are far too slow for a send path). */
        fun createOrNull(): Av1StillEncoder? {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return null
            val info = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.firstOrNull { codec ->
                codec.isEncoder && codec.isHardwareAccelerated && codec.supportedTypes.any { it.equals(MIME, ignoreCase = true) }
            } ?: return null
            return Av1StillEncoder(info.name, info.getCapabilitiesForType(MIME))
        }
    }
}

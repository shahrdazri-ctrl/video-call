package com.aether.core.media.video

import android.media.MediaCodecInfo
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.EncoderUtil
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * The geometry limits of one video encoder, as reported by `MediaCodecInfo.VideoCapabilities` (supported sizes and
 * the width/height alignment). Platform-free so the size policy is unit-testable.
 */
interface EncoderSizeCapabilities {
    val widthAlignment: Int
    val heightAlignment: Int
    fun isSizeSupported(width: Int, height: Int): Boolean
}

/** [EncoderSizeCapabilities] of a real encoder. */
class VideoCapabilitiesSizes(private val capabilities: MediaCodecInfo.VideoCapabilities) : EncoderSizeCapabilities {
    override val widthAlignment: Int get() = capabilities.widthAlignment
    override val heightAlignment: Int get() = capabilities.heightAlignment
    override fun isSizeSupported(width: Int, height: Int): Boolean = capabilities.isSizeSupported(width, height)
}

/** The output size of a transcode and whether the encoder forced it below the preset's target. */
data class EncoderSizePlan(val width: Int, val height: Int, val reducedByEncoder: Boolean) {
    val shortEdge: Int get() = minOf(width, height)
}

/**
 * Gate 140 (gap G10): the transcode size policy. The preset decides the target ([VideoGeometry.targetSize]: short edge
 * cap, aspect ratio kept, never upscaled, even dimensions); this policy then makes that target legal for the encoder
 * that will actually run, instead of leaving it to Media3's encoder fallback.
 *
 * Media3's fallback (`EncoderUtil.getSupportedResolution`) jumps through coarse reduction factors (0.95, 0.9, 0.85,
 * 0.8, …). On the API 34 emulator the H.264 encoder rejects a 640×480 frame, and the fallback silently landed on 0.8 ×
 * 480 = 384, while the pipeline still believed it had produced 480p. The correct behaviour is: the data-saver output
 * is the largest size the device's encoder supports that does not exceed the preset (480p for a 640×480 source on any
 * encoder that accepts it), aligned to the encoder's width/height alignment, with the same aspect ratio, and the
 * reported size is the size actually encoded. A device whose encoder cannot take 480p therefore gets a smaller, but
 * deliberate and correctly reported, size.
 */
object EncoderSizePolicy {
    /** Upper bound of the downward search (one step per width-alignment unit). */
    private const val MAX_STEPS = 4_096

    /**
     * Snaps [target] (already capped by the preset) to [caps]. Returns `null` when no size of this aspect ratio is
     * supported at all; the caller then keeps the target and lets the encoder factory decide.
     */
    fun fit(target: Pair<Int, Int>, caps: EncoderSizeCapabilities): EncoderSizePlan? {
        val (width, height) = target
        require(width > 0 && height > 0) { "empty target" }
        val wa = max(1, caps.widthAlignment)
        val ha = max(1, caps.heightAlignment)
        val aligned = alignDown(width, wa) to alignDown(height, ha)
        if (caps.isSizeSupported(aligned.first, aligned.second)) {
            return EncoderSizePlan(aligned.first, aligned.second, reducedByEncoder = false)
        }
        // Walk the width down one alignment unit at a time, keeping the aspect ratio: the first hit is the largest
        // legal size not above the target (finer than Media3's fixed reduction factors).
        var candidateWidth = aligned.first - wa
        var steps = 0
        while (candidateWidth >= wa && steps < MAX_STEPS) {
            val candidateHeight = alignDown((candidateWidth.toDouble() * height / width).roundToInt(), ha)
            if (candidateHeight >= ha && caps.isSizeSupported(candidateWidth, candidateHeight)) {
                return EncoderSizePlan(candidateWidth, candidateHeight, reducedByEncoder = true)
            }
            candidateWidth -= wa
            steps++
        }
        return null
    }

    /** The preset target for a source, made legal for [caps] (or the plain target when [caps] is unknown). */
    fun plan(sourceWidth: Int, sourceHeight: Int, shortEdge: Int, square: Boolean, caps: EncoderSizeCapabilities?): EncoderSizePlan {
        val target = if (square) {
            VideoGeometry.squareSize(sourceWidth, sourceHeight, shortEdge)
        } else {
            VideoGeometry.targetSize(sourceWidth, sourceHeight, shortEdge)
        }
        return caps?.let { fit(target, it) } ?: EncoderSizePlan(target.first, target.second, reducedByEncoder = false)
    }

    /** Largest multiple of [alignment] not above [value], and never below one alignment unit. */
    internal fun alignDown(value: Int, alignment: Int): Int = max(alignment, value / alignment * alignment)
}

/** Finds the encoder Media3 will use for a MIME type (its default selection order) and exposes its size limits. */
@OptIn(UnstableApi::class)
object VideoEncoderCatalog {
    /** First encoder in Media3's default [EncoderUtil.getSupportedEncoders] order, `null` when none exists. */
    fun preferred(mimeType: String): MediaCodecInfo? = EncoderUtil.getSupportedEncoders(mimeType).firstOrNull()

    fun capabilities(encoder: MediaCodecInfo, mimeType: String): EncoderSizeCapabilities? =
        encoder.getCapabilitiesForType(mimeType)?.videoCapabilities?.let(::VideoCapabilitiesSizes)
}

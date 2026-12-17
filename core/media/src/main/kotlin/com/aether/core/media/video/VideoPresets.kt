package com.aether.core.media.video

import android.media.MediaCodecList
import androidx.media3.common.MimeTypes
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** User-facing video quality choice (Phase 123): resolution is the short edge; bitrates are video-only targets. */
enum class VideoPreset(val shortEdge: Int, val videoBitrate: Int, val audioBitrate: Int) {
    /** 480p ~500 kbps. */
    DATA_SAVER(480, 500_000, 48_000),

    /** 720p ~1.5 Mbps. */
    STANDARD(720, 1_500_000, 96_000),

    /** 1080p ~4 Mbps. */
    HD(1080, 4_000_000, 128_000),
    ;

    /** Estimated output bytes for [durationMs] (containers add ~1–2 %). */
    fun estimatedBytes(durationMs: Long): Long = (videoBitrate + audioBitrate).toLong() * durationMs / 8_000 * 102 / 100
}

enum class VideoCodec(val mimeType: String) {
    H264(MimeTypes.VIDEO_H264),
    HEVC(MimeTypes.VIDEO_H265),
    AV1(MimeTypes.VIDEO_AV1),
    ;

    /**
     * Bitrate that gives H.264-equivalent quality: HEVC needs ~35 % fewer bits and AV1 ~45 % fewer for the same
     * perceptual quality at these resolutions, so the savings go to the user's data plan.
     */
    fun scaleBitrate(h264Bitrate: Int): Int = when (this) {
        H264 -> h264Bitrate
        HEVC -> (h264Bitrate * 0.65).roundToInt()
        AV1 -> (h264Bitrate * 0.55).roundToInt()
    }
}

object VideoGeometry {
    /**
     * Output size for a [width]×[height] (display orientation) source so the short edge is at most [shortEdge],
     * preserving aspect ratio, with even dimensions (4:2:0). Never upscales.
     */
    fun targetSize(width: Int, height: Int, shortEdge: Int): Pair<Int, Int> {
        require(width > 0 && height > 0) { "empty video" }
        val short = min(width, height)
        val scale = if (short > shortEdge) shortEdge.toDouble() / short else 1.0
        fun even(v: Double) = max(2, (v / 2).roundToInt() * 2)
        return even(width * scale) to even(height * scale)
    }

    /** Center-crop square edge: [edge] unless the source's short edge is smaller (never upscales), even-sized. */
    fun squareSize(width: Int, height: Int, edge: Int): Pair<Int, Int> {
        require(width > 0 && height > 0) { "empty video" }
        val side = max(2, min(edge, min(width, height)) / 2 * 2)
        return side to side
    }
}

/** Picks the most efficient codec the device can hardware-encode among the ones the caller allows. */
object VideoCodecSelector {
    fun hardwareEncoders(): Set<String> {
        val list = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
        return list.filter { it.isEncoder && isHardware(it) }.flatMap { it.supportedTypes.map(String::lowercase) }.toSet()
    }

    fun select(allowed: List<VideoCodec>, available: Set<String>): VideoCodec =
        allowed.firstOrNull { it.mimeType.lowercase() in available } ?: VideoCodec.H264

    private fun isHardware(info: android.media.MediaCodecInfo): Boolean =
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            info.isHardwareAccelerated
        } else {
            !info.name.startsWith("OMX.google.") && !info.name.startsWith("c2.android.")
        }
}

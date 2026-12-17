package com.aether.core.media.gallery

import androidx.compose.runtime.Immutable
import com.aether.core.media.image.ImageSendQuality
import com.aether.core.media.image.ImageTier
import com.aether.core.media.network.MediaNetworkProfile
import com.aether.core.media.video.VideoPreset
import kotlin.math.max
import kotlin.math.min

/** Estimated upload cost of a selection at the network-adaptive quality vs. HD. */
@Immutable
data class DataCost(val adaptiveBytes: Long, val hdBytes: Long, val profile: MediaNetworkProfile)

/**
 * Pre-send data-cost estimates for the gallery sheet. Images: pixels after the tier's downscale × a measured WebP
 * bytes-per-pixel, capped by the tier budget, plus the ≤ 10 KB micro-preview; "Original" costs the file size.
 * Videos: the preset bitrate × duration, where the adaptive preset follows the link (Data Saver 480p on 2G/3G).
 */
object DataCostEstimator {
    private const val STANDARD_BPP = 0.06
    private const val HD_BPP = 0.3
    private const val MICRO_BYTES = 6_000L

    fun estimate(items: List<GalleryItem>, profile: MediaNetworkProfile, quality: ImageSendQuality): DataCost = DataCost(
        adaptiveBytes = items.sumOf { bytes(it, quality, adaptiveVideo(profile, quality)) },
        hdBytes = items.sumOf { bytes(it, ImageSendQuality.HD, VideoPreset.HD) },
        profile = profile,
    )

    fun adaptiveVideo(profile: MediaNetworkProfile, quality: ImageSendQuality): VideoPreset = when {
        quality != ImageSendQuality.STANDARD -> VideoPreset.HD
        profile == MediaNetworkProfile.SURVIVAL_2G || profile == MediaNetworkProfile.CONSTRAINED_3G ||
            profile == MediaNetworkProfile.OFFLINE -> VideoPreset.DATA_SAVER
        else -> VideoPreset.STANDARD
    }

    fun bytes(item: GalleryItem, quality: ImageSendQuality, preset: VideoPreset): Long =
        if (item.isVideo) {
            min(preset.estimatedBytes(item.durationMs), max(item.sizeBytes, 0L).takeIf { it > 0 } ?: Long.MAX_VALUE)
        } else {
            imageBytes(item, quality)
        }

    fun imageBytes(item: GalleryItem, quality: ImageSendQuality): Long {
        val tier = when (quality) {
            ImageSendQuality.STANDARD -> ImageTier.STANDARD
            ImageSendQuality.HD -> ImageTier.HD
            ImageSendQuality.ORIGINAL -> return item.sizeBytes.coerceAtLeast(0) + MICRO_BYTES
        }
        val bpp = if (tier == ImageTier.HD) HD_BPP else STANDARD_BPP
        val w = item.width.coerceAtLeast(1)
        val h = item.height.coerceAtLeast(1)
        val scale = min(1.0, tier.maxEdge.toDouble() / max(w, h))
        val pixels = w * scale * h * scale
        val encoded = (pixels * bpp).toLong().coerceAtMost(tier.targetBytes.toLong())
        val bounded = if (item.sizeBytes > 0) min(encoded, item.sizeBytes) else encoded
        return bounded + MICRO_BYTES
    }
}

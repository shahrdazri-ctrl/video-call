package com.aether.core.webrtc.video

/** Video codecs negotiated by Aether, in order of preference for SVC capable devices. */
enum class VideoCodecKind(val mime: String, val supportsSvc: Boolean) {
    AV1("AV1", true),
    VP9("VP9", true),
    H264("H264", false),
    VP8("VP8", false),
}

enum class VideoContentKind { CAMERA, SCREEN_SHARE }

/** Mirrors `RtpParameters.DegradationPreference` without the native dependency (pure planner). */
enum class DegradationMode { MAINTAIN_FRAMERATE, MAINTAIN_RESOLUTION, BALANCED, DISABLED }

/**
 * One RTP encoding. For SVC codecs a single encoding carries all spatial/temporal layers described by
 * [scalabilityMode] (e.g. `L3T3_KEY`); for simulcast codecs each layer is its own encoding identified by [rid].
 */
data class VideoLayer(
    val rid: String?,
    val width: Int,
    val height: Int,
    val scaleResolutionDownBy: Double,
    val maxFramerate: Int,
    val maxBitrateBps: Int,
    val active: Boolean,
    val scalabilityMode: String? = null,
)

data class VideoSendPlan(
    val codec: VideoCodecKind,
    val content: VideoContentKind,
    val captureWidth: Int,
    val captureHeight: Int,
    val captureFps: Int,
    val layers: List<VideoLayer>,
    val degradation: DegradationMode,
) {
    val enabled: Boolean get() = layers.any { it.active }
    val isSimulcast: Boolean get() = layers.size > 1
    val totalMaxBitrateBps: Int get() = layers.filter { it.active }.sumOf { it.maxBitrateBps }

    /** Highest active layer — the single encoding used for 1:1 P2P calls where simulcast brings no benefit. */
    fun topLayer(): VideoLayer? = layers.lastOrNull { it.active }

    companion object {
        fun disabled(codec: VideoCodecKind, content: VideoContentKind) =
            VideoSendPlan(codec, content, 0, 0, 0, emptyList(), DegradationMode.BALANCED)
    }
}

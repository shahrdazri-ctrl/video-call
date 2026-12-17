package com.aether.core.webrtc.video

import com.aether.core.webrtc.net.CallNetworkProfile
import kotlin.math.roundToInt

/**
 * Chooses capture format, simulcast / SVC layers and degradation preference per network profile (Phase 143).
 *
 * H.264 / VP8 use 3-layer simulcast: `q` 144p@10fps ~50 kbps, `h` 360p@24fps ~300 kbps, `f` 720p (4G) or 1080p
 * (Wi-Fi) @30fps ~1.5 Mbps. VP9 / AV1 use one `L3T3_KEY` SVC encoding spanning the same ladder. On 3G only the
 * 144p–240p rungs at 10–15 fps are active; 2G disables video entirely (§4 "audio-only forced").
 */
object VideoLayerPlanner {
    const val SVC_MODE_CAMERA = "L3T3_KEY"
    const val SVC_MODE_SCREEN = "L1T3"

    fun plan(
        codec: VideoCodecKind,
        content: VideoContentKind,
        profile: CallNetworkProfile,
        lowLight: Boolean = false,
    ): VideoSendPlan = when (content) {
        VideoContentKind.SCREEN_SHARE -> screenShare(codec, profile)
        VideoContentKind.CAMERA -> camera(codec, profile, lowLight)
    }

    private fun camera(codec: VideoCodecKind, profile: CallNetworkProfile, lowLight: Boolean): VideoSendPlan {
        if (!profile.allowsVideo) return VideoSendPlan.disabled(codec, VideoContentKind.CAMERA)
        val (captureW, captureH) = when (profile) {
            CallNetworkProfile.UNLIMITED_WIFI -> 1920 to 1080
            CallNetworkProfile.STANDARD_4G -> 1280 to 720
            else -> 640 to 360
        }
        val ladder = when (profile) {
            CallNetworkProfile.CONSTRAINED_3G -> listOf(
                Rung("q", 144, 10, 50_000, true),
                Rung("h", 240, 15, 150_000, true),
                Rung("f", 360, 15, 250_000, false),
            )
            CallNetworkProfile.STANDARD_4G -> listOf(
                Rung("q", 144, 10, 50_000, true),
                Rung("h", 360, 24, 300_000, true),
                Rung("f", 720, 30, 1_500_000, true),
            )
            else -> listOf(
                Rung("q", 144, 10, 50_000, true),
                Rung("h", 360, 24, 300_000, true),
                Rung("f", 1080, 30, 1_500_000, true),
            )
        }
        val layers = if (codec.supportsSvc) {
            val active = ladder.filter { it.active }
            val top = active.last()
            listOf(
                VideoLayer(
                    rid = null,
                    width = widthFor(top.height, captureW, captureH),
                    height = top.height,
                    scaleResolutionDownBy = scale(captureH, top.height),
                    maxFramerate = top.fps,
                    maxBitrateBps = active.sumOf { it.bitrate },
                    active = true,
                    scalabilityMode = SVC_MODE_CAMERA,
                ),
            )
        } else {
            ladder.map {
                val width = widthFor(it.height, captureW, captureH)
                VideoLayer(it.rid, width, it.height, scale(captureH, it.height), it.fps, it.bitrate, it.active)
            }
        }
        val degradation = if (lowLight) DegradationMode.MAINTAIN_FRAMERATE else DegradationMode.BALANCED
        return VideoSendPlan(codec, VideoContentKind.CAMERA, captureW, captureH, ladder.maxOf { it.fps }, layers, degradation)
    }

    /** Text-friendly sharing: full 1080p resolution at 10 fps, never trading sharpness for motion. */
    private fun screenShare(codec: VideoCodecKind, profile: CallNetworkProfile): VideoSendPlan {
        if (!profile.allowsVideo) return VideoSendPlan.disabled(codec, VideoContentKind.SCREEN_SHARE)
        val bitrate = when (profile) {
            CallNetworkProfile.UNLIMITED_WIFI -> 2_500_000
            CallNetworkProfile.STANDARD_4G -> 1_200_000
            else -> 300_000
        }
        val height = if (profile == CallNetworkProfile.CONSTRAINED_3G) 720 else 1080
        val layer = VideoLayer(
            rid = null,
            width = widthFor(height, 1920, 1080),
            height = height,
            scaleResolutionDownBy = scale(1080, height),
            maxFramerate = SCREEN_FPS,
            maxBitrateBps = bitrate,
            active = true,
            scalabilityMode = if (codec.supportsSvc) SVC_MODE_SCREEN else null,
        )
        return VideoSendPlan(
            codec = codec,
            content = VideoContentKind.SCREEN_SHARE,
            captureWidth = 1920,
            captureHeight = 1080,
            captureFps = SCREEN_FPS,
            layers = listOf(layer),
            degradation = DegradationMode.MAINTAIN_RESOLUTION,
        )
    }

    private data class Rung(val rid: String, val height: Int, val fps: Int, val bitrate: Int, val active: Boolean)

    private fun scale(captureHeight: Int, height: Int): Double = captureHeight.toDouble() / height

    private fun widthFor(height: Int, captureW: Int, captureH: Int): Int = ((height.toDouble() * captureW / captureH) / 2).roundToInt() * 2

    const val SCREEN_FPS = 10
}

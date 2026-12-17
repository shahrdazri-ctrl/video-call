package com.aether.core.media.circle

import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.hypot

/** Round video note encoding targets (Phase 130). */
object VideoCircleSpec {
    const val EDGE = 360
    const val VIDEO_BITRATE = 350_000
    const val AUDIO_BITRATE = 16_000
    const val MAX_DURATION_MS = 60_000L
    const val MIN_DURATION_MS = 1_000L

    /** Bitrate CameraX records the intermediate file at before the square re-encode (keeps quality headroom). */
    const val CAPTURE_BITRATE = 1_200_000

    /** Estimated wire size for a circle of [durationMs]. */
    fun estimatedBytes(durationMs: Long): Long = (VIDEO_BITRATE + AUDIO_BITRATE).toLong() * durationMs / 8_000
}

/** Pure geometry of the circular player's scrub ring (0 at 12 o'clock, clockwise; mirrored for RTL). */
object CircleRing {
    /** Fraction in [0, 1) for a touch at ([x], [y]) relative to a circle of [size]×[size]. */
    fun fractionAt(x: Float, y: Float, size: Float, rtl: Boolean = false): Float {
        val c = size / 2
        val dx = if (rtl) c - x else x - c
        val angle = atan2(dx.toDouble(), (c - y).toDouble())
        val turn = if (angle < 0) angle + 2 * PI else angle
        return (turn / (2 * PI)).toFloat().coerceIn(0f, 1f)
    }

    /** Whether a touch lands on the ring band (outer [bandFraction] of the radius), which scrubs instead of toggling. */
    fun isOnRing(x: Float, y: Float, size: Float, bandFraction: Float = RING_BAND): Boolean {
        val r = size / 2
        val d = hypot((x - r).toDouble(), (y - r).toDouble())
        return d <= r && d >= r * (1 - bandFraction)
    }

    /** Sweep angle in degrees for a progress [fraction]. */
    fun sweepDegrees(fraction: Float): Float = fraction.coerceIn(0f, 1f) * FULL_TURN

    private const val RING_BAND = 0.22f
    private const val FULL_TURN = 360f
}

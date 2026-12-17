package com.aether.core.media.pip

import androidx.compose.runtime.Immutable
import kotlin.math.abs
import kotlin.math.hypot

/** Screen corner the floating player rests in. */
enum class FloatingCorner { TOP_START, TOP_END, BOTTOM_START, BOTTOM_END }

@Immutable
data class FloatingBounds(val left: Float, val top: Float, val width: Float, val height: Float)

/** Pure geometry for the in-app floating mini player (px; LTR coordinates — callers mirror for RTL). */
object FloatingWindowMath {
    const val WIDTH_FRACTION = 0.42f
    const val MIN_ASPECT = 1f / 2.39f
    const val MAX_ASPECT = 2.39f
    private const val FLING_PROJECTION_S = 0.12f
    private const val DISMISS_ZONE_FRACTION = 0.14f

    /** Player size for a video of [aspect] (w/h) on a [screenW]-wide screen. */
    fun size(aspect: Float, screenW: Float): Pair<Float, Float> {
        val a = aspect.coerceIn(MIN_ASPECT, MAX_ASPECT)
        val w = screenW * WIDTH_FRACTION * if (a < 1f) PORTRAIT_SHRINK else 1f
        return w to w / a
    }

    /** Resting rectangle for [corner] with [margin] from the safe area ([insetTop]/[insetBottom]). */
    @Suppress("LongParameterList")
    fun anchor(
        corner: FloatingCorner,
        w: Float,
        h: Float,
        screenW: Float,
        screenH: Float,
        margin: Float,
        insetTop: Float,
        insetBottom: Float,
    ): FloatingBounds {
        val start = corner == FloatingCorner.TOP_START || corner == FloatingCorner.BOTTOM_START
        val top = corner == FloatingCorner.TOP_START || corner == FloatingCorner.TOP_END
        return FloatingBounds(
            left = if (start) margin else screenW - w - margin,
            top = if (top) insetTop + margin else screenH - insetBottom - h - margin,
            width = w,
            height = h,
        )
    }

    /**
     * Corner to snap to after a drag ending with the window's center at ([cx], [cy]) and velocity ([vx], [vy]) px/s:
     * the center is projected along the fling for a short time, then the nearest quadrant wins.
     */
    fun snap(cx: Float, cy: Float, vx: Float, vy: Float, screenW: Float, screenH: Float): FloatingCorner {
        val px = cx + vx * FLING_PROJECTION_S
        val py = cy + vy * FLING_PROJECTION_S
        val start = px < screenW / 2
        val top = py < screenH / 2
        return when {
            top && start -> FloatingCorner.TOP_START
            top -> FloatingCorner.TOP_END
            start -> FloatingCorner.BOTTOM_START
            else -> FloatingCorner.BOTTOM_END
        }
    }

    /** True when the window is released over the bottom-center dismiss target. */
    fun shouldDismiss(cx: Float, cy: Float, screenW: Float, screenH: Float): Boolean {
        val zone = screenH * DISMISS_ZONE_FRACTION
        return cy > screenH - zone && abs(cx - screenW / 2) < screenW / 4
    }

    /** Distance from the dismiss target, normalised (1 = far, 0 = on it) for scaling the target bubble. */
    fun dismissProximity(cx: Float, cy: Float, screenW: Float, screenH: Float): Float =
        (hypot(cx - screenW / 2, cy - (screenH - screenH * DISMISS_ZONE_FRACTION / 2)) / (screenH / 2)).coerceIn(0f, 1f)

    /** OS PiP aspect must lie within Android's [1/2.39, 2.39] or `setAspectRatio` throws. */
    fun pipAspect(width: Int, height: Int): Pair<Int, Int> {
        if (width <= 0 || height <= 0) return DEFAULT_W to DEFAULT_H
        val a = width.toFloat() / height
        return when {
            a > MAX_ASPECT -> PIP_SCALE * 239 / 100 to PIP_SCALE
            a < MIN_ASPECT -> PIP_SCALE to PIP_SCALE * 239 / 100
            else -> width to height
        }
    }

    private const val PORTRAIT_SHRINK = 0.75f
    private const val DEFAULT_W = 16
    private const val DEFAULT_H = 9
    private const val PIP_SCALE = 100
}

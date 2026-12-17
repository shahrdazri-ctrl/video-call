package com.aether.core.designsystem.lightbox

import androidx.compose.runtime.Immutable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import kotlin.math.abs
import kotlin.math.max

/** Zoom/pan of the lightbox image; [offset] is the translation of the image centre from the container centre. */
@Immutable
data class ZoomState(val scale: Float = 1f, val offset: Offset = Offset.Zero) {
    val isZoomed: Boolean get() = scale > 1f + SCALE_EPSILON

    companion object {
        const val SCALE_EPSILON = 0.01f
        val Identity = ZoomState()
    }
}

/** Pure pinch/pan/double-tap math, unit-tested. All positions are relative to the container centre. */
object ZoomMath {
    const val MIN_SCALE = 1f
    const val MAX_SCALE = 5f
    const val DOUBLE_TAP_SCALE = 2.5f

    /** Size of content with [aspectRatio] fitted (ContentScale.Fit) into [container]. */
    fun fit(aspectRatio: Float, container: Size): Size {
        if (aspectRatio <= 0f || container.width <= 0f || container.height <= 0f) return container
        return if (container.width / container.height > aspectRatio) {
            Size(container.height * aspectRatio, container.height)
        } else {
            Size(container.width, container.width / aspectRatio)
        }
    }

    /** Keeps the scaled content covering the viewport edges it overflows; centred on axes where it fits. */
    fun clampOffset(offset: Offset, scale: Float, container: Size, content: Size): Offset {
        val maxX = max(0f, (content.width * scale - container.width) / 2f)
        val maxY = max(0f, (content.height * scale - container.height) / 2f)
        return Offset(offset.x.coerceIn(-maxX, maxX), offset.y.coerceIn(-maxY, maxY))
    }

    /**
     * Applies one transform-gesture event: zoom about [centroid] (keeping the point under the fingers fixed),
     * then pan, then clamp.
     */
    fun transform(state: ZoomState, centroid: Offset, pan: Offset, zoom: Float, container: Size, content: Size): ZoomState {
        val newScale = (state.scale * zoom).coerceIn(MIN_SCALE, MAX_SCALE)
        val factor = newScale / state.scale
        val zoomed = state.offset * factor + centroid * (1f - factor)
        val offset = clampOffset(zoomed + pan, newScale, container, content)
        return ZoomState(newScale, offset)
    }

    /** Double tap toggles between fitted and [DOUBLE_TAP_SCALE] centred on the tapped point. */
    fun doubleTap(state: ZoomState, tap: Offset, container: Size, content: Size): ZoomState {
        if (state.isZoomed) return ZoomState.Identity
        val target = DOUBLE_TAP_SCALE
        val offset = clampOffset(tap * (1f - target), target, container, content)
        return ZoomState(target, offset)
    }

    fun lerp(from: ZoomState, to: ZoomState, t: Float): ZoomState = ZoomState(
        scale = from.scale + (to.scale - from.scale) * t,
        offset = from.offset + (to.offset - from.offset) * t,
    )
}

/** Velocity-driven swipe-to-dismiss decisions. */
object DismissMath {
    /** Fraction of the viewport height a slow drag must travel to dismiss. */
    const val DISTANCE_THRESHOLD = 0.22f

    /** Scrim fades out over half a screen of drag. */
    fun scrimAlpha(offsetY: Float, height: Float, baseAlpha: Float = 1f): Float {
        if (height <= 0f) return baseAlpha
        return baseAlpha * (1f - abs(offsetY) / (height * 0.5f)).coerceIn(0f, 1f)
    }

    /** The image shrinks slightly while dragged, giving a tactile "lift". */
    fun dragScale(offsetY: Float, height: Float): Float =
        if (height <= 0f) 1f else max(MIN_DRAG_SCALE, 1f - abs(offsetY) / height * DRAG_SCALE_FACTOR)

    fun shouldDismiss(offsetY: Float, velocityY: Float, height: Float, velocityThreshold: Float): Boolean {
        val flung = abs(velocityY) >= velocityThreshold && (offsetY == 0f || velocityY * offsetY > 0f)
        return flung || abs(offsetY) >= height * DISTANCE_THRESHOLD
    }

    private const val MIN_DRAG_SCALE = 0.82f
    private const val DRAG_SCALE_FACTOR = 0.6f
}

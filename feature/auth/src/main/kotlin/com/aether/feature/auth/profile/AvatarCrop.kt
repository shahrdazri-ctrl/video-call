package com.aether.feature.auth.profile

import androidx.compose.runtime.Immutable

/**
 * Pan/zoom state of the avatar studio. The image is shown "cover"-scaled into a square viewport (its short side fills
 * the circle at [zoom] 1); [offsetX]/[offsetY] move the image centre relative to the viewport centre, in viewport
 * pixels. [AvatarCrop.clamp] keeps the circle fully covered by the image at all times.
 */
@Immutable
data class CropState(val imageWidth: Int, val imageHeight: Int, val zoom: Float = 1f, val offsetX: Float = 0f, val offsetY: Float = 0f)

/** Source square (in image pixels) that becomes the avatar. */
@Immutable
data class CropRect(val left: Float, val top: Float, val size: Float)

object AvatarCrop {
    const val MAX_ZOOM = 4f
    const val OUTPUT_PX = 512

    /** Viewport pixels per image pixel at zoom 1 (the short image side spans the viewport). */
    fun baseScale(state: CropState, viewport: Float): Float = viewport / minOf(state.imageWidth, state.imageHeight)

    /** Applies a pinch/drag gesture: zoom about the viewport centre, then pan, then clamp. */
    fun transform(state: CropState, viewport: Float, panX: Float, panY: Float, zoomChange: Float): CropState {
        val zoom = (state.zoom * zoomChange).coerceIn(1f, MAX_ZOOM)
        val ratio = zoom / state.zoom
        return clamp(state.copy(zoom = zoom, offsetX = state.offsetX * ratio + panX, offsetY = state.offsetY * ratio + panY), viewport)
    }

    fun clamp(state: CropState, viewport: Float): CropState {
        val scale = baseScale(state, viewport) * state.zoom
        val maxX = ((state.imageWidth * scale - viewport) / 2f).coerceAtLeast(0f)
        val maxY = ((state.imageHeight * scale - viewport) / 2f).coerceAtLeast(0f)
        return state.copy(
            zoom = state.zoom.coerceIn(1f, MAX_ZOOM),
            offsetX = state.offsetX.coerceIn(-maxX, maxX),
            offsetY = state.offsetY.coerceIn(-maxY, maxY),
        )
    }

    /** The square of the source image currently inside the viewport. */
    fun sourceRect(state: CropState, viewport: Float): CropRect {
        val clamped = clamp(state, viewport)
        val scale = baseScale(clamped, viewport) * clamped.zoom
        val size = viewport / scale
        val centerX = clamped.imageWidth / 2f - clamped.offsetX / scale
        val centerY = clamped.imageHeight / 2f - clamped.offsetY / scale
        return CropRect(left = centerX - size / 2f, top = centerY - size / 2f, size = size)
    }
}

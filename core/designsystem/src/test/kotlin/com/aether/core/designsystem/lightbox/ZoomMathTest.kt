package com.aether.core.designsystem.lightbox

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ZoomMathTest {
    private val container = Size(1000f, 2000f)
    private val content = Size(1000f, 1000f)

    @Test
    fun `fit letterboxes by aspect ratio`() {
        assertEquals(Size(1000f, 500f), ZoomMath.fit(2f, container))
        assertEquals(Size(1000f, 2000f), ZoomMath.fit(0.5f, container))
        assertEquals(Size(500f, 1000f), ZoomMath.fit(0.5f, Size(2000f, 1000f)))
    }

    @Test
    fun `scale is clamped between 1x and 5x`() {
        assertEquals(1f, ZoomMath.transform(ZoomState(), Offset.Zero, Offset.Zero, 0.2f, container, content).scale)
        assertEquals(5f, ZoomMath.transform(ZoomState(), Offset.Zero, Offset.Zero, 20f, container, content).scale)
    }

    @Test
    fun `zooming about a centroid keeps that point fixed`() {
        val centroid = Offset(200f, 100f)
        val square = Size(1000f, 1000f)
        val zoomed = ZoomMath.transform(ZoomState(), centroid, Offset.Zero, 2f, square, square)
        // The content point under the fingers, (centroid - offset) / scale, must stay at the original centroid.
        assertEquals(Offset(-200f, -100f), zoomed.offset)
        assertEquals(centroid, (centroid - zoomed.offset) / zoomed.scale)
    }

    @Test
    fun `pan is clamped to content overflow`() {
        val state = ZoomState(2f)
        val panned = ZoomMath.transform(state, Offset.Zero, Offset(5000f, 5000f), 1f, container, content)
        assertEquals(500f, panned.offset.x)
        assertEquals(0f, panned.offset.y, "content height 2000 at 2x exactly fills container; no vertical travel")
    }

    @Test
    fun `double tap toggles between fit and 2_5x`() {
        val zoomed = ZoomMath.doubleTap(ZoomState(), Offset(100f, 0f), container, content)
        assertEquals(2.5f, zoomed.scale)
        assertEquals(-150f, zoomed.offset.x)
        assertTrue(zoomed.isZoomed)
        assertEquals(ZoomState.Identity, ZoomMath.doubleTap(zoomed, Offset.Zero, container, content))
    }

    @Test
    fun `dismiss by distance or by velocity in the drag direction`() {
        assertTrue(DismissMath.shouldDismiss(500f, 0f, 2000f, 3000f))
        assertFalse(DismissMath.shouldDismiss(100f, 0f, 2000f, 3000f))
        assertTrue(DismissMath.shouldDismiss(100f, 3500f, 2000f, 3000f))
        assertFalse(DismissMath.shouldDismiss(100f, -3500f, 2000f, 3000f), "flinging back cancels")
    }

    @Test
    fun `scrim fades with drag distance`() {
        assertEquals(1f, DismissMath.scrimAlpha(0f, 2000f))
        assertEquals(0.5f, DismissMath.scrimAlpha(500f, 2000f))
        assertEquals(0f, DismissMath.scrimAlpha(-1500f, 2000f))
        assertTrue(DismissMath.dragScale(400f, 2000f) < 1f)
    }
}

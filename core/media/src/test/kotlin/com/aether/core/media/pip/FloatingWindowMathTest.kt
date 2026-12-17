package com.aether.core.media.pip

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class FloatingWindowMathTest {
    private val w = 1080f
    private val h = 2340f

    @Test
    fun sizeFollowsAspectWithinLimits() {
        val (lw, lh) = FloatingWindowMath.size(16f / 9f, w)
        assertEquals(w * FloatingWindowMath.WIDTH_FRACTION, lw, 0.01f)
        assertEquals(lw * 9 / 16, lh, 0.01f)
        val (pw, ph) = FloatingWindowMath.size(0.1f, w)
        assertEquals(FloatingWindowMath.MIN_ASPECT, pw / ph, 0.001f)
    }

    @Test
    fun anchorsRespectInsetsAndMargins() {
        val b = FloatingWindowMath.anchor(FloatingCorner.BOTTOM_END, 400f, 225f, w, h, 30f, 100f, 60f)
        assertEquals(w - 400f - 30f, b.left)
        assertEquals(h - 60f - 225f - 30f, b.top)
        val t = FloatingWindowMath.anchor(FloatingCorner.TOP_START, 400f, 225f, w, h, 30f, 100f, 60f)
        assertEquals(30f, t.left)
        assertEquals(130f, t.top)
    }

    @Test
    fun flingProjectsTowardCorner() {
        assertEquals(FloatingCorner.TOP_START, FloatingWindowMath.snap(300f, 400f, 0f, 0f, w, h))
        assertEquals(FloatingCorner.TOP_END, FloatingWindowMath.snap(500f, 400f, 3000f, 0f, w, h))
        assertEquals(FloatingCorner.BOTTOM_START, FloatingWindowMath.snap(300f, 1100f, 0f, 2000f, w, h))
    }

    @Test
    fun dismissZoneAndPipAspect() {
        assertTrue(FloatingWindowMath.shouldDismiss(w / 2, h - 50f, w, h))
        assertFalse(FloatingWindowMath.shouldDismiss(50f, h - 50f, w, h))
        assertFalse(FloatingWindowMath.shouldDismiss(w / 2, h / 2, w, h))
        assertEquals(1920 to 1080, FloatingWindowMath.pipAspect(1920, 1080))
        assertEquals(239 to 100, FloatingWindowMath.pipAspect(4000, 1000))
        assertEquals(100 to 239, FloatingWindowMath.pipAspect(100, 1000))
        assertEquals(16 to 9, FloatingWindowMath.pipAspect(0, 0))
        assertEquals(0f, FloatingWindowMath.dismissProximity(w / 2, h - h * 0.07f, w, h), 0.001f)
    }
}

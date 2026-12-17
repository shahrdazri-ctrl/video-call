package com.aether.core.designsystem.bubble

import androidx.compose.ui.unit.dp
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class BubbleCornersTest {
    private val g = BubbleGeometry()
    private val outer = 20.dp
    private val inner = 6.dp

    @Test
    fun `outgoing middle bubble tightens both sender corners on the right`() {
        val c = BubbleCorners.resolve(ClusterPosition.Middle, isOutgoing = true, isRtl = false, geometry = g)
        assertEquals(BubbleCorners(outer, inner, inner, outer), c)
    }

    @Test
    fun `outgoing top keeps outer top corner`() {
        val c = BubbleCorners.resolve(ClusterPosition.Top, isOutgoing = true, isRtl = false, geometry = g)
        assertEquals(BubbleCorners(outer, outer, inner, outer), c)
    }

    @Test
    fun `incoming bottom tightens the top-left and tail corner`() {
        val c = BubbleCorners.resolve(ClusterPosition.Bottom, isOutgoing = false, isRtl = false, geometry = g)
        assertEquals(BubbleCorners(inner, outer, outer, inner), c)
    }

    @Test
    fun `rtl mirrors the sender side`() {
        val ltr = BubbleCorners.resolve(ClusterPosition.Middle, isOutgoing = true, isRtl = false, geometry = g)
        val rtl = BubbleCorners.resolve(ClusterPosition.Middle, isOutgoing = true, isRtl = true, geometry = g)
        assertEquals(BubbleCorners(ltr.topRight, ltr.topLeft, ltr.bottomLeft, ltr.bottomRight), rtl)
    }

    @Test
    fun `custom outer radius flows through`() {
        val c = BubbleCorners.resolve(ClusterPosition.Single, isOutgoing = false, isRtl = false, geometry = g.copy(outerRadius = 12.dp))
        assertEquals(12.dp, c.topRight)
    }

    @Test
    fun `inline meta fits only when there is room`() {
        assertTrue(InlineMeta.fitsInline(lastLineWidth = 100, metaWidth = 50, gap = 8, maxWidth = 200))
        assertFalse(InlineMeta.fitsInline(lastLineWidth = 150, metaWidth = 50, gap = 8, maxWidth = 200))
    }
}

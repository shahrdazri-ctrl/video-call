package com.aether.core.designsystem.sheet

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ActionOverlayLayoutTest {
    private val container = Size(1000f, 2000f)
    private val bar = Size(400f, 100f)
    private val menu = Size(500f, 600f)

    private fun place(anchor: Rect, right: Boolean = true) =
        ActionOverlayLayout.compute(anchor, container, bar, menu, margin = 40f, gap = 20f, senderOnRight = right)

    @Test
    fun `bubble stays in place when everything fits`() {
        val p = place(Rect(500f, 800f, 950f, 900f))
        assertEquals(800, p.bubble.y)
        assertEquals(680, p.reactionBar.y)
        assertEquals(920, p.menu.y)
        assertEquals(550, p.reactionBar.x)
        assertEquals(450, p.menu.x)
    }

    @Test
    fun `bubble near the top slides down to make room for the bar`() {
        val p = place(Rect(50f, 10f, 400f, 110f), right = false)
        assertEquals(40, p.reactionBar.y)
        assertEquals(160, p.bubble.y)
        assertEquals(50, p.reactionBar.x)
    }

    @Test
    fun `bubble near the bottom slides up to make room for the menu`() {
        val p = place(Rect(500f, 1800f, 950f, 1900f))
        assertTrue(p.menu.y + menu.height <= container.height - 40f)
        assertEquals(1240, p.bubble.y)
    }

    @Test
    fun `horizontal positions are clamped to the margins`() {
        val p = place(Rect(980f, 800f, 1000f, 900f), right = false)
        assertEquals(560, p.reactionBar.x)
        assertEquals(460, p.menu.x)
    }
}

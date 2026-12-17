package com.aether.core.designsystem.icon

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class StrokeDrawPlanTest {

    @Test
    fun `strokes draw sequentially`() {
        val lengths = listOf(10f, 30f)
        assertEquals(listOf(0f, 0f), StrokeDrawPlan.visibleLengths(lengths, 0f))
        assertEquals(listOf(10f, 0f), StrokeDrawPlan.visibleLengths(lengths, 0.25f))
        assertEquals(listOf(10f, 10f), StrokeDrawPlan.visibleLengths(lengths, 0.5f))
        assertEquals(lengths, StrokeDrawPlan.visibleLengths(lengths, 1f))
    }

    @Test
    fun `progress outside the unit range is clamped`() {
        assertEquals(listOf(5f), StrokeDrawPlan.visibleLengths(listOf(5f), 1.4f))
        assertEquals(listOf(0f), StrokeDrawPlan.visibleLengths(listOf(5f), -1f))
    }

    @Test
    fun `every status maps to a distinct glyph except read which shares delivered strokes`() {
        assertEquals(MessageTickStatus.Delivered.icon.paths, MessageTickStatus.Read.icon.paths)
        assertEquals(5, MessageTickStatus.entries.map { it.icon }.toSet().size)
    }
}

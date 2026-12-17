package com.aether.core.media.album

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AlbumLayoutTest {
    @Test
    fun partitionsCoverAllCompositions() {
        assertEquals(1, AlbumLayout.partitions(1).size)
        assertEquals(8, AlbumLayout.partitions(4).size)
        assertTrue(AlbumLayout.partitions(10).all { it.sum() == 10 && it.all { r -> r in 1..4 } })
    }

    @Test
    fun everyLayoutTilesTheBoxWithoutOverlap() {
        val width = 600f
        val maxHeight = 800f
        val spacing = 4f
        val shapes = listOf(1.5f, 0.66f, 1f, 1.78f, 0.75f, 1.33f, 0.56f, 2f, 1f, 1.2f)
        for (n in AlbumLayout.MIN_ITEMS..AlbumLayout.MAX_ITEMS) {
            val g = AlbumLayout.compute(shapes.take(n), width, maxHeight, spacing)
            assertEquals(n, g.cells.size)
            assertEquals((0 until n).toList(), g.cells.map { it.index })
            assertTrue(g.height <= maxHeight + 0.5f, "n=$n height=${g.height}")
            g.cells.groupBy { it.y }.values.forEach { row ->
                val right = row.maxOf { it.x + it.width }
                assertEquals(width, right, 0.5f)
                assertEquals(0f, row.minOf { it.x }, 0.01f)
                row.sortedBy { it.x }.zipWithNext().forEach { (a, b) -> assertEquals(a.x + a.width + spacing, b.x, 0.5f) }
            }
            assertTrue(g.cells.all { it.width > 40f && it.height > 40f }, "n=$n tiles too small")
            val corners = g.cells.fold(0) { acc, c -> acc or c.corners }
            assertEquals(AlbumCell.TOP_START or AlbumCell.TOP_END or AlbumCell.BOTTOM_START or AlbumCell.BOTTOM_END, corners)
        }
    }

    @Test
    fun twoPortraitsSitSideBySide() {
        val g = AlbumLayout.compute(listOf(0.75f, 0.75f), 600f, 800f, 2f)
        assertEquals(g.cells[0].y, g.cells[1].y)
    }

    @Test
    fun groupingSplitsRunsAndChunks() {
        fun c(id: Int, key: String?, media: Boolean = true) = AlbumCandidate("m$id", key, media)
        val items = listOf(c(1, "a"), c(2, "a"), c(3, "a"), c(4, null, media = false), c(5, "b")) +
            (6..17).map { c(it, "c") }
        val groups = AlbumGrouper.group(items)
        assertEquals(listOf(3, 1, 1, 10, 2), groups.map { it.size })
        assertEquals("m4", groups[1].single().id)
    }
}

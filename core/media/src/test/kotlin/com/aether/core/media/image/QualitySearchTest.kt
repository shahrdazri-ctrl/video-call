package com.aether.core.media.image

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class QualitySearchTest {
    /** Monotonic synthetic encoder: size grows with quality and with the pixel count. */
    private fun fake(q: Int, s: Float) = ByteArray((q * 1000 * s * s).toInt())

    @Test
    fun `finds the highest quality within budget`() {
        val r = QualitySearch.search(targetBytes = 50_500, minQuality = 10, maxQuality = 90) { q, s -> fake(q, s) }
        assertEquals(50, r.quality)
        assertEquals(1f, r.scale)
        assertTrue(r.encodes <= 7, "binary search: ${r.encodes} encodes")
    }

    @Test
    fun `downscales when the floor quality overflows`() {
        val r = QualitySearch.search(targetBytes = 20_000, minQuality = 40, maxQuality = 90) { q, s -> fake(q, s) }
        assertTrue(r.fitsBudget)
        assertTrue(r.scale < 1f)
        assertTrue(r.bytes.size <= 20_000)
    }

    @Test
    fun `reports budget miss with the smallest attempt`() {
        val r = QualitySearch.search(targetBytes = 10, minQuality = 40, maxQuality = 50, minScale = 0.5f) { q, s -> fake(q, s) }
        assertFalse(r.fitsBudget)
        assertEquals(40, r.quality)
    }
}

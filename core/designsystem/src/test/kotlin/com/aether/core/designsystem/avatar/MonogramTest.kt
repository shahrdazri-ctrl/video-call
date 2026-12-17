package com.aether.core.designsystem.avatar

import androidx.compose.ui.graphics.Color
import com.aether.core.designsystem.theme.ContrastMath
import java.util.Locale
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class MonogramTest {

    @Test
    fun `initials take first and last words`() {
        assertEquals("AL", Monogram.initials("ada lovelace", Locale.ROOT))
        assertEquals("GH", Monogram.initials("  Grace  Brewster   Hopper ", Locale.ROOT))
        assertEquals("L", Monogram.initials("Linus", Locale.ROOT))
    }

    @Test
    fun `punctuation is skipped and empty names fall back`() {
        assertEquals("JD", Monogram.initials("(John) \"Doe\"", Locale.ROOT))
        assertEquals("?", Monogram.initials("   ", Locale.ROOT))
    }

    @Test
    fun `emoji and combining graphemes stay intact`() {
        assertEquals("👩‍💻", Monogram.initials("👩‍💻", Locale.ROOT))
        val combined = Monogram.initials("e\u0301lodie", Locale.ROOT)
        assertEquals(2, combined.length, "base letter plus combining accent")
    }

    @Test
    fun `arabic initials are kept isolated with a zero width non joiner`() {
        assertEquals("م\u200Cع", Monogram.initials("محمد علي", Locale.ROOT))
    }

    @Test
    fun `gradient is deterministic and varies by seed`() {
        assertEquals(Monogram.gradientFor("user-1"), Monogram.gradientFor("user-1"))
        assertNotEquals(Monogram.gradientFor("user-1"), Monogram.gradientFor("user-2"))
        assertEquals(Monogram.stableHash("aether"), Monogram.stableHash("aether"))
    }

    @Test
    fun `white initials meet AA on every generated gradient`() {
        (0 until 720).forEach { i ->
            val g = Monogram.gradientFor("seed-$i")
            listOf(g.start, g.end).forEach { stop ->
                val ratio = ContrastMath.contrastRatio(Color.White, stop)
                assertTrue(ratio >= 4.5, "seed-$i: ${"%.2f".format(ratio)}")
            }
        }
    }

    @Test
    fun `collage tiles cover the circle without overlap`() {
        (1..6).forEach { n ->
            val tiles = GroupCollage.tiles(n)
            assertEquals(minOf(n, 4), tiles.size)
            assertEquals(1f, tiles.sumOf { (it.width * it.height).toDouble() }.toFloat(), 1e-6f)
        }
        assertTrue(GroupCollage.tiles(0).isEmpty())
    }
}

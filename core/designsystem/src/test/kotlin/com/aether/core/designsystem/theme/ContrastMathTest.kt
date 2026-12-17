package com.aether.core.designsystem.theme

import androidx.compose.ui.graphics.Color
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ContrastMathTest {

    @Test
    fun `luminance of black and white are the sRGB extremes`() {
        assertEquals(0.0, ContrastMath.relativeLuminance(Color.Black), 1e-9)
        assertEquals(1.0, ContrastMath.relativeLuminance(Color.White), 1e-9)
    }

    @Test
    fun `black on white is 21 to 1`() {
        assertEquals(21.0, ContrastMath.contrastRatio(Color.Black, Color.White), 1e-9)
        assertEquals(1.0, ContrastMath.contrastRatio(Color.White, Color.White), 1e-9)
    }

    @Test
    fun `matches WCAG reference values`() {
        // Reference ratios from the WebAIM contrast checker.
        assertEquals(4.54, ContrastMath.contrastRatio(Color(0xFF767676), Color.White), 0.01)
        assertEquals(5.17, ContrastMath.contrastRatio(Color.White, Color(0xFF2563EB)), 0.01)
        assertEquals(17.66, ContrastMath.contrastRatio(Color(0xFFF3F4F6), Color(0xFF0B0D12)), 0.01)
    }

    @Test
    fun `linearize uses the piecewise sRGB transfer`() {
        assertEquals(0.04045 / 12.92, ContrastMath.linearize(0.04045), 1e-12)
        assertEquals(0.2140, ContrastMath.linearize(0.5), 1e-4)
    }

    @Test
    fun `translucent foreground is composited before measuring`() {
        val halfWhite = Color.White.copy(alpha = 0.5f)
        val ratio = ContrastMath.contrastRatio(halfWhite, Color.Black)
        assertTrue(ratio in 4.0..6.0, "was $ratio")
    }

    @Test
    fun `ensureContrast repairs a failing pair and keeps a passing pair`() {
        val bg = listOf(Color(0xFF2563EB))
        val ok = Color.White
        assertEquals(ok, ContrastMath.ensureContrast(ok, bg, 4.5))
        val repaired = ContrastMath.ensureContrast(Color(0xFF6B8CFF), bg, 4.5)
        assertTrue(ContrastMath.contrastRatio(repaired, bg.first()) >= 4.5)
    }
}

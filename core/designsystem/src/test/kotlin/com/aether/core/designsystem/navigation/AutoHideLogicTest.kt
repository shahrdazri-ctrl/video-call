package com.aether.core.designsystem.navigation

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AutoHideLogicTest {
    private val threshold = 50f

    private fun run(vararg deltas: Float): AutoHideAccumulator =
        deltas.fold(AutoHideAccumulator()) { acc, d -> AutoHideLogic.step(acc, d, threshold) }

    @Test
    fun `hides after travelling the threshold downward`() {
        assertTrue(run(-20f, -20f).visible)
        assertFalse(run(-20f, -20f, -15f).visible)
    }

    @Test
    fun `direction reversal resets travel`() {
        assertTrue(run(-40f, 5f, -40f).visible)
    }

    @Test
    fun `reappears after travelling the threshold upward`() {
        val hidden = run(-60f)
        assertFalse(hidden.visible)
        val shown = listOf(30f, 30f).fold(hidden) { acc, d -> AutoHideLogic.step(acc, d, threshold) }
        assertTrue(shown.visible)
        assertEquals(0f, shown.travelled)
    }

    @Test
    fun `zero delta is a no-op`() {
        val s = AutoHideAccumulator(12f, true)
        assertEquals(s, AutoHideLogic.step(s, 0f, threshold))
    }
}

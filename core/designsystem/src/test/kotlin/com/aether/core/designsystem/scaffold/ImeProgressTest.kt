package com.aether.core.designsystem.scaffold

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class ImeProgressTest {
    @Test
    fun `opening keyboard progresses from zero to one`() {
        assertEquals(0f, ImeProgress.fraction(0, 0, 800))
        assertEquals(0.5f, ImeProgress.fraction(400, 0, 800))
        assertEquals(1f, ImeProgress.fraction(800, 0, 800))
    }

    @Test
    fun `closing keyboard progresses from one to zero`() {
        assertEquals(0.25f, ImeProgress.fraction(200, 800, 0))
    }

    @Test
    fun `degenerate animations clamp`() {
        assertEquals(0f, ImeProgress.fraction(10, 0, 0))
        assertEquals(1f, ImeProgress.fraction(900, 0, 800))
    }
}

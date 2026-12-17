package com.aether.feature.chat.conversation

import com.aether.feature.chat.conversation.components.SwipeReplyMath
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SwipeReplyMathTest {
    @Test
    fun `wrong direction is clamped and travel never exceeds the maximum`() {
        assertEquals(0f, SwipeReplyMath.resisted(-40f, 100f))
        assertTrue(SwipeReplyMath.resisted(10_000f, 100f) < 100f)
        assertTrue(SwipeReplyMath.resisted(50f, 100f) < 50f)
    }

    @Test
    fun `resistance grows monotonically`() {
        val samples = (0..20).map { SwipeReplyMath.resisted(it * 20f, 100f) }
        assertEquals(samples.sorted(), samples)
    }

    @Test
    fun `threshold is crossed at half the travel`() {
        assertFalse(SwipeReplyMath.crossed(49f, 100f))
        assertTrue(SwipeReplyMath.crossed(50f, 100f))
        assertTrue(SwipeReplyMath.crossed(SwipeReplyMath.resisted(100f, 100f), 100f))
    }
}

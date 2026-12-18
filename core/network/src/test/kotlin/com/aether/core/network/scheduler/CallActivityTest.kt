package com.aether.core.network.scheduler

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CallActivityTest {
    @Test
    fun `call activity toggles and lanes are ordered by priority`() {
        val activity = CallActivity()
        assertFalse(activity.active.value)
        activity.set(true)
        assertTrue(activity.active.value)
        activity.set(false)
        assertFalse(activity.active.value)
        assertEquals(
            listOf(Lane.P0_CALL_SIGNALING, Lane.P1_TEXT_MESSAGES, Lane.P2_RECEIPTS_AND_PRESENCE, Lane.P3_MEDIA_AND_BACKUP),
            Lane.entries.sorted(),
        )
    }
}

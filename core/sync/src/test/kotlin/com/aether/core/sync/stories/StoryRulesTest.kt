package com.aether.core.sync.stories

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class StoryRulesTest {
    @Test
    fun `style spec round-trips and corrupt specs fall back to the default`() {
        val style = StoryStyle("mono", listOf(0xFF6A11CB.toInt(), 0xFF2575FC.toInt()))
        assertEquals(style, StoryStyle.decode(style.encode()))
        assertEquals(0xFF6A11CB.toInt(), StoryStyle.backgroundOf(style.encode()))
        listOf(null, "", "v2;mono;ff000000", "v1;mono;zz", "v1;;ff000000", "v1;mono").forEach { assertNull(StoryStyle.decode(it)) }
        assertThrows<IllegalArgumentException> { StoryStyle("a;b", listOf(0)) }
    }

    @Test
    fun `runtime wakes at the next expiry within the retry and hourly bounds`() {
        assertEquals(30_000L, StoryRuntime.nextWakeMillis(nextExpiry = 130_000L, now = 100_000L, uploadsPending = false))
        assertEquals(StoryRuntime.MIN_WAIT_MILLIS, StoryRuntime.nextWakeMillis(50L, 100L, uploadsPending = false))
        assertEquals(StoryRuntime.MAX_WAIT_MILLIS, StoryRuntime.nextWakeMillis(null, 0L, uploadsPending = false))
        assertEquals(StoryRuntime.RETRY_WAIT_MILLIS, StoryRuntime.nextWakeMillis(null, 0L, uploadsPending = true))
    }

    @Test
    fun `drafts need an audience and text cards need text`() {
        assertThrows<IllegalArgumentException> { StoryDraft(com.aether.core.database.model.StoryAudience.UNKNOWN, text = "x") }
        assertThrows<IllegalArgumentException> { StoryDraft(com.aether.core.database.model.StoryAudience.ALL_CONTACTS, text = " ") }
        assertThrows<IllegalArgumentException> {
            StoryDraft(com.aether.core.database.model.StoryAudience.ALL_CONTACTS, text = "x".repeat(StoryRules.MAX_TEXT_LENGTH + 1))
        }
    }
}

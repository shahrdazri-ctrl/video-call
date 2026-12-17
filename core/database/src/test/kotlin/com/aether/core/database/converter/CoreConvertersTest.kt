package com.aether.core.database.converter

import com.aether.core.common.id.UlidGenerator
import com.aether.core.common.time.FakeClock
import java.time.Instant
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class CoreConvertersTest {
    @Test
    fun `ulid round trips through its canonical text`() {
        val ulid = UlidGenerator(FakeClock()).next()
        val text = CoreConverters.ulidToText(ulid)
        assertEquals(26, text!!.length)
        assertEquals(ulid, CoreConverters.textToUlid(text))
    }

    @Test
    fun `instant is stored as epoch millis`() {
        val instant = Instant.ofEpochMilli(1_700_000_123_456L)
        assertEquals(1_700_000_123_456L, CoreConverters.instantToMillis(instant))
        assertEquals(instant, CoreConverters.millisToInstant(1_700_000_123_456L))
    }

    @Test
    fun `nulls pass through`() {
        assertNull(CoreConverters.ulidToText(null))
        assertNull(CoreConverters.textToUlid(null))
        assertNull(CoreConverters.instantToMillis(null))
        assertNull(CoreConverters.millisToInstant(null))
    }
}

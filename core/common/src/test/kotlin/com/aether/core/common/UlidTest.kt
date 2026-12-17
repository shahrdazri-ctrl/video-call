package com.aether.core.common

import com.aether.core.common.id.Ulid
import com.aether.core.common.id.UlidGenerator
import com.aether.core.common.id.UuidV7
import com.aether.core.common.time.FakeClock
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class UlidTest {
    @Test
    fun `ids from one generator are strictly increasing within the same millisecond`() {
        val gen = UlidGenerator(FakeClock())
        val ids = List(10_000) { gen.next() }
        ids.zipWithNext().forEach { (a, b) -> assertTrue(a < b, "$a !< $b") }
        assertEquals(ids.size, ids.toSet().size)
    }

    @Test
    fun `monotonic even when the wall clock goes backwards`() {
        val clock = FakeClock(10_000)
        val gen = UlidGenerator(clock)
        val a = gen.next()
        clock.setWall(5_000)
        val b = gen.next()
        assertTrue(a < b)
        assertEquals(10_000, b.timestampMillis)
    }

    @Test
    fun `timestamp is encoded in the first 48 bits and sorts lexicographically`() {
        val clock = FakeClock(1_000)
        val gen = UlidGenerator(clock)
        val early = gen.next()
        clock.advanceBy(1)
        val late = gen.next()
        assertEquals(1_000, early.timestampMillis)
        assertEquals(1_001, late.timestampMillis)
        assertTrue(early.toString() < late.toString())
    }

    @Test
    fun `binary round trip`() {
        val gen = UlidGenerator(FakeClock())
        repeat(500) {
            val id = gen.next()
            val bytes = id.toBytes()
            assertEquals(16, bytes.size)
            assertEquals(id, Ulid.fromBytes(bytes))
            assertArrayEquals(bytes, Ulid.parse(id.toString()).toBytes())
        }
    }

    @Test
    fun `parse rejects invalid input`() {
        assertThrows<IllegalArgumentException> { Ulid.parse("short") }
        assertThrows<IllegalArgumentException> { Ulid.parse("0".repeat(25) + "U") }
        assertThrows<IllegalArgumentException> { Ulid.parse("8" + "0".repeat(25)) }
        assertNull(Ulid.parseOrNull("!!"))
    }

    @Test
    fun `uuidv7 carries its timestamp and version`() {
        val clock = FakeClock(123_456_789)
        val u = UuidV7.generate(clock)
        assertEquals(7, u.version())
        assertEquals(2, u.variant())
        assertEquals(123_456_789, UuidV7.timestampOf(u))
    }
}

package com.aether.core.sync.crdt

import com.aether.core.common.time.FakeClock
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class HybridLogicalClockTest {
    private val clock = FakeClock(1_700_000_000_000L)
    private val hlc = HybridLogicalClock(clock)

    @Test
    fun `timestamps strictly increase even when the wall clock jumps back`() {
        val a = hlc.now()
        val b = hlc.now()
        clock.setWall(1_600_000_000_000L)
        val c = hlc.now()
        assertTrue(a < b && b < c)
        assertEquals(1_700_000_000_000L, HybridLogicalClock.physicalMillis(c))
    }

    @Test
    fun `observing a remote timestamp from the future orders later events after it`() {
        val remote = (1_700_000_050_000L shl 16) + 7
        val merged = hlc.observe(remote)
        assertEquals(remote + 1, merged)
        assertTrue(hlc.now() > remote)
        clock.advanceBy(60_000)
        assertEquals(1_700_000_060_000L shl 16, hlc.now())
    }

    @Test
    fun `operation ids embed their HLC and sort like it`() {
        val stamps = List(1_000) { hlc.now() }
        val ids = stamps.map(hlc::idFor)
        assertEquals(stamps, ids.map(HybridLogicalClock::of))
        assertEquals(ids, ids.sorted())
        val id = hlc.nextOperationId()
        assertTrue(OpStamp.of(id) > OpStamp.of(ids.last()))
    }

    @Test
    fun `counter overflow borrows the next millisecond`() {
        val nearFull = (1_700_000_000_000L shl 16) or 0xFFFF
        hlc.observe(nearFull)
        assertEquals(1_700_000_000_001L shl 16 or 1, hlc.now())
    }
}

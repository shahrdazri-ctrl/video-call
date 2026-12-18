package com.aether.core.common.dispatchers

import com.aether.core.common.time.SystemClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AetherDispatchersTest {
    @Test
    fun `default dispatchers map lanes to the platform pools`() {
        val dispatchers = DefaultAetherDispatchers()
        assertSame(Dispatchers.Main, dispatchers.main)
        assertSame(Dispatchers.IO, dispatchers.io)
        assertSame(Dispatchers.Default, dispatchers.default)
        assertNotEquals(Dispatchers.Default, dispatchers.serial)
    }

    @Test
    fun `the serial lane never runs two blocks at once`() = runBlocking {
        val serial = DefaultAetherDispatchers().serial
        var active = 0
        var maxActive = 0
        val jobs = (1..20).map {
            async(serial) {
                active++
                maxActive = maxOf(maxActive, active)
                Thread.sleep(1)
                active--
            }
        }
        jobs.forEach { it.await() }
        assertEquals(1, maxActive)
    }

    @Test
    fun `single dispatchers back every lane with one dispatcher`() = runBlocking {
        val single = SingleAetherDispatchers(Dispatchers.Unconfined)
        listOf(single.main, single.io, single.default, single.serial).forEach { assertSame(Dispatchers.Unconfined, it) }
        assertEquals(3, withContext(single.io) { 1 + 2 })
    }

    @Test
    fun `system clock follows the wall and monotonic clocks`() {
        val clock = SystemClock()
        val before = System.currentTimeMillis()
        val now = clock.nowMillis()
        assertTrue(now >= before && now <= System.currentTimeMillis())
        val t1 = clock.monotonicNanos()
        assertTrue(clock.monotonicNanos() >= t1)
    }
}

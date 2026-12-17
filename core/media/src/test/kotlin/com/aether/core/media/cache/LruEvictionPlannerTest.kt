package com.aether.core.media.cache

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class LruEvictionPlannerTest {
    @Test
    fun `evicts oldest first until under cap`() {
        val entries = listOf(CacheEntry("a", 100, 3), CacheEntry("b", 100, 1), CacheEntry("c", 100, 2))
        assertEquals(listOf("b"), LruEvictionPlanner.plan(entries, 200).map { it.path })
        assertEquals(listOf("b", "c"), LruEvictionPlanner.plan(entries, 150).map { it.path })
        assertTrue(LruEvictionPlanner.plan(entries, 300).isEmpty())
        assertEquals(3, LruEvictionPlanner.plan(entries, 0).size)
    }

    @Test
    fun `caps match the settings`() {
        assertEquals(500L shl 20, CacheCap.MB_500.bytes)
        assertEquals(5L shl 30, CacheCap.GB_5.bytes)
        assertTrue(LruEvictionPlanner.plan(listOf(CacheEntry("x", Long.MAX_VALUE / 2, 0)), CacheCap.UNLIMITED.bytes).isEmpty())
    }
}

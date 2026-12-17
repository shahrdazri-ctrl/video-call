package com.aether.core.media.cache

/** User-selectable media cache ceilings. */
enum class CacheCap(val bytes: Long) {
    MB_500(500L * 1024 * 1024),
    GB_2(2L * 1024 * 1024 * 1024),
    GB_5(5L * 1024 * 1024 * 1024),
    UNLIMITED(Long.MAX_VALUE),
}

/** One evictable cache file. */
data class CacheEntry(val path: String, val sizeBytes: Long, val lastAccessMillis: Long)

/** Pure LRU planner: least recently used first, until the total fits under the cap. */
object LruEvictionPlanner {
    fun plan(entries: List<CacheEntry>, capBytes: Long): List<CacheEntry> {
        var total = entries.sumOf { it.sizeBytes }
        if (total <= capBytes) return emptyList()
        val victims = ArrayList<CacheEntry>()
        for (entry in entries.sortedWith(compareBy({ it.lastAccessMillis }, { it.path }))) {
            if (total <= capBytes) break
            victims += entry
            total -= entry.sizeBytes
        }
        return victims
    }
}

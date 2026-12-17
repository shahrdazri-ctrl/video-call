package com.aether.core.network.retry

import kotlin.random.Random

/**
 * Exponential backoff with decorrelated jitter (AWS Architecture Blog, "Exponential Backoff and Jitter"):
 * `sleep = min(cap, random(base, previous * 3))`. Compared with plain exponential backoff it spreads a crowd of
 * clients reconnecting after an outage across the whole window, avoiding synchronized thundering herds, while still
 * growing roughly exponentially. Phase 066 bounds: 500 ms .. 60 s. Not thread-safe; one instance per retry loop.
 */
class DecorrelatedJitterBackoff(
    private val baseMillis: Long = DEFAULT_BASE_MS,
    private val capMillis: Long = DEFAULT_CAP_MS,
    private val random: Random = Random.Default,
) {
    init {
        require(baseMillis in 1..capMillis)
    }

    private var previous = baseMillis

    var attempts: Int = 0
        private set

    /** Delay before the next attempt. */
    fun next(): Long {
        val upper = minOf(capMillis, previous * GROWTH)
        val sleep = if (upper <= baseMillis) baseMillis else random.nextLong(baseMillis, upper + 1)
        previous = sleep.coerceIn(baseMillis, capMillis)
        attempts++
        return previous
    }

    /** Back to the first-attempt delay (successful connect, or `NetworkCallback.onAvailable`). */
    fun reset() {
        previous = baseMillis
        attempts = 0
    }

    companion object {
        const val DEFAULT_BASE_MS = 500L
        const val DEFAULT_CAP_MS = 60_000L
        private const val GROWTH = 3
    }
}

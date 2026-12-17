package com.aether.core.common.id

import com.aether.core.common.time.Clock
import java.security.SecureRandom
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Monotonic ULID generator: within the same millisecond (or if the wall clock goes backwards)
 * the 80-bit random component is incremented, so IDs from one generator are strictly increasing.
 * This gives the outbox a total order that survives clock skew (Phase 068).
 */
@Singleton
class UlidGenerator @Inject constructor(
    private val clock: Clock,
) {
    private val random = SecureRandom()
    private var lastTimestamp = -1L
    private var randHi = 0L // 16 bits
    private var randLo = 0L // 64 bits

    @Synchronized
    fun next(): Ulid {
        val now = clock.nowMillis()
        if (now > lastTimestamp) {
            lastTimestamp = now
            randHi = (random.nextInt() and 0xFFFF).toLong()
            randLo = random.nextLong()
        } else {
            increment()
        }
        return Ulid.encode(lastTimestamp, randHi, randLo)
    }

    private fun increment() {
        randLo += 1
        if (randLo == 0L) {
            randHi += 1
            if (randHi > 0xFFFF) {
                // Random space exhausted within one millisecond: borrow the next millisecond.
                randHi = 0
                lastTimestamp += 1
            }
        }
    }
}

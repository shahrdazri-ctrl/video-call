package com.aether.core.sync.crdt

import com.aether.core.common.id.Ulid
import com.aether.core.common.time.Clock
import java.security.SecureRandom
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Phase 070 — hybrid logical clock. A timestamp packs 48 bits of physical milliseconds and a 16-bit logical counter
 * (`millis shl 16 or counter`), so it compares as a plain `Long`, never runs backwards when the wall clock does, and
 * moves past every remote timestamp it has seen (causality).
 *
 * Operation ids are ULIDs minted from the clock: the ULID's 48-bit time is the HLC's physical part and its first 16
 * random bits are the HLC counter, so the HLC of any operation is recoverable from its id alone ([of]) — the wire
 * format needs no separate field — and two operations with equal HLC tie-break deterministically on the remaining
 * 64 random bits of the id.
 */
@Singleton
class HybridLogicalClock @Inject constructor(private val clock: Clock) {
    private val random = SecureRandom()
    private var last = 0L

    /** Next local timestamp (strictly greater than every previous one and every observed remote one). */
    @Synchronized
    fun now(): Long {
        val physical = clock.nowMillis().coerceIn(0, MAX_PHYSICAL) shl COUNTER_BITS
        last = if (physical > last) physical else increment(last)
        return last
    }

    /** Merges a remote timestamp so later local events order after it. Returns the updated local time. */
    @Synchronized
    fun observe(remote: Long): Long {
        val physical = clock.nowMillis().coerceIn(0, MAX_PHYSICAL) shl COUNTER_BITS
        val max = maxOf(physical, remote, last)
        last = if (max == physical && physical > last && physical > remote) physical else increment(max)
        return last
    }

    /** A fresh operation id whose embedded HLC is [now]. */
    fun nextOperationId(): Ulid = idFor(now())

    /** Mints a ULID embedding [hlc] (time = physical part, first random 16 bits = counter). */
    fun idFor(hlc: Long): Ulid {
        val bytes = ByteArray(Ulid.BYTES)
        val physical = physicalMillis(hlc)
        for (i in 0 until TIME_BYTES) bytes[i] = (physical shr (Byte.SIZE_BITS * (TIME_BYTES - 1 - i))).toByte()
        val counter = (hlc and COUNTER_MASK).toInt()
        bytes[TIME_BYTES] = (counter shr Byte.SIZE_BITS).toByte()
        bytes[TIME_BYTES + 1] = counter.toByte()
        val tail = ByteArray(Ulid.BYTES - TIME_BYTES - 2).also(random::nextBytes)
        tail.copyInto(bytes, TIME_BYTES + 2)
        return Ulid.fromBytes(bytes)
    }

    private fun increment(value: Long): Long {
        val counter = value and COUNTER_MASK
        // Counter exhausted within one millisecond: borrow the next millisecond.
        return if (counter == COUNTER_MASK) ((value shr COUNTER_BITS) + 1) shl COUNTER_BITS else value + 1
    }

    companion object {
        const val COUNTER_BITS = 16
        const val COUNTER_MASK = (1L shl COUNTER_BITS) - 1
        const val MAX_PHYSICAL = (1L shl 48) - 1
        private const val TIME_BYTES = 6

        /** The HLC embedded in an operation or message id (see class doc). */
        fun of(id: Ulid): Long {
            val bytes = id.toBytes()
            var value = 0L
            for (i in 0 until TIME_BYTES + 2) value = (value shl Byte.SIZE_BITS) or (bytes[i].toLong() and BYTE_MASK)
            return value
        }

        fun physicalMillis(hlc: Long): Long = hlc ushr COUNTER_BITS

        private const val BYTE_MASK = 0xFFL
    }
}

/** Total order for conflicting operations: HLC first, then the full operation id. */
data class OpStamp(val hlc: Long, val id: Ulid) : Comparable<OpStamp> {
    override fun compareTo(other: OpStamp): Int = compareValuesBy(this, other, OpStamp::hlc, OpStamp::id)

    companion object {
        fun of(id: Ulid) = OpStamp(HybridLogicalClock.of(id), id)
    }
}

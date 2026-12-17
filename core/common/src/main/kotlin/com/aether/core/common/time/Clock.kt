package com.aether.core.common.time

import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton

/** Time source abstraction so every time-dependent component is deterministic under test. */
interface Clock {
    /** Wall-clock epoch milliseconds (may jump when the user changes time). */
    fun nowMillis(): Long

    /** Monotonic nanoseconds for measuring intervals (never jumps). */
    fun monotonicNanos(): Long
}

@Singleton
class SystemClock @Inject constructor() : Clock {
    override fun nowMillis(): Long = System.currentTimeMillis()
    override fun monotonicNanos(): Long = System.nanoTime()
}

/** Manually advanced clock for tests and simulations (chaos harness, FSM tests). */
class FakeClock(startMillis: Long = 1_700_000_000_000L) : Clock {
    private val wall = AtomicLong(startMillis)
    private val mono = AtomicLong(0L)

    override fun nowMillis(): Long = wall.get()
    override fun monotonicNanos(): Long = mono.get()

    fun advanceBy(millis: Long) {
        require(millis >= 0) { "time only moves forward" }
        wall.addAndGet(millis)
        mono.addAndGet(millis * 1_000_000L)
    }

    fun setWall(millis: Long) = wall.set(millis)
}

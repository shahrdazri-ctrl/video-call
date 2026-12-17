package com.aether.core.network.testing

import com.aether.core.common.time.Clock
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestCoroutineScheduler

/** [Clock] driven by a coroutine test scheduler's virtual time. */
@OptIn(ExperimentalCoroutinesApi::class)
class SchedulerClock(private val scheduler: TestCoroutineScheduler, private val wallStart: Long = 1_700_000_000_000L) : Clock {
    override fun nowMillis(): Long = wallStart + scheduler.currentTime

    override fun monotonicNanos(): Long = scheduler.currentTime * 1_000_000L
}

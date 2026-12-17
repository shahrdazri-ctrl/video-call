package com.aether.app.debug

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** The main thread did not service a no-op message within [blockedForMs]; its stack is the main thread's stack. */
class MainThreadBlockedError(val blockedForMs: Long, mainStack: Array<StackTraceElement>) :
    Error("main thread unresponsive for at least $blockedForMs ms") {
    init {
        stackTrace = mainStack
    }
}

/**
 * Phase 190 — ANR detection for debug and staging runs. A daemon thread posts a no-op to the main looper every
 * [pollIntervalMs]; if it has not run within [thresholdMs] the main thread is reported as blocked (once per stall)
 * through [onBlocked], with the main thread's stack at that moment. While a debugger is attached nothing is reported.
 */
class AnrWatchdog(
    private val mainThread: Thread,
    private val postToMain: (Runnable) -> Unit,
    private val onBlocked: (MainThreadBlockedError) -> Unit,
    private val thresholdMs: Long = DEFAULT_THRESHOLD_MS,
    private val pollIntervalMs: Long = DEFAULT_POLL_INTERVAL_MS,
    private val debuggerAttached: () -> Boolean = { false },
) {
    @Volatile
    private var worker: Thread? = null

    val isRunning: Boolean get() = worker?.isAlive == true

    @Synchronized
    fun start() {
        if (isRunning) return
        worker = Thread(::loop, THREAD_NAME).apply {
            isDaemon = true
            priority = Thread.MAX_PRIORITY
            start()
        }
    }

    @Synchronized
    fun stop() {
        worker?.interrupt()
        worker = null
    }

    private fun loop() {
        try {
            while (!Thread.currentThread().isInterrupted) {
                val tick = CountDownLatch(1)
                postToMain(Runnable { tick.countDown() })
                if (!tick.await(thresholdMs, TimeUnit.MILLISECONDS)) {
                    if (!debuggerAttached()) onBlocked(MainThreadBlockedError(thresholdMs, mainThread.stackTrace))
                    tick.await()
                }
                Thread.sleep(pollIntervalMs)
            }
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    companion object {
        /** Input-dispatch ANRs fire at 5 s; report well before the system dialog would appear. */
        const val DEFAULT_THRESHOLD_MS = 2_000L
        const val DEFAULT_POLL_INTERVAL_MS = 500L
        const val THREAD_NAME = "aether-anr-watchdog"
    }
}

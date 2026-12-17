package com.aether.app.debug

import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AnrWatchdogTest {
    private lateinit var mainThread: Thread
    private val main = Executors.newSingleThreadExecutor { runnable -> Thread(runnable, "fake-main").also { mainThread = it } }
    private val reports = CopyOnWriteArrayList<MainThreadBlockedError>()
    private var watchdog: AnrWatchdog? = null

    @AfterEach
    fun tearDown() {
        watchdog?.stop()
        main.shutdownNow()
    }

    private fun startWatchdog(debugger: Boolean = false): AnrWatchdog {
        main.submit {}.get()
        return AnrWatchdog(
            mainThread = mainThread,
            postToMain = { main.execute(it) },
            onBlocked = { reports += it },
            thresholdMs = THRESHOLD_MS,
            pollIntervalMs = POLL_MS,
            debuggerAttached = { debugger },
        ).also {
            watchdog = it
            it.start()
        }
    }

    @Test
    fun `a responsive main thread is never reported`() {
        val dog = startWatchdog()
        Thread.sleep(THRESHOLD_MS * 4)
        assertTrue(dog.isRunning)
        assertEquals(0, reports.size)
    }

    @Test
    fun `a stall is reported once with the main thread stack`() {
        startWatchdog()
        val release = CountDownLatch(1)
        main.execute { blockedInAetherCode(release) }
        Thread.sleep(THRESHOLD_MS * 5)
        release.countDown()
        Thread.sleep(THRESHOLD_MS * 3)

        assertEquals(1, reports.size)
        val error = reports.single()
        assertEquals(THRESHOLD_MS, error.blockedForMs)
        assertTrue(error.stackTrace.any { it.methodName == "blockedInAetherCode" }, error.stackTrace.joinToString())
    }

    @Test
    fun `stalls under a debugger are ignored`() {
        startWatchdog(debugger = true)
        val release = CountDownLatch(1)
        main.execute { release.await(THRESHOLD_MS * 4, TimeUnit.MILLISECONDS) }
        Thread.sleep(THRESHOLD_MS * 5)
        release.countDown()
        assertEquals(0, reports.size)
    }

    @Test
    fun `stop ends the watchdog thread`() {
        val dog = startWatchdog()
        dog.stop()
        Thread.sleep(POLL_MS * 3)
        assertTrue(!dog.isRunning)
    }

    private fun blockedInAetherCode(release: CountDownLatch) {
        release.await(THRESHOLD_MS * 20, TimeUnit.MILLISECONDS)
    }

    private companion object {
        const val THRESHOLD_MS = 100L
        const val POLL_MS = 20L
    }
}

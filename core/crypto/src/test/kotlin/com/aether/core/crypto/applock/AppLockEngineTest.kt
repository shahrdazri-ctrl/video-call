package com.aether.core.crypto.applock

import app.cash.turbine.test
import com.aether.core.common.time.FakeClock
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource

class AppLockEngineTest {
    private val clock = FakeClock()

    @Test
    fun `cold start with lock enabled is locked, disabled stays disabled`() {
        assertEquals(AppLockState.Locked, AppLockEngine(clock, AppLockConfig(enabled = true)).state.value)
        val off = AppLockEngine(clock)
        off.onBackgrounded()
        clock.advanceBy(3_600_000)
        off.onForegrounded()
        assertEquals(AppLockState.Disabled, off.state.value)
    }

    @Test
    fun `immediate locks as soon as the app is backgrounded`() = runTest {
        val engine = AppLockEngine(clock, AppLockConfig(enabled = true, timeout = AutoLockTimeout.IMMEDIATE))
        engine.onAuthenticated()
        engine.state.test {
            assertEquals(AppLockState.Unlocked, awaitItem())
            engine.onBackgrounded()
            assertEquals(AppLockState.Locked, awaitItem())
        }
    }

    @ParameterizedTest
    @EnumSource(AutoLockTimeout::class, names = ["ONE_MINUTE", "FIVE_MINUTES", "THIRTY_MINUTES"])
    fun `timed locks trigger exactly at the threshold`(timeout: AutoLockTimeout) {
        val engine = AppLockEngine(clock, AppLockConfig(enabled = true, timeout = timeout))
        engine.onAuthenticated()
        engine.onBackgrounded()
        clock.advanceBy(timeout.millis - 1)
        engine.onForegrounded()
        assertEquals(AppLockState.Unlocked, engine.state.value)
        engine.onBackgrounded()
        clock.advanceBy(timeout.millis)
        engine.onForegrounded()
        assertEquals(AppLockState.Locked, engine.state.value)
    }

    @Test
    fun `wall clock changes cannot extend the unlock window`() {
        val engine = AppLockEngine(clock, AppLockConfig(enabled = true, timeout = AutoLockTimeout.FIVE_MINUTES))
        engine.onAuthenticated()
        engine.onBackgrounded()
        clock.advanceBy(6 * 60_000)
        clock.setWall(0) // user rewinds the system clock
        engine.onForegrounded()
        assertEquals(AppLockState.Locked, engine.state.value)
    }

    @Test
    fun `enabling from settings keeps the session unlocked, disabling clears the lock`() {
        val engine = AppLockEngine(clock)
        engine.configure(AppLockConfig(enabled = true, timeout = AutoLockTimeout.ONE_MINUTE))
        assertEquals(AppLockState.Unlocked, engine.state.value)
        engine.lockNow()
        assertEquals(AppLockState.Locked, engine.state.value)
        engine.configure(AppLockConfig(enabled = false))
        assertEquals(AppLockState.Disabled, engine.state.value)
        engine.onAuthenticated()
        assertEquals(AppLockState.Disabled, engine.state.value)
    }
}

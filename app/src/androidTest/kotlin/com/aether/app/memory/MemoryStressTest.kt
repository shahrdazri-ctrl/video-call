package com.aether.app.memory

import android.content.pm.ActivityInfo
import android.os.Debug
import android.os.SystemClock
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.aether.app.MainActivity
import leakcanary.LeakAssertions
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Phase 185 — memory stress on the real application graph: 20 rotations and 20 activity recreations must leave
 * zero retained objects (LeakCanary heap analysis) and an idle PSS below the 120 MB budget.
 */
@RunWith(AndroidJUnit4::class)
class MemoryStressTest {

    @Test
    fun rotationsAndRecreationsRetainNothing() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            repeat(ROTATIONS) { i ->
                val orientation = if (i % 2 == 0) {
                    ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                } else {
                    ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                }
                scenario.onActivity { it.requestedOrientation = orientation }
                InstrumentationRegistry.getInstrumentation().waitForIdleSync()
            }
            repeat(RECREATIONS) {
                scenario.recreate()
                InstrumentationRegistry.getInstrumentation().waitForIdleSync()
            }
            scenario.moveToState(Lifecycle.State.DESTROYED)
        }
        LeakAssertions.assertNoLeaks()
    }

    @Test
    fun idlePssStaysUnderBudget() {
        ActivityScenario.launch(MainActivity::class.java).use {
            InstrumentationRegistry.getInstrumentation().waitForIdleSync()
            SystemClock.sleep(IDLE_SETTLE_MS)
            Runtime.getRuntime().gc()
            val info = Debug.MemoryInfo().also(Debug::getMemoryInfo)
            val pssMb = info.totalPss / KB_PER_MB
            assertTrue("idle PSS $pssMb MB exceeds $PSS_BUDGET_MB MB", pssMb < PSS_BUDGET_MB)
        }
    }

    private companion object {
        const val ROTATIONS = 20
        const val RECREATIONS = 20
        const val IDLE_SETTLE_MS = 3_000L
        const val KB_PER_MB = 1024
        const val PSS_BUDGET_MB = 120
    }
}

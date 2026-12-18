package com.aether.app.memory

import android.content.pm.ActivityInfo
import android.os.Bundle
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
 * zero retained objects (LeakCanary heap analysis). That check is strict.
 *
 * The spec's 120 MB idle-PSS budget is enforced on the minified, non-debuggable build by
 * `:benchmark` `IdleMemoryBenchmark` (CI benchmark workflow). This debug-build PSS check only reports the breakdown
 * and guards a sanity ceiling: here the process also holds LeakCanary, the un-shrunk debug DEX, the instrumentation
 * and test APK, and (on the CI emulator) SwiftShader graphics buffers, so its PSS is not the shipped footprint
 * (271 MB measured on the CI API 34 emulator, where the budget run is the benchmark build).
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
    fun idlePssStaysUnderDebugCeiling() {
        ActivityScenario.launch(MainActivity::class.java).use {
            InstrumentationRegistry.getInstrumentation().waitForIdleSync()
            SystemClock.sleep(IDLE_SETTLE_MS)
            Runtime.getRuntime().gc()
            val info = Debug.MemoryInfo().also(Debug::getMemoryInfo)
            val breakdown = BREAKDOWN.associate { key -> key.removePrefix("summary.") to info.getMemoryStat(key) }
            val report = "idle PSS ${info.totalPss / KB_PER_MB} MB (debug build), breakdown in KB: $breakdown"
            InstrumentationRegistry.getInstrumentation().sendStatus(0, Bundle().apply { putString("idle-pss", report) })
            val withinCeiling = info.totalPss / KB_PER_MB < DEBUG_PSS_CEILING_MB
            assertTrue("$report exceeds the debug sanity ceiling of $DEBUG_PSS_CEILING_MB MB", withinCeiling)
        }
    }

    private companion object {
        const val ROTATIONS = 20
        const val RECREATIONS = 20
        const val IDLE_SETTLE_MS = 3_000L
        const val KB_PER_MB = 1024

        /** Roughly 1.5x the 271 MB measured in CI: catches regressions of the debug graph, not the 120 MB budget. */
        const val DEBUG_PSS_CEILING_MB = 400
        val BREAKDOWN = listOf(
            "summary.java-heap",
            "summary.native-heap",
            "summary.code",
            "summary.stack",
            "summary.graphics",
            "summary.private-other",
            "summary.system",
        )
    }
}

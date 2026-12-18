package com.aether.benchmark

import android.os.Bundle
import androidx.benchmark.macro.BaselineProfileMode
import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.ExperimentalMetricApi
import androidx.benchmark.macro.MemoryUsageMetric
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/**
 * Phase 185 budget on the build that ships: idle PSS < 120 MB for the minified, non-debuggable benchmarkRelease app
 * (no LeakCanary, no test APK in the process). Each iteration cold-starts to the hydrated Home, lets it settle and
 * reads `dumpsys meminfo` from the shell. The median of the iterations is asserted, so CI fails when it is over
 * budget; the App Summary breakdown of every iteration is written to the test's additional output
 * (`idle-meminfo.txt`) and reported as instrumentation status. `MemoryUsageMetric` adds RSS/heap to the JSON.
 */
@RunWith(JUnit4::class)
class IdleMemoryBenchmark {
    @get:Rule
    val rule = MacrobenchmarkRule()

    @Before
    fun seed() = BenchmarkFixture.prepare()

    @OptIn(ExperimentalMetricApi::class)
    @Test
    fun idlePss() {
        val samples = mutableListOf<MemInfo>()
        rule.measureRepeated(
            packageName = BenchmarkFixture.PACKAGE,
            metrics = listOf(MemoryUsageMetric(MemoryUsageMetric.Mode.Last)),
            compilationMode = CompilationMode.Partial(BaselineProfileMode.UseIfAvailable),
            startupMode = StartupMode.COLD,
            iterations = ITERATIONS,
            setupBlock = { pressHome() },
        ) {
            startActivityAndWait()
            waitForHome()
            Thread.sleep(IDLE_SETTLE_MS)
            samples += MemInfo.parse(device.executeShellCommand("dumpsys meminfo ${BenchmarkFixture.PACKAGE}"))
        }
        report(samples)
        val median = samples.map { it.totalPssKb }.sorted()[samples.size / 2]
        assertTrue(
            "idle PSS median ${median / KB_PER_MB} MB exceeds $PSS_BUDGET_MB MB:\n${samples.joinToString("\n")}",
            median < PSS_BUDGET_MB * KB_PER_MB,
        )
    }

    private fun report(samples: List<MemInfo>) {
        val text = samples.joinToString("\n")
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.sendStatus(0, Bundle().apply { putString("idle-meminfo", text) })
        InstrumentationRegistry.getArguments().getString("additionalTestOutputDir")?.let { dir ->
            File(dir, "idle-meminfo.txt").writeText(text + "\n")
        }
    }

    /** The App Summary of `dumpsys meminfo <package>` (all values in KB). */
    data class MemInfo(val totalPssKb: Int, val breakdownKb: Map<String, Int>) {
        override fun toString(): String =
            "TOTAL PSS ${totalPssKb}KB; " + breakdownKb.entries.joinToString(", ") { "${it.key} ${it.value}KB" }

        companion object {
            private val SUMMARY = Regex("""^\s*(Java Heap|Native Heap|Code|Stack|Graphics|Private Other|System):\s+(\d+)""")
            private val TOTAL = Regex("""TOTAL PSS:\s+(\d+)""")
            private val LEGACY_TOTAL = Regex("""^\s*TOTAL\s+(\d+)""", RegexOption.MULTILINE)

            fun parse(dump: String): MemInfo {
                val total = (TOTAL.find(dump) ?: LEGACY_TOTAL.find(dump))?.groupValues?.get(1)?.toInt()
                checkNotNull(total) { "no TOTAL PSS in dumpsys meminfo output:\n$dump" }
                val breakdown = dump.lineSequence()
                    .mapNotNull { SUMMARY.find(it) }
                    .associate { it.groupValues[1] to it.groupValues[2].toInt() }
                return MemInfo(total, breakdown)
            }
        }
    }

    private companion object {
        const val ITERATIONS = 3
        const val IDLE_SETTLE_MS = 10_000L
        const val KB_PER_MB = 1024
        const val PSS_BUDGET_MB = 120
    }
}

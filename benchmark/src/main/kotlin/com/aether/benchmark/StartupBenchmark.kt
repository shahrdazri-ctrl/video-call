package com.aether.benchmark

import androidx.benchmark.macro.BaselineProfileMode
import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.StartupMode
import androidx.benchmark.macro.StartupTimingMetric
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized

/**
 * Phase 182. Cold, warm and hot start to a hydrated Home (time to full display = the chat list has been read from
 * the SQLCipher database; `HomeRoute` reports it with `ReportDrawnWhen`), each with and without the baseline profile.
 *
 * Spec budget, checked from the JSON output by `scripts/check_benchmark_budgets.py`: cold start with the baseline
 * profile, TTID median < 350 ms and TTFD median < 550 ms on mid-range hardware.
 */
@RunWith(Parameterized::class)
class StartupBenchmark(private val mode: StartupMode, private val compilation: String) {
    @get:Rule
    val rule = MacrobenchmarkRule()

    @Before
    fun seed() = BenchmarkFixture.prepare()

    @Test
    fun startup() = rule.measureRepeated(
        packageName = BenchmarkFixture.PACKAGE,
        metrics = listOf(StartupTimingMetric()),
        compilationMode = compilationMode(compilation),
        startupMode = mode,
        iterations = ITERATIONS,
        setupBlock = { pressHome() },
    ) {
        startActivityAndWait()
        waitForHome()
    }

    companion object {
        const val BASELINE_PROFILE = "BaselineProfile"
        const val NONE = "None"
        private const val ITERATIONS = 10

        /** `Require`: a run that silently measured without the profile would make the budget meaningless. */
        fun compilationMode(label: String): CompilationMode = when (label) {
            BASELINE_PROFILE -> CompilationMode.Partial(BaselineProfileMode.Require)
            else -> CompilationMode.None()
        }

        @JvmStatic
        @Parameterized.Parameters(name = "mode={0},compilation={1}")
        fun parameters(): List<Array<Any>> = StartupMode.entries.flatMap { mode ->
            listOf(BASELINE_PROFILE, NONE).map { arrayOf<Any>(mode, it) }
        }
    }
}

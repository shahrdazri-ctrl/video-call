package com.aether.benchmark

import androidx.benchmark.macro.BaselineProfileMode
import androidx.benchmark.macro.CompilationMode
import androidx.benchmark.macro.FrameTimingMetric
import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.benchmark.macro.junit4.MacrobenchmarkRule
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

/**
 * Phase 183. Frame timing while flinging the chat list (202 chats) and the 10,000-message conversation (text of
 * varying length, ThumbHash image placeholders, voice-note waveforms, reactions). Each iteration opens a fresh
 * process in the setup block, so only the scrolling is measured.
 *
 * Spec budget, checked by `scripts/check_benchmark_budgets.py`: P95 `frameDurationCpuMs` < 8.33 ms (one 120 Hz
 * frame) and zero frozen frames (>= 700 ms).
 */
@RunWith(JUnit4::class)
class ScrollBenchmark {
    @get:Rule
    val rule = MacrobenchmarkRule()

    @Before
    fun seed() = BenchmarkFixture.prepare()

    // StartupMode.COLD kills the process *after* setup, destroying the very list we want to measure.
    private fun MacrobenchmarkScope.launchHome() {
        pressHome()
        killProcess()
        startActivityAndWait()
        waitForHome()
    }

    @Test
    fun chatList() = rule.measureRepeated(
        packageName = BenchmarkFixture.PACKAGE,
        metrics = listOf(FrameTimingMetric()),
        compilationMode = CompilationMode.Partial(BaselineProfileMode.Require),
        iterations = ITERATIONS,
        setupBlock = { launchHome() },
    ) {
        scrollHome()
    }

    @Test
    fun conversation() = rule.measureRepeated(
        packageName = BenchmarkFixture.PACKAGE,
        metrics = listOf(FrameTimingMetric()),
        compilationMode = CompilationMode.Partial(BaselineProfileMode.Require),
        iterations = ITERATIONS,
        setupBlock = {
            launchHome()
            openChat(BenchmarkFixture.SCROLL_CHAT_ID)
        },
    ) {
        scrollConversation(passes = CONVERSATION_FLINGS)
    }

    private companion object {
        const val ITERATIONS = 5
        const val CONVERSATION_FLINGS = 6
    }
}

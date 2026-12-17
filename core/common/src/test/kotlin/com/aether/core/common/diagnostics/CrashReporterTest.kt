package com.aether.core.common.diagnostics

import com.aether.core.common.log.RedactedThrowable
import com.aether.core.common.time.FakeClock
import java.io.File
import java.nio.file.Path
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.io.TempDir

class CrashReporterTest {
    @TempDir
    lateinit var tmp: Path

    private val app = AppInfo(versionName = "1.0.0", versionCode = 1, buildType = "release", sdkInt = 35, abi = "arm64-v8a")
    private val clock = FakeClock(startMillis = 1_700_000_123_456L)
    private var ids = 0

    private fun store(max: Int = CrashReportStore.DEFAULT_MAX_REPORTS) = CrashReportStore(File(tmp.toFile(), "reports"), max)

    private fun reporter(store: CrashReportStore, previous: Thread.UncaughtExceptionHandler? = null) =
        CrashReporter(store, app, clock, previous) { "report-${++ids}" }

    private fun piiCrash(): Throwable {
        val cause = IllegalArgumentException("chat 01HZX3V5Q8K2M7N4P6R9S0T1VW draft \"meet me at 5 on +1 415 555 0100\"")
        return IllegalStateException("send failed for alice@example.com token=abcdef", cause)
    }

    @Test
    fun `reports keep code locations and drop every message string`() {
        val report = CrashReportFactory.create("r1", piiCrash(), "sync-01HZX3V5Q8K2M7N4P6R9S0T1VW", clock.nowMillis(), app)
        val json = CrashReportJson.encode(report)

        listOf("01HZX3V5Q8K2M7N4P6R9S0T1VW", "555", "alice", "meet me", "abcdef", "draft").forEach {
            assertFalse(json.contains(it), "report leaks '$it': $json")
        }
        assertEquals("java.lang.IllegalStateException", report.exception.type)
        assertTrue(report.exception.messageRemoved)
        assertEquals("java.lang.IllegalArgumentException", report.exception.cause?.type)
        assertTrue(report.exception.frames.first().contains("CrashReporterTest.piiCrash"))
        assertEquals("sync-[ID]", report.thread)
        assertEquals(1_700_000_123_456L / 60_000L, report.occurredAtEpochMinute)
        assertEquals(report, CrashReportJson.decode(json))
    }

    @Test
    fun `redacted throwables report their original class and long traces are truncated`() {
        val deep = RuntimeException().apply {
            stackTrace = Array(CrashReportFactory.MAX_FRAMES + 10) { StackTraceElement("com.aether.X", "m$it", "SourceFile", it) }
        }
        val report = CrashReportFactory.create("r2", RedactedThrowable.from(deep), "main", 0, app)
        assertEquals("java.lang.RuntimeException", report.exception.type)
        assertFalse(report.exception.messageRemoved)
        assertEquals(CrashReportFactory.MAX_FRAMES, report.exception.frames.size)
        assertEquals(10, report.exception.omittedFrames)
    }

    @Test
    fun `scrubber masks identifiers paths and numbers left in frames`() {
        val scrubbed = CrashScrubber.scrub(
            "at x(/data/user/0/com.aether.messenger/files/db) id=3f2504e0-4f89-11d3-9a0c-0305e82c3301 n=1234567 \"hi\"",
        )
        assertEquals("at x([PATH]) id=[ID] n=[NUM] \"[STRING]\"", scrubbed)
    }

    @Test
    fun `nothing is stored before opt-in and opting out deletes reports`() {
        val store = store()
        val reporter = reporter(store)

        assertNull(reporter.record("main", piiCrash()))
        assertTrue(store.list().isEmpty())

        store.setOptedIn(true)
        val stored = reporter.record("main", piiCrash())
        val listed = store.list().single()
        assertEquals(stored, listed.report)
        assertEquals(CrashReportJson.encode(listed.report), listed.json)

        store.setOptedIn(false)
        assertFalse(store.isOptedIn())
        assertTrue(store.list().isEmpty())
        assertNull(reporter.record("main", piiCrash()))
    }

    @Test
    fun `store keeps the newest reports up to its limit and deletes by id`() {
        val store = store(max = 3).apply { setOptedIn(true) }
        val reporter = reporter(store)
        repeat(5) {
            clock.advanceBy(60_000L)
            reporter.record("main", piiCrash())
        }
        val ids = store.list().map { it.report.id }
        assertEquals(3, ids.size)
        assertEquals("report-5", ids.first())

        assertTrue(store.delete("report-5"))
        assertEquals(2, store.list().size)
        assertThrows<IllegalArgumentException> { store.delete("../opted-in") }
        store.clear()
        assertTrue(store.list().isEmpty())
        assertTrue(store.isOptedIn())
    }

    @Test
    fun `the previous handler always runs, even when storing fails`() {
        val delegated = mutableListOf<Throwable>()
        val previous = Thread.UncaughtExceptionHandler { _, t -> delegated += t }
        val optedIn = store().apply { setOptedIn(true) }
        val failing = CrashReporter(optedIn, app, clock, previous) { error("id source unavailable") }
        val crash = piiCrash()

        failing.uncaughtException(Thread.currentThread(), crash)
        reporter(optedIn, previous).uncaughtException(Thread.currentThread(), crash)

        assertEquals(2, delegated.size)
        assertSame(crash, delegated.first())
        assertEquals(1, optedIn.list().size)
    }

    @Test
    fun `install chains in front of the existing default handler`() {
        val original = Thread.getDefaultUncaughtExceptionHandler()
        try {
            val reporter = CrashReporter.install(store(), app, clock)
            assertSame(reporter, Thread.getDefaultUncaughtExceptionHandler())
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(original)
        }
    }
}

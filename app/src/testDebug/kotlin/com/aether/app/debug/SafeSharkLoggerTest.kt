package com.aether.app.debug

import android.content.Context
import com.aether.core.common.log.LogSink
import com.aether.core.common.log.SafeLogger
import io.mockk.mockk
import leakcanary.LeakCanary
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import shark.SharkLog

class SafeSharkLoggerTest {
    private val lines = mutableListOf<Pair<SafeLogger.Level, String>>()
    private var previousLevel = SafeLogger.minLevel

    @BeforeEach
    fun setUp() {
        previousLevel = SafeLogger.minLevel
        SafeLogger.minLevel = SafeLogger.Level.VERBOSE
        SafeLogger.install(LogSink { level, _, message, _ -> lines += level to message })
    }

    @AfterEach
    fun tearDown() {
        SafeLogger.uninstallAll()
        SafeLogger.minLevel = previousLevel
        SharkLog.logger = null
    }

    @Test
    fun `install routes shark logging through SafeLogger`() {
        SafeSharkLogger.install()
        assertSame(SafeSharkLogger, SharkLog.logger)

        SharkLog.d { "retained ChatViewModel draft=call me on +1 415 555 0100" }

        assertEquals(1, lines.size)
        assertEquals(SafeLogger.Level.DEBUG, lines.single().first)
        assertFalse(lines.single().second.contains("555"), lines.single().second)
        assertTrue(lines.single().second.contains("[PHONE]"))
    }

    @Test
    fun `heap analysis failures are logged as warnings with redacted messages`() {
        SafeSharkLogger.d(IllegalStateException("token=abc123"), "analysis failed for bearer eyJhbGciOiJIUzI1NiJ9.e30.sig")

        assertEquals(SafeLogger.Level.WARN, lines.single().first)
        assertFalse(lines.single().second.contains("eyJhbGci"))
    }

    @Test
    fun `leak policy dumps on the first retained object`() {
        LeakDiagnosticsInitializer().create(mockk<Context>(relaxed = true))

        assertEquals(1, LeakCanary.config.retainedVisibleThreshold)
        assertSame(SafeSharkLogger, SharkLog.logger)
    }
}

package com.aether.core.common

import com.aether.core.common.log.LogSink
import com.aether.core.common.log.RedactedThrowable
import com.aether.core.common.log.Redactor
import com.aether.core.common.log.SafeLogger
import com.aether.core.common.log.redacted
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SafeLoggerTest {
    private val lines = mutableListOf<String>()
    private val sink = LogSink { _, tag, msg, t -> lines += "$tag|$msg|${t?.toString().orEmpty()}" }

    @AfterEach
    fun tearDown() = SafeLogger.uninstallAll()

    @Test
    fun `phone numbers emails tokens and keys are scrubbed`() {
        val input = "user +1 (415) 555-0142 mail a.b@example.com auth Bearer abc.def-ghi " +
            "key=deadbeefdeadbeefdeadbeefdeadbeefdeadbeef jwt eyJhbGciOi.eyJzdWIi.sig"
        val out = Redactor.redact(input)
        listOf("415", "555-0142", "example.com", "abc.def-ghi", "deadbeef", "eyJhbGciOi").forEach {
            assertFalse(out.contains(it), "leaked '$it' in: $out")
        }
        assertTrue(out.contains("[PHONE]"))
        assertTrue(out.contains("[EMAIL]"))
    }

    @Test
    fun `redacted wrapper never renders its value`() {
        val secret = "hunter2-ratchet-key".redacted()
        assertEquals("[REDACTED]", "$secret")
        assertEquals("hunter2-ratchet-key", secret.reveal())
    }

    @Test
    fun `sinks receive redacted lines and throwables and honour min level`() {
        SafeLogger.install(sink)
        SafeLogger.minLevel = SafeLogger.Level.INFO
        SafeLogger.d("T") { "dropped" }
        SafeLogger.e("Net", IllegalStateException("otp: 123456 for +49 151 23456789")) { "send failed to +49 151 23456789" }
        assertEquals(1, lines.size)
        assertFalse(lines[0].contains("23456789"), lines[0])
        assertFalse(lines[0].contains("123456"), lines[0])
        assertTrue(lines[0].contains("IllegalStateException"))
    }

    @Test
    fun `redacted throwable keeps stack and cause chain`() {
        val root = RuntimeException("token=abc", IllegalArgumentException("pin: 9999"))
        val r = RedactedThrowable.from(root)
        assertEquals(root.stackTrace.size, r.stackTrace.size)
        assertFalse(r.cause.toString().contains("9999"))
    }
}

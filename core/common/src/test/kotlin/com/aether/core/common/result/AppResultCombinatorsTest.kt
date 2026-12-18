package com.aether.core.common.result

import java.io.IOException
import kotlinx.coroutines.CancellationException
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class AppResultCombinatorsTest {
    @Test
    fun `combinators follow the ok and err branches`() {
        val good: AppResult<Int, AppError> = ok(2)
        val bad: AppResult<Int, AppError> = err(AppError.Network.Offline)

        assertTrue(good.isOk)
        assertFalse(good.isErr)
        assertEquals(2, good.getOrNull())
        assertNull(good.errorOrNull())
        assertTrue(bad.isErr)
        assertNull(bad.getOrNull())
        assertEquals(AppError.Network.Offline, bad.errorOrNull())

        assertEquals(ok(4), good.map { it * 2 })
        assertEquals(bad, bad.map { it * 2 })
        assertEquals(ok("2"), good.flatMap { ok(it.toString()) })
        assertEquals(bad, bad.flatMap { ok(it.toString()) })
        assertEquals(good, good.mapError { AppError.Unexpected(it.reason) })
        assertEquals(err(AppError.Unexpected("offline")), bad.mapError { AppError.Unexpected(it.reason) })
        assertEquals(2, good.getOrElse { -1 })
        assertEquals(-1, bad.getOrElse { -1 })

        val seen = mutableListOf<String>()
        good.onOk { seen += "ok $it" }.onErr { seen += "err" }
        bad.onOk { seen += "ok" }.onErr { seen += "err ${it.reason}" }
        assertEquals(listOf("ok 2", "err offline"), seen)
    }

    @Test
    fun `runCatchingApp maps failures but never swallows cancellation`() {
        assertEquals(ok(1), runCatchingApp({ AppError.Storage.Io(it.message.orEmpty()) }) { 1 })
        assertEquals(
            err(AppError.Storage.Io("disk")),
            runCatchingApp<Int, AppError.Storage>({ AppError.Storage.Io(it.message.orEmpty()) }) { throw IOException("disk") },
        )
        assertThrows<CancellationException> {
            runCatchingApp<Int, AppError>({ AppError.Unexpected("x") }) { throw CancellationException("stop") }
        }
    }

    @Test
    fun `every error carries a PII-free reason`() {
        val reasons = mapOf<AppError, String>(
            AppError.Network.Offline to "offline",
            AppError.Network.Timeout(1500) to "timeout after 1500ms",
            AppError.Network.Http(503) to "http 503",
            AppError.Network.Transport("reset") to "reset",
            AppError.Network.CircuitOpen to "circuit breaker open",
            AppError.Crypto.InvalidSignature to "invalid signature",
            AppError.Crypto.DecryptionFailed to "decryption failed",
            AppError.Crypto.UntrustedIdentity to "untrusted identity",
            AppError.Crypto.NoSession to "no session",
            AppError.Crypto.DuplicateMessage(7) to "duplicate message #7",
            AppError.Crypto.KeyStore("invalidated") to "invalidated",
            AppError.Storage.DiskFull to "disk full",
            AppError.Storage.Corrupted to "corrupted",
            AppError.Storage.NotFound("chat") to "chat not found",
            AppError.Storage.Io("eio") to "eio",
            AppError.Validation.Invalid("name", "too short") to "too short",
            AppError.Validation.TooLarge(10) to "exceeds 10",
            AppError.Validation.PermissionDenied to "permission denied",
            AppError.Unexpected("boom") to "boom",
        )
        reasons.forEach { (error, reason) -> assertEquals(reason, error.reason, error.toString()) }
        assertEquals("name", AppError.Validation.Invalid("name", "x").field)
    }
}

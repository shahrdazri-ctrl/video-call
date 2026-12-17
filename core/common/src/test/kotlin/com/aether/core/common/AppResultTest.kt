package com.aether.core.common

import com.aether.core.common.result.AppError
import com.aether.core.common.result.AppResult
import com.aether.core.common.result.err
import com.aether.core.common.result.flatMap
import com.aether.core.common.result.getOrElse
import com.aether.core.common.result.map
import com.aether.core.common.result.mapError
import com.aether.core.common.result.ok
import com.aether.core.common.result.runCatchingApp
import kotlinx.coroutines.CancellationException
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class AppResultTest {
    @Test
    fun `map and flatMap chain over ok and short-circuit on err`() {
        val r: AppResult<Int, AppError> = ok(2)
        assertEquals(6, r.map { it * 3 }.getOrNull())
        val failed: AppResult<Int, AppError> = r.flatMap { err(AppError.Network.Offline) }
        assertEquals(AppError.Network.Offline, failed.map { it + 1 }.errorOrNull())
        assertEquals(-1, failed.getOrElse { -1 })
    }

    @Test
    fun `mapError converts error type`() {
        val r: AppResult<Int, AppError.Network> = err(AppError.Network.Http(503))
        val mapped = r.mapError { AppError.Unexpected(it.reason) }
        assertEquals("http 503", mapped.errorOrNull()?.reason)
    }

    @Test
    fun `runCatchingApp maps exceptions but rethrows cancellation`() {
        val r = runCatchingApp({ AppError.Storage.Io(it.javaClass.simpleName) }) { error("boom") }
        assertTrue(r.isErr)
        assertThrows<CancellationException> {
            runCatchingApp({ AppError.Unexpected("x") }) { throw CancellationException("cancel") }
        }
    }

    @Test
    fun `constant time equals and wipe`() {
        val a = byteArrayOf(1, 2, 3)
        assertTrue(ConstantTime.equals(a, byteArrayOf(1, 2, 3)))
        assertTrue(!ConstantTime.equals(a, byteArrayOf(1, 2, 4)))
        assertTrue(!ConstantTime.equals(a, byteArrayOf(1, 2)))
        a.wipe()
        assertTrue(a.all { it == 0.toByte() })
        assertEquals("0aff", byteArrayOf(10, -1).toHex())
        assertEquals(listOf<Byte>(10, -1), "0aff".hexToBytes().toList())
    }
}

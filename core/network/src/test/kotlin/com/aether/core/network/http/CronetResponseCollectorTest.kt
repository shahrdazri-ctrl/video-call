package com.aether.core.network.http

import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import java.io.IOException
import java.nio.ByteBuffer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.chromium.net.UrlRequest
import org.chromium.net.UrlResponseInfo
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class CronetResponseCollectorTest {
    private val info = mockk<UrlResponseInfo> {
        every { httpStatusCode } returns 200
        every { negotiatedProtocol } returns "h3"
        every { allHeaders } returns mapOf("Content-Type" to listOf("application/json"))
    }
    private val request = mockk<UrlRequest>(relaxed = true)

    private suspend fun collect(maxBytes: Int, drive: (CronetResponseCollector) -> Unit): HttpResponse {
        val ready = CompletableDeferred<CronetResponseCollector>()
        return kotlinx.coroutines.coroutineScope {
            val result = async { suspendCancellableCoroutine { cont -> ready.complete(CronetResponseCollector(cont, maxBytes)) } }
            yield()
            drive(ready.await())
            result.await()
        }
    }

    private fun chunk(bytes: ByteArray): ByteBuffer = ByteBuffer.allocate(64).put(bytes)

    @Test
    fun `buffers chunks and maps headers and protocol`() = runTest {
        val response = collect(100) { c ->
            c.onResponseStarted(request, info)
            c.onReadCompleted(request, info, chunk("{\"a\"".toByteArray()))
            c.onReadCompleted(request, info, chunk(":1}".toByteArray()))
            c.onSucceeded(request, info)
        }
        assertEquals(200, response.code)
        assertEquals("h3", response.protocol)
        assertEquals(HttpEngineKind.CRONET, response.engine)
        assertEquals("application/json", response.header("Content-Type"))
        assertArrayEquals("{\"a\":1}".toByteArray(), response.body)
        verify(exactly = 3) { request.read(any()) }
    }

    @Test
    fun `size limit and redirects cancel the request`() = runTest {
        assertThrows<ResponseTooLargeException> {
            collect(4) { c ->
                c.onResponseStarted(request, info)
                c.onReadCompleted(request, info, chunk(ByteArray(5)))
            }
        }
        assertThrows<IOException> { collect(4) { c -> c.onRedirectReceived(request, info, "https://evil.example/") } }
        verify(exactly = 2) { request.cancel() }
    }
}

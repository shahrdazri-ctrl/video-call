package com.aether.core.sync.history

import com.aether.core.network.http.AetherHttpClient
import com.aether.core.network.http.AuthenticatedHttp
import com.aether.core.network.http.HttpEngineKind
import com.aether.core.network.http.HttpRequest
import com.aether.core.network.http.HttpResponse
import com.aether.core.network.http.NetworkConfig
import com.aether.core.network.http.TrafficCategory
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class HttpHistoryRelayTest {
    private val stored = mutableMapOf<String, ByteArray>()
    private val requests = mutableListOf<HttpRequest>()
    private val http = object : AetherHttpClient {
        override val engine = HttpEngineKind.OKHTTP

        override suspend fun execute(request: HttpRequest): HttpResponse {
            requests += request
            val path = request.url.removePrefix("https://api.aether.test/")
            val (code, body) = when (request.method) {
                "PUT" -> 204 to ByteArray(0).also { stored[path] = request.body!! }
                "GET" -> stored[path]?.let { 200 to it } ?: (404 to ByteArray(0))
                else -> 204 to ByteArray(0).also { stored.keys.removeAll { it.startsWith(path) } }
            }
            return HttpResponse(code, emptyMap(), body, "h2", HttpEngineKind.OKHTTP)
        }
    }
    private val config = NetworkConfig(apiBaseUrl = "https://api.aether.test")
    private val relay = HttpHistoryRelay(AuthenticatedHttp({ http }, config) { "tok" })
    private val transfer = byteArrayOf(-1, -2, 3)

    @Test
    fun `chunks and the manifest round trip under the transfer path`() = runTest {
        relay.put(transfer, 0, byteArrayOf(1, 2))
        relay.put(transfer, HistoryCodec.MANIFEST, byteArrayOf(9))
        assertArrayEquals(byteArrayOf(1, 2), relay.get(transfer, 0))
        assertArrayEquals(byteArrayOf(9), relay.get(transfer, HistoryCodec.MANIFEST))
        assertNull(relay.get(transfer, 1))

        assertEquals("https://api.aether.test/v1/history/__4D/0", requests[0].url)
        assertEquals("https://api.aether.test/v1/history/__4D/manifest", requests[1].url)
        assertEquals("application/octet-stream", requests[0].contentType)
        assertTrue(requests.all { it.category == TrafficCategory.SYNC && it.headers["Authorization"] == "Bearer tok" })
        assertEquals((1 shl 20) + 1L, requests[2].maxResponseBytes.toLong())

        relay.delete(transfer)
        assertEquals("DELETE", requests.last().method)
        assertEquals("https://api.aether.test/v1/history/__4D", requests.last().url)
        assertNull(relay.get(transfer, 0))
    }
}

package com.aether.core.sync.discovery

import com.aether.core.network.http.AetherHttpClient
import com.aether.core.network.http.AuthenticatedHttp
import com.aether.core.network.http.HttpEngineKind
import com.aether.core.network.http.HttpRequest
import com.aether.core.network.http.HttpResponse
import com.aether.core.network.http.NetworkConfig
import java.io.IOException
import java.util.Base64
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class HttpDiscoveryApiTest {
    private val requests = mutableListOf<HttpRequest>()
    private var reply = ""

    private val api = run {
        val http = object : AetherHttpClient {
            override val engine = HttpEngineKind.OKHTTP
            override suspend fun execute(request: HttpRequest): HttpResponse {
                requests += request
                return HttpResponse(200, emptyMap(), reply.toByteArray(), "h2", HttpEngineKind.OKHTTP)
            }
        }
        val config = NetworkConfig(apiBaseUrl = "https://api.aether.test")
        HttpDiscoveryApi(AuthenticatedHttp({ http }, config) { "tok" })
    }

    private fun b64(bytes: ByteArray) = Base64.getEncoder().encodeToString(bytes)

    @Test
    fun `sends buckets and points and decodes evaluations and entries`() = runTest {
        reply = """{"evaluated":["${b64(ByteArray(32) { 1 })}"],"entries":[{"b":7,"t":"${b64(ByteArray(32) { 2 })}","u":"01HX"}]}"""
        val result = api.discover(listOf(DiscoveryQuery(7, ByteArray(33) { 3 })))
        val request = requests.single()
        assertEquals("POST", request.method)
        assertTrue(request.url.endsWith("/v1/discovery"))
        assertEquals("""{"items":[{"b":7,"p":"${b64(ByteArray(33) { 3 })}"}]}""", request.body?.decodeToString())
        assertArrayEquals(ByteArray(32) { 1 }, result.evaluated.single())
        assertEquals("01HX", result.entries.single().userId)
        assertEquals(7, result.entries.single().bucket)
    }

    @Test
    fun `a reply that does not answer every query is rejected`() = runTest {
        reply = """{"evaluated":[],"entries":[]}"""
        assertThrows<IOException> { api.discover(listOf(DiscoveryQuery(1, ByteArray(33)))) }
        reply = "not json"
        assertThrows<IOException> { api.discover(listOf(DiscoveryQuery(1, ByteArray(33)))) }
    }
}

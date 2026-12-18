package com.aether.core.network.http

import java.net.InetAddress
import java.util.concurrent.Executor
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/** [AuthenticatedHttp] and [HttpRttProbe] against a real OkHttp stack talking to MockWebServer. */
class AuthenticatedHttpTest {
    private val serverCert = HeldCertificate.Builder().addSubjectAlternativeName("localhost").build()
    private val loopback = InetAddress.getByName("127.0.0.1")
    private val server = MockWebServer()
    private lateinit var config: NetworkConfig
    private lateinit var stack: AetherHttpStack
    private val forced = mutableListOf<Boolean>()

    @BeforeEach
    fun setUp() {
        server.useHttps(HandshakeCertificates.Builder().heldCertificate(serverCert).build().sslSocketFactory())
        server.start(loopback, 0)
        config = NetworkConfig(apiBaseUrl = server.url("/").toString())
        val trust = HandshakeCertificates.Builder().addTrustedCertificate(serverCert.certificate).build()
        val ok = OkHttpClient.Builder()
            .sslSocketFactory(trust.sslSocketFactory(), trust.trustManager)
            .dns { listOf(loopback) }
            .build()
        stack = AetherHttpStack({ null }, ok, Executor { it.run() })
    }

    @AfterEach
    fun tearDown() = server.close()

    private fun http() = AuthenticatedHttp({ stack.client() }, config) { force ->
        forced += force
        if (force) "fresh" else "stale"
    }

    @Test
    fun `a 401 refreshes the token once and replays the request`() = runTest {
        server.enqueue(MockResponse.Builder().code(401).build())
        server.enqueue(MockResponse.Builder().code(200).body("ok").build())
        val request = HttpRequest("POST", config.url("v1/things"), body = "{}".toByteArray(), contentType = AuthenticatedHttp.JSON)
        val response = http().execute(request)
        assertArrayEquals("ok".toByteArray(), response.body)
        assertEquals(listOf(false, true), forced)
        assertEquals("Bearer stale", server.takeRequest().headers["Authorization"])
        val replay = server.takeRequest()
        assertEquals("Bearer fresh", replay.headers["Authorization"])
        assertEquals("POST", replay.method)
        assertEquals("/v1/things", replay.url.encodedPath)
    }

    @Test
    fun `errors carry the backend code and retry-after`() = runTest {
        server.enqueue(MockResponse.Builder().code(429).addHeader("Retry-After", "3").body("""{"code":"rate_limited"}""").build())
        val error = assertThrows<ApiException> { http().execute(HttpRequest.get(config.url("v1/x"))) }
        assertEquals(429, error.status)
        assertEquals("rate_limited", error.errorCode)
        assertEquals(3_000L, error.retryAfterMillis)
        assertTrue(error.retryable)

        server.enqueue(MockResponse.Builder().code(400).body("<html/>").build())
        val bad = assertThrows<ApiException> { http().execute(HttpRequest.get(config.url("v1/x"))) }
        assertNull(bad.errorCode)
        assertFalse(bad.retryable)
        assertTrue(ApiException(503, null).retryable)
        assertTrue(ApiException(408, null).retryable)
    }

    @Test
    fun `executeOrNull maps only 404 to null`() = runTest {
        server.enqueue(MockResponse.Builder().code(404).body("""{"code":"not_found"}""").build())
        assertNull(http().executeOrNull(HttpRequest.get(config.url("v1/missing"))))
        server.enqueue(MockResponse.Builder().code(200).body("here").build())
        assertArrayEquals("here".toByteArray(), http().executeOrNull(HttpRequest.get(config.url("v1/here")))!!.body)
        server.enqueue(MockResponse.Builder().code(500).build())
        assertEquals(500, assertThrows<ApiException> { http().executeOrNull(HttpRequest.get(config.url("v1/x"))) }.status)
    }

    @Test
    fun `the RTT probe hits healthz without caching`() = runTest {
        val probe = HttpRttProbe(stack, config)
        server.enqueue(MockResponse.Builder().code(200).build())
        server.enqueue(MockResponse.Builder().code(503).build())
        assertTrue(probe.probe())
        assertFalse(probe.probe())
        val request = server.takeRequest()
        assertEquals("/healthz", request.url.encodedPath)
        assertEquals("no-store", request.headers["Cache-Control"])
        assertEquals(HttpEngineKind.OKHTTP, stack.client().engine)
        assertNull(stack.cronetEngine())
    }
}

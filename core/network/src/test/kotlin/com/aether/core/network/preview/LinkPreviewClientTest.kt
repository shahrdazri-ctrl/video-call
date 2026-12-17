package com.aether.core.network.preview

import com.aether.core.network.http.AuthenticatedHttp
import com.aether.core.network.http.NetworkConfig
import com.aether.core.network.http.OkHttpAetherClient
import com.aether.core.network.nqe.NetworkProfile
import java.util.Base64
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class LinkPreviewClientTest {
    private val cert = HeldCertificate.Builder().addSubjectAlternativeName("localhost").build()
    private val server = MockWebServer().apply {
        useHttps(HandshakeCertificates.Builder().heldCertificate(cert).build().sslSocketFactory())
        start()
    }
    private val trust = HandshakeCertificates.Builder().addTrustedCertificate(cert.certificate).build()
    private val okHttp = OkHttpClient.Builder().sslSocketFactory(trust.sslSocketFactory(), trust.trustManager).build()
    private val profile = MutableStateFlow(NetworkProfile.STANDARD_4G)
    private val client = LinkPreviewClient(
        AuthenticatedHttp({ OkHttpAetherClient(okHttp) }, NetworkConfig(server.url("/").toString()), { "token" }),
        profile,
    )
    private val hash = ByteArray(24) { it.toByte() }

    @AfterEach
    fun tearDown() = server.close()

    private fun enqueuePreview() = server.enqueue(
        MockResponse.Builder().addHeader("Content-Type", "application/json").body(
            """{"url":"https://example.com/a","title":"Title","description":"Desc","site_name":"Example",""" +
                """"thumb_hash":"${Base64.getEncoder().encodeToString(hash)}","image_width":320,"image_height":160}""",
        ).build(),
    )

    @Test
    fun `fetches through the proxy and caches per URL`() = runTest {
        enqueuePreview()
        val result = client.preview("https://example.com/a#section") as LinkPreviewResult.Loaded
        val request = server.takeRequest()
        assertEquals("/v1/preview", request.url.encodedPath)
        assertEquals("https://example.com/a", request.url.queryParameter("url"))
        assertEquals("Bearer token", request.headers["Authorization"])
        with(result.preview) {
            assertEquals("Title", title)
            assertEquals("Example", siteName)
            assertArrayEquals(hash, thumbHash)
            assertEquals(320, imageWidth)
            val wire = toWire()
            assertEquals("https://example.com/a", wire.url)
            assertEquals(24, wire.thumbHash.size())
        }
        profile.value = NetworkProfile.OFFLINE
        assertTrue(client.preview("https://example.com/a") is LinkPreviewResult.Loaded, "cached previews survive going offline")
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `survival 2G waits for a tap and offline never fetches`() = runTest {
        profile.value = NetworkProfile.SURVIVAL_2G
        assertEquals(LinkPreviewResult.TapToLoad, client.preview("https://example.com/b"))
        assertEquals(0, server.requestCount)
        enqueuePreview()
        assertTrue(client.preview("https://example.com/b", userInitiated = true) is LinkPreviewResult.Loaded)
        profile.value = NetworkProfile.OFFLINE
        assertEquals(
            LinkPreviewResult.Unavailable(LinkPreviewResult.Reason.OFFLINE),
            client.preview("https://example.com/c", userInitiated = true),
        )
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `server errors and bad links map to reasons`() = runTest {
        server.enqueue(MockResponse.Builder().code(422).body("""{"code":"BLOCKED_DESTINATION","message":"x"}""").build())
        assertEquals(LinkPreviewResult.Unavailable(LinkPreviewResult.Reason.BLOCKED), client.preview("http://10.0.0.1/"))
        assertEquals(LinkPreviewResult.Unavailable(LinkPreviewResult.Reason.INVALID_URL), client.preview("javascript:alert(1)"))
        assertEquals(LinkPreviewResult.Unavailable(LinkPreviewResult.Reason.INVALID_URL), client.preview("https://u:p@example.com/"))
        server.enqueue(MockResponse.Builder().body("x".repeat(LinkPreviewClient.MAX_RESPONSE + 10)).build())
        assertEquals(LinkPreviewResult.Unavailable(LinkPreviewResult.Reason.UPSTREAM), client.preview("https://example.com/big"))
        assertNull(LinkPreviewClient.normalize("ftp://example.com"))
    }
}

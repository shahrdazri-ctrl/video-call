package com.aether.core.sync.prekey

import com.aether.core.common.id.Ulid
import com.aether.core.crypto.identity.IdentityKey
import com.aether.core.crypto.prekey.KyberPreKeyPublic
import com.aether.core.crypto.prekey.OneTimePreKeyPublic
import com.aether.core.crypto.prekey.PreKeyUpload
import com.aether.core.crypto.prekey.SignedPreKeyPublic
import com.aether.core.network.http.AetherHttpClient
import com.aether.core.network.http.ApiException
import com.aether.core.network.http.AuthenticatedHttp
import com.aether.core.network.http.HttpEngineKind
import com.aether.core.network.http.HttpRequest
import com.aether.core.network.http.HttpResponse
import com.aether.core.network.http.NetworkConfig
import com.aether.core.proto.wire.PreKeyUpload as WireUpload
import com.aether.core.proto.wire.preKeyBundle
import com.aether.core.proto.wire.preKeyBundles
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class HttpPreKeyServerApiTest {
    private class FakeHttp(private val reply: (HttpRequest) -> HttpResponse) : AetherHttpClient {
        val requests = mutableListOf<HttpRequest>()
        override val engine = HttpEngineKind.OKHTTP

        override suspend fun execute(request: HttpRequest): HttpResponse {
            requests += request
            return reply(request)
        }
    }

    private fun response(code: Int, body: ByteArray = ByteArray(0)) = HttpResponse(code, emptyMap(), body, "h2", HttpEngineKind.OKHTTP)

    private fun api(http: FakeHttp, tokens: MutableList<Boolean> = mutableListOf()): HttpPreKeyServerApi {
        val config = NetworkConfig(apiBaseUrl = "https://api.aether.test")
        return HttpPreKeyServerApi(AuthenticatedHttp({ http }, config) { force -> tokens += force; "tok" })
    }

    private val identity = IdentityKey(ByteArray(32) { 1 }, ByteArray(32) { 2 })

    @Test
    fun `uploads are chunked to the server limit and carry the Ed25519 identity`() = runTest {
        val http = FakeHttp { response(204) }
        val upload = PreKeyUpload(
            identityKey = identity,
            signedPreKey = SignedPreKeyPublic(7, ByteArray(32), ByteArray(64), 1L),
            oneTimePreKeys = List(450) { OneTimePreKeyPublic(it, ByteArray(32)) },
            kyberPreKeys = List(10) { KyberPreKeyPublic(it, ByteArray(1184), ByteArray(64)) },
            lastResortKyberPreKey = KyberPreKeyPublic(999, ByteArray(1184), ByteArray(64)),
        )
        val api = api(http)
        api.uploadPreKeys(upload)

        val bodies = http.requests.map { WireUpload.parseFrom(it.body) }
        assertEquals(listOf(200, 200, 50), bodies.map { it.oneTimePrekeysCount })
        assertEquals(listOf(10, 0, 0), bodies.map { it.pqPrekeysCount })
        assertTrue(bodies[0].hasSignedPrekey() && bodies[0].hasLastResortPqPrekey())
        assertTrue(bodies.drop(1).none { it.hasSignedPrekey() })
        bodies.forEach { assertArrayEquals(identity.signingKey, it.identityKey.toByteArray()) }
        assertTrue(http.requests.all { it.method == "PUT" && it.headers["Authorization"] == "Bearer tok" })
    }

    @Test
    fun `status reads counts and remembers the uploaded signed prekey`() = runTest {
        val http = FakeHttp { req ->
            if (req.method == "GET") response(200, """{"one_time":3,"pq":1}""".toByteArray()) else response(204)
        }
        val api = api(http)
        assertNull(api.getPreKeyStatus().signedPreKeyId)
        api.uploadPreKeys(PreKeyUpload(identity, SignedPreKeyPublic(5, ByteArray(32), ByteArray(64), 1), emptyList(), emptyList(), null))
        val status = api.getPreKeyStatus()
        assertEquals(3, status.oneTimePreKeyCount)
        assertEquals(1, status.kyberOneTimePreKeyCount)
        assertEquals(5, status.signedPreKeyId)
    }

    @Test
    fun `401 refreshes the token once, 404 bundle fetch is empty, other errors are typed`() = runTest {
        val user = Ulid.parse("01HZZZZZZZZZZZZZZZZZZZZZZB")
        var calls = 0
        val http = FakeHttp { req ->
            calls++
            when {
                calls == 1 -> response(401)
                req.url.endsWith("/*") -> response(200, preKeyBundles { bundles += preKeyBundle { deviceId = 1 } }.toByteArray())
                req.url.endsWith("/2") -> response(404, """{"code":"not_found"}""".toByteArray())
                else -> response(429, """{"code":"rate_limited"}""".toByteArray())
            }
        }
        val tokens = mutableListOf<Boolean>()
        val api = api(http, tokens)
        assertEquals(1, api.fetchBundles(user).single().deviceId)
        assertEquals(listOf(false, true), tokens)
        assertTrue(api.fetchBundles(user, 2).isEmpty())
        val error = assertThrows<ApiException> { api.fetchBundles(user, 3) }
        assertEquals("rate_limited", error.errorCode)
        assertTrue(error.retryable)
        assertTrue(http.requests.first().url.startsWith("https://api.aether.test/v1/keys/$user"))
    }
}

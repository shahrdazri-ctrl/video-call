package com.aether.core.sync.account

import com.aether.core.network.http.AetherHttpClient
import com.aether.core.network.http.ApiException
import com.aether.core.network.http.AuthenticatedHttp
import com.aether.core.network.http.HttpEngineKind
import com.aether.core.network.http.HttpRequest
import com.aether.core.network.http.HttpResponse
import com.aether.core.network.http.NetworkConfig
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class UsernameApiTest {
    private class FakeHttp(private val reply: (HttpRequest) -> HttpResponse) : AetherHttpClient {
        val requests = mutableListOf<HttpRequest>()
        override val engine = HttpEngineKind.OKHTTP

        override suspend fun execute(request: HttpRequest): HttpResponse {
            requests += request
            return reply(request)
        }
    }

    private fun response(code: Int, body: String = "") = HttpResponse(code, emptyMap(), body.toByteArray(), "h2", HttpEngineKind.OKHTTP)

    private fun api(http: FakeHttp): HttpAccountApi {
        val config = NetworkConfig(apiBaseUrl = "https://api.aether.test")
        return HttpAccountApi({ http }, config, AuthenticatedHttp({ http }, config) { "tok" })
    }

    @Test
    fun `claim sends the handle and returns the server's normalized form`() = runTest {
        val http = FakeHttp { response(200, """{"username":"ada_l"}""") }
        assertEquals("ada_l", api(http).claimUsername("Ada_L"))
        val request = http.requests.single()
        assertEquals("PUT", request.method)
        assertTrue(request.url.endsWith("/v1/account/username"))
        assertEquals("""{"username":"Ada_L"}""", request.body?.decodeToString())
        assertEquals("Bearer tok", request.headers["Authorization"])
    }

    @Test
    fun `a taken handle surfaces as 409 username_taken`() = runTest {
        val http = FakeHttp { response(409, """{"code":"username_taken"}""") }
        val error = assertThrows<ApiException> { api(http).claimUsername("ada") }
        assertEquals(409, error.status)
        assertEquals("username_taken", error.errorCode)
    }

    @Test
    fun `lookup returns the owner id and maps 404 to unclaimed`() = runTest {
        val http = FakeHttp { req ->
            if (req.url.endsWith("/ada")) {
                response(200, """{"user_id":"01HX","username":"ada"}""")
            } else {
                response(404, """{"code":"not_found"}""")
            }
        }
        val api = api(http)
        assertEquals("01HX", api.lookupUsername("ada"))
        assertNull(api.lookupUsername("nobody"))
        assertTrue(http.requests.all { it.method == "GET" && "/v1/usernames/" in it.url })
    }

    @Test
    fun `release deletes the claim`() = runTest {
        val http = FakeHttp { response(204) }
        api(http).releaseUsername()
        assertEquals("DELETE", http.requests.single().method)
    }
}

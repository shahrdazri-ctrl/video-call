package com.aether.core.sync.account

import com.aether.core.network.http.AetherHttpClient
import com.aether.core.network.http.ApiException
import com.aether.core.network.http.AuthenticatedHttp
import com.aether.core.network.http.HttpEngineKind
import com.aether.core.network.http.HttpRequest
import com.aether.core.network.http.HttpResponse
import com.aether.core.network.http.NetworkConfig
import java.io.IOException
import java.util.Base64
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class HttpAccountApiTest {
    private class FakeHttp(private val reply: (HttpRequest) -> HttpResponse) : AetherHttpClient {
        val requests = mutableListOf<HttpRequest>()
        override val engine = HttpEngineKind.OKHTTP

        override suspend fun execute(request: HttpRequest): HttpResponse {
            requests += request
            return reply(request)
        }
    }

    private fun response(code: Int, body: String = "", headers: Map<String, List<String>> = emptyMap()) =
        HttpResponse(code, headers, body.toByteArray(), "h2", HttpEngineKind.OKHTTP)

    private fun api(http: FakeHttp): HttpAccountApi {
        val config = NetworkConfig(apiBaseUrl = "https://api.aether.test")
        return HttpAccountApi({ http }, config, AuthenticatedHttp({ http }, config) { "tok" })
    }

    private fun HttpRequest.json(): JsonObject = Json.parseToJsonElement(body!!.decodeToString()).jsonObject

    private fun JsonObject.str(key: String) = getValue(key).jsonPrimitive.content

    private fun b64(bytes: ByteArray) = Base64.getEncoder().encodeToString(bytes)

    private val registration = DeviceRegistrationRequest(
        identityKey = byteArrayOf(1, 2),
        identityAgreementKey = byteArrayOf(3, 4),
        identityAgreementSignature = byteArrayOf(5, 6),
        authKey = byteArrayOf(7, 8),
        registrationId = 4242,
    )

    private fun assertRegistrationFields(body: JsonObject) {
        assertEquals(b64(byteArrayOf(1, 2)), body.str("identity_key"))
        assertEquals(b64(byteArrayOf(3, 4)), body.str("identity_agreement_key"))
        assertEquals(b64(byteArrayOf(5, 6)), body.str("identity_agreement_signature"))
        assertEquals(b64(byteArrayOf(7, 8)), body.str("auth_key"))
        assertEquals(4242, body.getValue("registration_id").jsonPrimitive.int)
    }

    @Test
    fun `startPhone posts the number anonymously and returns the session`() = runTest {
        val http = FakeHttp { response(200, """{"session_id":"s1","expires_in":300,"extra":1}""") }
        val verification = api(http).startPhone("+15550001111")
        assertEquals("s1", verification.sessionId)
        assertEquals(300, verification.expiresInSeconds)
        assertEquals("+15550001111", verification.phoneE164)
        val request = http.requests.single()
        assertEquals("POST", request.method)
        assertEquals("https://api.aether.test/v1/auth/phone/start", request.url)
        assertEquals("+15550001111", request.json().str("phone"))
        assertNull(request.headers["Authorization"])
        assertEquals(AuthenticatedHttp.JSON, request.contentType)
    }

    @Test
    fun `anonymous failures carry the error code and retry-after in millis`() = runTest {
        val http = FakeHttp { response(429, """{"code":"rate_limited"}""", mapOf("retry-after" to listOf("7"))) }
        val error = assertThrows<ApiException> { api(http).startPhone("+1555") }
        assertEquals(429, error.status)
        assertEquals("rate_limited", error.errorCode)
        assertEquals(7_000L, error.retryAfterMillis)
        assertTrue(error.retryable)
    }

    @Test
    fun `anonymous failures with a non-json body have no error code`() = runTest {
        val http = FakeHttp { response(500, "<html>oops</html>") }
        val error = assertThrows<ApiException> { api(http).startPasskeyLogin() }
        assertEquals(500, error.status)
        assertNull(error.errorCode)
        assertNull(error.retryAfterMillis)
    }

    @Test
    fun `malformed success bodies become IOException`() = runTest {
        val http = FakeHttp { response(200, "not json") }
        val error = assertThrows<IOException> { api(http).startPhone("+1555") }
        assertEquals("malformed account API response", error.message)
        val missing = FakeHttp { response(200, """{"expires_in":3}""") }
        assertThrows<IOException> { api(missing).startPhone("+1555") }
    }

    @Test
    fun `verifyPhone sends the key material and the registration lock`() = runTest {
        val http = FakeHttp { response(200, """{"user_id":"01HUSER","device_id":1}""") }
        val device = api(http).verifyPhone("s1", "123456", registration, registrationLock = byteArrayOf(9, 9, 9))
        assertEquals(RegisteredDevice("01HUSER", 1), device)
        val request = http.requests.single()
        assertEquals("https://api.aether.test/v1/auth/phone/verify", request.url)
        val body = request.json()
        assertEquals("s1", body.str("session_id"))
        assertEquals("123456", body.str("code"))
        assertEquals(b64(byteArrayOf(9, 9, 9)), body.str("registration_lock"))
        assertRegistrationFields(body)
    }

    @Test
    fun `verifyPhone omits the lock when none is given and maps 423`() = runTest {
        var code = 200
        val http =
            FakeHttp {
                if (code == 200) {
                    response(200, """{"user_id":"u","device_id":2}""")
                } else {
                    response(code, """{"code":"registration_locked"}""")
                }
            }
        api(http).verifyPhone("s1", "1", registration)
        assertFalse("registration_lock" in http.requests.single().json())
        code = 423
        val error = assertThrows<ApiException> { api(http).verifyPhone("s1", "1", registration) }
        assertEquals(423, error.status)
        assertEquals("registration_locked", error.errorCode)
        assertFalse(error.retryable)
    }

    @Test
    fun `passkey registration round trip decodes both base64 flavours`() = runTest {
        val challenge = byteArrayOf(-1, -2, -3, 0x10)
        val handle = byteArrayOf(-5, -17, 0x3e)
        val urlHandle = Base64.getUrlEncoder().withoutPadding().encodeToString(handle)
        val http = FakeHttp { req ->
            when {
                req.url.endsWith("register/start") ->
                    response(200, """{"challenge":"${b64(challenge)}","rp_id":"aether.test","user_id":"01U","user_handle":"$urlHandle"}""")
                else -> response(200, """{"user_id":"01U","device_id":1}""")
            }
        }
        val api = api(http)
        val options = api.startPasskeyRegistration()
        assertArrayEquals(challenge, options.challenge)
        assertArrayEquals(handle, options.userHandle)
        assertEquals("aether.test", options.rpId)
        assertEquals("01U", options.userId)
        assertEquals("{}", http.requests[0].body!!.decodeToString())

        val attestation = PasskeyAttestation(byteArrayOf(1), byteArrayOf(2), byteArrayOf(3))
        val device = api.finishPasskeyRegistration(options, attestation, registration)
        assertEquals(RegisteredDevice("01U", 1), device)
        val body = http.requests[1].json()
        assertEquals("https://api.aether.test/v1/auth/passkey/register/finish", http.requests[1].url)
        assertEquals(b64(challenge), body.str("challenge"))
        assertEquals(b64(byteArrayOf(1)), body.str("credential_id"))
        assertEquals(b64(byteArrayOf(2)), body.str("client_data_json"))
        assertEquals(b64(byteArrayOf(3)), body.str("attestation_object"))
        assertRegistrationFields(body)
    }

    @Test
    fun `passkey login round trip`() = runTest {
        val challenge = byteArrayOf(4, 5, 6)
        val http = FakeHttp { req ->
            if (req.url.endsWith("login/start")) {
                response(200, """{"challenge":"${b64(challenge)}","rp_id":"aether.test"}""")
            } else {
                response(200, """{"user_id":"01L","device_id":3}""")
            }
        }
        val api = api(http)
        val options = api.startPasskeyLogin()
        assertArrayEquals(challenge, options.challenge)
        assertEquals("aether.test", options.rpId)
        val assertion = PasskeyAssertion(byteArrayOf(1), byteArrayOf(2), byteArrayOf(3), byteArrayOf(4))
        assertEquals(RegisteredDevice("01L", 3), api.finishPasskeyLogin(options, assertion, registration))
        val body = http.requests[1].json()
        assertEquals("https://api.aether.test/v1/auth/passkey/login/finish", http.requests[1].url)
        assertEquals(b64(byteArrayOf(3)), body.str("authenticator_data"))
        assertEquals(b64(byteArrayOf(4)), body.str("signature"))
        assertRegistrationFields(body)
    }

    @Test
    fun `listDevices maps the registry and flags this device`() = runTest {
        val name = byteArrayOf(7, 7)
        val http = FakeHttp {
            response(
                200,
                """{"devices":[
                    {"device_id":1,"registration_id":11,"created_at":"2026-01-01T00:00:00Z","last_seen_at":"2026-02-01T00:00:00Z"},
                    {"device_id":2,"registration_id":22,"encrypted_name":"${b64(name)}"}
                ]}""",
            )
        }
        val devices = api(http).listDevices(selfDeviceId = 2)
        assertEquals(listOf(1, 2), devices.map { it.deviceId })
        assertEquals(listOf(11, 22), devices.map { it.registrationId })
        assertEquals(listOf(false, true), devices.map { it.isThisDevice })
        assertEquals("2026-01-01T00:00:00Z", devices[0].createdAtIso)
        assertEquals("", devices[1].lastSeenAtIso)
        assertNull(devices[0].encryptedName)
        assertArrayEquals(name, devices[1].encryptedName)
        val request = http.requests.single()
        assertEquals("GET", request.method)
        assertEquals("https://api.aether.test/v1/devices", request.url)
        assertEquals("Bearer tok", request.headers["Authorization"])
    }

    @Test
    fun `removeDevice, push endpoint and registration lock hit the right verbs`() = runTest {
        val http = FakeHttp { response(204) }
        val api = api(http)
        api.removeDevice(5)
        api.setPushEndpoint("fcm", "token-1")
        api.clearPushEndpoint()
        api.setRegistrationLock(byteArrayOf(1, 2, 3))
        api.setRegistrationLock(null)
        val calls = http.requests.map { it.method to it.url.removePrefix("https://api.aether.test/") }
        assertEquals(
            listOf(
                "DELETE" to "v1/devices/5",
                "PUT" to "v1/devices/self/push",
                "DELETE" to "v1/devices/self/push",
                "PUT" to "v1/account/registration-lock",
                "DELETE" to "v1/account/registration-lock",
            ),
            calls,
        )
        val push = http.requests[1].json()
        assertEquals("fcm", push.str("kind"))
        assertEquals("token-1", push.str("address"))
        assertEquals(b64(byteArrayOf(1, 2, 3)), http.requests[3].json().str("token"))
        assertNull(http.requests[4].body)
    }

    @Test
    fun `authenticated calls refresh the token once on 401`() = runTest {
        val config = NetworkConfig(apiBaseUrl = "https://api.aether.test")
        var calls = 0
        val http = FakeHttp { if (calls++ == 0) response(401) else response(204) }
        val tokens = mutableListOf<Boolean>()
        val auth =
            AuthenticatedHttp({ http }, config) { force ->
                tokens += force
                if (force) "fresh" else "stale"
            }
        val api = HttpAccountApi({ http }, config, auth)
        api.clearPushEndpoint()
        assertEquals(listOf(false, true), tokens)
        assertEquals("Bearer fresh", http.requests.last().headers["Authorization"])
    }

    @Test
    fun `passkey management endpoints`() = runTest {
        val challenge = byteArrayOf(10, 20)
        val credential = byteArrayOf(-1, -1, -2)
        val http = FakeHttp { req ->
            when {
                req.url.endsWith("passkeys/start") ->
                    response(
                        200,
                        """{"challenge":"${b64(challenge)}","rp_id":"rp","user_id":"01U",""" +
                            """"user_handle":"${b64(byteArrayOf(1))}"}""",
                    )
                req.method == "GET" ->
                    response(
                        200,
                        """{"passkeys":[{"credential_id":"${b64(credential)}","created_at":"c",""" +
                            """"last_used_at":"u"},{"credential_id":"AQ=="}]}""",
                    )
                else -> response(204)
            }
        }
        val api = api(http)
        val options = api.startPasskeyAdd()
        assertArrayEquals(challenge, options.challenge)
        assertEquals("rp", options.rpId)
        api.finishPasskeyAdd(challenge, PasskeyAttestation(byteArrayOf(1), byteArrayOf(2), byteArrayOf(3)))
        val passkeys = api.listPasskeys()
        api.removePasskey(credential)

        assertEquals(2, passkeys.size)
        assertArrayEquals(credential, passkeys[0].credentialId)
        assertEquals("c", passkeys[0].createdAtIso)
        assertEquals("u", passkeys[0].lastUsedAtIso)
        assertNull(passkeys[1].lastUsedAtIso)
        assertEquals("", passkeys[1].createdAtIso)

        val finish = http.requests[1]
        assertEquals("POST", finish.method)
        assertTrue(finish.url.endsWith("v1/account/passkeys/finish"))
        assertEquals(b64(challenge), finish.json().str("challenge"))
        assertEquals(b64(byteArrayOf(3)), finish.json().str("attestation_object"))
        val remove = http.requests[3]
        assertEquals("DELETE", remove.method)
        assertEquals("https://api.aether.test/v1/account/passkeys/___-", remove.url)
    }

    @Test
    fun `mintLinkCode and putProvisioning`() = runTest {
        val code = byteArrayOf(1, 2, 3, 4)
        val http = FakeHttp { req -> if (req.url.endsWith("link-code")) response(200, """{"code":"${b64(code)}"}""") else response(204) }
        val api = api(http)
        assertArrayEquals(code, api.mintLinkCode())
        api.putProvisioning(byteArrayOf(-1, -2), byteArrayOf(9, 8))
        val mint = http.requests[0]
        assertEquals("POST", mint.method)
        assertEquals("{}", mint.body!!.decodeToString())
        val put = http.requests[1]
        assertEquals("PUT", put.method)
        assertEquals("https://api.aether.test/v1/provisioning/__4", put.url)
        assertEquals(b64(byteArrayOf(9, 8)), put.json().str("envelope"))
        assertEquals("Bearer tok", put.headers["Authorization"])
    }

    @Test
    fun `takeProvisioning is anonymous and maps 404 to null`() = runTest {
        val envelope = byteArrayOf(5, 6, 7)
        var status = 404
        val http =
            FakeHttp {
                if (status == 200) {
                    response(200, """{"envelope":"${b64(envelope)}"}""")
                } else {
                    response(status, """{"code":"gone"}""")
                }
            }
        val api = api(http)
        assertNull(api.takeProvisioning(byteArrayOf(1)))
        status = 200
        assertArrayEquals(envelope, api.takeProvisioning(byteArrayOf(1)))
        status = 410
        val error = assertThrows<ApiException> { api.takeProvisioning(byteArrayOf(1)) }
        assertEquals(410, error.status)
        assertEquals("gone", error.errorCode)
        assertTrue(http.requests.all { it.method == "GET" && it.headers["Authorization"] == null })
        assertEquals("https://api.aether.test/v1/provisioning/AQ", http.requests[0].url)
    }

    @Test
    fun `linkWithCode registers a companion with an optional encrypted name`() = runTest {
        val http = FakeHttp { response(200, """{"user_id":"01P","device_id":4}""") }
        val api = api(http)
        assertEquals(RegisteredDevice("01P", 4), api.linkWithCode(byteArrayOf(1), registration, byteArrayOf(2, 2)))
        api.linkWithCode(byteArrayOf(1), registration, null)
        val named = http.requests[0].json()
        assertEquals("https://api.aether.test/v1/devices/link", http.requests[0].url)
        assertEquals(b64(byteArrayOf(1)), named.str("code"))
        assertEquals(b64(byteArrayOf(2, 2)), named.str("encrypted_name"))
        assertRegistrationFields(named)
        assertFalse("encrypted_name" in http.requests[1].json())
    }
}

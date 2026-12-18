package com.aether.core.sync.account

import com.aether.core.common.dispatchers.SingleAetherDispatchers
import com.aether.core.common.id.Ulid
import com.aether.core.common.time.FakeClock
import com.aether.core.crypto.identity.PersistentIdentityStore
import com.aether.core.crypto.identity.PersistentPreKeyStore
import com.aether.core.crypto.keystore.InMemorySecureBlobStore
import com.aether.core.crypto.prekey.PreKeyServerApi
import com.aether.core.crypto.prekey.PreKeyUpload
import com.aether.core.crypto.prekey.ServerPreKeyStatus
import com.aether.core.crypto.primitives.Ed25519
import com.aether.core.database.AetherDatabase
import com.aether.core.network.http.AetherHttpStack
import com.aether.core.network.http.ApiException
import com.aether.core.network.http.AuthenticatedHttp
import com.aether.core.network.http.CertificatePinningPolicy
import com.aether.core.network.http.CronetEngineSource
import com.aether.core.network.http.NetworkConfig
import com.aether.core.network.http.OkHttpClientFactory
import com.aether.core.sync.testing.inMemoryDatabase
import java.security.SecureRandom
import java.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** G18 — account deletion against a TLS MockWebServer: the API contract, the signed proof and the local wipe. */
@RunWith(RobolectricTestRunner::class)
class AccountDeletionTest {
    private val cert = HeldCertificate.Builder().addSubjectAlternativeName("localhost").build()
    private val server = MockWebServer().apply {
        useHttps(HandshakeCertificates.Builder().heldCertificate(cert).build().sslSocketFactory())
        start()
    }
    private val clock = FakeClock()
    private val random = SecureRandom()
    private val user = Ulid.parse("01HZY3M8K4V6Q2W9R5T7X1C0BA")
    private val authKey = Ed25519.generateKeyPair(random)
    private val db: AetherDatabase = inMemoryDatabase(clock)
    private val store = AccountStore(InMemorySecureBlobStore())
    private var wipes = 0

    @After
    fun tearDown() {
        server.close()
        db.close()
    }

    private fun api(): HttpAccountApi {
        val trust = HandshakeCertificates.Builder().addTrustedCertificate(cert.certificate).build()
        val ok = OkHttpClientFactory.create(CertificatePinningPolicy(emptyList()) { 0 }) {
            sslSocketFactory(trust.sslSocketFactory(), trust.trustManager)
        }
        val stack = AetherHttpStack(CronetEngineSource { null }, ok, { it.run() })
        val config = NetworkConfig(server.url("/").toString())
        return HttpAccountApi({ stack.client() }, config, AuthenticatedHttp({ stack.client() }, config) { "tok" })
    }

    private fun manager(): AccountManager = AccountManager(
        store,
        api(),
        PersistentIdentityStore.inMemory(clock, random),
        PersistentPreKeyStore.inMemory(random),
        object : PreKeyServerApi {
            override suspend fun getPreKeyStatus() = ServerPreKeyStatus(0, 0, null)

            override suspend fun uploadPreKeys(upload: PreKeyUpload) = Unit
        },
        db.userDao(),
        clock,
        SingleAetherDispatchers(Dispatchers.Unconfined),
        random,
        { wipes++ },
    )

    private fun register(primary: Boolean) = runBlocking {
        store.save(AccountRecord(user, if (primary) 1 else 3, primary, "Ada", authKey.privateKey, clock.nowMillis(), true))
    }

    private fun enqueueChallenge(nonce: ByteArray) {
        val body = """{"nonce":"${Base64.getEncoder().encodeToString(nonce)}","expires_in":120}"""
        server.enqueue(MockResponse.Builder().body(body).build())
    }

    private fun json(body: String) = Json.parseToJsonElement(body).jsonObject

    @Test
    fun `the API fetches a challenge and sends the signed proof with the lock token`() = runBlocking {
        val nonce = ByteArray(32) { 9 }
        enqueueChallenge(nonce)
        server.enqueue(MockResponse.Builder().code(204).build())
        val api = api()

        assertArrayEquals(nonce, api.startAccountDeletion())
        api.deleteAccount(nonce, ByteArray(64) { 1 }, ByteArray(32) { 2 })

        val challenge = server.takeRequest()
        assertEquals("POST", challenge.method)
        assertEquals("/v1/account/delete/challenge", challenge.url.encodedPath)
        assertEquals("Bearer tok", challenge.headers["Authorization"])
        val delete = server.takeRequest()
        assertEquals("DELETE", delete.method)
        assertEquals("/v1/account", delete.url.encodedPath)
        val body = json(delete.body!!.utf8())
        assertArrayEquals(nonce, Base64.getDecoder().decode(body.getValue("nonce").jsonPrimitive.content))
        assertArrayEquals(ByteArray(64) { 1 }, Base64.getDecoder().decode(body.getValue("signature").jsonPrimitive.content))
        assertArrayEquals(ByteArray(32) { 2 }, Base64.getDecoder().decode(body.getValue("registration_lock").jsonPrimitive.content))
    }

    @Test
    fun `without a lock token the field is omitted and errors keep the gateway code`() = runBlocking {
        server.enqueue(MockResponse.Builder().code(423).body("""{"code":"registration_locked"}""").build())
        val error = assertThrows(ApiException::class.java) { runBlocking { api().deleteAccount(ByteArray(32), ByteArray(64), null) } }
        assertEquals(423, error.status)
        assertEquals("registration_locked", error.errorCode)
        assertFalse(json(server.takeRequest().body!!.utf8()).containsKey("registration_lock"))
    }

    @Test
    fun `deleting signs the challenge with the device key, forgets the account and wipes local data`() = runBlocking {
        register(primary = true)
        val nonce = ByteArray(32) { it.toByte() }
        enqueueChallenge(nonce)
        server.enqueue(MockResponse.Builder().code(204).build())

        assertEquals(AccountDeletionOutcome.Deleted, manager().deleteAccount(registrationLock = null))

        server.takeRequest()
        val body = json(server.takeRequest().body!!.utf8())
        val signature = Base64.getDecoder().decode(body.getValue("signature").jsonPrimitive.content)
        val message = "AETHER-DELETE-V1".toByteArray() + nonce + user.toBytes() + byteArrayOf(1)
        assertArrayEquals(message, AccountDeletionProof.message(nonce, user, 1))
        assertTrue("signature must verify under the device auth key", Ed25519.verify(authKey.publicKey, message, signature))
        assertEquals(AccountState.Unregistered, store.state.value)
        assertNull(store.current())
        assertEquals(1, wipes)
    }

    @Test
    fun `a registration lock or throttle answer keeps the account and the data`() = runBlocking {
        register(primary = true)
        enqueueChallenge(ByteArray(32))
        server.enqueue(MockResponse.Builder().code(423).body("""{"code":"registration_locked"}""").build())
        enqueueChallenge(ByteArray(32) { 1 })
        server.enqueue(MockResponse.Builder().code(429).body("""{"code":"rate_limited"}""").build())
        val manager = manager()

        assertEquals(AccountDeletionOutcome.RegistrationLockRequired, manager.deleteAccount(null))
        assertEquals(AccountDeletionOutcome.RateLimited, manager.deleteAccount(ByteArray(32)))
        assertTrue(store.state.value is AccountState.Registered)
        assertEquals(0, wipes)
    }

    @Test
    fun `network failures are thrown so the caller can retry`() {
        register(primary = true)
        server.enqueue(MockResponse.Builder().code(503).build())
        assertThrows(ApiException::class.java) { runBlocking { manager().deleteAccount(null) } }
        assertTrue(store.state.value is AccountState.Registered)
        assertEquals(0, wipes)
    }

    @Test
    fun `a companion device cannot delete the account`() = runBlocking {
        register(primary = false)
        assertEquals(AccountDeletionOutcome.NotPrimary, manager().deleteAccount(null))
        assertEquals(0, server.requestCount)
        assertEquals(0, wipes)
    }
}

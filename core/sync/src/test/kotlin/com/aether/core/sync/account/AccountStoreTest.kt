package com.aether.core.sync.account

import com.aether.core.common.id.Ulid
import com.aether.core.crypto.keystore.InMemorySecureBlobStore
import com.aether.core.crypto.keystore.SecureBlobStore
import com.aether.core.crypto.primitives.Ed25519
import com.aether.core.network.relay.CachedAuthToken
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.SecureRandom
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class AccountStoreTest {
    private val user = Ulid.parse("01ARZ3NDEKTSV4RRFFQ69G5FAV")
    private val keys = Ed25519.generateKeyPair(SecureRandom())

    private fun record(device: Int = 2, published: Boolean = false) =
        AccountRecord(user, device, device == 1, "Ada", keys.privateKey, 42L, published)

    /** A blob store whose reads fail the way a broken Keystore does. */
    private class BrokenBlobs(private val error: Exception) : SecureBlobStore {
        override suspend fun read(name: String): ByteArray? = throw error

        override suspend fun write(name: String, data: ByteArray) = throw error

        override suspend fun delete(name: String) = Unit

        override suspend fun list(prefix: String): List<String> = emptyList()
    }

    @Test
    fun `an empty store loads as unregistered and refuses credentials`() = runTest {
        val store = AccountStore(InMemorySecureBlobStore())
        assertEquals(AccountState.Loading, store.state.value)
        assertEquals(AccountState.Unregistered, store.load())
        assertEquals(AccountState.Unregistered, store.state.value)
        assertNull(store.current())
        assertThrows<NotRegisteredException> { store.userId() }
        assertThrows<NotRegisteredException> { store.deviceId() }
        assertThrows<NotRegisteredException> { store.sign(byteArrayOf(1)) }
        assertThrows<NotRegisteredException> { store.update { it } }
    }

    @Test
    fun `save persists the record and the device signs with its auth key`() = runTest {
        val blobs = InMemorySecureBlobStore()
        val store = AccountStore(blobs)
        store.save(record())
        assertEquals(AccountState.Registered(user, 2, false, "Ada", false), store.state.value)
        assertEquals(user, store.userId())
        assertEquals(2, store.deviceId())
        val message = byteArrayOf(1, 2, 3)
        assertTrue(Ed25519.verify(keys.publicKey, message, store.sign(message)))

        val reopened = AccountStore(blobs)
        assertEquals(AccountState.Registered(user, 2, false, "Ada", false), reopened.load())
        assertEquals(42L, reopened.current()!!.registeredAtMillis)
    }

    @Test
    fun `update rewrites the sealed record`() = runTest {
        val blobs = InMemorySecureBlobStore()
        val store = AccountStore(blobs)
        store.save(record())
        store.update { it.copy(displayName = "Grace", preKeysPublished = true) }
        assertEquals(AccountState.Registered(user, 2, false, "Grace", true), store.state.value)
        val reopened = AccountStore(blobs).current()!!
        assertEquals("Grace", reopened.displayName)
        assertTrue(reopened.preKeysPublished)
    }

    @Test
    fun `tokens round trip and are dropped by clear`() = runTest {
        val blobs = InMemorySecureBlobStore()
        val store = AccountStore(blobs)
        store.save(record())
        assertNull(store.loadToken())
        store.storeToken(CachedAuthToken(user, 2, "jwt", 99L))
        val token = AccountStore(blobs).loadToken()!!
        assertEquals(user, token.userId)
        assertEquals(2, token.deviceId)
        assertEquals("jwt", token.token)
        assertEquals(99L, token.expiresAtMillis)

        store.clearToken()
        assertNull(store.loadToken())
        store.storeToken(CachedAuthToken(user, 2, "jwt", 99L))
        store.clear()
        assertEquals(AccountState.Unregistered, store.state.value)
        assertTrue(blobs.snapshot().isEmpty())
        assertNull(store.current())
    }

    @Test
    fun `unknown or truncated token blobs are ignored`() = runTest {
        val blobs = InMemorySecureBlobStore()
        val store = AccountStore(blobs)
        blobs.write("account.token.v1", byteArrayOf(9))
        assertNull(store.loadToken())
        blobs.write("account.token.v1", byteArrayOf(1))
        assertNull(store.loadToken())
        blobs.write("account.token.v1", byteArrayOf(1, 0, 3, 'b'.code.toByte(), 'a'.code.toByte(), 'd'.code.toByte()))
        assertNull(store.loadToken())
    }

    @Test
    fun `a corrupt record is unavailable, not signed out`() = runTest {
        val blobs = InMemorySecureBlobStore()
        blobs.write("account.record.v1", byteArrayOf(7, 7, 7))
        val state = AccountStore(blobs).load()
        assertInstanceOf(AccountState.Unavailable::class.java, state)
        assertEquals("IOException", (state as AccountState.Unavailable).reason)
    }

    @Test
    fun `keystore failures surface as unavailable and loading is retried`() = runTest {
        val store = AccountStore(BrokenBlobs(GeneralSecurityException("keystore")))
        assertEquals(AccountState.Unavailable("GeneralSecurityException"), store.load())
        assertEquals(AccountState.Unavailable("GeneralSecurityException"), store.load())
        val io = AccountStore(BrokenBlobs(IOException("disk")))
        assertEquals(AccountState.Unavailable("IOException"), io.load())
        assertNull(io.current())
    }

    @Test
    fun `record validation rejects out of range devices and short keys`() {
        assertThrows<IllegalArgumentException> { AccountRecord(user, 0, true, null, keys.privateKey, 0, false) }
        assertThrows<IllegalArgumentException> { AccountRecord(user, 200, true, null, keys.privateKey, 0, false) }
        assertThrows<IllegalArgumentException> { AccountRecord(user, 1, true, null, ByteArray(5), 0, false) }
        val copy = record().copy()
        assertArrayEquals(keys.privateKey, copy.authPrivateKey)
        assertTrue(copy.toString().contains("REDACTED"))
    }

    @Test
    fun `decode rejects unknown versions and malformed ids`() {
        assertThrows<IOException> { AccountRecord.decode(byteArrayOf(9)) }
        val bad = record().encode().also { it[3] = '!'.code.toByte() }
        assertThrows<IOException> { AccountRecord.decode(bad) }
    }
}

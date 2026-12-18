package com.aether.core.crypto.fingerprint

import com.aether.core.common.time.FakeClock
import com.aether.core.crypto.identity.IdentityKeyPair
import com.aether.core.crypto.identity.PersistentIdentityStore
import com.aether.core.crypto.identity.ProtocolAddress
import java.security.SecureRandom
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SafetyNumberServiceEventsTest {
    private val clock = FakeClock(42_000L)
    private val random = SecureRandom()
    private val store = PersistentIdentityStore.inMemory(clock, random)
    private val service = SafetyNumberService(store, "me", clock)
    private val bob = ProtocolAddress("bob", 1)

    @Test
    fun `a replaced identity key surfaces as a security code change with the new number`() = runTest {
        store.createLocalIdentity()
        val first = IdentityKeyPair.generate(random).publicKey
        val second = IdentityKeyPair.generate(random).publicKey
        store.saveIdentity(bob, first)
        store.setVerified(bob, first, verified = true)

        val change = async(start = CoroutineStart.UNDISPATCHED) { service.securityCodeChanges.first() }
        yield()
        store.saveIdentity(bob, second)
        val event = change.await()
        assertEquals(bob, event.address)
        assertTrue(event.wasVerified)
        val expected = SafetyNumber.create("me", store.getIdentityKeyPair().publicKey, "bob", second)
        assertEquals(expected.displayText, event.newSafetyNumber.displayText)
    }

    @Test
    fun `manual verification toggles emit audit events and unknown peers emit none`() = runTest {
        store.createLocalIdentity()
        assertNull(service.setVerified(bob, verified = true))
        store.saveIdentity(bob, IdentityKeyPair.generate(random).publicKey)
        assertEquals(ChatSecurityEvent.MarkedVerified(bob, 42_000L), service.setVerified(bob, verified = true))
        assertEquals(ChatSecurityEvent.MarkedUnverified(bob, 42_000L), service.setVerified(bob, verified = false))
        assertEquals(VerificationResult.MISMATCH to null, service.verifyScanned(ProtocolAddress("carol", 1), ByteArray(65)))
    }
}

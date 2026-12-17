package com.aether.core.crypto.fingerprint

import app.cash.turbine.test
import com.aether.core.common.time.FakeClock
import com.aether.core.crypto.MalformedDataException
import com.aether.core.crypto.identity.IdentityKey
import com.aether.core.crypto.identity.IdentityKeyPair
import com.aether.core.crypto.identity.PersistentIdentityStore
import com.aether.core.crypto.identity.ProtocolAddress
import com.aether.core.crypto.identity.VerificationStatus
import java.security.MessageDigest
import java.security.SecureRandom
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class SafetyNumberTest {
    private val aliceKey = IdentityKeyPair.generate(SecureRandom()).publicKey
    private val bobKey = IdentityKeyPair.generate(SecureRandom()).publicKey

    @Test
    fun `both sides see the same 60 digits`() {
        val a = SafetyNumber.create("alice-id", aliceKey, "bob-id", bobKey)
        val b = SafetyNumber.create("bob-id", bobKey, "alice-id", aliceKey)
        assertEquals(60, a.displayText.length)
        assertTrue(a.displayText.all { it.isDigit() })
        assertEquals(a.displayText, b.displayText)
        assertEquals(12, a.displayGroups.size)
    }

    @Test
    fun `fingerprint follows the iterated SHA-512 construction`() {
        // Independent re-implementation of the Signal algorithm for one side.
        val key = aliceKey.serialize()
        val id = "alice-id".toByteArray()
        var hash = byteArrayOf(0, 0) + key + id
        repeat(5200) { hash = MessageDigest.getInstance("SHA-512").digest(hash + key) }
        assertTrue(hash.contentEquals(SafetyNumber.fingerprint(5200, id, key)))
        val expectedDigits = (0 until 6).joinToString("") { c ->
            var v = 0L
            for (i in 0 until 5) v = (v shl 8) or (hash[c * 5 + i].toLong() and 0xFF)
            "%05d".format(v % 100000)
        }
        assertEquals(expectedDigits, SafetyNumber.displayDigits(hash))
    }

    @Test
    fun `any key or identifier change changes the number`() {
        val base = SafetyNumber.create("alice-id", aliceKey, "bob-id", bobKey).displayText
        val other = IdentityKeyPair.generate(SecureRandom()).publicKey
        assertNotEquals(base, SafetyNumber.create("alice-id", aliceKey, "bob-id", other).displayText)
        assertNotEquals(base, SafetyNumber.create("alice-id", aliceKey, "bob-id2", bobKey).displayText)
    }

    @Test
    fun `qr payload cross-verifies and rejects mismatches`() {
        val a = SafetyNumber.create("alice-id", aliceKey, "bob-id", bobKey)
        val b = SafetyNumber.create("bob-id", bobKey, "alice-id", aliceKey)
        assertTrue(a.matchesScanned(b.qrPayload()))
        assertTrue(b.matchesScanned(a.qrPayload()))
        assertFalse(a.matchesScanned(a.qrPayload()))
        val mitm = SafetyNumber.create("bob-id", IdentityKeyPair.generate(SecureRandom()).publicKey, "alice-id", aliceKey)
        assertFalse(a.matchesScanned(mitm.qrPayload()))
        assertThrows<MalformedDataException> { a.matchesScanned("https://example.com".toByteArray()) }
    }

    @Test
    fun `service emits security code changed and verifies scans`() = runTest {
        val clock = FakeClock()
        val store = PersistentIdentityStore.inMemory(clock)
        val local = store.createLocalIdentity()
        val service = SafetyNumberService(store, "alice-id", clock)
        val bob = ProtocolAddress("bob-id", 1)
        store.saveIdentity(bob, bobKey)
        val bobView = SafetyNumber.create("bob-id", bobKey, "alice-id", local.publicKey)
        val (result, event) = service.verifyScanned(bob, bobView.qrPayload())
        assertEquals(VerificationResult.VERIFIED, result)
        assertTrue(event is ChatSecurityEvent.MarkedVerified)
        assertEquals(VerificationStatus.VERIFIED, store.getIdentity(bob)!!.status)
        assertEquals(VerificationResult.NOT_A_SAFETY_NUMBER, service.verifyScanned(bob, byteArrayOf(1, 2)).first)
        service.securityCodeChanges.test {
            val newKey: IdentityKey = IdentityKeyPair.generate(SecureRandom()).publicKey
            store.saveIdentity(bob, newKey)
            val changed = awaitItem()
            assertTrue(changed.wasVerified)
            val expected = SafetyNumber.create("alice-id", local.publicKey, "bob-id", newKey).displayText
            assertEquals(expected, changed.newSafetyNumber.displayText)
        }
    }
}

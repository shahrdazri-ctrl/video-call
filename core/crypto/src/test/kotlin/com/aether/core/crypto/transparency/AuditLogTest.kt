package com.aether.core.crypto.transparency

import com.aether.core.common.time.FakeClock
import com.aether.core.crypto.device.LinkedDevice
import com.aether.core.crypto.identity.IdentityChangedEvent
import com.aether.core.crypto.identity.IdentityKeyPair
import com.aether.core.crypto.identity.ProtocolAddress
import com.aether.core.crypto.keystore.InMemorySecureBlobStore
import java.security.SecureRandom
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class AuditLogTest {
    private val clock = FakeClock()
    private val blobs = InMemorySecureBlobStore()

    private suspend fun populated(): TamperEvidentAuditLog {
        val log = TamperEvidentAuditLog.open(blobs, clock)
        val r = SecureRandom()
        log.recordIdentityChange(
            IdentityChangedEvent(
                ProtocolAddress("bob-uuid", 1),
                IdentityKeyPair.generate(r).publicKey,
                IdentityKeyPair.generate(r).publicKey,
                wasVerified = true,
                atMillis = 1,
            ),
        )
        clock.advanceBy(1000)
        log.recordDeviceLinked(LinkedDevice(2, 77, clock.nowMillis()))
        log.recordKtResult("abcd", KtVerification.Verified(3))
        log.recordDeviceUnlinked(2)
        return log
    }

    @Test
    fun `intact chain verifies and survives reopening`() = runTest {
        populated()
        val reopened = TamperEvidentAuditLog.open(blobs, clock)
        assertEquals(AuditVerification.Intact(4), reopened.verify())
        reopened.append(AuditEventType.SAFETY_NUMBER_VERIFIED, byteArrayOf(1))
        assertEquals(AuditVerification.Intact(5), reopened.verify())
        val entries = reopened.entries()
        assertEquals((0L..4L).toList(), entries.map { it.sequence })
        assertTrue(entries.zipWithNext().all { (a, b) -> b.previousHash.contentEquals(a.entryHash) })
        // Payloads never contain the account identifier in clear.
        assertFalse(entries.any { String(it.payload, Charsets.ISO_8859_1).contains("bob-uuid") })
    }

    @Test
    fun `modified, deleted or truncated entries are detected`() = runTest {
        val log = populated()
        val name = blobs.list("audit.entry.")[1]
        val original = blobs.read(name)!!
        val entry = AuditEntry.deserialize(original)
        val forged = AuditEntry(
            entry.sequence, entry.timestampMillis + 1, entry.type, entry.payload, entry.previousHash, entry.entryHash, entry.mac,
        )
        blobs.write(name, forged.serialize())
        assertTrue(log.verify() is AuditVerification.Tampered)
        blobs.write(name, original)
        assertEquals(AuditVerification.Intact(4), log.verify())

        blobs.delete(blobs.list("audit.entry.").last())
        val truncated = log.verify()
        assertTrue(truncated is AuditVerification.Tampered && truncated.reason.contains("truncated"))
    }

    @Test
    fun `an attacker without the mac key cannot recompute the chain`() = runTest {
        val log = populated()
        val name = blobs.list("audit.entry.")[0]
        val e = AuditEntry.deserialize(blobs.read(name)!!)
        // Rewrite payload and recompute a self-consistent hash, but the MAC cannot be forged.
        val other = TamperEvidentAuditLog.inMemory(clock)
        val fake = other.append(e.type, byteArrayOf(9, 9))
        blobs.write(name, fake.serialize())
        assertTrue(log.verify() is AuditVerification.Tampered)
    }
}

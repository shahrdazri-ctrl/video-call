package com.aether.core.crypto.device

import com.aether.core.crypto.InvalidMessageException
import com.aether.core.crypto.InvalidSignatureException
import com.aether.core.crypto.MalformedDataException
import com.aether.core.crypto.testing.TestParty
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class DeviceLinkingTest {
    private val primary = TestParty("alice", deviceId = 1)

    private fun provision(companionId: Int = 2): Pair<ProvisionMessage, Pair<String, String>> {
        val session = ProvisioningSession.create()
        val request = LinkRequest.parse(session.qrContent)
        val deviceList = DeviceListCertificate.issue(
            primary.identity, "alice", version = 2, nowMillis = 0,
            devices = listOf(LinkedDevice(1, 100, 0), LinkedDevice(companionId, 200, 0)),
        )
        val message = ProvisionMessage(primary.identity, "alice", companionId, ByteArray(32) { 7 }, byteArrayOf(1, 2, 3), deviceList)
        val (envelope, primaryCode) = ProvisioningCrypto.seal(request, message)
        val (received, companionCode) = session.open(envelope)
        return received to (primaryCode to companionCode)
    }

    @Test
    fun `qr ecdh provisioning transfers the identity and both screens show the same code`() {
        val (received, codes) = provision()
        assertEquals(primary.identity.publicKey, received.identity.publicKey)
        assertEquals(2, received.assignedDeviceId)
        assertTrue(ProvisioningCrypto.codesMatch(codes.first, codes.second))
        assertEquals(6, codes.first.length)
        received.deviceList.verify(primary.identity.publicKey, lastSeenVersion = 1)
    }

    @Test
    fun `envelope is bound to the scanned companion and tamper evident`() {
        val session = ProvisioningSession.create()
        val attacker = ProvisioningSession.create()
        val list = DeviceListCertificate.issue(primary.identity, "alice", 1, 0, listOf(LinkedDevice(1, 1, 0)))
        val msg = ProvisionMessage(primary.identity, "alice", 2, ByteArray(32), ByteArray(0), list)
        val (envelope, _) = ProvisioningCrypto.seal(LinkRequest.parse(session.qrContent), msg)
        assertThrows<InvalidMessageException> { attacker.open(envelope) }
        val tampered = envelope.copyOf().also { it[it.size - 3] = (it[it.size - 3].toInt() xor 1).toByte() }
        assertThrows<InvalidMessageException> { session.open(tampered) }
        assertThrows<MalformedDataException> { LinkRequest.parse("https://evil.example/qr") }
    }

    @Test
    fun `device list certificates reject forgery, rollback and identity mismatch`() {
        val v3 = DeviceListCertificate.issue(primary.identity, "alice", 3, 0, listOf(LinkedDevice(1, 1, 0), LinkedDevice(2, 2, 0)))
        val parsed = DeviceListCertificate.deserialize(v3.serialize())
        parsed.verify(primary.identity.publicKey, 3)
        assertThrows<InvalidSignatureException> { parsed.verify(primary.identity.publicKey, 4) }
        val mallory = TestParty("mallory")
        assertThrows<InvalidSignatureException> { parsed.verify(mallory.identity.publicKey, null) }
        val ghost = DeviceListCertificate(
            parsed.accountId, parsed.identityKey, parsed.version, parsed.issuedAtMillis,
            parsed.devices + LinkedDevice(9, 9, 0), parsed.signature,
        )
        assertThrows<InvalidSignatureException> { ghost.verify(primary.identity.publicKey, null) }
        val noPrimary = DeviceListCertificate.issue(primary.identity, "alice", 4, 0, listOf(LinkedDevice(2, 2, 0)))
        assertThrows<InvalidSignatureException> { noPrimary.verify(primary.identity.publicKey, null) }
    }

    @Test
    fun `pairwise fan-out reaches every recipient device and self-syncs to siblings`() = runTest {
        val (provisioned, _) = provision()
        val aliceDevice2 = TestParty("alice", deviceId = 2, linkedIdentity = provisioned.identity)
        val bob1 = TestParty("bob", deviceId = 1)
        val bob2 = TestParty("bob", deviceId = 2, linkedIdentity = bob1.identity)
        val aliceList = DeviceListCertificate.issue(primary.identity, "alice", 2, 0, listOf(LinkedDevice(1, 1, 0), LinkedDevice(2, 2, 0)))
        val bobList = DeviceListCertificate.issue(bob1.identity, "bob", 1, 0, listOf(LinkedDevice(1, 1, 0), LinkedDevice(2, 2, 0)))
        bobList.verify(bob1.identity.publicKey, null)

        val fanOut = MultiDeviceFanOut(primary.sessions)
        val first = fanOut.encrypt(bobList, aliceList, ownDeviceId = 1, content = "hi".toByteArray(), timestampMillis = 5)
        assertEquals(3, first.missingSessions.size)
        primary.startSessionWith(bob1)
        primary.startSessionWith(bob2)
        primary.startSessionWith(aliceDevice2)
        val result = fanOut.encrypt(bobList, aliceList, ownDeviceId = 1, content = "hi".toByteArray(), timestampMillis = 5)
        assertTrue(result.missingSessions.isEmpty())
        assertEquals(3, result.envelopes.size)
        val byDevice = result.envelopes.associateBy { it.destination }
        assertEquals("hi", String(bob1.sessions.decrypt(primary.address, byDevice.getValue(bob1.address).message)))
        assertEquals("hi", String(bob2.sessions.decrypt(primary.address, byDevice.getValue(bob2.address).message)))
        val syncEnvelope = byDevice.getValue(aliceDevice2.address)
        assertTrue(syncEnvelope.isSelfSync)
        val sync = SelfSyncPayload.deserialize(aliceDevice2.sessions.decrypt(primary.address, syncEnvelope.message))
        assertEquals("bob", sync.destinationAccountId)
        assertEquals("hi", String(sync.content))
        assertFalse(byDevice.getValue(bob1.address).isSelfSync)
    }
}

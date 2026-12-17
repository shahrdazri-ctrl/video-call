package com.aether.core.crypto.adversarial

import com.aether.core.common.dispatchers.SingleAetherDispatchers
import com.aether.core.crypto.CryptoException
import com.aether.core.crypto.device.DeviceListCertificate
import com.aether.core.crypto.device.LinkRequest
import com.aether.core.crypto.device.LinkedDevice
import com.aether.core.crypto.device.ProvisionMessage
import com.aether.core.crypto.device.ProvisioningCrypto
import com.aether.core.crypto.device.ProvisioningSession
import com.aether.core.crypto.group.GroupCipher
import com.aether.core.crypto.group.PersistentSenderKeyStore
import com.aether.core.crypto.identity.ProtocolAddress
import com.aether.core.crypto.keystore.AesGcmKeyWrapper
import com.aether.core.crypto.keystore.EncryptedFileBlobStore
import com.aether.core.crypto.media.ChunkedMediaCipher
import com.aether.core.crypto.primitives.CryptoRandom
import com.aether.core.crypto.primitives.Ed25519
import com.aether.core.crypto.sealed.SealedSessionCipher
import com.aether.core.crypto.sealed.SenderCertificate
import com.aether.core.crypto.sealed.ServerCertificate
import com.aether.core.crypto.testing.TestParty
import java.io.File
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.fail
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

/**
 * Phase 059 — flipping any single bit of any authenticated artefact must be rejected with a
 * [CryptoException] (never a crash, never a silent wrong plaintext), and the receiver's state must stay
 * usable for the genuine artefact afterwards.
 */
class BitFlipRejectionTest {
    @TempDir
    lateinit var dir: File

    private fun flips(data: ByteArray, maxPositions: Int = 64): Sequence<ByteArray> {
        val step = maxOf(1, data.size / maxPositions)
        return (data.indices step step).asSequence().flatMap { i ->
            sequenceOf(0x01, 0x80).map { bit -> data.copyOf().also { it[i] = (it[i].toInt() xor bit).toByte() } }
        }
    }

    private inline fun rejects(what: String, block: () -> Unit) {
        try {
            block()
            fail<Unit>("$what: tampered input was accepted")
        } catch (expected: CryptoException) {
            // rejected as required
        }
    }

    @Test
    fun `session whisper and prekey messages`() = runBlocking {
        val alice = TestParty("alice")
        val bob = TestParty("bob")
        alice.startSessionWith(bob)
        val prekey = alice.sessions.encrypt(bob.address, "first".toByteArray()).serialize()
        flips(prekey).forEach { rejects("prekey") { bob.sessions.decrypt(alice.address, it) } }
        assertEquals("first", String(bob.sessions.decrypt(alice.address, prekey)))
        val whisper = bob.sessions.encrypt(alice.address, "reply".toByteArray()).serialize()
        flips(whisper).forEach { rejects("whisper") { alice.sessions.decrypt(bob.address, it) } }
        assertEquals("reply", String(alice.sessions.decrypt(bob.address, whisper)))
    }

    @Test
    fun `sender key messages`() = runBlocking {
        val group = UUID.randomUUID()
        val a = ProtocolAddress("a", 1)
        val sender = GroupCipher(PersistentSenderKeyStore.inMemory(), a)
        val receiver = GroupCipher(PersistentSenderKeyStore.inMemory(), ProtocolAddress("b", 1))
        receiver.processDistributionMessage(a, sender.createDistributionMessage(group))
        val ct = sender.encrypt(group, "group".toByteArray())
        flips(ct).forEach { rejects("sender key") { receiver.decrypt(a, it) } }
        assertEquals("group", String(receiver.decrypt(a, ct)))
    }

    @Test
    fun `sealed sender envelopes`() = runBlocking {
        val root = Ed25519.generateKeyPair()
        val server = Ed25519.generateKeyPair()
        val serverCert = ServerCertificate.issue(root.privateKey, 1, server.publicKey)
        val alice = TestParty("alice")
        val bob = TestParty("bob")
        alice.startSessionWith(bob)
        val cert = SenderCertificate.issue(server.privateKey, serverCert, "alice", 1, alice.identity.publicKey, Long.MAX_VALUE)
        val envelope = SealedSessionCipher(alice.identityStore, alice.sessions, root.publicKey, alice.clock)
            .encrypt(bob.address, cert, "sealed".toByteArray())
        val bobCipher = SealedSessionCipher(bob.identityStore, bob.sessions, root.publicKey, bob.clock)
        flips(envelope).forEach { rejects("sealed") { bobCipher.decrypt(it) } }
        assertEquals("sealed", String(bobCipher.decrypt(envelope).plaintext))
    }

    @Test
    fun `media chunks, provisioning envelopes, device lists and sealed storage`() = runBlocking {
        val media = ChunkedMediaCipher(chunkSize = 1024)
        val key = media.generateMediaKey()
        val chunk = media.encryptChunk(key, 0, 1, CryptoRandom.bytes(700)).ciphertext
        flips(chunk).forEach { rejects("media") { media.decryptChunk(key, 0, 1, it) } }

        val primary = TestParty("alice")
        val session = ProvisioningSession.create()
        val list = DeviceListCertificate.issue(primary.identity, "alice", 1, 0, listOf(LinkedDevice(1, 1, 0)))
        val (envelope, _) = ProvisioningCrypto.seal(
            LinkRequest.parse(session.qrContent),
            ProvisionMessage(primary.identity, "alice", 2, ByteArray(32), ByteArray(0), list),
        )
        flips(envelope).forEach { rejects("provisioning") { session.open(it) } }

        val signed = list.serialize()
        flips(signed).forEach { bad ->
            rejects("device list") { DeviceListCertificate.deserialize(bad).verify(primary.identity.publicKey, null) }
        }

        val store = EncryptedFileBlobStore(dir, AesGcmKeyWrapper(CryptoRandom.bytes(32)), SingleAetherDispatchers(Dispatchers.IO))
        store.write("session.x", CryptoRandom.bytes(300))
        val file = File(dir, "session.x")
        val raw = file.readBytes()
        flips(raw).forEach { bad ->
            file.writeBytes(bad)
            rejects("sealed blob") { store.read("session.x") }
        }
        file.writeBytes(raw)
        assertFalse(store.read("session.x") == null)
    }
}

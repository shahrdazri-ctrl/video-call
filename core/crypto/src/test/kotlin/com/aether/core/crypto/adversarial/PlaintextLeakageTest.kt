package com.aether.core.crypto.adversarial

import com.aether.core.common.dispatchers.SingleAetherDispatchers
import com.aether.core.common.log.LogSink
import com.aether.core.common.log.SafeLogger
import com.aether.core.common.toHex
import com.aether.core.crypto.group.GroupCipher
import com.aether.core.crypto.group.PersistentSenderKeyStore
import com.aether.core.crypto.identity.ProtocolAddress
import com.aether.core.crypto.keystore.AesGcmKeyWrapper
import com.aether.core.crypto.keystore.EncryptedFileBlobStore
import com.aether.core.crypto.primitives.CryptoRandom
import com.aether.core.crypto.session.PersistentSessionStore
import com.aether.core.crypto.testing.TestParty
import java.io.File
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

/**
 * Phase 059 — zero plaintext leakage: the message body never appears in wire bytes, serialized session /
 * sender-key state, files on disk, or log output; private keys never appear on disk or in logs.
 */
class PlaintextLeakageTest {
    @TempDir
    lateinit var dir: File

    private val logs = mutableListOf<String>()
    private val sink = LogSink { _, tag, message, throwable -> logs += "$tag $message ${throwable?.message.orEmpty()}" }

    @AfterEach
    fun tearDown() = SafeLogger.uninstallAll()

    private fun ByteArray.containsSub(n: ByteArray) = (0..size - n.size).any { i -> n.indices.all { this[i + it] == n[it] } }

    @Test
    fun `no plaintext or private keys in wire, state, disk or logs`() = runBlocking {
        SafeLogger.install(sink)
        SafeLogger.minLevel = SafeLogger.Level.VERBOSE
        val marker = "TOP-SECRET-PLAINTEXT-7f3a9c".toByteArray()
        val alice = TestParty("alice")
        val bob = TestParty("bob")
        val diskStore = EncryptedFileBlobStore(dir, AesGcmKeyWrapper(CryptoRandom.bytes(32)), SingleAetherDispatchers(Dispatchers.IO))
        val bobDiskSessions = PersistentSessionStore(diskStore)

        alice.startSessionWith(bob)
        val wire = mutableListOf<ByteArray>()
        repeat(10) { i ->
            val w = alice.sessions.encrypt(bob.address, marker + "$i".toByteArray()).serialize()
            wire += w
            bob.sessions.decrypt(alice.address, w)
            val r = bob.sessions.encrypt(alice.address, marker).serialize()
            wire += r
            alice.sessions.decrypt(bob.address, r)
        }
        // Skipped (undelivered) messages leave cached keys in state — still no plaintext.
        repeat(5) { wire += alice.sessions.encrypt(bob.address, marker).serialize() }
        bob.sessions.decrypt(alice.address, wire.last())

        val group = UUID.randomUUID()
        val g1 = GroupCipher(PersistentSenderKeyStore.inMemory(), alice.address)
        val g2Store = PersistentSenderKeyStore.inMemory()
        val g2 = GroupCipher(g2Store, bob.address)
        g2.processDistributionMessage(alice.address, g1.createDistributionMessage(group))
        val groupWire = g1.encrypt(group, marker)
        wire += groupWire
        g2.decrypt(alice.address, groupWire)

        val bobRecord = bob.sessionStore.loadSession(alice.address)!!
        bobDiskSessions.storeSession(alice.address, bobRecord)
        val serializedState = listOf(
            bobRecord.serialize(),
            alice.sessionStore.loadSession(bob.address)!!.serialize(),
            g2Store.loadSenderKey(alice.address, group)!!.serialize(),
        ) + bob.blobs.snapshot().values + alice.blobs.snapshot().values

        wire.forEach { assertFalse(it.containsSub(marker), "plaintext in wire bytes") }
        serializedState.forEach { assertFalse(it.containsSub(marker), "plaintext in serialized state") }
        val diskFiles = dir.listFiles()!!.map { it.readBytes() }
        diskFiles.forEach { assertFalse(it.containsSub(marker), "plaintext on disk") }
        // Private ratchet / identity keys are present in the logical state but never on disk unsealed.
        val bobRatchetPrivate = bobRecord.current.ratchet.serialize().copyOfRange(2, 34)
        diskFiles.forEach { assertFalse(it.containsSub(bobRatchetPrivate), "private key on disk") }

        val logText = logs.joinToString("\n")
        assertTrue(logs.isNotEmpty(), "expected some protocol logging")
        assertFalse(logText.contains(String(marker)))
        assertFalse(logText.contains(bobRatchetPrivate.toHex()))
        assertFalse(logText.contains("alice") || logText.contains("bob"), "account ids must not be logged")
        assertFalse(bob.identity.toString().contains(bob.identity.publicKey.signingKey.toHex()))
        assertFalse(ProtocolAddress("+15551234567", 1).toString().contains("5551234567"))
    }
}
